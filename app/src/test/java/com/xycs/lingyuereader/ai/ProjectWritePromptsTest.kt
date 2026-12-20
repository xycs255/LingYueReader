package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.ChapterCard
import org.junit.Assert.*
import org.junit.Test

class ProjectWritePromptsTest {
    private val card = ChapterCard(
        facts = "陈青获准查看木料，不能调兵；最后决定北返。", boundary = "本章不发生渡河战斗。", pov = "陈青", hook = "城外传来马蹄声。",
    )

    private fun prose(scope: ProseScope = ProseScope.CHAPTER) =
        ProseTask(4, "第四章 河桥", card, scope, length = "6000—8000汉字", instruction = "保留旧友之间的日常话，不要改成互相总结。")

    /** 写到本章结尾：停在细纲的章末钩子上，不再说“不强加悬念”。 */
    @Test fun chapterEndingsStopOnTheHook() {
        val inline = WritePrompts.continueAt("他站住。", "", prose(ProseScope.TO_END))
        assertFalse(inline.contains("不强加悬念"))
        assertFalse(inline.contains("自然收束"))
    }
}
