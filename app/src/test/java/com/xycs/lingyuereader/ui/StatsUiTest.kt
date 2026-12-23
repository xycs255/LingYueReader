package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.testing.ComposeUi
import com.xycs.lingyuereader.testing.Timeouts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
// 手机大小的屏幕：默认的 320×470dp 太矮，统计页下方的书单会落在悬浮导航栏下面、不在屏幕内。
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class StatsUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            val dir = File(files, "books/b1").apply { mkdirs() }
            // 第一章 2000 字左右。
            File(dir, "s0.txt").writeText("第一章 开端\n" + (1..50).joinToString("\n") { "　　他走进院子，看见老槐树下坐着一个人，正低头剥豆子。" } + "\n")
            val entry = JSONObject()
                .put("id", "b1").put("title", "测试书").put("author", "").put("format", "TXT")
                .put("addedAt", 1L).put("openedAt", 0L).put("chapterCount", 1).put("charCount", 1300).put("readMillis", 45 * 60_000L)
                .put("sources", JSONArray().put(JSONObject().put("name", "测试书.txt").put("uri", "").put("file", "s0.txt")))
            File(files, "books/index.json").writeText(JSONArray().put(entry).toString())
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
            val today = LocalDate.now()
            // 两天共 40 分钟、读 8000 字：每分钟 200 字。
            val days = JSONObject()
                .put(today.toString(), JSONObject().put("ms", 25 * 60_000L).put("chars", 5_000).put("books", JSONObject().put("b1", 25 * 60_000L)))
                .put(today.minusDays(1).toString(), JSONObject().put("ms", 15 * 60_000L).put("chars", 3_000))
            File(files, "stats.json").writeText(JSONObject().put("days", days).toString())
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private fun waitForText(text: String) {
        compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun statsScreenShowsTotalsStreakAndSpeed() {
        waitForText("测试书")
        compose.onNodeWithText("统计").performClick()
        waitForText("25 分")
        waitForText("已连续读 2 天")
        waitForText("每分钟 200 字")
        waitForText("45 分钟")
        compose.onNodeWithContentDescription("近 20 周有 2 天在读书").assertExists()
        // 柱状图最右边是今天，前一天 15 分钟，再往前都没读。
        compose.onNode(hasContentDescription("15，今天 25", substring = true)).assertExists()
    }

    @Test
    fun dailyGoalShowsHowMuchIsLeftToday() {
        waitForText("测试书")
        compose.onNodeWithText("统计").performClick()
        waitForText("设一个每天的阅读目标")
        // 苹果式菜单选择：点“每天读”弹出选项。
        compose.onNodeWithText("每天读").performClick()
        compose.onNodeWithText("30 分钟").performClick()
        // 今天读了 25 分钟。
        waitForText("/ 30 分钟")
        waitForText("还差 5 分钟")
        waitForText("晚上 9 点提醒")
        assertEquals(30, context.getSharedPreferences("reader", Context.MODE_PRIVATE).getInt("dailyGoal", 0))
    }

    @Test
    fun statusLineEstimatesTimeLeftInTheChapter() {
        waitForText("测试书")
        // 书架上能点的是封面，读屏念《书名》。
        ComposeUi(compose, Timeouts.SHORT).clickDescription("《测试书》")
        // 约 1300 字、每分钟 200 字：开头处约剩 7 分钟。
        waitForText("本章余 7 分钟")
    }
}
