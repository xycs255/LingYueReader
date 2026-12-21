package com.xycs.lingyuereader.data

import kotlin.math.abs

/**
 * 进度的重新定位（重新分章、改净化规则、刷新文稿、换繁简显示之后）。顺序：
 *
 * 1. 章：章序和章名都对得上就是这一章；章名对不上时找同名的章里离旧章序最近的一章。
 * 2. 章内：先看章 + 段 + 字那里的原文是不是锚点（多数时候是，什么都不用找）；
 *    不是就在本章里搜锚点，离旧段近的优先；整段锚点搜不到（净化规则删改了位置附近的字）
 *    再搜位置后面一截、前面一截。
 * 3. 本章搜不到（重新分章把这段分进了邻章、章名也改了）：在前后 [NEAR_CHAPTERS] 章里照样搜。
 * 4. 都搜不到返回空，由调用方退路（[fallback]）。
 */
internal object ReadingPositions {
    /** 本章找不到时往前后各看几章。 */
    const val NEAR_CHAPTERS = 3

    /** 锚点的一截取多长：够认出一句话，又短到不容易被删改碰到。 */
    private const val PIECE = 12

    /** 太短的一截容易认错（“他说”到处都是），不用。 */
    private const val MIN_PIECE = 6

    data class Found(val chapter: Int, val block: Int, val char: Int)

    fun locate(view: BookContent, progress: ReadingProgress): Found? {
        val chapters = view.chapters
        if (chapters.isEmpty()) return null
        val oldBlock = progress.itemIndex - 1
        val titled = titledChapter(chapters, progress)
        if (progress.anchor.text.isEmpty()) {
            // 旧进度没有锚点：只能信章名 + 段 + 字。
            return titled?.let { Found(it, oldBlock, progress.charOffset) }
        }
        titled?.let { ci ->
            search(chapters[ci], oldBlock, progress.charOffset, progress.anchor)?.let { return Found(ci, it.block, it.char) }
        }
        val center = titled ?: progress.chapterIndex.coerceIn(chapters.indices)
        for (ci in nearby(center, chapters.size)) {
            if (ci == titled) continue
            val chapter = chapters[ci]
            // 分进前一章的在章末附近，分进后一章的在章首附近。
            val hint = if (ci < center) chapter.blocks.lastIndex else 0
            search(chapter, hint, 0, progress.anchor)?.let { return Found(ci, it.block, it.char) }
        }
        return null
    }

    /**
     * 找不到原文时的退路：章还在（章名对得上）就停在那一章的原段原字（超出的收到章末）；
     * 章没了（被删、被并掉）就停在原章序那一章（多半是被删那章的下一章）的开头，章序超出时停在最后一章。
     */
    fun fallback(view: BookContent, progress: ReadingProgress): ReadingProgress? {
        val chapters = view.chapters
        if (chapters.isEmpty()) return null
        val titled = titledChapter(chapters, progress)
        if (titled != null) {
            val chapter = chapters[titled]
            val block = (progress.itemIndex - 1).coerceIn(-1, chapter.blocks.lastIndex)
            val char = progress.charOffset.coerceIn(0, chapter.blocks.getOrNull(block)?.displayText?.length ?: 0)
            return progress.copy(
                chapterIndex = titled, chapterTitle = chapter.title, itemIndex = block + 1, itemOffset = 0, charOffset = char,
                anchor = TextAnchors.capture(chapter, block, char),
            )
        }
        val index = progress.chapterIndex.coerceIn(chapters.indices)
        return ReadingProgress(index, chapters[index].title, 0, 0, 0)
    }

    private fun titledChapter(chapters: List<Chapter>, progress: ReadingProgress): Int? {
        if (chapters.getOrNull(progress.chapterIndex)?.title == progress.chapterTitle) return progress.chapterIndex
        return chapters.indices.filter { chapters[it].title == progress.chapterTitle }
            .minByOrNull { abs(it - progress.chapterIndex) }
    }

    /** [center] 前后各 [NEAR_CHAPTERS] 章，近的先。 */
    private fun nearby(center: Int, size: Int): List<Int> = buildList {
        add(center)
        for (d in 1..NEAR_CHAPTERS) {
            if (center + d < size) add(center + d)
            if (center - d >= 0) add(center - d)
        }
    }

    /** 整段锚点，再位置后面一截、前面一截。 */
    private fun search(chapter: Chapter, block: Int, char: Int, anchor: TextAnchor): TextLocation? {
        TextAnchors.resolve(chapter, block, char, anchor)?.let { return it }
        for (piece in pieces(anchor)) {
            TextAnchors.resolve(chapter, block, char, piece)?.let { return it }
        }
        return null
    }

    internal fun pieces(anchor: TextAnchor): List<TextAnchor> {
        val text = anchor.text
        val at = anchor.offset.coerceIn(0, text.length)
        val after = text.substring(at, (at + PIECE).coerceAtMost(text.length))
        val before = text.substring((at - PIECE).coerceAtLeast(0), at)
        return listOfNotNull(
            TextAnchor(after, 0).takeIf { after.length >= MIN_PIECE && after != text },
            TextAnchor(before, before.length).takeIf { before.length >= MIN_PIECE && before != text },
        )
    }
}
