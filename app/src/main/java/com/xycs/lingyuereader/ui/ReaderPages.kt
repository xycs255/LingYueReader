package com.xycs.lingyuereader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Position
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.Utterance
import com.xycs.lingyuereader.data.layoutKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 正文的上下边距。不随状态栏显隐变化，否则一开菜单翻页模式就要重新分页。 */
@Immutable
internal data class ReaderInsets(
    val top: Dp,
    val bottom: Dp,
    /** 审稿的页眉占了多高（不含状态栏）；平时为 0。 */
    val header: Dp = 0.dp,
    /** 听稿的面板盖住了页底多高：翻页时这一块不排字，滚动时让正在读的那句露在面板上面。 */
    val covered: Dp = 0.dp,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun readerInsets(fullscreen: Boolean, reviewing: Boolean = false, listening: Boolean = false): ReaderInsets {
    val bars = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues()
    val navBars = WindowInsets.navigationBarsIgnoringVisibility.asPaddingValues()
    return ReaderInsets(
        top = (if (fullscreen) 0.dp else bars.calculateTopPadding()) + if (reviewing) REVIEW_HEADER else 16.dp,
        bottom = navBars.calculateBottomPadding() + 28.dp,
        header = if (reviewing) REVIEW_HEADER else 0.dp,
        covered = if (listening) LISTEN_PANEL else 0.dp,
    )
}

/** 正文样式；[pending] 时注音的字表还在读，先不要排版（不然字表到了行高一变又要重排，页码、位置对不上）。 */
@Immutable
internal class LoadedStyles(val styles: ReaderStyles, val pending: Boolean)

@Composable
internal fun rememberReaderStyles(vm: AppViewModel, settings: ReaderSettings, palette: ReaderPalette, chinese: Boolean): LoadedStyles {
    val customFont = remember(settings.font) { vm.settings.fontFamily(settings.font) }
    // 注音要读字表，后台准备好再用。结果记着是为哪个开关读的：刚打开注音、字表还没读完时算“还在准备”；
    // 读不出字表时不注音，照常排版（不然阅读页一直空着）。
    val pinyinLoad by produceState<Pair<Boolean, com.xycs.lingyuereader.dict.PinyinAnnotator?>?>(null, settings.pinyin) {
        value = settings.pinyin to if (settings.pinyin) vm.dictionaries.pinyinAnnotator() else null
    }
    val annotator = pinyinLoad?.second
    val styles = remember(settings, palette, chinese, customFont, annotator) { ReaderStyles(settings, palette, chinese, customFont, annotator) }
    return LoadedStyles(styles, pending = settings.pinyin && pinyinLoad?.first != true)
}

/** 正在选的、正在查的字：划选优先，没有划选时是查词面板开着的那个词。 */
@Composable
internal fun rememberSelected(vm: AppViewModel): Highlight? {
    val textSelection by vm.words.selection.collectAsStateWithLifecycle()
    val lookup by vm.words.lookup.collectAsStateWithLifecycle()
    return textSelection?.let { Highlight(it.chapterIndex, it.start.block, it.start.char, it.end.block, it.end.char, handles = !it.dragging) }
        ?: lookup?.let { l -> l.range?.let { Highlight(l.chapterIndex, l.block, it.first, l.block, it.last, handles = false) } }
}

/** 跳过来的那一段：亮一下再慢慢褪掉（墨水屏上不渐变，亮两秒后消失）。 */
@Composable
private fun rememberLanding(screen: Screen.Reader): Landing {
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
    val landingBlock = screen.blockIndex ?: -1
    return remember(landingBlock, landing) { Landing(landingBlock) { landing.value } }
}

/**
 * 书页：正文按翻页方式交给滚动、翻页、竖排三种阅读区之一，读到哪报给 [place]。
 * 不读 [ReadingPlace.pos]：位置一直在变，读了就每次重排这一整块；要位置的（书口、页脚）各自在小块里读。
 */
@Composable
internal fun ReaderPages(
    vm: AppViewModel,
    screen: Screen.Reader,
    place: ReadingPlace,
    overlays: ReaderOverlays,
    settings: ReaderSettings,
    palette: ReaderPalette,
    loaded: LoadedStyles,
    insets: ReaderInsets,
    images: BookImages,
    tracker: SelectionTracker,
    turner: Turner,
    /** 正在选的、正在查的字。 */
    selected: Highlight?,
    /** 听书时正在读的一句，和它在哪一章。 */
    speaking: Utterance?,
    speakingChapter: Int,
    onTap: (xFraction: Float) -> Unit,
) {
    val content = place.content
    // 翻页模式分好的页：换章时阅读区重建，这份留着，前后章不必重分。
    val pageCache = remember(content) { PageCache() }
    // 竖排排好的页，同上。
    val verticalCache = remember(content) { ChapterCache<List<VerticalLayout.VPage>>() }
    // 正在翻的那一页翻到哪：书页厚度跟着它走。
    val pageTurn = remember(content) { PageTurn() }
    val screenHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    CompositionLocalProvider(
        LocalLanding provides rememberLanding(screen),
        LocalBookImages provides images,
        LocalImageMaxHeight provides screenHeight * 0.8f,
        LocalImageZoom provides { overlays.change { copy(zoomed = it) } },
    ) {
        if (settings.pageMode == PageMode.SCROLL) {
            ScrollPages(vm, screen, place, overlays, settings, loaded, insets, images, tracker, turner, selected, speaking, speakingChapter, onTap)
        } else {
            KeepChapterLoaded(place)
            val spoken = speaking.takeIf { speakingChapter == place.chapterIndex }
            // 书页夹在两摞纸中间（书页厚度），翻页时两摞跟着换。
            PagesBetweenEdges(place, settings, palette, pageTurn) {
                if (settings.pageMode == PageMode.VERTICAL) {
                    VerticalPages(vm, screen, place, settings, loaded, insets, turner, spoken, pageTurn, verticalCache, onTap)
                } else {
                    TurnedPages(vm, screen, place, overlays, settings, loaded, insets, tracker, turner, selected, spoken, pageTurn, pageCache, onTap)
                }
            }
        }
    }
}

/** 翻页、竖排：本章正文没在内存里时到后台读好拿着，免得软引用被回收后又在界面线程上重读。 */
@Composable
private fun KeepChapterLoaded(place: ReadingPlace) {
    val chapter = place.chapter
    val blocks = remember(chapter) { mutableStateOf(chapter.takeIf { it.isLoaded }?.blocks) }
    val io = readerIo()
    LaunchedEffect(chapter) {
        if (blocks.value == null) blocks.value = readAgain { withContext(io) { chapter.blocks } }
    }
}

/** 开了书页厚度时把书页夹进两摞纸；读到哪只在这里读，不带着正文重组。 */
@Composable
private fun PagesBetweenEdges(place: ReadingPlace, settings: ReaderSettings, palette: ReaderPalette, turn: PageTurn, pages: @Composable () -> Unit) {
    if (!settings.pageEdges) {
        pages()
        return
    }
    val weights = place.weights
    BookEdges(
        fraction = place.bookFraction,
        pageShare = turn.chapterShare * weights.weightOf(place.chapter) / weights.total.coerceAtLeast(1),
        turn = turn,
        mode = settings.pageMode,
        palette = palette,
        rightToLeft = settings.pageMode == PageMode.VERTICAL,
        thickness = remember(place.content) { bookThickness(weights.total) },
        content = pages,
    )
}

/** 滚动模式：从 [place] 那里开始排，往后滚到别的章只是位置变了，正文不重建。 */
@Composable
private fun ScrollPages(
    vm: AppViewModel,
    screen: Screen.Reader,
    place: ReadingPlace,
    overlays: ReaderOverlays,
    settings: ReaderSettings,
    loaded: LoadedStyles,
    insets: ReaderInsets,
    images: BookImages,
    tracker: SelectionTracker,
    turner: Turner,
    selected: Highlight?,
    speaking: Utterance?,
    speakingChapter: Int,
    onTap: (xFraction: Float) -> Unit,
) {
    val marks by vm.marks.all.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    // 注音的字表在后台读：读好之前不排版。不然先按没有拼音排、恢复了位置，
    // 字表到了行高一变，阅读位置就在段内往前漂（翻页模式同理，见下面）。
    if (loaded.pending) return
    val chapters = place.content.chapters
    val io = readerIo()
    key(screen, place.content, settings.layoutKey) {
        val start = remember { place.pos }
        // 正文没在内存里时到后台读（读盘、繁简转换），读好之前只露出纸。
        var sections by remember { mutableStateOf(firstSections(chapters, start.chapter, start.item, onlyLoaded = true)) }
        LaunchedEffect(Unit) {
            if (sections == null) sections = readAgain { withContext(io) { firstSections(chapters, start.chapter, start.item, onlyLoaded = false) } }
        }
        sections?.let { first ->
            val feed = remember {
                ScrollFeed(place.content, start, first) { index ->
                    withContext(io) { chapters[index].also { it.arrive(limitMs = 3_000) }.blocks.also { measureImages(it, images) } }
                }
            }
            // 开头那几章等不及量，先排出来再从开始的地方往上量：往回滚到时已经知道多高。
            LaunchedEffect(feed) {
                withContext(io) {
                    measureImages(first.first().blocks.take(start.item).asReversed(), images)
                    first.forEach { measureImages(it.blocks, images) }
                }
            }
            feed.covered = with(LocalDensity.current) { insets.covered.roundToPx() }
            DisposableEffect(feed) {
                turner.feed = feed
                onDispose { if (turner.feed === feed) turner.feed = null }
            }
            ScrollReader(
                feed = feed,
                styles = loaded.styles,
                marks = marks,
                topInset = insets.top,
                bottomInset = insets.bottom,
                onTap = onTap,
                selector = remember(tracker) { tracker::inChapter },
                onFootnote = { overlays.change { copy(footnote = it) } },
                selected = selected,
                onPosition = { place.moveTo(Position(it.chapter, it.item, 0, it.char, it.fraction, "${(it.fraction * 100).toInt()}%")) },
                registerTurner = { turner.turn = it },
                speaking = speaking,
                speakingChapter = speakingChapter,
                landingChapter = screen.chapterIndex ?: -1,
                onCompanion = { chapter: Int -> overlays.change { openTool(AiTool.COMPANION, companionOf = chapter) } }.takeIf { aiConfig.ready },
            )
        }
    }
}

/** 先量好插图的高宽比（只读图片头）：滚到时一次就排对高度，不会先占个位再变高，把正看着的行推走。 */
private suspend fun measureImages(blocks: List<Block>, images: BookImages) {
    for (block in blocks) if (block is Block.Image) {
        currentCoroutineContext().ensureActive()
        images.aspect(block.src)
    }
}

@Composable
private fun VerticalPages(
    vm: AppViewModel,
    screen: Screen.Reader,
    place: ReadingPlace,
    settings: ReaderSettings,
    loaded: LoadedStyles,
    insets: ReaderInsets,
    turner: Turner,
    speaking: Utterance?,
    pageTurn: PageTurn,
    cache: ChapterCache<List<VerticalLayout.VPage>>,
    onTap: (xFraction: Float) -> Unit,
) {
    val marks by vm.marks.all.collectAsStateWithLifecycle()
    val lookup by vm.words.lookup.collectAsStateWithLifecycle()
    val chapterIndex = place.chapterIndex
    // 竖排画字用的字体：导入的字体要读整个文件，到后台读；内置字体不读文件，直接给。
    var verticalFace by remember(settings.font, settings.serif) {
        mutableStateOf(if (settings.font.isEmpty()) vm.settings.cardTypeface(settings) else null)
    }
    val io = readerIo()
    LaunchedEffect(settings.font, settings.serif) {
        if (verticalFace == null) verticalFace = withContext(io) { vm.settings.cardTypeface(settings) }
    }
    // 注音的字表、导入的字体还在后台读：读好之前不排版，免得先按没有拼音、别的字体分一次页，到了再分一次，页码对不上。
    val typeface = verticalFace
    if (loaded.pending || typeface == null) return
    key(screen, place.content, settings.layoutKey) {
        val start = remember { place.pos }
        VerticalReader(
            content = place.content,
            chapterIndex = chapterIndex,
            start = place.pageStart(start),
            styles = loaded.styles,
            typeface = typeface,
            marks = marks,
            topInset = insets.top,
            bottomInset = insets.bottom + insets.covered,
            onTap = onTap,
            onLongPress = { block, char -> vm.words.lookupAt(chapterIndex, block, char) },
            onPosition = { block, char, fraction, label ->
                place.moveTo(Position(chapterIndex, block + HEADER_ITEMS, 0, char, fraction, label))
            },
            onChapterChange = place::turnInto,
            registerTurner = { turner.turn = it },
            speaking = speaking,
            turn = pageTurn,
            selected = lookup?.takeIf { it.chapterIndex == chapterIndex }?.let { l -> l.range?.let { l.block to it } },
            pageCache = cache,
        )
    }
}

@Composable
private fun TurnedPages(
    vm: AppViewModel,
    screen: Screen.Reader,
    place: ReadingPlace,
    overlays: ReaderOverlays,
    settings: ReaderSettings,
    loaded: LoadedStyles,
    insets: ReaderInsets,
    tracker: SelectionTracker,
    turner: Turner,
    selected: Highlight?,
    speaking: Utterance?,
    pageTurn: PageTurn,
    cache: PageCache,
    onTap: (xFraction: Float) -> Unit,
) {
    val marks by vm.marks.all.collectAsStateWithLifecycle()
    val chapterIndex = place.chapterIndex
    // 注音的字表在后台读：读好之前不分页，免得先按没有拼音分一次、字表到了再分一次，页码对不上。
    if (loaded.pending) return
    // 翻页模式的分页取决于排版设置，设置一变就从当前位置重新分页。
    // 只在排版设置变化时重新分页；配色随环境渐变时不必。
    key(screen, place.content, settings.layoutKey) {
        val start = remember { place.pos }
        PagedReader(
            content = place.content,
            chapterIndex = chapterIndex,
            start = place.pageStart(start),
            styles = loaded.styles,
            mode = settings.pageMode,
            marks = marks,
            // 每页顶上留出页眉。
            topInset = insets.top + if (insets.header > 0.dp) 0.dp else PAGE_HEADER,
            // 审稿自己有页眉。
            pageHeader = insets.header == 0.dp,
            bottomInset = insets.bottom + insets.covered,
            onTap = onTap,
            selector = remember(tracker, chapterIndex) { tracker.inChapter(chapterIndex) },
            onFootnote = { overlays.change { copy(footnote = it) } },
            selected = selected,
            onPosition = { block, char, fraction, label ->
                place.moveTo(Position(chapterIndex, block + HEADER_ITEMS, 0, char, fraction, label))
            },
            onChapterChange = place::turnInto,
            registerTurner = { turner.turn = it },
            speaking = speaking,
            pageCache = cache,
            turn = pageTurn,
        )
    }
}

/** 从 [at] 开始翻页；刚往回翻进这一章、还没动过时从章末开始。 */
private fun ReadingPlace.pageStart(at: Position) = PageStart(at.block, at.char, fromEnd && at == initial)

/** 后台读写用应用的那一份（AppDispatchers.io）：界面测试的空闲资源看得见，等它读完再往下查。 */
@Composable
private fun readerIo(): CoroutineDispatcher {
    val appContext = LocalContext.current
    return remember(appContext) { AppContainer.of(appContext).dispatchers.io }
}
