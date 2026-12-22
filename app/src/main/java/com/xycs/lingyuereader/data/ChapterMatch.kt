package com.xycs.lingyuereader.data

import kotlin.math.abs

/**
 * 换源以后，原来的第几章是现在的第几章。各家的目录常常不齐：多一章作者的话、少一章请假条、分不分卷、章名写法不同。
 * 先认章名整个一样的，再认名字部分一样的，再认“第几章”；都认不出时跟着最近认得出的那章走。
 */
class ChapterMatch(old: List<String>, private val new: List<String>) {
    private class Name(title: String) {
        val number = ChapterTitles.numberOf(title)
        /** 去掉“第几章”、空格和标点以后的名字。 */
        val rest = title.replace(HEAD, "").filter(Char::isLetterOrDigit).lowercase()
        val whole = "$number|$rest"
    }

    private val matched: IntArray

    init {
        val from = old.map(::Name)
        val to = new.map(::Name)
        fun index(key: (Name) -> String?) = to.indices.filter { key(to[it]) != null }.groupBy { key(to[it])!! }
        val whole = index { n -> n.whole.takeIf { n.rest.isNotEmpty() || n.number != null } }
        val rest = index { n -> n.rest.takeIf { it.length >= 2 } }
        val number = index { n -> n.number?.toString() }
        var shift = 0
        matched = IntArray(from.size) { i ->
            val n = from[i]
            // 同名的有几章（分卷各有一个“第一章”）时，要离得最近的。
            fun near(some: List<Int>?) = some?.minByOrNull { abs(it - i - shift) }
            val at = near(whole[n.whole]) ?: near(rest[n.rest].takeIf { n.rest.length >= 2 }) ?: near(n.number?.let { number[it.toString()] })
            if (at != null) shift = at - i
            at ?: -1
        }
    }

    /** 认得出的那一章；认不出时为空。 */
    fun exact(index: Int): Int? = matched.getOrNull(index)?.takeIf { it >= 0 }

    /** 总给出一章：认不出时按前后最近认得出的一章推。 */
    fun near(index: Int): Int {
        exact(index)?.let { return it }
        val known = matched.indices.filter { matched[it] >= 0 }.minByOrNull { abs(it - index) }
        return (if (known == null) index else matched[known] + index - known).coerceIn(0, maxOf(0, new.lastIndex))
    }

    private companion object {
        val HEAD = Regex("""第\s*[零〇一二两三四五六七八九十百千万\d]+\s*[章节回]""")
    }
}
