package com.xycs.lingyuereader.data

/**
 * 级联核对的结果：这一章产生的账本条目里原句找不到了的（[recheck]），后面各章可能受影响的条目（[affected]：后面那一条 → 它牵扯的这一章的那一条）。
 */
data class CascadeCheck(val recheck: List<LedgerEntry>, val affected: List<Pair<LedgerEntry, LedgerEntry>>)

/**
 * 改过的章和账本对一对（本机，不发请求）：这一章产生的账本条目（[LedgerEntry.chapterId] 是这一章的）用原句逐条在正文里找，找不到的算要复核；
 * 后面各章里牵扯到这一章那些条目的（同一人同一方面的状态、数值，同一个人知道的相近的事，相近的事件和伏笔，这一章埋下、后面推进或收了的伏笔）一并列出。
 * [PackSync.retractions] 用它把原句找不到了的条目列成“撤掉”的提议。
 * 以前定稿锁时代“解锁改完重新定稿”后的那一套（标待复核、标过期、挂待同步，`cascadeFinal`）随定稿锁在第 7 步之四删了；
 * 以前登记下的“改定稿后核对”和账本里标着的“待复核”照旧显示、照旧能核。
 */
object FinalCascade {
    /** 原句被改了一两个字还算在：两个字一组的重合占短的一方这么多就算（见 [ForeshadowMoves.similarity]）。 */
    const val KEEP = 0.8

    /** 后面的条目和这一章的条目内容这么像，算牵扯到（事件、伏笔、知情）。 */
    const val RELATED = 0.6

    /**
     * 原句还在不在正文里：整段原样在（规范化后），或者按句子核对：原句的每一句都在正文里，或者和正文里某一句足够像（改了一两个字、换了标点）。
     * 像不像只按原句这一句的字算（两个字一组，原句这句的有多少留在正文那句里）：正文里一个短句恰好是原句的一部分，不算原句还在。
     */
    fun quoteKept(text: String, quote: String): Boolean {
        val q = ChapterSyncs.normalize(quote).trim('"', '\'')
        if (q.isEmpty()) return true
        if (q in ChapterSyncs.normalize(text)) return true
        val t = bare(text)
        val lines = sentences(text).map(::bare).filter { it.length >= 2 }
        return sentences(quote).map(::bare).filter { it.length >= 2 }.all { qs ->
            qs in t || lines.any { coverage(qs, it) >= KEEP }
        }
    }

    private fun sentences(s: String) = s.split(Regex("(?<=[。！？!?…])|\\n"))

    /** 比句子用的写法：规范化，去掉标点和引号。 */
    private fun bare(s: String) = ChapterSyncs.normalize(s).replace(Regex("[\\p{P}\\p{S}]"), "")

    /** 原句的一句 [q] 有多少（两个字一组）留在正文的一句 [line] 里。 */
    private fun coverage(q: String, line: String): Double {
        val gq = q.windowed(2).toSet()
        return (gq intersect line.windowed(2).toSet()).size.toDouble() / gq.size
    }

    fun check(text: String, chapterId: String, chapterNo: Int, ledger: List<LedgerEntry>): CascadeCheck {
        val own = ledger.filter { it.chapterId == chapterId }
        val recheck = own.filter { it.quote.isNotBlank() && !it.recheck && !quoteKept(text, it.quote) }
        fun later(e: LedgerEntry) = (e.from ?: 0) > chapterNo
        fun related(o: LedgerEntry, e: LedgerEntry): Boolean = when (o.kind) {
            LedgerKind.STATE, LedgerKind.HOLD -> e.kind == o.kind && o.subject.isNotBlank() && o.aspect.isNotBlank() &&
                e.subject.trim() == o.subject.trim() && e.aspect.trim() == o.aspect.trim()
            LedgerKind.KNOW -> e.kind == LedgerKind.KNOW && e.subject.trim() == o.subject.trim() && ForeshadowMoves.similarity(e.text, o.text) >= RELATED
            LedgerKind.EVENT, LedgerKind.PROMISE -> e.kind != LedgerKind.TIME && ForeshadowMoves.similarity(e.text, o.text) >= RELATED
            LedgerKind.TIME -> false
        }
        val affected = LinkedHashMap<String, Pair<LedgerEntry, LedgerEntry>>()
        own.forEach { o ->
            ledger.filter { e -> e.id != o.id && e.chapterId != chapterId && later(e) && related(o, e) }
                .forEach { e -> affected.putIfAbsent(e.id, e to o) }
            // 这一章埋下的伏笔，后面推进了、收了：那几章写的是按这一章的埋法接的。
            if (o.kind == LedgerKind.PROMISE && (o.lastAdvanced ?: 0) > chapterNo || o.kind == LedgerKind.PROMISE && (o.closed ?: 0) > chapterNo) {
                affected.putIfAbsent(o.id, o to o)
            }
        }
        // 收在后面章的伏笔：账本里那一条的 chapterId 是收的那一章，埋在这一章（from 是这一章）。
        ledger.filter { it.kind == LedgerKind.PROMISE && it.from == chapterNo && it.chapterId != chapterId && it.chapterId.isNotEmpty() }
            .forEach { affected.putIfAbsent(it.id, it to it) }
        return CascadeCheck(recheck, affected.values.sortedBy { it.first.from ?: 0 })
    }
}
