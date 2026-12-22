package com.xycs.lingyuereader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Utterance
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text

/** 复用正文选字时的真实排版结果，把滚动视口上沿换算为原文字符。几章共用一份，各章登记时用 [chapter] 那一份。 */
private class ScrollAnchors(private val delegate: (chapter: Int) -> TextSelector) {
    private class Entry(
        val at: ItemAt,
        val coords: LayoutCoordinates,
        val layout: TextLayoutResult,
        val toChar: (Int) -> Int,
        val toLayout: (Int) -> Int,
    )

    private val entries = mutableMapOf<Any, Entry>()
    var version by mutableIntStateOf(0)
        private set

    /** 登记第 [chapter] 章正文的选字回调。 */
    fun chapter(chapter: Int): TextSelector {
        val delegate = delegate(chapter)
        return object : TextSelector {
            override fun press(block: Int, char: Int) = delegate.press(block, char)

            override fun register(key: Any, block: Int, coords: LayoutCoordinates, layout: TextLayoutResult, toChar: (Int) -> Int, toLayout: (Int) -> Int) {
                delegate.register(key, block, coords, layout, toChar, toLayout)
                entries[key] = Entry(ItemAt(chapter, block + HEADER_ITEMS), coords, layout, toChar, toLayout)
                version++
            }

            override fun unregister(key: Any) {
                delegate.unregister(key)
                if (entries.remove(key) != null) version++
            }
        }
    }

    private fun entry(at: ItemAt): Entry? = entries.values.firstOrNull { it.at == at && it.coords.isAttached }

    fun charAtTop(at: ItemAt, viewport: LayoutCoordinates?): Int? {
        val e = entry(at) ?: return null
        val top = viewport?.takeIf { it.isAttached }?.positionInRoot()?.y ?: return null
        val y = (top - e.coords.positionInRoot().y).coerceIn(0f, e.layout.size.height.toFloat())
        val line = e.layout.getLineForVerticalPosition(y)
        return e.toChar(e.layout.getLineStart(line))
    }

    fun offsetForChar(at: ItemAt, char: Int, itemOffset: Int, viewport: LayoutCoordinates?): Int? {
        val e = entry(at) ?: return null
        val top = viewport?.takeIf { it.isAttached }?.positionInRoot()?.y ?: return null
        val layoutChar = e.toLayout(char).coerceIn(0, (e.layout.layoutInput.text.length - 1).coerceAtLeast(0))
        val line = e.layout.getLineForOffset(layoutChar)
        return (e.coords.positionInRoot().y - top - itemOffset + e.layout.getLineTop(line)).toInt().coerceAtLeast(0)
    }
}

/** 滚动时最多多久报一次阅读位置。 */
private const val POSITION_INTERVAL_MS = 200L

/**
 * 滚动模式点一下翻多远：能看清的只有状态栏以下、状态行以上这一段，按这段的高度翻，再少翻一行半——
 * 底边上被状态行挡住一半的那行不会漏掉，刚读完的最后一行也还留在顶上。
 */
internal fun pageScrollDistance(viewport: Float, topInset: Float, bottomInset: Float, lineHeight: Float): Float {
    val readable = (viewport - topInset - bottomInset).coerceAtLeast(lineHeight * 2)
    return (readable - lineHeight * 1.5f).coerceAtLeast(lineHeight)
}

/** 滚动模式的正文：[feed] 里那几章连着排，读完一章接着往下就是下一章。 */
@Composable
internal fun ScrollReader(
    feed: ScrollFeed,
    styles: ReaderStyles,
    marks: Marks,
    topInset: Dp,
    bottomInset: Dp,
    onTap: (xFraction: Float) -> Unit,
    /** 某一章正文的选字。 */
    selector: (chapter: Int) -> TextSelector,
    onFootnote: (String) -> Unit = {},
    onPosition: (ScrollSpot) -> Unit,
    registerTurner: ((Boolean) -> Unit) -> Unit,
    /** 听书时正在读的一句，和它在哪一章。 */
    speaking: Utterance? = null,
    speakingChapter: Int = -1,
    /** 正在选的、正在查的字。 */
    selected: Highlight? = null,
    /** 刚跳到的那一段在哪一章：别的章同一段号的不亮。 */
    landingChapter: Int = -1,
    /** 开了 AI 助手时章末的“AI 伴读”。 */
    onCompanion: ((chapter: Int) -> Unit)? = null,
) {
    val listState = feed.listState
    feed.bottomPadding = with(LocalDensity.current) { (bottomInset + 12.dp).roundToPx() }
    val palette = styles.palette
    val scope = rememberCoroutineScope()
    val anchors = remember(selector) { ScrollAnchors(selector) }
    var viewport by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var ready by remember(feed) { mutableStateOf(false) }
    val lineHeightPx = with(LocalDensity.current) { (styles.settings.fontSize * styles.settings.lineHeight).sp.toPx() }

    val density = LocalDensity.current
    val topPx = with(density) { topInset.toPx() }
    val bottomPx = with(density) { bottomInset.toPx() }
    // 往下翻一屏后，在原来的底边（现在到了顶上）左边距划一道短横线：“上次读到这里”，眼睛不用重新找。
    val marker = remember { Animatable(0f) }
    var markerY by remember { mutableFloatStateOf(0f) }

    DisposableEffect(listState) {
        registerTurner { forward ->
            val distance = pageScrollDistance(listState.layoutInfo.viewportSize.height.toFloat(), topPx, bottomPx, lineHeightPx)
            scope.launch {
                if (Effects.noMotion) listState.scrollBy(if (forward) distance else -distance)
                else listState.animateScrollBy(if (forward) distance else -distance, tween<Float>(Motion.TURN, easing = Motion.Standard))
                if (forward && !Effects.noMotion) {
                    val viewport = listState.layoutInfo.viewportSize.height.toFloat()
                    markerY = viewport - bottomPx - distance
                    marker.snapTo(1f)
                    marker.animateTo(0f, tween(Motion.MARKER_FADE, delayMillis = Motion.MARKER_HOLD, easing = Motion.Standard))
                }
            }
        }
        onDispose {}
    }

    // 听书：正在读的段落不在屏幕上时滚过去。读者自己滚到别的章去看了，就不拉回来，等听书换章（见 RunSession）再跟。
    LaunchedEffect(speakingChapter, speaking?.block) {
        val block = (speaking ?: return@LaunchedEffect).block
        if (feed.showing(speakingChapter)) feed.show(speakingChapter, block)
    }

    LaunchedEffect(feed) {
        feed.settleStart()
        val start = feed.start
        if (start.char > 0) {
            // 首个正文块排版完成后，把锚点所在行放到视口上沿。
            for (frame in 0 until 12) {
                withFrameNanos { }
                val itemOffset = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == start.item }?.offset
                val offset = itemOffset?.let { anchors.offsetForChar(ItemAt(start.chapter, start.item), start.char, it, viewport) } ?: continue
                listState.scrollToItem(start.item, offset)
                break
            }
        }
        ready = true
        // 位置定好了再往上接章：上面的项数从这里开始才会变。
        feed.keepFilled()
    }

    LaunchedEffect(feed, anchors) {
        // 滚动时每帧都在变；最多每 200 毫秒报一次（找顶上那个字、重组整个阅读页都不便宜），停下来的那一帧之后一定报。
        var reportedAt = 0L
        snapshotFlow { Triple(Triple(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, anchors.version), ready, viewport) }
            .collectLatest { (_, canReport, visibleViewport) ->
                if (!canReport) return@collectLatest
                val now = withFrameMillis { it }
                val wait = POSITION_INTERVAL_MS - (now - reportedAt)
                if (wait > 0) delay(wait)
                // 只认排好的那几项的键：窗口刚换、列表还没重排时，第几项对不上是哪一章。
                val visible = listState.layoutInfo.visibleItemsInfo
                val top = visible.firstOrNull { it.index == listState.firstVisibleItemIndex }?.let { ItemAt.of(it.key) } ?: return@collectLatest
                val spot = feed.window.spotAt(top, visible.mapNotNull { ItemAt.of(it.key) }) { anchors.charAtTop(it, visibleViewport) } ?: return@collectLatest
                reportedAt = now + wait.coerceAtLeast(0)
                feed.eye = spot.chapter
                onPosition(spot)
            }
    }

    // 手指自己滚动时，标记立刻消失（它只标翻屏前的位置）。
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling -> if (scrolling && !marker.isRunning) marker.snapTo(0f) }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { viewport = it }
            .drawWithContent {
                drawContent()
                val a = marker.value
                if (a > 0f) {
                    // 左边距里一道短横线，标在原来的底边：线上是读过的，线下接着读。
                    val margin = styles.horizontalPadding.toPx()
                    drawRoundRect(
                        palette.accent.copy(alpha = 0.6f * a),
                        topLeft = Offset(margin * 0.2f, markerY - 1.dp.toPx()),
                        size = Size(margin * 0.6f, 2.dp.toPx()),
                        // 书页上画的细线，圆角按线宽定。
                        cornerRadius = CornerRadius(1.dp.toPx()),
                    )
                }
            }
            .pointerInput(Unit) { detectTapGestures(onTap = { onTap(it.x / size.width) }) },
        contentPadding = PaddingValues(
            start = styles.horizontalPadding,
            end = styles.horizontalPadding,
            top = topInset,
            bottom = with(density) { (feed.bottomPadding + feed.tail).toDp() },
        ),
    ) {
        val window = feed.window
        window.sections.forEachIndexed { i, section ->
            val hidden = if (i == 0) window.hidden else 0
            items(section.size - hidden, key = { ItemAt(section.chapter, it + hidden).key }) { index ->
                val item = index + hidden
                when (item) {
                    0 -> ChapterOpener(feed.content.chapters[section.chapter].title, styles)
                    section.endItem -> ChapterEnd(palette, stub = section.stub, bookEnd = section.chapter == feed.content.chapters.lastIndex, onCompanion?.let { { it(section.chapter) } })
                    else -> OnlyIn(section.chapter == landingChapter) {
                        val blockIndex = item - HEADER_ITEMS
                        BlockView(
                            section.blocks[blockIndex],
                            styles,
                            marks.notesIn(section.chapter, blockIndex),
                            speaking = speaking?.takeIf { section.chapter == speakingChapter && it.block == blockIndex }?.let { it.start until it.end },
                            highlight = selected?.takeIf { it.chapter == section.chapter },
                            onTap = onTap,
                            chapterIndex = section.chapter,
                            blockIndex = blockIndex,
                            selector = remember(anchors, section.chapter) { anchors.chapter(section.chapter) },
                            onFootnote = onFootnote,
                        )
                    }
                }
            }
        }
    }
}

/** 刚跳到的那一段只按段号认：不是跳到的那一章时，这里面不亮。 */
@Composable
private fun OnlyIn(landing: Boolean, block: @Composable () -> Unit) {
    if (landing) block() else CompositionLocalProvider(LocalLanding provides null, content = block)
}

/** 章末：“本章完”、AI 伴读（还没取来的一章（[stub]）都没有）；再往下就是下一章，全书最后写“全书完”。 */
@Composable
private fun ChapterEnd(palette: ReaderPalette, stub: Boolean, bookEnd: Boolean, onCompanion: (() -> Unit)?) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!stub) Text("· 本章完 ·", color = palette.secondary, fontSize = TypeScale.Caption, letterSpacing = 0.3.em)
        if (!stub && onCompanion != null) {
            Text(
                "AI 伴读：本章要点与思考题",
                color = palette.accent,
                fontSize = TypeScale.Body,
                modifier = Modifier
                    .padding(top = 16.dp)
                    .clip(Radius.Full)
                    .clickable(onClick = onCompanion)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        if (bookEnd) {
            Spacer(Modifier.height(24.dp))
            Text("全书完", color = palette.secondary, fontSize = TypeScale.Caption)
        }
    }
}
