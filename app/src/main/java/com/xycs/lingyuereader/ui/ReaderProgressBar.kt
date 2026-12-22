package com.xycs.lingyuereader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.data.BookContent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/** 全书进度条：按“第几章 + 章内比例”定位，拖动时显示将要跳到的章名，松手跳转。 */
@Composable
internal fun BookProgress(
    content: BookContent,
    chapter: Int,
    fraction: Float,
    pageLabel: String?,
    /** 全书按字数读到哪；拖动时按拖到的章和章内位置现算。 */
    bookFraction: Float,
    palette: ReaderPalette,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onJump: (Int, Int?) -> Unit,
) {
    val count = content.chapters.size
    var dragging by remember { mutableStateOf<Float?>(null) }
    // 拖到的章多半没读过、不在内存：数它有几段要读盘，到后台数（见 jumpTo）。
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current
    val io = remember(appContext) { AppContainer.of(appContext).dispatchers.io }
    fun jumpTo(ch: Int, within: Float) {
        fun go(blocks: Int) = onJump(ch, if (within < 0.01f || blocks == 0) null else (within * blocks).toInt().coerceIn(0, blocks - 1))
        val target = content.chapters[ch]
        if (within < 0.01f) onJump(ch, null)
        else if (target.isLoaded) go(target.blocks.size)
        else scope.launch { go(readAgain { withContext(io) { target.blocks.size } }) }
    }
    val value = dragging ?: (chapter + fraction.coerceIn(0f, 0.999f))
    val target = value.toInt().coerceIn(0, count - 1)
    val starts = remember(content) { content.chapters.runningFold(0L) { acc, c -> acc + c.charCount } }
    val percent = dragging?.let { v ->
        val total = starts.last().coerceAtLeast(1)
        ((starts[target] + (v - target).coerceIn(0f, 1f) * content.chapters[target].charCount) / total * 100).toInt()
    } ?: (bookFraction * 100).toInt()
    Column {
        // 上一章 · 章名（拖动时是要跳到的那一章）· 下一章
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChapterStep("上一章", LingYueIcons.ChevronBackward, before = true, enabled = chapter > 0, palette, onPrev)
            Text(
                content.chapters[target].title,
                color = if (dragging != null) palette.accent else palette.text,
                fontSize = TypeScale.Caption,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            ChapterStep("下一章", LingYueIcons.ChevronForward, before = false, enabled = chapter < count - 1, palette, onNext)
        }
        // 细线进度条：读书时的菜单里它只是个位置指示，不用设置页那种粗滑块。
        ThinSlider(
            value = value,
            onValueChange = { dragging = it },
            valueRange = 0f..count.toFloat(),
            label = "全书进度",
            valueText = "全书 ${percent.coerceIn(0, 100)}%",
            palette = palette,
            onValueChangeFinished = {
                dragging?.let { v ->
                    val ch = v.toInt().coerceIn(0, count - 1)
                    jumpTo(ch, v - ch)
                }
                dragging = null
            },
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 4.dp)) {
            Text("全书 ${percent.coerceIn(0, 100)}%", color = palette.secondary, fontSize = TypeScale.Micro, modifier = Modifier.weight(1f))
            if (pageLabel != null) Text("本章 $pageLabel", color = palette.secondary, fontSize = TypeScale.Micro)
        }
    }
}

/** 细线滑块：3dp 的轨道、强调色的已读段、白色圆钮；48dp 命中区内都能按、能拖。读屏能读值、能调。 */
@Composable
private fun ThinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    label: String,
    valueText: String,
    palette: ReaderPalette,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val change by rememberUpdatedState(onValueChange)
    val finish by rememberUpdatedState(onValueChangeFinished)
    val span = valueRange.endInclusive - valueRange.start
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumb = 18.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(48.dp)
            .semantics {
                contentDescription = label
                stateDescription = valueText
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange)
                setProgress { target -> change(target.coerceIn(valueRange.start, valueRange.endInclusive)); finish(); true }
            }
            .pointerInput(valueRange) {
                val r = thumb.toPx() / 2
                fun at(x: Float) = valueRange.start + ((x - r) / (size.width - 2 * r)).coerceIn(0f, 1f) * span
                awaitEachGesture {
                    val down = awaitFirstDown()
                    change(at(down.position.x))
                    down.consume()
                    while (true) {
                        val e = awaitPointerEvent()
                        val p = e.changes.firstOrNull { it.id == down.id } ?: break
                        if (!p.pressed) break
                        change(at(p.position.x))
                        p.consume()
                    }
                    finish()
                }
            }
            .drawBehind {
                val r = thumb.toPx() / 2
                val y = size.height / 2
                val track = 3.dp.toPx()
                val x = r + fraction * (size.width - 2 * r)
                drawRoundRect(palette.text.copy(alpha = 0.14f), Offset(r, y - track / 2), Size(size.width - 2 * r, track), CornerRadius(track / 2))
                drawRoundRect(palette.accent, Offset(r, y - track / 2), Size(x - r, track), CornerRadius(track / 2))
                // 圆钮：白底、一圈淡影，深色书页上也看得清。
                drawCircle(Color.Black.copy(alpha = 0.18f), r + 1.dp.toPx(), Offset(x, y + 1.dp.toPx()))
                drawCircle(if (palette.isDark) palette.text else Color.White, r, Offset(x, y))
            },
    )
}

/** 菜单里的“‹ 上一章”“下一章 ›”：强调色小字，到头了变灰。 */
@Composable
private fun ChapterStep(label: String, icon: ImageVector, before: Boolean, enabled: Boolean, palette: ReaderPalette, onClick: () -> Unit) {
    val color = if (enabled) palette.accent else palette.secondary.copy(alpha = 0.5f)
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(Radius.Medium))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (before) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(label, color = color, fontSize = TypeScale.Caption)
        if (!before) Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
    }
}
