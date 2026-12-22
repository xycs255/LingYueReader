package com.xycs.lingyuereader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 阅读页的一章和作品正文对着认位置：去掉的加粗记号、段首空格、空行都不影响。 */
class ReviewPageTest {
    private val raw = "　　林月推开门。**灯灭了。**她没有回头。\n\n　　沈默在渡口等。\n灯灭了。"
    private val page = ReviewPage(listOf(Block.Heading(1, "第一章"), Block.Para("林月推开门。灯灭了。她没有回头。"), Block.Para("沈默在渡口等。"), Block.Para("灯灭了。")))

    private fun work(fromBlock: Int, from: Int, toBlock: Int, to: Int) = page.inWork(raw, fromBlock, from, toBlock, to)?.let { raw.substring(it).replace("**", "") }

    @Test fun aSentenceOnThePageIsFoundInTheWork() {
        assertEquals("林月推开门。", work(1, 0, 1, 5))
        assertEquals("灯灭了。", work(1, 6, 1, 9))
        // 两处一样的话：按前后文认是哪一处。
        assertTrue(page.inWork(raw, 1, 6, 1, 9)!!.first < raw.indexOf("沈默"))
        assertTrue(page.inWork(raw, 3, 0, 3, 3)!!.first > raw.indexOf("沈默"))
    }

    @Test fun aSelectionAcrossParagraphsIsFoundToo() {
        assertTrue(work(1, 10, 2, 6)!!.let { it.startsWith("她没有回头。") && it.endsWith("沈默在渡口等。") })
        assertNull("正文里没有了", page.inWork("林月走了。", 2, 0, 2, 6))
        assertNull(page.inWork(raw, 9, 0, 9, 1))
    }

    @Test fun marksComeBackAsSpotsOnThePage() {
        val at = raw.indexOf("她没有回头。").let { it..raw.indexOf("渡口等。") + 3 }
        val spots = page.spots(listOf(ReviewMarks.of("m", "c", raw, at, heard = false, now = 0)))
        assertEquals(listOf(1, 2), spots.map { it.block })
        assertEquals("朱印只在第一截旁边", listOf(true, false), spots.map { it.first })
        assertEquals(10 to 16, spots[0].start to spots[0].end)
        assertEquals(0 to 7, spots[1].start to spots[1].end)
        assertTrue(page.spots(listOf(ReviewMark("x", "c", "没有这句话。"))).isEmpty())
    }
}
