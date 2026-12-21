package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.CheckRule
import com.xycs.lingyuereader.data.CheckRules
import com.xycs.lingyuereader.data.WorkAssist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 问题面板的那张单子：几个来源怎么合、怎么排、每类几条（状态行的“N 处问题”就是合计），键必须唯一（LazyColumn 撞键直接闪退）。
 * 以前的“建议”一类（写作建议、去 AI 腔的改法、AI 腔审读）删了（写作模式 v2 第 7 步）。
 */
class ProblemListTest {
    private val text = "林月嘴角勾起，推开客栈的门。\n老周点了点头，又点了点头。\n本章写到这里"

    private fun report() = CheckRules.check(
        text,
        CheckRules.parse("至多 1：点了点头\n字数：至少 100\n", "检查规则") + AiCliche.rules(WorkAssist(banned = listOf("推开客栈"))),
    )

    private fun keysUnique(list: List<Problem>) = assertEquals(list.map { it.key }.toSet().size, list.size)

    @Test
    fun theSourcesAddUp() {
        val list = collectProblems(text, report())
        val counts = problemCounts(list)
        // 规则：点了点头、字数，各一条（一条规则有几处也是一条）。
        assertEquals(2, counts[ProblemFilter.RULE])
        // AI 腔按处数：嘴角勾起（内置清单）、推开客栈（黑名单）。
        assertEquals(2, counts[ProblemFilter.CLICHE])
        assertEquals(4, counts[ProblemFilter.ALL])
        assertEquals(list.size, counts[ProblemFilter.ALL])
    }

    @Test
    fun sortedByPlaceWithWholeChapterFirst() {
        val list = collectProblems(text, report())
        // 整章的（字数不够）排最前；同一处的先规则、再 AI 腔。
        assertTrue((list.first() as Problem.Rule).hit.message.contains("少于 100"))
        val placed = list.drop(1)
        assertEquals(placed.map { it.order }.sorted(), placed.map { it.order })
        assertEquals(listOf(ProblemFilter.CLICHE, ProblemFilter.CLICHE, ProblemFilter.RULE), placed.map { it.filter })
        // 认条目不靠位置：同一条规则的几处 AI 腔各有各的键。
        keysUnique(list)
    }

    @Test
    fun nothingWhenNothingWasFound() {
        assertTrue(collectProblems("", null).isEmpty())
        assertEquals(0, problemCounts(emptyList())[ProblemFilter.ALL])
    }

    /** 原来在 ProblemKeysTest 里（那边起界面），只是算单子，挪到这里。 */
    @Test
    fun repeatedTermsOnOneLineAndSameNamedDocsGetUniqueKeys() {
        val repeated = "林月推开客栈的门，大概是累了。\n老周大概也累了。"
        val sameLine = CheckRules.parse("禁用：大概、大概\n", "检查规则")
        assertEquals(1, (sameLine.rules.single() as CheckRule.Count).terms.size)
        // 两份都叫“检查规则”的文档，同一行写着不同的词。
        val twoDocs = CheckRules.parseDocs(listOf("检查规则" to "禁用：大概\n", "检查规则" to "禁用：累了\n"))
        val report = CheckRules.check(repeated, twoDocs)
        assertEquals(2, report.hits.size)
        val list = collectProblems(repeated, report)
        assertEquals(2, list.size)
        keysUnique(list)
        // 黑名单里同一个说法存了两遍也一样。
        keysUnique(collectProblems(repeated, CheckRules.check(repeated, AiCliche.banned(listOf("推开客栈", "推开客栈")))))
    }
}
