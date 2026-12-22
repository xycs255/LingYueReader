package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.DeskBlocks
import com.xycs.lingyuereader.LingYueApp
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.WritingDesk
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.SourceMarks
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.AppIdling
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.ManualPause
import com.xycs.lingyuereader.testing.Timeouts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * 写作台（docs/writing-v2.md 第四节）：本章要点卡、底栏“写”、待收块（收下 / 重写 / 不要）、“你改过 x%”、“AI 收到了什么”。
 * 请求都走写作台的任务（假 AI 通道按功能回答）；待收块转屏、进程重来都还在。选中改在 [WritingDeskReviseUiTest]。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingDeskUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""
    private var emptyId = ""
    private val text = "林月站在渡口，雨还没停。\n老周的船拴在柳树下，船上没有人。"
    private val points = listOf(
        ChapterPoint("p1", "沈默撑伞赶来，说老周昨夜没回来"),
        ChapterPoint("p2", "杜娘开门，说顾长风带人来过"),
        ChapterPoint("p3", "停在：两人决定去白沙渡"),
    )

    /** 各功能的回答；[gates] 里第 i 段流出去之前要等的（测“写到一半”）。 */
    private val answers = ConcurrentHashMap<AiFeature, String>()
    private val gates = ConcurrentHashMap<Int, CountDownLatch>()
    private val fake = FakeAiTransport(
        answer = { r -> answers[r.feature] ?: error("没给「${r.feature?.label}」准备回答") },
        // 写正文的回答拆成两半流回去：前一半先到，后一半等测试放行。
        split = { r, t -> if (r.feature == AiFeature.INLINE && t.length > 4) listOf(t.substring(0, t.length / 2), t.substring(t.length / 2)) else listOf(t) },
        beforePiece = { _, i -> gates[i]?.let { check(it.await(Timeouts.UI, TimeUnit.MILLISECONDS)) { "第 $i 段一直没放行" } } },
    )

    /** 要点、视角停一下再存的那一停：手动放行。 */
    private val pause = ManualPause()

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
            // 请求不连网：走假通道（地址不会被连）。
            (context as LingYueApp).container = AppContainer(aiTransport = fake, pause = pause::pause)
            val store = WorkStore(writingDir)
            val w = store.create("渡灯记")
            workId = w.id
            chapterId = w.chapters[0].id
            store.renameChapter(workId, chapterId, "第1章 空船")
            store.saveText(workId, chapterId, text, count = false)
            store.saveCard(workId, chapterId, ChapterCard(points = points))
            val later = store.addChapter(workId, w.volumes[0].id)!!.second.id
            store.renameChapter(workId, later, "第2章 白沙渡")
            emptyId = store.addChapter(workId, w.volumes[0].id)!!.second.id
            store.renameChapter(workId, emptyId, "第3章 夜船")
            // 对 AI 隐藏到第 2 章的设定：第 1 章的请求不发，“AI 收到了什么”里列出来。
            val secret = store.addPackDoc(workId, PackKind.CANON, "灯主之谜", "灯主是沈默的师父。")
            store.updatePackDoc(workId, secret.id) { it.copy(hideUntil = later) }
        }

        override fun after() {
            // 别让等着放行的请求一直占着线程。
            gates.values.forEach { it.countDown() }
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui by lazy { ComposeUi(compose) }
    private val vm: AppViewModel get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]
    private val store get() = WorkStore(writingDir)
    private val key get() = WritingDesk.key(workId, chapterId)

    private fun open(chapter: String = chapterId) {
        AppIdling.register(compose)
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapter)) }
        ui.waitFor(hasContentDescription("正文"))
        ui.waitFor(hasContentDescription("本章要点，", substring = true))
        if (chapter == chapterId) ui.waitFor(what = "正文读出来") { editorText() == text }
    }

    /** 编辑框里显示的字（插着待收块时也包括它们）。 */
    private fun editorText(): String =
        compose.onNodeWithContentDescription("正文").fetchSemanticsNode().config.getOrElseNullable(SemanticsProperties.EditableText) { null }?.text.orEmpty()

    private fun blocks() = vm.desk.blocks.value[key].orEmpty()

    /** 光标放到正文末尾，点“写”。 */
    private fun writeAtEnd() {
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(text.length))
        ui.clickDescription("写下一个要点")
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val working = File(requireNotNull(System.getProperty("user.dir")))
        val appDir = if (working.name == "app") working else File(working, "app")
        val output = File(appDir, "build/outputs/ui-check/$name.png")
        output.parentFile!!.mkdirs()
        output.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun writeStreamsIntoABlockWhileTheAuthorKeepsTypingAndAcceptLandsAtTheAnchor() {
        val answer = "沈默撑着伞过来，伞沿滴着水。他说老周昨夜就没回来。"
        answers[AiFeature.INLINE] = answer
        gates[1] = CountDownLatch(1)
        open()
        writeAtEnd()
        // 前一半先流进块里：块显示在正文末尾（编辑框里看得见），块下面是“停下”。
        val half = answer.substring(0, answer.length / 2)
        ui.waitFor(hasContentDescription("停下第 1 块"))
        ui.waitFor(what = "前一半流进块里") { DeskBlocks.body(blocks().single()) == half && half in editorText() }
        assertEquals(BlockState.WRITING, blocks().single().state)
        // 编辑器不锁：在开头接着打字。
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(0))
        compose.onNodeWithContentDescription("正文").performTextInput("清早，")
        ui.waitFor(what = "开头打的字进了正文") { editorText().startsWith("清早，林月") }
        gates.getValue(1).countDown()
        ui.waitFor(hasContentDescription("收下第 1 块"))
        assertEquals(answer, DeskBlocks.body(blocks().single()))
        capture("paper-desk")
        ui.clickDescription("收下第 1 块")
        // 收下的字落在锚点上（正文末尾），开头打的字还在；块没了，第一条要点记成写过。
        val expected = "清早，$text\n$answer"
        ui.waitFor(what = "收下的正文存盘") { store.text(workId, chapterId) == expected }
        ui.waitFor(what = "块收起") { blocks().isEmpty() && store.blocks(workId, chapterId).isEmpty() }
        assertEquals(expected, editorText())
        ui.waitFor(what = "要点记成写过") { store.card(workId, chapterId).points?.first()?.done == true }
        // 这一章有 AI 写的字了：状态行说“你改过 0%”。
        ui.waitForText("你改过 0%")
        assertEquals(answer.length, store.marks(workId, chapterId)?.aiChars)
    }

    /**
     * 来源标记的现场（等“你改过 x%”超时时带上）：盘上存的标记（AI 字数、改过的字数、指纹，和盘上正文的指纹对不对得上）、
     * 写作台内存里的标记、盘上的正文。
     */
    private fun marksScene(): String {
        val s = store
        val saved = s.text(workId, chapterId)
        val file = File(writingDir, "works/$workId/$chapterId.marks.json")
        val stored = if (!file.isFile) "没有标记文件" else runCatching { SourceMarks.parse(file.readText()) }.fold(
            { m -> "aiChars=${m.aiChars} editedChars=${m.editedChars} textHash=${m.textHash} 对上盘上正文=${m.textHash == SourceMarks.hash(saved)}" },
            { e -> "读不出：${e.message}" },
        )
        val current = runCatching { s.marks(workId, chapterId) }.getOrNull()
        val desk = vm.desk.marks.value[key]
        return "盘上存的标记：$stored；对上正文以后：aiChars=${current?.aiChars} editedChars=${current?.editedChars}；" +
            "写作台内存里（desk.marks）：aiChars=${desk?.aiChars} editedChars=${desk?.editedChars} textHash=${desk?.textHash}；盘上正文：「$saved」"
    }

    /** 做 [block]（里面在等）；等超时了，把来源标记的现场（[marksScene]）连同原来的错一起报出来。 */
    private fun withMarksScene(what: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            throw AssertionError("等不到：$what。${marksScene()}", e)
        }
    }

    @Test
    fun typingInsideABlockAcceptsItAndCountsAsEdited() {
        val answer = "沈默撑着伞过来，伞沿滴着水。他说老周昨夜就没回来。"
        answers[AiFeature.INLINE] = answer
        open()
        writeAtEnd()
        ui.waitFor(hasContentDescription("收下第 1 块"))
        // 点进块里 AI 写的字（按钮那一行的上面一行）：块收下，光标就在点的地方；接着打一个字。
        // 按钮那一行和正文一样高（32dp），按钮的点按范围 40dp、上下各多出 4dp：再往上半行就是块的最后一行字。按屏幕坐标点。
        val bar = compose.onNodeWithContentDescription("收下第 1 块").getUnclippedBoundsInRoot()
        compose.onRoot().performTouchInput { click(Offset((bar.left + 50.dp).toPx(), (bar.top - 12.dp).toPx())) }
        ui.waitFor(what = "点进块里就收下") { blocks().isEmpty() && store.text(workId, chapterId) == "$text\n$answer" }
        compose.onNodeWithContentDescription("正文").performTextInput("改")
        ui.pauseTyping()
        ui.waitFor(what = "打的字落在收下的那段里") {
            val now = store.text(workId, chapterId)
            now.length == text.length + 1 + answer.length + 1 && now.startsWith("$text\n") && now.substring(text.length + 1) != answer
        }
        // AI 写的字里改了一个：你改过 1 /（字数 + 1）。先等盘上的标记记下改过的那个字，再等界面。
        withMarksScene("盘上的来源标记记下改过 1 个字") { ui.waitFor(what = "盘上的来源标记记下改过 1 个字") { store.marks(workId, chapterId)?.editedChars == 1 } }
        val share = (100.0 / (answer.length + 1)).roundToInt()
        withMarksScene("界面显示“你改过 $share%”") { ui.waitForText("你改过 $share%") }
        val marks = store.marks(workId, chapterId)!!
        assertEquals(answer.length, marks.aiChars)
        assertEquals(1, marks.editedChars)
    }

    @Test
    fun rewriteWithAnAskThenDropTheBlock() {
        answers[AiFeature.INLINE] = "沈默撑着伞过来，伞沿滴着水。"
        answers[AiFeature.DRAFT] = "雨小了，沈默收起伞，站在船头。"
        open()
        writeAtEnd()
        ui.waitFor(hasContentDescription("收下第 1 块"))
        ui.clickDescription("重写第 1 块")
        ui.inDialog { waitForText("重写这一块") }
        compose.onNode(hasSetTextAction() and ComposeUi.inDialogMatcher).performTextInput("写短一点，人站到船头")
        ui.inDialog { click("重写") }
        ui.waitFor(what = "块换成重写的") { blocks().singleOrNull()?.let { DeskBlocks.body(it) == "雨小了，沈默收起伞，站在船头。" && it.state == BlockState.READY } == true }
        val rewrite = fake.requests.last()
        assertEquals(AiFeature.DRAFT, rewrite.feature)
        assertTrue("作者加的一句要求发给了 AI", "写短一点，人站到船头" in rewrite.body)
        // 写完先在内存里换好（马上显示），写盘随后排队：等它落盘。
        ui.waitFor(what = "重写的块写盘了") { store.blocks(workId, chapterId).singleOrNull()?.let(DeskBlocks::body) == "雨小了，沈默收起伞，站在船头。" }
        // 不要：块没了，正文没动。
        ui.clickDescription("不要第 1 块")
        ui.waitFor(what = "块拿掉") { blocks().isEmpty() && store.blocks(workId, chapterId).isEmpty() }
        ui.waitFor(what = "正文没动") { editorText() == text }
        assertEquals(text, store.text(workId, chapterId))
    }

    @Test
    fun aBlockSurvivesRotationAndAProcessRestartEvenHalfWritten() {
        val answer = "沈默撑着伞过来，伞沿滴着水。他说老周昨夜就没回来。"
        answers[AiFeature.INLINE] = answer
        gates[1] = CountDownLatch(1)
        open()
        writeAtEnd()
        val half = answer.substring(0, answer.length / 2)
        ui.waitFor(what = "前一半写盘") { store.blocks(workId, chapterId).singleOrNull()?.let(DeskBlocks::body) == half }
        // 转屏：写作台在 ViewModel 里，块还在写。
        compose.activityRule.scenario.recreate()
        ui.waitFor(hasContentDescription("停下第 1 块"))
        // 进程重来（ViewModel 没了，请求也断了）：从盘上读回来，写出来的半截能收下。
        val before = vm
        compose.runOnUiThread { compose.activity.viewModelStore.clear() }
        compose.activityRule.scenario.recreate()
        assertNotSame(before, vm)
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        ui.waitFor(hasContentDescription("收下第 1 块"))
        ui.waitFor(what = "半截显示在正文末尾") { editorText().startsWith("$text\n$half") }
        assertEquals(BlockState.READY, blocks().single().state)
        ui.clickDescription("收下第 1 块")
        ui.waitFor(what = "收下的半截存盘") { store.text(workId, chapterId) == "$text\n$half" }
    }

    @Test
    fun longPressWritesOneBlockPerRemainingPointAndTheyLandInOrder() {
        val one = "沈默撑着伞过来，说老周昨夜没回来。"
        val two = "杜娘拉开门闩，说顾长风带人来过。"
        val three = "两人对看一眼，决定去白沙渡。"
        answers[AiFeature.INLINE] = "【要点 1】\n$one\n【要点 2】\n$two\n【要点 3】\n$three"
        open()
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(text.length))
        compose.onNodeWithContentDescription("写下一个要点").performTouchInput { longClick() }
        listOf(1, 2, 3).forEach { ui.waitFor(hasContentDescription("收下第 $it 块")) }
        assertEquals(listOf("p1", "p2", "p3"), blocks().map { it.pointId })
        assertEquals(listOf(one, two, three), blocks().map(DeskBlocks::body))
        assertEquals("一次请求", 1, fake.requests.size)
        // 先收第一块：后面两块挂到它后面，接着收。
        ui.clickDescription("收下第 1 块")
        ui.waitFor(what = "第一块收下") { blocks().size == 2 }
        ui.clickDescription("收下第 1 块")
        ui.waitFor(what = "第二块收下") { blocks().size == 1 }
        ui.clickDescription("收下第 1 块")
        ui.waitFor(what = "三块按要点的顺序落在正文末尾") { store.text(workId, chapterId) == "$text\n$one\n$two\n$three" }
        ui.waitFor(what = "三条要点都记成写过") { store.card(workId, chapterId).points?.all { it.done } == true }
        // 都写过了：再点“写”只说一声。
        ui.clickDescription("写下一个要点")
        ui.waitForText("本章要点都写完了")
    }

    @Test
    fun pointsAreEditedInlineAndSaved() {
        open(emptyId)
        // 没有要点：卡展开，空着的那一行提示怎么写。
        ui.waitForText(WritingDesk.NO_POINTS)
        compose.onNodeWithContentDescription("加一条要点").performTextInput("林月到渡口，船上没人")
        ui.waitFor(hasContentDescription("第 1 条要点"))
        ui.waitFor(what = "要点存进卡") { pause.letGo(); store.card(workId, emptyId).points?.map { it.text } == listOf("林月到渡口，船上没人") }
        compose.onNodeWithContentDescription("加一条要点").performTextInput("停在：沈默推门进来")
        compose.onNodeWithContentDescription("第 1 条要点").performTextReplacement("林月到渡口，老周的船上没人")
        ui.waitFor(what = "改的、加的都存进卡") {
            pause.letGo()
            store.card(workId, emptyId).points?.map { it.text } == listOf("林月到渡口，老周的船上没人", "停在：沈默推门进来")
        }
        ui.clickDescription("删掉第 2 条要点")
        ui.waitFor(what = "删的存进卡") { pause.letGo(); store.card(workId, emptyId).points?.map { it.text } == listOf("林月到渡口，老周的船上没人") }
        // 要点下面折着“视角与伏笔”（细纲卡页删了，视角、伏笔动作、事实边界在这里改）：改了停一下存进细纲卡，要点不动。
        ui.clickDescription("视角与伏笔，没填")
        compose.onNodeWithContentDescription("视角人物").performTextInput("沈默")
        compose.onNodeWithContentDescription("伏笔动作").performTextInput("埋：铜灯底座的记号")
        ui.waitFor(what = "视角、伏笔存进卡") { pause.letGo(); store.card(workId, emptyId).let { it.pov == "沈默" && it.moves.map { m -> m.text } == listOf("铜灯底座的记号") } }
        assertEquals(listOf("林月到渡口，老周的船上没人"), store.card(workId, emptyId).points?.map { it.text })
        // 离开再回来（转屏）：还是存的那几条。
        compose.activityRule.scenario.recreate()
        ui.waitFor(hasContentDescription("本章要点，1 条"))
        ui.waitFor(hasContentDescription("视角与伏笔，视角：沈默 · 伏笔 1 条"))
    }

    @Test
    fun threeDirectionsFillThePointsWhenOneIsPicked() {
        answers[AiFeature.PLAN] = JSONObject().put("options", JSONArray()
            .put(JSONObject().put("title", "空船").put("what", "林月在船舱里找到半张药方。老周的斗笠还挂在桅杆上。").put("end", "河上传来号子"))
            .put(JSONObject().put("title", "夜访").put("what", "杜娘深夜敲门，递来顾长风的信。").put("end", "停在林月拆信"))
            .put(JSONObject().put("title", "追船").put("what", "沈默借来小舟，两人顺流去追漕帮的船。").put("end", "白沙渡的灯亮了")),
        ).toString()
        open(emptyId)
        ui.click("给我 3 个走向")
        ui.waitFor(hasContentDescription("第 3 个：", substring = true))
        assertEquals(AiFeature.PLAN, fake.requests.single().feature)
        ui.clickDescription("第 2 个：", substring = true)
        ui.waitFor(what = "挑的走向填进要点") {
            pause.letGo()
            store.card(workId, emptyId).points?.map { it.text } == listOf("杜娘深夜敲门，递来顾长风的信。", "停在林月拆信")
        }
        ui.waitFor(hasContentDescription("第 2 条要点"))
        assertEquals(DeskBlocks.directionPoints(WritingTask.Direction("夜访", "杜娘深夜敲门，递来顾长风的信。", "停在林月拆信")),
            store.card(workId, emptyId).points!!.map { it.text })
    }

    @Test
    fun theContextSheetShowsWhatWasSentAndWhatWasHidden() {
        answers[AiFeature.INLINE] = "沈默撑着伞过来，伞沿滴着水。"
        open()
        writeAtEnd()
        ui.waitFor(hasContentDescription("收下第 1 块"))
        ui.clickDescription("第 1 块：AI 收到了什么")
        ui.inDialog {
            waitForText("AI 收到了什么")
            waitForText("发出去的")
            waitForText("本章要点")
            waitForText("没发：对 AI 隐藏的")
            waitForText("《灯主之谜》")
            waitForText("对 AI 隐藏到「第2章 白沙渡」")
        }
        val sent = fake.requests.single().body
        assertTrue("隐藏的设定没发出去", "灯主是沈默的师父" !in sent)
    }
}
