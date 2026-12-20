package com.xycs.lingyuereader.ui

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.HomeTab
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.testing.AppIdling
import com.xycs.lingyuereader.testing.ComposeUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * 提示条只有一个队列、挂在应用根部：哪一页上发的都显示在当时那一页，显示过的不会翻到别的页又冒出来，
 * 离开那一页就收起，切页动画里也只出现一遍。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class AppMessagesUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val seed = object : ExternalResource() {
        override fun before() {
            File(context.filesDir, "books").deleteRecursively()
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val vm get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]
    private val ui = ComposeUi(compose)

    /** waitForIdle 也等书架、设置的读写做完：“换一页不再出现”是在那一页真的读完之后看的。 */
    @Before
    fun waitForDisk() = AppIdling.register(compose)

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().size

    private fun openStats() {
        ui.waitForText("书架还是空的")
        compose.runOnUiThread { vm.selectTab(HomeTab.Stats) }
        ui.waitForText("设一个每天的阅读目标")
    }

    @Test
    fun aMessageOnAPageThatNeverShowedMessagesIsShownThere() {
        openStats()
        compose.runOnUiThread { vm.showMessage("林月的阅读记录已导出") }
        ui.waitForText("林月的阅读记录已导出")
        assertEquals(1, shown("林月的阅读记录已导出"))
    }

    @Test
    fun aMessageThatWentAwayDoesNotComeBackOnAnotherPage() {
        openStats()
        compose.runOnUiThread { vm.showMessage("沈默的书签已保存") }
        ui.waitForText("沈默的书签已保存")
        ui.waitForGone("沈默的书签已保存")

        compose.runOnUiThread { vm.selectTab(HomeTab.Shelf) }
        ui.waitForText("书架还是空的")
        compose.waitForIdle()
        assertEquals("提示过了，换一页不再出现", 0, shown("沈默的书签已保存"))
        compose.runOnUiThread { vm.open(Screen.Theme) }
        ui.waitForGone("书架还是空的")
        compose.waitForIdle()
        assertEquals(0, shown("沈默的书签已保存"))
    }

    @Test
    fun aMessageShownOnAPageIsPutAwayWhenLeavingIt() {
        openStats()
        compose.runOnUiThread { vm.showMessage("杜娘的笔记已同步") }
        ui.waitForText("杜娘的笔记已同步")
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { vm.selectTab(HomeTab.Shelf) }
        // 提示本身要显示好几秒；只走十帧，它还没到时间。
        repeat(10) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals("离开统计页，它的提示跟着收起", 0, shown("杜娘的笔记已同步"))
        compose.mainClock.autoAdvance = true
        ui.waitForText("书架还是空的")
        compose.waitForIdle()
        assertEquals(0, shown("杜娘的笔记已同步"))
    }

    @Test
    fun aMessageSentWhileChangingPagesAppearsOnceOnTheNewPage() {
        openStats()
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            vm.showMessage("老周的书已加入书架")
            vm.open(Screen.Theme)
        }
        // 一帧一帧走完换页动画：离场、进场两页都在的时候也只画一条。
        var seen = false
        repeat(60) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            val n = shown("老周的书已加入书架")
            assertTrue("同一句画了 $n 遍", n <= 1)
            seen = seen || n == 1
        }
        compose.mainClock.autoAdvance = true
        assertTrue("换页时发的提示要显示出来", seen)
        ui.waitForGone("设一个每天的阅读目标")
    }
}
