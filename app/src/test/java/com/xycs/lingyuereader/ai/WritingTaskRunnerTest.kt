package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.WriteRecord
import com.xycs.lingyuereader.testing.FakeAiTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** “看 AI 收到了什么”和真正发出去的一致：经假 AI 通道发出，拿请求体对照组装记录和 AI 记录。 */
class WritingTaskRunnerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var book: DuDengBook
    private lateinit var fake: FakeAiTransport
    private lateinit var runner: WritingTaskRunner

    @Before
    fun setUp() {
        book = DuDengBook(tmp.newFolder("writing"))
        fake = FakeAiTransport.byFeature(
            AiFeature.INLINE to "林月把灯往里挪了挪。\n沈默没有回头。",
            AiFeature.REVIEW to """{"hook":{"line":"敲门","quote":"雨还没停。"},"payoff":{"line":"没有","quote":"林月站在渡口。"},"pacing":{"line":"短","quote":"雨还没停"}}""",
        )
        val ai = AiAssistant(scope, null, AiClient(fake), bookFile = { _, _ -> null })
        ai.saveConfig(book.config)
        runner = WritingTaskRunner(book.store, ai) { 1_000L }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun messages(body: String): Pair<String, String> {
        val m = JSONObject(body).getJSONArray("messages")
        val all = (0 until m.length()).map { m.getJSONObject(it) }
        return all.first { it.getString("role") == "system" }.getString("content") to all.last { it.getString("role") == "user" }.getString("content")
    }

    @Test
    fun theInspectRecordIsWhatWasSent() = runBlocking {
        val task = WritingTask.WritePoint(book.source(2).points[0], ask = "写得冷一点")
        val prepared = runner.prepare(task, book.workId, book.ch[2])
        val out = runner.run(task, book.workId, book.ch[2]) { }
        assertEquals("林月把灯往里挪了挪。\n沈默没有回头。", out.result.value)
        val (system, user) = messages(fake.requests.single().body)
        assertEquals(out.record.system, system)
        assertEquals(out.record.user, user)
        assertSame(out.record, runner.last.value)
        // 只组装不发，和发出去的一字不差。
        assertEquals(prepared.system, system)
        assertEquals(prepared.user, user)
        // 各块拼起来就是发出去的两条消息。
        assertEquals(system, WritingContext.preamble("渡灯记") + out.record.sections.filter { it.part.system }.joinToString("") { "\n\n" + it.text })
        assertEquals(user, out.record.sections.filter { !it.part.system }.joinToString("\n\n") { it.text })
        // 稳定前缀到“这次的任务”为止，后面是正文、这次要写的、作者的要求。
        assertTrue(user.substring(0, out.record.prefix).endsWith(out.record.sections.single { it.part == ContextPart.TASK }.text))
        out.record.sections.forEach { s -> assertTrue(s.part.title, s.text in (if (s.part.system) system else user)) }
        // 隐藏的、没到揭晓章的都不在请求体里。
        val body = fake.requests.single().body
        listOf("灯主是沈默的师父", "杜娘是灯主的女儿", "沈默暗中投靠了盐帮", "三个名字", "老周知道渡口下面有暗道", "最后灯熄了").forEach {
            assertFalse(it, it in body)
        }
        assertTrue(out.record.hidden.any { "灯主之谜" in it.what })

        // AI 记录里记了这一次，摘要和发出去的对得上（哈希、各块字数）。
        val log = book.store.aiLog(book.workId).single()
        assertEquals("写下一个要点", log.kind)
        assertEquals("写得冷一点", log.ask)
        assertEquals(out.answer, log.text)
        val c = log.context!!
        assertEquals(ContextRecord.sha256(system), c.systemHash)
        assertEquals(ContextRecord.sha256(user), c.userHash)
        assertEquals(out.record.sections.map { it.part to it.chars }, c.sections.map { it.part to it.chars })
        assertEquals(out.record.inputTokens, c.input)
        assertEquals(out.record.hidden, c.hidden)
        assertEquals(out.record.refs.map { it.tag to it.entry.id }, c.refs)
        assertFalse("记录里不存原文", "林月在渡口等船" in log.toJson().toString())
    }

    @Test
    fun aJsonTaskIsLoggedAndParsed() = runBlocking {
        val out = runner.run(WritingTask.ReaderCheck(), book.workId, book.ch[2])
        assertTrue(out.result.problems.toString(), out.result.ok)
        assertEquals("雨还没停。", out.result.value!!.hook!!.quote)
        assertEquals("读者快检", book.store.aiLog(book.workId).single().kind)
    }

    @Test
    fun aFailedRequestIsLoggedWithWhatWasSent() = runBlocking {
        try {
            runner.run(WritingTask.ThreeDirections(), book.workId, book.ch[2])
            fail("假通道没给走向准备回答，应该报错")
        } catch (e: Exception) {
            // 出错照样记一笔，带着这次发了什么。
        }
        val log = book.store.aiLog(book.workId).single()
        assertTrue(log.text.startsWith("出错："))
        assertEquals("给我 3 个走向", log.kind)
        assertNotNull(log.context)
        assertNotNull(runner.last.value)
    }

    @Test
    fun oldAndDamagedLogRecordsStillRead() {
        val summary = WritingTask.WritePoint(book.source(2).points[0]).build(book.source(2), book.config).summary()
        val record = WriteRecord("r1", 1, book.ch[2], "第3章", "写下一个要点", "", "正文", context = summary)
        assertEquals(record, WriteRecord.fromJson(record.toJson()))
        // 旧记录没有这一项。
        val old = record.toJson().apply { remove("context") }
        assertNull(WriteRecord.fromJson(old)!!.context)
        // 以后的版本、坏数据：记录照读，只是没有这一项。
        val future = record.toJson().apply { getJSONObject("context").put("format", 99) }
        assertNull(WriteRecord.fromJson(future)!!.context)
        val broken = record.toJson().apply { getJSONObject("context").put("sections", "坏了") }
        assertEquals("正文", WriteRecord.fromJson(broken)!!.text)
    }
}
