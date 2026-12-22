package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import java.nio.charset.Charset

/** 要发的一个请求。 */
data class WebRequest(
    val url: String, val post: String? = null, val charset: String? = null, val headers: Map<String, String> = emptyMap(),
    /** 用网页视图打开；[js]、[resource] 见 [WebLoad]。 */
    val view: Boolean = false, val js: String = "", val resource: String = "",
)

/** 书源里的一个分类：[url] 是地址模板（可以带页码）；为空时只是一组分类的小标题。 */
data class WebCategory(val title: String, val url: String)

/**
 * 一个“阅读”（Legado）格式的网页书源：一段 JSON，写着某个网站怎么搜索、目录和正文在网页的哪里。
 *
 * 书源里的脚本可以运行（见 [WebScript]），网页视图可以用，验证码交给读者自己填（见 [WebBrowser]）；解密不支持，
 * 用到它的书源在导入时就说明用不了（[problem]）。要登录的，书源自己写了登录页的用它的（[hasLoginForm]），其余在网站自己的网页上登录（[loginPage]）。
 */
class WebSource internal constructor(private val json: JSONObject) {
    val name: String = json.optString("bookSourceName").trim().ifEmpty { "未命名书源" }
    /** 网站地址；有的书源在后面用 `#` 写备注，去掉。 */
    val url: String = json.optString("bookSourceUrl").trim().substringBefore('#').trimEnd('/')
    val searchUrl: String = text("searchUrl")
    /** 各条规则的脚本共用的函数。 */
    val library: String = text("jsLib")

    private fun text(key: String): String = if (json.isNull(key)) "" else json.optString(key).trim()

    /** 有的导出把规则对象存成了字符串。 */
    private fun rules(key: String): JSONObject = json.optJSONObject(key) ?: runCatching { JSONObject(text(key)) }.getOrDefault(JSONObject())

    private val search = rules("ruleSearch")
    private val explore = rules("ruleExplore")
    private val info = rules("ruleBookInfo")
    private val toc = rules("ruleToc")
    private val content = rules("ruleContent")

    private fun JSONObject.rule(key: String): String = if (isNull(key)) "" else optString(key).trim()
    /** 可有可无的字段（封面、简介）：规则用不了就当没有。 */
    private fun JSONObject.optional(key: String): String = rule(key).takeIf { WebRules.unsupported(it) == null }.orEmpty()

    /** 一组书的规则：在哪、书名、作者…… */
    inner class BookRules internal constructor(o: JSONObject) {
        val list = o.rule("bookList")
        val name = o.rule("name")
        val url = o.rule("bookUrl")
        val author = o.optional("author")
        val intro = o.optional("intro")
        val cover = o.optional("coverUrl")
        val kind = o.optional("kind")
        val words = o.optional("wordCount")
        val latest = o.optional("lastChapter")
        internal val needed get() = listOf(list, name, url)
    }

    val searchRules = BookRules(search)
    /** 书源自己说体检时搜什么词。 */
    val checkWord = search.rule("checkKeyWord")
    /** 分类没单独写规则时和搜索的一样。 */
    val exploreRules = if (explore.rule("bookList").isEmpty()) searchRules else BookRules(explore)

    val infoInit = info.rule("init")
    val infoName = info.optional("name")
    val infoAuthor = info.optional("author")
    val infoIntro = info.optional("intro")
    val tocUrl = info.rule("tocUrl")

    val chapterList = toc.rule("chapterList")
    val chapterName = toc.rule("chapterName")
    val chapterUrl = toc.rule("chapterUrl")
    val nextToc = toc.rule("nextTocUrl")
    /** 标着要付费的章节：不取，除非读者登录了、网站又标着他已经买过（[bought]）。 */
    val paid = toc.rule("isVip")
    val bought = toc.rule("isPay").takeIf { WebRules.unsupported(it) == null }.orEmpty()

    val body = content.rule("content")
    val nextBody = content.rule("nextContentUrl")
    val bodyReplace = content.rule("replaceRegex")
    /** 正文要用网页视图打开：打开以后跑的脚本，或要等的资源地址。 */
    val bodyJs = content.rule("webJs")
    val bodyResource = content.rule("sourceRegex")

    /** 正文规则变了，以前存着的章节就不能再用。 */
    val bodyKey: String get() = (listOf(url, body, nextBody, bodyReplace, library) + listOf(bodyJs, bodyResource).filter { it.isNotEmpty() }).joinToString("\n")

    val canSearch: Boolean get() = searchUrl.isNotEmpty() && searchRules.list.isNotEmpty() && WebUrls.unsupported(searchUrl) == null && searchRules.needed.none { WebRules.unsupported(it) != null }

    private val exploreUrl: String = text("exploreUrl").takeIf { it.isNotEmpty() && WebRules.unsupported(it.takeIf(::scripted).orEmpty()) == null && exploreRules.needed.none { r -> r.isEmpty() || WebRules.unsupported(r) != null } }.orEmpty()
    val canExplore: Boolean get() = exploreUrl.isNotEmpty() && (scripted(exploreUrl) || parseCategories(exploreUrl).any { it.url.isNotEmpty() })

    private fun scripted(s: String) = s.startsWith("@js:", true) || s.startsWith("<js>", true)

    private var categoryList: List<WebCategory>? = null

    /** 分类。有的书源用脚本算出来，所以要给 [rules]；算过一次就记着。 */
    internal fun categories(rules: WebRules): List<WebCategory> = categoryList
        ?: parseCategories(if (scripted(exploreUrl)) rules.text("", exploreUrl, url) else exploreUrl).also { categoryList = it }

    /** `名字::地址` 一行一个（或用 && 隔开），或 JSON 数组。 */
    private fun parseCategories(raw: String): List<WebCategory> {
        val all = if (raw.startsWith("[")) {
            runCatching { JSONArray(raw) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { WebCategory(it.optString("title").trim(), it.optString("url").trim()) } }.orEmpty()
        } else raw.split(Regex("\\n|&&")).map { WebCategory(it.substringBefore("::").trim(), it.substringAfter("::", "").trim()) }
        return all.filter { it.title.isNotEmpty() && WebUrls.unsupported(it.url) == null }
    }

    private var headerMap: Map<String, String>? = null

    /** 读者在这个书源自带的登录页里填过：它给的登录状态（Cookie、Authorization）照它的带。 */
    internal var trusted = false

    internal fun headersIn(o: JSONObject): Map<String, String> = plainHeaders(o, trusted)

    /** 要读者动手（填验证码、过验证）的书源：网站得认得出前后是同一个人，所以要记 Cookie。 */
    val asksReader: Boolean by lazy { json.toString().let { "getVerificationCode" in it || "startBrowser" in it } }

    /** 每取来一页先给它看的脚本：登录过期了它会重新登录。用不了的不跑。 */
    val loginCheck: String = text("loginCheckJs").takeIf { it.isNotEmpty() && WebScript.missing(it) == null }.orEmpty()

    private val loginUi = text("loginUi")
    /** `loginUrl` 写的是脚本（不是网址）时的那段脚本。 */
    private val loginScript: String = text("loginUrl").let { s ->
        when {
            scripted(s) -> s.removePrefix("@js:").removePrefix("@JS:").replace(Regex("^<js>|</js>\\s*$", RegexOption.IGNORE_CASE), "")
            s.startsWith("javascript:", true) -> s.drop("javascript:".length)
            s.any { it == '(' || it == '{' || it == '\n' } -> s
            else -> ""
        }
    }.takeIf { WebScript.missing(it) == null }.orEmpty()

    /** 书源自己写了登录页（要填哪几项）。 */
    val hasLoginForm: Boolean get() = loginUi.isNotEmpty()

    /** 登录要跑的脚本；没有写时为空。 */
    internal val loginCode: String? get() = loginScript.takeIf { it.isNotEmpty() }?.let { "$it\nif (typeof login === 'function') login();" }

    /** 登录页上的一个按钮：先把登录脚本里的函数备好，再跑它写的那段。 */
    internal fun buttonCode(action: String): String = "$loginScript\n$action"

    /** 登录页上有哪几项。 */
    internal fun loginForm(rules: WebRules): List<LoginField> {
        val raw = if (scripted(loginUi)) rules.text("", loginUi, url) else loginUi
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return List(a.length()) { a.optJSONObject(it) }.filterNotNull().mapNotNull { o ->
            val name = o.optString("name").trim().ifEmpty { return@mapNotNull null }
            when (o.optString("type")) {
                "", "text" -> LoginField(name)
                "password" -> LoginField(name, secret = true)
                "button" -> LoginField(name, action = o.optString("action"))
                else -> null
            }
        }.distinctBy { it.name }
    }

    /** 从哪一页登录：书源写了网址就用它，但得是同一家网站，不然书源能把读者带到假的登录页去；没写就从首页。 */
    val loginPage: String get() {
        val home = url.toHttpUrlOrNull() ?: return url
        return text("loginUrl").takeIf { it.isNotEmpty() && !it.startsWith("javascript:", true) && !scripted(it) && it.none { c -> c.isWhitespace() || c == '{' } }
            ?.let(home::resolve)?.takeIf { siteOf(it) == siteOf(home) }?.toString() ?: home.toString()
    }

    /** 固定的请求头，也可能要用脚本算。Cookie 和 Authorization 是别人的登录状态，去掉。 */
    internal fun headers(rules: WebRules): Map<String, String> {
        headerMap?.let { return it }
        // 脚本里又取网页时，先不带这些头，免得绕回来。
        headerMap = emptyMap()
        val raw = text("header").let { if (scripted(it)) rules.text("", it, url) else it }
        return runCatching { JSONObject(raw.ifEmpty { "{}" }) }.getOrDefault(JSONObject()).let(::headersIn).also { headerMap = it }
    }

    /** 书源要求的请求间隔（毫秒）：`1500`，或 `次数/毫秒`。 */
    val pause: Long = text("concurrentRate").let { r ->
        if ('/' in r) (r.substringAfter('/').toLongOrNull() ?: 0L) / (r.substringBefore('/').toLongOrNull()?.coerceAtLeast(1L) ?: 1L) else r.toLongOrNull() ?: 0L
    }.coerceIn(0L, 60_000L)

    /** 这个书源用不了的原因；能用时为空。 */
    val problem: String? by lazy {
        when {
            !Regex("^https?://[^/\\s]+.*", RegexOption.IGNORE_CASE).matches(url) -> "没有写网站地址"
            json.optInt("bookSourceType", 0) != 0 -> "不是文字书源（有声、漫画或文件）"
            json.has("ruleSearchList") || json.has("ruleBookContent") -> "是旧版（2.0）格式"
            chapterList.isEmpty() || chapterUrl.isEmpty() || body.isEmpty() -> "没有写目录或正文的规则"
            library.isNotEmpty() && WebScript.missing(library) != null -> WebScript.missing(library)
            WebScript.missing(bodyJs) != null -> WebScript.missing(bodyJs)
            else -> listOf(infoInit, tocUrl, chapterList, chapterName, chapterUrl, nextToc, paid, body, nextBody, bodyReplace)
                .firstNotNullOfOrNull(WebRules::unsupported)
                ?: if (!canSearch && !canExplore) (WebUrls.unsupported(searchUrl) ?: searchRules.needed.firstNotNullOfOrNull(WebRules::unsupported) ?: "没有能用的搜索或分类")
                else null
        }
    }

    override fun toString(): String = json.toString()

    /** 书源原来写的地址，连后面的备注：认是不是同一个书源用它。 */
    val origin: String = json.optString("bookSourceUrl").trim()
    /** 书源的作者写的分组，用逗号隔开。 */
    val groups: List<String> = text("bookSourceGroup").split(Regex("[,;，；]")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val enabled: Boolean = json.optBoolean("enabled", true)
    /** 什么时候改过（毫秒）；没写时为 0。 */
    val updatedAt: Long = json.optLong("lastUpdateTime")

    /** 导入时认出来的一个。 */
    data class Found(val name: String, val url: String, val problem: String?, val rules: String, val origin: String = url, val groups: List<String> = emptyList(), val updatedAt: Long = 0L, val enabled: Boolean = true)

    companion object {
        /** 一段文字全是链接时（一行一个），给出要去取的地址；“一键导入”那种 `legado://…?src=` 取里面的。不是链接时为空。 */
        fun links(text: String): List<String> {
            val lines = text.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
            return lines.map { l ->
                val inner = if (Regex("^(legado|yuedu)://.*", RegexOption.IGNORE_CASE).matches(l)) runCatching { java.net.URLDecoder.decode(l.substringAfter("src=", ""), "UTF-8") }.getOrDefault("") else l
                inner.substringBefore('#').takeIf { it.toHttpUrlOrNull() != null } ?: return emptyList()
            }.distinct()
        }

        /** 有的链接给的是一份清单（`sourceUrls`），书源在清单列着的链接里。 */
        fun more(text: String): List<String> = runCatching { JSONObject(text.trim().trimStart('\uFEFF')).optJSONArray("sourceUrls") }.getOrNull()
            ?.let { a -> List(a.length()) { a.optString(it).trim() } }.orEmpty().filter { it.toHttpUrlOrNull() != null }

        /** 读一份书源文件：一个书源，或一组。读不出时抛出给读者看的说明。 */
        fun read(text: String): List<Found> {
            val head = text.trim().trimStart('\uFEFF')
            val items = when (val v = runCatching { JSONTokener(head).nextValue() }.getOrNull()) {
                is JSONObject -> listOf(v)
                is JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }
                else -> emptyList()
            }.filter { it.has("bookSourceUrl") }
            if (items.isEmpty()) throw RemoteException("没有读出书源：要“阅读”3.0 格式的 JSON")
            return items.map { WebSource(it) }.map { Found(it.name, it.url, it.problem, it.toString(), it.origin, it.groups, it.updatedAt, it.enabled) }.distinctBy { it.origin }
        }

        /** 说明“我是谁”的请求头。 */
        internal val SECRET = setOf("cookie", "authorization", "proxy-authorization")

        /** [secret]：连登录状态一起要。 */
        fun plainHeaders(o: JSONObject, secret: Boolean = false): Map<String, String> = o.keys().asSequence()
            .filterNot { h -> h.lowercase().let { it == "host" || it == "content-length" || !secret && it in SECRET } }
            .associateWith { o.optString(it) }
            .filterValues { v -> v.isNotBlank() && v.all { it in ' '..'~' } }
    }
}

/** 书源里的地址模板：`{{key}}`、`{{page}}`、`<第一页,其余页>`，可以夹脚本，后面可以跟一段 JSON 说明怎么请求。 */
internal object WebUrls {
    private val hole = Regex("""\{\{(.*?)\}\}""")
    private val pages = Regex("""<([^<>]*)>""")
    private val options = Regex(""",\s*\{(?!\{)""")

    fun unsupported(template: String): String? = WebScript.missing(template)

    /** 地址后面那段请求方式（`,{…}`）从哪里开始；没有时为空。 */
    fun optionAt(url: String): Int? = options.find(url)?.range?.first?.takeIf { option(url) != null }

    private fun option(template: String): JSONObject? = options.find(template)?.let { runCatching { JSONObject(template.substring(it.range.first + 1)) }.getOrNull() }

    fun hasPages(template: String): Boolean = pages.containsMatchIn(template) || template.contains("searchPage") || hole.findAll(template).any { "page" in it.groupValues[1] }

    private val scripts = Regex("""<js>(.*?)</js>|@js:(.*)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    /** 先跑夹在地址里的脚本：每段拿到前面拼出来的地址（result），后面的 `@result` 换成它的结果。 */
    private fun scripted(raw: String, base: String, script: WebScript?, extra: Map<String, Any>): String {
        if (!scripts.containsMatchIn(raw)) return raw
        var now = ""
        var from = 0
        fun plain(s: String) { if (s.isNotBlank()) now = s.trim().replace("@result", now) }
        scripts.findAll(raw).forEach { m ->
            plain(raw.substring(from, m.range.first))
            now = script!!.run(m.groupValues[1].ifEmpty { m.groupValues[2] }, now, base, extra).toString()
            from = m.range.last + 1
        }
        plain(raw.substring(from))
        return now
    }

    /** 地址里直接写着的中文、空格按 [charset] 转义；已经转过的不动。 */
    private fun escape(s: String, charset: String?): String =
        Regex("[^\\x21-\\x7e]+").replace(s) { URLEncoder.encode(it.value, charset ?: "UTF-8").replace("+", "%20") }

    /** 规则或脚本给出的地址：已经是真的地址，不再填 `{{}}` 和页码，只认后面那段请求方式。 */
    fun direct(url: String, base: String, script: WebScript? = null): WebRequest = request(url, base, script, emptyMap(), "") { s, _ -> s }

    fun build(raw: String, base: String, script: WebScript? = null, key: String = "", page: Int = 1): WebRequest {
        val extra = mapOf<String, Any>("key" to key, "page" to page)
        val template = scripted(raw, base, script, extra)
        fun fill(s: String, k: String) = hole.replace(pages.replace(s) { m -> m.groupValues[1].split(',').let { it.getOrElse(page - 1) { _ -> it.last() }.trim() } }) { m ->
            val e = m.groupValues[1].trim()
            if (e == "key") k else Arithmetic(e, page).value()?.toString() ?: (script ?: throw RemoteException("这里不能运行脚本")).run(e, "", base, extra).toString()
        }.replace("searchKey", k).replace("searchPage", page.toString())
        return request(template, base, script, extra, key, ::fill)
    }

    private fun request(template: String, base: String, script: WebScript?, extra: Map<String, Any>, key: String, fill: (String, String) -> String): WebRequest {
        unsupported(template)?.let { throw RemoteException("这个地址$it，灵阅不支持") }
        val o = option(template)
        val charset = o?.optString("charset")?.takeIf { it.isNotBlank() && runCatching { Charset.forName(it) }.isSuccess }
        val encoded = URLEncoder.encode(key, charset ?: "UTF-8")
        val url = fill(if (o == null) template else template.substring(0, options.find(template)!!.range.first), encoded).trim()
            .let { u -> o?.optString("js")?.takeIf { it.isNotBlank() }?.let { script?.run(it, u, base, extra)?.toString() } ?: u }.let { escape(it, charset) }
        val post = if (o?.optString("method").equals("POST", true)) {
            val body = o!!.opt("body")?.takeIf { it != JSONObject.NULL }?.toString().orEmpty()
            // JSON 的正文里，关键字按 JSON 字符串转义；表单里按编码转义。
            if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) fill(body, JSONObject.quote(key).drop(1).dropLast(1)) else escape(fill(body, encoded), charset)
        } else null
        val headers = (o?.optJSONObject("headers") ?: o?.optString("headers")?.let { runCatching { JSONObject(it) }.getOrNull() })?.let { h -> script?.source?.headersIn(h) ?: WebSource.plainHeaders(h) }.orEmpty()
        val js = o?.optString("webJs").orEmpty()
        val view = js.isNotEmpty() || o?.optString("webView").orEmpty().let { it.isNotEmpty() && it != "false" && it != "null" }
        return WebRequest(WebRules.absolute("$base/", url).ifEmpty { throw RemoteException("书源里的地址不对：$url") }, post, charset, headers, view, js)
    }

    /** 页码的加减乘除：`page`、`page-1`、`(page-1)*20`。不是这样的式子给空。 */
    private class Arithmetic(private val s: String, private val page: Int) {
        private var i = 0
        fun value(): Int? = runCatching { sum().also { skip(); require(i == s.length) } }.getOrNull()
        private fun skip() { while (i < s.length && s[i] == ' ') i++ }
        private fun take(vararg c: Char): Char? { skip(); return s.getOrNull(i)?.takeIf { it in c }?.also { i++ } }
        private fun sum(): Int { var v = product(); while (true) v = when (take('+', '-')) { '+' -> v + product(); '-' -> v - product(); else -> return v } }
        private fun product(): Int { var v = one(); while (true) v = when (take('*', '/')) { '*' -> v * one(); '/' -> v / one(); else -> return v } }
        private fun one(): Int {
            if (take('(') != null) return sum().also { requireNotNull(take(')')) }
            skip()
            if (s.startsWith("page", i)) { i += 4; return page }
            val from = i
            while (i < s.length && s[i].isDigit()) i++
            return s.substring(from, i).toInt()
        }
    }
}
