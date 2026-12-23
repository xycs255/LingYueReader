package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.testing.ComposeUi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 有新章节的书：封面上有记号，打开看过就没有了；书源删掉了的，查不成写在书籍详情里。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w360dp-h720dp")
class ShelfUpdatesUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            val index = JSONArray()
            listOf("夜航", "渡灯", "旧巷", "河灯与旧信").forEachIndexed { i, title ->
                val dir = File(files, "books/b$i").apply { mkdirs() }
                File(dir, "s0.txt").writeText((1..5).joinToString("") { "第${it}章 渡口\n　　林月在渡口等船。\n" })
                index.put(
                    JSONObject().put("id", "b$i").put("title", title).put("author", "林月").put("format", "TXT")
                        .put("addedAt", 100L - i).put("openedAt", if (i == 0) 200L else 0L).put("chapterCount", 5).put("charCount", 60)
                        .apply { if (i < 2) put("progress", JSONObject().put("chapter", 1).put("title", "第2章 渡口").put("item", 0).put("offset", 0).put("char", 0)) }
                        .put("fresh", listOf(3, 12, 0, 0)[i])
                        .put("sources", JSONArray().put(JSONObject().put("name", "$title.txt").put("uri", if (i < 3) "webbook://gone/?u=x$i&n=$i" else "").put("file", "s0.txt"))),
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
    fun marksNewChaptersUntilTheBookIsOpened() {
        ui.waitForText("新 12 章")
        assertTrue("顶上写着几本", ui.exists(hasText("4 本　在读 2　2 本有新章节")))
        assertTrue("“接着读”也写着", ui.exists(hasText("读到第 2/5 章 · 新 3 章", substring = true)))
        ui.click(hasContentDescription("《渡灯》"))
        ui.waitForGone(hasText("新 12 章"))
        compose.runOnUiThread { vm.back() }
        ui.waitForText("4 本　在读 2　1 本有新章节")

        ui.click(hasContentDescription("检查新章节"))
        ui.waitForText("没查成：这本书的书源已经删除")
        compose.runOnUiThread { vm.open(Screen.Detail("b2")) }
        ui.waitForText("上次没查成：这本书的书源已经删除")
        ui.click("检查新章节")
        ui.waitFor { !vm.shelf.books.value.single { it.id == "b2" }.follow }
    }
}
