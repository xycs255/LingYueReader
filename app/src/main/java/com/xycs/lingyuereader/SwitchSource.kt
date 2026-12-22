package com.xycs.lingyuereader

import android.net.Uri
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.ChapterMatch
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import com.xycs.lingyuereader.remote.web.WebClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** 给一本书找别的书源：[total] 个里找了 [done] 个；[moving] 是正在换到哪一个（书的地址）。 */
data class SourceSwitch(
    val bookId: String, val total: Int, val done: Int = 0, val found: List<Found> = emptyList(), val anyAuthor: Boolean = false, val moving: String? = null, val stopped: Boolean = false,
) {
    data class Found(val catalogId: String, val source: String, val book: RemoteItem.Book, val sameAuthor: Boolean) {
        val url: String get() = book.files.first().url
    }

    val running: Boolean get() = !stopped && done < total
    /** 作者对不上的先不列：同名的书很多。 */
    val shown: List<Found> get() = found.filter { anyAuthor || it.sameAuthor }.sortedBy { !it.sameAuthor }
    val hidden: Int get() = if (anyAuthor) 0 else found.count { !it.sameAuthor }
}

/**
 * 换源：在启用的书源里按书名找同一本，挑一个换过去。先取来新书源的目录和正读着的那一章，都成了才换；
 * 有一步不成，书还是原来那本。进度、批注、分组跟着走（见 [Library.switchSource]）。
 */
class SwitchSourceModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val web: WebClient,
    private val library: Library,
    private val temp: File,
    private val sources: () -> List<Catalog>,
    private val search: suspend (Catalog, String, Int) -> RemotePage,
    /** 换好了：书架重读，打开着的换上新目录。 */
    private val moved: suspend (BookEntry) -> Unit,
    private val message: (String?) -> Unit,
) {
    private val _state = MutableStateFlow<SourceSwitch?>(null)
    val state: StateFlow<SourceSwitch?> = _state.asStateFlow()
    private var job: Job? = null

    fun find(entry: BookEntry, again: Boolean = false) {
        if (!again && _state.value?.bookId == entry.id) return
        job?.cancel()
        val all = SourceScope.All.of(sources())
        _state.value = SourceSwitch(entry.id, all.size)
        val title = SourceSearch.plain(entry.title)
        val author = SourceSearch.plain(entry.author.orEmpty())
        job = scope.launch {
            val turns = Semaphore(SourceSearchModel.AT_ONCE)
            all.forEach { source ->
                launch {
                    val found = try {
                        turns.withPermit { withTimeoutOrNull(LIMIT_MS) { search(source, entry.title, 1) } }?.items.orEmpty().filterIsInstance<RemoteItem.Book>()
                            .filter { SourceSearch.plain(it.title) == title }
                            .map { b -> SourceSwitch.Found(source.id, source.name, b, SourceSearch.plain(b.author.orEmpty()).let { it.isEmpty() || author.isEmpty() || it == author }) }
                            .sortedBy { !it.sameAuthor }.distinctBy { it.sameAuthor }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 找不找得到都只是少一个可换的，不一个个报。
                        emptyList()
                    }
                    _state.update { it?.copy(done = it.done + 1, found = it.found + found) }
                }
            }
        }
    }

    fun anyAuthor(on: Boolean) = _state.update { it?.copy(anyAuthor = on) }

    fun stop() {
        job?.cancel()
        _state.update { it?.copy(stopped = true) }
    }

    fun clear() {
        if (_state.value?.moving != null) return
        job?.cancel()
        _state.value = null
    }

    /** 换到 [to]；换好了 [done]。 */
    fun move(entry: BookEntry, to: SourceSwitch.Found, done: () -> Unit) {
        if (_state.value?.moving != null) return
        stop()
        _state.update { it?.copy(moving = to.url) }
        scope.launch {
            val ready = File(temp, "switch-${entry.id}")
            try {
                val now = withContext(io) {
                    val catalog = sources().firstOrNull { it.id == to.catalogId } ?: throw RemoteException("这个书源已经删除")
                    val outline = web.begin(catalog, to.url)
                    val match = ChapterMatch(library.content(entry).chapters.map { it.title }, outline.chapters.map { it.name })
                    val at = library.chapterAt(entry)
                    ready.deleteRecursively()
                    check(ready.mkdirs()) { "没有地方放章节" }
                    try {
                        web.chapter(catalog, outline, match.near(at), ready, hurry = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        throw RemoteException("这个书源取不到你读到的这一章（${e.message}）")
                    }
                    // 后面画过线、加过书签的几章也先取来：正文在，才找得回原处。
                    val marks = runCatching { library.marks(entry.id) }.getOrNull()
                    (marks?.notes?.map { it.chapterIndex }.orEmpty() + marks?.bookmarks?.map { it.chapterIndex }.orEmpty()).filter { it > at }.distinct().take(MOST_MARKED).forEach {
                        try { web.chapter(catalog, outline, match.near(it), ready, hurry = true) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    }
                    library.switchSource(entry, Library.Picked(Uri.parse(to.url), to.book.files.first().name), ready) { a, b -> ChapterMatch(a, b) }
                }
                moved(now)
                _state.value = null
                message("已换到“${to.source}”，共 ${now.chapterCount} 章")
                done()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没换成：${e.message ?: "出错了"}")
            } finally {
                withContext(kotlinx.coroutines.NonCancellable + io) { ready.deleteRecursively() }
                _state.update { it?.copy(moving = null) }
            }
        }
    }

    private companion object {
        const val LIMIT_MS = 25_000L
        const val MOST_MARKED = 12
    }
}
