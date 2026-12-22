package com.xycs.lingyuereader

import android.net.Uri
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.web.OnlineBook
import com.xycs.lingyuereader.remote.web.NeedsReader
import com.xycs.lingyuereader.remote.web.WebClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** 一章没取成：原因；要读者亲自去网站上看一眼的，[page] 是哪一页。 */
data class Missed(val why: String, val page: String? = null)

/**
 * 边看边取：网页书源的书不用先下载，取了目录就能打开（[start]），读到哪章取哪章（[at]），
 * 前后几章趁空先取好。取过的存在这本书的目录里，没有网也能再读；下载整本以后换成一份完整的书（[complete]）。
 */
class OnlineModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val web: WebClient,
    private val library: Library,
    private val registry: TaskRegistry,
    private val shelf: ShelfModel,
    private val reading: ReadingModel,
    private val catalogs: () -> CatalogModel,
    private val jumps: PageJumps,
    private val message: (String?) -> Unit,
) : WebShelf {
    /** 正在取目录、马上要打开的书的地址。 */
    val opening: StateFlow<String?> = registry.view { list -> list.lastOrNull { it.kind == TaskKind.OPEN_WEB && !it.stopping }?.key }

    /** 书架上哪些书边看边取：来源地址 → 书的 id。 */
    val books: StateFlow<Map<String, String>> = shelf.books
        .map { list -> list.filter { it.sources.singleOrNull()?.uri?.startsWith("${WebClient.SCHEME}://") == true } }
        // 翻页只改进度，不用重看；换成整本以后字数会变。
        .distinctUntilChanged { a, b -> a.map { Triple(it.id, it.charCount, it.sources) } == b.map { Triple(it.id, it.charCount, it.sources) } }
        .map { list -> list.filter { library.online(it) != null }.associate { it.sources.single().uri!! to it.id } }
        .flowOn(io).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** 没取成的章节（书的 id、第几章）和原因；再取时先拿掉。 */
    private val _failed = MutableStateFlow<Map<Pair<String, Int>, Missed>>(emptyMap())
    val failed: StateFlow<Map<Pair<String, Int>, Missed>> = _failed.asStateFlow()

    /** 每取来一章加一：书籍详情里的“已取几章”跟着变。 */
    private val arrivals = MutableStateFlow(0)

    /** 这本书取过几章、共几章；不是边看边取的为空。 */
    fun fetched(entry: BookEntry): Flow<Pair<Int, Int>?> =
        combine(books, arrivals) { _, _ -> library.online(entry)?.let { it.fetched() to it.outline.chapters.size } }.flowOn(io)

    // ---------- 打开 ----------

    /** “开始读”：取目录、放上书架、打开；已经在书架上的直接打开。取目录的工夫又点了别的，停下这本。 */
    fun start(file: RemoteFile, title: String?) {
        val from = jumps.here
        registry.cancel(TaskKind.OPEN_WEB)
        registry.launch(scope, TaskKind.OPEN_WEB, title ?: file.name, key = file.url) {
            try {
                val entry = withContext(io) {
                    library.fromWeb(file.url) ?: library.reconnect(file.url) ?: run {
                        web.begin(catalogs().webSource(file.url) ?: throw RemoteException("这个书源已经删除"), file.url)
                        library.add(listOf(Library.Picked(Uri.parse(file.url), file.name)), title)
                    }
                }
                shelf.load()
                jumps.openFrom(from, Screen.Reader(entry.id), otherwise = "《${entry.title}》已放上书架")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("打不开：${e.message ?: "没有取到目录"}")
            }
        }
    }

    // ---------- 读到哪取到哪 ----------

    /** 正在取的章节。翻到下一章时，已经在取的那几章接着取，不重来。 */
    private val running = HashMap<Pair<String, Int>, Job>()
    private var ahead: Job? = null
    private val placing = Mutex()

    /** 读到（或听到）第 [chapter] 章了：马上取这一章；停稳了再取后面几章和前一章。不是边看边取的书什么也不做。 */
    fun at(bookId: String, chapter: Int) {
        ahead?.cancel()
        val entry = shelf.books.value.firstOrNull { it.id == bookId }?.takeIf { it.sources.singleOrNull()?.uri?.startsWith("${WebClient.SCHEME}://") == true } ?: return
        ahead = scope.launch {
            val book = withContext(io) { library.online(entry) } ?: return@launch
            fetch(entry, book, chapter, hurry = true)?.join()
            // 一路往后翻找地方时，路过的那些章前后不取。
            delay(SETTLE_MS)
            // 先取紧跟着的两章，再取前一章，然后接着往后。
            val near = listOf(1, 2, -1, 3, 4, 5).map { chapter + it }.filter { it in book.outline.chapters.indices }
            for (some in near.chunked(2)) {
                some.mapNotNull { fetch(entry, book, it, hurry = false) }.joinAll()
                // 网断了、网站不让取了：不接着一章章去碰。
                if (some.any { (bookId to it) in _failed.value }) break
            }
        }
    }

    /** 请读者亲自去网站上看一眼没取成的这一章；办完了再取一次。 */
    fun verify(bookId: String, chapter: Int, page: String) {
        val source = shelf.books.value.firstOrNull { it.id == bookId }?.sources?.singleOrNull()?.uri?.let { catalogs().webSource(it) } ?: return
        scope.launch { if (catalogs().verify(source.id, page)) at(bookId, chapter) }
    }

    /** 换了书源：原来那家正在取的、没取成的都不算了，按新目录从头看。 */
    fun switched(bookId: String) {
        ahead?.cancel()
        running.filterKeys { it.first == bookId }.values.toList().forEach { it.cancel() }
        _failed.update { all -> all.filterKeys { it.first != bookId } }
        arrivals.update { it + 1 }
    }

    private suspend fun fetch(entry: BookEntry, book: OnlineBook, chapter: Int, hurry: Boolean): Job? {
        val key = entry.id to chapter
        running[key]?.let { return it }
        if (chapter !in book.outline.chapters.indices) return null
        // 登录以前取的可能只有试读的几段：再取一次，取不到就还用旧的。
        val old = withContext(io) { book.file(chapter).takeIf { it.isFile }?.let { it.lastModified() to it.readText() } }
        if (old != null) {
            place(entry.id, chapter)
            if (old.first >= (catalogs().webSource(entry.sources.single().uri!!)?.loginAt ?: 0L)) return null
        }
        running[key]?.let { return it }
        _failed.update { it - key }
        return scope.launch {
            try {
                val catalog = catalogs().webSource(entry.sources.single().uri!!) ?: throw RemoteException("这本书的书源已经删除")
                web.chapter(catalog, book.outline, chapter, book.folder, hurry)
                arrivals.update { it + 1 }
                if (old == null) place(entry.id, chapter)
                else withContext(io) { book.file(chapter).takeIf { it.isFile }?.readLines() }?.takeIf { it.joinToString("\n") != old.second }?.let { lines ->
                    placing.withLock { reading.replaceChapter(entry.id, chapter, OnlineBook.blocks(book.outline.chapters[chapter].name, lines)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _failed.update { it + (key to Missed(e.message ?: "没有取到", (e as? NeedsReader)?.page)) }
            } finally {
                running -= key
            }
        }.also { if (it.isActive) running[key] = it }
    }

    /** 这一章取来时正显示着“还没取来”：换上正文，阅读页不拆。还没读到的不用换，读到时自己会去拿。 */
    private suspend fun place(bookId: String, chapter: Int): Unit = placing.withLock {
        while (true) {
            val open = reading.book.value?.takeIf { it.entry.id == bookId } ?: return
            val source = open.sourceContent.chapters.getOrNull(chapter) ?: return
            if (!source.readTooEarly && !open.content.chapters[chapter].readTooEarly) return
            val blocks = withContext(io) { source.blocks }
            // 换的工夫别处也在换（切繁简、另一章）：没换成就再来。
            if (reading.replaceChapter(bookId, chapter, blocks) != null) return
        }
    }

    // ---------- 整本 ----------

    override fun keep(url: String): File? = (library.fromWeb(url) ?: library.reconnect(url))?.let(library::online)?.folder

    override suspend fun complete(url: String): Job? = withContext(io) { library.fromWeb(url) }?.let { shelf.refresh(it, updated = "整本取好了，没有网也能读") }

    private companion object {
        const val SETTLE_MS = 400L
    }
}
