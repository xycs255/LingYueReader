package com.xycs.lingyuereader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.wrapped
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.roundToInt

/**
 * 全书竖条图的三档大小（dp）：章少时条宽、好点，几百章时缩小，整片仍在一两屏里，不把下面的章纲推得太远。
 * [height] 是满高的条，[least] 是没字、字很少的章也有的高，[room] 是一行条上面留的空（放小红点，也和上一行隔开）。
 */
internal enum class BarSize(val width: Int, val height: Int, val least: Int, val room: Int) {
    LARGE(14, 28, 10, 8), MEDIUM(11, 22, 9, 7), SMALL(8, 16, 8, 6);

    companion object {
        /** 条和条之间。 */
        const val GAP = 3

        fun of(chapters: Int): BarSize = when {
            chapters <= 120 -> LARGE
            chapters <= 400 -> MEDIUM
            else -> SMALL
        }
    }
}

/**
 * 竖条图的排布（像素）：一条宽 [tile]、条间 [gap]，一行 [columns] 条、连同上面留的空高 [row]，从左到右、从上到下排。
 * 整片用一个 Canvas 画，点中哪一条按坐标算（[indexAt]），不给每章一个 composable：几百章也不卡。
 */
internal data class TileGrid(val columns: Int, val tile: Float, val gap: Float, val row: Float) {
    private val step get() = tile + gap

    fun rows(count: Int): Int = if (count <= 0) 0 else (count + columns - 1) / columns

    fun height(count: Int): Float = rows(count) * row

    /** 第 [index] 章那一格（连同上面留的空）的左上角。 */
    fun origin(index: Int): Offset = Offset((index % columns) * step, (index / columns) * row)

    /**
     * 坐标（相对竖条区左上角）点中的是第几章（从 0 数）。整列宽、整行高都算这一章：缝只有几个像素，矮的条也不必点准，
     * 不让点在缝里、条的上面落空。点到最后一条后面的空位、或出了竖条区是空。
     */
    fun indexAt(x: Float, y: Float, count: Int): Int? {
        if (x < 0f || y < 0f || count <= 0) return null
        val col = (x / step).toInt()
        val line = (y / row).toInt()
        if (col >= columns || line >= rows(count)) return null
        return (line * columns + col).takeIf { it < count }
    }

    companion object {
        /** 在 [width] 宽里能排几条就排几条（至少一条），零头匀给每一条，排满的一行右边对齐页边。 */
        fun fit(width: Float, tile: Float, gap: Float, row: Float): TileGrid {
            val columns = maxOf(1, ((width + gap) / (tile + gap)).toInt())
            return TileGrid(columns, (width + gap) / columns - gap, gap, row)
        }
    }
}

/**
 * 一卷竖条的读屏说明：“第一卷 30 章：已收尾 12、修订 3、草稿 15，2 章没收尾，1 章收尾后改过”。
 * [unsyncedIds] 是标小红点的章（没收尾，或收好以后又改过）。
 */
internal fun volumeMapSummary(volume: Volume, unsyncedIds: Set<String>): String {
    val chapters = volume.chapters
    if (chapters.isEmpty()) return "${volume.title}：还没有章"
    val counts = listOf(ChapterStatus.FINAL, ChapterStatus.REVISION, ChapterStatus.DRAFT, ChapterStatus.OUTLINE)
        .mapNotNull { s -> chapters.count { it.status == s }.takeIf { it > 0 }?.let { "${s.label} $it" } }
    val open = chapters.count { it.id in unsyncedIds && !it.wrapped }
    val edited = chapters.count { it.id in unsyncedIds && it.wrapped }
    return "${volume.title} ${chapters.size} 章：" + counts.joinToString("、") + (if (open > 0) "，$open 章没收尾" else "") +
        if (edited > 0) "，$edited 章收尾后改过" else ""
}

/** 一章竖条的读屏说明（逐章的自定义操作名）：“打开第3章 夜渡，草稿，没收尾”“打开雪夜，已收尾，收尾后改过”。 */
internal fun chapterTileLabel(chapter: WorkChapter, unsynced: Boolean): String =
    "打开${chapter.title}，${statusWord(chapter.status)}" + if (!unsynced) "" else if (chapter.wrapped) "，收尾后改过" else "，没收尾"

private fun statusWord(status: ChapterStatus): String = status.label

/** 有正文、没收尾（或收好以后又改过）的章：竖条上面一个朱色小圆点，不压着条。 */
private fun DrawScope.drawUnsyncedDot(color: Color, bar: Rect, radius: Float) =
    drawCircle(color, radius, Offset(bar.center.x, bar.top - radius * 2))

/**
 * 作品页的全书竖条图：每卷一行卷名和“已收尾 N / M”，下面一章一条，高低是字数（[barScale]），自动换行，每行底下一道细线；
 * 颜色和形状表示状态（[drawChapterBar]），没收尾、收尾后改过的上面一个小红点。
 * 点一条打开那章，长按弹出和章纲长按一样的菜单（[menu] 画在那一条上）。
 * 读屏：每卷一段说明（[volumeMapSummary]），逐章用自定义操作打开。
 */
@Composable
internal fun ChapterMap(
    work: Work,
    unsyncedIds: Set<String>,
    menuChapterId: String?,
    onOpen: (WorkChapter) -> Unit,
    onLongPress: (WorkChapter) -> Unit,
    modifier: Modifier = Modifier,
    menu: @Composable (WorkChapter) -> Unit = {},
) {
    val c = LocalGroupedColors.current
    val density = LocalDensity.current
    val bars = BarSize.of(work.chapters.size)
    val scale = remember(work) { barScale(work.chapters) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        work.volumes.forEach { volume ->
            Column {
                val finals = volume.chapters.count { it.wrapped }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        volume.title, color = c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (volume.chapters.isEmpty()) "还没有章" else "已收尾 $finals / ${volume.chapters.size}",
                        color = c.secondary,
                        fontSize = TypeScale.Footnote,
                        lineHeight = TypeScale.FootnoteLine,
                        maxLines = 1,
                    )
                }
                if (volume.chapters.isNotEmpty()) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val grid = with(density) { TileGrid.fit(maxWidth.toPx(), bars.width.dp.toPx(), BarSize.GAP.dp.toPx(), (bars.height + bars.room).dp.toPx()) }
                        VolumeBars(volume, grid, bars, scale, unsyncedIds, onOpen, onLongPress)
                        volume.chapters.firstOrNull { it.id == menuChapterId }?.let { chapter ->
                            val at = grid.origin(volume.chapters.indexOf(chapter))
                            Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }.size(bars.width.dp, (bars.height + bars.room).dp)) { menu(chapter) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VolumeBars(
    volume: Volume,
    grid: TileGrid,
    bars: BarSize,
    scale: Int,
    unsyncedIds: Set<String>,
    onOpen: (WorkChapter) -> Unit,
    onLongPress: (WorkChapter) -> Unit,
) {
    val c = LocalGroupedColors.current
    val haptics = LocalHapticFeedback.current
    val chapters = volume.chapters
    val open by rememberUpdatedState(onOpen)
    val press by rememberUpdatedState(onLongPress)
    val colors = ChapterStatus.entries.associateWith { barColor(it, c) }
    val height = with(LocalDensity.current) { grid.height(chapters.size).toDp() }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(height)
            .pointerInput(chapters, grid) {
                detectTapGestures(
                    onTap = { p -> grid.indexAt(p.x, p.y, chapters.size)?.let { open(chapters[it]) } },
                    onLongPress = { p ->
                        grid.indexAt(p.x, p.y, chapters.size)?.let {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            press(chapters[it])
                        }
                    },
                )
            }
            .clearAndSetSemantics {
                contentDescription = volumeMapSummary(volume, unsyncedIds)
                customActions = chapters.map { ch ->
                    CustomAccessibilityAction(chapterTileLabel(ch, ch.id in unsyncedIds)) { open(ch); true }
                }
            },
    ) {
        val line = 1.dp.toPx()
        val full = bars.height.dp.toPx()
        val dot = if (bars == BarSize.SMALL) 1.5.dp.toPx() else 2.dp.toPx()
        repeat(grid.rows(chapters.size)) { drawRect(c.outline, Offset(0f, (it + 1) * grid.row - line), Size(size.width, line)) }
        chapters.forEachIndexed { i, ch ->
            val at = grid.origin(i)
            val base = at.y + grid.row - line
            // 左右落在整像素上，条的边不发虚。
            val left = at.x.roundToInt().toFloat()
            val bar = Rect(left, base - full * barFraction(ch.words, scale, bars.least / bars.height.toFloat()), (at.x + grid.tile).roundToInt().toFloat(), base)
            drawChapterBar(ch.status, colors.getValue(ch.status), c.background, bar)
            if (ch.id in unsyncedIds) drawUnsyncedDot(c.destructive, bar, dot)
        }
    }
}

/** 竖条图的图例：四种状态各一条（同样的形状），再加“没收尾或收尾后改过”的小红点；放不下就换行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChapterMapLegend(modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    FlowRow(
        modifier.semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ChapterStatus.entries.reversed().forEach { s ->
            LegendItem(statusWord(s), 10.dp) { drawChapterBar(s, barColor(s, c), c.background, Rect(Offset.Zero, size)) }
        }
        LegendItem("没收尾或收尾后改过", 5.dp) { drawCircle(c.destructive, 2.5.dp.toPx()) }
    }
}

@Composable
private fun LegendItem(label: String, width: Dp, draw: DrawScope.() -> Unit) {
    val c = LocalGroupedColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(width, 12.dp), onDraw = draw)
        Spacer(Modifier.width(5.dp))
        Text(label, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1)
    }
}
