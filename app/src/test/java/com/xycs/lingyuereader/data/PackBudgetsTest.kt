package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.ContextBudget
import com.xycs.lingyuereader.ai.ContextPart
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.SentSection
import com.xycs.lingyuereader.ai.Trimmed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 设定包页的九宫格统计和“AI 每次带多少”从组装好的请求里读出来的数（虚构作品，人名都是编的）。 */
class PackBudgetsTest {
    private fun doc(id: String, kind: PackKind, title: String, words: Int, always: Boolean = kind.always) =
        PackDoc(id, kind, title, always = always, words = words)

    @Test
    fun everyKindHasItsCountWordsAndMode() {
        val docs = listOf(
            doc("a", PackKind.CHARACTER, "人物档案", 1_200),
            doc("b", PackKind.CHARACTER, "配角", 300, always = false),
            doc("c", PackKind.OUTLINE, "总纲", 5_000),
            doc("d", PackKind.REFERENCE, "渡口地图说明", 80),
            doc("e", PackKind.REFERENCE, "旧报", 20),
        )
        val stats = PackBudgets.stats(docs)
        // 十三类都在，顺序同 PackKind；没有文档的类也列出来（淡显，点进去新建）。
        assertEquals(PackKind.entries, stats.map { it.kind })
        val character = stats.single { it.kind == PackKind.CHARACTER }
        assertEquals(2, character.docs)
        assertEquals(1_500, character.words)
        assertEquals("常用 1", character.mode)
        assertEquals("常用", stats.single { it.kind == PackKind.OUTLINE }.mode)
        val reference = stats.single { it.kind == PackKind.REFERENCE }
        assertEquals(2 to 100, reference.docs to reference.words)
        assertEquals("按需", reference.mode)
        val empty = stats.single { it.kind == PackKind.CANON }
        assertTrue(empty.empty)
        assertEquals(0, empty.words)
        // 空的类按新建时的默认标：硬性设定默认常用，卷纲细纲默认按需。
        assertEquals("常用", empty.mode)
        assertEquals("按需", stats.single { it.kind == PackKind.VOLUME }.mode)
        assertEquals(docs.size, stats.sumOf { it.docs })
    }

    private fun record(system: String, sections: List<SentSection>, trimmed: List<Trimmed>, material: Int? = null) = ContextRecord(
        task = "写下一个要点", workId = "w", chapterId = "c", chapterTitle = "第3章 空船", system = system, user = "", sections = sections,
        hidden = emptyList(), skipped = emptyList(), trimmed = trimmed, refs = emptyList(), budget = ContextBudget(8_000, material),
        inputTokens = 100, prefix = 0, chapterText = "", ask = "",
    )

    @Test
    fun theBarReadsTheAssembledRequest() {
        val r = record(
            system = "【写法】……\n【设定】（……）\n《世界设定》\n〔渡口〕渡口在城南。",
            sections = listOf(
                SentSection(ContextPart.METHOD, "写法写法", 3), SentSection(ContextPart.SETTING, "设定设定设定", 4),
                SentSection(ContextPart.PAST, "前情", 2), SentSection(ContextPart.POINTS, "本章要点", 3), SentSection(ContextPart.TEXT, "正文正文", 3),
            ),
            trimmed = listOf(
                Trimmed(ContextPart.SETTING, "《世界设定》·城北", 120), Trimmed(ContextPart.SETTING, "《世界设定》·城南", 80),
                Trimmed(ContextPart.SETTING, "《旧报》", 300), Trimmed(ContextPart.METHOD, "《写作规范》·对白", 40),
                // 不是设定包文档的不算：章摘要、学到的偏好、正文。
                Trimmed(ContextPart.PAST, "「第1章」的摘要", 50), Trimmed(ContextPart.METHOD, "学到的偏好：对白短", 10), Trimmed(ContextPart.TEXT, "光标前的正文", 900),
            ),
            material = 30_000,
        )
        val b = PackBudget("第3章 空船", r)
        // 资料是系统消息里那四层（写法、设定、状态、前情），本章要点、正文另算。
        assertEquals(4 + 6 + 2, b.materialChars)
        assertEquals(30_000, b.materialLimit)
        assertEquals(100 to 8_000, b.inputTokens to b.budgetTokens)
        // 放不下的按文档归：省了几节、多少字；一节都没发出去的是整份没带。
        assertEquals(
            listOf(BudgetMiss("世界设定", 200, 2, whole = false), BudgetMiss("旧报", 300, 1, whole = true), BudgetMiss("写作规范", 40, 1, whole = true)),
            b.misses,
        )
    }

    @Test
    fun anEmptyWorkHasNothingToCount() {
        val b = PackBudget(null, null)
        assertEquals(0, b.materialChars)
        assertTrue(b.sections.isEmpty())
        assertFalse(b.misses.any())
        assertEquals(null, b.materialLimit)
    }
}
