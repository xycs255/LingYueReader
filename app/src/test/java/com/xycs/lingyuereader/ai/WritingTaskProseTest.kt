package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.WritingDesk
import com.xycs.lingyuereader.WritingModel
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.ChapterPoint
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 写作台写正文（v2 的任务，[WritingTaskRunner]）的几样老保证。以前只在整章草稿的流程测试里查，草稿页删了搬到这里：
 * 作品设的温度和“写正文时先思考”只跟着写正文的请求走；回答到了输出上限被截断时，补在后面的说明不进正文；
 * 写的时候程序出了毛病（栈溢出这类）不闪退，那一块不会一直挂着“在写”。不起界面。作品《渡灯记》见 [DuDengBook]。
 */
class WritingTaskProseTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private val readerCheck = """{"hook":{"line":"敲门","quote":"雨还没停。"},"payoff":{"line":"没有","quote":"林月站在渡口。"},"pacing":{"line":"短","quote":"雨还没停"}}"""

    private fun assistant(book: DuDengBook, transport: AiTransport) =
        AiAssistant(scope, null, AiClient(transport), bookFile = { _, _ -> null }).also { it.saveConfig(book.config) }

    private fun point(id: String, text: String) = ChapterPoint(id, text)

    @Test
    fun temperatureAndThinkingGoOnlyWithProse() = runBlocking {
        val book = DuDengBook(tmp.newFolder("writing"))
        book.store.updateAssist(book.workId) { it.copy(temperature = 0.9f) }
        val fake = FakeAiTransport.byFeature(AiFeature.INLINE to "林月把灯往里挪了挪。", AiFeature.REVIEW to readerCheck)
        val runner = WritingTaskRunner(book.store, assistant(book, fake)) { 1_000L }

        runner.run(WritingTask.WritePoint(point("p1", "林月在渡口等到天黑")), book.workId, book.ch[2])
        val prose = JSONObject(fake.requests.last().body)
        assertEquals(0.9, prose.getDouble("temperature"), 1e-6)
        // 官方 DeepSeek V4 上默认不先思考。
        assertEquals("disabled", prose.getJSONObject("thinking").getString("type"))

        // 不写正文的（读者快检）照服务商默认：温度、思考都不写。
        runner.run(WritingTask.ReaderCheck(), book.workId, book.ch[2])
        val check = JSONObject(fake.requests.last().body)
        assertFalse(check.toString(), check.has("temperature"))
        assertFalse(check.toString(), check.has("thinking"))

        // 开了“写正文时先思考”：不再写关思考。
        book.store.updateAssist(book.workId) { it.copy(thinking = true) }
        runner.run(WritingTask.WritePoint(point("p1", "林月在渡口等到天黑")), book.workId, book.ch[2])
        assertFalse(JSONObject(fake.requests.last().body).has("thinking"))
    }

    @Test
    fun aTruncatedAnswerKeepsItsNoteOutOfTheText() = runBlocking {
        val book = DuDengBook(tmp.newFolder("writing"))
        val points = listOf(point("p1", "老周把灯挂上船头"), point("p2", "沈默没有上船"))
        book.store.updateCard(book.workId, book.ch[2]) { it.copy(points = points) }
        var answer = "老周把灯挂上船头。\n沈默站在渡口"
        val fake = FakeAiTransport(answer = { answer }, finish = { "length" })
        val runner = WritingTaskRunner(book.store, assistant(book, fake)) { 1_000L }

        val one = runner.run(WritingTask.WritePoint(points[0]), book.workId, book.ch[2])
        assertEquals("老周把灯挂上船头。\n沈默站在渡口", one.result.value)
        assertTrue(one.result.problems.toString(), one.result.problems.any { "截断" in it })

        // 一次写完剩下几条的：截断的说明也不进最后一块。
        answer = "【要点 1】\n老周把灯挂上船头。\n【要点 2】\n沈默站在渡口"
        val rest = runner.run(WritingTask.WriteRest(), book.workId, book.ch[2])
        assertEquals(listOf("老周把灯挂上船头。", "沈默站在渡口"), rest.result.value!!.map { it.text })
        assertTrue(rest.result.problems.toString(), rest.result.problems.any { "截断" in it })
    }

    /**
     * 只思考、一个字正文没写就到了输出上限：报错，不当成写了 0 字的正文（以前在旧的 AI 写界面上测，见 WritingThinkingUiTest）。
     */
    @Test
    fun anAnswerThatOnlyThoughtIsAnErrorNotEmptyProse() = runBlocking {
        val book = DuDengBook(tmp.newFolder("writing"))
        val points = listOf(point("p1", "老周把灯挂上船头"))
        book.store.updateCard(book.workId, book.ch[2]) { it.copy(points = points) }
        val fake = FakeAiTransport(answer = { "" }, finish = { "length" })
        val runner = WritingTaskRunner(book.store, assistant(book, fake)) { 1_000L }
        val error = try {
            val out = runner.run(WritingTask.WritePoint(points[0]), book.workId, book.ch[2])
            assertNull(out.result.value)
            out.result.error
        } catch (e: AiException) {
            e.message
        }
        assertFalse("要说清没写成", error.isNullOrBlank())
    }

    @Test
    fun aProgrammingErrorWhileWritingDoesNotCrashOrHang() {
        val book = DuDengBook(tmp.newFolder("writing"))
        val workId = book.workId
        val chapterId = book.ch[2]
        book.store.updateCard(workId, chapterId) { it.copy(points = listOf(point("p1", "林月在渡口等到天黑"))) }
        val fake = FakeAiTransport(answer = { throw StackOverflowError() })
        val ai = assistant(book, fake)
        val messages = CopyOnWriteArrayList<String>()
        val model = WritingModel(book.store, scope) { messages += it }
        // 用真的钟：盘上比这次启动还早的“在写”块读出来按上次没写完处理，假钟的 1000 毫秒会被当成那种。
        val desk = WritingDesk(model, WritingTaskRunner(book.store, ai), ai, scope, System::currentTimeMillis) { messages += it }
        val k = WritingDesk.key(workId, chapterId)

        desk.open(workId, chapterId)
        waitUntil("读到要点") { desk.points.value[k]?.points?.isNotEmpty() == true }
        val text = book.store.text(workId, chapterId)
        desk.writeNext(workId, chapterId, text, text.length)
        waitUntil({ "说一声没写成：$messages" }) { messages.any { it.startsWith("没写成") } }
        waitUntil("不再算在写") { desk.writingIds.value.isEmpty() }
        assertEquals(1, fake.requests.size)
        // 不用重开：这一块当场就标“没写成”，不会一直挂着“在写”。
        waitUntil({ "出错以后：${desk.blocks.value[k]}" }) {
            desk.blocks.value[k].orEmpty().let { it.size == 1 && it[0].state == BlockState.FAILED }
        }

        // 挂上的那块存在盘上；重开这一章，一个字没写出来的算没写成，不会一直“在写”。
        desk.open(workId, chapterId)
        waitUntil({ "重开以后：${desk.blocks.value[k]}" }) {
            desk.blocks.value[k].orEmpty().let { it.size == 1 && it[0].state == BlockState.FAILED }
        }
    }
}
