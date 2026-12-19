package com.xycs.lingyuereader

import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.LedgerOrigin
import com.xycs.lingyuereader.data.ReviewCategory
import com.xycs.lingyuereader.data.ReviewGate
import com.xycs.lingyuereader.data.ReviewIssue
import com.xycs.lingyuereader.data.ReviewSeverity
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 三道审稿的事实关（假的服务商，文字自造、人名虚构）：系统提示是独立审读员，账本每条带来源编号；
 * 引账本原句的意见能在本机定位，标出“故事账本·第几章”；原句对不上正文的留作待核、不拦收尾；来源找不到的标来源待核。
 */
class FactReviewFlowTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var server: HttpServer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: WorkStore
    private lateinit var writing: WritingAi
    private var workId = ""
    private var chapterId = ""
    private val asked = CopyOnWriteArrayList<Pair<String, String>>()

    private val text = "林月抬起右臂，稳稳接住了沈默抛来的刀。\n雨还在下。"

    /** 换一种回答（为空用 [answer]）：参数是系统提示和请求。 */
    @Volatile private var reply: ((String, String) -> String)? = null

    private fun answer(system: String, @Suppress("UNUSED_PARAMETER") user: String): String {
        val ref = Regex("\\[来源 (L_[0-9a-f]+)]").find(system)?.groupValues?.get(1).orEmpty()
        return JSONObject().put("issues", JSONArray()
            .put(JSONObject().put("quote", "林月抬起右臂，稳稳接住了沈默抛来的刀").put("category", "能力/境界").put("severity", "必改")
                .put("problem", "林月第一章摔断了右臂，这时抬不起来").put("source_ref", ref).put("source_quote", "林月在渡口摔断了右臂")
                .put("fix", "改用左手"))
            .put(JSONObject().put("quote", "顾长风推门进来").put("category", "时间线").put("severity", "必改")
                .put("problem", "顾长风这时在京城"))
            .put(JSONObject().put("quote", "雨还在下").put("category", "世界规则").put("severity", "建议")
                .put("problem", "上一章说是晴天").put("source_ref", "P_0000").put("source_quote", "那一天是个大晴天"))).toString()
    }

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val body = JSONObject(ex.requestBody.readBytes().decodeToString())
                val msgs = body.getJSONArray("messages").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
                val system = msgs.filter { it.optString("role") == "system" }.joinToString("\n") { it.optString("content") }
                val user = msgs.last { it.optString("role") == "user" }.optString("content")
                asked += system to user
                val content = if ("请做事实审稿" in user) (reply ?: ::answer)(system, user) else """{"issues":[]}"""
                val bytes = JSONObject().put("choices", JSONArray().put(JSONObject()
                    .put("message", JSONObject().put("content", content)).put("finish_reason", "stop"))).toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, bytes.size.toLong())
                runCatching { ex.responseBody.use { it.write(bytes) } }
            }
            executor = java.util.concurrent.Executors.newCachedThreadPool()
            start()
        }
        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        workId = w.id
        val one = w.chapters.single().id
        store.renameChapter(workId, one, "第一章 渡口")
        store.saveText(workId, one, "林月在渡口摔断了右臂，老周背她回了药铺。", count = false)
        store.setStatus(workId, one, ChapterStatus.FINAL)
        chapterId = store.addChapter(workId, w.volumes.single().id, "第二章 雨夜")!!.second.id
        store.saveText(workId, chapterId, text, count = false)
        store.applyLedger(workId, listOf(LedgerOp.Add(LedgerEntry(kind = LedgerKind.STATE, subject = "林月", aspect = "身体",
            text = "右臂断了", from = 1, quote = "林月在渡口摔断了右臂", chapterId = one, origin = LedgerOrigin.SYNC))), "整理第一章")
        val client = AiClient { _ -> URL("http://127.0.0.1:${server.address.port}/chat/completions").openConnection() as HttpURLConnection }
        val ai = AiAssistant(scope, null, client, bookFile = { _, _ -> null })
        ai.saveConfig(AiConfig(enabled = true).withKey("sk-test"))
        writing = WritingAi(store, ai, scope) {}
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.stop(0)
    }

    @Test
    fun factIssuesCarryALocatedLedgerSourceAndUnverifiableOnesAreMarked() {
        runBlocking { writing.startReview(workId, chapterId, text).join() }
        val (system, user) = asked.first { "请做事实审稿" in it.second }
        // 独立审读员，不是“帮作者写”的编辑助手；账本这一条带原句和来源编号。
        assertTrue("独立审读员" in system)
        assertFalse("帮作者写" in system)
        assertFalse("保留作者的文风" in system)
        assertTrue("右臂断了" in system && "原句「林月在渡口摔断了右臂」 [来源 L_" in system)
        assertTrue("source_ref（来源编号）" in user && "category" in user)

        val issues = store.review(workId, chapterId)!!.gate(ReviewGate.FACT)!!.issues
        assertEquals(3, issues.size)
        val arm = issues.single { "右臂" in it.problem }
        assertEquals(true, arm.sourceLocated)
        assertEquals("故事账本·第1章", arm.sourceLabel)
        assertEquals(ReviewCategory.POWER, arm.category)
        assertEquals(ReviewSeverity.REQUIRED, arm.severity)
        assertTrue(arm.required)
        val made = issues.single { "顾长风" in it.problem }
        assertTrue(made.pending)
        assertTrue(made.problem.startsWith(ReviewIssue.UNLOCATED))
        val rain = issues.single { "晴天" in it.problem }
        assertEquals(false, rain.sourceLocated)
        assertFalse(rain.pending)
        // 收尾只数核得上原句的：待核那一条不拦。
        assertEquals(2, issues.count { it.open && !it.pending })
    }

    @Test
    fun inAnOrdinaryWorkUnfinalisedLedgerLinesAndThePreviousEndingAreCheckableSources() {
        // 普通作品，第一章整理进了账本但没定稿：写第二章时账本和上一章结尾都给了 AI，审的时候也能拿来核。
        val one = store.get(workId)!!.chapters.first().id
        store.setStatus(workId, one, ChapterStatus.DRAFT, reason = "重写")
        reply = { system, user ->
            val ledger = Regex("\\[来源 (L_[0-9a-f]+)]").find(system)?.groupValues?.get(1).orEmpty()
            val ending = Regex("上一章结尾的来源编号是 ([A-Z]_[0-9a-f]+)").find(user)?.groupValues?.get(1).orEmpty()
            JSONObject().put("issues", JSONArray()
                .put(JSONObject().put("quote", "林月抬起右臂，稳稳接住了沈默抛来的刀").put("severity", "必改")
                    .put("problem", "右臂断了，抬不起来").put("source_ref", ledger).put("source_quote", "林月在渡口摔断了右臂"))
                .put(JSONObject().put("quote", "雨还在下").put("severity", "建议")
                    .put("problem", "上一章结尾是老周背她回药铺，没写下雨").put("source_ref", ending).put("source_quote", "老周背她回了药铺"))).toString()
        }
        runBlocking { writing.startReview(workId, chapterId, text).join() }
        val (system, user) = asked.first { "请做事实审稿" in it.second }
        assertTrue("原句「林月在渡口摔断了右臂」 [来源 L_" in system)
        // 上一章没定稿：结尾不在本章任务里，单给一个编号。
        assertTrue(Regex("上一章结尾的来源编号是 E_").containsMatchIn(user))
        val issues = store.review(workId, chapterId)!!.gate(ReviewGate.FACT)!!.issues
        val arm = issues.single { "右臂" in it.problem }
        assertEquals(true, arm.sourceLocated)
        assertEquals("故事账本·第1章", arm.sourceLabel)
        val rain = issues.single { "药铺" in it.problem }
        assertEquals(true, rain.sourceLocated)
        assertEquals("上一章《第一章 渡口》结尾（未定稿）", rain.sourceLabel)
    }
}
