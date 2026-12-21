package com.xycs.lingyuereader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.lang.management.ManagementFactory
import kotlin.concurrent.thread

/**
 * 设定包解析的缓存和拆合订本（[PackSources]、[ProjectSources]）：只记当前作品的一份，同时第一次读只读一份，
 * 拆出来、按阶段筛出来的和改前（[LegacyProjectSources]）一样，没有来源行的大文档不拆行。
 * 原来在 ChapterTaskMemoryTest 里；项目包模式的本章任务删了（写作模式 v2 第 7 步），量编任务内存的几条跟着删了。
 */
class PackSourcesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val mx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Test fun onlyTheCurrentWorkIsKept() {
        val store = WorkStore(tmp.newFolder())
        val (a, _) = LargePack.build(store, finals = 1)
        val b = store.create("另一部")
        store.addPackDoc(b.id, PackKind.CANON, "世界设定", "雾河两岸。")
        val version = store.packSources(a).version
        store.packSources(b.id)
        assertNull("换了作品，旧的那份不留", store.packCache.cached(a, version))
        assertNotNull(store.packCache.cached(b.id, store.packSources(b.id).version))
    }

    /** 只编一份文档的各种写法（换行、BOM、半角冒号、没有标题行、正文里引用“来源文件”），筛出来的和改前一样。 */
    @Test fun splittingCompilationsMatchesTheOldScanner() {
        val bodies = listOf("林月在渡口等船。", "## 规则\n卯时开渡。", "【参考样章】\n沈默推门。", "正文创作提示词：写短句。")
        fun bundle(sep: String, colon: String, titles: Boolean, bom: Boolean) = (if (bom) "\uFEFF" else "") + bodies.mapIndexed { i, b ->
            (if (titles) "═════════$sep【${i + 1}】第${i + 1}份$sep" else "") + "来源文件$colon 资料/第${i + 1}份.md$sep════════$sep$sep$b$sep"
        }.joinToString(sep)
        val cases = mutableListOf<Pair<PackDoc, String>>()
        for (sep in listOf("\n", "\r\n", "\r")) for (colon in listOf("：", ":")) for (titles in listOf(true, false)) for (bom in listOf(false, true))
            for (title in listOf("项目合订本", "随笔")) cases += PackDoc("d${cases.size}", PackKind.REFERENCE, title) to bundle(sep, colon, titles, bom)
        cases += PackDoc("q", PackKind.CANON, "引文") to "他说：来源文件：在柜子里。\n她说：来源文件：烧了。"
        cases += PackDoc("p", PackKind.CANON, "普通") to "没有来源行的普通设定。\n第二行。"
        cases += PackDoc("o", PackKind.VOLUME, "第一卷细纲") to "### 第1章 雾渡\n事实：林月到渡口。"
        for ((doc, text) in cases) {
            assertEquals(doc.title + text.take(30), LegacyProjectSources.pieces(doc, text), ProjectSources.pieces(doc, text))
        }
        for (phase in WritingPhase.entries) assertEquals(LegacyProjectSources.forPhase(cases, phase), ProjectSources.forPhase(cases, phase))
        // 没有“来源文件”的大文档：原样返回同一个字符串，不拆行。
        val plain = "林月在渡口等船。\n".repeat(50_000)
        val id = Thread.currentThread().id
        val a = mx.getThreadAllocatedBytes(id)
        val split = ProjectSources.pieces(PackDoc("big", PackKind.CANON, "大设定"), plain)
        assertTrue("不拆行：分配 ${mx.getThreadAllocatedBytes(id) - a} 字节", mx.getThreadAllocatedBytes(id) - a < 100_000)
        assertSame(plain, split.single().second)
    }

    @Test fun cheapChecksSkipDocumentsWithoutSourceLines() {
        assertFalse(ProjectSources.compilation("没有来源行。\n".repeat(1_000)))
        assertFalse(ProjectSources.compilation("来源文件：一份.md\n正文"))
        assertTrue(ProjectSources.compilation("来源文件：一份.md\n正文\n来源文件：两份.md\n正文"))
    }

    /** 两个线程同时第一次读同一部作品的设定包：只读一份；内存紧张时放掉，下次用到再读。 */
    @Test fun aConcurrentFirstReadReadsOnceAndTrimLetsGo() {
        val store = WorkStore(tmp.newFolder())
        val (workId, _) = LargePack.build(store, finals = 1)
        val start = java.util.concurrent.CountDownLatch(1)
        val got = java.util.Collections.synchronizedList(mutableListOf<PackSources>())
        val threads = (0 until 4).map { thread { start.await(); got += store.packSources(workId) } }
        start.countDown()
        threads.forEach { it.join() }
        assertEquals(1, store.packCache.reads.get())
        assertEquals(1, got.map { System.identityHashCode(it) }.toSet().size)
        store.trimMemory()
        store.packSources(workId)
        assertEquals(2, store.packCache.reads.get())
    }
}
