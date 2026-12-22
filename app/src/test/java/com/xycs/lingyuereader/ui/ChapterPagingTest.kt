package com.xycs.lingyuereader.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReaderTheme
import com.xycs.lingyuereader.data.displayText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 翻页和竖排共用的分页器：位置和页号来回换算、跨章的头尾、空章、换字号后停在原字。横竖两种排法跑同一套。 */
class ChapterPagingTest {

    /** 假的测量：每行 [perLine] 个字、行高 10 像素。 */
    private class FakeFitter(private val perLine: Int) : TextFitter {
        override fun lines(text: AnnotatedString, style: TextStyle, widthPx: Int): List<TextFitter.Line> =
            (0 until (text.length + perLine - 1) / perLine).map { i ->
                TextFitter.Line(i * perLine, minOf(text.length, (i + 1) * perLine), i * 10f, i * 10f + 10f)
            }
    }

    private val styles = ReaderStyles(ReaderSettings(paragraphSpacing = 0f), ReaderTheme.PAPER.palette())

    private fun horizontal(perLine: Int = 10, height: Int = 100) = HorizontalPaging(
        listOf(perLine, height), Paginator(FakeFitter(perLine), styles, Density(1f)), widthPx = 100, heightPx = height, indent = true,
    )

    private fun vertical(rows: Int = 10, columns: Int = 5) =
        VerticalPaging(listOf(rows, columns), VerticalLayout(rows, columns, indent = true))

    private val text = "林月沿着河堤往回走风从芦苇里钻出来吹得灯笼一晃一晃沈默在渡口等了一夜"
    private val chapter = Chapter("第一章 河堤", listOf(Block.Para(text.repeat(4)), Block.SceneBreak, Block.Para(text), Block.Para(text.repeat(6))))

    private fun <P : ReadingPage> pages(paging: ChapterPaging<P>, chapter: Chapter = this.chapter) = paging.paginate(chapter) {}

    private fun <P : ReadingPage> assertRoundTrip(paging: ChapterPaging<P>) {
        val pages = pages(paging)
        assertTrue("要有好几页才测得出", pages.size > 4)
        // 停稳时按原文存下的位置，重新打开还在那一页。
        pages.forEachIndexed { i, page ->
            val char = paging.sourceChar(chapter, page.firstBlock, page.firstChar)
            assertEquals("第 $i 页", i, paging.startPage(chapter, pages, PageStart(page.firstBlock, char, fromEnd = false), settled = null))
            // 同一章重新排版后按停稳的地方找，也是同一页。
            assertEquals("第 $i 页", i, paging.startPage(chapter, pages, PageStart(0, 0, false), PageSpot(page.firstBlock, page.firstChar)))
        }
        // 正文里每个字都找得到含它的那一页。
        chapter.blocks.forEachIndexed { block, b ->
            b.displayText.orEmpty().indices.forEach { char ->
                val at = paging.startPage(chapter, pages, PageStart(block, char, false), null)
                assertTrue("第 $block 段第 $char 字", pages[at].contains(block, paging.layoutChar(chapter, block, char)))
            }
        }
    }

    @Test fun horizontalPositionsRoundTrip() = assertRoundTrip(horizontal())

    @Test fun verticalPositionsRoundTrip() = assertRoundTrip(vertical())

    private fun <P : ReadingPage> assertStaysOnTheSameChar(before: ChapterPaging<P>, after: ChapterPaging<P>) {
        val old = pages(before)
        val new = pages(after)
        assertTrue("排版要真的变了", old.size != new.size)
        old.forEach { page ->
            val char = before.sourceChar(chapter, page.firstBlock, page.firstChar)
            val at = new[after.startPage(chapter, new, PageStart(page.firstBlock, char, false), null)]
            // 章名那一页、分隔线没有字可认，只认块。
            if (page.firstBlock >= 0) assertTrue("${page.firstBlock}/$char", at.contains(page.firstBlock, after.layoutChar(chapter, page.firstBlock, char)))
        }
    }

    @Test fun changingTheFontSizeKeepsTheSameCharOnScreen() {
        assertStaysOnTheSameChar(horizontal(perLine = 10), horizontal(perLine = 7))
        assertStaysOnTheSameChar(horizontal(perLine = 7), horizontal(perLine = 12, height = 150))
        assertStaysOnTheSameChar(vertical(rows = 10), vertical(rows = 7, columns = 4))
        assertStaysOnTheSameChar(vertical(rows = 7, columns = 4), vertical(rows = 14))
    }

    @Test fun startsFromTheEndOnlyUntilSettled() {
        val paging = horizontal()
        val pages = pages(paging)
        val start = PageStart(null, 0, fromEnd = true)
        assertEquals(pages.lastIndex, paging.startPage(chapter, pages, start, null))
        // 往回翻了两页再重新排版：按停稳的地方，不再跳到章末。
        val at = pages[pages.lastIndex - 2]
        assertEquals(pages.lastIndex - 2, paging.startPage(chapter, pages, start, PageSpot(at.firstBlock, at.firstChar)))
        assertEquals(0, paging.startPage(chapter, pages, PageStart(null, 0, false), null))
        // 位置对不上（段号超出、章名）时从头。
        assertEquals(0, paging.startPage(chapter, pages, PageStart(-1, 0, false), null))
        assertEquals(0, paging.startPage(chapter, pages, PageStart(99, 0, false), null))
    }

    @Test fun anEmptyChapterStillHasOnePage() {
        val empty = Chapter("第二章 渡口", emptyList())
        fun <P : ReadingPage> check(paging: ChapterPaging<P>) {
            val pages = pages(paging, empty)
            assertEquals(1, pages.size)
            assertEquals(0, paging.startPage(empty, pages, PageStart(-1, 0, false), null))
            assertEquals(0, paging.startPage(empty, pages, PageStart(null, 0, true), null))
            val window = PageWindow(1, 3, pages)
            // 前后各有一章：翻一下就过去，不会卡在空章里。
            assertEquals(3, window.slots)
            assertEquals(1, window.slotOf(0))
            assertEquals(PageStop.Here(0, 1f, "1/1 页"), window.stopAt(1))
            assertEquals(PageStop.Neighbor(0, fromEnd = true), window.stopAt(window.step(1, forward = false)))
            assertEquals(PageStop.Neighbor(2, fromEnd = false), window.stopAt(window.step(1, forward = true)))
        }
        check(horizontal())
        check(vertical())
        // 连章名都没有的空章，竖排也给一张白纸。
        assertEquals(1, pages(vertical(), Chapter("", emptyList())).size)
    }

    private data class P(val n: Int) : ReadingPage {
        override val firstBlock get() = n
        override val firstChar get() = 0
        override fun contains(block: Int, char: Int) = block == n
    }

    private fun fake(n: Int) = List(n) { P(it) }

    @Test fun neighborsTakeOneSlotAtEachEnd() {
        val window = PageWindow(1, 3, fake(4))
        assertEquals(6, window.slots)
        assertEquals(listOf(1, 2, 3, 4), (0..3).map(window::slotOf))
        assertEquals(0 to listOf(P(8)), window.at(0, prev = listOf(P(8)), next = listOf(P(9))))
        assertEquals(1 to listOf(P(0)), window.at(1, listOf(P(8)), listOf(P(9))))
        assertEquals(2 to listOf(P(9)), window.at(5, listOf(P(8)), listOf(P(9))))
        // 相邻章还没排好：位置照样占着，只是没有页。
        assertEquals(2 to emptyList<P>(), window.at(5, emptyList(), emptyList()))
        assertEquals(PageStop.Here(3, 1f, "4/4 页"), window.stopAt(4))
    }

    @Test fun firstAndLastChaptersStopAtTheBookEnds() {
        val first = PageWindow(0, 2, fake(3))
        assertEquals(4, first.slots)
        assertEquals(0, first.slotOf(0))
        assertEquals("全书第一页往前翻不动", 0, first.step(0, forward = false))
        assertEquals(PageStop.Here(0, 1f / 3, "1/3 页"), first.stopAt(0))
        assertEquals(PageStop.Neighbor(1, false), first.stopAt(3))
        val last = PageWindow(1, 2, fake(3))
        assertEquals(4, last.slots)
        assertEquals("全书最后一页往后翻不动", 3, last.step(3, forward = true))
        assertEquals(PageStop.Here(2, 1f, "3/3 页"), last.stopAt(3))
        val only = PageWindow(0, 1, fake(1))
        assertEquals(1, only.slots)
        assertEquals(PageStop.Here(0, 1f, "1/1 页"), only.stopAt(0))
    }

    @Test fun twoPagesTurnAsOneSpread() {
        val window = PageWindow(1, 3, fake(5), per = 2)
        assertEquals(5, window.slots)
        assertEquals(listOf(1, 1, 2, 2, 3), (0..4).map(window::slotOf))
        assertEquals(1 to listOf(P(4)), window.at(3, emptyList(), emptyList()))
        assertEquals(PageStop.Here(0, 2f / 5, "1-2/5 页"), window.stopAt(1))
        assertEquals("单出来的末页不写成两页", PageStop.Here(4, 1f, "5/5 页"), window.stopAt(3))
        // 相邻章露出来的那一组，和翻过去以后看到的那一组一样。
        assertEquals(listOf(P(4)), lastSpread(fake(5), 2))
        assertEquals(listOf(P(2), P(3)), lastSpread(fake(4), 2))
        assertEquals(listOf(P(0), P(1)), firstSpread(fake(4), 2))
        assertEquals(emptyList<P>(), lastSpread<P>(null, 2))
        assertEquals(emptyList<P>(), firstSpread<P>(null, 2))
    }
}
