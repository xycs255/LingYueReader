package com.xycs.lingyuereader.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 柱状图顶上是多少：最高的那天和目标里大的那个（目标线总在图里）；负的当 0。都是 0 时为 0，图不画。 */
internal fun dayBarsTop(values: List<Int>, goal: Int): Int {
    val highest = values.maxOfOrNull { it.coerceAtLeast(0) } ?: 0
    return if (highest == 0) 0 else maxOf(highest, goal)
}

/**
 * 按天的柱状图，一天一根，最右边是今天（强调色），其余中灰；设了目标时一道虚线。没读（写）的那天只有底线。
 * [topLabel] 写在最高的那根上面（可无）；[barWidth] 是最宽多少，窄屏时按格子缩。统计的近 7 天、写作的近 14 天都用它。
 */
@Composable
internal fun DayBars(
    values: List<Int>,
    goal: Int,
    description: String,
    modifier: Modifier = Modifier,
    height: Dp = 64.dp,
    gap: Dp = 3.dp,
    barWidth: Dp = Dp.Infinity,
    topLabel: String? = null,
) {
    val c = LocalGroupedColors.current
    val measurer = rememberTextMeasurer()
    val label = topLabel?.let { measurer.measure(it, TextStyle(color = c.label, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, fontWeight = FontWeight.Medium)) }
    val top = dayBarsTop(values, goal)
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val base = size.height - 1.dp.toPx()
        val room = base - (label?.let { it.size.height + 3.dp.toPx() } ?: 0f)
        val step = (size.width + gap.toPx()) / values.size.coerceAtLeast(1)
        val width = minOf(step - gap.toPx(), if (barWidth == Dp.Infinity) Float.MAX_VALUE else barWidth.toPx())
        val goalY = if (goal > 0 && top > 0) base - room * goal / top else null
        val highest = values.indexOf(values.maxOrNull() ?: 0)
        values.forEachIndexed { i, value ->
            if (value <= 0 || top == 0) return@forEachIndexed
            val x = i * step + (step - gap.toPx() - width) / 2
            val h = maxOf(2.dp.toPx(), room * value / top)
            // 平日的柱子是中灰：今天那根才抢眼。
            drawBar(if (i == values.lastIndex) c.tint else lerp(c.background, c.label, 0.42f), Rect(x, base - h, x + width, base), minOf(4.dp.toPx(), width / 3))
            if (label != null && i == highest) {
                var y = base - h - 3.dp.toPx() - label.size.height
                // 最高的那天差一点没到目标时，数字会压在虚线上：挪到线上面。
                if (goalY != null && goalY > y - 2.dp.toPx() && goalY < y + label.size.height) y = goalY - label.size.height - 2.dp.toPx()
                drawText(label, topLeft = Offset((x + width / 2 - label.size.width / 2f).coerceIn(0f, size.width - label.size.width), y.coerceAtLeast(0f)))
            }
        }
        drawRect(c.outline, Offset(0f, base), Size(size.width, 1.dp.toPx()))
        goalY?.let {
            drawLine(c.secondary, Offset(0f, it), Offset(size.width, it), strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
        }
    }
}

/** 一根立在底线上的条：上面两个角圆，下面平。 */
internal fun DrawScope.drawBar(color: Color, rect: Rect, radius: Float) {
    val r = CornerRadius(radius)
    drawPath(Path().apply { addRoundRect(RoundRect(rect, topLeft = r, topRight = r)) }, color)
}
