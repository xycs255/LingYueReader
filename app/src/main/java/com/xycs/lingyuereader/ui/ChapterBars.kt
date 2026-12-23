package com.xycs.lingyuereader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.WorkChapter

/*
 * 章节竖条：一章一条，高低是字数，颜色和形状是写到哪一步。作品页的全书图（[ChapterMap]）和写作首页每部作品下面那一排共用。
 */

/** 竖条满高是多少字：全书有字的章里从小到大排第九成的那章；个别特别长的一章不把别的都压矮。没写过字时为 0。 */
internal fun barScale(chapters: List<WorkChapter>): Int {
    val words = chapters.map { it.words }.filter { it > 0 }.sorted()
    return if (words.isEmpty()) 0 else words[((words.size - 1) * 0.9f).toInt()]
}

/** 一章的竖条占满高的几成：没字的、字很少的也留 [least]，看得出有这一章；超过满高的封顶。 */
internal fun barFraction(words: Int, scale: Int, least: Float): Float =
    if (words <= 0 || scale <= 0) least else (words.toFloat() / scale).coerceIn(least, 1f)

/** 竖条的颜色：已收尾的压成中灰，一大片写完的不比没写完的几章还抢眼；其余同 [statusColor]。 */
internal fun barColor(status: ChapterStatus, c: GroupedColors): Color =
    if (status == ChapterStatus.FINAL) lerp(c.background, c.label, 0.5f) else statusColor(status, c)

/**
 * 画一章的竖条，[rect] 是整条的范围。颜色之外还用形状分（墨水屏、色弱也认得）：细纲是空心框，草稿下半截实心，
 * 修订中间断开一道，已收尾整条实心。[hole] 是底色。
 */
internal fun DrawScope.drawChapterBar(status: ChapterStatus, color: Color, hole: Color, rect: Rect) {
    val radius = minOf(1.5.dp.toPx(), rect.width / 3)
    val stroke = 1.dp.toPx()
    fun frame() {
        drawBar(color, rect, radius)
        drawRect(hole, Offset(rect.left + stroke, rect.top + stroke), Size((rect.width - stroke * 2).coerceAtLeast(0f), (rect.height - stroke * 2).coerceAtLeast(0f)))
    }
    when (status) {
        ChapterStatus.FINAL -> drawBar(color, rect, radius)
        ChapterStatus.REVISION -> {
            drawBar(color, rect, radius)
            val gap = minOf(2.dp.toPx(), rect.height * 0.25f)
            drawRect(hole, Offset(rect.left, rect.center.y - gap / 2), Size(rect.width, gap))
        }
        ChapterStatus.DRAFT -> {
            frame()
            drawRect(color, Offset(rect.left, rect.center.y), Size(rect.width, rect.height / 2))
        }
        ChapterStatus.OUTLINE -> frame()
    }
}

/** 一行放得下几条：全放得下就全放；放不下时先给“前 N 章”留出 [reserve]，剩下的放最后几章。 */
internal fun stripShown(count: Int, width: Float, bar: Float, gap: Float, reserve: Float): Int {
    fun fit(room: Float) = ((room + gap) / (bar + gap)).toInt()
    return if (count <= fit(width)) count else fit(width - reserve).coerceIn(1, count)
}

/**
 * 写作首页一部作品下面的一排竖条，一章一条。章多放不下时只画最后几章，前面写“前 N 章”。
 * 读屏跳过它：各状态几章写在旁边那行字里。
 */
@Composable
internal fun ChapterStrip(chapters: List<WorkChapter>, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val measurer = rememberTextMeasurer()
    val style = TextStyle(color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
    val scale = barScale(chapters)
    Canvas(modifier.fillMaxWidth().height(24.dp).clearAndSetSemantics {}) {
        val bar = 5.dp.toPx()
        val gap = 2.dp.toPx()
        val base = size.height - 1.dp.toPx()
        val room = 8.dp.toPx()
        val widest = measurer.measure("前 ${chapters.size} 章", style, maxLines = 1).size.width + room
        val shown = stripShown(chapters.size, size.width, bar, gap, widest)
        val before = chapters.size - shown
        var x = 0f
        if (before > 0) {
            val text = measurer.measure("前 $before 章", style, maxLines = 1)
            drawText(text, topLeft = Offset(0f, base - text.size.height))
            x = text.size.width + room
        }
        chapters.takeLast(shown).forEachIndexed { i, chapter ->
            val h = base * barFraction(chapter.words, scale, least = 0.4f)
            val left = x + i * (bar + gap)
            drawChapterBar(chapter.status, barColor(chapter.status, c), c.background, Rect(left, base - h, left + bar, base))
        }
        drawRect(c.outline, Offset(0f, base), Size(size.width, 1.dp.toPx()))
    }
}

/** 各状态几章，零的不写：“已收尾 34 · 修订 1 · 草稿 1 · 细纲 1”；全写完了是“全部收尾”；还没有章时为空。 */
internal fun statusCounts(chapters: List<WorkChapter>): String {
    if (chapters.isEmpty()) return ""
    if (chapters.all { it.status == ChapterStatus.FINAL }) return "全部收尾"
    return listOf(ChapterStatus.FINAL, ChapterStatus.REVISION, ChapterStatus.DRAFT, ChapterStatus.OUTLINE)
        .mapNotNull { s -> chapters.count { it.status == s }.takeIf { it > 0 }?.let { "${s.label} $it" } }
        .joinToString(" · ")
}
