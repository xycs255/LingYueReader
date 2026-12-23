package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.WritingDesk
import com.xycs.lingyuereader.DeskChecks
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.placeCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.CrashLog
import com.xycs.lingyuereader.ExportFormat
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.ReviewMarks
import com.xycs.lingyuereader.data.ReviewSpot
import com.xycs.lingyuereader.data.ReviewText
import com.xycs.lingyuereader.data.StoryPulse
import com.xycs.lingyuereader.data.ChapterMove
import com.xycs.lingyuereader.data.ChapterRefs
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.CheckRule
import com.xycs.lingyuereader.data.CheckRules
import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.FormatKind
import com.xycs.lingyuereader.data.FormatResult
import com.xycs.lingyuereader.data.FormatSettings
import com.xycs.lingyuereader.data.TextFormat
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.RuleReport
import com.xycs.lingyuereader.data.RuleSet
import com.xycs.lingyuereader.data.Snapshot
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.WordCount
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.WritingStats
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.PaperMenu
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.SnackbarResult
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.time.LocalDate
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.snap
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import com.xycs.lingyuereader.data.RuleHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 每天码字目标的选项。 */
private val GOALS = listOf(0, 1000, 2000, 3000, 4000, 6000, 8000, 10000)


/** 目标、今天写了多少这些要对得上的数：不缩成“万”。 */
internal fun exactWords(n: Int): String = "%,d 字".format(n)

/** “刚刚”“5 分钟前”“昨天 21:30”“10月3日”。 */
internal fun whenLabel(at: Long, now: Long = System.currentTimeMillis()): String {
    val minutes = (now - at) / 60_000
    val zone = java.time.ZoneId.systemDefault()
    val then = java.time.Instant.ofEpochMilli(at).atZone(zone)
    val today = LocalDate.now(zone)
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        then.toLocalDate() == today -> "今天 %02d:%02d".format(then.hour, then.minute)
        then.toLocalDate() == today.minusDays(1) -> "昨天 %02d:%02d".format(then.hour, then.minute)
        then.year == today.year -> "${then.monthValue}月${then.dayOfMonth}日"
        else -> "${then.year}年${then.monthValue}月${then.dayOfMonth}日"
    }
}

/**
 * 带“撤销”的提示，同一时间只留最新的一条：新的出来前先关掉旧的（连拖两次时，点到的“撤销”总是撤最近这一次；
 * 旧提示排在前面时点它撤的是上一次，目录已经变了会被拒绝）。旧的关掉就算没点撤销。
 */
internal class UndoTips(private val host: AppSnackbar) {
    private var job: Job? = null
    private var shown: String? = null

    fun show(scope: CoroutineScope, message: String, onUndo: () -> Unit) {
        val old = job
        val oldMessage = shown
        shown = message
        job = scope.launch {
            if (old != null && old.isActive) {
                // 旧的已经显示出来了：关掉；还在排队：停下它，不再显示。
                listOf(host.newestSnackbarData(), host.oldestSnackbarData()).firstOrNull { it?.visuals?.message == oldMessage }?.dismiss()
                old.cancelAndJoin()
            }
            if (host.showSnackbar(message, actionLabel = "撤销") == SnackbarResult.ActionPerformed) onUndo()
        }
    }
}

/**
 * 移动后的提示：说移到了目录第几个。固定了细纲章号时章号不跟着目录变（账本、设定包仍按原来的章号），
 * 说“目录第 N 个”，并说这一章按设定仍是第几章，免得作者以为章号变了。
 */
internal fun moveTip(move: ChapterMove): String {
    if (move.pinned.isEmpty()) return "已把《${move.title}》移到第 ${move.position} 章"
    val kept = move.pinned[move.chapterId]?.let { ChapterRefs.number(it) ?: it.toIntOrNull() }
    val self = if (kept != null) "，章号仍按第 $kept 章" else ""
    return "已把《${move.title}》移到目录第 ${move.position} 个$self（${move.pinned.size} 章固定了细纲章号）"
}


/**
 * 首页的“写作”：今天写了多少和近 14 天的柱状图、每天的目标，接着写最近改过的那一章，下面是作品列表。
 */
@Composable
fun WritingHomeScreen(vm: AppViewModel) {
    val works by vm.writing.works.collectAsStateWithLifecycle()
    val stats by vm.writing.stats.collectAsStateWithLifecycle()
    val loaded by vm.writing.loaded.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    val today = LocalDate.now()
    // 新建作品走开书向导（第一步里也能直接建一部空白作品）。
    val create = { vm.newBook.start(); vm.open(Screen.NewBook) }
    // 接着写：最近改过的那部作品里最近改过的一章，一键回到编辑器，或者去作品页。
    val recent = works.maxByOrNull { it.updatedAt }
    val recentChapter = recent?.chapters?.maxByOrNull { it.updatedAt }
    // 那一章最后写的几个字：正文在另外的文件里，章节改过（时间变了）才重新读，读好之前留着原来的；换了一章，读好之前先空着。
    // 记在页面上：卡片滚出屏幕再回来、换标签再回来，格子里的字都还在。
    var tail by rememberSaveable { mutableStateOf<String?>(null) }
    var tailOf by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(recent?.id, recentChapter?.id, recentChapter?.updatedAt) {
        if (recent != null && recentChapter != null) {
            vm.writing.tail(recent.id, recentChapter.id, PAPER_TAIL)?.let {
                tail = it
                tailOf = recentChapter.id
            }
        }
    }

    ProvideGroupedColors {
        val c = LocalGroupedColors.current
        PaperScaffold(
            containerColor = c.background,
            topBar = {
                PageTopBar(
                    title = "写作",
                    summary = homeSummary(works.size, stats.streak(today), stats.goal > 0),
                    actions = { BarIconButton(LingYueIcons.Add, "新建作品", create) },
                )
            },
            snackbar = snackbar,
        ) { padding ->
            LazyColumn(
                Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + LocalTabBarInset.current + 24.dp),
                overscrollEffect = null,
            ) {
                item(key = "today") {
                    TodayWords(stats, today)
                    PlainSection {
                        row {
                            PickerRow("每天写", GOALS.map { it to if (it == 0) "不设目标" else exactWords(it) }, stats.goal) { vm.writing.setGoal(it) }
                        }
                    }
                    // 行的下边本来就空着一截，往上挪一点，看得出是说上面这一行的。
                    Text(
                        "按净增算，删掉的字会扣掉；不算空白，标点算字",
                        color = c.secondary,
                        fontSize = TypeScale.Footnote,
                        lineHeight = TypeScale.FootnoteLine,
                        modifier = Modifier.offset(y = (-8).dp).padding(horizontal = Spacing.Page).padding(bottom = 10.dp),
                    )
                }
                if (recent != null && recentChapter != null) {
                    item(key = "resume") {
                        ResumeWritingCard(
                            recent, recentChapter, tail.takeIf { tailOf == recentChapter.id },
                            onOpen = { vm.open(Screen.Editor(recent.id, recentChapter.id)) },
                            onWork = { vm.open(Screen.Work(recent.id)) },
                            modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()),
                        )
                    }
                }
                if (loaded && works.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(
                            LingYueIcons.Write,
                            "还没有作品",
                            "新建一部作品，按卷和章来写。写好的章节可以像读者一样读一遍、听一遍，不对的地方随手记下，也能导出成 TXT 或 EPUB。",
                            modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()),
                            action = "新建作品" to create,
                        )
                    }
                } else if (works.isNotEmpty()) {
                    // 一部作品一格：新建、删除时其余的平滑让位，新的淡入。
                    item(key = "worksHeader") { PageHeading("作品", Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) }
                    items(works, key = { it.id }, contentType = { "work" }) { w ->
                        Column(Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) {
                            if (w !== works.first()) Hairline(Modifier.padding(horizontal = Spacing.Page))
                            WorkRow(w) { vm.open(Screen.Work(w.id)) }
                        }
                    }
                }
            }
        }
    }
}

/** 顶栏标题下面那行：几部作品，连续写了（设了目标时是连续达标）几天；都没有时不写。 */
internal fun homeSummary(works: Int, streak: Int, goal: Boolean): String? = listOfNotNull(
    if (works > 0) "$works 部作品" else null,
    if (streak > 0) (if (goal) "连续达标 $streak 天" else "连续写了 $streak 天") else null,
).joinToString("　").ifEmpty { null }

/** 图上画几天。 */
private const val CHART_DAYS = 14

/** 今天写了多少，右边近 14 天的柱状图，下面一行小字。没设目标、14 天里也没写过时只有数字。 */
@Composable
private fun TodayWords(stats: WritingStats, today: LocalDate) {
    val c = LocalGroupedColors.current
    val days = stats.recent(today, CHART_DAYS)
    val written = days.last()
    val goal = stats.goal
    // 一根柱子也没有就不画图。
    val chart = dayBarsTop(days, goal) > 0
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page)) {
        BesideOrBelow {
            Column {
                Text("今天", fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, color = c.secondary)
                Row {
                    // 今天写了多少：宋体的大数字，整页只有这一个数是大的。
                    Text("%,d".format(written), color = c.label, style = TypeScale.display, maxLines = 1, modifier = Modifier.alignByBaseline())
                    Text(
                        if (goal > 0) " / ${exactWords(goal)}" else " 字",
                        color = c.secondary,
                        fontSize = TypeScale.Caption,
                        lineHeight = TypeScale.CaptionLine,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 2.dp).alignByBaseline(),
                    )
                }
            }
            if (chart) DayBars(days, goal, "近 $CHART_DAYS 天每天写的字数，今天 ${exactWords(written)}" + if (goal > 0) "，目标 ${exactWords(goal)}" else "")
        }
        if (chart || goal > 0) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                val note = @Composable { text: String, modifier: Modifier ->
                    Text(text, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, modifier = modifier)
                }
                note(if (goal == 0) "" else if (written >= goal) "今天的目标完成了" else "还差 ${exactWords(goal - written)}", Modifier.weight(1f).padding(end = 12.dp))
                if (chart) note("近 $CHART_DAYS 天" + if (goal > 0) "，虚线是目标" else "", Modifier)
            }
        }
    }
}

/**
 * 两块并排，底边对齐：头一块要多宽给多宽，剩下的都给后一块；剩得太窄（字号调大了、数字很长）时后一块换到下面，占整宽。
 */
@Composable
private fun BesideOrBelow(content: @Composable () -> Unit) {
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val gap = 18.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val first = measurables[0].measure(loose)
        val rest = constraints.maxWidth - first.width - gap
        val beside = rest >= 100.dp.roundToPx()
        val second = measurables.getOrNull(1)?.measure(loose.copy(maxWidth = if (beside) rest else constraints.maxWidth))
        val height = if (second == null) first.height else if (beside) maxOf(first.height, second.height) else first.height + 8.dp.roundToPx() + second.height
        layout(constraints.maxWidth, height) {
            first.placeRelative(0, if (beside) height - first.height else 0)
            second?.placeRelative(constraints.maxWidth - second.width, height - second.height)
        }
    }
}

/**
 * 写作首页的“接着写”：浅纸卡片，章名下面是一张稿纸（[ManuscriptPaper]），写着这一章最后几个字，接着哪里写一眼看得到。
 * 两个按钮：墨色的“打开本章”（一页唯一的主按钮）、描边的“作品页”。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ResumeWritingCard(work: Work, chapter: WorkChapter, tail: String?, onOpen: () -> Unit, onWork: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Column(
        modifier
            .padding(horizontal = Spacing.Page)
            .padding(bottom = 14.dp)
            .fillMaxWidth()
            .cardSurface(c)
            .padding(Spacing.Card),
    ) {
        Row(Modifier.fillMaxWidth()) {
            Text("接着写 · 《${work.title}》", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).alignByBaseline())
            Text("${chapter.status.label}　${wordsText(chapter.words)}", color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1,
                modifier = Modifier.padding(start = 12.dp).alignByBaseline())
        }
        Text(chapter.title, color = c.label, style = TypeScale.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
        ManuscriptPaper(tail)
        FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("打开本章", onOpen, fill = false)
            OutlineButton("作品页", onWork, fill = false)
        }
    }
}

/** 写作首页的一部作品：小封面，右边书名、几章多少字什么时候改的、一章一条的竖条、各状态几章。整行点进作品页。 */
@Composable
private fun WorkRow(work: Work, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val chapters = work.chapters
    val note = @Composable { text: String ->
        Text(text, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
    }
    CompositionLocalProvider(LocalRowInset provides Spacing.Page) {
        GroupedRow(onClick = onClick) {
            BookCover(work.title, work.author, Modifier.align(Alignment.Top).padding(vertical = 6.dp).width(60.dp), compact = true)
            Column(Modifier.align(Alignment.Top).weight(1f).padding(start = 16.dp, top = 6.dp, bottom = 6.dp)) {
                Text(work.title, color = c.label, style = TypeScale.title, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, maxLines = 2, overflow = TextOverflow.Ellipsis)
                note("${chapters.size} 章 · ${wordsText(work.words)} · ${whenLabel(work.updatedAt)}编辑")
                if (chapters.isNotEmpty()) {
                    ChapterStrip(chapters, Modifier.padding(top = 8.dp, bottom = 6.dp))
                    note(statusCounts(chapters))
                }
            }
        }
    }
}

/** 改作品信息：书名、笔名、简介。新建作品走开书向导（ui/WritingOpenBookUi.kt）。 */
@Composable
private fun WorkInfoDialog(
    title: String,
    initial: Work,
    confirm: String,
    withSynopsis: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (title: String, author: String, synopsis: String) -> Unit,
) {
    var name by remember { mutableStateOf(initial.title) }
    var author by remember { mutableStateOf(initial.author) }
    var synopsis by remember { mutableStateOf(initial.synopsis) }
    GlassDialog(show = true, title = title, onDismissRequest = onDismiss) {
        GroupedTextField(value = name, onValueChange = { name = it }, label = "书名", singleLine = true, modifier = Modifier.fillMaxWidth())
        GroupedTextField(value = author, onValueChange = { author = it }, label = "笔名（可不填）", singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
        if (withSynopsis) {
            GroupedTextField(
                value = synopsis,
                onValueChange = { synopsis = it },
                label = "简介",
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 96.dp, max = 200.dp),
            )
        }
        DialogButtons(onDismiss = onDismiss, onConfirm = { onConfirm(name, author, synopsis) }, confirmText = confirm, confirmEnabled = name.isNotBlank())
    }
}

/** 返回按钮。 */
@Composable
private fun BackButton(vm: AppViewModel) {
    IconButton(onClick = { vm.back() }, modifier = Modifier.padding(start = 12.dp)) {
        Icon(LingYueIcons.Back, contentDescription = "返回")
    }
}

/** 书封区里大书名的下边离顶上多远（一行大字）：滚过这么多，书名淡进顶栏。 */
private val HEAD_TITLE = 44.dp

/**
 * 一部作品：顶上是书封区（底色兑一点封面的颜色，见 [WritingWorkOverview]），下面继续写、几个入口、全书的竖条图、审稿，
 * 再下面是章纲：按卷列出各章（点开写，长按弹出菜单：改名、交接卡、挪位置、删除）。右上角菜单里导出、加卷、改信息、删除。
 *
 * 章节一章一行懒加载（长篇几百章也不卡）；新建、删除、挪动时其余的平滑让位，新的淡入、删掉的淡出。
 */
@Composable
fun WorkScreen(vm: AppViewModel, workId: String) {
    val here = LocalPageId.current
    val works by vm.writing.works.collectAsStateWithLifecycle()
    val loaded by vm.writing.loaded.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val work = works.firstOrNull { it.id == workId }
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    val assist = assists[workId]
    val packs by vm.writing.packs.collectAsStateWithLifecycle()
    val pack = packs[workId]
    LaunchedEffect(workId) {
        // 先补账本的章 id（每部作品这次启动只补一次），再读各项。
        vm.writing.openWork(workId)
        vm.writingAi.loadAssist(workId)
        vm.writing.loadPack(workId)
        vm.writing.loadChanges(workId)
        vm.writing.loadLedger(workId)
    }
    val ledgers by vm.writing.ledgers.collectAsStateWithLifecycle()
    // 故事账本卡片上的伏笔提醒：账本和设定包伏笔表合起来算（没导入账本的也算），设定包、账本变了重算。账本还没读出来时不算。
    var promises by remember { mutableStateOf<PromiseCounts?>(null) }
    LaunchedEffect(workId, pack, ledgers[workId]) {
        val ledger = ledgers[workId] ?: return@LaunchedEffect
        promises = try {
            val (legacy, latest) = vm.writing.foreshadows(workId)
            promiseCounts(mergeWritingForeshadows(legacy, ledger), latest)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            com.xycs.lingyuereader.CrashLog.caught(e)
            null
        }
    }
    val review = rememberReviewOverview(vm, work)
    val snackbar = rememberAppMessages(vm)
    var menu by remember { mutableStateOf(false) }
    var editingInfo by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var addingVolume by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    // 长按哪一章 / 点了哪一卷弹出菜单；菜单里选了改名、删除再弹对话框。
    var chapterMenu by remember { mutableStateOf<String?>(null) }
    var volumeMenu by remember { mutableStateOf<String?>(null) }
    // 全书竖条图长按弹出的菜单（和章纲长按同一份菜单，弹在那一条上）。
    var mapMenu by remember { mutableStateOf<String?>(null) }
    // 章纲（写作模式 v2，占了原来规划树的位置）：各章一行，要点、状态点、挂的伏笔；“接下来 10 章”的面板；展开改要点的那一章。
    val outlineAll by vm.outlinePage.rows.collectAsStateWithLifecycle()
    val nexts by vm.outlinePage.next.collectAsStateWithLifecycle()
    val records by vm.desk.records.collectAsStateWithLifecycle()
    val outlineRows = outlineAll[workId]
    val outlineById = remember(outlineRows) { outlineRows.orEmpty().associateBy { it.chapterId } }
    var expandedPoints by rememberSaveable(workId) { mutableStateOf<String?>(null) }
    var inspect by remember { mutableStateOf<String?>(null) }
    // 交接卡面板（章菜单里的“交接卡”）、“移到别卷”选卷。
    var handoff by remember { mutableStateOf<com.xycs.lingyuereader.data.HandoffEdit?>(null) }
    var movingChapter by remember { mutableStateOf<WorkChapter?>(null) }
    val stats by vm.writing.stats.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val drag = remember(listState) { TreeDragController(listState) }
    val scope = rememberCoroutineScope()
    var collapsedVolumeIds by rememberWritingTreeIds(workId, "volumes")
    var reorderMode by rememberSaveable(workId) { mutableStateOf(false) }
    var renamingChapter by remember { mutableStateOf<WorkChapter?>(null) }
    var deletingChapter by remember { mutableStateOf<WorkChapter?>(null) }
    var renamingVolume by remember { mutableStateOf<Volume?>(null) }
    var deletingVolume by remember { mutableStateOf<Volume?>(null) }
    // 删章、删卷时这一章（这一卷）记进故事账本的有几条：有的话问一起撤掉还是留着标待复核。
    var deleteLedgerCount by remember { mutableStateOf(0) }
    var deleteLedger by remember { mutableStateOf(com.xycs.lingyuereader.data.LedgerOnDelete.RETRACT) }
    LaunchedEffect(deletingChapter, deletingVolume) {
        deleteLedgerCount = 0
        deleteLedger = com.xycs.lingyuereader.data.LedgerOnDelete.RETRACT
        val ids = deletingChapter?.let { listOf(it.id) } ?: deletingVolume?.chapters?.map { it.id } ?: return@LaunchedEffect
        deleteLedgerCount = vm.writing.chapterLedgerCount(workId, ids)
    }
    // 还没数出来（没问过作者）就按留着标待复核删：不替作者删账本。
    fun deleteChoice() = if (deleteLedgerCount > 0) deleteLedger else com.xycs.lingyuereader.data.LedgerOnDelete.FLAG
    // 有收尾记录、能撤回的章（章菜单里多一项“撤回这一章的收尾”）；账本变了重读。
    var revertable by remember { mutableStateOf<Set<String>>(emptySet()) }
    var revertingChapter by remember { mutableStateOf<WorkChapter?>(null) }
    val allChanges by vm.writing.changes.collectAsStateWithLifecycle()
    val pendingChanges = allChanges[workId].orEmpty().count { it.pending }
    // 检查规则有几条（设定包改过就重读）。
    var ruleCount by remember { mutableStateOf<Int?>(null) }
    // 检查规则里写的篇幅：章纲每章的字数小条按它画。
    var lengthRule by remember { mutableStateOf<CheckRule.Length?>(null) }
    LaunchedEffect(workId, pack) {
        val rules = vm.writing.rules(workId).rules
        ruleCount = rules.size
        lengthRule = rules.filterIsInstance<CheckRule.Length>().firstOrNull()
    }
    val summaryProgress by vm.writingAi.summaries.collectAsStateWithLifecycle()
    // 有正文、还没收尾（收尾以后又改过的也算）的章：竖条图上标个小点。
    var unsynced by remember { mutableStateOf<Set<String>>(emptySet()) }
    LaunchedEffect(workId, work, assist?.synced) { assist?.let { unsynced = vm.writing.unsynced(workId, it.synced) } }
    val summary = summaryProgress?.takeIf { it.workId == workId }

    // 章纲行：作品（章、正文、状态）、账本、设定包变了重读。要点改着的时候不重读（停一下存，存的不改作品）。
    LaunchedEffect(workId, work, ledgers[workId], pack) { vm.outlinePage.load(workId) }
    LaunchedEffect(workId, work, ledgers[workId]) { revertable = vm.writing.revertableChapters(workId) }
    // 分层前情（故事至今、卷摘要）：卷菜单里看、改卷摘要；作品变了（刚收过尾）重读。
    val allDigests by vm.writing.digests.collectAsStateWithLifecycle()
    LaunchedEffect(workId, work) { vm.writing.loadDigests(workId) }
    var editingStory by remember { mutableStateOf(false) }
    var digestVolume by remember { mutableStateOf<Volume?>(null) }
    // 线索与节奏体检：在后台算（有缓存），作品或账本变了重算；体检表开着时显示这一份。
    var pulseRows by remember { mutableStateOf<List<com.xycs.lingyuereader.data.PulseRow>?>(null) }
    var pulseOpen by remember { mutableStateOf(false) }
    LaunchedEffect(workId, work, ledgers[workId]) {
        pulseRows = try {
            vm.writing.pulse(workId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            com.xycs.lingyuereader.CrashLog.caught(e)
            emptyList()
        }
    }

    val pulseAlerts = pulseRows.orEmpty().count { it.state == com.xycs.lingyuereader.data.PulseState.COLD || it.state == com.xycs.lingyuereader.data.PulseState.STALLED }

    // 作品被删了（或从备份恢复时没了）：退回去。
    LaunchedEffect(loaded, work == null) { if (loaded && work == null) vm.backFrom(here) }
    if (work == null) return
    drag.resolve = { ch, y -> treeDropAt(work, ch.id, collapsedVolumeIds, drag.slots(), y) }

    val moveTips = remember(snackbar) { UndoTips(snackbar) }
    val treeActions = OutlineActions(
        // 章纲的“总纲”打开总纲那份文档，名实一致；还没有就新建一份（带总纲模板）再打开。设定包没读出来时退回设定包页。
        onOpenOutline = {
            val docs = pack
            val outline = docs?.firstOrNull { it.kind == PackKind.OUTLINE }
            when {
                docs == null -> vm.open(Screen.WorkPack(workId))
                outline != null -> vm.open(Screen.PackDoc(workId, outline.id))
                else -> vm.writing.addDoc(workId, PackKind.OUTLINE, PackKind.OUTLINE.label) { vm.openFrom(here, Screen.PackDoc(workId, it.id), otherwise = "“${it.title}”建好了，在设定包里") }
            }
        },
        onToggleVolume = { id ->
            collapsedVolumeIds = if (id in collapsedVolumeIds) collapsedVolumeIds - id else collapsedVolumeIds + id
        },
        onOpenVolumeMenu = { volumeMenu = it.id },
        onDismissVolumeMenu = { volumeMenu = null },
        onRenameVolume = { renamingVolume = it },
        onDeleteVolume = { deletingVolume = it },
        onOpenChapter = { vm.open(Screen.Editor(workId, it.id)) },
        onOpenChapterMenu = { chapterMenu = it.id },
        onDismissChapterMenu = { chapterMenu = null },
        onRenameChapter = { renamingChapter = it },
        onMoveChapter = { ch, delta -> vm.writing.moveChapter(workId, ch.id, delta) },
        onMoveToVolume = { movingChapter = it },
        onDeleteChapter = { deletingChapter = it },
        revertable = revertable,
        onRevertSync = { revertingChapter = it },
        onAddChapter = { v ->
            vm.writing.addChapter(workId, v.id) { vm.openFrom(here, Screen.Editor(workId, it.id), otherwise = "“${it.title}”建好了") }
        },
        onToggleReorder = { reorderMode = !reorderMode },
        // 章纲上的伏笔标签：去账本的“伏笔”标签、翻到这一章。
        onOpenLedger = { vm.open(Screen.WorkLedger(workId, it.id, promises = true)) },
        onVolumeDigest = { digestVolume = it },
        onDropChapter = { ch, volumeId, index ->
            vm.writing.moveChapterTo(workId, ch.id, volumeId, index) { move ->
                // 提示上带“撤销”：撤销时比对目录，之后又改过就不撤（见 [WorkStore.undoChapterMove]）。只留最新一次的提示。
                moveTips.show(scope, moveTip(move)) { vm.writing.undoChapterMove(workId, move) { vm.showMessage("已撤销移动") } }
            }
        },
        onHandoff = { ch -> scope.launch { handoff = vm.outlinePage.handoff(workId, ch.id) ?: run { vm.showMessage("这一章还没有正文，没有交接卡"); null } } },
        onToggleExpand = { id -> expandedPoints = if (expandedPoints == id) null else id },
        onPoints = { id, list -> vm.outlinePage.setPoints(workId, id, list) },
    )

    val launchers = ExportFormat.entries.associateWith { f ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(f.mime)) { uri -> uri?.let { vm.writingFiles.export(workId, f, it) } }
    }

    ProvideGroupedColors {
        val c = LocalGroupedColors.current
        val density = LocalDensity.current
        // 顶栏：书封区露着时和它一个底色、不写书名；大书名滚到顶栏后面了，书名淡进顶栏；整块滚过去了，换成纸色。
        val headHeight = remember { mutableIntStateOf(0) }
        val titlePassed by remember(listState, density) {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > with(density) { HEAD_TITLE.toPx() } }
        }
        val headPassed by remember(listState) {
            derivedStateOf { listState.firstVisibleItemIndex > 0 || headHeight.intValue in 1..listState.firstVisibleItemScrollOffset }
        }
        val barColor by animateColorAsState(if (headPassed) c.background else coverGround(coverTint(work.title), c), Motion.color(), label = "workBar")
        PaperScaffold(
            containerColor = c.background,
            snackbar = snackbar,
            topBar = {
                SubPageTopBar(work.title, onBack = { vm.back() }, background = barColor, titleShown = titlePassed, actions = {
                    Box {
                        BarIconButton(LingYueIcons.More, "更多", { menu = true }, enabled = !busy)
                        // 菜单画在最外层的弹层宿主里，读不到这里的配色：先读好再传进去。
                        val destructive = LocalGroupedColors.current.danger
                        val divider = LocalGroupedColors.current.separator
                        OverlayListPopup(show = menu, alignment = PopupPositionProvider.Align.End, onDismissRequest = { menu = false }) {
                            PaperMenu {
                                ListPopupColumn {
                                    // 分三节：作品、导出、删除（单独一节、红字、放最后）。审稿、补摘要在页面上就有，这里不再重复；
                                    // 全书排版和排版设置合成一项“排版…”，进全书排版页，那页右上角是“设置”。
                                    // 导出的几种格式合成一项“导出…”、点了再选：菜单不用滚，360dp 的屏上也看得到最后的“删除作品”。
                                    val sections = listOf<List<Pair<String, () -> Unit>>>(
                                        listOf(
                                            "新建一卷" to { addingVolume = true },
                                            "作品信息" to { editingInfo = true },
                                            "排版…" to { vm.open(Screen.WorkFormat(workId)) },
                                        ),
                                        listOf("导出…" to { exporting = true }),
                                        listOf("删除作品" to { deleting = true }),
                                    )
                                    sections.forEachIndexed { i, items ->
                                        if (i > 0) MenuDivider(divider)
                                        items.forEach { (label, action) ->
                                            LingYueMenuItem(label, selected = false, color = if (i == sections.lastIndex) destructive else Color.Unspecified) {
                                                menu = false
                                                action()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                })
            },
        ) { padding ->
            drag.topInset = with(density) { padding.calculateTopPadding().toPx() }
            drag.bottomInset = with(density) { padding.calculateBottomPadding().toPx() }
            TreeDragAutoScroll(drag)
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    Modifier.fillMaxSize().overScrollVertical().onGloballyPositioned { drag.listCoordinates = it },
                    state = listState,
                    contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 32.dp),
                    overscrollEffect = null,
                ) {
                    item(key = "head") {
                        WritingWorkOverview(
                            work = work,
                            packCount = pack?.size,
                            ledgerCount = ledgers[workId]?.size,
                            pendingChanges = pendingChanges,
                            ruleCount = ruleCount,
                            busy = busy,
                            unsyncedIds = unsynced,
                            promises = promises,
                            aiProvider = aiConfig.takeIf { it.ready }?.providerLabel,
                            todayWords = stats.on(LocalDate.now()),
                            dailyGoal = stats.goal,
                            mapMenuId = mapMenu,
                            chapterMenu = { ch -> ChapterMenuPopup(true, ch, treeActions, onDismiss = { mapMenu = null }) },
                            story = allDigests[workId]?.story,
                            pulse = pulseRows?.let(::pulseNote) ?: "正在体检……",
                            pulseWarn = pulseAlerts > 0,
                            pulseAlerts = pulseAlerts,
                            review = review,
                            onHeadHeight = { headHeight.intValue = it },
                            actions = WritingWorkOverviewActions(
                                openChapter = { ch -> vm.open(Screen.Editor(workId, ch.id)) },
                                newChapter = {
                                    work.volumes.firstOrNull()?.let { v ->
                                        vm.writing.addChapter(workId, v.id) { vm.openFrom(here, Screen.Editor(workId, it.id), otherwise = "“${it.title}”建好了") }
                                    }
                                },
                                openPack = { vm.open(Screen.WorkPack(workId)) },
                                // 有该回收的伏笔时卡片上写着“N 条该回收”：点进去直接是“伏笔”标签，不落在人物上再自己找。
                                openLedger = { vm.open(Screen.WorkLedger(workId, promises = (promises?.due ?: 0) > 0)) },
                                openAi = { vm.open(Screen.WorkAi(workId)) },
                                review = { vm.writingFiles.preview(workId, null, page = here) },
                                listen = { vm.writingFiles.preview(workId, null, listen = true, page = here) },
                                openTodo = { ch -> vm.open(Screen.Review(workId, ch?.id)) },
                                openChanges = { vm.open(Screen.WorkChanges(workId)) },
                                openRules = { vm.open(Screen.WorkRules(workId)) },
                                openChapterMenu = { mapMenu = it.id },
                                editInfo = { editingInfo = true },
                                openStory = { editingStory = true },
                                openPulse = { pulseOpen = true },
                            ),
                        )
                    }
                    // 章纲：标题和右边的“排序”，接下来 10 章、补摘要（正在补时是进度），然后总纲、各卷、各章。
                    item(key = "tree:heading", contentType = "tree-heading") {
                        PageHeading("章纲", Modifier.padding(top = 14.dp)) { TreeReorderButton(reorderMode, treeActions.onToggleReorder) }
                    }
                    if (!reorderMode || summary != null) item(key = "outline:head", contentType = "outline-head") {
                        OutlineHead(
                            outlineRows,
                            aiReady = aiConfig.ready,
                            nextLoading = nexts[workId]?.loading == true,
                            summary = summary,
                            reorderMode = reorderMode,
                            onNext = { vm.outlinePage.proposeNext(workId) },
                            onSummaries = { vm.writingAi.summarizeAll(workId) },
                            onStop = { vm.writingAi.stopSummaries() },
                        )
                    }
                    writingOutlineItems(
                        work = work,
                        rows = outlineById,
                        collapsedVolumeIds = collapsedVolumeIds,
                        reorderMode = reorderMode,
                        volumeMenuId = volumeMenu,
                        chapterMenuId = chapterMenu,
                        expandedId = expandedPoints,
                        actions = treeActions,
                        length = lengthRule,
                        drag = drag,
                        digests = allDigests[workId] ?: com.xycs.lingyuereader.data.Digests(),
                        hasOutline = pack?.any { it.kind == PackKind.OUTLINE },
                    )
                }
                // 章纲上拖着的那一章浮在列表上面跟手。
                TreeDragGhost(drag)
                // 预览、导出时的忙碌条浮在标题栏下面，不占地方：出现、消失时页面不被往下顶。
                AnimatedVisibility(
                    visible = busy,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()),
                    enter = Effects.enter(fadeIn(Motion.standard(Motion.SHORT))),
                    exit = Effects.exit(fadeOut(Motion.exit())),
                ) {
                    BusyLine(Modifier.padding(horizontal = Spacing.Page, vertical = 4.dp))
                }
            }
            if (editingInfo) {
                WorkInfoDialog("作品信息", work, "保存", withSynopsis = true, onDismiss = { editingInfo = false }) { t, a, s ->
                    editingInfo = false
                    vm.writing.updateInfo(workId, t, a, s)
                }
            }
            if (exporting) {
                GlassDialog(show = true, title = "导出《${work.title}》", summary = "选一种格式，再选存到哪里。", onDismissRequest = { exporting = false }) {
                    DialogOptionList(
                        ExportFormat.entries.map { it to it.label },
                        onPick = { f ->
                            exporting = false
                            launchers.getValue(f).launch("${work.title}.${f.ext}")
                        },
                    )
                    OutlineButton("取消", onClick = { exporting = false }, modifier = Modifier.padding(top = 12.dp))
                }
            }
            if (addingVolume) {
                NameDialog("新建一卷", "第${work.volumes.size + 1}卷", "新建", onDismiss = { addingVolume = false }) {
                    addingVolume = false
                    vm.writing.addVolume(workId, it)
                }
            }
            if (deleting) {
                GlassDialog(
                    show = true,
                    title = "删除《${work.title}》",
                    summary = "作品的全部章节和历史版本都会删除，不能恢复。要留底的话先导出一份。",
                    onDismissRequest = { deleting = false },
                ) {
                    DialogButtons(
                        onDismiss = { deleting = false },
                        onConfirm = {
                            deleting = false
                            vm.writing.delete(workId)
                        },
                        confirmText = "删除",
                        destructive = true,
                    )
                }
            }
            renamingChapter?.let { ch ->
                NameDialog("章名", ch.title, "好", onDismiss = { renamingChapter = null }) { name ->
                    renamingChapter = null
                    if (name.trim() != ch.title) vm.writing.renameChapter(workId, ch.id, name)
                }
            }
            deletingChapter?.let { ch ->
                GlassDialog(
                    show = true,
                    title = "删除“${ch.title}”",
                    summary = "这一章（${wordsText(ch.words)}）会从作品里删除。有正文时仅留在本机历史文件中，应用内暂不能直接找回。",
                    onDismissRequest = { deletingChapter = null },
                ) {
                    DeleteLedgerChoice(deleteLedgerCount, "这一章", deleteLedger) { deleteLedger = it }
                    DialogButtons(
                        onDismiss = { deletingChapter = null },
                        onConfirm = {
                            deletingChapter = null
                            vm.writing.deleteChapter(workId, ch.id, deleteChoice())
                        },
                        confirmText = "删除",
                        destructive = true,
                    )
                }
            }
            revertingChapter?.let { ch ->
                GlassDialog(
                    show = true,
                    title = "撤回这一章的收尾",
                    summary = "“${ch.title}”收尾时记进故事账本的条目倒回收尾前的样子，这一章变回没收尾。写进设定包文档的、摘要、要点不动（文档有自己的历史版本）。" +
                        "撤回前的账本存在历史版本里。",
                    onDismissRequest = { revertingChapter = null },
                ) {
                    DialogButtons(
                        onDismiss = { revertingChapter = null },
                        onConfirm = {
                            revertingChapter = null
                            vm.writingAi.revertChapterSync(workId, ch.id) {
                                vm.writing.reopen(workId, ch.id)
                                vm.showMessage("已撤回“${ch.title}”的收尾")
                            }
                        },
                        confirmText = "撤回",
                    )
                }
            }
            movingChapter?.let { ch ->
                val here = work.volumeOf(ch.id)?.id
                GlassDialog(show = true, title = "把“${ch.title}”移到", summary = "移到那一卷的末尾。", onDismissRequest = { movingChapter = null }) {
                    DialogOptionList(
                        work.volumes.filter { it.id != here }.map { it to it.title },
                        onPick = { v ->
                            movingChapter = null
                            val index = v.chapters.size
                            vm.writing.moveChapterTo(workId, ch.id, v.id, index) { move ->
                                moveTips.show(scope, moveTip(move)) { vm.writing.undoChapterMove(workId, move) { vm.showMessage("已撤销移动") } }
                            }
                        },
                    )
                    OutlineButton("取消", onClick = { movingChapter = null }, modifier = Modifier.padding(top = 12.dp))
                }
            }
            NextSheet(
                nexts[workId],
                onEdit = { i, t -> vm.outlinePage.editNext(workId, i, t) },
                onApply = { vm.outlinePage.applyNext(workId) },
                onAgain = { vm.outlinePage.proposeNext(workId) },
                onInspect = { inspect = it },
                onClose = { vm.outlinePage.closeNext(workId) },
            )
            DeskContextSheet(record = inspect?.let { records[it] }, onDismiss = { inspect = null })
            HandoffSheet(
                handoff,
                onSave = { card -> handoff?.let { h -> vm.outlinePage.saveHandoff(workId, h.chapterId, card) { handoff = null } } },
                onReset = { handoff?.let { h -> vm.outlinePage.saveHandoff(workId, h.chapterId, null) { handoff = null } } },
                onClose = { handoff = null },
            )
            if (editingStory) {
                val story = allDigests[workId]?.story
                DigestEditDialog(
                    title = "故事至今",
                    summary = STORY_SUMMARY,
                    initial = story?.text.orEmpty(),
                    edited = story?.edited == true,
                    label = "一行一句，按发生的先后",
                    onDismiss = { editingStory = false },
                    onSave = { vm.writing.saveStory(workId, it) },
                    onResume = { vm.writing.resumeDigest(workId, null) },
                )
            }
            digestVolume?.let { v ->
                val d = allDigests[workId]?.volumes?.get(v.id)
                DigestEditDialog(
                    title = "${v.title} · 卷摘要",
                    summary = VOLUME_SUMMARY,
                    initial = d?.text.orEmpty(),
                    edited = d?.edited == true,
                    label = "主线进展、人物变化、世界变化、没收的伏笔、留给下一卷的悬念",
                    onDismiss = { digestVolume = null },
                    onSave = { vm.writing.saveVolumeDigest(workId, v.id, it) },
                    onResume = { vm.writing.resumeDigest(workId, v.id) },
                )
            }
            if (pulseOpen) PulseDialog(pulseRows, assist?.staleForeshadow ?: StoryPulse.COLD_FORESHADOW, onDismiss = { pulseOpen = false }) { row -> vm.writing.carryToNext(workId, row) { id, _ -> vm.desk.open(workId, id) } }
            renamingVolume?.let { v ->
                NameDialog("卷名", v.title, "好", onDismiss = { renamingVolume = null }) { name ->
                    renamingVolume = null
                    if (name.trim() != v.title) vm.writing.renameVolume(workId, v.id, name)
                }
            }
            deletingVolume?.let { v ->
                GlassDialog(
                    show = true,
                    title = "删除“${v.title}”",
                    summary = "这一卷和卷里的 ${v.chapters.size} 章都会删除。",
                    onDismissRequest = { deletingVolume = null },
                ) {
                    DeleteLedgerChoice(deleteLedgerCount, "这一卷", deleteLedger) { deleteLedger = it }
                    DialogButtons(
                        onDismiss = { deletingVolume = null },
                        onConfirm = {
                            deletingVolume = null
                            vm.writing.deleteVolume(workId, v.id, deleteChoice())
                        },
                        confirmText = "删除",
                        destructive = true,
                    )
                }
            }
        }
    }
}

/**
 * 删章、删卷对话框里：这一章（这一卷）记进故事账本的 [count] 条怎么办。没有就不显示。
 * 一起撤掉：按整理记录倒回去、删掉这一章的条目；留着标待复核：留在账本里，标“待复核”，写正文时不当定论。
 */
@Composable
private fun DeleteLedgerChoice(count: Int, what: String, selected: com.xycs.lingyuereader.data.LedgerOnDelete,
                               onPick: (com.xycs.lingyuereader.data.LedgerOnDelete) -> Unit) {
    if (count <= 0) return
    DialogSectionLabel("${what}记进故事账本的 $count 条：")
    DialogOptionList(
        listOf(com.xycs.lingyuereader.data.LedgerOnDelete.RETRACT to "一起撤掉", com.xycs.lingyuereader.data.LedgerOnDelete.FLAG to "留着标待复核"),
        onPick = onPick,
        selected = selected,
    )
}

/** 一个名字的输入框（新建卷、改名）。 */
@Composable
private fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    GlassDialog(show = true, title = title, onDismissRequest = onDismiss) {
        GroupedTextField(value = name, onValueChange = { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
        DialogButtons(onDismiss = onDismiss, onConfirm = { onConfirm(name) }, confirmText = confirm, confirmEnabled = name.isNotBlank())
    }
}

/** 键盘上方一排常用的中文标点：成对的引号插进去后光标停在中间。 */
private val QUICK_INSERTS = listOf("「」", "“”", "『』", "……", "——", "，", "。", "？", "！", "：", "、")

/**
 * 写一章：上方章名和字数，中间正文（一行一段），键盘上方一排常用标点。
 * 停笔不到一秒自动保存，离开这一章、切到后台时也存；每写十分钟和每次离开存一个历史版本。
 */
@OptIn(FlowPreview::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun EditorScreen(vm: AppViewModel, workId: String, chapterId: String, check: Boolean = false) {
    val here = LocalPageId.current
    val works by vm.writing.works.collectAsStateWithLifecycle()
    val work = works.firstOrNull { it.id == workId }
    val chapter = work?.chapter(chapterId)
    val snackbar = rememberAppMessages(vm)
    var state by remember(workId, chapterId) { mutableStateOf<TextFieldState?>(null) }
    var savedText by remember(workId, chapterId) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    // 底栏标签展开的那一排（四个标签之一，或 ✦ 的几项推荐），一次一排；“标点”那排是一排快捷标点。
    var row by remember(workId, chapterId) { mutableStateOf<EditorRow?>(null) }
    // 菜单挪到了底部：第一次打开新编辑器时提示一次，整个应用只提示这一次（不分作品）。
    // 真显示出来了才记成提示过（见下面提示那里）；旋转屏幕重建时记着还没看过的，接着提示。
    var tabsTip by rememberSaveable { mutableStateOf(vm.editorTips.tabsPending()) }
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    // 写作台（v2）：本章要点、待收块、选中改、“AI 收到了什么”，状态都在 vm.desk（转屏、离开页面都还在）。
    val deskKey = WritingDesk.key(workId, chapterId)
    val deskBlocksAll by vm.desk.blocks.collectAsStateWithLifecycle()
    val deskBlocks = deskBlocksAll[deskKey].orEmpty()
    val deskPointsAll by vm.desk.points.collectAsStateWithLifecycle()
    val deskPoints = deskPointsAll[deskKey]
    val deskFramesAll by vm.desk.frames.collectAsStateWithLifecycle()
    val deskFrame = deskFramesAll[deskKey]
    val deskDirectionsAll by vm.desk.directions.collectAsStateWithLifecycle()
    val deskDirections = deskDirectionsAll[deskKey]
    val deskRevisionAny by vm.desk.revision.collectAsStateWithLifecycle()
    val deskRevision = deskRevisionAny?.takeIf { it.workId == workId && it.chapterId == chapterId }
    val deskWriting by vm.desk.writingIds.collectAsStateWithLifecycle()
    val deskMarksAll by vm.desk.marks.collectAsStateWithLifecycle()
    val deskMarks = deskMarksAll[deskKey]
    val deskRecords by vm.desk.records.collectAsStateWithLifecycle()
    // 体检、收尾：AI 查的两样、“不改”过的、可能过时的条数、开着的收尾页，都在 vm.deskWrap（转屏、离开页面都还在）。
    val deskChecksAll by vm.deskWrap.checks.collectAsStateWithLifecycle()
    val deskCheck = deskChecksAll[deskKey]
    val checkSkipsAll by vm.deskWrap.skips.collectAsStateWithLifecycle()
    val checkSkips = checkSkipsAll[deskKey].orEmpty()
    val staleAll by vm.deskWrap.stale.collectAsStateWithLifecycle()
    val staleCount = staleAll[deskKey] ?: 0
    val deskWrapsAll by vm.deskWrap.wraps.collectAsStateWithLifecycle()
    val deskWrap = deskWrapsAll[deskKey]
    // 体检面板开着没有：开着时正文上标的换成体检的几条。
    var checkOpen by rememberSaveable(workId, chapterId) { mutableStateOf(false) }
    LaunchedEffect(workId, chapterId) { vm.deskWrap.open(workId, chapterId) }
    // 正在看哪一次请求的“AI 收到了什么”（记录的键）、在重写哪一块、选中改选的是哪一段（还没挑怎么改）。
    var inspecting by rememberSaveable(workId, chapterId) { mutableStateOf<String?>(null) }
    var rewriting by rememberSaveable(workId, chapterId) { mutableStateOf<String?>(null) }
    var reviseRange by remember(workId, chapterId) { mutableStateOf<TextRange?>(null) }
    // 要点卡展开没有：读到要点时定一次（没要点就展开，空着的提示要看得见；有要点就收着），以后按作者点的。
    var pointsOpen by rememberSaveable(workId, chapterId) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(deskPoints != null) {
        if (pointsOpen == null) deskPoints?.let { p -> pointsOpen = p.points.none { it.text.isNotBlank() } }
    }
    LaunchedEffect(workId, chapterId) { vm.desk.open(workId, chapterId) }
    // 问题面板：本章的检查规则、AI 腔、本书高频、事实问题没处理的都列在这里；从检查规则页点进来时直接打开、看规则。
    var problemsOpen by remember(workId, chapterId) { mutableStateOf(check) }
    var problemFilter by remember(workId, chapterId) { mutableStateOf(if (check) ProblemFilter.RULE else ProblemFilter.ALL) }
    // 检查规则从设定包读（文档改过就重读），正文停笔 0.4 秒重新检查，都在本机算。
    val packs by vm.writing.packs.collectAsStateWithLifecycle()
    var ruleSet by remember(workId) { mutableStateOf<RuleSet?>(null) }
    LaunchedEffect(workId) { vm.writing.loadPack(workId) }
    LaunchedEffect(workId, packs[workId]) { ruleSet = vm.writing.rules(workId) }
    var report by remember(workId, chapterId) { mutableStateOf<RuleReport?>(null) }
    // 点同一条，依次选中它在正文里的下一处。
    var lastJump by remember { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(workId) { vm.writingAi.loadAssist(workId) }
    // 自动排版：先在键盘上方给预览（按类勾掉的不排），排好作为一步编辑写进正文。
    val formatSettings = assists[workId]?.format ?: FormatSettings()
    var formatOpen by remember(workId, chapterId) { mutableStateOf(false) }
    var formatSkip by remember(workId, chapterId) { mutableStateOf(emptySet<FormatKind>()) }
    LaunchedEffect(workId, chapterId) {
        val text = vm.writing.open(workId, chapterId)
        savedText = text
        state = TextFieldState(text).apply { edit { placeCursorAtEnd() } }
    }
    val current = state
    // 存过一次就重读来源标记（“你改过 x%”跟着正文变）。
    LaunchedEffect(savedText) { if (savedText.isNotEmpty()) vm.desk.refreshMarks(workId, chapterId) }
    // 存过也重算“可能过时”：收尾以后改了这一章，状态里这一章记的那几条就可能过时了。
    LaunchedEffect(savedText) { if (savedText.isNotEmpty()) vm.deskWrap.refreshStale(workId, chapterId, savedText) }
    // 自动保存：停笔 800 毫秒存一次。
    if (current != null) {
        LaunchedEffect(current) {
            snapshotFlow { current.text.toString() }.drop(1).debounce(800).collect { text ->
                vm.writing.save(workId, chapterId, text, onSaved = { savedText = text })
            }
        }
    }
    // 计划在这一章回收的伏笔：编辑器上方提醒一句。
    var due by remember(workId, chapterId) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(workId, chapterId, packs[workId]) { due = vm.writing.brief(workId, chapterId)?.due?.map { it.what }.orEmpty() }
    // 开了“查 AI 腔”时内置清单、还有我的黑名单，和设定包的检查规则合在一起查（命中照样标在正文里，来源分开显示）。
    val assistNow = assists[workId]
    val voiceRules = remember(assistNow?.aiCliche, assistNow?.banned) { AiCliche.rules(assistNow) }
    val rules = ruleSet?.let { it + voiceRules }
    LaunchedEffect(current, rules) {
        if (current == null || rules == null || rules.isEmpty) {
            report = null
            return@LaunchedEffect
        }
        snapshotFlow { current.text.toString() }.debounce(400).collectLatest { text ->
            // 检查出了毛病（规则写得怪、正文怪）只是这一次不标，记进闪退记录；不能让编辑器跟着崩。
            report = try {
                withContext(Dispatchers.Default) { CheckRules.check(text, rules) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLog.caught(e)
                report
            }
        }
    }
    val latest by rememberUpdatedState(current)
    // 切到后台（可能被系统杀掉）、离开这一页时马上存：等换页动画放完再存，这时又打开这一章，读到的是旧的。
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        latest?.text?.toString()?.let { vm.writing.save(workId, chapterId, it) }
    }
    // 离开这一章：存，并存一个历史版本。
    DisposableEffect(workId, chapterId) {
        onDispose {
            latest?.text?.toString()?.let { vm.writing.save(workId, chapterId, it, closing = true) }
        }
    }

    // 本章所有的问题：状态行的“N 处问题”和问题面板用同一份，数目对得上。
    // 在后台算，整张排序。正文在变（作者在打字）时停笔一会儿再算，检查结果变了马上算。
    val problemText = current?.text?.toString().orEmpty()
    var problems by remember(workId, chapterId) { mutableStateOf<List<Problem>>(emptyList()) }
    val problemsFor = remember(workId, chapterId) { arrayOfNulls<String>(1) }
    // 本书高频说法、句式单调：最近十章的叙述，在后台算（别的章按修改时间记着，只重算这一章）；停笔一会儿再算。
    // 点了“不再提”、黑名单变了也重算。
    var repeats by remember(workId, chapterId) { mutableStateOf<com.xycs.lingyuereader.data.RepeatReport?>(null) }
    var repeatTick by remember(workId, chapterId) { mutableStateOf(0) }
    val bannedNow = assists[workId]?.banned
    LaunchedEffect(problemText, repeatTick, bannedNow) {
        delay(REPEAT_DEBOUNCE_MS)
        repeats = try {
            vm.writing.repeatScan(workId, chapterId, problemText)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            com.xycs.lingyuereader.CrashLog.caught(e)
            null
        }
    }
    // 数值与持有对账（本机算）：账本里有这一类时，打开问题面板、换章时算一次。
    var holds by remember(workId, chapterId) { mutableStateOf<List<com.xycs.lingyuereader.data.HoldIssue>>(emptyList()) }
    LaunchedEffect(workId, chapterId, problemsOpen) {
        holds = try {
            vm.writing.holdIssues(workId, chapterId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            com.xycs.lingyuereader.CrashLog.caught(e)
            emptyList()
        }
    }
    // 审稿时记的待改、改过的：正文里标出来，待改的列进问题面板。找不到原句的（已经改掉了）不标也不列。
    LaunchedEffect(workId) { vm.review.load(workId) }
    val reviewAll by vm.review.marks.collectAsStateWithLifecycle()
    val reviews = remember(reviewAll, workId, chapterId) { reviewAll[workId].orEmpty().filter { it.chapterId == chapterId } }
    var reviewAt by remember(workId, chapterId) { mutableStateOf<Pair<String, List<Pair<ReviewMark, IntRange>>>>("" to emptyList()) }
    LaunchedEffect(problemText, report, repeats, holds, reviews) {
        if (problemsFor[0] != null && problemsFor[0] != problemText) delay(PROBLEMS_DEBOUNCE_MS)
        val found = repeats
        val holdFound = holds
        problems = withContext(Dispatchers.Default) {
            val noted = if (reviews.isEmpty()) emptyList() else ReviewText(problemText).let { t -> reviews.mapNotNull { m -> t.find(m)?.let { m to it } } }
            reviewAt = problemText to noted
            collectProblems(problemText, report, found, holdFound, noted.filter { it.first.open })
        }
        problemsFor[0] = problemText
    }

    // 体检的本机几样：编辑器一直在算的检查规则、本书高频说法换成一条条（体检开着、收尾开着才换）；去掉“不改”过的。
    val localChecks = remember(problemText, report, repeats, checkOpen, deskWrap != null) {
        if (checkOpen || deskWrap != null) DeskChecks.local(problemText, report, repeats) else emptyList()
    }
    val (shownCheckList, goneChecks) = remember(localChecks, deskCheck, checkSkips, problemText, checkOpen) {
        if (checkOpen) shownChecks(localChecks, deskCheck, checkSkips, problemText) else emptyList<ShownCheck>() to 0
    }

    /** 打开问题面板，看 [filter] 这一类；别的面板收起。 */
    fun openProblems(filter: ProblemFilter = ProblemFilter.ALL) {
        problemFilter = filter
        problemsOpen = true
        checkOpen = false
        row = null
        formatOpen = false
    }

    /** 预览、听稿、整理要使用这一刻的编辑框，而不是等 800ms 自动保存。 */
    fun saveNow() { current?.text?.toString()?.let { vm.writing.save(workId, chapterId, it) } }

    // 采纳的改法换进正文以后，新字铺一层淡强调色再慢慢褪掉，看得出改在哪（同阅读页的跳转落点）。
    val landingScope = rememberCoroutineScope()
    val fixLanding = remember(workId, chapterId) { FixLanding(landingScope) }

    /** 看某次请求“AI 收到了什么”：还没组装好（刚发起）就说一声。 */
    fun inspect(id: String) {
        if (vm.desk.records.value[id] == null) vm.showMessage("这次请求还没组装好，稍等再看")
        else inspecting = id
    }

    /**
     * 体检：本机的几样标在正文上、列成一条条；AI 的两样（对照状态、读者快检，设置了 AI 服务才有）还没查过就查一次，
     * 查过了点面板里的“重新体检”再查。不拦人：写着的照写，随时收起。别的面板收起。
     */
    fun openCheck() {
        val st = current ?: return
        checkOpen = true
        problemsOpen = false
        formatOpen = false
        if (vm.deskWrap.checks.value[deskKey] == null) vm.deskWrap.check(workId, chapterId, st.text.toString())
    }

    /** 收尾：一屏写本章摘要、勾状态更新、起下一章要点；开着的接着显示。顺带跑一次体检。 */
    fun openWrap() {
        val st = current ?: return
        vm.deskWrap.wrap(workId, chapterId, st.text.toString())
    }

    /** 收好以后的提示：写了什么；写了状态的能撤回（按章撤，摘要、要点留着）。 */
    val wrapScope = rememberCoroutineScope()
    fun wrapSaved(saved: com.xycs.lingyuereader.WrapSaved) {
        val parts = buildList {
            if (saved.added > 0) add("新记 ${saved.added} 条状态")
            if (saved.changed > 0) add("更新 ${saved.changed} 条")
            add("写好了本章摘要")
            saved.pack.forEach { (doc, n) -> add("《$doc》写进 $n 条") }
            if (saved.learned > 0) add("学到 ${saved.learned} 条改法")
            saved.nextTitle?.let { add("要点存进「$it」") }
        }
        val text = "收好了：" + parts.joinToString("，")
        if (saved.added + saved.changed == 0) {
            vm.showMessage(text)
            return
        }
        wrapScope.launch {
            if (snackbar.showSnackbar(text, actionLabel = "撤销") == SnackbarResult.ActionPerformed) {
                vm.writingAi.revertChapterSync(workId, chapterId) {
                    vm.writing.reopen(workId, chapterId)
                    vm.deskWrap.refreshStale(workId, chapterId, current?.text?.toString().orEmpty())
                    vm.showMessage("这一章收尾写进状态的撤回了（摘要、要点留着）")
                }
            }
        }
    }

    /** 底栏“写”：点一下写下一个要点，长按写完本章剩下的要点；从光标处，编辑框里现在的正文（可能还没存盘）。 */
    fun deskWrite(rest: Boolean) {
        val st = current ?: return
        val text = st.text.toString()
        if (rest) vm.desk.writeRest(workId, chapterId, text, st.selection.max)
        else vm.desk.writeNext(workId, chapterId, text, st.selection.max)
    }

    /**
     * 收下一个待收块：块的字插进编辑框（锚点重新定位，找不到落在章末），一步编辑、撤销得回去；写盘交给写作台。
     * [caret] 给了就把光标放在块里的这个位置（作者点进块里要改字：改字就算收下）。
     */
    fun deskAccept(block: com.xycs.lingyuereader.data.PendingBlock, caret: Int? = null) {
        val st = current ?: return
        if (block.id in deskWriting) {
            vm.showMessage("这一块还在写")
            return
        }
        val before = st.text.toString()
        val at = com.xycs.lingyuereader.data.PendingBlocks.locate(before, block.anchor).offset
        st.edit {
            replace(at, at, block.text)
            if (caret != null) selection = TextRange(at + caret.coerceIn(0, block.text.length))
        }
        vm.desk.accept(workId, chapterId, before, block)
        val body = block.text.trim('\n')
        val from = at + block.text.indexOf(body).coerceAtLeast(0)
        fixLanding.show(from until from + body.length, st.text.length)
    }

    /**
     * 收下选中改的几处（[indices]）：在编辑框里换掉（一步编辑），新正文里 AI 改的那几段交给写作台标来源。
     * 这一段已经被改过、找不到了就收起差异。
     */
    fun deskTakeHunks(rev: com.xycs.lingyuereader.DeskRevision, indices: List<Int>) {
        val st = current ?: return
        val before = st.text.toString()
        val rs = rev.locate(before)
        if (rs == null) {
            vm.showMessage("那段已经改动了，AI 的改法收起了")
            vm.desk.closeRevision()
            return
        }
        val chosen = indices.toSet()
        val region = StringBuilder()
        val ai = mutableListOf<IntRange>()
        var last = 0
        rev.hunks.forEachIndexed { i, h ->
            if (i !in chosen) return@forEachIndexed
            region.append(rev.region, last, h.start)
            if (h.added.isNotEmpty()) ai += (rs + region.length) until (rs + region.length + h.added.length)
            region.append(h.added)
            last = h.end
        }
        region.append(rev.region, last, rev.region.length)
        val after = before.substring(0, rs) + region + before.substring(rs + rev.region.length)
        st.edit { replace(rs, rs + rev.region.length, region.toString()) }
        vm.desk.takeHunks(rev, indices, before, after, ai, rs)
        ai.firstOrNull()?.let { first -> fixLanding.show(first.first..ai.last().last, st.text.length) }
    }

    val chapters = work?.chapters.orEmpty()
    val index = chapters.indexOfFirst { it.id == chapterId }
    // 推荐“收尾”：本章要点都写过了，或字数到了检查规则里写的下限（按汉字算的按汉字数）。
    val lengthRule = ruleSet?.rules?.filterIsInstance<CheckRule.Length>()?.firstOrNull { it.min != null }
    // 字数接近目标（九成以上）也算：✦ 只在章末给“收尾”。
    val words = report?.stats?.let { if (lengthRule?.han == true) it.han else it.words } ?: 0
    val shownPoints = deskPoints?.points.orEmpty().filter { it.text.isNotBlank() }
    val finished = finishHint(
        pointCount = shownPoints.size,
        pointsLeft = shownPoints.any { !it.done },
        words = words,
        minWords = lengthRule?.min,
    ) ?: nearFinishHint(words, lengthRule?.min)
    val picked = current?.selection ?: TextRange(0)
    // ✦ 按光标位置给的一两项：第一项在底栏上，一点就做；其余点“+N”展开。
    val spark = sparkActions(
        text = current?.text ?: "",
        selection = picked,
        aiReady = aiConfig.ready,
        finished = finished,
    )
    val lastChapter = index == chapters.lastIndex && index >= 0

    /** 换到别的章（上一章、下一章、写下一章）。新建的一章要等写盘：那时已经离开了编辑器就只说一声。 */
    fun goTo(id: String, otherwise: String? = null) = vm.replaceFrom(here, Screen.Editor(workId, id), otherwise)

    /** 底栏标签、右上“⋯”、顶栏箭头里的每一项。进别的页、开面板、弹对话框的先收起那一排。 */
    fun onEntry(entry: EditorEntry) {
        val st = current ?: return
        row = null
        when (entry) {
            EditorEntry.PROBLEMS -> openProblems()
            EditorEntry.CHECKUP -> openCheck()
            EditorEntry.WRAP -> openWrap()
            EditorEntry.LEDGER -> vm.open(Screen.WorkLedger(workId, chapterId))
            EditorEntry.FORMAT -> {
                formatOpen = true
                problemsOpen = false
                checkOpen = false
            }
            // 先把现在的正文存成一版，历史列表里就有“刚才”这一版。
            EditorEntry.HISTORY -> {
                vm.writing.save(workId, chapterId, st.text.toString(), closing = true)
                vm.open(Screen.WorkHistory(workId, chapterId))
            }
            EditorEntry.RENAME -> renaming = true
            // 审稿、听稿要用刚打的字：不等自动保存，先存一次（排在前面落盘）。
            EditorEntry.REVIEW -> { saveNow(); vm.writingFiles.preview(workId, chapterId, page = here) }
            EditorEntry.LISTEN -> { saveNow(); vm.writingFiles.preview(workId, chapterId, listen = true, page = here) }
            EditorEntry.NEW_CHAPTER -> work?.volumeOf(chapterId)?.let { volume -> vm.writing.addChapter(workId, volume.id) { goTo(it.id, "“${it.title}”建好了") } }
            EditorEntry.PACK -> vm.open(Screen.WorkPack(workId))
            EditorEntry.WORK_AI -> vm.open(Screen.WorkAi(workId))
            EditorEntry.PREV_CHAPTER -> chapters.getOrNull(index - 1)?.let { goTo(it.id) }
            EditorEntry.NEXT_CHAPTER -> if (index >= 0) chapters.getOrNull(index + 1)?.let { goTo(it.id) }
        }
    }

    /** 做 ✦ 推荐的一项：都是到现有流程的入口，AI 写的、改的照样先看再收。 */
    fun runSpark(r: EditorRecommendation) {
        when (r.kind) {
            EditorRecommendationKind.CONFIGURE_AI -> vm.open(Screen.Ai)
            // 写作台按下一个要点写一段（同写作台的“写”），写的先放在待收块里。
            EditorRecommendationKind.WRITE -> deskWrite(rest = false)
            // 选中改：挑怎么改，结果在正文里原地出差异。
            EditorRecommendationKind.REVISE_SELECTION -> current?.selection?.takeIf { !it.collapsed }?.let { sel ->
                vm.desk.closeRevision()
                reviseRange = sel
                problemsOpen = false
                checkOpen = false
                formatOpen = false
            }
            EditorRecommendationKind.WRAP_CHAPTER -> openWrap()
        }
    }
    val scheme = MiuixTheme.colorScheme

    ProvideGroupedColors {
        val c = LocalGroupedColors.current
        PaperScaffold(
            containerColor = scheme.surface,
            topBar = {
                Row(
                    // 纸色不透明顶栏，下沿一道细线和正文分开。
                    Modifier.fillMaxWidth().background(c.background).hairlineBottom(c.separator).statusBarsPadding().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BackButton(vm)
                    // 章名左右是上一章、下一章；第一章、最后一章那一边变灰。
                    StepIconButton(LingYueIcons.ChevronBackward, "上一章", enabled = index > 0, onClick = { onEntry(EditorEntry.PREV_CHAPTER) })
                    // 点章名改名；点下面一行（有问题时）打开问题面板。
                    Column(Modifier.weight(1f)) {
                        Text(
                            chapter?.title.orEmpty(), color = c.label, fontSize = TypeScale.Headline, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clip(RoundedCornerShape(Radius.Small)).combinedClickableCompat { renaming = true },
                        )
                        val text = current?.text
                        val count = remember(text) { text?.let { WordCount.of(it.toString()) } ?: 0 }
                        val state = chapter?.status?.label.orEmpty()
                        val saving = if (text == null) "载入中" else if (text.toString() == savedText) "已保存" else "编辑中"
                        // 规则、AI 腔这些没处理的合成一个数，挂在底栏“查”的角标上，这一行不再写（小屏上会和别的字一起被截掉）；
                        // 读屏照旧念一整行，带着问题数，点这一行也照旧打开问题面板。
                        val issues = if (problems.isNotEmpty()) "${problems.size} 处问题" else ""
                        // 来源标记：这一章有 AI 写的字才说“你改过 x%”，按推断算的注一个“推断”。
                        val edited = editedShareLabel(deskMarks?.editedShare, deskMarks?.inferred == true).orEmpty()
                        val whole = listOf(state, "$count 字", edited, saving, issues).filter { it.isNotEmpty() }.joinToString(" · ")
                        EditorStatusLine(
                            mapOf(
                                EditorStatusPart.STATE to state,
                                EditorStatusPart.WORDS to "$count 字",
                                EditorStatusPart.EDITED to edited,
                                EditorStatusPart.SAVING to saving,
                            ),
                            Modifier
                                .clip(RoundedCornerShape(Radius.Small))
                                .then(if (current != null) Modifier.combinedClickableCompat { if (problemsOpen) problemsOpen = false else openProblems() } else Modifier),
                        ) {
                            this.text = AnnotatedString(whole)
                            onClick(label = if (problemsOpen) "收起问题面板" else "打开问题面板") {
                                if (problemsOpen) problemsOpen = false else openProblems()
                                true
                            }
                        }
                    }
                    StepIconButton(LingYueIcons.ChevronForward, "下一章", enabled = index >= 0 && index < chapters.lastIndex, onClick = { onEntry(EditorEntry.NEXT_CHAPTER) })
                    IconButton(onClick = { current?.undoState?.undo() }, enabled = current?.undoState?.canUndo == true) {
                        Icon(LingYueIcons.Undo, contentDescription = "撤销")
                    }
                    IconButton(onClick = { current?.undoState?.redo() }, enabled = current?.undoState?.canRedo == true) {
                        Icon(LingYueIcons.Redo, contentDescription = "重做")
                    }
                    // 常用的都在底栏四个标签里；右上“⋯”只留不常用的几样。
                    Box(Modifier.padding(end = 4.dp)) {
                        IconButton(onClick = { menu = true }) { Icon(LingYueIcons.More, contentDescription = "更多") }
                        OverlayListPopup(show = menu, alignment = PopupPositionProvider.Align.End, onDismissRequest = { menu = false }) {
                            PaperMenu {
                                ListPopupColumn {
                                    EDITOR_OVERFLOW.forEach { entry ->
                                        LingYueMenuItem(entry.label, selected = false) {
                                            menu = false
                                            onEntry(entry)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            snackbar = snackbar,
            contentWindowInsets = WindowInsets(0),
        ) { padding ->
          // 矮屏（键盘弹出后剩下的地方不多）：底栏展开的那一排和标签合成一行，正文多留几行。
          // 键盘升起、收起时每一帧高度都在变：只量出高度、越过门槛才翻这个开关，整块编辑器不跟着每帧重组
          // （BoxWithConstraints 每次量都要把里面整块重组一遍）。
          var compact by remember { mutableStateOf(false) }
          val density = LocalDensity.current
          Box(
              Modifier.fillMaxSize().imePadding().navigationBarsPadding().onSizeChanged { size ->
                  val next = compactEditor(with(density) { size.height.toDp() }, compact)
                  if (next != compact) compact = next
              },
          ) {
            Column(Modifier.fillMaxSize()) {
                SideEffect { EditorTrace.bodyCompositions++ }
                val focus = remember { FocusRequester() }
                // 从收尾页、问题面板点回来：选中那一句。找不到整句（可能改过了）只提示，不按开头几个字猜，免得选中、改到别处。
                if (current != null) {
                    LaunchedEffect(current) {
                        vm.writing.jump.collect { j ->
                            if (j == null || j.chapterId != chapterId) return@collect
                            vm.writing.jump.value = null
                            val text = current.text.toString()
                            val quote = j.quote
                            val at = text.indexOf(quote).takeIf { quote.isNotEmpty() && it >= 0 }
                            if (at == null) {
                                vm.showMessage("正文里没找到这一句，可能已经改过了" + if (j.instruction != null) "；没有让 AI 改" else "")
                            } else {
                                val end = at + minOf(quote.length, text.length - at)
                                current.edit { selection = TextRange(at, end) }
                                runCatching { focus.requestFocus() }
                                // “按这条改”：选中的这句交给写作台的选中改按意见改，结果在正文里原地出差异，一处处收。
                                j.instruction?.let { ask -> vm.desk.revise(workId, chapterId, text, at, end, com.xycs.lingyuereader.ai.WritingTask.EditMode.CUSTOM, ask) }
                            }
                        }
                    }
                }

                // 正文里标出来的：不合检查规则的（提醒色底）、体检的几条（按类上色、划线）。只是显示，不改正文。
                // 一次检查出来的标记不整片冒出来、整片消失：新的淡入，去掉的在原处淡掉。
                val effects = rememberCoroutineScope()
                val textNow = current?.text?.toString().orEmpty()
                val ruleSpans = remember(textNow, report) {
                    report?.hits.orEmpty().flatMap { h -> h.ranges.filter { it.last < textNow.length }.map { it to h } }.take(300)
                }
                // 体检开着：规则的标记换成体检列的那几条（不改过的不标），按类上色、划线。
                val checkSpans = remember(shownCheckList, textNow) { shownCheckList.mapNotNull { s -> s.at?.takeIf { it.last < textNow.length }?.let { it to s.item } } }
                val marks = remember(ruleSpans, c, checkOpen, checkSpans) {
                    // 按“哪条体检”“哪条规则的第几处”认，不按位置：正文一改位置就变，淡入淡出不能跟着乱。
                    // 底色很淡，主要靠划线分（见 EditorMarks.kt）；同一条规则第 4 处起只画线不铺底，整页不像打满补丁。
                    val nth = HashMap<String, Int>()
                    (if (checkOpen) checkSpans.map { (r, i) ->
                        val color = checkColor(i.kind, c)
                        TextMark("体检" to i.key, r.first, r.last + 1, markFill(color, c.dark), line = checkLine(i.kind), lineColor = markLineColor(color))
                    } else ruleSpans.map { (r, h) ->
                        val n = nth.merge(h.key, 1) { a, b -> a + b }!!
                        TextMark(h.key to n, r.first, r.last + 1, markFill(c.warning, c.dark, n), line = ruleMarkLine, lineColor = markLineColor(c.warning))
                    })
                }
                val markFades = remember(current) { MarkFades(effects) }
                SideEffect { markFades.update(marks) }
                // 排版预览：正文一改就重算（在后台算，长章也不卡）。
                val formatResult by androidx.compose.runtime.produceState<FormatResult?>(null, formatOpen, textNow, formatSettings) {
                    if (formatOpen) value = withContext(Dispatchers.Default) { TextFormat.format(textNow, formatSettings) }
                }
                // 输入时自动排版。
                val formatNow by rememberUpdatedState(formatSettings)
                val typing = remember(current) { current?.let { st -> TypingFormatInput(st, effects) { formatNow } } }
                // 待收块、选中改的差异：只在显示时插进正文（正文里没有它们）。按编辑框这一刻的字算（打字时比组合快一步），
                // 算好的记在 deskShown 里，画底、画标记、摆按钮都用同一份。
                val deskBlocksNow by rememberUpdatedState(deskBlocks)
                val deskRevisionNow by rememberUpdatedState(deskRevision)
                val deskLook = DeskLook(c.tertiary, c.secondary, c.tint)
                val deskLookNow by rememberUpdatedState(deskLook)
                val deskCache = remember(current) { DeskCache() }
                val deskPlan = deskCache.plan(textNow, deskBlocks, deskRevision)
                // 正在打字、位置还没重算时，待改的线跟着前后的字挪，不一跳一跳。
                val reviewSpots = remember(reviewAt, textNow) {
                    val (from, at) = reviewAt
                    at.mapNotNull { (m, r) -> followRange(from, textNow, r)?.let { ReviewSpot(m.id, 0, it.first, it.last + 1, m.open, first = true) } }
                }
                val sealMeasurer = rememberTextMeasurer(cacheSize = 1)
                val reviewSeal = remember(c.tint) { reviewSeal(sealMeasurer, c.tint) }
                val output = remember(current) {
                    OutputTransformation {
                        val real = asCharSequence().toString()
                        val plan = deskCache.plan(real, deskBlocksNow, deskRevisionNow)
                        deskCache.shown = plan
                        val realLength = real.length
                        if (!plan.empty) applyDesk(plan, deskLookNow)
                        fun shown(at: Int, end: Boolean = false) = if (plan.empty) at else plan.display(at, end)
                        markFades.forEach { m, alpha ->
                            if (alpha > 0f && m.start in 0 until m.end && m.end <= realLength) addStyle(m.style(alpha), shown(m.start), shown(m.end, end = true))
                        }
                    }
                }
                // 光标落在一处不合规则的地方：键盘上方显示它。
                val caret = current?.selection?.takeIf { it.collapsed }?.start
                val focusRule = caret?.let { at -> ruleSpans.firstOrNull { (r, _) -> at in r.first..r.last + 1 }?.second }
                // 光标停稳一会儿（CARET_SETTLE）才换：光标掠过划线的地方不一闪一闪，挪开了也等停稳再收。
                // 规则不再命中了就马上收。规则按它的 key 认（正文一改，检查结果是新算的）。
                val pointed: RuleAt? = focusRule?.let { RuleAt(it.key) }
                var settled by remember(workId, chapterId) { mutableStateOf<RuleAt?>(null) }
                LaunchedEffect(pointed) {
                    if (pointed != settled) {
                        delay(CARET_SETTLE)
                        settled = pointed
                    }
                }
                val shownRule = settled?.let { s -> focusRule?.takeIf { it.key == s.key } ?: ruleSpans.firstOrNull { it.second.key == s.key }?.second }

                val textScroll = remember(current) { androidx.compose.foundation.ScrollState(0) }
                var textLayout by remember(current) { mutableStateOf<TextLayoutResult?>(null) }
                var textCoordinates by remember(current) { mutableStateOf<LayoutCoordinates?>(null) }
                var viewportCoordinates by remember(current) { mutableStateOf<LayoutCoordinates?>(null) }
                // 本章要点卡（写作台）：在正文上面，点标题折起、展开；矮屏（键盘弹出）时只留标题一行。
                val pointsExpanded = pointsOpen == true && !compact
                DeskPointsCard(
                    points = deskPoints,
                    expanded = pointsExpanded,
                    onToggle = { pointsOpen = !pointsExpanded },
                    onChange = { list -> vm.desk.setPoints(workId, chapterId, list) },
                    directions = deskDirections,
                    onDirections = { vm.desk.askDirections(workId, chapterId, current?.text?.toString().orEmpty()) },
                    onPick = { i -> vm.desk.pickDirection(workId, chapterId, i) },
                    onCloseDirections = { vm.desk.closeDirections(workId, chapterId) },
                    onInspect = { id -> inspect(id) },
                    modifier = Modifier.padding(top = padding.calculateTopPadding()),
                    frame = deskFrame,
                    onFrame = { f -> vm.desk.setFrame(workId, chapterId, f) },
                )
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().onGloballyPositioned { viewportCoordinates = it }) {
                    if (current != null) {
                        LaunchedEffect(current) { if (current.text.isEmpty()) runCatching { focus.requestFocus() } }
                        PaperTextMenu(Modifier.fillMaxSize()) {
                            BasicTextField(
                                state = current,
                                inputTransformation = typing,
                                outputTransformation = output,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .focusRequester(focus)
                                    // 选中文字后，系统的剪切、复制、粘贴后面加上写作台的“选中改”。定稿的时候正文只读，不加。
                                    .appendTextContextMenuComponents {
                                        val sel = latest?.selection
                                        if (sel != null && !sel.collapsed) {
                                            separator()
                                            // 写作台的选中改：点了就改，结果在正文里原地显示差异，逐处收。
                                            QUICK_EDITS.forEach { mode ->
                                                item(key = DeskMenuKey(mode.label, quick = true), label = mode.label) {
                                                    close()
                                                    latest?.let { now ->
                                                        val r = now.selection
                                                        if (r.collapsed) return@let
                                                        reviseRange = null
                                                        vm.desk.closeRevision()
                                                        vm.desk.revise(workId, chapterId, now.text.toString(), r.min, r.max, mode, "")
                                                    }
                                                }
                                            }
                                            item(key = DeskMenuKey(DESK_REVISE, quick = false), label = DESK_REVISE) {
                                                close()
                                                latest?.selection?.takeIf { !it.collapsed }?.let { picked ->
                                                    vm.desk.closeRevision()
                                                    reviseRange = picked
                                                }
                                            }
                                        }
                                    }
                                    .semantics {
                                        contentDescription = "正文"
                                        this[CheckMarks] = if (checkOpen) checkSpans.map { it.first } else emptyList()
                                    }
                                    // 矮屏（键盘弹出）时底下少留一点，多露半行正文。
                                    .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = if (compact) 4.dp else 12.dp),
                                // 每段首行空两格（只是显示，存的正文不带缩进），段和折行一眼分得清。
                                // 编辑器正文的字号、行距单独定（像书页，不跟界面字号档走）。
                                textStyle = TextStyle(color = scheme.onSurface, fontSize = 18.sp, lineHeight = 32.sp, textIndent = TextIndent(firstLine = 2.em)),
                                cursorBrush = SolidColor(scheme.primary),
                                lineLimits = TextFieldLineLimits.MultiLine(),
                                scrollState = textScroll,
                                onTextLayout = { result -> textLayout = result() },
                                decorator = { inner ->
                                    Box(
                                        Modifier
                                            .onGloballyPositioned { textCoordinates = it }
                                            // 点进待收块 AI 写的字里：要改字就算收下。等编辑框自己放好光标、拿到焦点，再把块收进正文、光标放到点的地方。
                                            .pointerInput(current) {
                                                awaitEachGesture {
                                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                                    val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                                        var last: PointerInputChange? = null
                                                        while (true) {
                                                            val e = awaitPointerEvent(PointerEventPass.Initial)
                                                            val ch = e.changes.firstOrNull { it.id == down.id } ?: break
                                                            if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                                                            if (!ch.pressed) { last = ch; break }
                                                        }
                                                        last
                                                    } ?: return@awaitEachGesture
                                                    val plan = deskCache.shown ?: return@awaitEachGesture
                                                    val layout = textLayout ?: return@awaitEachGesture
                                                    if (plan.empty || layout.layoutInput.text.length != plan.displayLength) return@awaitEachGesture
                                                    val d = layout.getOffsetForPosition(up.position + Offset(0f, textScroll.value.toFloat()))
                                                    val hit = plan.blockAt(d) ?: return@awaitEachGesture
                                                    val block = hit.block
                                                    val caretIn = (d - hit.start).coerceIn(0, block.text.length)
                                                    effects.launch {
                                                        withFrameNanos { }
                                                        deskAccept(block, caretIn)
                                                        runCatching { focus.requestFocus() }
                                                    }
                                                }
                                            }
                                            // 体检、规则的划线（按类分线形）：照排版结果画在正文底下，滚动在绘制时再算，不重组、不重排。
                                            .drawBehind {
                                                val scroll = textScroll.value.toFloat()
                                                val desk = deskCache.shown
                                                desk?.let { drawDeskBlocks(it, textLayout, scroll, c.accentSoft, c.tint) }
                                                drawFixLanding(fixLanding, textLayout, scroll, scheme.primary, desk)
                                                drawMarkLines(markFades, textLayout, scroll, desk)
                                                drawReviewInEditor(textLayout, reviewSpots, reviewSeal, c.secondary, scroll, desk)
                                            },
                                    ) {
                                        if (current.text.isEmpty()) {
                                            Text("从这里开始写……\n换行就是另起一段。", color = c.tertiary, fontSize = 18.sp, lineHeight = 32.sp) // 和编辑器正文一样大
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                    }
                    // 每个待收块下面一行：收下 / 重写 / 不要 / AI 收到了什么。
                    if (current != null && deskPlan.blocks.isNotEmpty()) {
                        DeskBlockBars(
                            plan = deskPlan,
                            layout = textLayout,
                            text = textCoordinates,
                            viewport = viewportCoordinates,
                            scroll = textScroll,
                            writing = deskWriting,
                            onAccept = { b -> deskAccept(b.block) },
                            onRewrite = { b -> rewriting = b.block.id },
                            onDrop = { b ->
                                if (b.block.id in deskWriting) vm.desk.stop(workId, chapterId, b.block.id)
                                else vm.desk.discard(workId, chapterId, b.block.id)
                            },
                            onInspect = { b -> inspect(b.block.id) },
                        )
                    }
                }
                // 键盘上方的几样（写作台和问题的面板、伏笔提醒）出现、收起都平滑：高矮慢慢变，正文框跟着慢慢变高变矮，
                // 正在写的那一行不猛跳；只淡入、升起，不横着动。减少动效时直接出现、直接消失。
                // 写作台、问题、排版的面板都在键盘上方，不挡正在写的地方。一次放一样，按优先次序挑。
                val panel: EditorPanel = when {
                    current == null -> EditorPanel.None
                    reviseRange != null || deskRevision != null -> EditorPanel.Revise
                    checkOpen -> EditorPanel.Check
                    formatOpen -> EditorPanel.Format
                    problemsOpen -> EditorPanel.Problems
                    shownRule != null -> EditorPanel.Rule(shownRule)
                    else -> EditorPanel.None
                }
                AnimatedContent(
                    panel,
                    transitionSpec = {
                        // 换了一种：旧的落回底边、新的从底边升起，高矮用标准缓动过去。同一种（换一条规则、结果长出来）
                        // 不在这里量高矮，交给面板自己平滑，免得两层一前一后地拖。
                        val sameKind = initialState::class == targetState::class
                        (Motion.edgeEnter() togetherWith Motion.edgeExit()) using (
                            if (Effects.noMotion) null
                            else SizeTransform(clip = true) { _, _ -> if (sameKind) snap() else Motion.standard(Motion.MEDIUM) }
                        )
                    },
                    contentAlignment = Alignment.BottomCenter,
                    contentKey = { it::class },
                    label = "editorPanel",
                ) { p ->
                    val st = current
                    if (st != null) when (p) {
                        EditorPanel.Check -> DeskCheckPanel(
                            shown = shownCheckList,
                            gone = goneChecks,
                            check = deskCheck,
                            localCount = localChecks.count { it.key !in checkSkips },
                            stale = staleCount,
                            aiReady = aiConfig.ready,
                            wrapOpen = deskWrap != null,
                            // 定位：选中那几个字、滚过去，铺一层淡强调色；面板留着，接着看下一条。
                            onLocate = { s ->
                                s.at?.let { r ->
                                    st.edit { selection = clampRange(r, length) }
                                    runCatching { focus.requestFocus() }
                                    fixLanding.show(r, st.text.length)
                                }
                            },
                            // AI 改这句：那一句交给选中改，按这一条的问题改；结果在正文里原地出差异，一处处收。
                            onFix = fix@{ s ->
                                val r = s.at ?: return@fix
                                val text = st.text.toString()
                                val sen = DeskChecks.sentence(text, r).takeIf { !it.isEmpty() } ?: r
                                vm.desk.revise(workId, chapterId, text, sen.first, sen.last + 1, com.xycs.lingyuereader.ai.WritingTask.EditMode.CUSTOM, s.item.ask)
                            },
                            onSkip = { s -> vm.deskWrap.skip(workId, chapterId, s.item) },
                            onRerun = { vm.deskWrap.check(workId, chapterId, st.text.toString()) },
                            onInspect = { id -> inspect(id) },
                            onWrap = { openWrap() },
                            onClose = { checkOpen = false },
                        )
                        EditorPanel.Revise -> DeskRevisePanel(
                            revision = deskRevision,
                            selected = reviseRange?.length ?: 0,
                            onRun = run@{ mode, ask ->
                                val r = reviseRange ?: return@run
                                vm.desk.revise(workId, chapterId, st.text.toString(), r.min, r.max, mode, ask)
                                reviseRange = null
                            },
                            onTake = { i -> deskRevision?.let { deskTakeHunks(it, listOf(i)) } },
                            onDrop = { i -> deskRevision?.let { vm.desk.dropHunk(it, i) } },
                            onTakeAll = { deskRevision?.let { rev -> deskTakeHunks(rev, rev.hunks.indices.toList()) } },
                            onDropAll = { vm.desk.closeRevision() },
                            onInspect = { id -> inspect(id) },
                            onClose = {
                                reviseRange = null
                                vm.desk.closeRevision()
                            },
                        )
                        EditorPanel.Format -> FormatPanel(
                            formatResult,
                            skip = formatSkip,
                            onToggle = { k -> formatSkip = if (k in formatSkip) formatSkip - k else formatSkip + k },
                            onApply = apply@{
                                val before = st.text.toString()
                                val kinds = formatSettings.kinds - formatSkip
                                val r = TextFormat.format(before, formatSettings, kinds)
                                formatOpen = false
                                if (!r.changed) return@apply
                                // 一次编辑换掉改了的那一截（撤销一下整步回去），光标跟着挪到排好的位置。
                                val sel = st.selection
                                var head = 0
                                val after = r.text
                                while (head < before.length && head < after.length && before[head] == after[head]) head++
                                var tail = 0
                                while (tail < before.length - head && tail < after.length - head && before[before.length - 1 - tail] == after[after.length - 1 - tail]) tail++
                                // 规则的标记按位置画：先收掉旧的，等按新正文重算，不错位。
                                markFades.reset()
                                report = null
                                st.edit {
                                    replace(head, before.length - tail, after.substring(head, after.length - tail))
                                    selection = TextRange(r.map(sel.start), r.map(sel.end))
                                }
                                vm.writing.applyFormat(workId, chapterId, before, after)
                                vm.showMessage("排好了 ${r.changes.size} 处；撤销一下能回到排版前")
                            },
                            onSettings = { vm.open(Screen.WorkFormatSettings(workId)) },
                            onClose = { formatOpen = false },
                        )
                        is EditorPanel.Rule -> {
                            val hit = p.hit
                            // 内置清单的命中：光标那一处的原文（2–20 字）可以一键加进黑名单。
                            val at = hit.ranges.firstOrNull { r -> caret != null && caret in r.first..r.last + 1 } ?: hit.ranges.firstOrNull()
                            val phrase = at?.takeIf { hit.rule.source.doc == AiCliche.DOC && it.last < textNow.length }
                                ?.let { AiCliche.bannable(textNow.substring(it.first, it.last + 1)) }
                            RuleNote(
                                hit.message,
                                tag = when {
                                    AiCliche.isBanned(hit) -> AiCliche.BANNED_DOC
                                    AiCliche.isVoice(hit) -> "AI 腔"
                                    else -> "规则"
                                },
                                onBan = phrase?.let { ph ->
                                    {
                                        vm.writingAi.updateAssist(workId) { it.ban(ph) }
                                        vm.showMessage("「$ph」加进了我的黑名单")
                                    }
                                },
                            ) { openProblems(if (AiCliche.isVoice(hit)) ProblemFilter.CLICHE else ProblemFilter.RULE) }
                        }
                        EditorPanel.Problems -> ProblemsPanel(
                            problems,
                            filter = problemFilter,
                            onFilter = { problemFilter = it },
                            text = textNow,
                            report = report,
                            hasRules = ruleSet?.isEmpty == false,
                            actions = ProblemActions(
                                // 跳到位置：选中那几个字（规则有几处时依次选下一处），面板留着，接着看下一条。
                                jump = jump@{ hit, range ->
                                    val r = range ?: run {
                                        if (hit.ranges.isEmpty()) return@jump
                                        val i = lastJump?.takeIf { it.first == hit.key }?.second?.plus(1) ?: 0
                                        lastJump = hit.key to i
                                        hit.ranges[i % hit.ranges.size]
                                    }
                                    st.edit { selection = clampRange(r, length) }
                                    runCatching { focus.requestFocus() }
                                },
                                ban = { ph ->
                                    vm.writingAi.updateAssist(workId) { it.ban(ph) }
                                    vm.showMessage("「$ph」加进了我的黑名单")
                                },
                                jumpRange = { r ->
                                    st.edit { selection = clampRange(r, length) }
                                    runCatching { focus.requestFocus() }
                                },
                                dismissRepeat = { key ->
                                    vm.writing.dismissRepeat(workId, key) { repeatTick++ }
                                    vm.showMessage("以后不再提")
                                },
                                jumpQuote = { q -> vm.writing.jump.value = com.xycs.lingyuereader.Jump(chapterId, q) },
                                openLedger = { saveNow(); vm.open(Screen.WorkLedger(workId, chapterId)) },
                                fixReview = fix@{ mark, byAi ->
                                    val now = st.text.toString()
                                    val r = ReviewMarks.locate(now, mark) ?: return@fix vm.showMessage("这句已经改过了")
                                    st.edit { selection = TextRange(r.first, r.last + 1) }
                                    runCatching { focus.requestFocus() }
                                    // AI 改走写作台的选中改：结果在正文里原地出差异，一处处收。
                                    if (byAi) vm.desk.revise(workId, chapterId, now, r.first, r.last + 1, com.xycs.lingyuereader.ai.WritingTask.EditMode.CUSTOM, mark.ask.ifBlank { "这句读着不对，把最别扭的地方改顺，别的不动" })
                                },
                                dropReview = { vm.review.drop(workId, it.id) },
                            ),
                            onClose = { problemsOpen = false },
                            onOpenRules = { vm.open(Screen.WorkRules(workId)) },
                        )
                        EditorPanel.None -> Spacer(Modifier.fillMaxWidth())
                    }
                }
                // 点了去故事账本的伏笔（以前去“本章资料”页，那一页删了）。
                AnimatedVisibility(due.isNotEmpty() && !problemsOpen, enter = barEnter(), exit = barExit()) {
                    EditorNote("这一章计划回收的伏笔：" + due.joinToString("、")) { saveNow(); vm.open(Screen.WorkLedger(workId, chapterId, promises = true)) }
                }
                // 一次性提示放在底栏上面、和面板一样占地方：不浮在正文上，盖不住正在写的最后两行。
                if (current != null && tabsTip) {
                    // 一打字就收起（作者已经在写了，不用再看提示）。
                    LaunchedEffect(current) {
                        val start = current.text.toString()
                        snapshotFlow { current.text.toString() }.first { it != start }
                        tabsTip = false
                    }
                }
                AnimatedVisibility(tabsTip && current != null, enter = barEnter(), exit = barExit()) {
                    // 进了界面才算提示过：正文还没读出来就离开、旋转，下次照样提示。
                    SideEffect { if (vm.editorTips.tabsPending()) vm.editorTips.tabsShown() }
                    EditorTip("菜单挪到底部了：标点 / 查 / 整理 / 更多") { tabsTip = false }
                }
                // 底栏：左边“标点 / 查 / 整理 / 更多”四个标签，右边 ✦ 推荐。点标签在上面展开一排大图标，再点一次收起。
                EditorBottomBar(
                    row = row,
                    compact = compact,
                    spark = spark,
                    ready = current != null,
                    problems = problems.size,
                    onRow = { r ->
                        tabsTip = false
                        row = r
                        // 一次只开一样：展开一排时收起问题、排版面板，键盘上方不叠两层。
                        if (r != null) {
                            formatOpen = false
                            problemsOpen = false
                            checkOpen = false
                        }
                    },
                    onSpark = { r -> runSpark(r) },
                    write = {
                        DeskWriteButton(
                            enabled = current != null,
                            writing = deskBlocks.any { it.id in deskWriting },
                            onWrite = { deskWrite(rest = false) },
                            onWriteRest = { deskWrite(rest = true) },
                        )
                    },
                ) { r ->
                    when {
                        r is EditorRow.Tab && r.group == EditorToolGroup.PUNCTUATION ->
                            EditorChipRow {
                                QUICK_INSERTS.forEach { mark ->
                                    EditorChip(mark, description = "插入$mark", fontSize = 17) {
                                        current?.let { insert(it, mark) }
                                    }
                                }
                            }
                        r is EditorRow.Tab -> EditorTiles(
                            editorTabEntries(r.group, lastChapter).map { e -> ToolTile(e.label, entryIcon(e)) { onEntry(e) } },
                            compact = compact,
                        )
                        else -> EditorTiles(
                            spark.map { rec -> ToolTile(rec.label, sparkIcon(rec.kind)) { row = null; runSpark(rec) } },
                            compact = compact,
                        )
                    }
                }
            }
          }
            if (renaming && chapter != null) {
                NameDialog("章名", chapter.title, "保存", onDismiss = { renaming = false }) {
                    renaming = false
                    vm.writing.renameChapter(workId, chapterId, it)
                }
            }
            rewriting?.let { id ->
                DeskRewriteDialog(onDismiss = { rewriting = null }) { ask ->
                    rewriting = null
                    current?.let { vm.desk.rewrite(workId, chapterId, it.text.toString(), id, ask) }
                }
            }
            // 正在看的那次请求的记录不在了（块收下、不要了）就收起。
            DeskContextSheet(inspecting?.let { deskRecords[it] }) { inspecting = null }
            // 收尾页：看“AI 收到了什么”时让开，看完回来；去看体检时收起，体检面板上点“回到收尾”回来。
            DeskWrapSheet(
                wrap = deskWrap,
                show = deskWrap?.shown == true && inspecting == null,
                checkLine = wrapCheckLine(localChecks.count { it.key !in checkSkips }, deskCheck),
                title = chapter?.title.orEmpty(),
                onEdit = { t -> vm.deskWrap.edit(workId, chapterId, t) },
                onSave = { current?.let { st -> vm.deskWrap.commit(workId, chapterId, st.text.toString()) { saved -> wrapSaved(saved) } } },
                onAgain = { current?.let { st -> vm.deskWrap.wrap(workId, chapterId, st.text.toString(), again = true) } },
                onInspect = { id -> inspect(id) },
                onSeeCheck = {
                    vm.deskWrap.show(workId, chapterId, false)
                    openCheck()
                },
                onHide = { vm.deskWrap.show(workId, chapterId, false) },
                onDiscard = { vm.deskWrap.closeWrap(workId, chapterId) },
                canInspect = deskWrap?.requestId?.let { deskRecords[it] } != null,
            )
        }
    }
}

/** 测试看编辑器正文那一大块重组了几次（键盘动画的每一帧不该都重组）。只在主线程上加。 */
internal object EditorTrace {
    var bodyCompositions = 0
}

/** 光标在一处划线上停稳多久才显示那条规则（光标掠过时不一闪一闪）。 */
private const val CARET_SETTLE = 150L

/**
 * 编辑器（去掉键盘以后）矮于 [COMPACT_ENTER] 时进矮屏（底栏展开的那一排和标签合成一行），高过 [COMPACT_EXIT] 才退出。
 * 中间留一段回差：输入法的候选栏展开收起、切表情面板，剩下的高常在 480dp 上下晃，没有回差就在两种布局之间来回跳。
 */
internal fun compactEditor(height: Dp, wasCompact: Boolean): Boolean =
    if (wasCompact) height <= COMPACT_EXIT else height < COMPACT_ENTER

private val COMPACT_ENTER = 460.dp
private val COMPACT_EXIT = 500.dp

/** 键盘上方那块放什么：一次放一样，换了种类才升起、落下，同一种只换里面的字。 */
private sealed interface EditorPanel {
    data class Rule(val hit: RuleHit) : EditorPanel
    data object Problems : EditorPanel
    data object Format : EditorPanel
    /** 写作台的选中改：挑怎么改、逐处收。 */
    data object Revise : EditorPanel
    /** 体检：本机查的、对照状态、读者快检，一条条定位、让 AI 改这句、不改。 */
    data object Check : EditorPanel
    data object None : EditorPanel
}

/** 选中文字后菜单“⋯”里的一项：打开选中改的面板，挑改法或写一句要怎么改。 */
private const val DESK_REVISE = "选中改"

/** 选字菜单横条上直接点的几种改法。 */
private val QUICK_EDITS = listOf(com.xycs.lingyuereader.ai.WritingTask.EditMode.POLISH, com.xycs.lingyuereader.ai.WritingTask.EditMode.EXPAND, com.xycs.lingyuereader.ai.WritingTask.EditMode.CONDENSE)

/** 光标指着的那条规则：按规则认（停笔重新检查后，命中的位置和对象都是新的）。 */
private data class RuleAt(val key: String)

/** 正文和键盘之间的一条（定稿锁定、伏笔提醒）：长高并淡入，正文框跟着慢慢变矮；减少动效时直接出现。 */
private fun barEnter(): EnterTransition =
    Effects.enter(expandVertically(Motion.standard(Motion.MEDIUM), expandFrom = Alignment.Bottom) + fadeIn(Motion.standard(Motion.SHORT)))

private fun barExit(): ExitTransition =
    Effects.exit(shrinkVertically(Motion.exit(Motion.MEDIUM), shrinkTowards = Alignment.Bottom) + fadeOut(Motion.exit()))

/**
 * 正文里的一处标记：[key] 认的是哪条建议、哪条规则的第几处，不是位置（正文一改位置就变）。
 * [color] 是底色；写作建议另有划线 [line]（按类分线形，颜色 [lineColor]），由 [drawMarkLines] 画，不走文字样式。
 */
private data class TextMark(
    val key: Any,
    val start: Int,
    val end: Int,
    val color: Color,
    val line: SuggestLine? = null,
    val lineColor: Color = Color.Unspecified,
) {
    fun style(alpha: Float) = SpanStyle(background = color.copy(alpha = color.alpha * alpha))
}

/**
 * 按排版结果 [layout] 给带划线的标记画线：每个折行一段，画在基线下方；只画看得见的那几行。
 * [scroll] 是正文现在滚了多少。透明度跟着底色一起淡入淡出（减少动效时直接是 1）。
 */
private fun DrawScope.drawMarkLines(fades: MarkFades, layout: TextLayoutResult?, scroll: Float, desk: DeskPlan? = null) {
    if (layout == null) return
    // 显示的字里插着待收块、选中改加的字：标记按正文算，换成显示的位置再画；排版和这份对不上就这一帧不画。
    val plan = desk?.takeIf { !it.empty }
    if (plan != null && layout.layoutInput.text.length != plan.displayLength) return
    val length = plan?.text?.length ?: layout.layoutInput.text.length
    val below = 3.dp.toPx()
    clipRect {
        fades.forEach { m, alpha ->
            val line = m.line ?: return@forEach
            if (alpha <= 0f || m.start !in 0 until m.end || m.end > length) return@forEach
            val color = m.lineColor.copy(alpha = m.lineColor.alpha * alpha)
            val start = plan?.display(m.start) ?: m.start
            val end = plan?.display(m.end, end = true) ?: m.end
            if (end <= start) return@forEach
            for (l in layout.getLineForOffset(start)..layout.getLineForOffset(end - 1)) {
                if (layout.getLineBottom(l) - scroll < 0f) continue
                if (layout.getLineTop(l) - scroll > size.height) break
                val visibleEnd = layout.getLineEnd(l, visibleEnd = true)
                val from = maxOf(start, layout.getLineStart(l))
                val to = minOf(end, visibleEnd)
                if (to <= from) continue
                val x1 = layout.getHorizontalPosition(from, usePrimaryDirection = true)
                val x2 = if (to >= visibleEnd) layout.getLineRight(l) else layout.getHorizontalPosition(to, usePrimaryDirection = true)
                drawSuggestLine(line, color, minOf(x1, x2), maxOf(x1, x2), layout.getLineBaseline(l) - scroll + below)
            }
        }
    }
}

/** 审稿的待改线、朱印、改过的小墨点，和阅读页上画的一样；字里插着待收块时按显示的位置画。 */
private fun DrawScope.drawReviewInEditor(layout: TextLayoutResult?, spots: List<ReviewSpot>, seal: ReviewSeal, dot: Color, scroll: Float, desk: DeskPlan?) {
    if (layout == null || spots.isEmpty()) return
    val plan = desk?.takeIf { !it.empty }
    if (plan != null && layout.layoutInput.text.length != plan.displayLength) return
    // 上下裁到编辑框，右边留出页边的朱印。
    clipRect(right = size.width + 22.dp.toPx()) {
        translate(top = -scroll) { drawReview(layout, spots, { at -> plan?.display(at) ?: at }, seal, dot, margin = 22.dp.toPx(), visible = scroll..scroll + size.height) }
    }
}

/**
 * 正文标记的淡入淡出：一次检查出来的新标记从无到有，去掉的留在原处淡掉再拿走（[Motion.SHORT]）；
 * 减少动效时直接出现、直接消失。透明度在 OutputTransformation 里读，一变正文的样式就跟着重画。
 */
private class MarkFades(private val scope: CoroutineScope) {
    private val alpha = mutableStateMapOf<Any, Animatable<Float, AnimationVector1D>>()
    /** 正在淡掉的，停在最后的位置。 */
    private val leaving = mutableStateMapOf<Any, TextMark>()
    private var marks by mutableStateOf<List<TextMark>>(emptyList())
    private var shown: Map<Any, TextMark> = emptyMap()

    fun update(next: List<TextMark>) {
        if (next === marks) return
        val now = next.associateBy { it.key }
        marks = next
        if (Effects.noMotion) {
            alpha.clear()
            leaving.clear()
        } else {
            now.keys.filter { it !in shown }.forEach { key ->
                leaving.remove(key)
                fade(key, 1f)
            }
            shown.filterKeys { it !in now }.forEach { (key, mark) ->
                leaving[key] = mark
                fade(key, 0f) {
                    leaving.remove(key)
                    alpha.remove(key)
                }
            }
        }
        shown = now
    }

    private fun fade(key: Any, to: Float, then: () -> Unit = {}) {
        val a = alpha.getOrPut(key) { Animatable(1f - to) }
        scope.launch {
            // 中途又反过来（刚去掉又回来）时这一次被打断，不收尾。
            a.animateTo(to, Motion.standard(Motion.SHORT))
            then()
        }
    }

    /** 正文整个换了样子（排版）：旧标记的位置都不算数了，直接收掉，不在原处淡出；新的按新正文淡入。 */
    fun reset() {
        alpha.clear()
        leaving.clear()
        marks = emptyList()
        shown = emptyMap()
    }

    /** 每处标记和它现在的透明度：还在的用现在的位置，去掉的用最后的位置。 */
    fun forEach(block: (TextMark, Float) -> Unit) {
        marks.forEach { block(it, alpha[it.key]?.value ?: 1f) }
        leaving.values.forEach { block(it, alpha[it.key]?.value ?: 0f) }
    }
}

/**
 * 采纳的改法（审读“按这条让 AI 改”、写作建议、润色这类）换进正文的落点：铺一层 14% 的强调色，
 * 停 [Motion.LANDING_HOLD] 再用 [Motion.LANDING_FADE] 褪掉，和阅读页跳转落点一样；减少动效时亮 2 秒后直接消失。
 * 正文又改了（长度对不上）就不再画：位置已经不准了。
 */
private class FixLanding(private val scope: CoroutineScope) {
    var range by mutableStateOf<IntRange?>(null)
        private set
    /** 换完以后正文多长：长度变了说明又改过，不画。 */
    var length = -1
        private set
    val alpha = Animatable(0f)
    private var job: kotlinx.coroutines.Job? = null

    fun show(r: IntRange, textLength: Int) {
        if (r.isEmpty()) return
        job?.cancel()
        range = r
        length = textLength
        job = scope.launch {
            alpha.snapTo(1f)
            if (Effects.noMotion) delay(2000) else alpha.animateTo(0f, tween(Motion.LANDING_FADE, delayMillis = Motion.LANDING_HOLD, easing = Motion.Standard))
            range = null
        }
    }
}

/** 画 [FixLanding] 的那层淡强调色（在字底下，只重画，不重排整章）。 */
private fun DrawScope.drawFixLanding(landing: FixLanding, layout: TextLayoutResult?, scroll: Float, accent: Color, desk: DeskPlan? = null) {
    val r = landing.range ?: return
    if (layout == null) return
    val plan = desk?.takeIf { !it.empty }
    if (plan != null && layout.layoutInput.text.length != plan.displayLength) return
    val total = plan?.text?.length ?: layout.layoutInput.text.length
    val a = landing.alpha.value
    if (a <= 0f || total != landing.length || r.last >= total) return
    val path = layout.getPathForRange(plan?.display(r.first) ?: r.first, plan?.display(r.last + 1, end = true) ?: (r.last + 1))
    translate(top = -scroll) { drawPath(path, accent.copy(alpha = 0.14f * a)) }
}

/**
 * 换章（上一章、下一章、写下一章）时往哪边滑：往后从右边进来，往前从左边进来，和进下一层、返回一样。
 * 不是同一部作品里换章时返回 null（照栈的深浅定方向）。
 */
internal fun editorStepForward(vm: AppViewModel, from: Screen, to: Screen): Boolean? {
    if (from !is Screen.Editor || to !is Screen.Editor || from.workId != to.workId || from.chapterId == to.chapterId) return null
    val chapters = vm.writing.works.value.firstOrNull { it.id == to.workId }?.chapters ?: return true
    val a = chapters.indexOfFirst { it.id == from.chapterId }
    val b = chapters.indexOfFirst { it.id == to.chapterId }
    // 刚写的下一章可能还没进列表：当往后。
    return a < 0 || b < 0 || b > a
}

/** 检查结果是停笔 0.4 秒后算的：刚删了一大段时，命中的位置可能已经超出正文，夹在正文里面。 */
internal fun clampRange(r: IntRange, length: Int): TextRange {
    val start = r.first.coerceIn(0, length)
    return TextRange(start, (r.last + 1).coerceIn(start, length))
}

/** 插入文字：成对的符号（「」“”『』）插入后光标停在中间；选中了文字时把它包起来。 */
private fun insert(state: TextFieldState, s: String) {
    state.edit {
        val start = minOf(selection.start, selection.end)
        val end = maxOf(selection.start, selection.end)
        val pair = s.length == 2 && s[0] != s[1]
        if (pair) {
            val inner = toString().substring(start, end)
            replace(start, end, "${s[0]}$inner${s[1]}")
            selection = androidx.compose.ui.text.TextRange(start + 1 + inner.length)
        } else {
            replace(start, end, s)
            selection = androidx.compose.ui.text.TextRange(start + s.length)
        }
    }
}

/** 点击：不带涟漪，按下时变灰。 */
@Composable
private fun Modifier.combinedClickableCompat(onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    return this.background(pressHighlight(pressed)).clickable(interactionSource = source, indication = null, onClick = onClick)
}

/**
 * 一章的历史版本：新的在前，写了时间和字数。点开看全文，可以换回那一版（现在的正文会先存一版）。
 */
@Composable
fun WorkHistoryScreen(vm: AppViewModel, workId: String, chapterId: String, docId: String? = null) {
    val here = LocalPageId.current
    val works by vm.writing.works.collectAsStateWithLifecycle()
    val packs by vm.writing.packs.collectAsStateWithLifecycle()
    // 设定包的文档和章节共用历史版本，只是键不同。
    val key = docId?.let(vm.writing::docKey) ?: chapterId
    val title = if (docId != null) packs[workId]?.firstOrNull { it.id == docId }?.title else works.firstOrNull { it.id == workId }?.chapter(chapterId)?.title
    var list by remember { mutableStateOf<List<Snapshot>?>(null) }
    var open by remember { mutableStateOf<Pair<Snapshot, String>?>(null) }
    var loading by remember { mutableStateOf<Snapshot?>(null) }
    LaunchedEffect(workId, key) { list = vm.writing.history(workId, key) }
    LaunchedEffect(loading) {
        val s = loading ?: return@LaunchedEffect
        open = vm.writing.snapshotText(workId, key, s.at)?.let { s to it }
        loading = null
    }
    val rule = (if (docId != null) "每次打开、离开这份文档，以及导入替换、修改中每隔十分钟，都会存一版。" else "每次打开、离开这一章，以及写作中每隔十分钟，都会存一版。") +
        "最多留 ${com.xycs.lingyuereader.data.WorkStore.KEEP_SNAPSHOTS} 版。"

    SubPageScaffold("历史版本", onBack = { vm.back() }) { padding ->
        // 配色在骨架提供的配色里面读。
        val c = LocalGroupedColors.current
        val snaps = list
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            when {
                snaps == null -> item(key = "loading") { LoadingState("正在读历史版本……") }
                snaps.isEmpty() -> item(key = "empty") { EmptyState(LingYueIcons.History, "还没有历史版本", rule) }
                else -> {
                    if (title != null) item(key = "header") { GroupedListHeader(title) }
                    // 一版一格懒加载（一章最多留几十版），连成一张卡片。
                    items(snaps, contentType = { "snapshot" }) { s ->
                        GroupedListCell(s === snaps.first(), s === snaps.last(), gap = 8.dp) {
                            NavRow(whenLabel(s.at), value = wordsText(s.words)) { loading = s }
                        }
                    }
                    item(key = "footer") { GroupedListFooter(rule) }
                }
            }
        }
        open?.let { (s, text) ->
            GlassDialog(show = true, title = whenLabel(s.at), summary = wordsText(s.words), onDismissRequest = { open = null }) {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(text.ifBlank { "（空）" }, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                }
                DialogButtons(
                    onDismiss = { open = null },
                    onConfirm = {
                        open = null
                        val done: () -> Unit = { vm.backFrom(here, otherwise = "已换回${whenLabel(s.at)}那一版") }
                        if (docId != null) vm.writing.restoreDoc(workId, docId, s.at, done)
                        else vm.writing.restore(workId, chapterId, s.at, done)
                    },
                    confirmText = "换回这一版",
                )
            }
        }
    }
}

/** 问题清单在作者打字时停笔多久再重算（检查规则也是停笔 400 毫秒才查）。 */
internal const val PROBLEMS_DEBOUNCE_MS = 300L

/** 本书高频说法停笔多久再查：要读最近十章（有缓存），比规则检查重一点，打字时不跟着算。 */
internal const val REPEAT_DEBOUNCE_MS = 800L
