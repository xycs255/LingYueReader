package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import com.xycs.lingyuereader.data.WorkStore
import org.json.JSONArray
import org.json.JSONObject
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
 * AI 腔的界面：编辑器里本机标出 AI 腔、状态行的“N 处问题”按处数算，点到一处能加进黑名单；
 * “写法”里的“查 AI 腔”开关和我的黑名单页。以前的“去 AI 腔”（发给 AI 一条条改）和 AI 写完提醒 AI 腔删了（写作模式 v2 第 7 步）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingClicheUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private lateinit var server: HttpServer
    /** 发给假服务商的每个请求里用户那条消息。 */
    private val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val text = "林月嘴角勾起，看着窗外的雨。\n沈默倒吸一口凉气，没有说话。\n顾长风推门进来。"

    private val seed = object : ExternalResource() {
        override fun before() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/chat/completions") { ex ->
                    val msgs = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages")
                    val user = msgs.getJSONObject(msgs.length() - 1).getString("content")
                    prompts += user
                    val answer = "好。"
                    val bytes = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", answer)).put("finish_reason", "stop")))
                        .put("usage", JSONObject().put("prompt_tokens", 800).put("completion_tokens", 60))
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
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:${server.address.port}/v1").putString("model", "test-model").commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜")
            store.saveText(w.id, w.chapters[0].id, text)
            workId = w.id
            chapterId = w.chapters[0].id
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

    private fun waitForText(text: String) = waitFor { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    private fun openEditor() {
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun clichesAreMarkedCountedAndCanBeBanned() {
        openEditor()
        // 状态行：AI 腔按处数算进“N 处问题”（这章没有检查规则）。
        waitForText("2 处问题")
        // 光标点到“嘴角勾起”：提示是 AI 腔，可以“以后都不要”。
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(3))
        waitForText("以后都不要")
        assertTrue(compose.onAllNodesWithText("「嘴角勾起」", substring = true).fetchSemanticsNodes().isNotEmpty())
        compose.onNodeWithText("以后都不要").performClick()
        val store = WorkStore(writingDir)
        waitFor { store.assist(workId).banned == listOf("嘴角勾起") }
        // 进了黑名单：同一处也算黑名单命中，处数跟着变。
        waitForText("3 处问题")
        // 不花钱：一个请求都没发。
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun settingsSwitchAndBlacklistPage() {
        val store = WorkStore(writingDir)
        // “查 AI 腔”和“我的黑名单”都在“写法”里（别这样写）。
        compose.runOnUiThread { vm.open(Screen.WorkCraft(workId)) }
        waitFor { vm.writingAi.assists.value[workId] != null }
        compose.onNodeWithText("查 AI 腔").performScrollTo().performClick()
        waitFor { !store.assist(workId).aiCliche }
        compose.onNodeWithText("我的黑名单").performScrollTo().performClick()
        // 列表在上；右上“+”弹对话框加一条。
        waitForText("黑名单还是空的")
        compose.onNodeWithContentDescription("加进黑名单").performClick()
        waitForText("不想再看到的说法")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("说来话长")
        compose.onAllNodesWithText("加入黑名单").onLast().performClick()
        waitFor { store.assist(workId).banned == listOf("说来话长") }
        waitForText("1 条")
        compose.onNodeWithContentDescription("从黑名单删去「说来话长」").performClick()
        waitFor { store.assist(workId).banned.isEmpty() }
        waitForText("黑名单还是空的")
    }
}
