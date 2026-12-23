package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 返回栈的存档：存了能读回来；一次性的动作不存；坏的、旧的、太大的都不闪退。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SavedStackTest {
    private fun pages(vararg screens: Screen) = screens.mapIndexed { i, s -> NavPage(i + 1L, s) }

    private fun roundTrip(vararg screens: Screen) = SavedStack.read(SavedStack.write(listOf(Navigator.HOME) + pages(*screens), HomeTab.Write))

    @Test
    fun everyPageComesBackWithItsIdAndTab() {
        val all = pages(
            Screen.Detail("b"), Screen.BookRules("b"), Screen.Dictionaries, Screen.Ai, Screen.ReadAloudVoice, Screen.Catalogs,
            Screen.CatalogEdit(null), Screen.CatalogEdit("c"), Screen.CatalogLogin("c"), Screen.SourceSearch, Screen.SourceCheck, Screen.Bookstore, Screen.SourceImport, Screen.CatalogBrowse("c"), Screen.CatalogBrowse("c", "https://example.com/x", "玄幻"),
            Screen.Theme, Screen.Work("w"), Screen.Editor("w", "一"), Screen.WorkHistory("w", "一"), Screen.WorkHistory("w", "", "d"),
            Screen.WorkAi("w"), Screen.WorkCraft("w"), Screen.WorkPack("w"), Screen.WorkLedger("w"), Screen.WorkLedger("w", "一", promises = true, tab = "RECORDS"),
            Screen.PackDoc("w", "d"), Screen.WorkChanges("w"), Screen.WorkRules("w"), Screen.WorkAiLog("w"), Screen.AiUsage(null), Screen.AiUsage("w"),
            Screen.WorkStyleSamples("w"), Screen.WorkFormatSettings("w"), Screen.WorkBanned("w"), Screen.WorkLearned("w"), Screen.WorkFormat("w"), Screen.Review("w", null), Screen.Review("w", "一"), Screen.CrashLog, Screen.DictSource("apihz"), Screen.Zdic(""), Screen.Zdic("渡口"), Screen.Zdic("渡", "yueyu"),
        )
        assertEquals(SavedStack.Saved(all, HomeTab.Me), SavedStack.read(SavedStack.write(listOf(Navigator.HOME) + all, HomeTab.Me)))
    }

    @Test
    fun oneTimeActionsAreNotSaved() {
        val got = roundTrip(
            Screen.PackDoc("w", "d", draft = "写一位渡船的老周", condense = true),
            Screen.Editor("w", "一", check = true),
            Screen.Reader("b", 7, 3, fromEnd = true, offset = 20, char = 5, highlight = true),
        ).pages.map { it.screen }
        assertEquals("回来不能又让 AI 起草、又弹精简", Screen.PackDoc("w", "d"), got[0])
        assertEquals(Screen.Editor("w", "一"), got[1])
        val reader = got[2] as Screen.Reader
        assertEquals("从存着的进度读起，不回到当初跳去的地方", Screen.Reader("b", seq = reader.seq), reader)
    }

    @Test
    fun aSearchComesBackWithItsWord() {
        val s = roundTrip(Screen.Search("b", "渡口", wide = true)).pages.single().screen as Screen.Search
        assertEquals(Screen.Search("b", "渡口", true, s.seq), s)
    }

    @Test
    fun pagesThatLiveOnlyInMemoryAreLeftOutOrReplaced() {
        assertTrue(roundTrip(Screen.NewBook).pages.isEmpty())
        val text = SavedStack.write(pages(Screen.NewBook, Screen.Ai), HomeTab.Write) { if (it == Screen.NewBook) Screen.Work("w") else it }
        assertEquals(pages(Screen.Work("w"), Screen.Ai), SavedStack.read(text).pages)
    }

    @Test
    fun whatCannotBeReadMeansStartingAtHome() {
        val good = SavedStack.write(pages(Screen.Theme), HomeTab.Me)
        for (bad in listOf(null, "", "{", "[]", "null", "渡灯", """{"v":1}""", """{"v":1,"tab":"Me","pages":3}""", good.replace("\"v\":1", "\"v\":2"), good.dropLast(4))) {
            assertEquals("“$bad”", SavedStack.Saved(), SavedStack.read(bad))
        }
    }

    @Test
    fun unknownPagesAreSkippedAndTheRestKept() {
        val text = """{"v":1,"tab":"将来的标签","pages":[
            {"id":1,"type":"theme"},{"id":2,"type":"将来的页"},{"id":3,"type":"work"},{"type":"ai"},7,null,{"id":"x","type":"ai"},{"id":8,"type":"editor","work":"w"},{"id":9,"type":"detail","book":"b"}]}"""
        assertEquals(SavedStack.Saved(listOf(NavPage(1, Screen.Theme), NavPage(9, Screen.Detail("b"))), HomeTab.Shelf), SavedStack.read(text))
    }

    @Test
    fun aHugeStackStaysSmallAndKeepsTheTopPages() {
        val many = pages(*Array(500) { Screen.Detail("书$it") })
        val got = SavedStack.read(SavedStack.write(many, HomeTab.Shelf)).pages
        assertEquals(many.takeLast(SavedStack.MAX_PAGES), got)
        // 地址都很长：去掉下面的，留最上面的。
        val long = pages(*Array(SavedStack.MAX_PAGES) { Screen.CatalogBrowse("c", "https://example.com/$it/" + "长".repeat(1_900)) })
        val text = SavedStack.write(long, HomeTab.Shelf)
        assertTrue(text.length <= SavedStack.MAX_CHARS)
        assertEquals(long.last(), SavedStack.read(text).pages.last())
        // 一页自己就太大：不记这一页。
        val huge = SavedStack.write(pages(Screen.Catalogs, Screen.CatalogBrowse("c", "x".repeat(SavedStack.MAX_TEXT + 1))), HomeTab.Shelf)
        assertFalse(huge.length > 200)
        assertEquals(Screen.Catalogs, SavedStack.read(huge).pages.single().screen)
        assertEquals(SavedStack.VERSION, JSONObject(huge).getInt("v"))
    }

    /** 汉典一个词点进另一个词是换页：上一页的提示不带过去。 */
    @Test
    fun everyZdicWordIsItsOwnPage() {
        assertEquals(3, setOf(Screen.Zdic("渡"), Screen.Zdic("渡", "yueyu"), Screen.Zdic("渡口")).map { it.pageKey }.toSet().size)
    }
}
