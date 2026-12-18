package com.xycs.lingyuereader.data

import kotlin.math.ln
import kotlin.math.sqrt

/** 设定文档切出来的一小块：标题链（连同“**第一卷《渡口》**”这样起头的粗体小标题）和正文。 */
data class PackUnit(val path: List<String>, val text: String)

/**
 * 把设定文档切成小块，挑本章资料时一块一块地打分。长文档（几万字的总纲、人物档案）整份放不下，
 * 只截开头又多半是说明和原则，所以按块挑：标题、粗体小标题下的列表项和段落凑成不超过 [max] 字的一块，
 * 表格每块都带上表头，太长的段落按句子切开。
 */
object PackUnits {
    private val heading = Regex("^(#{1,6})\\s+(.+?)\\s*#*$")
    private val lead = Regex("^\\*\\*([^*\\n]{2,40}?)[：:]?\\*\\*")
    private val item = Regex("^(?:[-*+•]\\s+|\\d{1,3}[.、)）]\\s*)")

    fun split(text: String, max: Int = 900, documentTitle: String? = null): List<PackUnit> {
        val out = mutableListOf<PackUnit>()
        val headings = ArrayList<Pair<Int, String>>()
        var leadTitle: String? = null
        var tableHead: String? = null
        val buf = StringBuilder()
        fun path() = headings.map { it.second } + listOfNotNull(leadTitle)
        fun flush() {
            val t = buf.toString().trim()
            if (t.isNotEmpty()) out += PackUnit(path(), t)
            buf.setLength(0)
        }
        fun add(line: String) {
            if (buf.isNotEmpty() && buf.length + line.length > max) {
                flush()
                tableHead?.let { buf.append(it).append('\n') }
            }
            if (line.length <= max) {
                buf.append(line).append('\n')
                return
            }
            // 一段太长：按句子切开。
            val piece = StringBuilder()
            Regex("[^。；！？]+[。；！？]?").findAll(line).forEach { s ->
                if (piece.isNotEmpty() && piece.length + s.value.length > max) {
                    buf.append(piece).append('\n')
                    flush()
                    piece.setLength(0)
                }
                piece.append(s.value)
            }
            if (piece.isNotEmpty()) buf.append(piece).append('\n')
        }
        val lines = text.removePrefix("\uFEFF").lines()
        // 只有封面一级标题（见 [PackCover]）不进标题链；“# 赵云 / ## 动机”这样的单人卡片要留着“赵云”。
        val fenced = MarkdownFences.mask(lines)
        val documentHeading = PackCover.line(lines, fenced, documentTitle)
        var skippingCode = false
        lines.forEachIndexed { i, raw ->
            if (fenced[i]) {
                if (!skippingCode) {
                    flush()
                    tableHead = null
                    leadTitle = null
                }
                skippingCode = true
                return@forEachIndexed
            }
            skippingCode = false
            val line = raw.trimEnd()
            val trimmed = line.trim()
            val h = heading.matchEntire(trimmed)
            if (h != null) {
                flush()
                tableHead = null
                leadTitle = null
                val level = h.groupValues[1].length
                while (headings.isNotEmpty() && headings.last().first >= level) headings.removeAt(headings.lastIndex)
                if (level >= 2 || i != documentHeading) headings += level to h.groupValues[2].replace("*", "").trim()
                return@forEachIndexed
            }
            if (trimmed.isEmpty()) {
                tableHead = null
                // 段落之间：攒够半块就断开，块尽量按段落分。
                if (buf.length >= max / 2) flush() else if (buf.isNotEmpty()) buf.append('\n')
                return@forEachIndexed
            }
            if (trimmed.startsWith("|")) {
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                if (tableHead == null && next.startsWith("|") && next.contains("--")) {
                    flush()
                    tableHead = trimmed
                    buf.append(trimmed).append('\n')
                    return@forEachIndexed
                }
                if (trimmed.contains("--") && trimmed.replace(Regex("[|:\\-\\s]"), "").isEmpty()) return@forEachIndexed
                add(trimmed)
                return@forEachIndexed
            }
            // 顶格、不是列表项、粗体起头的一行（“**第一卷《渡口》**（……）”）：下面的列表项都归它。
            if (!item.containsMatchIn(trimmed) && raw.first() != ' ' && raw.first() != '\t') {
                lead.find(trimmed)?.let { m ->
                    flush()
                    leadTitle = m.groupValues[1].trim()
                }
            }
            add(trimmed)
        }
        flush()
        return out
    }
}

/** 给设定块打分用的工具：章号引用（不展开范围）、字的二元组和它们有多少区分度。 */
object PackRanking {
    private val ref = Regex("第([^章第卷\\n]{1,24}?)章")

    /** 文字里提到的章：“第12章”→12..12，“第4至12章”“第4—12章”→4..12，“第六、十七章”→6..6 和 17..17。 */
    fun refs(text: String): List<IntRange> = ref.findAll(text).flatMap { m ->
        m.groupValues[1].split('、', '，', ',', '及', '和').mapNotNull { piece ->
            val ends = piece.trim().split(Regex("\\s*[-—–~～至到]+\\s*第?\\s*")).filter { it.isNotEmpty() }.map { CheckRules.cn(it.trim()) ?: return@mapNotNull null }
            when (ends.size) {
                1 -> ends[0]..ends[0]
                2 -> if (ends[1] >= ends[0]) ends[0]..ends[1] else null
                else -> null
            }
        }
    }.toList()

    /**
     * 这一块写没写到第 [chapter] 章：单独写到这一章最有用，写到一小段范围（“第 18 至 20 章”）次之，
     * “第一至四十章”这样的大范围几乎不算；写到前后一两章的也算一点。返回（分数，说明）。
     */
    fun chapterScore(refs: List<IntRange>, chapter: Int): Pair<Double, String?> {
        var best = 0.0
        var why: String? = null
        var near = 0.0
        var hits = 0
        refs.forEach { r ->
            val width = r.last - r.first
            if (chapter in r) {
                val s = when {
                    width == 0 -> 6.0
                    width <= 3 -> 4.0
                    width <= 10 -> 1.5
                    else -> 0.0
                }
                if (s > 0) hits++
                if (s > best) {
                    best = s
                    why = if (width == 0) "提到第 $chapter 章" else "提到第 ${r.first}—${r.last} 章"
                }
            } else if (width <= 3 && (chapter - r.last in 1..2 || r.first - chapter in 1..2)) {
                near = 1.0
            }
        }
        if (best == 0.0 && near > 0) return near to "提到前后几章"
        return (best + (hits - 1).coerceAtLeast(0) * 0.5).coerceAtMost(8.0) to why
    }

    private val volumeRef = Regex("第([^卷第章\\n]{1,6}?)卷")

    /** 标题里写到的卷号：“第七卷《失地》”→ 7，“第四至十九卷”→ 4 到 19。 */
    fun volumes(text: String): Set<Int> = volumeRef.findAll(text).flatMap { m ->
        val ends = m.groupValues[1].split(Regex("[-—–~～至到、]")).mapNotNull { CheckRules.cn(it.trim()) }
        when (ends.size) {
            1 -> listOf(ends[0])
            2 -> if (ends[1] >= ends[0] && ends[1] - ends[0] < 30) (ends[0]..ends[1]).toList() else emptyList()
            else -> emptyList()
        }
    }.toSet()

    /** 1→“一”，12→“十二”，40→“四十”（卷号、章号写成汉字时对照用，到九十九）。 */
    fun chinese(n: Int): String {
        val d = "零一二三四五六七八九"
        if (n !in 1..99) return n.toString()
        val tens = n / 10
        val ones = n % 10
        return (if (tens == 0) "" else (if (tens == 1) "" else d[tens].toString()) + "十") + (if (ones == 0) "" else d[ones].toString())
    }

    /** 字的二元组（只取汉字、字母、数字连着的部分）。 */
    fun bigrams(text: String): Set<String> {
        val out = HashSet<String>()
        var prev = ' '
        for (ch in text) {
            val ok = Character.isLetterOrDigit(ch)
            if (ok && Character.isLetterOrDigit(prev)) out += "$prev$ch"
            prev = if (ok) ch else ' '
        }
        return out
    }

    /** 一批块里各二元组的区分度：到处都有的（主角名字、“第一”）几乎不算，少见的算得多。 */
    class Lexicon(units: List<Set<String>>) {
        private val df = HashMap<String, Int>()
        private val n = units.size.coerceAtLeast(1)

        init {
            units.forEach { u -> u.forEach { df[it] = (df[it] ?: 0) + 1 } }
        }

        fun idf(b: String): Double = ln((n + 1.0) / ((df[b] ?: 0) + 0.5))

        /** 这一块和 [query] 用词重合多少（按区分度加权，长块不占便宜）。 */
        fun overlap(unit: Set<String>, query: Set<String>): Double {
            if (unit.isEmpty() || query.isEmpty()) return 0.0
            var s = 0.0
            val (small, big) = if (unit.size < query.size) unit to query else query to unit
            small.forEach { if (it in big) s += idf(it) }
            return s / sqrt(unit.size + 20.0)
        }
    }
}

/**
 * 不管段落从哪来的 BM25：一批小段（读书时是已读的段落，写作时是定稿章切出的窗口），中文按单字和相邻两字、
 * 拉丁字母和数字按整词数词频。只存文字和词数，不存每段的词表：几百万字时，每段一张词表要几百 MB 内存，
 * 问的时候只数问句里那几个词在各段出现几次。
 */
class Bm25Windows(val texts: List<String>) {
    private val lengths = IntArray(texts.size) { termCount(texts[it]) }
    private val avgLength = (if (texts.isEmpty()) 1.0 else lengths.sum().toDouble() / texts.size).coerceAtLeast(1.0)

    val size: Int get() = texts.size

    /** 和 [question] 最相关的至多 [limit] 段的下标，按分数从高到低。 */
    fun ranked(question: String, limit: Int = 30): List<Int> {
        // 一般按两字词找；问的只有一个字（“伞”）时才按单字找。
        val all = terms(question).keys
        val query = all.filter { it.length >= 2 && it !in STOP }.ifEmpty { all.filter { it.length == 1 } }
        if (query.isEmpty() || texts.isEmpty()) return emptyList()
        val n = texts.size.toDouble()
        val scores = DoubleArray(texts.size)
        for (t in query) {
            val freq = IntArray(texts.size) { count(texts[it], t) }
            val d = freq.count { it > 0 }
            if (d == 0) continue
            val idf = ln(1 + (n - d + 0.5) / (d + 0.5))
            for (i in texts.indices) {
                val f = freq[i]
                if (f == 0) continue
                scores[i] += idf * f * (K1 + 1) / (f + K1 * (1 - B + B * lengths[i] / avgLength))
            }
        }
        return scores.indices.filter { scores[it] > 0 }.sortedByDescending { scores[it] }.take(limit)
    }

    companion object {
        const val K1 = 1.2
        const val B = 0.75

        /** 写作这边切窗口：每段 [WINDOW] 字，每隔 [STEP] 字起一段（前后两段叠一百字，一句话不至于正好被切断找不到）。 */
        const val WINDOW = 400
        const val STEP = 300

        /** 问句里常见、不说明问的是什么的两字词。 */
        private val STOP = setOf("什么", "为什", "么要", "怎么", "怎样", "哪里", "哪个", "这个", "那个", "是不", "不是", "有没", "没有", "一下", "现在", "到底", "为何", "如何", "他们", "我们", "这里", "那里", "的是", "了吗", "是谁", "谁是")

        /** 把 [text] 切成叠着的窗口：各段的起点（每段 [window] 字，最后一段到结尾为止）。 */
        fun windows(text: String, window: Int = WINDOW, step: Int = STEP): List<Int> {
            if (text.isBlank()) return emptyList()
            val out = mutableListOf(0)
            while (out.last() + window < text.length) out += out.last() + step
            return out
        }

        private fun isHan(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN

        /** [text] 里按 [terms] 的切法共有几个词（BM25 的段长），不建词表。 */
        fun termCount(text: String): Int {
            var n = 0
            var prevHan = false
            var word = 0
            for (c in text) {
                when {
                    isHan(c) -> {
                        if (word >= 2) n++
                        word = 0
                        n += if (prevHan) 2 else 1
                        prevHan = true
                    }
                    c.isLetterOrDigit() -> {
                        prevHan = false
                        word++
                    }
                    else -> {
                        if (word >= 2) n++
                        word = 0
                        prevHan = false
                    }
                }
            }
            if (word >= 2) n++
            return n
        }

        /**
         * 词 [t] 在 [text] 里出现几次，和 [terms] 的数法一致：汉字词数子串（单字、相邻两字），
         * 拉丁字母和数字按整词、不分大小写。
         */
        fun count(text: String, t: String): Int {
            if (t.isEmpty()) return 0
            val han = isHan(t[0])
            var n = 0
            var i = text.indexOf(t, 0, ignoreCase = !han)
            while (i >= 0) {
                val end = i + t.length
                val whole = han || ((i == 0 || !text[i - 1].isLetterOrDigit() || isHan(text[i - 1])) &&
                    (end == text.length || !text[end].isLetterOrDigit() || isHan(text[end])))
                if (whole) n++
                i = text.indexOf(t, if (han) i + 1 else end, ignoreCase = !han)
            }
            return n
        }

        /** 中文按单字和相邻两字，拉丁字母和数字按整词（小写）。 */
        fun terms(text: String): Map<String, Int> {
            val out = HashMap<String, Int>()
            var prev: Char? = null
            val word = StringBuilder()
            fun endWord() {
                if (word.length >= 2) word.toString().lowercase().let { out[it] = (out[it] ?: 0) + 1 }
                word.setLength(0)
            }
            for (c in text) {
                when {
                    isHan(c) -> {
                        endWord()
                        c.toString().let { out[it] = (out[it] ?: 0) + 1 }
                        prev?.let { p -> "$p$c".let { out[it] = (out[it] ?: 0) + 1 } }
                        prev = c
                    }
                    c.isLetterOrDigit() -> {
                        prev = null
                        word.append(c)
                    }
                    else -> {
                        endWord()
                        prev = null
                    }
                }
            }
            endWord()
            return out
        }
    }
}

/**
 * 一部作品已定稿各章切出的窗口（[Bm25Windows.WINDOW] 字一段、叠着切），查正文（[PackTools] 的 search）、
 * 审读回查最早写定的样子（[FactRecall]）用。[build] 的各章是（章，第几章，正文），按目录顺序。
 */
class ChapterArchive private constructor(val windows: List<Window>) {
    /** 一个窗口：哪一章、第几章、来源编号（[ReviewEvidence.chapter] 的 C_…）、在正文里从第几个字起、文字。 */
    class Window(val chapter: WorkChapter, val number: Int, val ref: String, val start: Int, val text: String, val chapterLength: Int) {
        /** “第3章 空船”：章名里写了第几章的照写，没写的前面补上。 */
        val label: String get() = if (ChapterRefs.number(chapter.title) != null) chapter.title else "第${number}章 ${chapter.title}".trim()
    }

    private val index = Bm25Windows(windows.map { it.text })

    /** 和 [query] 最相关的至多 [limit] 个窗口，按分数从高到低；同一章里叠着的只留分高的那个。 */
    fun search(query: String, limit: Int): List<Window> {
        val picked = mutableListOf<Window>()
        for (i in index.ranked(query, limit * 4)) {
            val w = windows[i]
            if (picked.any { it.chapter.id == w.chapter.id && it.start < w.start + w.text.length && w.start < it.start + it.text.length }) continue
            picked += w
            if (picked.size >= limit) break
        }
        return picked
    }

    /** 最早写到 [name] 的窗口（按目录顺序、正文先后）；没写到为空。 */
    fun first(name: String): Window? = if (name.isBlank()) null else windows.firstOrNull { name in it.text }

    companion object {
        /**
         * 同样的几章、同样的正文（按来源编号认，编号是正文的 SHA-256）只切一次、只建一次：最近用过的几份记在这里。
         * 记的是整份（不按章分开记）：一部作品的定稿正文只留一份在内存里。
         */
        private const val KEEP = 2
        private val memo = object : LinkedHashMap<List<Any>, ChapterArchive>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any>, ChapterArchive>?) = size > KEEP
        }

        fun build(chapters: List<Triple<WorkChapter, Int, String>>): ChapterArchive {
            val refs = chapters.map { (c, _, text) -> ReviewEvidence.ref("C", c.id, text) }
            val key = chapters.mapIndexed { i, (c, n, _) -> Triple(refs[i], c.title, n) }
            synchronized(memo) { memo[key] }?.let { return it }
            return ChapterArchive(chapters.flatMapIndexed { i, (c, n, text) ->
                Bm25Windows.windows(text).map { at -> Window(c, n, refs[i], at, text.substring(at, minOf(text.length, at + Bm25Windows.WINDOW)), text.length) }
            }).also { fresh -> synchronized(memo) { memo[key] = fresh } }
        }
    }
}

/**
 * 审读时回查：这一章写到的人和物，在前文里最早是怎么写定的。早写定的（外貌、伤、身份、手里的东西）最容易被后文写岔，
 * 账本快照里同一人同一方面又只留最新一条，早年的会被顶掉。每个人、每样东西取账本里最早成立的一条和定稿正文里最早写到它的一段，
 * 带上来源编号（L_、C_，[ReviewEvidence] 认得），审读意见照着引就能在本机核对。只给审读用，写正文不带。
 */
object FactRecall {
    const val HEADER = "【本章出场的人和物：最早写定的（核对用）】"

    /** 最多列几行。 */
    const val MAX = 8

    /** 正文摘一段多长；账本一条最多多长。 */
    private const val EXCERPT = 150
    private const val LINE = 120

    /**
     * 账本里能说明一个人“原来是什么样”的几类（伏笔、时间不算）。持有物不算：东西会换手，最早在谁手里早就不作数了，
     * 现在在谁手里看账本快照。
     */
    private val kinds = setOf(LedgerKind.STATE, LedgerKind.EVENT, LedgerKind.KNOW)

    /** 人物状态只认不大会变的几方面：位置、情绪、目标、关系随时在变，最早那条拿来核对只会报错。 */
    private val stableAspects = setOf("身体", "身份", "外貌")

    /**
     * [entities] 是这一章写到的人和物（出场人物在前），[ledger] 是写定了的、到上一章还成立的账本条目（[StoryLedger.established]，
     * 已经失效的不给），
     * [archive] 是这一章之前的定稿正文。每个先列账本一条，再列正文一段；轮着取，一共至多 [max] 行。都没有为 null。
     */
    fun recall(entities: List<String>, ledger: List<LedgerEntry>, archive: ChapterArchive, max: Int = MAX): String? {
        val names = entities.map { it.trim() }.filter { it.length >= 2 }.distinct()
        fun about(e: LedgerEntry, name: String) = e.subject.trim() == name || (e.item && e.aspect.trim() == name)
        val each = names.map { name ->
            val first = ledger.filter { it.kind in kinds && !it.secret && about(it, name) && (it.kind != LedgerKind.STATE || it.aspect.trim() in stableAspects) }
                .minWithOrNull(compareBy<LedgerEntry>({ it.from ?: -1 }, { it.updatedAt }))
            listOfNotNull(first?.let(::ledgerLine), archive.first(name)?.let { chapterLine(name, it) })
        }
        val lines = mutableListOf<String>()
        for (round in 0..1) each.forEach { l -> l.getOrNull(round)?.let { if (lines.size < max) lines += it } }
        if (lines.isEmpty()) return null
        return buildString {
            append(HEADER).append('\n')
            append("这一章写到的人和物，在前文里最早写定的样子。后来变了的以故事账本为准；正文和它对不上、前文又没交代为什么变了的，按事实问题报，来源编号照抄。\n")
            lines.forEach { append("- ").append(it).append('\n') }
        }.trim()
    }

    private fun cut(text: String, max: Int) = text.trim().let { if (it.length > max) it.take(max) + "……" else it }

    private fun ledgerLine(e: LedgerEntry): String = buildString {
        val st = e.knowStance
        // 误会照账本快照写正文那样写成“某某以为……（其实不是）”，不然审读会把误会当成写定的事实去核对。
        if (e.kind == LedgerKind.KNOW && st == KnowStance.MISTAKEN)
            append(e.subject.trim().ifBlank { "有人" }).append("以为").append(cut(e.knowText, LINE).replace('\n', ' ').trimEnd('。')).append("（其实不是）")
        else {
            if (e.subject.isNotBlank()) append(e.subject.trim()).append(if (e.aspect.isNotBlank()) "·" + e.aspect.trim() else "").append("：")
            if (e.kind == LedgerKind.KNOW && st != KnowStance.KNOWS) append("（").append(st.label).append("）")
            append(cut(if (e.kind == LedgerKind.KNOW) e.knowText else e.text, LINE).replace('\n', ' '))
        }
        e.whenLabel.takeIf { it.isNotEmpty() }?.let { append("（").append(it).append("）") }
        if (e.quote.isNotBlank()) append(" 原句「").append(cut(e.quote, 60).replace('\n', ' ')).append("」")
        append(" [来源 ").append(ReviewEvidence.ledgerRef(e)).append("]")
    }

    private fun chapterLine(name: String, w: ChapterArchive.Window): String {
        val at = w.text.indexOf(name).coerceAtLeast(0)
        val from = (at - EXCERPT / 5).coerceAtLeast(0)
        val end = minOf(w.text.length, from + EXCERPT)
        val head = if (from > 0 || w.start > 0) "…" else ""
        val tail = if (end < w.text.length || w.start + w.text.length < w.chapterLength) "…" else ""
        // 一行一条：段落之间的换行去掉（核对原句时本来就不看空白）。
        val piece = w.text.substring(from, end).trim().replace(Regex("\\s*\\n\\s*"), "")
        return "$name 最早写到：${w.label}「$head$piece$tail」 [来源 ${w.ref}]"
    }
}

/**
 * 审读第 [chapterId] 章（正文 [manuscript]）时回查最早写定的（[FactRecall]）。写到的人：出场人物（细纲卡加正文里认的），
 * 加上账本里写定的人物、物品在正文里出现了的。账本只认写定了的、到上一章为止的；正文只用这一章之前的定稿章（和审读能核对的来源一致）。
 */
fun WorkStore.factRecall(workId: String, chapterId: String, manuscript: String, confirmedOnly: Boolean, max: Int = FactRecall.MAX): String? {
    if (manuscript.isBlank()) return null
    val work = get(workId) ?: return null
    val number = chapterNo(work, chapterId) ?: return null
    val volume = work.volumeNumber(chapterId)
    val index = work.chapters.indexOfFirst { it.id == chapterId }
    if (index < 0) return null
    val ledger = StoryLedger.established(ledger(workId), work, chapterId, confirmedOnly).filter { it.validAt(number - 1, volume) }
    val named = ledger.flatMap { e -> listOf(e.subject) + if (e.item) listOf(e.aspect) else emptyList() }
        .map { it.trim() }.filter { it.length >= 2 && it in manuscript }
    val entities = (briefPresent(workId, chapterId, manuscript) + named).distinct()
    if (entities.isEmpty()) return null
    val finals = work.chapters.take(index).filter { it.status == ChapterStatus.FINAL }
    val archive = ChapterArchive.build(finals.map { c -> Triple(c, work.chapterNumber(c.id) ?: 0, text(workId, c.id)) })
    return FactRecall.recall(entities, ledger, archive, max)
}
