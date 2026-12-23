package com.xycs.lingyuereader.dict

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * 汉典（zdic.net）的词条页：读者查哪个词就取哪一页，挑出读音、义项、书证显示；不批量取，也不存（读者自己收进生词本的那几句除外）。
 *
 * 2026-12 看过它的条款和 robots.txt：自有内容按 CC0 放弃了著作权，第三方的除外；词条页（/hans/）没有禁止抓取，/api/ 等目录禁止，不碰。
 * 这里只挑小卡片上用的：单字取“基本解释”，词语取“词语解释”，再没有才看“成语”“国语辞典”。整页在 [ZdicReader]。
 */
internal object Zdic {
    /** 页面里没有释义是空；不是词条页（改版了、要验证）抛 [OnlineDictException]。 */
    fun parse(html: String): OnlineEntry? {
        val page = Jsoup.parse(html)
        page.select("button").remove()
        if (page.select("section.dict-section").isEmpty()) throw OnlineDictException("汉典回的内容看不懂，可能改版了")
        val senses = read(page, "#jbjs", ".jbjs-reading__py", ".jbjs-item", ::basic)
            ?: read(page, "#xxjs", ".xxjs-reading__py", ".xxjs-item", ::detailed)
            ?: idiom(page)
            ?: read(page, "#gyjs", ".gy-reading__py", ".gy-sense", ::guoyu)
            ?: return null
        val reading = page.selectFirst(".char-card .meta-pinyin")?.text()?.trim().orEmpty()
        return OnlineEntry(FollowSource.ZDIC, senses.firstOrNull { it.where.isNotEmpty() }?.where ?: reading, senses)
    }

    /** 从上往下读一栏：碰到读音换读音，碰到义项收义项。读音不止一个时，每个读音的头一条前面写上读音，编号重新开始。 */
    private fun read(page: Document, section: String, reading: String, item: String, sense: (Element) -> ZhSense): List<ZhSense>? {
        val groups = LinkedHashMap<String, MutableList<ZhSense>>()
        var now = ""
        page.select("$section $reading, $section $item").forEach { e ->
            if (e.`is`(reading)) now = e.text().trim() else sense(e).takeIf { it.text.isNotEmpty() }?.let { groups.getOrPut(now) { mutableListOf() } += it }
        }
        if (groups.isEmpty()) return null
        if (groups.size == 1) return groups.values.first()
        return groups.flatMap { (py, list) -> list.mapIndexed { i, s -> s.copy(where = if (i == 0) py else "", no = "${i + 1}") } }
    }

    private fun basic(e: Element): ZhSense {
        val examples = e.select(".jbjs-item__eg").joinToString("") { it.neat() }
        return ZhSense(e.select(".jbjs-item__def").joinToString("") { it.neat() }, quote = if (examples.isEmpty()) "" else "例如：$examples")
    }

    private fun detailed(e: Element): ZhSense {
        val pos = (e.select(".xxjs-item__def > .xxjs-pos-badge").ifEmpty { e.closest(".xxjs-pos-section")?.select("> .xxjs-pos-badge").orEmpty() }).joinToString("、") { it.text() }
        val def = e.selectFirst(".xxjs-item__def")?.clone()?.apply { select(".xxjs-pos-badge, .encs").remove() }?.neat().orEmpty()
        val examples = e.select(".xxjs-also__text").map { "例如：${it.neat()}" }
        return ZhSense(def, pos, quote = (examples + e.select(".xxjs-citation__item").map { it.neat() }).joinToString("\n"))
    }

    private fun guoyu(e: Element): ZhSense = ZhSense(
        e.selectFirst(".gy-sense__def")?.neat().orEmpty(),
        e.closest(".gy-pos")?.selectFirst(".gy-pos__badge")?.text().orEmpty(),
        quote = e.select(".gy-sense__cit-item").joinToString("\n") { it.neat() },
    )

    private fun idiom(page: Document): List<ZhSense>? {
        val lines = page.select("#cy .idiom-entry__line").associate { it.select(".idiom-entry__label").text() to (it.selectFirst(".idiom-entry__text")?.neat().orEmpty()) }
        val text = lines["解释"]?.ifEmpty { null } ?: return null
        return listOf(ZhSense(text, quote = lines["出处"].orEmpty()))
    }

}

private val comma = Regex("""(?<=[\p{IsHan}”》）])\s*([,;:?!])\s*(?=[\p{IsHan}“《（]|$)""")
private val gap = Regex("""(?<=\()\s+|(?<=[，。；：、？！“”「」『』《》（）【】—])\s+|(?<=\p{IsHan})\s+(?=\p{IsHan})|\s+(?=[，。；：、？！”」』》）】—])""")

/** 网页里汉字之间夹着半角标点和空格，换成中文排版。 */
internal fun Element.neat(): String = text().neat()

internal fun String.neat(): String = replace("\u200B", "").trim()
    .replace(comma) { m -> "，；：？！"[",;:?!".indexOf(m.groupValues[1])].toString() }
    .replace(gap, "")
