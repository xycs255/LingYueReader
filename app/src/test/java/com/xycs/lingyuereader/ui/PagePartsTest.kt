package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.WorkChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页几页共用的零件里能单独算的部分：封面选版式和分列、柱状图的顶、章节竖条的高矮。 */
class PagePartsTest {

    @Test
    fun `封面只写副题前面的书名`() {
        assertEquals("渡灯", coverText("《渡灯》"))
        assertEquals("旧巷", coverText("旧巷：杜娘的信（上）"))
        assertEquals("夜航", coverText("夜航 (精校版)"))
        assertEquals("：：", coverText("：："))
    }

    @Test
    fun `字多的和有外文的书名只用横写的版式`() {
        val wide = setOf(CoverLayout.HILL, CoverLayout.BAND)
        assertTrue(coverLayout("渡口夜话与旧巷里的一盏灯和信") in wide)
        assertTrue(coverLayout("The Old Lane") in wide)
        assertTrue(coverLayout("夜航2") in wide)
        // 五种版式都轮得到；同一个书名每次一样。
        val titles = "渡灯夜航旧巷河信雪长舟月山".flatMap { a -> "渡灯夜航旧巷河信雪长舟月山".map { "$a$it" } }
        assertEquals(CoverLayout.entries.toSet(), titles.map(::coverLayout).toSet())
        assertEquals(coverLayout("渡灯"), coverLayout("渡灯"))
    }

    @Test
    fun `竖排两列差不多长，放不下用省略号`() {
        assertEquals(listOf("渡灯"), verticalColumns("渡灯", 6, 2))
        assertEquals(listOf("渡口夜话与", "旧巷里的灯"), verticalColumns("渡口夜话与旧巷里的灯", 6, 2))
        assertEquals(listOf("渡口夜", "话与…"), verticalColumns("渡口夜话与旧巷", 3, 2))
        assertEquals("渡口", coverShortText("渡口夜话"))
        assertEquals("Th", coverShortText("The Old Lane"))
    }

    @Test
    fun `柱状图的顶不低于目标，负的不算`() {
        assertEquals(0, dayBarsTop(listOf(0, -20, 0), 3000))
        assertEquals(3000, dayBarsTop(listOf(0, 1200), 3000))
        assertEquals(4100, dayBarsTop(listOf(4100, 1200), 3000))
        assertEquals(17, dayBarsTop(listOf(-5, 17), 0))
    }

    private fun chapter(words: Int, status: ChapterStatus = ChapterStatus.DRAFT) = WorkChapter("c$words-$status", "第一章 夜渡", status = status, words = words)

    @Test
    fun `一章特别长时别的竖条不被压矮`() {
        val usual = List(20) { chapter(5000 + it) }
        val scale = barScale(usual + chapter(60_000))
        assertTrue(scale in 5000..5100)
        assertEquals(1f, barFraction(60_000, scale, 0.3f))
        assertEquals(0.3f, barFraction(0, scale, 0.3f))
        assertEquals(0.3f, barFraction(200, scale, 0.3f))
        assertEquals(0, barScale(listOf(chapter(0))))
    }

    @Test
    fun `章多时只画最后几章`() {
        assertEquals(37, stripShown(37, 274f, 5f, 2f, 56f))
        assertEquals(31, stripShown(61, 274f, 5f, 2f, 56f))
        assertEquals(1, stripShown(400, 20f, 5f, 2f, 56f))
    }

    @Test
    fun `各状态的章数零的不写`() {
        assertEquals("", statusCounts(emptyList()))
        assertEquals("全部收尾", statusCounts(listOf(chapter(9, ChapterStatus.FINAL))))
        assertEquals("已收尾 1 · 草稿 2", statusCounts(listOf(chapter(1), chapter(9, ChapterStatus.FINAL), chapter(3))))
    }
}
