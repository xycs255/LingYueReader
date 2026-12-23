package com.xycs.lingyuereader.dict

import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode
import java.net.URLDecoder
import java.net.URLEncoder

/** 汉典的一个词条页，或它下面的一张子页（韵书、方言、全部组词），理成能用灵阅自己的样子显示的几块。 */
data class ZdicPage(
    val word: String,
    val reading: String = "",
    val zhuyin: String = "",
    /** 部首、笔画、五笔这些：名字和值。 */
    val facts: List<Pair<String, String>> = emptyList(),
    /** 别的写法：单字是“异体”，词语是“繁体”。 */
    val variants: List<String> = emptyList(),
    val sections: List<ZdicSection> = emptyList(),
    /** 小卡片上用的那几条释义；这一页没有释义是空。 */
    val entry: OnlineEntry? = null,
)

/** 一栏：基本解释、康熙字典……[id] 是网页里的锚点。 */
data class ZdicSection(val id: String, val title: String, val blocks: List<ZdicBlock>)

/** 指到子页的链接，[part] 是地址最后一段；[word] 是哪个词的，和这一页的词一样时是空。 */
data class ZdicLink(val label: String, val part: String, val word: String = "")

/** 一条例子或书证。[cited] 为真是书证（可以收起来）。 */
data class ZdicQuote(val text: String, val source: String = "", val cited: Boolean = false)

sealed interface ZdicBlock {
    data class Title(val text: String) : ZdicBlock
    /** 几个读音的字，从这里起说的是哪个读音。 */
    data class Reading(val pinyin: String, val zhuyin: String) : ZdicBlock
    data class Part(val text: String) : ZdicBlock
    data class Sense(val no: String, val text: String, val part: String = "", val english: String = "", val quotes: List<ZdicQuote> = emptyList()) : ZdicBlock
    data class Row(val label: String, val text: String) : ZdicBlock
    /** 一段话；为真的几截是注（段玉裁注《说文》）。 */
    data class Para(val runs: List<Pair<String, Boolean>>) : ZdicBlock
    /** 一组能点着查的词。 */
    data class Words(val label: String, val words: List<String>) : ZdicBlock
    /** 带读音和一句解释的词（同音词、拆字解词）。 */
    data class Card(val word: String, val pinyin: String, val gloss: String) : ZdicBlock
    /** 表格里的一行：头一格当标题，其余写成“列名 值”。 */
    data class Record(val title: String, val cells: List<Pair<String, String>>) : ZdicBlock
    data class Links(val links: List<ZdicLink>) : ZdicBlock
    /** 字形图：汉典的图片不给别处取，只能到它的网页上看。 */
    data class Glyphs(val links: List<ZdicLink>) : ZdicBlock
}

/**
 * 读整张词条页。认得的栏目按各自的结构读，不认得的（以后新加的）原样当段落，不丢字。
 * 按钮、“反馈”、广告位和要登录才给看的“百科”不要。
 */
internal object ZdicReader {
    private const val DROP = "script, style, button, ins, label, input, svg, .dict-section__footer, .feedback-link, .gate-placeholder, .xxjs-block-label, .jbjs-item__eg-label, .zuci-topbar, .zuci-sortnote, .zuci-toc"

    fun page(word: String, html: String): ZdicPage {
        val doc = Jsoup.parse(html)
        val entry = Zdic.parse(html)
        val card = doc.selectFirst(".char-card")
        val reading = card?.select(".meta-pinyin").orEmpty().joinToString("  ") { it.plain() }
        val sections = doc.select("section.dict-section").mapNotNull { s ->
            val title = s.selectFirst("h2")?.clone()?.apply { select(".dict-section__char, button, label, input").remove() }?.text().orEmpty()
                .replace(Regex("「.*?」的"), "").replace(Regex("^↳ *(\\S+) +(.+)$"), "$2 $1").replace("國語辭典", "国语辞典").trim()
            val tabs = s.select(".zc-subtab").map { it.text().trim() }
            var blocks = blocks(s, tabs, word)
            // 整栏只有一个读音、词头上已经写着的，不再写一遍。
            if (blocks.count { it is ZdicBlock.Reading } == 1) blocks = blocks.filterNot { it is ZdicBlock.Reading && it.pinyin == reading }
            // 要登录才给看的“百科”只剩个标题。
            if (blocks.all { it is ZdicBlock.Title }) null else ZdicSection(s.id(), title, blocks)
        }
        return ZdicPage(
            word = word,
            reading = reading,
            zhuyin = card?.select(".meta-zhuyin").orEmpty().joinToString("  ") { it.plain() },
            facts = card?.let(::facts).orEmpty(),
            variants = card?.select(".variant-link, .word-headword-variant a").orEmpty().mapNotNull { a -> a.wordOf() }.filter { it != word }.distinct(),
            sections = sections,
            entry = entry,
        )
    }

    /** 子页：韵书、上古音、各地方言是表格，“全部组词”是几组词。 */
    fun part(word: String, html: String): ZdicPage {
        val main = Jsoup.parse(html).selectFirst("main, .content") ?: throw OnlineDictException("汉典回的内容看不懂，可能改版了")
        val title = main.selectFirst("h1")?.let { h -> h.selectFirst("span")?.text() ?: h.text() }.orEmpty().trim()
        main.select("h1, p.subtitle").remove()
        restOfWords(main)
        val groups = main.select("section.zuci-section")
        val sections = if (groups.isEmpty()) {
            listOf(ZdicSection("", title, blocks(main, word = word)))
        } else {
            groups.filter { it.id() != "jieshi" }.map { g -> ZdicSection(g.id(), g.selectFirst("h2")?.text().orEmpty().trim(), blocks(g, g.select(".zuci-subtab").map { it.text().trim() }, word)) }
        }.filter { it.blocks.isNotEmpty() }
        if (sections.isEmpty()) throw OnlineDictException("汉典回的内容看不懂，可能改版了")
        return ZdicPage(word, sections = sections)
    }

    /** “全部组词”每组先画六十个，其余的写在同一页的 JSON 里，等人点“展示更多”；这里一次补齐。 */
    private fun restOfWords(main: Element) {
        main.select("script[id^=zc-json-]").forEach { s ->
            val name = s.id().removePrefix("zc-json-")
            val grid = main.getElementById("zc-grid-$name") ?: return@forEach
            val rest = runCatching { JSONArray(s.data()).let { all -> List(all.length()) { all.getJSONArray(it).getString(0) } } }.getOrDefault(emptyList())
            rest.forEach { grid.appendElement("a").attr("href", "/hans/" + URLEncoder.encode(it, "UTF-8")).text(it) }
        }
        main.select("p.zc-note").forEach { note ->
            val shown = main.getElementById(note.id().replace("note", "grid"))?.select("a[href]")?.mapNotNull { it.wordOf() }?.distinct()?.size ?: return@forEach
            val total = Regex("""共 (\d+) 个""").find(note.text())?.groupValues?.get(1)?.toIntOrNull() ?: return@forEach
            note.text(note.text().substringBefore('，') + if (shown < total) "，汉典列出前 $shown 个" else "")
        }
    }

    /** 词头上“部首 彳 部外 10”这样排着的：一个标签管到下一个标签为止。 */
    private fun facts(root: Element): List<Pair<String, String>> = root.select(".meta-badge").mapNotNull { badge ->
        val label = badge.text().trim()
        if (label in setOf("拼音", "注音", "异体", "異體", "")) return@mapNotNull null
        val value = generateSequence(badge.nextElementSibling()) { it.nextElementSibling() }.takeWhile { !it.hasClass("meta-badge") }
            .flatMap { v -> v.select("a").ifEmpty { listOf(v) } }.joinToString("、") { it.plain() }
        if (value.isEmpty()) null else label to if (label == "笔顺") strokes(value) else value
    }

    /** 笔顺写成数字：一横、二竖、三撇、四点（捺）、五折。 */
    private fun strokes(digits: String): String = if (digits.any { it !in '1'..'5' }) digits else digits.map { "横竖撇点折"[it - '1'] }.joinToString("")

    private fun blocks(root: Element, tabs: List<String> = emptyList(), word: String): List<ZdicBlock> {
        val body = root.clone().apply {
            select(DROP).remove()
            select("h2").filter { it.parent()?.let { p -> p === this || p.tagName() == "header" } == true }.forEach { it.remove() }
        }
        return Walk(tabs, word).apply { inside(body) }.out
    }

    private class Walk(private val tabs: List<String>, private val word: String) {
        val out = mutableListOf<ZdicBlock>()
        private var panel = 0

        /** 没有自己的结构的：文字攒成段落，里面的块一个个读。 */
        fun inside(e: Element) {
            val loose = StringBuilder()
            fun flush() {
                val text = loose.toString().neat()
                if (text.isNotEmpty()) out += ZdicBlock.Para(listOf(text to false))
                loose.clear()
            }
            for (n in e.childNodes()) when {
                n is TextNode -> loose.append(n.text())
                n is Element && n.tagName() in INLINE && n.classNames().none { it in KNOWN } && n.select(KNOWN_CSS).isEmpty() -> loose.append(n.text())
                n is Element -> {
                    flush()
                    block(n)
                }
            }
            flush()
        }

        private fun block(e: Element) {
            fun has(vararg names: String) = names.any(e::hasClass)
            when {
                e.tagName() == "img" || e.tagName() == "br" -> {}
                e.tagName() in setOf("h2", "h3", "h4", "caption", "summary") || has("xxjs-pos-sep") -> title(e.text())
                has("jbjs-reading__head", "gy-reading__head", "xxjs-reading__head", "xxjs-reading__info", "xxjs-reading-head", "xxjs-pos__subhead") -> {
                    val pinyin = e.select("[class$=__py]").joinToString(" ") { it.plain() }
                    val zhuyin = e.select("[class$=__zy]").joinToString(" ") { it.plain() }
                    // 和刚写的读音一样就不再写：“词性变化”下面老是重复。
                    if (pinyin.isNotEmpty() && pinyin != out.filterIsInstance<ZdicBlock.Reading>().lastOrNull()?.pinyin) out += ZdicBlock.Reading(pinyin, zhuyin)
                }
                has("xxjs-pos-badge", "gy-pos__badge") -> if (e.plain().isNotEmpty()) out += ZdicBlock.Part(e.plain())
                has("jbjs-item") -> sense(e, "${e.elementSiblingIndex() + 1}", e.take(".jbjs-item__def"), quotes = e.takeAll(".jbjs-item__eg").map { ZdicQuote(it) })
                has("xxjs-item") -> detailed(e)
                has("gy-sense") -> {
                    val cited = e.select(".gy-sense__cit-item").map { q ->
                        // 引文以外的是出处：“唐·王维〈终南别业〉诗：”。
                        val text = q.take(".jbjs-quote")
                        val source = q.neat().trimEnd('：', ':')
                        if (text.isEmpty()) ZdicQuote(source, cited = true) else ZdicQuote(text, source, cited = true)
                    }
                    e.select(".gy-sense__cit").remove()
                    val eg = e.takeAll(".gy-sense__eg").map { ZdicQuote(it) }
                    val no = e.take(".gy-sense__num").trimEnd('.', '．', '、')
                    sense(e, no, e.take(".gy-sense__def"), quotes = eg + cited)
                }
                has("idiom-entry__line", "word-trans__row", "phon-defs__row") -> {
                    val first = e.firstElementChild() ?: return inside(e)
                    val label = first.plain()
                    first.remove()
                    // 音系那几行靠空格分开“微母 微韻 平聲”，留着。
                    val text = if (has("phon-defs__row")) e.text().trim() else e.neat()
                    if (text.isNotEmpty()) out += ZdicBlock.Row(label, text)
                }
                has("zuci-panel") -> {
                    title(tabs.getOrNull(panel++).orEmpty())
                    inside(e)
                }
                has("synonym-row", "xxjs-cizu", "xgzc-links", "zc-grid", "zc-panel") -> {
                    val label = e.select(".synonym-label, .xxjs-cizu__label").text().trim().ifEmpty { if (has("zc-panel")) tabs.getOrNull(panel++).orEmpty() else "" }
                    val links = e.select("a[href]")
                    val words = links.filter { it.partOf() == null }.mapNotNull { it.wordOf() }.distinct()
                    if (words.isNotEmpty()) out += ZdicBlock.Words(label, words)
                    more(links)
                }
                has("zc-subtabs") -> {}
                has("tync-card", "czjc-item") -> {
                    val word = e.selectFirst("a[href]")?.wordOf()
                    if (word == null) inside(e) else out += ZdicBlock.Card(word, e.select(".tync-pinyin, .czjc-pinyin").joinToString(" ") { it.plain() }, e.select(".tync-gloss, .czjc-gloss").joinToString(" ") { it.neat() })
                }
                e.tagName() == "table" -> table(e)
                has("glyph-instances") -> glyphs(e)
                // “字源演变”“字形对比”只有图；各书体的实例在下面。
                has("glyph-evolution", "glyph-compare") -> if (out.lastOrNull() is ZdicBlock.Title) out.removeAt(out.lastIndex)
                has("glyph-grid") -> {}
                has("char-card__info-extra") -> facts(e).forEach { (k, v) -> out += ZdicBlock.Row(k, v) }
                has("fylink", "zc-morelink") -> more(e.select("a[href]"))
                e.selectFirst(".swdz") != null && e.tagName() == "p" -> {
                    val runs = mutableListOf<Pair<String, Boolean>>()
                    e.children().forEach { s ->
                        val text = s.neat()
                        if (text.isEmpty()) return@forEach
                        val note = s.hasClass("swdz")
                        val last = runs.lastOrNull()
                        if (last != null && last.second == note) runs[runs.lastIndex] = last.first + text to note else runs += text to note
                    }
                    if (e.ownText().isNotBlank()) out += ZdicBlock.Para(listOf(e.neat() to false)) else out += ZdicBlock.Para(runs)
                }
                else -> inside(e)
            }
        }

        private fun title(text: String) {
            if (text.isNotBlank()) out += ZdicBlock.Title(text.neat())
        }

        private fun more(links: List<Element>) {
            val parts = links.mapNotNull { a -> a.partOf()?.let { ZdicLink(a.plain().trimEnd('→', ' '), it, a.wordOf()?.takeIf { w -> w != word }.orEmpty()) } }.distinct()
            if (parts.isNotEmpty()) out += ZdicBlock.Links(parts)
        }

        private fun detailed(e: Element) {
            // 一组只有一条的，网页上不编号。
            val no = if (e.hasClass("xxjs-item--nonum")) "" else "${e.elementSiblingIndex() + 1}"
            val part = e.select(".xxjs-item__def > .xxjs-pos-badge").joinToString("、") { it.plain() }
            e.select(".xxjs-item__def > .xxjs-pos-badge").remove()
            val english = (e.select(".xxjs-item__def .encs") + e.select(".xxjs-english__text")).joinToString("; ") { it.text().trim().removeSurrounding("[", "]") }
            e.select(".xxjs-item__def .encs, .xxjs-english").remove()
            val def = e.take(".xxjs-item__def")
            // 例子和书证按原来的先后。
            val quotes = e.select(".xxjs-also, .xxjs-citation__item").map { q ->
                if (q.hasClass("xxjs-also")) return@map ZdicQuote(q.neat())
                // 出处后面的注（“注：……”）不是引文，跟着出处。
                val note = q.take(".xxjs-citation__note")
                val source = q.select(".xxjs-citation__source").joinToString("") { it.neat() } + note
                q.select(".xxjs-citation__source, .xxjs-citation__dash").remove()
                ZdicQuote(q.neat(), source, cited = true)
            }
            e.select(".xxjs-also, .xxjs-citation").remove()
            sense(e, no, def, part, english, quotes)
        }

        /** 读完认得的几样，[rest] 里要是还剩下字，接在释义后面。 */
        private fun sense(rest: Element, no: String, text: String, part: String = "", english: String = "", quotes: List<ZdicQuote>) {
            val left = rest.neat()
            val all = if (left.isEmpty()) text else "$text$left"
            if (all.isNotEmpty() || quotes.isNotEmpty()) out += ZdicBlock.Sense(no, all, part, english, quotes.filter { it.text.isNotEmpty() })
        }

        private fun table(e: Element) {
            e.selectFirst("caption")?.let { title(it.text()) }
            val heads = e.select("thead th").map { it.text().trim() }
            e.select("tbody tr").forEach { tr ->
                val cells = tr.select("td, th").map { it.text().trim() }
                // 有的表头一行又写了一遍繁体的列名。
                if (cells.none { it.isNotEmpty() } || cells.last() == "備註") return@forEach
                val named = cells.mapIndexed { i, v -> heads.getOrElse(i) { "" } to v }.filter { it.second.isNotEmpty() }
                // 方言表头一列是“广府片”，好些行都一样：拿方言点当标题。
                val place = named.firstOrNull { it.first == "方言点" }
                out += if (place != null) ZdicBlock.Record(place.second, (named - place).map { (k, v) -> (if (k == "方言片") "" else k) to v }) else ZdicBlock.Record(named.first().second, named.drop(1))
            }
        }

        private fun glyphs(e: Element) {
            val list = e.select("details").mapNotNull { d ->
                val name = d.select(".phon-group__name").text().trim()
                val count = d.select(".phon-group__count").text().trim()
                val part = d.select("a[href]").firstNotNullOfOrNull { it.partOf() } ?: return@mapNotNull null
                ZdicLink(listOf(name, count).filter { it.isNotEmpty() }.joinToString(" "), part)
            }
            if (out.lastOrNull() is ZdicBlock.Title) out.removeAt(out.lastIndex)
            if (list.isNotEmpty()) out += ZdicBlock.Glyphs(list)
        }

        private fun Element.take(css: String): String = select(css).let { got ->
            val text = got.joinToString("") { it.neat() }
            got.remove()
            text
        }

        private fun Element.takeAll(css: String): List<String> = select(css).let { got ->
            val texts = got.map { it.neat() }.filter { it.isNotEmpty() }
            got.remove()
            texts
        }
    }

    private val INLINE = setOf("a", "b", "i", "em", "strong", "small", "span", "sub", "sup", "cite", "u", "font", "ruby", "rt", "rb")
    private val KNOWN = setOf("xxjs-pos-badge", "gy-pos__badge", "xxjs-reading__py")
    private const val KNOWN_CSS = "p, div, ul, ol, li, table, .xxjs-pos-badge, .gy-pos__badge"

    private val href = Regex("""^(?:https?://(?:www\.)?zdic\.net|//zdic\.net)?/han[st]/([^/?#]+)(?:/([a-z]+))?/?(?:[?#].*)?$""")
    private val HAN = Regex("""\p{IsHan}""")
    private fun Element.link() = href.find(attr("href"))

    /** 链接指着哪个词；不是词条的（分类、部首表）是空。 */
    private fun Element.wordOf(): String? = link()?.let { m ->
        runCatching { URLDecoder.decode(m.groupValues[1].replace("+", "%2B"), "UTF-8") }.getOrNull()?.takeIf { '/' !in it && HAN.containsMatchIn(it) }
    }

    private fun Element.partOf(): String? = link()?.groupValues?.get(2)?.ifEmpty { null }

    private fun Element.plain(): String = clone().apply { select("button").remove() }.text().replace("\u200B", "").trim()
}

/** 能拿去查汉典的：有汉字，不带斜杠、换行这些。 */
internal val ZDIC_WORD = Regex("""[\p{IsHan}，、·：；！？“”…—]*\p{IsHan}[\p{IsHan}，、·：；！？“”…—]*""")
