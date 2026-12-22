package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ReplaceRule
import com.xycs.lingyuereader.data.TextRules
import com.xycs.lingyuereader.testing.Inline
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class RulesModelTest {
    private val bench = ModelBench()
    private var live = emptySet<String>()
    private val reloaded = mutableListOf<String>()
    private val rules = RulesModel(
        bench.scope, AppDispatchers(Inline, Inline), bench.library, bench.registry, bench.shelf, bench.jumps,
        live = { live }, contentChanged = { reloaded += it }, bench.message,
    )
    private val a = bench.add("甲.txt", "第一章 起\n　　甲书正文，广告。\n")
    private val b = bench.add("乙.txt", "第一章 起\n　　乙书正文，广告。\n")

    @Test
    fun globalRulesReloadOnlyTheBooksInUse() {
        runBlocking { bench.shelf.start() }
        live = setOf(a.id)
        var saved = 0
        rules.saveGlobal(listOf(ReplaceRule("广告"))) { saved++ }
        assertEquals(listOf(a.id), reloaded)
        assertEquals(1, saved)
        assertEquals(listOf("已保存，各书下次打开时重新整理"), bench.said)
        // 存的和原来一样：没有书要重新加载。
        rules.saveGlobal(listOf(ReplaceRule("广告"))) { saved++ }
        assertEquals(listOf(a.id), reloaded)
        assertEquals(2, saved)
    }

    @Test
    fun savingABooksRulesGoesBackOnlyFromItsOwnPage() {
        runBlocking { bench.shelf.start() }
        bench.jumps.top = Screen.BookRules(b.id)
        rules.save(b, TextRules(replace = listOf(ReplaceRule("广告"))))
        assertEquals(listOf(b.id), reloaded)
        assertEquals(listOf("返回"), bench.jumps.went)
        assertEquals("已按新规则重新整理：1 章", bench.said.last())

        // 保存时已经在看别的书的规则了：不把那一页收掉。
        bench.jumps.top = Screen.BookRules(a.id)
        rules.save(b, TextRules())
        assertEquals(listOf("返回"), bench.jumps.went)
        assertEquals(listOf(b.id, b.id), reloaded)
    }
}
