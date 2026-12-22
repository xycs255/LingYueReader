package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.ChapterCard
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
 * Issue #17 收尾：设定包的分类格（点了筛选、空的点了新建）和“AI 每次带多少”（点开明细、放不下标红），
 * 以及读屏念的文字。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingPackGridUiTest {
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
            context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear().commit()
            val store = WorkStore(writingDir)
            val w = store.create("长夜")
            workId = w.id
            chapterId = w.chapters[0].id
            store.renameChapter(w.id, chapterId, "第1章 渡口")
            store.saveText(w.id, chapterId, "林月推开门，风雪灌进来。老周蹲在船头抽烟。")
            store.saveCard(w.id, chapterId, ChapterCard(facts = "林月到渡口，得知封航", pov = "林月", hook = "对岸亮起一盏灯",
                beats = "林月到渡口\n老周说封航了", beatsDone = listOf(1), aiOutline = true, aiBeats = true))
            store.addPackDoc(w.id, PackKind.CHARACTER, "人物档案", "## 林月\n想要真相。\n## 老周\n守着渡口。")
            store.addPackDoc(w.id, PackKind.CHARACTER, "配角", "## 杜娘\n茶馆老板娘。", always = false)
            store.addPackDoc(w.id, PackKind.STYLE, "写作规范", "对白要短。")
            store.addPackDoc(w.id, PackKind.REFERENCE, "渡口地图说明", "渡口在城南。")
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()
    private val vm get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private fun waitFor(timeout: Long = 15_000, condition: () -> Boolean) = compose.waitUntil(timeout) {
        ShadowLooper.idleMainLooper()
        condition()
    }

    private fun shown(text: String, substring: Boolean = true) = compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    private fun described(text: String) = compose.onAllNodesWithContentDescription(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun openPack() {
        compose.runOnUiThread { vm.open(Screen.WorkPack(workId)) }
        waitFor { shown("文档分类") && described("写正文每次带") }
    }

    @Test
    fun aKindCardFiltersTheListAndAnEmptyOneCreatesADoc() {
        openPack()
        // 读屏：每张卡念名字、几份、多少字、常用还是按需；空的念“点了新建”。
        compose.onNodeWithContentDescription("人物档案，2 份，", substring = true).assertExists()
        assertTrue(described("人物档案，2 份，") && described("，常用 1"))
        // 只排有文档的三类和一格“新建”；空的十类收在“其余 10 类”里，展开才有。
        assertFalse(described("硬性设定，还没有文档"))
        compose.onNodeWithContentDescription("新建文档，先选一类").assertExists()
        compose.onNodeWithText("其余 10 类").performScrollTo().performClick()
        compose.onNodeWithContentDescription("硬性设定，还没有文档，点了新建").assertExists()
        // 一开始全部列着。
        assertTrue(shown("渡口地图说明", substring = false))

        // 点人物档案：只剩这一类，组名写着几份，组下有这一类的说明和“新建一份人物档案”。
        compose.onNodeWithContentDescription("人物档案，2 份，", substring = true).performClick()
        waitFor { shown("人物档案 · 2 份") }
        assertTrue(shown("配角", substring = false))
        assertFalse(shown("渡口地图说明", substring = false))
        assertFalse(shown("写作规范", substring = false))
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        compose.onNode(hasContentDescription("人物档案，2 份，", substring = true) and selected).assertExists()
        // 再点一次回到全部。
        compose.onNodeWithContentDescription("人物档案，2 份，", substring = true).performClick()
        waitFor { shown("渡口地图说明", substring = false) }

        // 点空的“硬性设定”：新建对话框，类型已经选好硬性设定。
        compose.onNodeWithContentDescription("硬性设定，还没有文档，点了新建").performScrollTo().performClick()
        waitFor { shown("新建文档") }
        compose.onNodeWithText("新建").performClick()
        waitFor { WorkStore(writingDir).pack(workId).any { it.kind == PackKind.CANON } }
        assertEquals("硬性设定", WorkStore(writingDir).pack(workId).single { it.kind == PackKind.CANON }.title)
    }

    @Test
    fun theBudgetBarOpensItsDetailsAndShowsWhatDoesNotFit() {
        // 一份大的常用设定、资料上限 3 万字：它只带得上一部分，挤得两份小的整份没带（和写作台同一套省法）。
        val store = WorkStore(writingDir)
        store.addPackDoc(workId, PackKind.CANON, "北岸地理", "林月记得北岸有一间茶棚。".repeat(4_000))
        store.updateAssist(workId) { it.copy(knowledgeLimit = 30_000) }
        openPack()
        waitFor { described("份设定放不下") }
        // 读屏把整根条念成一句：总数、按哪章算、各块、整个请求和资料上限。
        compose.onNodeWithContentDescription("写正文每次带", substring = true).assertExists()
        assertTrue(described("按「第1章 渡口」算"))
        assertTrue(described("整个请求约") && described("资料上限 3.0 万字"))
        // 列表里那份挂着删除色的“截短”，整份没带的挂“放不下”。
        compose.onNodeWithText("北岸地理").performScrollTo()
        assertTrue(shown("截短", substring = false))
        assertTrue(shown("放不下", substring = false))

        compose.onNodeWithContentDescription("写正文每次带", substring = true).performScrollTo().performClick()
        waitFor { shown("放不下、省掉了一部分的") }
        assertTrue(shown("省掉一部分 · 北岸地理"))
        assertTrue(shown("整份没带 · 写作规范"))
        assertTrue(shown("资料上限：3.0 万字"))
        assertTrue(shown("发出去的，约"))
        // “去调上限”进写作 AI 设置（资料上限在那一页；高级设置删了）。
        compose.onNodeWithText("去调上限").performClick()
        waitFor { shown("资料上限") && shown("学我的改法") }
    }
}
