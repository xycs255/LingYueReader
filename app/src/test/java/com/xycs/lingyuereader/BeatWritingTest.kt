package com.xycs.lingyuereader

import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.InlineMode
import com.xycs.lingyuereader.ai.WritePrompts
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 按节拍写：编辑器里只写某一拍，采纳后记成已写。 */
class BeatWritingTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: HttpServer
    private val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: WorkStore
    private lateinit var writing: WritingAi
    private var workId = ""
    private var chapterId = ""
    /** 写到这一拍时回一次错（只一次）。 */
    @Volatile private var failBeat = 0
    /** 写到这一拍时卡住，等测试放行。 */
    @Volatile private var holdBeat = 0
    private val hold = CountDownLatch(1)

    private val beatText = mapOf(1 to "沈默到了渡口，船不见了。", 2 to "杜娘开了门，说老周昨夜走了。", 3 to "老周的信在桌上压着。")

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/chat/completions") { ex ->
                val msgs = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages")
                val user = (0 until msgs.length()).map { msgs.getJSONObject(it) }.last { it.getString("role") == "user" }.getString("content")
                prompts += user
                val beat = Regex("只写第 (\\d+) 拍").find(user)?.groupValues?.get(1)?.toInt()
                if (beat != null && beat == failBeat) {
                    failBeat = 0
                    val bytes = """{"error":{"message":"模拟断线"}}""".toByteArray()
                    ex.sendResponseHeaders(400, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                    return@createContext
                }
                if (beat != null && beat == holdBeat) hold.await(30, TimeUnit.SECONDS)
                val answer = when {
                    "【当前阶段：审读】" in user -> """{"summary":["节拍齐全"],"missing":[],"issues":[]}"""
                    "拆成 3 到 8 拍" in user -> "好的，拆成三拍：\n1. 沈默赶到渡口，船不见了（800字）\n2. 杜娘开门\n3. 老周的信（约 500 字）"
                    beat != null -> beatText.getValue(beat)
                    else -> "整章一口气写完。"
                }
                val bytes = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer)).put("finish_reason", "stop")))
                    .toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                runCatching { ex.responseBody.use { it.write(bytes) } }
            }
            executor = java.util.concurrent.Executors.newCachedThreadPool()
            start()
        }
        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡口")
        workId = w.id
        chapterId = w.chapters[0].id
        store.addPackDoc(workId, PackKind.RULES, "检查规则", "字数：3000-3000\n")
        store.saveCard(workId, chapterId, ChapterCard(
            facts = "沈默到渡口，老周已经走了", hook = "老周留下一封信",
            beats = "1. 沈默赶到渡口，发现船不见了\n2. 杜娘开门，说老周昨夜走了\n3. 老周的信（500字）",
        ))
        val ai = AiAssistant(scope, null, bookFile = { _, _ -> null })
        ai.saveConfig(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:${server.address.port}/v1", model = "qwen3:8b"))
        writing = WritingAi(store, ai, scope) { }
    }

    @After
    fun tearDown() {
        hold.countDown()
        scope.cancel()
        server.stop(0)
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "等不到：$what" }
            Thread.sleep(20)
        }
    }

    private val key get() = workId to chapterId
    private fun beatPrompt(n: Int) = prompts.filter { "只写第 $n 拍" in it }
    @Test
    fun theEditorWritesOneBeatAndMarksItWrittenOnlyWhenAccepted() {
        val text = beatText.getValue(1)
        store.saveText(workId, chapterId, text, count = false)
        writing.writeInline(workId, chapterId, text, text.length, InlineMode.BEAT, beat = 2)
        waitFor("写第二拍") { writing.inline.value?.loading == false }
        val ask = beatPrompt(2).single()
        assertTrue(ask.contains("这一章写到光标处的正文"))
        assertTrue(ask.contains("  1. 沈默赶到渡口，发现船不见了（已写）"))
        assertTrue(ask.contains("写到哪里停：这次只写第 2 拍，写完它的事就停，别开始第 3 拍"))
        // 重写：还是这一拍。
        writing.retryInline()
        waitFor("重写第二拍") { writing.inline.value?.loading == false && beatPrompt(2).size == 2 }
        assertEquals(2, writing.inline.value?.beat)
        // 撤回不记。
        writing.discardInline()
        assertTrue(store.card(workId, chapterId).beatsDone.isEmpty())
        // 采纳才记成已写。
        writing.writeInline(workId, chapterId, text, text.length, InlineMode.BEAT, beat = 2)
        waitFor("再写第二拍") { writing.inline.value?.loading == false }
        assertTrue(writing.acceptInline(text) != null)
        waitFor("记成已写") { store.card(workId, chapterId).beatsDone == listOf(2) }
        assertEquals(text + "\n" + beatText.getValue(2), store.text(workId, chapterId))
    }

}
