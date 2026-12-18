package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.ChapterReview
import com.xycs.lingyuereader.data.DraftChecks
import com.xycs.lingyuereader.data.GateResult
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.QuoteMatch
import com.xycs.lingyuereader.data.ReviewCategory
import com.xycs.lingyuereader.data.ReviewEvidence
import com.xycs.lingyuereader.data.ReviewGate
import com.xycs.lingyuereader.data.ReviewIssue
import com.xycs.lingyuereader.data.ReviewSeverity
import com.xycs.lingyuereader.data.ReviewSource
import com.xycs.lingyuereader.data.ToneKind
import com.xycs.lingyuereader.data.WorkAssist
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 三道审稿的回答怎么读：原句对着正文核，事实意见核冲突来源，写法意见按轻重排、有上限；审读的系统提示是独立审读员。 */
class ReviewParseTest {
    private val text = "林月推开客栈的门，雨还在下。\n老周说：“沈默昨夜就走了。”\n她把半块玉佩攥在手里。"

    @Test
    fun quoteMatchIgnoresSpacesAndFullWidthPunctuationAndGivesBackTheOriginalSpan() {
        assertTrue(QuoteMatch.found(text, "老周说:\"沈默昨夜就走了.\""))
        assertEquals("老周说：“沈默昨夜就走了。”", QuoteMatch.locate(text, "老周说 : \"沈默昨夜就走了.\""))
        assertEquals("林月推开客栈的门", QuoteMatch.locate(text, "林月 推开 客栈的门"))
        assertNull(QuoteMatch.locate(text, "顾长风推开了门"))
        assertNull(QuoteMatch.locate(text, "  "))
        assertFalse(QuoteMatch.found(text, ""))
    }

    @Test
    fun aCraftIssueWithAFabricatedQuoteIsDroppedAndAFactIssueIsKeptForChecking() {
        val answer = """{"issues":[
            {"quote":"林月推开客栈的门","problem":"这时客栈已经关门","fix":"改成敲门"},
            {"quote":"顾长风在门外喊她","problem":"顾长风这时在京城","severity":"必改","category":"时间线"}]}"""
        val craft = WritePrompts.parseReview(answer, text, ReviewGate.CRAFT)!!
        assertEquals(listOf("这时客栈已经关门"), craft.map { it.problem })
        val fact = WritePrompts.parseReview(answer, text, ReviewGate.FACT)!!
        assertEquals(2, fact.size)
        val made = fact[1]
        assertFalse(made.located)
        assertTrue(made.pending)
        assertFalse(made.required)
        assertEquals(ReviewIssue.UNLOCATED + "顾长风这时在京城", made.problem)
        assertEquals(ReviewCategory.TIMELINE, made.category)
        assertEquals(ReviewSeverity.REQUIRED, made.severity)
        // 收尾只数核得上的。
        val review = ChapterReview(text.hashCode(), 1, listOf(GateResult(ReviewGate.FACT, fact)))
        assertEquals(1, review.gates.sumOf { g -> g.issues.count { it.open && !it.pending } })
    }

    @Test
    fun theQuoteIsStoredAsItAppearsInTheChapter() {
        val issue = WritePrompts.parseReview("""{"issues":[{"quote":"她把半块玉佩 攥在手里.","problem":"玉佩上一章丢了"}]}""", text)!!.single()
        assertEquals("她把半块玉佩攥在手里。", issue.quote)
        assertTrue(issue.located)
        assertNull(issue.category)
        assertNull(issue.severity)
    }

    @Test
    fun unknownCategoriesBecomeOtherAndSeveritiesAreRead() {
        val answer = """{"issues":[{"quote":"雨还在下","problem":"上一章说是晴天","category":"天气","severity":"可选"},
            {"quote":"雨还在下","problem":"时辰对不上","category":"null","severity":"随便"}]}"""
        val (a, b) = WritePrompts.parseReview(answer, text)!!
        assertEquals(ReviewCategory.OTHER, a.category)
        assertEquals(ReviewSeverity.OPTIONAL, a.severity)
        assertNull(b.category)
        assertNull(b.severity)
        assertEquals(ReviewCategory.POWER, ReviewCategory.of("能力/境界"))
        assertEquals(ReviewCategory.ADDRESS, ReviewCategory.of("ADDRESS"))
    }

    @Test
    fun craftIssuesAreSortedBySeverityAndCapped() {
        val many = (1..12).joinToString(",") { n ->
            val severity = if (n == 12) "必改" else if (n % 2 == 0) "可选" else "建议"
            """{"quote":"雨还在下","problem":"第 $n 条","severity":"$severity"}"""
        }
        val issues = WritePrompts.parseReview("""{"issues":[$many]}""", text, ReviewGate.CRAFT)!!
        // 一条必改加其余按轻重排的 STYLE_MAX 条。
        assertEquals(DraftChecks.STYLE_MAX + 1, issues.size)
        assertEquals("第 12 条", issues.first().problem)
        assertEquals(ReviewSeverity.SUGGESTED, issues[1].severity)
        assertEquals(ReviewSeverity.OPTIONAL, issues.last().severity)
        assertEquals(WritePrompts.TONE_MAX, DraftChecks.STYLE_MAX)
        // 必改的全留着（和 DraftChecks.parse 一样），只有其余的按上限截。
        val required = (1..10).joinToString(",") { n ->
            val level = if (n <= 9) "必改" else "建议"
            """{"quote":"雨还在下","problem":"第 $n 条","severity":"$level"}"""
        }
        val kept = WritePrompts.parseReview("""{"issues":[$required]}""", text, ReviewGate.CRAFT)!!
        assertEquals(10, kept.size)
        assertEquals(9, kept.count { it.severity == ReviewSeverity.REQUIRED })
        assertEquals("第 10 条", kept.last().problem)
        assertTrue("至多 ${DraftChecks.STYLE_MAX} 条" in WritePrompts.craftReview(text, "第三章", "少用成语"))
    }

    @Test
    fun factSourcesAreCheckedAgainstTheEvidence() {
        val entry = LedgerEntry(id = "l1", kind = LedgerKind.STATE, subject = "沈默", aspect = "位置", text = "沈默在京城养伤", from = 3,
            quote = "沈默被送回京城养伤，三个月下不了床。")
        val evidence = ReviewEvidence(listOf(ReviewEvidence.ledger(entry), ReviewSource("P_doc", "《人物档案》", "老周是渡口的船夫。")))
        val ref = ReviewEvidence.ledgerRef(entry)
        val answer = """{"issues":[
            {"quote":"沈默昨夜就走了","problem":"沈默这时在京城养伤","source_ref":"$ref","source_quote":"三个月下不了床"},
            {"quote":"雨还在下","problem":"老周不在场","source_ref":"P_doc","source_quote":"老周是镇上的里正"}]}"""
        val (located, missing) = WritePrompts.parseReview(answer, text, ReviewGate.FACT, evidence)!!
        assertEquals(true, located.sourceLocated)
        assertEquals("故事账本·第3章", located.sourceLabel)
        assertEquals("三个月下不了床", located.sourceQuote)
        assertEquals(false, missing.sourceLocated)
        assertEquals("", missing.sourceLabel)
        // 来源找不到照旧算没处理的问题，只是标“来源待核”。
        assertFalse(missing.pending)
        // 写法关不核来源。
        assertNull(WritePrompts.parseReview(answer, text, ReviewGate.CRAFT, evidence)!!.first().sourceLocated)
    }

    @Test
    fun oldReviewFilesStillReadAndNewFieldsRoundTrip() {
        val old = JSONObject("""{"textHash":5,"at":9,"gates":[{"gate":"FACT","at":9,"error":null,
            "issues":[{"quote":"雨还在下","problem":"上一章说是晴天","fix":"","state":"fixed"}]}]}""")
        val issue = ChapterReview.fromJson(old).gate(ReviewGate.FACT)!!.issues.single()
        assertEquals(ReviewIssue("雨还在下", "上一章说是晴天", "", ReviewIssue.FIXED), issue)
        assertTrue(issue.located)
        assertNull(issue.sourceLocated)
        // 没有新字段的条目写出来和以前一样。
        assertEquals(setOf("quote", "problem", "fix", "state"), issue.toJson().keys().asSequence().toSet())
        val full = ReviewIssue("雨还在下", "上一章说是晴天", "补一句", "", ReviewCategory.TIMELINE, ReviewSeverity.REQUIRED,
            located = false, sourceRef = "L_1", sourceQuote = "那天是晴天", sourceLabel = "故事账本·第2章", sourceLocated = true)
        val back = ChapterReview.fromJson(JSONObject(ChapterReview(1, 2, listOf(GateResult(ReviewGate.FACT, listOf(full)))).toJson().toString()))
        assertEquals(full, back.gate(ReviewGate.FACT)!!.issues.single())
    }

    @Test
    fun toneQuotesUseTheSameMatcher() {
        val answer = """{"issues":[{"kind":"${ToneKind.LABEL.label}","quote":"老周说:\"沈默昨夜就走了.\"","problem":"情绪直说"}]}"""
        val tone = WritePrompts.parseTone(answer, text)!!.single()
        // 首尾的引号照旧去掉，中间的全角标点照正文。
        assertEquals("老周说：“沈默昨夜就走了。", tone.quote)
        assertTrue(tone.quote in text)
    }

    @Test
    fun reviewSystemPromptsAreAnIndependentReviewer() {
        val assist = WorkAssist(style = "冷一点，少用形容词")
        listOf(
            WritePrompts.reviewerSystem("渡灯", assist, "【人物档案】老周是渡口的船夫"),
            WritePrompts.reviewSystem("渡灯", assist, "审读时先看承接", "【本次章节任务】"),
        ).forEach { s ->
            assertTrue(s.startsWith("你是独立审读员"))
            assertFalse("帮作者写" in s)
            assertFalse("保留作者的文风" in s)
            assertTrue("空数组是正常结果" in s)
            assertTrue("冷一点，少用形容词" in s)
        }
        assertTrue("老周是渡口的船夫" in WritePrompts.reviewerSystem("渡灯", assist, "【人物档案】老周是渡口的船夫"))
        // 改稿、写正文用的那份不变。
        assertTrue(WritePrompts.system("渡灯", WorkAssist()).startsWith("你是写作软件“灵阅”里的编辑助手"))
    }

    @Test
    fun theFactPromptAsksForSourcesOnlyWhenThereIsEvidence() {
        val plain = WritePrompts.factReview(text, "第三章", "")
        assertFalse("source_ref（来源编号）" in plain)
        assertTrue("category" in plain && "severity" in plain)
        val evidence = ReviewEvidence(listOf(ReviewSource("T_abc", "本次明确要求", "林月到了客栈")))
        val withSources = WritePrompts.factReview(text, "第三章", "", evidence = evidence)
        assertTrue("source_ref（来源编号）" in withSources)
        assertTrue("T_abc" in withSources)
        assertTrue("故事账本每条后面标了来源编号" in withSources)
    }
}
