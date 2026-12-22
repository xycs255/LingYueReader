package com.xycs.lingyuereader.data

/** 一处待改（或改过的）在阅读页上的一截：第 [block] 段的第 [start] 到 [end]（不含）个字。跨段的有好几截。 */
data class ReviewSpot(
    val markId: String,
    val block: Int,
    val start: Int,
    val end: Int,
    val open: Boolean,
    /** 这一处的第一截：朱印、小墨点画在它开头那行旁边。 */
    val first: Boolean,
)

/**
 * 阅读页的正文和作品里那一章的正文对着认位置：阅读页的一章是一段一段的，去掉了加粗记号和段首空格。
 * [blocks] 是没做繁简转换的原文（转换不改字数，位置通用）。
 */
class ReviewPage(blocks: List<Block>) {
    private val starts = IntArray(blocks.size)
    private val lengths = IntArray(blocks.size)

    /** 整章连成一串，段与段之间一个换行。 */
    val text: String = buildString {
        blocks.forEachIndexed { i, b ->
            starts[i] = length
            val t = b.spokenText.orEmpty()
            lengths[i] = t.length
            append(t).append('\n')
        }
    }
    private val folded by lazy { ReviewText(text) }

    /** 从第 [fromBlock] 段第 [fromChar] 个字到第 [toBlock] 段第 [toChar] 个字（含），在作品正文 [raw] 里是哪一段；对不上为空。 */
    fun inWork(raw: String, fromBlock: Int, fromChar: Int, toBlock: Int, toChar: Int): IntRange? {
        val from = offset(fromBlock, fromChar) ?: return null
        val to = (offset(toBlock, toChar) ?: return null).coerceAtMost(text.length - 1)
        if (from > to) return null
        val m = ReviewMarks.of("", "", text, from..to, heard = false, now = 0)
        return ReviewText(raw).find(m)
    }

    private fun offset(block: Int, char: Int): Int? {
        if (block !in starts.indices || lengths[block] == 0) return null
        return starts[block] + char.coerceIn(0, lengths[block] - 1)
    }

    /** [marks] 各在阅读页的哪几段；这一章里找不到的不给。 */
    fun spots(marks: List<ReviewMark>): List<ReviewSpot> = marks.flatMap { m ->
        val range = folded.find(m) ?: return@flatMap emptyList()
        val pieces = starts.indices.mapNotNull { i ->
            val s = maxOf(range.first, starts[i])
            val e = minOf(range.last + 1, starts[i] + lengths[i])
            if (s < e) ReviewSpot(m.id, i, s - starts[i], e - starts[i], m.open, first = false) else null
        }
        pieces.mapIndexed { i, p -> if (i == 0) p.copy(first = true) else p }
    }
}
