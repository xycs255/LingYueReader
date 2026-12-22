package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiStore
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.data.HardWrapsTest
import com.xycs.lingyuereader.data.TextRules
import com.xycs.lingyuereader.data.ReplaceRule
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.backup
import com.xycs.lingyuereader.data.SharedLibrary
import com.xycs.lingyuereader.data.ChineseConvert
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.testing.FakeAiTransport
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class AppViewModelTest {
    private fun waitUntilReady(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition() && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("等待阅读数据加载超时", condition())
    }

    private fun assertBookmarkSurvivesScriptSwitchAndFreshViewModel(
        title: String,
        paragraph: String,
        sourceWord: String,
        convertedWord: String,
        mode: ChineseConvert,
    ) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        val library = Library(app)
        val source = File(app.cacheDir, "conversion-book.txt").apply { writeText("$title\n　　$paragraph\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val sourceChapter = library.content(entry).chapters.single()
        val block = sourceChapter.blocks.indexOfFirst { it.displayText?.contains(sourceWord) == true }
        assertTrue(block >= 0)
        val char = sourceChapter.blocks[block].displayText!!.indexOf(sourceWord)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }

        vm.settings.update { it.copy(chineseConvert = mode) }
        waitUntilReady { vm.reading.book.value?.content?.chapters?.single()?.blocks?.any { block ->
            block.displayText?.contains(convertedWord) == true
        } == true }
        vm.marks.toggleBookmark(0, block, char)
        val marksFile = library.bookFile(entry.id, "marks.json")
        waitUntilReady { marksFile.isFile && runCatching { Marks.fromJson(JSONObject(marksFile.readText())).bookmarks.size }.getOrDefault(0) == 1 }
        val persisted = Marks.fromJson(JSONObject(marksFile.readText())).bookmarks.single()
        assertEquals(title, persisted.chapterTitle)
        assertEquals(char, persisted.charOffset)
        assertTrue(persisted.anchor.text.contains(sourceWord))

        // 新 ViewModel 相当于重新启动后从磁盘加载书架、设置与书签。
        val restartedInConvertedMode = AppViewModel(app)
        waitUntilReady { restartedInConvertedMode.shelf.books.value.any { it.id == entry.id } }
        restartedInConvertedMode.reading.ensureLoaded(entry.id)
        waitUntilReady { restartedInConvertedMode.reading.book.value?.entry?.id == entry.id }
        assertFalse(restartedInConvertedMode.marks.all.value.bookmarks.single().lost)
        assertEquals(char, restartedInConvertedMode.marks.all.value.bookmarks.single().charOffset)

        vm.settings.update { it.copy(chineseConvert = ChineseConvert.NONE) }
        waitUntilReady { vm.reading.book.value?.content?.chapters?.single()?.title == title }
        assertFalse(vm.marks.all.value.bookmarks.single().lost)
        assertEquals(char, vm.marks.all.value.bookmarks.single().charOffset)
        val restartedInOriginalMode = AppViewModel(app)
        waitUntilReady { restartedInOriginalMode.shelf.books.value.any { it.id == entry.id } }
        restartedInOriginalMode.reading.ensureLoaded(entry.id)
        waitUntilReady { restartedInOriginalMode.reading.book.value?.entry?.id == entry.id }
        assertFalse(restartedInOriginalMode.marks.all.value.bookmarks.single().lost)
        assertEquals(char, restartedInOriginalMode.marks.all.value.bookmarks.single().charOffset)
    }

    @Test
    fun simplifiedBookmarkCreatedInTraditionalViewSurvivesReturnAndRestart() =
        assertBookmarkSurvivesScriptSwitchAndFreshViewModel(
            "第一章 开端", "她的头发很长，后来皇后也来了。", "头发", "頭髮", ChineseConvert.TO_TRADITIONAL,
        )

    @Test
    fun traditionalBookmarkCreatedInSimplifiedViewSurvivesReturnAndRestart() =
        assertBookmarkSurvivesScriptSwitchAndFreshViewModel(
            "第一章 開端", "她的頭髮很長，後來皇后也來了。", "頭髮", "头发", ChineseConvert.TO_SIMPLIFIED,
        )

    @Test
    fun manualBackupLeavesTheChosenTargetUntouchedWhenARequiredSourceIsMissing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        val library = Library(app)
        val source = File(app.cacheDir, "manual-backup-source.txt").apply { writeText("第一章 起\n　　正文。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        assertTrue(library.bookFile(entry.id, entry.sources.single().file).delete())
        val target = File(app.cacheDir, "manual-backup-target.zip").apply { writeText("原有目标内容") }
        val original = target.readBytes()

        val vm = AppViewModel(app)
        vm.backups.backup(Uri.fromFile(target))
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while ((vm.messages.last.value == null || vm.busy.value) && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(vm.messages.last.value.orEmpty().contains("备份失败"))
        assertFalse(vm.busy.value)
        assertArrayEquals(original, target.readBytes())
        assertTrue(app.cacheDir.listFiles().orEmpty().none { it.name.startsWith("manual-backup-") && it.name.endsWith(".zip") && it != target })
    }

    @Test
    fun malformedBackupSettingsLeaveRestoredBooksVisibleAndReleaseBusyState() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        val library = Library(app)
        val source = File(app.cacheDir, "viewmodel-restore.txt").apply {
            writeText("第一章 起\n　　可以继续阅读的正文。\n")
        }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val backup = ByteArrayOutputStream()
        library.backup(backup, JSONObject().put("fontSize", JSONObject().put("s", "invalid")))
        library.remove(entry.id)

        val file = File(app.cacheDir, "viewmodel-restore.zip").apply { writeBytes(backup.toByteArray()) }
        val vm = AppViewModel(app)
        vm.backups.restore(Uri.fromFile(file))

        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while ((vm.messages.last.value == null || vm.busy.value) && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(vm.messages.last.value.orEmpty().contains("但附加数据恢复失败"))
        assertFalse(vm.busy.value)
        assertEquals(entry.id, vm.shelf.books.value.single().id)
        assertEquals(ReaderSettings().fontSize, Prefs(app).settings().fontSize, 0f)
    }

    /** 索引里一条记录坏了：其余的书照常显示，写书架被拒绝时提示，不崩溃，也不改写索引。 */
    @Test
    fun damagedIndexEntryKeepsOtherBooksAndFailedWritesDoNotCrash() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        val library = Library(app)
        val good = library.add(library.describe(listOf(Uri.fromFile(File(app.cacheDir, "好书.txt").apply { writeText("第一章 起\n　　正文。\n") }))), null)
        val bad = library.add(library.describe(listOf(Uri.fromFile(File(app.cacheDir, "坏记录.txt").apply { writeText("第一章 起\n　　另一本。\n") }))), null)
        val index = File(app.filesDir, "books/index.json")
        val array = org.json.JSONArray(index.readText())
        for (i in 0 until array.length()) {
            if (array.getJSONObject(i).getString("id") == bad.id) array.getJSONObject(i).put("sources", "已损坏")
        }
        index.writeText(array.toString())
        val damagedIndex = index.readBytes()

        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.isNotEmpty() }
        assertEquals(listOf(good.id), vm.shelf.books.value.map { it.id })
        assertTrue(vm.messages.last.value.orEmpty().contains("读不出"))
        vm.messages.clearLast()

        vm.reading.ensureLoaded(good.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == good.id }
        // 进度单独存在这本书的 progress.json：索引里有坏记录也存得下，索引不动。
        vm.reading.saveProgress(0, 1, 0, 1)
        waitUntilReady { library.list().single().progress?.charOffset == 1 }
        assertEquals(null, vm.messages.last.value)
        // 改书架索引的写入（这里是分组）被拒绝：提示，不崩溃。
        vm.shelf.setGroups(vm.shelf.books.value.single(), listOf("在读"))
        waitUntilReady { vm.messages.last.value.orEmpty().contains("保存分组失败") }
        // 同一种失败只提示一次。
        vm.messages.clearLast()
        vm.shelf.setGroups(vm.shelf.books.value.single(), listOf("想读"))
        Thread.sleep(200)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(null, vm.messages.last.value)
        assertArrayEquals(damagedIndex, index.readBytes())
    }

    /** 从文件管理器打开已导入过、之后又改过的同一个文件：打开书架上那本并提示可刷新，不再报“已在书架上”。 */
    @Test
    fun openingAChangedSourceFileOpensTheBookOnTheShelf() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        val library = Library(app)
        val file = File(app.cacheDir, "追更.txt").apply { writeText("第一章 起\n　　正文。\n") }
        val uri = Uri.fromFile(file)
        val entry = library.add(library.describe(listOf(uri)), null)
        file.writeText("第一章 起\n　　正文。\n第二章 续\n　　作者追更了。\n")

        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.imports.openExternal(listOf(uri))
        waitUntilReady { (vm.stack.value.lastOrNull() as? Screen.Reader)?.bookId == entry.id }
        assertTrue(vm.messages.last.value.orEmpty().contains("原文件有改动"))
        assertEquals(1, vm.shelf.books.value.size)
    }

    /** 改了对所有书生效的规则：正打开着的书马上换成新的正文，书架上的章数跟着变；不用它的书不动。 */
    @Test
    fun savingGlobalRulesReloadsTheOpenBook() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "渡灯.txt").apply { writeText("第一章 渡口\n　　广告。\n第二章 过河\n　　林月来了。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }

        var saved = false
        vm.rules.saveGlobal(listOf(ReplaceRule("广告。"))) { saved = true }
        waitUntilReady { saved && vm.reading.book.value?.content?.chapters?.size == 1 }
        waitUntilReady { vm.shelf.books.value.single().chapterCount == 1 }
        assertTrue(vm.messages.last.value.orEmpty().contains("各书下次打开时重新整理"))

        library.saveRules(library.list().single(), TextRules(skipGlobal = true))
        val open = vm.reading.book.value
        vm.rules.saveGlobal(emptyList()) { saved = false }
        waitUntilReady { !saved && !vm.busy.value }
        assertTrue(open === vm.reading.book.value)
    }

    /** 导入时认出定宽折断的旧式 TXT：接好，并说一声在哪里关。 */
    @Test
    fun importingAHardWrappedTextSaysItWasJoined() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val vm = AppViewModel(app)
        val body = (0 until 20).joinToString("\n") { HardWrapsTest.wrap("　　" + HardWrapsTest.paragraph(it, 120), 70).joinToString("\n") }
        val source = File(app.cacheDir, "旧书.txt").apply { writeText("第一章 渡口\n$body\n") }
        vm.imports.importBooks(listOf(Library.Picked(Uri.fromFile(source), "旧书.txt")), merge = false, title = null)
        waitUntilReady { vm.messages.last.value.orEmpty().contains("已加入 1 本书") }
        assertEquals("已加入 1 本书，折断的行已接回成段（可在“净化与分章”里关掉）", vm.messages.last.value)
    }

    @Test
    fun readerRebuiltAfterLandingStartsFromProgressNotTheJumpTarget() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "landing.txt").apply { writeText("第一章 起\n　　一。\n第二章 承\n　　二。\n　　三。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }

        // 翻进第二章：栈顶记的是“第二章开头”。在那里读了一阵、存过进度之后，重建阅读页要用进度。
        val jump = Screen.Reader(entry.id, 1, null)
        vm.open(jump)
        assertFalse(vm.reading.landedOn(jump))
        vm.reading.saveProgress(1, 2, 0, 0)
        assertTrue(vm.reading.landedOn(jump))
        // 再跳一次同样的目标是新的一页：还没到达。
        val again = Screen.Reader(entry.id, 1, null)
        assertFalse(again == jump)
        assertFalse(vm.reading.landedOn(again))
    }

    @Test
    fun bookSearchJumpsToTheExactOccurrenceAndClearsCancelledResults() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "search-offset.txt").apply { writeText("第一章 起\n　　前文目标。后文目标。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
        vm.open(Screen.Reader(entry.id))
        val page = Screen.Search(entry.id)
        vm.open(page)
        val search = vm.searches.on(page)
        search.submit("目标")
        assertEquals("目标", search.state.value.shown.query)
        // 短查询可能在下一条断言前完成；只验证最终结果，不依赖后台调度时序。
        waitUntilReady { !search.state.value.shown.running && search.state.value.shown.found == 2 }
        val second = search.state.value.shown.books.single().hits[1]
        val paragraph = vm.reading.book.value!!.content.chapters[second.chapterIndex].blocks[second.blockIndex].displayText!!
        assertEquals(paragraph.indexOf("目标", paragraph.indexOf("目标") + 1), second.charOffset)

        search.submit("这段文字不存在")
        waitUntilReady { !search.state.value.shown.running }
        assertEquals(0, search.state.value.shown.found)
        assertEquals(null, search.state.value.shown.error)

        search.submit("目标")
        search.submit("")
        Thread.sleep(100)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals("", search.state.value.shown.query)
        assertFalse(search.state.value.shown.running)
        assertEquals(0, search.state.value.shown.found)

        vm.openHit(page, vm.shelf.books.value.single(), second)
        assertEquals(second.charOffset, (vm.stack.value.last() as Screen.Reader).char)
    }

    /**
     * 从阅读页进搜索、切到书架：点别的书叠在结果上面打开，返回先回到结果（词、范围、结果都在），再返回还是原来那本；
     * 点中的恰好是正在读的这本，就和在“本书”里点一样，就地跳过去、记下“回到刚才”。
     */
    @Test
    fun shelfHitsOpenOtherBooksOnTopButJumpInPlaceInTheBookBeingRead() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        fun add(name: String, text: String) =
            library.add(library.describe(listOf(Uri.fromFile(File(app.cacheDir, "$name.txt").apply { writeText(text) }))), null)
        val reading = add("渡灯", "第一章 柳岸\n　　沈默撑船。\n第二章 渡口\n　　林月提着灯。\n第三章 夜航\n　　船过了桥。\n")
        val other = add("夜渡", "第一章 起\n　　老周点灯。\n")
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.size == 2 }
        vm.reading.ensureLoaded(reading.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == reading.id }
        // 原来是跳到第三章开始读的，到了以后存过进度。
        val reader = Screen.Reader(reading.id, 2)
        vm.open(reader)
        vm.reading.saveProgress(2, 1, 0, 0)
        val page = Screen.Search(reading.id)
        vm.open(page)
        val search = vm.searches.on(page)
        search.submit("灯")
        search.select(SearchScope.Shelf, "灯")
        waitUntilReady { SearchScope.entries.none { search.state.value.of(it).running } }
        val results = search.state.value
        val hits = results.shown.books.associateBy { it.entry.id }
        assertEquals(setOf(reading.id, other.id), hits.keys)

        vm.openHit(page, hits.getValue(other.id).entry, hits.getValue(other.id).hits.single())
        assertEquals(listOf(Screen.Shelf, reader, page), vm.stack.value.dropLast(1))
        assertEquals(other.id, (vm.stack.value.last() as Screen.Reader).bookId)
        assertNull("那本没读过，没有“刚才”可回", vm.reading.returnPoint.value)
        vm.reading.ensureLoaded(other.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == other.id }
        vm.reading.saveProgress(0, 1, 0, 0)

        vm.back()
        assertEquals(page, vm.stack.value.last())
        assertTrue("还是原来那一页搜索", vm.searches.on(page) === search)
        assertEquals(results, search.state.value)
        assertTrue("下面原来那本照旧从进度读起，不跳回当初的跳转目标", vm.reading.landedOn(reader))

        // 打开着的已经是另一本，点原来那本仍记得搜索前读到哪。
        vm.openHit(page, hits.getValue(reading.id).entry, hits.getValue(reading.id).hits.single())
        val landed = vm.stack.value.last() as Screen.Reader
        assertEquals("搜索页和原来的阅读页都换掉", listOf(Screen.Shelf, landed), vm.stack.value)
        assertEquals(reading.id to 1, landed.bookId to landed.chapterIndex)
        assertEquals(reading.id to 2, vm.reading.returnPoint.value?.let { it.bookId to it.chapterIndex })
    }

    /** 选着字离开这本书：选区是按章号、段号记的，不能落到下一本书的同一段上。 */
    @Test
    fun selectionDoesNotFollowIntoAnotherBook() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        fun add(name: String, text: String) =
            library.add(library.describe(listOf(Uri.fromFile(File(app.cacheDir, "$name.txt").apply { writeText(text) }))), null)
        val first = add("渡灯", "第一章 柳岸\n　　沈默撑着船，船头挂着一盏灯。\n第二章 渡口\n　　林月提着灯。\n")
        val second = add("夜渡", "第一章 起\n　　老周点灯，杜娘煮了一壶茶。\n第二章 承\n　　顾长风上了船。\n")
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.size == 2 }
        vm.reading.ensureLoaded(first.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == first.id }
        vm.words.pressText(0, 0, 0)
        vm.words.dragText(0, 6)
        vm.words.releaseText()
        waitUntilReady { vm.words.selection.value?.dragging == false }
        vm.reading.ensureLoaded(second.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == second.id }
        assertNull(vm.words.selection.value)
        assertNull(vm.words.lookup.value)
    }

    /** 移除一本书：它还在一批批翻译的停下，不再发请求花钱，也不把译文写回已经删掉的目录。 */
    @Test
    fun removingABookStopsItsTranslation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val secondBatch = CountDownLatch(1)
        val ai = FakeAiTransport({ "[[1]] a\n[[2]] b" }, beforePiece = { request, _ -> if ("丙" in request.body) secondBatch.await(15, TimeUnit.SECONDS) })
        (app as LingYueApp).container = AppContainer(aiTransport = ai)
        AiStore(app).save(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:9/v1", model = "chat"))
        val library = Library(app)
        // 六段，每段一千来字：两段一批，共三批。
        val text = "第一章 起\n" + listOf("甲", "乙", "丙", "丁", "戊", "己").joinToString("") { "　　$it，" + "夜".repeat(1000) + "。\n" }
        val entry = library.add(library.describe(listOf(Uri.fromFile(File(app.cacheDir, "长夜.txt").apply { writeText(text) }))), null)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.size == 1 }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
        vm.translation.translate(0, TranslateTarget.ENGLISH)
        waitUntilReady { ai.requests.size == 2 }

        vm.shelf.remove(entry)
        waitUntilReady { vm.shelf.books.value.isEmpty() && vm.reading.book.value == null }
        assertNull(vm.translation.state.value.running)
        secondBatch.countDown()
        repeat(30) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEquals("第三批不再发", 2, ai.requests.size)
        assertFalse("删掉的目录没有写回来", File(app.filesDir, "books/${entry.id}").exists())
    }

    /** 从书架搜索的结果打开读到一半的别的书：命中处会存成新进度，原来读到的地方记进“回到刚才”；返回后不带到别的书里。 */
    @Test
    fun shelfHitInAHalfReadBookCanGoBackToWhereItWasRead() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        fun add(name: String, text: String) =
            library.add(library.describe(listOf(Uri.fromFile(File(app.cacheDir, "$name.txt").apply { writeText(text) }))), null)
        val reading = add("渡灯", "第一章 柳岸\n　　沈默撑船。\n")
        val half = add("夜渡", "第一章 起\n　　老周点灯。\n第二章 承\n　　杜娘煮茶。\n　　顾长风在门外听雨。\n")
        val chapter = library.content(half).chapters[1]
        val block = chapter.blocks.indexOfFirst { it.displayText?.contains("听雨") == true }
        val char = chapter.blocks[block].displayText!!.indexOf("听雨")
        // 存进度以后书重新分过章：存着的章号已经不对，靠章名和原文找回。
        library.saveProgress(half.id, ReadingProgress(0, chapter.title, block + 1, 0, char, TextAnchors.capture(chapter, block, char)))
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.size == 2 }
        vm.reading.ensureLoaded(reading.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == reading.id }
        val reader = Screen.Reader(reading.id)
        vm.open(reader)
        vm.reading.saveProgress(0, 1, 0, 0)
        // 正在读的这本自己也有一个“回到刚才”，打开别的书时该换掉。
        vm.reading.markJump(ReturnPoint(reading.id, 0, 0, 0, 0, "第一章 柳岸"))
        val page = Screen.Search(reading.id)
        vm.open(page)
        val search = vm.searches.on(page)
        search.select(SearchScope.Shelf, "点灯")
        waitUntilReady { !search.state.value.shown.running }
        val book = search.state.value.shown.books.single()

        vm.openHit(page, book.entry, book.hits.single())
        assertEquals(half.id, vm.reading.returnPoint.value?.bookId)
        vm.reading.ensureLoaded(half.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == half.id }
        // 落到命中处，存成新进度；记着的仍是原来读到的章、段、字。
        vm.reading.saveProgress(0, 1, 0, 0)
        val point = ReturnPoint(half.id, 1, block, 0, char, chapter.title)
        assertEquals(point, vm.reading.returnPoint.value)

        // 返回搜索、再返回原来那本：别的书的“回到刚才”不留着。
        vm.back()
        assertNull(vm.reading.returnPoint.value)
        vm.back()
        assertEquals(reader, vm.stack.value.last())
        assertNull(vm.reading.returnPoint.value)

        // 从书架进搜索打开也一样记；点“回到刚才”落回去，再返回仍是结果。
        vm.reading.ensureLoaded(half.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == half.id }
        vm.reading.saveProgress(1, block + 1, 0, char)
        vm.back()
        vm.openShelfSearch("点灯")
        val fromShelf = vm.stack.value.last() as Screen.Search
        waitUntilReady { !vm.searches.on(fromShelf).state.value.shown.running }
        vm.openHit(fromShelf, book.entry, book.hits.single())
        assertEquals(point, vm.reading.returnPoint.value)
        vm.reading.jumpBack()
        val landed = vm.stack.value.last() as Screen.Reader
        assertEquals(listOf(half.id, 1, block, char), listOf(landed.bookId, landed.chapterIndex, landed.blockIndex, landed.char))
        assertNull(vm.reading.returnPoint.value)
        vm.back()
        assertEquals(fromShelf, vm.stack.value.last())
    }

    @Test
    fun corruptMarksLeaveTextReadableAndBlockEdits() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "corrupt-marks.txt").apply { writeText("第一章 起\n　　正文。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val marks = library.bookFile(entry.id, "marks.json")
        marks.writeText("{broken")
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
        assertTrue(vm.messages.last.value.orEmpty().contains("书签批注文件损坏"))
        assertTrue(File(marks.path + ".damaged").isFile)
        val block = vm.reading.book.value!!.sourceContent.chapters[0].blocks.indexOfFirst { it.displayText != null }
        vm.marks.toggleBookmark(0, block, 0)
        assertEquals("{broken", marks.readText())
        assertTrue(vm.marks.all.value.bookmarks.isEmpty())
        assertTrue(vm.messages.last.value.orEmpty().contains("请从备份恢复"))
    }

    /** 打开书库时旧格式进度转成进度文件；之后存进度写不进去时提示一次，进度留在内存里，腾出位置后写下去。 */
    @Test
    fun startupConvertsOldProgressAndFailedProgressWritesAreReportedOnceWithoutLoss() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "progress-file.txt").apply { writeText("第一章 渡口\n　　林月在渡口等了很久。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val index = File(app.filesDir, "books/index.json")
        val array = org.json.JSONArray(index.readText())
        array.getJSONObject(0).put("openedAt", 9L).put("progress", JSONObject().put("chapter", 0).put("title", "第一章 渡口")
            .put("item", 1).put("offset", 0).put("char", 3).put("anchorText", "林月在渡口等了很久。").put("anchorOffset", 3))
        index.writeText(array.toString())
        val progressFile = library.bookFile(entry.id, "progress.json")

        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.loaded.value }
        assertTrue("启动时转成了进度文件", progressFile.isFile)
        assertEquals(3, vm.shelf.books.value.single().progress?.charOffset)
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }

        // 进度文件的位置被目录占着：写不进去。
        progressFile.delete()
        progressFile.mkdirs()
        val page = Screen.Reader(entry.id, 0, 0)
        vm.open(page)
        runBlocking { withTimeout(5_000) { requireNotNull(vm.reading.flushProgressFor(entry.id, 0, 1, 0, 5, page.seq)).join() } }
        waitUntilReady { vm.messages.last.value.orEmpty().contains("保存阅读进度失败") }
        assertEquals("写不进去也不丢", 5, SharedLibrary.get(app).list().single().progress?.charOffset)
        vm.messages.clearLast()
        runBlocking { withTimeout(5_000) { requireNotNull(vm.reading.flushProgressFor(entry.id, 0, 1, 0, 6, page.seq)).join() } }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals("同一种失败只提示一次", null, vm.messages.last.value)
        // 位置腾出来了：下次存的时候写下去。
        progressFile.delete()
        runBlocking { withTimeout(5_000) { requireNotNull(vm.reading.flushProgressFor(entry.id, 0, 1, 0, 7, page.seq)).join() } }
        assertEquals(7, Library(app).list().single().progress?.charOffset)
    }

    @Test
    fun exitFlushReachesDiskAndOldReaderCannotOverwriteNewPage() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "immediate-exit.txt").apply { writeText("第一章 起\n　　甲乙丙丁戊己。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
        val oldPage = Screen.Reader(entry.id, 0, 0)
        vm.open(oldPage)
        vm.reading.saveProgressFor(entry.id, 0, 1, 0, 1, oldPage.seq)
        val newPage = Screen.Reader(entry.id, 0, 0)
        vm.replaceTop(newPage)
        // 退出时不让主线程等写盘：写在应用级协程里，等它写完再看盘上。
        val flushed = requireNotNull(vm.reading.flushProgressFor(entry.id, 0, 1, 0, 4, newPage.seq))
        runBlocking { withTimeout(5_000) { flushed.join() } }
        assertEquals(4, library.list().single { it.id == entry.id }.progress!!.charOffset)
        // 旧页面退出时的那一次不写（不返回写盘任务），盘上还是新页面存的。
        assertNull(vm.reading.flushProgressFor(entry.id, 0, 1, 0, 1, oldPage.seq))
        Thread.sleep(100)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(4, library.list().single { it.id == entry.id }.progress!!.charOffset)
    }

    @Test
    fun exitFlushWaitIsBoundedWhenLibraryIsBusyAndEventuallyPersists() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = SharedLibrary.get(app)
        val source = File(app.cacheDir, "busy-flush.txt").apply { writeText("第一章 起\n　　甲乙丙丁戊己。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
        val page = Screen.Reader(entry.id, 0, 0)
        vm.open(page)
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder = Thread {
            synchronized(library) {
                held.countDown()
                release.await(5, TimeUnit.SECONDS)
            }
        }.apply { start() }
        try {
            assertTrue(held.await(2, TimeUnit.SECONDS))
            val started = System.nanoTime()
            vm.reading.flushProgressFor(entry.id, 0, 1, 0, 3, page.seq)
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertTrue("主线程不等写盘，实际 ${elapsed}ms", elapsed < 1_000)
        } finally {
            release.countDown()
            holder.join(2_000)
        }
        waitUntilReady { library.list().single { it.id == entry.id }.progress?.charOffset == 3 }
    }

    @Test
    fun damagedCharacterTableShowsErrorWithoutDiscardingTheFile() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = Library(app)
        val source = File(app.cacheDir, "character-read.txt").apply { writeText("第一章 起\n　　甲乙丙丁。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val table = library.bookFile(entry.id, "ai-characters.json").apply { writeText("{broken") }
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
        vm.study.loadCharacters(0, 0, 2)
        waitUntilReady { vm.study.characters.value.error != null }
        assertTrue(vm.study.characters.value.error.orEmpty().contains("读取失败"))
        assertEquals("{broken", table.readText())
    }

    private fun resetExtras(app: Application) {
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        app.filesDir.listFiles().orEmpty().filter { it.name.startsWith("stats.json") || it.name.startsWith("vocabulary.json") }.forEach { it.delete() }
    }

    private fun waitForMessage(vm: AppViewModel, text: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while ((!vm.messages.last.value.orEmpty().contains(text) || vm.busy.value) && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    /**
     * 附加数据各自恢复、互不影响：生词本那份坏了不挡住书、统计和设置；本机统计文件坏了时直接采用备份里的；
     * 恢复了设置以后按新设置重新排阅读目标提醒。
     */
    @Test
    fun restoreHandlesEachExtraSeparatelyAndRepairsADamagedLocalStatsFile() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        resetExtras(app)
        val library = Library(app)
        val source = File(app.cacheDir, "附加数据恢复.txt").apply { writeText("第一章 起\n　　林月推开门。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val backup = ByteArrayOutputStream()
        library.backup(
            backup,
            JSONObject().put("dailyGoal", JSONObject().put("i", 30)),
            mapOf(
                "vocabulary.json" to """[{"word":"门口"},{}]""".toByteArray(),
                "stats.json" to """{"days":{"2026-10-23":{"ms":120000}}}""".toByteArray(),
            ),
        )
        library.remove(entry.id)
        val stats = File(app.filesDir, "stats.json").apply { writeText("""{"days":[]}""") }
        val file = File(app.cacheDir, "附加数据恢复.zip").apply { writeBytes(backup.toByteArray()) }

        val vm = AppViewModel(app)
        waitUntilReady { vm.messages.last.value.orEmpty().contains("阅读统计读取失败") }
        vm.backups.restore(Uri.fromFile(file))
        waitForMessage(vm, "已恢复")

        val message = vm.messages.last.value.orEmpty()
        assertTrue(message, message.contains("已恢复 1 本书"))
        assertTrue(message, message.contains("附加数据恢复失败") && message.contains("生词本"))
        assertFalse(message, message.contains("阅读统计"))
        assertEquals(listOf(entry.id), vm.shelf.books.value.map { it.id })
        assertEquals(120_000L, com.xycs.lingyuereader.data.ReadingStats(stats).days().getValue(java.time.LocalDate.of(2026, 10, 23)).millis)
        assertEquals("""{"days":[]}""", File(app.filesDir, "stats.json.damaged").readText())
        assertEquals(30, Prefs(app).settings().dailyGoal)
        val alarms = Shadows.shadowOf(app.getSystemService(android.app.AlarmManager::class.java))
        assertTrue(alarms.nextScheduledAlarm != null)
    }

    /** 本机统计读不出时，备份照常完成，只是不带这一项，并告诉用户；坏的那份不打进包（恢复时会被拒）。 */
    @Test
    fun backupLeavesOutAnUnreadableStatsFileAndSaysSo() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        resetExtras(app)
        val library = Library(app)
        val source = File(app.cacheDir, "附加数据备份.txt").apply { writeText("第一章 起\n　　老周点了灯。\n") }
        library.add(library.describe(listOf(Uri.fromFile(source))), null)
        File(app.filesDir, "stats.json").writeText("""{"days":[]}""")
        File(app.filesDir, "vocabulary.json").writeText("""[{"word":"灯"}]""")
        val target = File(app.cacheDir, "附加数据备份.zip")

        val vm = AppViewModel(app)
        waitUntilReady { vm.messages.last.value.orEmpty().contains("阅读统计读取失败") }
        vm.backups.backup(Uri.fromFile(target))
        waitForMessage(vm, "已备份")

        val message = vm.messages.last.value.orEmpty()
        assertTrue(message, message.contains("已备份 1 本书") && message.contains("阅读统计读不出"))
        val names = java.util.zip.ZipInputStream(target.inputStream()).use { z -> generateSequence { z.nextEntry?.name }.toList() }
        assertTrue(names.contains("data/vocabulary.json"))
        assertFalse(names.contains("data/stats.json"))
        assertEquals("""{"days":[]}""", File(app.filesDir, "stats.json").readText())
    }

    /** 正听着这本书时开“接回折断的行”：先停下、存好听到的位置再换，不会让停下时存的旧段号盖回换好的进度。 */
    @Test
    fun joiningLinesWhileListeningKeepsThePlace() = joinLinesWhileListening()

    /** 每次写盘都当场做完，中间一步不停：停下时存的旧位置也要先送到界面，不能等换好以后才到。 */
    @Test
    fun joiningLinesKeepsThePlaceEvenWhenEverySaveFinishesAtOnce() = joinLinesWhileListening {
        val now = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) = block.run()
        }
        (ApplicationProvider.getApplicationContext<Application>() as LingYueApp).container = AppContainer(dispatchers = AppDispatchers(io = now))
        com.xycs.lingyuereader.tts.ReadAloud.saver = kotlinx.coroutines.CoroutineScope(now)
    }

    private fun joinLinesWhileListening(prepare: () -> Unit = {}) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        com.xycs.lingyuereader.tts.ReadAloud.resetForTest()
        prepare()
        try {
            val library = SharedLibrary.get(app)
            val same = HardWrapsTest.wrap("　　" + HardWrapsTest.paragraph(1, 90), 70)
            val source = File(app.cacheDir, "旧书.txt").apply { writeText("第一章 渡口\n" + List(20) { same }.flatten().joinToString("\n")) }
            val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
            library.saveRules(entry, TextRules())
            val vm = AppViewModel(app)
            waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
            vm.reading.ensureLoaded(entry.id)
            waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
            vm.voices.start(0, 10 * same.size, 0, startPaused = true)
            waitUntilReady { com.xycs.lingyuereader.tts.ReadAloud.state.value?.current != null }

            vm.rules.save(entry, TextRules(joinLines = true))
            waitUntilReady { vm.reading.book.value?.content?.chapters?.single()?.blocks?.size == 20 && !vm.busy.value }
            runBlocking { com.xycs.lingyuereader.tts.ReadAloud.flushSaves() }
            waitUntilReady { true }
            assertEquals(11, library.list().single().progress!!.itemIndex)
            assertEquals(11, vm.reading.book.value!!.entry.progress!!.itemIndex)
            assertEquals("书架上的也是新位置", 11, vm.shelf.books.value.single().progress!!.itemIndex)
        } finally {
            com.xycs.lingyuereader.tts.ReadAloud.stop()
            com.xycs.lingyuereader.tts.ReadAloud.resetForTest()
        }
    }

    /** 搜过的词留在返回栈里，书的正文换了：回来时重搜，不留旧的段号（点了会跳错地方）。 */
    @Test
    fun searchResultsFollowTheChangedText() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        val library = SharedLibrary.get(app)
        val same = HardWrapsTest.wrap("　　" + HardWrapsTest.paragraph(1, 90), 70)
        val source = File(app.cacheDir, "旧书.txt").apply {
            writeText("第一章 渡口\n" + List(20) { same }.flatten().joinToString("\n") + "\n　　纸鸢飞了。\n")
        }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        library.saveRules(entry, TextRules())
        val vm = AppViewModel(app)
        waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
        val page = Screen.Search()
        vm.open(page)
        val search = vm.searches.on(page)
        search.submit("纸鸢")
        fun at() = search.state.value.shown.takeIf { !it.running }?.books?.singleOrNull()?.hits?.single()?.blockIndex
        waitUntilReady { at() == 20 * same.size }
        vm.open(Screen.BookRules(entry.id))
        vm.rules.save(entry, TextRules(joinLines = true))
        waitUntilReady { vm.stack.value.last() == page && !vm.busy.value }
        waitUntilReady { !search.state.value.shown.running }
        assertEquals(20, at())
    }

    /** 词典清单写不进去：说一声，不能让异常把应用带崩。 */
    @Test
    fun dictionarySettingsThatCannotBeSavedAreReported() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = AppViewModel(app)
        val file = File(app.filesDir, "dicts/dicts.json")
        file.deleteRecursively()
        File(file, "占着").mkdirs()
        try {
            vm.dictionaries.setBuiltinEnabled(false)
            waitUntilReady { vm.messages.last.value.orEmpty().contains("词典没有改成") }
        } finally {
            file.deleteRecursively()
        }
    }

    /** 正听着（暂停也算）时恢复备份：先停下存好再换书，停下时存的旧位置不能盖掉恢复来的进度。 */
    @Test
    fun restoringWhileListeningKeepsTheRestoredProgress() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File(app.filesDir, "books").deleteRecursively()
        com.xycs.lingyuereader.tts.ReadAloud.resetForTest()
        try {
            val library = SharedLibrary.get(app)
            val source = File(app.cacheDir, "渡灯.txt").apply { writeText("第一章 渡口\n" + (1..9).joinToString("\n") { "　　林月点了第${it}盏灯。" }) }
            val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
            val chapter = library.content(entry).chapters[0]
            library.saveProgress(entry.id, ReadingProgress(0, chapter.title, 8, 0, 0, TextAnchors.capture(chapter, 7, 0)))
            val file = File(app.cacheDir, "listening-restore.zip").apply { outputStream().use { library.backup(it, JSONObject()) } }

            val vm = AppViewModel(app)
            waitUntilReady { vm.shelf.books.value.any { it.id == entry.id } }
            vm.reading.ensureLoaded(entry.id)
            waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
            vm.voices.start(0, 2, 0, startPaused = true)
            waitUntilReady { com.xycs.lingyuereader.tts.ReadAloud.state.value?.current != null }

            vm.backups.restore(Uri.fromFile(file))
            waitUntilReady { vm.messages.last.value.orEmpty().contains("已恢复 1 本书") && !vm.busy.value }
            runBlocking { com.xycs.lingyuereader.tts.ReadAloud.flushSaves() }
            waitUntilReady { vm.reading.book.value?.entry?.id == entry.id }
            assertEquals(8, library.list().single().progress!!.itemIndex)
            assertEquals(8, vm.reading.book.value!!.entry.progress!!.itemIndex)
        } finally {
            com.xycs.lingyuereader.tts.ReadAloud.stop()
            com.xycs.lingyuereader.tts.ReadAloud.resetForTest()
        }
    }
}
