package com.xycs.lingyuereader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReturnPoint
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.tts.ReadAloudState
import kotlinx.coroutines.delay

/** 当前阅读位置。正文的字符坐标不含排版缩进；像素偏移只用于读取旧版进度。 */
internal data class Position(
    val chapter: Int,
    val item: Int,
    val offset: Int,
    val char: Int,
    val fraction: Float = 0f,
    val label: String = "",
) {
    val block: Int get() = item - HEADER_ITEMS
}

/**
 * 打开阅读页时从哪读起：刚跳过去（目录、书签、换章）时用跳转的目标；已经在那里读过、存过进度
 * （[landed]）之后再重建阅读页（返回、旋转屏幕、换繁简），就用存下的进度，不再回到跳转的地方。
 *
 * 存下的进度在打开书时已在后台按章名、锚点重新定位过（[AppViewModel.ensureLoaded]），之后存的都是阅读页报的位置，
 * 章、段、字都对得上这份正文：这里只认章序，不再读正文找锚点（界面线程上读正文要读盘）。
 * 段、字只在本章已在内存时收一下范围，不在时交给各阅读模式排版时再收。
 */
private fun startOf(screen: Screen.Reader, entry: BookEntry, sourceContent: BookContent, landed: Boolean): Position {
    if (!landed || entry.progress == null) screen.chapterIndex?.let { index ->
        val c = index.coerceIn(sourceContent.chapters.indices)
        return Position(c, screen.blockIndex?.let { it + HEADER_ITEMS } ?: 0, screen.offset, screen.char)
    }
    val p = entry.progress ?: return Position(0, 0, 0, 0)
    val index = p.chapterIndex.coerceIn(sourceContent.chapters.indices)
    if (index != p.chapterIndex) return Position(index, 0, 0, 0)
    val chapter = sourceContent.chapters[index]
    var block = (p.itemIndex - HEADER_ITEMS).coerceAtLeast(-1)
    var char = p.charOffset.coerceAtLeast(0)
    if (chapter.isLoaded) {
        block = block.coerceAtMost(chapter.blocks.lastIndex)
        char = char.coerceAtMost(chapter.blocks.getOrNull(block)?.displayText?.length ?: 0)
    }
    // 新进度用文字恢复；只有旧进度才依赖当时的像素偏移。
    return Position(index, block + HEADER_ITEMS, if (p.anchor.text.isEmpty()) p.itemOffset else 0, char)
}

/**
 * 各章在全书里占多少：把位置换算成“读到第几个字”、全书读了几分之几。
 * 漫画、PDF 没有文字（字数都是 0）：按章算进度，每章一份，不然全书进度永远是 0%。
 */
internal class BookWeights(private val content: BookContent) {
    val byChapter = content.chapters.all { it.charCount == 0 }
    private val starts = content.chapters.runningFold(0L) { acc, c -> acc + weightOf(c) }

    /** 全书多重（字数，或章数）。 */
    val total: Long get() = starts.last()

    fun weightOf(c: Chapter): Int = if (byChapter) 1 else c.charCount

    fun charIndexOf(p: Position): Long {
        val c = content.chapters.getOrNull(p.chapter) ?: return -1
        return starts[p.chapter] + (p.fraction.coerceIn(0f, 1f) * weightOf(c)).toLong()
    }

    /** 读到第 [chapter] 章的 [within]（0..1）时，全书读了几分之几。 */
    fun fractionAt(chapter: Int, within: Float): Float =
        ((starts[chapter] + within.coerceIn(0f, 1f) * weightOf(content.chapters[chapter])) / total.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * 读到哪了：一次打开（或跳转）阅读页期间的位置，和从这里跳走的几种办法。换章会换一个新的。
 *
 * [pos] 滚动时一秒变好几次：只在真要用的小块界面里读，别在阅读页最上层读，不然每次都重组整页。
 */
@Stable
internal class ReadingPlace(
    private val vm: AppViewModel,
    private val bookId: String,
    val content: BookContent,
    /** 从哪开始读。 */
    val initial: Position,
    /** 往回翻进上一章，停在章末。 */
    val fromEnd: Boolean,
    val weights: BookWeights,
    /** 跳走之前：菜单收起。 */
    private val beforeLeaving: () -> Unit,
) {
    var pos by mutableStateOf(initial)

    val chapterIndex: Int = initial.chapter
    val chapter: Chapter = content.chapters[chapterIndex]

    /** 全书读到哪：纸书靠手里两边的厚度知道，屏幕上只能看（Mangen 等 2019）。 */
    val bookFraction: Float get() = weights.fractionAt(chapterIndex, pos.fraction)

    /** 去第 [index] 章（的第 [block] 段）；章号不对时不动。 */
    fun goTo(index: Int, block: Int? = null, highlight: Boolean = false) {
        if (index in content.chapters.indices) {
            vm.replaceTop(Screen.Reader(bookId, index, block, highlight = highlight))
            beforeLeaving()
        }
    }

    /** 从目录、进度条、AI 的出处跳走：先记下现在读到哪里，跳过去后可以一键回来。 */
    fun jump(index: Int, block: Int?, highlight: Boolean) {
        if (index in content.chapters.indices) {
            markJump()
            goTo(index, block, highlight)
        }
    }

    /** 跳到书签、批注：精确到字。 */
    fun jumpAt(index: Int, block: Int, char: Int) {
        if (index in content.chapters.indices) {
            markJump()
            vm.replaceTop(Screen.Reader(bookId, index, block, char = char, highlight = true))
            beforeLeaving()
        }
    }

    /** 接着翻进相邻的章，不算跳走。 */
    fun turnInto(index: Int, fromEnd: Boolean) = vm.replaceTop(Screen.Reader(bookId, index, null, fromEnd))

    private fun markJump() =
        vm.markJump(ReturnPoint(bookId, pos.chapter, pos.block, pos.offset, pos.char, content.chapters[pos.chapter].title))
}

@Composable
internal fun rememberReadingPlace(
    vm: AppViewModel,
    screen: Screen.Reader,
    entry: BookEntry,
    content: BookContent,
    sourceContent: BookContent,
    beforeLeaving: () -> Unit,
): ReadingPlace {
    val weights = remember(content) { BookWeights(content) }
    return remember(screen, content) {
        // 这一页存过进度（落了地）没有：存过之后重建阅读页就从进度读起。
        val landed = vm.landedOn(screen)
        ReadingPlace(
            vm, entry.id, content,
            initial = startOf(screen, entry, sourceContent, landed),
            // 往回翻进上一章时停在章末；只在刚翻过来、还没存过进度时算数。之后在这一章里往回翻了几页再重建
            // （旋转屏幕、进搜索再返回、切繁简），按存下的进度恢复，不再跳到章末。
            fromEnd = screen.fromEnd && !landed,
            weights = weights,
            beforeLeaving = beforeLeaving,
        )
    }
}

/** 存进度、记阅读时长和字数。单独成一块：位置一直在变，只重组这里。 */
@Composable
internal fun SaveReading(vm: AppViewModel, place: ReadingPlace, bookId: String, seq: Long) {
    val pos = place.pos
    // 只计阅读页在前台的时间：切到后台或离开阅读页时把这段时长记下。
    val latestPosition by rememberUpdatedState(pos)
    LifecycleResumeEffect(bookId, seq) {
        val start = System.currentTimeMillis()
        onPauseOrDispose {
            val at = latestPosition
            vm.flushProgressFor(bookId, at.chapter, at.item, at.offset, at.char, seq)
            vm.addReadingTime(bookId, System.currentTimeMillis() - start)
        }
    }

    val readTracker = remember(bookId) { object { var last = -1L; var at = 0L } }
    // 停下 300 毫秒再存进度，免得滚动时频繁写文件。
    LaunchedEffect(pos) {
        delay(300)
        vm.saveProgressFor(bookId, pos.chapter, pos.item, pos.offset, pos.char, seq)
        // 顺着读下去的字数计入统计；跳章、拖进度条这类一下子跳很远的不算（每秒最多算 30 字，外加一页的余量）。
        val now = android.os.SystemClock.elapsedRealtime()
        val at = place.weights.charIndexOf(pos)
        if (readTracker.last >= 0 && at > readTracker.last) {
            val moved = at - readTracker.last
            if (!place.weights.byChapter && moved <= (now - readTracker.at) / 1000 * 30 + 600) vm.addReadChars(moved)
        }
        readTracker.last = at
        readTracker.at = now
    }
}

/**
 * 听书读进下一章时，阅读页跟着换章。只跟“正在读、并且章号真的变了”的那一下：
 * 第一次组合（比如听书暂停着，从搜索结果跳到别的章）不把读者弹回听书所在的章。
 */
@Composable
internal fun FollowListening(vm: AppViewModel, place: ReadingPlace, listening: ReadAloudState?) {
    val heard = remember { object { var chapter = listening?.chapterIndex } }
    LaunchedEffect(listening?.chapterIndex) {
        val target = followListening(heard.chapter, listening?.chapterIndex, listening?.playing == true, place.chapterIndex)
        heard.chapter = listening?.chapterIndex
        if (target != null) vm.replaceTop(Screen.Reader(listening!!.bookId, target, listening.current?.block))
    }
}

/**
 * 听书换了章，阅读页要不要跟过去、跟到哪一章：只在听书的章号真的变了（[before] → [now]）、
 * 正在读（[playing]），且不是阅读页正在看的那章（[shown]）时跟；否则为空。
 */
internal fun followListening(before: Int?, now: Int?, playing: Boolean, shown: Int): Int? =
    now?.takeIf { it != before && playing && it != shown }
