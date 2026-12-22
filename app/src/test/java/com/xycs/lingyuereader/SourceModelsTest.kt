package com.xycs.lingyuereader

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import com.xycs.lingyuereader.remote.web.WebClient.Step
import com.xycs.lingyuereader.remote.web.WebRulesTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config

/** 一起搜和书源体检的状态，网站用假的。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceModelsTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val store = CatalogStore(ApplicationProvider.getApplicationContext())
    private fun source(id: String) = Catalog(id, CatalogKind.WEB, "书站$id", "https://$id.example")
    private fun book(source: String, title: String, author: String?) =
        RemoteItem.Book(title, author, null, null, listOf(RemoteFile("webbook://$source/$title", "$title.epub", "整本")))

    @Test
    fun mergesTheSameBookAndPutsTheClosestFirst() {
        val answers = List(3) { CompletableDeferred<RemotePage>() }
        val model = SourceSearchModel(scope, { c, _, _ -> answers[c.id.toInt()].await() }, store)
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
        assertEquals(listOf("1" to "网站出错（500）"), done.failed)
    }

    @Test
    fun aNewSearchDropsTheOldOneAndSlowSourcesDoNotHoldItUp() {
        val old = CompletableDeferred<RemotePage>()
        val model = SourceSearchModel(scope, { c, q, _ -> if (q == "旧巷") old.await() else if (c.id == "1") awaitCancellation() else RemotePage("", listOf(book("0", q, null))) }, store, limitMs = 50)
        model.start("旧巷", listOf(source("0")))
        model.start("夜航", listOf(source("0"), source("1")))
        old.complete(RemotePage("", listOf(book("0", "旧巷", null))))
        com.xycs.lingyuereader.testing.waitUntil("搜完") { !model.state.value!!.running }
        assertEquals(listOf("夜航"), model.state.value!!.books.map { it.book.title })
        assertEquals("等太久没有回应", model.state.value!!.failed.single().second)
    }

    /** 滚到底：还有下一页的才接着取，接在后面，不把前面的挤走；都到头了就不再取。 */
    @Test
    fun takesTheNextPageOnlyFromSourcesThatHaveOne() {
        val asked = mutableListOf<String>()
        val model = SourceSearchModel(scope, { c, _, page ->
            asked += c.id + page
            RemotePage("", listOf(book(c.id, if (page == 1) "渡灯人" else "渡灯", c.id)), next = "more".takeIf { c.id == "0" && page == 1 })
        }, store)
        model.start("渡灯", listOf(source("0"), source("1")))
        model.more()
        model.more()
        assertEquals(listOf("01", "11", "02"), asked)
        assertEquals(listOf("渡灯人", "渡灯人", "渡灯"), model.state.value!!.books.map { it.book.title })
        assertFalse(model.state.value!!.running)
    }

    @Test
    fun remembersWhatWasSearchedAndWhere() {
        val can = List(3) { source("abc"[it].toString()).copy(canSearch = true) }
        val list = listOf(can[0].copy(groups = listOf("公版")), can[1].copy(groups = listOf("公版"), skipped = true), can[2], source("d"))
        assertEquals(listOf("a", "c"), SourceScope.All.of(list).map { it.id })
        assertEquals(listOf("a"), SourceScope.Group("公版").of(list).map { it.id })
        assertEquals("单挑一个时停用的也搜", listOf("b"), SourceScope.One("b").of(list).map { it.id })
        val model = SourceSearchModel(scope, { c, q, _ -> RemotePage("", listOf(book(c.id, q, null), book(c.id, "旧巷", "渡灯客"), book(c.id, "夜航", null))) }, store)
        listOf("夜航", "渡灯", "夜航", "渡灯").forEach { model.start(it, list.take(1)) }
        assertEquals(listOf("渡灯", "旧巷"), model.state.value!!.shown(precise = true).map { it.book.title })
        model.within(SourceScope.Group("公版"))
        model.precise(true)
        val again = SourceSearchModel(scope, { _, _, _ -> awaitCancellation() }, store)
        assertEquals(listOf("渡灯", "夜航"), again.history.value)
        assertEquals(SourceScope.Group("公版"), again.within.value)
        assertTrue(again.precise.value)
        again.forget("渡灯")
        assertEquals(listOf("夜航"), store.searched)
    }

    private fun json(url: String, name: String, updated: Long = 0) =
        JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", url).put("bookSourceName", name).put("lastUpdateTime", updated)

    /** 链接里可以是书源，也可以是一份清单；已有的认出来，标明有没有更新，没更新的不勾。 */
    @Test
    fun importsFromLinksAndTellsWhatIsNew() {
        val web = mapOf(
            "https://a.example/list.json" to """{"sourceUrls":["https://a.example/1.json","https://a.example/2.json"]}""",
            "https://a.example/1.json" to JSONArray().put(json("https://one.example", "一站", 5)).put(json("https://two.example", "二站", 5)).toString(),
            "https://a.example/2.json" to json("https://three.example", "三站").toString(),
        )
        val have = listOf("https://one.example" to 5L, "https://two.example" to 3L).map { (u, t) -> Catalog(kind = CatalogKind.WEB, name = "旧名", url = u).withRules(json(u, "旧名", t).toString()) }
        val added = mutableListOf<SourceImport.Item>()
        val model = SourceImportModel(scope, Dispatchers.Unconfined, { web[it] ?: throw RemoteException("链接里没有东西了（404）") }, { have }, store, { added += it }, { said += it })
        store.webAgreed = true
        model.read { "legado://import/bookSource?src=https%3A%2F%2Fa.example%2Flist.json" }
        val got = model.state.value!!
        assertEquals(listOf("一站" to SourceImport.State.SAME, "二站" to SourceImport.State.UPDATED, "三站" to SourceImport.State.NEW), got.items.map { it.found.name to it.state })
        assertEquals(setOf(1, 2), got.picked)
        assertEquals("记着链接，下次点一下就更新", listOf("https://a.example/list.json"), store.links)
        model.confirm {}
        assertEquals(listOf("二站", "三站"), added.map { it.found.name })
        assertNull(model.state.value)

        model.read { "https://a.example/gone.json" }
        assertEquals("链接里没有东西了（404）", said.last())
        assertEquals("取不到的不记", 1, store.links.size)
        assertFalse(model.busy.value)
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
