package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookParser
import com.xycs.lingyuereader.data.SearchHit
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 在哪里搜。[hitsPerBook] 是一本书最多列多少处：书架按书分组，一本列太多反而难找。 */
enum class SearchScope(val label: String, val hitsPerBook: Int) { Book("本书", 300), Shelf("书架", 20) }

/** 一本书里的命中；[more] 表示后面还有，没列出来。 */
data class BookHits(val entry: BookEntry, val hits: List<SearchHit>, val more: Boolean)

/** 一个范围里的一次搜索：词、结果、进度一起更新，不会短暂误报“没有找到”。本书就是只有一本的书架。 */
data class SearchResult(
    val query: String = "",
    /** 有命中的书，边搜边接在后面。 */
    val books: List<BookHits> = emptyList(),
    /** 已搜完几本、一共几本。 */
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
) {
    val running: Boolean get() = done < total
    val found: Int get() = books.sumOf { it.hits.size }
}

/** 搜索页的状态：正看着哪个范围，两个范围各自的结果。 */
data class SearchState(val scope: SearchScope, private val results: Map<SearchScope, SearchResult> = emptyMap()) {
    val shown: SearchResult get() = of(scope)
    fun of(scope: SearchScope): SearchResult = results[scope] ?: SearchResult()
    internal fun with(scope: SearchScope, result: SearchResult) = copy(results = results + (scope to result))
}

/**
 * 一页搜索：在“本书”或“书架”里找一个词，两个范围走同一条路，各留各的结果。
 *
 * [bookId] 是正在读的那本；从书架进来没有，就只搜书架。[books] 给出书架上现在的书，[content] 取一本书的正文（在 [worker] 上调用）。
 * 状态只在 [coroutines] 的线程（主线程）上改；停掉的搜索不会再写状态，旧结果盖不了新结果。
 */
class BookSearch(
    val bookId: String?,
    private val coroutines: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val books: () -> List<BookEntry>,
    private val content: (BookEntry) -> BookContent,
) {
    private val _state = MutableStateFlow(SearchState(if (bookId != null) SearchScope.Book else SearchScope.Shelf))
    val state: StateFlow<SearchState> = _state.asStateFlow()

    /** 一个范围这次要搜的书（开搜时定下，中途书架变了也不乱）、读不出来的有几本、在跑的协程。 */
    private class Run(val books: List<BookEntry>) {
        var failed = 0
        var job: Job? = null
    }

    private val runs = mutableMapOf<SearchScope, Run>()

    /** 在正看着的范围里搜 [text]；同一个词再按一次也重搜（出错了重试）。空的就清掉。 */
    fun submit(text: String) {
        val query = text.trim()
        dropOthers(query)
        start(_state.value.scope, query)
    }

    /** 换到 [scope]，带着输入框里的 [text] 直接搜；这个范围已经搜过（或正在搜）同一个词就只换过去看。 */
    fun select(scope: SearchScope, text: String) {
        if (scope == SearchScope.Book && bookId == null) return
        _state.update { it.copy(scope = scope) }
        val query = text.trim()
        if (query.isEmpty()) return
        dropOthers(query)
        val had = _state.value.shown
        if (had.query != query || had.error != null) start(scope, query)
    }

    /** 离开这一页（返回，或上面压了别的页）：停掉在跑的搜索，已经搜出来的留着。 */
    fun stop() = runs.values.forEach { it.job?.cancel() }

    /** 回到这一页：没搜完的从停下的那本接着搜。 */
    fun resume() = runs.forEach { (scope, run) -> if (_state.value.of(scope).running && run.job?.isActive != true) launch(scope, run) }

    /** [id] 这本书的正文换过了，搜出来的章段号不再作数：搜到它的范围从头搜，回到这一页（[resume]）时开始。 */
    fun contentChanged(id: String) {
        val shelf = books().associateBy { it.id }
        runs.filterValues { run -> run.books.any { it.id == id } }.forEach { (scope, run) ->
            run.job?.cancel()
            val again = Run(run.books.mapNotNull { shelf[it.id] })
            runs[scope] = again
            _state.update { it.with(scope, SearchResult(it.of(scope).query, total = again.books.size)) }
        }
    }

    /** 换了词：另一个范围还在搜旧词的不搜了，搜到一半的也不留（切过去会按新词搜）。 */
    private fun dropOthers(query: String) {
        SearchScope.entries.filter { it != _state.value.scope }.forEach { scope ->
            val had = _state.value.of(scope)
            if (had.running && had.query != query) start(scope, "")
        }
    }

    private fun start(scope: SearchScope, query: String) {
        runs.remove(scope)?.job?.cancel()
        val targets = when {
            query.isEmpty() -> emptyList()
            scope == SearchScope.Book -> books().filter { it.id == bookId }
            // 整本都是图的（漫画、PDF）没有字可搜。
            else -> books().filterNot { it.format.imageOnly }
        }
        val missing = query.isNotEmpty() && scope == SearchScope.Book && targets.isEmpty()
        _state.update {
            it.with(scope, SearchResult(query, total = targets.size, error = if (missing) "这本书已不在书架上。" else null))
        }
        if (targets.isNotEmpty()) Run(targets).let { runs[scope] = it; launch(scope, it) }
    }

    private fun launch(scope: SearchScope, run: Run) {
        val query = _state.value.of(scope).query
        run.job = coroutines.launch {
            // 从搜完的下一本起：离开过这一页的接着搜，不从头来。
            for (i in _state.value.of(scope).done until run.books.size) {
                val entry = run.books[i]
                // 多要一处，好知道后面还有没有。读不出来的书记一笔、跳过，不耽误别的书。
                val found = withContext(worker) {
                    val job = currentCoroutineContext().job
                    runCatching { BookParser.search(content(entry), query, scope.hitsPerBook + 1) { job.isActive } }.getOrNull()
                }
                if (found == null) run.failed++
                _state.update { state ->
                    val had = state.of(scope)
                    state.with(
                        scope,
                        had.copy(
                            books = if (found.isNullOrEmpty()) had.books
                            else had.books + BookHits(entry, found.take(scope.hitsPerBook), found.size > scope.hitsPerBook),
                            done = i + 1,
                            error = if (run.failed == run.books.size) "书的正文没读出来，请再试一次。" else null,
                        ),
                    )
                }
            }
        }
    }
}

/** 返回栈里每一页搜索各自的词和结果（见 [BookSearch]）。[content] 取一本书的正文，[stack] 是返回栈。 */
class SearchPages(
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val shelf: ShelfModel,
    private val stack: StateFlow<List<Screen>>,
    private val content: (BookEntry) -> BookContent,
) {
    private val searches = mutableMapOf<Screen.Search, BookSearch>()

    /** [page] 这一页搜索。 */
    fun on(page: Screen.Search): BookSearch = searches.getOrPut(page) {
        BookSearch(page.bookId, scope, worker, books = { shelf.books.value }, content = content)
            .also { if (page.query.isNotBlank()) it.begin(page) }
    }

    /** 带着词进来的搜索页一打开就搜；书架还没读出来（进程被杀掉后回到这一页）就等读出来再搜。 */
    private fun BookSearch.begin(page: Screen.Search) {
        fun go() = if (page.wide) select(SearchScope.Shelf, page.query) else submit(page.query)
        if (shelf.loaded.value) go()
        else scope.launch {
            shelf.loaded.first { it }
            if (page in stack.value) go()
        }
    }

    /** 这一页存成什么（见 [SavedStack]）：记下搜的词、看着哪一边，回来在本机重搜一遍。 */
    fun toSave(page: Screen.Search): Screen.Search = searches[page]?.state?.value?.let { st ->
        page.copy(query = st.shown.query, wide = page.bookId != null && st.scope == SearchScope.Shelf)
    } ?: page

    /** 离开搜索页就停下在跑的搜索：上面压着别的页的先停着，返回时接着搜；出了返回栈的不要了。 */
    fun follow(stack: List<Screen>) {
        searches.keys.filterNot { it in stack }.forEach { searches.remove(it)?.stop() }
        searches.forEach { (page, search) -> if (page == stack.last()) search.resume() else search.stop() }
    }

    /** [id] 这本书的正文换过了：搜到它的都从头搜，正看着的那一页现在就搜。 */
    fun contentChanged(id: String) {
        searches.forEach { (page, search) ->
            search.contentChanged(id)
            if (page == stack.value.last()) search.resume()
        }
    }
}
