package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.WritePrompts
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.ReferenceAnalysis
import com.xycs.lingyuereader.data.ReferencePart
import com.xycs.lingyuereader.data.StyleExample
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.importReference
import com.xycs.lingyuereader.data.saveReferenceAnalysis
import com.xycs.lingyuereader.data.selectedChapterExcerpt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.Collections
import com.xycs.lingyuereader.data.writingTask

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingDraftUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var c1 = ""
    private var c2 = ""
    private lateinit var server: HttpServer
    private val asked: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    @Volatile private var authorWritesSummary = false
    @Volatile private var validWorkflowReview = false
    /** 本稿审读回一条核得上来源的必改事实意见、一条写法建议。 */
    @Volatile private var findingsReview = false
    private val release = java.util.concurrent.CountDownLatch(1)

    private val seed = object : ExternalResource() {
        override fun before() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/chat/completions") { ex ->
                    val msgs = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages")
                    val system = (0 until msgs.length()).map { msgs.getJSONObject(it) }.firstOrNull { it.getString("role") == "system" }?.getString("content").orEmpty()
                    val user = msgs.getJSONObject(msgs.length() - 1).getString("content")
                    asked += system to user
                    if ("慢慢写" in user) {
                        // 流式回答：先给一句，停很久再给下一句（测试在中间停下）。
                        ex.responseHeaders.add("Content-Type", "text/event-stream")
                        ex.sendResponseHeaders(200, 0)
                        runCatching {
                            ex.responseBody.use { out ->
                                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"沈默走进雪里。\"}}]}\n\n".toByteArray())
                                out.flush()
                                // 等到测试结束（最多半分钟）才给下一句：测试一定是在写的途中停下的。
                                release.await(30, java.util.concurrent.TimeUnit.SECONDS)
                                out.write("data: {\"choices\":[{\"delta\":{\"content\":\"\\n他没有回头。\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n".toByteArray())
                            }
                        }
                        return@createContext
                    }
                    // 补写摘要写到第二章时，作者正好在细纲卡里自己写了摘要。
                    if ("概括这一章" in user && "旧稿一句。" in user && authorWritesSummary) {
                        WorkStore(writingDir).let { it.saveCard(workId, c2, it.card(workId, c2).copy(summary = "作者自己写的摘要")) }
                    }
                    val answer = when {
                        "交给下一章接着写" in user -> """{"scene":"渡口","people":[],"mood":"","open":[],"hook":""}"""
                        "只返回一个 JSON 对象" in user -> """{"nodes":[{"kind":"信息","label":"声响引题","quote":"夜里有人叩门"},{"kind":"动作","label":"靠近灯盏","quote":"移近灯盏"}],"dialogue":null}"""
                        validWorkflowReview && "【当前阶段：审读】" in user -> """{"summary":["对白语气需作者最终确认"],"missing":[],"issues":[]}"""
                        findingsReview && "【当前阶段：审读】" in user -> {
                            // 来源编号照请求里写的本章任务编号填，本机核得上。
                            val ref = Regex("本章任务来源编号是 ([^：]+)：").find(user)!!.groupValues[1]
                            JSONObject().put("summary", JSONArray()).put("missing", JSONArray()).put("issues", JSONArray()
                                .put(JSONObject().put("kind", "FACT").put("category", "时间线").put("quote", "杜娘把门打开，雪灌了进来。")
                                    .put("problem", "开门的时辰和细纲对不上").put("basis", "本章细纲：杜娘开门").put("source_ref", ref)
                                    .put("source_quote", "杜娘开门，门外来了人").put("fix", "照细纲改").put("required", true).put("severity", "必改"))
                                .put(JSONObject().put("kind", "CRAFT").put("quote", "“谁？”她问。").put("problem", "这句问话太短")
                                    .put("basis", "写作规范").put("fix", "多问一句").put("required", false).put("severity", "建议"))).toString()
                        }
                        "写到哪里停：写完整章" in user -> "第二章 来客\n\n　　杜娘把门打开，雪灌了进来。\n“谁？”她问。\n（本章完）"
                        "这一章已经写到这里" in user -> "门外的人没有回答。"
                        "概括这一章" in user -> "沈默进城，在杜娘的茶馆落脚。"
                        // 审稿：故意不按格式回答。
                        else -> "这一章写得很好，没有什么问题。"
                    }
                    val bytes = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer)).put("finish_reason", "stop")))
                        .toString().toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
                executor = java.util.concurrent.Executors.newCachedThreadPool()
                start()
            }
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:${server.address.port}/v1").putString("model", "test-model").commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜")
            store.saveText(w.id, w.chapters[0].id, "沈默进了城。天黑前，他推开了茶馆的门。")
            val (_, two) = store.addChapter(w.id, w.volumes[0].id)!!
            store.saveText(w.id, two.id, "旧稿一句。")
            store.saveCard(w.id, two.id, ChapterCard(facts = "杜娘开门，门外来了人", hook = "门外的人不说话"))
            store.addPackDoc(w.id, PackKind.RULES, "检查规则", "字数：至少 10\n")
            store.addPackDoc(w.id, PackKind.STYLE, "写作规范", "对白要短。")
            // 这里测的是整章一次写：关掉“缺细纲、节拍时 AI 先补上”（一键写本章另见 WritingOneClickUiTest）。
            store.updateAssist(w.id) { it.copy(draftPrep = false) }
            workId = w.id
            c1 = w.chapters[0].id
            c2 = two.id
        }

        override fun after() {
            release.countDown()
            server.stop(0)
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    /** 按钮可能先显示、等数据读好才可点（慢机器上更明显）：等它可点再点，点早了会被忽略。 */
    private fun waitForEnabled(text: String) = waitFor { compose.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }

    private fun waitFor(timeout: Long = 15_000, condition: () -> Boolean) = compose.waitUntil(timeout) {
        ShadowLooper.idleMainLooper()
        condition()
    }

    private fun waitForText(text: String) = waitFor { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    /**
     * 等 [text] 那一项停稳在屏幕里再点。滚过去时按当时的位置算滚多远，上方的资料、估算晚一步读完长高，会把它挤出屏幕；
     * 对话框刚弹出时也还在往上滑。按旧位置点下去会点空，后面干等到超时。先滚过去（[scroll]），在屏幕内、且连着两次位置没变再点。
     */
    private fun clickSteady(text: String, scroll: Boolean = true) {
        val node = compose.onNodeWithText(text)
        var last: Rect? = null
        waitFor {
            if (scroll) node.performScrollTo()
            val now = node.fetchSemanticsNode().boundsInRoot
            val screen = compose.onAllNodes(isRoot()).onFirst().fetchSemanticsNode().boundsInRoot
            val steady = now == last && now.top >= screen.top && now.bottom <= screen.bottom
            last = now
            steady
        }
        node.performClick()
    }

    /**
     * “写本章”可点以后，它上方的“写本章请求预算”还要等防抖（300 毫秒）、读完资料才估出来；估好时那一格多出几行，把按钮往下挤。
     * 满载的 runner 上这一下常常正好落在“算好按钮中心”和“按下去”之间：按下落在旧位置（已是预算文字），这一下就点空了，后面等写稿的那一步干等到超时。
     * 等预算估完（或报了估不了）、按钮不再挪动再点。
     */
    private fun waitForWriteReady() {
        waitForEnabled("写本章")
        waitFor { compose.onAllNodes(hasText("首轮输入约", substring = true) or hasText("暂不能估算本次用量", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    /** 每道审稿的结果写在卡片第一行，读屏念成“事实关：1 处”（组名里不再写状态）。 */
    private fun waitForGate(text: String) = waitFor { compose.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun chapterBudgetPreviewUsesLocalMaterialsWithoutSendingAiRequest() {
        WorkStore(writingDir).saveText(workId, c2, "")
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }

        waitForText("写本章请求预算")
        waitForText("test-model")
        waitForText("未设置此模型单价")
        assertTrue("估算本章材料不能自行发起 AI 请求", asked.isEmpty())
    }

    @Test
    fun authorSelectsARealReferenceBeforeAiWritesTheDraft() {
        val store = WorkStore(writingDir)
        val book = store.importReference(workId, "合成范本.txt", "第一章 门外\n夜里有人叩门。掌柜先问来者身份，等对方迟疑后才移近灯盏。")
        val excerpt = store.selectedChapterExcerpt(workId, book.id, book.chapters.single().id, ReferencePart.OPENING, 100)!!
        val analysis = store.saveReferenceAnalysis(workId, ReferenceAnalysis.from(excerpt, c2, "旧正文指纹",
            "此合成片段先给出声音，再通过一次对白和动作改变人物处境。"))
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("你的构思")
        waitForText("AI 拟写法")
        clickSteady("写作范本")
        // “不使用范本”也是“写作范本”那一行本来的值，等它证明不了对话框已弹出；等对话框里那一行范本本身出来再点。
        val referenceRow = "《${book.title}》 · ${book.chapters.single().title}"
        waitForText("按本章细纲和项目资料写")
        waitForText(referenceRow)
        clickSteady(referenceRow, scroll = false)
        waitFor { vm.companionReference(workId, c2) == analysis.id }
        waitForText("写法图与原文范围")
        assertTrue("范本细节应先收起，让写本章和候选稿更靠前",
            compose.onAllNodesWithText("生成写法图（会发送一次 AI 请求）").fetchSemanticsNodes().isEmpty())
        clickSteady("展开写法图与原文范围")
        waitFor { compose.onAllNodesWithContentDescription("范本开头，选中第", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue("选范本与看范围不能自行发起 AI 请求", asked.isEmpty())

        waitForEnabled("生成写法图（会发送一次 AI 请求）")
        clickSteady("生成写法图（会发送一次 AI 请求）")
        waitForText("声响引题")
        waitForText("靠近灯盏")
        assertEquals("写法图只由作者点击后请求一次", 1, asked.count { (_, user) -> "只返回一个 JSON 对象" in user })
        assertEquals("分析范本不能自行写正文", 0, asked.count { (_, user) -> "写到哪里停：写完整章" in user })
        clickSteady("写作范本")
        clickSteady("不使用范本", scroll = false)
        compose.waitForIdle()
        assertTrue("取消范本后不能露出上一张写法图", compose.onAllNodesWithText("声响引题", substring = true).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("写作范本").performClick()
        clickSteady("《${book.title}》 · ${book.chapters.single().title}", scroll = false)
        waitForText("声响引题")

        waitForWriteReady()
        clickSteady("写本章")
        waitFor { asked.any { (system, user) -> "夜里有人叩门" in system + user } }
        waitForText("杜娘把门打开")
        waitForText("来源：范本片段已核验 · 本章任务资料")
        assertEquals("AI 只应在作者点击写本章后写一版", 1, asked.count { (_, user) -> "写到哪里停：写完整章" in user })
        assertEquals("候选稿不能自动进入正文", "旧稿一句。", store.text(workId, c2))
    }

    @Test
    fun aiWritesTheChapterThenItGoesIntoTheText() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        // 先补写摘要：第一章有正文、没有摘要。
        compose.runOnUiThread { vm.writingAi.summarizeAll(workId) }
        waitFor { store.card(workId, c1).summary == "沈默进城，在杜娘的茶馆落脚。" }
        // 第二章也有正文，一并写了；细纲卡里原来的事实还在。
        waitFor { store.card(workId, c2).summary.isNotEmpty() }
        assertEquals("杜娘开门，门外来了人", store.card(workId, c2).facts)
        val todayBefore = store.stats().on(LocalDate.now())

        compose.runOnUiThread { vm.open(Screen.Editor(workId, c2)) }
        waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        // “写好了 2 章的摘要”的提示盖在底栏上：等它收起再点“写”。
        waitFor { compose.onAllNodesWithText("写好了", substring = true).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("AI 写作").performClick()
        compose.onNodeWithText("整章草稿").performClick()
        waitForText("这一章想怎么写")
        waitForWriteReady()
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("多写对白")
        waitForText("本章写作任务")
        // 改了要求：本章任务按新要求重编（防抖 500 毫秒）后，预算清掉重估。先等它开始重估，再等估完，不拿改要求前那份预算当“估好了”。
        waitForText("正在按本章资料估算")
        waitForWriteReady()
        clickSteady("写本章")
        waitForText("杜娘把门打开，雪灌了进来。")
        // 章名和“本章完”去掉了；草稿存下来了。
        waitFor { store.draft(workId, c2) == "杜娘把门打开，雪灌了进来。\n“谁？”她问。" }
        waitForText("来源：本章任务资料 · 未使用范本")
        waitForText("审读：未启用自动审读，请自行通读")
        val (system, user) = asked.first { "写到哪里停：写完整章" in it.second }
        // 任务卡（请求最后）：唯一的篇幅、作者这次的要求、本章细纲；上一章结尾在请求开头。
        val card = user.substringAfter(WritePrompts.CARD_HEADER)
        assertTrue("篇幅：不少于 10 字" in card)
        assertTrue("作者这次的要求：多写对白" in card)
        assertTrue("本章必须成立的事：杜娘开门，门外来了人" in card)
        assertTrue(user.startsWith("上一章结尾：\n沈默进了城。"))
        // 作者的写作规范、检查规则只在系统提示里放一份；检查规则里的字数不交给模型（篇幅只在任务卡里说）。
        assertTrue("对白要短。" in system && "对白要短。" !in user)
        assertFalse("字数：至少 10" in system + user)
        // 前一章的摘要当前情带上了；写正文的系统提示从合写搭档的身份起，不整份放设定包。
        assertTrue("【前情·第 1 章 第1章】\n沈默进城，在杜娘的茶馆落脚。" in system)
        assertTrue(system.startsWith("你是和作者一起写这部小说"))

        // 接着写：接在草稿后面。
        waitForEnabled("接着写")
        clickSteady("接着写")
        waitFor { store.draft(workId, c2).endsWith("门外的人没有回答。") }

        waitForEnabled("放进正文")
        clickSteady("放进正文")
        clickSteady("替换正文", scroll = false)
        waitFor { store.text(workId, c2) == "杜娘把门打开，雪灌了进来。\n“谁？”她问。\n门外的人没有回答。" }
        // 原来的正文存了一版；AI 写的字不算码字数；草稿清掉了。
        assertTrue(store.history(workId, c2).any { store.snapshotText(workId, c2, it.at) == "旧稿一句。" })
        assertEquals(todayBefore, store.stats().on(LocalDate.now()))
        waitFor { store.draft(workId, c2).isEmpty() }
        // 回到编辑器，看到的是新正文。
        waitForText("门外的人没有回答。")
    }

    /** 草稿页“修改方向”：对话框里改了方向点“按这个方向重写”，存下方向并直接重写一版，不用再点“重写一版”。 */
    @Test
    fun aNewDirectionRewritesTheDraftRightAway() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c2, "多写对白") }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.text.isNotBlank() } == true }
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("本章写作任务")
        clickSteady("修改方向")
        waitForText("按它重写一版")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("让顾长风先开口")
        compose.onNodeWithText("按这个方向重写").performClick()
        waitFor { asked.count { "写到哪里停：写完整章" in it.second } == 2 }
        assertTrue(asked.last { "写到哪里停：写完整章" in it.second }.second.contains("作者这次的要求：让顾长风先开口"))
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.text.isNotBlank() } == true }
        waitFor { store.draftIntent(workId, c2)?.instruction == "让顾长风先开口" }
        compose.onNode(hasSetTextAction() and hasText("让顾长风先开口")).assertExists()
    }

    @Test
    fun workflowPassShowsReviewStatusBesideAdoptionWhileEvidenceStaysExpandable() {
        validWorkflowReview = true
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c2, workflow = true) }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.assessment?.passed == true } == true }
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("审读：未提出必改问题，上方可展开看")
        waitForText("放进正文")
        assertTrue("完整审读证据仍可按需展开",
            compose.onAllNodesWithText("对白语气需作者最终确认", substring = true).fetchSemanticsNodes().isEmpty())
        clickSteady("展开可能的问题与依据")
        waitForText("对白语气需作者最终确认")
    }

    @Test
    fun aPassedReviewSurvivesPolishRecordsAndNewDirectionsButStaleMaterialsShowOneStatus() {
        validWorkflowReview = true
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c2, "保留杜娘的迟疑", workflow = true) }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.assessment?.passed == true } == true }
        // 在别章接受、关掉润色：只是文风范例，不让本稿审读失效。
        store.updateAssist(workId) { it.copy(
            accepted = listOf(StyleExample("润色", "沈默说完。", "沈默说到这里停了停。", 1)),
            declined = listOf(StyleExample("改稿", "老周进门。", "老周从不回头。", 2))) }
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("审读：未提出必改问题，上方可展开看")
        waitForText("待你采纳")
        // 只改下一次写的要求：当前稿仍按审读时的要求判断，可以采纳。
        compose.onNode(hasSetTextAction() and hasText("保留杜娘的迟疑")).performTextReplacement("改成林月先开口")
        waitFor { store.draftIntent(workId, c2)?.instruction == "改成林月先开口" }
        waitForText("审读：未提出必改问题，上方可展开看")
        assertNull(kotlinx.coroutines.runBlocking { vm.writingAi.draftBlocked(workId, c2) })

        // 细纲变了：状态标签和“本稿审读”一起显示失效，不再一个绿一个“待核对”。
        store.saveCard(workId, c2, store.card(workId, c2).copy(facts = "杜娘没有开门，顾长风在门外等到天亮"))
        compose.runOnUiThread { vm.open(Screen.Editor(workId, c2)) }
        waitForText("旧稿一句。")
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("审读已过时")
        waitForText("待核对")
        assertTrue("资料变了不能再显示待你采纳",
            compose.onAllNodesWithText("待你采纳").fetchSemanticsNodes().isEmpty())
        waitForText("审读：未通过或已失效")
        // 审读过时也不拦作者：说清原因，给“重新审读”，“放进正文”照样能点，对话框里提醒自己把关。
        waitFor { compose.onAllNodes(hasText("审读没过：", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        waitForText("重新审读")
        val candidate = vm.writingAi.drafts.value[workId to c2]!!.text
        waitForEnabled("放进正文")
        clickSteady("放进正文")
        waitFor { compose.onAllNodes(hasText("审读没过或已过时，放进去以后", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        clickSteady("替换正文", scroll = false)
        waitFor { store.text(workId, c2) == candidate }
    }

    @Test
    fun reopeningACandidateRestoresItsRequestWithoutOverwritingNewEdits() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c2, "保留人物的迟疑", targetLength = "约30字") }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.text.isNotBlank() } == true }
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("本章写作任务")
        compose.onNode(hasSetTextAction() and hasText("保留人物的迟疑")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("约30字")).assertExists()
        compose.runOnUiThread { vm.open(Screen.Editor(workId, c2)) }
        waitForText("旧稿一句。")
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("本章写作任务")
        compose.onNode(hasSetTextAction() and hasText("保留人物的迟疑")).performTextReplacement("保留人物的犹豫和改口")
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText("保留人物的犹豫和改口")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("约30字")).assertExists()
    }

    @Test
    fun reviewSwitchRestoresAnExplicitChoiceBeforeAnyCandidateExists() {
        val store = WorkStore(writingDir)
        store.setDraftIntent(workId, c2, "先让杜娘开门", "约200字", false)
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("本章写作任务")
        compose.onNode(hasSetTextAction() and hasText("先让杜娘开门")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("约200字")).assertExists()
        compose.onNodeWithText("创作后自动审读").performScrollTo().assertIsOff()
        compose.onNodeWithText("创作后自动审读").performClick()
        compose.onNodeWithText("创作后自动审读").assertIsOn()
        waitFor { store.draftIntent(workId, c2)?.workflowChoice == true }
        assertEquals("", store.draft(workId, c2))
    }

    @Test
    fun editingRequestWhileProjectTaskLoadsDoesNotSaveItsReviewDefaultAsAnExplicitChoice() {
        val store = WorkStore(writingDir)
        store.addPackDoc(workId, PackKind.INSTRUCTION, "完整正文创作提示词", "只输出本章完整正文。")
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("这一章想怎么写")
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("多留一点悬念")
        waitFor { store.draftIntent(workId, c2)?.instruction == "多留一点悬念" }
        assertEquals("没有手动切换时，项目审读默认值不能写成显式选择", null,
            store.draftIntent(workId, c2)?.workflowChoice)
        waitForText("本章写作任务")
        compose.onNodeWithText("创作后自动审读").performScrollTo().assertIsOn()
        compose.runOnUiThread { vm.open(Screen.Editor(workId, c2)) }
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("本章写作任务")
        compose.onNodeWithText("创作后自动审读").performScrollTo().assertIsOn()
        assertEquals(null, store.draftIntent(workId, c2)?.workflowChoice)
    }

    @Test
    fun aReviewAnswerInTheWrongShapeIsReportedNotIgnored() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.ChapterReview(workId, c2)) }
        waitForText("还没有审过")
        compose.onNodeWithText("开始审稿").performClick()
        waitForGate("事实关：出错")
        waitForGate("写法关：出错")
        waitForText("AI 的回答不是要求的格式")
        waitForGate("规则关：1 处")
    }

    @Test
    fun aSummaryTheAuthorWroteMeanwhileIsKept() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        authorWritesSummary = true
        compose.runOnUiThread { vm.writingAi.summarizeAll(workId) }
        waitFor { store.card(workId, c1).summary == "沈默进城，在杜娘的茶馆落脚。" }
        waitFor { vm.writingAi.summaries.value == null && asked.count { "概括这一章" in it.second } == 2 }
        Thread.sleep(500)
        ShadowLooper.idleMainLooper()
        // 写入前重新读了卡片：作者写的摘要没被盖掉，细纲也还在。
        assertEquals("作者自己写的摘要", store.card(workId, c2).summary)
        assertEquals("杜娘开门，门外来了人", store.card(workId, c2).facts)
    }

    @Test
    fun draftsOfTwoChaptersDoNotMixAndStoppingKeepsWhatWasWritten() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c1, "慢慢写") }
        waitFor { vm.writingAi.drafts.value[workId to c1]?.text == "沈默走进雪里。" }
        // 第一章还在写：打开第二章的草稿页，不动第一章的状态。
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("这一章想怎么写")
        waitFor { vm.writingAi.drafts.value.containsKey(workId to c2) }
        assertTrue(vm.writingAi.drafts.value.getValue(workId to c1).loading)
        // 回到第一章的草稿页：还在写，没有“放进正文”。
        compose.runOnUiThread { vm.replaceTop(Screen.ChapterDraft(workId, c1)) }
        waitForText("正在写")
        assertTrue(compose.onAllNodesWithText("放进正文").fetchSemanticsNodes().isEmpty())
        // 停下：写出来的存成草稿，可以接着写。
        compose.onNodeWithText("停止").performClick()
        waitFor { store.draft(workId, c1) == "沈默走进雪里。" }
        assertFalse(vm.writingAi.drafts.value.getValue(workId to c1).loading)
        waitForText("放进正文")
    }

    /** 审读过的稿子：作者改下一次写的要求时，审读用的任务（审读时的要求没变）不跟着页面上的任务一遍遍重编。 */
    @Test
    fun editingTheRequestDoesNotRecompileTheReviewTaskEveryTime() {
        validWorkflowReview = true
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c2, "保留杜娘的迟疑", workflow = true) }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.assessment?.passed == true } == true }
        val compiled: MutableList<String> = Collections.synchronizedList(mutableListOf())
        vm.writingAi.compiler = { w, c, i, t, check -> compiled += i; store.writingTask(w, c, i, t, check) }
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("审读：未提出必改问题，上方可展开看")
        var field = "保留杜娘的迟疑"
        listOf("改成林月先开口", "改成沈默先开口", "改成老周先开口").forEach { ask ->
            compose.onNode(hasSetTextAction() and hasText(field)).performTextReplacement(ask)
            field = ask
            waitFor { compiled.contains(ask) }
            // 等审读用的任务也跟着跑完（以前这里每次都按审读时的要求再编一遍）。
            compose.mainClock.advanceTimeBy(1_000)
            waitForText("审读：未提出必改问题，上方可展开看")
        }
        assertEquals("审读时的要求只编了 ${compiled.count { it == "保留杜娘的迟疑" }} 次：$compiled", 1, compiled.count { it == "保留杜娘的迟疑" })
        assertNull(kotlinx.coroutines.runBlocking { vm.writingAi.draftBlocked(workId, c2) })
    }

    /**
     * 本稿审读的意见一条一行：标签、原句、依据或来源；点一条能定位原句、按这条修订、不改；有必改意见时给“按必改意见修订”。
     * 默认写完审完就停，不自动修订。
     */
    @Test
    fun reviewFindingsAreRowsTheAuthorDecidesOneByOne() {
        findingsReview = true
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.writingAi.writeDraft(workId, c2, workflow = true) }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.assessment != null } == true }
        assertTrue("默认不自动修订", asked.none { "这一章现在的稿子：" in it.second })
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, c2)) }
        waitForText("创作后自动审读")
        waitForText("修订要你点了才做")
        clickSteady("展开可能的问题与依据")
        waitForText("开门的时辰和细纲对不上")
        compose.onNodeWithText("原句：「杜娘把门打开，雪灌了进来。」").assertExists()
        compose.onNodeWithText("必改").assertExists()
        compose.onNodeWithText("时间线").assertExists()
        compose.onNodeWithText("依据：本章细纲：杜娘开门").assertExists()
        compose.onNodeWithText("：「杜娘开门，门外来了人」", substring = true).assertExists()
        compose.onNodeWithText("建议").assertExists()
        compose.onNodeWithText("按必改意见修订").performScrollTo().assertExists()

        clickSteady("这句问话太短")
        waitForText("定位原句")
        compose.onNodeWithText("按这条修订").assertExists()
        compose.onNodeWithText("不改").performClick()
        waitFor { vm.writingAi.drafts.value[workId to c2]?.ignoredFindings?.size == 1 }
        waitFor { compose.onAllNodesWithText("不改").fetchSemanticsNodes().isNotEmpty() }
        // 写法意见的不改按类记下。
        waitFor { WorkStore(writingDir).learning(workId).reviewTallies.values.toList() == listOf(0 to 1) }

        clickSteady("开门的时辰和细纲对不上")
        waitForText("定位原句")
        compose.onNodeWithText("定位原句").performClick()
        waitFor { compose.onAllNodesWithText("定位原句").fetchSemanticsNodes().isEmpty() }
        // 正文里标出了这一句。
        fun highlighted() = compose.onAllNodes(hasText("杜娘把门打开，雪灌了进来。", substring = true)).fetchSemanticsNodes().any { n ->
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.spanStyles.isNotEmpty() }
        }
        waitFor { highlighted() }
        // 再审读一次：开始跑就不再标，跑完也不会又标回、滚回旧的那一句。
        val reviewsBefore = asked.count { "【当前阶段：审读】" in it.second }
        compose.runOnUiThread { vm.writingAi.reviewDraft(workId, c2) }
        waitFor { asked.count { "【当前阶段：审读】" in it.second } > reviewsBefore }
        waitFor { vm.writingAi.drafts.value[workId to c2]?.let { !it.loading && it.assessment != null } == true }
        compose.waitForIdle()
        assertFalse(highlighted())

        // 开着“审读后自动修订一轮”：上面那一行不再说修订要你点了才做。
        compose.runOnUiThread { vm.writingAi.updateAssist(workId) { it.copy(autoRevise = true) } }
        waitForText("有必改意见时自动修订一轮")
        assertTrue(compose.onAllNodesWithText("修订要你点了才做").fetchSemanticsNodes().isEmpty())
    }
}
