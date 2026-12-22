package com.xycs.lingyuereader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.ReviewBook
import com.xycs.lingyuereader.TextPos
import com.xycs.lingyuereader.TextSelection
import com.xycs.lingyuereader.data.ReviewPage
import com.xycs.lingyuereader.data.ReviewSpot
import kotlinx.coroutines.withContext

/** 正文里的待改和改过的，按章、段取；[open] 是点了一处待改。平时读书没有这一层（[LocalReviewSpots] 为空）。 */
internal class ReviewSpots(private val byChapter: Map<Int, Map<Int, List<ReviewSpot>>>, val open: (chapter: Int, markId: String) -> Unit) {
    fun at(chapter: Int, block: Int): List<ReviewSpot> = byChapter[chapter]?.get(block).orEmpty()

    /** 一处在页上从哪到哪，像划着它一样。 */
    fun placeOf(chapter: Int, markId: String): TextSelection? {
        val pieces = byChapter[chapter]?.values?.flatten()?.filter { it.markId == markId }?.sortedBy { it.block }?.ifEmpty { null } ?: return null
        val from = TextPos(pieces.first().block, pieces.first().start)
        val to = TextPos(pieces.last().block, pieces.last().end - 1)
        return TextSelection(chapter, from, to, from, to, dragging = false, anchorIsWord = false)
    }
}

internal val LocalReviewSpots = compositionLocalOf<ReviewSpots?> { null }

/** 阅读页上打开着的这本是自己的作品时，返回它是哪一部。 */
@Composable
internal fun rememberReviewBook(vm: AppViewModel, bookId: String): ReviewBook? {
    val book by vm.review.book.collectAsStateWithLifecycle()
    return book?.takeIf { it.bookId == bookId }
}

/** 给 [content] 里的正文配上眼前这章和前后各一章的待改位置（在后台对，滚到时已经有了）。 */
@Composable
internal fun ProvideReviewSpots(vm: AppViewModel, review: ReviewBook?, place: ReadingPlace, content: @Composable () -> Unit) {
    var spots by remember { mutableStateOf<Map<Int, Map<Int, List<ReviewSpot>>>>(emptyMap()) }
    if (review != null) {
        val marks by vm.review.marks.collectAsStateWithLifecycle()
        val mine = marks[review.workId].orEmpty()
        val at = place.chapterIndex
        val io = AppContainer.of(androidx.compose.ui.platform.LocalContext.current).dispatchers.io
        LaunchedEffect(mine, review, place.source, at) {
            spots = withContext(io) {
                val byId = mine.groupBy { it.chapterId }
                (at - 1..at + 1).mapNotNull { i ->
                    val here = review.chapterIds.getOrNull(i)?.let(byId::get) ?: return@mapNotNull null
                    val blocks = place.source.chapters.getOrNull(i)?.blocks ?: return@mapNotNull null
                    i to ReviewPage(blocks).spots(here).groupBy { it.block }
                }.toMap()
            }
        }
    } else if (spots.isNotEmpty()) {
        spots = emptyMap()
    }
    val provided = remember(spots, review == null) {
        if (review == null) return@remember null
        lateinit var made: ReviewSpots
        made = ReviewSpots(spots) { chapter, id -> made.placeOf(chapter, id)?.let { vm.review.openMark(id, it) } }
        made
    }
    CompositionLocalProvider(LocalReviewSpots provides provided, content = content)
}

/** 页边的小朱印“改”：量好的字和两种颜色。 */
internal class ReviewSeal(val char: TextLayoutResult, val fill: Color, val ink: Color)

internal fun reviewSeal(measurer: TextMeasurer, accent: Color): ReviewSeal {
    val ink = contentColorOn(accent)
    return ReviewSeal(measurer.measure("改", TextStyle(color = ink, fontSize = TypeScale.Micro, fontFamily = Fonts.Song)), accent, ink)
}

/** 小朱印多大、离正文多远。 */
internal val REVIEW_SEAL = 17.dp
private val SEAL_GAP = 4.dp

/**
 * 待改的句子底下一道朱线、开头那行的页边一枚小朱印；改过的只在页边留一个小墨点。
 * [dot] 是墨点的颜色；[visible] 是只画排版里哪一段高度（编辑器一整章一块，看不见的不画）。
 * [margin] 是正文右边的页边多宽（像素）：页边太窄时朱印往里靠，不伸出书页。
 */
internal fun DrawScope.drawReview(l: TextLayoutResult, spots: List<ReviewSpot>, toLayout: (Int) -> Int, seal: ReviewSeal, dot: Color, margin: Float, visible: ClosedFloatingPointRange<Float>? = null) {
    val length = l.layoutInput.text.length
    for (spot in spots) {
        val from = toLayout(spot.start).coerceIn(0, length)
        val to = toLayout(spot.end).coerceIn(0, length)
        if (from >= to) continue
        val firstLine = l.getLineForOffset(from)
        if (visible != null && (l.getLineBottom(l.getLineForOffset(to - 1)) < visible.start || l.getLineTop(firstLine) > visible.endInclusive)) continue
        if (spot.open) {
            val stroke = 1.5.dp.toPx()
            for (line in firstLine..l.getLineForOffset(to - 1)) {
                val a = maxOf(from, l.getLineStart(line))
                val b = minOf(to, l.getLineEnd(line, visibleEnd = true))
                if (a >= b) continue
                val left = l.getBoundingBox(a).left
                val y = (l.getLineBaseline(line) + 6.dp.toPx()).coerceAtMost(l.getLineBottom(line) - stroke / 2)
                drawLine(seal.fill, Offset(left, y), Offset(l.getBoundingBox(b - 1).right, y), stroke)
            }
        }
        // 这一处从上一页接过来的，朱印在上一页。
        if (!spot.first || toLayout(spot.start) < 0) continue
        val side = REVIEW_SEAL.toPx()
        val x = size.width + minOf(SEAL_GAP.toPx(), margin - side)
        val middle = (l.getLineTop(firstLine) + l.getLineBottom(firstLine)) / 2
        if (spot.open) {
            val top = Offset(x, middle - side / 2)
            // 印章照实物的小圆角，不用界面的档。
            drawRoundRect(seal.fill, top, Size(side, side), CornerRadius(4.dp.toPx()))
            drawText(seal.char, topLeft = top + Offset((side - seal.char.size.width) / 2, (side - seal.char.size.height) / 2))
        } else {
            drawCircle(dot, 3.dp.toPx(), Offset(x + side / 2, middle))
        }
    }
}

/** [p] 点在哪一处待改上；改过的（小墨点）不能点。 */
internal fun spotAt(l: TextLayoutResult, p: Offset, spots: List<ReviewSpot>, toChar: (Int) -> Int): ReviewSpot? {
    if (p.x > l.getLineRight(l.getLineForVerticalPosition(p.y))) return null
    val char = toChar(charUnder(l, p))
    return spots.firstOrNull { it.open && char >= it.start && char < it.end }
}

/** 读屏：这一段里的待改各是一个可以执行的操作。 */
internal fun reviewActions(spots: List<ReviewSpot>, open: (markId: String) -> Unit): Modifier {
    val todo = spots.filter { it.open }
    if (todo.isEmpty()) return Modifier
    return Modifier.semantics {
        customActions = todo.mapIndexed { i, s ->
            CustomAccessibilityAction(if (todo.size == 1) "打开这处待改" else "打开第 ${i + 1} 处待改") {
                open(s.markId)
                true
            }
        }
    }
}

/**
 * [range] 是 [from] 里的一段，字改成 [to] 以后它在哪：改动在它前面就跟着挪，在后面不动；
 * 改到它里面了为空（等停下手重新对）。
 */
internal fun followRange(from: String, to: String, range: IntRange): IntRange? {
    if (from == to) return range
    val most = minOf(from.length, to.length)
    val same = from.commonPrefixWith(to).length
    var tail = 0
    while (tail < most - same && from[from.length - 1 - tail] == to[to.length - 1 - tail]) tail++
    return when {
        range.last < same -> range
        range.first >= from.length - tail -> (range.first + to.length - from.length)..(range.last + to.length - from.length)
        else -> null
    }
}
