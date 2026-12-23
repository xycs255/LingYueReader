package com.xycs.lingyuereader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.Unreachable
import com.xycs.lingyuereader.remote.web.KnownChapters
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebEpub
import com.xycs.lingyuereader.remote.web.WebOutline
import com.xycs.lingyuereader.remote.web.newChapters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 追更：哪几章算新的、什么时候查、什么时候换上、怎么告诉读者。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class UpdatesModelTest {
    private val bench = ModelBench()
    /** 网站上各本书现在有几章；没写的连不上。 */
    private val site = HashMap<String, Int>()
    private val asked = mutableListOf<String>()
    private val inUse = MutableStateFlow(emptySet<String>())
    private var time = 1_000_000_000_000L
    private var gate: CompletableDeferred<Unit>? = null
    private var missing = 0
    private var refused = false
    private var deleted: String? = null
    /** 整本取好的那几本。 */
    private val whole = hashSetOf<String>()
    private val updates by lazy {
        UpdatesModel(
            bench.scope, bench.io, bench.library, bench.shelf, bench.registry, bench.prefs,
            source = { url -> Catalog("w1", CatalogKind.WEB, "书站", "https://w1.example").takeIf { nameOf(url) != deleted } },
            look = { _, url ->
                val name = nameOf(url)
                asked += name
                gate?.await()
                outline(name, site[name] ?: throw if (refused) RemoteException("网站不让看") else Unreachable("连不上"))
            },
            append = { _, o, fresh, _, into ->
                into.parentFile!!.mkdirs()
                write(into, o, whole = o.title in whole)
                WebClient.Taken(fresh.size, missing, 0)
            },
            inUse, File(bench.app.cacheDir, "updates"), { time }, { bench.changes += "正文变了 $it" }, bench.message, settle = 0L,
        )
    }

    private fun nameOf(url: String) = Uri.parse(url).getQueryParameter("n")!!
    private fun items(count: Int) = (1..count).map { WebOutline.Item("第${it}章", "https://w1.example/c/$it") }
    private fun outline(name: String, count: Int) = WebOutline("https://w1.example/$name", name, "林月", "", items(count), 0, emptyMap(), emptyMap())

    private fun write(into: File, o: WebOutline, whole: Boolean) {
        val text = File(bench.app.cacheDir, "body.txt").apply { writeText("沈默提着灯。\n河面起了雾。") }
        WebEpub.write(into, o.title, o.author, o.intro, o.chapters.map { it.name to text.takeIf { whole } }, o.url, o.takeIf { !whole })
    }

    /** 放一本网页书源的书上架。 */
    private fun add(name: String, count: Int, whole: Boolean = false): BookEntry {
        if (whole) this.whole += name
        bench.library.remote = { File(bench.app.cacheDir, "in.epub").also { f -> write(f, outline(name, count), whole) }.inputStream() }
        return bench.library.add(listOf(Library.Picked(Uri.parse(WebClient.bookUrl("w1", "https://w1.example/$name", name, "林月")), "$name.epub")), null)
    }

    private fun shelved(name: String) = bench.shelf.books.value.single { it.title == name }

    @Test
    fun marksBooksWithNewChaptersAndKeepsThePlace() {
        val night = add("夜航", 3)
        add("渡灯", 2, whole = true)
        add("旧巷", 4)
        bench.add("本机.txt", "第一章 起\n　　夜里下着雨。\n")
        bench.library.queueProgress(night.id, ReadingProgress(2, "第3章", 1, 0))
        runBlocking { bench.library.flushProgress(night.id); bench.shelf.start() }
        site += mapOf("夜航" to 5, "渡灯" to 3, "旧巷" to 4)

        updates.check()
        assertEquals("只查网页书源的书", setOf("夜航", "渡灯", "旧巷"), asked.toSet())
        assertEquals("2 本有新章节", bench.said.single())
        assertEquals(listOf(2, 1, 0), listOf("夜航", "渡灯", "旧巷").map { shelved(it).fresh })
        assertEquals(listOf(5, 3), listOf("夜航", "渡灯").map { shelved(it).chapterCount })
        assertEquals("读到的地方不动", 2, shelved("夜航").progress!!.chapterIndex)
        assertEquals("整本的还是整本", null, bench.library.online(shelved("渡灯")))
        assertEquals("边看边取的还是边看边取", 5, bench.library.online(shelved("夜航"))!!.outline.chapters.size)
        assertEquals("没有新章节的不动", 2, bench.changes.size)

        // 又多了一章：记号加起来；打开看过就去掉，存下来。
        site["夜航"] = 6
        updates.check()
        assertEquals("《夜航》有 1 章新的", bench.said.last())
        assertEquals(3, shelved("夜航").fresh)
        bench.shelf.seen(night.id)
        assertEquals(0, shelved("夜航").fresh)
        assertEquals(0, bench.library.list().single { it.id == night.id }.fresh)
        updates.check()
        assertEquals("都看过了，没有新章节", bench.said.last())
        assertEquals("取来的临时文件不留", 0, File(bench.app.cacheDir, "updates").list().orEmpty().size)
    }

    @Test
    fun aBookBeingReadIsSwappedOnlyAfterTheReaderLeaves() {
        val night = add("夜航", 3)
        runBlocking { bench.shelf.start() }
        site["夜航"] = 5
        inUse.value = setOf(night.id)
        updates.check()
        assertEquals("《夜航》有 2 章新的；正用着的，用完再接上", bench.said.single())
        assertEquals("没换上应用就关了的话，下次打开书架再查", 0L, bench.prefs.checkedAt)
        assertEquals("正在读：不在眼前换掉", 3, shelved("夜航").chapterCount)
        assertEquals(emptyList<String>(), bench.changes)
        // 还没换上又查了一次：只换一次。
        updates.check()
        inUse.value = emptySet()
        val end = System.nanoTime() + 5_000_000_000
        while (bench.changes.isEmpty() && System.nanoTime() < end) Thread.sleep(5)
        assertEquals(listOf("正文变了 ${night.id}"), bench.changes)
        while (bench.prefs.checkedAt == 0L && System.nanoTime() < end) Thread.sleep(5)
        assertEquals("换上了：照常隔四小时", time, bench.prefs.checkedAt)
        assertEquals(5, shelved("夜航").chapterCount)
        assertEquals(2, shelved("夜航").fresh)
    }

    @Test
    fun checksByItselfOnlyWhenAskedToAndNotTooOften() {
        add("夜航", 3)
        site["夜航"] = 3
        updates.auto()
        runBlocking { bench.shelf.start() }
        updates.auto()
        assertEquals("没开就不查", 0, asked.size)
        bench.shelf.updatePrefs { it.copy(autoCheck = true) }
        assertTrue(bench.prefs.shelf().autoCheck)
        updates.auto()
        updates.auto()
        assertEquals("刚查过", 1, asked.size)
        assertEquals("没有新的就不出声", emptyList<String>(), bench.said)
        time += 5 * 3_600_000L
        site.clear()
        updates.auto()
        assertEquals("连不上也不出声", emptyList<String>(), bench.said)
        time += 11 * 60_000L
        site["夜航"] = 4
        updates.auto()
        assertEquals("没网的那次不算，过一会儿再查", 3, asked.size)
        assertEquals("《夜航》有 1 章新的", bench.said.single())

        bench.shelf.setFollow(shelved("夜航").id, false)
        assertEquals("不追了：记号也去掉", 0, bench.library.list().single().fresh)
        assertFalse(bench.library.list().single().follow)
        updates.check()
        assertEquals(3, asked.size)
        assertTrue(bench.said.last(), bench.said.last().startsWith("书架上没有要检查的书"))
    }

    @Test
    fun oneBadBookDoesNotHoldUpTheOthers() {
        val lost = add("渡灯", 30)
        add("旧巷", 2)
        add("夜航", 3)
        runBlocking { bench.shelf.start() }
        site += mapOf("渡灯" to 9, "夜航" to 4)
        updates.check()
        assertEquals("《夜航》有 1 章新的，2 本没查成", bench.said.single())
        assertEquals("网站只给了一截目录：书架上的不动", 30, shelved("渡灯").chapterCount)
        assertTrue(updates.failed.value.getValue(lost.id), "对不上" in updates.failed.value.getValue(lost.id))
        site["渡灯"] = 30
        updates.check()
        assertFalse("查成了就不再写着", lost.id in updates.failed.value)
        assertEquals("没有新章节，1 本没查成，原因写在书籍详情里", bench.said.last())
        // 取到了目录、有一章没有正文：接上了，也说一声。
        site += mapOf("夜航" to 5, "旧巷" to 2)
        missing = 1
        updates.check()
        assertEquals("《夜航》有 1 章新的", bench.said.last())
        assertEquals("新的有 1 章没取到正文，过些时候点“从原文件刷新”", updates.failed.value.values.single())
        updates.check()
        assertEquals("还缺着正文，下一次检查也不抹掉", 1, updates.failed.value.size)
        updates.forget(updates.failed.value.keys.single())
        assertEquals(0, updates.failed.value.size)
        site.clear()
        updates.check()
        assertEquals("一本都没查成：先看看手机有没有网", bench.said.last())
        deleted = "旧巷"
        updates.check()
        assertEquals("有一本的书源删了，别的都连不上：还是没有网", "一本都没查成：先看看手机有没有网", bench.said.last())
        assertTrue("过十分钟就再试", time - bench.prefs.checkedAt > 3 * 3_600_000L)
        deleted = null
        // 不是没有网：照实说。
        refused = true
        updates.check()
        assertEquals("没查成：网站不让看", bench.said.last())
        time += 11 * 60_000L
        val before = asked.size
        bench.shelf.updatePrefs { it.copy(autoCheck = true) }
        updates.auto()
        assertEquals("网站不让看的，不隔十分钟就再去碰", before, asked.size)
    }

    @Test
    fun aQuietCheckBecomesVisibleWhenTheReaderAsksAndCanBeStopped() {
        add("夜航", 3)
        runBlocking { bench.shelf.start() }
        site["夜航"] = 3
        gate = CompletableDeferred()
        bench.shelf.updatePrefs { it.copy(autoCheck = true) }
        updates.auto()
        assertEquals(UpdatesModel.Checking(0, 1, quiet = true), updates.checking.value)
        updates.check()
        assertEquals(UpdatesModel.Checking(0, 1, quiet = false), updates.checking.value)
        gate!!.complete(Unit)
        assertEquals("不重查一遍，查完照读者点的那样说", listOf("夜航") to listOf("都看过了，没有新章节"), asked.toList() to bench.said.toList())
        gate = CompletableDeferred()
        updates.check()
        updates.stop()
        assertEquals(null, updates.checking.value)
        assertEquals(1, bench.said.size)
    }

    @Test
    fun aBookOpenedWhileTheNewCopyIsPreparedAlsoWaits() {
        val night = add("夜航", 3)
        runBlocking { bench.shelf.start() }
        val book = File(bench.app.cacheDir, "more.epub").also { write(it, outline("夜航", 5), whole = false) }
        assertEquals("备好了正要换时读者打开了：不换", null, bench.library.extend(night, book) { false })
        assertEquals(3, bench.library.list().single().chapterCount)
        assertEquals(2, bench.library.extend(night, book) { true })
        assertEquals("换过就不再换", 0, bench.library.extend(night, book) { true })
    }

    @Test
    fun aBookNoLongerFollowedIsLeftAlone() {
        val night = add("夜航", 3)
        runBlocking { bench.shelf.start() }
        site["夜航"] = 5
        inUse.value = setOf(night.id)
        updates.check()
        // 等着换的时候读者说不追了。
        bench.shelf.setFollow(night.id, false)
        inUse.value = emptySet()
        val temp = File(bench.app.cacheDir, "updates")
        val end = System.nanoTime() + 5_000_000_000
        while (temp.list().orEmpty().isNotEmpty() && System.nanoTime() < end) Thread.sleep(5)
        assertEquals("等着的那份已经收走", 0, temp.list().orEmpty().size)
        assertEquals(3 to 0, bench.library.list().single().let { it.chapterCount to it.fresh })
        assertEquals(emptyList<String>(), bench.changes)
    }

    @Test
    fun tellsNewChaptersFromAChangedSite() {
        fun known(items: List<WebOutline.Item>) = KnownChapters(items.map { it.name }, items.map { it.url })
        fun count(known: KnownChapters, now: List<WebOutline.Item>) = newChapters(known, now)?.items?.size
        fun item(name: String, id: Int) = WebOutline.Item(name, "https://w1.example/c/$id")
        val twenty = known(items(20))
        assertEquals(0, count(twenty, items(20)))
        assertEquals(7, count(twenty, items(27)))
        assertEquals("撤了一章，又更新了两章", 2, count(twenty, items(22).filterIndexed { i, _ -> i != 8 }))
        assertEquals("撤的正是最后一章", 1, count(twenty, items(21).filterIndexed { i, _ -> i != 19 }))
        assertEquals("网址换了，章名还认得", 1, count(twenty, items(21).map { WebOutline.Item(it.name, it.url + "?t=1") }))
        assertEquals("整本的只有章名", 1, count(KnownChapters(items(3).map { it.name }), items(4)))
        assertEquals("第二卷又从第1章数起", 5, count(twenty, items(20) + (1..5).map { item("第${it}章", 100 + it) }))
        assertEquals("只有章名时也一样", 5, count(KnownChapters(twenty.names), items(20) + (1..5).map { item("第${it}章", 100 + it) }))
        val leave = items(9) + item("请假条", 90) + items(20).drop(9)
        assertEquals("又一张请假条", listOf("请假条"), newChapters(known(leave), leave + item("请假条", 91))!!.items.map { it.name })
        assertEquals("旧的那张撤了，又来一张新的", 1, count(known(leave), items(20) + item("请假条", 91)))
        val pinned = item("感言", 95)
        val whole = KnownChapters((items(20) + pinned).map { it.name })
        assertEquals("感言挪到了最前面：原来的不再接一遍", listOf("第21章"), newChapters(whole, listOf(pinned) + items(21))!!.items.map { it.name })
        assertEquals("撤了末尾的请假条，更了几章又请假：中间几章不能漏", 5,
            count(known(items(20) + item("请假条", 90)), items(23) + item("请假条", 91) + item("第24章", 24)))
        assertEquals("插在中间的数得出来", 2, newChapters(twenty, items(8) + item("补一", 96) + item("补二", 97) + items(20).drop(8))!!.inside)
        assertEquals("改了章名的不算", 0, newChapters(KnownChapters(twenty.names), items(21).mapIndexed { i, c -> if (i == 4) item("改名", 5) else c })!!.inside)
        assertEquals("只给了一小截", null, count(twenty, items(6)))
        assertEquals("全变了", null, count(twenty, items(30).map { WebOutline.Item("新" + it.name, it.url + "x") }))
        assertEquals("短书也不能几乎全丢", null, count(known(items(3)), items(3).takeLast(1) + (9..12).map { item("第${it}章", it) }))
    }
}
