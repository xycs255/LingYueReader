package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import android.view.ViewConfiguration
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.LingYueApp
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.ReviewPanel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.ReviewMarks
import com.xycs.lingyuereader.data.ReviewReason
import com.xycs.lingyuereader.data.ThemeMode
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.FakeAudioFocus
import com.xycs.lingyuereader.testing.FakeSpeechEngines
import com.xycs.lingyuereader.tts.ReadAloud
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 审稿从作品页一路走到待改页、编辑器；顺手导出画面，和样稿对着看。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var workId: String
    private lateinit var chapterId: String
    private val store get() = WorkStore(File(context.filesDir, "writing"))
    private val engines = FakeSpeechEngines()
    private val text = "　　夜里起了雾，江面白茫茫的，什么也看不见。\n　　船头挂着一盏灯，灯芯烧得只剩一小截。林月把手拢在灯罩上，风从指缝里钻过去，火苗歪了歪，又站直了。\n" +
        "　　“还过江吗？”沈默站在岸上问。\n　　林月没有回答。她心里涌起一股难以言喻的复杂情绪，仿佛整条江都压在她的胸口。\n　　老周咳了一声，把竹篙往水里一插。“过。”他说，“灯没灭，就过。”"

    private val seed = object : ExternalResource() {
        override fun before() {
            ReadAloud.resetForTest()
            ReadAloud.engines = engines
            ReadAloud.focus = FakeAudioFocus()
            ReadAloud.chime = {}
            File(context.filesDir, "books").deleteRecursively()
            File(context.filesDir, "writing").deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
            (context as LingYueApp).container =
                AppContainer(aiTransport = FakeAiTransport(answer = { "理由：把说破的情绪换成动作，留给读的人去想\n改后：她攥着灯绳，攥得指节发白，也没有松开。" }))
            Prefs(context).saveAppearance(Appearance(mode = ThemeMode.LIGHT, blur = false, liquidGlass = false))
            val work = store.create("渡灯")
            workId = work.id
            chapterId = work.chapters.single().id
            store.renameChapter(workId, chapterId, "第三十七章 过江")
            store.saveText(workId, chapterId, text, count = false)
            store.updateReviews(workId) { listOf(mark("m1", "灯芯烧得只剩一小截。", ReviewReason.AWKWARD)) }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(seed).around(compose)
    private val ui = ComposeUi(compose)
    private val vm by lazy { ViewModelProvider(compose.activity)[AppViewModel::class.java] }

    @After
    fun tearDown() = ReadAloud.resetForTest()

    private fun mark(id: String, line: String, vararg why: ReviewReason): ReviewMark =
        ReviewMarks.of(id, chapterId, text, text.indexOf(line).let { it until it + line.length }, heard = false, now = System.currentTimeMillis()).copy(reasons = why.toSet())

    private fun capture(name: String) {
        compose.waitForIdle()
        val working = File(requireNotNull(System.getProperty("user.dir")))
        val output = File(if (working.name == "app") working else File(working, "app"), "build/outputs/ui-check/$name.png")
        output.parentFile!!.mkdirs()
        output.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 长按页上的 [word]。 */
    private fun longPress(word: String) {
        val node = compose.onNode(hasText(word, substring = true))
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(layouts)
        val at = layouts.single()
        val box = at.getBoundingBox(at.layoutInput.text.text.indexOf(word))
        node.performTouchInput { longClick(box.center, ViewConfiguration.getLongPressTimeout() + 200L) }
    }

    private fun openReading() {
        compose.runOnUiThread { vm.open(Screen.Work(workId)) }
        ui.waitForText("待改 1 处 ›")
        // 有待改的那一章列在下面。
        ui.waitForText("1 处", substring = false)
        capture("review-work-${mode()}")
        ui.click("开始读", scroll = true)
        ui.waitForText("江面白茫茫", substring = true)
        ui.waitForText("待改 1")
    }

    private fun mode() = if (vm.settings.appearance.value.mode == ThemeMode.DARK) "dark" else "light"

    @Test
    fun aSentenceIsMarkedRewrittenAndGoneThrough() {
        openReading()
        capture("review-page")
        longPress("复杂情绪")
        ui.waitForText("从这听", substring = false)
        capture("review-select")
        ui.click("待改")
        ui.waitForText("记下了")
        ui.click("写得太满")
        ui.waitFor(what = "原因存好") { store.reviews(workId).any { ReviewReason.OVERDONE in it.reasons } }
        capture("review-noted")
        // 点别处就收起；页眉上变成 2。
        compose.runOnUiThread { vm.review.close() }
        ui.waitForText("待改 2")

        longPress("什么也看不见")
        ui.waitForText("从这听", substring = false)
        ui.click("改")
        ui.waitForText("原来：", substring = true)
        capture("review-edit")
        compose.onNode(hasSetTextAction()).performTextReplacement("夜里起了雾，对岸的灯只剩一点黄。")
        ui.click("改好了")
        ui.waitFor(what = "写回那一章") { "对岸的灯只剩一点黄。" in store.text(workId, chapterId) }
        // 输入框里也有这几个字：等面板收起，看到的才是页上的。
        ui.waitForGone("原来：")
        ui.waitForText("对岸的灯", substring = true)
        capture("review-edited")

        // 待改一处一处过。
        ui.click("待改 2")
        ui.waitForDescription("第 1 处，共 2 处")
        capture("review-round")
        ui.click("先放着")
        ui.waitForDescription("第 2 处，共 2 处")
        ui.click("AI 改")
        ui.waitForText("换个说法")
        capture("review-round-ai")
        ui.click("收下")
        ui.waitFor(what = "AI 改的写进正文") { "攥得指节发白" in store.text(workId, chapterId) }
        // 正文先存，待改清单跟着存（两个文件）。
        ui.waitFor(what = "只剩先放着的那处") { store.reviews(workId).filter { it.open }.map { it.id } == listOf("m1") }
        ui.waitFor(what = "提示只留最新的一条") { compose.onAllNodes(hasText("撤销")).fetchSemanticsNodes().size == 1 }
        capture("review-round-done")
        ui.letMessageGo("改好了")

        // 编辑器里：正文有同样的标记，问题面板先列待改。
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        ui.clickDescription("查", substring = true)
        ui.click("问题")
        ui.waitForText("拗口", substring = true)
        capture("review-editor")
        ui.click("不改")
        ui.waitFor(what = "去掉了") { store.reviews(workId).none { it.open } }
    }

    @Test
    fun listeningNotesWithoutStopping() {
        compose.runOnUiThread { vm.settings.updateAppearance { it.copy(mode = ThemeMode.DARK) } }
        openReading()
        capture("review-page-dark")
        longPress("复杂情绪")
        ui.waitForText("从这听", substring = false)
        ui.click("AI 改")
        ui.waitFor(what = "AI 改好") { (vm.review.panel.value as? ReviewPanel.Ai)?.loading == false }
        ui.waitForText("换个说法")
        capture("review-ai-dark")
        ui.click("不要")
        longPress("船头挂着")
        ui.click("从这听")
        ui.waitForText("记一处")
        compose.runOnUiThread { engines.system.started(0) }
        ui.click("记一处")
        ui.waitForText("刚记：", substring = true)
        capture("review-listen-dark")
        assertTrue("朗读不停", ReadAloud.state.value!!.playing)
        ui.waitFor(what = "记进作品") { store.reviews(workId).any { it.heard } }
        ui.click("撤销")
        ui.waitFor(what = "撤掉") { store.reviews(workId).none { it.heard } }
        ui.click("停下")
        ui.waitFor(what = "停了") { ReadAloud.state.value == null }
    }
}
