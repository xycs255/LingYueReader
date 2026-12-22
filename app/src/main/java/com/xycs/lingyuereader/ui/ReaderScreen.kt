package com.xycs.lingyuereader.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.magnifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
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
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.PageTransition
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReaderTheme
import com.xycs.lingyuereader.data.ReadingOrientation
import com.xycs.lingyuereader.data.ReadingStats
import com.xycs.lingyuereader.data.layoutKey
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.ui.glass.readerSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

@Composable
fun ReaderScreen(vm: AppViewModel, screen: Screen.Reader) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val book by vm.openBook.collectAsStateWithLifecycle()
    // 白天黑夜由应用的深浅色说了算（见 readerShownTheme）：应用是深色就换墨夜；自己开了跟随环境光的，很暗时也换、昏暗时压暗背景；日落后偏暖。
    // 墨水屏 / 省电模式：不读光线传感器，不变暖，书页纯黑白，配色不渐变。
    val eInk = settings.eInk
    val ambient = rememberAmbientLight(settings.ambientLight && !eInk)
    val lightLevel = ambient.level
    val warmth = rememberEveningWarmth(settings.eveningWarmth && !eInk)
    val systemDark = isSystemInDarkTheme()
    // 应用是不是深色：手动选了深色，或跟随系统时系统是深色。
    val appDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    val shown = settings.shownTheme(appDark, systemDark, lightLevel)
    val theme = shown.theme
    val dim = if (lightLevel == LightLevel.DIM && theme != ReaderTheme.NIGHT) 0.9f else 1f
    // 亲手换的配色（主题、自定义颜色）快速过渡；环境光、变暖慢慢来。
    val chosenPalette = Triple(settings.theme, settings.customBackground, settings.customText)
    val palette = if (eInk) Effects.eInkPalette(settings.theme == ReaderTheme.NIGHT) else animatePalette(settings.paletteOf(theme).adjusted(dim, warmth), chosenPalette)

    val snackbar = rememberAppMessages(vm)
    // 关灯看屏最累（Fan 等 2024：10 lx 比 0 lx 疲劳低），持续很暗时提醒一次开灯。
    var lampHinted by remember { mutableStateOf(false) }
    LaunchedEffect(lightLevel) {
        if (lightLevel == LightLevel.DARK && !lampHinted) {
            delay(60_000)
            lampHinted = true
            snackbar.showSnackbar("周围很暗，开一盏灯读起来会更舒服")
        }
    }

    LaunchedEffect(screen.bookId) { vm.ensureLoaded(screen.bookId) }
    KeepScreenOn(settings.keepScreenOn)
    OrientationLock(settings.orientation)
    Brightness(settings.brightness)

    // 阅读页铺满全屏自己处理边距；外面套一层 Scaffold 是为了给底部弹窗和提示条提供宿主。
    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { AppSnackbarHost(snackbar, Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 96.dp)) },
    ) {
        val loaded = book?.takeIf { it.entry.id == screen.bookId }
        val pageTransition = vm.appearance.collectAsStateWithLifecycle().value.transition
        Box(Modifier.fillMaxSize()) {
            if (loaded == null) {
                SystemBars(darkBackground = palette.isDark, hidden = false)
                Box(Modifier.fillMaxSize()) {
                    // 等待时一个呼吸的小墨点；减少动效时不动（墨水屏上一直变只会留残影）。
                    Spinner(Modifier.align(Alignment.Center), size = 28.dp, color = palette.secondary)
                }
            } else {
                CompositionLocalProvider(LocalAmbientLight provides ambient) {
                    Reader(vm, screen, loaded.entry, loaded.content, loaded.sourceContent, loaded.chinese, settings, palette, shown.cause.takeIf { !eInk })
                }
            }
            CoverToPaper(screen.bookId, palette.background, enabled = !Effects.noMotion && pageTransition != PageTransition.NONE)
        }
    }
}

/**
 * 从书架的封面点开书：整页从封面放大（App.kt，[Motion.LONG] 强调缓动）时，上面先铺着封面色，跟着放大褪成纸色；
 * 放大到八成时纸色这层再用 [Motion.MEDIUM] 揭开，正文淡出来。不是从封面点开的（或封面是图片、关了动画）不画。
 * 只画不排版，读的是动画值，不让阅读页重组。
 */
@Composable
private fun CoverToPaper(bookId: String, paper: Color, enabled: Boolean) {
    val tint = remember(bookId) { OpenFrom.takeCoverTint(bookId)?.takeIf { enabled } } ?: return
    val cover = remember(bookId) { Animatable(1f) }
    val veil = remember(bookId) { Animatable(1f) }
    var done by remember(bookId) { mutableStateOf(false) }
    LaunchedEffect(bookId) {
        launch { cover.animateTo(0f, tween(Motion.LONG, easing = Motion.Emphasized)) }
        veil.animateTo(0f, tween(Motion.MEDIUM, delayMillis = Motion.LONG * 4 / 5, easing = Motion.Standard))
        done = true
    }
    if (done) return
    Canvas(Modifier.fillMaxSize()) {
        drawRect(paper, alpha = veil.value)
        drawRect(tint, alpha = cover.value)
    }
}

/** 子组件登记的“翻一页”动作，供点按两侧和音量键共用。 */
private class Turner {
    var turn: ((Boolean) -> Unit)? = null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Reader(
    vm: AppViewModel,
    screen: Screen.Reader,
    entry: BookEntry,
    content: BookContent,
    sourceContent: BookContent,
    chinese: Boolean,
    settings: ReaderSettings,
    palette: ReaderPalette,
    /** 书页没用自己选的配色、换成墨夜的原因（外观面板里写一句）；墨水屏下不写。 */
    nightCause: NightCause?,
) {
    val marks by vm.marks.collectAsStateWithLifecycle()
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    val aiSession by vm.ai.collectAsStateWithLifecycle()
    // 人物表在本机：打开书时读进来，查词时认人名。
    LaunchedEffect(entry.id) { vm.loadCharacters() }
    val customFont = remember(settings.font) { vm.fontFamily(settings.font) }
    // 注音要读字表，后台准备好再用。结果记着是为哪个开关读的：刚打开注音、字表还没读完时算“还在准备”；
    // 读不出字表时不注音，照常排版（不然阅读页一直空着）。
    val pinyinLoad by produceState<Pair<Boolean, com.xycs.lingyuereader.dict.PinyinAnnotator?>?>(null, settings.pinyin) {
        value = settings.pinyin to if (settings.pinyin) vm.pinyinAnnotator() else null
    }
    val annotator = pinyinLoad?.second
    val pinyinPending = settings.pinyin && pinyinLoad?.first != true
    val styles = remember(settings, palette, chinese, customFont, annotator) { ReaderStyles(settings, palette, chinese, customFont, annotator) }
    // 翻页模式分好的页：换章时阅读区重建，这份留着，前后章不必重分。
    val pageCache = remember(content) { PageCache() }
    // 竖排排好的页，同上。
    val verticalCache = remember(content) { ChapterCache<List<VerticalLayout.VPage>>() }
    // 正在翻的那一页翻到哪：书页厚度跟着它走。
    val pageTurn = remember(content) { PageTurn() }
    val overlays = remember { ReaderOverlays() }
    val place = rememberReadingPlace(vm, screen, entry, content, sourceContent, beforeLeaving = overlays::closeMenu)
    val chapterIndex = place.chapterIndex
    val chapter = place.chapter
    SaveReading(vm, place, entry.id, screen.seq)
    // 本章正文：没在内存里时到后台读（读盘、繁简转换），滚动模式读好之前只露出纸。拿着它，免得软引用被回收后又在界面线程上重读。
    var chapterBlocks by remember(chapter) { mutableStateOf(chapter.takeIf { it.isLoaded }?.blocks) }
    // 后台读写用应用的那一份（AppDispatchers.io）：界面测试的空闲资源看得见，等它读完再往下查。
    val appContext = LocalContext.current
    val io = remember(appContext) { AppContainer.of(appContext).dispatchers.io }
    LaunchedEffect(chapter) {
        if (chapterBlocks == null) chapterBlocks = withContext(io) { chapter.blocks }
    }
    // 竖排画字用的字体：导入的字体要读整个文件，到后台读；内置字体不读文件，直接给。读好之前竖排不排版。
    var verticalFace by remember(settings.font, settings.serif) {
        mutableStateOf(if (settings.font.isEmpty()) vm.cardTypeface(settings) else null)
    }
    val vertical = settings.pageMode == PageMode.VERTICAL
    LaunchedEffect(settings.font, settings.serif, vertical) {
        if (vertical && verticalFace == null) verticalFace = withContext(io) { vm.cardTypeface(settings) }
    }
    val turner = remember { Turner() }

    val aloud by ReadAloud.state.collectAsStateWithLifecycle()
    val listening = aloud?.takeIf { it.bookId == entry.id }
    val speaking = listening?.takeIf { it.chapterIndex == chapterIndex }?.current
    // 听书读进下一章时，阅读页跟着换章。只跟“正在读、并且章号真的变了”的那一下：
    // 第一次组合（比如听书暂停着，从搜索结果跳到别的章）不把读者弹回听书所在的章。
    val heard = remember { object { var chapter = listening?.chapterIndex } }
    LaunchedEffect(listening?.chapterIndex) {
        val l = listening
        val target = followListening(heard.chapter, l?.chapterIndex, l?.playing == true, chapterIndex)
        heard.chapter = l?.chapterIndex
        if (target != null) vm.replaceTop(Screen.Reader(entry.id, target, l?.current?.block))
    }
    SystemBars(darkBackground = palette.isDark, hidden = settings.fullscreen && !overlays.state.menu)
    val readingStats by vm.readingStats.collectAsStateWithLifecycle()
    val speed = remember(readingStats) { ReadingStats.charsPerMinute(readingStats) }
    val chapterLeft = remember(place.pos.fraction, chapter, speed) {
        val minutes = (1f - place.pos.fraction.coerceIn(0f, 1f)) * chapter.charCount / speed
        when {
            chapter.charCount == 0 -> null // 漫画、PDF 没有文字，估不出时间
            minutes < 1f -> "本章不到 1 分钟"
            else -> "本章余 ${kotlin.math.ceil(minutes).toInt()} 分钟"
        }
    }

    // 跳过来的那一段：亮一下再慢慢褪掉（墨水屏上不渐变，亮两秒后消失）。
    val landing = remember(screen) { Animatable(if (screen.highlight && screen.blockIndex != null) 1f else 0f) }
    LaunchedEffect(screen) {
        if (landing.value <= 0f) return@LaunchedEffect
        if (Effects.noMotion) {
            delay(2000)
            landing.snapTo(0f)
        } else {
            landing.animateTo(0f, tween(Motion.LANDING_FADE, delayMillis = Motion.LANDING_HOLD, easing = Motion.Standard))
        }
    }
    val currentSettings by rememberUpdatedState(settings)
    val textSelection by vm.selection.collectAsStateWithLifecycle()
    // 点击区域要知道点在多高：按下时在最外层记下（各处传进来的只有横向位置）。
    val touch = remember { object { var y = 0.5f } }
    val onTap: (Float) -> Unit = { x ->
        val action = tapActionAt(currentSettings.tapZones, x, touch.y)
        when (val tap = overlays.state.tap(vm.selection.value != null, currentSettings.tapToTurn, action)) {
            ReaderTap.ClearSelection -> vm.clearSelection()
            is ReaderTap.TurnPage -> turner.turn?.invoke(tap.forward)
            is ReaderTap.Overlays -> overlays.change { tap.state }
            ReaderTap.Nothing -> {}
        }
    }
    // 双指捏合调字号：捏的时候只显示字号，松手再重新排版。
    var pinchSize by remember { mutableStateOf<Float?>(null) }
    val haptic = LocalHapticFeedback.current
    // 长按正文选出按住的词，松手就查；不松手拖动是自由划选（可跨段落，拖到上下边缘自动滚动），
    // 松手后可拖两端把手微调。
    val density = LocalDensity.current
    val edgePx = with(density) { 56.dp.toPx() }
    val viewConfig = androidx.compose.ui.platform.LocalViewConfiguration.current
    // 拖把手时手指在把手上，对应的字在手指上方约这么高。
    val liftPx = with(density) { 30.dp.toPx() }
    val selectHaptic = LocalHapticFeedback.current
    val pressRing = remember { PressRing() }
    val ringScope = rememberCoroutineScope()
    val tracker = remember(vm, chapterIndex) {
        SelectionTracker(
            onPress = { block, char ->
                // 长按选中一个词：轻震一下，蓄力环迸开，告诉手指已经抓住了。
                selectHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                pressRing.burst(ringScope)
                // 开始选字就收起菜单，免得挡住操作条。
                overlays.closeMenu()
                vm.pressText(chapterIndex, block, char)
            },
            onDrag = vm::dragText,
            onRelease = vm::releaseText,
            onHandle = vm::moveSelectionHandle,
        )
    }
    // 划选、拖把手时选区每变一格轻震一下（系统和 Compose 都这样），手指能感觉到走了几个字。
    val selectionEnds = textSelection?.let { it.start to it.end }
    var lastEnds by remember { mutableStateOf(selectionEnds) }
    LaunchedEffect(selectionEnds) {
        if (selectionEnds != null && lastEnds != null && selectionEnds != lastEnds && tracker.mode != null && tracker.moved) {
            selectHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        lastEnds = selectionEnds
    }
    // 拖到上下边缘：滚动模式下一直滚，滚的同时按手指位置更新选区。
    LaunchedEffect(tracker, tracker.edge) {
        val dir = tracker.edge
        while (dir != 0 && tracker.mode != null) {
            val scroll = tracker.scroller ?: break
            scroll(dir * edgePx * 0.2f)
            tracker.retrack(edgePx, liftPx)
            delay(16)
        }
    }
    // 自动滚动：滚动模式按“每分钟几行”匀速滚，翻页模式按同样的速度定时翻页；
    // 菜单、面板、划选打开时暂停；章末接着下一章，书末停下。
    val readingStatsForSpeed by vm.readingStats.collectAsStateWithLifecycle()
    val linePx = with(density) { (settings.fontSize * settings.lineHeight).sp.toPx() }
    val autoLines = settings.autoScrollLines.takeIf { it > 0f }
        ?: autoScrollLinesFor(ReadingStats.charsPerMinute(readingStatsForSpeed), charsPerLine = 16f)
    val autoActive = overlays.state.autoRuns(selecting = textSelection != null)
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
                // 换章后新的列表还没登记滚动函数，等下一帧。
                val got = tracker.scroller?.invoke(want) ?: continue
                if (got < want * 0.5f) {
                    // 滚到章末：有下一章就接着读，没有就停。
                    if (chapterIndex < content.chapters.lastIndex) place.goTo(chapterIndex + 1) else overlays.change { stopAutoScroll() }
                    break
                }
            }
        } else {
            val height = tracker.root?.size?.height?.toFloat() ?: 0f
            // 页面上下各留了一点边距，按八成五的高度估算一页几行。
            val linesPerPage = (height * 0.85f / linePx).coerceAtLeast(3f)
            while (true) {
                delay(autoPageMillis(linesPerPage, autoLines))
                if (place.pos.chapter >= content.chapters.lastIndex && place.pos.fraction >= 0.999f) {
                    overlays.change { stopAutoScroll() }
                    break
                }
                turner.turn?.invoke(true)
            }
        }
    }
    val lookup by vm.lookup.collectAsStateWithLifecycle()
    // 音量键翻页只在纯读书时：开着查词、AI、注释等面板，或者正在听书时，音量键调音量。
    VolumeKeys(
        settings.volumeKeys && overlays.state.volumeKeysTurn(lookup = lookup != null, ai = aiSession != null, playing = listening?.playing == true),
    ) { forward -> turner.turn?.invoke(forward) }
    val selected = textSelection?.takeIf { it.chapterIndex == chapterIndex }
        ?.let { Highlight(it.start.block, it.start.char, it.end.block, it.end.char, handles = !it.dragging) }
        ?: lookup?.takeIf { it.chapterIndex == chapterIndex }?.let { l -> l.range?.let { Highlight(l.block, it.first, l.block, it.last, handles = false) } }

    // 内容区的上下边距不随状态栏显隐变化，否则一开菜单翻页模式就要重新分页。
    val bars = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues()
    val navBars = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues()
    val topInset = (if (settings.fullscreen) 0.dp else bars.calculateTopPadding()) + 16.dp
    val bottomInset = navBars.calculateBottomPadding() + 28.dp

    val images = remember(entry.id) { BookImages { name -> vm.bookFile(entry.id, name) } }
    DisposableEffect(images) { onDispose { images.close() } }
    val screenHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.background)
            .onGloballyPositioned {
                tracker.root = it
                tracker.dp = density.density
                tracker.touchSlop = viewConfig.touchSlop
                tracker.lensHalfWidth = with(density) { 58.dp.toPx() }
            }
            // 选字开始后，手指的移动和松手都在这里统一处理（抢在列表滚动、翻页之前）。
            .pointerInput(tracker) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press) {
                            event.changes.firstOrNull()?.let { touch.y = it.position.y / size.height.coerceAtLeast(1) }
                        }
                        // 手指在哪：放大镜跟着它。
                        event.changes.firstOrNull()?.let { tracker.finger = if (it.pressed) it.position else Offset.Unspecified }
                        if (tracker.mode == null) continue
                        val change = event.changes.firstOrNull() ?: continue
                        change.consume()
                        if (change.pressed) tracker.track(change.position, edgePx, liftPx, change.uptimeMillis) else tracker.finish(change.uptimeMillis)
                    }
                }
            }
            // 长按蓄力环：按住超过 0.15 秒，手指周围出现一圈慢慢画满，满了就选中；移动或松手就消失。
            .pointerInput(Unit) {
                val slop = viewConfiguration.touchSlop
                val timeout = viewConfiguration.longPressTimeoutMillis
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    if (Effects.noMotion || !overlays.state.pressRing || !tracker.overText(down.position)) return@awaitEachGesture
                    pressRing.start(down.position, ringScope, timeout)
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull() ?: break
                        if (e.changes.size > 1 || !c.pressed || (c.position - down.position).getDistance() > slop) break
                    }
                    pressRing.cancel(ringScope)
                }
            }
            .then(
                // Robolectric 里的系统放大镜显示后一收起就崩（没有真正的 Surface），测试环境不挂。
                if (android.os.Build.FINGERPRINT == "robolectric") {
                    Modifier
                } else {
                    Modifier.magnifier(
                        sourceCenter = { tracker.lens },
                        // 放大镜在正在选的那一行上方；太靠上时放到下方。
                        magnifierCenter = {
                            val src = tracker.lens
                            if (!src.isSpecified) Offset.Unspecified
                            else {
                                val lift = 60.dp.toPx()
                                if (src.y - lift < 48.dp.toPx()) src + Offset(0f, lift) else src - Offset(0f, lift)
                            }
                        },
                        zoom = 1.35f,
                        size = DpSize(116.dp, 44.dp),
                        // 放大镜是胶囊形：圆角取高度的一半。
                        cornerRadius = 22.dp,
                    )
                },
            )
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var startDistance = 0f
                    var startSize = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size < 2) continue
                        val d = (pressed[0].position - pressed[1].position).getDistance()
                        if (startDistance <= 0f) {
                            startDistance = d.coerceAtLeast(1f)
                            startSize = currentSettings.fontSize
                            vm.clearSelection()
                        }
                        val next = (startSize * d / startDistance).coerceIn(14f, 30f)
                        // 每跨过一个整数字号轻轻震一下。
                        if (kotlin.math.round(next) != kotlin.math.round(pinchSize ?: startSize)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        pinchSize = next
                        // 两指在捏：不让下面的列表滚动、翻页、选字。
                        event.changes.forEach { it.consume() }
                    }
                    pinchSize?.let { size -> vm.updateSettings { it.copy(fontSize = kotlin.math.round(size)) } }
                    pinchSize = null
                }
            },
    ) {
        // 书页：正文和状态行。
        Box(Modifier.fillMaxSize()) {
        val landingBlock = screen.blockIndex ?: -1
        CompositionLocalProvider(
            LocalLanding provides remember(landingBlock, landing) { Landing(landingBlock) { landing.value } },
            LocalBookImages provides images,
            LocalImageMaxHeight provides screenHeight * 0.8f,
            LocalImageZoom provides { overlays.change { copy(zoomed = it) } },
        ) {
            if (settings.pageMode == PageMode.SCROLL) {
                // 注音的字表、本章正文都在后台读：读好之前不排版。不然先按没有拼音排、恢复了位置，
                // 字表到了行高一变，阅读位置就在段内往前漂（翻页模式同理，见下面）。
                if (pinyinPending || chapterBlocks == null) {
                    Unit
                } else key(screen, content, settings.layoutKey) {
                    val start = remember { place.pos }
                    val listState = rememberLazyListState(start.item, start.offset)
                    ScrollReader(
                        chapter = chapter,
                        chapterIndex = chapterIndex,
                        nextTitle = content.chapters.getOrNull(chapterIndex + 1)?.title,
                        styles = styles,
                        marks = marks,
                        listState = listState,
                        topInset = topInset,
                        bottomInset = bottomInset,
                        onTap = onTap,
                        selector = tracker,
                        startItem = start.item,
                        startChar = start.char,
                        onFootnote = { overlays.change { copy(footnote = it) } },
                        selected = selected,
                        onPosition = { item, _, char, fraction ->
                            place.pos = Position(chapterIndex, item, 0, char, fraction, "${(fraction * 100).toInt()}%")
                        },
                        onNext = { place.goTo(chapterIndex + 1) },
                        registerTurner = { turner.turn = it },
                        registerScroller = { tracker.scroller = it },
                        speaking = speaking,
                        onCompanion = { overlays.change { copy(aiTool = AiTool.COMPANION) } }.takeIf { aiConfig.ready },
                    )
                }
            } else {
                // 书页夹在两摞纸中间（书页厚度），翻页时两摞跟着换。
                val turnedReader: @Composable () -> Unit = {
                    // 注音的字表在后台读：读好之前不分页，免得先按没有拼音分一次、字表到了再分一次，页码对不上。
                    if (pinyinPending) {
                        Unit
                    } else if (settings.pageMode == PageMode.VERTICAL) {
                        val typeface = verticalFace
                        // 导入的字体还在后台读：读好之前不排版（和等注音字表一样），免得先按别的字体分一次页。
                        if (typeface == null) Unit else key(screen, content, settings.layoutKey) {
                            val start = remember { place.pos }
                            VerticalReader(
                                content = content,
                                chapterIndex = chapterIndex,
                                start = PageStart(start.block, start.char, place.fromEnd && start == place.initial),
                                styles = styles,
                                typeface = typeface,
                                marks = marks,
                                topInset = topInset,
                                bottomInset = bottomInset,
                                onTap = onTap,
                                onLongPress = { block, char -> vm.lookupAt(chapterIndex, block, char) },
                                onPosition = { block, char, fraction, label ->
                                    place.pos = Position(chapterIndex, block + HEADER_ITEMS, 0, char, fraction, label)
                                },
                                onChapterChange = place::turnInto,
                                registerTurner = { turner.turn = it },
                                speaking = speaking,
                                turn = pageTurn,
                                selected = lookup?.takeIf { it.chapterIndex == chapterIndex }?.let { l -> l.range?.let { l.block to it } },
                                pageCache = verticalCache,
                            )
                        }
                    } else {
                        // 翻页模式的分页取决于排版设置，设置一变就从当前位置重新分页。
                        // 只在排版设置变化时重新分页；配色随环境渐变时不必。
                        key(screen, content, settings.layoutKey) {
                            val start = remember { place.pos }
                            PagedReader(
                                content = content,
                                chapterIndex = chapterIndex,
                                start = PageStart(start.block, start.char, place.fromEnd && start == place.initial),
                                styles = styles,
                                mode = settings.pageMode,
                                marks = marks,
                                // 每页顶上留出页眉。
                                topInset = topInset + PAGE_HEADER,
                                bottomInset = bottomInset,
                                onTap = onTap,
                                selector = tracker,
                                onFootnote = { overlays.change { copy(footnote = it) } },
                                selected = selected,
                                onPosition = { block, char, fraction, label ->
                                    place.pos = Position(chapterIndex, block + HEADER_ITEMS, 0, char, fraction, label)
                                },
                                onChapterChange = place::turnInto,
                                registerTurner = { turner.turn = it },
                                speaking = speaking,
                                pageCache = pageCache,
                                turn = pageTurn,
                            )
                        }
                    }
                }
                if (settings.pageEdges) {
                    BookEdges(
                        fraction = place.bookFraction,
                        pageShare = pageTurn.chapterShare * place.weights.weightOf(chapter) / place.weights.total.coerceAtLeast(1),
                        turn = pageTurn,
                        mode = settings.pageMode,
                        palette = palette,
                        rightToLeft = settings.pageMode == PageMode.VERTICAL,
                        thickness = remember(content) { bookThickness(place.weights.total) },
                        content = turnedReader,
                    )
                } else {
                    turnedReader()
                }
            }
        }

        // 菜单的底栏盖在页脚上时，页脚淡掉，不在底栏下面露出半行字。
        val footerAlpha by animateFloatAsState(if (overlays.state.menu) 0f else 1f, Motion.standard(Motion.SHORT), label = "footer")
        StatusLine(
            chapter.title,
            // 左边已经写了章名，右边只写本章第几页和还剩多久（不再写“第几章 / 共几章”，免得和页码挤成“1/3 · 1/3 页”）。
            // 翻页模式的“N/M 页”前面加“第”；滚动模式的百分比原样写。
            listOfNotNull(place.pos.label.ifEmpty { null }?.let { if (it.endsWith("页")) "第 $it" else it }, chapterLeft).joinToString(" · "),
            palette,
            Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = footerAlpha },
            place.bookFraction,
            // 系统状态栏藏起来时，页脚补上时间和电量。
            clock = settings.fullscreen,
            backdrop = settings.pageMode == PageMode.SCROLL,
        )
        }


        // 捏合时的字号气泡：弹出来，里面的“永”字跟着变大变小。
        var bubbleSize by remember { mutableFloatStateOf(settings.fontSize) }
        pinchSize?.let { bubbleSize = it }
        AnimatedVisibility(
            visible = pinchSize != null,
            enter = Effects.enter(scaleIn(Motion.pop(), initialScale = 0.7f) + fadeIn(Motion.standard(Motion.SHORT))),
            exit = Effects.exit(scaleOut(Motion.exit(), targetScale = 0.85f) + fadeOut(Motion.exit())),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Row(
                Modifier
                    .readerSurface(Radius.Full, palette)
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("永", color = palette.text, fontSize = kotlin.math.round(bubbleSize).sp, fontFamily = styles.fontFamily)
                Text("字号 ${kotlin.math.round(bubbleSize).toInt()}", color = palette.secondary, fontSize = TypeScale.Body, modifier = Modifier.padding(start = 12.dp))
            }
        }
        // 选区两端的把手：盖在正文上面，段末那一行下方的把手也按得到。
        selected?.takeIf { it.handles }?.let { SelectionHandles(tracker, it, palette.accent) }
        PressRingOverlay(pressRing, palette.accent)
        ReaderOverlayHost(
            vm, overlays, place, entry, aloud, settings, palette, styles, tracker, selected, images,
            autoLines, topInset, bottomInset, nightCause,
        )
    }
}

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
        else scope.launch { go(withContext(io) { target.blocks.size }) }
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

/** 长按蓄力环的状态：在哪、画了多少、是否正在迸开。 */
private class PressRing {
    var at by mutableStateOf(Offset.Unspecified)
    val progress = Animatable(0f)
    val burst = Animatable(0f)
    private var job: kotlinx.coroutines.Job? = null

    fun start(position: Offset, scope: kotlinx.coroutines.CoroutineScope, longPressMillis: Long) {
        job?.cancel()
        job = scope.launch {
            burst.snapTo(0f)
            progress.snapTo(0f)
            // 快速点按不出现，按住了才开始画。
            delay(150)
            at = position
            // 线性是有意的：这圈是“还要按多久”的进度，和系统长按时长一一对应，画满的那一刻正好选中。
            // 换成缓动曲线会先快后慢，看着快满了却迟迟不选中，所以不用 Motion 的缓动；时长取自系统，不是写死的数。
            progress.animateTo(1f, tween((longPressMillis - 150).toInt().coerceAtLeast(100), easing = LinearEasing))
        }
    }

    fun cancel(scope: kotlinx.coroutines.CoroutineScope) {
        if (burst.isRunning) return
        job?.cancel()
        scope.launch {
            at = Offset.Unspecified
            progress.snapTo(0f)
        }
    }

    /** 长按生效：环迸开淡出。 */
    fun burst(scope: kotlinx.coroutines.CoroutineScope) {
        if (!at.isSpecified) return
        job?.cancel()
        job = scope.launch {
            progress.snapTo(1f)
            burst.snapTo(0f)
            burst.animateTo(1f, tween(Motion.MEDIUM, easing = Motion.Standard))
            at = Offset.Unspecified
            burst.snapTo(0f)
            progress.snapTo(0f)
        }
    }
}

@Composable
private fun PressRingOverlay(ring: PressRing, color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val c = ring.at
        if (!c.isSpecified) return@Canvas
        val r = 12.5.dp.toPx()
        val b = ring.burst.value
        if (b > 0f) {
            drawCircle(color.copy(alpha = 0.36f * (1f - b)), radius = r * (1f + 0.3f * b), center = c, style = Stroke(2.dp.toPx()))
            return@Canvas
        }
        val p = ring.progress.value
        if (p <= 0f) return@Canvas
        val stroke = 2.dp.toPx()
        drawCircle(color.copy(alpha = 0.22f), radius = r, center = c, style = Stroke(stroke))
        drawArc(
            color.copy(alpha = 0.75f),
            startAngle = -90f,
            sweepAngle = 360f * p,
            useCenter = false,
            topLeft = c - Offset(r, r),
            size = Size(r * 2, r * 2),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun StatusLine(
    title: String,
    label: String,
    palette: ReaderPalette,
    modifier: Modifier,
    bookFraction: Float = 0f,
    clock: Boolean = false,
    /** 滚动模式正文会滚到页脚底下，要垫一层底色；翻页模式书页本来就停在页脚上面，不垫，免得盖住两侧的书口。 */
    backdrop: Boolean = true,
) {
    // 读到下一处时，全书进度线顺滑地走过去，而不是一格格跳：滚动时一小步一小步来，匀速跟上、不拖尾；跳章这种大步才缓动过去。
    val shown = remember { Animatable(bookFraction) }
    LaunchedEffect(bookFraction) {
        val step = abs(bookFraction - shown.value)
        when {
            Effects.noMotion || step < 0.0005f -> shown.snapTo(bookFraction)
            step < 0.02f -> shown.animateTo(bookFraction, tween(Motion.SHORT, easing = LinearEasing))
            else -> shown.animateTo(bookFraction, Motion.standard(Motion.MEDIUM))
        }
    }
    // 页脚：一根全书进度细线，下面一行小字——左边章名，右边页码和本章还剩多久。
    Column(
        modifier
            .fillMaxWidth()
            .background(if (backdrop) palette.background.copy(alpha = 0.92f) else Color.Transparent)
            .semantics { contentDescription = "全书已读 ${(bookFraction * 100).toInt()}%" }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 28.dp, end = 28.dp, top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(1.dp).drawBehind {
                drawRect(palette.text.copy(alpha = 0.12f))
                drawRect(palette.accent, size = Size(size.width * shown.value, size.height))
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = palette.secondary, fontSize = TypeScale.Micro, letterSpacing = 0.04.em, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(label, color = palette.secondary, fontSize = TypeScale.Micro, letterSpacing = 0.04.em)
            if (clock) {
                Text(rememberClock(), color = palette.secondary, fontSize = TypeScale.Micro)
                rememberBattery()?.let { Text("$it%", color = palette.secondary, fontSize = TypeScale.Micro) }
            }
        }
    }
}

/** 当前时间“HH:mm”，在每分钟开始时更新。 */
@Composable
private fun rememberClock(): String {
    val format = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
    val time by produceState(format.format(java.util.Date())) {
        while (true) {
            val now = System.currentTimeMillis()
            value = format.format(java.util.Date(now))
            delay(60_000 - now % 60_000)
        }
    }
    return time
}

/** 电量百分比；系统广播是粘性的，注册时立即拿到当前值，之后随变化更新。 */
@Composable
private fun rememberBattery(): Int? {
    val context = LocalContext.current
    var level by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val l = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                if (l >= 0 && scale > 0) level = l * 100 / scale
            }
        }
        val sticky = androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sticky?.let { receiver.onReceive(context, it) }
        onDispose { context.unregisterReceiver(receiver) }
    }
    return level
}

/** 状态栏图标深浅随阅读背景；全屏时隐藏状态栏，从顶部下滑可临时呼出。 */
@Composable
private fun SystemBars(darkBackground: Boolean, hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(darkBackground, hidden) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousStatus = controller?.isAppearanceLightStatusBars
        val previousNavigation = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = !darkBackground
        controller?.isAppearanceLightNavigationBars = !darkBackground
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) controller?.hide(WindowInsetsCompat.Type.statusBars()) else controller?.show(WindowInsetsCompat.Type.statusBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.statusBars())
            if (previousStatus != null) controller?.isAppearanceLightStatusBars = previousStatus
            if (previousNavigation != null) controller?.isAppearanceLightNavigationBars = previousNavigation
        }
    }
}

/** 阅读页单独的屏幕亮度；离开阅读页恢复系统亮度。 */
@Composable
private fun Brightness(value: Float) {
    val activity = LocalActivity.current
    DisposableEffect(value) {
        val window = activity?.window
        window?.attributes = window?.attributes?.apply {
            screenBrightness = if (value < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else value.coerceIn(0.01f, 1f)
        }
        onDispose {
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}

@Composable
private fun VolumeKeys(enabled: Boolean, onTurn: (Boolean) -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val current by rememberUpdatedState(onTurn)
    DisposableEffect(activity, enabled) {
        activity.volumeKeyHandler = if (enabled) { forward -> current(forward) } else null
        onDispose { activity.volumeKeyHandler = null }
    }
}

/** 阅读页锁定方向，离开阅读页恢复跟随系统。 */
@Composable
private fun OrientationLock(orientation: ReadingOrientation) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(orientation) {
        activity.requestedOrientation = when (orientation) {
            ReadingOrientation.SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ReadingOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ReadingOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
