package com.xycs.lingyuereader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import com.xycs.lingyuereader.AppViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Snackbar
import top.yukonga.miuix.kmp.basic.SnackbarData
import top.yukonga.miuix.kmp.basic.SnackbarDuration
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarHostState
import top.yukonga.miuix.kmp.basic.SnackbarResult

/**
 * 全应用唯一的提示条队列。[post] 一发就进 [host] 排队，当前显示着的那一页马上显示，不等哪一页来“取”。
 *
 * 以前是一个“最近一条”的状态，由各页自己取了再显示：没有取的页面（统计、AI 设置等）收不到；
 * 在那些页面上发的提示留着，等翻到别的会取的页面才冒出来，串到别的页面上；切页动画里离场的页面也会抢先取走。
 *
 * 页面自己弹的提示（带“撤销”的那种）也用这一个宿主（见 [rememberAppMessages]），在页面的协程里弹：
 * 离开那一页，协程取消，提示跟着收起，不会带到下一页。
 *
 * [post] 发的提示也跟着页面走（[pageChanged]）：已经在上一页画出来过的，换页时收起，不带到下一页；
 * 还没画出来就换了页的（发完马上返回这种），在新的那一页显示。
 */
class AppMessages(private val scope: CoroutineScope) {
    val host = AppSnackbar(onShown = ::shown)

    private val _last = MutableStateFlow<String?>(null)

    /** 最近发出的一句（测试、排查用；显示走 [host]）。 */
    val last: StateFlow<String?> = _last.asStateFlow()

    /** 还在排队、显示着的提示；[page] 是它在哪一页上画出来过（还没画过是 null）。 */
    private class Posted(val text: String, val job: Job) {
        var page: Any? = null
    }

    private val posted = ArrayList<Posted>()

    /** 正显示着的那一页（应用根部告诉的，见 [pageChanged]）。只在主线程读写。 */
    private var page: Any? = null

    fun post(text: String) {
        _last.value = text
        val job = scope.launch(Dispatchers.Main.immediate) {
            // 同一句正显示着就不再叠一条（比如连着两次存盘失败）。
            if (host.newestSnackbarData()?.visuals?.message == text) return@launch
            host.showSnackbar(text)
        }
        synchronized(posted) {
            posted.removeAll { !it.job.isActive }
            if (job.isActive) posted += Posted(text, job)
        }
    }

    /** 一条提示在当前页上画出来了（[AppSnackbarHost] 画的时候调）。 */
    private fun shown(data: SnackbarData) {
        val now = page ?: return
        synchronized(posted) {
            posted.firstOrNull { it.page == null && it.text == data.visuals.message && it.job.isActive }?.page = now
        }
    }

    /**
     * 显示着的页面换成了 [now]（应用根部每次组合完调，同一页重复调没关系）。
     * 在别的页上画出来过的提示收起、不再排队；还没画出来的留着，在 [now] 上显示。
     */
    fun pageChanged(now: Any) {
        if (page == now) return
        page = now
        val stale = synchronized(posted) {
            posted.filter { it.page != null && it.page != now }.also { posted.removeAll(it.toSet()) }
        }
        stale.forEach { it.job.cancel() }
    }

    /** 清掉 [last]：测试要看“之后没再提示”时先清一下。 */
    fun clearLast() {
        _last.value = null
    }
}

/**
 * 提示条宿主：包着 miuix 的 [SnackbarHostState]，另外记着有没有提示在排队或显示（[active]）。
 * miuix 的提示条位置是一个列表，没有提示时也在页面上占一个可滚动的节点；没有提示时就不摆它，
 * 页面的无障碍结构和以前没有提示条的页面一样（只有页面自己的列表可滚）。
 */
@Stable
class AppSnackbar(private val onShown: (SnackbarData) -> Unit = {}) {
    internal val state = SnackbarHostState()

    private var showing by mutableIntStateOf(0)

    /** 有提示在排队或显示。 */
    val active: Boolean get() = showing > 0

    /** 同 [SnackbarHostState.showSnackbar]：排上队、显示完（或被点掉）才返回。 */
    suspend fun showSnackbar(
        message: String,
        actionLabel: String? = null,
        withDismissAction: Boolean = false,
        duration: SnackbarDuration = SnackbarDuration.Short,
    ): SnackbarResult {
        // 个别调用方（测试）不在主线程：加减放在锁里，不丢一次。
        synchronized(this) { showing += 1 }
        try {
            return state.showSnackbar(message, actionLabel, withDismissAction, duration)
        } finally {
            synchronized(this) { showing -= 1 }
        }
    }

    /** 最新的一条（正显示着或排在最后）。 */
    suspend fun newestSnackbarData(): SnackbarData? = state.newestSnackbarData()

    /** 最早的一条。 */
    suspend fun oldestSnackbarData(): SnackbarData? = state.oldestSnackbarData()

    /** [data] 画到了页面上。 */
    internal fun shown(data: SnackbarData) = onShown(data)
}

/** 根部提供的那一个提示条宿主（[AppMessages.host]）；单独摆一个页面（测试）时没有。 */
val LocalAppSnackbar = staticCompositionLocalOf<AppSnackbar?> { null }

/**
 * 这一层还能不能画提示条：只有正在显示的那一页（切页动画里进场的那一页、首页当前的标签）、
 * 最外层的页面骨架画，嵌在里面的骨架、离场的页面都不画，同一句不会出现两遍。
 */
private val LocalSnackbarSlot = compositionLocalOf { true }

/** 给下面的页面提供 [messages] 的宿主（应用根部用）。 */
@Composable
fun ProvideAppMessages(messages: AppMessages, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppSnackbar provides messages.host, content = content)
}

/** 页面要自己弹提示（“撤销”这类）时用的宿主：根部那一个；单独摆的页面用 ViewModel 的。 */
@Composable
fun rememberAppMessages(vm: AppViewModel): AppSnackbar = LocalAppSnackbar.current ?: vm.messages.host

/** [active] 为假（离场的页面、首页没显示的标签）时，里面的页面都不画提示条。 */
@Composable
fun SnackbarSlot(active: Boolean, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSnackbarSlot provides (active && LocalSnackbarSlot.current), content = content)
}

/**
 * 页面骨架的提示条位置：轮到这一层画、又有提示时画 [host]（默认是根部那一个）。
 * 最后一条显示完再留一会儿，让它的收起动画放完。
 */
@Composable
fun AppSnackbarHost(host: AppSnackbar? = LocalAppSnackbar.current, modifier: Modifier = Modifier) {
    if (host == null || !LocalSnackbarSlot.current) return
    val active = host.active
    var lingering by remember { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) {
            lingering = true
        } else if (lingering) {
            delay(SNACKBAR_LINGER_MILLIS)
            lingering = false
        }
    }
    if (active || lingering) {
        SnackbarHost(host.state, modifier = modifier) { data ->
            Snackbar(data)
            SideEffect { host.shown(data) }
        }
    }
}

/** 提示条收起后宿主再留多久（收起动画的时长以内）。 */
private const val SNACKBAR_LINGER_MILLIS = 600L

/** 页面骨架的内容：里面再有骨架，不再画提示条。 */
@Composable
fun SnackbarClaimed(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSnackbarSlot provides false, content = content)
}
