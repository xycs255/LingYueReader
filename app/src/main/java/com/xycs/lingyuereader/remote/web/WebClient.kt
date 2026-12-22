package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.net.URLEncoder
import java.net.UnknownHostException
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 按“阅读”格式的书源读网页：搜索、分类、目录、正文。整本取完后拼成一份 EPUB，照普通的书进书架。
 *
 * 像一个守规矩的读者那样取：一次只发一个请求、之间留间隔（[minPause]），遵守网站的 robots.txt，
 * 不带 Cookie 和登录状态；遇到登录、付费、验证码就停下说明，不绕过去。书源的脚本取网页也走这里，守同样的规矩。
 * 取过的章节存在缓存（[cache]）里，中断后接着取，刷新时只取新的。
 */
class WebClient(private val cache: File, private val minPause: Long = 300L) {
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS).build()
    private val turn = Mutex()
    private var lastAt = 0L
    private val robots = ConcurrentHashMap<String, Robots>()
    /** 刚取完、等着收进书架的书。 */
    private val ready = ConcurrentHashMap<String, File>()

    private class Page(val url: String, val node: WebBody)

    /** 一次浏览、搜索或取书：书源，加上这一次里脚本共用的变量。 */
    private inner class Session(catalog: Catalog, job: Job?) {
        val source = source(catalog)
        // 脚本里取网页要等结果：在原来的线程上等，跟着 [job] 一起取消。
        val script = WebScript(source, fetch = { r -> runBlocking(job ?: EmptyCoroutineContext) { ask(this@Session, r) } }, cancelled = { job?.isActive == false })
        val rules get() = script.rules

        suspend fun fetch(request: WebRequest): Page = ask(this, request).let { script.page = it.body; Page(it.url, WebBody(it.body, it.url)) }
        /** 规则取出来的地址，可能带着请求方式。 */
        suspend fun fetch(url: String): Page = fetch(WebUrls.direct(url, source.url, script))
    }

    /** 一本书取下来的结果：几章没取到正文、跳过几章付费的。 */
    data class Taken(val chapters: Int, val missing: Int, val paid: Int)

    // ---------- 浏览 ----------

    /** 书源里的一页：[url] 是书源的地址（列出分类），或分类页的 [categoryUrl]。 */
    suspend fun page(catalog: Catalog, url: String): RemotePage = withContext(Dispatchers.IO) {
        val session = Session(catalog, coroutineContext[Job])
        val source = session.source
        val categories = source.categories(session.rules)
        val searching = SEARCHABLE.takeIf { source.canSearch }
        if (!url.startsWith(CATEGORY)) {
            return@withContext RemotePage(catalog.name, categories.map { RemoteItem.Folder(it.title, categoryUrl(1, it.url)) }, searchTemplate = searching)
        }
        val number = url.removePrefix(CATEGORY).substringBefore(':').toInt()
        val template = url.removePrefix(CATEGORY).substringAfter(':')
        val page = session.fetch(WebUrls.build(template, source.url, session.script, page = number))
        val items = books(catalog.id, source.exploreRules, page, session.script)
        RemotePage(
            categories.firstOrNull { it.url == template }?.title ?: catalog.name, items,
            next = categoryUrl(number + 1, template).takeIf { items.isNotEmpty() && number < MAX_LIST_PAGES && WebUrls.hasPages(template) },
        )
    }

    suspend fun search(catalog: Catalog, query: String): RemotePage = withContext(Dispatchers.IO) {
        val session = Session(catalog, coroutineContext[Job])
        val source = session.source
        if (!source.canSearch) throw RemoteException("这个书源不支持搜索")
        val page = session.fetch(WebUrls.build(source.searchUrl, source.url, session.script, key = query.trim()))
        RemotePage("搜索：${query.trim()}", books(catalog.id, source.searchRules, page, session.script), searchTemplate = SEARCHABLE)
    }

    private fun source(catalog: Catalog): WebSource {
        val source = runCatching { WebSource(JSONObject(catalog.rules)) }.getOrElse { throw RemoteException("这个书源的规则坏了，请重新添加") }
        source.problem?.let { throw RemoteException("这个书源$it，灵阅不支持") }
        return source
    }

    private fun books(catalogId: String, rules: WebSource.BookRules, page: Page, script: WebScript): List<RemoteItem.Book> {
        val r = script.rules
        return r.list(page.node, rules.list, page.url).mapNotNull { node ->
            // 列表里存的变量（@put、java.put）跟着这本书走，取书时还要用。
            val (book, kept) = script.own {
                val name = r.text(node, rules.name, page.url).oneLine()
                val url = r.url(node, rules.url, page.url)
                if (name.isEmpty() || url.isEmpty()) return@own null
                RemoteItem.Book(
                    title = name,
                    author = r.text(node, rules.author, page.url).author(),
                    summary = plain(r.text(node, rules.intro, page.url)).joinToString("\n").ifEmpty { null },
                    cover = r.url(node, rules.cover, page.url).ifEmpty { null },
                    files = emptyList(),
                ) to url
            }
            val (item, url) = book ?: return@mapNotNull null
            item.copy(files = listOf(RemoteFile(bookUrl(catalogId, url, item.title, item.author, kept), "${item.title.replace(Regex("""[\\/:*?"<>|]"""), " ").trim()}.epub", "整本")))
        }
    }

    // ---------- 取一本书 ----------

    /** 取整本书，存成一份 EPUB，等 [open] 来拿。[progress] 报“第几章 / 共几章”。 */
    suspend fun take(catalog: Catalog, bookUrl: String, progress: (Int, Int) -> Unit = { _, _ -> }): Taken = withContext(Dispatchers.IO) {
        val session = Session(catalog, coroutineContext[Job])
        val source = session.source
        val rules = session.rules
        val script = session.script
        val address = queryOf(bookUrl)
        val start = address["u"] ?: throw RemoteException("书的地址不对")
        address["v"]?.let { v -> runCatching { JSONObject(v) }.getOrNull()?.let { o -> o.keys().forEach { script.variables[it] = o.optString(it) } } }
        script.book = mapOf("name" to address["n"].orEmpty(), "author" to address["a"].orEmpty(), "bookUrl" to start, "origin" to source.url)
        val first = session.fetch(start)
        val info = if (source.infoInit.isEmpty()) first.node else rules.list(first.node, source.infoInit, first.url).firstOrNull() ?: first.node
        val title = address["n"].orEmpty().ifEmpty { rules.text(info, source.infoName, first.url).oneLine() }.ifEmpty { "未命名" }
        val author = rules.text(info, source.infoAuthor, first.url).author() ?: address["a"]
        val intro = plain(rules.text(info, source.infoIntro, first.url))
        val tocUrl = rules.url(info, source.tocUrl, first.url).ifEmpty { first.url }
        script.book += mapOf("name" to title, "author" to author.orEmpty(), "tocUrl" to tocUrl)
        var paid = 0
        val kept = HashMap<String, Map<String, String>>()
        val chapters = LinkedHashMap<String, String>()
        val pages = ArrayDeque(listOf(tocUrl))
        val seen = hashSetOf(tocUrl)
        while (pages.isNotEmpty()) {
            val at = pages.removeFirst()
            val page = if (at == start || at == first.url) first else session.fetch(at)
            script.page = page.node.text
            rules.list(page.node, source.chapterList, page.url).forEach { node ->
                val (found, set) = script.own {
                    val url = rules.url(node, source.chapterUrl, page.url)
                    val name = rules.text(node, source.chapterName, page.url).oneLine()
                    Triple(url, name, url.isNotEmpty() && source.paid.isNotEmpty() && rules.text(node, source.paid, page.url).let { it.isNotEmpty() && it != "false" && it != "0" && it != "null" })
                }
                val (url, name, locked) = found
                when {
                    url.isEmpty() -> Unit
                    locked -> paid++
                    chapters.putIfAbsent(url, name.ifEmpty { "第 ${chapters.size + 1} 章" }) == null -> if (set.isNotEmpty()) kept[url] = set
                }
            }
            if (chapters.size > MAX_CHAPTERS) throw RemoteException("目录超过 $MAX_CHAPTERS 章，没有下载")
            if (seen.size < MAX_TOC_PAGES) rules.urls(page.node, source.nextToc, page.url).filter(seen::add).forEach(pages::addLast)
        }
        if (chapters.isEmpty()) throw RemoteException(if (paid > 0) "这本书的章节都要付费，灵阅不下载" else "没有取出目录：网站可能改版了，这个书源要更新")

        val folder = File(cacheOf(catalog.id), hash(source.bodyKey)).apply { mkdirs() }
        val files = ArrayList<Pair<String, File?>>(chapters.size)
        var missing = 0
        var missingInRow = 0
        val urls = chapters.keys.toHashSet()
        chapters.entries.forEachIndexed { i, (url, name) ->
            progress(i, chapters.size)
            val file = File(folder, hash(url))
            if (!file.isFile) {
                script.chapter = mapOf("title" to name, "url" to url, "index" to "$i")
                val before = HashMap(script.variables)
                kept[url]?.let(script.variables::putAll)
                val lines = try {
                    body(session, url, urls)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Missing) {
                    emptyList()
                } catch (e: Exception) {
                    throw RemoteException("取到第 ${i + 1} 章时停下了：${e.message}。前面的已经存着，再点一次下载会接着取")
                } finally {
                    script.variables.clear()
                    script.variables.putAll(before)
                }
                if (lines.isEmpty()) {
                    missing++
                    if (++missingInRow >= MISSING_IN_ROW || missingInRow == chapters.size) throw RemoteException("取不出正文：网站可能改版了，或正文要登录才能看")
                    files += name to null
                    return@forEachIndexed
                }
                // 先写旁边再改名：写到一半退出时不会留下半章当成整章。
                val part = File(folder, file.name + ".part")
                part.writeText(lines.joinToString("\n"))
                if (!part.renameTo(file)) throw RemoteException("存不下章节：检查手机剩余空间")
            }
            missingInRow = 0
            files += name to file
        }
        progress(chapters.size, chapters.size)
        val book = File(cacheOf(catalog.id), "book-${hash(bookUrl)}.epub")
        WebEpub.write(book, title, author, intro.joinToString("\n"), files, uid = hash(start))
        ready[bookUrl] = book
        Taken(chapters.size, missing, paid)
    }

    /** 收进书架或刷新时读这本书：刚取好的直接给，没有就现取（只取没存过的章节）。在 IO 线程里调用。 */
    fun open(bookUrl: String, catalogs: List<Catalog>): InputStream {
        val file = ready.remove(bookUrl)?.takeIf { it.isFile } ?: runBlocking {
            val id = bookUrl.removePrefix("$SCHEME://").substringBefore('/')
            take(catalogs.firstOrNull { it.id == id } ?: throw RemoteException("这本书的书源已经删除"), bookUrl)
            ready.remove(bookUrl)!!
        }
        return file.inputStream()
    }

    /** 书源删掉时，它存着的章节一起删。 */
    fun forget(catalogId: String) {
        cacheOf(catalogId).deleteRecursively()
    }

    private fun cacheOf(catalogId: String) = File(cache, hash(catalogId))

    /** 一章的正文，一段一行；分成几页的接起来。[chapters] 是目录里的地址：“下一页”指到下一章时就停。 */
    private suspend fun body(session: Session, url: String, chapters: Set<String>): List<String> {
        val source = session.source
        val rules = session.rules
        val seen = hashSetOf(url)
        val lines = ArrayList<String>()
        var next: String? = url
        while (next != null) {
            val page = session.fetch(next)
            lines += plain(rules.text(page.node, source.body, page.url))
            next = rules.url(page.node, source.nextBody, page.url).takeIf { it.isNotEmpty() && it !in chapters && seen.size < MAX_BODY_PAGES && seen.add(it) }
        }
        return if (source.bodyReplace.isEmpty()) lines else plain(rules.replace(lines.joinToString("\n"), source.bodyReplace))
    }

    // ---------- 请求 ----------

    /** 这一页本来就没有（404、410）：少这一章，不让整本书停下。 */
    private class Missing : IOException("找不到这一页")

    private suspend fun ask(session: Session, request: WebRequest): WebAnswer {
        val source = session.source
        val url = request.url.substringBefore('#').toHttpUrlOrNull() ?: throw RemoteException("地址不对：${request.url}")
        if (!robotsOf(url).allows(url)) throw RemoteException("这个网站的 robots.txt 不允许程序读取这一页，灵阅照做")
        val headers = source.headers(session.rules) + request.headers
        val built = Request.Builder().url(url).apply {
            header("User-Agent", AGENT)
            headers.forEach { (k, v) -> header(k, v) }
            request.post?.let { body ->
                val type = if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) "application/json" else "application/x-www-form-urlencoded"
                post(body.toByteArray(charsetOf(request.charset) ?: Charsets.UTF_8).toRequestBody((headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value ?: type).toMediaType()))
            }
        }.build()
        return send(built, maxOf(minPause, source.pause)).use { r ->
            when (r.code) {
                in 200..299 -> Unit
                404, 410 -> throw Missing()
                401, 402, 403 -> throw RemoteException("网站不让看（${r.code}）：可能要登录、付费或验证，灵阅不绕过")
                429, 503 -> throw RemoteException("网站嫌请求太多（${r.code}），过一会儿再试")
                else -> throw RemoteException("网站出错（${r.code}）")
            }
            val bytes = read(r)
            val charset = charsetOf(request.charset) ?: r.body?.contentType()?.charset() ?: sniff(bytes) ?: Charsets.UTF_8
            val at = r.request.url.toString()
            WebAnswer(at, String(bytes, charset), r.code, r.headers.toMap() - setOf("Set-Cookie", "set-cookie"))
        }
    }

    private fun charsetOf(name: String?): Charset? = name?.let { runCatching { Charset.forName(it.trim()) }.getOrNull() }

    private fun sniff(bytes: ByteArray): Charset? =
        charsetOf(Regex("""charset\s*=\s*["']?\s*([\w-]+)""", RegexOption.IGNORE_CASE).find(String(bytes, 0, minOf(bytes.size, 4096), Charsets.ISO_8859_1))?.groupValues?.get(1))

    private fun read(r: Response): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        r.body?.byteStream()?.use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_PAGE) throw RemoteException("网页太大")
            }
        }
        return out.toByteArray()
    }

    /** 排队发请求：同时只有一个，离上一个至少隔 [pause] 毫秒。 */
    private suspend fun send(request: Request, pause: Long): Response = turn.withLock {
        delay(lastAt + pause - System.nanoTime() / 1_000_000)
        try {
            suspendCancellableCoroutine { cont ->
                val call = http.newCall(request)
                cont.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(friendly(e, request.url.host))
                    override fun onResponse(call: Call, response: Response) = cont.resume(response) { response.close() }
                })
            }
        } finally {
            lastAt = System.nanoTime() / 1_000_000
        }
    }

    private fun friendly(e: IOException, host: String): IOException = when (e) {
        is UnknownHostException -> RemoteException("找不到 $host：检查网络，或网站已经关了")
        is SocketTimeoutException -> RemoteException("等太久没有回应")
        is SSLException -> RemoteException("安全连接失败：证书无效或不受信任")
        else -> RemoteException("网络出错：${e.message ?: e.javaClass.simpleName}")
    }

    /** 网站的 robots.txt，一次打开应用只取一回；没有这份文件、取不到时当作没有限制。 */
    private suspend fun robotsOf(url: HttpUrl): Robots {
        val origin = "${url.scheme}://${url.host}:${url.port}"
        robots[origin]?.let { return it }
        val text = try {
            send(Request.Builder().url("$origin/robots.txt").header("User-Agent", AGENT).build(), minPause).use { if (it.isSuccessful) String(read(it), Charsets.UTF_8) else "" }
        } catch (_: RemoteException) {
            // 网络不通时不记下来：正文的请求自己会说明原因。
            return Robots("")
        }
        return Robots(text).also { robots[origin] = it }
    }

    companion object {
        const val SCHEME = "webbook"
        private const val CATEGORY = "category:"
        private const val SEARCHABLE = "web"
        private const val AGENT = "Mozilla/5.0 (Linux; Android) LingYueReader"
        private const val MAX_PAGE = 16 * 1024 * 1024
        private const val MAX_CHAPTERS = 10_000
        private const val MAX_TOC_PAGES = 500
        private const val MAX_BODY_PAGES = 50
        private const val MAX_LIST_PAGES = 100
        private const val MISSING_IN_ROW = 5

        private fun categoryUrl(page: Int, template: String) = "$CATEGORY$page:$template"

        /** 书在书架上记的来源：哪个书源、书的网址、书名和作者，还有列表规则给它存的变量。 */
        internal fun bookUrl(catalogId: String, url: String, name: String, author: String?, kept: Map<String, String> = emptyMap()): String {
            fun e(s: String) = URLEncoder.encode(s, "UTF-8")
            return "$SCHEME://$catalogId/?u=${e(url)}&n=${e(name)}" + author?.let { "&a=${e(it)}" }.orEmpty() +
                if (kept.isEmpty()) "" else "&v=" + e(JSONObject(kept.toSortedMap() as Map<*, *>).toString())
        }

        private fun queryOf(bookUrl: String): Map<String, String> = bookUrl.substringAfter('?', "").split('&')
            .filter { '=' in it }.associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }

        private fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(16).joinToString("") { "%02x".format(it) }

        private fun String.oneLine() = replace(Regex("\\s+"), " ").trim()
        private fun String.author() = oneLine().replace(Regex("^作\\s*者\\s*[:：]\\s*"), "").trim().ifEmpty { null }

        private val breaks = Regex("""(?i)<br\s*/?>|</?(?:p|div|h[1-6]|li|tr|section|article|blockquote)\b[^>]*>""")

        /** 网页里的一段正文换成一段一行的文字：认换行和分段的标签，其余标签去掉。 */
        internal fun plain(html: String): List<String> {
            val text = if ('<' !in html && '&' !in html) html else {
                val lines = html.replace(Regex("(?is)<(script|style)\\b.*?</\\1\\s*>"), "").replace(breaks, "\n")
                org.jsoup.parser.Parser.unescapeEntities(lines.replace(Regex("(?s)<!--.*?-->|</?[a-zA-Z][^>]*>"), ""), false)
            }
            return text.lines().map { it.trim(' ', '\t', '\r', '\u00A0', '\u3000', '\u200B', '\uFEFF') }.filter { it.isNotEmpty() }
        }
    }
}

/** robots.txt 里对灵阅（或对所有程序）的规定：最长的那条说了算，一样长时允许优先。 */
internal class Robots(text: String) {
    private val rules: List<Pair<String, Boolean>>

    init {
        val groups = HashMap<String, MutableList<Pair<String, Boolean>>>()
        var agents = ArrayList<String>()
        var open = false
        text.lineSequence().map { it.substringBefore('#').trim() }.filter { ':' in it }.forEach { line ->
            val key = line.substringBefore(':').trim().lowercase()
            val value = line.substringAfter(':').trim()
            when (key) {
                "user-agent" -> { if (!open) agents = ArrayList(); open = true; agents += value.lowercase() }
                "allow", "disallow" -> { open = false; if (value.isNotEmpty()) agents.forEach { groups.getOrPut(it) { ArrayList() } += value to (key == "allow") } }
                else -> Unit
            }
        }
        rules = groups.entries.firstOrNull { "lingyue" in it.key }?.value ?: groups["*"].orEmpty()
    }

    fun allows(url: HttpUrl): Boolean {
        val path = url.encodedPath + url.encodedQuery?.let { "?$it" }.orEmpty()
        return rules.filter { (rule, _) ->
            Regex("^" + rule.trimEnd('$').split('*').joinToString(".*") { Regex.escape(it) } + if (rule.endsWith('$')) "$" else "").containsMatchIn(path)
        }.maxWithOrNull(compareBy<Pair<String, Boolean>> { it.first.length }.thenBy { it.second })?.second ?: true
    }
}
