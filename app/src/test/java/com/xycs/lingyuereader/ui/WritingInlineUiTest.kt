package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.BibleProposal
import com.xycs.lingyuereader.ai.InlineMode
import com.xycs.lingyuereader.ai.SuggestKind
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.LocalDate
import java.util.Collections
import com.xycs.lingyuereader.testing.FakeAiServer
import com.xycs.lingyuereader.testing.AiReply
import com.xycs.lingyuereader.testing.ComposeUi

/** AI 在编辑器里直接写（先显示、采纳才进正文），和写作时的建议（划线、光标点上去看、采纳、不改、这类不提）。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingInlineUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private lateinit var ai: FakeAiServer
    private val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val text = "沈默推开茶馆的门。\n杜娘抬头看他，说老周昨夜就死了。"
    private val name = TestName()
    private val slowGate = java.util.concurrent.CountDownLatch(1)

    private val seed = object : ExternalResource() {
        override fun before() {
            ai = FakeAiServer(concurrent = true) { call ->
                val user = call.lastUser
                prompts += user
                // “慢慢写”：等测试放行再回答，好在写的途中再点一次。
                if ("慢慢写" in user) slowGate.await(30, java.util.concurrent.TimeUnit.SECONDS)
                val answer = when {
                    "【光标在这里】" in user -> "雪还在下。\n沈默在门口站了一会儿。"
                    "只找下面这几类问题" in user ->
                        """{"issues":[{"p":1,"wrong":"老周昨夜就死了","right":"老周昨夜病倒了","reason":"杜娘说话爱绕弯，不会这么直白","kind":"VOICE","source":"《人物档案》杜娘"}]}"""
                    else -> """{"issues":[]}"""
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
            val w = store.create("长夜")
            // 写作建议：最后一个句号留给测试里打（打开时已有的段落不查，改过的才查）。
            store.saveText(w.id, w.chapters[0].id, if (name.methodName.startsWith("suggestions")) text.removeSuffix("。") else text, count = false)
            store.addPackDoc(w.id, PackKind.CHARACTER, "人物档案", "| 人物 | 结局 |\n|---|---|\n| 老周 | 第九章战死 |\n")
            if (name.methodName.startsWith("suggestions")) store.updateAssist(w.id) { it.copy(realtime = true) }
            workId = w.id
            chapterId = w.chapters[0].id
        }

        override fun after() {
            slowGate.countDown()
            ai.close()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(name).around(seed).around(compose)

    private val ui = ComposeUi(compose)


    private fun waitForText(t: String) = ui.waitFor { compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun aiWritesAtTheCursorAndOnlyAcceptedTextGoesIn() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        val before = store.stats().on(LocalDate.now())
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitForText("沈默推开茶馆的门")
        // 先打一个字再撤销：有了可以“重做”的一步。
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(text.length))
        compose.onNodeWithContentDescription("正文").performTextInput("啊")
        ui.clickDescription("撤销")
        ui.waitFor { compose.onAllNodesWithText("昨夜就死了。啊", substring = true).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(text.length))
        ui.clickDescription("AI 写作")
        ui.click("AI 写…")
        waitForText("从光标处往下写")
        // 没有节拍时默认就是“写下一场”。
        compose.onNodeWithText("写下一场").assertIsSelected()
        ui.click("开始写")
        waitForText("AI 写了")
        // 写的字只显示在光标处，正文没变；请求带着设定包、光标前后的正文和“写完这一场”。
        ui.waitFor { store.text(workId, chapterId) == text }
        // 等着采纳时正文只读：快捷标点、撤销重做都改不了正文。
        ui.clickDescription("重做")
        ui.clickDescription("AI 写作")
        ui.click("标点")
        ui.clickDescription("插入，", scroll = true)
        waitForText("AI 写的还没采纳或撤回")
        Thread.sleep(1_200)
        ShadowLooper.idleMainLooper()
        assertEquals(text, store.text(workId, chapterId))
        // 提示条盖在键盘上方那一排上：等它收起再切回 AI 操作。
        ui.waitFor { compose.onAllNodesWithText("AI 写的还没采纳或撤回", substring = true).fetchSemanticsNodes().isEmpty() }
        ui.clickDescription("返回“AI”")
        val ask = prompts.first { "【光标在这里】" in it }
        assertTrue("杜娘抬头看他，说老周昨夜就死了。\n【光标在这里】" in ask && "写完眼下这一场就停" in ask)

        // 撤回：什么都不留。
        ui.click("撤回")
        ui.waitFor { vm.writingAi.inline.value == null }
        assertEquals(text, store.text(workId, chapterId))

        // 再写一次，采纳：上一段说完了，另起一段接上；原来的正文存进历史，AI 写的字不算码字数。
        ui.click("AI 写…")
        ui.click("写下一场")
        ui.click("开始写")
        waitForText("AI 写了")
        ui.waitForEnabled("采纳")
        ui.click("采纳")
        val expected = "$text\n雪还在下。\n沈默在门口站了一会儿。"
        ui.waitFor { store.text(workId, chapterId) == expected }
        assertTrue(store.history(workId, chapterId).any { store.snapshotText(workId, chapterId, it.at) == text })
        Thread.sleep(1_200)
        ShadowLooper.idleMainLooper()
        assertEquals(before, store.stats().on(LocalDate.now()))
    }

    @Test
    fun pendingInlineShowsAPassiveContextStatusUntilTheAuthorDecides() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitForText("沈默推开茶馆的门")
        compose.runOnUiThread { vm.writingAi.writeInline(workId, chapterId, text, text.length, InlineMode.SCENE) }
        waitForText("AI 写了")
        ui.waitFor { compose.onAllNodesWithContentDescription("当前状态：核对续写结果", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("当前状态：核对续写结果", substring = true).assertIsNotEnabled()
        assertEquals(text, WorkStore(writingDir).text(workId, chapterId))
    }

    @Test
    fun suggestionsAreUnderlinedAndShownAtTheCursor() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitForText("沈默推开茶馆的门")
        // 打完第二段：只发改过的这一段。
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(text.length - 1))
        compose.onNodeWithContentDescription("正文").performTextInput("。")
        waitForText("1 处问题")
        // 发的是写作建议：带着设定包，按开着的几类挑。
        val ask = prompts.first { "只找下面这几类问题" in it }
        assertTrue("- 规范：" in ask && "- 口吻：" in ask && "1. 杜娘抬头看他，说老周昨夜就死了。" in ask)
        // 查设定交给审稿的事实关：写作建议不再要这一类。
        assertFalse("- 设定：" in ask)
        assertFalse("沈默推开茶馆的门" in ask)
        // 光标点到划线的地方：显示这条建议。
        val at = text.indexOf("昨夜就死了")
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(at))
        waitForText("杜娘说话爱绕弯，不会这么直白")
        waitForText("依据：《人物档案》杜娘")
        ui.waitForEnabled("采纳")
        ui.click("采纳")
        ui.waitFor { store.text(workId, chapterId) == text.replace("昨夜就死了", "昨夜病倒了") }

        // “口吻类不提”：以后不查这一类（两次请求之间有间隔，这里直接调）。
        compose.runOnUiThread { vm.writingAi.muteKind(workId, SuggestKind.VOICE.name) }
        ui.waitFor { store.assist(workId).suggestKinds == listOf("TYPO", "STYLE") }
        assertFalse(SuggestKind.VOICE.name in store.assist(workId).suggestKinds)
    }

    @Test
    fun startingAgainWhileWritingKeepsTheNewRunGoing() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitForText("沈默推开茶馆的门")
        compose.runOnUiThread { vm.writingAi.writeInline(workId, chapterId, text, text.length, InlineMode.CUSTOM, "慢慢写") }
        Thread.sleep(300)
        ShadowLooper.idleMainLooper()
        compose.runOnUiThread { vm.writingAi.writeInline(workId, chapterId, text, text.length, InlineMode.CUSTOM, "慢慢写") }
        // 旧的那次被取消了：它的“停下了”不能把新的这次标成写完。
        Thread.sleep(1_200)
        ShadowLooper.idleMainLooper()
        assertTrue(vm.writingAi.inline.value!!.loading)
        slowGate.countDown()
        ui.waitFor { vm.writingAi.inline.value?.loading == false }
        val done = vm.writingAi.inline.value!!
        assertEquals("\n雪还在下。\n沈默在门口站了一会儿。" to null, done.text to done.note)
    }

    @Test
    fun organizedCharactersReplaceTheirOwnSection() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        val first = store.pack(workId).single()
        val second = store.addPackDoc(workId, PackKind.CHARACTER, "配角", "## 杜娘\n茶馆老板娘\n\n## 顾长风\n镖师")
        compose.runOnUiThread {
            vm.writingAi.addProposals(workId, listOf(BibleProposal("杜娘", "茶馆老板娘，消息灵通", true), BibleProposal("林月", "药铺掌柜的女儿", false)))
        }
        ui.waitFor { "消息灵通" in store.packText(workId, second.id) }
        // 杜娘在第二份人物档案里：换掉她那一节，不另加一节同名的。
        val today = LocalDate.now()
        assertEquals("## 杜娘\n茶馆老板娘，消息灵通\n（AI 整理，$today）\n\n## 顾长风\n镖师", store.packText(workId, second.id))
        // 新人物追加到第一份；原来的文字先存了历史版本。
        ui.waitFor { store.packText(workId, first.id).endsWith("## 林月\n药铺掌柜的女儿") }
        assertTrue(store.history(workId, store.docKey(second.id)).isNotEmpty())
    }
}
