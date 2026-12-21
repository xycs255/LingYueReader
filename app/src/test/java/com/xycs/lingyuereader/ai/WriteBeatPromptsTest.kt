package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.Beats
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.WorkAssist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 按节拍写的提示词：任务卡列出全章节拍、标出这次写哪一拍、已写的和后面再写的；篇幅只说这一拍的。 */
class WriteBeatPromptsTest {
    private val card = ChapterCard(
        facts = "沈默到渡口，杜娘开门，顾长风带人来。", pov = "沈默", hook = "顾长风说：船是我的。",
        beats = "沈默赶到渡口，发现船不见了\n杜娘开门（600字）\n顾长风带人来了",
    )
    private val plan = Beats.parse(card.beats)

    private fun beat(n: Int) = Beats.task(plan, n, "3000 到 3000 字").let { b ->
        ProseTask(1, "第一章 渡口", card, ProseScope.BEAT, beat = n, length = WritePrompts.beatLength(b))
    }

    @Test
    fun continuingAtTheCursorWritesOnlyTheChosenBeat() {
        val ask = WritePrompts.continueAt("沈默到了渡口。", "", beat(2))
        assertTrue(ask.contains("  1. 沈默赶到渡口，发现船不见了（已写）"))
        assertTrue(ask.contains("  2. 杜娘开门  ← 这次写这一拍"))
        assertTrue(ask.contains("  3. 顾长风带人来了（后面再写；本章结尾，停在钩子上：顾长风说：船是我的。）"))
        assertTrue(ask.contains("写到哪里停：这次只写第 2 拍，写完它的事就停，别开始第 3 拍"))
        assertTrue(ask.contains("篇幅：约 600 字"))
        assertTrue(ask.contains("（分在各拍里写，这次只写第 2 拍的部分）"))
        // 篇幅只有这一个数字：全章篇幅、各拍写在细纲卡里的字数都不再出现。
        assertFalse(ask.contains("3000"))
        assertFalse(ask.contains("（600字）"))
        assertFalse(ask.contains("不强加悬念"))
        assertTrue(ask.endsWith("这些事要写出来，但写成场面和对话，不要列清单式交代。"))
    }

    /** 逐拍写的请求：写法要求（含黑名单）在任务卡前面，任务卡收尾。 */
    @Test
    fun beatPromptsEndWithTheTaskCardAfterTheVoice() {
        val voice = WritePrompts.proseTail(WorkAssist(banned = listOf("嘴角勾起")), null)
        listOf(WritePrompts.continueAt("沈默到了渡口。", "", beat(2), voice)).forEach { ask ->
            val tail = ask.indexOf(WritePrompts.PROSE_HEADER)
            val card = ask.indexOf(WritePrompts.CARD_HEADER)
            assertTrue(tail in 0 until card)
            assertTrue(ask.substring(tail, card).contains("嘴角勾起"))
            assertTrue(ask.substring(card).contains("这次写这一拍"))
        }
    }
}
