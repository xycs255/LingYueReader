package com.xycs.lingyuereader.ui

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.OutlineRow
import com.xycs.lingyuereader.OutlineStatus
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.Digests
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.VolumeDigest
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 作品页的章纲（第 7 步之四换下了规划树）：点章去写、长按弹菜单，卷能折叠、调整模式逐章上下移；
 * 目录管理搬到这里——章菜单的改名、交接卡、移到别卷、撤回这一章的收尾、删除，卷菜单的改名、卷摘要、删除本卷。人名虚构。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WritingOutlineListUiTest {
    @get:Rule val compose = createComposeRule()
    private val ui = ComposeUi(compose)

    private val first = WorkChapter("c1", "第一章 雪夜", words = 1200, status = ChapterStatus.FINAL)
    private val second = WorkChapter("c2", "第二章 天亮", words = 0, status = ChapterStatus.OUTLINE)
    private val third = WorkChapter("c3", "第三章 渡口", words = 800, status = ChapterStatus.DRAFT)
    private val volume = Volume("v1", "第一卷", listOf(first, second))
    private val work = Work("w1", "渡灯", volumes = listOf(volume))
    private val twoVolumes = Work("w1", "渡灯", volumes = listOf(volume, Volume("v2", "第二卷", listOf(third))))

    private fun rows(work: Work) = work.chapters.mapIndexed { i, ch ->
        ch.id to OutlineRow(
            ch.id, ch.title, work.volumeOf(ch.id)!!.title, i + 1,
            points = if (ch.id == "c1") listOf(ChapterPoint("p1", "林月在雪夜里推开渡口的门")) else emptyList(),
            saved = ch.id == "c1",
            status = when (ch.id) { "c1" -> OutlineStatus.WRAPPED; "c3" -> OutlineStatus.WRITING; else -> OutlineStatus.UNWRITTEN },
        )
    }.toMap()

    private fun show(
        work: Work,
        actions: OutlineActions,
        reorder: () -> Boolean = { false },
        collapsed: () -> Set<String> = { emptySet() },
        volumeMenu: () -> String? = { null },
        chapterMenu: () -> String? = { null },
        digests: Digests? = null,
    ) {
        compose.setContent {
            LingYueTheme {
                ProvideGroupedColors {
                    // 长按菜单、卷菜单是弹层，画在页面脚手架的弹层宿主里。
                    PaperScaffold {
                        LazyColumn {
                            writingOutlineItems(
                                work = work,
                                rows = rows(work),
                                collapsedVolumeIds = collapsed(),
                                reorderMode = reorder(),
                                volumeMenuId = volumeMenu(),
                                chapterMenuId = chapterMenu(),
                                expandedId = null,
                                actions = actions,
                                digests = digests,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun chapterOpensTheEditorAndLongPressStaysReachable() {
        var openedChapter: String? = null
        var openedOutline = false
        var longPressed: String? = null
        show(work, actions(
            onOutline = { openedOutline = true },
            onChapter = { openedChapter = it.id },
            onChapterMenu = { longPressed = it.id },
        ))

        ui.click("总纲 · 渡灯")
        assertTrue(openedOutline)
        // 读屏：一章一句说明，念章号、章名、状态、字数；长按有“菜单”。
        val chapter = compose.onNode(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf("第1章「第一章 雪夜」，已收尾，1200 字，去写"))
            and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
        chapter.performClick()
        assertEquals(first.id, openedChapter)
        chapter.performTouchInput { longClick() }
        assertEquals(first.id, longPressed)
        // 状态点三种：未写、在写、已收尾；第一条要点就在章名下面。
        compose.onNodeWithText("已收尾 · 1200 字").assertExists()
        compose.onNodeWithText("未写 · 空").assertExists()
        compose.onNodeWithText("林月在雪夜里推开渡口的门", substring = true).assertExists()
        // 卷行：章数、已收尾几章、字数。
        compose.onNodeWithText("2 章 · 已收尾 1 · 1200 字").assertExists()
        compose.onNodeWithContentDescription("第一卷已收尾 1 / 2 章").assertExists()
        // 旧规划树的“未整理”、细纲卡图标都没有了。
        compose.onNodeWithText("未整理", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("打开${first.title}细纲卡").assertDoesNotExist()
        compose.onNodeWithText("新的一章").assertExists()
    }

    @Test
    fun volumesFoldWithoutRemovingDataAndReorderButtonsIdentifyChapters() {
        var collapsed by mutableStateOf(emptySet<String>())
        var reorder by mutableStateOf(false)
        var move: Pair<String, Int>? = null
        show(work, actions(
            onToggleVolume = { id -> collapsed = if (id in collapsed) collapsed - id else collapsed + id },
            onToggleReorder = { reorder = !reorder },
            onMove = { chapter, direction -> move = chapter.id to direction },
        ), reorder = { reorder }, collapsed = { collapsed })
        ui.click("第一卷")
        compose.onNodeWithText(first.title).assertDoesNotExist()
        ui.click("第一卷")
        compose.onNodeWithText(first.title).assertExists()

        reorder = true
        val down = compose.onNodeWithContentDescription("下移${first.title}")
        val bounds = down.getUnclippedBoundsInRoot()
        assertTrue(bounds.right - bounds.left >= 48.dp && bounds.bottom - bounds.top >= 48.dp)
        // 紧凑箭头在章这一行的右侧，和章名同一行，不在章下面另起一排。
        val row = compose.onNode(hasText(first.title) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).getUnclippedBoundsInRoot()
        assertTrue("箭头和章名在同一行", bounds.top >= row.top && bounds.bottom <= row.bottom)
        down.performClick()
        assertEquals(first.id to 1, move)
        // 到头的方向不能点：第一章不能再上移，最后一章不能再下移。
        compose.onNodeWithContentDescription("上移${first.title}").assertIsNotEnabled()
        compose.onNodeWithContentDescription("下移${second.title}").assertIsNotEnabled()
        ui.clickDescription("上移${second.title}")
        assertEquals(second.id to -1, move)
        // 调整模式下要点收着，不在列表里占地方。
        compose.onNodeWithText("林月在雪夜里推开渡口的门", substring = true).assertDoesNotExist()
        reorder = false
        compose.onNodeWithContentDescription("下移${first.title}").assertDoesNotExist()
    }

    /** 章菜单：改名、交接卡、移到别卷（两卷以上）、上移、下移、撤回这一章的收尾（有收尾记录的）、删除；每项先关菜单再做事。 */
    @Test
    fun theChapterMenuCarriesTheDirectoryOperations() {
        var menu by mutableStateOf<String?>(first.id)
        val called = mutableListOf<String>()
        show(twoVolumes, actions(onChapterMenu = { menu = it.id }).copy(
            onDismissChapterMenu = { menu = null },
            onRenameChapter = { called += "改名:${it.id}" },
            onHandoff = { called += "交接卡:${it.id}" },
            onMoveToVolume = { called += "移到别卷:${it.id}" },
            onRevertSync = { called += "撤回:${it.id}" },
            onDeleteChapter = { called += "删除:${it.id}" },
            revertable = setOf(first.id),
        ), chapterMenu = { menu })
        listOf("改名", "交接卡", "移到别卷", "上移", "下移", "撤回这一章的收尾", "删除").forEach { compose.onNodeWithText(it).assertExists() }
        ui.click("移到别卷")
        compose.waitForIdle()
        compose.onNodeWithText("撤回这一章的收尾").assertDoesNotExist()
        // 没有收尾记录的章没有“撤回”。
        menu = third.id
        compose.onNodeWithText("交接卡").assertExists()
        compose.onNodeWithText("撤回这一章的收尾").assertDoesNotExist()
        ui.click("交接卡")
        compose.waitForIdle()
        menu = first.id
        ui.click("撤回这一章的收尾")
        compose.waitForIdle()
        menu = second.id
        ui.click("删除")
        assertEquals(listOf("移到别卷:c1", "交接卡:c3", "撤回:c1", "删除:c2"), called)
        assertEquals(null, menu)
    }

    @Test
    fun aSingleVolumeHasNoMoveToAnotherVolume() {
        show(work, actions(), chapterMenu = { first.id })
        compose.onNodeWithText("交接卡").assertExists()
        compose.onNodeWithText("移到别卷").assertDoesNotExist()
    }

    /** 卷菜单：改名、卷摘要、删除本卷（只剩一卷时不能删）；卷行上写着“有卷摘要”。 */
    @Test
    fun theVolumeMenuRenamesSummarizesAndDeletes() {
        var menu by mutableStateOf<String?>(null)
        val called = mutableListOf<String>()
        show(twoVolumes, actions().copy(
            onOpenVolumeMenu = { menu = it.id },
            onDismissVolumeMenu = { menu = null },
            onRenameVolume = { called += "改名:${it.id}" },
            onVolumeDigest = { called += "卷摘要:${it.id}" },
            onDeleteVolume = { called += "删除:${it.id}" },
        ), volumeMenu = { menu }, digests = Digests(volumes = mapOf("v1" to VolumeDigest("第一卷里林月查出了铜灯的记号。"))))
        compose.onNodeWithText("2 章 · 已收尾 1 · 1200 字 · 有卷摘要").assertExists()
        ui.clickDescription("第一卷卷操作")
        ui.click("卷摘要")
        ui.clickDescription("第二卷卷操作")
        ui.click("删除本卷")
        ui.clickDescription("第二卷卷操作")
        ui.click("改名")
        assertEquals(listOf("卷摘要:v1", "删除:v2", "改名:v2"), called)
    }

    private fun actions(
        onOutline: () -> Unit = {},
        onChapter: (WorkChapter) -> Unit = {},
        onChapterMenu: (WorkChapter) -> Unit = {},
        onToggleVolume: (String) -> Unit = {},
        onToggleReorder: () -> Unit = {},
        onMove: (WorkChapter, Int) -> Unit = { _, _ -> },
    ) = OutlineActions(
        onOpenOutline = onOutline,
        onToggleVolume = onToggleVolume,
        onOpenVolumeMenu = {},
        onDismissVolumeMenu = {},
        onRenameVolume = {},
        onDeleteVolume = {},
        onOpenChapter = onChapter,
        onOpenChapterMenu = onChapterMenu,
        onDismissChapterMenu = {},
        onRenameChapter = {},
        onMoveChapter = onMove,
        onDeleteChapter = {},
        onAddChapter = {},
        onToggleReorder = onToggleReorder,
    )
}
