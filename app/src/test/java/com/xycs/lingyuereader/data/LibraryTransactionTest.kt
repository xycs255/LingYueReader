package com.xycs.lingyuereader.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * 整组替换书目录的事务：刷新、改规则、恢复都在每一步落盘后停下来看——
 * 那一刻进程被杀，重开后要么全是旧的、要么全是新的；那一刻写不进去，当场退回旧的，之后照常能写。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [29])
class LibraryTransactionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.filesDir, "books")
    private val snapshots = File(context.cacheDir, "snapshots")
    private lateinit var library: Library

    /** 书的正文（第一章）、书名、书签摘录、进度：一本书成套的样子。 */
    private data class Look(val title: String, val text: List<String>, val marks: List<String>, val char: Int?)

    private fun look(library: Library): Map<String, Look> = library.list().associate { e ->
        e.id to Look(
            e.title,
            library.content(e).chapters.flatMap { c -> c.blocks.map { it.plainText } },
            library.marks(e.id).bookmarks.map { it.excerpt },
            e.progress?.charOffset,
        )
    }

    @Before
    fun setUp() {
        root.deleteRecursively()
        snapshots.deleteRecursively()
        library = Library(context)
    }

    private fun source(name: String, text: String) = File(context.cacheDir, name).apply { writeText(text) }

    private fun import(name: String, text: String): BookEntry {
        val entry = library.add(library.describe(listOf(Uri.fromFile(source(name, text)))), null)
        val chapter = library.content(entry).chapters[0]
        library.saveMarks(entry.id, Marks(listOf(Bookmark("b-${entry.id}", 0, chapter.title, 1, 0, "记号", 1L, TextAnchors.capture(chapter, 0, 0)))))
        library.saveProgress(entry.id, ReadingProgress(0, chapter.title, 1, 0, 2, TextAnchors.capture(chapter, 0, 2)))
        return entry
    }

    /** 在 [operation] 的每一步抓下 books/ 的样子，返回步骤名；[failAt] 那一步抛出（装作写不进去），之后的步骤继续抓。 */
    private fun record(operation: () -> Unit, failAt: String? = null): List<String> {
        val steps = mutableListOf<String>()
        library.swaps.onStep = { step ->
            assertTrue(root.copyRecursively(File(snapshots, "${steps.size}")))
            steps += step
            if (step == failAt) throw IOException("磁盘满了")
        }
        val result = runCatching(operation)
        library.swaps.onStep = {}
        assertEquals(failAt != null, result.isFailure)
        return steps
    }

    private fun reopenAt(step: Int): Library {
        root.deleteRecursively()
        assertTrue(File(snapshots, "$step").copyRecursively(root))
        return Library(context)
    }

    /** 每个中断点都重开一次：提交标记落盘之前是旧的，之后是新的；收拾干净，还能继续写。 */
    private fun assertEveryDeathRecovers(before: Map<String, Look>, after: Map<String, Look>, steps: List<String>) {
        val committed = steps.indexOf(StagedSwaps.COMMITTED).let { if (it < 0) Int.MAX_VALUE else it }
        assertTrue(steps.toString(), steps.size > 5)
        steps.forEachIndexed { i, step ->
            val reopened = reopenAt(i)
            assertNull(step, reopened.startupProblem)
            assertEquals("死在 $step（第 $i 步）", if (i < committed) before else after, look(reopened))
            reopened.cleanUpLeftovers()
            assertEquals(step, look(reopened).keys + "index.json", root.list()!!.toSet())
            reopened.rename(look(reopened).keys.first(), "之后改的名字")
        }
    }

    /** 每一步都装作写不进去一次：没提交就当场退回旧的。 */
    private fun assertEveryFailureRollsBack(before: Map<String, Look>, after: Map<String, Look>, steps: List<String>, operation: () -> Unit) {
        val clean = File(context.cacheDir, "clean").apply { deleteRecursively() }
        assertTrue(root.copyRecursively(clean))
        steps.distinct().filter { it != "retired" }.forEach { step ->
            root.deleteRecursively()
            assertTrue(clean.copyRecursively(root))
            snapshots.deleteRecursively()
            library = Library(context)
            val taken = record(operation, failAt = step)
            assertEquals("写不进 $step", if (step == StagedSwaps.COMMITTED) after else before, look(library))
            library.rename(before.keys.first(), before.values.first().title)
            // 退回去的途中又被杀。
            taken.indices.filter { it > taken.indexOf(step) }.forEach { i -> assertEquals("退回时死在 ${taken[i]}", before, look(reopenAt(i))) }
        }
    }

    private fun check(operation: () -> Unit) {
        val before = look(library)
        val clean = File(context.cacheDir, "start").apply { deleteRecursively() }
        assertTrue(root.copyRecursively(clean))
        val steps = record(operation)
        val after = look(library)
        assertTrue(before != after)
        assertEveryDeathRecovers(before, after, steps)
        root.deleteRecursively()
        assertTrue(clean.copyRecursively(root))
        library = Library(context)
        assertEveryFailureRollsBack(before, after, steps, operation)
    }

    @Test
    fun savingRulesSurvivesDeathAndFullDiskAtEveryStep() {
        val entry = import("渡灯.txt", "第一章 渡口\n　　林月点了灯。广告。\n")
        check { library.saveRules(entry, TextRules(listOf(ReplaceRule("广告。")))) }
    }

    @Test
    fun refreshingSurvivesDeathAndFullDiskAtEveryStep() {
        val entry = import("渡灯.txt", "第一章 渡口\n　　林月点了灯。\n")
        source("渡灯.txt", "第一章 渡口\n　　林月点了灯，等沈默。\n第二章 雨\n　　雨下了一夜。\n")
        check { library.refresh(entry) }
    }

    @Test
    fun restoringSeveralBooksSurvivesDeathAndFullDiskAtEveryStep() {
        val a = import("渡灯.txt", "第一章 渡口\n　　备份里的林月。\n")
        import("老周.txt", "第一章 起\n　　备份里的老周。\n")
        val gone = import("杜娘.txt", "第一章 起\n　　只在备份里的杜娘。\n")
        val archive = ByteArrayOutputStream().also { library.backup(it, JSONObject()) }.toByteArray()
        library.remove(gone.id)
        source("渡灯.txt", "第一章 渡口\n　　本机后来改过的林月。\n")
        library.refresh(a)
        check { library.restore(archive.inputStream()) }
    }
}
