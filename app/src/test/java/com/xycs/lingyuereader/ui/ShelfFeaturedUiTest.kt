package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.testing.ComposeUi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 书架顶上的“接着读”和分组标签：换分组时“接着读”不跟着换、不消失；往上滚以后标签还点得到。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp")
class ShelfFeaturedUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            val index = JSONArray()
            // 渡灯读过；夜航在“老书”里，没读过；另有几本凑满一屏多。
            (listOf("渡灯", "夜航") + (1..13).map { "旧巷第${it}卷" }).forEachIndexed { i, title ->
                val dir = File(files, "books/b$i").apply { mkdirs() }
                File(dir, "s0.txt").writeText("第一章 渡口\n　　林月在渡口等船。\n")
                index.put(
                    JSONObject().put("id", "b$i").put("title", title).put("author", "林月").put("format", "TXT")
                        .put("addedAt", 100L - i).put("openedAt", if (i == 0) 200L else 0L).put("chapterCount", 1).put("charCount", 12)
                        .apply { if (i == 0) put("progress", JSONObject().put("chapter", 0).put("title", "第一章 渡口").put("item", 0).put("offset", 0).put("char", 0)) }
                        .apply { if (i == 1) put("groups", JSONArray().put("老书")) }
                        .put("sources", JSONArray().put(JSONObject().put("name", "$title.txt").put("uri", "").put("file", "s0.txt"))),
                )
            }
            File(files, "books/index.json").writeText(index.toString())
            context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui = ComposeUi(compose)
    private val vm get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]

    @Test
    fun theFeaturedBookStaysWhenFilteringAndTheTabsStayInReach() {
        ui.waitForText("接着读")
        assertFalse("书多了不再写“再添几本”", ui.exists(hasText("再添几本")))
        compose.runOnUiThread { vm.shelf.updatePrefs { it.copy(groups = listOf("以后看")) } }

        ui.click("老书")
        ui.waitForGone(hasContentDescription("《渡灯》"))
        assertTrue(ui.exists(hasContentDescription("《夜航》")))
        assertTrue("读屏知道选的是哪个分组", ui.exists(hasText("老书") and isSelected()))
        assertTrue("选了别的分组，“接着读”还是渡灯", ui.exists(hasText("继续阅读") and hasText("渡灯")))

        ui.click("以后看")
        ui.waitForText("这个分组里还没有书")
        assertTrue("空的分组，“接着读”也还在", ui.exists(hasText("继续阅读") and hasText("渡灯")))

        ui.click("全部")
        ui.waitFor(hasContentDescription("《渡灯》"))
        // 从书上面往上滑，别从底栏起手。
        compose.onRoot().performTouchInput { swipeUp(startY = height * 0.8f, endY = height * 0.1f) }
        ui.waitForGone(hasText("继续阅读"))
        ui.click("老书")
        ui.waitForGone(hasContentDescription("《旧巷", substring = true))
        assertTrue(ui.exists(hasContentDescription("《夜航》")))
    }
}
