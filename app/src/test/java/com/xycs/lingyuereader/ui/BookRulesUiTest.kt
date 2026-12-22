package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.lifecycle.ViewModelProvider
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.TextRules
import com.xycs.lingyuereader.testing.ComposeUi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class BookRulesUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val seed = object : ExternalResource() {
        override fun before() {
            val files = context.filesDir
            File(files, "books").deleteRecursively()
            val dir = File(files, "books/b1").apply { mkdirs() }
            File(dir, "s0.txt").writeText("【楔子】\n那年冬天。本章未完\n【一 下山】\n他下了山。本章未完\n【二 进城】\n他进了城。\n")
            val entry = JSONObject()
                .put("id", "b1").put("title", "测试书").put("author", "").put("format", "TXT")
                .put("addedAt", 1L).put("openedAt", 0L).put("chapterCount", 1).put("charCount", 20)
                .put("sources", JSONArray().put(JSONObject().put("name", "测试书.txt").put("uri", "").put("file", "s0.txt")))
            File(files, "books/index.json").writeText(JSONArray().put(entry).toString())
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private val ui = ComposeUi(compose)

    private fun waitForText(text: String) = ui.waitForText(text)

    private fun chapterCount(): Int = JSONArray(File(context.filesDir, "books/index.json").readText()).getJSONObject(0).getInt("chapterCount")

    /**
     * 点“保存并重新分章”：滚过去、等它能点再点。然后等书重新分成 [chapters] 章；超时时报出 index.json 里的章数、
     * 规则文件的内容和当时提示条上的那一句。
     */
    private fun saveAndWaitFor(chapters: Int) {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("保存并重新分章"))
        ui.waitForEnabled("保存并重新分章")
        ui.click("保存并重新分章")
        waitForChapters(chapters)
    }

    private fun waitForChapters(chapters: Int, also: () -> Boolean = { true }) {
        try {
            ui.waitFor(what = "重新分成 $chapters 章") { chapterCount() == chapters && also() }
        } catch (e: Throwable) {
            val rules = File(context.filesDir, "books/b1/rules.json").let { if (it.isFile) it.readText() else "（没有 rules.json）" }
            // 正显示着的提示条（拿不到锁就算了，别让出错信息本身卡住）。
            val snackbar = runCatching {
                kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeoutOrNull(1_000) { vm.messages.host.newestSnackbarData()?.visuals?.message } }
            }.getOrNull()
            throw AssertionError(
                "等不到重新分成 $chapters 章：index.json 里 chapterCount=${runCatching { chapterCount() }.getOrElse { "读不出（${it.message}）" }}；" +
                    "rules.json：$rules；提示条：${snackbar ?: "（没有）"}（最近发的一句：${vm.messages.last.value}）",
                e,
            )
        }
    }

    @Test
    fun pickATocPresetAddACleanupRuleAndSave() {
        waitForText("测试书")
        compose.onAllNodesWithText("测试书")[0].performTouchInput { longClick() }
        waitForText("详情")
        compose.onNodeWithText("详情").performClick()
        waitForText("书籍详情")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("净化与分章"))
        compose.onNodeWithText("净化与分章").performClick()
        waitForText("按这个规则只分出 1 章")
        compose.onNodeWithText("【章名】").performClick()
        waitForText("将分为 3 章")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("查找"))
        compose.onNodeWithText("查找").performTextInput("本章未完")
        waitForText("将匹配 2 处")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("添加"))
        compose.onNodeWithText("添加").performClick()
        waitForText("匹配 2 处")
        saveAndWaitFor(3)
        val rules = JSONObject(File(context.filesDir, "books/b1/rules.json").readText())
        assertEquals("本章未完", rules.getJSONArray("replace").getJSONObject(0).getString("pattern"))
    }

    private val vm get() = ViewModelProvider(compose.activity)[AppViewModel::class.java]

    /** 直接打开规则页（详情页的入口上面的用例已经走过）。 */
    private fun openRules() {
        waitForText("测试书")
        compose.runOnUiThread { vm.open(Screen.BookRules("b1")) }
        waitForText("按这个规则只分出 1 章")
    }

    @Test
    fun slowRegexCannotBeAddedOrSavedAndSavingItAnywayEndsBusy() {
        // 一行几十个英文字母：带反向引用的嵌套重复会在这一行上回溯几小时。
        File(context.filesDir, "books/b1/s0.txt").appendText("shenmolaozhouduniangguchangfenglinyuexyz!\n")
        val slow = """^((\w)+\2?)+$"""
        val slowToc = """^((\w)+\2?)+\s*$"""
        val saved = TextRules.timeoutMillis
        TextRules.timeoutMillis = 500
        try {
            openRules()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("按正则匹配"))
            compose.onNodeWithText("按正则匹配").performClick()
            compose.onNodeWithText("查找").performTextInput(slow)
            // 写法像会灾难性回溯：先不统计，说明原因；点“仍然试一下”才在这本书上跑。
            waitForText("有套在一起的重复")
            waitForText("先没统计")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("添加"))
            compose.onNodeWithText("添加").assertIsNotEnabled()
            compose.onNodeWithText("仍然试一下").performClick()
            waitForText("正则太慢，在这本书上跑不完")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("添加"))
            compose.onNodeWithText("添加").assertIsNotEnabled()

            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("分章正则"))
            // 换一种写法（上面点过“仍然试一下”的那个不再拦）。
            compose.onNodeWithText("分章正则").performTextInput(slowToc)
            waitForText("先没试分章")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("保存并重新分章"))
            compose.onNodeWithText("保存并重新分章").assertIsNotEnabled()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("仍然试一下"))
            compose.onNodeWithText("仍然试一下").performSemanticsAction(SemanticsActions.OnClick)
            waitForText("正则太慢，在这本书上跑不完，请改写分章或净化规则")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("保存并重新分章"))
            compose.onNodeWithText("保存并重新分章").assertIsNotEnabled()

            // 绕过界面硬存：保存失败，“忙”照样结束，书的规则没变。
            val entry = vm.shelf.value.single()
            compose.runOnUiThread { vm.saveRules(entry, TextRules(toc = slow)) }
            ui.waitFor(what = "保存失败、忙结束") { !vm.busy.value && !File(context.filesDir, "books").listFiles().orEmpty().any { it.name.startsWith(".rules-") } }
            compose.waitForIdle()
            assertFalse(vm.busy.value)
            assertFalse(File(context.filesDir, "books/b1/rules.json").exists())
        } finally {
            TextRules.timeoutMillis = saved
        }
    }

    @Test
    fun savingRulesDoesNotPopAScreenOpenedMeanwhile() {
        waitForText("测试书")
        val entry = vm.shelf.value.single()
        // 规则页之上又打开了详情页：整理完不能把详情页弹掉。
        compose.runOnUiThread {
            vm.open(Screen.BookRules("b1"))
            vm.open(Screen.Detail("b1"))
            vm.saveRules(entry, TextRules(toc = TextRules.TOC_PRESETS.first { it.label == "【章名】" }.pattern))
        }
        waitForChapters(3) { !vm.busy.value }
        compose.waitForIdle()
        assertEquals(Screen.Detail("b1"), vm.stack.value.last())
        assertEquals(Screen.BookRules("b1"), vm.stack.value[vm.stack.value.size - 2])
    }

    /** 从这一页进去改对所有书生效的规则：存好回来，这一页没保存的改动还在，预览按新规则重算。 */
    @Test
    fun globalRulesAreEditedOverThePageWithoutLosingItsChanges() {
        File(context.filesDir, "text-rules.json").delete()
        openRules()
        compose.onNodeWithText("【章名】").performClick()
        waitForText("将分为 3 章")
        val list = compose.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("对所有书生效的规则"))
        compose.onNodeWithText("对所有书生效的规则").performClick()
        waitForText("还没有规则。加在这里的")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("查找"))
        compose.onNodeWithText("查找").performTextInput("【楔子】")
        waitForText("将匹配 1 处")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("添加"))
        compose.onNodeWithText("添加").performClick()
        waitForText("匹配 1 处")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("保存"))
        ui.waitForEnabled("保存")
        ui.click("保存")
        waitForText("1 条")
        assertEquals("【楔子】", JSONObject(File(context.filesDir, "text-rules.json").readText()).getJSONArray("replace").getJSONObject(0).getString("pattern"))
        // 【楔子】删掉以后，它下面那段成了“开篇”，仍是 3 章；选的分章格式没有丢。
        waitForText("将分为 3 章")
        waitForText("开篇")
        assertFalse(File(context.filesDir, "books/b1/rules.json").exists())
        // “已保存”的提示条还盖在底部（它自己也是一张能滚的列表）：不靠滚动和手指位置，直接按那个按钮。
        ui.waitForEnabled("保存并重新分章")
        compose.onNodeWithText("保存并重新分章").performSemanticsAction(SemanticsActions.OnClick)
        waitForChapters(3)
        assertEquals(TextRules.TOC_PRESETS.first { it.label == "【章名】" }.pattern, JSONObject(File(context.filesDir, "books/b1/rules.json").readText()).getString("toc"))
    }

    @Test
    fun unsavedRulesSurviveRotation() {
        openRules()
        compose.onNodeWithText("【章名】").performClick()
        waitForText("将分为 3 章")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("查找"))
        compose.onNodeWithText("查找").performTextInput("本章未完")
        waitForText("将匹配 2 处")
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("添加"))
        compose.onNodeWithText("添加").performClick()
        waitForText("匹配 2 处")
        // 还没点“添加”的那条也要留着。
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("查找"))
        compose.onNodeWithText("查找").performTextInput("他下了山")

        compose.activityRule.scenario.recreate()

        waitForText("将分为 3 章")
        waitForText("→ 删除 · 匹配 2 处")
        waitForText("将匹配 1 处")
        waitForText("他下了山")
        saveAndWaitFor(3)
        val rules = JSONObject(File(context.filesDir, "books/b1/rules.json").readText())
        assertEquals(TextRules.TOC_PRESETS.first { it.label == "【章名】" }.pattern, rules.getString("toc"))
        assertEquals("本章未完", rules.getJSONArray("replace").getJSONObject(0).getString("pattern"))
    }
}
