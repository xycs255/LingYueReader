package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 审稿时记下的“哪儿不对”：都可以不选。名字存盘用，别改。 */
enum class ReviewReason(val label: String, val ask: String) {
    AWKWARD("拗口", "这句拗口，改顺"),
    OVERDONE("写得太满", "这句写得太满，收一收"),
    REPEAT("重复", "这句有重复，去掉重复的意思或字眼"),
    VOICE("不像这人说的", "这句不像这个人会说的话，改得像他自己的口气"),
    MISMATCH("前后对不上", "这句和前后文对不上，改到对得上"),
}

/** 待改（[OPEN]）；在审稿里改过了（[EDITED]，正文旁边一个小墨点）。“不改”的直接去掉，不留着。 */
enum class ReviewState { OPEN, EDITED }

/**
 * 审稿时在一章里记下的一处。按原句 [quote] 和前后几个字（[before]、[after]）认位置，[at] 是记的时候在正文第几个字，
 * 只在几处一样时挑最近的：正文在编辑器里接着改，这一处跟得上（见 [ReviewMarks.locate]）。
 */
data class ReviewMark(
    val id: String,
    val chapterId: String,
    val quote: String,
    val before: String = "",
    val after: String = "",
    val at: Int = 0,
    val reasons: Set<ReviewReason> = emptySet(),
    val note: String = "",
    /** 听稿时记的；否则是读的时候划的。 */
    val heard: Boolean = false,
    val createdAt: Long = 0,
    val state: ReviewState = ReviewState.OPEN,
    /** 改过的：改之前是什么样。 */
    val original: String = "",
) {
    val open: Boolean get() = state == ReviewState.OPEN

    /** 为什么记的：“拗口、重复”，加上自己写的一句；什么都没写为空。 */
    val why: String get() = (reasons.sorted().map { it.label } + listOfNotNull(note.trim().takeIf { it.isNotEmpty() })).joinToString("、")

    /** 交给 AI 的要求：选的原因和自己写的一句合在一起。 */
    val ask: String get() = (reasons.sorted().map { it.ask } + listOfNotNull(note.trim().takeIf { it.isNotEmpty() })).joinToString("；")
}

/** 一章正文折叠成好比对的样子（见 [QuoteMatch]），一次折好，一章里几处都用它找。 */
class ReviewText(val text: String) {
    private val folded: QuoteMatch.Folded = QuoteMatch.fold(text, MARKUP)

    /**
     * [quote] 在正文里的位置。几处一样时，前后文（[before]、[after]）对得最多的那处；还一样挑离 [near] 最近的。
     * 找不到（那句后来改过、删了）为空。
     */
    fun find(quote: String, before: String = "", after: String = "", near: Int = 0): IntRange? {
        val q = QuoteMatch.fold(quote, MARKUP).key
        if (q.isEmpty()) return null
        val b = QuoteMatch.fold(before, MARKUP).key
        val a = QuoteMatch.fold(after, MARKUP).key
        val key = folded.key
        var best = -1
        var bestScore = -1
        var i = key.indexOf(q)
        while (i >= 0) {
            var score = 0
            while (score < b.length && i - 1 - score >= 0 && key[i - 1 - score] == b[b.length - 1 - score]) score++
            var tail = 0
            while (tail < a.length && i + q.length + tail < key.length && key[i + q.length + tail] == a[tail]) tail++
            score += tail
            if (score > bestScore || (score == bestScore && distance(i, near) < distance(best, near))) {
                best = i
                bestScore = score
            }
            i = key.indexOf(q, i + 1)
        }
        return if (best < 0) null else folded.at[best]..folded.at[best + q.length - 1]
    }

    private fun distance(i: Int, near: Int) = kotlin.math.abs(folded.at[i] - near)

    fun find(mark: ReviewMark): IntRange? = find(mark.quote, mark.before, mark.after, mark.at)

    private companion object {
        /** 正文里的轻量 Markdown 记号（**粗体**）：阅读页上看不到，比对时跳过。 */
        const val MARKUP = "*"
    }
}

object ReviewMarks {
    /** 前后文各记这么多字。 */
    const val CONTEXT = 24

    /** 改过的最多留这么多处（只画小墨点用），多了丢最早的；待改的不丢。 */
    const val KEEP_EDITED = 300

    /** 正文 [text] 里 [range] 这一段记成一处。 */
    fun of(id: String, chapterId: String, text: String, range: IntRange, heard: Boolean, now: Long): ReviewMark =
        place(ReviewMark(id, chapterId, "", heard = heard, createdAt = now), text, range)

    /** 把 [mark] 挪到 [text] 里的 [range]：原句、前后文、位置都重记。 */
    fun place(mark: ReviewMark, text: String, range: IntRange): ReviewMark = mark.copy(
        quote = text.substring(range),
        before = text.substring((range.first - CONTEXT).coerceAtLeast(0), range.first),
        after = text.substring(range.last + 1, (range.last + 1 + CONTEXT).coerceAtMost(text.length)),
        at = range.first,
    )

    fun locate(text: String, mark: ReviewMark): IntRange? = ReviewText(text).find(mark)

    /** 加一处；同一章里已经有一处待改的记着同一句，就不再加，返回那一处。 */
    fun add(all: List<ReviewMark>, mark: ReviewMark, text: String): Pair<List<ReviewMark>, ReviewMark> {
        val same = ReviewText(text).let { t -> all.firstOrNull { it.open && it.chapterId == mark.chapterId && t.find(it) == t.find(mark) } }
        return if (same != null) all to same else (all + mark) to mark
    }

    /** 收拾：不在了的章去掉，改过的超了就丢最早的。 */
    fun tidy(all: List<ReviewMark>, chapterIds: Set<String>): List<ReviewMark> {
        val kept = all.filter { it.chapterId in chapterIds }
        val extra = kept.count { !it.open } - KEEP_EDITED
        if (extra <= 0) return kept
        val drop = kept.filter { !it.open }.sortedBy { it.createdAt }.take(extra).map { it.id }.toSet()
        return kept.filterNot { it.id in drop }
    }

    /**
     * 待改的按书里的顺序排：章在前的在前，一章里按位置；找不到原句的排在那一章最后。
     * [text] 给出一章的正文。
     */
    fun inOrder(all: List<ReviewMark>, chapters: List<String>, text: (String) -> String): List<Pair<ReviewMark, IntRange?>> {
        val open = all.filter { it.open }.groupBy { it.chapterId }
        return chapters.flatMap { id ->
            val marks = open[id] ?: return@flatMap emptyList()
            val body = ReviewText(text(id))
            marks.map { it to body.find(it) }.sortedWith(compareBy({ it.second?.first ?: Int.MAX_VALUE }, { it.first.createdAt }))
        }
    }

    /**
     * 正文 [text] 里 [range] 这一段换成 [replacement]，返回新正文和换上去的那一段在哪（删空了为空）。
     * 整行都删空了，这一行也去掉，不留一个空段。
     */
    fun replace(text: String, range: IntRange, replacement: String): Pair<String, IntRange?> {
        val body = replacement.trim('\n')
        if (body.isNotBlank()) {
            val out = text.replaceRange(range, body)
            return out to (range.first until range.first + body.length)
        }
        var from = range.first
        var to = range.last + 1
        val lineStart = text.lastIndexOf('\n', from - 1) + 1
        val lineEnd = text.indexOf('\n', to).let { if (it < 0) text.length else it }
        if (text.substring(lineStart, from).isBlank() && text.substring(to, lineEnd).isBlank()) {
            from = lineStart
            to = if (lineEnd < text.length) lineEnd + 1 else lineEnd
        }
        return text.removeRange(from, to) to null
    }

    /** [range] 前面的那一句（“是前一句”用）：同一段里没有就是上一段的最后一句；已经是开头为空。 */
    fun previousSentence(text: String, range: IntRange): IntRange? = sentences(text).lastOrNull { it.last < range.first }

    /** 正文里一句一句的位置，和听书断句的办法一样。 */
    fun sentences(text: String): List<IntRange> {
        val out = mutableListOf<IntRange>()
        var start = 0
        while (start <= text.length) {
            val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
            val line = text.substring(start, end)
            Sentences.split(listOf(Block.Para(line))).forEach { u ->
                var s = u.start
                var e = u.end - 1
                while (s <= e && line[s].isWhitespace()) s++
                while (e >= s && line[e].isWhitespace()) e--
                if (s <= e) out += (start + s)..(start + e)
            }
            start = end + 1
        }
        return out
    }

    /** 什么时候、怎么记的：“昨晚读的时候记的”。 */
    fun whenNoted(mark: ReviewMark, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val at = Instant.ofEpochMilli(mark.createdAt).atZone(zone)
        val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        // 过了零点、天亮前记的，说起来还是“昨晚”。
        val hour = at.hour
        val night = hour < 5
        val day = if (night) at.toLocalDate().minusDays(1) else at.toLocalDate()
        val evening = night || hour >= 18
        val date = when (day) {
            today -> when {
                evening -> "今晚"
                hour < 11 -> "今早"
                hour < 13 -> "今天中午"
                else -> "今天下午"
            }
            today.minusDays(1) -> if (evening) "昨晚" else "昨天"
            else -> "${day.monthValue} 月 ${day.dayOfMonth} 日"
        }
        return date + if (mark.heard) "听的时候记的" else "读的时候记的"
    }

    fun toJson(all: List<ReviewMark>): JSONObject = JSONObject().put("version", 1).put("marks", JSONArray().apply {
        all.forEach { m ->
            put(JSONObject().put("id", m.id).put("chapter", m.chapterId).put("quote", m.quote).put("at", m.at).put("created", m.createdAt).put("state", m.state.name).apply {
                if (m.before.isNotEmpty()) put("before", m.before)
                if (m.after.isNotEmpty()) put("after", m.after)
                if (m.reasons.isNotEmpty()) put("reasons", JSONArray(m.reasons.sorted().map { it.name }))
                if (m.note.isNotEmpty()) put("note", m.note)
                if (m.heard) put("heard", true)
                if (m.original.isNotEmpty()) put("original", m.original)
            })
        }
    })

    fun fromJson(o: JSONObject): List<ReviewMark> {
        val a = o.getJSONArray("marks")
        return (0 until a.length()).map { i ->
            val m = a.getJSONObject(i)
            ReviewMark(
                id = m.getString("id"), chapterId = m.getString("chapter"), quote = m.getString("quote"),
                before = m.optString("before"), after = m.optString("after"), at = m.optInt("at"),
                // 新版加的原因旧版不认得：跳过，不让整份读不出。
                reasons = m.optJSONArray("reasons")?.let { r -> (0 until r.length()).mapNotNull { k -> ReviewReason.entries.firstOrNull { it.name == r.getString(k) } }.toSet() }.orEmpty(),
                note = m.optString("note"), heard = m.optBoolean("heard"), createdAt = m.optLong("created"),
                state = if (m.optString("state") == ReviewState.EDITED.name) ReviewState.EDITED else ReviewState.OPEN,
                original = m.optString("original"),
            )
        }
    }
}
