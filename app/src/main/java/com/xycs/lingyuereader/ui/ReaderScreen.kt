package com.xycs.lingyuereader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.PageTransition
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReaderTheme
import com.xycs.lingyuereader.tts.ReadAloud
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun ReaderScreen(vm: AppViewModel, screen: Screen.Reader) {
    val settings by vm.settings.reader.collectAsStateWithLifecycle()
    val book by vm.reading.book.collectAsStateWithLifecycle()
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

    ReviewUndoTip(vm, snackbar)
    LaunchedEffect(screen.bookId) { vm.reading.ensureLoaded(screen.bookId) }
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
        val pageTransition = vm.settings.appearance.collectAsStateWithLifecycle().value.transition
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

/** 一本打开着的书：把位置、浮层、手势几样状态拿到一起，画书页、画浮层。每样怎么做各在自己的文件里。 */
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
    // 人物表在本机：打开书时读进来，查词时认人名。
    LaunchedEffect(entry.id) { vm.study.loadCharacters() }
    val overlays = remember { ReaderOverlays() }
    val session = remember(screen) { vm.reading.session(entry.id) }
    val place = rememberReadingPlace(session, screen, entry, content, sourceContent, beforeLeaving = overlays::closeMenu)

    val aloud by ReadAloud.state.collectAsStateWithLifecycle()
    val listening = aloud?.takeIf { it.bookId == entry.id }
    // 边看边取的书：读到哪章取哪章。
    LaunchedEffect(entry.id, place.chapterIndex, sourceContent.edition) { vm.online.at(entry.id, place.chapterIndex) }
    SystemBars(darkBackground = palette.isDark, hidden = settings.fullscreen && !overlays.state.menu)

    val turner = remember { Turner() }
    // 听书读进别的章：滚动模式那章就在上下接着，滚过去；不在列表里、或别的翻页方式，换到那一章。
    RunSession(session, place, listening) { chapter, block ->
        if (turner.feed?.show(chapter, block) != true) place.follow(chapter, block)
    }
    val touch = remember { ReaderTouch() }
    val currentSettings by rememberUpdatedState(settings)
    val onTap: (Float) -> Unit = { x -> tapReader(vm, overlays, turner, touch, currentSettings, x) }
    val tracker = rememberSelectionTracker(vm, overlays, touch, place, turner)
    val autoLines = autoScrollLines(vm, settings)
    RunAutoScroll(vm, overlays, place, settings, autoLines, tracker, turner)
    ReaderVolumeKeys(vm, overlays, settings.volumeKeys, playing = listening?.playing == true, turner)

    val loaded = rememberReaderStyles(vm, settings, palette, chinese)
    // 打开着的是自己的作品：审稿。
    val reviewBook = rememberReviewBook(vm, entry.id)
    val insets = readerInsets(settings.fullscreen, reviewing = reviewBook != null, listening = listening?.review == true)
    val images = remember(entry.id) { BookImages { name -> vm.shelf.bookFile(entry.id, name) } }
    DisposableEffect(images) { onDispose { images.close() } }
    // 滚动模式几章同在屏幕上，选的不一定是眼前这章的字；别的翻页方式只管正开着的这一章。
    val selected = rememberSelected(vm)?.takeIf { settings.pageMode == PageMode.SCROLL || it.chapter == place.chapterIndex }

    Box(Modifier.fillMaxSize().background(palette.background).readerGestures(vm, overlays, touch, tracker, settings)) {
        // 书页：正文和页脚。
        ProvideReviewSpots(vm, reviewBook, place) {
            Box(Modifier.fillMaxSize()) {
                ReaderPages(
                    vm, screen, place, overlays, settings, palette, loaded, insets, images, tracker, turner,
                    selected = selected,
                    speaking = listening?.current,
                    speakingChapter = listening?.chapterIndex ?: -1,
                    onTap = onTap,
                )
                ReaderFooter(vm, overlays, place, settings, palette, reviewing = reviewBook != null)
                reviewBook?.let { ReviewHeader(vm, it, place, settings, palette, insets) }
            }
        }
        PinchBubble(touch, settings.fontSize, loaded.styles, palette)
        // 选区两端的把手：盖在正文上面，段末那一行下方的把手也按得到。
        selected?.takeIf { it.handles }?.let { SelectionHandles(tracker, it, palette.accent) }
        PressRingOverlay(touch.ring, palette.accent)
        OnlineChapterNotice(vm, place, entry.id, palette, Modifier.align(Alignment.Center)) { overlays.change { open(ReaderSheet.SwitchSource) } }
        ReaderOverlayHost(
            vm, overlays, place, entry, aloud, settings, palette, loaded.styles, tracker, selected, images,
            autoLines, insets, nightCause, reviewBook,
        )
    }
}

/** 音量键翻页：设置里开了，而且这会儿在纯读书（见 [ReaderOverlayState.volumeKeysTurn]）。 */
@Composable
private fun ReaderVolumeKeys(vm: AppViewModel, overlays: ReaderOverlays, enabled: Boolean, playing: Boolean, turner: Turner) {
    val lookup by vm.words.lookup.collectAsStateWithLifecycle()
    val aiSession by vm.ai.session.collectAsStateWithLifecycle()
    val review by vm.review.panel.collectAsStateWithLifecycle()
    VolumeKeys(enabled && overlays.state.volumeKeysTurn(lookup = lookup != null, ai = aiSession != null, playing = playing, review = review != null)) { forward ->
        turner.turn?.invoke(forward)
    }
}
