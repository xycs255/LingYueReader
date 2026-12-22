package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import androidx.activity.compose.setContent
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.util.Collections
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.FakeAiServer
import com.xycs.lingyuereader.testing.AiReply
import com.xycs.lingyuereader.testing.assertNothingSent

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingAiUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private val name = TestName()
    private var workId = ""
    private var chapterId = ""
    private lateinit var ai: FakeAiServer
    /** 发给假服务商的每个请求里用户那条消息。 */
    private val prompts: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** 每个请求的系统提示和整个请求体。 */
    private val systems: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val bodies: MutableList<JSONObject> = Collections.synchronizedList(mutableListOf())
    private val draft = "他推门进来。\n风很大。\n他再门口等着，天色以晚。"

    private val seed = object : ExternalResource() {
        override fun before() {
            ai = FakeAiServer { call ->
                val body = call.body
                val user = call.user
                prompts += user
                bodies += body
                systems += call.system
                val answer = "1. 让他听见门外的脚步声。"
                val finish = "stop"
                AiReply.Chat(answer, finish)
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
            store.saveText(w.id, w.chapters[0].id, draft)
            workId = w.id
            chapterId = w.chapters[0].id
        }

        override fun after() {
            ai.close()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(name).around(seed).around(compose)

    private val ui = ComposeUi(compose)



    private fun openEditor() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        ui.waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
    }

    /** 写作台不自己发请求：打字、挪光标都不发（以前的写作建议删了，写作模式 v2 第 7 步）。 */
    @Test
    fun nothingIsSentAutomatically() {
        openEditor()
        compose.onNodeWithContentDescription("正文").performTextInputSelection(TextRange(3))
        // 停上四秒：编辑器里停笔要做的事（存盘、检查）都做了，也没有请求。
        ui.passTime(4_000)
        assertNothingSent(prompts)
    }

    /** 口味在“写法”页（[WorkCraftScreen]）：同一个事件里贴进去就返回，不给 600ms 防抖机会，离开时补存读到的是最新的字。 */
    @Test
    fun pastingTheFlavorAndLeavingImmediatelyStillSavesIt() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val flavor = "合成样本：对白短一些，人物各有语气；叙述保持清楚。"
        compose.runOnUiThread { vm.open(Screen.WorkCraft(workId)) }
        ui.waitFor { vm.writingAi.assists.value[workId] != null }
        ui.waitForText("这部书的口味")
        compose.onAllNodes(hasSetTextAction())[0].performSemanticsAction(SemanticsActions.SetText) { set ->
            set(AnnotatedString(flavor))
            vm.back()
        }
        ui.waitFor { WorkStore(writingDir).assist(workId).flavor == flavor }
        assertTrue(prompts.isEmpty())
    }

    /** “这部书的口味”空着时显示例子；边打边存。文风要求（以前在设置页，现在不能改了）不被动到。 */
    @Test
    fun theBooksFlavorShowsAnExampleAndIsSaved() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        WorkStore(writingDir).updateAssist(workId) { it.copy(style = "旧的文风要求") }
        compose.runOnUiThread { vm.open(Screen.WorkCraft(workId)) }
        ui.waitFor { vm.writingAi.assists.value[workId] != null }
        ui.waitForText("这部书的口味")
        compose.onNodeWithText(FLAVOR_EXAMPLE, substring = true).assertExists()
        val flavor = "合成样本：轻松带吐槽，主角爱算计，叙述者偶尔玩梗。"
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement(flavor)
        ui.pauseTyping()
        ui.waitFor { WorkStore(writingDir).assist(workId).flavor == flavor }
        assertEquals("旧的文风要求", WorkStore(writingDir).assist(workId).style)
        assertTrue(prompts.isEmpty())
    }

    /** 作者样章：自己贴一段，加上了列在“作者样章”下；太长的不加、对话框里说为什么。不发请求。 */
    @Test
    fun anAuthorSampleCanBePastedAndRemoved() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.WorkCraft(workId)) }
        ui.waitForText("还没有样章")
        ui.click("自己贴一段", scroll = true)
        ui.waitForText("贴一段你写的")
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement("林".repeat(1_600))
        ui.click("加上")
        ui.waitForText("一段样章最多 1500 字")
        val sample = "林月把灯笼挂上船头，风一吹，火苗歪向沈默那边。"
        compose.onAllNodes(hasSetTextAction()).onLast().performTextReplacement(sample)
        ui.click("加上")
        ui.waitFor { WorkStore(writingDir).assist(workId).samples.map { it.text } == listOf(sample) }
        ui.waitForText("${sample.length} 字")
        ui.click("不用这段", scroll = true)
        ui.waitFor { WorkStore(writingDir).assist(workId).samples.isEmpty() }
        ui.waitForText("还没有样章")
        assertTrue(prompts.isEmpty())
    }

    @Test
    fun dialogsOpenOnTheWorkAndBiblePages() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        // 作品页：长按章节弹出菜单，选“改名”（菜单、对话框要挂在页面的浮层宿主上才看得见）。
        compose.runOnUiThread { vm.open(Screen.Work(workId)) }
        ui.waitForText("作品进度")
        // 概览里的“继续写”也写着章名；规划树懒加载，先滚到能长按的章行。
        val chapterRow = hasText("第1章") and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher("non-empty scroll viewport") {
            it.boundsInRoot.width > 0f && it.boundsInRoot.height > 0f
        }).performScrollToNode(chapterRow)
        compose.onNode(chapterRow).performTouchInput { longClick() }
        ui.waitForText("上移")
        ui.click("改名")
        ui.waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement("第一章 雪夜")
        ui.click("好")
        ui.waitFor { store.get(workId)!!.chapters[0].title == "第一章 雪夜" }

        // 设定包：新建一份人物档案（带人物卡模板），写进去，改优先级。
        compose.runOnUiThread { vm.open(Screen.WorkPack(workId)) }
        ui.waitForText("设定包还是空的")
        ui.click("新建文档")
        ui.waitForText("想要、害怕、怎么说话")
        ui.click("新建")
        ui.waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() && store.pack(workId).size == 1 }
        val doc = store.pack(workId).single()
        val wordsToday = store.stats().on(java.time.LocalDate.now())
        assertEquals(com.xycs.lingyuereader.data.PackKind.CHARACTER to "人物档案", doc.kind to doc.title)
        ui.waitFor { compose.onAllNodesWithText("想要：", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("文档内容").performTextReplacement("## 林月\n药铺掌柜的女儿，左手有疤")
        ui.pauseTyping()
        ui.waitFor { store.packText(workId, doc.id) == "## 林月\n药铺掌柜的女儿，左手有疤" }
        // 设定字数不算码字数。
        assertEquals(wordsToday, store.stats().on(java.time.LocalDate.now()))
        ui.clickDescription("更多")
        ui.click("属性（类型、优先级）")
        ui.waitForText("文档属性")
        // 优先级是 1–9 的滑块（读屏能直接设值）。
        compose.onNodeWithContentDescription("优先级").performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(1f) }
        ui.click("保存")
        ui.waitFor { store.pack(workId).single().priority == 1 }
        ui.clickDescription("返回")
        ui.waitForText("优先级 1 · 常用")
    }

    /** 设定包页“导入设定包”一行：直接问导入文件还是文件夹，选了就开系统选择器。 */
    @Test
    fun theImportRowAsksFilesOrFolderAndOpensThePicker() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        compose.runOnUiThread { vm.open(Screen.WorkPack(workId)) }
        ui.waitForText("设定包还是空的")
        // “导入设定包”在分类格下面：先滚过去。
        ui.waitForEnabled("导入设定包")
        ui.click("导入设定包", scroll = true)
        ui.waitForText("导入文件夹")
        ui.click("导入文件")
        val files = org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, files.action)
        ui.waitFor { compose.onAllNodesWithText("导入文件夹").fetchSemanticsNodes().isEmpty() }
        ui.waitForEnabled("导入设定包")
        ui.click("导入设定包", scroll = true)
        ui.waitForText("导入文件夹")
        ui.click("导入文件夹")
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE, org.robolectric.Shadows.shadowOf(compose.activity).nextStartedActivity.action)
    }

    @Test
    fun importReadsAZipThroughTheViewModelAndThePreviewImportsIt() {
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val store = WorkStore(writingDir)
        // 一个“设定包”压缩包：两份设定、一份正文。
        val zip = File(context.cacheDir, "设定包.zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z ->
            listOf(
                "设定包/人物设定档案.md" to "## 林月\n想要：一个家",
                "设定包/正文写作约定.md" to "少用成语。",
                "设定包/已定正文_第1-2章.md" to "## 第一章 雪夜\n他推开门。\n## 第二章 来客\n来人了。",
            ).forEach { (name, text) ->
                z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry()
            }
        }
        var items: List<com.xycs.lingyuereader.data.PackImportItem>? = null
        compose.runOnUiThread { vm.viewModelScope.launch { items = vm.writingFiles.readFiles(listOf(android.net.Uri.fromFile(zip))) } }
        ui.waitFor { items != null }
        assertEquals(
            listOf("人物设定档案" to false, "已定正文_第1-2章" to true, "正文写作约定" to false),
            items!!.map { it.title to it.asChapters }.sortedBy { it.first },
        )

        val appearance = vm.settings.appearance.value
        compose.runOnUiThread {
            compose.activity.setContent { LingYueTheme(appearance) { WorkPackScreen(vm, workId, initialPreview = items) } }
        }
        ui.waitForText("3 个文件")
        ui.waitForText("正文（拆成章节）")
        // 不导入写作约定：点那一行，选“不导入”。
        ui.click("正文写作约定")
        ui.waitForText("不导入")
        ui.click(hasText("不导入") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
        ui.click("好")
        ui.click("导入 2 个文件")
        ui.waitFor { store.pack(workId).map { it.title } == listOf("人物设定档案") }
        ui.waitFor { store.get(workId)!!.chapters.map { it.title } == listOf("第1章", "第一章 雪夜", "第二章 来客") }
        ui.waitForText("人物设定档案")
    }
}
