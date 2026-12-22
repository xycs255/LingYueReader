package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 滚动模式几章连着滚的规则：放哪几章、位置和列表项的对应、上面接章不丢眼前那一项、哪一章算眼前。 */
class ScrollWindowTest {
    private fun blocks(n: Int) = List(n) { Block.Para("第${it}段") }
    private fun section(chapter: Int, n: Int) = ScrollSection(chapter, blocks(n))
    private fun ScrollWindow.chapters() = sections.map { it.chapter }
    private fun ScrollWindow.itemAt(index: Int): ItemAt {
        var left = index + hidden
        for (s in sections) { if (left < s.size) return ItemAt(s.chapter, left); left -= s.size }
        error("$index")
    }

    /** 一直调整到妥当，返回最后的窗口和读过的章；每一步都核对眼前那一项还能按键找回来。 */
    private fun settle(from: ScrollWindow, eye: Int, sizes: List<Int>, item: Int = 0): Pair<ScrollWindow, List<Int>> {
        var window = from
        val loaded = mutableListOf<Int>()
        repeat(10_000) {
            val step = window.step(eye, sizes.size) ?: return window to loaded
            val next = when (step) {
                is WindowStep.Load -> { loaded += step.chapter; window + section(step.chapter, sizes[step.chapter]) }
                is WindowStep.Arrange -> step.window
            }
            val at = ItemAt(eye, item)
            val before = window.indexOf(at)!!
            val after = next.indexOf(at)!!
            assertEquals("还是同一项", at, next.itemAt(after))
            // Compose 按键找回第一项时，在原来的位置前后至少一百项里找（按 30 项一格取整）。
            assertTrue("一次挪得太远：$before → $after", kotlin.math.abs(after - before) <= 100)
            window = next
        }
        error("停不下来")
    }

    @Test fun keepsOneChapterEachSideAndDropsFarOnes() {
        val sizes = List(20) { 300 }
        val (opened, loaded) = settle(ScrollWindow(listOf(section(5, 300))), 5, sizes, item = 120)
        assertEquals(listOf(4, 5, 6), opened.chapters())
        assertEquals("先接下面", listOf(6, 4), loaded)
        assertEquals(0, opened.hidden)
        // 往下读过几章：后面跟着接，前面只多留一章。
        var window = opened
        for (eye in 6..12) window = settle(window, eye, sizes).first
        assertEquals(listOf(10, 11, 12, 13), window.chapters())
        // 在章界来回晃，不反复读。
        for (eye in listOf(11, 12, 11, 12)) {
            val (next, again) = settle(window, eye, sizes)
            if (eye == 12) assertTrue(again.isEmpty())
            window = next
        }
        assertEquals(listOf(10, 11, 12, 13), window.chapters())
        // 一路往回读到开头。
        for (eye in 11 downTo 0) window = settle(window, eye, sizes).first
        assertEquals(listOf(0, 1, 2), window.chapters())
    }

    @Test fun shortChaptersKeepEnoughItemsButNotTheWholeBook() {
        val sizes = List(500) { 1 }
        var window = settle(ScrollWindow(listOf(section(200, 1))), 200, sizes).first
        for (eye in 201..260) window = settle(window, eye, sizes).first
        val above = window.sections.filter { it.chapter < 260 }.sumOf { it.size }
        val below = window.sections.filter { it.chapter > 260 }.sumOf { it.size }
        assertTrue("$above / $below", above in 40..60 && below in 40..60)
    }

    @Test fun veryLongChapterIsAttachedInPieces() {
        val sizes = listOf(5_000, 200, 5_000)
        val (window, _) = settle(ScrollWindow(listOf(section(1, 200))), 1, sizes, item = 0)
        assertEquals(listOf(0, 1, 2), window.chapters())
        assertEquals(5_002, window.indexOf(ItemAt(1, 0)))
        // 还没露出来的那部分说不出在第几项，露出来的说得出。
        val half = ScrollWindow(window.sections, hidden = 4_000)
        assertNull(half.indexOf(ItemAt(0, 100)))
        assertEquals(500, half.indexOf(ItemAt(0, 4_500)))
        assertEquals(half.itemCount, 1_002 + 202 + 5_002)
    }

    @Test fun keysStayTheSameWhateverIsAbove() {
        val at = ItemAt(1_234, 56_789)
        assertEquals(at, ItemAt.of(at.key))
        assertNull(ItemAt.of("别的键"))
        assertFalse(ItemAt(1, 2).key == ItemAt(2, 1).key)
    }

    @Test fun chapterOfTheTopLineIsTheCurrentOne() {
        val window = ScrollWindow(listOf(section(3, 10), section(4, 10)))
        fun spot(top: ItemAt, vararg more: ItemAt) = window.spotAt(top, listOf(top, *more)) { 7 }
        assertEquals(ScrollSpot(3, 6, 7, 0.5f), spot(ItemAt(3, 6), ItemAt(3, 7)))
        // 章末露出来就算读完这章，下一章已经露出来了眼前也还是这章。
        assertEquals(ScrollSpot(3, 9, 7, 1f), spot(ItemAt(3, 9), ItemAt(3, 10), ItemAt(3, 11), ItemAt(4, 0), ItemAt(4, 1)))
        // 顶上只剩章末：记成最后一段的末尾。
        assertEquals(ScrollSpot(3, 10, "第9段".length, 1f), spot(ItemAt(3, 11), ItemAt(4, 0)))
        // 章名到了顶上就是下一章，从头算。
        assertEquals(ScrollSpot(4, 0, 7, 0f), spot(ItemAt(4, 0), ItemAt(4, 1)))
        // 段落还没排好，先不报。
        assertNull(window.spotAt(ItemAt(3, 4), listOf(ItemAt(3, 4))) { null })
        assertNotNull(ScrollWindow(listOf(ScrollSection(0, listOf(Block.Image("a.png"))))).spotAt(ItemAt(0, 1), listOf(ItemAt(0, 1))) { null })
    }

    @Test fun openingNearTheEndOfAChapterBringsTheNextOneAlong() {
        val chapters = List(4) { Chapter("第${it}章", blocks(100)) }
        assertEquals(listOf(1), firstSections(chapters, 1, 10, onlyLoaded = true)!!.map { it.chapter })
        assertEquals(listOf(1, 2), firstSections(chapters, 1, 95, onlyLoaded = true)!!.map { it.chapter })
        assertEquals(listOf(3), firstSections(chapters, 3, 95, onlyLoaded = true)!!.map { it.chapter })
        val unread = chapters.take(2) + Chapter("第三章", 3, 0, 100) { blocks(100) }
        assertNull("有没读的：到后台读", firstSections(unread, 1, 95, onlyLoaded = true))
        assertEquals(2, firstSections(unread, 1, 95, onlyLoaded = false)!!.size)
    }

    @Test fun shortLastChapterGetsRoomToReachTheTop() {
        assertEquals(500, bookTail(available = 800, openerTop = 200, endBottom = 500))
        assertEquals(0, bookTail(available = 800, openerTop = -100, endBottom = 760))
    }
}
