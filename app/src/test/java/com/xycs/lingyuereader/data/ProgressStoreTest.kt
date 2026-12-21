package com.xycs.lingyuereader.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** 进度文件的格式、新旧字段的取舍、合并写的队列。都不碰磁盘、不起界面。 */
class ProgressStoreTest {
    private val anchored = ReadingProgress(3, "第三章 夜渡", 6, 0, 12, TextAnchor("杜娘提着灯笼走下台阶", 4))

    @Test
    fun fileKeepsOnlyChapterParagraphCharAndAnchor() {
        val saved = SavedProgress(anchored, 1_700L)
        val json = JSONObject(String(ProgressFile.encode(saved)))
        assertEquals(setOf("format", "chapter", "chapterTitle", "para", "char", "anchorText", "anchorOffset", "at"), json.keys().asSequence().toSet())
        assertEquals(5, json.getInt("para"))
        assertEquals(saved, ProgressFile.decode(json.toString()))
        // 章名那一行（列表第 0 项）记成第 -1 段。
        val atTitle = SavedProgress(ReadingProgress(0, "第一章", 0, 0, 0), 1L)
        assertEquals(-1, JSONObject(String(ProgressFile.encode(atTitle))).getInt("para"))
        assertEquals(atTitle, ProgressFile.decode(String(ProgressFile.encode(atTitle))))
    }

    @Test
    fun brokenFilesAreRejected() {
        val good = JSONObject(String(ProgressFile.encode(SavedProgress(anchored, 1L))))
        fun broken(change: JSONObject.() -> Unit) = JSONObject(good.toString()).apply(change).toString()
        listOf(
            "{",
            "[]",
            broken { remove("chapter") },
            broken { put("chapter", -1) },
            broken { put("para", -2) },
            broken { put("char", "12") },
            broken { put("anchorOffset", 99) },
            broken { put("format", 0) },
            broken { put("at", 1.5) },
        ).forEach { text ->
            assertTrue("应读不出：$text", runCatching { ProgressFile.decode(text) }.isFailure)
        }
    }

    @Test
    fun onlyPixelOnlyLegacyProgressStaysInTheOldField() {
        assertTrue(ProgressFile.storable(anchored))
        assertTrue(ProgressFile.storable(ReadingProgress(0, "第一章", 2, 0, 5)))
        // 只有像素偏移、没有锚点：新格式表示不了像素。
        assertFalse(ProgressFile.storable(ReadingProgress(0, "第一章", 2, 340, 0)))
        // 有锚点时像素偏移本来就不用。
        assertTrue(ProgressFile.storable(anchored.copy(itemOffset = 30)))
    }

    @Test
    fun newFileWinsUnlessTheOldFieldWasWrittenLater() {
        val legacy = ReadingProgress(1, "第一章", 2, 0, 0)
        val entry = BookEntry("b", "渡灯", null, BookFormat.TXT, emptyList(), 1L, 100L, 4, 100, legacy)
        assertSame(entry, ProgressFile.choose(entry, null))
        // 新文件比旧字段新（或一样，迁移时就是一样）：用新文件，打开时间取晚的。
        val chosen = ProgressFile.choose(entry, SavedProgress(anchored, 200L))
        assertEquals(anchored, chosen.progress)
        assertEquals(200L, chosen.openedAt)
        assertEquals(anchored, ProgressFile.choose(entry, SavedProgress(anchored, 100L)).progress)
        // 装回旧版本又读过：旧版只写旧字段，旧字段更新。
        assertEquals(legacy, ProgressFile.choose(entry, SavedProgress(anchored, 50L)).progress)
        // 没有旧字段时新文件再旧也用。
        assertEquals(anchored, ProgressFile.choose(entry.copy(progress = null), SavedProgress(anchored, 50L)).progress)
    }

    /** 手动的定时器：记下要过多久跑什么，测试里自己拨时间。 */
    private class ManualTimer {
        var now = 0L
        val tasks = mutableListOf<Pair<Long, () -> Unit>>()

        fun schedule(delay: Long, task: () -> Unit) {
            tasks += (now + delay) to task
        }

        fun advanceTo(time: Long) {
            now = time
            while (true) {
                val due = tasks.filter { it.first <= now }.minByOrNull { it.first } ?: return
                tasks.remove(due)
                due.second()
            }
        }
    }

    private fun progressAt(char: Int) = ReadingProgress(0, "第一章", 1, 0, char, TextAnchor("林月推开窗", 0))

    @Test
    fun fastPageTurnsAreMergedIntoFewWritesAndTheLatestWins() {
        val timer = ManualTimer()
        val written = mutableListOf<Pair<String, Int>>()
        val queue = ProgressQueue({ id, saved -> written += id to saved.progress.charOffset }, timer::schedule, { timer.now }, interval = 2_000)
        // 第一次马上写。
        queue.offer("b", SavedProgress(progressAt(1), 1))
        timer.advanceTo(0)
        assertEquals(listOf("b" to 1), written)
        // 两秒内翻了 20 页：只在两秒后写一次最后那页。
        for (i in 2..21) {
            timer.now += 50
            queue.offer("b", SavedProgress(progressAt(i), i.toLong()))
        }
        assertEquals("合并写，不每页都写", 1, written.size)
        assertEquals(21, queue.pending("b")!!.progress.charOffset)
        timer.advanceTo(2_000)
        assertEquals(listOf("b" to 1, "b" to 21), written)
        assertNull(queue.pending("b"))
        // 停了一阵再翻：离上次写已经超过两秒，马上写。
        timer.advanceTo(10_000)
        queue.offer("b", SavedProgress(progressAt(22), 22))
        timer.advanceTo(10_000)
        assertEquals("b" to 22, written.last())
    }

    @Test
    fun flushWritesNowAndAnEarlierScheduledWriteDoesNotPutAnOldValueBack() {
        val timer = ManualTimer()
        val disk = HashMap<String, Int>()
        val queue = ProgressQueue({ id, saved -> disk[id] = saved.progress.charOffset }, timer::schedule, { timer.now }, interval = 2_000)
        queue.offer("b", SavedProgress(progressAt(1), 1))
        timer.advanceTo(0)
        queue.offer("b", SavedProgress(progressAt(2), 2))
        // 离开阅读页：马上写最新的。
        queue.offer("b", SavedProgress(progressAt(3), 3))
        queue.flush("b")
        assertEquals(3, disk["b"])
        // 早先排的那次到点了：没有排着的，什么也不写。
        timer.advanceTo(5_000)
        assertEquals(3, disk["b"])
    }

    @Test
    fun failedWritesKeepTheProgressAndRetryLater() {
        val timer = ManualTimer()
        var full = true
        val disk = HashMap<String, Int>()
        val reports = mutableListOf<Throwable?>()
        val queue = ProgressQueue(
            { id, saved -> check(!full) { "存储空间不足" }; disk[id] = saved.progress.charOffset },
            timer::schedule, { timer.now }, interval = 2_000, report = { reports += it },
        )
        queue.offer("b", SavedProgress(progressAt(7), 7))
        timer.advanceTo(0)
        assertTrue(disk.isEmpty())
        assertEquals("存储空间不足", reports.single()?.message)
        assertEquals("写不进去也不丢", 7, queue.pending("b")!!.progress.charOffset)
        assertTrue(runCatching { queue.flush("b") }.isFailure)
        // 空间清出来了：到点重试时写下去。
        full = false
        timer.advanceTo(60_000)
        assertEquals(7, disk["b"])
        assertNull(reports.last())
        assertNull(queue.pending("b"))
    }

    @Test
    fun droppedBooksAreNotWrittenAndUpdateBuildsOnThePendingValue() {
        val timer = ManualTimer()
        val disk = HashMap<String, Int>()
        lateinit var queue: ProgressQueue
        queue = ProgressQueue(
            { id, saved -> if (queue.isCurrent(id, saved)) disk[id] = saved.progress.charOffset },
            timer::schedule, { timer.now }, interval = 2_000,
        )
        queue.offer("gone", SavedProgress(progressAt(1), 1))
        queue.drop(listOf("gone"))
        timer.advanceTo(0)
        assertTrue("删掉的书不再写", disk.isEmpty())

        // 预览挪章：在排着还没写的那份上改，改完马上写。
        queue.offer("b", SavedProgress(progressAt(4), 4))
        queue.update("b", current = { SavedProgress(progressAt(0), 0) }) { saved ->
            SavedProgress(saved.progress.copy(chapterIndex = 2), 5)
        }
        assertEquals(4, disk["b"])
        assertNull(queue.pending("b"))
        // 没有排着的就从盘上那份改；改不了（返回空）就不写。
        queue.update("b", current = { SavedProgress(progressAt(9), 9) }) { null }
        assertEquals(4, disk["b"])
    }
}
