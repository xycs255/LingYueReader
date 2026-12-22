package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 回答怎么结束的（截断、拒答）跟着回答走，不再接在正文末尾：存进历史、提要缓存、复制走的都只有回答本身。 */
class AiAnswerEndTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var text = "林月把灯挂上船头，"
    private var finish = "length"
    private val fake = FakeAiTransport({ text }, finish = { finish })
    private val book = AiBook("b", "渡灯", null, BookContent("渡灯", null, listOf(Chapter("第一章", listOf(Block.Para("林月推开竹门。"))))))

    private fun assistant() = AiAssistant(scope, null, AiClient(fake)) { _, name -> File(tmp.root, name) }
        .also { it.saveConfig(AiConfig(enabled = true).withKey("sk-test")) }

    @After
    fun tearDown() = scope.cancel()

    private fun AiAssistant.answered(): AiTurn {
        waitUntil("答完") { session.value?.turns?.lastOrNull()?.loading == false }
        return session.value!!.turns.last()
    }

    @Test
    fun aTruncatedAnswerIsOnlyTheAnswer() {
        val ai = assistant()
        ai.startSelection(book, "竹门", "林月推开竹门。", "第一章")
        ai.ask("谁推的门？")
        val turn = ai.answered()
        assertEquals("林月把灯挂上船头，", turn.answer)
        assertEquals("怎么停的跟着这一轮走，界面显示在回答外面", AiEnd.TRUNCATED, turn.end)
        waitUntil("存进历史") { ai.history("b").list().isNotEmpty() }
        val saved = ai.history("b").load(ai.history("b").list().single().id)!!
        assertEquals("林月把灯挂上船头，", saved.turns.single().answer)
        assertEquals(AiEnd.TRUNCATED, saved.turns.single().end)

        // 接着问：上一轮发回去的也只有回答本身。
        finish = "stop"
        ai.ask("然后呢？")
        assertNull(ai.answered().end)
        val sent = JSONObject(fake.requests.last().body).getJSONArray("messages")
        assertEquals("林月把灯挂上船头，", sent.getJSONObject(sent.length() - 2).getString("content"))
    }

    /** 以前存下的对话把说明接在了正文里：照样原样显示。 */
    @Test
    fun oldHistoryKeepsTheSentenceItWasSavedWith() {
        val old = "林月把灯挂上船头，\n\n（回答太长，后面被截断了。）"
        val o = AiHistory.encode(AiSession(AiTask.AskBook(ReadPos(0, 0)), listOf(AiTurn("谁？", old, loading = false))))
        val turn = AiHistory.decode(o)!!.turns.single()
        assertEquals(old, turn.answer)
        assertNull(turn.end)
    }

    @Test
    fun aTruncatedRecapSaysSoWhenReopened() {
        val ai = assistant()
        ai.startRecap(book, ReadPos(0, 0))
        assertEquals(AiEnd.TRUNCATED, ai.answered().end)
        waitUntil("提要存下") { File(tmp.root, "ai-recap.json").exists() }
        ai.close()
        ai.startRecap(book, ReadPos(0, 0))
        assertEquals("林月把灯挂上船头，", ai.answered().answer)
        assertEquals(AiEnd.TRUNCATED, ai.answered().end)
        assertEquals("用的是存下的那份", 1, fake.requests.size)
    }

    /** 测试连接只给 32 个 token：先思考的模型还没开口就用完了，也是连上了。 */
    @Test
    fun aConnectionTestThatOnlyThoughtStillPasses() = runBlocking<Unit> {
        text = ""
        assertTrue(assistant().let { it.test(it.currentConfig) }.startsWith("连接正常"))
    }

    /** 写作任务：没写完放进 problems，AI 记录里正文和怎么停的分开记。开书、排章这类一行一章的，说明不再混进内容。 */
    @Test
    fun writingTasksReportItBesideTheResult() = runBlocking<Unit> {
        val du = DuDengBook(tmp.newFolder("writing"))
        text = "第1章：林月到渡口，船都拴着"
        val out = WritingTaskRunner(du.store, assistant()) { 1_000L }.run(WritingTask.FirstVolume(), du.workId, du.ch[2])
        assertEquals(AiEnd.TRUNCATED.problem, out.result.problems.first())
        assertEquals(listOf("林月到渡口，船都拴着"), out.result.value!!.map { it.text })
        val log = du.store.aiLog(du.workId).first()
        assertEquals(text, log.text)
        assertEquals(AiEnd.TRUNCATED, log.end)
    }

    @Test
    fun aRefusalWithNothingWrittenIsNotAnAnswer() {
        val ai = assistant()
        text = ""
        finish = "content_filter"
        ai.startRecap(book, ReadPos(0, 0))
        val turn = ai.answered()
        assertEquals("", turn.answer)
        assertEquals("模型拒绝回答这个问题。", turn.error)
        ai.close()
        assertNull("拒答的话不能当提要存下来", File(tmp.root, "ai-recap.json").takeIf { it.exists() })
    }
}
