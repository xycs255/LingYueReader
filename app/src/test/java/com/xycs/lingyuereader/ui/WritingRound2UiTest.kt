package com.xycs.lingyuereader.ui

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.WriteAiTask
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.DeviceModels
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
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
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingRound2UiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private lateinit var server: HttpServer
    private val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val abis = Build.SUPPORTED_64_BIT_ABIS

    private val seed = object : ExternalResource() {
        override fun before() {
            // 假装是 64 位手机：设置页里能选本机模型。
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_64_BIT_ABIS", arrayOf("arm64-v8a"))
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/v1/chat/completions") { ex ->
                    val msgs = JSONObject(ex.requestBody.readBytes().decodeToString()).getJSONArray("messages")
                    val user = msgs.getJSONObject(msgs.length() - 1).getString("content")
                    asked += user
                    val answer = "1. 让门外有脚步声。"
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
            File(files, "llm").deleteRecursively()
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:${server.address.port}/v1").putString("model", "test-model").commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜")
            store.saveText(w.id, w.chapters[0].id, "林月早就知道，她推开门。")
            store.addPackDoc(w.id, PackKind.STYLE, "写作规范", "对白要短。")
            workId = w.id
            chapterId = w.chapters[0].id
        }

        override fun after() {
            server.stop(0)
            ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_64_BIT_ABIS", abis)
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

    @Test
    fun aiLogSentRequestAndBriefLimit() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        // 要一次灵感：记进 AI 记录。
        compose.runOnUiThread { vm.writingAi.run(workId, chapterId, store.text(workId, chapterId), com.xycs.lingyuereader.WriteAiTask.Idea(com.xycs.lingyuereader.ai.IdeaKind.entries.first())) }
        waitFor { store.aiLog(workId).isNotEmpty() }

        // 这两样在作品 AI 设置的“高级设置”里。本章资料上限改成 2 万字。
        compose.runOnUiThread { vm.open(Screen.WorkAiAdvanced(workId)) }
        waitForText("本章资料上限")
        compose.onNodeWithText("本章资料上限").performScrollTo().performClick()
        waitForText("20 千字")
        compose.onNodeWithText("20 千字").performClick()
        waitFor { store.assist(workId).briefLimit == 20_000 }
        compose.onNodeWithText("最近一次发给 AI 的内容").performScrollTo().performClick()
        waitForText("系统提示（")
        compose.onNodeWithText("好").performClick()

        // “AI 记录”在作品 AI 设置首屏的最底下（不在高级设置里）。
        compose.runOnUiThread { vm.open(Screen.WorkAi(workId)) }
        waitForText("高级设置")
        compose.onNodeWithText("AI 记录").performScrollTo().performClick()
        waitForText("让门外有脚步声")
        compose.onAllNodesWithText("让门外有脚步声", substring = true)[0].performClick()
        // 点开一条只有复制、删除，不再标有用、没用。
        waitForText("删除这条记录")
        assertEquals(0, compose.onAllNodesWithText("有用").fetchSemanticsNodes().size)
    }

    @Test
    fun aDeviceModelCanBeImportedAndChosen() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        assertTrue(DeviceModels.supported)
        compose.runOnUiThread {
            vm.saveAiConfig(vm.aiConfig.value.withPreset(AiPresets.of(AiPresets.DEVICE)))
            vm.open(Screen.Ai)
        }
        waitForText("本机模型")
        waitForText("下载「Qwen2.5 1.5B」")
        val file = File(context.cacheDir, "我的小模型.task").apply { writeText("假模型") }
        compose.runOnUiThread { vm.importDeviceModel(Uri.fromFile(file)) }
        waitFor { vm.aiConfig.value.model == DeviceModels.FILE + "我的小模型.task" }
        waitForText("导入的模型")
        assertTrue(vm.aiConfig.value.ready)
        assertEquals(listOf(DeviceModels.FILE + "我的小模型.task"), vm.deviceModels.value.installed)
    }

}
