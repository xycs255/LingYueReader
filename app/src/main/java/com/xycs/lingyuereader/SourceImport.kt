package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.web.WebSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 导入时认出来的书源，[picked] 是要添加的那些（第几个）。 */
data class SourceImport(val items: List<Item>, val picked: Set<Int>) {
    /** [old] 是已经有的同一个书源。 */
    data class Item(val found: WebSource.Found, val old: Catalog?) {
        val state: State get() = when {
            old == null -> State.NEW
            // 书源没写什么时候改的，就当有更新：多换一次不碍事。
            found.updatedAt == 0L || found.updatedAt > old.updatedAt -> State.UPDATED
            else -> State.SAME
        }
    }

    enum class State(val label: String) { NEW("新的"), UPDATED("有更新"), SAME("已有") }

    val usable: List<Int> get() = items.indices.filter { items[it].found.problem == null }
}

/**
 * 导入“阅读”格式的书源：粘贴的内容、文件，或读者自己填的链接（用过的记着，下次点一下就更新）。
 * 认出来的先列给读者看，点“添加”才加上。
 */
class SourceImportModel(
    private val scope: CoroutineScope,
    private val worker: CoroutineDispatcher,
    private val fetch: suspend (String) -> String,
    private val current: () -> List<Catalog>,
    private val store: CatalogStore,
    private val add: suspend (List<SourceImport.Item>) -> Unit,
    private val message: (String?) -> Unit,
) {
    private val _state = MutableStateFlow<SourceImport?>(null)
    val state: StateFlow<SourceImport?> = _state.asStateFlow()
    /** 正在取链接、读文件，或正在添加。 */
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    private val _links = MutableStateFlow(store.links)
    val links: StateFlow<List<String>> = _links.asStateFlow()
    private var job: Job? = null

    /** 从别的应用、网页点“一键导入”带进来的链接，等读者在导入页上确认。 */
    private val _offered = MutableStateFlow<String?>(null)
    val offered: StateFlow<String?> = _offered.asStateFlow()

    fun offer(link: String?) {
        _offered.value = link
    }

    fun read(text: suspend () -> String) = work {
        val given = text()
        val links = withContext(worker) { WebSource.links(given) }
        val found = LinkedHashMap<String, WebSource.Found>()
        suspend fun take(t: String) = withContext(worker) { WebSource.read(t) }.forEach { found[it.origin] = it }
        if (links.isEmpty()) take(given) else {
            for (link in links.take(MOST_LINKS)) {
                val got = fetch(link)
                val more = withContext(worker) { WebSource.more(got) }
                if (more.isEmpty()) take(got) else more.take(MOST_LINKS).forEach { take(fetch(it)) }
            }
            // 能读出来的才记着。
            _links.value = (links + _links.value).distinct().take(MOST_LINKS).also { store.links = it }
        }
        val have = current().filter { it.kind == CatalogKind.WEB }
        val byOrigin = have.filter { it.origin.isNotEmpty() }.associateBy { it.origin }
        val items = found.values.map { f -> SourceImport.Item(f, byOrigin[f.origin] ?: have.firstOrNull { it.origin.isEmpty() && it.url == f.url && it.name == f.name }) }
        val import = SourceImport(items, emptySet())
        _state.value = import.copy(picked = import.usable.filterTo(HashSet()) { items[it].state != SourceImport.State.SAME })
    }

    fun forget(link: String) {
        _links.value = (_links.value - link).also { store.links = it }
    }

    fun pick(index: Int) = _state.update { it?.copy(picked = if (index in it.picked) it.picked - index else it.picked + index) }

    fun pickAll(all: Boolean) = _state.update { it?.copy(picked = if (all) it.usable.toSet() else emptySet()) }

    /** 添加勾上的；加好了 [done]。 */
    fun confirm(done: () -> Unit) {
        val import = _state.value?.takeIf { it.picked.isNotEmpty() && store.webAgreed } ?: return
        work {
            add(import.picked.sorted().map { import.items[it] })
            _state.value = null
            message("已添加 ${import.picked.size} 个书源")
            done()
        }
    }

    /** 不要这些了（离开导入页，或换一份）。 */
    fun clear() {
        job?.cancel()
        _busy.value = false
        _state.value = null
    }

    private fun work(block: suspend () -> Unit) {
        job?.cancel()
        _busy.value = true
        val mine = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(e.message ?: "读不出书源")
            }
        }
        job = mine
        mine.invokeOnCompletion { if (job === mine) _busy.value = false }
        mine.start()
    }

    private companion object {
        const val MOST_LINKS = 30
    }
}
