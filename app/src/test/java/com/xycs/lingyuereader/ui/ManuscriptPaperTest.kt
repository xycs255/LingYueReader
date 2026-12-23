package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.WordCount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 写作首页：稿纸的方格里最后几个字怎么取、怎么排，光标停在哪；标题下面那行。 */
class ManuscriptPaperTest {
    private fun rows(text: String, columns: Int = 6, rows: Int = 2) = fitPaper(text, columns, rows).lines.map { it.joinToString("|") }

    @Test
    fun `只取末尾的字，空白和段首缩进不占格子`() {
        assertEquals("渡口雪停了。", WordCount.tail("　　林月站在渡口\n\n　　雪停 了。\u200B\n", 6))
        assertEquals("", WordCount.tail("　\n ", 6))
        // 一个字占两个字符、正好从中间截断时不要那半个。
        assertEquals("灯", WordCount.tail("𠮷灯", 2))
        assertEquals("𠮷灯", WordCount.tail("𠮷灯", 3))
    }

    @Test
    fun `字少时从头写，光标在最后一个字后面`() {
        val short = fitPaper("天亮了", 6, 2)
        assertEquals(listOf(listOf("天", "亮", "了")), short.lines)
        assertEquals(0 to 3, short.caretRow to short.caretColumn)
        // 正好写满一行：光标在下一行开头。
        val full = fitPaper("天边亮了一线", 6, 2)
        assertEquals(1 to 0, full.caretRow to full.caretColumn)
        // 还没有字：光标在第一格。
        val none = fitPaper("", 6, 2)
        assertEquals(0 to 0, none.caretRow to none.caretColumn)
        assertEquals("", none.text)
    }

    @Test
    fun `放不下时留最后的字，给光标空一格`() {
        val long = fitPaper("灯".repeat(40) + "门外的雪还在下渡口", 6, 2)
        assertEquals(listOf("灯灯门外的雪", "还在下渡口"), long.lines.map { it.joinToString("") })
        assertEquals(1 to 5, long.caretRow to long.caretColumn)
    }

    @Test
    fun `标点不占行首`() {
        // 一个标点：和上一行最后一个字挤一格。
        assertEquals(listOf("林|月|没|有|说|话。", "雪|停|了"), rows("林月没有说话。雪停了"))
        // 连着几个：带上前面的字一起换行。
        assertEquals(listOf("她|说|你|回|来", "了|？|！|门"), rows("她说你回来了？！门"))
        // 开引号不留在行末。
        assertEquals(listOf("老|周|只|说|：", "“|走"), rows("老周只说：“走"))
        // 省掉前面的字以后，也不从标点开始。
        assertEquals("雪停了，林月上了船。走", fitPaper("灯亮，雪停了，林月上了船。走", 6, 2).text)
    }

    @Test
    fun `全是标点也排得下，不会空着`() {
        val dots = fitPaper("…".repeat(30), 6, 2)
        assertTrue(dots.lines.size <= 2 && dots.text.isNotEmpty())
    }

    @Test
    fun `占几个字符的字只占一格`() {
        assertEquals(listOf("𠮷|灯|🏮"), rows("𠮷灯🏮"))
    }

    @Test
    fun `标题下面那行没有的不写`() {
        assertEquals("3 部作品　连续达标 12 天", homeSummary(3, 12, goal = true))
        assertEquals("1 部作品　连续写了 2 天", homeSummary(1, 2, goal = false))
        assertEquals("1 部作品", homeSummary(1, 0, goal = true))
        assertEquals("连续写了 2 天", homeSummary(0, 2, goal = false))
        assertEquals(null, homeSummary(0, 0, goal = false))
    }

    /** 各种长短、标点位置都放得进格子，每行不以标点开头。 */
    @Test
    fun `怎么断都不超出格子`() {
        val text = "老周把灯芯拨亮，没有说话。“你来了？”她说：“嗯……”门外的雪还在下——渡口的船，停了三天。《渡灯》写到这里！"
        for (end in 1..text.length) {
            val paper = fitPaper(text.take(end), 12, 2)
            assertTrue(paper.lines.size <= 2 && paper.lines.all { it.size <= 12 })
            assertTrue(paper.caretRow < 2 && paper.caretColumn < 12)
            assertTrue(text.take(end).endsWith(paper.text))
            paper.lines.filter { it.isNotEmpty() }.forEach { assertFalse("第 $end 个字：$it", it.first() in "，。？”：…—》！") }
        }
    }
}
