package com.xycs.lingyuereader.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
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
 * 问题面板的键必须唯一：LazyColumn 撞键直接闪退。这里真的画一次面板（同一行规则里写了重复的词）；
 * 算单子的那几样（重复的词、两份同名的规则文档、黑名单存了两遍）在 [ProblemListTest]。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ProblemKeysTest {
    @get:Rule val compose = createComposeRule()

    private val text = "林月推开客栈的门，大概是累了。\n老周大概也累了。"

    private fun keysUnique(list: List<Problem>) = assertEquals(list.map { it.key }.toSet().size, list.size)

    /** 实际渲染面板：基线上这里抛 “Key ... was already used”。 */
    @Test
    fun panelWithRepeatsRendersInsteadOfCrashing() {
        val rules = CheckRules.parse("禁用：大概、大概\n", "检查规则")
        val report: RuleReport = CheckRules.check(text, rules)
        val problems = collectProblems(text, report)
        keysUnique(problems)
        val noop = ProblemActions(jump = { _, _ -> }, ban = {})
        compose.setContent {
            LingYueTheme(Appearance(mode = ThemeMode.LIGHT)) { ProvideGroupedColors {
                ProblemsPanel(
                    problems, ProblemFilter.ALL, {}, text, report, hasRules = true,
                    actions = noop, onClose = {}, onOpenRules = {},
                )
            } }
        }
        compose.waitForIdle()
        assertTrue(compose.onAllNodesWithText("「大概」", substring = true).fetchSemanticsNodes().isNotEmpty())
    }
}
