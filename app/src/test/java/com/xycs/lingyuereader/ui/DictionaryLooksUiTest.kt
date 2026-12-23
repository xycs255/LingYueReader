package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.dict.FollowSource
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
        }

        override fun after() {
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

    @Test
    fun fromNoDictionaryToTheFullPage() {
        ui.click("渡灯", index = 0)
        ui.waitForText("踌躇了半晌")
        compose.onAllNodesWithText("踌躇了半晌", substring = true)[0].performTouchInput { longClick(Offset(8.dp.toPx(), 12.dp.toPx())) }
        // 一本中文词典都没装：直接在卡片上选一本，英文释义照看。
        ui.waitForText("装一本中文词典")
        ui.waitForText("英文释义")
        shot("1-offer")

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

        // 词典里没有的：点了才问，只此一家收到原句。
        compose.runOnIdle { vm.words.closeLookup() }
        ui.waitForGone("教育部国语辞典 · 繁体原文")
        compose.onAllNodesWithText("沈默修到", substring = true)[0].performTouchInput { longClick(Offset(8.dp.toPx(), 12.dp.toPx())) }
        ui.waitForText("完整释义")
        compose.runOnIdle { vm.words.lookupWord("元婴") }
        ui.waitForText("让 AI 解释")
        assertEquals(0, ai.calls.size)
        shot("4-missing")
        ui.click("让 AI 解释")
        ui.waitForText("在金丹之后")
        assertEquals(1, ai.calls.size)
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
    }

    @Test
    fun settingsAndTheKeyPage() {
        ui.waitForText("渡灯")
        compose.runOnIdle { vm.open(Screen.Dictionaries) }
        ui.waitForText("词典里查不到时")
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
