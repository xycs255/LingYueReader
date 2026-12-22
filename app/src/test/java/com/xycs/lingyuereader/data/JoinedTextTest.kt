package com.xycs.lingyuereader.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 开、关“接回折断的行”：批注、书签、进度停在原来的字上；已在书架上的书没人动就不变。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [29])
class JoinedTextTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var library: Library

    @Before
    fun setUp() {
        File(context.filesDir, "books").deleteRecursively()
        library = Library(context)
    }

    // 每章都有同一句“老周说。”，按原文找最近的一处会认错。
    private val text = buildString {
        for (chapter in 1..3) {
            append("第${chapter}章 渡口\n")
            repeat(12) { i ->
                HardWrapsTest.wrap("　　" + HardWrapsTest.paragraph(chapter * 20 + i, 90) + "渡灯不灭。" + HardWrapsTest.paragraph(i, 60), 70)
                    .forEach { append(it).append('\n') }
            }
        }
    }

    private fun import(name: String = "渡灯.txt", content: String = text): BookEntry =
        library.add(library.describe(listOf(Uri.fromFile(File(context.cacheDir, name).apply { writeText(content) }))), null)

    /** 先不接行的书（以前导入的就是这样）。 */
    private fun shelved(): BookEntry = import().also { library.saveRules(it, TextRules()) }

    private fun entry() = library.list().single()

    private fun text(content: BookContent, chapter: Int, block: Int) = content.chapters[chapter].blocks[block].displayText.orEmpty()

    @Test
    fun newWrappedBooksAreJoinedAndOthersAreNot() {
        assertTrue(library.rules(import().id).joinLines)
        assertEquals(12, library.content(entry()).chapters[0].blocks.size)
        val plain = import("短句.txt", "第一章 起\n　　他下了山。\n　　天黑了。\n")
        assertFalse(library.rules(plain.id).joinLines)
        assertFalse(library.bookFile(plain.id, "rules.json").exists())
    }

    @Test
    fun marksAndProgressStayOnTheirWordsBothWays() {
        val shelved = shelved()
        val before = library.content(entry())
        val chapter = before.chapters[1]
        // 第二章里每一处“渡灯不灭”都划上，外加一个书签和进度，都在第 20 行。
        val spots = chapter.blocks.flatMapIndexed { b, block -> Regex("渡灯不灭").findAll(block.displayText.orEmpty()).map { b to it.range.first } }
        assertTrue(spots.size > 5)
        val notes = spots.mapIndexed { i, (b, at) -> Note("n$i", 1, chapter.title, b, at, at + 4, "渡灯不灭", "$i", MarkColor.RED, i.toLong()) }
        val mark = Bookmark("b", 1, chapter.title, 21, 3, "记号", 1L, TextAnchors.capture(chapter, 20, 3))
        library.saveMarks(shelved.id, Marks(listOf(mark), notes))
        library.saveProgress(shelved.id, ReadingProgress(1, chapter.title, 21, 0, 5, TextAnchors.capture(chapter, 20, 5)))

        fun letters(content: BookContent, block: Int, char: Int) =
            content.chapters[1].blocks.take(block).sumOf { it.displayText.orEmpty().length } + char
        val noteAt = spots.map { (b, at) -> letters(before, b, at) }
        val markAt = letters(before, 20, 3)
        val readAt = letters(before, 20, 5)

        for (join in listOf(true, false)) {
            library.saveRules(entry(), TextRules(joinLines = join))
            val now = library.content(entry())
            assertEquals(join, now.chapters[1].blocks.size == 12)
            val stored = library.marks(shelved.id)
            // 存下来的就是新位置，打开时不必再找；按原文找也停在同一处。
            for (marks in listOf(stored, stored.resolve(now))) {
                assertEquals(noteAt, marks.notes.map { letters(now, it.blockIndex, it.start) })
                marks.notes.forEach { assertEquals("渡灯不灭", text(now, 1, it.blockIndex).substring(it.start, it.end)) }
                assertEquals(markAt, marks.bookmarks.single().let { letters(now, it.itemIndex - 1, it.charOffset) })
                assertTrue(marks.notes.none { it.lost } && marks.bookmarks.none { it.lost })
            }
            assertEquals(notes.map { it.text }, stored.notes.map { it.text })
            assertEquals(readAt, entry().progress!!.let { letters(now, it.itemIndex - 1, it.charOffset) })
        }
    }

    /** 接起来以后划的线跨过了原来的折行处，拆回去放不下：批注留着、标为失联，再接上又找得到。 */
    @Test
    fun aNoteAcrossTheOldBreakSurvivesSplittingAgain() {
        val book = import()
        val joined = library.content(entry())
        val block = text(joined, 0, 0)
        val quote = block.substring(20, 60)
        library.saveMarks(book.id, Marks(notes = listOf(Note("n", 0, joined.chapters[0].title, 0, 20, 60, quote, "跨行", MarkColor.RED, 1L))))

        library.saveRules(entry(), TextRules())
        val split = library.marks(book.id)
        assertEquals("跨行", split.notes.single().text)
        assertEquals(quote, split.notes.single().quote)
        assertTrue(split.resolve(library.content(entry())).notes.single().lost)

        library.saveRules(entry(), TextRules(joinLines = true))
        val again = library.marks(book.id).resolve(library.content(entry())).notes.single()
        assertFalse(again.lost)
        assertEquals(20 to 60, again.start to again.end)
    }

    /** 同时还改了净化规则，字数对不上：照旧按原文找，找得到的不丢。 */
    @Test
    fun changingRulesAtTheSameTimeFallsBackToTheQuote() {
        val book = shelved()
        val content = library.content(entry())
        val at = text(content, 0, 0).length - 6
        val quote = text(content, 0, 0).substring(at)
        library.saveMarks(book.id, Marks(notes = listOf(Note("n", 0, content.chapters[0].title, 0, at, at + 6, quote, "批注", MarkColor.RED, 1L))))
        library.saveRules(entry(), TextRules(listOf(ReplaceRule("渡灯不灭")), joinLines = true))
        val now = library.content(entry())
        val note = library.marks(book.id).resolve(now).notes.single()
        assertFalse(note.lost)
        assertEquals(quote, text(now, note.chapterIndex, note.blockIndex).substring(note.start, note.end))
    }

    /** 批注文件坏了也能换规则，坏文件原样留着。 */
    @Test
    fun damagedMarksDoNotBlockTheSwitch() {
        val book = shelved()
        val file = library.bookFile(book.id, "marks.json").apply { writeText("{坏了") }
        library.saveRules(entry(), TextRules(joinLines = true))
        assertEquals("{坏了", file.readText())
        assertEquals(12, library.content(entry()).chapters[0].blocks.size)
    }

    /** 刷新来源后开关照旧。 */
    @Test
    fun refreshKeepsTheSwitch() {
        val book = import()
        File(context.cacheDir, "渡灯.txt").appendText("第四章 上岸\n　　他上了岸。\n")
        assertEquals(1, library.refresh(entry()).changed)
        assertTrue(library.rules(book.id).joinLines)
        val content = library.content(entry())
        assertEquals(listOf(12, 12, 12, 1), content.chapters.map { it.blocks.size })
    }

    /** 认不出章名的书按字数分节，接行以后各节的起点都挪了：停在某一节开头的进度、书签要停在原来那个字上，不能只认“第几节”。 */
    @Test
    fun placesAtTheHeadOfASectionStayOnTheirWords() {
        val body = (0 until 900).joinToString("\n") { HardWrapsTest.wrap("　　第${it}夜" + HardWrapsTest.paragraph(it, 90 + it % 40), 70).joinToString("\n") }
        val book = import(content = body).also { library.saveRules(it, TextRules()) }
        val before = library.content(entry())
        assertTrue(before.chapters.size > 12)
        fun ordinal(content: BookContent, chapter: Int, item: Int, char: Int) =
            content.chapters.take(chapter).sumOf { c -> c.blocks.sumOf { it.plainText.length } } +
                content.chapters[chapter].blocks.take((item - 1).coerceAtLeast(0)).sumOf { it.plainText.length } + char
        val title = before.chapters[12].title
        library.saveMarks(book.id, Marks(listOf(Bookmark("b", 12, title, 0, 0, title, 1L))))
        library.saveProgress(book.id, ReadingProgress(12, title, 0, 0, 0))
        val at = ordinal(before, 12, 0, 0)
        for (join in listOf(true, false)) {
            library.saveRules(entry(), TextRules(joinLines = join))
            val now = library.content(entry())
            entry().progress!!.let { assertEquals("进度，接行 $join", at, ordinal(now, it.chapterIndex, it.itemIndex, it.charOffset)) }
            library.marks(book.id).resolve(now).bookmarks.single().let { assertEquals("书签，接行 $join", at, ordinal(now, it.chapterIndex, it.itemIndex, it.charOffset)) }
        }
    }

    /** 书换好了、进度还没换时被杀：进度和正文是一起换上去的，重开还停在原来的字上。 */
    @Test
    fun progressMovesTogetherWithTheText() {
        val same = HardWrapsTest.wrap("　　" + HardWrapsTest.paragraph(1, 90), 70)
        val book = import(content = "第一章 渡口\n" + List(20) { same }.flatten().joinToString("\n")).also { library.saveRules(it, TextRules()) }
        val chapter = library.content(entry()).chapters[0]
        library.saveProgress(book.id, ReadingProgress(0, chapter.title, 10 * same.size + 1, 0, 5, TextAnchors.capture(chapter, 10 * same.size, 5)))
        val root = File(context.filesDir, "books")
        val dead = File(context.cacheDir, "dead").apply { deleteRecursively() }
        library.swaps.onStep = { if (it == "retired") root.copyRecursively(dead) }
        library.saveRules(entry(), TextRules(joinLines = true))
        root.deleteRecursively()
        dead.copyRecursively(root)
        library = Library(context)
        assertEquals(20, library.content(entry()).chapters[0].blocks.size)
        assertEquals(11 to 5, entry().progress!!.let { it.itemIndex to it.charOffset })
    }
}
