package com.xycs.lingyuereader.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 对所有书生效的净化规则：排在每本书自己的后面、能按书关掉、打开哪本才重做哪本，不会害得书打不开。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [29])
class GlobalRulesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = File(context.filesDir, "text-rules.json")
    private lateinit var library: Library

    @Before
    fun setUp() {
        File(context.filesDir, "books").deleteRecursively()
        context.filesDir.listFiles().orEmpty().filter { it.name.startsWith("text-rules") }.forEach { it.delete() }
        library = Library(context)
    }

    private fun import(name: String, text: String): BookEntry =
        library.add(library.describe(listOf(Uri.fromFile(File(context.cacheDir, name).apply { writeText(text) }))), null)

    private fun entry(id: String) = library.list().first { it.id == id }

    private fun text(id: String): String = library.content(entry(id)).chapters.joinToString("\n") { c -> c.blocks.joinToString("\n") { it.plainText } }

    @Test
    fun theBooksOwnRulesRunFirst() {
        val book = import("渡灯.txt", "第一章 渡口\n　　林月来了。沈默来了。\n")
        library.saveRules(book, TextRules(listOf(ReplaceRule("林月", "沈默"))))
        library.saveGlobalRules(listOf(ReplaceRule("沈默来了", "老周来了"), ReplaceRule("老周", "杜娘"), ReplaceRule("来了", "走了", enabled = false)))
        assertEquals("杜娘来了。杜娘来了。", text(book.id))
    }

    @Test
    fun aBookCanOptOut() {
        val book = import("渡灯.txt", "第一章 渡口\n　　林月来了。\n")
        val other = import("另一本.txt", "第一章 渡口\n　　林月走了。\n")
        library.saveGlobalRules(listOf(ReplaceRule("林月", "杜娘")))
        library.saveRules(book, TextRules(skipGlobal = true))
        assertTrue(library.rules(book.id).skipGlobal)
        assertFalse(library.usesGlobalRules(entry(book.id)))
        assertEquals("林月来了。", text(book.id))
        assertEquals("杜娘走了。", text(other.id))
        library.saveRules(book, TextRules())
        assertEquals("杜娘来了。", text(book.id))
        assertFalse(library.bookFile(book.id, "rules.json").exists())
    }

    /** 保存时一本都不重做；打开哪本，哪本的缓存和书架上的章数才变。 */
    @Test
    fun booksAreRebuiltOnlyWhenOpened() {
        val a = import("甲.txt", "第一章 起\n　　广告。\n第二章 承\n　　林月来了。\n")
        val b = import("乙.txt", "第一章 起\n　　广告。\n第二章 承\n　　沈默来了。\n")
        val cache = { e: BookEntry -> library.bookFile(e.id, "cache.bin").readBytes() }
        val (oldA, oldB) = cache(a) to cache(b)

        assertTrue(library.saveGlobalRules(listOf(ReplaceRule("广告。"))))
        assertArrayEquals(oldA, cache(a))
        assertArrayEquals(oldB, cache(b))

        assertEquals("林月来了。", text(a.id))
        assertEquals(1, entry(a.id).chapterCount)
        assertEquals(5, entry(a.id).charCount)
        assertArrayEquals(oldB, cache(b))
        assertEquals(2, entry(b.id).chapterCount)

        // 再存同样的规则不算改；全删掉就回到原来的样子。
        assertFalse(library.saveGlobalRules(listOf(ReplaceRule("广告。"))))
        assertTrue(library.saveGlobalRules(emptyList()))
        assertEquals("广告。\n林月来了。", text(a.id))
        assertArrayEquals(oldA, cache(a))
        assertEquals(2, entry(a.id).chapterCount)
    }

    /** 用不上的书（没有全局规则、或不是文本格式的书）缓存照旧有效，不重做。 */
    @Test
    fun cachesStayValidWhereNoGlobalRuleApplies() {
        val book = import("渡灯.txt", "第一章 渡口\n　　林月来了。\n")
        val cache = library.bookFile(book.id, "cache.bin")
        val before = cache.readBytes()
        cache.setLastModified(1_000_000L)
        library.saveGlobalRules(listOf(ReplaceRule("", "空的不算"), ReplaceRule("林月", enabled = false)))
        library.content(entry(book.id))
        assertEquals(1_000_000L, cache.lastModified())
        assertArrayEquals(before, cache.readBytes())
        val epub = listOf(SourceRef("渡灯.epub", null, "s0.epub"))
        assertFalse(library.usesGlobalRules(book.copy(sources = epub)))
        assertTrue(library.usesGlobalRules(book.copy(sources = epub + SourceRef("渡灯.md", null, "s1.md"))))
    }

    @Test
    fun marksAndProgressFindTheirWordsAgain() {
        val book = import("渡灯.txt", "第一章 渡口\n　　本站广告一二三四五。\n　　本站广告林月点了灯，坐在船头等人。\n　　沈默来了。\n")
        val before = library.content(entry(book.id)).chapters[0]
        val at = before.blocks[1].plainText.indexOf("点了灯")
        library.saveMarks(book.id, Marks(notes = listOf(Note("n", 0, before.title, 1, at, at + 3, "点了灯", "批注", MarkColor.RED, 1L))))
        library.saveProgress(book.id, ReadingProgress(0, before.title, 2, 0, at, TextAnchors.capture(before, 1, at)))

        library.saveGlobalRules(listOf(ReplaceRule("""^.*一二三四五。$""", regex = true), ReplaceRule("本站广告")))
        val now = library.content(entry(book.id))
        assertEquals(listOf("林月点了灯，坐在船头等人。", "沈默来了。"), now.chapters[0].blocks.map { it.plainText })
        val note = library.marks(book.id).resolve(now).notes.single()
        assertEquals(Triple(0, 2, false), Triple(note.blockIndex, note.start, note.lost))
        val found = ReadingPositions.locate(now, entry(book.id).progress!!)!!
        assertEquals(0 to 2, found.block to found.char)
    }

    /** 全局规则在这一本上太慢：跳过它，书照样打得开，别的规则照做；这本书自己的规则太慢仍然报错。 */
    @Test
    fun aSlowGlobalRuleIsSkippedForThatBook() {
        val saved = TextRules.timeoutMillis
        val slow = """^((\w)+\2?)+$"""
        val book = import("渡灯.txt", "第一章 渡口\n　　林月来了。\nshenmolaozhouduniangguchangfenglinyuexyz!\n")
        TextRules.timeoutMillis = 300
        try {
            library.saveGlobalRules(listOf(ReplaceRule(slow, regex = true), ReplaceRule("林月", "杜娘")))
            assertTrue(text(book.id).startsWith("杜娘来了。"))
            assertTrue(library.previewWith(entry(book.id), TextRules()).chapters.isNotEmpty())
            val error = runCatching { library.saveRules(entry(book.id), TextRules(listOf(ReplaceRule(slow, regex = true)))) }.exceptionOrNull()
            assertTrue("$error", error is RegexTooSlowException)
            assertEquals(TextRules(), library.rules(book.id))
        } finally {
            TextRules.timeoutMillis = saved
        }
    }

    @Test
    fun rulesThatEmptyABookAreIgnoredForIt() {
        val book = import("渡灯.txt", "第一章 渡口\n　　林月来了。\n")
        library.saveGlobalRules(listOf(ReplaceRule("""[\s\S]+""", regex = true)))
        assertEquals("林月来了。", text(book.id))
        assertEquals("沈默来了。", text(import("新书.txt", "第一章 渡口\n　　沈默来了。\n").id))
    }

    /** 接行、全局规则一起用：先净化再接行，开关接行时位置照样换得准。 */
    @Test
    fun globalRulesRunBeforeJoiningLines() {
        val body = (1..12).map { HardWrapsTest.wrap("　　" + HardWrapsTest.paragraph(it, 150), 70) }
        val book = import("渡灯.txt", "第一章 渡口\n" + body.joinToString("\n【广告】\n") { it.joinToString("\n") } + "\n")
        library.saveGlobalRules(listOf(ReplaceRule("""^【广告】$""", regex = true)))
        assertTrue(library.rules(book.id).joinLines)
        assertEquals((1..12).map { HardWrapsTest.paragraph(it, 150) }, library.content(entry(book.id)).chapters[0].blocks.map { it.plainText })
    }

    @Test
    fun aDamagedFileIsKeptAndBooksStillOpen() {
        val book = import("渡灯.txt", "第一章 渡口\n　　林月来了。\n")
        file.writeText("{坏了")
        assertEquals("林月来了。", text(book.id))
        library.saveGlobalRules(listOf(ReplaceRule("林月", "杜娘")))
        assertEquals("杜娘来了。", text(book.id))
        assertEquals("{坏了", File(file.path + ".damaged").readText())
    }

    @Test
    fun restoringPutsTheBackupsRulesFirstAndKeepsLocalOnes() {
        val rules = library.globalRules
        rules.write(listOf(ReplaceRule("林月", "杜娘"), ReplaceRule("广告")))
        val packed = rules.raw()!!.decodeToString()
        rules.validateBackup(packed)
        assertTrue(runCatching { rules.validateBackup("""{"toc":""}""") }.isFailure)
        rules.write(listOf(ReplaceRule("本机"), ReplaceRule("广告", enabled = false)))
        rules.merge(packed)
        assertEquals(listOf(ReplaceRule("林月", "杜娘"), ReplaceRule("广告"), ReplaceRule("本机")), rules.read())
    }

    /**
     * 刚整理好、等着改书架章数的时候规则又变了：交出来的那本书按需从缓存读各章，这时不能把缓存换成另一份，
     * 不然读到的是错位的字节。
     */
    @Test
    fun recountingDoesNotReplaceTheCacheUnderTheReader() {
        val book = import("渡灯.txt", (1..30).joinToString("") { "第${it}章 渡口\n　　广告。林月点了第${it}盏灯。\n　　沈默来了。\n" })
        library.saveGlobalRules(listOf(ReplaceRule("广告。")))
        val target = entry(book.id)
        var content: BookContent? = null
        val reader = Thread { content = library.content(target) }
        synchronized(library) {
            reader.start()
            while (reader.state != Thread.State.BLOCKED) Thread.sleep(5)
            library.globalRules.write(listOf(ReplaceRule("广告。林月点了", "很长很长的一段话".repeat(9))))
        }
        reader.join()
        assertEquals("林月点了第29盏灯。", content!!.chapters[28].blocks[0].plainText)
        assertTrue(text(book.id).startsWith("很长很长"))
    }
}
