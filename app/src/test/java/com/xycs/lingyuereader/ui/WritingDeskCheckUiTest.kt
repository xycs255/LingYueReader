package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.LingYueApp
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.WritingDeskWrap
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiRequest
import com.xycs.lingyuereader.ai.DuDengBook
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ThemeMode
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.staleLedger
import com.xycs.lingyuereader.testing.AppIdling
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiTransport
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * 写作台的体检和收尾（docs/writing-v2.md 第四节 4、5），虚构作品《渡灯记》第 3 章：
 * 体检在正文上标出本机查的（禁用套话），AI 对照状态查出的矛盾带原句和那条状态，读者快检三句；定位、AI 改这句（原地出差异、收下）、
 * 不改（记在细纲卡上，重新体检也不再列）。收尾一屏：勾掉一条，收好时只写勾了的、摘要、下一章要点，一次写进去，能按章撤；
 * 账本在整理以后被改过时什么都不写；收尾以后改了这一章，那几条标“可能过时”，再收尾一次就不标了。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [26], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingDeskCheckUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private var nextId = ""
    private val text = "林月站在渡口，冷笑一声。\n她把玉佩翻过来，背面刻着杜字。\n林月右臂一点也不疼，抬手就把船桨举了起来。\n门外有人敲了三下。"
    private val armSentence = "林月右臂一点也不疼，抬手就把船桨举了起来。"
    private val armFixed = "林月右臂还疼，只用左手去够船桨。"
    private val summary = "林月在渡口看清了玉佩背面的杜字，门外有人敲门。"
    private val wraps = AtomicInteger()

    /** 状态里哪一条的编号（〔状N〕）：按这一次请求发过去的状态找。 */
    private fun tagOf(r: AiRequest, needle: String): String =
        Regex("""〔(状\d+)〕((?:(?!\\n)[^〔])*)""").findAll(r.body).firstOrNull { needle in it.groupValues[2] }?.groupValues?.get(1)
            ?: error("状态里没有「$needle」")

    private val fake = FakeAiTransport(answer = { r ->
        when {
            r.feature == AiFeature.REVIEW && "这次你当追更的读者" in r.body ->
                """{"hook":{"line":"敲门声留住了人","quote":"门外有人敲了三下。"},"payoff":{"line":"玉佩背面的字给了一点满足","quote":"背面刻着杜字"},""" +
                    """"pacing":{"line":"四段太短，收得急","quote":"林月站在渡口"}}"""
            r.feature == AiFeature.REVIEW ->
                """{"issues":[{"quote":"抬手就把船桨举了起来","ref":"${tagOf(r, "右臂受伤")}","problem":"林月右臂有伤，举不起船桨。"}]}"""
            r.feature == AiFeature.SYNC && wraps.incrementAndGet() == 1 ->
                """{"summary":"$summary","updates":[
                    {"op":"close","ref":"${tagOf(r, "玉佩的来历")}","quote":"背面刻着杜字"},
                    {"op":"add","kind":"知情","subject":"林月","text":"玉佩背面刻着杜字","quote":"背面刻着杜字"},
                    {"op":"add","kind":"伏笔","text":"门外敲门的人","quote":"门外有人敲了三下"},
                    {"op":"end","ref":"${tagOf(r, "右臂受伤")}","quote":"林月右臂一点也不疼"}],
                    "next":["林月开门看是谁","沈默从后门进来"]}"""
            r.feature == AiFeature.SYNC ->
                """{"summary":"雨停了，林月松了口气。","updates":[{"op":"add","kind":"人物状态","subject":"林月","aspect":"心情","text":"松了口气","quote":"雨停了"}],"next":[]}"""
            r.feature == AiFeature.EDIT -> armFixed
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
            context.getSharedPreferences("writing_editor", Context.MODE_PRIVATE).edit().putBoolean("tabs_tip", true).commit()
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
            Prefs(context).saveAppearance(Appearance(mode = ThemeMode.LIGHT, blur = false, liquidGlass = false))
            (context as LingYueApp).container = AppContainer(aiTransport = fake)
            val book = DuDengBook(writingDir)
            workId = book.workId
            chapterId = book.ch[2]
            nextId = book.ch[3]
            book.store.saveText(workId, chapterId, text, count = false)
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
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        ui.waitFor(hasContentDescription("正文"))
        ui.waitFor(what = "正文读出来") { editorText() == text }
        return vm
    }

    private fun editorNode() = compose.onNodeWithContentDescription("正文").fetchSemanticsNode()

    private fun editorText(): String = editorNode().config.getOrElseNullable(SemanticsProperties.EditableText) { null }?.text.orEmpty()

    private fun checkMarks(): List<IntRange> = editorNode().config.getOrElseNullable(CheckMarks) { null }.orEmpty()

    private fun openCheck() {
        ui.click("查")
        ui.clickDescription("体检")
        ui.waitFor(hasContentDescription("收起体检"))
    }

    private fun openWrap() {
        ui.click("整理")
        ui.clickDescription("收尾")
        ui.inDialog { waitForText("本章摘要") }
    }

    /** 体检面板里某一条的序号（按“哪一类，一句话”找）。 */
    private fun numberOf(kind: String, title: String): Int {
        val d = compose.onAllNodes(hasContentDescription("体检：$kind，$title", substring = true)).fetchSemanticsNodes()
            .single().config[SemanticsProperties.ContentDescription].single()
        return Regex("第 (\\d+) 条").find(d)!!.groupValues[1].toInt()
    }

    private fun range(of: String): IntRange = text.indexOf(of).let { it until it + of.length }

    @Test
    fun theCheckupMarksTheTextListsAiFindingsAndEachCanBeLocatedFixedOrSkipped() {
        open()
        openCheck()
        // 本机：黑名单里的“冷笑一声”标在正文上、列成一条。
        ui.waitFor(what = "禁用套话标在正文上") { range("冷笑一声") in checkMarks() }
        ui.waitForText("禁用套话")
        // 对照状态：一句话、原句、违背的那条状态。
        ui.waitForText("林月右臂有伤，举不起船桨。")
        ui.waitForText("「抬手就把船桨举了起来」")
        ui.waitFor(hasText("右臂受伤", substring = true) and hasText("状态：", substring = true))
        // 读者快检：钩子、爽点、节奏各一句。
        listOf("敲门声留住了人", "玉佩背面的字给了一点满足", "四段太短，收得急").forEach { ui.waitForText(it) }
        ui.waitFor(what = "AI 查的也标在正文上") { range("抬手就把船桨举了起来") in checkMarks() }
        capture("paper-desk-check")

        // 定位：选中那几个字。
        val state = numberOf("对照状态", "林月右臂有伤")
        ui.clickDescription("定位第 $state 条", scroll = true)
        ui.waitFor(what = "选中原句") {
            editorNode().config.getOrElseNullable(SemanticsProperties.TextSelectionRange) { null } == range("抬手就把船桨举了起来").let { TextRange(it.first, it.last + 1) }
        }

        // AI 改这句：整句交给选中改，带着这一条的问题；正文里原地出差异，整段收下。
        val before = fake.requests.size
        ui.clickDescription("AI 改第 $state 条这句", scroll = true)
        ui.waitFor(hasContentDescription("收下第 1 处"))
        val ask = fake.requests.drop(before).single { it.feature == AiFeature.EDIT }.body
        assertTrue("改这句的要求发给了 AI", "和故事状态对不上" in ask && armSentence in ask)
        ui.click("整段收下")
        val fixed = text.replace(armSentence, armFixed)
        ui.waitFor(what = "那一句换成改后的") { store.text(workId, chapterId) == fixed }
        // 改过的那条不再列，体检面板回来。
        ui.waitFor(hasContentDescription("收起体检"))
        ui.waitForText("改过的 1 条不再列")
        assertFalse(ui.exists(hasText("林月右臂有伤，举不起船桨。")))

        // 不改：这一章不再提，记在细纲卡上；重新体检同样的回答也不再列。
        val hook = numberOf("钩子", "敲门声留住了人")
        ui.clickDescription("第 $hook 条不改", scroll = true)
        ui.waitForGone(hasText("敲门声留住了人"))
        ui.waitFor(what = "不改记在细纲卡上") { store.card(workId, chapterId).checkSkips.any { it.startsWith("HOOK|") } }
        val sent = fake.requests.size
        ui.click("重新体检", scroll = true)
        ui.waitFor(what = "重新问了两样") { fake.requests.size >= sent + 2 }
        ui.waitForText("四段太短，收得急")
        ui.waitForText("玉佩背面的字给了一点满足")
        assertFalse("不改过的那条不再列", ui.exists(hasText("敲门声留住了人")))
        // 换一个 ViewModel（离开、重进）也记着。
        assertEquals(1, WorkStore(writingDir).card(workId, chapterId).checkSkips.count { it.startsWith("HOOK|") })
    }

    @Test
    fun wrappingWritesOnlyTheTickedChangesWithSummaryAndNextPointsAndCanBeUndone() {
        val vm = open()
        val before = store.ledger(workId)
        openWrap()
        ui.inDialog {
            waitFor(hasContentDescription("新伏笔：门外敲门的人", substring = true))
            waitFor(hasContentDescription("伏笔·玉佩的来历：已回收", substring = true))
            waitFor(hasContentDescription("林月：玉佩背面刻着杜字", substring = true))
            waitFor(hasContentDescription("林月·身体：不再是“右臂受伤”", substring = true))
            waitForText("存进「第4章」")
            waitForText("林月开门看是谁")
            // 体检跟着跑了一次。
            waitForText("对照状态 1 条")
        }
        capture("paper-desk-wrap")
        // 新伏笔不要；摘要改一下。
        ui.inDialog { click(hasContentDescription("新伏笔：门外敲门的人", substring = true), scroll = true) }
        compose.onNode(hasSetTextAction() and hasText(summary)).performTextReplacement("林月看清了玉佩背面的杜字。")
        ui.inDialog { click("收好", scroll = true) }
        ui.waitFor(what = "收好写进去") { store.assist(workId).synced[chapterId] != null }
        val after = store.ledger(workId)
        assertTrue(after.first { it.text == "玉佩的来历" }.done)
        assertEquals(chapterId, after.first { it.text == "右臂受伤" }.untilId)
        assertEquals(chapterId, after.first { it.text == "玉佩背面刻着杜字" }.chapterId)
        assertFalse("没勾的不写", after.any { it.text == "门外敲门的人" })
        assertEquals(before.size + 1, after.size)
        assertEquals("林月看清了玉佩背面的杜字。", store.card(workId, chapterId).summary)
        assertEquals(listOf("林月开门看是谁", "沈默从后门进来"), store.card(workId, nextId).points.orEmpty().map { it.text })
        ui.waitFor(what = "收尾页收起") { vm.deskWrap.wraps.value.isEmpty() }
        assertTrue(store.staleLedger(workId, chapterId).isEmpty())

        // 撤销：按章撤回写进状态的（摘要、要点留着）。
        ui.click("撤销")
        ui.waitFor(what = "状态撤回") { store.assist(workId).synced[chapterId] == null }
        assertEquals(before.map(::comparable).toSet(), store.ledger(workId).map(::comparable).toSet())
        assertEquals("林月看清了玉佩背面的杜字。", store.card(workId, chapterId).summary)
    }

    @Test
    fun aLedgerChangedAfterTheProposalWritesNothingUntilReorganised() {
        open()
        openWrap()
        ui.inDialog { waitFor(hasContentDescription("伏笔·玉佩的来历：已回收", substring = true)) }
        // AI 整理以后作者在账本页改了那一条。
        val s = store
        val jade = s.ledger(workId).first { it.text == "玉佩的来历" }
        s.applyLedger(workId, listOf(LedgerOp.Update(jade.copy(text = "玉佩的来历（改）"))), "作者改")
        val ledger = s.ledger(workId).map(::comparable)
        val card = s.card(workId, chapterId).summary
        ui.inDialog { click("收好", scroll = true) }
        ui.waitForText("这次什么都没写")
        assertEquals(ledger, store.ledger(workId).map(::comparable))
        assertEquals(card, store.card(workId, chapterId).summary)
        assertTrue(store.card(workId, nextId).points.orEmpty().isEmpty())
        assertNull(store.assist(workId).synced[chapterId])
        assertTrue(WritingDeskWrap.CONFLICT.contains("重新整理"))
        // 重新整理：按现在的账本再来一份，这次收得好。
        ui.inDialog { click("重新整理", scroll = true) }
        ui.waitFor(what = "又整理了一次") { wraps.get() >= 2 }
        ui.inDialog { waitFor(hasContentDescription("林月·心情：松了口气", substring = true)) }
        ui.inDialog { click("收好", scroll = true) }
        ui.waitFor(what = "这次写进去了") { store.assist(workId).synced[chapterId] != null }
        assertTrue(store.ledger(workId).any { it.text == "松了口气" })
        assertEquals("雨停了，林月松了口气。", store.card(workId, chapterId).summary)
    }

    @Test
    fun editingAWrappedChapterMarksItsEntriesPossiblyStaleAndWrappingAgainClears() {
        val vm = open()
        openWrap()
        ui.inDialog { waitFor(hasContentDescription("林月：玉佩背面刻着杜字", substring = true)) }
        ui.inDialog { click("收好", scroll = true) }
        ui.waitFor(what = "收好") { store.assist(workId).synced[chapterId] != null }
        // “收好了”和随后的“前情没整理成”（这里的假 AI 不会整理前情）两条提示盖着底栏：都收起了再点标签。
        ui.waitForText("收好了")
        ui.letMessageGo("前情没整理成")
        ui.waitForGone("收好了")
        // 收尾以后又改了这一章。
        compose.onNodeWithContentDescription("正文").performTextReplacement(text + "\n雨停了。")
        ui.pauseTyping()
        ui.waitFor(what = "改的存下") { store.text(workId, chapterId).endsWith("雨停了。") }
        val stale = store.staleLedger(workId, chapterId)
        assertTrue(store.ledger(workId).filter { it.text in setOf("玉佩的来历", "右臂受伤", "玉佩背面刻着杜字") }.all { it.id in stale })
        openCheck()
        ui.waitForText("状态里这一章记的 ${stale.size} 条可能过时", substring = true)
        // 账本页上也标着。
        compose.runOnUiThread { vm.open(Screen.WorkLedger(workId, tab = "RECORDS")) }
        ui.waitForText("收尾以后又改过这几条所在的章", substring = true)
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        // 从账本页切回来，编辑器要过一会儿才在：先等它出现再读正文（读不到的节点会直接抛错，不是“还没成立”）。
        ui.waitFor(hasContentDescription("正文"))
        ui.waitFor(what = "正文读出来") { editorText().endsWith("雨停了。") }
        // 再收尾一次：收尾页上说一声，收好就不再标。
        openWrap()
        ui.inDialog {
            waitForText("上次收尾记的 ${stale.size} 条状态可能过时", substring = true)
            waitFor(hasContentDescription("林月·心情：松了口气", substring = true))
            click("收好", scroll = true)
        }
        ui.waitFor(what = "再收尾以后不再过时") { store.card(workId, chapterId).summary == "雨停了，林月松了口气。" && store.staleLedger(workId, chapterId).isEmpty() }
        assertTrue(store.staleLedger(workId).isEmpty())
    }

    /** 比账本时不看改动时间。 */
    private fun comparable(e: LedgerEntry) = e.copy(updatedAt = 0)

    private fun capture(name: String) {
        compose.waitForIdle()
        val working = File(requireNotNull(System.getProperty("user.dir")))
        val appDir = if (working.name == "app") working else File(working, "app")
        val output = File(appDir, "build/outputs/ui-check/$name.png")
        output.parentFile!!.mkdirs()
        output.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
