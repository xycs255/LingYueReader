package com.xycs.lingyuereader.testing

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 测试代码的棘轮：新代码不再按坐标裸点文字，也不再自己抄等待函数、假 AI 服务（用 [ComposeUi]、[FakeAiServer]）。
 *
 * 还没迁移的文件列在下面，记着各有几处；只许变少。迁移（或改掉几处）以后把数字改小、到 0 就删掉那一行——
 * 数字没跟着改小也会失败，免得名单只增不减。
 */
class TestSourceRatchetTest {
    /** 裸点：onNodeWithText(…) / onNodeWithContentDescription(…) 直接 .performClick()，或 performScrollTo().performClick()。 */
    private val bareClick = Regex(
        """(?:onNodeWith(?:Text|ContentDescription)\((?:[^()"]|"(?:[^"\\]|\\.)*"|\((?:[^()"]|"(?:[^"\\]|\\.)*")*\))*\)|performScrollTo\(\))\s*\.performClick\(\)""",
    )

    /** 自己抄的假 AI 服务、等待函数。 */
    private val copiedHelper = Regex("""createContext\("/v1/chat/completions"\)|private (?:suspend )?fun waitFor\(""")

    private val clicksLeft = mapOf(
        "ui/AiUsageUiTest.kt" to 12,
        "ui/AutoScrollUiTest.kt" to 7,
        "ui/BookRulesUiTest.kt" to 10,
        "ui/CatalogBrowseUiTest.kt" to 2,
        "ui/ChineseConvertUiTest.kt" to 8,
        "ui/CrashLogUiTest.kt" to 6,
        "ui/CrossSelectionUiTest.kt" to 5,
        "ui/DictionaryUiTest.kt" to 12,
        "ui/EInkUiTest.kt" to 5,
        "ui/EyeCareUiTest.kt" to 4,
        "ui/FontUiTest.kt" to 3,
        "ui/FromEndRebuildUiTest.kt" to 1,
        "ui/GroupedFoundationUiTest.kt" to 5,
        "ui/ImportModeUiTest.kt" to 2,
        "ui/LedgerRoutesUiTest.kt" to 8,
        "ui/LedgerUiTest.kt" to 35,
        "ui/ListenSearchJumpUiTest.kt" to 4,
        "ui/NightReaderSheetUiTest.kt" to 2,
        "ui/OverlayUiTest.kt" to 10,
        "ui/PaperUiSnapshotTest.kt" to 27,
        "ui/QuoteCardTest.kt" to 5,
        "ui/ReadAloudUiTest.kt" to 8,
        "ui/ReaderEntriesUiTest.kt" to 12,
        "ui/ReaderPanelsMotionUiTest.kt" to 5,
        "ui/ReadingCuesTest.kt" to 2,
        "ui/ReadingLookTest.kt" to 5,
        "ui/RepeatProblemsUiTest.kt" to 1,
        "ui/ShelfAndSettingsUiTest.kt" to 4,
        "ui/ShelfGroupsUiTest.kt" to 7,
        "ui/StatsUiTest.kt" to 4,
        "ui/ThemeUiTest.kt" to 7,
        "ui/VisualTokensTest.kt" to 1,
        "ui/WritingBeatsUiTest.kt" to 15,
        "ui/WritingClicheUiTest.kt" to 17,
        "ui/WritingDetailSnapshotTest.kt" to 51,
        "ui/WritingDigestDialogUiTest.kt" to 2,
        "ui/WritingDigestUiTest.kt" to 12,
        "ui/WritingDraftLengthUiTest.kt" to 2,
        "ui/WritingDraftReferenceUiTest.kt" to 1,
        "ui/WritingDraftTaskUiTest.kt" to 3,
        "ui/WritingEditorKeyboardUiTest.kt" to 2,
        "ui/WritingEditorMotionUiTest.kt" to 2,
        "ui/WritingEditorTabsUiTest.kt" to 27,
        "ui/WritingEntriesUiTest.kt" to 29,
        "ui/WritingFinishUiTest.kt" to 9,
        "ui/WritingFormatUiTest.kt" to 16,
        "ui/WritingHandoffUiTest.kt" to 1,
        "ui/WritingImportPreviewUiTest.kt" to 13,
        "ui/WritingLearnUiTest.kt" to 5,
        "ui/WritingPackDocAiUiTest.kt" to 21,
        "ui/WritingPackGridSnapshotTest.kt" to 5,
        "ui/WritingPackGridUiTest.kt" to 9,
        "ui/WritingPlanUiTest.kt" to 13,
        "ui/WritingPolishUiTest.kt" to 4,
        "ui/WritingProblemsUiTest.kt" to 22,
        "ui/WritingProjectTreeUiTest.kt" to 6,
        "ui/WritingRound2UiTest.kt" to 22,
        "ui/WritingRulesUiTest.kt" to 9,
        "ui/WritingSecondBatchPanelsUiTest.kt" to 3,
        "ui/WritingSecondBatchUiTest.kt" to 6,
        "ui/WritingSelectionMenuUiTest.kt" to 2,
        "ui/WritingSelectionPendingUiTest.kt" to 5,
        "ui/WritingStreamUiTest.kt" to 1,
        "ui/WritingSyncUiTest.kt" to 17,
        "ui/WritingThinkingUiTest.kt" to 13,
        "ui/WritingUiTest.kt" to 21,
        "ui/WritingVariantsUiTest.kt" to 24,
        "ui/WritingWorkOverviewUiTest.kt" to 15,
    )

    private val copiesLeft = mapOf(
        "AiReadingFixesTest.kt" to 1,
        "BeatWritingTest.kt" to 2,
        "ChapterFinishFlowTest.kt" to 1,
        "DigestFlowTest.kt" to 1,
        "EditLearningFlowTest.kt" to 1,
        "HandoffFlowTest.kt" to 1,
        "OneClickDraftTest.kt" to 3,
        "PlanOptionsFlowTest.kt" to 1,
        "ProjectPreviousEndingTest.kt" to 1,
        "ProseCutoffFlowTest.kt" to 2,
        "ProseRequestTest.kt" to 1,
        "ProseStreamStressTest.kt" to 1,
        "ReferenceWriterTest.kt" to 2,
        "ReviewRequestSizeTest.kt" to 1,
        "ToneReviewFlowTest.kt" to 1,
        "WritingCrashTest.kt" to 1,
        "WritingMethodMapTest.kt" to 1,
        "WritingReferenceAiTest.kt" to 2,
        "WritingTaskFlightTest.kt" to 2,
        "WritingTemperatureTest.kt" to 1,
        "WritingThinkingTest.kt" to 1,
        "ai/AiEnhanceTest.kt" to 2,
        "data/StyleSamplesUseTest.kt" to 2,
        "ui/AiUsageUiTest.kt" to 2,
        "ui/LedgerRoutesUiTest.kt" to 1,
        "ui/LedgerUiTest.kt" to 1,
        "ui/PaperUiSnapshotTest.kt" to 1,
        "ui/UndoTipsTest.kt" to 1,
        "ui/WritingBeatsUiTest.kt" to 2,
        "ui/WritingChangeCardsUiTest.kt" to 1,
        "ui/WritingClicheUiTest.kt" to 2,
        "ui/WritingDetailSnapshotTest.kt" to 2,
        "ui/WritingDigestUiTest.kt" to 1,
        "ui/WritingDraftLengthUiTest.kt" to 2,
        "ui/WritingDraftReferenceUiTest.kt" to 2,
        "ui/WritingDraftTaskUiTest.kt" to 1,
        "ui/WritingEditorKeyboardUiTest.kt" to 1,
        "ui/WritingEditorMotionUiTest.kt" to 2,
        "ui/WritingEditorTabsUiTest.kt" to 2,
        "ui/WritingEntriesUiTest.kt" to 1,
        "ui/WritingFinishUiTest.kt" to 2,
        "ui/WritingFormatUiTest.kt" to 1,
        "ui/WritingHandoffUiTest.kt" to 1,
        "ui/WritingImportPreviewUiTest.kt" to 1,
        "ui/WritingLearnUiTest.kt" to 2,
        "ui/WritingPackAiUiTest.kt" to 2,
        "ui/WritingPackDocAiUiTest.kt" to 2,
        "ui/WritingPackGridSnapshotTest.kt" to 1,
        "ui/WritingPackGridUiTest.kt" to 1,
        "ui/WritingPlanUiTest.kt" to 1,
        "ui/WritingPolishUiTest.kt" to 1,
        "ui/WritingProblemsUiTest.kt" to 2,
        "ui/WritingRound2UiTest.kt" to 2,
        "ui/WritingRulesUiTest.kt" to 2,
        "ui/WritingSecondBatchUiTest.kt" to 1,
        "ui/WritingSelectionMenuUiTest.kt" to 2,
        "ui/WritingSelectionPendingUiTest.kt" to 2,
        "ui/WritingStreamUiTest.kt" to 2,
        "ui/WritingSyncUiTest.kt" to 2,
        "ui/WritingThinkingUiTest.kt" to 2,
        "ui/WritingVariantsUiTest.kt" to 2,
    )

    private val root: File by lazy {
        val cwd = File(requireNotNull(System.getProperty("user.dir")))
        val app = if (cwd.name == "app") cwd else File(cwd, "app")
        File(app, "src/test/java/com/xycs/lingyuereader")
    }

    /** 各文件（相对 com/xycs/lingyuereader/）里 [pattern] 出现几次；testing 包自己不算。 */
    private fun counts(pattern: Regex): Map<String, Int> = root.walkTopDown()
        .filter { it.isFile && it.extension == "kt" && !it.path.contains("/testing/") }
        .associate { it.relativeTo(root).invariantSeparatorsPath to pattern.findAll(it.readText()).count() }
        .filterValues { it > 0 }

    private fun check(what: String, pattern: Regex, allowed: Map<String, Int>) {
        assertTrue("找不到测试源码：$root", root.isDirectory)
        val now = counts(pattern)
        val problems = (now.keys + allowed.keys).sorted().mapNotNull { file ->
            val n = now[file] ?: 0
            val max = allowed[file] ?: 0
            when {
                n > max && max == 0 -> "$file 里有 $n 处${what}。用 ComposeUi / FakeAiServer（见 testing 包），不要加进名单。"
                n > max -> "$file 里的${what}从 $max 处多到了 $n 处。新写的用 ComposeUi / FakeAiServer。"
                n < max -> "$file 里的${what}只剩 $n 处了：把名单里的 $max 改成 $n${if (n == 0) "（也就是删掉这一行）" else ""}。"
                else -> null
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test
    fun noNewBareClicks() = check("裸点（按当时坐标点，不等它停稳）", bareClick, clicksLeft)

    @Test
    fun noNewCopiedWaitsOrFakeServers() = check("自抄的等待函数或假 AI 服务", copiedHelper, copiesLeft)
}
