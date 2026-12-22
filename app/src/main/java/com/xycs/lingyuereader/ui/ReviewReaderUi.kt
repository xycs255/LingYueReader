package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.ReviewBook
import com.xycs.lingyuereader.ReviewPanel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.TextSelection
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.tts.ReadAloudState
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.roundToInt
import com.xycs.lingyuereader.ui.glass.readerSurface

/*
 * 阅读页上的审稿：页眉、选字操作条、“记下了”、就地改、AI 改、听稿的面板。
 * 正文里的待改线和朱印在 ReviewSpotsUi.kt；开着哪一层由 ReviewModel.panel 定，叠放、返回、点一下的规矩在 [ReaderOverlayState]。
 */

/** 审稿的页眉有多高（不含状态栏）。 */
internal val REVIEW_HEADER = 60.dp

/** 听稿面板盖住页脚以上多高：翻页时这一块不排字。 */
internal val LISTEN_PANEL = 244.dp

/** 浮在页底的面板离屏幕两边、底下多远。 */
private val PANEL_SIDE = 12.dp
private val PANEL_BOTTOM = 28.dp

/** 页眉：左边章名，右边这一章还有几处待改，点了一处一处过。 */
@Composable
internal fun BoxScope.ReviewHeader(vm: AppViewModel, book: ReviewBook, place: ReadingPlace, settings: ReaderSettings, palette: ReaderPalette, insets: ReaderInsets) {
    val marks by vm.review.marks.collectAsStateWithLifecycle()
    val chapterId = book.chapterIds.getOrNull(place.chapterIndex)
    val todo = marks[book.workId].orEmpty().count { it.open && it.chapterId == chapterId }
    Row(
        Modifier
            .align(Alignment.TopCenter)
            .fillMaxWidth()
            // 滚动模式正文会滚到页眉底下，垫一层纸色；翻页模式不垫，免得盖住两侧的书口。
            .then(if (settings.pageMode == PageMode.SCROLL) Modifier.background(palette.background.copy(alpha = 0.94f)) else Modifier)
            .padding(top = insets.top - insets.header)
            .height(insets.header)
            .padding(start = 24.dp, end = 12.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(place.chapter.title, color = palette.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (todo > 0 && chapterId != null) Row(
            Modifier
                .heightIn(min = 44.dp)
                .clip(Radius.Full)
                .clickable(role = Role.Button) { vm.open(Screen.Review(book.workId, chapterId)) }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ReviewSealMark(palette.accent)
            Text("待改 $todo", color = palette.accent, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

private const val DONE = "改好了"

/** 改好一句后的提示，带“撤销”。 */
@Composable
internal fun ReviewUndoTip(vm: AppViewModel, snackbar: AppSnackbar) {
    val undo by vm.review.undo.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val tips = remember(snackbar) { UndoTips(snackbar) }
    LaunchedEffect(undo) {
        val step = undo ?: return@LaunchedEffect
        vm.review.undoShown()
        // 上一页改的那一句，提示可能还挂着：它的“撤销”已经撤不了了，先收起来。
        listOfNotNull(snackbar.newestSnackbarData(), snackbar.oldestSnackbarData()).filter { it.visuals.message == DONE }.forEach { it.dismiss() }
        tips.show(scope, DONE) { vm.review.undo(step) }
    }
}

/** 审稿时选字操作条上的几样。 */
internal class ReviewBarActions(val onEdit: () -> Unit, val onNote: () -> Unit, val onAi: () -> Unit, val onListen: () -> Unit)

/** 审稿的操作条：墨色胶囊，“改”最常用、加粗；“⋯”换成平时那一条（查词、划线、复制）。 */
@Composable
internal fun ReviewBarRow(palette: ReaderPalette, actions: ReviewBarActions, onMore: () -> Unit) {
    Box(Modifier.height(48.dp)) {
        Box(Modifier.matchParentSize().padding(vertical = 2.dp).clip(Radius.Full).background(palette.text))
        Row(Modifier.height(48.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("改" to actions.onEdit, "待改" to actions.onNote, "AI 改" to actions.onAi, "从这听" to actions.onListen, "⋯" to onMore).forEachIndexed { i, (label, action) ->
                if (i > 0) Box(Modifier.width(Spacing.Hairline).height(18.dp).background(palette.background.copy(alpha = 0.25f)))
                Box(
                    Modifier
                        .height(48.dp)
                        .sizeIn(minWidth = 44.dp)
                        .clip(Radius.Full)
                        .clickable(role = Role.Button, onClick = action)
                        .then(if (label == "⋯") Modifier.semantics { contentDescription = "查词、划线、复制" } else Modifier)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, color = palette.background, fontSize = TypeScale.Body, fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                }
            }
        }
    }
}

/** “记下了”、就地改、AI 改：同时只有一层。 */
@Composable
internal fun BoxScope.ReviewLayer(vm: AppViewModel, place: ReadingPlace, tracker: SelectionTracker, palette: ReaderPalette, styles: ReaderStyles, insets: ReaderInsets) {
    val panel by vm.review.panel.collectAsStateWithLifecycle()
    ProvideGroupedColorsValue(remember(palette) { reviewColors(palette) }) {
        when (val p = panel?.takeIf { it.place != null }) {
            is ReviewPanel.Edit -> EditInPlace(vm, p, tracker, palette, styles, insets)
            is ReviewPanel.Ai -> AiInPlace(vm, p, place, tracker, palette, styles, insets)
            else -> {}
        }
        NotedSheet(vm, panel as? ReviewPanel.Noted, palette)
    }
}

/** 审稿的面板浅色时和书页一个纸色，靠描边分出来，里面的小块才用浅纸；深色时比书页亮一档。 */
private fun ReaderPalette.sheet() = if (isDark) this else copy(bar = background)

private fun reviewColors(palette: ReaderPalette) = readerGroupedColors(palette, palette.accent).let { if (palette.isDark) it else it.copy(fill = palette.bar) }

/** 浮在页底的面板底子：离边 12dp、圆角 20dp；键盘升起时停在键盘上面。 */
@Composable
private fun Modifier.floatingPanel(palette: ReaderPalette): Modifier = this
    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
    .padding(start = PANEL_SIDE, end = PANEL_SIDE, bottom = PANEL_BOTTOM)
    .widthIn(max = 480.dp)
    .fillMaxWidth()
    .readerSurface(RoundedCornerShape(Radius.XLarge), palette.sheet())

@Composable
private fun BoxScope.NotedSheet(vm: AppViewModel, panel: ReviewPanel.Noted?, palette: ReaderPalette) {
    val marks by vm.review.marks.collectAsStateWithLifecycle()
    fun markOf(p: ReviewPanel.Noted?): ReviewMark? = p?.let { marks[it.workId]?.firstOrNull { m -> m.id == p.markId } }
    val mark = markOf(panel)
    // 收起时留着刚才那一处，不在淡出的半路变空。
    var last by remember { mutableStateOf<Pair<ReviewPanel.Noted, ReviewMark>?>(null) }
    if (panel != null && mark != null) last = panel to mark
    AnimatedVisibility(
        visible = panel != null && mark != null,
        enter = Effects.enter(slideInVertically(Motion.emphasized(Motion.MEDIUM)) { it / 2 } + fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        val (p, m) = last ?: return@AnimatedVisibility
        NotedCard(vm, p, m, Modifier.floatingPanel(palette))
    }
}

/** 记下的一处：哪儿不对（不选也行）、写一句给自己。刚记的能撤销；点开以前记的，能改、让 AI 改、不改了。 */
@Composable
private fun NotedCard(vm: AppViewModel, panel: ReviewPanel.Noted, mark: ReviewMark, modifier: Modifier) {
    val c = LocalGroupedColors.current
    val focus = LocalFocusManager.current
    var note by remember(mark.id) { mutableStateOf(mark.note) }
    val latest by rememberUpdatedState(note)
    // 停下手就存，收起来时把最后几个字也存上。
    LaunchedEffect(mark.id, note) {
        delay(NOTE_SAVE_MS)
        if (note.trim() != mark.note) vm.review.setNote(panel.workId, mark.id, note)
    }
    DisposableEffect(mark.id) {
        onDispose { vm.review.mark(panel.workId, mark.id)?.let { if (latest.trim() != it.note) vm.review.setNote(panel.workId, it.id, latest) } }
    }
    fun fix(byAi: Boolean) {
        vm.review.setNote(panel.workId, mark.id, note)
        vm.review.fix(panel.workId, mark.id, byAi, panel.place)
    }
    Column(modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (panel.fresh) "记下了" else "待改", color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Text("哪儿不对？不选也行", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
            ReviewTextButton(if (panel.fresh) "撤销" else "不改了", c.tint) { vm.review.drop(panel.workId, mark.id) }
        }
        ReviewReasons(mark.reasons.toSet(), { vm.review.toggleReason(panel.workId, mark.id, it) }, Modifier.padding(top = 6.dp))
        GroupedTextField(
            note,
            { note = it },
            Modifier.fillMaxWidth().padding(top = 10.dp),
            label = "或者写一句给自己",
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
        )
        if (!panel.fresh) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("改这句", { fix(byAi = false) }, Modifier.weight(1f))
            OutlineButton("AI 改", { fix(byAi = true) }, Modifier.weight(1f))
        }
    }
}

/** 备注停下手这么久就存。 */
private const val NOTE_SAVE_MS = 500L

private fun TextSelection.highlight() = Highlight(chapterIndex, start.block, start.char, end.block, end.char, handles = false)

/** 这一句所在的整段（跨段的是几段）。 */
private fun TextSelection.paragraph() = Highlight(chapterIndex, start.block, 0, end.block, Int.MAX_VALUE, handles = false)

/**
 * 贴着正文里那一句放：顶对着 [bounds] 的顶（在排版时读，滚动时跟着走），夹在 [top] 和 [bottom]（离底多高）之间；
 * 那一句不在屏幕上、竖排没有登记位置时放在最上面。
 */
private fun Modifier.atSentence(bounds: () -> Rect?, rise: Dp, top: Dp, bottom: () -> Int): Modifier = layout { measurable, constraints ->
    val minY = top.roundToPx()
    val room = (constraints.maxHeight - minY - bottom()).coerceAtLeast(0)
    val box = measurable.measure(constraints.copy(minHeight = 0, maxHeight = room))
    layout(constraints.maxWidth, constraints.maxHeight) {
        val wanted = bounds()?.let { it.top.roundToInt() - rise.roundToPx() } ?: minY
        box.place((constraints.maxWidth - box.width) / 2, wanted.coerceIn(minY, minY + room - box.height))
    }
}

/** 就地改：周围的字淡下去，这一句换成能打字的框，工具条贴着键盘。周围淡掉的地方点了不动，免得丢了改到一半的字。 */
@Composable
private fun BoxScope.EditInPlace(vm: AppViewModel, panel: ReviewPanel.Edit, tracker: SelectionTracker, palette: ReaderPalette, styles: ReaderStyles, insets: ReaderInsets) {
    val c = LocalGroupedColors.current
    val line = panel.line
    val draft = rememberLineDraft("${line.chapterId}:${line.range.first}:${line.text}", line.text)
    val density = LocalDensity.current
    var bar by remember { mutableIntStateOf(0) }
    val at = remember(panel.place) { panel.place?.highlight() }
    Box(Modifier.matchParentSize().background(palette.background.copy(alpha = 0.5f)).pointerInput(Unit) { detectTapGestures { } })
    ReviewLineEditor(
        draft, line.text, styles.para.copy(textAlign = TextAlign.Start),
        Modifier
            .atSentence({ at?.let(tracker::bounds) }, rise = 8.dp, top = insets.top) { bar + with(density) { 8.dp.roundToPx() } }
            // 两边比正文各宽 10dp，框里的字正好和书页上的字对齐。
            .padding(horizontal = (styles.horizontalPadding - 10.dp).coerceAtLeast(6.dp))
            .verticalScroll(rememberScrollState()),
    )
    Column(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .onSizeChanged { bar = it.height }
            .background(c.background)
            .hairlineTop(c.separator)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
    ) {
        ReviewEditBar(
            changed = draft.value.text != line.text,
            onCancel = vm.review::close,
            onReset = { draft.reset(line.text) },
            onAi = { vm.review.askAi(line, panel.place) },
            onDone = { vm.review.apply(line, draft.value.text, byAi = false) },
        )
    }
}

/** AI 改：改前改后叠着写在原处那一段上，页底说为什么。 */
@Composable
private fun BoxScope.AiInPlace(vm: AppViewModel, panel: ReviewPanel.Ai, place: ReadingPlace, tracker: SelectionTracker, palette: ReaderPalette, styles: ReaderStyles, insets: ReaderInsets) {
    val at = panel.place ?: return
    val c = LocalGroupedColors.current
    val density = LocalDensity.current
    var sheet by remember { mutableIntStateOf(0) }
    val text = panel.text
    if (text != null) {
        val shown = remember(panel, place.content, c) {
            val blocks = place.content.chapters.getOrNull(at.chapterIndex)?.blocks
            val before = blocks?.getOrNull(at.start.block)?.displayText.orEmpty().take(at.start.char)
            val after = blocks?.getOrNull(at.end.block)?.displayText.orEmpty().drop(at.end.char + 1)
            val opening = blocks?.getOrNull(at.start.block)
            buildAnnotatedString {
                // 和书页上一样空两格（前面截掉了的不空）。
                if (opening != null && before.length <= AROUND) append("　".repeat(indentOf(opening)))
                append(nearEnd(before))
                append(reviewDiff(panel.line.text, text, c.secondary, c.tint))
                append(nearStart(after))
            }
        }
        val paragraph = remember(at) { at.paragraph() }
        // 改前改后叠着写比原来长，会盖住下一段的头几行：周围淡下去，看得出它是浮在上面的。
        Box(Modifier.matchParentSize().background(palette.background.copy(alpha = 0.5f)))
        Text(
            shown,
            style = styles.para.copy(textAlign = TextAlign.Start),
            modifier = Modifier
                .atSentence({ tracker.bounds(paragraph) }, rise = 4.dp, top = insets.top) { sheet + with(density) { 8.dp.roundToPx() } }
                .padding(horizontal = (styles.horizontalPadding - 8.dp).coerceAtLeast(6.dp))
                .clip(RoundedCornerShape(Radius.Medium))
                .background(palette.bar)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
    ReviewAiCard(
        panel,
        onAgain = { vm.review.askAi(panel.line, at, panel.seen) },
        onAccept = { vm.review.apply(panel.line, it, byAi = true) },
        onMine = { vm.review.editInstead(panel) },
        onDrop = vm.review::close,
        modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { sheet = it.height }.floatingPanel(palette).padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
    )
}

/** 段落很长时，改的那句前后各只留这么多字，不把它挤到看不见的地方。 */
private const val AROUND = 100

private fun nearEnd(before: String) = if (before.length <= AROUND) before else "……" + before.takeLast(AROUND)

private fun nearStart(after: String) = if (after.length <= AROUND) after else after.take(AROUND) + "……"

/** 听稿时页底的面板：最大的一块是“记一处”，不看也按得到。 */
@Composable
internal fun ReviewListenPanel(state: ReadAloudState, palette: ReaderPalette, onSettings: () -> Unit) {
    val colors = remember(palette) { reviewColors(palette) }
    ProvideGroupedColorsValue(colors) {
        val c = LocalGroupedColors.current
        Column(
            Modifier
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(start = PANEL_SIDE, end = PANEL_SIDE, bottom = PANEL_BOTTOM)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .readerSurface(RoundedCornerShape(Radius.XLarge), palette.sheet())
                .padding(16.dp),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 96.dp)
                    .clip(RoundedCornerShape(Radius.Large))
                    .background(c.tint)
                    .clickable(role = Role.Button, onClick = ReadAloud::note)
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("记一处", color = c.onTint, fontSize = TypeScale.Title, lineHeight = TypeScale.TitleLine, fontWeight = FontWeight.Bold)
                Text("耳机按两下也行", color = c.onTint, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
            Row(Modifier.padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val last = state.lastNoted
                Text(
                    state.error ?: last?.let { "刚记：${it.trim()}" } ?: "听着不对的那句，按一下就记住",
                    color = if (state.error != null) c.destructive else c.secondary,
                    fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (last != null && state.error == null) ReviewTextButton("撤销", c.tint, onClick = ReadAloud::undoNote)
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                ReviewTextButton("%.1f 倍".format(state.rate), c.secondary, Modifier.sizeIn(minWidth = 64.dp, minHeight = 48.dp).semantics { contentDescription = "语速 %.1f 倍，打开听书设置".format(state.rate) }, onClick = onSettings)
                RoundIcon(LingYueIcons.SkipBack, "上一句", c.label, onClick = ReadAloud::previousSentence)
                Box(
                    Modifier.size(56.dp).clip(CircleShape).background(c.ink)
                        .clickable(role = Role.Button, onClick = ReadAloud::toggle)
                        .semantics { contentDescription = if (state.playing) "暂停听稿" else "继续听稿" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (state.playing) LingYueIcons.Pause else LingYueIcons.Play, contentDescription = null, tint = c.onInk, modifier = Modifier.size(24.dp))
                }
                RoundIcon(LingYueIcons.SkipForward, "下一句", c.label, onClick = ReadAloud::nextSentence)
                ReviewTextButton("停下", c.secondary, Modifier.sizeIn(minWidth = 64.dp, minHeight = 48.dp), onClick = ReadAloud::stop)
            }
        }
    }
}

@Composable
private fun RoundIcon(icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
    }
}
