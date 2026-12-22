package com.xycs.lingyuereader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import com.xycs.lingyuereader.NavPage
import com.xycs.lingyuereader.Screen

/**
 * 这段界面在返回栈里的哪一页上（[NavPage.id]）；单独摆的页面（测试）为空。
 * 点了以后要等后台做完再跳转的，拿它调 [com.xycs.lingyuereader.AppViewModel.openFrom] 一类：那时已经离开这一页就不跳。
 */
val LocalPageId = staticCompositionLocalOf<Long?> { null }

/**
 * 返回栈里每一页各有自己的可保存状态和生命周期：
 * - 上面压了别的页、返回回来，列表滚到哪、哪几项展开着、表单里填到一半的字（`rememberSaveable` 存的）都还在；
 *   离开（出了返回栈）就清掉。同一份状态跟着 Activity 一起存，进程被系统杀掉后回来也在；
 * - 一离场（返回、上面压了新页）马上收到 ON_PAUSE，不等换页动画放完：存进度、停计时赶在动画开头；
 *   返回键也马上不归它管，动画没放完就按返回，关的是新的那一页。
 *
 * 阅读页例外，压到下面就不留：它总按存着的进度重新排（中间可能换了字号、翻页方式），留着旧的页号、滚动位置反而会落错地方。
 */
internal class PageStates(private val holder: SaveableStateHolder, private val known: MutableSet<Long>) {

    /** 返回栈现在是这几页：别的页存着的状态都不要了（包括恢复时认不出、去掉了的那几页留下的）。 */
    fun follow(pages: List<NavPage>) {
        val now = pages.mapTo(HashSet()) { it.id }
        (known - now).forEach(holder::removeState)
        known.clear()
        known += now
    }

    /** 画 [page]；[active] 是它在最上面（不是正在离场）。 */
    @Composable
    fun Show(page: NavPage, active: Boolean, content: @Composable () -> Unit) {
        // 写在前面、最后才收：先由下面存好状态，再在这里去掉。
        if (page.screen is Screen.Reader) DisposableEffect(page.id) { onDispose { holder.removeState(page.id) } }
        PageLifecycle(active) {
            holder.SaveableStateProvider(page.id) {
                CompositionLocalProvider(
                    LocalPageId provides page.id,
                    LocalNavigationEventDispatcherOwner provides rememberNavigationEventDispatcherOwner(enabled = active),
                    content = content,
                )
            }
        }
    }
}

@Composable
internal fun rememberPageStates(pages: List<NavPage>): PageStates {
    val holder = rememberSaveableStateHolder()
    // 记着给哪几页存过：进程被杀掉再回来时，返回栈里少了的页，它们的状态也要清掉，不能让后来的页捡到。
    val known = rememberSaveable(saver = listSaver<MutableSet<Long>, Long>({ it.toList() }, { it.toMutableSet() })) { mutableSetOf() }
    val states = remember(holder, known) { PageStates(holder, known) }
    SideEffect { states.follow(pages) }
    return states
}

/** 一页的生命周期：跟着 Activity 走，不在最上面时最多到 STARTED；收掉时到 DESTROYED。 */
private class PageLifecycleOwner(private val parent: Lifecycle) : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    var active = true
        set(value) {
            field = value
            sync()
        }

    private var gone = false

    fun sync() {
        if (gone) return
        val state = parent.currentState
        val next = if (active) state else minOf(state, Lifecycle.State.STARTED)
        // 还没开始过的不能直接到 DESTROYED。
        if (next == Lifecycle.State.DESTROYED && registry.currentState == Lifecycle.State.INITIALIZED) return
        if (next != registry.currentState && next != Lifecycle.State.INITIALIZED) registry.currentState = next
    }

    fun destroy() {
        if (gone) return
        gone = true
        if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
    }
}

@Composable
private fun PageLifecycle(active: Boolean, content: @Composable () -> Unit) {
    val parent = LocalLifecycleOwner.current.lifecycle
    val owner = remember(parent) { PageLifecycleOwner(parent).also { it.sync() } }
    DisposableEffect(parent, owner) {
        val observer = LifecycleEventObserver { _, _ -> owner.sync() }
        parent.addObserver(observer)
        onDispose {
            parent.removeObserver(observer)
            owner.destroy()
        }
    }
    SideEffect { if (owner.active != active) owner.active = active }
    CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
}
