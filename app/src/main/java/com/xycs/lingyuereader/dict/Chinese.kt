package com.xycs.lingyuereader.dict

import com.xycs.lingyuereader.data.DictGloss

/** 一个义项：词性、通行范围（方言、行业），释义，书证或例子。[no] 是词典自己的编号（没有编号的是空串）；为 null 时按先后编。 */
data class ZhSense(val text: String, val pos: String = "", val where: String = "", val quote: String = "", val no: String? = null)

/** 中文词典里的一条。同一个词有几个读音时，教育部的一个读音一条。 */
data class ZhEntry(
    val head: String,
    val traditional: String,
    val reading: String,
    val senses: List<ZhSense>,
    val similar: String = "",
    val opposite: String = "",
    /** 另一个读音：“又音 pá”。 */
    val also: String = "",
) {
    /** 只说“「過」的異體字。”“(一)之又音。”：指路用的，排在正条后面，不上小卡片。 */
    val pointer: Boolean get() = senses.all { POINTER.matches(it.text) }

    private companion object {
        val POINTER = Regex("""「[^」]{1,6}」的異體字。?|\([一二三四五]\)之[^，。]{1,4}。?""")
    }
}

/** 数据包里的列 → 词条。 */
object ZhEntries {
    fun parse(pack: String, columns: List<String>): ZhEntry = if (pack == DictPacks.MOE.id) moe(columns) else wiktionary(columns)

    /** 列：别的写法、词头、繁体、拼音，之后每列一个义项（词性、范围、释义，用 U+001F 隔开）。 */
    private fun wiktionary(c: List<String>) = ZhEntry(
        head = c.getOrElse(1) { "" }, traditional = c.getOrElse(2) { "" }, reading = c.getOrElse(3) { "" },
        senses = c.drop(4).mapNotNull { s -> s.split('\u001f').takeIf { it.size == 3 }?.let { ZhSense(it[2], it[0], it[1]) } },
    )

    /** 列：别的写法、字詞名、辭條別名、字詞號、部首字、總筆畫數、部首外筆畫數、多音排序、注音、變體類型、變體注音、漢語拼音、變體拼音、相似詞、相反詞、釋義…… */
    private fun moe(c: List<String>) = ZhEntry(
        head = readable(c.getOrElse(1) { "" }), traditional = "", reading = readable(c.getOrElse(11) { "" }).replace('　', ' ').trim(),
        senses = moeSenses(readable(c.getOrElse(15) { "" })),
        similar = readable(c.getOrElse(13) { "" }), opposite = readable(c.getOrElse(14) { "" }),
        also = listOf(c.getOrElse(9) { "" }.trim(), readable(c.getOrElse(12) { "" }).trim()).filter { it.isNotEmpty() }.takeIf { it.size == 2 }?.joinToString(" ").orEmpty(),
    )

    /** 教育部的先后：多音字按“多音排序”。 */
    fun order(pack: String, columns: List<String>): Int = if (pack == DictPacks.MOE.id) columns.getOrNull(7)?.toIntOrNull() ?: 0 else 0

    private val picture = Regex("""&[0-9a-zA-Z._]+\.(?:gif|png);""")

    /** 造不出的字在原表里写成图片名，显示成“□”。 */
    private fun readable(s: String): String = if ('&' in s) picture.replace(s, "□") else s

    private val partOfSpeech = Regex("""^\[(.{1,6})]\s*""")
    // “3.5，3，……”是小数，不是编号。
    private val number = Regex("""^(\d{1,3})\.(?!\d)\s*""")

    /** 很短的头一句，多半只说属于哪一类：“植物名。”“佛教用語。”“一種食品。”，真正的解释在第二句。 */
    private val kind = Regex("""[^，；：「]{1,8}。""")

    /** 第二句不是解释：指路、通假、别的写法。 */
    private val aside = Regex("""^(?:參見|通|同|也作|亦作|譯自|或作)""")

    /** 引文、举例从这里开始。 */
    private val cited = Regex("""^(?:如|例如)：|[》〉][^「」]{0,12}：「""")

    /** 释义一行一个义项：“[名]”单独一行管下面几行；“1.释义。书证……”。字句不动，只把书证另起一行。 */
    internal fun moeSenses(definition: String): List<ZhSense> {
        var pos = ""
        val out = mutableListOf<ZhSense>()
        for (raw in definition.split('\n')) {
            var line = raw.trim()
            partOfSpeech.find(line)?.let {
                pos = it.groupValues[1]
                line = line.substring(it.range.last + 1)
            }
            val no = number.find(line)
            if (no != null) line = line.substring(no.value.length)
            if (line.isEmpty()) continue
            val s = sentences(line)
            // “語本《……》：「……」比喻……”：出处在前面，整句照排，不拆。
            val text = if (s.size < 2 || isSource(s.first())) line else {
                // “植物名。蔬菜類，……”：连第二句一起算释义；引文、举例不算。
                s.first() + s[1].takeIf { kind.matches(s.first()) && !cited.containsMatchIn(it) && !aside.containsMatchIn(it) }.orEmpty()
            }
            out += ZhSense(text, pos, quote = line.substring(text.length).trim(), no = no?.groupValues?.get(1).orEmpty())
        }
        // 只有一条的不用编号对应。
        return if (out.size == 1) listOf(out[0].copy(no = null)) else out
    }

    private val source = listOf("語本", "語出", "典出")

    private fun isSource(sentence: String) = source.any(sentence::startsWith)

    /** 小卡片上只放得下一句：出处在前的，取出处后面真正解释的那句。 */
    internal fun core(s: ZhSense): String =
        if (!isSource(s.text)) s.text else sentences(s.text).firstOrNull { !isSource(it) } ?: s.text

    /** 按句号切，引号、书名号里的句号不算；引文以句号收尾的，后引号也是一句的末尾。 */
    private fun sentences(line: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var start = 0
        line.forEachIndexed { i, ch ->
            when (ch) {
                '「', '『', '《', '〈', '（' -> depth++
                '」', '』', '》', '〉', '）' -> depth--
            }
            val end = depth <= 0 && (ch == '。' || (ch == '」' && i > 0 && line[i - 1] in "。！？"))
            if (end) {
                // “……。」”后面紧跟着标点的，还没完。
                if (line.getOrNull(i + 1)?.let { it in "、，；。" } != true) {
                    out += line.substring(start, i + 1)
                    start = i + 1
                }
            }
        }
        if (start < line.length) out += line.substring(start)
        return out
    }
}

/** 一本中文词典（下载的或导入的）里查到的。 */
sealed interface Found {
    data class Pack(val pack: DictPack, val entries: List<ZhEntry>) : Found
    data class Imported(val dict: DictInfo, val entries: List<MdictEntry>) : Found
}

/** 小卡片上显示的那一份：哪本词典、怎么读、头几条释义。 */
data class Brief(
    val source: String,
    val note: String,
    val reading: String,
    val senses: List<ZhSense>,
    /** 只知道那本词典里有，摘不出一两句话（全是图片、表格）。 */
    val onlyThere: Boolean = false,
    /** 没有中文的，只有英文释义。 */
    val english: Boolean = false,
)

/**
 * 大字旁边写的、收进生词本的读音：中文词典的在先；没有中文的用在线问来的 [online]——英文释义那本把姓氏、地名排在最前，
 * “单”会成了 Shàn；再没有就按字拼。
 */
fun LookupResult.reading(online: OnlineEntry? = null): String {
    val brief = brief()
    return listOf(brief?.takeIf { !it.english }?.reading, online?.reading, brief?.reading, pinyin).firstOrNull { !it.isNullOrEmpty() }.orEmpty()
}

/**
 * 从查到的里面挑小卡片显示的：按读者排的先后，最上面那本有的；中文词典都没有时用英文释义。
 * 单字最后还有字典里的英文解释。都没有返回空。
 */
fun LookupResult.brief(max: Int = 3): Brief? {
    if (missing) return null
    val fallback = pinyin ?: single?.readings?.joinToString("  ").orEmpty()
    var only: Brief? = null
    for (f in found) when (f) {
        is Found.Pack -> {
            val all = f.entries.filter { it.senses.isNotEmpty() }
            val e = all.firstOrNull() ?: continue
            val several = all.filter { !it.pointer }
            // 一个简体词对着几个繁体词头（后、後），或有几个读音：每条说头一个义项，前面标是哪个字、怎么读。
            val senses = if (several.size < 2) e.senses.take(max) else {
                val heads = several.map { it.head }.distinct().size > 1
                val readings = several.map { it.reading }.distinct().size > 1
                several.take(max).map { x ->
                    val which = listOfNotNull(x.head.takeIf { heads }, x.reading.takeIf { readings && it.isNotEmpty() }).joinToString(" ")
                    x.senses.first().copy(no = null, where = which)
                }
            }
            return Brief(f.pack.title, f.pack.script, e.reading.ifEmpty { fallback }, senses.map { it.copy(text = ZhEntries.core(it)) })
        }
        is Found.Imported -> {
            val s = f.entries.firstOrNull()?.let { DictGloss.summarize(it.html, max = 160) } ?: continue
            if (s.gloss.isNotBlank()) return Brief(f.dict.title, "", s.reading.ifEmpty { fallback }, listOf(ZhSense(s.gloss)))
            // 挑不出一两句话的（只有图片、表格）：别的词典、英文释义都没有时才说它有。
            if (only == null) only = Brief(f.dict.title, "", s.reading.ifEmpty { fallback }, listOf(ZhSense("查到了，点“完整释义”看。")), onlyThere = true)
        }
    }
    words.firstOrNull()?.let { w -> return Brief("CC-CEDICT", "英文释义", w.pinyin, w.definitions.take(max).map { ZhSense(it) }, english = true) }
    return single?.takeIf { it.definition.isNotBlank() }?.let { Brief("Unihan 字典", "英文释义", fallback, listOf(ZhSense(it.definition)), english = true) } ?: only
}
