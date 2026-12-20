package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.DeskBlocks
import com.xycs.lingyuereader.DeskHunk
import com.xycs.lingyuereader.DeskRevision
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.MarkOrigin
import com.xycs.lingyuereader.data.MarkSpan
import com.xycs.lingyuereader.data.PendingBlocks
import com.xycs.lingyuereader.data.SourceMarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 写作台的纯计算：待收块挂在哪、怎么插进显示的正文，选中改怎么分处，走向怎么变成要点。 */
class DeskPlanTest {
    private val text = "林月站在渡口，雨还没停。\n老周的船拴在柳树下。"

    @Test
    fun aBlockSnapsToTheEndOfTheParagraphAndBecomesItsOwnParagraph() {
        // 光标在一段中间：挪到这一段末尾；前面不是换行，块的字前面带一个换行。
        assertEquals(12, DeskBlocks.snap(text, 4))
        assertEquals(0, DeskBlocks.snap(text, 0))
        assertEquals(text.length, DeskBlocks.snap(text, text.length))
        val b = DeskBlocks.create(text, 4, "p1", " ", 1L)
        assertEquals(BlockState.WRITING, b.state)
        assertNull("空白的要求不记", b.ask)
        assertEquals(12, PendingBlocks.locate(text, b.anchor).offset)
        assertEquals("\n", b.text)
        val written = DeskBlocks.withBody(b, "沈默撑着伞过来。\n")
        assertEquals("\n沈默撑着伞过来。", written.text)
        assertEquals("沈默撑着伞过来。", DeskBlocks.body(written))
        // 章首：后面带一个换行。还没写出字时只看字分不出是哪头的换行：按挂的地方算。
        assertEquals("\n", DeskBlocks.create("甲乙", 0, null, null, 1L).text)
        assertEquals(DeskBlocks.Shape("", "\n"), DeskBlocks.shapeAt("甲乙", 0))
        assertEquals("沈默来了。\n", DeskBlocks.withBody(DeskBlocks.create("甲乙", 0, null, null, 1L), "沈默来了。", DeskBlocks.shapeAt("甲乙", 0)).text)
        assertEquals(DeskBlocks.Shape("", "\n"), DeskBlocks.shapeAt("甲\n乙", 2))
        assertEquals(DeskBlocks.Shape("", ""), DeskBlocks.shapeAt("甲\n\n乙", 2))
    }

    @Test
    fun blocksAreInsertedForDisplayAndPositionsMapAroundThem() {
        val b = DeskBlocks.withBody(DeskBlocks.create(text, text.length, "p1", null, 1L), "沈默来了。").copy(state = BlockState.READY)
        val plan = DeskPlan.of(text, listOf(b), null)
        val shown = plan.blocks.single()
        assertEquals(text.length, shown.at)
        // 显示的字：正文 + 换行 + 块 + 换行 + 按钮那一行。
        assertEquals(text.length + "\n沈默来了。\n${DeskPlan.ACTION}".length, plan.displayLength)
        assertEquals(text.length + 1, shown.bodyStart)
        assertEquals(text.length + 1 + 5, shown.bodyEnd)
        assertEquals(shown.bodyEnd + 1, shown.action)
        // 正文里的位置：插在这里的块，作为起点算在前面，作为终点算在后面。
        assertEquals(text.length + plan.inserts.single().text.length, plan.display(text.length))
        assertEquals(text.length, plan.display(text.length, end = true))
        assertEquals(3, plan.display(3))
        assertEquals(shown, plan.blockAt(shown.bodyStart + 2))
        assertNull(plan.blockAt(2))
        // 还没写出字的块显示提示，点不进去。
        val empty = DeskPlan.of(text, listOf(DeskBlocks.create(text, 0, null, null, 1L)), null)
        assertTrue(empty.blocks.single().placeholder)
        assertNull(empty.blockAt(empty.blocks.single().bodyStart))
    }

    @Test
    fun aSelectionDiffSplitsIntoHunksAndShowsAddedTextAfterTheDeleted() {
        val original = "林月站在渡口，雨还没停。"
        val hunks = DeskBlocks.hunks(original, "林月独自站在渡口，雨一直没停。")
        assertEquals(listOf(DeskHunk(2, 2, "独自"), DeskHunk(8, 9, "一直")), hunks)
        // 隔着不到两个相同的字：并成一处。
        assertEquals(1, DeskBlocks.hunks("甲乙丙", "丁乙戊").size)
        assertEquals(emptyList<DeskHunk>(), DeskBlocks.hunks(original, original))
        assertEquals("\n林月\n", DeskBlocks.keepEdges("\n林\n", "  林月  "))
        val rev = DeskRevision("w", "c", WritingTask.EditMode.POLISH, "", 0, original, "r", loading = false, hunks = hunks)
        val plan = DeskPlan.of(text, emptyList(), rev)
        // 加的字插在删的字后面：显示成“雨还一直没停”，“还”划线、“一直”朱色。
        val shown = StringBuilder(text).apply { plan.inserts.reversed().forEach { insert(it.at, it.text) } }.toString()
        assertEquals("林月独自站在渡口，雨还一直没停。\n老周的船拴在柳树下。", shown)
        assertEquals(shown.length, plan.displayLength)
        val second = plan.hunks[1]
        assertEquals("还", shown.substring(second.delStart, second.delEnd))
        assertEquals("一直", shown.substring(second.addStart, second.addEnd))
        // 这一段被改过、找不到了：不显示差异。
        assertTrue(DeskPlan.of("别的正文", emptyList(), rev).empty)
    }

    @Test
    fun aDirectionBecomesPointsAndBlockMarksSkipTheirNewlines() {
        assertEquals(
            listOf("林月在船舱里找到半张药方。", "老周的斗笠还挂在桅杆上。", "停在：河上传来号子"),
            DeskBlocks.directionPoints(WritingTask.Direction("空船", "林月在船舱里找到半张药方。老周的斗笠还挂在桅杆上。", "河上传来号子")),
        )
        // 收下块时前面带的换行只占位置，不算 AI 写的字。
        val next = "甲\n乙丙"
        val spans = SourceMarks.insert(listOf(MarkSpan(0, 1, MarkOrigin.EDITED, 1L)), next, 1, 3, MarkOrigin.AI, 2L, skipLead = 1)
        assertEquals(listOf(Triple(0, 1, MarkOrigin.EDITED), Triple(2, 4, MarkOrigin.AI)), spans.map { Triple(it.start, it.end, it.origin) })
    }
}
