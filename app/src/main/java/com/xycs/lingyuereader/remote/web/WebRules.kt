package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URI

/**
 * “阅读”书源的取值规则：从网页或 JSON 里取出一组条目、一段文字、一个地址。
 *
 * 认的写法：默认规则（`class.item.0@tag.a@text`）、`@css:`、XPath、JSONPath，`&&` `||` `%%` 组合，
 * 末尾的 `##正则##替换`，以及 `{{$.id}}` 这样的拼接。脚本（`<js>`、`@js:`）不执行，见 [unsupported]。
 * 节点（[Any]）是网页的 [Element]，或 JSON 的 [JSONObject]、[JSONArray]、值。
 */
internal object WebRules {
    /** 一页内容：像 JSON 就按 JSON，其余当网页。 */
    fun parse(body: String, url: String): Any {
        val head = body.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (head.startsWith("{") || head.startsWith("[")) {
            runCatching { JSONTokener(head).nextValue() }.getOrNull()?.takeIf { it is JSONObject || it is JSONArray }?.let { return it }
        }
        return Jsoup.parse(body, url)
    }

    /** 这条规则灵阅用不了的原因；能用时为空。 */
    fun unsupported(rule: String): String? = when {
        rule.isBlank() -> null
        rule.contains("<js>", true) || rule.contains("@js:", true) || rule.contains("java.") -> "要运行脚本"
        rule.contains("@put:", true) || rule.contains("@get:", true) -> "要用变量（@put / @get）"
        rule.trimStart('-', '+', ' ').startsWith(":") -> "用正则列表规则"
        rule.contains("[?(") -> "用 JSONPath 筛选式"
        template.findAll(rule).any { val e = it.groupValues[1].trim(); e != "baseUrl" && !isRule(e) } -> "要运行脚本"
        else -> null
    }

    /** 一组条目：搜索结果、目录。规则前加 `-` 时倒过来。 */
    fun list(node: Any, rule: String): List<Any> {
        val r = rule.trim()
        if (r.isEmpty()) return emptyList()
        val found = combine(r.trimStart('-', '+')) { nodes(node, it) }
        return if (r.startsWith("-")) found.reversed() else found
    }

    /** 一段文字，多处匹配时一处一行。[base] 是当前页地址。 */
    fun text(node: Any, rule: String, base: String): String {
        val (body, replace) = cut(rule.trim())
        if (body.isEmpty() && replace == null) return ""
        val raw = when {
            body.isEmpty() -> if (node is Element) node.text() else value(node)
            template.containsMatchIn(body) || oldTemplate.containsMatchIn(body) -> fill(node, body, base)
            else -> combine(body) { strings(node, it) }.filter { it.isNotBlank() }.joinToString("\n")
        }
        return (replace?.apply(raw) ?: raw).trim()
    }

    /** 一个地址：取第一处，换成绝对地址；取不到为空串。 */
    fun url(node: Any, rule: String, base: String): String = urls(node, rule, base).firstOrNull().orEmpty()

    fun urls(node: Any, rule: String, base: String): List<String> =
        text(node, rule, base).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { absolute(base, it) }.filter { it.isNotEmpty() }.distinct().toList()

    /** 相对地址换成绝对地址；不是 http(s) 的（javascript:、data:）给空串。 */
    fun absolute(base: String, href: String): String {
        val h = href.trim()
        if (h.startsWith("http://", true) || h.startsWith("https://", true)) return h
        if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(h)) return ""
        return runCatching { URI(base).resolve(h.replace(" ", "%20")).toString() }.getOrDefault("").takeIf { it.startsWith("http") }.orEmpty()
    }

    // ---------- 拆规则 ----------

    private val template = Regex("""\{\{(.*?)\}\}""", RegexOption.DOT_MATCHES_ALL)
    /** 旧写法：只有一层花括号的 JSONPath。 */
    private val oldTemplate = Regex("""\{(\$\.[^{}]+)\}""")

    private fun isRule(e: String) = e.startsWith("$.") || e.startsWith("$[") || e.startsWith("//") || e.startsWith("@")

    private fun fill(node: Any, body: String, base: String): String {
        val once = template.replace(body) { m ->
            val e = m.groupValues[1].trim()
            when {
                e == "baseUrl" -> base
                isRule(e) -> text(node, e, base)
                else -> throw RemoteException("这个书源要运行脚本，灵阅不执行")
            }
        }
        return oldTemplate.replace(once) { m -> text(node, m.groupValues[1], base) }
    }

    /** 末尾的 `##正则##替换`；再多一段 `##` 时只取第一处匹配，替换后作为结果。 */
    private class Replace(private val pattern: String, private val with: String, private val firstOnly: Boolean) {
        fun apply(text: String): String {
            if (pattern.isEmpty()) return text
            val regex = runCatching { Regex(pattern) }.getOrNull() ?: return text.replace(pattern, with)
            return runCatching {
                if (firstOnly) regex.find(text)?.let { it.value.replaceFirst(regex, with) }.orEmpty() else text.replace(regex, with)
            }.getOrElse { text.replace(regex, Regex.escapeReplacement(with)) }
        }
    }

    private fun cut(rule: String): Pair<String, Replace?> {
        val parts = rule.split("##")
        if (parts.size == 1) return rule to null
        return parts[0].trim() to Replace(parts[1], parts.getOrElse(2) { "" }, parts.size > 3)
    }

    /** 单独写的一条替换规则（正文的 replaceRegex），照 `##正则##替换` 的写法。 */
    fun replace(text: String, rule: String): String = if (rule.isBlank()) text else cut(if (rule.startsWith("##")) rule else "##$rule").second!!.apply(text)

    /** 按不在引号、括号里的 [sep] 切开。 */
    private fun split(rule: String, sep: String): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var quote: Char? = null
        var start = 0
        var i = 0
        while (i < rule.length) {
            val ch = rule[i]
            when {
                quote != null -> if (ch == quote) quote = null
                depth > 0 && (ch == '"' || ch == '\'') -> quote = ch
                ch == '[' || ch == '(' -> depth++
                ch == ']' || ch == ')' -> depth = maxOf(0, depth - 1)
                depth == 0 && rule.startsWith(sep, i) -> {
                    out += rule.substring(start, i)
                    i += sep.length
                    start = i
                    continue
                }
            }
            i++
        }
        out += rule.substring(start)
        return out
    }

    /** `||` 取第一组有结果的，`&&` 全接起来，`%%` 各组轮流取。 */
    private fun <T> combine(rule: String, one: (String) -> List<T>): List<T> {
        split(rule, "||").takeIf { it.size > 1 }?.let { parts -> return parts.asSequence().map { combine(it, one) }.firstOrNull { it.isNotEmpty() }.orEmpty() }
        split(rule, "&&").takeIf { it.size > 1 }?.let { parts -> return parts.flatMap { combine(it, one) } }
        split(rule, "%%").takeIf { it.size > 1 }?.let { parts ->
            val groups = parts.map { one(it.trim()) }
            return (0 until (groups.maxOfOrNull { it.size } ?: 0)).flatMap { i -> groups.mapNotNull { it.getOrNull(i) } }
        }
        return one(rule.trim())
    }

    // ---------- 取值 ----------

    private fun after(rule: String, prefix: String): String? = if (rule.startsWith(prefix, true)) rule.substring(prefix.length).trim() else null

    private fun nodes(node: Any, rule: String): List<Any> {
        after(rule, "@json:")?.let { return JsonPath.find(node, it) }
        if (node !is Element) return JsonPath.find(node, rule)
        if (rule.startsWith("$.")) return emptyList()
        after(rule, "@css:")?.let { return node.select(it) }
        xpath(rule)?.let { return node.selectXpath(it) }
        return split(rule.removePrefix("@@"), "@").filter { it.isNotBlank() }.fold(listOf(node)) { found, step -> found.flatMap { select(it, step.trim()) }.distinct() }
    }

    private fun xpath(rule: String): String? = after(rule, "@xpath:") ?: rule.takeIf { it.startsWith("/") || it.startsWith("./") }

    private fun strings(node: Any, rule: String): List<String> {
        after(rule, "@json:")?.let { r -> return JsonPath.find(node, r).map(::value) }
        if (node !is Element) return JsonPath.find(node, rule).map(::value)
        if (rule.startsWith("$.")) return emptyList()
        after(rule, "@css:")?.let { r ->
            val at = r.lastIndexOf('@')
            return if (at < 0) node.select(r).map { it.text() } else node.select(r.substring(0, at)).map { take(it, r.substring(at + 1)) }
        }
        xpath(rule)?.let { x ->
            val last = x.substringAfterLast('/')
            val owner = x.dropLast(last.length).trimEnd('/').ifEmpty { "." }
            return when {
                last == "text()" -> node.selectXpath(x, TextNode::class.java).map { it.text().trim() }
                last.startsWith("@") -> node.selectXpath(owner).map { it.attr(last.drop(1)) }
                else -> node.selectXpath(x).map { it.text() }
            }
        }
        val steps = split(rule.removePrefix("@@"), "@").map { it.trim() }.filter { it.isNotEmpty() }
        val owners = steps.dropLast(1).fold(listOf(node)) { found, step -> found.flatMap { select(it, step) }.distinct() }
        return owners.map { take(it, steps.last()) }
    }

    private fun value(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is JSONArray -> (0 until v.length()).joinToString("\n") { value(v.opt(it)) }
        else -> v.toString()
    }

    /** 从元素上取什么：文字、自己的文字、HTML，或某个属性。 */
    private fun take(e: Element, what: String): String = when (what) {
        "text" -> e.text()
        "ownText" -> e.ownText()
        "textNodes" -> e.textNodes().map { it.text().trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        "html" -> e.clone().apply { select("script, style").remove() }.outerHtml()
        "all" -> e.outerHtml()
        else -> e.attr(what)
    }

    private val brackets = Regex("""^(.*?)\[\s*(!?)\s*(-?\d*(?:\s*[:,]\s*-?\d*)*)\s*]$""")
    private val dotted = Regex("""^(.*?)([.!])(-?\d+(?::-?\d+)*)$""")

    /** 默认规则的一步：选哪些，再按序号挑（`.0`、`.-1`、`!0`、`[1:3]`、`[!0,1]`）。 */
    private fun select(e: Element, step: String): List<Element> {
        val b = brackets.matchEntire(step)?.takeIf { m -> m.groupValues[3].any { it.isDigit() } }
        val d = if (b == null) dotted.matchEntire(step) else null
        val what = b?.groupValues?.get(1) ?: d?.groupValues?.get(1) ?: step
        val all: List<Element> = when {
            what.isEmpty() || what == "children" -> e.children()
            what.startsWith("class.") -> e.select(what.substring(6).trim().split(Regex("[\\s.]+")).joinToString("") { ".$it" })
            what.startsWith("tag.") -> e.getElementsByTag(what.substring(4))
            what.startsWith("id.") -> e.select("[id=\"" + what.substring(3).replace("\"", "") + "\"]")
            what.startsWith("text.") -> e.getElementsContainingOwnText(what.substring(5))
            else -> e.select(what)
        }
        if (b == null && d == null) return all
        val at = LinkedHashSet<Int>()
        fun real(i: Int) = if (i < 0) all.size + i else i
        if (d != null) d.groupValues[3].split(':').mapTo(at) { real(it.toInt()) }
        else b!!.groupValues[3].split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
            val ends = part.split(':').map { it.trim() }
            if (ends.size == 1) at += real(ends[0].toInt())
            else {
                val from = real(ends[0].toIntOrNull() ?: 0).coerceIn(0, maxOf(0, all.size - 1))
                val to = real(ends[1].toIntOrNull() ?: -1).coerceIn(0, maxOf(0, all.size - 1))
                val step3 = (ends.getOrNull(2)?.toIntOrNull() ?: 1).let { kotlin.math.abs(it).coerceAtLeast(1) }
                at += if (from <= to) (from..to step step3) else (from downTo to step step3)
            }
        }
        val not = (b?.groupValues?.get(2) ?: d!!.groupValues[2]) == "!"
        return if (not) all.filterIndexed { i, _ -> i !in at } else at.mapNotNull { all.getOrNull(it) }
    }
}

/** JSONPath 里书源常用的那些：`$.a.b`、`['a']`、`[0]`、`[-1]`、`[0:3]`、`[*]`、`..a`；不带 `$` 的直接当字段名。 */
internal object JsonPath {
    private val step = Regex("""\.\.([^.\[\]]+)|\.?([^.\[\]]+)|\[\s*(?:'([^']*)'|"([^"]*)"|(\*)|(-?\d*:-?\d*)|(-?\d+(?:\s*,\s*-?\d+)*))\s*]""")

    fun find(root: Any, path: String): List<Any> {
        val p = path.trim().removePrefix("$").trimEnd('.')
        if (p.isEmpty()) return spread(listOf(root))
        var now = listOf(root)
        var at = 0
        while (at < p.length) {
            val m = step.matchAt(p, at) ?: throw RemoteException("看不懂的 JSONPath：$path")
            at = m.range.last + 1
            val g = m.groupValues
            now = when {
                g[1].isNotEmpty() -> now.flatMap { deep(it, g[1]) }
                g[2] == "*" || g[5].isNotEmpty() -> now.flatMap(::children)
                g[6].isNotEmpty() -> now.flatMap { n ->
                    val all = (n as? JSONArray)?.let(::children).orEmpty()
                    val (a, b) = g[6].split(':').map { it.toIntOrNull() }
                    fun real(i: Int) = (if (i < 0) all.size + i else i).coerceIn(0, all.size)
                    val from = real(a ?: 0)
                    all.subList(from, maxOf(from, real(b ?: all.size)))
                }
                g[7].isNotEmpty() -> now.flatMap { n ->
                    val all = n as? JSONArray ?: return@flatMap emptyList()
                    g[7].split(',').mapNotNull { i -> i.trim().toInt().let { all.opt(if (it < 0) all.length() + it else it) }?.takeIf { it != JSONObject.NULL } }
                }
                else -> { val key = g[2].ifEmpty { g[3].ifEmpty { g[4] } }; now.mapNotNull { (it as? JSONObject)?.opt(key)?.takeIf { v -> v != JSONObject.NULL } } }
            }
        }
        return spread(now)
    }

    /** 结果正好是一个数组时，当成一组条目。 */
    private fun spread(found: List<Any>): List<Any> = (found.singleOrNull() as? JSONArray)?.let(::children) ?: found

    private fun children(n: Any): List<Any> = when (n) {
        is JSONArray -> (0 until n.length()).mapNotNull { n.opt(it)?.takeIf { v -> v != JSONObject.NULL } }
        is JSONObject -> n.keys().asSequence().mapNotNull { k -> n.opt(k)?.takeIf { it != JSONObject.NULL } }.toList()
        else -> emptyList()
    }

    private fun deep(n: Any, key: String): List<Any> =
        listOfNotNull((n as? JSONObject)?.opt(key)?.takeIf { it != JSONObject.NULL }) + children(n).flatMap { deep(it, key) }
}
