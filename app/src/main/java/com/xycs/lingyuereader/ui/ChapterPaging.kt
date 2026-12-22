package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.Chapter

/*
 * 翻页和竖排共用的分页器，和横竖无关的那一半纯逻辑：一章排成几页、位置在第几页、前后各接哪一章、停稳后算读到哪。
 *
 * 两边真正不同的只有四处，收在 [ChapterPaging] 里各自实现：怎么排、位置怎么找页、排版里的字位要不要扣掉段首缩进、
 * 什么变了要重排。页里画什么、手势、翻页动画各在自己的阅读区（PagedReader、VerticalReader）里。
 */

/** 排好的一页：阅读区定页、存进度只需要知道它从哪开始、含不含某个字。字位是排版里的（见 [ChapterPaging.layoutChar]）。 */
internal interface ReadingPage {
    /** 本页第一个字在第几块（章名记 -1）、块里第几个字。 */
    val firstBlock: Int
    val firstChar: Int

    fun contains(block: Int, char: Int): Boolean
}

/** 一种排法：把一章排成页，并把位置和页对上。 */
internal interface ChapterPaging<P : ReadingPage> {
    /** 影响分页的一切（排版设置、字体、页面大小……）：变了就重排，也是缓存的键。 */
    val key: Any

    /** 排一整章，至少给一页（空章也有章名那一页）。只在后台线程里调；[checkpoint] 途中检查是否已取消。 */
    fun paginate(chapter: Chapter, checkpoint: () -> Unit): List<P>

    /** 某个字（排版字位）在第几页；找不到时给第一页。 */
    fun pageAt(pages: List<P>, block: Int, char: Int): Int

    /** 原文字位 → 排版字位。横排的排版文字前面带段首缩进，竖排的格子里本来就记原文字位。 */
    fun layoutChar(chapter: Chapter, block: Int, sourceChar: Int): Int = sourceChar

    /** 排版字位 → 原文字位：进度、书签存的都是原文字位。 */
    fun sourceChar(chapter: Chapter, block: Int, layoutChar: Int): Int = layoutChar
}

/** 翻页模式的起点：指定块与块内字（原文字位），或从章末（向前翻进上一章时）。 */
internal data class PageStart(val block: Int?, val char: Int, val fromEnd: Boolean)

/** 排版里的一个位置：第几块、块里第几个字（排版字位）。 */
internal data class PageSpot(val block: Int, val char: Int)

/**
 * 从第几页开始：已经在这一章停稳过（[settled]）的按它找回所在的页——同一章重新排版（窗口大小变了）时页码会变，字不会；
 * 否则按起点 [start]。
 */
internal fun <P : ReadingPage> ChapterPaging<P>.startPage(chapter: Chapter, pages: List<P>, start: PageStart, settled: PageSpot?): Int = when {
    settled != null -> pageAt(pages, settled.block, settled.char)
    start.fromEnd -> pages.lastIndex
    start.block == null -> 0
    else -> pageAt(pages, start.block, layoutChar(chapter, start.block, start.char))
}

/** 翻页后停在哪：还在这一章，或者翻进了相邻的章。 */
internal sealed interface PageStop {
    /** 停在这一章的第 [page] 页（双页时是左边那页）；[fraction] 是读过了本章几分之几，[label] 是状态行上的页码。 */
    data class Here(val page: Int, val fraction: Float, val label: String) : PageStop

    /** 翻进了第 [chapter] 章；往回翻的停在那一章章末。 */
    data class Neighbor(val chapter: Int, val fromEnd: Boolean) : PageStop
}

/**
 * 一章的页在翻页列表里怎么摆：一格放 [per] 页（横屏双页时两页一组翻），两端各多放一格，显示相邻章节的末页 / 首页；
 * 翻到那里就切换章节，看起来是连着翻过去的。位置先占好，相邻章排好之前那一格只有纸，
 * 格数不会因为排好了而变、当前页不会被挤开。
 */
internal class PageWindow<P : ReadingPage>(
    /** 第几章，全书共几章。 */
    val chapter: Int,
    chapterCount: Int,
    val pages: List<P>,
    val per: Int = 1,
) {
    val hasPrev = chapter > 0
    val hasNext = chapter < chapterCount - 1
    private val lead = if (hasPrev) 1 else 0

    /** 本章的页，一格一组。 */
    val spreads: List<List<P>> = pages.chunked(per)

    /** 一共几格，连两端给相邻章占的。 */
    val slots = lead + spreads.size + if (hasNext) 1 else 0

    /** 本章第 [page] 页在第几格。 */
    fun slotOf(page: Int): Int = lead + page / per

    /** 从第 [slot] 格往前 / 往后翻一格，到头了停住。 */
    fun step(slot: Int, forward: Boolean): Int = (slot + if (forward) 1 else -1).coerceIn(0, slots - 1)

    /** 第 [slot] 格属于哪一章、放哪几页；[prev]、[next] 是相邻章露出来的那一组（见 [lastSpread]、[firstSpread]）。 */
    fun at(slot: Int, prev: List<P>, next: List<P>): Pair<Int, List<P>> = when {
        hasPrev && slot == 0 -> chapter - 1 to prev
        hasNext && slot == slots - 1 -> chapter + 1 to next
        else -> chapter to spreads[slot - lead]
    }

    /** 停稳在第 [slot] 格算读到哪。 */
    fun stopAt(slot: Int): PageStop = when {
        hasPrev && slot == 0 -> PageStop.Neighbor(chapter - 1, fromEnd = true)
        hasNext && slot == slots - 1 -> PageStop.Neighbor(chapter + 1, fromEnd = false)
        else -> {
            val first = ((slot - lead) * per).coerceIn(pages.indices)
            val last = (first + per - 1).coerceAtMost(pages.lastIndex)
            val label = if (last > first) "${first + 1}-${last + 1}/${pages.size} 页" else "${first + 1}/${pages.size} 页"
            PageStop.Here(first, (last + 1f) / pages.size, label)
        }
    }
}

/** 上一章露出来的那一组：末尾几页（双页时和它自己翻到最后那一组一样，单出来的一页不和前面凑对）。没排好时是空的。 */
internal fun <P> lastSpread(pages: List<P>?, per: Int): List<P> = pages?.chunked(per)?.last().orEmpty()

/** 下一章露出来的那一组：开头几页。没排好时是空的。 */
internal fun <P> firstSpread(pages: List<P>?, per: Int): List<P> = pages?.take(per).orEmpty()
