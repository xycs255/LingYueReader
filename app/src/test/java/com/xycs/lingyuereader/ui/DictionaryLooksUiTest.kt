package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.dict.OnlineDicts
import com.xycs.lingyuereader.testing.ZdicFixture
import com.xycs.lingyuereader.testing.AiReply
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiServer
import com.xycs.lingyuereader.testing.PackFixture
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
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 查词卡片、完整释义、词典设置的几种样子，走一遍并截图（build/dictionary/）供设计复核。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DictionaryLooksUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val ai = FakeAiServer { AiReply.Chat("修仙小说里的境界，在金丹之后。") }

    /** 假的汉典。 */
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var broken = false
    private val zdicSite = OnlineDicts.zdic
    private val zdic = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            asked += ex.requestURI.path
            val body = if (broken) ByteArray(0) else ZdicFixture.at(ex.requestURI.path).toByteArray()
            ex.sendResponseHeaders(if (broken) 503 else if (body.isEmpty()) 404 else 200, if (body.isEmpty()) -1 else body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        start()
    }

    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            listOf("books", "dicts", "dict-packs", "vocabulary.json").forEach { File(files, it).deleteRecursively() }
            val dir = File(files, "books/b1").apply { mkdirs() }
            File(dir, "s0.txt").writeText("第一章 渡口\n踌躇了半晌，林月才推开门，灯花落在桌上。\n沈默修到元婴，仍旧摆渡。\n")
            val entry = JSONObject().put("id", "b1").put("title", "渡灯").put("author", "").put("format", "TXT")
                .put("addedAt", 1L).put("openedAt", 0L).put("chapterCount", 1).put("charCount", 30)
                .put("sources", JSONArray().put(JSONObject().put("name", "渡灯.txt").put("uri", "").put("file", "s0.txt")))
            File(files, "books/index.json").writeText(JSONArray().put(entry).toString())
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().putString("pageMode", "SCROLL").commit()
            ai.configure(context)
            OnlineDicts.zdic = "http://127.0.0.1:${zdic.address.port}"
        }

        override fun after() {
            zdic.stop(0)
            OnlineDicts.zdic = zdicSite
            ai.close()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui by lazy { ComposeUi(compose) }
    private val vm by lazy { ViewModelProvider(compose.activity)[AppViewModel::class.java] }

    private fun shot(name: String) {
        compose.waitForIdle()
        val file = File("build/dictionary/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { compose.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 汉典整页是个长列表：滚到有 [text] 的那一项。 */
    private fun scrollTo(text: String) {
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(text, substring = true))
        ui.waitForText(text)
    }

    @Test
    fun fromNoDictionaryToTheFullPage() {
        ui.click("渡灯", index = 0)
        ui.waitForText("踌躇了半晌")
        compose.onAllNodesWithText("踌躇了半晌", substring = true)[0].performTouchInput { longClick(Offset(8.dp.toPx(), 12.dp.toPx())) }
        // 一本中文词典都没装：直接在卡片上选一本，英文释义照看。
        ui.waitForText("装一本中文词典")
        ui.waitForText("英文释义")
        shot("1-offer")

        // 不装也行：点“汉典”，中文的就地显示。
        ui.click("汉典")
        ui.waitForText("拿不定主意，来回地想")
        ui.waitForGone("英文释义")
        assertEquals(listOf("/踌躇"), asked.toList())
        shot("10-zdic")
        ui.click("完整释义")
        ui.waitForText("灯下踌躇", substring = true)
        ui.waitForText("汉典全部栏目")
        shot("11-zdic-full")

        // 整页：小卡片问过的不再取一次；收进生词本；返回还在展开的查词面板上。
        ui.click("汉典全部栏目")
        ui.waitForText("词语解释")
        assertEquals(listOf("/踌躇"), asked.toList())
        ui.waitForText("躊躇", substring = false)
        ui.click("收入生词本")
        ui.waitForText("已在生词本")
        assertEquals("拿不定主意，来回地想；得意的样子" to "踌躇了半晌，林月才推开门，灯花落在桌上。", vm.vocabulary.words.value.single().let { it.gloss to it.context })
        compose.runOnIdle { vm.back() }
        ui.waitForText("再查别处")
        ui.waitForText("灯下踌躇", substring = true)
        compose.runOnIdle { vm.words.closeLookup() }
        ui.waitForGone("汉典全部栏目")
        compose.onAllNodesWithText("踌躇了半晌", substring = true)[0].performTouchInput { longClick(Offset(8.dp.toPx(), 12.dp.toPx())) }
        ui.waitForText("装一本中文词典")

        PackFixture.installBoth(File(context.filesDir, "dict-packs"))
        vm.dictionaries.reload()
        compose.runOnIdle { vm.words.refresh() }
        ui.waitForText("犹豫；反复思量")
        ui.waitForGone("装一本中文词典")
        shot("2-card")
        ui.click("完整释义")
        ui.waitForText("教育部国语辞典 · 繁体原文")
        ui.waitForText("躑躅、踟躕")
        shot("3-full")

        // 词典里没有的：点了才问；汉典只收到这个词，它没有才问 AI。
        compose.runOnIdle { vm.words.closeLookup() }
        ui.waitForGone("教育部国语辞典 · 繁体原文")
        compose.onAllNodesWithText("沈默修到", substring = true)[0].performTouchInput { longClick(Offset(8.dp.toPx(), 12.dp.toPx())) }
        ui.waitForText("完整释义")
        compose.runOnIdle { vm.words.lookupWord("元婴") }
        ui.waitForText("问汉典")
        assertEquals(1, asked.size)
        assertEquals(0, ai.calls.size)
        shot("4-missing")
        ui.click("问汉典")
        ui.waitForText("在金丹之后")
        assertEquals(1, ai.calls.size)
        assertEquals("/元婴", asked.last())
        shot("5-ai")

        // “接着查”里关了 AI：不替读者问，自己想问的，小卡片、完整释义里都还有。
        vm.dictionaries.setFollowSource(FollowSource.AI, false)
        ui.waitFor { FollowSource.AI.id in vm.dictionaries.settings.value.follow.off }
        compose.runOnIdle { vm.words.lookupWord("元婴丹") }
        ui.waitForText("词典里没有这个词")
        ui.waitForGone("让 AI 解释")
        ui.waitForText("AI 释义")
        ui.click("完整释义")
        ui.waitForText("再查别处")
        ui.waitForText("AI 释义")
        assertEquals(1, ai.calls.size)
        // 先问了 AI 的，还能再问汉典。
        compose.runOnIdle { vm.words.askGloss() }
        ui.waitForText("在金丹之后")
        ui.click("问汉典")
        ui.waitFor { asked.last() == "/元婴丹" }
        ui.waitForText("汉典也没有")
        ui.waitForText("在金丹之后")
    }

    /** 从“词典”里进汉典：一个词看到底，子页、相关的词点得进去，一层层退得回来。 */
    @Test
    fun zdicFromTheDictionariesPage() {
        ui.waitForText("渡灯")
        compose.runOnIdle { vm.open(Screen.Dictionaries) }
        ui.click("查汉典")
        ui.waitForText("只发送你查的词", substring = true)
        compose.onNode(hasSetTextAction()).performTextInput(" 渡 ")
        shot("12-zdic-search")
        ui.click("查", substring = false)
        ui.waitForText("由此岸到彼岸。")
        ui.waitForText("点点横折点", substring = true)
        shot("13-zdic-page")
        // 最后一栏不够一屏，点了也亮。
        val last = hasText("新栏目") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)
        ui.waitForText("基本解释")
        compose.onNode(last).performScrollTo()
        ui.click(last)
        ui.waitFor(last and isSelected())
        scrollTo("过河")
        ui.waitForText("夜半渡江")
        ui.click("收起书证", index = 0)
        ui.waitForGone("夜半渡江")
        ui.waitForText("渡夫", substring = true)
        ui.click("显示书证", index = 0)

        scrollTo("粤语")
        shot("14-zdic-phonetics")
        ui.click("粤语")
        ui.waitForText("河口")
        compose.runOnIdle { vm.back() }
        ui.waitForText("粤语")

        // 没有的词说没有；连不上的能重试。
        compose.runOnIdle { vm.open(Screen.Zdic("元婴")) }
        ui.waitForText("汉典没有收“元婴”")
        assertEquals(listOf("/渡", "/渡/yueyu", "/元婴"), asked.toList())
        broken = true
        compose.runOnIdle { vm.open(Screen.Zdic("踌躇")) }
        ui.waitForText("没取到")
        broken = false
        ui.click("重试")
        ui.waitForText("词语解释")
    }

    @Test
    fun settingsAndTheKeyPage() {
        ui.waitForText("渡灯")
        compose.runOnIdle { vm.open(Screen.Dictionaries) }
        ui.waitForText("没有中文释义时")
        shot("6-settings-empty")
        PackFixture.installBoth(File(context.filesDir, "dict-packs"))
        vm.dictionaries.reload()
        ui.waitForText("编辑")
        shot("7-settings")
        ui.click("编辑")
        ui.clickDescription("下移", substring = true, index = 0)
        ui.waitFor { vm.dictionaries.settings.value.order.take(2) == listOf("moe", "wikt") }
        shot("8-edit")
        ui.click("完成")
        compose.runOnIdle { vm.open(Screen.DictSource("apihz")) }
        ui.waitForText("保存并试查")
        shot("9-key")
        assertTrue(ai.calls.isEmpty())
    }
}
