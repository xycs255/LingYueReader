package com.xycs.lingyuereader.ui

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.DeviceModels
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.WriteRecord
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

    /**
     * 作品 AI 设置一页：资料上限、每次写多少当场存；“AI 记录”在最底下，点开一条只有复制、删除。
     * 以前这里要一次灵感、在“高级设置”里改本章资料上限、看“最近一次发给 AI 的内容”：灵感、高级设置都删了
     * （写作模式 v2 第 7 步），AI 记录直接放一条进去。
     */
    @Test
    fun aiLogAndTheLimitsOnTheOneSettingsPage() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        store.addAiLog(workId, WriteRecord("r1", System.currentTimeMillis(), chapterId, "第一章", "写", "按要点写一段", "让门外有脚步声。"))

        compose.runOnUiThread { vm.open(Screen.WorkAi(workId)) }
        waitForText("资料上限")
        compose.onNodeWithText("资料上限").performScrollTo().performClick()
        waitForText("3 万字")
        compose.onNodeWithText("3 万字").performClick()
        waitFor { store.assist(workId).knowledgeLimit == 30_000 }
        compose.onNodeWithText("每次写多少").performScrollTo().performClick()
        waitForText("1000–2000 字")
        compose.onNodeWithText("1000–2000 字").performClick()
        waitFor { store.assist(workId).pointLength == 2_000 }
        assertEquals(0, compose.onAllNodesWithText("高级设置").fetchSemanticsNodes().size)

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
            vm.ai.saveConfig(vm.ai.config.value.withPreset(AiPresets.of(AiPresets.DEVICE)))
            vm.open(Screen.Ai)
        }
        waitForText("本机模型")
        waitForText("下载「Qwen2.5 1.5B」")
        val file = File(context.cacheDir, "我的小模型.task").apply { writeText("假模型") }
        compose.runOnUiThread { vm.localAi.import(Uri.fromFile(file)) }
        waitFor { vm.ai.config.value.model == DeviceModels.FILE + "我的小模型.task" }
        waitForText("导入的模型")
        assertTrue(vm.ai.config.value.ready)
        assertEquals(listOf(DeviceModels.FILE + "我的小模型.task"), vm.localAi.state.value.installed)
    }

}
