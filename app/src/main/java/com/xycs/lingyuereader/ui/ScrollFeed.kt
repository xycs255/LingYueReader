package com.xycs.lingyuereader.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.xycs.lingyuereader.Position
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** 一次没读出来，隔多久再读。 */
private const val READ_AGAIN_MS = 1_000L

/**
 * 读一章正文。读盘出错（刷新、恢复时书的目录正换着，存储一时出错）不能让阅读页跟着闪退：
 * 歇一会儿再读，读出来为止；换了书、换了章，这一次就取消了。
 */
internal suspend fun <T> readAgain(read: suspend () -> T): T {
    while (true) {
        try {
            return read()
        } catch (_: IOException) {
            delay(READ_AGAIN_MS)
        }
    }
}

/** 等这一章从网上取来，最多等 [limitMs] 毫秒。别的书马上回来。阅读页接前后的章之前先等一等：来了直接接上，不必先放一句说明再换。 */
internal suspend fun Chapter.arrive(limitMs: Long = Long.MAX_VALUE) {
    if (pending) withTimeoutOrNull(limitMs) { while (pending) delay(ARRIVE_CHECK_MS) }
}

private const val ARRIVE_CHECK_MS = 200L

/**
 * 滚动模式正在滚的正文：列表和它里面那几章，读到哪补到哪（规则见 [ScrollWindow]）。
 * 一次打开、跳转或重新排版用一份；从一章滚进下一章还是同一份，列表不重建。
 */
@Stable
internal class ScrollFeed(
    val content: BookContent,
    start: Position,
    sections: List<ScrollSection>,
    /** 到后台读一章；往上接的那章，插图的大小也要先量好，不然接上以后图变高会把眼前的行推走。 */
    private val load: suspend (chapter: Int) -> List<Block> = { content.chapters[it].blocks },
) {
    /** 从哪开始；书签之类记的段号可能已经超出这一章。 */
    val start = start.copy(item = start.item.coerceAtMost(sections.first().endItem))

    var window by mutableStateOf(ScrollWindow(sections))
        private set

    // 不用 rememberLazyListState：它存的是列表第几项，重建后窗口从别的章开始，对不上；位置只认进度里的章、段、字。
    val listState = LazyListState(this.start.item, start.offset)

    /** 眼前是第几章：阅读位置报到哪章就是哪章。 */
    var eye by mutableIntStateOf(start.chapter)

    /** 全书末尾垫的空白（像素），见 [bookTail]。 */
    var tail by mutableIntStateOf(0)
        private set

    /** 正文底下本来的边距（像素），不含 [tail]；由 [ScrollReader] 设定。 */
    var bottomPadding = 0

    /** 接章、放章和“滚到某一段”轮流来：滚过去要滚一会儿，中间上面多出几十项，目标就变了。 */
    private val arranging = Mutex()

    /** 滚到了全书的末尾，下面再没有了。 */
    val atBookEnd: Boolean get() = window.last == content.chapters.lastIndex && !listState.canScrollForward

    /** 一直把前后备好；第一屏的位置恢复好之后再开始。 */
    suspend fun keepFilled() = coroutineScope {
        launch { snapshotFlow { neededTail() }.collect { fillTail() } }
        snapshotFlow { window.step(eye, content.chapters.size) }.collect { step ->
            when (step) {
                is WindowStep.Load -> {
                    val section = readAgain { load(step.chapter).let { ScrollSection(step.chapter, it, stub = content.chapters[step.chapter].pending) } }
                    arrange { it + section }
                }
                // 轮到自己时按现在的窗口和位置重算：等的时候可能刚滚到别的章，照旧算好的放掉，会把正看着的那章拿走。
                is WindowStep.Arrange -> arrange { (it.step(eye, content.chapters.size) as? WindowStep.Arrange)?.window ?: it }
                null -> {}
            }
        }
    }

    /** 换窗口，等列表按它排过一次再放手：下一步还要靠键找回眼前那一项（见 [ARRANGE_ITEMS]）。 */
    private suspend fun arrange(change: (ScrollWindow) -> ScrollWindow) = arranging.withLock {
        fillTail()
        awaitTail()
        window = change(window)
        val count = window.itemCount
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it == count }
    }

    private fun neededTail(): Int {
        val last = content.chapters.lastIndex
        val end = window.section(last)?.endItem ?: return 0
        val info = listState.layoutInfo
        val visible = info.visibleItemsInfo
        val opener = visible.firstOrNull { it.key == ItemAt(last, 0).key } ?: return 0
        val closing = visible.lastOrNull()?.takeIf { it.key == ItemAt(last, end).key } ?: return 0
        // 不拿列表报的下边距算：里面有上次垫的，而且要等重新排过才更新，拿它算会越垫越多。
        return bookTail(info.viewportEndOffset - bottomPadding, opener.offset, closing.offset + closing.size)
    }

    /** 量得出要垫多少就垫上（只增不减），返回有没有变。 */
    private fun fillTail(): Boolean {
        val needed = neededTail()
        if (needed <= tail) return false
        tail = needed
        return true
    }

    /**
     * 垫的空白真的排进列表再往上接：换窗口直接就重新排，下边距要等重组，会晚一步；
     * 那一步里下面不够一屏，列表会把眼前的行往下推。
     */
    private suspend fun awaitTail() {
        snapshotFlow { listState.layoutInfo.afterContentPadding }.first { it >= bottomPadding + tail }
    }

    /** 第一次排好以后：末章不满一屏时先垫上空白，再回到 [start] 那一项（没垫之前列表放不到那么靠下）。 */
    suspend fun settleStart() {
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        if (!fillTail() || start.item == 0) return
        awaitTail()
        listState.scrollToItem(start.item, start.offset)
    }

    /** 页底被听稿面板盖住的高度（像素）：正在读的那段要露在它上面。 */
    var covered = 0

    /** 这一章有没有露在屏幕上（或正读着它）。 */
    fun showing(chapter: Int): Boolean =
        chapter == eye || listState.layoutInfo.visibleItemsInfo.any { ItemAt.of(it.key)?.chapter == chapter }

    /** 让第 [chapter] 章的第 [block] 段（空着是章名）整个露出来，已经露着就不动；这章不在列表里时返回 false。 */
    suspend fun show(chapter: Int, block: Int?): Boolean = arranging.withLock {
        val index = window.indexOf(ItemAt(chapter, block?.let { it + HEADER_ITEMS } ?: 0)) ?: return false
        val info = listState.layoutInfo
        val shown = info.visibleItemsInfo.any { it.index == index && it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset - covered }
        if (!shown) {
            if (Effects.noMotion) listState.scrollToItem(index) else listState.animateScrollToItem(index)
            // 阅读位置隔一会儿才报：先记下眼前换了章，别等它报来之前把这章放掉。
            eye = chapter
        }
        true
    }
}
