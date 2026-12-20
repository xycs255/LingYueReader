package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.QuoteMatch
import com.xycs.lingyuereader.data.ToneKind
import com.xycs.lingyuereader.data.WorkAssist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 审读的回答怎么读：原句对着正文核（AI 腔审读和写作台共用 [QuoteMatch]）；审读的系统提示是独立审读员。 */
class ReviewParseTest {
    private val text = "林月推开客栈的门，雨还在下。\n老周说：“沈默昨夜就走了。”\n她把半块玉佩攥在手里。"

    @Test
    fun quoteMatchIgnoresSpacesAndFullWidthPunctuationAndGivesBackTheOriginalSpan() {
        assertTrue(QuoteMatch.found(text, "老周说:\"沈默昨夜就走了.\""))
        assertEquals("老周说：“沈默昨夜就走了。”", QuoteMatch.locate(text, "老周说 : \"沈默昨夜就走了.\""))
        assertEquals("林月推开客栈的门", QuoteMatch.locate(text, "林月 推开 客栈的门"))
        assertNull(QuoteMatch.locate(text, "顾长风推开了门"))
        assertNull(QuoteMatch.locate(text, "  "))
        assertFalse(QuoteMatch.found(text, ""))
    }

    @Test
    fun toneQuotesUseTheSameMatcher() {
        val answer = """{"issues":[{"kind":"${ToneKind.LABEL.label}","quote":"老周说:\"沈默昨夜就走了.\"","problem":"情绪直说"}]}"""
        val tone = WritePrompts.parseTone(answer, text)!!.single()
        // 首尾的引号照旧去掉，中间的全角标点照正文。
        assertEquals("老周说：“沈默昨夜就走了。", tone.quote)
        assertTrue(tone.quote in text)
    }

    @Test
    fun reviewSystemPromptsAreAnIndependentReviewer() {
        val assist = WorkAssist(style = "冷一点，少用形容词")
        listOf(WritePrompts.reviewerSystem("渡灯", assist, "【人物档案】老周是渡口的船夫")).forEach { s ->
            assertTrue(s.startsWith("你是独立审读员"))
            assertFalse("帮作者写" in s)
            assertFalse("保留作者的文风" in s)
            assertTrue("空数组是正常结果" in s)
            assertTrue("冷一点，少用形容词" in s)
        }
        assertTrue("老周是渡口的船夫" in WritePrompts.reviewerSystem("渡灯", assist, "【人物档案】老周是渡口的船夫"))
        // 改稿、写正文用的那份不变。
        assertTrue(WritePrompts.system("渡灯", WorkAssist()).startsWith("你是写作软件“灵阅”里的编辑助手"))
    }

}
