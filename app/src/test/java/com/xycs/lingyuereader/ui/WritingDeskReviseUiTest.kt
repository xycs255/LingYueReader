package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.LingYueApp
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.MarkOrigin
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ThemeMode
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.AppIdling
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiTransport
import kotlinx.coroutines.suspendCancellableCoroutine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.yukonga.miuix.kmp.basic.Text
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * 写作台的选中改（docs/writing-v2.md 第四节 3）：选中一段，菜单里点“选中改”，挑润色 / 按要求改；
 * AI 改好以后正文里原地显示差异（删的划线、加的朱字），一处一处收，或者整段收下。收下的那几段记成 AI 写的。
 * 系统的浮动操作条 Robolectric 里点不到：和 [WritingSelectionMenuUiTest] 一样换成一排照样列出菜单项的条。
 */
@RunWith(AndroidJUnit4::class)
// API 26：系统放大镜（API 28 起）在 Robolectric 的原生绘制下收起时会崩，选字测试避开它。
@Config(sdk = [26], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingDeskReviseUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private val first = "林月站在渡口，雨还没停。"
    private val text = "$first\n老周的船拴在柳树下，船上没有人。"
    private val answers = ConcurrentHashMap<AiFeature, String>()
    private val fake = FakeAiTransport(answer = { r -> answers[r.feature] ?: error("没给「${r.feature?.label}」准备回答") })

    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("writing_editor", Context.MODE_PRIVATE).edit().putBoolean("tabs_tip", true).commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
            Prefs(context).saveAppearance(Appearance(mode = ThemeMode.LIGHT, blur = false, liquidGlass = false))
            (context as LingYueApp).container = AppContainer(aiTransport = fake)
            val store = WorkStore(writingDir)
            val w = store.create("渡灯记")
            workId = w.id
            chapterId = w.chapters[0].id
            store.renameChapter(workId, chapterId, "第1章 空船")
            store.saveText(workId, chapterId, text, count = false)
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui by lazy { ComposeUi(compose) }
    private val store get() = WorkStore(writingDir)

    /** 代替系统操作条：记下要显示的菜单，关掉时结束。 */
    private class FakeToolbar : TextContextMenuProvider {
        var shown by mutableStateOf<TextContextMenuDataProvider?>(null)
        private var finish: (() -> Unit)? = null
        val session = object : TextContextMenuSession {
            override fun close() {
                finish?.invoke()
            }
        }

        override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
            try {
                suspendCancellableCoroutine { cont ->
                    shown = dataProvider
                    finish = { if (cont.isActive) cont.resume(Unit) }
                }
            } finally {
                shown = null
                finish = null
            }
        }
    }

    private val toolbar = FakeToolbar()

    private fun open(): AppViewModel {
        AppIdling.register(compose)
        // 自己给工厂：默认的工厂按第一个用例的 Application 建 ViewModel（读的是那个用例的目录）。
        val vm = ViewModelProvider(compose.activity, viewModelFactory { initializer { AppViewModel(compose.activity.application) } })[AppViewModel::class.java]
        compose.setContent {
            LingYueTheme(Appearance(mode = ThemeMode.LIGHT, blur = false, liquidGlass = false)) {
                CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides toolbar) {
                    Box(Modifier.fillMaxSize()) {
                        App(vm)
                        toolbar.shown?.let { data ->
                            Box(Modifier.fillMaxSize().padding(top = 150.dp), contentAlignment = Alignment.TopCenter) {
                                Row(Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF2B2B2B)).padding(horizontal = 4.dp)) {
                                    data.data().components.filterIsInstance<TextContextMenuItem>().forEach { item ->
                                        Text(
                                            item.label, color = Color.White, fontSize = 13.sp, maxLines = 1, softWrap = false,
                                            modifier = Modifier.clickable { item.onClick(toolbar.session) }.padding(horizontal = 7.dp, vertical = 12.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        ui.waitFor(hasContentDescription("正文"))
        ui.waitFor(what = "正文读出来") { editorText() == text }
        return vm
    }

    private fun editorText(): String =
        compose.onNodeWithContentDescription("正文").fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.EditableText) { null }?.text.orEmpty()

    /** 正文框停稳了（上面的要点卡读出来、长高完）：连着两次位置一样。 */
    private fun waitForSteadyEditor() {
        var last: androidx.compose.ui.geometry.Rect? = null
        ui.waitFor(what = "正文框停稳") {
            val now = compose.onNodeWithContentDescription("正文").fetchSemanticsNode().boundsInRoot
            (now == last).also { last = now }
        }
    }

    /** 双击第一行选中一个词、叫出菜单，点“选中改”。返回选中的那几个字在正文里的位置。 */
    private fun reviseAWord(): IntRange {
        waitForSteadyEditor()
        compose.onNodeWithContentDescription("正文").performTouchInput { doubleClick(Offset(112.dp.toPx(), 10.dp.toPx())) }
        ui.waitFor(what = "菜单弹出") { toolbar.shown != null }
        val sel = compose.onNodeWithContentDescription("正文").fetchSemanticsNode().config[SemanticsProperties.TextSelectionRange]
        assertTrue("双击选中了一个词：$sel", sel.length >= 2 && sel.max <= first.length)
        ui.click("选中改")
        ui.waitFor(hasContentDescription("收起选中改"))
        return sel.min until sel.max
    }

    @Test
    fun polishShowsAnInPlaceDiffAndHunksAreTakenOneByOne() {
        open()
        val r = reviseAWord()
        val word = text.substring(r)
        // 两处改动：前面加一个“独”，后面加一个“了”（中间隔着选中的词）。
        answers[AiFeature.EDIT] = "独${word}了"
        ui.click("润色")
        ui.waitFor(hasContentDescription("收下第 2 处"))
        // 正文里原地显示（显示时插进去，正文还没变）。
        val head = text.substring(0, r.first)
        val tail = text.substring(r.last + 1)
        ui.waitFor(what = "差异显示在正文里") { editorText() == "${head}独${word}了$tail" }
        assertEquals(text, store.text(workId, chapterId))
        capture("paper-desk-revise")
        // 只收第二处：正文里只多了“了”，第一处还等着。
        ui.clickDescription("收下第 2 处")
        ui.waitFor(what = "第二处收进正文") { store.text(workId, chapterId) == "$head${word}了$tail" }
        ui.waitFor(hasContentDescription("收下第 1 处"))
        ui.waitFor(what = "剩下的一处照样显示") { editorText() == "${head}独${word}了$tail" }
        val ai = store.marks(workId, chapterId)!!.spans.filter { it.origin == MarkOrigin.AI }
        val at = r.last + 1
        assertEquals("收下的“了”记成 AI 写的", listOf(at until at + 1), ai.map { it.start until it.end })
        // 第一处不要：差异收起，正文不动。
        ui.clickDescription("不要第 1 处")
        ui.waitFor(what = "选中改收起") { !ui.exists(hasContentDescription("收起选中改")) }
        ui.waitFor(what = "正文没多出“独”") { editorText() == "$head${word}了$tail" }
    }

    @Test
    fun aCustomAskIsSentAndTheWholePassageCanBeTakenAtOnce() {
        open()
        val r = reviseAWord()
        val word = text.substring(r)
        answers[AiFeature.EDIT] = "雨里的$word"
        compose.onNode(hasSetTextAction() and hasAnyDescendant(hasText("按要求改：写一句要怎么改")), useUnmergedTree = true).performTextReplacement("前面加上雨")
        ui.click("按要求改")
        ui.waitFor(hasContentDescription("收下第 1 处"))
        assertTrue("作者的要求发给了 AI", "前面加上雨" in fake.requests.single().body)
        ui.click("整段收下")
        val expected = text.substring(0, r.first) + "雨里的$word" + text.substring(r.last + 1)
        ui.waitFor(what = "整段换成改后的") { store.text(workId, chapterId) == expected }
        ui.waitFor(what = "选中改收起") { !ui.exists(hasContentDescription("收起选中改")) }
        assertEquals(3, store.marks(workId, chapterId)!!.aiChars)
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val working = File(requireNotNull(System.getProperty("user.dir")))
        val appDir = if (working.name == "app") working else File(working, "app")
        val output = File(appDir, "build/outputs/ui-check/$name.png")
        output.parentFile!!.mkdirs()
        output.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
