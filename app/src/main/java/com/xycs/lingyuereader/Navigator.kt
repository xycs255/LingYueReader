package com.xycs.lingyuereader

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 返回栈里的一页：[id] 从打开到离开都不变，也不和别的页重复。页面自己的状态（滚动位置、展开收起）按它存；
 * 后台的事做完了要跳转时，靠它认“还是不是发起时的那一页”。
 */
data class NavPage(val id: Long, val screen: Screen)

/**
 * 导航器：返回栈和栈上的所有操作都在这里，不依赖界面。
 *
 * 栈底永远是首页（[HOME]），不会空。在阅读页里跳章这类换了参数、仍认作同一页的（见 [pageKey]），[NavPage.id] 不变；
 * 编辑器换一章、书源换一个文件夹是新的一页。
 *
 * 等后台做完再跳转的，发起时记下 [here]，做完用 [openFrom]、[backFrom]、[replaceFrom]、[restartFrom]：
 * 那一页已经不在最上面（作者返回了、又点进了别处）就不跳，返回假，由调用的地方决定说一声还是算了。
 *
 * 只在主线程上改。
 */
class Navigator(/** 上次存下的各页（见 [SavedStack]），首页不用在里面。 */ restored: List<NavPage> = emptyList()) {

    private var lastId = HOME.id

    private val _pages = MutableStateFlow(listOf(HOME))
    /** 从首页到最上面一页。 */
    val pages: StateFlow<List<NavPage>> = _pages.asStateFlow()

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Shelf))
    /** 同 [pages]，只要各页是什么。 */
    val stack: StateFlow<List<Screen>> = _stack.asStateFlow()

    /** 最上面一页。 */
    val top: NavPage get() = _pages.value.last()

    /** 现在这一页的 id，见类说明。 */
    val here: Long get() = top.id

    init {
        val seen = hashSetOf(HOME.id)
        val kept = restored.filter { it.screen != Screen.Shelf && it.id > HOME.id && seen.add(it.id) }
        lastId = kept.maxOfOrNull { it.id } ?: HOME.id
        // 阅读页换新 id：它总按存着的进度重新排（应用不在时后台可能还在听书、往后读了），不要界面存的旧页号、旧滚动位置。
        if (kept.isNotEmpty()) set(listOf(HOME) + kept.map { if (it.screen is Screen.Reader) page(it.screen) else it })
    }

    private fun set(pages: List<NavPage>) {
        _pages.value = pages
        _stack.value = pages.map { it.screen }
    }

    private fun page(screen: Screen) = NavPage(++lastId, screen)

    /** 用 [screen] 换掉 [old]：认作同一页的留着 id。 */
    private fun swap(old: NavPage, screen: Screen) = if (screen.pageKey == old.screen.pageKey) old.copy(screen = screen) else page(screen)

    /** 在上面打开一页，返回它的 id。 */
    fun open(screen: Screen): Long = page(screen).also { set(_pages.value + it) }.id

    /** 返回上一页；已经在首页时什么都不做，返回假。 */
    fun back(): Boolean {
        val pages = _pages.value
        if (pages.size <= 1) return false
        set(pages.dropLast(1))
        return true
    }

    /** 换掉最上面一页，不叠加（阅读页跳章、编辑器换章、开书向导建好作品）。首页不能换掉，叠在它上面。 */
    fun replaceTop(screen: Screen): Long {
        val pages = _pages.value
        if (pages.size <= 1) return open(screen)
        return swap(pages.last(), screen).also { set(pages.dropLast(1) + it) }.id
    }

    /** 收起所有页回到首页，再打开 [screen]（给了的话）。原来最上面的认作同一页时留着它的 id，不重放换页动画。 */
    fun restart(screen: Screen? = null): Long {
        set(listOfNotNull(HOME, screen?.let { swap(top, it) }))
        return here
    }

    /** 从搜索结果落到正在读的那本的正文：压在那本阅读页上面的都收起，阅读页换成 [reader]。 */
    fun landInReader(reader: Screen.Reader): Long {
        val pages = _pages.value
        val i = pages.indexOfLast { it.screen is Screen.Reader }
        if (i < 0) return replaceTop(reader)
        return swap(pages[i], reader).also { set(pages.take(i) + it) }.id
    }

    /** 把没有意义了的页（书、作品已经删掉）从栈里拿掉；首页一直在。返回拿掉了几页。 */
    fun removeIf(gone: (Screen) -> Boolean): Int {
        val pages = _pages.value
        val kept = pages.filter { it.screen == Screen.Shelf || !gone(it.screen) }
        if (kept.size != pages.size) set(kept)
        return pages.size - kept.size
    }

    /** [page] 还在最上面。空是不挑页（没有页的地方调用，比如单独摆一个页面的测试）。 */
    fun isHere(page: Long?): Boolean = page == null || page == here

    fun openFrom(page: Long?, screen: Screen): Boolean = isHere(page).also { if (it) open(screen) }

    fun backFrom(page: Long?): Boolean = isHere(page) && back()

    fun replaceFrom(page: Long?, screen: Screen): Boolean = isHere(page).also { if (it) replaceTop(screen) }

    fun restartFrom(page: Long?, screen: Screen? = null): Boolean = isHere(page).also { if (it) restart(screen) }

    companion object {
        /** 栈底的首页。 */
        val HOME = NavPage(0, Screen.Shelf)
    }
}

/**
 * 各块等后台做完再跳转时用得到的那一点导航，由 [AppViewModel] 接上。[page] 是发起时的那一页（见 [here]）：
 * 已经离开了就不动，有 otherwise 就提示这一句，返回假。
 */
interface PageJumps {
    /** 现在最上面是哪一页。 */
    val here: Long
    val top: Screen
    fun isHere(page: Long?): Boolean
    fun openFrom(page: Long?, screen: Screen, otherwise: String? = null): Boolean
    fun backFrom(page: Long?, otherwise: String? = null): Boolean

    /** 收起所有页回到首页，再打开 [screen]（给了的话）。 */
    fun restartFrom(page: Long?, screen: Screen? = null): Boolean
    fun selectTab(tab: HomeTab)
}
