package com.xycs.lingyuereader.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.RealtimeState
import com.xycs.lingyuereader.ai.WriteIssue
import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.CheckRules
import com.xycs.lingyuereader.data.RuleReport
import com.xycs.lingyuereader.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 问题面板的键必须唯一：LazyColumn 撞键直接闪退。
 * 几个来头都要挡住：同一行规则里写重复的词、两份同名的规则文档、重复的写作建议、重复的 AI 腔意见。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ProblemKeysTest {
    @get:Rule val compose = createComposeRule()

    private val text = "林月推开客栈的门，大概是累了。\n老周大概也累了。"

    private fun keysUnique(list: List<Problem>) = assertEquals(list.map { it.key }.toSet().size, list.size)

    @Test
    fun repeatedTermsOnOneLineAndSameNamedDocsGetUniqueKeys() {
        val sameLine = CheckRules.parse("禁用：大概、大概\n", "检查规则")
        assertEquals(1, (sameLine.rules.single() as com.xycs.lingyuereader.data.CheckRule.Count).terms.size)
        // 两份都叫“检查规则”的文档，同一行写着不同的词。
        val twoDocs = CheckRules.parseDocs(listOf("检查规则" to "禁用：大概\n", "检查规则" to "禁用：累了\n"))
        val report = CheckRules.check(text, twoDocs)
        assertEquals(2, report.hits.size)
        val list = collectProblems(text, report, emptyList(), null)
        assertEquals(2, list.size)
        keysUnique(list)
        // 黑名单里同一个说法存了两遍也一样。
        val banned = CheckRules.check(text, AiCliche.banned(listOf("推开客栈", "推开客栈")))
        keysUnique(collectProblems(text, banned, emptyList(), null))
        // 写作建议重复了也只列一条。
        val typo = WriteIssue("老周大概也累了。", "大概", "大约", "用词")
        keysUnique(collectProblems(text, null, listOf(typo, typo), null))
    }

    /** 实际渲染面板：基线上这里抛 “Key ... was already used”。 */
    @Test
    fun panelWithRepeatsRendersInsteadOfCrashing() {
        val dup = com.xycs.lingyuereader.data.ToneIssue("推开客栈的门", com.xycs.lingyuereader.data.ToneKind.LABEL, "情绪直说")
        val rules = CheckRules.parse("禁用：大概、大概\n", "检查规则")
        val report: RuleReport = CheckRules.check(text, rules)
        val problems = collectProblems(text, report, emptyList(), tones = listOf(dup, dup))
        val noop = ProblemActions({ _, _ -> }, {}, {}, {}, {})
        compose.setContent {
            LingYueTheme(Appearance(mode = ThemeMode.LIGHT)) { ProvideGroupedColors {
                ProblemsPanel(
                    problems, ProblemFilter.ALL, {}, text, report, hasRules = true, realtime = RealtimeState(), realtimeOn = false,
                    actions = noop, onClose = {}, onCliche = null, onOpenRules = {},
                )
            } }
        }
        compose.waitForIdle()
        assertEquals(1, compose.onAllNodesWithText("情绪直说").fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodesWithText("「大概」", substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** 作者常标不改的几类 AI 腔意见折成一行（按折了几条计数，键也唯一）；展开以后照常列。 */
    @Test
    fun oftenIgnoredToneKindsFoldIntoOneRow() {
        val label = com.xycs.lingyuereader.data.ToneIssue("大概是累了", com.xycs.lingyuereader.data.ToneKind.LABEL, "情绪直说")
        val other = com.xycs.lingyuereader.data.ToneIssue("老周大概也累了", com.xycs.lingyuereader.data.ToneKind.SUMMARY, "替读者总结")
        val muted = setOf(com.xycs.lingyuereader.data.ReviewTallies.tone(com.xycs.lingyuereader.data.ToneKind.LABEL))
        val folded = collectProblems(text, null, emptyList(), tones = listOf(label, other), muted = muted)
        keysUnique(folded)
        assertEquals(setOf(Problem.Folded(ProblemFilter.SUGGEST, 1)), folded.filterIsInstance<Problem.Folded>().toSet())
        assertEquals(2, problemCounts(folded)[ProblemFilter.ALL])
        val all = collectProblems(text, null, emptyList(), tones = listOf(label, other), muted = muted, unfold = true)
        assertTrue(all.none { it is Problem.Folded })
        assertEquals(2, all.size)
    }
}
