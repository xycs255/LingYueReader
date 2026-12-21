package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.PendingBlock
import com.xycs.lingyuereader.data.PendingBlocks
import com.xycs.lingyuereader.data.WorkAssist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 作品 AI 设置里的“学我的改法”（[WorkAssist.learnEdits]，默认开）：开着时收下待收块记下 AI 原稿、写正文带上学到的规则；
 * 关了两样都不做，已经学到的规则照旧存着（再打开就接着用）。存盘、备份见 [com.xycs.lingyuereader.data.WorkAssistWriteSettingsTest]。不起界面。作品《渡灯记》见 [DuDengBook]（学到了“对白后面少写神态”）。
 */
class LearnEditsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val rule = "对白后面少写神态"

    private fun accept(book: DuDengBook, body: String) {
        val chapterId = book.ch[2]
        val text = book.store.text(book.workId, chapterId)
        val block = PendingBlock(id = "b-" + body.length, anchor = PendingBlocks.anchor(text, text.length), text = body, state = BlockState.READY)
        book.store.saveBlocks(book.workId, chapterId, listOf(block))
        book.store.acceptBlock(book.workId, chapterId, block.id)
    }

    private fun originals(book: DuDengBook) = book.store.learning(book.workId).originals[book.ch[2]].orEmpty().map { it.text }

    private fun prose(book: DuDengBook): String {
        val src = book.source(2)
        return book.sent(WritingTask.WritePoint(src.points[0]).build(src, book.config))
    }

    @Test
    fun onByDefaultItRecordsAndSendsWhatWasLearned() {
        val book = DuDengBook(tmp.newFolder("writing"))
        assertTrue(book.store.assist(book.workId).learnEdits)
        accept(book, "沈默把灯放在桌上。")
        assertEquals(listOf("沈默把灯放在桌上。"), originals(book))
        assertTrue(rule in prose(book))
    }

    @Test
    fun offItNeitherRecordsNorSendsButKeepsTheRules() {
        val book = DuDengBook(tmp.newFolder("writing"))
        book.store.updateAssist(book.workId) { it.copy(learnEdits = false) }
        accept(book, "沈默把灯放在桌上。")
        book.store.recordAiText(book.workId, book.ch[2], "老周把船推开。")
        assertTrue(originals(book).isEmpty())
        assertFalse(prose(book).contains(rule))
        // 学到的规则还在盘上，打开就接着用。
        assertEquals(listOf(rule), book.store.assist(book.workId).learned)
        book.store.updateAssist(book.workId) { it.copy(learnEdits = true) }
        assertTrue(rule in prose(book))
    }

    @Test
    fun onlyWhatIsSentDependsOnTheSwitch() {
        val off = WorkAssist(learnEdits = false, learned = listOf(rule))
        assertEquals(emptyList<String>(), off.learnedForPrompt)
        assertEquals(listOf(rule), off.copy(learnEdits = true).learnedForPrompt)
    }
}
