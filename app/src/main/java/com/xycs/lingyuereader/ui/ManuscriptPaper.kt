package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xycs.lingyuereader.data.WordCount
import java.text.BreakIterator

/*
 * 稿纸：写作首页“接着写”卡片上的两行方格，一格一字，写着那一章的最后几个字，光标停在最后一个字后面。
 */

private const val PAPER_COLUMNS = 12
private const val PAPER_ROWS = 2

/** 稿纸上要用到的字：格子数再加上挤在行末的标点，一个字可能占几个字符（表情、生僻字），多读一些。 */
internal const val PAPER_TAIL = 120

/** 行高、两行之间的空，按一格的宽算。 */
private const val ROW = 1.1f
private const val GAP = 0.27f

/** 不放在行首的标点（省略号、破折号两个连着，也不拆开）。 */
private const val NOT_FIRST = "，。、；：？！…—～·）》〉」』】〕”’％,.;:?!)]}%"

/** 不留在行末的标点。 */
private const val NOT_LAST = "（《〈「『【〔“‘([{"

private fun String.notFirst() = this in NOT_FIRST
private fun String.notLast() = this in NOT_LAST

/** 每行每格里的字；光标在 [caretRow] 行 [caretColumn] 格的左边。 */
internal data class PaperText(val lines: List<List<String>>, val caretRow: Int, val caretColumn: Int) {
    val text: String get() = lines.joinToString("") { it.joinToString("") }
}

/** 按看到的一个个字拆开（表情、生僻字占好几个字符，算一个）。 */
internal fun letters(text: String): List<String> {
    val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
    val out = ArrayList<String>()
    var from = breaks.first()
    var to = breaks.next()
    while (to != BreakIterator.DONE) {
        out += text.substring(from, to)
        from = to
        to = breaks.next()
    }
    return out
}

/**
 * 把正文的末尾排进格子：[columns] 列 [rows] 行，放不下时从前面省，最后一个字后面总留一格给光标。
 * 标点不占行首：单个的和上一行最后一个字挤在一格，连着几个的带上前面那个字一起换行；开引号、开括号不留在行末。
 * 省过的那段也不从标点开始。
 */
internal fun fitPaper(text: String, columns: Int = PAPER_COLUMNS, rows: Int = PAPER_ROWS): PaperText {
    val all = letters(text)
    val first = (all.size - (columns + 1) * rows).coerceAtLeast(0)
    fun fit(whole: Boolean): PaperText? {
        for (start in first..all.size) {
            if (whole && start > 0 && (start == all.size || all[start].notFirst())) continue
            val lines = paperLines(all.subList(start, all.size), columns)
            // 最后一行写满了，光标在下一行开头。
            val full = lines.last().size == columns
            val row = if (full) lines.size else lines.size - 1
            if (row < rows) return PaperText(lines, row, if (full) 0 else lines.last().size)
        }
        return null
    }
    // 末尾一长串全是标点时，没有别的字可以开头，就从标点开始。
    return fit(whole = true) ?: fit(whole = false)!!
}

private fun paperLines(letters: List<String>, columns: Int): List<List<String>> {
    val lines = mutableListOf(mutableListOf<String>())
    /** 从这一行的第 [from] 格起换到下一行。 */
    fun wrap(from: Int) {
        val line = lines.last()
        val moved = line.subList(from, line.size).toList()
        while (line.size > from) line.removeAt(line.lastIndex)
        lines += moved.toMutableList()
    }
    letters.forEachIndexed { i, letter ->
        val line = lines.last()
        if (line.size == columns) {
            if (letter.notFirst()) {
                if (letters.getOrNull(i + 1)?.notFirst() != true) {
                    line[line.lastIndex] += letter
                    return@forEachIndexed
                }
                // 前面没有能一起换行的字（整行都是标点）时就在这里断开。
                val head = line.indexOfLast { !it.notFirst() }
                wrap(if (head > 0) head else line.size)
            } else {
                val keep = line.indexOfLast { !it.notLast() } + 1
                wrap(if (keep > 0) keep else line.size)
            }
        }
        lines.last() += letter
    }
    return lines
}

/** 格线：浅浅的一点强调色；墨水屏只有黑白灰，用细线的颜色。 */
private fun paperLine(c: GroupedColors): Color =
    if (c.cardEdge != Color.Transparent) c.separator else lerp(c.cell, c.tint, if (c.dark) 0.28f else 0.24f)

/**
 * 稿纸两行，写着 [tail]（见 [WordCount.tail]）排得下的最后几个字。[tail] 为空字符串时只有光标，还没读出来（null）时只有格子，
 * 高度都一样。字号按格子的宽算，不跟系统字号走（字大了格子装不下）；读屏念一整句。
 */
@Composable
internal fun ManuscriptPaper(tail: String?, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val measurer = rememberTextMeasurer()
    val paper = remember(tail) { tail?.let { fitPaper(it) } }
    val spoken = when {
        paper == null -> ""
        paper.lines.first().isEmpty() -> "这一章还没有字"
        else -> "最后写到：${paper.text}"
    }
    Spacer(
        modifier
            // 平板、横屏上格子不跟着变得很大。
            .widthIn(max = 432.dp)
            .fillMaxWidth()
            .aspectRatio(PAPER_COLUMNS / (PAPER_ROWS * ROW + (PAPER_ROWS - 1) * GAP))
            .semantics { if (spoken.isNotEmpty()) contentDescription = spoken }
            .drawWithCache {
                val cell = size.width / PAPER_COLUMNS
                val rowHeight = cell * ROW
                val step = cell * (ROW + GAP)
                val line = 1.dp.toPx()
                val color = paperLine(c)
                val style = TextStyle(color = c.label, fontFamily = Fonts.Song, fontSize = (cell * 0.64f).sp)
                val glyphs = paper?.lines.orEmpty().flatMapIndexed { row, letters ->
                    letters.mapIndexed { column, letter ->
                        val glyph = measurer.measure(letter, style, softWrap = false, maxLines = 1, density = Density(1f))
                        // 和标点挤在一格的靠左排：标点的墨在左半边，右半边的空白出格也看不见。
                        val hanging = letter.length > 1 && letter.last().toString().notFirst()
                        val x = if (hanging) column * cell + cell * 0.06f else column * cell + (cell - glyph.size.width) / 2
                        glyph to Offset(x, row * step + (rowHeight - glyph.size.height) / 2)
                    }
                }
                onDrawBehind {
                    repeat(PAPER_ROWS) { row ->
                        val top = row * step
                        drawRect(color, Offset(0f, top), Size(size.width, line))
                        drawRect(color, Offset(0f, top + rowHeight - line), Size(size.width, line))
                        for (i in 1 until PAPER_COLUMNS) drawRect(color, Offset(i * cell - line / 2, top), Size(line, rowHeight))
                    }
                    drawRect(color, Offset.Zero, Size(line, size.height))
                    drawRect(color, Offset(size.width - line, 0f), Size(line, size.height))
                    glyphs.forEach { (glyph, at) -> drawText(glyph, topLeft = at) }
                    if (paper != null) {
                        val height = rowHeight * 0.68f
                        drawRect(c.tint, Offset(paper.caretColumn * cell + cell * 0.15f, paper.caretRow * step + (rowHeight - height) / 2), Size(2.dp.toPx(), height))
                    }
                }
            },
    )
}
