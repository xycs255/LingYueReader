package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.QuoteMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 草稿页“定位原句”按全文找原句（和审读核对原句一个口径）：跨段的每段标各自那一截、只滚原句开头那一段；
 * 一句话出现好几处，只标第一处。人名虚构。
 */
class DraftParagraphsTest {
    @Test
    fun aQuoteAcrossAParagraphBreakIsHighlightedInBothParagraphs() {
        val text = "林月站在渡口。\n“走吧。”\n他转身出门。\n老周没有回头。"
        val quote = "走吧。”他转身出门"
        // 审读那边认它（去掉空白、换行再比）。
        assertTrue(QuoteMatch.found(text, quote))
        val paragraphs = draftParagraphs(text, quote)
        assertEquals(listOf(0, 1, 2, 3), paragraphs.map { it.line })
        val marked = paragraphs.filter { it.highlight != null }
        assertEquals(listOf(1, 2), marked.map { it.line })
        assertEquals("走吧。”", marked[0].text.substring(marked[0].highlight!!))
        assertEquals("他转身出门", marked[1].text.substring(marked[1].highlight!!))
        // 只滚原句开头那一段。
        assertEquals(listOf(1), paragraphs.filter { it.holdsStart }.map { it.line })
    }

    @Test
    fun aRepeatedSentenceMarksOnlyTheFirstPlace() {
        val text = "沈默点了点头。\n\n  杜娘把茶碗放下。\n沈默点了点头。"
        val paragraphs = draftParagraphs(text, "沈默点了点头")
        // 空行不算一段；段首空白去掉了，标的位置照样对。
        assertEquals(listOf(0, 2, 3), paragraphs.map { it.line })
        assertEquals("杜娘把茶碗放下。", paragraphs[1].text)
        assertEquals(listOf(0), paragraphs.filter { it.highlight != null }.map { it.line })
        assertEquals(listOf(0), paragraphs.filter { it.holdsStart }.map { it.line })
        assertEquals("沈默点了点头", paragraphs[0].text.substring(paragraphs[0].highlight!!))
        assertFalse(paragraphs[2].holdsStart)
        assertNull(paragraphs[2].highlight)
    }

    @Test
    fun noQuoteOrAMissingQuoteMarksNothing() {
        val text = "顾长风推门进来。\n林月抬起头。"
        listOf(null, "", "老周在船头").forEach { q ->
            val paragraphs = draftParagraphs(text, q)
            assertEquals(2, paragraphs.size)
            assertTrue(paragraphs.none { it.highlight != null || it.holdsStart })
        }
        // 全文定位给的位置和 locate 给的那一段一致。
        val range = QuoteMatch.range(text, "推门进来。林月")!!
        assertEquals("推门进来。\n林月", text.substring(range))
        assertEquals(QuoteMatch.locate(text, "推门进来。林月"), text.substring(range))
    }
}
