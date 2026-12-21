package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.Beats
import com.xycs.lingyuereader.data.ProseBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 篇幅：区间加上限、“宁短勿长”的说法；作者写在节拍里的篇幅不改。
 * 旧写正文的任务卡、流式截断跟着旧写正文删了（写作模式 v2 第 7 步）。
 */
class ProseLengthTest {
    @Test
    fun theBudgetGivesARangeAndACeiling() {
        assertEquals("约 800 字（600–1000 字，最多不超过 1000 字；宁短勿长，这一拍的事写完就收，不要为了凑字加戏）",
            ProseBudget.of(800).card("这一拍的事"))
        // 区间：目标取中间，上限就是作者的区间上限，不再乘 1.25。
        val chapter = ProseBudget.parse("3500 到 6000 字")!!
        assertEquals(ProseBudget(4750, 3500, 6000, range = true), chapter)
        assertEquals(7800, chapter.cutoff)
        // 单个数字：上限取目标的 1.25 倍。
        assertEquals(ProseBudget(3000, 2250, 3750), ProseBudget.parse("约 3000 字"))
        assertEquals(3750, ProseBudget.parse("不少于 3000 字")!!.high)
        assertEquals(4000, ProseBudget.parse("不超过 4000 字")!!.high)
        assertEquals("个汉字", ProseBudget.parse("4000—4200个汉字")!!.card("这一章的事").substringAfter("约 4100 ").take(3))
        assertNull(ProseBudget.parse("依本章细纲；没有明确数字时，以完整自然的章节为准"))
    }

    @Test
    fun theAuthorsOwnBeatLengthsAreNeverChanged() {
        // 作者写在细纲卡里的节拍：写哪一拍就用作者写的篇幅，哪怕加起来超过全章。
        val beats = Beats.parse((1..8).joinToString("\n") { "林月做了第 $it 件事（1100字）" })
        assertEquals(1100, Beats.task(beats, 3, "3500 到 6000 字").length)
    }
}
