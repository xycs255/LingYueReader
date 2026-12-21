package com.xycs.lingyuereader.ui

import androidx.compose.ui.text.TextRange
import com.xycs.lingyuereader.data.ChapterStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ✦ 的推荐只是到写作台、收尾的入口，不会自己改稿。旧的 AI 写、改稿、灵感、去 AI 腔、写第 N 拍删了（写作模式 v2 第 7 步），
 * 推荐里只剩解锁、设置 AI、写、选中改、这章写完了。
 */
class WritingEditorToolsUiTest {
    private fun recommendation(
        text: CharSequence = "主角推开门。",
        selection: TextRange = TextRange(text.length),
        status: ChapterStatus = ChapterStatus.DRAFT,
        ready: Boolean = true,
    ) = editorRecommendation(text, selection, status, ready)

    private fun recommend(
        text: CharSequence = "主角推开门。",
        selection: TextRange = TextRange(text.length),
        status: ChapterStatus = ChapterStatus.DRAFT,
        ready: Boolean = true,
    ) = recommendation(text, selection, status, ready).kind

    @Test fun aFinalChapterRequiresUnlockBeforeAnyAiAction() {
        assertEquals(EditorRecommendationKind.UNLOCK, recommend(status = ChapterStatus.FINAL))
        assertEquals(EditorRecommendationKind.UNLOCK, recommend(status = ChapterStatus.FINAL, ready = false))
    }

    @Test fun missingAiConfigurationLeadsToSettings() {
        assertEquals(EditorRecommendationKind.CONFIGURE_AI, recommend(ready = false))
    }

    @Test fun selectedTextGetsTheDeskRevisionAndEverythingElseWrites() {
        val selected = recommendation(selection = TextRange(0, 2))
        assertEquals(EditorRecommendationKind.REVISE_SELECTION, selected.kind)
        assertEquals("选中改", selected.label)
        assertEquals("已选 2 字", selected.reason)
        assertEquals(EditorRecommendationKind.WRITE, recommend(text = "", selection = TextRange(0)))
        // 修订中的章和别的章一样写下去。
        assertEquals(EditorRecommendationKind.WRITE, recommend(status = ChapterStatus.REVISION))
        assertEquals("写", recommendation().label)
    }

    /**
     * 这章写完了：要点都写过了，或字数到了目标篇幅的下限，才推荐；空章、选了字、定稿章照旧是原来那几样。
     */
    @Test fun aFinishedChapterIsRecommended() {
        assertEquals("本章 3 条要点都写完了", finishHint(pointCount = 3, pointsLeft = false, words = 10, minWords = null))
        assertEquals(null, finishHint(pointCount = 3, pointsLeft = true, words = 10, minWords = null))
        assertEquals(null, finishHint(pointCount = 0, pointsLeft = false, words = 10, minWords = null))
        assertEquals("已写 3000 字，到了目标篇幅", finishHint(pointCount = 0, pointsLeft = false, words = 3000, minWords = 3000))
        assertEquals(null, finishHint(pointCount = 0, pointsLeft = false, words = 2999, minWords = 3000))
        assertEquals("已写 3200 字，到了目标篇幅", finishHint(pointCount = 3, pointsLeft = true, words = 3200, minWords = 3000))

        val done = "本章 3 条要点都写完了"
        val result = editorRecommendation("主角推开门。", TextRange(6), ChapterStatus.DRAFT, true, finished = done)
        assertEquals(EditorRecommendationKind.FINISH_CHAPTER, result.kind)
        assertEquals("这章写完了", result.label)
        assertEquals(done, result.reason)
        assertEquals(EditorRecommendationKind.WRITE, editorRecommendation("", TextRange(0), ChapterStatus.DRAFT, true, finished = done).kind)
        assertEquals(EditorRecommendationKind.REVISE_SELECTION, editorRecommendation("主角推开门。", TextRange(0, 2), ChapterStatus.DRAFT, true, finished = done).kind)
        assertEquals(EditorRecommendationKind.FINISH_CHAPTER, editorRecommendation("主角推开门。", TextRange(6), ChapterStatus.REVISION, true, finished = done).kind)
        assertEquals(EditorRecommendationKind.UNLOCK, editorRecommendation("主角推开门。", TextRange(6), ChapterStatus.FINAL, true, finished = done).kind)
        assertEquals(EditorRecommendationKind.CONFIGURE_AI, editorRecommendation("主角推开门。", TextRange(6), ChapterStatus.DRAFT, false, finished = done).kind)
    }

    /** 空章：推荐写作台的“写”（按要点写一段，先放进待收块）。 */
    @Test fun anEmptyChapterIsRecommendedTheDesk() {
        val empty = editorRecommendation("", TextRange(0), ChapterStatus.DRAFT, true)
        assertEquals(EditorRecommendationKind.WRITE, empty.kind)
        assertEquals("写", empty.label)
        assertEquals("按要点写一段，先放在待收块里", empty.reason)
    }

    @Test fun selectionIsClampedAfterTextEdits() {
        assertEquals(EditorRecommendationKind.REVISE_SELECTION, recommend(text = "主角", selection = TextRange(0, 200)))
        assertEquals(EditorRecommendationKind.WRITE, recommend(text = "主角", selection = TextRange(200)))
    }

    @Test fun recommendationReadsLongTextWithoutCopyingTheWholeChapter() {
        val text = object : CharSequence {
            private val value = "主角推开门。"
            override val length: Int get() = value.length
            override fun get(index: Int): Char = value[index]
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = value.subSequence(startIndex, endIndex)
            override fun toString(): String = error("The whole chapter must not be copied")
        }
        assertEquals(EditorRecommendationKind.REVISE_SELECTION,
            recommendation(text, selection = TextRange(0, 2)).kind)
    }

    // ---------- ✦ 按位置推荐 ----------

    private fun spark(text: String, selection: TextRange, status: ChapterStatus = ChapterStatus.DRAFT, finished: String? = null) =
        sparkActions(text, selection, status, true, finished = finished)

    private val two = "林月推开门。\n沈默坐在柜台后面。"

    @Test fun theCaretSpotIsReadFromTheTextAroundIt() {
        assertEquals(CaretSpot.EMPTY_CHAPTER, caretSpot("  \n", TextRange(1)))
        assertEquals(CaretSpot.SELECTION, caretSpot(two, TextRange(0, 2)))
        // 只选了空白不算选中。
        assertEquals(CaretSpot.BLANK_LINE, caretSpot("林月。\n \n沈默。", TextRange(4, 5)))
        assertEquals(CaretSpot.CHAPTER_END, caretSpot(two, TextRange(two.length)))
        assertEquals(CaretSpot.CHAPTER_END, caretSpot("$two\n\n", TextRange(two.length + 1)))
        assertEquals(CaretSpot.PARAGRAPH_END, caretSpot(two, TextRange(6)))
        assertEquals(CaretSpot.BLANK_LINE, caretSpot("林月推开门。\n\n沈默。", TextRange(7)))
        assertEquals(CaretSpot.MID_PARAGRAPH, caretSpot(two, TextRange(2)))
    }

    @Test fun aSelectionGetsTheDeskRevisionOnly() {
        val picked = spark(two, TextRange(0, 5))
        assertEquals(listOf(EditorRecommendationKind.REVISE_SELECTION), picked.map { it.kind })
        assertEquals("已选 5 字", picked[0].reason)
    }

    @Test fun theChapterEndGetsFinishingThenWriting() {
        assertEquals(listOf("写"), spark(two, TextRange(two.length)).map { it.label })
        val done = spark(two, TextRange(two.length), finished = "已写 2800 字，接近目标 3000 字")
        assertEquals(listOf(EditorRecommendationKind.FINISH_CHAPTER, EditorRecommendationKind.WRITE), done.map { it.kind })
        assertEquals("这章写完了", done[0].label)
        assertEquals("已写 2800 字，接近目标 3000 字", done[0].reason)
        // 不在章末：看着写完了也不推荐收尾。
        assertFalse(spark(two, TextRange(6), finished = "本章 3 条要点都写完了").any { it.kind == EditorRecommendationKind.FINISH_CHAPTER })
        assertEquals(2, spark(two, TextRange(two.length), status = ChapterStatus.REVISION, finished = "x").size)
    }

    @Test fun blankLinesParagraphEndsAndTheMiddleOfAParagraphAllWrite() {
        assertEquals(listOf("写"), spark(two, TextRange(6)).map { it.label })
        assertEquals(listOf("写"), spark("林月推开门。\n\n沈默。", TextRange(7)).map { it.label })
        assertEquals(listOf("写"), spark(two, TextRange(2)).map { it.label })
    }

    @Test fun anEmptyChapterIsWrittenAndLockedChaptersOnlyShowTheirState() {
        val empty = spark("", TextRange(0))
        assertEquals(listOf(EditorRecommendationKind.WRITE), empty.map { it.kind })
        assertEquals("写", empty[0].label)
        assertEquals(listOf(EditorRecommendationKind.UNLOCK), spark(two, TextRange(0, 2), status = ChapterStatus.FINAL).map { it.kind })
        assertEquals(listOf(EditorRecommendationKind.CONFIGURE_AI), sparkActions(two, TextRange(0, 2), ChapterStatus.DRAFT, false).map { it.kind })
    }

    @Test fun nearlyThereCountsFromNinetyPercent() {
        assertEquals("已写 2700 字，接近目标 3000 字", nearFinishHint(2700, 3000))
        assertEquals(null, nearFinishHint(2699, 3000))
        assertEquals(null, nearFinishHint(3000, 3000))
        assertEquals(null, nearFinishHint(2900, null))
    }

    // ---------- 标签归属 ----------

    /**
     * 改前的盘点：右上菜单、AI 条、工具四组、底栏的每一项（见 docs 里的盘点）；删掉的（更生动、挑错、读者点评、细纲卡，
     * 写作台换下来的整章草稿、三道审稿，第 7 步删的 AI 写、灵感、改稿、去 AI 腔、本章资料、写作范本）不在里面。
     */
    private val inventory = listOf(
        // 右上菜单
        "章节状态", "解锁修改", "这章写完了", "整理本章进设定包", "故事账本",
        "问题", "自动排版", "历史版本", "预览本章", "听本章", "改章名", "上一章", "下一章", "写下一章",
        // 工具四组里另有的
        "设定包", "整理入账",
    )

    /** 盘点里的每一项都在新位置上找得到：底栏的标签（最后一章、没定稿时最全）、右上“⋯”、顶栏箭头。 */
    @Test fun everyOldEntryHasANewHome() {
        val homes = EditorToolGroup.entries.flatMap { editorTabEntries(it, locked = false, lastChapter = true) } + EDITOR_OVERFLOW + EDITOR_TOP_BAR
        inventory.forEach { old ->
            assertTrue("“$old”没有去处", homes.any { old in it.legacy })
        }
        // 每一样都至少有一个位置，几个标签里不重复。
        EditorEntry.entries.forEach { assertTrue("${it.label} 没放进任何地方", it in homes) }
        val inTabs = EditorToolGroup.entries.flatMap { editorTabEntries(it, locked = false, lastChapter = true) }
        assertEquals(inTabs.size, inTabs.distinct().size)
        // 有大图标的一排三到五个：360dp 的屏上排得下一行。“标点”展开是一排标点，没有大图标。
        assertEquals(emptyList<EditorEntry>(), editorTabEntries(EditorToolGroup.PUNCTUATION, locked = false, lastChapter = true))
        (EditorToolGroup.entries - EditorToolGroup.PUNCTUATION).forEach { g ->
            assertTrue(g.label, editorTabEntries(g, locked = false, lastChapter = true).size in 3..5)
        }
    }

    /** 状态行放不下时：先省“你改过 x%”，再省字数、保存状态、章节状态。问题数不在这一行（挂在“查”的角标上）。 */
    @Test fun statusLineDropsEditedThenWordsThenSaving() {
        val all = EditorStatusPart.entries
        assertEquals(listOf(EditorStatusPart.STATE, EditorStatusPart.WORDS, EditorStatusPart.EDITED, EditorStatusPart.SAVING), all)
        val widths = mapOf(EditorStatusPart.STATE to 2, EditorStatusPart.WORDS to 5, EditorStatusPart.EDITED to 4, EditorStatusPart.SAVING to 3)
        fun fitsIn(n: Int): (List<EditorStatusPart>) -> Boolean = { l -> l.sumOf { widths.getValue(it) } <= n }
        assertEquals(all, editorStatusShown(all, fitsIn(100)))
        assertEquals(listOf(EditorStatusPart.STATE, EditorStatusPart.WORDS, EditorStatusPart.SAVING), editorStatusShown(all, fitsIn(13)))
        assertEquals(listOf(EditorStatusPart.STATE, EditorStatusPart.SAVING), editorStatusShown(all, fitsIn(9)))
        assertEquals(listOf(EditorStatusPart.STATE), editorStatusShown(all, fitsIn(4)))
        assertEquals(emptyList<EditorStatusPart>(), editorStatusShown(all, fitsIn(1)))
        // 没有 AI 写的字时照样按顺序省。
        val calm = all - EditorStatusPart.EDITED
        assertEquals(listOf(EditorStatusPart.STATE, EditorStatusPart.SAVING), editorStatusShown(calm, fitsIn(6)))
    }

    /** 360dp 宽的屏 ✦ 只显示标题、不显示理由；411dp 照旧带理由。 */
    @Test fun sparkReasonOnlyOnWiderScreens() {
        assertFalse(sparkShowsReason(360))
        assertFalse(sparkShowsReason(393))
        assertTrue(sparkShowsReason(411))
        assertTrue(sparkShowsReason(600))
    }

    /**
     * 右上“⋯”：这部书的“写作 AI 设置”；新叫法照 docs/design.md 的“入口与叫法”表，旧叫法留在 [EditorEntry.legacy] 里兜底。
     * 没设 AI 时 ✦ 叫“设置 AI 服务”（全局那页），和“写作 AI 设置”（这部书）分开。
     */
    @Test fun overflowKeepsTheRareOnesWithTheNewNames() {
        assertEquals(listOf("整理进设定包", "设定包", "写作 AI 设置"), EDITOR_OVERFLOW.map { it.label })
        listOf("整理本章进设定包", "整理入账").forEach { assertTrue(it, it in EditorEntry.SYNC.legacy) }
        assertEquals("设置 AI 服务", editorRecommendation("主角推开门。", TextRange(6), ChapterStatus.DRAFT, false).label)
    }

    @Test fun lockedAndLastChapterChangeOnlyWhatTheyShould() {
        assertFalse(EditorEntry.FINISH in editorTabEntries(EditorToolGroup.ORGANIZE, locked = true, lastChapter = false))
        assertEquals("解锁修改", entryLabel(EditorEntry.STATUS, locked = true))
        assertEquals("章节状态", entryLabel(EditorEntry.STATUS, locked = false))
        assertFalse(EditorEntry.NEW_CHAPTER in editorTabEntries(EditorToolGroup.MORE, locked = false, lastChapter = false))
        assertTrue(EditorEntry.NEW_CHAPTER in editorTabEntries(EditorToolGroup.MORE, locked = false, lastChapter = true))
        // 读屏：“标点”念“快捷标点”，底栏“更多”和右上“⋯”（更多）分开；没有标签叫“写”（和写作台的主按钮“写”重名）。
        assertEquals("标点", EditorToolGroup.PUNCTUATION.label)
        assertTrue(EditorToolGroup.entries.none { it.label == "写" })
        assertEquals("快捷标点", EditorToolGroup.PUNCTUATION.description)
        assertEquals("更多工具", EditorToolGroup.MORE.description)
    }
}
