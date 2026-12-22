package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.assertNothingSent
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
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
import java.util.Collections

/**
 * 编辑器里的“问题”面板：检查规则、AI 腔合在一起列；状态行合成“N 处问题”，点了打开面板；
 * 顶上按来源筛选、带条数；每类原有的操作（跳到位置、以后都不要）照常能用；工具“查”里是“问题”。
 * 写作建议删了（写作模式 v2 第 7 步）：旧设置里开着也不发请求，面板里没有“建议”这一类。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingProblemsUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private lateinit var server: HttpServer
    /** 发给假服务商的每个请求里用户那条消息。 */
    private val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** 最后一个句号留给测试里打：以前写作建议查改过的段，现在打了也不发请求。 */
    private val text = "林月嘴角勾起，推开客栈的门。\n老周点了点头，没说话。\n沈默再门口等着，天色以晚"

    private val seed = object : ExternalResource() {
        override fun before() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/chat/completions") { ex ->
                    val msgs = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages")
                    val user = msgs.getJSONObject(msgs.length() - 1).getString("content")
                    prompts += user
                    val answer = "好。"
                    val bytes = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer)).put("finish_reason", "stop")))
                        .toString().toByteArray()
                    ex.responseHeaders.add("Content-Type", "application/json")
                    ex.sendResponseHeaders(200, bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
                start()
            }
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            File(files, "ai-usage.json").delete()
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("writing_ai", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:${server.address.port}/v1").putString("model", "test-model").commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜")
            workId = w.id
            chapterId = w.chapters[0].id
            store.saveText(workId, chapterId, text)
            store.addPackDoc(workId, PackKind.RULES, "检查规则", "禁用：点了点头\n")
            // 旧版本存下的设置：写作建议开着，只勾了错字和设定（照读照存，不再用）。
            store.updateAssist(workId) { it.copy(realtime = true, suggestKinds = listOf("TYPO", "CANON")) }
        }

        override fun after() {
            server.stop(0)
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val vm get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]

    private fun waitFor(timeout: Long = 15_000, condition: () -> Boolean) = compose.waitUntil(timeout) {
        ShadowLooper.idleMainLooper()
        condition()
    }

    private fun count(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    private fun waitForText(text: String) = waitFor { count(text) > 0 }

    private fun selection(): TextRange = compose.onNodeWithContentDescription("正文").fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]

    private fun range(of: String, text: String = this.text): TextRange = text.indexOf(of).let { TextRange(it, it + of.length) }

    private fun openEditor() {
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitForText("沈默再门口等着")
    }

    /** 打最后一个句号。 */
    private fun typeTheLastStop() {
        val node = compose.onNodeWithContentDescription("正文")
        node.performTextInputSelection(TextRange(text.length))
        node.performTextInput("。")
    }

    @Test
    fun theStatusLineAddsUpAndThePanelFiltersByKind() {
        openEditor()
        // 规则 1 + AI 腔 1。分开的“条不合规则”“处 AI 腔”都没了。
        waitForText("2 处问题")
        assertEquals(0, count("条不合规则") + count("处 AI 腔") + count("条写作建议"))
        typeTheLastStop()
        // 旧设置里写作建议开着：打了字也不发请求，处数不变。
        ComposeUi(compose).passTime(1_500)
        assertNothingSent(prompts)
        waitForText("2 处问题")

        compose.onNodeWithText("2 处问题", substring = true).performClick()
        waitForText("全部 2")
        listOf("规则 1", "AI 腔 1").forEach { waitForText(it) }
        assertEquals(0, count("审稿") + count("建议 ") + count("AI 腔审读"))
        // 全部：按在正文里的先后排，最前面是第一句里的 AI 腔。
        waitForText("「嘴角勾起」")
        // 各筛选只列这一类。
        compose.onNodeWithText("规则 1").performClick()
        waitForText("「点了点头」1 处，不用")
        waitForText("对白") // 规则下多一行本章统计
        waitFor { count("「嘴角勾起」") == 0 }
        compose.onNodeWithText("AI 腔 1").performClick()
        waitForText("「嘴角勾起」")
        waitFor { count("「点了点头」1 处，不用") == 0 }
        // 收起再从工具“查”里打开：是同一个面板。
        compose.onNodeWithContentDescription("收起").performClick()
        waitFor { count("「嘴角勾起」") == 0 }
        compose.onNodeWithText("查").performClick()
        waitFor { compose.onAllNodesWithContentDescription("问题").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, compose.onAllNodesWithContentDescription("规则检查").fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("问题").performClick()
        waitForText("全部 2")
    }

    @Test
    fun eachKindKeepsItsOwnActions() {
        val store = WorkStore(writingDir)
        openEditor()
        waitForText("2 处问题")
        compose.onNodeWithText("2 处问题", substring = true).performClick()
        waitForText("全部 2")

        // 规则：跳到位置。
        compose.onNodeWithText("规则 1").performClick()
        compose.onNodeWithText("跳到位置").performClick()
        waitFor { selection() == range("点了点头") }

        // AI 腔：跳到位置；以后都不要（加进黑名单，同一处也算黑名单命中）。
        compose.onNodeWithText("AI 腔 1").performClick()
        compose.onNodeWithText("跳到位置").performClick()
        waitFor { selection() == range("嘴角勾起") }
        compose.onNodeWithText("以后都不要").performClick()
        waitFor { store.assist(workId).banned == listOf("嘴角勾起") }
        waitForText("AI 腔 2")
        waitForText("3 处问题")
        // 不花钱：一个请求都没发。
        assertTrue(prompts.isEmpty())
    }
}
