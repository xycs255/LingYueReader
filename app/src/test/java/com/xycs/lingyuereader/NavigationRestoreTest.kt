package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File

/**
 * 进程被系统杀掉再回来（新的 ViewModel 拿到旧的保存状态）：
 * 不起界面，直接看返回栈。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class NavigationRestoreTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val models = mutableListOf<AppViewModel>()
    private lateinit var library: Library
    private lateinit var store: WorkStore
    private lateinit var book: BookEntry
    private lateinit var workId: String
    private lateinit var chapterId: String

    @Before
    fun setUp() {
        File(app.filesDir, "books").deleteRecursively()
        File(app.filesDir, "writing").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        library = Library(app)
        book = add("渡灯", "第一章 起\n　　林月推开门。\n第二章 承\n　　沈默在渡口等了一夜。\n")
        store = WorkStore(File(app.filesDir, "writing"))
        val work = store.create("夜航")
        workId = work.id
        chapterId = work.chapters.single().id
        store.saveText(workId, chapterId, "老周把灯挂上了城楼。", count = false)
    }

    @After
    fun tearDown() {
        models.forEach { it.viewModelScope.cancel() }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun file(name: String, text: String): Uri = Uri.fromFile(File(app.cacheDir, "$name.txt").apply { writeText(text) })

    private fun add(name: String, text: String): BookEntry = library.add(library.describe(listOf(file(name, text))), null)

    private fun until(what: String, condition: () -> Boolean) = waitUntil(what, pumpMain = true, condition = condition)

    private fun start(saved: SavedStateHandle = SavedStateHandle()): AppViewModel = AppViewModel(app, saved).also { vm ->
        models += vm
        until("书架和作品读出来") { vm.shelf.loaded.value && vm.writing.loaded.value }
    }

    /** 系统杀掉进程：[vm] 的保存状态写出来，交给新的一个。 */
    private fun killed(saved: SavedStateHandle, vm: AppViewModel): SavedStateHandle {
        val bundle = saved.savedStateProvider().saveState()
        vm.viewModelScope.cancel()
        // 像真的跨进程那样走一遍序列化。
        val parcel = android.os.Parcel.obtain()
        val copy = try {
            parcel.writeBundle(bundle)
            assertTrue("存档只有几百字节，实际 ${parcel.dataSize()}", parcel.dataSize() < 4_000)
            parcel.setDataPosition(0)
            parcel.readBundle(javaClass.classLoader)
        } finally {
            parcel.recycle()
        }
        return SavedStateHandle.createHandle(copy, null)
    }

    @Test
    fun comesBackToTheSamePagesAndTab() {
        val saved = SavedStateHandle()
        val vm = start(saved)
        vm.selectTab(HomeTab.Write)
        vm.open(Screen.Work(workId))
        vm.open(Screen.Editor(workId, chapterId, check = true))
        val back = start(killed(saved, vm))
        assertEquals(HomeTab.Write, back.homeTab.value)
        assertEquals(listOf(Screen.Shelf, Screen.Work(workId), Screen.Editor(workId, chapterId)), back.stack.value)
        assertEquals("各页的 id 不变，界面替它们存着的滚动位置才认得", vm.pages.value.map { it.id }, back.pages.value.map { it.id })
        // 没存过状态的是全新启动。
        assertEquals(listOf(Screen.Shelf), start().stack.value)
    }

    @Test
    fun theReaderReopensTheBookAtTheSavedProgress() {
        val saved = SavedStateHandle()
        val vm = start(saved)
        vm.open(Screen.Reader(book.id, 0, 0, highlight = true))
        vm.reading.ensureLoaded(book.id)
        until("书打开") { vm.reading.book.value?.entry?.id == book.id }
        vm.reading.saveProgress(1, 1, 0, 3)
        until("进度存下") { library.list().single().progress?.chapterIndex == 1 }
        val back = start(killed(saved, vm))
        // 阅读页一进来就要书，那时书架还没读出来：读出来以后接着打开。
        until("回来以后书自己打开") { back.reading.book.value?.entry?.id == book.id }
        val reader = back.stack.value.last() as Screen.Reader
        assertEquals("不回到当初跳去的那一章，也不再亮一下", listOf(null, null, false), listOf(reader.chapterIndex, reader.blockIndex, reader.highlight))
        assertEquals(1, back.reading.book.value!!.entry.progress!!.chapterIndex)
        assertEquals(1, back.shelf.books.value.size)
    }

    @Test
    fun pagesWhoseBookWorkOrDocumentIsGoneAreClosed() {
        val doc = store.addPackDoc(workId, PackKind.RULES, "规则")
        val kept = store.addPackDoc(workId, PackKind.OUTLINE, "总纲")
        val other = add("旧书", "第一章 起\n　　杜娘抬头看他。\n")
        val gone = store.create("废稿")
        val extra = store.addChapter(workId, store.get(workId)!!.volumes.single().id, "第二章")!!.second
        val saved = SavedStateHandle()
        val vm = start(saved)
        listOf(
            Screen.Detail(other.id), Screen.Detail(book.id), Screen.CatalogBrowse("没有的书源"), Screen.Work(gone.id), Screen.WorkPack(workId),
            Screen.PackDoc(workId, doc.id), Screen.PackDoc(workId, kept.id), Screen.WorkHistory(workId, "", doc.id), Screen.Editor(workId, extra.id), Screen.Reader(other.id),
        ).forEach(vm::open)
        val state = killed(saved, vm)
        library.remove(other.id)
        store.delete(gone.id)
        store.deletePackDoc(workId, doc.id)
        store.deleteChapter(workId, extra.id)
        val back = start(state)
        val expected = listOf(Screen.Shelf, Screen.Detail(book.id), Screen.WorkPack(workId), Screen.PackDoc(workId, kept.id))
        until("没了的页都收起：${back.stack.value}") { back.stack.value == expected }
    }

    @Test
    fun theNewBookWizardFallsBackToTheWorkItHasMade() {
        val saved = SavedStateHandle()
        val vm = start(saved)
        vm.selectTab(HomeTab.Write)
        vm.newBook.start()
        vm.open(Screen.NewBook)
        assertEquals("第一步还没过，什么都没建：回写作页", listOf(Screen.Shelf), start(killed(saved, vm)).stack.value)

        val again = SavedStateHandle()
        val vm2 = start(again)
        vm2.newBook.start("新书")
        vm2.open(Screen.NewBook)
        vm2.newBook.submitBrief()
        until("作品建好") { vm2.newBook.state.value?.workId != null }
        val made = vm2.newBook.state.value!!.workId!!
        assertEquals(listOf(Screen.Shelf, Screen.Work(made)), start(killed(again, vm2)).stack.value)
    }

    @Test
    fun aSearchIsRunAgain() {
        val saved = SavedStateHandle()
        val vm = start(saved)
        vm.openShelfSearch("渡口")
        val page = vm.stack.value.last() as Screen.Search
        until("搜完") { vm.searches.on(page).state.value.shown.let { it.total == 1 && !it.running } }
        vm.searches.on(page).submit("林月")
        val back = start(killed(saved, vm))
        val now = back.stack.value.last() as Screen.Search
        until("回来照最后搜的词重搜") { back.searches.on(now).state.value.shown.let { it.query == "林月" && it.found == 1 && !it.running } }
    }

    @Test
    fun damagedStateStartsAtHome() {
        val bundle = android.os.Bundle().apply { putString("stack", "{坏的") }
        val vm = start(SavedStateHandle(mapOf("stack" to bundle)))
        assertEquals(listOf(Screen.Shelf), vm.stack.value)
        assertEquals(HomeTab.Shelf, vm.homeTab.value)
    }
}
