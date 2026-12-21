package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiProtocol
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.PackTools
import com.xycs.lingyuereader.data.SourceIds
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.AiReply
import com.xycs.lingyuereader.testing.FakeAiServer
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URL

/**
 * 整理本章时 AI 先用工具读上一章再答，作者看得到它查了什么（“发给 AI 的内容”里的查阅记录）。
 * 以前这条走的是旧的 AI 写（WritingPackAiUiTest，起界面）；旧的 AI 写删了（写作模式 v2 第 7 步），
 * 用设定包工具的只剩整理本章，改在这里核对，不起界面。
 */
class SyncToolLookupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: FakeAiServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: WorkStore
    private lateinit var writing: WritingAi
    private var workId = ""
    private var firstId = ""
    private var secondId = ""
    private val firstText = "沈默进了城，在杜娘的茶馆落脚。"

    @Before
    fun setUp() {
        server = FakeAiServer(path = "/") { call ->
            val looked = call.messages.any { it.getString("role") == "tool" }
            val message = if (!looked && call.body.has("tools")) {
                JSONObject().put("role", "assistant").put("content", "我先看看第一章。").put(
                    "tool_calls",
                    JSONArray().put(JSONObject().put("id", "c1").put("type", "function").put("function", JSONObject().put("name", PackTools.READ_CHAPTER).put("arguments", "{\"chapter\":\"1\"}"))),
                )
            } else {
                JSONObject().put("role", "assistant").put("content", "这一章没有要整理的。")
            }
            AiReply.Raw(200, "application/json", JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message).put("finish_reason", if (looked) "stop" else "tool_calls"))).toString())
        }
        val port = server.port
        val client = AiClient { url -> URL("http://127.0.0.1:$port${url.path}").openConnection() as HttpURLConnection }
        val ai = AiAssistant(scope, null, client, bookFile = { _, _ -> null })
        ai.saveConfig(AiConfig(enabled = true, preset = AiPresets.DEEPSEEK, protocol = AiProtocol.OPENAI, baseUrl = "https://api.deepseek.com",
            model = AiPresets.DEEPSEEK_V4_PRO, keys = mapOf(AiPresets.DEEPSEEK to "sk-test")))

        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("长夜")
        workId = w.id
        firstId = w.chapters[0].id
        store.renameChapter(workId, firstId, "第一章 进城")
        store.saveText(workId, firstId, firstText, count = false)
        store.setStatus(workId, firstId, ChapterStatus.FINAL)
        val (_, two) = store.addChapter(workId, w.volumes[0].id, "第二章 雪夜")!!
        secondId = two.id
        store.saveText(workId, secondId, "雪夜里，沈默推开茶馆的门。", count = false)
        store.addPackDoc(workId, PackKind.INSTRUCTION, "使用说明", "先读本说明，再按需读取细纲。")
        store.addPackDoc(workId, PackKind.CHARACTER, "人物档案", "| 人物 | 想要 |\n|---|---|\n| 沈默 | 查清旧案 |\n| 杜娘 | 保住茶馆 |\n")
        writing = WritingAi(store, ai, scope) { }
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun waitForSync() {
        val until = System.currentTimeMillis() + 15_000
        while (writing.sync.value?.results.isNullOrEmpty()) {
            check(System.currentTimeMillis() < until) { "整理没有结束" }
            Thread.sleep(20)
        }
    }

    @Test
    fun theAiReadsWhatItNeedsThenAnswersAndTheAuthorSeesTheLookups() {
        writing.syncChapter(workId, secondId)
        waitForSync()

        val first = server.calls.first().body
        val system = server.calls.first().system
        // 作者的说明在最前（文档不改每次一样，能按相同开头缓存），这次的工作在后面。
        assertTrue(system.indexOf("【使用说明】") in 0 until system.indexOf("=== 这次的工作 ==="))
        assertEquals(PackTools.TOOLS.size, first.getJSONArray("tools").length())
        // 工具读到的第一章交回给 AI 了，带着来源编号。
        val second = server.calls[1].body.getJSONArray("messages")
        val returned = second.getJSONObject(second.length() - 1)
        assertEquals("tool", returned.getString("role"))
        val content = returned.getString("content")
        assertEquals(firstText, content.substringBefore('\n'))
        assertEquals("[来源 ${SourceIds.of("C", firstId, firstText)}]", content.substringAfter('\n'))
        // 作者看得到 AI 查了什么；查完“正在查”清空。
        assertEquals(listOf("读正文 第一章 进城"), writing.lastRequest.value!!.lookups)
        assertNull(writing.lookup.value)
    }
}
