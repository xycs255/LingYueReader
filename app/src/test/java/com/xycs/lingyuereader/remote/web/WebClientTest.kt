package com.xycs.lingyuereader.remote.web

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.RemoteItem
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections

/** 连本机的假书站：搜索、分类、取整本、断了接着取、刷新、遇到限制时停下。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class WebClientTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var server: HttpServer
    private val seen = Collections.synchronizedList(mutableListOf<String>())
    private val cookies = Collections.synchronizedList(mutableListOf<String?>())
    @Volatile private var broken: Pair<String, Int>? = null
    @Volatile private var newChapter = false
    @Volatile private var robots = ""

    private fun page(path: String, query: String?): String? = when (path) {
        "/robots.txt" -> robots
        "/search" -> """<div class="book"><a href="/b/1">渡灯</a><span class="by">作者：林月</span><p class="intro">$query</p></div><div class="book"><a>没有地址</a></div>"""
        "/list/1", "/list/2" -> """<div class="book"><a href="/b/${path.last()}">第${path.last()}页的书</a></div>"""
        "/list/3" -> "<p>没有了</p>"
        "/b/1" -> """<span class="by">作者：林月</span><a id="toc" href="/toc/1">目录</a>"""
        "/toc/1" -> """<ul class="chapters"><li><a href="/c/1">第一章 河灯</a></li><li><a href="/c/2">第二章 夜雨</a></li></ul><a id="more" href="/toc/2">下一页</a>"""
        "/toc/2" -> """<ul class="chapters"><li><a href="/c/3">第三章 渡口</a></li><li><a href="/c/9">付费章</a><i class="vip">付费</i></li>${if (newChapter) """<li><a href="/c/4">第四章 天明</a></li>""" else ""}</ul>"""
        "/c/1" -> """<div id="body"><p>第一章 河灯</p><p>沈默提着灯。</p>本站提示：收藏本站</div><a id="next" href="/c/1_2">下一页</a>"""
        "/c/1_2" -> """<div id="body"><p>河面起了雾。</p></div><a id="next" href="/c/2">下一章</a>"""
        "/c/2" -> """<div id="body">雨下了一夜。<br>船没有来。</div>"""
        "/c/3" -> """<div id="body"><p>老周在渡口等着。</p></div>"""
        "/api/find" -> """{"books":[{"id":5,"name":"旧巷","by":"老周"},{"id":6,"name":"夜航","by":"沈默"}]}"""
        "/api/toc" -> """{"list":[{"cid":"x","t":"第一章"},{"cid":"y","t":"第二章"}]}"""
        "/api/key" -> "k"
        "/api/text" -> """{"text":"${query}"}"""
        "/c/4" -> """<div id="body"><p>天亮了。</p></div>"""
        else -> null
    }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                val path = ex.requestURI.path
                seen += path
                cookies += ex.requestHeaders.getFirst("Cookie")
                val body = page(path, ex.requestURI.query)
                val code = broken?.takeIf { it.first == path }?.second ?: if (body == null) 404 else 200
                val bytes = body.orEmpty().toByteArray()
                ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            start()
        }
    }

    @After fun stop() = server.stop(0)

    private val site get() = "http://127.0.0.1:${server.address.port}"
    private fun catalog() = Catalog("w1", CatalogKind.WEB, "测试书站", site, rules = JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", site).put("header", """{"Cookie":"login=1"}""").toString())
    private fun client() = WebClient(temp.root, minPause = 0L)
    private fun WebClient.book() = runBlocking { search(catalog(), "渡灯").items.single() as RemoteItem.Book }

    @Test
    fun searchesAndBrowsesCategoriesPageByPage() = runBlocking {
        val client = client()
        val book = client.book()
        assertEquals("渡灯", book.title)
        assertEquals("林月", book.author)
        assertEquals("q=渡灯", book.summary)
        val home = client.page(catalog(), site)
        val list = client.page(catalog(), (home.items.single() as RemoteItem.Folder).url)
        assertEquals("公版", list.title)
        assertEquals("第1页的书", list.items.single().title)
        val second = client.page(catalog(), list.next!!)
        assertEquals("第2页的书", second.items.single().title)
        assertEquals(null, client.page(catalog(), second.next!!).next)
        assertTrue("不带登录状态", cookies.all { it == null })
    }

    @Test
    fun wholeBookGoesToTheShelfAndRefreshOnlyFetchesNewChapters() {
        val context: Context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "books").deleteRecursively()
        val client = client()
        val file = client.book().files.single()
        val steps = mutableListOf<Pair<Int, Int>>()
        val taken = runBlocking { client.take(catalog(), file.url) { a, b -> steps += a to b } }
        assertEquals(WebClient.Taken(3, 0, 1), taken)
        assertEquals(3 to 3, steps.last())

        val library = Library(context)
        library.remote = { client.open(it, listOf(catalog())) }
        val entry = library.add(listOf(Library.Picked(Uri.parse(file.url), file.name)), null)
        assertEquals("渡灯", entry.title)
        assertEquals("林月", entry.author)
        assertEquals(3, entry.chapterCount)
        val content = library.content(entry)
        assertEquals(listOf("第一章 河灯", "第二章 夜雨", "第三章 渡口"), content.chapters.map { it.title })
        val text = content.chapters[0].blocks.joinToString("|") { it.toString() }
        assertTrue(text, "沈默提着灯。" in text && "河面起了雾。" in text && "本站提示" !in text && "雨下了" !in text)

        seen.clear()
        assertEquals(0, library.refresh(entry).changed)
        assertTrue("存过的章节不再取：$seen", seen.none { it.startsWith("/c/") })
        newChapter = true
        assertEquals(1, library.refresh(entry).changed)
        assertEquals(listOf("/c/4"), seen.filter { it.startsWith("/c/") })
        assertEquals(4, library.list().single().chapterCount)
    }

    /** 接口站：目录、正文都靠脚本和变量拼出来，正文里还要另取一次。 */
    @Test
    fun scriptedSourceDownloadsAWholeBook() = runBlocking {
        val rules = JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", site).put("exploreUrl", "@js:JSON.stringify([{title: '脚本分类', url: '/list/1'}])")
            .put("header", "@js:JSON.stringify({'X-From': baseUrl, 'Cookie': 'a=1'})")
            .put("searchUrl", "@js:'/api/find?q=' + java.encodeURI(key)")
            .put("ruleSearch", JSONObject("""{"bookList":"$.books","name":"$.name","author":"$.by","bookUrl":"@put:{\"bid\":\"$.id\"}/api/toc?b={{$.id}}"}"""))
            .put("ruleBookInfo", JSONObject())
            .put("ruleToc", JSONObject("""{"chapterList":"<js>JSON.parse(result).list</js>","chapterName":"$.t","chapterUrl":"@js:java.put('cid', result.cid); '/api/text?c=' + result.cid"}"""))
            .put("ruleContent", JSONObject("""{"content":"$.text@js:result + '|' + java.get('bid') + java.get('cid') + java.ajax('/api/key') + '|' + chapter.title + '|' + book.name"}"""))
        val catalog = catalog().copy(rules = rules.toString())
        val client = client()
        assertEquals("脚本分类", (client.page(catalog, site).items.single() as RemoteItem.Folder).title)
        val book = client.search(catalog, "巷").items.first() as RemoteItem.Book
        assertEquals("旧巷" to "老周", book.title to book.author)
        assertEquals(WebClient.Taken(2, 0, 0), client.take(catalog, book.files.single().url))
        val chapters = temp.root.walk().filter { it.isFile && it.extension == "" }.map { it.readText() }.sorted().toList()
        assertEquals(listOf("c=x|5xk|第一章|旧巷", "c=y|5yk|第二章|旧巷"), chapters)
        assertTrue("不带登录状态", cookies.all { it == null })
    }

    @Test
    fun stopsAtARefusalAndResumesLater() {
        val client = client()
        val url = client.book().files.single().url
        broken = "/c/2" to 403
        val e = runCatching { runBlocking { client.take(catalog(), url) } }.exceptionOrNull()
        assertTrue(e?.message, e!!.message!!.startsWith("取到第 2 章时停下了") && "不绕过" in e.message!!)
        broken = null
        seen.clear()
        runBlocking { client.take(catalog(), url) }
        assertEquals(listOf("/c/2", "/c/3"), seen.filter { it.startsWith("/c/") })
    }

    @Test
    fun aMissingChapterLeavesANoteInsteadOfLosingTheBook() {
        val client = client()
        val url = client.book().files.single().url
        broken = "/c/2" to 404
        assertEquals(1, runBlocking { client.take(catalog(), url) }.missing)
        broken = null
        // 没取到的不算取过：下次再试。
        assertEquals(0, runBlocking { client.take(catalog(), url) }.missing)
    }

    @Test
    fun obeysRobots() {
        robots = "User-agent: *\nDisallow: /search"
        try {
            client().book()
            fail("应当停下")
        } catch (e: Exception) {
            assertTrue(e.message, "robots.txt" in e.message!!)
        }
        assertEquals(listOf("/robots.txt"), seen.toList())
    }
}
