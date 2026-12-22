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
 * 末尾的 `##正则##替换`，`{{$.id}}` 这样的拼接，`@put` / `@get` 变量，以及接在前后的脚本（`<js>`、`@js:`，见 [WebScript]）。
 * 节点（[Any]）是网页的 [Element]，JSON 的 [JSONObject]、[JSONArray]，或还没解析的文字。
 */
internal class WebRules(private val script: WebScript? = null) {
    /** 一组条目：搜索结果、目录。规则前加 `-` 时倒过来。 */
    fun list(node: Any, rule: String, base: String = ""): List<Any> {
        val r = rule.trim()
        if (r.isEmpty()) return emptyList()
        var now: Any = node
        steps(r.trimStart('-', '+')).forEach { step ->
            now = if (step.script) run(step.text, now, node, base) else combine(vars(now, step.text, base)) { nodes(parsed(now, base), it) }
        }
        val found = when (val v = if (now is String || now is WebBody) parsed(now, base) else now) {
            is List<*> -> v.filterNotNull()
            is JSONArray -> JsonPath.find(v, "$")
            is String -> emptyList()
            else -> listOf(v)
        }
        return if (r.startsWith("-")) found.reversed() else found
    }

    /** 一段文字，多处匹配时一处一行。[base] 是当前页地址。 */
    fun text(node: Any, rule: String, base: String): String {
        val all = steps(rule.trim())
        if (all.size == 1 && !all[0].script) return one(node, all[0].text, base)
        return value(all.fold(node) { now, step -> if (step.script) run(step.text, now, node, base) else one(now, step.text, base) }).trim()
    }

    /** [now] 是上一段的结果，[node] 是整条规则取自的内容（脚本里 `java.getString` 从它取）。 */
    private fun run(code: String, now: Any, node: Any, base: String): Any =
        (script ?: throw RemoteException("这里不能运行脚本")).run(code, now, base, content = node)

    /** 脚本给出的文字接着用规则取时，先解析成网页或 JSON。 */
    private fun parsed(node: Any, base: String): Any = when (node) {
        is WebBody -> node.node
        is String -> parse(node, base)
        is List<*> -> if (node.isNotEmpty() && node.all { it is Element }) Element("div").apply { node.forEach { appendChild((it as Element).clone()) } } else JSONArray(node)
        else -> node
    }

    /** `@put:{"名":"规则"}` 存变量、去掉自己；`@get:{名}` 换成变量的值。 */
    private fun vars(node: Any, rule: String, base: String): String {
        if (!rule.contains("@put:", true) && !rule.contains("@get:", true)) return rule
        val left = putRule.replace(rule) { m ->
            runCatching { JSONObject(m.groupValues[1]) }.getOrNull()?.let { o -> o.keys().forEach { k -> script?.variables?.put(k, text(node, o.optString(k), base)) } }
            ""
        }
        return getRule.replace(left) { m -> script?.variables?.get(m.groupValues[1].trim()).orEmpty() }.trim()
    }

    /** 不带脚本的一段规则。 */
    private fun one(raw: Any, rule: String, base: String): String {
        val node = parsed(raw, base)
        // 整条只是一个变量：它的值就是结果，不再当规则。
        getRule.matchEntire(rule.trim())?.let { return script?.variables?.get(it.groupValues[1].trim()).orEmpty() }
        val (body, replace) = cut(vars(node, rule, base).trim())
        if (body.isEmpty() && replace == null) return ""
        val found = when {
            // 只有替换：拿上一步的文字（或条目自己的文字）来换。
            body.isEmpty() -> if (raw is String) raw else if (node is Element) node.text() else value(node)
            template.containsMatchIn(body) || oldTemplate.containsMatchIn(body) -> fill(node, body, base)
            else -> combine(body) { strings(node, it) }.filter { it.isNotBlank() }.joinToString("\n")
        }
        return (replace?.apply(found) ?: found).trim()
    }

    /** 一个地址：取第一处，换成绝对地址；取不到为空串。 */
    fun url(node: Any, rule: String, base: String): String = urls(node, rule, base).firstOrNull().orEmpty()

    fun urls(node: Any, rule: String, base: String): List<String> =
        text(node, rule, base).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { absolute(base, it) }.filter { it.isNotEmpty() }.distinct().toList()

    // ---------- 拆规则 ----------

    private fun fill(node: Any, body: String, base: String): String {
        val once = template.replace(body) { m ->
            val e = m.groupValues[1].trim()
            when {
                e == "baseUrl" -> base
                isRule(e) -> text(node, e, base)
                else -> value(run(e, node, node, base))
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
        // `{{}}` 里的脚本可能也有 ##，不在那里切。
        val inside = template.findAll(rule).map { it.range }.toList()
        val parts = ArrayList<String>()
        var from = 0
        Regex("##").findAll(rule).filter { m -> inside.none { m.range.first in it } }.forEach { parts += rule.substring(from, it.range.first); from = it.range.last + 1 }
        parts += rule.substring(from)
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
        is List<*> -> v.joinToString("\n") { value(it) }
        is Element -> v.outerHtml()
        is WebBody -> v.text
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

    /** 一条规则里的一段：[script] 为真时是脚本。 */
    private class Step(val text: String, val script: Boolean)

    companion object {
        private val template = Regex("""\{\{(.*?)\}\}""", RegexOption.DOT_MATCHES_ALL)
        /** 旧写法：只有一层花括号的 JSONPath。 */
        private val oldTemplate = Regex("""\{(\$\.[^{}]+)\}""")
        private val scripts = Regex("""<js>(.*?)</js>|@js:(.*)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
        private val putRule = Regex("""@put:(\{[^{}]*\})""", RegexOption.IGNORE_CASE)
        private val getRule = Regex("""@get:\{([^{}]*)\}""", RegexOption.IGNORE_CASE)

        private fun isRule(e: String) = e.startsWith("$.") || e.startsWith("$[") || e.startsWith("//") || e.startsWith("@")

        /** 按脚本切开：`规则<js>脚本</js>规则`、`规则@js:脚本到末尾`，前一段的结果交给后一段。 */
        private fun steps(rule: String): List<Step> {
            val out = ArrayList<Step>()
            var from = 0
            scripts.findAll(rule).forEach { m ->
                rule.substring(from, m.range.first).trim().takeIf { it.isNotEmpty() }?.let { out += Step(it, false) }
                out += Step(m.groupValues[1].ifEmpty { m.groupValues[2] }, true)
                from = m.range.last + 1
            }
            rule.substring(from).trim().takeIf { it.isNotEmpty() || out.isEmpty() }?.let { out += Step(it, false) }
            return out
        }

        /** 一页内容：像 JSON 就按 JSON，其余当网页。 */
        fun parse(body: String, url: String): Any {
            val head = body.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            if (head.startsWith("{") || head.startsWith("[")) {
                runCatching { JSONTokener(head).nextValue() }.getOrNull()?.takeIf { it is JSONObject || it is JSONArray }?.let { return it }
            }
            return Jsoup.parse(body, url)
        }

        /** 这条规则灵阅用不了的原因；能用时为空。 */
        fun unsupported(rule: String): String? = steps(rule).firstNotNullOfOrNull { s ->
            when {
                s.script -> WebScript.missing(s.text)
                s.text.trimStart('-', '+', ' ').startsWith(":") -> "用正则列表规则"
                s.text.contains("[?(") -> "用 JSONPath 筛选式"
                else -> template.findAll(s.text).map { it.groupValues[1].trim() }.filterNot(::isRule).firstNotNullOfOrNull(WebScript::missing)
            }
        }

        /** 相对地址换成绝对地址；不是 http(s) 的（javascript:、data:）给空串。 */
        fun absolute(base: String, href: String): String {
            val h = href.trim()
            // `地址,{"method":"POST"}`：只换前面的地址，后面的请求方式原样留着。
            WebUrls.optionAt(h)?.let { at -> return absolute(base, h.substring(0, at)).let { if (it.isEmpty()) "" else it + h.substring(at) } }
            if (h.startsWith("http://", true) || h.startsWith("https://", true)) return h
            if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(h)) return ""
            return runCatching { URI(base).resolve(h.replace(" ", "%20")).toString() }.getOrDefault("").takeIf { it.startsWith("http") }.orEmpty()
        }
    }
}

/** 一页的原文。脚本要原文，规则要解析好的，各取所需。 */
internal class WebBody(val text: String, url: String) {
    val node: Any by lazy { WebRules.parse(text, url) }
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
