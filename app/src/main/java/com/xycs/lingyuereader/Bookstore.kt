package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.web.NeedsReader
import com.xycs.lingyuereader.remote.web.WebCategory
import com.xycs.lingyuereader.remote.web.WebClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 书城：正看着哪个书源的哪个分类，和已经取来的书。[error] 是没取成的原因（已经有书时是下一页没取成）。 */
data class Bookstore(
    val sourceId: String,
    val categories: List<WebCategory> = emptyList(),
    val at: WebCategory? = null,
    val books: List<RemoteItem.Book> = emptyList(),
    /** 取到第几页了，后面还有没有。 */
    val page: Int = 0,
    val more: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
    /** 要读者亲自去网站上看一眼才行：哪一页。 */
    val verify: String? = null,
)

/** 书城里的书都来自读者自己导入的书源：书源写了哪些分类就显示哪些，灵阅不挑、不排。 */
class BookstoreModel(private val scope: CoroutineScope, private val web: WebClient, private val list: StateFlow<List<Catalog>>, private val store: CatalogStore) {
    private val _state = MutableStateFlow<Bookstore?>(null)
    val state: StateFlow<Bookstore?> = _state.asStateFlow()
    private var job: Job? = null

    /** 有分类可看的书源。 */
    fun sources(list: List<Catalog>): List<Catalog> = list.filter { it.kind == CatalogKind.WEB && !it.skipped && it.canExplore }

    /** 进书城：接着看上次那个书源；它不在了就看头一个。 */
    fun enter() {
        val all = sources(list.value)
        val now = _state.value
        if (now != null && all.any { it.id == now.sourceId } && (now.books.isNotEmpty() || now.loading)) return
        val source = all.firstOrNull { it.id == store.store } ?: all.firstOrNull()
        if (source == null) { job?.cancel(); _state.value = null } else open(source.id)
    }

    fun open(sourceId: String) {
        store.store = sourceId
        _state.value = Bookstore(sourceId, loading = true)
        load { source ->
            val all = web.categories(source)
            _state.update { it?.copy(categories = all, at = all.firstOrNull { c -> c.url.isNotEmpty() }) }
            next(source)
        }
    }

    fun pick(category: WebCategory) {
        _state.update { it?.copy(at = category, books = emptyList(), page = 0, more = false, loading = true, error = null, verify = null) }
        load(::next)
    }

    /** 滚到底了：取下一页。没取成的要读者点重试（[retry]）才再取。 */
    fun more() {
        val now = _state.value ?: return
        if (now.loading || !now.more || now.error != null) return
        _state.value = now.copy(loading = true)
        load(::next)
    }

    fun retry() {
        val now = _state.value ?: return
        if (now.at == null) return open(now.sourceId)
        _state.value = now.copy(loading = true, error = null, verify = null)
        load(::next)
    }

    fun refresh() {
        val now = _state.value ?: return
        now.at?.let(::pick) ?: open(now.sourceId)
    }

    private suspend fun next(source: Catalog) {
        val now = _state.value ?: return
        val at = now.at ?: return _state.update { it?.copy(error = "这个书源没有读出分类：网站可能改版了") }.let {}
        val got = web.explore(source, at, now.page + 1)
        _state.update { s ->
            s?.copy(books = (s.books + got.items.filterIsInstance<RemoteItem.Book>()).distinctBy { it.key }, page = s.page + 1, more = got.next != null)
        }
    }

    private fun load(work: suspend (Catalog) -> Unit) {
        job?.cancel()
        job = scope.launch {
            try {
                val source = list.value.firstOrNull { it.id == _state.value?.sourceId } ?: return@launch
                work(source)
                _state.update { it?.copy(loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it?.copy(loading = false, error = e.message ?: "打不开", verify = (e as? NeedsReader)?.page) }
            }
        }
    }
}
