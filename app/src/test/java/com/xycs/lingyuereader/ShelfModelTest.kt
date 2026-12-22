package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ShelfPrefs
import com.xycs.lingyuereader.data.ShelfSort
import com.xycs.lingyuereader.testing.Held
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ShelfModelTest {
    private fun ModelBench.titles() = shelf.visible.value.map { it.title }

    @Test
    fun theVisibleListFollowsSearchSortAndGroup() {
        val bench = ModelBench()
        val night = bench.add("暗夜.txt", "第一章 起\n　　夜里下着雨。\n")
        val lamp = bench.add("渡灯.txt", "第一章 起\n　　沈默撑着船。\n")
        runBlocking { bench.shelf.start() }
        assertTrue(bench.shelf.loaded.value)
        assertEquals("后加的在前", listOf("渡灯", "暗夜"), bench.titles())

        bench.shelf.change(night.id) { it.copy(openedAt = lamp.addedAt + 1_000) }
        assertEquals("刚读过的在前", listOf("暗夜", "渡灯"), bench.titles())
        bench.shelf.updatePrefs { it.copy(sort = ShelfSort.ADDED) }
        assertEquals("按加入时间：不看读没读过", listOf("渡灯", "暗夜"), bench.titles())
        bench.shelf.updatePrefs { it.copy(sort = ShelfSort.TITLE) }
        assertEquals("按拼音", listOf("暗夜", "渡灯"), bench.titles())

        bench.shelf.setGroups(night, listOf(" 悬疑 ", "", "悬疑"))
        assertEquals(listOf("悬疑"), bench.shelf.groups.value)
        bench.shelf.selectGroup("悬疑")
        assertEquals(listOf("暗夜"), bench.titles())
        bench.shelf.selectGroup(ShelfPrefs.UNGROUPED)
        assertEquals(listOf("渡灯"), bench.titles())
        bench.shelf.selectGroup(null)
        assertEquals(listOf("渡灯"), bench.shelf.matching(bench.shelf.books.value, " 灯 ").map { it.title })
        assertEquals("空着不算都像", 0, bench.shelf.matching(bench.shelf.books.value, " ").size)
        assertEquals(emptyList<String>(), bench.said)
    }

    @Test
    fun renamingAGroupIntoAnExistingOneMergesThemOnShelfAndDisk() {
        val bench = ModelBench()
        val a = bench.add("甲.txt", "第一章 起\n　　甲书正文。\n")
        val b = bench.add("乙.txt", "第一章 起\n　　乙书正文。\n")
        runBlocking { bench.shelf.start() }
        bench.shelf.setGroups(a, listOf("悬疑", "推理"))
        bench.shelf.setGroups(b, listOf("推理"))
        bench.shelf.selectGroup("推理")

        bench.shelf.renameGroup("推理", " 悬疑 ")
        assertEquals(listOf("悬疑"), bench.shelf.groups.value)
        assertEquals("正看着这一组：跟着改名", "悬疑", bench.shelf.prefs.value.group)
        assertEquals(setOf("甲", "乙"), bench.titles().toSet())
        assertEquals(setOf(listOf("悬疑")), bench.library.list().map { it.groups }.toSet())
        assertEquals("设置也存下了", listOf("悬疑"), bench.prefs.shelf().groups)

        // 删掉分组：书还在，回到“全部”。
        bench.shelf.renameGroup("悬疑", null)
        assertEquals(emptyList<String>(), bench.shelf.groups.value)
        assertEquals(null, bench.shelf.prefs.value.group)
        assertEquals(2, bench.library.list().size)
        assertTrue(bench.library.list().all { it.groups.isEmpty() })
    }

    @Test
    fun aSecondLoadWaitsForTheFirstSoAnOldListNeverWinsOverANewOne() {
        val io = Held()
        val bench = ModelBench(io)
        bench.add("旧书.txt", "第一章 起\n　　旧书正文。\n")
        val shelf = bench.shelf
        bench.scope.launch { shelf.load() }
        // 头一次还没读回来，这时导入了一本、又读一次。
        bench.add("新书.txt", "第一章 起\n　　新书正文。\n")
        bench.scope.launch { shelf.load() }
        assertEquals("第二次排在后面，还没去读", 1, io.count)
        io.runAll()
        assertEquals(setOf("旧书", "新书"), shelf.books.value.map { it.title }.toSet())
    }

    @Test
    fun closingTheAppWhileTheShelfIsStillBeingReadIsNotAnError() {
        val io = Held()
        val bench = ModelBench(io)
        val starting = bench.scope.launch { bench.shelf.start() }
        io.runNext() // 转旧进度那一步做完，正在读书架
        assertEquals(1, io.count)
        starting.cancel()
        io.runAll()
        assertTrue(starting.isCancelled)
        assertEquals("取消不是读不出来，不提示", emptyList<String>(), bench.said)
        assertEquals("停下就是停下，不接着往下做", false, bench.shelf.loaded.value)
    }

    @Test
    fun removingABookTellsTheOthersBeforeAndAfter() {
        val bench = ModelBench()
        val a = bench.add("甲.txt", "第一章 起\n　　甲书正文。\n")
        runBlocking { bench.shelf.start() }
        bench.shelf.remove(a)
        assertEquals(listOf("要移除 ${a.id}", "移除了 ${a.id}"), bench.changes)
        assertEquals(emptyList<Any>(), bench.shelf.books.value)
    }

    @Test
    fun refreshingOnlyReloadsAnOpenBookWhenTheSourceReallyChanged() {
        val bench = ModelBench()
        val a = bench.add("甲.txt", "第一章 起\n　　甲书正文。\n")
        runBlocking { bench.shelf.start() }
        bench.shelf.refresh(a)
        assertEquals(listOf("已是最新"), bench.said)
        assertEquals(emptyList<String>(), bench.changes)

        bench.file("甲.txt", "第一章 起\n　　甲书正文。\n第二章 承\n　　作者更新了一章。\n")
        bench.shelf.refresh(a)
        assertEquals("已更新 1 份文件", bench.said.last())
        assertEquals(listOf("正文变了 ${a.id}"), bench.changes)
        assertEquals(2, bench.shelf.books.value.single().chapterCount)
    }
}
