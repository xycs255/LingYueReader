package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookFormat
import com.xycs.lingyuereader.data.Chapter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

/** 合并后的搜索（[BookSearch]）：两个范围各留各的结果，换词、离开时停得掉。两条线程都由测试一步步推，不靠等。 */
class BookSearchTest {
    /** 排着队、叫一声才跑一件的线程。 */
    private class Queue : CoroutineDispatcher() {
        private val tasks = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { tasks += block }
        fun step() = tasks.removeFirst().run()
        fun drain() { while (tasks.isNotEmpty()) step() }
    }

    private val main = Queue()
    private val worker = Queue()

    private fun entry(id: String, title: String, format: BookFormat = BookFormat.TXT) = BookEntry(id, title, null, format, emptyList(), 0, 0, 1, 100, null)

    private val shelf = listOf(entry("a", "渡灯"), entry("b", "夜渡"), entry("p", "图册", BookFormat.CBZ), entry("c", "柳岸"))
    private val texts = mutableMapOf(
        "a" to "林月提着灯，沈默撑船。灯灭了。",
        "b" to "老周在渡口点灯。",
        "p" to "灯",
        "c" to "杜娘等着顾长风。",
    )

    /** 取过哪几本书的正文（按次序）：搜一本记一次。 */
    private val read = mutableListOf<String>()

    private fun search(bookId: String?, onRead: (String) -> Unit = {}) = BookSearch(bookId, CoroutineScope(main), worker, { shelf }) { book ->
        read += book.id
        onRead(book.id)
        BookContent(null, null, listOf(Chapter("第一章", listOf(Block.Para(texts.getValue(book.id))))))
    }

    /** 两条线程都跑到没活可干。 */
    private fun settle() = repeat(20) { main.drain(); worker.drain() }

    private fun SearchResult.titles() = books.map { it.entry.title to it.hits.size }

    @Test
    fun switchingScopeCarriesTheWordAndNeverSearchesItTwice() {
        val search = search("a")
        assertEquals(SearchScope.Book, search.state.value.scope)
        search.submit(" 灯 ")
        settle()
        assertEquals("灯", search.state.value.shown.query)
        assertEquals(listOf("渡灯" to 2), search.state.value.shown.titles())
        assertEquals(listOf("a"), read)

        // 切到书架：带着同一个词直接搜，整本是图的不搜。
        search.select(SearchScope.Shelf, "灯")
        assertTrue(search.state.value.shown.running)
        settle()
        assertEquals(listOf("渡灯" to 2, "夜渡" to 1), search.state.value.shown.titles())
        assertEquals(listOf("a", "a", "b", "c"), read)

        // 来回切：两边的结果都还在，一本都没再读。
        search.select(SearchScope.Book, "灯")
        assertEquals(listOf("渡灯" to 2), search.state.value.shown.titles())
        search.select(SearchScope.Shelf, "灯")
        settle()
        assertEquals(3, search.state.value.shown.found)
        assertEquals(4, read.size)

        // 本书换了词，切到书架按新词搜。
        search.select(SearchScope.Book, "灯")
        search.submit("沈默")
        search.select(SearchScope.Shelf, "沈默")
        settle()
        assertEquals(listOf("渡灯" to 1), search.state.value.shown.titles())
        assertEquals("沈默", search.state.value.of(SearchScope.Book).query)
    }

    @Test
    fun switchingWhileStillSearchingKeepsBothGoing() {
        val search = search("a")
        search.submit("灯")
        main.drain()
        search.select(SearchScope.Shelf, "灯")
        search.select(SearchScope.Book, "灯")
        settle()
        assertEquals(2, search.state.value.of(SearchScope.Book).found)
        assertEquals(3, search.state.value.of(SearchScope.Shelf).found)
        assertEquals("各搜各的一遍，没有重来", 4, read.size)
    }

    @Test
    fun switchingWithoutAWordOnlySwitches() {
        val search = search("a")
        search.select(SearchScope.Shelf, "  ")
        settle()
        assertEquals(SearchState(SearchScope.Shelf), search.state.value)
        assertTrue(read.isEmpty())
    }

    @Test
    fun anOldWordNeverOverwritesTheNewOne() {
        val search = search("a")
        search.submit("灯")
        main.drain()
        // 旧词已经在后台搜完，结果正排着队要写回来，这时换了词。
        worker.drain()
        search.submit("沈默")
        settle()
        assertEquals("沈默", search.state.value.shown.query)
        assertEquals(listOf("沈默"), search.state.value.shown.books.single().hits.map { it.match })

        // 清空也一样：搜到一半的不再写回来。
        search.submit("灯")
        main.drain()
        search.submit("")
        settle()
        assertEquals(SearchResult(), search.state.value.shown)
    }

    @Test
    fun aNewWordStopsTheOtherScopeToo() {
        val search = search("a")
        search.submit("灯")
        search.select(SearchScope.Shelf, "灯")
        main.drain()
        worker.step()
        search.select(SearchScope.Book, "沈默")
        settle()
        // 书架那边搜旧词搜到一半：停下，不留半截结果；切过去按新词搜。
        assertEquals(SearchResult(), search.state.value.of(SearchScope.Shelf))
        assertFalse("旧词没有接着搜完书架", "c" in read)
        search.select(SearchScope.Shelf, "沈默")
        settle()
        assertEquals(listOf("渡灯" to 1), search.state.value.shown.titles())
    }

    @Test
    fun leavingStopsAndComingBackContinuesFromWhereItStopped() {
        val search = search(null)
        assertEquals("从书架进来只搜书架", SearchScope.Shelf, search.state.value.scope)
        search.submit("灯")
        main.drain()
        worker.drain()
        main.drain()
        assertEquals(1, search.state.value.shown.done)
        search.stop()
        settle()
        assertEquals("离开后不再往下搜", listOf("a"), read)
        assertEquals(1, search.state.value.shown.done)

        search.resume()
        settle()
        assertFalse(search.state.value.shown.running)
        assertEquals(listOf("渡灯" to 2, "夜渡" to 1), search.state.value.shown.titles())
        assertEquals("搜过的那本没有重搜", listOf("a", "b", "c"), read)
        search.resume()
        settle()
        assertEquals("搜完了的不再动", 3, read.size)
    }

    @Test
    fun unreadableBooksAreSkippedAndRetriedOnlyWhenNothingCouldBeRead() {
        var broken = setOf("a")
        val search = search("a") { if (it in broken) error("读不出来") }
        search.submit("灯")
        settle()
        assertNotNull(search.state.value.shown.error)
        // 书架上别的书照样搜到，不算出错。
        search.select(SearchScope.Shelf, "灯")
        settle()
        assertNull(search.state.value.shown.error)
        assertEquals(listOf("夜渡" to 1), search.state.value.shown.titles())
        // 出过错的不算搜过：切回去再搜一次。
        broken = emptySet()
        search.select(SearchScope.Book, "灯")
        settle()
        assertNull(search.state.value.shown.error)
        assertEquals(2, search.state.value.shown.found)
    }

    @Test
    fun longListsSayThereIsMore() {
        texts["b"] = "灯".repeat(21)
        texts["a"] = "灯".repeat(300)
        val search = search("a")
        search.submit("灯")
        search.select(SearchScope.Shelf, "灯")
        settle()
        // 本书正好 300 处，列全了；书架一本只列 20 处，后面还有。
        assertEquals(listOf(300 to false), search.state.value.of(SearchScope.Book).books.map { it.hits.size to it.more })
        assertEquals(listOf(20 to true, 20 to true), search.state.value.shown.books.map { it.hits.size to it.more })
    }
}
