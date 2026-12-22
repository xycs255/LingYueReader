package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.HeldIo
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File

/** 导入、生成预览、整理这类要等一会儿的事做完时，读者已经离开发起的那一页：不拽人，说一声。不起界面，直接看返回栈。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class AsyncJumpTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val models = mutableListOf<AppViewModel>()
    private lateinit var library: Library

    /** 后台扣住再走开：不扣的话机器一忙，后台可能抢在读者走开之前就做完了，照直打开（那也是对的，但测的不是它）。 */
    private val io = HeldIo()
    private lateinit var book: BookEntry
    private lateinit var workId: String

    @Before
    fun setUp() {
        File(app.filesDir, "books").deleteRecursively()
        File(app.filesDir, "writing").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        (app as LingYueApp).container = AppContainer(dispatchers = AppDispatchers(io = io))
        library = Library(app)
        book = add("渡灯", "第一章 起\n　　林月推开门。\n第二章 承\n　　沈默在渡口等了一夜。\n")
        val store = WorkStore(File(app.filesDir, "writing"))
        val work = store.create("夜航")
        workId = work.id
        store.saveText(workId, work.chapters.single().id, "老周把灯挂上了城楼。", count = false)
    }

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun file(name: String, text: String): Uri = Uri.fromFile(File(app.cacheDir, "$name.txt").apply { writeText(text) })

    private fun add(name: String, text: String): BookEntry = library.add(library.describe(listOf(file(name, text))), null)

    private fun until(what: String, condition: () -> Boolean) = waitUntil(what, pumpMain = true, condition = condition)

    private fun start(): AppViewModel = AppViewModel(app).also { vm ->
        models += vm
        until("书架和作品读出来") { vm.shelf.loaded.value && vm.writing.loaded.value }
    }

    @Test
    fun aFileOpenedFromOutsideDoesNotPullTheReaderAwayFromAnotherPage() {
        val vm = start()
        io.hold()
        vm.imports.openExternal(listOf(file("新书", "第一章 起\n　　顾长风连夜出城。\n")))
        // 还在导入，读者已经点进了别的页。
        vm.open(Screen.Theme)
        io.letGo()
        until("导入完说一声") { vm.messages.last.value.orEmpty().contains("《新书》已在书架上") }
        assertEquals(listOf(Screen.Shelf, Screen.Theme), vm.stack.value)
        assertEquals(2, vm.shelf.books.value.size)
        assertFalse(vm.busy.value)
        // 没走开的照旧直接打开。
        vm.back()
        vm.imports.openExternal(listOf(file("又一本", "第一章 起\n　　老周点了灯。\n")))
        until("直接打开") { vm.stack.value.lastOrNull() is Screen.Reader }
        assertEquals(2, vm.stack.value.size)
    }

    @Test
    fun aFinishedPreviewDoesNotOpenOverAnotherPage() {
        val vm = start()
        vm.open(Screen.Work(workId))
        io.hold()
        vm.writingFiles.preview(workId, null, listen = true)
        vm.back()
        io.letGo()
        until("做好了说一声") { vm.messages.last.value.orEmpty().contains("《夜航》做好了") && !vm.busy.value }
        assertEquals(listOf(Screen.Shelf), vm.stack.value)
        assertNull("走开了就不出声", com.xycs.lingyuereader.tts.ReadAloud.state.value)
    }

    @Test
    fun savedRulesOnlyCloseThePageThatSavedThem() {
        val vm = start()
        vm.open(Screen.BookRules(book.id))
        val rules = library.rules(book.id)
        io.hold()
        vm.rules.save(vm.shelf.books.value.single(), rules)
        // 退出去又进来：是新的一页，不能被上一次保存关掉。
        vm.back()
        vm.open(Screen.BookRules(book.id))
        io.letGo()
        until("存好") { vm.messages.last.value.orEmpty().contains("重新整理") && !vm.busy.value }
        assertEquals(listOf(Screen.Shelf, Screen.BookRules(book.id)), vm.stack.value)
        vm.rules.save(vm.shelf.books.value.single(), rules)
        until("还在这一页：存好就返回") { vm.stack.value.size == 1 }
    }

    @Test
    fun aReaderOnItsWayOutCannotReplaceThePageOnTop() {
        val vm = start()
        vm.open(Screen.Reader(book.id))
        vm.back()
        vm.open(Screen.Theme)
        // 正在退场的阅读页跟着听书换章。
        vm.replaceTop(Screen.Reader(book.id, 1))
        assertEquals(listOf(Screen.Shelf, Screen.Theme), vm.stack.value)
    }
}
