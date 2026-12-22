package com.xycs.lingyuereader.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReadingStats
import com.xycs.lingyuereader.ui.glass.readerSurface
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text

/** 自动滚动的速度范围（每分钟几行）。 */
internal const val AUTO_MIN_LINES = 4f
internal const val AUTO_MAX_LINES = 80f

/** 按个人阅读速度（字/分钟）和每行大约几个字，估算每分钟几行。 */
internal fun autoScrollLinesFor(charsPerMinute: Int, charsPerLine: Float): Float =
    (charsPerMinute / charsPerLine.coerceAtLeast(1f)).coerceIn(AUTO_MIN_LINES, AUTO_MAX_LINES)

/** 翻页模式下，一页 [linesPerPage] 行、每分钟 [lines] 行时，每页停留的毫秒数。 */
internal fun autoPageMillis(linesPerPage: Float, lines: Float): Long =
    (linesPerPage / lines.coerceAtLeast(AUTO_MIN_LINES) * 60_000).toLong().coerceAtLeast(1_000)

/** 自动滚动每分钟几行：自己调过的用调的，没调过按个人阅读速度估。 */
@Composable
internal fun autoScrollLines(vm: AppViewModel, settings: ReaderSettings): Float {
    val readingStats by vm.stats.days.collectAsStateWithLifecycle()
    return settings.autoScrollLines.takeIf { it > 0f }
        ?: autoScrollLinesFor(ReadingStats.charsPerMinute(readingStats), charsPerLine = 16f)
}

/**
 * 自动滚动：滚动模式按“每分钟几行”匀速滚，翻页模式按同样的速度定时翻页；
 * 菜单、面板、划选打开时暂停（见 [ReaderOverlayState.autoRuns]）；过了章末接着是下一章，书末停下。
 */
@Composable
internal fun RunAutoScroll(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    place: ReadingPlace,
    settings: ReaderSettings,
    autoLines: Float,
    tracker: SelectionTracker,
    turner: Turner,
) {
    val textSelection by vm.words.selection.collectAsStateWithLifecycle()
    val linePx = with(LocalDensity.current) { (settings.fontSize * settings.lineHeight).sp.toPx() }
    // 滚动模式滚过章界不停顿，不跟着眼前的章重来；翻页模式翻进下一章重新计时。
    val chapterIndex = if (settings.pageMode == PageMode.SCROLL) null else place.chapterIndex
    val lastChapter = place.content.chapters.lastIndex
    val autoActive = overlays.state.autoRuns(selecting = textSelection != null, review = vm.review.panel.collectAsStateWithLifecycle().value != null)
    LaunchedEffect(autoActive, autoLines, settings.pageMode, chapterIndex) {
        if (!autoActive) return@LaunchedEffect
        if (settings.pageMode == PageMode.SCROLL) {
            val pxPerMs = linePx * autoLines / 60_000f
            var last = 0L
            while (true) {
                val now = withFrameMillis { it }
                val dt = if (last == 0L) 0L else (now - last).coerceAtMost(100)
                last = now
                if (dt == 0L) continue
                val want = pxPerMs * dt
                // 跳到别处后新的列表还没登记，等下一帧。
                val feed = turner.feed ?: continue
                val got = feed.listState.scrollBy(want)
                // 到了全书末尾就停；只是下一章还没读好接上来，等它。
                if (got < want * 0.5f && feed.atBookEnd) {
                    overlays.change { stopAutoScroll() }
                    break
                }
            }
        } else {
            val height = tracker.root?.size?.height?.toFloat() ?: 0f
            // 页面上下各留了一点边距，按八成五的高度估算一页几行。
            val linesPerPage = (height * 0.85f / linePx).coerceAtLeast(3f)
            while (true) {
                delay(autoPageMillis(linesPerPage, autoLines))
                if (place.pos.chapter >= lastChapter && place.pos.fraction >= 0.999f) {
                    overlays.change { stopAutoScroll() }
                    break
                }
                turner.turn?.invoke(true)
            }
        }
    }
}

/** 自动滚动时的控制条：暂停/继续、减速、加速、停止。 */
@Composable
internal fun AutoScrollBar(
    lines: Float,
    paused: Boolean,
    paged: Boolean,
    palette: ReaderPalette,
    onToggle: () -> Unit,
    onSpeed: (Float) -> Unit,
    onStop: () -> Unit,
) {
    Row(
        Modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, bottom = 36.dp)
            .fillMaxWidth()
            .readerSurface(RoundedCornerShape(Radius.XLarge), palette)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onToggle) {
            Icon(if (paused) LingYueIcons.Play else LingYueIcons.Pause, contentDescription = if (paused) "继续自动滚动" else "暂停自动滚动", tint = palette.accent)
        }
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text(if (paused) "已暂停" else if (paged) "自动翻页" else "自动滚动", color = palette.text, fontSize = TypeScale.Caption)
            Text("每分钟 ${lines.toInt()} 行 · 点正文暂停", color = palette.secondary, fontSize = TypeScale.Micro)
        }
        IconButton(onClick = { onSpeed((lines - 2f).coerceAtLeast(AUTO_MIN_LINES)) }) {
            Icon(LingYueIcons.Remove, contentDescription = "慢一点", tint = palette.text)
        }
        IconButton(onClick = { onSpeed((lines + 2f).coerceAtMost(AUTO_MAX_LINES)) }) {
            Icon(LingYueIcons.Add, contentDescription = "快一点", tint = palette.text)
        }
        IconButton(onClick = onStop) {
            Icon(LingYueIcons.Close, contentDescription = "停止自动滚动", tint = palette.text)
        }
    }
}
