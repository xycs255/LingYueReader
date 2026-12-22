package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.net.URLEncoder
import java.nio.charset.Charset

/** 要发的一个请求。 */
data class WebRequest(val url: String, val post: String? = null, val charset: String? = null, val headers: Map<String, String> = emptyMap())

/** 书源里的一个分类：[url] 是地址模板（可以带页码）。 */
data class WebCategory(val title: String, val url: String)

/**
 * 一个“阅读”（Legado）格式的网页书源：一段 JSON，写着某个网站怎么搜索、目录和正文在网页的哪里。
 *
 * 只取不用登录、不用脚本就能读的部分：Cookie、登录、验证码、网页视图和解密都不支持，
 * 用到它们的书源在导入时就说明用不了（[problem]），不会试着绕过去。
 */
class WebSource internal constructor(private val json: JSONObject) {
    val name: String = json.optString("bookSourceName").trim().ifEmpty { "未命名书源" }
    /** 网站地址；有的书源在后面用 `#` 写备注，去掉。 */
    val url: String = json.optString("bookSourceUrl").trim().substringBefore('#').trimEnd('/')
    val searchUrl: String = text("searchUrl")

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
        internal val needed get() = listOf(list, name, url)
    }

    val searchRules = BookRules(search)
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
    /** 标着要付费的章节：不取。 */
    val paid = toc.rule("isVip")

    val body = content.rule("content")
    val nextBody = content.rule("nextContentUrl")
    val bodyReplace = content.rule("replaceRegex")

    /** 正文规则变了，以前存着的章节就不能再用。 */
    val bodyKey: String get() = listOf(url, body, nextBody, bodyReplace).joinToString("\n")

    val canSearch: Boolean get() = searchUrl.isNotEmpty() && searchRules.list.isNotEmpty() && WebUrls.unsupported(searchUrl) == null && searchRules.needed.none { WebRules.unsupported(it) != null }

    /** 分类：`名字::地址` 一行一个（或用 && 隔开），或 JSON 数组。 */
    val categories: List<WebCategory> by lazy {
        val raw = text("exploreUrl")
        if (raw.isEmpty() || exploreRules.needed.any { it.isEmpty() || WebRules.unsupported(it) != null }) return@lazy emptyList()
        val all = if (raw.startsWith("[")) {
            runCatching { JSONArray(raw) }.getOrNull()?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { WebCategory(it.optString("title").trim(), it.optString("url").trim()) } }.orEmpty()
        } else raw.split(Regex("\\n|&&")).map { WebCategory(it.substringBefore("::").trim(), it.substringAfter("::", "").trim()) }
        all.filter { it.title.isNotEmpty() && it.url.isNotEmpty() && WebUrls.unsupported(it.url) == null }
    }

    /** 固定的请求头。Cookie 和 Authorization 是别人的登录状态，去掉。 */
    val headers: Map<String, String> = runCatching { JSONObject(text("header").ifEmpty { "{}" }) }.getOrDefault(JSONObject()).let(::plainHeaders)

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
            else -> listOf(infoInit, tocUrl, chapterList, chapterName, chapterUrl, nextToc, paid, body, nextBody, bodyReplace)
                .firstNotNullOfOrNull(WebRules::unsupported)
                ?: if (listOf("webJs", "sourceRegex").any { content.rule(it).isNotEmpty() }) "要打开网页视图"
                else if (!canSearch && categories.isEmpty()) (WebUrls.unsupported(searchUrl) ?: searchRules.needed.firstNotNullOfOrNull(WebRules::unsupported) ?: "没有能用的搜索或分类")
                else null
        }
    }

    override fun toString(): String = json.toString()

    /** 导入时认出来的一个。 */
    data class Found(val name: String, val url: String, val problem: String?, val rules: String)

    companion object {
        /** 读一份书源文件：一个书源，或一组。读不出时抛出给读者看的说明。 */
        fun read(text: String): List<Found> {
            val head = text.trim().trimStart('\uFEFF')
            if (head.startsWith("http", true) || head.startsWith("legado:", true) || head.startsWith("yuedu:", true)) {
                throw RemoteException("这是一个链接，不是书源内容。灵阅不从网上批量订阅书源；请粘贴书源的 JSON，或选它的文件")
            }
            val items = when (val v = runCatching { JSONTokener(head).nextValue() }.getOrNull()) {
                is JSONObject -> listOf(v)
                is JSONArray -> (0 until v.length()).mapNotNull { v.optJSONObject(it) }
                else -> emptyList()
            }.filter { it.has("bookSourceUrl") }
            if (items.isEmpty()) throw RemoteException("没有读出书源：要“阅读”3.0 格式的 JSON")
            return items.map { WebSource(it) }.map { Found(it.name, it.url, it.problem, it.toString()) }.distinctBy { it.url to it.name }
        }

        fun plainHeaders(o: JSONObject): Map<String, String> = o.keys().asSequence()
            .filterNot { it.lowercase() in setOf("cookie", "authorization", "proxy-authorization", "host", "content-length") }
            .associateWith { o.optString(it) }
            .filterValues { v -> v.isNotBlank() && v.all { it in ' '..'~' } }
    }
}

/** 书源里的地址模板：`{{key}}`、`{{page}}`、`<第一页,其余页>`，后面可以跟一段 JSON 说明怎么请求。 */
internal object WebUrls {
    private val hole = Regex("""\{\{(.*?)\}\}""")
    private val pages = Regex("""<([^<>]*)>""")
    private val options = Regex(""",\s*\{(?!\{)""")

    fun unsupported(template: String): String? = when {
        template.contains("<js>", true) || template.contains("@js:", true) || template.contains("java.") -> "要运行脚本"
        hole.findAll(template).any { val e = it.groupValues[1].trim(); e != "key" && Arithmetic(e, 1).value() == null } -> "要运行脚本"
        option(template)?.let { it.optBoolean("webView") || it.optString("webView") == "true" || it.has("webJs") || it.has("js") } == true -> "要打开网页视图"
        else -> null
    }

    private fun option(template: String): JSONObject? = options.find(template)?.let { runCatching { JSONObject(template.substring(it.range.first + 1)) }.getOrNull() }

    fun hasPages(template: String): Boolean = pages.containsMatchIn(template) || template.contains("searchPage") || hole.findAll(template).any { "page" in it.groupValues[1] }

    fun build(template: String, base: String, key: String = "", page: Int = 1): WebRequest {
        unsupported(template)?.let { throw RemoteException("这个地址$it，灵阅不支持") }
        val o = option(template)
        val charset = o?.optString("charset")?.takeIf { it.isNotBlank() && runCatching { Charset.forName(it) }.isSuccess }
        val encoded = URLEncoder.encode(key, charset ?: "UTF-8")
        fun fill(s: String, k: String) = hole.replace(pages.replace(s) { m -> m.groupValues[1].split(',').let { it.getOrElse(page - 1) { _ -> it.last() }.trim() } }) { m ->
            val e = m.groupValues[1].trim()
            if (e == "key") k else Arithmetic(e, page).value().toString()
        }.replace("searchKey", k).replace("searchPage", page.toString())

        val url = fill(if (o == null) template else template.substring(0, options.find(template)!!.range.first), encoded).trim()
        val post = if (o?.optString("method").equals("POST", true)) {
            val body = o!!.optString("body")
            // JSON 的正文里，关键字按 JSON 字符串转义；表单里按编码转义。
            fill(body, if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) JSONObject.quote(key).drop(1).dropLast(1) else encoded)
        } else null
        val headers = (o?.optJSONObject("headers") ?: o?.optString("headers")?.let { runCatching { JSONObject(it) }.getOrNull() })?.let(WebSource::plainHeaders).orEmpty()
        return WebRequest(WebRules.absolute("$base/", url).ifEmpty { throw RemoteException("书源里的地址不对：$url") }, post, charset, headers)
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
