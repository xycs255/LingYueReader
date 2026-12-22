package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.LingYueApp
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.SlotState
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ThemeMode
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.AppIdling
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 开书向导（docs/writing-v2.md 第五节）：一屏一步、每步能跳过。虚构作品《渡灯记》：
 * 走完三步——设定一节一节收（不要的不存、改过的存改过的），第一卷章纲加减章数、删、挪，建好以后卷、章、各章要点都在；
 * 三步都跳过是一部能用的空作品；中途不开了，只留收下的。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingOpenBookUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")

    private val outline = "## 主线\n林月追查渡口那盏夜里自己亮起来的灯。"
    private val hero = "## 林月\n渡口茶馆的伙计，说话快，右手有旧伤。"
    private val cast = "## 沈默\n常来喝茶的客人，话少。\n## 老周\n茶馆掌柜，胆小。"
    private val world = "## 渡口\n渡口在城南，入夜就没有船。"
    private val worldEdited = "## 渡口\n渡口在城南，入夜就没有船，只有那盏灯亮着。"

    /** 第一卷第 k 章的要点（AI 给的）。 */
    private fun line(k: Int) = "林月在渡口的第${k}夜"

    private val fake = FakeAiTransport(answer = { r ->
        when (r.feature) {
            AiFeature.SETTING -> "【总纲】\n$outline\n【主角】\n$hero\n【主要人物】\n$cast\n【世界】\n$world"
            AiFeature.PLAN -> {
                val n = Regex("给第一卷排 (\\d+) 章").find(r.body)!!.groupValues[1].toInt()
                (1..n).joinToString("\n") { "第${it}章：${line(it)}" }
            }
            else -> error("没给「${r.feature?.label}」准备回答")
        }
    })

    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
            Prefs(context).saveAppearance(Appearance(mode = ThemeMode.LIGHT, blur = false, liquidGlass = false))
            (context as LingYueApp).container = AppContainer(aiTransport = fake)
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui by lazy { ComposeUi(compose) }
    private val store get() = WorkStore(writingDir)

    private fun open(): AppViewModel {
        AppIdling.register(compose)
        // 自己给工厂：默认的工厂按第一个用例的 Application 建 ViewModel（读的是那个用例的目录）。
        val vm = ViewModelProvider(compose.activity, viewModelFactory { initializer { AppViewModel(compose.activity.application) } })[AppViewModel::class.java]
        compose.setContent {
            LingYueTheme(Appearance(mode = ThemeMode.LIGHT, blur = false, liquidGlass = false)) { App(vm) }
        }
        compose.runOnUiThread {
            vm.newBook.start()
            vm.open(Screen.NewBook)
        }
        ui.waitForText("书名和卖点")
        return vm
    }

    /** 标签是 [label] 的空输入框（标签画在框里）。 */
    private fun field(label: String) = compose.onNode(hasSetTextAction() and hasAnyDescendant(hasText(label)), useUnmergedTree = true)

    private fun slot(part: String, state: String) = hasContentDescription("设定「$part」：$state")

    /** 向导是懒加载的列表：屏幕外的还没画，先滚过去。 */
    /** 页面上的列表：不是底部面板里的，也不是提示条那一列（倒着排的）。 */
    private val pageList = hasScrollToIndexAction() and !ComposeUi.inDialogMatcher and
        SemanticsMatcher("正着排") { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.reverseScrolling == false }

    private fun scrollTo(matcher: SemanticsMatcher) {
        compose.onNode(pageList).performScrollToNode(matcher)
        ui.waitFor(matcher)
    }

    private fun lines(vm: AppViewModel) = vm.newBook.state.value?.lines.orEmpty()

    @Test
    fun theWholePathSavesTheAcceptedSectionsAndBuildsTheFirstVolume() {
        val vm = open()
        field("书名").performTextReplacement("渡灯记")
        field("类型（比如：古代悬疑、都市异能）").performTextReplacement("江湖悬疑")
        field("一句卖点：谁、要什么、难在哪儿").performTextReplacement("渡口茶馆的伙计追查一盏夜里自己亮起来的灯")
        ui.click("下一步")

        // 第二步：建了作品，AI 起草四节，一节一节显示。
        ui.waitFor(what = "四节起草好") { vm.newBook.state.value?.slots?.all { it.state == SlotState.READY } == true }
        ui.waitFor(slot("总纲", "等你定"))
        ui.waitFor(slot("主角", "等你定"))
        val work = store.list().single()
        assertEquals("渡灯记", work.title)
        assertEquals("渡口茶馆的伙计追查一盏夜里自己亮起来的灯", work.synopsis)
        assertEquals("江湖悬疑", store.assist(work.id).flavor)
        val ask = fake.requests.single { it.feature == AiFeature.SETTING }.body
        assertTrue("卖点、类型发给了 AI", "渡口茶馆的伙计追查一盏夜里自己亮起来的灯" in ask && "江湖悬疑" in ask)
        capture("paper-open-book")

        // 总纲、主角收下；主要人物不要；世界改一句再收。
        ui.clickDescription("收下「总纲」", scroll = true)
        ui.waitFor(slot("总纲", "已收下"))
        ui.waitFor(what = "总纲马上存进设定包") { store.pack(work.id).any { it.title == "总纲" } }
        ui.clickDescription("收下「主角」", scroll = true)
        scrollTo(hasContentDescription("不要「主要人物」"))
        ui.clickDescription("不要「主要人物」", scroll = true)
        ui.waitFor(slot("主要人物", "不要了"))
        scrollTo(hasSetTextAction() and hasText(world))
        compose.onNode(hasSetTextAction() and hasText(world)).performTextReplacement(worldEdited)
        scrollTo(hasContentDescription("收下「世界」"))
        ui.clickDescription("收下「世界」", scroll = true)
        ui.waitFor(slot("世界", "已收下"))
        ui.waitFor(what = "三节存进设定包") { store.pack(work.id).size == 3 }
        ui.click("下一步")

        // 第三步：AI 排第一卷 10 章；改成 8 章重排；删掉第 2 章、第 1 章挪到第 2 行。
        ui.waitFor(what = "排好 10 章") { lines(vm).size == 10 && vm.newBook.state.value?.planning == false }
        scrollTo(hasText("少一章"))
        ui.click("少一章", scroll = true)
        ui.click("少一章", scroll = true)
        ui.waitForText("排 8 章")
        ui.click("重排", scroll = true)
        ui.waitFor(what = "重排成 8 章") { lines(vm).map { it.text } == (1..8).map(::line) && vm.newBook.state.value?.planning == false }
        ui.waitFor(hasContentDescription("删掉第2章"))
        capture("paper-open-book-volume")
        ui.clickDescription("删掉第2章", scroll = true)
        ui.waitFor(what = "删掉一行") { lines(vm).size == 7 }
        ui.clickDescription("第1章下移", scroll = true)
        ui.waitFor(what = "挪了一行") { lines(vm).map { it.text } == listOf(3, 1, 4, 5, 6, 7, 8).map(::line) }
        ui.click("建好")

        // 建好：去作品页；第一卷 7 章，一章一条要点，按排好的次序。
        ui.waitForText("作品进度")
        val built = store.get(work.id)!!
        assertEquals(listOf("第一卷"), built.volumes.map { it.title })
        assertEquals(listOf(3, 1, 4, 5, 6, 7, 8).map(::line), built.chapters.map { store.card(work.id, it.id).points!!.single().text })
        assertEquals((1..7).map { "第${it}章" }, built.chapters.map { it.title })
        // 设定包：收下的三份，不要的那节没存；人物档案是“## 名字”分节的。
        val pack = store.pack(work.id)
        assertEquals(setOf("总纲", "主角", "世界"), pack.map { it.title }.toSet())
        assertEquals(PackKind.CHARACTER, pack.single { it.title == "主角" }.kind)
        assertEquals(PackKind.CANON, pack.single { it.title == "世界" }.kind)
        assertEquals(worldEdited, store.packText(work.id, pack.single { it.title == "世界" }.id))
        assertEquals(hero, store.packText(work.id, pack.single { it.title == "主角" }.id))
        assertNull(vm.newBook.state.value)
    }

    @Test
    fun skippingEveryStepLeavesAValidEmptyWork() {
        val vm = open()
        field("书名").performTextReplacement("不记的书名")
        ui.click("跳过")
        ui.waitForText("第 2 步，共 3 步：设定")
        ui.click("跳过")
        ui.waitForText("第 3 步，共 3 步：第一卷章纲")
        ui.click("跳过")
        ui.waitForText("作品进度")
        val work = store.list().single()
        assertEquals("跳过第一步：填了的也不记", "未命名作品", work.title)
        assertEquals("", work.synopsis)
        assertEquals(listOf(WorkStore.DEFAULT_VOLUME), work.volumes.map { it.title })
        assertEquals(listOf("第1章"), work.chapters.map { it.title })
        assertNull(store.card(work.id, work.chapters.single().id).points)
        assertTrue("一节都没收：设定包是空的", store.pack(work.id).isEmpty())
        assertNull(vm.newBook.state.value)
    }

    @Test
    fun leavingMidwayKeepsOnlyWhatWasAccepted() {
        val vm = open()
        field("书名").performTextReplacement("渡灯记")
        ui.click("下一步")
        ui.waitFor(slot("总纲", "等你定"))
        ui.clickDescription("收下「总纲」", scroll = true)
        ui.waitFor(slot("总纲", "已收下"))
        ui.click("下一步")
        // 第一卷章纲排好了，还没点建好：不开了。
        ui.waitFor(what = "排好 10 章") { lines(vm).size == 10 }
        ui.clickDescription("返回")
        ui.waitForText("作品进度")
        val work = store.list().single()
        assertEquals(listOf("总纲"), store.pack(work.id).map { it.title })
        assertEquals("没点建好：不建章、不存要点", 1, work.chapters.size)
        assertNull(store.card(work.id, work.chapters.single().id).points)
        assertEquals(WorkStore.DEFAULT_VOLUME, work.volumes.single().title)
        assertNull(vm.newBook.state.value)
    }

    @Test
    fun theBlankWorkPathSkipsTheWizard() {
        open()
        field("书名").performTextReplacement("长夜")
        ui.click("直接建一部空白作品", scroll = true)
        ui.waitForText("作品进度")
        val work = store.list().single()
        assertEquals("长夜", work.title)
        assertEquals(1, work.chapters.size)
        assertTrue(fake.requests.isEmpty())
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
