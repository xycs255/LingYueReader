package com.xycs.lingyuereader.ui

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.Utterance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 正在翻的一章：排好的页、翻到哪一格、相邻章露出来的页。横竖两种阅读区共用。 */
@Stable
internal class PagedChapter<P : ReadingPage>(
    private val chapter: Chapter,
    private val paging: ChapterPaging<P>,
    val window: PageWindow<P>,
    val pager: PagerState,
    private val settled: Settled,
    private val prevSpread: List<P>,
    private val nextSpread: List<P>,
) {
    /** 第 [slot] 格属于哪一章、放哪几页（相邻章没排好时没有页，只有纸）。 */
    fun at(slot: Int): Pair<Int, List<P>> = window.at(slot, prevSpread, nextSpread)

    /** 第 [slot] 格离正在显示的位置差几格（翻页途中是小数）。每帧都变，只在画的时候读。 */
    fun offsetOf(slot: Int): Float = slot - (pager.currentPage + pager.currentPageOffsetFraction)

    /** 正在读的一句在第几格；不在本章的页里时为空。 */
    fun slotOf(u: Utterance): Int? {
        val char = paging.layoutChar(chapter, u.block, u.start)
        return window.pages.indexOfFirst { it.contains(u.block, char) }.takeIf { it >= 0 }?.let(window::slotOf)
    }

    /** 停稳在本章第 [page] 页：记下它的开头，给出原文里的位置（块、字）。 */
    fun settle(page: Int): Pair<Int, Int> {
        val p = window.pages[page]
        settled.at = PageSpot(p.firstBlock, p.firstChar)
        return p.firstBlock to paging.sourceChar(chapter, p.firstBlock, p.firstChar)
    }

    /** 最近停在哪一页的开头：同一章重新排版（窗口大小变了）时按它找回所在的页，不按页码。 */
    class Settled {
        var at: PageSpot? = null
    }
}

/**
 * 把第 [chapterIndex] 章按 [paging] 排好、定好从哪一页开始；还没排好时为空（这时只露出纸）。
 *
 * 排版要逐段量文字、读插图大小、读出整章（读盘、繁简转换），长章节、图多的漫画要好一会儿：都放到后台线程，不卡界面。
 * 相邻两章排过的直接拿；没排过的等这一章先画出来、书页停着时再排，打开书、换章那一下不用一口气排三章。
 */
@Composable
internal fun <P : ReadingPage> rememberPagedChapter(
    content: BookContent,
    chapterIndex: Int,
    start: PageStart,
    paging: ChapterPaging<P>,
    /** 排好的页；放在阅读区外面，换章重建阅读区时还在。 */
    cache: ChapterCache<List<P>>,
    /** 一格放几页。 */
    per: Int = 1,
): PagedChapter<P>? {
    val settled = remember { PagedChapter.Settled() }
    val chapter = content.chapters[chapterIndex]

    // 只在后台线程里调；[checkpoint] 在排版途中检查是否已取消（换章、改字号时旧的排版及早停下）。
    fun pagesOf(index: Int, checkpoint: () -> Unit): List<P>? = content.chapters.getOrNull(index)?.let { c ->
        cache.get(paging.key, index) { paging.paginate(c, checkpoint) }
    }

    // 前后章多半已经提前排好，翻过来时直接就有。
    var ready by remember(chapter, paging.key) { mutableStateOf(cache.peek(paging.key, chapterIndex)) }
    LaunchedEffect(chapter, paging.key) {
        if (ready == null) ready = readAgain { withContext(Dispatchers.Default) { pagesOf(chapterIndex) { ensureActive() } } }
    }
    val pages = ready ?: return null

    var prev by remember(chapterIndex, content, paging.key) { mutableStateOf(cache.peek(paging.key, chapterIndex - 1)) }
    var next by remember(chapterIndex, content, paging.key) { mutableStateOf(cache.peek(paging.key, chapterIndex + 1)) }
    val window = remember(pages, per, chapterIndex, content) { PageWindow(chapterIndex, content.chapters.size, pages, per) }
    // 不用 rememberPagerState：它会在旋转屏幕后恢复旧的页码，而新的排版里那一页已是别的内容。
    // 排版一变就按位置重新定页。
    val slots by rememberUpdatedState(window.slots)
    val pager = remember(per, pages) { PagerState(window.slotOf(paging.startPage(chapter, pages, start, settled.at))) { slots } }

    LaunchedEffect(chapterIndex, content, paging.key) {
        if ((!window.hasNext || next != null) && (!window.hasPrev || prev != null)) return@LaunchedEffect
        suspend fun near(index: Int): List<P>? {
            content.chapters.getOrNull(index)?.arrive()
            withFrameNanos { }
            snapshotFlow { pager.isScrollInProgress }.first { !it }
            return readAgain { withContext(Dispatchers.Default) { pagesOf(index) { ensureActive() } } }
        }
        fun late(index: Int) = content.chapters.getOrNull(index)?.pending == true
        // 先让这一章画出来（打开书的放大动画就在这几帧），再趁书页停着时排；往后翻的多，先排下一章。还没从网上取来的等它来，先排另一边。
        withFrameNanos { }
        if (next == null && !late(chapterIndex + 1)) next = near(chapterIndex + 1)
        if (prev == null && !late(chapterIndex - 1)) prev = near(chapterIndex - 1)
        if (next == null) next = near(chapterIndex + 1)
        if (prev == null) prev = near(chapterIndex - 1)
    }

    val prevSpread = remember(prev, per) { lastSpread(prev, per) }
    val nextSpread = remember(next, per) { firstSpread(next, per) }
    return remember(chapter, paging, window, pager, prevSpread, nextSpread) {
        PagedChapter(chapter, paging, window, pager, settled, prevSpread, nextSpread)
    }
}

/**
 * 翻页的几样联动：登记“翻一页”、听书读到下一页时翻过去、书页厚度跟着翻、停稳后报位置或换章。
 * 只有翻的动作两边不同：[flipTo] 是点按、按键翻页怎么翻过去，[followTo] 是听书时怎么翻过去。
 */
@Composable
internal fun <P : ReadingPage> PagedChapterEffects(
    book: PagedChapter<P>,
    /** 翻到哪了，书页厚度跟着走。 */
    turn: PageTurn?,
    speaking: Utterance?,
    registerTurner: ((Boolean) -> Unit) -> Unit,
    flipTo: suspend (slot: Int) -> Unit,
    followTo: suspend (slot: Int) -> Unit,
    /** 停稳在哪：块、字（原文字位）、读过本章几分之几、页码。 */
    onPosition: (block: Int, char: Int, fraction: Float, pageLabel: String) -> Unit,
    onChapterChange: (index: Int, fromEnd: Boolean) -> Unit,
) {
    val pager = book.pager
    val window = book.window
    val scope = rememberCoroutineScope()
    DisposableEffect(pager) {
        registerTurner { forward -> scope.launch { flipTo(window.step(pager.currentPage, forward)) } }
        onDispose { }
    }
    // 听书：读到下一页时自动翻过去；手指正在翻时不抢。
    LaunchedEffect(speaking, window) {
        val slot = book.slotOf(speaking ?: return@LaunchedEffect) ?: return@LaunchedEffect
        if (pager.currentPage != slot && !pager.isScrollInProgress) followTo(slot)
    }
    if (turn != null) {
        LaunchedEffect(pager, window) {
            turn.chapterShare = 1f / window.spreads.size
            snapshotFlow { pager.currentPage + pager.currentPageOffsetFraction - pager.settledPage }
                .collect { turn.progress = it.coerceIn(-1f, 1f) }
        }
    }
    LaunchedEffect(pager, window) {
        snapshotFlow { pager.settledPage }.collect { slot ->
            when (val stop = window.stopAt(slot)) {
                is PageStop.Neighbor -> onChapterChange(stop.chapter, stop.fromEnd)
                is PageStop.Here -> {
                    val (block, char) = book.settle(stop.page)
                    onPosition(block, char, stop.fraction, stop.label)
                }
            }
        }
    }
}
