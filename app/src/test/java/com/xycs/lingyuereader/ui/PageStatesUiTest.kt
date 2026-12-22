package com.xycs.lingyuereader.ui

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.HomeTab
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.ComposeUi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.io.File

/** 返回栈里每一页各留各的状态：上面压了页再返回、进程被系统杀掉再回来，滚到哪、填到一半的字都在；离开了就清掉。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class PageStatesUiTest {
    @get:Rule
    val compose = createEmptyComposeRule()
    private val ui = ComposeUi(compose)
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var controller: ActivityController<MainActivity>
    private val vm get() = ViewModelProvider(controller.get())[AppViewModel::class.java]
    private lateinit var workId: String
    private lateinit var docId: String

    @Before
    fun setUp() {
        File(context.filesDir, "books").deleteRecursively()
        File(context.filesDir, "writing").deleteRecursively()
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear().commit()
        val store = WorkStore(File(context.filesDir, "writing"))
        workId = store.create("渡灯").id
        docId = store.addPackDoc(workId, PackKind.CHARACTER, "林月", "撑船的人。").id
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        ui.waitFor { vm.writing.loaded.value && vm.shelf.loaded.value }
    }

    @After
    fun tearDown() {
        controller.pause().stop().destroy()
    }

    /** 系统杀掉进程、作者再从最近任务里回来：Activity、ViewModel 都是新的，只剩存下的那份状态。 */
    private fun killAndReturn() {
        compose.waitForIdle()
        val old = vm
        val state = Bundle()
        controller.pause().stop().saveInstanceState(state).destroy()
        controller = Robolectric.buildActivity(MainActivity::class.java).setup(state)
        assertTrue("是新的 ViewModel", old !== vm)
        ui.waitFor { vm.writing.loaded.value && vm.shelf.loaded.value }
    }

    private fun open(screen: Screen) = compose.runOnUiThread { vm.open(screen) }
    private fun back() = compose.runOnUiThread { controller.get().onBackPressedDispatcher.onBackPressed() }

    /** 屏上那个列表滚了多少（换页动画放完后只剩一个）。 */
    private fun scrolled(): Float {
        ui.waitFor(what = "只剩一页的列表") { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().size == 1 }
        return compose.onNode(hasScrollToIndexAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
    }

    @Test
    fun scrollPositionIsStillThereAfterGoingDeeperAndAfterTheProcessWasKilled() {
        open(Screen.Theme)
        ui.waitForText("主题")
        ui.waitFor(what = "列表能滚") { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().size == 1 }
        compose.onNode(hasScrollToIndexAction()).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 300f) }
        val at = scrolled()
        assertTrue("滚下去了", at > 0f)
        open(Screen.Dictionaries)
        ui.waitForGone(hasText("主题"))
        back()
        ui.waitForGone(hasText("词典"))
        assertEquals("返回时还在原处", at, scrolled())

        open(Screen.Dictionaries)
        ui.waitForGone(hasText("主题"))
        killAndReturn()
        assertEquals(listOf(Screen.Shelf, Screen.Theme, Screen.Dictionaries), vm.stack.value)
        back()
        ui.waitForGone(hasText("词典"))
        assertEquals("进程重来过，下面那一页也还在原处", at, scrolled())

        // 离开了再进来是新的一页，从头看起。
        back()
        compose.waitForIdle()
        open(Screen.Theme)
        ui.waitForText("主题")
        assertEquals(0f, scrolled())
    }

    @Test
    fun aHalfFilledFormSurvivesTheProcessBeingKilled() {
        open(Screen.Catalogs)
        open(Screen.CatalogEdit(null))
        ui.waitFor(hasSetTextAction())
        compose.onAllNodes(hasSetTextAction())[0].performTextInput("老周的书库")
        killAndReturn()
        ui.waitForText("老周的书库")
        assertEquals(listOf(Screen.Shelf, Screen.Catalogs, Screen.CatalogEdit(null)), vm.stack.value)
    }

    @Test
    fun aDocumentOpenedForDraftingIsOnlyDraftedOnce() {
        // 没设置 AI 服务：起草会马上失败，页面上写着没写入；再来一次的话会又看到。
        open(Screen.PackDoc(workId, docId, draft = "写写林月的来历"))
        ui.waitFor(hasText("没写入", substring = true))
        back()
        ui.waitForGone(hasText("没写入", substring = true))
        open(Screen.WorkAi(workId))
        ui.waitForGone(hasText("林月"))
        back()
        ui.waitForText("林月")
        compose.waitForIdle()
        assertTrue("从上面那页返回，不再起草一次", !ui.exists(hasText("没写入", substring = true)) && !ui.exists(hasText("生成中", substring = true)))
        killAndReturn()
        ui.waitForText("林月")
        compose.waitForIdle()
        assertTrue("进程重来过，也不再起草", !ui.exists(hasText("没写入", substring = true)) && !ui.exists(hasText("生成中", substring = true)))
        assertEquals(Screen.PackDoc(workId, docId), vm.stack.value.last())
    }

    /** 换页动画还没放完就按返回：接返回的是新的那一页，不是正在退下去的那一页。 */
    @Test
    fun backDuringTheTransitionBelongsToTheNewPage() {
        compose.runOnUiThread { vm.selectTab(HomeTab.Write) }
        ui.waitForText("渡灯")
        compose.mainClock.autoAdvance = false
        open(Screen.WorkAi(workId))
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        back()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(listOf<Screen>(Screen.Shelf), vm.stack.value)
        assertEquals("回到原来那一栏", HomeTab.Write, vm.homeTab.value)
    }

    /** 刚打的字还没到自动保存就返回：一返回就存，不等换页动画放完（这时又打开这一份，读到的是新的）。 */
    @Test
    fun textTypedJustBeforeLeavingIsSavedAsThePageLeaves() {
        open(Screen.PackDoc(workId, docId))
        ui.waitFor(hasSetTextAction() and hasText("撑船的人。", substring = true))
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNode(hasSetTextAction() and hasText("撑船的人。", substring = true)).performTextInput("沈默的师姐，")
        back()
        repeat(4) { compose.mainClock.advanceTimeByFrame() }
        val file = WorkStore(File(context.filesDir, "writing"))
        val deadline = System.nanoTime() + 5_000_000_000L
        while ("师姐" !in file.packText(workId, docId) && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(file.packText(workId, docId), "师姐" in file.packText(workId, docId))
        compose.mainClock.autoAdvance = true
    }
}
