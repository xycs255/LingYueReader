package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** 一起搜搜到的一本书：同名同作者的合成一条，[hits] 是哪几个书源有它，先搜到的在前。 */
data class FoundBook(val key: String, val hits: List<Hit>) {
    data class Hit(val catalogId: String, val source: String, val site: String, val book: RemoteItem.Book)

    val book: RemoteItem.Book get() = hits.first().book
}

/** 一次一起搜：[total] 个书源，搜完了 [done] 个，[failed] 是没搜成的（书源名 → 原因）。 */
data class SourceSearch(val query: String, val total: Int, val done: Int = 0, val books: List<FoundBook> = emptyList(), val failed: List<Pair<String, String>> = emptyList(), val stopped: Boolean = false) {
    val running: Boolean get() = !stopped && done < total

    /** 又有一个书源搜完了。先按像不像排，一样像的先搜到的在前：后来的不会把正看着的挤走。 */
    fun plus(catalog: Catalog, found: List<RemoteItem.Book>): SourceSearch {
        val all = LinkedHashMap(books.associateBy { it.key })
        found.forEach { b ->
            val key = plain(b.title) + "|" + plain(b.author.orEmpty())
            val hit = FoundBook.Hit(catalog.id, catalog.name, catalog.url, b)
            val old = all[key]
            // 一个书源里同一本列出两次，只留头一次。
            if (old == null) all[key] = FoundBook(key, listOf(hit))
            else if (old.hits.none { it.catalogId == catalog.id }) all[key] = old.copy(hits = old.hits + hit)
        }
        return copy(done = done + 1, books = all.values.sortedBy { near(it.book) })
    }

    fun minus(catalog: Catalog, why: String) = copy(done = done + 1, failed = failed + (catalog.name to why))

    private fun near(b: RemoteItem.Book): Int {
        val q = plain(query)
        val title = plain(b.title)
        return when {
            title == q -> 0
            plain(b.author.orEmpty()) == q -> 1
            title.startsWith(q) -> 2
            q in title -> 3
            else -> 4
        }
    }

    private companion object {
        /** 比书名、作者时不管空格、标点和大小写。 */
        fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()
    }
}

/** 在读者导入的几个网页书源里一起搜（书源可以不参加，见 [Catalog.skipped]）。搜到的留到下一次搜。 */
class SourceSearchModel(private val scope: CoroutineScope, private val search: suspend (Catalog, String) -> RemotePage, private val limitMs: Long = 25_000L) {
    private val _state = MutableStateFlow<SourceSearch?>(null)
    val state: StateFlow<SourceSearch?> = _state.asStateFlow()
    private var job: Job? = null

    fun start(query: String, sources: List<Catalog>) {
        val word = query.trim()
        if (word.isEmpty() || sources.isEmpty()) return
        job?.cancel()
        _state.value = SourceSearch(word, sources.size)
        job = scope.launch {
            val turns = Semaphore(AT_ONCE)
            sources.forEach { source ->
                launch {
                    val change: (SourceSearch) -> SourceSearch = try {
                        val books = turns.withPermit { withTimeoutOrNull(limitMs) { search(source, word) } ?: throw RemoteException("等太久没有回应") }
                            .items.filterIsInstance<RemoteItem.Book>().take(MOST_EACH);
                        { it.plus(source, books) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        { it.minus(source, e.message ?: "没搜成") }
                    }
                    _state.update { it?.let(change) }
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        _state.update { it?.copy(stopped = true) }
    }

    private companion object {
        /** 同时搜几个书源。 */
        const val AT_ONCE = 8
        const val MOST_EACH = 30
    }
}
