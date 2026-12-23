package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.DuDengBook
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.ThemeMode
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.AppIdling
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.ManualPause
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 * 作品页上的章纲（docs/writing-v2.md 第五节：目录即章纲；第 7 步之四换下了规划树和单独的章纲页），虚构作品《渡灯记》两卷六章：
 * 每章一行要点、状态点（未写 / 在写 / 已收尾）、挂的伏笔、“可能过时”；就地改要点存进细纲卡；
 * “接下来 10 章”只收勾了的，已有要点的章不勾“替换”不动。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingOutlinePageUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private lateinit var book: DuDengBook
    private val workId get() = book.workId

    /** 第 k 章的要点（AI 给的）。 */
    private fun line(k: Int) = "第${k}章里林月又去了一趟渡口"

    private val fake = FakeAiTransport(answer = { r ->
        when (r.feature) {
            AiFeature.PLAN -> {
                val m = Regex("接着排第 (\\d+) 到第 (\\d+) 章").find(r.body)!!
                (m.groupValues[1].toInt()..m.groupValues[2].toInt()).joinToString("\n") { "第${it}章：${line(it)}" }
            }
            else -> error("没给「${r.feature?.label}」准备回答")
        }
    })

    /** 要点停一下再存的那一停：手动放行。 */
    private val pause = ManualPause()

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
            (context as LingYueApp).container = AppContainer(aiTransport = fake, pause = pause::pause)
            book = DuDengBook(writingDir)
            val s = book.store
            // 第 1 章收过尾（标成已收尾，记了正文指纹）。
            s.setStatus(workId, book.ch[0], ChapterStatus.FINAL, "收尾")
            s.updateAssist(workId) { it.copy(synced = it.synced + (book.ch[0] to SyncMark(ChapterSyncs.hash(s.text(workId, book.ch[0])), 1L))) }
            // 总纲在要点存下以后改过：第 6 章（存过要点、还没写）的要点可能过时；第 3 章的要点随后又存过一次，不算。
            val outline = s.pack(workId).first { it.title == "总纲" }
            val after = s.card(workId, book.ch[5]).updatedAt
            while (System.currentTimeMillis() <= after) Thread.sleep(1)
            s.savePackText(workId, outline.id, s.packText(workId, outline.id) + "\n## 走向\n第二卷林月过河。")
            val saved = s.pack(workId).first { it.id == outline.id }.updatedAt
            while (System.currentTimeMillis() <= saved) Thread.sleep(1)
            s.updateCard(workId, book.ch[2]) { it.copy(points = it.points!!.map { p -> p.copy(text = p.text.trim()) } + com.xycs.lingyuereader.data.ChapterPoints.point("雨停了")) }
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
        compose.runOnUiThread { vm.open(Screen.Work(workId)) }
        ui.waitForText("改信息")
        // 章纲就在作品页上（占了原来规划树的位置）。
        scrollTo(row(1, "已收尾"))
        return vm
    }

    /** 章纲上一章的那一行：读屏念章号、章名、状态、字数、“去写”。 */
    private fun row(n: Int, status: String) = hasContentDescription("第${n}章「第${n}章」，$status，", substring = true)

    /** 章纲是懒加载的列表：屏幕外的行还没画，先滚过去。 */
    /** 页面上的列表：不是底部面板里的，也不是提示条那一列（倒着排的）。 */
    private val pageList = hasScrollToIndexAction() and !ComposeUi.inDialogMatcher and
        SemanticsMatcher("正着排") { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.reverseScrolling == false }

    private fun scrollTo(matcher: SemanticsMatcher) {
        // 页面分几批读出来：上面的行后到，会把刚滚到的又推出屏幕，所以没看见就再滚一次。
        ui.waitFor {
            runCatching { compose.onNode(pageList).performScrollToNode(matcher) }
            ui.exists(matcher)
        }
    }

    @Test
    fun rowsShowPointsStatusPromisesAndPossiblyStale() {
        open()
        listOf(1 to "已收尾", 2 to "在写", 3 to "在写").forEach { (n, s) -> scrollTo(row(n, s)) }
        // 要点：第一条，还有几条写在后面。
        scrollTo(hasText("林月在渡口等船，遇见沈默（还有 3 条）"))
        // 伏笔：账本里计划在这一章埋、收的。
        scrollTo(hasContentDescription("第1章伏笔：埋「玉佩的来历」", substring = true))
        scrollTo(hasContentDescription("第2章伏笔：埋「杜娘是灯主的女儿」", substring = true))
        scrollTo(hasContentDescription("第3章伏笔：收「玉佩的来历」", substring = true))
        assertFalse("第 3 章的要点在总纲改了以后又存过", ui.exists(hasContentDescription("第3章要点可能过时", substring = true)))
        capture("paper-outline")
        listOf(4 to "未写", 5 to "在写", 6 to "未写").forEach { (n, s) -> scrollTo(row(n, s)) }
        scrollTo(hasContentDescription("第5章伏笔：收「杜娘是灯主的女儿」", substring = true))
        // 可能过时：第 6 章的要点在总纲改之前存的。
        scrollTo(hasText("林月过河去染坊找杜娘（还有 1 条）"))
        scrollTo(hasContentDescription("第6章要点可能过时：设定《总纲》在要点存下以后改过"))
    }

    @Test
    fun editingAPointInlineSavesItToTheCardAndTheTitleOpensTheDesk() {
        open()
        scrollTo(hasContentDescription("第4章要点：还没有，点开改"))
        ui.clickDescription("第4章要点：还没有，点开改", scroll = true)
        compose.onNodeWithContentDescription("加一条要点").performTextReplacement("林月去对岸找杜娘")
        ui.waitFor(what = "要点存进细纲卡") { pause.letGo(); store.card(workId, book.ch[3]).points.orEmpty().map { it.text } == listOf("林月去对岸找杜娘") }
        // 第 6 章的要点改过：不再标可能过时。
        scrollTo(hasContentDescription("第6章要点：林月过河去染坊找杜娘，点开改"))
        ui.clickDescription("第6章要点：林月过河去染坊找杜娘，点开改", scroll = true)
        compose.onNodeWithContentDescription("第 2 条要点").performTextReplacement("渡口的灯灭了")
        ui.waitForGone(hasContentDescription("第6章要点可能过时", substring = true))
        ui.waitFor(what = "第 6 章存好") { pause.letGo(); store.card(workId, book.ch[5]).points.orEmpty().map { it.text } == listOf("林月过河去染坊找杜娘", "渡口的灯灭了") }
        // 点章名去写作台：要点卡上就是刚改的。
        scrollTo(row(4, "未写"))
        ui.click(row(4, "未写"), scroll = true)
        ui.waitFor(hasContentDescription("正文"))
        ui.waitFor(hasContentDescription("本章要点，1 条"))
    }

    @Test
    fun theNextTenChaptersWriteOnlyTheTickedLinesAndNeverOverwriteWithoutReplace() {
        val vm = open()
        scrollTo(hasText("接下来 10 章"))
        ui.click("接下来 10 章", scroll = true)
        // 从第 4 章（第一章没正文也没要点的）起：第 4 到第 6 章在目录里，第 7 到第 13 章新建。
        ui.inDialog { waitFor(hasContentDescription("第13章：收下")) }
        val ask = fake.requests.single { it.feature == AiFeature.PLAN }.body
        assertTrue("已有的章纲发给了 AI", "第3章「第3章」：林月在渡口等船，遇见沈默；两人谈起玉佩的来历；门外有人敲门；雨停了（在写）" in ask)
        ui.inDialog { waitForText("已有要点：林月过河去染坊找杜娘；渡口的灯又亮了") }
        capture("paper-outline-next")
        // 第 8 章不要；第 6 章已有要点：勾上收下，但不勾替换。
        ui.inDialog { click(hasContentDescription("第8章：收下"), scroll = true) }
        ui.inDialog { click(hasContentDescription("第6章：收下"), scroll = true) }
        ui.inDialog { click("收下 8 章", scroll = true) }
        ui.waitForText("没勾替换，没动")
        val w = store.get(workId)!!
        assertEquals(12, w.chapters.size)
        assertEquals(listOf(line(4)), store.card(workId, book.ch[3]).points!!.map { it.text })
        assertEquals(listOf(line(5)), store.card(workId, book.ch[4]).points!!.map { it.text })
        assertEquals("已有要点、没勾替换：不动", listOf("林月过河去染坊找杜娘", "渡口的灯又亮了"), store.card(workId, book.ch[5]).points!!.map { it.text })
        assertEquals(listOf(7, 9, 10, 11, 12, 13).map(::line), w.chapters.drop(6).map { store.card(workId, it.id).points!!.single().text })
        assertEquals((7..12).map { "第${it}章" }, w.chapters.drop(6).map { it.title })
        assertTrue("新章在最后一卷", w.volumes.last().chapters.size == 10)
        // 新章进了章纲页。
        ui.waitFor(what = "章纲页重读") { vm.outlinePage.rows.value[workId]?.size == 12 }
        scrollTo(row(12, "未写"))
        assertNull(store.card(workId, book.ch[0]).points)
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
