package com.xycs.lingyuereader.ui

import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.Timeouts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import android.content.Context

/**
 * 在真实 Activity 里走一遍书架 → 阅读页 → 弹窗。miuix 的弹窗依赖 Activity 提供的返回手势分发器，
 * 依赖版本不对时一打开就闪退，单看截图发现不了。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class OverlayUiTest {

    /** 在 Activity 启动前放好一本书。 */
    private val seedLibrary = object : ExternalResource() {
        override fun before() {
            val files = ApplicationProvider.getApplicationContext<Context>().filesDir
            val dir = File(files, "books/b1").apply { mkdirs() }
            File(dir, "s0.txt").writeText("第一章 开端\n　　正文一。\n第二章 路上\n　　正文二。\n")
            val entry = JSONObject()
                .put("id", "b1").put("title", "测试书").put("author", "").put("format", "TXT")
                .put("addedAt", 1L).put("openedAt", 0L).put("chapterCount", 2).put("charCount", 8)
                .put("sources", JSONArray().put(JSONObject().put("name", "测试书.txt").put("uri", "").put("file", "s0.txt")))
            File(files, "books/index.json").writeText(JSONArray().put(entry).toString())
        }
    }

    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seedLibrary).around(compose)

    private fun waitForText(text: String) {
        compose.waitUntil(5_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openReaderMenu() {
        waitForText("测试书")
        compose.onAllNodesWithText("测试书")[0].performClick()
        waitForText("正文")
        compose.onRoot().performTouchInput { click(center) }
        compose.waitForIdle()
    }

    @Test
    fun settingsSheetOpens() {
        openReaderMenu()
        compose.onNodeWithText("更多").performClick()
        waitForText("更多设置")
        compose.onNodeWithText("排版").performScrollTo().performClick()
        compose.onNodeWithText("恢复默认排版").assertExists()
    }

    @Test
    fun catalogSidebarSortsAndJumps() {
        openReaderMenu()
        compose.onNodeWithText("目录").performClick()
        waitForText("目录 2")
        val width = compose.activity.resources.displayMetrics.widthPixels
        val tabRight = compose.onNodeWithText("目录 2").fetchSemanticsNode().boundsInRoot.right
        assertTrue("目录应在侧栏内，right=$tabRight width=$width", tabRight < width - 24f)
        compose.onNodeWithContentDescription("目录排序：正序").performClick()
        waitForText("倒序")
        val firstTop = compose.onNode(hasText("第一章 开端") and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
        val secondTop = compose.onNode(hasText("第二章 路上") and hasClickAction()).fetchSemanticsNode().boundsInRoot.top
        assertTrue("倒序时第二章应在第一章前", secondTop < firstTop)
        compose.onNode(hasText("第二章 路上") and hasClickAction()).performClick()
        waitForText("正文二。")
        // 跳过去后页底出现“回到刚才”，点一下回到第一章。
        waitForText("回到刚才 · 第一章 开端")
        compose.onNodeWithText("回到刚才", substring = true).performClick()
        waitForText("正文一。")
        compose.waitUntil(5_000) { compose.onAllNodesWithText("回到刚才", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    /** 面板开着切到后台再回来：返回键仍先关面板，再按才离开这本书。 */
    @Test
    fun backStillClosesThePanelFirstAfterComingBackFromTheBackground() {
        openReaderMenu()
        ComposeUi(compose).click("目录")
        waitForText("目录 2")
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("目录 2").fetchSemanticsNodes().isEmpty() }
        waitForText("正文一。")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("正文一。", substring = true).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun progressAndReturnChipKeepFullSizeIndependentTouchTargets() {
        openReaderMenu()
        val minTouchPx = compose.activity.resources.displayMetrics.density * 48f - 1f
        val progress = compose.onNodeWithContentDescription("全书进度")
        assertTrue("进度条可拖区域至少 48 dp", progress.fetchSemanticsNode().boundsInRoot.height >= minTouchPx)
        assertTrue(progress.fetchSemanticsNode().config.contains(SemanticsActions.SetProgress))

        // 在细轨上方的命中区点击，仍应跳到第二章并显示可返回的浮层。
        val progressWidth = progress.fetchSemanticsNode().boundsInRoot.width
        progress.performTouchInput { click(Offset(progressWidth * 0.75f, 1f)) }
        waitForText("正文二。")
        waitForText("回到刚才 · 第一章 开端")

        val returnBounds = compose.onNodeWithText("回到刚才", substring = true).fetchSemanticsNode().boundsInRoot
        val dismissBounds = compose.onNodeWithContentDescription("不用回去").fetchSemanticsNode().boundsInRoot
        assertTrue("返回操作区域至少 48 dp", returnBounds.height >= minTouchPx)
        assertTrue("关闭操作区域至少 48 dp", dismissBounds.height >= minTouchPx)
        assertTrue("两个操作区域不能重叠", returnBounds.right <= dismissBounds.left)

        compose.onNodeWithContentDescription("不用回去").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("回到刚才", substring = true).fetchSemanticsNodes().isEmpty() }
        waitForText("正文二。")
    }

    @Test
    fun searchScreenOpens() {
        openReaderMenu()
        compose.onNodeWithContentDescription("书内搜索").performClick()
        waitForText("人名、地名、原话")
        // 从阅读页进来先搜本书，输入框下面能切到书架，带着同一个词直接搜。
        compose.onNode(hasSetTextAction()).performTextInput("正文二")
        compose.onNode(hasSetTextAction()).performImeAction()
        waitForText("共 1 处")
        ComposeUi(compose, Timeouts.SHORT).click("书架")
        waitForText("在 1 本书里找到 1 处")
        // 命中按书归在一起，书名是标题，右边是几处。
        compose.onNode(hasText("测试书") and hasText("1 处")).assertExists()
    }

    @Test
    fun shelfMenuAndDialogsOpen() {
        waitForText("测试书")
        compose.onAllNodesWithText("测试书")[0].performTouchInput { longClick() }
        // 书的菜单只有“详情 / 分组… / 移除”：重命名、从原文件刷新在详情页里。
        waitForText("分组…")
        assertTrue(compose.onAllNodesWithText("重命名").fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodesWithText("从原文件刷新").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("分组…").performClick()
        waitForText("《测试书》的分组")
        waitForText("确定")
        compose.onNodeWithText("取消").performClick()
        compose.waitForIdle()

        compose.onAllNodesWithText("测试书")[0].performTouchInput { longClick() }
        waitForText("移除")
        compose.onNodeWithText("移除").performClick()
        waitForText("移除《测试书》")
    }
}
