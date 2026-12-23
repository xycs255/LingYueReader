package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xycs.lingyuereader.data.BookEntry
import top.yukonga.miuix.kmp.basic.Card
import kotlin.math.ceil

/*
 * 自动封面：书没有自带封面时按书名画一张。五种版式都照实物书来（线装题签、山水、双框精装、双色、竖排大字），
 * 版式和颜色由书名定，同一本书每次都一样；有自带封面的照旧显示原图。
 * 封面是一张小图，字号按封面宽算，不跟系统字号走。
 */

/** 生成封面的底色：低饱和的书皮色，各自偏一点暖或冷，书架上并排不撞色。 */
private val coverColors = listOf(
    Color(0xFF8A4A3C), Color(0xFF3E5A73), Color(0xFF4E6A4F), Color(0xFF7A6142),
    Color(0xFF5B5274), Color(0xFF3F6B6A), Color(0xFF7B4A5E), Color(0xFF5A5A50),
)

/** 封面上的浅色字、线。 */
private val Cream = Color(0xFFF6EEDF)

/** 题签、双色封面上半截和书口的纸色。 */
private val Leaf = Color(0xFFF1E8D8)

/** 自动封面的五种版式。 */
internal enum class CoverLayout { SLIP, HILL, FRAME, BAND, TALL }

/** 生成的封面按书名取的底色。 */
internal fun coverTint(title: String): Color = coverColors[Math.floorMod(title.hashCode(), coverColors.size)]

/** 打开书时阅读页先铺的封面色、“接着读”的底色：生成的封面才有；用图片封面的取不到一种颜色，不铺。 */
internal fun generatedCoverTint(entry: BookEntry): Color? = if (entry.cover == null) coverTint(entry.title) else null

/**
 * 封面上写的书名：冒号、括号后面的副题不写（封面旁边、下面总有全名），书名号、开头的“【完结】”这类也去掉。
 * 间隔号多半在译名中间（马丁·伊登），不当副题。去完什么都不剩时用原来的。
 */
internal fun coverText(title: String): String {
    val bare = title.filterNot { it == '《' || it == '》' }.trim()
    val name = bare.replace(leadingTag, "").ifBlank { bare }
    return name.split('：', ':', '（', '(', '【', '[', '—').firstOrNull { it.isNotBlank() }?.trim() ?: bare
}

private val leadingTag = Regex("""^[【\[（(][^】\]）)]*[】\]）)]\s*""")

/** 横着写的版式：字多、有外文字母和数字的书名只用这两种，竖排放不下也不好认。 */
private val horizontal = listOf(CoverLayout.HILL, CoverLayout.BAND)

/** 书名竖着写最多几个字：两列，一列五个。 */
internal const val COVER_VERTICAL_MAX = 10

internal fun coverLayout(title: String): CoverLayout {
    val text = coverText(title)
    // 和取颜色的哈希错开：不然同一种颜色总配同一种版式。
    val pick = (title.hashCode() * -1640531527) ushr 16
    // 表情、生僻字一个占两个字符，竖排一格一个字符会拆坏，也横着写。
    val choices = if (text.length > COVER_VERTICAL_MAX || text.any { it.code < 0x2E80 || it.isSurrogate() }) horizontal else CoverLayout.entries
    return choices[pick % choices.size]
}

/** 小封面（列表、排行里 40–64dp 宽）上写几个字：开头两个；外文书名写头两个字母。 */
internal fun coverShortText(title: String): String = letters(coverText(title).filterNot { it.isWhitespace() }).take(2).joinToString("")

/**
 * 竖排怎么分列：一列最多 [perColumn] 个字、最多 [columns] 列，放不下时最后一格是省略号。
 * 两列时第一列不比第二列短（“渡口夜话与 / 旧巷里的灯”）。
 */
internal fun verticalColumns(text: String, perColumn: Int, columns: Int): List<String> {
    val room = perColumn * columns
    val shown = if (text.length > room) text.take(room - 1) + "…" else text
    val count = ceil(shown.length / perColumn.toFloat()).toInt().coerceAtLeast(1)
    return shown.chunked(ceil(shown.length / count.toFloat()).toInt().coerceAtLeast(1))
}

/**
 * 一本书的封面：自带封面的显示原图，没有的按书名画（见上）。[compact] 是列表里的小封面，只写书名开头两个字、不写作者。
 * 左边一道书脊的暗色，图片封面上也压一道，书架上看着是一本本书。能点的读屏念《书名》。
 */
@Composable
fun BookCover(
    title: String,
    author: String,
    modifier: Modifier = Modifier,
    cover: java.io.File? = null,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val color = coverTint(title)
    Card(
        modifier = modifier.fillMaxWidth().aspectRatio(COVER_RATIO),
        // 生成的封面照实物书的圆角，比界面的圆角档小。
        cornerRadius = if (compact) 4.dp else 6.dp,
        insideMargin = PaddingValues(0.dp),
        onClick = onClick,
        onLongPress = onLongPress,
        pressFeedbackType = shelfPressFeedback(),
    ) {
        // 说明写在卡片里面：能点的是卡片里那一层，写在外面读屏会念成两样东西，能点的那个还没有名字。
        Box(Modifier.fillMaxSize().background(color).then(if (onClick != null) Modifier.semantics { contentDescription = "《$title》" } else Modifier)) {
            if (cover?.isFile == true) {
                CoverImage(cover, Modifier.fillMaxSize())
            } else {
                val measurer = rememberTextMeasurer()
                val layout = coverLayout(title)
                Box(Modifier.fillMaxSize().drawWithCache { onDrawBehindCover(CoverArt(measurer, size, color, compact), layout, title, author) })
            }
            // 书脊：左边一道暗色，紧挨着一线高光，像布面精装书的折口。
            val spine = if (compact) 3.dp else 6.dp
            Box(Modifier.width(spine).fillMaxHeight().background(Color.Black.copy(alpha = 0.2f)))
            Box(Modifier.padding(start = spine).width(1.dp).fillMaxHeight().background(Color.White.copy(alpha = 0.12f)))
        }
    }
}

/** 封面的宽高比。 */
internal const val COVER_RATIO = 0.7f

private fun CacheDrawScope.onDrawBehindCover(art: CoverArt, layout: CoverLayout, title: String, author: String) =
    art.prepare(layout, title, author).let { draw -> onDrawBehind { draw() } }

/** 画一张自动封面：先量好字，画的时候只管落笔。 */
private class CoverArt(private val measurer: TextMeasurer, private val size: Size, private val base: Color, private val small: Boolean) {
    private val w = size.width
    private val h = size.height
    private val dark = lerp(base, Color.Black, 0.28f)
    private val light = lerp(base, Cream, 0.22f)
    private fun line(strength: Float) = lerp(base, Cream, strength)

    /** 1 像素到封面宽的百分之一，细线在大小封面上都看得见。 */
    private val hair = maxOf(1f, w * 0.009f)

    private fun style(px: Float, color: Color, song: Boolean = true) = TextStyle(
        color = color,
        fontFamily = if (song) Fonts.Song else null,
        fontWeight = if (song) FontWeight.SemiBold else FontWeight.Normal,
        fontSize = px.sp,
        lineHeight = (px * 1.3f).sp,
        lineBreak = LineBreak.Heading,
    )

    private fun measure(text: String, px: Float, color: Color, width: Float = w, lines: Int = 1, song: Boolean = true): TextLayoutResult =
        measurer.measure(
            text, style(px, color, song), overflow = TextOverflow.Ellipsis, maxLines = lines,
            constraints = Constraints(maxWidth = width.toInt().coerceAtLeast(1)), density = Density(1f),
        )

    /** 竖排的一段字：各列从右往左，每个字居中。 */
    private inner class Vertical(text: String, val px: Float, color: Color, maxHeight: Float, columns: Int, song: Boolean = true) {
        private val step = px * 1.12f
        private val gap = px * 1.3f
        private val glyphs = verticalColumns(text, (maxHeight / step).toInt().coerceAtLeast(1), columns).map { column ->
            // 省略号竖着写。
            column.map { ch -> measure(if (ch == '…') "︙" else ch.toString(), px, color, width = w, song = song) }
        }
        val width = px + (glyphs.size - 1) * gap
        val height = (glyphs.maxOfOrNull { it.size } ?: 0) * step

        /** [right]、[top]：右边那列的右边、第一个字的上边。 */
        fun draw(scope: DrawScope, right: Float, top: Float) = with(scope) {
            glyphs.forEachIndexed { i, column ->
                val center = right - px / 2 - i * gap
                column.forEachIndexed { k, glyph ->
                    drawText(glyph, topLeft = Offset(center - glyph.size.width / 2f, top + k * step + (step - glyph.size.height) / 2))
                }
            }
        }
    }

    /** 竖排书名的字号：四个字以内用 [full]，多了缩小；小封面只有两个字，用 [compact]。 */
    private fun verticalSize(length: Int, full: Float, compact: Float) = w * when {
        small -> compact
        length <= 4 -> full
        length <= 6 -> full * 0.8f
        else -> full * 0.62f
    }

    fun prepare(layout: CoverLayout, title: String, author: String): DrawScope.() -> Unit {
        val text = if (small) coverShortText(title) else coverText(title)
        val by = if (small) "" else author.trim()
        val authorPx = w * 0.085f
        return when (layout) {
            CoverLayout.SLIP -> {
                val name = Vertical(text, verticalSize(text.length, 0.155f, 0.27f), Ink, h * 0.62f, 2)
                val writer = by.takeIf { it.isNotEmpty() }?.let { Vertical(it, authorPx, Cream, h * 0.4f, 1, song = false) }
                val slip = Size(maxOf(w * 0.27f, name.width + w * 0.12f), maxOf(if (small) 0f else h * 0.5f, name.height + w * 0.13f))
                val at = Offset(w * 0.13f, w * 0.1f);
                {
                    // 线装的订口：右边一道竖线、四道横线。
                    val x = w * 0.89f
                    drawRect(line(0.45f), Offset(x, 0f), Size(hair, h))
                    listOf(0.13f, 0.37f, 0.61f, 0.85f).forEach { drawRect(line(0.45f), Offset(x, h * it), Size(w - x, hair)) }
                    drawRect(Leaf, at, slip)
                    val inset = w * 0.025f
                    drawRect(dark, at + Offset(inset, inset), Size(slip.width - inset * 2, slip.height - inset * 2), style = Stroke(hair))
                    name.draw(this, at.x + (slip.width + name.width) / 2, at.y + (slip.height - name.height) / 2)
                    writer?.draw(this, w * 0.81f, h - w * 0.1f - writer.height)
                }
            }
            CoverLayout.HILL -> {
                val px = w * when { small -> 0.27f; text.length <= 3 -> 0.19f; text.length <= 5 -> 0.15f; else -> 0.115f }
                // 书名写在月亮上面：最多两行，再长省略。
                val name = measure(text, px, Cream, width = w * 0.78f, lines = if (small) 1 else 2)
                val writer = by.takeIf { it.isNotEmpty() }?.let { measure(it, authorPx, Cream, width = w * 0.5f, song = false) }
                val far = hill(0.72f, listOf(0.58f, 0.62f, 0.68f, 0.78f, 0.70f, 0.62f))
                val near = hill(0.84f, listOf(0.74f, 0.80f, 0.84f, 0.88f, 0.86f, 0.80f));
                {
                    drawCircle(line(0.8f), w * 0.13f, Offset(w * 0.71f, h * 0.45f))
                    drawPath(far, light)
                    drawPath(near, dark)
                    if (!small) {
                        drawRect(line(0.5f), Offset(w * 0.63f, h * 0.91f), Size(w * 0.2f, hair))
                        drawRect(line(0.5f), Offset(w * 0.72f, h * 0.95f), Size(w * 0.17f, hair))
                    }
                    drawText(name, topLeft = Offset(w * 0.14f, w * if (small) 0.1f else 0.12f))
                    writer?.let { drawText(it, topLeft = Offset(w * 0.14f, h - w * 0.07f - it.size.height)) }
                }
            }
            CoverLayout.FRAME -> {
                val top = w * 0.08f
                val left = w * 0.12f
                val outer = Size(w * 0.81f, h - top * 2)
                val step = w * 0.045f
                val name = Vertical(text, verticalSize(text.length, 0.21f, 0.27f), Cream, h * 0.52f, 2)
                val writer = by.takeIf { it.isNotEmpty() }?.let { measure(it, authorPx, Cream, width = w * 0.6f, song = false) }
                val floor = if (writer == null) h else h - w * 0.2f - writer.size.height;
                {
                    drawRect(line(0.75f), Offset(left, top), outer, style = Stroke(hair * 2))
                    drawRect(line(0.5f), Offset(left + step, top + step), Size(outer.width - step * 2, outer.height - step * 2), style = Stroke(hair))
                    val center = left + outer.width / 2
                    val space = if (writer == null) h else floor + top
                    name.draw(this, center + name.width / 2, (space - name.height) / 2)
                    writer?.let { drawText(it, topLeft = Offset(center - it.size.width / 2f, floor)) }
                }
            }
            CoverLayout.BAND -> {
                val split = h * 0.66f
                val px = w * when { small -> 0.27f; text.length <= 2 -> 0.2f; text.length <= 5 -> 0.165f; else -> 0.115f }
                val name = measure(text, px, lerp(base, Color.Black, 0.25f), width = w * 0.78f, lines = if (small) 1 else 3)
                val writer = by.takeIf { it.isNotEmpty() }?.let { measure(it, authorPx, Cream, width = w * 0.7f, song = false) };
                {
                    drawRect(Leaf, size = Size(w, split))
                    drawCircle(lerp(base, Leaf, 0.35f), w * 0.13f, Offset(w * 0.75f, split))
                    drawText(name, topLeft = Offset(w * 0.14f, w * if (small) 0.1f else 0.12f))
                    writer?.let { drawText(it, topLeft = Offset(w * 0.14f, h - w * 0.1f - it.size.height)) }
                }
            }
            CoverLayout.TALL -> {
                val name = Vertical(text, verticalSize(text.length, 0.27f, 0.32f), Cream, h * 0.76f, 2)
                val writer = by.takeIf { it.isNotEmpty() }?.let { Vertical(it, authorPx, Cream, h * 0.4f, 1, song = false) };
                {
                    drawRect(line(0.5f), Offset(w * 0.2f, w * 0.12f), Size(hair, h - w * 0.24f))
                    name.draw(this, w * 0.87f, w * 0.12f)
                    writer?.draw(this, w * 0.26f + authorPx, h - w * 0.12f - writer.height)
                }
            }
        }
    }

    /** 一道山：从左边 [start] 高处起，两段曲线到右边，下面填满。[y] 依次是两段曲线的控制点和落点（占封面高的比例）。 */
    private fun hill(start: Float, y: List<Float>): Path = Path().apply {
        moveTo(0f, h * start)
        cubicTo(w * 0.18f, h * y[0], w * 0.32f, h * y[1], w * 0.48f, h * y[2])
        cubicTo(w * 0.64f, h * (y[2] + 0.06f), w * 0.82f, h * y[3], w, h * y[5])
        lineTo(w, h)
        lineTo(0f, h)
        close()
    }

    private companion object {
        val Ink = Color(0xFF25201A)
    }
}

/** 露在封面右边、下面的书口有多厚。 */
private val PageEdge = 7.dp
private val PageFoot = 5.dp

/**
 * 摊在桌上的一本书：封面右边、下面露出一叠纸边，只用在“接着读”和作品页的大封面。[width] 是封面本身的宽。
 */
@Composable
internal fun BookOnDesk(width: Dp, modifier: Modifier = Modifier, cover: @Composable () -> Unit) {
    val dark = LocalGroupedColors.current.dark
    Box(
        modifier
            .drawBehind {
                // 夜里纸边压暗，不比封面还亮。
                val leaf = if (dark) lerp(Leaf, Color(0xFF1A1714), 0.5f) else Leaf
                val edge = lerp(leaf, if (dark) Color(0xFF1A1714) else Color(0xFF8A7A62), 0.35f)
                val step = 2.dp.toPx()
                val r = CornerRadius(4.dp.toPx())
                val left = 3.dp.toPx()
                val top = 4.dp.toPx()
                val block = Size(size.width - left, size.height - top)
                drawRoundRect(leaf, Offset(left, top), block, r)
                drawRoundRect(Brush.horizontalGradient(0f to edge, 0.5f to edge, 0.5f to leaf, 1f to leaf, startX = 0f, endX = step, tileMode = androidx.compose.ui.graphics.TileMode.Repeated), Offset(left, top), block, r)
                val foot = PageFoot.toPx()
                drawRect(Brush.verticalGradient(0f to edge, 0.5f to edge, 0.5f to leaf, 1f to leaf, startY = 0f, endY = step, tileMode = androidx.compose.ui.graphics.TileMode.Repeated), Offset(left, size.height - foot), Size(size.width - left - PageEdge.toPx(), foot))
            }
            .padding(end = PageEdge, bottom = PageFoot)
            .width(width),
    ) { cover() }
}

/** 大封面背后那块底：纸色里兑一点封面的颜色；图片封面取不到一种颜色（[tint] 为空），用浅纸。 */
internal fun coverGround(tint: Color?, c: GroupedColors): Color = if (tint == null) c.cell else lerp(c.background, tint, if (c.dark) 0.3f else 0.16f)
