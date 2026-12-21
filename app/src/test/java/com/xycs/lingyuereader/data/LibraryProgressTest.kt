package com.xycs.lingyuereader.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 书架这一层的阅读进度：每本书一个 progress.json、旧格式迁移、备份恢复、写不进去不丢。不起界面。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LibraryProgressTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.filesDir, "books")
    private val index = File(root, "index.json")
    private lateinit var library: Library

    /** 合并写的定时任务：测试里手动跑，不等真的两秒。 */
    private val timers = mutableListOf<() -> Unit>()

    private fun runTimers() {
        while (timers.isNotEmpty()) timers.removeAt(0)()
    }

    @Before
    fun setUp() {
        root.deleteRecursively()
        library = Library(context).also { it.scheduleProgress = { _, task -> timers += task } }
    }

    private fun import(name: String, text: String): BookEntry {
        val file = File(context.cacheDir, name).apply { writeText(text) }
        return library.add(library.describe(listOf(Uri.fromFile(file))), null)
    }

    private val book = "第一章 渡口\n　　林月在渡口等了很久。\n　　老周撑着船过来。\n第二章 灯\n　　沈默点了一盏灯。\n"

    private fun progressFile(id: String) = File(File(root, id), "progress.json")

    private fun anchored(entry: BookEntry, chapter: Int, block: Int, char: Int): ReadingProgress {
        val c = library.content(entry).chapters[chapter]
        return ReadingProgress(chapter, c.title, block + 1, 0, char, TextAnchors.capture(c, block, char))
    }

    /** 像旧版那样把进度写进索引条目里（[openedAt] 是旧版存进度时的时间）。 */
    private fun writeLegacy(id: String, progress: ReadingProgress?, openedAt: Long) {
        val array = JSONArray(index.readText())
        for (i in 0 until array.length()) {
            val o = array.getJSONObject(i)
            if (o.getString("id") != id) continue
            o.put("openedAt", openedAt)
            if (progress == null) o.remove("progress") else o.put("progress", JSONObject()
                .put("chapter", progress.chapterIndex).put("title", progress.chapterTitle).put("item", progress.itemIndex)
                .put("offset", progress.itemOffset).put("char", progress.charOffset)
                .put("anchorText", progress.anchor.text).put("anchorOffset", progress.anchor.offset))
        }
        index.writeText(array.toString())
    }

    @Test
    fun savingProgressWritesTheBooksOwnFileAndLeavesTheIndexAlone() {
        val entry = import("渡灯.txt", book)
        val before = index.readBytes()
        val progress = anchored(entry, 1, 0, 2)
        library.saveProgress(entry.id, progress)
        assertArrayEquals("存进度不再整份重写书架索引", before, index.readBytes())
        assertTrue(progressFile(entry.id).isFile)
        val listed = Library(context).list().single()
        assertEquals(progress, listed.progress)
        assertTrue("打开时间跟着进度走", listed.openedAt > 0)
        // 删书连进度一起删。
        library.remove(entry.id)
        assertFalse(progressFile(entry.id).exists())
    }

    @Test
    fun pageTurnsAreMergedAndStillVisibleBeforeTheyReachTheDisk() {
        val entry = import("渡灯.txt", book)
        library.queueProgress(entry.id, anchored(entry, 0, 0, 1))
        runTimers()
        assertEquals(1, Library(context).list().single().progress!!.charOffset)
        for (char in 2..6) library.queueProgress(entry.id, anchored(entry, 0, 0, char))
        // 还没写下去：盘上是第一次的，同一个书架实例读得到最新的。
        assertEquals(1, Library(context).list().single().progress!!.charOffset)
        assertEquals(6, library.list().single().progress!!.charOffset)
        assertEquals("合并成一次写", 1, timers.size)
        runTimers()
        assertEquals(6, Library(context).list().single().progress!!.charOffset)
        // 离开阅读页时马上写。
        library.queueProgress(entry.id, anchored(entry, 0, 1, 3))
        library.flushProgress(entry.id)
        assertEquals(2, Library(context).list().single().progress!!.itemIndex)
    }

    @Test
    fun legacyProgressIsConvertedOnceAndTheOldFieldIsKept() {
        val a = import("甲.txt", book)
        val b = import("乙.txt", book.replace("林月", "杜娘"))
        val legacyA = anchored(a, 1, 0, 3)
        writeLegacy(a.id, legacyA, 500L)
        writeLegacy(b.id, null, 0L)
        val oldIndex = index.readBytes()

        val fresh = Library(context)
        assertEquals(legacyA, fresh.list().first { it.id == a.id }.progress)
        assertEquals(1, fresh.migrateProgress())
        assertArrayEquals("旧字段留着不删", oldIndex, index.readBytes())
        val converted = progressFile(a.id).readBytes()
        assertEquals(SavedProgress(legacyA, 500L), ProgressFile.decode(String(converted)))
        assertFalse("没读过的书没有进度文件", progressFile(b.id).exists())
        // 再开一次书库：什么也不转，文件不变。
        assertEquals(0, Library(context).migrateProgress())
        assertArrayEquals(converted, progressFile(a.id).readBytes())
        assertEquals(legacyA, Library(context).list().first { it.id == a.id }.progress)
        assertEquals(500L, Library(context).list().first { it.id == a.id }.openedAt)
    }

    @Test
    fun aDamagedProgressFileFallsBackToTheOldFieldAndIsKeptAside() {
        val entry = import("渡灯.txt", book)
        val legacy = anchored(entry, 0, 1, 2)
        writeLegacy(entry.id, legacy, 300L)
        progressFile(entry.id).writeText("{坏了")
        assertEquals(legacy, Library(context).list().single().progress)
        assertTrue(File(progressFile(entry.id).path + ".damaged").isFile)
        // 迁移按旧字段重写；坏文件另存着。
        assertEquals(1, Library(context).migrateProgress())
        assertEquals(legacy, ProgressFile.decode(progressFile(entry.id).readText()).progress)
        assertEquals("{坏了", File(progressFile(entry.id).path + ".damaged").readText())
    }

    @Test
    fun theOldFieldWinsOnlyWhenAnOlderAppWroteItLater() {
        val entry = import("渡灯.txt", book)
        val newer = anchored(entry, 1, 0, 1)
        library.saveProgress(entry.id, newer)
        val savedAt = ProgressFile.decode(progressFile(entry.id).readText()).at
        // 旧字段是更早的：新文件优先。
        writeLegacy(entry.id, anchored(entry, 0, 0, 0), savedAt - 10)
        assertEquals(newer, Library(context).list().single().progress)
        // 装回旧版本又读到第一章：旧版只写旧字段，时间更晚，用它；迁移把它转进新文件。
        val downgraded = anchored(entry, 0, 1, 4)
        writeLegacy(entry.id, downgraded, savedAt + 10)
        assertEquals(downgraded, Library(context).list().single().progress)
        assertEquals(1, Library(context).migrateProgress())
        assertEquals(downgraded, ProgressFile.decode(progressFile(entry.id).readText()).progress)
    }

    @Test
    fun pixelOnlyLegacyProgressStaysInTheIndexUntilItBecomesACharPosition() {
        val entry = import("渡灯.txt", book)
        val pixels = ReadingProgress(0, "第一章 渡口", 2, 340, 0)
        writeLegacy(entry.id, pixels, 200L)
        assertEquals(0, Library(context).migrateProgress())
        assertFalse(progressFile(entry.id).exists())
        assertEquals(pixels, Library(context).list().single().progress)
        // 还没换算就又存了一次（打开就退出）：照旧写旧字段，不丢像素。
        library.saveProgress(entry.id, pixels.copy(itemIndex = 3))
        assertFalse(progressFile(entry.id).exists())
        assertEquals(340, Library(context).list().single().progress!!.itemOffset)
        // 排好版报了字位置以后：存成新格式。
        library.saveProgress(entry.id, anchored(entry, 0, 1, 2))
        assertTrue(progressFile(entry.id).isFile)
        assertEquals(0, Library(context).list().single().progress!!.itemOffset)
    }

    @Test
    fun aFailedWriteKeepsTheProgressAndRetries() {
        val entry = import("渡灯.txt", book)
        // 进度文件的位置被一个目录占着：改名改不过去，写不进去。
        progressFile(entry.id).mkdirs()
        val progress = anchored(entry, 1, 0, 2)
        assertTrue(runCatching { library.saveProgress(entry.id, progress) }.isFailure)
        assertEquals("写不进去也不丢", progress, library.list().single().progress)
        // 位置腾出来了：重试时写下去。
        progressFile(entry.id).delete()
        runTimers()
        assertEquals(progress, Library(context).list().single().progress)
    }

    @Test
    fun rulesAndRefreshKeepTheProgressFileAndReopeningRelocatesIt() {
        val source = File(context.cacheDir, "重分章.txt").apply { writeText(book) }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val progress = anchored(entry, 1, 0, 2)
        library.saveProgress(entry.id, progress)
        // 原文件前面加了一章（刷新），又加了一条净化规则（改规则）：第二章的章序变了，书目录换了两次。
        source.writeText("楔子\n　　顾长风讲了个故事。\n$book")
        assertEquals(1, library.refresh(entry).changed)
        library.saveRules(entry, TextRules(listOf(ReplaceRule("很久"))))
        val kept = library.list().single().progress!!
        assertEquals("换目录时进度文件跟着走", progress, kept)
        val content = library.content(library.list().single())
        val moved = TextAnchors.rebaseProgress(content, kept)!!
        val chapter = content.chapters.indexOfFirst { it.title == "第二章 灯" }
        assertEquals(chapter, moved.chapterIndex)
        assertEquals("沈默点了一盏灯。", content.chapters[chapter].blocks[moved.itemIndex - 1].displayText)
        assertEquals(2, moved.charOffset)
    }

    private fun zipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                out[e.name] = zip.readBytes()
            }
        }
        return out
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) -> zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
        }
        return out.toByteArray()
    }

    private fun backup(): ByteArray = ByteArrayOutputStream().also { library.backup(it, JSONObject()) }.toByteArray()

    @Test
    fun backupCarriesTheProgressFileAndRestoresIt() {
        val entry = import("渡灯.txt", book)
        library.queueProgress(entry.id, anchored(entry, 1, 0, 1))
        // 排着没写下去的也先写下去再打包。
        val packed = backup()
        val files = zipEntries(packed)
        assertEquals(1, ProgressFile.decode(String(files.getValue("books/${entry.id}/progress.json"))).progress.charOffset)
        library.remove(entry.id)
        library.restore(packed.inputStream())
        assertEquals(1, Library(context).list().single().progress!!.charOffset)
    }

    @Test
    fun anOldBackupWithProgressInTheIndexIsConvertedAfterRestore() {
        val entry = import("渡灯.txt", book)
        val legacy = anchored(entry, 1, 0, 3)
        writeLegacy(entry.id, legacy, 400L)
        // 旧版的备份：进度只在 books/index.json 里，没有 progress.json。
        val old = zipEntries(backup()).filterKeys { !it.endsWith("progress.json") }
        library.remove(entry.id)
        library.restore(zip(old).inputStream())
        assertEquals(legacy, ProgressFile.decode(progressFile(entry.id).readText()).progress)
        assertEquals(legacy, Library(context).list().single().progress)
    }

    @Test
    fun aDamagedProgressFileInTheBackupFallsBackToTheBackedUpOldField() {
        val entry = import("渡灯.txt", book)
        val legacy = anchored(entry, 0, 1, 1)
        writeLegacy(entry.id, legacy, 400L)
        val files = zipEntries(backup()).toMutableMap()
        files["books/${entry.id}/progress.json"] = "{坏了".toByteArray()
        library.remove(entry.id)
        assertEquals(1, library.restore(zip(files).inputStream()).books)
        assertEquals(legacy, Library(context).list().single().progress)
    }

    @Test
    fun restoringABackupWithoutAnyProgressKeepsWhatWasReadHere() {
        val entry = import("渡灯.txt", book)
        val packed = backup()
        assertNull(zipEntries(packed)["books/${entry.id}/progress.json"])
        // 备份以后又读了一阵。
        val read = anchored(entry, 1, 0, 2)
        library.saveProgress(entry.id, read)
        library.restore(packed.inputStream())
        assertEquals(read, Library(context).list().single().progress)
    }
}
