package com.xycs.lingyuereader.data

/**
 * 审读意见里的“原句”能不能在正文里找到：去掉空白，全角字母数字与标点统一成半角，弯引号统一成直引号再比。
 * AI 腔审读、写作台的待收块和选中改、来源标记共用这一份。
 */
object QuoteMatch {
    private fun fold(ch: Char): Char? = if (ch.isWhitespace() || ch == '\u3000') null else when (ch) {
        in '\uFF01'..'\uFF5E' -> ch - 0xFEE0
        '。' -> '.'
        '、' -> ','
        '“', '”', '「', '」' -> '"'
        '‘', '’', '『', '』' -> '\''
        else -> ch
    }

    /** 折好的一段：[key] 是比对用的键，[at] 是键里每个字在原文的位置。 */
    class Folded(val key: String, val at: IntArray)

    /** 折好 [text]，连位置一起给；[skip] 里的字也跳过。 */
    fun fold(text: String, skip: String = ""): Folded {
        val out = StringBuilder(text.length)
        val at = IntArray(text.length)
        text.forEachIndexed { i, ch -> if (ch !in skip) fold(ch)?.let { at[out.length] = i; out.append(it) } }
        return Folded(out.toString(), at)
    }

    /** 比对用的键。 */
    fun key(text: String): String = buildString(text.length) { for (ch in text) fold(ch)?.let { append(it) } }

    fun found(text: String, quote: String): Boolean = key(quote).let { it.isNotEmpty() && it in key(text) }

    /** 原句在 [text] 里对应的那一段原文（按键比对，再映回原文的位置）；找不到为 null。界面上定位、选中用这一段。 */
    fun locate(text: String, quote: String): String? = range(text, quote)?.let { text.substring(it) }

    /** 同 [locate]，给的是那一段在 [text] 里的位置（第一处）：跨段（中间有换行）的也找得到。找不到为 null。 */
    fun range(text: String, quote: String): IntRange? {
        val q = key(quote)
        if (q.isEmpty()) return null
        val folded = fold(text)
        val start = folded.key.indexOf(q)
        if (start < 0) return null
        return folded.at[start]..folded.at[start + q.length - 1]
    }
}
