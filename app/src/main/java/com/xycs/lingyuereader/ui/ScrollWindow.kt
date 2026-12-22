package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.displayText

/*
 * 滚动模式几章连着滚：列表里只放眼前这章和前后读好的几章（窗口），读近了接上、离远了放掉，长书也不涨内存。
 * 这里只有规则，不碰界面：窗口里放哪几章、位置和列表项怎么对应、上面接多少才不动眼前的行、哪一章算眼前。
 * 照着做的是 [ScrollFeed]。
 */

/** 每章的第 0 项是章名，正文块从第 1 项开始，最后还有一项章末。 */
internal const val HEADER_ITEMS = 1

/**
 * 上面接章、放章时一次最多动这么多项。列表靠项的键找回眼前那一项，只在它原来的位置前后一百项里找
 * （Compose 的 LazyListState.nearestRange）；一次超出去就找不着，画面会跳走。分几帧接，每次都找得着，正滑着也不打断。
 */
internal const val ARRANGE_ITEMS = 60

/** 眼前这章的前后至少各备这么多项：一章只有几段、一页图时，多备几章，滑一下也滑不到头。 */
private const val SPARE_ITEMS = 40

/** 列表里的一章。拿着正文，免得软引用被回收后又在界面线程上重读。 */
internal class ScrollSection(
    val chapter: Int,
    val blocks: List<Block>,
    /** 边看边取的书里还没取来的一章，只有一句说明：到它为止，不为了凑够项数再往外接。 */
    val stub: Boolean = false,
) {
    val size: Int get() = blocks.size + HEADER_ITEMS + 1
    val endItem: Int get() = size - 1
}

/** 第 [chapter] 章的第 [item] 项（和存进度的项号一样算）。 */
internal data class ItemAt(val chapter: Int, val item: Int) {
    /** 列表项的键：不随上面接了几章变。 */
    val key: Long get() = (chapter.toLong() shl 32) or item.toLong()

    companion object {
        fun of(key: Any): ItemAt? = (key as? Long)?.let { ItemAt((it shr 32).toInt(), it.toInt()) }
    }
}

/** 窗口下一步该做什么。 */
internal sealed interface WindowStep {
    /** 到后台读这一章，读好后 [ScrollWindow.plus]。 */
    data class Load(val chapter: Int) : WindowStep

    /** 换成这个窗口。 */
    data class Arrange(val window: ScrollWindow) : WindowStep
}

/** 列表里连着的几章；最上面那章可能只露出后半截（正分几次往上接或放掉），[hidden] 是还没放进列表的前几项。 */
internal data class ScrollWindow(val sections: List<ScrollSection>, val hidden: Int = 0) {
    val first: Int get() = sections.first().chapter
    val last: Int get() = sections.last().chapter
    val itemCount: Int get() = sections.sumOf { it.size } - hidden

    fun section(chapter: Int): ScrollSection? = sections.getOrNull(chapter - first)

    /** 这个位置在列表的第几项；不在窗口里（或还没露出来）时为空。 */
    fun indexOf(at: ItemAt): Int? {
        val section = section(at.chapter) ?: return null
        val before = sections.subList(0, at.chapter - first).sumOf { it.size }
        return (before + at.item.coerceIn(0, section.endItem) - hidden).takeIf { it >= 0 }
    }

    /** 接上一章，得和窗口挨着。接在上面的先整章藏着，再由 [step] 分几次露出来。 */
    operator fun plus(section: ScrollSection): ScrollWindow = when (section.chapter) {
        last + 1 -> copy(sections = sections + section)
        first - 1 -> ScrollWindow(listOf(section) + sections, hidden = section.size)
        else -> this
    }

    /**
     * 眼前是第 [eye] 章时，下一步怎么调整；都妥当了为空。前后各备够 [SPARE_ITEMS] 项（至少一章），
     * 再多留一章才放掉：在章界来回晃时不反复读。先顾下面，往下读是多数。
     */
    fun step(eye: Int, chapterCount: Int): WindowStep? {
        if (section(eye) == null) return null
        val below = spare(eye, 1)
        if (below > last && below < chapterCount) return WindowStep.Load(below)
        val above = spare(eye, -1)
        if (first < above - 1) {
            val next = hidden + ARRANGE_ITEMS
            return WindowStep.Arrange(if (next < sections.first().size) copy(hidden = next) else ScrollWindow(sections.drop(1)))
        }
        if (hidden > 0) return WindowStep.Arrange(copy(hidden = (hidden - ARRANGE_ITEMS).coerceAtLeast(0)))
        if (above in 0 until first) return WindowStep.Load(above)
        if (last > below + 1) return WindowStep.Arrange(copy(sections = sections.dropLast(1)))
        return null
    }

    /** 从第 [eye] 章往 [direction] 那边，备到哪一章才够；走出窗口就是下一个要读的那章。 */
    private fun spare(eye: Int, direction: Int): Int {
        var chapter = eye + direction
        var items = 0
        while (true) {
            val section = section(chapter) ?: return chapter
            items += section.size
            if (items >= SPARE_ITEMS || section.stub) return chapter
            chapter += direction
        }
    }
}

/**
 * 刚打开时窗口里放哪几章：从开始读的那章起，到它后面够 [SPARE_ITEMS] 项为止——从章末附近接着读时，
 * 下一章不先接上，列表到了底，那一行就上不到顶。上面的等排好了再接。
 * [onlyLoaded]：只用已经在内存里的，有没读的就返回空（到后台再来一次）。
 */
internal fun firstSections(chapters: List<Chapter>, chapter: Int, item: Int, onlyLoaded: Boolean): List<ScrollSection>? {
    val sections = mutableListOf<ScrollSection>()
    var after = -item
    for (index in chapter..chapters.lastIndex) {
        // 还没取来的一章先不接，等它来（见 [Chapter.arrive]）；从它开始读的才放一句说明。
        val stub = chapters[index].pending
        if (sections.isNotEmpty() && (after >= SPARE_ITEMS || stub)) break
        if (onlyLoaded && !chapters[index].isLoaded) return null
        sections += ScrollSection(index, chapters[index].blocks, stub).also { after += it.size }
        if (stub) break
    }
    return sections
}

/** 滚动模式读到哪：眼前是哪一章的哪一项、顶上是第几个字、这章读了几分之几。 */
internal data class ScrollSpot(val chapter: Int, val item: Int, val char: Int, val fraction: Float)

/**
 * 屏幕上看得见的列表项（键，从上到下）和最上面那项 [top]，换算成读到哪：顶上那一行在哪一章，哪一章就算眼前。
 * 这章的章末露出来就算读完了。顶上那段字还没排好、说不出是第几个字（[charAtTop] 为空）时返回空，等排好再说。
 */
internal fun ScrollWindow.spotAt(top: ItemAt, visible: List<ItemAt>, charAtTop: (ItemAt) -> Int?): ScrollSpot? {
    val section = section(top.chapter) ?: return null
    val end = ItemAt(top.chapter, section.endItem)
    val fraction = if (end in visible) 1f else top.item.toFloat() / section.size
    if (top.item >= section.endItem) {
        // 顶上只剩章末那几行：进度里没有“章末”这一项，记成最后一段的末尾，回来时最后一行在顶上。
        val lastBlock = section.blocks.lastIndex
        return ScrollSpot(top.chapter, lastBlock + HEADER_ITEMS, section.blocks.getOrNull(lastBlock)?.displayText?.length ?: 0, 1f)
    }
    val char = charAtTop(top)
    if (char == null && section.blocks.getOrNull(top.item - HEADER_ITEMS)?.displayText?.isNotEmpty() == true) return null
    return ScrollSpot(top.chapter, top.item, char ?: 0, fraction)
}

/**
 * 全书最后一章不满一屏时，后面垫多少空白，它的章名才上得到顶。不垫的话，跳到这样一章、上面再接上前一章，
 * 列表为了填满屏幕会把它往下推；往下读也永远轮不到它算“眼前”，全书读不到 100%。
 * [available] 是一屏能放正文的高度，[openerTop]、[endBottom] 是这章章名的顶、章末的底。
 */
internal fun bookTail(available: Int, openerTop: Int, endBottom: Int): Int = (available - (endBottom - openerTop)).coerceAtLeast(0)
