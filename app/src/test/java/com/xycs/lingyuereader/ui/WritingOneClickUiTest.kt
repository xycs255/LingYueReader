package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.WorkStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiServer
import com.xycs.lingyuereader.testing.AiReply

/**
 * 一键写本章的草稿页：空细纲卡点“写本章”，进度依次是拟细纲、拆节拍、写第几拍；写完上方列出“按这些写的”细纲和节拍，
 * AI 拟的挂小标签；作者在细纲卡里改过、确认过，标签就没了。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingOneClickUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private lateinit var ai: FakeAiServer
    private val kinds: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** 各类请求先卡住，测试看到对应的进度再放行。 */
    private val holds = mapOf("拟细纲" to CountDownLatch(1), "拆节拍" to CountDownLatch(1), "第1拍" to CountDownLatch(1))
    @Volatile private var holding = false
    private val beatText = mapOf(1 to "林月提灯到了渡口。", 2 to "沈默从船上跳下来。", 3 to "老周的灯灭了。")

    private val seed = object : ExternalResource() {
        override fun before() {
            ai = FakeAiServer(concurrent = true) { call ->
                val user = call.lastUser
                val beat = Regex("只写第 (\\d+) 拍").find(user)?.groupValues?.get(1)?.toInt()
                val kind = when {
                    "拟细纲卡" in user -> "拟细纲"
                    "拆成 3 到 8 拍" in user -> "拆节拍"
                    beat != null -> "第${beat}拍"
                    else -> "整章"
                }
                kinds += kind
                if (holding) holds[kind]?.await(30, TimeUnit.SECONDS)
                val answer = when {
                    kind == "拟细纲" -> "本章事实与结果：林月在渡口等到沈默\n后文承接边界：老周还活着\n视角人物：林月\n倒计时：无\n章末钩子：老周的灯灭了\n推进的线：明线"
                    kind == "拆节拍" -> "1. 林月提灯到渡口\n2. 沈默下船\n3. 老周的灯灭了"
                    beat != null -> beatText.getValue(beat)
                    else -> "整章写完。"
                }
                AiReply.Chat(answer)
            }
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            ai.configure(context)
            val store = WorkStore(writingDir)
            val w = store.create("渡口")
            workId = w.id
            chapterId = w.chapters[0].id
        }

        override fun after() {
            holds.values.forEach { it.countDown() }
            ai.close()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)


    private val ui = ComposeUi(compose)

    private fun shown(text: String, substring: Boolean = true) =
        compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun waitForText(text: String) = ui.waitFor { shown(text) }

    /**
     * “写本章”可点以后，它上方的“写本章请求预算”还要等防抖（300 毫秒）、读完资料才估出来；估好时那一格多出几行，把按钮往下挤。
     * 满载的 runner 上这一下常常正好落在“算好按钮中心”和“按下去”之间：按下落在旧位置（已是预算文字），这一下就点空了，后面等写稿的那一步干等到超时。
     * 等预算估完（或报了估不了）、按钮不再挪动再点。
     */
    private fun waitForWriteReady() {
        ui.waitForEnabled("写本章")
        ui.waitFor { compose.onAllNodes(hasText("首轮输入约", substring = true) or hasText("暂不能估算本次用量", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun anEmptyCardIsPlannedSplitAndWrittenWithTheProgressInOrder() {
        holding = true
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, chapterId)) }
        // 写之前就说清楚：AI 先拟细纲、拆节拍，另加两次小请求；开关可以关。
        waitForText("写本章时，AI 先拟细纲、拆节拍")
        waitForText("另加约 2 次小请求")
        waitForText("缺细纲、节拍时 AI 先补上")
        waitForWriteReady()
        ui.click("写本章", scroll = true)

        // 进度依次出现：拟细纲 → 拆节拍 → 写第 1 / 3 拍。
        waitForText("正在拟细纲")
        // 先等请求到（满载时本机准备资料可能慢），再断言第一条正是拟细纲；失败时报出实际收到的请求。
        ui.waitFor(30_000) { kinds.isNotEmpty() }
        assertEquals("收到的请求：$kinds", listOf("拟细纲"), kinds.toList())
        holds.getValue("拟细纲").countDown()
        waitForText("正在拆节拍")
        holds.getValue("拆节拍").countDown()
        waitForText("正在写第 1 / 3 拍")
        holds.getValue("第1拍").countDown()
        ui.waitFor { vm.writingAi.drafts.value[workId to chapterId]?.loading == false }
        assertEquals(listOf("拟细纲", "拆节拍", "第1拍", "第2拍", "第3拍"), kinds.toList())
        ui.waitFor { store.draft(workId, chapterId) == beatText.values.joinToString("\n") }

        // 上方列出这一版按的细纲和节拍，AI 拟的、拆的挂小标签。
        waitForText("这一章是按下面的细纲和节拍写的")
        waitForText("林月在渡口等到沈默")
        waitForText("3. 老周的灯灭了")
        ui.waitFor { shown("AI 拟的", substring = false) && shown("AI 拆的", substring = false) }
        // 去细纲卡的入口本页只留一处：“你的构思”里的“编辑细纲卡”（依据这一组只留“按改过的重写”）。
        assertTrue(shown("按改过的重写"))
        assertFalse(shown("改细纲 / 节拍"))
        assertEquals(1, compose.onAllNodesWithText("编辑细纲卡").fetchSemanticsNodes().size)
        val card = store.card(workId, chapterId)
        assertTrue(card.aiOutline && card.aiBeats)
    }

    @Test
    fun theTagsGoAwayOnceTheAuthorEditsOrConfirmsTheCard() {
        val store = WorkStore(writingDir)
        store.saveCard(workId, chapterId, ChapterCard(facts = "林月在渡口等到沈默", hook = "老周的灯灭了",
            beats = "林月提灯到渡口\n沈默下船\n老周的灯灭了", aiOutline = true, aiBeats = true))
        store.saveDraft(workId, chapterId, beatText.values.joinToString("\n"))
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.ChapterDraft(workId, chapterId)) }
        waitForText("这一章是按下面的细纲和节拍写的")
        ui.waitFor { shown("AI 拟的", substring = false) && shown("AI 拆的", substring = false) }

        // 去细纲卡：同样挂着标签；改一项事实，AI 拟的就没了；节拍点确认。
        ui.click("编辑细纲卡", scroll = true)
        waitForText("确认这份细纲")
        // 细纲卡的几项是小卡片：先点开“本章事实与结果”那张，下面才有文本框。
        ui.click("本章事实与结果", scroll = true)
        compose.onNode(hasSetTextAction() and hasText("林月在渡口等到沈默")).performTextReplacement("林月在渡口等到沈默，老周没来")
        ui.waitFor { !store.card(workId, chapterId).aiOutline }
        assertEquals("林月在渡口等到沈默，老周没来", store.card(workId, chapterId).facts)
        assertTrue(store.card(workId, chapterId).aiBeats)
        ui.click("确认这些节拍", scroll = true)
        ui.waitFor { !store.card(workId, chapterId).aiBeats }
        assertEquals("林月提灯到渡口\n沈默下船\n老周的灯灭了", store.card(workId, chapterId).beats)

        // 回到草稿页：按改过的显示，标签没了。
        compose.runOnUiThread { vm.back() }
        waitForText("林月在渡口等到沈默，老周没来")
        waitForText("这一章是按下面的细纲和节拍写的")
        assertTrue(!shown("AI 拟的", substring = false) && !shown("AI 拆的", substring = false))
        assertTrue(shown("按改过的重写"))
    }

    /** 编辑器“AI 写…”：本章还没有节拍时给一个“先拆节拍”，去细纲卡拆；不拆照样按下面的写法写。 */
    @Test
    fun theEditorOffersToSplitBeatsFirstWhenThereAreNone() {
        val store = WorkStore(writingDir)
        store.saveText(workId, chapterId, "林月推开茶馆的门。", count = false)
        store.saveCard(workId, chapterId, ChapterCard(facts = "林月在渡口等到沈默"))
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitForText("林月推开茶馆的门")
        ui.click(androidx.compose.ui.test.hasContentDescription("AI 写作"))
        ui.click("AI 写…")
        waitForText("本章还没有节拍 · 先拆节拍")
        waitForText("写多少")
        ui.click("本章还没有节拍 · 先拆节拍")
        waitForText("AI 拆节拍")
        assertTrue(kinds.isEmpty())
    }
}
