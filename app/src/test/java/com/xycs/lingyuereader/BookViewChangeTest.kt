package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiTranslate
import com.xycs.lingyuereader.ai.Translations
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.ChineseConvert
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.SharedLibrary
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.testing.HeldIo
import com.xycs.lingyuereader.testing.waitUntil
import com.xycs.lingyuereader.tts.ReadAloud
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * 切繁简、开关译文：同一份原文换个样子显示。好了才换上，途中旧的照样显示、照样能读能记；
 * 原文没变，进度、批注的章、段、字都接着用。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class BookViewChangeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val io = HeldIo()
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    /** 打开书以后显示过的每一份：空的（转圈）记成 null，正文记第一章第一段。 */
    private val shown = mutableListOf<String?>()
    private lateinit var vm: AppViewModel

    @Before
    fun setUp() {
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        ReadAloud.resetForTest()
        (app as LingYueApp).container = AppContainer(dispatchers = AppDispatchers(io = io))
    }

    @After
    fun tearDown() {
        io.letGo()
        scope.cancel()
        ReadAloud.stop()
        ReadAloud.resetForTest()
    }

    private fun wait(what: String, condition: () -> Boolean) = waitUntil(what, pumpMain = true, condition = condition)

    private fun add(name: String, text: String): BookEntry {
        val library = SharedLibrary.get(app)
        val file = File(app.cacheDir, "$name.txt").apply { writeText(text) }
        return library.add(library.describe(listOf(Uri.fromFile(file))), null)
    }

    /** 先把书都加好，第一次打开时才起应用。 */
    private fun open(entry: BookEntry) {
        if (!::vm.isInitialized) vm = AppViewModel(app)
        wait("书架上有这本") { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        wait("书打开") { vm.reading.book.value?.entry?.id == entry.id }
    }

    private fun lamp() = add("渡灯", "第一章 柳岸\n　　沈默撑着船，头发湿了。\n　　老周后来才到。\n第二章 渡口\n　　林月提着灯。\n　　她找到掉落的头发。\n")

    private fun text(chapter: Int, block: Int) = vm.reading.book.value!!.content.chapters[chapter].blocks[block].displayText!!

    private fun watch() {
        scope.launch { vm.reading.book.collect { book -> shown += book?.content?.chapters?.get(0)?.blocks?.firstNotNullOf { it.displayText } } }
    }

    private fun convert(mode: ChineseConvert) = vm.settings.update { it.copy(chineseConvert = mode) }

    @Test
    fun theOldTextStaysUntilTheNewOneIsReadyAndNothingDoneMeanwhileIsLost() {
        val entry = lamp()
        open(entry)
        watch()
        val old = vm.reading.book.value!!
        io.hold()
        convert(ChineseConvert.TO_TRADITIONAL)
        wait("正在换") { io.waiting > 0 }
        assertEquals("还没好：旧正文照样显示", old, vm.reading.book.value)

        // 途中接着读、划线、加书签、选着字。
        val block = vm.reading.book.value!!.content.chapters[1].blocks.indexOfFirst { it.displayText.orEmpty().contains("掉落") }
        val at = text(1, block).indexOf("头发")
        vm.reading.saveProgress(1, block + 1, 0, at)
        vm.marks.addNote(1, block, at, at + 2, "", MarkColor.entries.first())
        vm.marks.toggleBookmark(1, block, at)
        vm.words.pressText(1, block, at)
        assertNotNull(vm.words.selection.value)

        io.letGo()
        wait("换成繁体") { text(1, block).contains("掉落的頭髮") }
        assertTrue("没有空白过", null !in shown)
        val progress = vm.reading.book.value!!.entry.progress!!
        assertEquals(listOf(1, block + 1, at), listOf(progress.chapterIndex, progress.itemIndex, progress.charOffset))
        assertTrue("锚点取自原文", progress.anchor.text.contains("头发"))
        assertEquals("头发", vm.marks.all.value.notes.single().quote)
        assertEquals(at, vm.marks.all.value.bookmarks.single().charOffset)
        // 选区照旧不带到换好的正文上。
        assertNull(vm.words.selection.value)
        val library = SharedLibrary.get(app)
        wait("都写进了书里") { library.marks(entry.id).let { it.notes.size == 1 && it.bookmarks.size == 1 } && library.list().single().progress?.chapterIndex == 1 }
    }

    @Test
    fun switchingAgainBeforeItIsReadyShowsOnlyTheLastChoice() {
        // 繁简都有的一本：转成哪边，两边的字都看得出来。
        open(add("夜航", "第一章 起\n　　頭髮和头发。\n第二章 承\n　　林月上了船。\n"))
        watch()
        io.hold()
        convert(ChineseConvert.TO_TRADITIONAL)
        wait("第一次在换") { io.waiting > 0 }
        convert(ChineseConvert.TO_SIMPLIFIED)
        wait("第二次在换") { io.waiting > 1 }
        io.letGo(newestFirst = true)
        wait("换成简体") { shown.last().orEmpty().contains("头发和头发") }
        wait("后台都做完") { AppContainer.of(app).dispatchers.idle }
        assertEquals("先切的那次没有换上来", listOf("頭髮和头发。", "头发和头发。"), shown.map { it?.trim() })
        // 切回原样同样不空白。
        convert(ChineseConvert.NONE)
        wait("换回原文") { shown.last().orEmpty().contains("頭髮和头发") }
        assertTrue(null !in shown)
    }

    @Test
    fun leavingForAnotherBookDropsTheChangeAndComingBackShowsTheNewScript() {
        val first = lamp()
        val second = add("夜渡", "第一章 起\n　　杜娘的头发白了。\n第二章 承\n　　顾长风上了船。\n")
        open(first)
        io.hold()
        convert(ChineseConvert.TO_TRADITIONAL)
        wait("正在换") { io.waiting > 0 }
        vm.reading.ensureLoaded(second.id)
        assertNull("换了一本：不留着上一本的正文", vm.reading.book.value)
        io.letGo(newestFirst = true)
        wait("打开的是第二本") { vm.reading.book.value?.entry?.id == second.id }
        wait("后台都做完") { AppContainer.of(app).dispatchers.idle }
        assertEquals(second.id, vm.reading.book.value?.entry?.id)
        assertTrue(text(0, 0), text(0, 0).contains("頭髮"))
        open(first)
        assertTrue(text(0, 0), text(0, 0).contains("頭髮"))
    }

    @Test
    fun listeningGoesOnAndItsPlaceIsKept() {
        open(lamp())
        val source = vm.reading.book.value!!.sourceContent
        vm.voices.start(1, 1, 0, startPaused = true)
        wait("听书准备好") { ReadAloud.state.value?.current != null }
        watch()
        io.hold()
        convert(ChineseConvert.TO_TRADITIONAL)
        wait("正在换") { io.waiting > 0 }
        ReadAloud.pause()
        wait("听到的位置存下") { vm.reading.book.value?.entry?.progress?.chapterIndex == 1 }
        io.letGo()
        wait("换成繁体") { shown.last().orEmpty().contains("頭髮") }
        assertTrue(null !in shown)
        assertEquals(1, vm.reading.book.value!!.entry.progress!!.chapterIndex)
        assertEquals("听书没停", vm.reading.book.value!!.entry.id, ReadAloud.state.value?.bookId)
        assertTrue("原文还是那一份", source === vm.reading.book.value!!.sourceContent)
    }

    @Test
    fun showingOrHidingTranslationsKeepsTheTextToo() {
        val entry = lamp()
        val library = SharedLibrary.get(app)
        val chapter = library.content(entry).chapters[0]
        val block = chapter.blocks.indexOfFirst { it.displayText.orEmpty().contains("沈默") }
        AiTranslate.write(library.bookFile(entry.id, AiTranslate.FILE), Translations(show = false, chapters = mapOf(0 to (chapter.title to mapOf(block to "Shen Mo poled the boat.")))))
        open(entry)
        val plain = text(0, block)
        fun inline() = vm.reading.book.value!!.content.chapters[0].blocks[block].toString()
        watch()
        vm.translation.setShown(true)
        wait("译文出来") { inline().contains("Shen Mo") }
        vm.translation.setShown(false)
        wait("译文收起") { !inline().contains("Shen Mo") }
        assertEquals(plain, text(0, block))
        assertTrue("没有空白过", null !in shown)
    }
}
