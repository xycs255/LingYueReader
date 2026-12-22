package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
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

/** 搜哪些书源：全部启用的、一个分组，或只搜一个（停用了也搜）。 */
sealed interface SourceScope {
    data object All : SourceScope
    data class Group(val name: String) : SourceScope
    data class One(val id: String) : SourceScope

    fun of(list: List<Catalog>): List<Catalog> = list.filter { c ->
        c.kind == CatalogKind.WEB && c.canSearch && when (this) {
            All -> !c.skipped
            is Group -> !c.skipped && name in c.groups
            is One -> c.id == id
        }
    }

    val key: String get() = when (this) { All -> ""; is Group -> "g:$name"; is One -> "s:$id" }

    companion object {
        fun of(key: String): SourceScope = when { key.startsWith("g:") -> Group(key.drop(2)); key.startsWith("s:") -> One(key.drop(2)); else -> All }
    }
}

/**
 * 一次搜索：[total] 个书源，搜完了 [done] 个，[failed] 是没搜成的（书源 id → 原因）。
 * [more] 是后面还有的书源；[page] 是搜到第几页。
 */
data class SourceSearch(
    val query: String, val total: Int, val done: Int = 0, val books: List<FoundBook> = emptyList(), val failed: List<Pair<String, String>> = emptyList(),
    val stopped: Boolean = false, val page: Int = 1, val more: Set<String> = emptySet(),
) {
    val running: Boolean get() = !stopped && done < total

    /** 又有一个书源搜完了。先按像不像排，一样像的先搜到的在前：后来的不会把正看着的挤走。 */
    fun plus(catalog: Catalog, found: List<RemoteItem.Book>, more: Boolean = false): SourceSearch {
        val all = LinkedHashMap(books.associateBy { it.key })
        found.forEach { b ->
            val key = keyOf(b.title, b.author)
            val hit = FoundBook.Hit(catalog.id, catalog.name, catalog.url, b)
            val old = all[key]
            // 一个书源里同一本列出两次，只留头一次。
            if (old == null) all[key] = FoundBook(key, listOf(hit))
            else if (old.hits.none { it.catalogId == catalog.id }) all[key] = old.copy(hits = old.hits + hit)
        }
        return copy(done = done + 1, books = if (page == 1) all.values.sortedBy { near(it.book) } else all.values.toList(), more = if (more) this.more + catalog.id else this.more)
    }

    /** 只留书名、作者里有这个词的。 */
    fun shown(precise: Boolean): List<FoundBook> = if (precise) books.filter { near(it.book) < FAR } else books

    fun minus(catalog: Catalog, why: String) = copy(done = done + 1, failed = failed + (catalog.id to why))

    private fun near(b: RemoteItem.Book): Int {
        val q = plain(query)
        val title = plain(b.title)
        return when {
            title == q -> 0
            plain(b.author.orEmpty()) == q -> 1
            title.startsWith(q) -> 2
            q in title -> 3
            q in plain(b.author.orEmpty()) -> 3
            else -> FAR
        }
    }

    companion object {
        private const val FAR = 4

        /** 比书名、作者时不管空格、标点和大小写。 */
        internal fun plain(s: String) = s.filter(Char::isLetterOrDigit).lowercase()

        /** 同名同作者的算同一本。 */
        fun keyOf(title: String, author: String?): String = plain(title) + "|" + plain(author.orEmpty())
    }
}

/** 首页的搜索：在读者导入的书源里一起搜。搜到的留到下一次搜。 */
class SourceSearchModel(
    private val scope: CoroutineScope,
    private val search: suspend (Catalog, String, Int) -> RemotePage,
    private val store: CatalogStore,
    private val limitMs: Long = 25_000L,
    /** 只搜一个书源时：可以停下来请读者填验证码，所以不限时。 */
    private val alone: suspend (Catalog, String, Int) -> RemotePage = search,
) {
    private val _state = MutableStateFlow<SourceSearch?>(null)
    val state: StateFlow<SourceSearch?> = _state.asStateFlow()
    private val _history = MutableStateFlow(store.searched)
    /** 搜过的词，新的在前。 */
    val history: StateFlow<List<String>> = _history.asStateFlow()
    private val _within = MutableStateFlow(SourceScope.of(store.searchIn))
    val within: StateFlow<SourceScope> = _within.asStateFlow()
    private val _precise = MutableStateFlow(store.precise)
    val precise: StateFlow<Boolean> = _precise.asStateFlow()
    private var sources: List<Catalog> = emptyList()
    private var job: Job? = null

    fun within(scope: SourceScope) {
        store.searchIn = scope.key
        _within.value = scope
    }

    fun precise(on: Boolean) {
        store.precise = on
        _precise.value = on
    }

    fun forget(word: String? = null) {
        _history.value = if (word == null) emptyList() else _history.value - word
        store.searched = _history.value
    }

    fun start(query: String, sources: List<Catalog>) {
        val word = query.trim()
        if (word.isEmpty()) return
        _history.value = (listOf(word) + _history.value).distinct().take(MOST_HISTORY).also { store.searched = it }
        job?.cancel()
        this.sources = sources
        _state.value = SourceSearch(word, sources.size)
        run(sources, 1)
    }

    /** 滚到底了：还有下一页的书源各取一页，接在后面。 */
    fun more() {
        val now = _state.value ?: return
        if (now.running || now.stopped || now.more.isEmpty()) return
        val some = sources.filter { it.id in now.more }
        _state.value = now.copy(total = some.size, done = 0, page = now.page + 1, more = emptySet())
        run(some, now.page + 1)
    }

    private fun run(sources: List<Catalog>, page: Int) {
        val word = _state.value?.query ?: return
        job = scope.launch {
            val turns = Semaphore(AT_ONCE)
            sources.forEach { source ->
                launch {
                    val change: (SourceSearch) -> SourceSearch = try {
                        val got = turns.withPermit { if (this@SourceSearchModel.sources.size == 1) alone(source, word, page) else withTimeoutOrNull(limitMs) { search(source, word, page) } ?: throw RemoteException("等太久没有回应") };
                        { it.plus(source, got.items.filterIsInstance<RemoteItem.Book>(), more = got.next != null) }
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

    /** 收起结果，回到搜索历史。 */
    fun clear() {
        job?.cancel()
        _state.value = null
    }

    companion object {
        /** 同时搜几个书源：各是各的网站，不会挤到一家。 */
        internal const val AT_ONCE = 16
        private const val MOST_HISTORY = 20
    }
}
