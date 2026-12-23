package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.Unreachable
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.Interceptor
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
 * 按“阅读”格式的书源读网页：搜索、分类、目录、正文。书可以边看边取（[begin] 只取目录，[chapter] 取一章），
 * 也可以整本取完（[take]）拼成一份 EPUB，照普通的书进书架。
 *
 * 快，但不给网站添乱：每个网站同时最多 [most] 个请求（读者选的）、一个接一个隔 [gap] 毫秒，书源自己要求慢的照它的来，
 * 网站说太多就减半、放慢（见 [SiteGate]）。遵守网站的 robots.txt，遇到付费就停下说明，验证码交给读者自己填（[browser]），不绕过去。
 * 读者在书源里登录过的（[Catalog.loginSite]），请求带上登录状态（[cookies]），只发给那家网站。书源的脚本取网页也走这里，守同样的规矩。
 * 取过的章节存在缓存（[cache]）里，中断后接着取，刷新时只取新的。
 */
class WebClient(
    private val cache: File,
    private val most: () -> Int = { MOST },
    private val gap: Long = 20L,
    /** 没取成时隔多久再试（第二次加倍）。 */
    private val again: Long = 1_000L,
    private val cookies: LoginCookies? = null,
    /** 网页视图，和要读者亲自动手的事；没有时用到它们的书源读到那里会说明。 */
    private val browser: WebBrowser? = null,
    /** 哪些网站正登录着（不管在哪个书源里）：别的书源不能借它的登录状态。 */
    private val loggedIn: () -> Set<String> = { emptySet() },
    /** 登录脚本改了它自己记的东西（书源 id、[WebAccount] 存成的样子）：存下来。 */
    private val remember: (String, String) -> Unit = { _, _ -> },
    /** 书源的规则：书源多了以后另外存着，要用时再读（见 [com.xycs.lingyuereader.remote.CatalogStore.rules]）。 */
    private val rulesOf: (Catalog) -> String = Catalog::rules,
) {
    // OkHttp 自己对一个网站只放五个，放宽到不碍事：多少由 [SiteGate] 管。
    private val http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(60, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply { maxRequests = 128; maxRequestsPerHost = 64 }).connectionPool(ConnectionPool(MOST_FAST + 1, 1, TimeUnit.MINUTES))
        .addNetworkInterceptor(::withLogin).build()
    private val gates = ConcurrentHashMap<String, SiteGate>()
    private val robots = ConcurrentHashMap<String, Robots>()
    /** 一个网站一把：一个网站不回应，不耽误别的。 */
    private val askingRobots = ConcurrentHashMap<String, Mutex>()
    /** 正在取的章节：下载和正在读碰上同一章时只取一次。 */
    private val fetching = ConcurrentHashMap<String, Mutex>()
    /** 刚取完、等着收进书架的书。 */
    private val ready = ConcurrentHashMap<String, File>()

    private class Page(val url: String, val node: WebBody)

    /** 读者亲自去验证过的书源：以后的请求带上网站发的 Cookie，网站才认得出是同一个人。只记到退出应用。 */
    private val verified = ConcurrentHashMap.newKeySet<String>()
    private val accounts = ConcurrentHashMap<String, WebAccount>()

    /** 请求上的标记：这个书源能带 [site] 这家网站的登录状态；[secret] 是说明“我是谁”的那几个头。 */
    private class Login(val site: String, val secret: Set<String>)

    /** 每一跳都看一次：跳转到别家网站时不带登录状态。网站换了新的登录状态就存下。 */
    private fun withLogin(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val login = request.tag(Login::class.java) ?: return chain.proceed(request)
        if (login.site != siteOf(request.url)) return chain.proceed(request.newBuilder().apply { login.secret.forEach(::removeHeader) }.build())
        val store = cookies ?: return chain.proceed(request)
        val url = request.url.toString()
        val given = request.header("Cookie").orEmpty().split(';').map { it.trim() }.filter { it.isNotEmpty() }
        val names = given.mapTo(HashSet()) { it.substringBefore('=') }
        // 书源自己写明的优先，其余照网站发的。
        val mine = (given + store.read(url).split(';').map { it.trim() }.filter { it.isNotEmpty() && it.substringBefore('=') !in names }).joinToString("; ")
        return chain.proceed(if (mine.isEmpty()) request else request.newBuilder().header("Cookie", mine).build())
            .also { r -> r.headers("Set-Cookie").forEach { store.write(url, it) } }
    }

    /**
     * 一次浏览、搜索，或取书时的一个工人：书源，加上这一次里脚本共用的变量。同时只能取一页（几个工人各用各的）。
     * [hurry]：读者正等着，排在下载前面。[person]：读者就在眼前，可以请他填验证码；一起搜、提前取、下载时不打扰。
     */
    private inner class Session(private val catalog: Catalog, val hurry: Boolean, private val person: Boolean, private val job: Job?) : WebHost {
        val source = source(catalog)
        override val account = accountOf(catalog)
        /** 能带哪家网站的 Cookie；都不能时为空串。别的书源在这家网站登录着时，不借它的。 */
        val site: String = catalog.loginSite.ifEmpty {
            val own = source.url.toHttpUrlOrNull()?.let(::siteOf).orEmpty()
            if (account != null || (source.asksReader || catalog.id in verified) && own !in loggedIn()) own else ""
        }
        val said = ArrayList<String>()
        private var checking = false
        /** 登录过的网站；没登录时为空串。 */
        val login = catalog.loginSite
        /** 在这以前取的章节不算（见 [Catalog.loginAt]）。 */
        val since = catalog.loginAt
        // 脚本里取网页要等结果：在原来的线程上等，跟着 [job] 一起取消。
        val script = WebScript(source, fetch = { r -> runBlocking(job ?: EmptyCoroutineContext) { exchange(prepare(r)) } }, cancelled = { job?.isActive == false }, host = this)
        val rules get() = script.rules

        init {
            source.trusted = account != null
        }

        fun prepare(request: WebRequest) = request(this, request)

        /** 发请求。只碰网络，不碰脚本和变量，几页可以一起发。 */
        suspend fun exchange(asked: Asked): WebAnswer = if (asked.view != null) view(asked) else ask(asked, hurry)

        fun page(answer: WebAnswer): Page = passed(answer).let { script.page = it.body; Page(it.url, WebBody(it.body, it.url)) }

        /** 书源要先看一眼的（登录过期了没有），给它看过再用。 */
        private fun passed(answer: WebAnswer): WebAnswer {
            if (source.loginCheck.isEmpty() || checking) return answer.also { expect(it.code, it.url, site) }
            checking = true
            try {
                return (script.run(source.loginCheck, answer, answer.url) as? WebAnswer ?: answer).also { expect(it.code, it.url, site) }
            } finally {
                checking = false
            }
        }

        private fun <T> wait(work: suspend () -> T): T = runBlocking(job ?: EmptyCoroutineContext) { work() }

        /** 在别的书源里登录着的网站，这个书源不能用网页视图打开：网页视图里的登录状态是共用的。 */
        private fun allowed(url: String): Boolean = url.toHttpUrlOrNull()?.let(::siteOf).let { it == null || it == site || it !in loggedIn() }

        private fun guarded(load: WebLoad): WebLoad {
            val url = load.url.toHttpUrlOrNull() ?: throw RemoteException("地址不对：${load.url}")
            if (!allowed(load.url)) throw RemoteException("${siteOf(url)} 是在别的书源里登录的：要让这个书源也读它，在它的“编辑”里登录")
            val headers = source.headers(rules) + load.headers
            return WebLoad(load.url, load.html, if (siteOf(url) == site) headers else headers.filterKeys { it.lowercase() !in WebSource.SECRET }, load.post, load.js, load.resource, load.jump, ::allowed)
        }

        private suspend fun view(asked: Asked): WebAnswer {
            val view = browser ?: throw RemoteException("这里打不开网页视图")
            return visit(asked.request.url, asked.pause, hurry) { view.load(guarded(asked.view!!)) }.also { expect(it.code, it.url, site) }
        }

        override val agent get() = browser?.agent ?: AGENT

        override fun open(load: WebLoad): WebAnswer = wait {
            val view = browser ?: throw RemoteException("这里打不开网页视图")
            val page = guarded(load)
            // 内容是脚本给的，不用问网站。
            if (page.html != null) view.load(page) else visit(page.url.toHttpUrlOrNull()!!, source.pause, hurry) { view.load(page) }
        }

        override fun show(load: WebLoad, title: String, again: Boolean): WebAnswer = wait {
            val view = browser?.takeIf { person } ?: throw NeedsReader(ALONE, load.url)
            val got = view.show(guarded(load), title.ifEmpty { "去网站上看看" }, catalog.name) ?: throw RemoteException("你没有在网页上办完，先停在这里")
            if (again) exchange(prepare(WebUrls.direct(load.url, source.url, script))) else got
        }

        override fun code(image: WebRequest): String = wait {
            val view = browser?.takeIf { person } ?: throw NeedsReader(ALONE, source.url)
            val bytes = if (image.url.startsWith("data:")) java.util.Base64.getMimeDecoder().decode(image.url.substringAfter(',')) else {
                val asked = prepare(image)
                send(asked.request, asked.pause, hurry).also { expect(it.code, it.url, site) }.bytes
            }
            view.code(bytes, catalog.name)?.trim()?.ifEmpty { null } ?: throw RemoteException("没有填验证码，先停在这里")
        }

        // 登录状态只给读者填过账号的那个书源的脚本看，而且只看得到它自己那家网站的。
        private fun mine(url: String) = account != null && url.substringBefore(',').toHttpUrlOrNull()?.let(::siteOf) == site

        override fun cookie(url: String): String = if (mine(url)) cookies?.read(url).orEmpty() else ""
        override fun setCookie(url: String, cookie: String) { if (mine(url)) cookies?.write(url, cookie) }
        override fun say(text: String) { if (text.isNotBlank()) said += text.trim().take(120) }

        suspend fun fetch(request: WebRequest): Page = page(exchange(prepare(request)))

        /** 接着取 [outline] 这本书：变量、书名回到取完目录时的样子。 */
        fun at(outline: WebOutline) {
            script.variables.clear()
            script.variables.putAll(outline.variables)
            script.book = outline.book
        }

        /**
         * 从 [first] 起一页页往后翻：[read] 读一页，给出还要翻到哪几页（没翻过的才翻，最多 [limit] 页）。
         * 一下子给出好几页的（目录、正文底下列着全部页码）一起取，按次序读。
         */
        suspend fun walk(first: String, limit: Int, done: Page? = null, dress: (WebRequest) -> WebRequest = { it }, read: suspend (Page) -> List<String>) = coroutineScope {
            val seen = hashSetOf(first)
            val pages = ArrayDeque<Deferred<WebAnswer>>()
            fun ask(url: String) { prepare(dress(WebUrls.direct(url, source.url, script))).let { pages += async { exchange(it) } } }
            var page = done
            if (page == null) ask(first)
            while (true) {
                val now = page ?: page(pages.removeFirstOrNull()?.await() ?: break)
                page = null
                script.page = now.node.text
                read(now).forEach { if (seen.size < limit && seen.add(it)) ask(it) }
            }
        }
    }

    private suspend fun session(catalog: Catalog, hurry: Boolean, person: Boolean = false) = Session(catalog, hurry, person, coroutineContext[Job])

    private fun accountOf(catalog: Catalog): WebAccount? = if (catalog.account.isEmpty()) null else accounts.compute(catalog.id) { id, old ->
        old?.takeIf { it.knows(catalog.account) } ?: WebAccount(catalog.account) { remember(id, it) }
    }

    // ---------- 登录 ----------

    /** 书源自己写的登录页上有哪几项；没有写时为空。 */
    suspend fun loginForm(catalog: Catalog): List<LoginField> = withContext(Dispatchers.IO) { session(catalog, hurry = true).let { it.source.loginForm(it.rules) } }

    /**
     * 用读者填好的（[Catalog.account]）跑书源的登录脚本，[button] 是登录页上点了的那个按钮。
     * 返回脚本说的话（没说时为空）；登不上时抛出原因。
     */
    suspend fun login(catalog: Catalog, button: LoginField? = null): String? = withContext(Dispatchers.IO) {
        val session = session(catalog, hurry = true, person = true)
        val action = button?.action?.trim()
        val code = if (action == null) session.source.loginCode else session.source.buttonCode(action)
        if (action?.toHttpUrlOrNull() != null) session.show(WebLoad(action), button.name, again = false)
        else if (code != null) session.script.run(code, session.script.filled(), session.source.url)
        session.said.lastOrNull()
    }

    /** 读者退出了登录。 */
    fun signedOut(catalogId: String) {
        accounts.remove(catalogId)
        verified.remove(catalogId)
    }

    /** 请读者亲自去 [page] 看一眼（网站要验证，或要登录）；办完了为真。以后这个书源的请求带上网站留下的 Cookie。 */
    suspend fun verify(catalog: Catalog, page: String): Boolean = withContext(Dispatchers.IO) {
        val session = session(catalog, hurry = true, person = true)
        try { session.show(WebLoad(page), "去网站上验证", again = false) } catch (e: CancellationException) { throw e } catch (e: NeedsReader) { throw e } catch (_: RemoteException) { return@withContext false }
        verified += catalog.id
        true
    }

    /** 一本书取下来的结果：几章没取到正文、跳过几章付费的。 */
    data class Taken(val chapters: Int, val missing: Int, val paid: Int)

    // ---------- 浏览 ----------

    /** 这个书源的分类，按它写的次序；地址为空的是一组的小标题。 */
    suspend fun categories(catalog: Catalog): List<WebCategory> = withContext(Dispatchers.IO) { session(catalog, hurry = true, person = true).let { it.source.categories(it.rules) } }

    /** 一个分类的第 [number] 页；[RemotePage.next] 不为空就还有下一页。 */
    suspend fun explore(catalog: Catalog, category: WebCategory, number: Int): RemotePage = withContext(Dispatchers.IO) {
        val session = session(catalog, hurry = true, person = true)
        val (items, more) = list(session, catalog.id, category.url, session.source.exploreRules, number)
        RemotePage(category.title, items, next = MORE.takeIf { more })
    }

    /** 搜索结果的第 [number] 页；[RemotePage.next] 不为空就还有下一页。[alone]：只搜这一个书源，要填验证码时请读者填。 */
    suspend fun search(catalog: Catalog, query: String, number: Int = 1, alone: Boolean = false): RemotePage = withContext(Dispatchers.IO) {
        val session = session(catalog, hurry = true, person = alone)
        val source = session.source
        if (!source.canSearch) throw RemoteException("这个书源不支持搜索")
        val (items, more) = list(session, catalog.id, source.searchUrl, source.searchRules, number, query.trim())
        RemotePage("搜索：${query.trim()}", items, next = MORE.takeIf { more })
    }

    /** 一页书，和后面还有没有。 */
    private suspend fun list(session: Session, catalogId: String, template: String, rules: WebSource.BookRules, number: Int, key: String = ""): Pair<List<RemoteItem.Book>, Boolean> {
        val page = session.fetch(WebUrls.build(template, session.source.url, session.script, key = key, page = number))
        val items = books(catalogId, rules, page, session.script)
        return items to (items.isNotEmpty() && number < MAX_LIST_PAGES && WebUrls.hasPages(template))
    }

    private fun source(catalog: Catalog): WebSource {
        val source = runCatching { WebSource(JSONObject(rulesOf(catalog))) }.getOrElse { throw RemoteException("这个书源的规则坏了，请重新添加") }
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
                    kind = (r.text(node, rules.kind, page.url).lines() + r.text(node, rules.words, page.url)).map { it.oneLine() }.filter { it.isNotEmpty() }.distinct().take(4).joinToString(" · ").ifEmpty { null },
                    latest = r.text(node, rules.latest, page.url).oneLine().ifEmpty { null },
                ) to url
            }
            val (item, url) = book ?: return@mapNotNull null
            item.copy(files = listOf(RemoteFile(bookUrl(catalogId, url, item.title, item.author, kept), "${item.title.replace(Regex("""[\\/:*?"<>|]"""), " ").trim()}.epub", "整本")))
        }
    }

    /** 取一份书源文件（读者自己填的链接）。 */
    suspend fun text(address: String): String = withContext(Dispatchers.IO) {
        val url = address.toHttpUrlOrNull() ?: throw RemoteException("链接不对：$address")
        try {
            call(Request.Builder().url(url).header("User-Agent", AGENT).build()).use { r ->
                if (!r.isSuccessful) throw RemoteException(if (r.code == 404) "链接里没有东西了（404）" else "取不到这个链接（${r.code}）")
                String(read(r), Charsets.UTF_8)
            }
        } catch (e: RemoteException) {
            throw e
        } catch (e: IOException) {
            throw friendly(e, url.host)
        }
    }

    /** 封面缩略图。封面常放在专门存图的网站上，有的只认从 [site] 来的。 */
    suspend fun image(address: String, site: String): ByteArray = withContext(Dispatchers.IO) {
        val asked = WebUrls.direct(address, site)
        val url = asked.url.toHttpUrlOrNull() ?: throw RemoteException("图片的地址不对")
        call(Request.Builder().url(url).header("User-Agent", AGENT).header("Referer", "$site/").apply { asked.headers.forEach { (k, v) -> header(k, v) } }.build()).use { r ->
            if (!r.isSuccessful) throw RemoteException("没有取到图片")
            read(r)
        }
    }

    // ---------- 取一本书 ----------

    /** 取这本书的目录。 */
    private suspend fun outline(session: Session, bookUrl: String): WebOutline {
        val source = session.source
        val rules = session.rules
        val script = session.script
        val address = queryOf(bookUrl)
        val start = address["u"] ?: throw RemoteException("书的地址不对")
        address["v"]?.let { v -> runCatching { JSONObject(v) }.getOrNull()?.let { o -> o.keys().forEach { script.variables[it] = o.optString(it) } } }
        script.book = mapOf("name" to address["n"].orEmpty(), "author" to address["a"].orEmpty(), "bookUrl" to start, "origin" to source.url)
        val first = session.fetch(WebUrls.direct(start, source.url, script))
        val info = if (source.infoInit.isEmpty()) first.node else rules.list(first.node, source.infoInit, first.url).firstOrNull() ?: first.node
        val title = address["n"].orEmpty().ifEmpty { rules.text(info, source.infoName, first.url).oneLine() }.ifEmpty { "未命名" }
        val author = rules.text(info, source.infoAuthor, first.url).author() ?: address["a"]
        val intro = plain(rules.text(info, source.infoIntro, first.url))
        val tocUrl = rules.url(info, source.tocUrl, first.url).ifEmpty { first.url }
        script.book += mapOf("name" to title, "author" to author.orEmpty(), "tocUrl" to tocUrl)
        var paid = 0
        val chapters = LinkedHashMap<String, WebOutline.Item>()
        session.walk(tocUrl, MAX_TOC_PAGES, done = first.takeIf { tocUrl == start || tocUrl == first.url }) { page ->
            rules.list(page.node, source.chapterList, page.url).forEach { node ->
                val (found, set) = script.own {
                    val url = rules.url(node, source.chapterUrl, page.url)
                    val name = rules.text(node, source.chapterName, page.url).oneLine()
                    Triple(url, name, url.isNotEmpty() && source.paid.isNotEmpty() && rules.text(node, source.paid, page.url).let { yes(it) } &&
                        !(session.login.isNotEmpty() && source.bought.isNotEmpty() && yes(rules.text(node, source.bought, page.url))))
                }
                val (url, name, locked) = found
                when {
                    url.isEmpty() -> Unit
                    locked -> paid++
                    else -> chapters.putIfAbsent(url, WebOutline.Item(name.ifEmpty { "第 ${chapters.size + 1} 章" }, url, set))
                }
            }
            if (chapters.size > MAX_CHAPTERS) throw RemoteException("目录超过 $MAX_CHAPTERS 章，太长了")
            rules.urls(page.node, source.nextToc, page.url)
        }
        if (chapters.isEmpty()) throw RemoteException(if (paid > 0) "这本书的章节都要付费，灵阅不取" else "没有取出目录：网站可能改版了，这个书源要更新")
        return WebOutline(start, title, author, intro.joinToString("\n"), chapters.values.toList(), paid, HashMap(script.variables), script.book)
    }

    private fun yes(s: String) = s.isNotEmpty() && s != "false" && s != "0" && s != "null"

    /** 边看边取：只取目录，做成一份每章只有一句说明的 EPUB，等 [open] 来拿；正文读到哪章再取哪章（[chapter]）。 */
    suspend fun begin(catalog: Catalog, bookUrl: String): WebOutline = withContext(Dispatchers.IO) {
        outline(session(catalog, hurry = true, person = true), bookUrl).also { o ->
            // 和整本的不同名：同一本正好也在下载时，两份不会写到一起。
            val book = File(cacheOf(catalog.id).apply { mkdirs() }, "outline-${hash(bookUrl)}.epub")
            writeOutline(o, book)
            ready[bookUrl] = book
        }
    }

    /** 取 [outline] 的第 [index] 章，存进 [keep]（见 [OnlineBook]）；已经有了就不取。[hurry]：读者正等着这一章。 */
    suspend fun chapter(catalog: Catalog, outline: WebOutline, index: Int, keep: File, hurry: Boolean): Unit = withContext(Dispatchers.IO) {
        if (File(keep, chapterFile(outline.chapters[index].url)).since(catalog.loginAt) != null) return@withContext
        val session = session(catalog, hurry, person = hurry)
        fetch(session, outline, index, outline.chapters.mapTo(HashSet()) { it.url }, keep, spare = chaptersOf(catalog, session.source))
            ?: throw RemoteException("没有取到正文：网站上没有这一章，或要登录才能看")
    }

    /**
     * 取整本书，存成一份 EPUB，等 [open] 来拿。几章一起取（见 [SiteGate]）。
     * [keep]：这本正边看边取，读过的那些章在这里，不再取。[progress] 报“取好几章 / 共几章”。
     */
    suspend fun take(catalog: Catalog, bookUrl: String, keep: File? = null, progress: (Int, Int) -> Unit = { _, _ -> }): Taken = withContext(Dispatchers.IO) {
        val session = session(catalog, hurry = false, person = true)
        val outline = outline(session, bookUrl)
        val files = gather(catalog, session, outline, outline.chapters.indices.toList(), keep, "再点一次下载会接着取", progress)
        val book = File(cacheOf(catalog.id), "book-${hash(bookUrl)}.epub")
        WebEpub.write(book, outline.title, outline.author, outline.intro, outline.chapters.mapIndexed { i, c -> c.name to files[i] }, uid = hash(outline.url))
        ready[bookUrl] = book
        Taken(files.size, files.count { it == null }, outline.paid)
    }

    /** 看看这本书现在的目录，什么也不存。读者不在跟前：不催，也不请他填验证码。 */
    suspend fun look(catalog: Catalog, bookUrl: String): WebOutline = withContext(Dispatchers.IO) { outline(session(catalog, hurry = false), bookUrl) }

    /**
     * 在书架上那本 [shelf] 的末尾接上 [fresh] 这几章（刚看过的目录 [outline] 里新的那几章），写到 [into]；返回接上几章、几章没取到正文。
     * 原来的章节一个字不动，也不重取：网站撤下了、改短了的，读者手里的还在。边看边取的只接目录；整本的把新的几章取来。
     */
    suspend fun append(catalog: Catalog, outline: WebOutline, fresh: List<WebOutline.Item>, shelf: File, into: File): Taken = withContext(Dispatchers.IO) {
        into.parentFile!!.mkdirs()
        WebOutline.of(shelf)?.let { old ->
            writeOutline(WebOutline(old.url, old.title, old.author, old.intro, old.chapters + fresh, outline.paid, outline.variables, outline.book), into)
            return@withContext Taken(fresh.size, 0, outline.paid)
        }
        if (fresh.size > MAX_NEW) throw RemoteException("新的有 ${fresh.size} 章，太多了：在书籍详情里点“从原文件刷新”")
        val urls = fresh.mapTo(HashSet()) { it.url }
        val which = outline.chapters.indices.filter { outline.chapters[it].url in urls }
        val files = gather(catalog, session(catalog, hurry = false), outline, which, keep = null, again = "下次检查会接着取", tail = true)
        // 末尾几章还没有正文的先不接：下次检查还认得出它们是新的，会再取。
        val ready = files.indexOfLast { it != null } + 1
        if (ready == 0) throw RemoteException("有新章节，但没取到正文：过些时候再检查，或要登录才能看")
        val old = File(into.path + ".old")
        try {
            check(old.mkdirs()) { "没有地方放章节" }
            val had = WebEpub.chapters(shelf).mapIndexed { i, (name, lines) -> name to lines?.let { File(old, "$i").apply { writeText(it.joinToString("\n")) } } }
            WebEpub.write(into, outline.title, outline.author, outline.intro, had + (0 until ready).map { outline.chapters[which[it]].name to files[it] }, uid = hash(outline.url), clean = had.size)
        } finally {
            old.deleteRecursively()
        }
        Taken(ready, files.take(ready).count { it == null }, outline.paid)
    }

    private fun writeOutline(o: WebOutline, into: File) = WebEpub.write(into, o.title, o.author, o.intro, o.chapters.map { it.name to null }, uid = hash(o.url), outline = o)

    /**
     * 取 [outline] 里的 [which] 这几章，各存在哪；网站上没有正文的为空。[again]：中途停下时，怎么接着取。
     * [tail]：接在末尾的几章，一连几章没有正文时后面的不取了，前面取到的照样要；不然当作网站改版了，报错。
     */
    private suspend fun gather(
        catalog: Catalog, session: Session, outline: WebOutline, which: List<Int>, keep: File?, again: String, progress: (Int, Int) -> Unit = { _, _ -> }, tail: Boolean = false,
    ): List<File?> {
        val folder = chaptersOf(catalog, session.source)
        val urls = outline.chapters.mapTo(HashSet()) { it.url }
        val all = which.map { outline.chapters[it] }
        val files = arrayOfNulls<File>(all.size)
        val missing = BooleanArray(all.size)
        all.forEachIndexed { i, c -> files[i] = File(folder, chapterFile(c.url)).since(session.since) }
        val left = ArrayDeque(all.indices.filter { files[it] == null })
        var done = all.size - left.size
        var stopped: Pair<Int, Exception>? = null
        progress(done, all.size)
        coroutineScope {
            repeat(minOf(most(), left.size)) {
                launch {
                    val mine = session(catalog, hurry = false)
                    while (true) {
                        // 有一章停下了，后面的不再取；别的工人手上那一章取完、存好再走。
                        val i = synchronized(left) { if (stopped == null) left.removeFirstOrNull() else null } ?: break
                        try {
                            val file = fetch(mine, outline, which[i], urls, folder, keep)
                            synchronized(left) {
                                files[i] = file
                                if (file == null) {
                                    missing[i] = true
                                    var from = i
                                    while (from > 0 && missing[from - 1]) from--
                                    var to = i
                                    while (to < all.lastIndex && missing[to + 1]) to++
                                    if (to - from + 1 >= minOf(MISSING_IN_ROW, all.size)) if (tail) left.clear() else throw RemoteException("取不出正文：网站可能改版了，或正文要登录才能看")
                                }
                                progress(++done, all.size)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            synchronized(left) { if (stopped.let { it == null || it.first > i }) stopped = i to e }
                        }
                    }
                }
            }
        }
        stopped?.let { (i, e) -> throw RemoteException("取到第 ${which[i] + 1} 章时停下了：${e.message}。前面的已经存着，$again").also { if (e is Unreachable) throw Unreachable(it.message!!) } }
        return files.toList()
    }

    /** 有这个文件，而且是 [time] 以后存的。 */
    private fun File.since(time: Long): File? = takeIf { it.isFile && it.lastModified() >= time }

    /** 取一章存进 [folder]，返回那个文件；[spare] 里有就直接抄过来。网站上没有这一章时为空。 */
    private suspend fun fetch(session: Session, outline: WebOutline, index: Int, urls: Set<String>, folder: File, spare: File?): File? {
        val item = outline.chapters[index]
        val name = chapterFile(item.url)
        val file = File(folder, name)
        val key = hash(session.source.url) + name
        val lock = fetching.getOrPut(key) { Mutex() }
        try {
            lock.withLock {
                file.since(session.since)?.let { return it }
                val other = spare?.let { File(it, name) }?.since(session.since)
                val text = if (other != null) other.readText() else {
                    val lines = try { body(session, outline, index, urls) } catch (_: Missing) { emptyList() }
                    if (lines.isEmpty()) return null
                    lines.joinToString("\n")
                }
                return store(folder, name, text)
            }
        } finally {
            fetching.remove(key, lock)
        }
    }

    /** 先写旁边再改名：写到一半退出时不会留下半章当成整章。 */
    private fun store(folder: File, name: String, text: String): File {
        folder.mkdirs()
        val part = File(folder, "$name.${System.nanoTime()}.part")
        part.writeText(text)
        return File(folder, name).also { if (!part.renameTo(it)) throw RemoteException("存不下章节：检查手机剩余空间") }
    }

    /**
     * 收进书架或刷新时读这本书：刚取好的直接给，没有就现取。边看边取的（[online]）只重取目录，
     * 整本的只取没存过的章节。在 IO 线程里调用。
     */
    fun open(bookUrl: String, catalogs: List<Catalog>, online: Boolean = false): InputStream {
        val file = ready.remove(bookUrl)?.takeIf { it.isFile } ?: runBlocking {
            val id = bookUrl.removePrefix("$SCHEME://").substringBefore('/')
            val catalog = catalogs.firstOrNull { it.id == id } ?: throw RemoteException("这本书的书源已经删除")
            if (online) begin(catalog, bookUrl) else take(catalog, bookUrl)
            ready.remove(bookUrl)!!
        }
        return file.inputStream()
    }

    /** 书源删掉时，它存着的章节一起删。 */
    fun forget(catalogId: String) {
        cacheOf(catalogId).deleteRecursively()
    }

    private fun cacheOf(catalogId: String) = File(cache, hash(catalogId))

    private fun chaptersOf(catalog: Catalog, source: WebSource) = File(cacheOf(catalog.id), hash(source.bodyKey)).apply { mkdirs() }

    /** 第 [index] 章的正文，一段一行；分成几页的接起来。[chapters] 是目录里的地址：“下一页”指到下一章时就停。 */
    private suspend fun body(session: Session, outline: WebOutline, index: Int, chapters: Set<String>): List<String> {
        val item = outline.chapters[index]
        session.at(outline)
        session.script.variables.putAll(item.kept)
        session.script.chapter = mapOf("title" to item.name, "url" to item.url, "index" to "$index")
        val source = session.source
        val rules = session.rules
        val lines = ArrayList<String>()
        val dress = { r: WebRequest -> if (source.bodyJs.isEmpty() && source.bodyResource.isEmpty()) r else r.copy(view = true, js = source.bodyJs.ifEmpty { r.js }, resource = source.bodyResource) }
        session.walk(item.url, MAX_BODY_PAGES, dress = dress) { page ->
            lines += plain(rules.text(page.node, source.body, page.url))
            rules.urls(page.node, source.nextBody, page.url).filter { it !in chapters }
        }
        return if (source.bodyReplace.isEmpty()) lines else plain(rules.replace(lines.joinToString("\n"), source.bodyReplace))
    }

    // ---------- 体检 ----------

    /** 体检的一步：做成了没有；[note] 是取到了什么，或为什么不行。 */
    data class Step(val name: String, val ok: Boolean, val note: String)

    /**
     * 照读者用它的样子走一遍：搜索、分类、目录、正文，不存任何东西。搜索和分类有一样能用就接着往下试。
     * 每做完一步报一次 [report]。
     */
    suspend fun check(catalog: Catalog, report: (List<Step>) -> Unit = {}): List<Step> = withContext(Dispatchers.IO) {
        val steps = ArrayList<Step>()
        suspend fun <T> step(name: String, note: (T) -> String, work: suspend () -> T): T? {
            val (got, step) = try {
                withTimeout(CHECK_MS) { work() }.let { it to Step(name, true, note(it)) }
            } catch (_: TimeoutCancellationException) {
                null to Step(name, false, "等太久没有回应")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null to Step(name, false, e.message ?: "出错了")
            }
            coroutineContext.ensureActive()
            steps += step
            report(steps.toList())
            return got
        }
        val source = try { source(catalog) } catch (e: RemoteException) {
            return@withContext listOf(Step("规则", false, e.message!!)).also(report)
        }
        val books = ArrayList<String>()
        if (source.canSearch) step<Pair<String, List<RemoteItem>>>("搜索", { (word, found) -> "搜“$word”，找到 ${found.size} 本" }) {
            (listOf(source.checkWord) + CHECK_WORDS).filter { it.isNotEmpty() }.distinct().firstNotNullOfOrNull { word -> search(catalog, word).items.takeIf { it.isNotEmpty() }?.let { word to it } }
                ?: throw RemoteException("什么都搜不到：网站可能改版了")
        }?.let { (_, found) -> books += urls(found) }
        if (source.canExplore) step<RemotePage>("分类", { "「${it.title}」里有 ${it.items.size} 本" }) {
            val first = categories(catalog).firstOrNull { it.url.isNotEmpty() } ?: throw RemoteException("没有读出分类")
            explore(catalog, first, 1).also { if (it.items.isEmpty()) throw RemoteException("「${first.title}」里没有读出书：网站可能改版了") }
        }?.let { books += urls(it.items) }
        if (books.isEmpty()) return@withContext steps
        // 头一本可能正好下架了、整本要付费：换一本再试。
        val toc = step<WebOutline>("目录", { "《${it.title}》共 ${it.chapters.size} 章" }) {
            var failed: Exception? = null
            books.distinct().take(3).firstNotNullOfOrNull { url ->
                try { outline(session(catalog, hurry = true), url) } catch (e: IOException) { failed = failed ?: e; null }
            } ?: throw failed!!
        } ?: return@withContext steps
        step<String>("正文", { it }) {
            val chars = body(session(catalog, hurry = true), toc, 0, toc.chapters.mapTo(HashSet()) { it.url }).sumOf { it.length }
            if (chars == 0) throw RemoteException("取不出正文：网站可能改版了，或要登录才能看")
            "「${toc.chapters[0].name}」取到 $chars 字"
        }
        steps
    }

    private fun urls(items: List<RemoteItem>) = items.filterIsInstance<RemoteItem.Book>().take(2).map { it.files.single().url }

    // ---------- 请求 ----------

    /** 这一页本来就没有（404、410）：少这一章，不让整本书停下。 */
    private class Missing : IOException("找不到这一页")

    /** 准备好的一个请求。 */
    private class Asked(
        val request: Request, val charset: String?, val pause: Long, val site: String,
        /** 用网页视图打开。 */
        val view: WebLoad? = null,
        /** 不是 2xx 的也要：登录脚本、检查登录的脚本要看网站说了什么。 */
        val any: Boolean = false,
    )

    private fun request(session: Session, request: WebRequest): Asked {
        val source = session.source
        val url = request.url.substringBefore('#').toHttpUrlOrNull() ?: throw RemoteException("地址不对：${request.url}")
        val kept = session.account?.header?.takeIf { it.isNotEmpty() }?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { WebSource.plainHeaders(it, secret = true) }.orEmpty()
        val secret = WebSource.SECRET + kept.keys.map { it.lowercase() }
        val headers = (source.headers(session.rules) + kept + request.headers).let { all -> if (siteOf(url) == session.site) all else all.filterKeys { it.lowercase() !in secret } }
        val built = Request.Builder().url(url).apply {
            if (session.site.isNotEmpty()) tag(Login::class.java, Login(session.site, secret))
            // 登录过、验证过的网站常常只认同一个浏览器。
            header("User-Agent", if (session.site.isEmpty()) AGENT else session.agent)
            headers.forEach { (k, v) -> header(k, v) }
            request.post?.let { body ->
                val type = if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) "application/json" else "application/x-www-form-urlencoded"
                post(body.toByteArray(charsetOf(request.charset) ?: Charsets.UTF_8).toRequestBody((headers.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value ?: type).toMediaType()))
            }
        }.build()
        val view = if (request.view) WebLoad(url.toString(), headers = headers, post = request.post?.toByteArray(), js = request.js, resource = request.resource.takeIf { it.isNotEmpty() }?.let(::Regex)) else null
        return Asked(built, request.charset, source.pause, session.site, view, any = session.account != null || source.loginCheck.isNotEmpty())
    }

    private suspend fun ask(asked: Asked, hurry: Boolean): WebAnswer {
        if (!robotsOf(asked.request.url, hurry).allows(asked.request.url)) throw RemoteException("这个网站的 robots.txt 不允许程序读取这一页，灵阅照做")
        val got = send(asked.request, asked.pause, hurry, asked.any)
        if (!asked.any) expect(got.code, asked.request.url.toString(), asked.site)
        val charset = charsetOf(asked.charset) ?: got.charset ?: sniff(got.bytes) ?: Charsets.UTF_8
        return WebAnswer(got.url, String(got.bytes, charset), got.code, got.headers.filterKeys { asked.any || !it.equals("Set-Cookie", true) })
    }

    /** 网站没给要的那一页时，说明原因。 */
    private fun expect(code: Int, page: String, site: String) {
        when (code) {
            in 200..299 -> Unit
            404, 410 -> throw Missing()
            401, 402, 403 -> throw NeedsReader(
                if (site.isNotEmpty()) "网站不让看（$code）：登录可能过期了，可以在书源的“编辑”里重新登录；要付费的，灵阅不绕过"
                else "网站不让看（$code）：可能要登录、付费或验证，灵阅不绕过。可以自己去网站上验证，有账号的在书源的“编辑”里登录", page,
            )
            429, 503 -> throw NeedsReader("网站嫌请求太多，或要先验证（$code）。过一会儿再试", page)
            else -> throw RemoteException("网站出错（$code）")
        }
    }

    /** 用网页视图打开一页，守的规矩和直接取一样。 */
    private suspend fun visit(url: HttpUrl, pause: Long, hurry: Boolean, work: suspend () -> WebAnswer): WebAnswer {
        if (!robotsOf(url, hurry).allows(url)) throw RemoteException("这个网站的 robots.txt 不允许程序读取这一页，灵阅照做")
        val gate = gates.getOrPut(url.host) { SiteGate(most, gap) }
        gate.enter(hurry, pause)
        return try { work() } finally { gate.leave() }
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

    private class Got(val url: String, val code: Int, val bytes: ByteArray, val charset: Charset?, val headers: Map<String, String>)

    /** 轮到了再发请求，连正文一起读完才让出位子。网断了一下、网站说太多时歇一会儿再试，一共试 [TRIES] 次。 */
    private suspend fun send(request: Request, pause: Long, hurry: Boolean, any: Boolean = false): Got {
        val gate = gates.getOrPut(request.url.host) { SiteGate(most, gap) }
        var tried = 0
        while (true) {
            gate.enter(hurry, pause)
            var rest = again shl tried
            val got = try {
                call(request).use { r -> Got(r.request.url.toString(), r.code, if (r.isSuccessful || any) read(r) else ByteArray(0), r.body?.contentType()?.charset(), r.headers.toMap()) }
            } catch (e: RemoteException) {
                throw e
            } catch (e: IOException) {
                if (++tried >= TRIES || e is UnknownHostException || e is SSLException) throw friendly(e, request.url.host)
                null
            } finally {
                gate.leave()
            }
            if (got != null) {
                if (got.code != 429 && got.code != 503) return got.also { gate.fine() }
                gate.tooMany()
                // 网站说了等多久就等多久；要等太久的不等了，告诉读者。
                val told = got.headers.entries.firstOrNull { it.key.equals("Retry-After", true) }?.value?.trim()?.toLongOrNull()?.times(1_000L)
                if (++tried >= TRIES || told != null && told > MAX_REST) return got
                rest = maxOf(rest, told ?: 0L)
            }
            delay(rest)
        }
    }

    private suspend fun call(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = http.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
            override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
        })
    }

    private fun friendly(e: IOException, host: String): IOException = when (e) {
        is UnknownHostException -> Unreachable("找不到 $host：检查网络，或网站已经关了")
        is SocketTimeoutException -> Unreachable("等太久没有回应")
        is SSLException -> RemoteException("安全连接失败：证书无效或不受信任")
        else -> Unreachable("网络出错：${e.message ?: e.javaClass.simpleName}")
    }

    /** 网站的 robots.txt，一次打开应用只取一回；没有这份文件、取不到时当作没有限制。 */
    private suspend fun robotsOf(url: HttpUrl, hurry: Boolean): Robots {
        val origin = "${url.scheme}://${url.host}:${url.port}"
        return robots[origin] ?: askingRobots.getOrPut(origin) { Mutex() }.withLock {
            robots[origin]?.let { return it }
            val got = try {
                send(Request.Builder().url("$origin/robots.txt").header("User-Agent", AGENT).build(), 0L, hurry)
            } catch (_: RemoteException) {
                // 网络不通时不记下来：正文的请求自己会说明原因。
                return Robots("")
            }
            Robots(if (got.code in 200..299) String(got.bytes, Charsets.UTF_8) else "").also { robots[origin] = it }
        }
    }

    companion object {
        const val SCHEME = "webbook"
        private const val MORE = "more"
        private const val ALONE = "这个书源要你亲自填验证码或验证：单独打开它，或点开这一章"
        private const val AGENT = "Mozilla/5.0 (Linux; Android) LingYueReader"
        private const val MAX_PAGE = 16 * 1024 * 1024
        private const val MAX_CHAPTERS = 10_000
        private const val MAX_TOC_PAGES = 500
        private const val MAX_BODY_PAGES = 50
        private const val MAX_LIST_PAGES = 100
        private const val MISSING_IN_ROW = 5
        /** 检查新章节时，一本整本的书最多顺手取几章。 */
        private const val MAX_NEW = 100
        /** 一个网站同时最多几个请求：平常的，和读者选“更快”时的。 */
        const val MOST = 16
        const val MOST_FAST = 32
        /** 体检的一步最多等多久。 */
        private const val CHECK_MS = 30_000L
        /** 体检时书源没说搜什么，就搜公版的这一本；还没有就搜一个常用字。 */
        private val CHECK_WORDS = listOf("西游记", "的")
        private const val TRIES = 3
        private const val MAX_REST = 30_000L

        /** 一章存成的文件名。 */
        internal fun chapterFile(url: String): String = hash(url)

        /** 书在书架上记的来源：哪个书源、书的网址、书名和作者，还有列表规则给它存的变量。 */
        internal fun bookUrl(catalogId: String, url: String, name: String, author: String?, kept: Map<String, String> = emptyMap()): String {
            fun e(s: String) = URLEncoder.encode(s, "UTF-8")
            return "$SCHEME://$catalogId/?u=${e(url)}&n=${e(name)}" + author?.let { "&a=${e(it)}" }.orEmpty() +
                if (kept.isEmpty()) "" else "&v=" + e(JSONObject(kept.toSortedMap() as Map<*, *>).toString())
        }

        /** [bookUrl] 那样的地址里，书自己的网址。 */
        internal fun addressOf(bookUrl: String): String? = queryOf(bookUrl)["u"]

        /** [bookUrl] 那样的地址是哪个书源的；不是网页书源的书时为空。 */
        internal fun catalogOf(bookUrl: String): String? = if (bookUrl.startsWith("$SCHEME://")) bookUrl.removePrefix("$SCHEME://").substringBefore('/') else null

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
