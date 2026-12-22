package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.ai.ContextBudget
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.ReviewReason
import com.xycs.lingyuereader.data.ReviewState
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 审稿界面上不用起界面就能查的几样算法。 */
class ReviewLogicTest {
    @Test fun aSentenceIsShownInItsParagraph() {
        val text = "　　林月推开门。\n\n　　灯**灭**了。她没有回头。雨停了。\n　　沈默来了。"
        val at = text.indexOf("她没有回头。").let { it..it + 5 }
        assertEquals(ReviewAround("林月推开门。", "灯灭了。", "她没有回头。", "雨停了。", "沈默来了。"), ReviewAround.of(text, at))
        assertEquals(ReviewAround(null, "", "灯灭了。", "", null), ReviewAround.of("灯灭了。", 0..3))
    }

    @Test fun aRangeFollowsTheTextWhileTyping() {
        val text = "林月推开门。灯灭了。她没有回头。"
        val lamp = 6..9
        assertEquals(lamp, followRange(text, text, lamp))
        assertEquals("后面改了不动", lamp, followRange(text, text + "雨停了。", lamp))
        assertEquals("前面加字跟着挪", 8..11, followRange(text, "夜里" + text, lamp))
        assertEquals("前面删字跟着挪", 4..7, followRange(text, text.removePrefix("林月"), lamp))
        assertNull("改到里面了，等停下手重新对", followRange(text, text.replace("灯灭了", "灯忽然灭了"), lamp))
    }

    @Test fun aRewriteIsShownInWholePieces() {
        fun shown(before: String, after: String) = readable(com.xycs.lingyuereader.ai.TextDiff.diff(before, after)!!)
            .joinToString("") { when (it.kind) { com.xycs.lingyuereader.ai.TextDiff.Kind.SAME -> it.text; com.xycs.lingyuereader.ai.TextDiff.Kind.DELETED -> "[-${it.text}]"; else -> "[+${it.text}]" } }
        assertEquals("她[-心里涌起一股复杂情绪，仿佛江压着她][+攥着灯绳，也没有松开]。", shown("她心里涌起一股复杂情绪，仿佛江压着她。", "她攥着灯绳，也没有松开。"))
        assertEquals("隔得远的分开标", "[-林月][+她]推开那扇木门，[-灯灭了][+屋里一片黑]。", shown("林月推开那扇木门，灯灭了。", "她推开那扇木门，屋里一片黑。"))
    }

    @Test fun lastReadSaysTheChapterAndHowFar() {
        assertEquals("上次读到第三十七章 62%", lastReadLine("第三十七章 夜渡", 0.625f))
        assertEquals("上次读到楔子", lastReadLine("楔子", null))
        assertEquals("上次读到第一章 100%", lastReadLine("第一章", 1.4f))
    }

    @Test fun theOverviewCountsOnlyWhatIsStillToDo() {
        val chapters = listOf(WorkChapter("a", "第一章"), WorkChapter("b", "第二章"), WorkChapter("c", "第三章"))
        val work = Work("w", "渡灯", volumes = listOf(Volume("v", "正文", chapters)))
        val marks = listOf(
            ReviewMark("1", "c", "一"), ReviewMark("2", "a", "二"), ReviewMark("3", "a", "三"),
            ReviewMark("4", "b", "四", state = ReviewState.EDITED), ReviewMark("5", "删掉的章", "五"),
        )
        val overview = ReviewOverview.of(work, marks, null)
        assertEquals(listOf("第一章" to 2, "第三章" to 1), overview.chapters.map { it.first.title to it.second })
        assertEquals(3, overview.todo)
    }

    @Test fun markedLinesComeFirstAmongTheProblems() {
        val mark = ReviewMark("m", "c", "灯灭了。", reasons = setOf(ReviewReason.AWKWARD))
        val problems = collectProblems("灯灭了。", null, reviews = listOf(mark to 0..3))
        assertEquals(listOf(ProblemFilter.REVIEW), problems.map { it.filter })
        assertEquals(1, problemCounts(problems)[ProblemFilter.REVIEW])
        assertEquals("筛选里紧跟“全部”", 1, ProblemFilter.REVIEW.ordinal)
    }

    @Test fun theAiAnswerIsSplitIntoReasonAndLine() {
        val sent = ContextRecord("t", "w", "c", "第一章", "", "", emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), ContextBudget(8_000), 0, 0, "", "")
        fun parse(s: String) = WritingTask.ReviewLine(0, 4).parse(s, sent)
        assertEquals(WritingTask.LineEdit("灯一下子灭了。", "原句太平"), parse("理由：原句太平\n改后：灯一下子灭了。").value)
        assertEquals("换了写法也认", WritingTask.LineEdit("灯一下子灭了。", "原句太平"), parse("**理由**：原句太平\n**改后：** 灯一下子灭了。").value)
        assertEquals("没按格式写的整段算改后", WritingTask.LineEdit("灯一下子灭了。", ""), parse("灯一下子灭了。").value)
        assertNull(parse("").value)
        assertTrue(parse("").error!!.isNotBlank())
    }
}
