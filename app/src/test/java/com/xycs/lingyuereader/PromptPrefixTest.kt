package com.xycs.lingyuereader

import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiProtocol
import com.xycs.lingyuereader.ai.InlineMode
import com.xycs.lingyuereader.data.ChapterBriefs
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.Collections

/**
 * 写正文的系统提示开头（身份、作者的说明、写作规范，连同查阅说明）每章一字不差，服务商才能按相同开头缓存：
 * 写作规范太长要节选时不看这一章谁出场，写到出场人物的小节随本章资料带在后面。虚构作品《渡灯》。
 */
class PromptPrefixTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val systems: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var server: HttpServer
    private lateinit var store: WorkStore
    private lateinit var writing: WritingAi
    private var workId = ""
    private val chapters = mutableListOf<String>()

    private val cast = listOf("林月", "沈默", "老周", "杜娘", "顾长风")

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val body = JSONObject(ex.requestBody.readBytes().decodeToString())
                val msgs = body.getJSONArray("messages")
                val list = (0 until msgs.length()).map { msgs.getJSONObject(it) }
                systems += list.filter { it.getString("role") == "system" }.joinToString("\n") { it.getString("content") }
                val bytes = JSONObject().put("choices", JSONArray().put(JSONObject()
                    .put("message", JSONObject().put("content", "雾慢慢散了。")).put("finish_reason", "stop")))
                    .toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                runCatching { ex.responseBody.use { it.write(bytes) } }
            }
            executor = java.util.concurrent.Executors.newCachedThreadPool()
            start()
        }
        val port = server.address.port
        val client = AiClient { url -> URL("http://127.0.0.1:$port${url.path}").openConnection() as HttpURLConnection }
        val ai = AiAssistant(scope, null, client, bookFile = { _, _ -> null })
        ai.saveConfig(AiConfig(enabled = true, preset = AiPresets.DEEPSEEK, protocol = AiProtocol.OPENAI, baseUrl = "https://api.deepseek.com",
            model = AiPresets.DEEPSEEK_V4_PRO, keys = mapOf(AiPresets.DEEPSEEK to "sk-test")))
        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        workId = w.id
        chapters += w.chapters[0].id
        repeat(2) { chapters += store.addChapter(workId, w.volumes[0].id)!!.second.id }
        chapters.forEachIndexed { i, id -> store.renameChapter(workId, id, "第${i + 1}章") }
        store.addPackDoc(workId, PackKind.CHARACTER, "人物档案", "| 人物 | 身份 |\n|---|---|\n" + cast.joinToString("\n") { "| $it | 渡口一带的人 |" })
        // 一万多字的称谓与语气：每人一节，整份放不进开头。
        store.addPackDoc(workId, PackKind.VOICE, "称谓与语气", "# 称谓与语气\n" + cast.joinToString("\n") { n ->
            "## $n\n${n}说话的样子：" + "短句，少用语气词。".repeat(300)
        })
        store.addPackDoc(workId, PackKind.STYLE, "写作规范", "比喻一章不超过两处。")
        store.saveCard(workId, chapters[1], ChapterCard(facts = "林月到渡口等船。", pov = "林月"))
        store.saveCard(workId, chapters[2], ChapterCard(facts = "杜娘关了茶馆的门。", pov = "杜娘"))
        writing = WritingAi(store, ai, scope) { }
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.stop(0)
    }

    private fun writeOnce(chapterId: String, text: String): String {
        store.saveText(workId, chapterId, text, count = false)
        systems.clear()
        writing.writeInline(workId, chapterId, text, text.length, InlineMode.TO_END)
        val until = System.currentTimeMillis() + 60_000
        while (writing.inline.value?.loading != false) {
            check(System.currentTimeMillis() < until) { "等不到写完" }
            Thread.sleep(30)
        }
        return systems.single { "【作者的写作规范】" in it }
    }

    @Test
    fun theStablePrefixIsTheSameForChaptersWithDifferentCasts() {
        val two = writeOnce(chapters[1], "林月站在渡口。")
        val three = writeOnce(chapters[2], "杜娘拴好门闩。")
        val head2 = two.substringBefore("写第 2 章用得上的资料")
        val head3 = three.substringBefore("写第 3 章用得上的资料")
        assertTrue(head2.length < two.length && head3.length < three.length)
        assertEquals(head2, head3)
        // 开头里是节选的规范，加上紧跟着的查阅说明；没看出场人物，第一个人的那节没放进来。
        assertTrue("顾长风说话的样子" in head2 && head2.length > ChapterBriefs.STYLE_LIMIT / 2)
        assertTrue("【称谓与语气（节选）】" in head2 && "细节拿不准" in head2)
        assertFalse("林月说话的样子" in head2)
        // 写到这一章出场人物、开头没放的那节随本章资料带上；别的章不带。
        assertTrue("林月说话的样子" in two.substring(head2.length))
        assertFalse("林月说话的样子" in three)
    }
}
