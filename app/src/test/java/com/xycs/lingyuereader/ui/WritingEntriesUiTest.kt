package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * 写作侧入口精简以后的盘点：删掉的每一处入口，功能都还有一个自然的去处，点得到、进对地方。
 * 对照 docs/design.md 的“入口与叫法”：作品页“⋯”、更多功能、进度卡、规划树的总纲和伏笔记号、故事账本的“伏笔”标签、
 * 写作 AI 设置页和“写法”、编辑器的“⋯”和“查”。逐页打磨时挪过的：规划树标题右边的“排序”、进度卡标题区的作品信息、
 * “更多功能”里的故事至今和线索体检、账本顶上的两枚筛选、黑名单和学到的右上“+”。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingEntriesUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val writingDir get() = File(context.filesDir, "writing")
    private var workId = ""
    private var chapterId = ""

    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            File(files, "books").mkdirs()
            File(files, "books/index.json").writeText("[]")
            writingDir.deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            // AI 填的是假地址：这里只看入口，不发请求。
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
                .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
                .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜", "沈默")
            store.saveText(w.id, w.chapters[0].id, "林月推开门，风雪灌进来。", count = false)
            val (_, two) = store.addChapter(w.id, w.volumes[0].id, "第二章 渡口")!!
            store.saveText(w.id, two.id, "老周蹲在船头抽烟。", count = false)
            // 设定包里有一份伏笔表（还没导入账本的一条）；账本里另有一条第 1 章埋下、还没收的。
            store.addPackDoc(w.id, PackKind.FORESHADOW, "伏笔表", "| 伏笔 | 埋下 | 回收 | 状态 |\n| --- | --- | --- | --- |\n| 半块玉佩 | 第1章 | 第2章 | |\n")
            store.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(kind = LedgerKind.PROMISE, text = "老周藏起的半张船票", subject = "老周", from = 1, payoff = 6))), "合成样本")
            workId = w.id
            chapterId = w.chapters[0].id
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val vm get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]
    private fun waitFor(timeout: Long = 15_000, condition: () -> Boolean) = compose.waitUntil(timeout) {
        ShadowLooper.idleMainLooper()
        condition()
    }
    private fun has(t: String) = compose.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()
    private fun waitForText(t: String) = waitFor { compose.onAllNodesWithText(t, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun top() = vm.stack.value.last()
    /** 最上面那一页的列表（底下还叠着写作首页的列表）。 */
    private fun list(): androidx.compose.ui.test.SemanticsNodeInteraction {
        val id = compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes()
            .last { it.boundsInRoot.width > 0f && it.boundsInRoot.height > 100f }.id
        return compose.onNode(androidx.compose.ui.test.SemanticsMatcher("最上面那一页的列表") { it.id == id })
    }
    private fun back() = compose.runOnUiThread { vm.back() }

    private fun openWork() {
        compose.runOnUiThread { vm.open(Screen.Work(workId)) }
        waitForText("已收尾 0 / 共 2 章")
        // 等页面进场、量完再点：换页动画还在量的时候注入点击，Robolectric 偶尔报“在测量中又调了测量”。
        compose.waitForIdle()
    }

    /** 作品页“⋯”：分作品 / 导出 / 删除三节；审稿、补摘要、两项排版不在这里，各有别处（旧的“整理没整理的章节”删了）。 */
    @Test
    fun workPageMenuIsTrimmedAndEveryRemovedItemStillHasAHome() {
        openWork()
        compose.onNodeWithContentDescription("更多").performClick()
        waitForText("删除作品")
        listOf("新建一卷", "作品信息", "排版…", "导出…", "删除作品").forEach { assertTrue(it, has(it)) }
        listOf("当书预览", "补写章节摘要", "整理没整理的章节", "全书排版", "排版设置").forEach { assertFalse("$it 不该在作品页“⋯”里", has(it)) }
        assertEquals("审稿只在页面上，菜单里没有", 1, compose.onAllNodesWithText("审稿").fetchSemanticsNodes().size)
        // 导出…：点了再选格式（菜单不用滚就看得到最后的“删除作品”）。
        compose.onNodeWithText("导出…").performClick()
        waitForText("导出《长夜》")
        listOf("TXT", "EPUB", "Markdown").forEach { assertTrue(it, has(it)) }
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("更多").performClick()
        waitForText("排版…")
        // 排版…：进全书排版页，右上“设置”是排版设置（页标题和入口同名）。
        compose.onNodeWithText("排版…").performClick()
        waitFor { top() == Screen.WorkFormat(workId) }
        compose.onNodeWithText("设置").performClick()
        waitFor { top() == Screen.WorkFormatSettings(workId) }
        waitForText("排版设置")
        back()
        back()
        waitFor { top() == Screen.Work(workId) }

        // 当书预览换成了审稿：就在作品页上，不收在“更多功能”里。
        list().performScrollToNode(hasText("更多功能"))
        assertTrue(has("开始读") && has("开始听"))
        compose.onNodeWithText("更多功能").performClick()
        waitForText("检查规则")
        assertFalse(has("当书预览"))
        assertFalse("伏笔并进了故事账本", has("伏笔"))

        // 补摘要：在章纲标题下面（有正文、没摘要的章才有）；旧的“N 章待整理”去掉了。
        assertTrue(compose.onAllNodesWithText("章待整理", substring = true).fetchSemanticsNodes().isEmpty())
        list().performScrollToNode(hasText("补摘要"))
        assertTrue(has("2 章没摘要"))
    }

    /** 章纲的“总纲”打开总纲那份文档（没有就新建一份）；伏笔记号去账本的“伏笔”标签。 */
    @Test
    fun outlineRowOpensTheOutlineDocAndForeshadowMarkOpensThePromisesTab() {
        openWork()
        list().performScrollToNode(hasText("总纲 · 长夜"))
        compose.onNodeWithText("总纲 · 长夜").performClick()
        val store = WorkStore(writingDir)
        waitFor { store.pack(workId).any { it.kind == PackKind.OUTLINE } }
        val outline = store.pack(workId).single { it.kind == PackKind.OUTLINE }
        waitFor { top() == Screen.PackDoc(workId, outline.id) }
        back()
        waitFor { top() == Screen.Work(workId) }
        // 再点一次：打开的还是那一份，不再新建。
        list().performScrollToNode(hasText("总纲 · 长夜"))
        compose.onNodeWithText("总纲 · 长夜").performClick()
        waitFor { top() == Screen.PackDoc(workId, outline.id) }
        assertEquals(1, store.pack(workId).count { it.kind == PackKind.OUTLINE })
        back()

        waitFor { top() == Screen.Work(workId) }
        list().performScrollToNode(androidx.compose.ui.test.hasContentDescription("去故事账本看", substring = true))
        compose.onAllNodesWithContentDescription("去故事账本看", substring = true)[0].performClick()
        waitFor { (top() as? Screen.WorkLedger)?.promises == true }
        waitForText("老周藏起的半张船票")
    }

    /** 原来的“伏笔”页：作品页“故事账本”卡片 → “伏笔”标签，该回收的、还没回收的、伏笔表里还没导入的、来源文档都在。 */
    @Test
    fun foreshadowsLiveInTheLedgerPromisesTab() {
        openWork()
        compose.onNodeWithText("故事账本").performClick()
        waitFor { top() is Screen.WorkLedger }
        waitForText("人物")
        compose.onNodeWithText("伏笔").performClick()
        // 写到了第 2 章：伏笔表里计划第 2 章收的那条该回收了；账本里那条还没到。
        waitForText("该回收了")
        waitForText("半块玉佩")
        waitForText("还没回收 · 拖动计划收章")
        waitForText("老周藏起的半张船票")
        list().performScrollToNode(hasText("编辑伏笔表"))
        compose.onNodeWithText("编辑伏笔表").performClick()
        waitFor { top() is Screen.PackDoc }
    }

    /**
     * 写作 AI：一页（没有高级设置了），AI 记录、AI 用量在最底下，口味、样章、黑名单、学到的在“写法”里；
     * 设定包不在设置里，从作品页进。写作范本删了（写作模式 v2 第 7 步）。
     */
    @Test
    fun aiLogIsOnTheFirstScreenAndContentEntriesLeftTheSettings() {
        openWork()
        compose.onNodeWithText("写作 AI").performSemanticsAction(SemanticsActions.OnClick)
        waitFor { top() == Screen.WorkAi(workId) }
        compose.waitForIdle()
        compose.onNodeWithText("AI 记录").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitFor { top() == Screen.WorkAiLog(workId) }
        back()
        waitFor { top() == Screen.WorkAi(workId) }
        compose.waitForIdle()
        assertTrue(has("资料上限"))
        assertTrue(has("学我的改法"))
        compose.onNodeWithText("AI 用量").performScrollTo()
        assertFalse(has("高级设置"))
        assertFalse(has("设定包"))
        assertFalse(has("写作范本"))
        compose.onNodeWithText("写法").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitFor { top() == Screen.WorkCraft(workId) }
        back()
        waitFor { top() == Screen.WorkAi(workId) }
        back()
        waitFor { top() == Screen.Work(workId) }
        compose.waitForIdle()
        compose.onNodeWithText("设定包").performSemanticsAction(SemanticsActions.OnClick)
        waitFor { top() == Screen.WorkPack(workId) }
    }

    /** 编辑器“⋯”：没有三道审稿、写作范本、整理进设定包，有设定包、写作 AI 设置（这部书的）。 */
    @Test
    fun editorOverflow() {
        compose.runOnUiThread { vm.open(Screen.Editor(workId, chapterId)) }
        waitFor { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("更多").performClick()
        waitForText("写作 AI 设置")
        listOf("设定包", "写作 AI 设置").forEach { assertTrue(it, has(it)) }
        assertFalse(has("整理进设定包"))
        assertFalse(has("三道审稿"))
        assertFalse(has("写作范本…"))
        compose.onNodeWithText("写作 AI 设置").performClick()
        waitFor { top() == Screen.WorkAi(workId) }
        back()
        waitFor { top() is Screen.Editor }
    }

    /** 逐页打磨挪过的入口：每一处都还点得到、进对地方。 */
    @Test
    fun movedEntriesAreStillReachable() {
        openWork()
        // 调整章节顺序：章纲标题右边的小“排序”钮（总纲上面那一整行没了）。
        list().performScrollToNode(androidx.compose.ui.test.hasContentDescription("调整章节顺序"))
        compose.onNodeWithContentDescription("调整章节顺序").performClick()
        waitFor { compose.onAllNodesWithContentDescription("完成调整").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("完成调整").performClick()
        waitFor { compose.onAllNodesWithContentDescription("调整章节顺序").fetchSemanticsNodes().isNotEmpty() }

        // 作品信息：点进度卡的标题区（“⋯”里也还有）。
        list().performScrollToNode(hasText("已收尾 0 / 共 2 章"))
        compose.onNodeWithText("已收尾 0 / 共 2 章").performClick()
        waitFor { compose.onAllNodesWithText("作品信息").fetchSemanticsNodes().isNotEmpty() && has("保存") }
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()

        // 故事至今、线索与节奏体检：“更多功能”里（以前接在规划树最下面）。
        list().performScrollToNode(hasText("更多功能"))
        compose.onNodeWithText("更多功能").performClick()
        waitForText("故事至今")
        compose.onNodeWithText("故事至今").performClick()
        waitForText("不超过")
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()
        list().performScrollToNode(hasText("线索与节奏体检"))
        compose.onNodeWithText("线索与节奏体检").performClick()
        waitForText("知道了")
        compose.onNodeWithText("知道了").performClick()
        compose.waitForIdle()

        // 账本：分段标签在上，“看到第几章”“只看谁”是下面一行的两枚胶囊。
        compose.runOnUiThread { vm.open(Screen.WorkLedger(workId)) }
        waitFor { compose.onAllNodesWithContentDescription("看到第几章", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("看到第几章", substring = true).performClick()
        waitForText("列出所有条目")
        compose.onNodeWithText("列出所有条目").performClick()
        waitFor { top() is Screen.WorkLedger }

        // 黑名单、学到的：右上“+”。
        compose.runOnUiThread { vm.open(Screen.WorkBanned(workId)) }
        waitFor { compose.onAllNodesWithContentDescription("加进黑名单").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { vm.open(Screen.WorkLearned(workId)) }
        waitFor { compose.onAllNodesWithContentDescription("加一条写法").fetchSemanticsNodes().isNotEmpty() }
    }
}
