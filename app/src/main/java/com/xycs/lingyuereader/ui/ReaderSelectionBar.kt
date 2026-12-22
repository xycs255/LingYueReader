package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.MarkColor
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Text

/**
 * 划选好以后的操作条，贴着选区：优先放在首行上方，放不下就放在末行（和把手）下方。
 * 选区的位置滚动时每帧都变，只在这里读，不带着整页重组。
 */
@Composable
internal fun SelectionActions(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    place: ReadingPlace,
    entry: BookEntry,
    tracker: SelectionTracker,
    selected: Highlight?,
    palette: ReaderPalette,
    insets: ReaderInsets,
    /** 审稿：操作条是“改、待改、AI 改、从这听”，平时那几样收在“⋯”里。 */
    reviewing: Boolean = false,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val textSelection by vm.words.selection.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    val bounds = selected?.takeIf { textSelection?.dragging == false }?.let(tracker::bounds)
    // 选区没了时操作条还留在原处淡出，不一下子消失。
    var lastBounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    if (bounds != null) lastBounds = bounds
    val barBounds = bounds ?: lastBounds
    if (barBounds != null) {
        SelectionBar(
            visible = bounds != null,
            palette = palette,
            review = textSelection?.takeIf { reviewing }?.let { sel ->
                ReviewBarActions(
                    onEdit = { vm.review.edit(sel) },
                    onNote = { vm.review.note(sel) },
                    onAi = { vm.review.askAi(sel) },
                    onListen = {
                        vm.words.clearSelection()
                        vm.voices.start(sel.chapterIndex, sel.start.block, sel.start.char)
                    },
                )
            },
            onLookup = (if (reviewing) vm.words::lookupPressed else vm.words::lookupSelection).takeIf { textSelection?.singleBlock == true },
            onAskAi = vm.words::askAi.takeIf { aiConfig.ready },
            // 划线：直接用黄色划上，不弹面板；要写批注、换颜色点“批注”。
            onHighlight = { vm.words.annotateSelection(MarkColor.YELLOW, "") },
            onAnnotate = {
                textSelection?.let { sel ->
                    if (sel.singleBlock) {
                        vm.words.clearSelection()
                        overlays.change { open(ReaderSheet.Paragraph(sel.chapterIndex, sel.start.block, sel.start.char..sel.end.char)) }
                    } else {
                        overlays.change { open(ReaderSheet.MultiNote) }
                    }
                }
            },
            onCopy = {
                vm.words.selectionText()?.let { copyText(context, it) }
                vm.words.clearSelection()
            },
            onCard = {
                vm.words.selectionText()?.let { text ->
                    val chapter = place.content.chapters[textSelection?.chapterIndex ?: place.chapterIndex]
                    overlays.change { open(ReaderSheet.Card(QuoteCardContent(text, entry.title, entry.author, chapter.title))) }
                }
                vm.words.clearSelection()
            },
            modifier = Modifier.layout { measurable, constraints ->
                val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val gap = with(density) { 10.dp.toPx() }
                // 起点的圆点在首行上方、终点的在末行下方，操作条让开它们。
                val handle = with(density) { HANDLE_DOT.toPx() }
                val minTop = with(density) { insets.top.toPx() }
                val maxBottom = constraints.maxHeight - with(density) { insets.bottom.toPx() }
                val above = barBounds.top - handle - gap - bar.height
                val below = barBounds.bottom + handle + gap
                val y = when {
                    above >= minTop -> above
                    below + bar.height <= maxBottom -> below
                    // 选区占满了整屏，就放在屏幕中间。
                    else -> (constraints.maxHeight - bar.height) / 2f
                }
                layout(constraints.maxWidth, constraints.maxHeight) {
                    bar.place((constraints.maxWidth - bar.width) / 2, y.roundToInt())
                }
            },
        )
    }
}

/** 划选后的操作条：视觉上是 38dp 胶囊，操作项仍保留 48dp 高的点击范围。 */
@Composable
private fun SelectionBar(
    visible: Boolean,
    palette: ReaderPalette,
    review: ReviewBarActions?,
    onLookup: (() -> Unit)?,
    onAskAi: (() -> Unit)?,
    onHighlight: () -> Unit,
    onAnnotate: () -> Unit,
    onCopy: () -> Unit,
    onCard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 选区收起时操作条还在淡出：留着刚才那几样，不在淡出的半路换掉。
    var shown by remember { mutableStateOf(review) }
    if (visible) shown = review
    // 第一次出现也要弹出来（AnimatedVisibility 初始可见时不做进场动画），所以从“不可见”开始。
    val state = remember { MutableTransitionState(false) }
    state.targetState = visible
    Box(modifier) {
        AnimatedVisibility(
            visibleState = state,
            enter = Effects.enter(scaleIn(Motion.standard(Motion.SHORT), initialScale = 0.96f) + fadeIn(Motion.standard(Motion.SHORT))),
            exit = Effects.exit(scaleOut(Motion.exit(), targetScale = 0.98f) + fadeOut(Motion.exit())),
        ) {
            // 每次划选都从审稿那几样开始，不留在“⋯”里。
            var more by remember { mutableStateOf(false) }
            val r = shown
            if (r != null && !more) ReviewBarRow(palette, r) { more = true }
            else SelectionBarRow(palette, onLookup, onAskAi, onHighlight, onAnnotate, onCopy, onCard)
        }
    }
}

@Composable
private fun SelectionBarRow(
    palette: ReaderPalette,
    onLookup: (() -> Unit)?,
    onAskAi: (() -> Unit)?,
    onHighlight: () -> Unit,
    onAnnotate: () -> Unit,
    onCopy: () -> Unit,
    onCard: () -> Unit,
) {
    Box(Modifier.height(48.dp).widthIn(max = 340.dp)) {
        Box(Modifier.matchParentSize().padding(vertical = 5.dp).clip(Radius.Full).background(palette.text))
        Row(
            Modifier.horizontalScroll(rememberScrollState()).height(48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        // 跨段落的选区不查词。
        // 开了 AI 助手才有“问 AI”。
        val actions = listOfNotNull(onLookup?.let { "查词" to it }, onAskAi?.let { "问 AI" to it }, "划线" to onHighlight, "批注" to onAnnotate, "复制" to onCopy, "卡片" to onCard)
        actions.forEachIndexed { i, (label, action) ->
            if (i > 0) Box(Modifier.width(0.5.dp).height(18.dp).background(palette.background.copy(alpha = 0.25f)))
            Text(
                label,
                color = palette.background,
                fontSize = TypeScale.Caption,
                fontWeight = if (i == 0) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier
                    .clip(Radius.Full)
                    .clickable(role = Role.Button, onClick = action)
                    .height(48.dp)
                    .padding(horizontal = 10.dp, vertical = 14.dp),
            )
        }
        }
    }
}
