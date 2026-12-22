package com.xycs.lingyuereader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导航器：返回栈的每种操作，和“发起时的那一页还在不在最上面”。 */
class NavigatorTest {
    private val nav = Navigator()
    private val screens get() = nav.stack.value

    @Test
    fun startsAtHomeAndNeverGoesBelowIt() {
        assertEquals(listOf(Screen.Shelf), screens)
        assertFalse(nav.back())
        assertEquals(Navigator.HOME, nav.top)
        nav.replaceTop(Screen.Theme)
        assertEquals("首页不能换掉", listOf(Screen.Shelf, Screen.Theme), screens)
        nav.removeIf { true }
        assertEquals(listOf(Screen.Shelf), screens)
    }

    @Test
    fun everyOpenedPageHasItsOwnId() {
        val first = nav.open(Screen.Detail("渡灯"))
        val second = nav.open(Screen.Detail("渡灯"))
        assertNotEquals("同一样的页开两次也是两页", first, second)
        assertTrue(nav.back())
        assertEquals(first, nav.here)
        assertNotEquals("关掉的 id 不再给别的页用", second, nav.open(Screen.Theme))
        assertEquals("两份列表说的是同一件事", nav.pages.value.map { it.screen }, screens)
    }

    @Test
    fun turningChaptersInTheReaderKeepsThePageButAnotherChapterInTheEditorIsANewOne() {
        val reader = nav.open(Screen.Reader("渡灯"))
        assertEquals(reader, nav.replaceTop(Screen.Reader("渡灯", 3)))
        assertEquals(3, (screens.last() as Screen.Reader).chapterIndex)
        nav.back()
        val editor = nav.open(Screen.Editor("w", "一"))
        assertEquals("同一章换了参数还是这一页", editor, nav.replaceTop(Screen.Editor("w", "一", check = true)))
        assertNotEquals(editor, nav.replaceTop(Screen.Editor("w", "二")))
        assertEquals(2, screens.size)
    }

    @Test
    fun landingFromSearchClosesWhatIsAboveTheReader() {
        nav.open(Screen.Detail("渡灯"))
        val reader = nav.open(Screen.Reader("渡灯"))
        nav.open(Screen.Search("渡灯"))
        nav.open(Screen.Detail("渡灯"))
        val target = Screen.Reader("渡灯", 5, 2, highlight = true)
        assertEquals("还是原来那张阅读页", reader, nav.landInReader(target))
        assertEquals(listOf(Screen.Shelf, Screen.Detail("渡灯"), target), screens)
    }

    @Test
    fun restartKeepsTheIdOfTheSameKindOfPage() {
        nav.open(Screen.Detail("渡灯"))
        val reader = nav.open(Screen.Reader("渡灯"))
        val next = Screen.Reader("夜航")
        assertEquals(reader, nav.restart(next))
        assertEquals(listOf(Screen.Shelf, next), screens)
        nav.restart()
        assertEquals(listOf(Screen.Shelf), screens)
        assertEquals(Navigator.HOME.id, nav.here)
    }

    @Test
    fun removedPagesLeaveTheOthersInPlace() {
        val search = nav.open(Screen.Search(null))
        nav.open(Screen.Reader("渡灯"))
        nav.open(Screen.Detail("渡灯"))
        assertEquals(2, nav.removeIf { it.ofBook == "渡灯" })
        assertEquals(search, nav.here)
        assertEquals(0, nav.removeIf { it.ofBook == "渡灯" })
    }

    @Test
    fun lateResultsOnlyMoveOnFromThePageThatAskedForThem() {
        val pack = nav.open(Screen.WorkPack("w"))
        val doc = Screen.PackDoc("w", "d")
        // 上面压了别的页。
        nav.open(Screen.WorkAi("w"))
        assertFalse(nav.openFrom(pack, doc))
        assertFalse(nav.replaceFrom(pack, doc))
        assertFalse(nav.backFrom(pack))
        assertFalse(nav.restartFrom(pack, doc))
        assertEquals(listOf(Screen.Shelf, Screen.WorkPack("w"), Screen.WorkAi("w")), screens)
        // 退出去又进了一张一样的：也不是发起时的那一页了。
        nav.back(); nav.back()
        nav.open(Screen.WorkPack("w"))
        assertFalse(nav.openFrom(pack, doc))
        assertEquals(2, screens.size)
        // 还在原页。
        assertTrue(nav.openFrom(nav.here, doc))
        assertTrue(nav.backFrom(nav.here))
        assertTrue(nav.replaceFrom(nav.here, doc))
        assertEquals(listOf(Screen.Shelf, doc), screens)
        // 不说从哪一页来的照直跳。
        assertTrue(nav.openFrom(null, Screen.Theme))
    }

    @Test
    fun restoredPagesKeepTheirIdsAndNewOnesNeverClash() {
        val back = Navigator(listOf(NavPage(4, Screen.WorkPack("w")), NavPage(9, Screen.Theme), NavPage(9, Screen.Ai), NavPage(0, Screen.Catalogs), NavPage(12, Screen.Shelf)))
        assertEquals("重复的 id、占了首页的 id、多余的首页都不要", listOf(NavPage(0, Screen.Shelf), NavPage(4, Screen.WorkPack("w")), NavPage(9, Screen.Theme)), back.pages.value)
        assertTrue(back.open(Screen.Ai) > 9)
        // 阅读页换新 id：界面替旧 id 存着的滚动位置不能用在它身上。
        val reading = Navigator(listOf(NavPage(3, Screen.Reader("渡灯")), NavPage(5, Screen.Detail("渡灯"))))
        assertEquals(5, reading.here)
        assertTrue(reading.pages.value[1].id > 5)
    }
}
