package com.xycs.lingyuereader

import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.InlineMode
import com.xycs.lingyuereader.data.DraftBeats
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.ReferenceAnalysis
import com.xycs.lingyuereader.data.ReferencePart
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.importReference
import com.xycs.lingyuereader.data.referenceText
import com.xycs.lingyuereader.data.saveReferenceAnalysis
import com.xycs.lingyuereader.data.selectedChapterExcerpt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors

/** The reference is synthetic; the fake provider never reads a real book or touches a live API. */
class ReferenceWriterTest {
    @get:Rule val tmp = TemporaryFolder()
    private val executor = Executors.newCachedThreadPool()
    private lateinit var server: HttpServer
    private lateinit var scope: CoroutineScope
    private lateinit var storeRoot: File
    private lateinit var store: WorkStore
    private lateinit var assistant: AiAssistant
    private lateinit var writing: WritingAi
    private lateinit var workId: String
    private lateinit var chapterId: String
    private lateinit var referenceId: String
    private lateinit var referenceChapterId: String
    private lateinit var analysis: ReferenceAnalysis
    private lateinit var selectedText: String
    private val requests: MutableList<JSONObject> = Collections.synchronizedList(mutableListOf())
    private val original = "原稿标记：主角还在山路上。"
    private val drafted = "主角停在渡口，先听见木船撞岸，再决定要不要上船。"
    @Volatile private var modelAnswer = drafted
    /** 写正文的请求依次拿这里的回答（空了用 [modelAnswer]）；"HTTP 503" 是让这一次请求失败。 */
    private val createAnswers = java.util.concurrent.ConcurrentLinkedQueue<String>()
    /** 不为空时，写正文的请求流式先给 [streamFirst]，再等它放行才结束。 */
    @Volatile private var holdCreate: java.util.concurrent.CountDownLatch? = null
    @Volatile private var streamFirst = ""

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/chat/completions") { exchange ->
                val request = JSONObject(exchange.requestBody.readBytes().decodeToString())
                requests += request
                val hold = holdCreate
                if (hold != null) {
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    exchange.sendResponseHeaders(200, 0)
                    runCatching {
                        exchange.responseBody.use { out ->
                            val delta = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", streamFirst))))
                            out.write("data: $delta\n\n".toByteArray())
                            out.flush()
                            hold.await(15, java.util.concurrent.TimeUnit.SECONDS)
                            out.write("data: [DONE]\n\n".toByteArray())
                        }
                    }
                    return@createContext
                }
                val answer = createAnswers.poll() ?: modelAnswer
                if (answer == "HTTP 503") {
                    exchange.sendResponseHeaders(503, -1)
                    exchange.close()
                    return@createContext
                }
                val bytes = JSONObject().put("choices", JSONArray().put(JSONObject()
                    .put("message", JSONObject().put("content", answer))
                    .put("finish_reason", "stop")))
                    .put("usage", JSONObject().put("prompt_tokens", 100).put("completion_tokens", 30))
                    .toString().toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            this.executor = this@ReferenceWriterTest.executor
            start()
        }
        storeRoot = tmp.newFolder("reference-writing")
        store = WorkStore(storeRoot)
        val work = store.create("目标作品")
        workId = work.id
        chapterId = work.chapters.single().id
        store.saveText(workId, chapterId, original, count = false)
        store.saveCard(workId, chapterId, store.card(workId, chapterId).copy(
            facts = "人定事实：付出代价才能渡河。", boundary = "章末在对岸。"))
        val reference = store.importReference(workId, "合成范本.txt", """
            第一章 门前
            未选原文标记：他走过街角，看见旧铺子的招牌。
            已选原文标记：她先敲门，再听门里的人拒绝，然后换一种问法。
            “门还开吗？”她问。屋里的人没有回答，只把灯挪到窗边。
            未选结尾标记：后来天空亮了，她才离开。
            第二章 次日
            严禁发送别章标记：隔天的事与第一章无关。
        """.trimIndent())
        referenceId = reference.id
        referenceChapterId = reference.chapters.first().id
        val source = store.referenceText(workId, referenceId, referenceChapterId)!!
        val start = source.indexOf("已选原文标记")
        val end = source.indexOf("未选结尾标记")
        require(start >= 0 && end > start)
        val excerpt = store.selectedChapterExcerpt(workId, referenceId, referenceChapterId,
            ReferencePart.RANGE, maxChars = 500, start = start, end = end)!!
        selectedText = excerpt.text
        analysis = store.saveReferenceAnalysis(workId, ReferenceAnalysis.from(excerpt, chapterId,
            "old-target-fingerprint", "历史分析结论标记：旧稿应该写铺子；不能注入新稿。"))
        assistant = AiAssistant(scope, null, bookFile = { _, _ -> null })
        assistant.saveConfig(AiConfig(enabled = true, preset = AiPresets.CUSTOM,
            baseUrl = "http://127.0.0.1:${server.address.port}/v1", model = "test-model").withKey("test-key"))
        writing = WritingAi(store, assistant, scope) { }
    }

    @After fun tearDown() {
        scope.cancel()
        server.stop(0)
        executor.shutdownNow()
    }

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(15_000) {
        while (!condition()) delay(10)
    }

    private fun sentText(): String = requests.joinToString("\n") { request ->
        val messages = request.getJSONArray("messages")
        (0 until messages.length()).joinToString("\n") { messages.getJSONObject(it).getString("content") }
    }

    @Test fun selectedReferenceGuidesInlineWritingWithoutWritingTheManuscript() = runBlocking {
        writing.writeInline(workId, chapterId, original, original.length, InlineMode.CUSTOM, instruction = "写出渡河代价",
            referenceAnalysisId = analysis.id)
        waitFor { writing.inline.value?.loading == false }
        assertNull(writing.inline.value?.error)
        val sent = sentText()
        assertTrue(sent.contains("已选原文标记"))
        assertTrue(sent.contains("她先敲门，再听门里的人拒绝，然后换一种问法。"))
        assertFalse(sent.contains("未选原文标记"))
        assertFalse(sent.contains("未选结尾标记"))
        assertFalse(sent.contains("严禁发送别章标记"))
        assertFalse(sent.contains("历史分析结论标记"))
        assertTrue(sent.contains("人定事实"))
        assertTrue(writing.inline.value!!.text.contains("渡口"))
        assertEquals(original, store.text(workId, chapterId))
    }

    @Test fun missingOrDamagedSelectionFailsClosedBeforeAnyAiRequest() = runBlocking {
        suspend fun write(id: String) {
            writing.writeInline(workId, chapterId, original, original.length, InlineMode.WORDS, referenceAnalysisId = id)
            waitFor { writing.inline.value?.loading == false }
            assertTrue(writing.inline.value?.error?.isNotBlank() == true)
            assertTrue(requests.isEmpty())
            writing.discardInline()
        }
        write("missing")
        val path = java.io.File(store.referenceRoot(workId), "$referenceId/$referenceChapterId.txt")
        // Change only text outside the chosen range. A substring-only check would miss this.
        val savedSource = path.readText()
        assertTrue(savedSource.contains("未选原文标记"))
        path.writeText(savedSource.replace("未选原文标记", "未选原文修改"))
        write(analysis.id)
        path.writeText(savedSource)
        assertTrue(path.delete())
        write(analysis.id)
        assertEquals(original, store.text(workId, chapterId))
    }

    @Test fun inlineReferenceNeedsAnExplicitAcceptAndRetryKeepsItsSource() = runBlocking {
        writing.writeInline(workId, chapterId, original, original.length, InlineMode.WORDS,
            referenceAnalysisId = analysis.id)
        waitFor { writing.inline.value?.loading == false }
        assertNull(writing.inline.value?.error)
        assertTrue(sentText().contains("已选原文标记"))
        assertEquals(original, store.text(workId, chapterId))
        requests.clear()
        writing.retryInline()
        waitFor { writing.inline.value?.loading == false && requests.isNotEmpty() }
        assertTrue(sentText().contains("已选原文标记"))
        assertEquals(original, store.text(workId, chapterId))
    }

    @Test fun copiedSourceIsRejectedAndCannotBeAccepted() = runBlocking {
        assertTrue(selectedText.length > 30)
        modelAnswer = selectedText
        writing.writeInline(workId, chapterId, original, original.length, InlineMode.WORDS,
            referenceAnalysisId = analysis.id)
        waitFor { writing.inline.value?.loading == false }
        assertTrue(writing.inline.value?.error?.isNotBlank() == true)
        assertNull(writing.acceptInline(original))
        assertEquals(original, store.text(workId, chapterId))
    }

    @Test fun withoutReferenceWritingStillWorksAndDoesNotSeeSource() = runBlocking {
        writing.writeInline(workId, chapterId, original, original.length, InlineMode.WORDS)
        waitFor { writing.inline.value?.loading == false }
        assertNull(writing.inline.value?.error)
        assertFalse(sentText().contains("已选原文标记"))
        assertEquals(original, store.text(workId, chapterId))
    }
}
