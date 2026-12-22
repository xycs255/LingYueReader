package com.xycs.lingyuereader.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.HoldIssue
import com.xycs.lingyuereader.data.Holdings
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 问题面板里“事实”下数值与持有的对账（两处原句都给），深色下照样画。
 * “建议”下的“AI 查 AI 腔”删了（写作模式 v2 第 7 步），那几条跟着删了。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingSecondBatchPanelsUiTest {
    @get:Rule val compose = createComposeRule()

    private val text = "林月心头一暖，她很感动。\n她把青铜灯交给沈默。\n这一夜，她终于明白了什么叫守护。"

    private fun show(filter: ProblemFilter, problems: List<Problem>, actions: ProblemActions, dark: Boolean = false) {
        compose.setContent {
            LingYueTheme(Appearance(mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT)) { ProvideGroupedColors {
                ProblemsPanel(
                    problems, filter, {}, text, null, hasRules = false,
                    actions = actions, onClose = {}, onOpenRules = {},
                )
            } }
        }
        compose.waitForIdle()
    }

    private fun actions(ledger: () -> Unit = {}) = ProblemActions(jump = { _, _ -> }, ban = {}, openLedger = ledger)

    @Test
    fun aHoldingMismatchListsBothQuotesUnderFacts() {
        val lin = LedgerEntry(id = "lin", kind = LedgerKind.HOLD, text = "持有", subject = "林月", aspect = "青铜灯", from = 3, item = true,
            quote = "林月把青铜灯揣进怀里。", chapterId = "c3")
        val shen = LedgerEntry(id = "shen", kind = LedgerKind.HOLD, text = "持有", subject = "沈默", aspect = "青铜灯", from = 4, item = true,
            quote = "她把青铜灯交给沈默。", chapterId = "c4")
        val issue: HoldIssue = Holdings.check(listOf(lin, shen)).single()
        var ledger = 0
        show(ProblemFilter.FACT, collectProblems(text, null, holds = listOf(issue)), actions(ledger = { ledger++ }), dark = true)
        assertTrue(compose.onAllNodesWithText("事实 1").fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("同时在林月和沈默手里", substring = true).assertExists()
        compose.onNodeWithText("「林月把青铜灯揣进怀里。」", substring = true).assertExists()
        compose.onNodeWithText("「她把青铜灯交给沈默。」", substring = true).assertExists()
        compose.onNodeWithText("跳到原文").assertExists()
        compose.onNodeWithText("去账本").performClick()
        assertEquals(1, ledger)
    }
}
