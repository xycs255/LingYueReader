package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.web.WebClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 一个书源的体检：做过的几步；[done] 是做完了。 */
data class SourceCheck(val steps: List<WebClient.Step> = emptyList(), val done: Boolean = false) {
    /** 做完了才有结论。能取到正文就能读；搜索、分类有一样不行也说一声。 */
    val health: Catalog.Health? get() = if (!done) null else steps.filterNot { it.ok }.let { bad ->
        Catalog.Health(broken = steps.lastOrNull()?.let { it.name == "正文" && it.ok } != true, trouble = bad.joinToString("；") { "${it.name}：${it.note}" })
    }

    /** 复制出去的样子，拿去问人用。 */
    fun text(source: Catalog): String = "${source.name}（${source.url}）\n" + steps.joinToString("\n") { "${if (it.ok) "✓" else "✗"} ${it.name}：${it.note}" }
}

/** 书源体检：一个或一批，几个一起查（各是各的网站）。结果 [keep] 到书源上，下次打开还在。 */
class SourceCheckModel(
    private val scope: CoroutineScope,
    private val check: suspend (Catalog, (List<WebClient.Step>) -> Unit) -> List<WebClient.Step>,
    private val keep: (Map<String, Catalog.Health>) -> Unit,
    private val message: (String?) -> Unit,
) {
    /** 这一批的，按书源 id。 */
    private val _checks = MutableStateFlow<Map<String, SourceCheck>>(emptyMap())
    val checks: StateFlow<Map<String, SourceCheck>> = _checks.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private var job: Job? = null

    fun start(sources: List<Catalog>) {
        if (sources.isEmpty()) return
        job?.cancel()
        _checks.update { it - sources.map(Catalog::id).toSet() }
        _running.value = true
        val mine = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val turns = Semaphore(AT_ONCE)
            sources.map { source ->
                launch {
                    turns.withPermit {
                        fun put(steps: List<WebClient.Step>, done: Boolean) = _checks.update { it + (source.id to SourceCheck(steps, done)) }
                        put(emptyList(), false)
                        put(check(source) { put(it, false) }, true)
                    }
                }
            }
        }
        job = mine
        // 停下的也走到这里：查完了的照样记下。
        mine.invokeOnCompletion {
            if (job !== mine) return@invokeOnCompletion
            _running.value = false
            _checks.update { all -> all.filterValues { it.done } }
            val found = sources.mapNotNull { s -> _checks.value[s.id]?.health?.let { s.id to it } }.toMap()
            // 一批里一个都连不上，多半是手机没有网：不记，免得把好的当成坏的删掉。
            if (found.size > 1 && found.keys.none { id -> _checks.value.getValue(id).steps.any { it.ok } }) message("一个都连不上：先看看手机有没有网，这次不算")
            else keep(found)
        }
        mine.start()
    }

    fun stop() = job?.cancel()

    private companion object {
        const val AT_ONCE = 6
    }
}
