package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.remote.web.WebClient
import org.json.JSONArray
import java.io.File

/**
 * 备份里的书架：索引、每本书的来源副本、进度、书签批注、规则和 AI 数据。缓存和解出的插图可重建，不打包。
 *
 * 备份里的书加回书架，同一本书（同一 id）用备份里的版本整体替换，走书架的事务（[StagedSwaps]）。
 * 单本书的文件超过上限、读不出正文时只跳过那一本，列在结果里。
 */
internal class LibraryBackup(
    private val root: File,
    private val index: ShelfIndex,
    private val swaps: StagedSwaps,
    private val contents: BookContentStore,
    private val progress: ShelfProgress,
    private val lock: Any,
) : BackupPart {
    override val label = "书架"
    override val essential = true

    /** 书架所在分区的剩余空间；测试里可以换掉。 */
    var freeSpace: () -> Long = { root.usableSpace }

    /** 已在书架上的书单个来源文件的上限；测试里可以换小。 */
    var shelfSourceLimit: (String) -> Long = BookSources::shelfLimit

    /**
     * 备份里不留书源的下载地址：有的书源（如 Kavita）把 API 密钥写在下载链接的路径里，
     * 备份文件常被存到云盘、发给别人。恢复后这些书不能“从原文件刷新”，从书源重新下载即可。
     */
    private fun withoutRemoteAddresses(indexBytes: ByteArray): ByteArray {
        val array = runCatching { JSONArray(indexBytes.toString(Charsets.UTF_8)) }.getOrNull() ?: return indexBytes
        for (i in 0 until array.length()) {
            val sources = array.optJSONObject(i)?.optJSONArray("sources") ?: continue
            for (k in 0 until sources.length()) {
                val source = sources.optJSONObject(k) ?: continue
                val uri = source.optString("uri")
                if (uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true) || uri.startsWith("${WebClient.SCHEME}://")) source.put("uri", "")
            }
        }
        return array.toString().toByteArray()
    }

    /** 备份里一个书籍文件的上限。备份和恢复用同一套规则：备份写得出的，恢复就收得下。 */
    private fun backupFileLimit(fileName: String): Long = when {
        BACKUP_SOURCE_FILE.matches(fileName) -> shelfSourceLimit(fileName)
        fileName.endsWith(".json") -> BackupService.MAX_JSON_BYTES
        else -> MAX_BACKUP_EXTRA_BYTES
    }

    override fun pack(large: Boolean): PackedPart {
        // 排着没写的进度先写下去再打包；写不进去时照样备份盘上那一份。
        runCatching { progress.flush(null) }
        // 拿着书架的锁清点：正在换书（刷新、改规则）时旧目录刚挪开、新的还没就位，这时看会以为来源文件丢了。
        return synchronized(lock) { packNow() }
    }

    private fun packNow(): PackedPart {
        val indexBytes = if (index.file.isFile) index.file.readBytes() else {
            check(!index.hasBookDirectories()) { "书架索引缺失；原书籍文件已保留，请先恢复索引" }
            "[]".toByteArray()
        }
        // 读不出的个别条目原样留在打包的索引里，能读的书照常备份：书架出问题时正是最需要备份的时候。
        val entries = index.parse(indexBytes.toString(Charsets.UTF_8)).first
        // 来源副本是恢复阅读所必需的，任何缺失都必须使整份备份失败。
        entries.forEach { entry ->
            check(StagedSwaps.BOOK_ID.matches(entry.id) && entry.sources.isNotEmpty()) { "书架包含无效的书籍记录" }
            entry.sources.forEach { source ->
                check(BACKUP_SOURCE_FILE.matches(source.file) && File(File(root, entry.id), source.file).isFile) {
                    "书籍来源文件缺失：${entry.title} / ${source.name}"
                }
            }
        }
        val packedIndex = withoutRemoteAddresses(indexBytes)
        check(packedIndex.size <= BackupService.MAX_JSON_BYTES) { "书架索引超过 ${BackupService.megabytes(BackupService.MAX_JSON_BYTES)}，备份后无法恢复" }
        val files = entries.flatMap { e ->
            val dir = File(root, e.id)
            val extras = (listOf(MarksFile.NAME, BookContentStore.RULES, ProgressFile.NAME) + dir.list { _, n -> AI_BOOK_FILE.matches(n) }.orEmpty().sorted())
                .filter { File(dir, it).isFile }
            val sources = e.sources.map { it.file }
            (sources + extras).map { name ->
                val file = File(dir, name)
                val limit = backupFileLimit(name)
                check(file.length() <= limit) { "《${e.title}》的 $name 超过 ${BackupService.megabytes(limit)}，备份后无法恢复" }
                // 打开也要等换书换完；批注、规则、AI 数据可有可无，清点以后被删掉的就不带了。
                // 来源文件不能少，除非这本书已经从书架上删了。
                val source = name in sources
                PackedFile(
                    "books/${e.id}/$name", file.length(),
                    gone = { if (source) synchronized(lock) { index.read().first.none { it.id == e.id } } else !file.exists() },
                    book = e.title.takeIf { source },
                ) { synchronized(lock) { file.inputStream() } }
            }
        }
        return PackedPart(head = listOf(PackedFile(INDEX, packedIndex)), body = files, books = entries.size)
    }

    override fun restoring(dir: File): PartRestore {
        // 没撤销完的事务先处理；处理不了就不必解包了。
        synchronized(lock) { swaps.requireNoneUnfinished() }
        return Restore(dir)
    }

    private inner class Restore(private val dir: File) : PartRestore {
        /** 有文件超过上限的书：整本跳过。 */
        private val oversized = HashSet<String>()

        override fun limit(name: String): Long? = when {
            name == INDEX -> BackupService.MAX_JSON_BYTES
            !BACKUP_BOOK_FILE.matches(name) -> null
            bookId(name) in oversized -> 0L
            else -> backupFileLimit(name.substringAfterLast('/'))
        }

        private fun bookId(name: String) = name.removePrefix("books/").substringBefore('/')

        override fun oversized(name: String) {
            require(name != INDEX) { "备份解压内容过大，未修改现有数据" }
            oversized += bookId(name)
        }

        private fun packedBooks() = JSONArray(File(dir, INDEX).readText())

        override fun check() {
            require(File(dir, INDEX).isFile) { "不是灵阅的备份文件" }
            val books = packedBooks()
            // 同一目录不能安装两次：重复 ID 会让回滚把刚还原的旧书再次移走。
            val seenIds = HashSet<String>()
            for (i in 0 until books.length()) {
                val id = books.optJSONObject(i)?.optString("id").orEmpty()
                if (StagedSwaps.BOOK_ID.matches(id)) require(seenIds.add(id)) { "备份索引包含重复书籍 ID，未修改现有数据" }
            }
        }

        override fun install(report: RestoreReport) = synchronized(lock) { swapIn(report) }

        private fun swapIn(report: RestoreReport) {
            swaps.requireNoneUnfinished()
            val books = packedBooks()

            /** 备份索引里没有恢复的书的书名，告诉读者跳过了哪些。 */
            fun tell(restoredIds: Set<String>) {
                report.books = restoredIds.size
                report.skippedBooks = books.length() - restoredIds.size
                report.skippedTitles = (0 until books.length()).mapNotNull { i ->
                    val item = books.optJSONObject(i)
                    if (item?.optString("id").orEmpty() in restoredIds) null else item?.optString("title").orEmpty().ifBlank { "未命名" }
                }
            }
            val candidates = (0 until books.length()).mapNotNull { i ->
                val e = runCatching { ShelfIndex.entryOf(books.getJSONObject(i)) }.getOrNull() ?: return@mapNotNull null
                if (!StagedSwaps.BOOK_ID.matches(e.id) || e.id in oversized) return@mapNotNull null
                val from = File(dir, "books/${e.id}")
                if (e.sources.isEmpty() || e.sources.any { !BACKUP_SOURCE_FILE.matches(it.file) || !File(from, it.file).isFile }) return@mapNotNull null
                e
            }
            if (candidates.isEmpty()) {
                // 书全都因为超过上限被跳过时，设置和附加数据照常返回；书的文件不全才是坏备份。
                val allOversized = (0 until books.length()).all { i -> books.optJSONObject(i)?.optString("id").orEmpty() in oversized }
                require(books.length() == 0 || allOversized) { "备份中的书籍文件不完整，未修改现有数据" }
                return tell(emptySet())
            }
            val transaction = swaps.newStage()
            val prepared = File(transaction, "prepared")
            val restored = mutableListOf<BookEntry>()
            try {
                // 先把所有书完整放到 books/ 所在文件系统（同一分区，改名即可），失败不影响现有书籍。
                for (e in candidates) {
                    BackupService.requireFreeSpace(freeSpace())
                    val from = File(dir, "books/${e.id}")
                    val next = File(prepared, e.id)
                    check(prepared.isDirectory || prepared.mkdirs()) { "无法准备书籍恢复目录" }
                    check(from.renameTo(next) || from.copyRecursively(next)) { "无法复制备份书籍：${e.title}" }
                    val existing = File(root, e.id)
                    // 新书也须读得出正文；不能把损坏的 EPUB 等报作“已恢复”。
                    val content = runCatching {
                        if (existing.isDirectory) {
                            require(e.sources.none { source ->
                                val old = File(existing, source.file)
                                File(next, source.file).length() == 0L && old.isFile && old.length() > 0L
                            }) { "来源文件为空" }
                        }
                        MarksFile.validateBackup(next)
                        // 旧版备份可能没有 marks.json；缺席不代表同意清空本机已有书签。
                        val oldMarks = File(existing, MarksFile.NAME)
                        if (!File(next, MarksFile.NAME).exists() && oldMarks.exists()) {
                            require(oldMarks.isFile) { "本机书签文件无效" }
                            oldMarks.copyTo(File(next, MarksFile.NAME))
                        }
                        // 备份里没有的 AI 数据（旧版备份不含这些，或备份之后才生成的）沿用本机的，不随整个目录一起被换掉。
                        existing.listFiles { f -> f.isFile && AI_BOOK_FILE.matches(f.name) }?.forEach { f ->
                            val target = File(next, f.name)
                            if (!target.exists()) f.copyTo(target)
                        }
                        // 备份里的进度文件读不出时不用它，退回备份索引里的旧字段。
                        val backedUpProgress = File(next, ProgressFile.NAME)
                        if (backedUpProgress.exists() &&
                            runCatching { require(backedUpProgress.isFile); ProgressFile.decode(backedUpProgress.readText()) }.isFailure
                        ) {
                            check(backedUpProgress.deleteRecursively()) { "无法清理备份里读不出的进度" }
                        }
                        val parsed = contents.build(next, e.sources)
                        require(parsed.chapters.isNotEmpty()) { "没有读出正文" }
                        parsed
                    }.getOrNull()
                    if (content == null) {
                        next.deleteRecursively()
                        continue
                    }
                    // 备份里这本书没有任何进度（备份时还没读过）：本机读过的进度留着，不跟着清空。
                    val kept = if (e.progress == null && !File(next, ProgressFile.NAME).exists()) progress.current(e.id) else null
                    val withProgress = when {
                        kept == null -> e
                        ProgressFile.storable(kept.progress) && DurableFiles.write(File(next, ProgressFile.NAME), ProgressFile.encode(kept)) -> e
                        else -> e.copy(progress = kept.progress, openedAt = maxOf(e.openedAt, kept.at))
                    }
                    restored += withProgress.copy(chapterCount = content.chapters.size, charCount = content.charCount,
                        cover = content.cover, description = content.description)
                }
                require(restored.isNotEmpty()) { "备份中的书籍均无法读取（正文或书签损坏），未修改现有数据" }
                val ids = restored.map { it.id }.toSet()
                swaps.swap(transaction, restored.associate { it.id to File(prepared, it.id) }) {
                    index.write(index.read().first.filterNot { it.id in ids } + restored)
                }
                // 恢复前排着的进度是换掉之前那本的，不再写；旧备份里的旧字段进度转成新格式。
                progress.drop(ids)
                runCatching { progress.migrate(ids) }
                tell(ids)
            } finally {
                // 有日志的事务留给之后重试（写书架前、下次启动）；未开始目录交换的临时副本可以删除。
                swaps.discardUnstarted(transaction)
            }
        }
    }

    private companion object {
        const val INDEX = "books/index.json"

        /** 每本书的 AI 数据里 .md、.bin 文件的上限。 */
        const val MAX_BACKUP_EXTRA_BYTES = 1024L * 1024 * 1024
        val BACKUP_SOURCE_FILE = Regex("""s\d{1,4}\.[A-Za-z0-9]{1,10}""")
        val BACKUP_BOOK_FILE = Regex("""books/[A-Za-z0-9-]{1,64}/(s\d{1,4}\.[A-Za-z0-9]{1,10}|marks\.json|rules\.json|progress\.json|ai-[a-z0-9-]{1,40}\.(json|md|bin))""")

        /** 每本书的 AI 数据（读书笔记、整章翻译、讲书稿、人物表等）：备份时打包，恢复时保留本机已有的。 */
        val AI_BOOK_FILE = Regex("""ai-[a-z0-9-]{1,40}\.(json|md|bin)""")
    }
}
