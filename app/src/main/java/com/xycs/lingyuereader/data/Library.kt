package com.xycs.lingyuereader.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.xycs.lingyuereader.remote.web.KnownChapters
import com.xycs.lingyuereader.remote.web.OnlineBook
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebEpub
import com.xycs.lingyuereader.remote.web.WebOutline
import androidx.core.net.toUri
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 整个应用共用一个书架实例：写书架索引的锁在实例上，两个实例同时写会互相覆盖。
 * 听书在界面关掉后还会存进度，用的必须是同一个实例。
 */
object SharedLibrary {
    @Volatile
    private var library: Library? = null

    @Synchronized
    fun get(context: Context): Library {
        val root = File(context.filesDir, "books").path
        val app = context.applicationContext
        return library?.takeIf { it.rootPath == root && it.appContext === app } ?: Library(app).also { library = it }
    }
}

/**
 * 书架。每本书一个目录，存导入文件的副本，离线也能读；同时记下来源地址，
 * 原文件（如云盘里的文稿）改过之后可以“刷新”。
 *
 * 这里是门面：导入、刷新、改规则这些操作怎么走，谁先谁后，由它把关；各管一块的在自己的文件里——
 * 索引 [ShelfIndex]、整组替换的事务 [StagedSwaps]、解析和缓存 [BookContentStore]、进度 [ShelfProgress]、
 * 书签批注 [MarksFile]、来源文件 [BookSources]、备份恢复 [LibraryBackup]。
 *
 * 锁的次序：进度队列的写锁 → 本实例的锁（一切写书架的操作）→ 各书的重建锁（[BookContentStore.withBuildLocks]）→ 进度队列内部的锁。
 */
class Library(private val context: Context) {
    /** 加书、打开书的时间从这里取：严格递增（[AppClock.stamp]），同一毫秒里先后打开的两本书也排得出先后。 */
    private val clock = com.xycs.lingyuereader.AppContainer.of(context).clock

    /** 应用级协程：进度的合并写排在这上面（页面关了也写完）。 */
    private val appScope = com.xycs.lingyuereader.AppContainer.of(context).appScope

    /** 过多少毫秒在后台跑一件事；测试里可以换成手动的。 */
    internal var scheduleProgress: (Long, () -> Unit) -> Unit = { delayMillis, task ->
        appScope.launch {
            if (delayMillis > 0) delay(delayMillis)
            task()
        }
    }

    private val _progressWrites = MutableSharedFlow<Throwable?>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** 后台合并写进度的结果：成功为空，失败是错误（界面据此提示一次“保存阅读进度失败”）。 */
    val progressWrites: SharedFlow<Throwable?> = _progressWrites.asSharedFlow()

    private val root = File(context.filesDir, "books").apply { mkdirs() }
    internal val rootPath: String get() = root.path
    internal val appContext: Context get() = context

    private val index = ShelfIndex(root)
    /** 对所有书生效的净化规则。 */
    internal val globalRules = GlobalRules(File(context.filesDir, GlobalRules.FILE))
    private val contents = BookContentStore(root, globalRules::read)
    private val sources = BookSources(context)

    /** 整组替换书目录的事务；测试里可以在每一步停下来看现场。 */
    internal val swaps = StagedSwaps(root, index, StagedSwaps.BOOK_ID, "书架", LegacyRulesStages(root, index), contents::withBuildLocks)

    private val progress = ShelfProgress(
        root, index, lock = this, requireWritable = swaps::requireNoneUnfinished,
        writeLegacy = { id, saved -> update { list -> list.map { if (it.id == id) it.copy(progress = saved.progress, openedAt = saved.at) else it } } },
        stamp = clock::stamp,
        schedule = { delayMillis, task -> scheduleProgress(delayMillis, task) },
        report = { _progressWrites.tryEmit(it) },
    )

    /** 备份里的书架（见 [BackupService]）。 */
    internal val archive = LibraryBackup(root, index, swaps, contents, progress, lock = this)

    internal var retireSwapRename: (File, File) -> Boolean by swaps::retireRename

    /** 书架所在分区的剩余空间；测试里可以换掉。 */
    internal var freeSpace: () -> Long by archive::freeSpace

    /** 已在书架上的书单个来源文件的上限（见 [BookSources.shelfLimit]）；测试里可以换小。 */
    internal var shelfSourceLimit: (String) -> Long by archive::shelfSourceLimit

    /** 来自书源（OPDS、WebDAV）的书怎么下载，见 [BookSources.remote]。 */
    var remote: ((String) -> java.io.InputStream)? by sources::remote

    /**
     * 启动时没能完成的事务恢复（多半是存储空间不足）。不为空时书架只读：
     * 未完成的事务留在磁盘上，每次写书架前重试，仍不成功就拒绝写入（见 [StagedSwaps.requireNoneUnfinished]）。
     */
    @Volatile
    var startupProblem: String? = null
        private set

    /** 正在导入的书的 ID：导入不加锁，清理无主目录（[cleanUpLeftovers]）时要跳过它们。 */
    private val importing = ConcurrentHashMap.newKeySet<String>()

    /** 正在解包的备份：清理临时目录时要跳过。 */
    private val unpacking = ConcurrentHashMap.newKeySet<String>()

    /** 恢复时解包的地方。解包不占书架的锁：一份大备份要解几分钟，期间照样能存进度。 */
    internal val backupRoom = object : BackupRoom {
        override fun <T> unpack(block: (File) -> T): T {
            val dir = File(root, "$UNPACK${UUID.randomUUID()}")
            unpacking += dir.name
            try {
                check(dir.mkdirs()) { "无法准备解包目录" }
                return block(dir)
            } finally {
                dir.deleteRecursively()
                unpacking -= dir.name
            }
        }

        override fun freeSpace(): Long = archive.freeSpace()
    }

    init {
        BookParser.pdfAspects = PdfPages::aspects
        // 构造在主线程：这里只做改名和小文件写入，整目录的删除留给后台的 [cleanUpLeftovers]。
        // 恢复失败时不抛出（否则每次启动都闪退），记下问题、书架降为只读，由界面提示。
        (swaps.recover() ?: runCatching { index.createIfNew() }.exceptionOrNull())?.let { error ->
            startupProblem = "书架上次的操作没能恢复完（${error.message ?: "读写失败"}），暂时无法改动书架；请清理存储空间后重启应用"
        }
    }

    class Picked(val uri: Uri, val name: String)

    /**
     * 书架上读得出的书。整份索引损坏时抛错；个别条目读不出时跳过它们（见 [damagedEntries]）。
     * 进度取自各书的 progress.json（还没写下去的那一份优先），读不出或没有时退回索引里的旧字段（见 [ProgressFile.choose]）。
     */
    @Synchronized
    fun list(): List<BookEntry> = index.read().first.map(progress::applyTo)

    /** 索引里读不出的条目数。大于 0 时 [update] 拒绝改写索引，免得把这些书从书架上抹掉。 */
    @Synchronized
    fun damagedEntries(): Int = index.read().second

    @Synchronized
    private fun update(transform: (List<BookEntry>) -> List<BookEntry>) {
        swaps.requireNoneUnfinished()
        swaps.clearCommitted()
        val (entries, damaged) = index.read()
        check(damaged == 0) { "书架索引里有 $damaged 条记录读不出，已停止写入并保留原文件" }
        index.write(transform(entries))
    }

    // ---------- 导入、刷新、规则 ----------

    fun describe(uris: List<Uri>): List<Picked> = sources.describe(uris)

    /**
     * 导入一本书；[files] 多于一个时合成一本。
     * 不加锁：复制和解析一本大书要好几秒，只在新建的书目录里进行；最后写索引（[update]）时才加锁。
     * 这样导入时保存进度、改名不必排队，点“取消”也能马上生效。
     */
    fun add(files: List<Picked>, title: String?, checkCancelled: () -> Unit = {}): BookEntry {
        require(files.isNotEmpty()) { "没有选择文件" }
        val existing = list()
        // 同一来源可能已改写；读者应使用“刷新”，避免重新导入时生成第二本书。
        if (existing.any { entry -> entry.sources.map { it.uri } == files.map { it.uri.toString() } }) {
            throw IllegalArgumentException("这本书已在书架上，可使用刷新更新内容")
        }
        val id = UUID.randomUUID().toString()
        importing += id
        val dir = File(root, id).apply { mkdirs() }
        try {
            val refs = files.mapIndexed { i, picked ->
                checkCancelled()
                val ext = picked.name.substringAfterLast('.', "txt").lowercase()
                require(ext.matches(Regex("[a-z0-9]{1,10}"))) { "文件扩展名无效：${picked.name}" }
                val file = "s$i.$ext"
                sources.copy(picked.uri, picked.name, File(dir, file), checkCancelled)
                require(File(dir, file).length() > 0L) { "文件为空：${picked.name}" }
                SourceRef(picked.name, picked.uri.toString(), file)
            }
            // 不同 URI 的逐字节相同文件也只保留一份。先比长度，再分块比较，避免长篇书全文常驻内存。
            if (existing.any { entry -> checkCancelled(); sameSources(entry, refs, dir, checkCancelled) }) {
                throw IllegalArgumentException("这本书已在书架上，可使用刷新更新内容")
            }
            checkCancelled()
            // 新书还没有批注和进度，认得出是定宽折行的旧式 TXT 就直接接好；不想要可以在“净化与分章”里关掉。
            if (contents.wrappedAt(dir, refs) != null) {
                File(dir, BookContentStore.RULES).writeText(TextRules(joinLines = true).toJson().toString())
            }
            checkCancelled()
            val content = contents.build(dir, refs)
            checkCancelled()
            require(content.chapters.isNotEmpty()) { "没有读出正文" }
            val now = clock.stamp()
            val entry = BookEntry(
                id = id,
                title = title?.trim()?.ifEmpty { null } ?: content.title ?: BookParser.titleOf(files.first().name),
                author = content.author ?: BookParser.authorOf(files.first().name),
                format = if (files.map { BookParser.formatOf(it.name) }.distinct().size == 1) BookParser.formatOf(files.first().name) else BookFormat.MIXED,
                sources = refs,
                addedAt = now,
                openedAt = 0,
                chapterCount = content.chapters.size,
                charCount = content.charCount,
                progress = null,
                description = content.description,
                cover = content.cover,
            )
            update { it + entry }
            // 解析、索引均成功后才持有 URI 授权；失败或取消不会留下无主授权。
            files.forEach { picked ->
                runCatching { context.contentResolver.takePersistableUriPermission(picked.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
            return entry
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        } finally {
            importing -= id
        }
    }

    private fun sameSources(entry: BookEntry, fresh: List<SourceRef>, incoming: File, checkCancelled: () -> Unit): Boolean {
        if (entry.sources.size != fresh.size || entry.sources.map { it.name } != fresh.map { it.name }) return false
        return entry.sources.zip(fresh).all { (a, b) ->
            BookSources.sameFile(File(File(root, entry.id), a.file), File(incoming, b.file), checkCancelled)
        }
    }

    /** 从别的应用打开同一个文件时，找回书架上已有的那本，而不是再导入一份。 */
    fun findSame(picked: Picked): BookEntry? {
        val candidates = list().filter { e -> e.sources.size == 1 && e.sources[0].name == picked.name }
        if (candidates.isEmpty()) return null
        val incoming = File(context.cacheDir, "compare-${UUID.randomUUID()}")
        return try {
            if (runCatching { sources.copy(picked.uri, picked.name, incoming) }.isFailure) return null
            candidates.firstOrNull { e -> BookSources.sameFile(File(File(root, e.id), e.sources[0].file), incoming) }
        } finally {
            incoming.delete()
        }
    }

    /** 书架上来源正是这个文件（同一个 URI、只有这一份来源）的书；内容可能已经和书架上的不同。 */
    fun findBySource(picked: Picked): BookEntry? =
        list().firstOrNull { e -> e.sources.size == 1 && e.sources[0].uri == picked.uri.toString() }

    data class RefreshResult(val changed: Int, val failed: Int)

    /**
     * 从原位置重读每份文件。先在临时目录验证新书，失败时保留旧副本和缓存。
     * 读来源（可能要从书源下载）不占书架的锁：慢的网络不能让存进度、书签这些写书架的操作都排队等着。
     */
    fun refresh(entry: BookEntry): RefreshResult {
        require(File(root, entry.id).isDirectory) { "书籍文件不存在" }
        val staging = swaps.newStage(entry.id)
        val downloaded = File(staging, "downloaded")
        try {
            val read = entry.sources.associate { s ->
                // 已在书架上的书不受新的导入上限约束：至少放得下书架上现有的这份。
                val limit = maxOf(BookSources.importLimit(s.name), File(File(root, entry.id), s.file).length())
                val file = s.uri?.let { uri ->
                    runCatching { sources.copy(uri.toUri(), s.name, File(downloaded, s.file), limit = limit) }.getOrElse { error ->
                        if (error is BookSources.TooLargeException) throw error
                        null
                    }
                }
                s.file to file
            }
            return synchronized(this) { refreshLocked(entry, staging, read) }
        } finally {
            downloaded.deleteRecursively()
            swaps.discardUnstarted(staging)
        }
    }

    /** 网页书源的书在书架上的那份 EPUB；别的书为空。 */
    fun webBook(entry: BookEntry): File? =
        entry.sources.singleOrNull()?.takeIf { it.uri?.startsWith("${WebClient.SCHEME}://") == true }?.let { File(File(root, entry.id), it.file) }

    /** [epub]（[webBook]）里有哪些章节；读不出时为空。 */
    fun webChapters(epub: File): KnownChapters? =
        outlines.of(epub)?.let { o -> KnownChapters(o.chapters.map { it.name }, o.chapters.map { it.url }) }
            ?: runCatching { KnownChapters(WebEpub.names(epub)) }.getOrNull()?.takeIf { it.names.isNotEmpty() }

    /**
     * 有了新章节：换上末尾接了几章的 [book]（见 [WebClient.append]），这几章记到 [BookEntry.fresh] 上，返回几章。
     * 取的工夫读者自己更新过、换了书源、换成了整本、不追了、移除了，就不换，返回 0；
     * 备好了要换时 [free] 说这本正用着，也不换，返回空，过后再来。
     */
    fun extend(entry: BookEntry, book: File, free: () -> Boolean): Int? {
        val staging = swaps.newStage(entry.id)
        try {
            return synchronized(this) {
                val now = index.read().first.firstOrNull { it.id == entry.id && it.sources == entry.sources && it.follow } ?: return 0
                val epub = webBook(now) ?: return 0
                if ((outlines.of(epub) == null) != (WebOutline.of(book) == null)) return 0
                val had = webChapters(epub)?.names ?: return 0
                val names = webChapters(book)?.names ?: return 0
                if (names.size <= had.size || names.subList(0, had.size) != had) return 0
                refreshLocked(now, staging, mapOf(now.sources.single().file to book), names.size - had.size) { if (!free()) throw InUse() }
                names.size - had.size
            }
        } catch (_: InUse) {
            return null
        } finally {
            swaps.discardUnstarted(staging)
        }
    }

    private class InUse : Exception()

    /** 读者打开看过了：新章节的记号去掉。 */
    fun seen(id: String) = update { list -> list.map { if (it.id == id) it.copy(fresh = 0) else it } }

    fun setFollow(id: String, follow: Boolean) = update { list -> list.map { if (it.id == id) it.copy(follow = follow, fresh = if (follow) it.fresh else 0) else it } }

    private fun refreshLocked(entry: BookEntry, staging: File, read: Map<String, File?>, fresh: Int = 0, ready: () -> Unit = {}): RefreshResult {
        // 先处理没撤销完的事务：它们回滚时可能换掉这本书的目录，不能拿换之前的目录做新副本。
        swaps.requireNoneUnfinished()
        val dir = File(root, entry.id)
        require(dir.isDirectory) { "书籍文件不存在" }
        val changed = entry.sources.mapNotNull { s -> read[s.file]?.takeIf { !BookSources.sameFile(File(dir, s.file), it) }?.let { s to it } }
        changed.forEach { (s, file) -> require(file.length() > 0L) { "来源文件为空：${s.name}" } }
        val failed = entry.sources.count { read[it.file] == null }
        if (changed.isEmpty()) return RefreshResult(0, failed)
        replaceBook(entry, staging, { next ->
            changed.forEach { (s, file) -> file.copyTo(File(next, s.file), overwrite = true) }
            // 复制以后时间都变成现在了，改回去：登录以前取的章节要认得出来。
            File(dir, WEB).listFiles()?.forEach { File(File(next, WEB), it.name).setLastModified(it.lastModified()) }
            // 边看边取的换成了整本：正文都在里面了，一章章存着的不再要。
            if (onlineIn(next, entry.sources) == null) File(next, WEB).deleteRecursively()
        }, ready = ready) { old, content ->
            old.copy(chapterCount = content.chapters.size, charCount = content.charCount, cover = content.cover, description = content.description, fresh = old.fresh + fresh)
        }
        return RefreshResult(changed.size, failed)
    }

    /**
     * 复制一份书目录、改好（[change]）、重新解析，都成了再整个换上去，索引条目跟着换成 [updated]。
     * 规则、插图和缓存都只改副本：重解析失败不能让原书变得不可读。持有本实例的锁时调用。
     * [moveMarks] 在副本里改批注的位置（见 [JoinedText]），和正文一起换上去。[ready]：都备好了、正要换；这时抛出就不换。
     */
    private fun replaceBook(
        entry: BookEntry, staging: File, change: (File) -> Unit, unreadable: String = "没有读出正文",
        moveMarks: (File, BookContent) -> Unit = { _, _ -> }, ready: () -> Unit = {}, updated: (BookEntry, BookContent) -> BookEntry,
    ): BookContent {
        val next = File(staging, "next")
        check(File(root, entry.id).copyRecursively(next)) { "无法复制书籍文件" }
        change(next)
        val content = contents.build(next, entry.sources)
        require(content.chapters.isNotEmpty()) { unreadable }
        moveMarks(next, content)
        ready()
        return swaps.swap(staging, mapOf(entry.id to next)) {
            index.write(index.read().first.map { if (it.id == entry.id) updated(it, content) else it })
            // build 返回的章节懒读暂存目录；提交前先从正式路径重新打开。
            contents.content(entry)
        }
    }

    /**
     * 换源：这本书以后从 [picked]（另一个网页书源里的同一本）取。分组、阅读时长都不动；进度和批注按 [match] 换到新目录的章节上。
     * [ready] 里是已经从新书源取好的几章；正在读的那章以前、原来取过的章节留着旧的正文，划过的线才还在原处，也不用再取。
     */
    fun switchSource(entry: BookEntry, picked: Picked, ready: File, match: (List<String>, List<String>) -> ChapterMatch): BookEntry {
        require(File(root, entry.id).isDirectory) { "书籍文件不存在" }
        val staging = swaps.newStage(entry.id)
        val downloaded = File(staging, "downloaded")
        var moved: Pair<ReadingProgress, ReadingProgress>? = null
        try {
            val fresh = sources.copy(picked.uri, picked.name, File(downloaded, "book.epub"))
            val outline = requireNotNull(WebOutline.of(fresh)) { "没有取到目录" }
            synchronized(this) {
                swaps.requireNoneUnfinished()
                val old = content(entry)
                val to = match(old.chapters.map { it.title }, outline.chapters.map { it.name })
                val at = progress.current(entry.id)?.progress?.chapterIndex ?: 0
                val source = SourceRef(picked.name, picked.uri.toString(), entry.sources.firstOrNull()?.file?.takeIf { it.endsWith(".epub") } ?: "source.epub")
                val next = entry.copy(sources = listOf(source), format = BookFormat.EPUB)
                replaceBook(next, staging, change = { dir ->
                    entry.sources.forEach { File(dir, it.file).delete() }
                    fresh.copyTo(File(dir, source.file), overwrite = true)
                    val web = File(dir, WEB)
                    web.deleteRecursively()
                    check(web.mkdirs()) { "无法准备章节目录" }
                    old.chapters.forEachIndexed { i, chapter ->
                        val j = to.exact(i)
                        if (i >= at || j == null || chapter.pending) return@forEachIndexed
                        val lines = chapter.blocks.mapNotNull { it.displayText?.takeIf(String::isNotBlank) }
                        if (lines.isNotEmpty()) File(web, WebClient.chapterFile(outline.chapters[j].url)).writeText(lines.joinToString("\n"))
                    }
                    ready.listFiles().orEmpty().forEach { it.copyTo(File(web, it.name), overwrite = true) }
                }, moveMarks = { dir, content ->
                    fun title(i: Int) = content.chapters[i].title
                    val marks = runCatching { MarksFile.read(dir) }.getOrNull()
                    if (marks != null && marks != Marks()) MarksFile.write(dir, Marks(
                        marks.bookmarks.map { b -> to.near(b.chapterIndex).let { b.copy(chapterIndex = it, chapterTitle = title(it)) } },
                        marks.notes.map { n -> to.near(n.chapterIndex).let { n.copy(chapterIndex = it, chapterTitle = title(it)) } },
                    ))
                    progress.current(entry.id)?.let { saved ->
                        val j = to.near(saved.progress.chapterIndex)
                        val now = saved.progress.copy(chapterIndex = j, chapterTitle = title(j))
                        if (ProgressFile.storable(now)) check(DurableFiles.write(File(dir, ProgressFile.NAME), ProgressFile.encode(SavedProgress(now, saved.at)))) { "无法保存阅读进度" }
                        moved = saved.progress to now
                    }
                }) { was, content -> was.copy(sources = next.sources, format = next.format, chapterCount = content.chapters.size, charCount = content.charCount) }
            }
        } finally {
            downloaded.deleteRecursively()
            swaps.discardUnstarted(staging)
        }
        moved?.let { (from, to) -> runCatching { progress.update(entry.id) { if (it == from) to else null } } }
        return list().first { it.id == entry.id }
    }

    /** 读到第几章；还没读过时为 0。 */
    fun chapterAt(entry: BookEntry): Int = progress.current(entry.id)?.progress?.chapterIndex ?: 0

    fun rules(id: String): TextRules = contents.rules(id)

    /** 来源文件解码后的全文（规则页预览用）。 */
    fun sourceTexts(entry: BookEntry): List<String> = contents.sourceTexts(entry)

    /** 按 [rules] 试解析，不写缓存（规则页预览分章用）。 */
    fun previewWith(entry: BookEntry, rules: TextRules): BookContent = contents.previewWith(entry, rules)

    /** 改对所有书生效的规则，返回是否真的变了。不在这里重做各书，下次打开哪本再整理哪本。 */
    @Synchronized
    fun saveGlobalRules(rules: List<ReplaceRule>): Boolean = globalRules.write(rules)

    /** 这本书会不会用全局规则（没关掉，又是 TXT 或 Markdown）。 */
    fun usesGlobalRules(entry: BookEntry): Boolean = contents.usesGlobalRules(contents.rules(entry.id), entry.sources)

    /** TXT 来源里有没有每行定宽折断的；有就是折在多宽（汉字算 2），没有或读不出时为空。 */
    fun wrappedAt(entry: BookEntry): Int? = contents.wrappedAt(File(root, entry.id), entry.sources)

    /**
     * 保存文本规则并重新解析。批注、进度的位置在打开书时按原文重新找（[Marks.resolve]、[ReadingPositions]）；
     * 开关“接回折断的行”时段号全变了，这里就按“全书第几个字”先换好（[JoinedText]）。
     */
    fun saveRules(entry: BookEntry, rules: TextRules): BookContent {
        var moved: Pair<ReadingProgress, ReadingProgress>? = null
        val content = saveRules(entry, rules) { from, to -> moved = from to to }
        // 盘上的进度已经跟着书换好了；还排在队列里没写的那一份在这里换（写锁在书架的锁外面拿），这期间又翻了页的不动。
        moved?.let { (from, to) -> runCatching { progress.update(entry.id) { if (it == from) to else null } } }
        return content
    }

    @Synchronized
    private fun saveRules(entry: BookEntry, rules: TextRules, progressMoved: (ReadingProgress, ReadingProgress) -> Unit): BookContent {
        swaps.requireNoneUnfinished()
        require(File(root, entry.id).isDirectory) { "书籍文件不存在" }
        val joins = contents.rules(entry.id).joinLines != rules.joinLines
        val old = if (joins) runCatching { contents.content(entry) }.getOrNull() else null
        val staging = swaps.newStage(entry.id)
        try {
            return replaceBook(entry, staging, change = { next ->
                val file = File(next, BookContentStore.RULES)
                if (rules.isEmpty && rules.replace.isEmpty()) check(!file.exists() || file.delete()) { "无法清除旧文本规则" }
                else file.writeText(rules.toJson().toString())
            }, unreadable = "新规则没有读出正文", moveMarks = { next, content ->
                val moved = old?.let { JoinedText.between(it, content) }
                if (moved != null) {
                    // 批注文件坏了读不出时不碰它，照旧由打开书的地方提示。
                    val marks = runCatching { MarksFile.read(next) }.getOrNull()
                    if (marks != null && marks != Marks()) MarksFile.write(next, moved.marks(marks))
                    progress.current(entry.id)?.let { saved ->
                        val to = moved.progress(saved.progress) ?: return@let
                        // 进度也放进副本、跟着正文一起换上去：换好书以后才写的话，中间被杀就留下新正文配旧段号。
                        if (ProgressFile.storable(to)) {
                            check(DurableFiles.write(File(next, ProgressFile.NAME), ProgressFile.encode(SavedProgress(to, saved.at)))) { "无法保存阅读进度" }
                        }
                        progressMoved(saved.progress, to)
                    }
                }
            }) { old, content -> old.copy(chapterCount = content.chapters.size, charCount = content.charCount) }
        } finally {
            swaps.discardUnstarted(staging)
        }
    }

    // ---------- 正文、书签 ----------

    /** 读出一本书。优先用缓存（只读目录，章节按需加载）；缓存不在或过期时重新解析并写缓存。 */
    fun content(entry: BookEntry): BookContent = contents.content(entry, rebuilt = { recount(entry.id) }).let { online(entry)?.over(it) ?: it }

    /** 这本书是边看边取的（书架上只有目录，正文读到哪取到哪）时，它的目录和取过的章节；别的书为空。 */
    fun online(entry: BookEntry): OnlineBook? = onlineIn(File(root, entry.id), entry.sources)

    /** 书架上来源是 [uri] 的那本；[uri] 是网页书源里一本书的地址。 */
    fun fromWeb(uri: String): BookEntry? = list().firstOrNull { it.sources.singleOrNull()?.uri == uri }

    /** 从备份恢复的书没有来源地址：是 [uri] 这本、又是边看边取的，就把来源接回去，不另放一本。没有这样的书时为空。 */
    fun reconnect(uri: String): BookEntry? {
        val address = WebClient.addressOf(uri) ?: return null
        val lost = list().firstOrNull { e -> e.sources.singleOrNull()?.takeIf { it.uri.isNullOrEmpty() }?.let { outlines.of(File(File(root, e.id), it.file)) }?.url == address } ?: return null
        val found = lost.copy(sources = lost.sources.map { it.copy(uri = uri) })
        update { all -> all.map { if (it.id == found.id) it.copy(sources = found.sources) else it } }
        return found
    }

    private fun onlineIn(dir: File, sources: List<SourceRef>): OnlineBook? =
        sources.singleOrNull()?.takeIf { it.uri?.startsWith("${WebClient.SCHEME}://") == true }?.let { outlines.of(File(dir, it.file)) }?.let { OnlineBook(it, File(dir, WEB)) }

    /** 看过的几本的目录：翻一章就要看一次，长书的目录有几百 KB。 */
    private val outlines = object {
        private val seen = object : LinkedHashMap<String, WebOutline?>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WebOutline?>?) = size > 8
        }

        fun of(epub: File): WebOutline? {
            val key = "${epub.path}|${epub.length()}|${epub.lastModified()}"
            synchronized(seen) { if (key in seen) return seen[key] }
            return WebOutline.of(epub).also { synchronized(seen) { seen[key] = it } }
        }
    }

    /** 重新整理过的书（多半是改了全局规则），书架上的章数、字数跟着改。写不进去不要紧，不影响看书。 */
    private fun recount(id: String) {
        runCatching {
            synchronized(this) {
                val entry = index.read().first.firstOrNull { it.id == id } ?: return
                // 等锁的时候书可能又换过，按现在的缓存算。只看缓存、不重新整理：刚交出去的那本书还要从现在的缓存里按需读各章。
                val now = contents.cached(entry) ?: return
                val (chapters, chars) = now.chapters.size to now.charCount
                if (chapters == 0 || chapters == entry.chapterCount && chars == entry.charCount) return
                update { list -> list.map { if (it.id == id) it.copy(chapterCount = chapters, charCount = chars) else it } }
            }
        }
    }

    /** 书籍目录里的文件（解出的插图、封面）。 */
    fun bookFile(id: String, name: String): File = File(File(root, id), name)

    class CorruptMarksException(cause: Throwable) : IllegalStateException("书签批注文件损坏；原文件已保留，请从备份恢复", cause)

    fun marks(id: String): Marks = MarksFile.read(File(root, id))

    @Synchronized
    fun saveMarks(id: String, marks: Marks) {
        // 没撤销完的事务回滚时会换掉书目录，这时写进去的书签会跟着被换走。
        swaps.requireNoneUnfinished()
        val dir = File(root, id).takeIf { it.isDirectory } ?: return
        MarksFile.write(dir, marks)
    }

    // ---------- 书架条目 ----------

    fun addReadingTime(id: String, millis: Long) = update { list ->
        list.map { if (it.id == id) it.copy(readMillis = it.readMillis + millis) else it }
    }

    fun rename(id: String, title: String) = update { list -> list.map { if (it.id == id) it.copy(title = title) else it } }

    fun setGroups(id: String, groups: List<String>) = update { list -> list.map { if (it.id == id) it.copy(groups = groups.distinct()) else it } }

    /** 分组改名（并到同名分组里也行）；[to] 为空就是删除分组，书留在书架上。 */
    fun renameGroup(from: String, to: String?) = update { list ->
        list.map { e ->
            if (from !in e.groups) e
            else e.copy(groups = e.groups.flatMap { g -> if (g == from) listOfNotNull(to) else listOf(g) }.distinct())
        }
    }

    @Synchronized
    fun remove(id: String) {
        progress.drop(listOf(id))
        val entry = list().firstOrNull { it.id == id } ?: return
        update { list -> list.filterNot { it.id == id } }
        entry.sources.mapNotNull { it.uri }.forEach { uri ->
            runCatching {
                context.contentResolver.releasePersistableUriPermission(uri.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        File(root, id).deleteRecursively()
    }

    // ---------- 阅读进度（每本书一个 progress.json） ----------

    /** 存进度并马上写盘（听书、预览挪章用）。写不进去时抛出，进度留在队列里稍后重试，读书架时照样读得到。 */
    fun saveProgress(id: String, progress: ReadingProgress) = this.progress.save(id, progress)

    /** 翻页时存进度：不碰磁盘、马上返回，合并着在后台写（见 [ProgressQueue]）。 */
    fun queueProgress(id: String, progress: ReadingProgress) = this.progress.offer(id, progress)

    /** 马上写下排着的进度（[id] 为空时全部）；写不进去时抛出。 */
    fun flushProgress(id: String? = null) = progress.flush(id)

    /** 在这本书现在的进度上改（为空时不改）并马上写；和别处存进度排成一队，不会互相盖掉。 */
    fun updateProgress(id: String, transform: (ReadingProgress) -> ReadingProgress?) = progress.update(id, transform)

    /**
     * 打开书库时把旧格式进度（索引条目里的 progress）转成每本书一个 progress.json；旧字段留着不删。
     * 幂等：新文件读得出、又不比旧字段旧的跳过；读不出的先另存一份坏文件再按旧字段重写。
     * 只有像素偏移的旧进度不转（见 [ProgressFile.storable]）。[ids] 为空时转整个书架。返回转了几本。
     * 有没撤销完的事务（书架只读）时抛出，不转。
     */
    fun migrateProgress(ids: Set<String>? = null): Int = progress.migrate(ids)

    // ---------- 清理 ----------

    /**
     * 清理上次没收拾完的东西，在后台调用：退役的事务目录、恢复时解压的临时目录，
     * 以及不在索引里的书目录（导入时进程被杀留下的半本书、删书时删到一半的目录）。
     * 只有索引完好、没有任何事务目录时才认定书目录无主；正在导入的跳过。
     * 锁内只改名，锁外再删：删得再慢也不挡住存进度。
     */
    fun cleanUpLeftovers() {
        val doomed = synchronized(this) {
            val unpacked = root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(UNPACK) && it.name !in unpacking }
            val orphans = runCatching {
                val (entries, damaged) = index.read()
                if (damaged > 0 || swaps.hasStages()) return@runCatching emptyList<File>()
                val ids = entries.map { it.id }.toSet()
                root.listFiles().orEmpty().filter { dir ->
                    dir.isDirectory && StagedSwaps.BOOK_ID.matches(dir.name) && dir.name !in ids && dir.name !in importing
                }
            }.getOrDefault(emptyList())
            swaps.retired() + unpacked + orphans.mapNotNull(swaps::retireLoose)
        }
        doomed.forEach { it.deleteRecursively() }
    }

    private companion object {
        /** 解包备份的临时目录：和书在同一分区，解出的书改名就能就位，不必再复制一份。 */
        const val UNPACK = ".unpack-"

        /** 边看边取的书：书目录里放取过的章节的地方。 */
        const val WEB = "web"
    }
}
