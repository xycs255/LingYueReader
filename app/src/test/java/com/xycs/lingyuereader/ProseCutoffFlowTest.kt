package com.xycs.lingyuereader

import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.InlineMode
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.ProseBudget
import com.xycs.lingyuereader.data.WordCount
import com.xycs.lingyuereader.data.WorkStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors

/**
 * 本机收住：编辑器里“AI 写”一拍时，假 AI 流式写出远超上限的文字，在句末收住、断开请求，结果是完整句子并带说明；
 * 没超的不受影响。
 */
class ProseCutoffFlowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: HttpServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: WorkStore
    private lateinit var writing: WritingAi
    private var workId = ""
    private var chapterId = ""
    private val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** 哪些请求写个没完（按请求正文判断）。 */
    @Volatile private var endless: (String) -> Boolean = { false }
    /** 写个没完的请求里，客户端中途断开的（服务端往下写时出错）。 */
    private val aborted: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val sentence = "林月走过渡口，看见船不见了。"
    private fun short(user: String) = Regex("只写第 (\\d+) 拍").find(user)?.groupValues?.get(1)?.let { "第${it}拍：杜娘开了门。老周走了。" } ?: "沈默到了。"

    private fun start(rules: String, card: ChapterCard) {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/v1/chat/completions") { ex ->
                val msgs = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages")
                val user = (0 until msgs.length()).map { msgs.getJSONObject(it) }.last { it.getString("role") == "user" }.getString("content")
                prompts += user
                ex.responseHeaders.add("Content-Type", "text/event-stream")
                ex.sendResponseHeaders(200, 0)
                fun delta(text: String?, finish: String? = null) = JSONObject().put("choices", JSONArray().put(JSONObject().put("index", 0)
                    .put("delta", JSONObject().apply { if (text != null) put("content", text) }).put("finish_reason", finish ?: JSONObject.NULL)))
                try {
                    ex.responseBody.use { out ->
                        fun send(o: Any) {
                            out.write("data: $o\n\n".toByteArray())
                            out.flush()
                        }
                        if (endless(user)) {
                            // 两万多字，一小块一小块地写：客户端收住、断开以后，往下写会出错。
                            sentence.repeat(1_500).chunked(9).forEach {
                                send(delta(it))
                                Thread.sleep(1)
                            }
                        } else short(user).chunked(4).forEach { send(delta(it)) }
                        send(delta(null, "stop"))
                        send("[DONE]")
                    }
                } catch (e: IOException) {
                    if (endless(user)) aborted += user
                }
            }
            executor = Executors.newCachedThreadPool()
            start()
        }
        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡口")
        workId = w.id
        chapterId = w.chapters[0].id
        store.addPackDoc(workId, PackKind.RULES, "检查规则", rules)
        store.saveCard(workId, chapterId, card)
        val ai = AiAssistant(scope, null, bookFile = { _, _ -> null })
        ai.saveConfig(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:${server.address.port}/v1", model = "qwen3:8b"))
        writing = WritingAi(store, ai, scope) { }
    }

    @After
    fun tearDown() {
        scope.cancel()
        if (::server.isInitialized) server.stop(0)
    }

    private fun waitFor(what: String, done: () -> Boolean) {
        val until = System.currentTimeMillis() + 30_000
        while (!done()) {
            check(System.currentTimeMillis() < until) { "等不到：$what" }
            Thread.sleep(20)
        }
    }

    @Test
    fun theEditorCutsOneBeatToo() {
        start("字数：3500-6000\n", ChapterCard(facts = "林月到渡口，老周已经走了", hook = "老周留下一封信",
            beats = "1. 林月到渡口（400字）\n2. 杜娘开门，说老周走了（400字）\n3. 老周的信（400字）"))
        endless = { "只写第 2 拍" in it }
        val text = "林月到了渡口。"
        writing.writeInline(workId, chapterId, text, text.length, InlineMode.BEAT, beat = 2)
        waitFor("写完这一拍") { writing.inline.value?.loading == false }
        val w = writing.inline.value!!
        assertNull(w.error)
        val written = w.text.removePrefix("\n")
        val words = WordCount.of(written)
        val cap = ProseBudget.of(400).cutoff
        assertTrue("这一拍 $words 字", words in (cap + 1)..(cap + sentence.length))
        assertTrue(written.endsWith("。"))
        assertEquals("这一拍写长了，在 $words 字处收住了", w.note)
        waitFor("服务端发现断开") { aborted.isNotEmpty() }
    }

    @Test
    fun aBeatWithinItsLengthIsLeftAlone() {
        start("字数：3500-6000\n", ChapterCard(facts = "林月到渡口，老周已经走了", hook = "老周留下一封信",
            beats = "1. 林月到渡口（400字）\n2. 杜娘开门，说老周走了（400字）\n3. 老周的信（400字）"))
        val text = "林月到了渡口。"
        writing.writeInline(workId, chapterId, text, text.length, InlineMode.BEAT, beat = 2)
        waitFor("写完这一拍") { writing.inline.value?.loading == false }
        val w = writing.inline.value!!
        assertNull(w.error)
        assertEquals("第2拍：杜娘开了门。老周走了。", w.text.trim())
        assertNull(w.note)
        assertTrue(aborted.isEmpty())
    }
}
