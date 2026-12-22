package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import com.xycs.lingyuereader.remote.web.WebClient.Step
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config

/** 一起搜和书源体检的状态，网站用假的。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceModelsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private fun source(id: String) = Catalog(id, CatalogKind.WEB, "书站$id", "https://$id.example")
    private fun book(source: String, title: String, author: String?) =
        RemoteItem.Book(title, author, null, null, listOf(RemoteFile("webbook://$source/$title", "$title.epub", "整本")))

    @Test
    fun mergesTheSameBookAndPutsTheClosestFirst() {
        val answers = List(3) { CompletableDeferred<RemotePage>() }
        val model = SourceSearchModel(scope, { c, _ -> answers[c.id.toInt()].await() })
        val sources = List(3) { source("$it") }
        model.start(" 渡灯 ", sources)
        assertEquals("渡灯", model.state.value!!.query)
        answers[2].complete(RemotePage("", listOf(book("2", "今日推荐", null), book("2", "渡灯人", "老周"), book("2", "渡灯", "林月"), book("2", "《渡灯》", "林 月"))))
        assertEquals(listOf("渡灯", "渡灯人", "今日推荐"), model.state.value!!.books.map { it.book.title })
        assertTrue(model.state.value!!.running)
        answers[0].complete(RemotePage("", listOf(book("0", "渡灯", "杜娘"), book("0", "渡 灯", "林月"))))
        answers[1].completeExceptionally(RemoteException("网站出错（500）"))
        val done = model.state.value!!
        assertFalse(done.running)
        assertEquals("先搜到的不被挤走，同名不同作者的不混", listOf("林月", "杜娘", "老周", null), done.books.map { it.book.author })
        assertEquals("一个书源只算一次", listOf("2", "0"), done.books.first().hits.map { it.catalogId })
        assertEquals(listOf("书站1" to "网站出错（500）"), done.failed)
    }

    @Test
    fun aNewSearchDropsTheOldOneAndSlowSourcesDoNotHoldItUp() {
        val old = CompletableDeferred<RemotePage>()
        val model = SourceSearchModel(scope, { c, q -> if (q == "旧巷") old.await() else if (c.id == "1") awaitCancellation() else RemotePage("", listOf(book("0", q, null))) }, limitMs = 50)
        model.start("旧巷", listOf(source("0")))
        model.start("夜航", listOf(source("0"), source("1")))
        old.complete(RemotePage("", listOf(book("0", "旧巷", null))))
        com.xycs.lingyuereader.testing.waitUntil("搜完") { !model.state.value!!.running }
        assertEquals(listOf("夜航"), model.state.value!!.books.map { it.book.title })
        assertEquals("等太久没有回应", model.state.value!!.failed.single().second)
    }

    private val kept = mutableMapOf<String, Catalog.Health>()
    private val said = mutableListOf<String?>()
    private fun checking(check: suspend (Catalog) -> List<Step>) = SourceCheckModel(scope, { c, _ -> check(c) }, { kept += it }, { said += it })
    private val all = listOf(Step("搜索", true, ""), Step("目录", true, ""), Step("正文", true, ""))

    @Test
    fun saysWhichSourcesAreBrokenAndWhere() {
        val model = checking { c ->
            when (c.id) { "a" -> all; "b" -> listOf(Step("搜索", false, "搜不到")) + all.drop(1); else -> all.take(1) + Step("目录", false, "网站出错（500）") }
        }
        model.start(listOf(source("a"), source("b"), source("c")))
        assertFalse(model.running.value)
        assertEquals(Catalog.Health(false, ""), kept["a"])
        assertEquals("能读，但搜索不行", Catalog.Health(false, "搜索：搜不到"), kept["b"])
        assertEquals(Catalog.Health(true, "目录：网站出错（500）"), kept["c"])
        assertTrue(model.checks.value.getValue("c").text(source("c")).endsWith("✓ 搜索：\n✗ 目录：网站出错（500）"))
        // 存得下、读得回。
        source("c").copy(skipped = true, health = kept["c"]).let { assertEquals(it, Catalog.fromJson(it.toJson())) }
        source("a").let { assertEquals(it, Catalog.fromJson(it.toJson())) }
    }

    /** 手机没有网时整批都连不上：不记成坏的。只查一个时照实记。 */
    @Test
    fun beingOfflineDoesNotCondemnEverySource() {
        val model = checking { listOf(Step("搜索", false, "找不到网站")) }
        model.start(listOf(source("a"), source("b")))
        assertTrue(kept.isEmpty())
        assertTrue(said.single()!!.contains("有没有网"))
        model.start(listOf(source("a")))
        assertTrue(kept.getValue("a").broken)
    }

    @Test
    fun stoppingKeepsWhatIsAlreadyKnown() {
        val model = checking { c -> if (c.id == "a") all else awaitCancellation() }
        model.start(listOf(source("a"), source("b")))
        assertTrue(model.running.value)
        model.stop()
        assertFalse(model.running.value)
        assertEquals(setOf("a"), kept.keys)
        assertNull("没查完的不算", model.checks.value["b"])
    }
}
