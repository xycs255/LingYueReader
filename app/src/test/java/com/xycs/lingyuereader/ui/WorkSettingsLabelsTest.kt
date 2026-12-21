package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.PackDoc
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WorkChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 写作 AI 设置页、设定包文档属性里给人看的几句话（写作模式 v2 第 7 步新加的）：每次写多少、资料上限、
 * “对 AI 隐藏到第 N 章”的选项、说明和列表上的标记。不起界面。人物、书名都是虚构的（《渡灯》）。
 */
class WorkSettingsLabelsTest {
    private val work = Work(
        "w", "渡灯",
        volumes = listOf(Volume("v", "正文", listOf(WorkChapter("c1", "第一章 渡口"), WorkChapter("c2", ""), WorkChapter("c3", "第三章 旧账")))),
    )

    private fun doc(hide: String?) = PackDoc("d", PackKind.CANON, "沈默的身世", hideUntil = hide)

    @Test
    fun pointLengthShowsHalfToTheCap() {
        assertEquals("400–800 字", pointLengthLabel(WorkAssist().pointRange.last))
        assertEquals(listOf("200–400 字", "400–800 字", "600–1200 字", "1000–2000 字"), WorkAssist.POINT_LENGTHS.map(::pointLengthLabel))
        // 备份里来的怪值按默认显示（和真用的一样）。
        assertEquals("400–800 字", pointLengthLabel(50_000))
    }

    @Test
    fun knowledgeLimitIsAutoOrTenThousands() {
        assertEquals("自动（按模型）", knowledgeLimitLabel(0))
        assertEquals("3 万字", knowledgeLimitLabel(30_000))
        assertEquals("30 万字", knowledgeLimitLabel(300_000))
        // 每一档都有自己的说法，列表里分得开。
        val labels = WorkAssist.KNOWLEDGE_LIMITS.map(::knowledgeLimitLabel)
        assertEquals(labels.size, labels.distinct().size)
    }

    @Test
    fun hideUntilOptionsListEveryChapterAndKeepALostOne() {
        assertEquals(
            listOf(null to "不隐藏", "c1" to "第 1 章起才发：第一章 渡口", "c2" to "第 2 章起才发：无题", "c3" to "第 3 章起才发：第三章 旧账"),
            hideUntilOptions(work, null),
        )
        assertEquals(hideUntilOptions(work, null), hideUntilOptions(work, "c2"))
        // 设的那一章删了：也列上，作者看得见、能重设。
        assertEquals("gone" to "设的那一章已经删了", hideUntilOptions(work, "gone").last())
        assertEquals(listOf<Pair<String?, String>>(null to "不隐藏"), hideUntilOptions(null, null))
    }

    @Test
    fun hideUntilNoteAndTagSayWhatHappens() {
        assertEquals("", hideUntilTag(doc(null), work))
        assertEquals(" · 第 3 章起才发给 AI", hideUntilTag(doc("c3"), work))
        assertEquals(" · 对 AI 隐藏的那一章删了，请重设", hideUntilTag(doc("gone"), work))
        assertEquals("写每一章时都发给 AI。", hideUntilNote(doc(null), work))
        assertTrue(hideUntilNote(doc("c3"), work).startsWith("写到这一章之前的章时不发给 AI"))
        assertTrue(hideUntilNote(doc("gone"), work).startsWith("设的那一章已经删了"))
    }
}
