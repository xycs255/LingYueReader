package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/** 一段字是哪来的：AI 写的原样、AI 写的被作者改过。作者自己写的不标。 */
enum class MarkOrigin(val json: String) {
    AI("ai"), EDITED("edited");

    companion object {
        fun of(raw: String): MarkOrigin = entries.firstOrNull { it.json == raw } ?: throw IllegalArgumentException("来源标记无效：$raw")
    }
}

/**
 * 正文里的一段来源标记：[start] 到 [end]（不含）。[text] 是这一段当时的字：正文在别处被改过（指纹对不上）时，
 * 靠它在正文里重新找这一段（[SourceMarks.sync]）。
 */
data class MarkSpan(val start: Int, val end: Int, val origin: MarkOrigin, val at: Long = 0, val text: String = "") {
    val length: Int get() = end - start
}

/**
 * 一章的来源标记（写作模式 v2）：存在每章的 `<章 id>.marks.json`。[textHash] 是这份标记对应的正文的 SHA-256，
 * 对上了标记才有效；[inferred] 为真是从改稿学习记下的 AI 原稿推断的（[SourceMarks.infer]），界面注“推断”。
 */
data class ChapterMarks(val textHash: String, val spans: List<MarkSpan>, val inferred: Boolean = false) {
    val aiChars: Int get() = spans.filter { it.origin == MarkOrigin.AI }.sumOf { it.length }
    val editedChars: Int get() = spans.filter { it.origin == MarkOrigin.EDITED }.sumOf { it.length }

    /** “你改过 x%”：1 − AI 原样的字数 /（AI 原样 + 改过的字数）；没有 AI 写的字为空。 */
    val editedShare: Double?
        get() {
            val total = aiChars + editedChars
            return if (total == 0) null else 1.0 - aiChars.toDouble() / total
        }
}

/** 来源标记的计算：保存时平移、切分（[rebase]），收下待收块时插入（[insert]），外面改过时重新定位（[sync]），旧作品推断（[infer]）。 */
object SourceMarks {
    const val FORMAT = 1

    fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    /**
     * 正文从 [old] 改成 [new] 以后的标记：先对齐前后相同的部分，中间改动的那一块再按字比一遍（[com.xycs.lingyuereader.ai.TextDiff]，
     * 两次保存之间改了好几处时分成几块改动；改动太多比不出来就当一整块）。没改的字上的标记原样平移；
     * 一块改动碰到了哪一段（和它有重叠，或者插在它中间），这块新写进去的字标“改过的”；只删了字没有新写的，那一段只是变短。
     * 作者在标记以外写的字不标。结果按位置排好，不越界、不重叠，相邻同来源的并成一段。
     */
    fun rebase(old: String, new: String, spans: List<MarkSpan>): List<MarkSpan> {
        if (old == new) return normalize(spans, new)
        val limit = minOf(old.length, new.length)
        var p = 0
        while (p < limit && old[p] == new[p]) p++
        var s = 0
        while (s < limit - p && old[old.length - 1 - s] == new[new.length - 1 - s]) s++
        val hunks = hunks(old, new, p, old.length - s, new.length - s)
        // 没改的几段：[from, to) 在新正文里挪了 shift。
        val same = ArrayList<Triple<Int, Int, Int>>()
        var from = 0
        var shift = 0
        for (h in hunks) {
            same += Triple(from, h.oldStart, shift)
            from = h.oldEnd
            shift = h.newEnd - h.oldEnd
        }
        same += Triple(from, old.length, shift)
        val out = ArrayList<MarkSpan>()
        val touched = arrayOfNulls<MarkSpan>(hunks.size)
        for (span in spans) {
            val a = span.start.coerceIn(0, old.length)
            val b = span.end.coerceIn(a, old.length)
            if (a == b) continue
            for ((x, y, d) in same) {
                val lo = maxOf(a, x)
                val hi = minOf(b, y)
                if (lo < hi) out += span.copy(start = lo + d, end = hi + d)
            }
            hunks.forEachIndexed { i, h ->
                val overlaps = if (h.oldEnd > h.oldStart) a < h.oldEnd && b > h.oldStart else a < h.oldStart && h.oldStart < b
                if (overlaps && touched[i] == null) touched[i] = span
            }
        }
        hunks.forEachIndexed { i, h -> touched[i]?.let { if (h.newEnd > h.newStart) out += MarkSpan(h.newStart, h.newEnd, MarkOrigin.EDITED, it.at) } }
        return normalize(out, new)
    }

    /** 一块改动：旧正文的 [oldStart, oldEnd) 换成了新正文的 [newStart, newEnd)。 */
    private data class Hunk(val oldStart: Int, val oldEnd: Int, val newStart: Int, val newEnd: Int)

    /** 比这么少的相同字不算“没改”（按字比时零星对上的一两个字、标点），并进两边的改动。 */
    private const val MIN_SAME = 4

    /** 中间改动区（旧的 [p, oldEnd)、新的 [p, newEnd)）分成几块改动，按先后。 */
    private fun hunks(old: String, new: String, p: Int, oldEnd: Int, newEnd: Int): List<Hunk> {
        val whole = listOf(Hunk(p, oldEnd, p, newEnd))
        if (oldEnd == p || newEnd == p) return whole
        val pieces = com.xycs.lingyuereader.ai.TextDiff.diff(old.substring(p, oldEnd), new.substring(p, newEnd)) ?: return whole
        val out = ArrayList<Hunk>()
        var o = p
        var n = p
        var start: Pair<Int, Int>? = null
        for (piece in pieces) {
            val len = piece.text.length
            when (piece.kind) {
                com.xycs.lingyuereader.ai.TextDiff.Kind.SAME -> if (len >= MIN_SAME) {
                    start?.let { (so, sn) -> out += Hunk(so, o, sn, n) }
                    start = null
                    o += len
                    n += len
                } else {
                    if (start == null) start = o to n
                    o += len
                    n += len
                }
                com.xycs.lingyuereader.ai.TextDiff.Kind.DELETED -> { if (start == null) start = o to n; o += len }
                com.xycs.lingyuereader.ai.TextDiff.Kind.INSERTED -> { if (start == null) start = o to n; n += len }
            }
        }
        start?.let { (so, sn) -> out += Hunk(so, o, sn, n) }
        return out.ifEmpty { whole }
    }

    /** 在 [offset] 处插进 [length] 个字、标成 [origin]（收下待收块）：后面的标记往后挪，插在某一段中间的把那一段切成两半。头 [skipLead]、尾 [skipTrail] 个字只占位置、不标。 */
    fun insert(spans: List<MarkSpan>, newText: String, offset: Int, length: Int, origin: MarkOrigin, at: Long, skipLead: Int = 0, skipTrail: Int = 0): List<MarkSpan> {
        val out = ArrayList<MarkSpan>()
        for (span in spans) when {
            span.end <= offset -> out += span
            span.start >= offset -> out += span.copy(start = span.start + length, end = span.end + length)
            else -> {
                out += span.copy(end = offset)
                out += span.copy(start = offset + length, end = span.end + length)
            }
        }
        // 插进去的头尾几个字（待收块自成一段时前后带的换行）不算 AI 写的：只挪位置，不标。
        if (length - skipLead - skipTrail > 0) out += MarkSpan(offset + skipLead, offset + length - skipTrail, origin, at)
        return normalize(out, newText, merge = false)
    }

    /**
     * 把正文 [newText] 里的几段 [ranges]（起点、终点不含）标成 [origin]（选中改收下的 AI 改法）：这几段上原来的标记切掉，
     * 其余原样。[spans] 已经对上 [newText]（先 [rebase] 过）。
     */
    fun overwrite(spans: List<MarkSpan>, newText: String, ranges: List<IntRange>, origin: MarkOrigin, at: Long): List<MarkSpan> {
        val cuts = ranges.map { it.first.coerceIn(0, newText.length) to (it.last + 1).coerceIn(0, newText.length) }.filter { it.second > it.first }
        var kept = spans
        for ((a, b) in cuts) {
            kept = kept.flatMap { s ->
                when {
                    s.end <= a || s.start >= b -> listOf(s)
                    else -> listOfNotNull(s.copy(end = a).takeIf { a > s.start }, s.copy(start = b).takeIf { b < s.end })
                }
            }
        }
        return normalize(kept + cuts.map { (a, b) -> MarkSpan(a, b, origin, at) }, newText)
    }

    /**
     * 排好、收进正文范围、去掉空的和重叠的（后面的从前面的结尾开始），相邻同来源的并成一段（时间取晚的）；
     * 每段的 [MarkSpan.text] 换成正文里这一段现在的字。
     */
    fun normalize(spans: List<MarkSpan>, text: String, merge: Boolean = true): List<MarkSpan> {
        val sorted = spans.map { it.copy(start = it.start.coerceIn(0, text.length), end = it.end.coerceIn(0, text.length)) }
            .filter { it.end > it.start }.sortedWith(compareBy({ it.start }, { it.end }))
        val out = ArrayList<MarkSpan>()
        for (span in sorted) {
            val last = out.lastOrNull()
            val start = if (last != null && span.start < last.end) last.end else span.start
            if (span.end <= start) continue
            val piece = span.copy(start = start)
            if (merge && last != null && last.end == piece.start && last.origin == piece.origin) {
                out[out.lastIndex] = last.copy(end = piece.end, at = maxOf(last.at, piece.at))
            } else out += piece
        }
        return out.map { it.copy(text = text.substring(it.start, it.end)) }
    }

    /**
     * 让标记对上现在的正文 [text]：指纹对上就原样用；对不上（正文在别处被改过：旧版 App、外部恢复）就按每段记下的字
     * 在正文里重新找（先原样找，找不到再按全半角、引号、空白不计找，几处都有挑离原位置最近的），找不到的那一段丢掉。
     */
    fun sync(marks: ChapterMarks, text: String): ChapterMarks {
        val hash = hash(text)
        if (marks.textHash == hash) return marks
        val found = marks.spans.mapNotNull { span ->
            if (span.text.isEmpty()) return@mapNotNull null
            if (span.end <= text.length && text.regionMatches(span.start, span.text, 0, span.text.length)) return@mapNotNull span
            val exact = generateSequence(text.indexOf(span.text).takeIf { it >= 0 }) { i -> text.indexOf(span.text, i + 1).takeIf { it >= 0 } }
                .minByOrNull { kotlin.math.abs(it - span.start) }
            if (exact != null) return@mapNotNull span.copy(start = exact, end = exact + span.text.length)
            QuoteMatch.range(text, span.text)?.let { r -> span.copy(start = r.first, end = r.last + 1) }
        }
        return marks.copy(textHash = hash, spans = normalize(found, text))
    }

    /**
     * 没有来源标记文件的章（迁移）：用改稿学习记下的 AI 原稿（[LearnData.originals]）按段对齐现在的正文（[EditLearning.compare]），
     * 原样留着的段标 AI，改过的段标改过的；对不齐、没有原稿时为空。标 [ChapterMarks.inferred]。被上限裁掉的早期 AI 字认不出来。
     */
    fun infer(originals: List<AiOriginal>, text: String): ChapterMarks? {
        val edits = EditLearning.compare(originals, text) ?: return null
        val at = originals.maxOfOrNull { it.at } ?: 0
        val kept = HashMap<String, Int>()
        edits.kept.forEach { kept[it] = (kept[it] ?: 0) + 1 }
        val edited = HashMap<String, Int>()
        edits.pairs.forEach { (_, after) -> edited[after] = (edited[after] ?: 0) + 1 }
        val spans = ArrayList<MarkSpan>()
        var lineStart = 0
        while (lineStart <= text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            val line = text.substring(lineStart, lineEnd)
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) {
                val start = lineStart + line.indexOf(trimmed)
                val origin = when {
                    (kept[trimmed] ?: 0) > 0 -> MarkOrigin.AI.also { kept[trimmed] = kept.getValue(trimmed) - 1 }
                    (edited[trimmed] ?: 0) > 0 -> MarkOrigin.EDITED.also { edited[trimmed] = edited.getValue(trimmed) - 1 }
                    else -> null
                }
                if (origin != null) spans += MarkSpan(start, start + trimmed.length, origin, at)
            }
            lineStart = lineEnd + 1
        }
        return ChapterMarks(hash(text), normalize(spans, text, merge = false), inferred = true)
    }

    fun toJson(marks: ChapterMarks): JSONObject = JSONObject().put("format", FORMAT).put("textHash", marks.textHash)
        .put("spans", JSONArray().apply {
            marks.spans.forEach { s ->
                put(JSONObject().put("start", s.start).put("end", s.end).put("origin", s.origin.json).put("at", s.at).put("text", s.text))
            }
        })
        .put("inferred", marks.inferred)

    private fun JSONObject.count(key: String, max: Long): Long {
        val v = opt(key)
        require(v is Number && v.toString().toLongOrNull()?.let { it in 0..max } == true) { "来源标记 $key 损坏" }
        return v.toString().toLong()
    }

    /** 读一份标记；格式版本不认识、哪一段不对都整份报错（由调用方另存原件）。区间越界、重叠的也算坏。 */
    fun fromJson(o: JSONObject): ChapterMarks {
        require(o.opt("format")?.toString() == FORMAT.toString()) { "来源标记格式版本不受支持" }
        val hash = o.opt("textHash")
        require(hash is String && Regex("[0-9a-f]{64}").matches(hash)) { "来源标记的正文指纹损坏" }
        val raw = o.opt("spans")
        require(raw is JSONArray) { "来源标记损坏" }
        var end = 0
        val spans = (0 until raw.length()).map { i ->
            val s = raw.opt(i)
            require(s is JSONObject) { "来源标记第 ${i + 1} 段损坏" }
            val start = s.count("start", Int.MAX_VALUE.toLong()).toInt()
            val stop = s.count("end", Int.MAX_VALUE.toLong()).toInt()
            require(start >= end && stop > start) { "来源标记第 ${i + 1} 段的位置损坏" }
            end = stop
            val origin = s.opt("origin")
            require(origin is String) { "来源标记第 ${i + 1} 段损坏" }
            val text = if (!s.has("text") || s.isNull("text")) "" else s.get("text").also { require(it is String) { "来源标记第 ${i + 1} 段损坏" } } as String
            MarkSpan(start, stop, MarkOrigin.of(origin), if (s.has("at")) s.count("at", Long.MAX_VALUE) else 0, text)
        }
        val inferred = if (!o.has("inferred") || o.isNull("inferred")) false else o.get("inferred").let {
            require(it is Boolean) { "来源标记的推断标记损坏" }
            it
        }
        return ChapterMarks(hash, spans, inferred)
    }

    fun parse(raw: String): ChapterMarks = fromJson(JSONObject(raw))
}
