package com.xycs.lingyuereader.data

/**
 * 旧式 TXT 常在每行固定宽度处折断（BBS、早年电子书一行 35 或 40 个汉字）：一段话被拆成好几行，读起来每隔一两行就断一次。
 * 这里认出这种排法，把断行接回一段。宁可不合，也不误合：诗、对话、列表、每句一行的网文都不能动。
 *
 * 认的是整份文件（[detect]）：很多行齐齐停在同一个宽度、几乎没有更长的行、这些行的下一行多半顶格接着写、
 * 又不是多半都停在标点上（那是诗、对联）。只要有一条对不上就不当作定宽折行。
 * 接的时候再逐行看（[join]）：上一行确实写满了（下一行开头那个字放不下才折的）才接。
 */
internal object HardWraps {
    /** 段落之间怎么分：段首空格、空行，或两样都没有（只能靠标点猜，最保守）。 */
    enum class Paragraphs { INDENTED, BLANK_LINES, NONE }

    /** [width] 是折行的宽度，汉字、全角符号算 2，半角算 1。 */
    data class Layout(val width: Int, val paragraphs: Paragraphs)

    /** 比这还窄的不认：七言诗、短句换行都在这以下。 */
    private const val MIN_WIDTH = 40
    private const val MAX_WIDTH = 200

    /** 写满的行至少这么多，少了看不出是巧合还是折行。 */
    private const val MIN_FULL = 20

    /** 避头尾会让一行少写一两个字，或把标点挂出去一个。 */
    private const val SHORT_BY = 3
    private const val HANG_BY = 2

    private const val BLANK = 1 shl 8
    private const val INDENT = 1 shl 9
    private const val ENDS_SENTENCE = 1 shl 10
    private const val PUNCTUATED = 1 shl 11
    private const val ENDS_PAUSE = 1 shl 12

    /** 看一遍全文，认得出定宽折行时给出宽度和分段方式，否则为空。每行只记几个数，不留文字。 */
    fun detect(lines: Sequence<String>): Layout? {
        var facts = IntArray(4096)
        var count = 0
        for (line in lines) {
            if (count == facts.size) facts = facts.copyOf(count * 2)
            facts[count++] = factsOf(line)
        }
        val widths = IntArray(MAX_WIDTH + HANG_BY + 2)
        var filled = 0
        for (i in 0 until count) if (facts[i] and BLANK == 0) {
            widths[(facts[i] and 0xFF).coerceAtMost(widths.lastIndex)]++
            filled++
        }
        val width = (MIN_WIDTH..MAX_WIDTH).maxByOrNull { widths[it] } ?: return null
        val full = ((width - SHORT_BY)..(width + HANG_BY)).sumOf { widths[it] }
        val longer = (width + HANG_BY + 1..widths.lastIndex).sumOf { widths[it] }
        if (full < MIN_FULL || full * 4 < filled || longer * 50 > filled) return null

        var followed = 0
        var sentences = 0
        var pauses = 0
        var punctuated = 0
        var shortThenIndent = 0
        var shortThenBlank = 0
        var short = 0
        for (i in 0 until count) {
            val line = facts[i]
            if (line and BLANK != 0) continue
            val next = if (i + 1 < count) facts[i + 1] else BLANK
            if ((line and 0xFF) in width - SHORT_BY..width + HANG_BY) {
                if (next and (BLANK or INDENT) == 0) followed++
                if (line and ENDS_SENTENCE != 0) sentences++
                if (line and ENDS_PAUSE != 0) pauses++
                if (line and PUNCTUATED != 0) punctuated++
            } else {
                short++
                if (next and BLANK != 0) shortThenBlank++ else if (next and INDENT != 0) shortThenIndent++
            }
        }
        // 写满的行后面多半接着写；多半的行正好停在标点上（长句诗、对联）、或行里根本没有标点（表格、目录）的不是折行。
        if (followed * 10 < full * 7 || sentences * 10 > full * 3 || pauses * 20 > full * 9 || punctuated * 10 < full * 6) return null
        // 一段总有写不满的末行；从头到尾行行一样长的是有意排成那样的。
        if (short * 30 < full) return null
        val paragraphs = when {
            // 没写满的行是一段的末行：它后面是空格起头还是空行，就是这份文件分段的办法。
            shortThenIndent * 10 >= short * 8 -> Paragraphs.INDENTED
            (shortThenBlank + shortThenIndent) * 10 >= short * 8 -> if (shortThenIndent > shortThenBlank) Paragraphs.INDENTED else Paragraphs.BLANK_LINES
            else -> Paragraphs.NONE
        }
        return Layout(width, paragraphs)
    }

    /**
     * 按 [layout] 把断行接回去；没断的行原样交出。每行带着它是不是章名（章名从不接，也不接到章名上）。
     */
    fun join(lines: Sequence<Pair<String, Boolean>>, layout: Layout): Sequence<Pair<String, Boolean>> = sequence {
        var paragraph: StringBuilder? = null
        // 只看折断的那一行写没写满，不看接起来的整段。
        var last = ""
        for ((line, title) in lines) {
            val open = paragraph
            if (open != null && !title && broken(last, line, layout)) {
                val rest = line.trim()
                if (needsSpace(open[open.length - 1], rest[0])) open.append(' ')
                open.append(rest)
                last = line
                continue
            }
            if (open != null) yield(open.toString() to false)
            if (title || line.isBlank()) {
                paragraph = null
                yield(line to title)
            } else {
                paragraph = StringBuilder(line.trimEnd())
            }
            last = line
        }
        paragraph?.let { yield(it.toString() to false) }
    }

    /** [next] 是不是 [line] 折下来的后半截。 */
    private fun broken(line: String, next: String, layout: Layout): Boolean {
        if (line.isBlank() || next.isBlank() || next[0].isWhitespace()) return false
        // 下一行开头那个字（连着不能拆开的标点）还放得下，就不是写满了才折的。
        if (widthOf(line) + firstUnit(next) <= layout.width) return false
        val rest = next.trim()
        // 折下来的可能只剩一两个标点（“。”和后引号），那不是分隔线。
        val tail = rest.length <= 3 && rest.all { it in CLOSING }
        if (!tail && SEPARATOR.matches(rest) || SEPARATOR.matches(line.trim()) || LIST_ITEM.containsMatchIn(rest)) return false
        val end = line.trimEnd().last()
        // 上一句说完了，下面这行很短又没有句读：一段话的末行总有句读收尾，这是顶格的节号、小标题、落款。
        if (end in SENTENCE_END && widthOf(rest) * 2 < layout.width && rest.last() !in CLOSING && rest.last() !in SENTENCE_END) return false
        // 段首空格、空行分段的，顶格的下一行就是接着写。两样都没有时，一段正好写满一行也看不出来：
        // 上一行像一句话说完了、或下一行像另起一句对话，就不接。
        return layout.paragraphs != Paragraphs.NONE || end !in SENTENCE_END && rest[0] !in OPENING
    }

    private fun factsOf(line: String): Int {
        if (line.isBlank()) return BLANK
        val end = line.trimEnd().last()
        var facts = widthOf(line).coerceAtMost(0xFF)
        if (line[0].isWhitespace()) facts = facts or INDENT
        if (end in SENTENCE_END || end in CLOSING) facts = facts or ENDS_PAUSE
        if (end in SENTENCE_END) facts = facts or ENDS_SENTENCE
        if (line.any { it in PUNCTUATION }) facts = facts or PUNCTUATED
        return facts
    }

    /** 行首的空格也算（折行时就占着位置），行尾的不算。 */
    private fun widthOf(line: String): Int {
        var width = 0
        for (i in 0 until line.trimEnd().length) width += widthOf(line[i])
        return width
    }

    private fun widthOf(c: Char): Int = when {
        c == '\t' -> 4
        c < '\u0080' || c in '\uFF61'..'\uFF9F' -> 1
        // 一对代理项合起来是一个全角字。
        c.isSurrogate() -> 1
        else -> 2
    }

    /** 行首不能和后面拆开的一小截有多宽：前引号带着后面的字，字带着后面的句读，英文整个词。 */
    private fun firstUnit(line: String): Int {
        var i = 0
        var width = 0
        while (i < line.length && line[i] in OPENING) width += widthOf(line[i++])
        if (i < line.length) {
            if (line[i].isLatin()) while (i < line.length && line[i].isLatin()) width += widthOf(line[i++])
            else {
                if (line[i].isHighSurrogate()) width += widthOf(line[i++])
                if (i < line.length) width += widthOf(line[i++])
            }
        }
        while (i < line.length && line[i] in CLOSING) width += widthOf(line[i++])
        return width
    }

    private fun Char.isLatin() = this < '\u0080' && isLetterOrDigit()

    /** 英文词之间折断的要补一个空格；两边都是数字的多半是一个数拆开了，不补。 */
    private fun needsSpace(before: Char, after: Char): Boolean {
        if (before >= '\u0080' || after >= '\u0080' || before == '-') return false
        return (before.isLetter() || after.isLetter()) && (before.isLetterOrDigit() || before in ",.;:!?)\"'") && (after.isLetterOrDigit() || after in "(\"'")
    }

    private const val SENTENCE_END = "。！？…!?”’」』"
    private const val OPENING = "“‘「『（《【〈(["
    private const val CLOSING = "，。、；：！？…”’」』）》】〉,.;:!?)]"
    private const val PUNCTUATION = "，。、；：！？…“”,.;:!?"

    /** 一整行都是符号：分隔线、换场的星号。 */
    private val SEPARATOR = Regex("""[^\p{L}\p{N}]+""")
    private val LIST_ITEM = Regex("""^(?:[-*•·●○◆◇■□※]|[（(]?[0-9０-９一二三四五六七八九十]{1,3}[、.．)）])""")
}
