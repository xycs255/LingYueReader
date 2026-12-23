package com.xycs.lingyuereader.remote.web

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.ai.chapterExcerpt
import com.xycs.lingyuereader.data.BookParser
import com.xycs.lingyuereader.data.ChapterMatch
import com.xycs.lingyuereader.data.EpubParser
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Note
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.TextAnchor
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.RemoteItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import com.xycs.lingyuereader.remote.RemoteException
import org.junit.Assert.assertThrows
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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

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
    /** 每个请求慢多少毫秒；同时最多有几个在路上；各章是什么时候来要的。 */
    @Volatile private var slow = 0L
    private val inside = AtomicInteger()
    private val most = AtomicInteger()
    private val times = Collections.synchronizedList(mutableListOf<Long>())
    /** 还要回绝几次“太多了”。 */
    private val refusals = AtomicInteger()

    /** 登录以后才给看全文的那几页；登录状态存在 [jar] 里。 */
    @Volatile private var member = false
    private val jar = HashMap<String, String>()
    private val login = object : LoginCookies {
        override fun read(url: String) = jar[Uri.parse(url).host].orEmpty()
        override fun write(url: String, cookie: String) { jar[Uri.parse(url).host!!] = cookie.substringBefore(';') }
        override fun forget(url: String) { jar -= Uri.parse(url).host!! }
        override fun clear() = jar.clear()
    }

    private fun page(path: String, query: String?): String? = when (path) {
        "/m/toc" -> """<ul class="chapters"><li><a href="/m/1">第一章</a></li><li><a href="/m/2">第二章</a><i class="vip">付费</i><b class="paid">true</b></li><li><a href="/m/3">第三章</a><i class="vip">付费</i></li></ul>"""
        "/x/toc" -> """<ul class="chapters"><li><a href="/x/0">写在前面</a></li><li><a href="/x/1">第1章 河灯</a></li><li><a href="/x/2">第2章 夜雨</a></li><li><a href="/x/3">第3章 渡口</a></li></ul>"""
        "/x/2" -> """<div id="body"><p>另一家的夜雨。</p></div>"""
        "/m/1" -> if (member) """<div id="body"><p>沈默提着灯，走到了渡口。</p></div>""" else """<div id="body"><p>沈默提着灯……</p></div>"""
        "/m/2" -> """<div id="body"><p>买过的一章。</p></div>"""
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
        "/login" -> if (query == "u=林月&p=灯") "ok" else "no"
        "/code.png" -> "图"
        "/w/1" -> "<p>空壳</p>"
        "/api/text" -> """{"text":"${query}"}"""
        "/c/4" -> """<div id="body"><p>天亮了。</p></div>"""
        // 一本长书：目录分四页，每页底下列着全部页码；正文分三页，也一次列全。
        "/toc/long", "/toc/long2", "/toc/long3", "/toc/long4" -> {
            val at = path.last().digitToIntOrNull() ?: 1
            "<ul class=\"chapters\">" + (at * 10 - 9..at * 10).joinToString("") { """<li><a href="/l/$it">第${it}章</a></li>""" } + "</ul>" +
                listOf("long", "long2", "long3", "long4").joinToString("") { """<a class="page" href="/toc/$it">页</a>""" }
        }
        else -> Regex("/l/(\\d+)(?:_(\\d))?").matchEntire(path)?.let { m ->
            """<div id="body"><p>第${m.groupValues[1]}章第${m.groupValues[2].ifEmpty { "1" }}页。</p></div>""" +
                (if (m.groupValues[1] == "7") "<a class=\"page\" href=\"/l/7_2\">2</a><a class=\"page\" href=\"/l/7_3\">3</a>" else "")
        }
    }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { ex ->
                val path = ex.requestURI.path
                seen += path
                most.accumulateAndGet(inside.incrementAndGet(), ::maxOf)
                if (path.startsWith("/l/")) times += System.nanoTime() / 1_000_000
                if (slow > 0) Thread.sleep(slow)
                inside.decrementAndGet()
                cookies += ex.requestHeaders.getFirst("Cookie")
                member = ex.requestHeaders.getFirst("Cookie").orEmpty().split("; ").contains("sid=1")
                if (path == "/m/toc" && member) ex.responseHeaders.add("Set-Cookie", "sid=1; Path=/")
                if (path == "/away") {
                    ex.responseHeaders.add("Location", "http://localhost:${server.address.port}/c/4")
                    ex.sendResponseHeaders(302, -1)
                    ex.close()
                    return@createContext
                }
                val body = page(path, ex.requestURI.query)
                val code = broken?.takeIf { it.first == path }?.second
                    ?: if (path.startsWith("/l/") && refusals.getAndUpdate { maxOf(0, it - 1) } > 0) 429 else if (body == null) 404 else 200
                val bytes = body.orEmpty().toByteArray()
                ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                ex.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            start()
        }
    }

    @After
    fun stop() {
        server.stop(0)
        (server.executor as ExecutorService).shutdownNow()
    }

    private val site get() = "http://127.0.0.1:${server.address.port}"
    private fun catalog() = Catalog("w1", CatalogKind.WEB, "测试书站", site, rules = JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", site).put("header", """{"Cookie":"login=1"}""").toString())
    private fun client(most: Int = WebClient.MOST) = WebClient(temp.root, most = { most }, gap = 0L, again = 1L)
    /** 那本长书（四十章）。 */
    private fun long(rate: String = "") = catalog().copy(rules = JSONObject(catalog().rules).put("concurrentRate", rate).apply {
        getJSONObject("ruleToc").put("nextTocUrl", ".page@href")
        getJSONObject("ruleContent").put("nextContentUrl", ".page@href")
    }.toString())
    private fun longUrl() = WebClient.bookUrl("w1", "$site/toc/long", "夜航", "顾长风")
    private fun emptyShelf(): Library {
        val context: Context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "books").deleteRecursively()
        return Library(context)
    }
    private fun WebClient.book() = runBlocking { search(catalog(), "渡灯").items.single() as RemoteItem.Book }

    @Test
    fun searchesAndBrowsesCategoriesPageByPage() = runBlocking {
        val client = client()
        val book = client.book()
        assertEquals("渡灯", book.title)
        assertEquals("林月", book.author)
        assertEquals("q=渡灯", book.summary)
        val shelf = client.categories(catalog()).single()
        val list = client.explore(catalog(), shelf, 1)
        assertEquals("公版", list.title)
        assertEquals("第1页的书", list.items.single().title)
        assertTrue(list.next != null)
        assertEquals("第2页的书", client.explore(catalog(), shelf, 2).items.single().title)
        assertEquals("翻到头了", null, client.explore(catalog(), shelf, 3).next)
        assertTrue("不带登录状态", cookies.all { it == null })
    }

    @Test
    fun wholeBookGoesToTheShelfAndRefreshOnlyFetchesNewChapters() {
        val client = client()
        val file = client.book().files.single()
        val steps = mutableListOf<Pair<Int, Int>>()
        val taken = runBlocking { client.take(catalog(), file.url) { a, b -> steps += a to b } }
        assertEquals(WebClient.Taken(3, 0, 1), taken)
        assertEquals(3 to 3, steps.last())

        val library = emptyShelf()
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

    /** 追更：先只看目录，再把新的几章接在书架上那本的末尾；原来的不重取、不改动，网站撤下的也还在。 */
    @Test
    fun appendsNewChaptersAndLeavesTheRestAlone() {
        val client = client()
        val file = client.book().files.single()
        runBlocking { client.take(catalog(), file.url) }
        val library = emptyShelf()
        library.remote = { client.open(it, listOf(catalog())) }
        val entry = library.add(listOf(Library.Picked(Uri.parse(file.url), file.name)), null)
        fun texts(e: BookEntry) = library.content(e).chapters.map { c -> c.title + c.blocks.joinToString { it.toString() } }
        val before = texts(entry)

        // 取过的章节全被系统清掉了，网站又撤下了第二章。
        temp.root.listFiles()!!.forEach { it.deleteRecursively() }
        newChapter = true
        seen.clear()
        val outline = runBlocking { client.look(catalog(), file.url) }.let { o -> WebOutline(o.url, o.title, o.author, o.intro, o.chapters.filter { "夜雨" !in it.name }, 0, o.variables, o.book) }
        assertTrue("只看目录：$seen", seen.none { it.startsWith("/c/") })
        val shelved = library.webBook(entry)!!
        val fresh = newChapters(library.webChapters(shelved)!!, outline.chapters)!!.items
        assertEquals(listOf("第四章 天明"), fresh.map { it.name })
        val into = File(temp.root, "new/book.epub")

        broken = "/c/4" to 404
        val empty = runCatching { runBlocking { client.append(catalog(), outline, fresh, shelved, into) } }.exceptionOrNull()
        assertTrue("没取到正文的不接：$empty", empty is RemoteException && !into.exists())
        broken = null
        seen.clear()
        assertEquals(WebClient.Taken(1, 0, 0), runBlocking { client.append(catalog(), outline, fresh, shelved, into) })
        assertEquals(listOf("/c/4"), seen.filter { it.startsWith("/c/") })
        assertEquals("中间文件不留", listOf("book.epub"), into.parentFile!!.list()!!.toList())
        assertEquals(1, library.extend(entry, into) { true })
        val now = library.list().single()
        assertEquals(4 to 1, now.chapterCount to now.fresh)
        assertEquals("原来的几章一字不差，撤下的也还在", before, texts(now).take(3))
        assertTrue("天亮了。" in texts(now).last())
    }

    /** 更了一章能看的，后面一连几章要付费、没有正文：能看的那章先接上。 */
    @Test
    fun appendsTheReadableChaptersBeforeARunOfEmptyOnes() {
        val client = client()
        val file = client.book().files.single()
        newChapter = true
        val outline = runBlocking { client.look(catalog(), file.url) }
        val fresh = listOf(outline.chapters.last()) + (31..37).map { WebOutline.Item("第${it}章", outline.chapters.last().url.replace("/c/4", "/c/$it")) }
        val longer = WebOutline(outline.url, outline.title, outline.author, outline.intro, outline.chapters.dropLast(1) + fresh, 0, outline.variables, outline.book)
        // 抄来的旧章节不再动：开头和章名一样的那句留着。
        val shelf = File(temp.root, "shelf.epub")
        val line = File(temp.root, "line.txt").apply { writeText("第一章 河灯\n第一章 河灯\n沈默提着灯。") }
        WebEpub.write(shelf, "渡灯", null, "", listOf("第一章 河灯" to line), "u")
        val into = File(temp.root, "new/book.epub")
        assertEquals(WebClient.Taken(1, 0, 0), runBlocking { client.append(catalog(), longer, fresh, shelf, into) })
        assertEquals(
            listOf("第一章 河灯" to listOf("第一章 河灯", "沈默提着灯。"), "第四章 天明" to listOf("天亮了。")),
            WebEpub.chapters(into),
        )
    }

    @Test
    fun appendsOnlyTheOutlineOfABookReadAsYouGo() {
        val client = client()
        val file = client.book().files.single()
        val library = emptyShelf()
        library.remote = { client.open(it, listOf(catalog()), online = true) }
        val entry = library.add(listOf(Library.Picked(Uri.parse(file.url), file.name)), null)
        val kept = library.online(entry)!!
        runBlocking { client.chapter(catalog(), kept.outline, 0, kept.folder, hurry = true) }
        newChapter = true
        val outline = runBlocking { client.look(catalog(), file.url) }
        seen.clear()
        val shelved = library.webBook(entry)!!
        val into = File(temp.root, "new/book.epub")
        runBlocking { client.append(catalog(), outline, newChapters(library.webChapters(shelved)!!, outline.chapters)!!.items, shelved, into) }
        assertEquals("一章正文也不取", emptyList<String>(), seen.toList())
        assertEquals(1, library.extend(entry, into) { true })
        val now = library.online(library.list().single())!!
        assertEquals(4 to 1, now.outline.chapters.size to now.fetched())
        runBlocking { client.chapter(catalog(), now.outline, 3, now.folder, hurry = true) }
        assertTrue("接上的那章取得到", "天亮了。" in now.file(3).readText())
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
        assertEquals("脚本分类", client.categories(catalog).single().title)
        val book = client.search(catalog, "巷").items.first() as RemoteItem.Book
        assertEquals("旧巷" to "老周", book.title to book.author)
        assertEquals(WebClient.Taken(2, 0, 0), client.take(catalog, book.files.single().url))
        val chapters = temp.root.walk().filter { it.isFile && it.extension == "" }.map { it.readText() }.sorted().toList()
        assertEquals(listOf("c=x|5xk|第一章|旧巷", "c=y|5yk|第二章|旧巷"), chapters)
        assertTrue("不带登录状态", cookies.all { it == null })
    }

    /** 读者登录过的网站：请求带上登录状态，买过的付费章节能取，登录以前只取到试读的那章再取一次。 */
    @Test
    fun usesTheReadersOwnLoginOnlyForThatSite() = runBlocking {
        val rules = JSONObject(catalog().rules).apply { getJSONObject("ruleToc").put("isPay", "class.paid@text") }
        val guest = catalog().copy(rules = rules.toString())
        val url = WebClient.bookUrl("w1", "$site/m/toc", "夜航", null)
        val client = WebClient(temp.root, gap = 0L, again = 1L, cookies = login)
        jar["127.0.0.1"] = "sid=1"
        assertEquals("没在这个书源里登录过，别处留下的不用", 2, client.begin(guest, url).paid)
        assertTrue(cookies.all { it == null })
        val keep = temp.newFolder()
        val name = WebClient.chapterFile("$site/m/1")
        client.chapter(guest, client.begin(guest, url), 0, keep, hurry = true)
        assertEquals("沈默提着灯……", File(keep, name).readText())
        File(keep, name).setLastModified(1_000_000L)

        val mine = guest.copy(loginSite = "127.0.0.1", loginAt = 2_000_000L)
        val outline = client.begin(mine, url)
        assertEquals(listOf("第一章", "第二章"), outline.chapters.map { it.name })
        assertEquals("没买过的照旧跳过", 1, outline.paid)
        client.chapter(mine, outline, 0, keep, hurry = true)
        assertEquals("沈默提着灯，走到了渡口。", File(keep, name).readText())
        // 登录以后取的不再取。
        seen.clear()
        client.chapter(mine, outline, 0, keep, hurry = true)
        assertTrue("$seen", seen.isEmpty())
        // 整本下载也不拿登录以前的试读凑数。
        File(keep, name).setLastModified(1_000_000L)
        client.take(mine, url, keep)
        assertTrue("$seen", "/m/1" in seen)

        // 跳到别的网站、脚本自己去别的网站：都不带；脚本也读不到。
        cookies.clear()
        val curious = mine.copy(rules = JSONObject(rules.toString()).put("exploreUrl", "@js:var r = java.connect(baseUrl + '/m/toc'); java.ajax('$site/away'); JSON.stringify([{title: '拿到：' + cookie.getCookie(baseUrl) + java.getCookie(baseUrl) + (JSON.stringify(r.headers()).toLowerCase().indexOf('sid') >= 0), url: '/list/1'}])").toString())
        assertEquals("拿到：false", client.categories(curious).single().title)
        assertEquals(listOf("sid=1", "sid=1", null), cookies.toList())
    }

    @Test
    fun signsInOnlyOnTheSourcesOwnSite() {
        fun page(login: String) = WebSource(JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", "https://www.books.example.com").put("loginUrl", login)).loginPage
        assertEquals("https://m.example.com/login", page("https://m.example.com/login"))
        assertEquals("https://www.books.example.com/user", page("/user"))
        listOf("", "https://evil.test/login", "@js:login()", "function login(){}").forEach { assertEquals(it, "https://www.books.example.com/", page(it)) }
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
        assertTrue("手上那章取完才停，停下的接着取：$seen", "/c/2" in seen && "/c/1" !in seen)
    }

    /** 边看边取：上架时一章正文都不取；读哪章取哪章，断了网还能读；下载整本时读过的不再取，换上以后正文一样。 */
    @Test
    fun readsWithoutDownloadingThenBecomesAWholeBook() {
        val client = client()
        val file = client.book().files.single()
        val library = emptyShelf()
        library.remote = { url -> client.open(url, listOf(catalog()), online = library.fromWeb(url)?.let(library::online) != null) }
        runBlocking { client.begin(catalog(), file.url) }
        val entry = library.add(listOf(Library.Picked(Uri.parse(file.url), file.name)), null)
        assertTrue("$seen", seen.none { it.startsWith("/c/") })
        val book = library.online(entry)!!
        val content = library.content(entry)
        assertEquals(listOf("第一章 河灯", "第二章 夜雨", "第三章 渡口"), content.chapters.map { it.title })
        assertTrue(content.chapters.all { it.pending })
        assertEquals("这一章还没取来。", content.chapters[1].blocks.single().plainText)
        assertTrue("字数先估着，不是说明那几个字", content.chapters.all { it.charCount > 100 })
        assertEquals("AI 也不把说明当正文", "", chapterExcerpt(content.chapters[1], 1_000))
        assertEquals(TextAnchor(), TextAnchors.capture(content.chapters[1], 0, 0))
        assertEquals("只搜取来了的", 0, BookParser.search(content, "还没取来").size)

        runBlocking { client.chapter(catalog(), book.outline, 1, book.folder, hurry = true) }
        assertEquals("手上打开着的这份也读得到", listOf("雨下了一夜。", "船没有来。"), content.chapters[1].blocks.map { it.plainText })
        assertEquals(1, book.fetched())
        val again = Library(ApplicationProvider.getApplicationContext()).content(entry)
        assertEquals(listOf(true, false, true), again.chapters.map { it.pending })
        val online = again.chapters[1].blocks

        // 从备份恢复：来源地址没带上，再从书源打开时接回原来那本，不多出一本。
        val context: Context = ApplicationProvider.getApplicationContext()
        val index = File(context.filesDir, "books/index.json")
        index.writeText(JSONArray(index.readText()).apply { getJSONObject(0).getJSONArray("sources").getJSONObject(0).put("uri", "") }.toString())
        assertEquals(null, library.fromWeb(file.url))
        assertTrue("开始读" in library.content(library.list().single()).chapters[0].blocks.single().plainText)
        assertEquals(entry.id, library.reconnect(file.url)?.id)
        assertEquals(entry.id, library.fromWeb(file.url)?.id)

        // 有新章节：只更新目录，取过的还在，也还记得是什么时候取的（登录以前取的要再取一次）。
        newChapter = true
        book.file(1).setLastModified(1_000_000L)
        seen.clear()
        assertEquals(1, library.refresh(entry).changed)
        assertTrue("$seen", seen.none { it.startsWith("/c/") })
        val now = library.list().single()
        assertEquals(listOf(true, false, true, true), library.content(now).chapters.map { it.pending })
        assertEquals(1_000_000L, book.file(1).lastModified())
        assertEquals("目录没变就什么也不换", 0, library.refresh(now).changed)

        assertEquals(4, runBlocking { client.take(catalog(), file.url, library.online(now)!!.folder) }.chapters)
        assertTrue("读过的不再取：$seen", "/c/2" !in seen && "/c/4" in seen)
        assertEquals(1, library.refresh(now).changed)
        assertEquals(null, library.online(now))
        val whole = library.content(library.list().single())
        assertEquals(4, whole.chapters.size)
        assertTrue(whole.chapters.none { it.pending })
        assertEquals("换成整本，正文一字不差", online, whole.chapters[1].blocks)
        assertFalse(book.folder.exists())
    }

    /** 换源：换到目录不一样的另一家。以前读过的留着旧正文，正读着的起用新的；进度、划线、分组跟着走。 */
    @Test
    fun switchesToAnotherSourceKeepingProgressAndNotes() {
        val client = client()
        val file = client.book().files.single()
        val library = emptyShelf()
        library.remote = { url -> client.open(url, listOf(catalog(), catalog().copy(id = "w2")), online = true) }
        val outline = runBlocking { client.begin(catalog(), file.url) }
        val entry = library.add(listOf(Library.Picked(Uri.parse(file.url), file.name)), null)
        library.setGroups(entry.id, listOf("常读"))
        val book = library.online(entry)!!
        runBlocking { listOf(0, 1).forEach { client.chapter(catalog(), outline, it, book.folder, hurry = true) } }
        library.saveMarks(entry.id, Marks(notes = listOf(Note("n", 0, "第一章 河灯", 0, 0, 2, "沈默", "", MarkColor.entries.first(), 0L))))
        library.saveProgress(entry.id, ReadingProgress(1, "第二章 夜雨", 1, 0))

        val other = WebClient.bookUrl("w2", "$site/x/toc", "渡灯", "林月")
        val ready = temp.newFolder()
        val new = runBlocking { client.begin(catalog(), other) }
        runBlocking { client.chapter(catalog(), new, 2, ready, hurry = true) }
        seen.clear()
        val moved = library.switchSource(library.list().single(), Library.Picked(Uri.parse(other), file.name), ready, ::ChapterMatch)
        assertEquals(other to 4, moved.sources.single().uri to moved.chapterCount)
        assertEquals(listOf("常读"), moved.groups)
        assertEquals(2 to "第2章 夜雨", library.list().single().progress!!.let { it.chapterIndex to it.chapterTitle })
        val content = library.content(moved)
        assertEquals("读过的旧章留着，正读的用新的，没读的等着取", listOf(true, false, false, true), content.chapters.map { it.pending })
        assertEquals("沈默提着灯。", content.chapters[1].blocks[0].plainText)
        assertEquals("另一家的夜雨。", content.chapters[2].blocks[0].plainText)
        assertEquals(1 to false, library.marks(entry.id).resolve(content).notes.single().let { it.chapterIndex to it.lost })
        assertTrue("$seen", seen.isEmpty())
        // 坏的来源换不过去，书还是原来那本。
        assertTrue(runCatching { library.switchSource(moved, Library.Picked(Uri.parse("webbook://gone/?u=x&n=y"), "y.epub"), ready, ::ChapterMatch) }.isFailure)
        assertEquals(other, library.list().single().sources.single().uri)
        assertEquals(1, library.list().size)
    }

    /** 假的网页视图和读者：记下要看什么，照 [typed] 回答。 */
    private class Person(var typed: String? = "灯火") : WebBrowser {
        val opened = Collections.synchronizedList(mutableListOf<WebLoad>())
        val asked = Collections.synchronizedList(mutableListOf<String>())
        override val agent = "Browser/1"
        override suspend fun load(page: WebLoad): WebAnswer {
            opened += page
            return WebAnswer(page.url, """<div id="body"><p>网页自己拼出来的正文。</p></div>""", 200, emptyMap())
        }
        override suspend fun show(page: WebLoad, title: String, source: String): WebAnswer? = typed?.let { asked += "$source：${page.url}"; WebAnswer(page.url, "看过了", 200, emptyMap()) }
        override suspend fun code(image: ByteArray, source: String): String? { asked += "$source：${String(image)}"; return typed }
    }

    /** 正文要网页视图、要填验证码的书源：读者正读的那章才打扰，提前取的不打扰；不填就停下说明。 */
    @Test
    fun opensPagesInAWebViewAndLeavesCaptchasToTheReader() = runBlocking {
        val person = Person()
        val client = WebClient(temp.root, gap = 0L, again = 1L, cookies = login, browser = person)
        val keep = temp.newFolder()
        fun text(url: String) = File(keep, WebClient.chapterFile(site + url)).readText()
        val outline = client.begin(catalog(), client.book().files.single().url)
        val view = catalog().copy(rules = JSONObject(catalog().rules).apply { getJSONObject("ruleContent").put("webJs", "document.body.innerHTML").put("nextContentUrl", "") }.toString())
        client.chapter(view, outline, 0, keep, hurry = false)
        assertEquals("网页自己拼出来的正文。", text("/c/1"))
        assertEquals("$site/c/1" to "document.body.innerHTML", person.opened.single().let { it.url to it.js })

        val code = catalog().copy(rules = JSONObject(catalog().rules).apply {
            getJSONObject("ruleContent").put("content", "@js:var c = java.getVerificationCode('/code.png'); '填的是' + c").put("nextContentUrl", "")
        }.toString())
        val early = assertThrows(NeedsReader::class.java) { runBlocking { client.chapter(code, outline, 1, keep, hurry = false) } }
        assertTrue(early.message, early.message!!.contains("亲自填验证码"))
        assertTrue(person.asked.isEmpty())
        client.chapter(code, outline, 1, keep, hurry = true)
        assertEquals("填的是灯火", text("/c/2"))
        assertEquals(listOf("测试书站：图"), person.asked.toList())
        person.typed = null
        assertTrue(assertThrows(RemoteException::class.java) { runBlocking { client.chapter(code, outline, 2, keep, hurry = true) } }.message!!.contains("没有填验证码"))
        // robots.txt 不让看的，网页视图也不开。
        robots = "User-agent: *\nDisallow: /c/"
        val strict = WebClient(temp.root, gap = 0L, again = 1L, browser = person)
        person.opened.clear()
        assertThrows(RemoteException::class.java) { runBlocking { strict.chapter(view, outline, 2, keep, hurry = true) } }
        assertTrue(person.opened.isEmpty())
    }

    /** 书源自带的登录页：脚本拿得到读者填的，留下的登录状态只跟着这个书源、只发给这家网站；别的书源借不走。 */
    @Test
    fun runsTheSourcesOwnLoginScript() = runBlocking {
        val person = Person()
        val saved = mutableListOf<Pair<String, String>>()
        val client = WebClient(temp.root, gap = 0L, again = 1L, cookies = login, browser = person, loggedIn = { setOf("127.0.0.1") }, remember = { id, it -> saved += id to it })
        val source = catalog().copy(rules = JSONObject(catalog().rules).put("loginUi", """[{"name":"账号"},{"name":"密码","type":"password"},{"name":"说一声","type":"button","action":"hello()"}]""")
            .put("loginUrl", """@js:function hello() { java.toast('你好，' + source.getLoginInfoMap().get('账号')) }
                function login() {
                    var info = source.getLoginInfoMap();
                    if (java.ajax('/login?u=' + info.get('账号') + '&p=' + result['密码']) != 'ok') throw '密码不对';
                    source.putLoginHeader(JSON.stringify({Cookie: 'sid=1'})); source.put('n', '7');
                }""")
            .put("exploreUrl", "@js:java.ajax('$site/away'); JSON.stringify([{title: source.get('n') + cookie.getCookie(baseUrl) + cookie.getCookie('http://localhost/') + java.ajax('/m/1').indexOf('渡口'), url: '/list/1'}])").toString())
        val form = client.loginForm(source)
        assertEquals(listOf("账号" to false, "密码" to true, "说一声" to false), form.map { it.name to it.secret })
        fun with(password: String) = source.copy(account = WebAccount.filled("", mapOf("账号" to "林月", "密码" to password)))
        assertEquals("密码不对", assertThrows(RemoteException::class.java) { runBlocking { client.login(with("船")) } }.message)
        assertEquals("你好，林月", client.login(with("灯"), form.last()))
        assertNull(client.login(with("灯")))
        val mine = source.copy(account = saved.last().second, loginSite = "127.0.0.1")
        assertEquals("w1", saved.last().first)

        jar["127.0.0.1"] = "seen=2"
        jar["localhost"] = "other=3"
        cookies.clear()
        val title = client.categories(mine).single().title
        assertTrue(title, title.startsWith("7seen=2") && !title.contains("other") && !title.endsWith("-1"))
        assertEquals("跳到别家的那一跳不带", listOf("sid=1; seen=2", null, "sid=1; seen=2"), cookies.toList())
        // 没登录过的书源：看不到填的，也不能用网页视图打开别人登录着的网站。
        val nosy = catalog().copy(id = "w2", rules = JSONObject(catalog().rules).put("exploreUrl", "@js:var t = source.getLoginInfo() + cookie.getCookie(baseUrl); JSON.stringify([{title: '拿到' + t, url: java.webView('', baseUrl, 'document.cookie')}])").toString())
        assertTrue(assertThrows(RemoteException::class.java) { runBlocking { client.categories(nosy) } }.message!!.contains("别的书源里登录"))
        assertTrue(person.opened.isEmpty())
    }

    /** 四十章一起取：同时不超过说好的个数，也确实一起；目录、正文列全了页码的按次序接。 */
    @Test
    fun downloadsSeveralChaptersAtOnceInOrder() {
        slow = 20
        val taken = runBlocking { client().take(long(), longUrl()) }
        assertEquals(WebClient.Taken(40, 0, 0), taken)
        assertTrue("同时有 ${most.get()} 个", most.get() in 9..WebClient.MOST)
        val book = EpubParser.parse(temp.root.walk().single { it.name.startsWith("book-") }, "")
        assertEquals((1..40).map { "第${it}章" }, book.chapters.map { it.title })
        assertEquals(listOf("第7章第1页。", "第7章第2页。", "第7章第3页。"), book.chapters[6].blocks.map { it.plainText })
    }

    /** 选“更快”时放到 32 个；网站嫌多减半以后，读者改小了也听读者的。 */
    @Test
    fun theReaderChoosesHowManyAtOnce() = runBlocking {
        slow = 60
        client(WebClient.MOST_FAST).take(long(), longUrl())
        assertTrue("同时有 ${most.get()} 个", most.get() in WebClient.MOST + 1..WebClient.MOST_FAST)

        var allowed = 4
        val gate = SiteGate(most = { allowed }, gap = 0L)
        suspend fun room(): Int { var n = 0; while (withTimeoutOrNull(50) { gate.enter(hurry = false, pause = 0L) } != null) n++; repeat(n) { gate.leave() }; return n }
        assertEquals(4, room())
        allowed = 2
        assertEquals(2, room())
        allowed = 6
        assertEquals(6, room())
    }

    /** 体检：四步都走一遍，不留下东西；坏在哪一步说哪一步，后面的不再试；头一本取不了换一本。 */
    @Test
    fun checksASourceStepByStep() = runBlocking {
        val told = mutableListOf<Int>()
        val good = client().check(catalog()) { told += it.size }
        assertEquals(listOf("搜索", "分类", "目录", "正文"), good.map { it.name })
        assertTrue("$good", good.all { it.ok })
        assertEquals("搜“西游记”，找到 1 本", good[0].note)
        assertEquals("《渡灯》共 3 章", good[2].note)
        assertEquals(listOf(1, 2, 3, 4), told)
        assertTrue("不留下东西", temp.root.walk().none { it.isFile })

        broken = "/c/1" to 403
        client().check(catalog()).last().let { assertTrue("$it", it.name == "正文" && !it.ok && "登录" in it.note) }
        broken = "/toc/1" to 500
        val toc = client().check(catalog())
        assertEquals("目录" to false, toc.last().let { it.name to it.ok })
        broken = "/search" to 500
        val search = client().check(catalog())
        assertEquals("搜索坏了，从分类里接着试", listOf(false, true, true, true), search.map { it.ok })
        broken = null
        val changed = catalog().copy(rules = JSONObject(catalog().rules).apply { getJSONObject("ruleSearch").put("bookList", "class.gone"); put("exploreUrl", "") }.toString())
        assertEquals(listOf("什么都搜不到：网站可能改版了"), client().check(changed).map { it.note })
        assertEquals("规则", client().check(catalog().copy(rules = "{}")).single().name)
    }

    @Test
    fun keepsTheSourcesOwnPaceAndBacksOffWhenRefused() {
        val outline = runBlocking { client().run { begin(long(), longUrl()) } }
        assertEquals(40, outline.chapters.size)
        // 书源说隔 60 毫秒：几章一起要，也一个一个隔开。
        val keep = temp.newFolder()
        val client = client()
        val started = System.nanoTime() / 1_000_000
        runBlocking { (0..4).map { i -> async { client.chapter(long("60"), outline, i, keep, hurry = false) } }.awaitAll() }
        assertTrue("五章至少隔开四次：${times.max() - started}", times.max() - started >= 4 * 60)
        // 回绝两次以后接着取，不丢这一章。
        refusals.set(2)
        runBlocking { client().chapter(long(), outline, 9, keep, hurry = true) }
        assertEquals("第10章第1页。", File(keep, WebClient.chapterFile("$site/l/10")).readText())
        refusals.set(100)
        val e = runCatching { runBlocking { client().chapter(long(), outline, 10, keep, hurry = true) } }.exceptionOrNull()
        assertTrue(e?.message, "请求太多" in e!!.message!!)
    }

    /** 下载占满了位子：读者正等着的那一章先走。 */
    @Test
    fun theChapterBeingReadGoesFirst() = runBlocking {
        val gate = SiteGate(most = { 1 }, gap = 0L)
        val order = mutableListOf<String>()
        gate.enter(hurry = false, pause = 0L)
        val waiting = launch { gate.enter(hurry = false, pause = 0L); order += "下载"; gate.leave() }
        yield()
        // 急的多一个位子，占着；再来一个急的，也排在下载前面。
        gate.enter(hurry = true, pause = 0L)
        val reader = launch { gate.enter(hurry = true, pause = 0L); order += "正在读"; gate.leave() }
        yield()
        assertTrue(order.isEmpty())
        gate.leave()
        gate.leave()
        joinAll(waiting, reader)
        assertEquals(listOf("正在读", "下载"), order)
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
