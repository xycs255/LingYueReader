package com.xycs.lingyuereader.data

/**
 * 伏笔走到哪一步：埋下（还没推进过）、推进中、暂缓（作者说先放着）、已收、放弃（作者说不收了）。
 * 埋下、推进中、已收按账本推断（[Foreshadows.state]），“暂缓”“放弃”要作者设：推断不出“先放着”“不收了”。
 * 放弃和已收一样算关上了（[LedgerEntry.done] 为真）：不再算开着的伏笔，不催、不挑，账本里列在“已回收”下面，标“放弃”。
 */
enum class PromiseState(val label: String) { PLANTED("埋下"), ADVANCING("推进中"), PAUSED("暂缓"), CLOSED("已收"), DROPPED("放弃") }

/**
 * 收尾时写完了一卷（[StoryDigests.volumeEnd]）：第 [volume] 卷《[title]》到第 [chapter] 章还开着的伏笔（[rows]）逐条盘点。
 * [picks] 是作者定了的（账本 id → 暂缓、已收、放弃），没定的不动。完成收尾时一批记进账本（[WorkStore.applyVolumeReview]）。
 */
data class VolumeForeshadowReview(
    val volume: Int,
    val title: String,
    val chapter: Int,
    val rows: List<LedgerEntry>,
    val picks: Map<String, PromiseState> = emptyMap(),
) {
    /** 记进账本的历史版本里的那一句。 */
    val label: String get() = "第 $volume 卷收尾盘点"

    companion object {
        /** 盘点时每条能选的：暂缓、已收、放弃（不选是不动）。 */
        val CHOICES = listOf(PromiseState.PAUSED, PromiseState.CLOSED, PromiseState.DROPPED)
    }
}

/** 拟细纲时带上的一条旧伏笔：可以推进或回收，不强制。[overdue] 为真是计划收的章已经过了，否则是停滞了 [idle] 章。 */
data class StaleForeshadow(val entry: LedgerEntry, val overdue: Boolean, val idle: Int, val last: Int?)

/**
 * 伏笔的生命周期：区分“提了一句”和“推进了”。最近一次推进（[LedgerEntry.lastAdvanced]）只认两种依据：
 * 细纲卡伏笔动作里写了“推进 / 回收”的、整理入账时 AI 标了“推进”并附上原句的。正文里再提一句、人物想起来一下都不算，
 * 不然挂了一百章的伏笔看起来一直“在动”，停滞的永远查不出来。
 */
object Foreshadows {
    /**
     * 隔多少章没推进算停滞（默认）：和线索体检的伏笔“冷了”同一个数（长篇伏笔埋二三十章很正常，取得宽）。
     * 作品里可以改（[WorkAssist.staleForeshadow]）。
     */
    const val STALE = StoryPulse.COLD_FORESHADOW

    /** 拟细纲时最多带几条旧伏笔：多了 AI 每章都想收一点，反而乱。 */
    const val PLAN_MAX = 3

    /**
     * 这条伏笔现在的状态：作者设了放弃（关上了）是放弃；收了是已收；作者设了暂缓（还没收）是暂缓；推进过是推进中，否则是埋下。
     * [advanced] 是另外算的最近推进章（比如细纲卡里的伏笔动作，见 [cardAdvances]），和账本里记的取晚的。
     */
    fun state(e: LedgerEntry, advanced: Int? = null): PromiseState = when {
        e.done && e.state == PromiseState.DROPPED -> PromiseState.DROPPED
        e.done -> PromiseState.CLOSED
        e.state == PromiseState.PAUSED -> PromiseState.PAUSED
        lastAdvanced(e, advanced) != null -> PromiseState.ADVANCING
        else -> PromiseState.PLANTED
    }

    /** 账本里记的和另外算的（[advanced]）取晚的一章。 */
    fun lastAdvanced(e: LedgerEntry, advanced: Int? = null): Int? = listOfNotNull(e.lastAdvanced, advanced).maxOrNull()

    /**
     * 作者在账本里手动改状态：改成已收是收了（收在哪章不知道就空着）；放弃也是关上（记下“放弃”，在哪章放弃的空着照旧）；
     * 从已收、放弃改回别的是重新打开；暂缓记下来；
     * 埋下、推进中只是清掉作者设的暂缓（推进中要有推进的章，没有就记成 [chapter] 这一章，[chapter] 也空着就只清暂缓）。
     */
    fun withState(e: LedgerEntry, to: PromiseState, chapter: Int? = null): LedgerEntry = when (to) {
        PromiseState.CLOSED -> e.copy(done = true, state = null)
        PromiseState.DROPPED -> e.copy(done = true, state = PromiseState.DROPPED)
        PromiseState.PAUSED -> e.copy(done = false, closed = null, state = PromiseState.PAUSED)
        PromiseState.ADVANCING -> e.copy(done = false, closed = null, state = null, lastAdvanced = e.lastAdvanced ?: chapter)
        PromiseState.PLANTED -> e.copy(done = false, closed = null, state = null, lastAdvanced = null)
    }

    /**
     * 细纲卡里的伏笔动作：账本 id → 在第几章“推进 / 回收”过（取最晚的）。[cards] 是（章号，这一章的伏笔动作），
     * 只给已经写了正文的章（细纲卡写了推进、正文还没写，不算推进），还要在 [before] 这一章之前（防剧透）。
     * “埋”不算推进（埋下是 [LedgerEntry.from]），“暂缓”也不算。
     */
    fun cardAdvances(cards: List<Pair<Int, List<ForeshadowMove>>>, before: Int = Int.MAX_VALUE): Map<String, Int> {
        val out = HashMap<String, Int>()
        cards.filter { it.first in 1 until before }.forEach { (no, moves) ->
            moves.filter { it.ledgerId.isNotEmpty() && (it.action == MoveAction.ADVANCE || it.action == MoveAction.PAYOFF) }
                .forEach { m -> out[m.ledgerId] = maxOf(out[m.ledgerId] ?: 0, no) }
        }
        return out
    }

    /**
     * 写第 [chapter] 章（拟细纲）时可以推进或回收的旧伏笔，最多 [limit] 条：先挑超期的（计划收的章过了，最早该收的在前），
     * 再挑停滞的（离最近一次推进、没推进过就离埋下，超过 [after] 章——作品设的 [WorkAssist.staleForeshadow]——隔得最久的在前）。
     * 暂缓的、收了的、放弃的、只有作者知道的不挑。
     * 防剧透：只看这一章之前埋下的，推进只算这一章之前的（[advances] 由调用方按 [cardAdvances] 的 `before` 算好）。
     */
    fun stale(entries: List<LedgerEntry>, chapter: Int, advances: Map<String, Int> = emptyMap(), volume: Int? = null, limit: Int = PLAN_MAX,
              after: Int = STALE): List<StaleForeshadow> {
        val open = entries.filter { e ->
            e.kind == LedgerKind.PROMISE && !e.secret && e.state != PromiseState.PAUSED && !e.dropped && e.openAt(chapter - 1, volume) &&
                (e.from == null || e.from < chapter)
        }
        fun last(e: LedgerEntry) = listOfNotNull(e.lastAdvanced?.takeIf { it < chapter }, advances[e.id]).maxOrNull()
        val overdue = open.filter { e -> e.payoff != null && e.payoff < chapter }.sortedBy { it.payoff }
            .map { e -> StaleForeshadow(e, true, chapter - (last(e) ?: e.from ?: 0), last(e)) }
        val stalled = (open - overdue.map { it.entry }.toSet()).mapNotNull { e ->
            val since = last(e) ?: e.from ?: return@mapNotNull null
            val idle = chapter - since
            if (idle > after) StaleForeshadow(e, false, idle, last(e)) else null
        }.sortedByDescending { it.idle }
        return (overdue + stalled).take(limit)
    }

    /**
     * 卷末盘点要列的：到第 [chapter] 章（第 [volume] 卷）还开着的伏笔（暂缓的也列，作者可以改成放弃），只有作者知道的不列。
     * 后面的章已经收了的也不列：在这一章还算开着，可已经关上了，盘点里选什么都写不进去（见 [reviewOps]）。
     * 先埋的在前。
     */
    fun volumeOpen(entries: List<LedgerEntry>, chapter: Int, volume: Int? = null): List<LedgerEntry> =
        entries.filter { it.kind == LedgerKind.PROMISE && !it.secret && !it.done && it.openAt(chapter, volume) }.sortedBy { it.from ?: -1 }

    /**
     * 卷末盘点作者定了的（[picks]）对应的改动：按账本现在的样子（[current]）改，带着改之前的样子（别处刚改过就整批不写）。
     * 已收、放弃记成在第 [chapter] 章关上的；账本里没了、已经关上了（比如这一章整理时刚收了）、已经是这个状态的跳过。
     */
    fun reviewOps(current: List<LedgerEntry>, picks: Map<String, PromiseState>, chapter: Int): List<LedgerOp> =
        picks.mapNotNull { (id, to) ->
            if (to !in VolumeForeshadowReview.CHOICES) return@mapNotNull null
            val e = current.firstOrNull { it.id == id && it.kind == LedgerKind.PROMISE } ?: return@mapNotNull null
            if (e.done || state(e) == to) return@mapNotNull null
            val next = withState(e, to, chapter).let { if (it.done) it.copy(closed = chapter) else it }
            LedgerOp.Update(next, expected = e)
        }

    /** 拟细纲请求里的一行：“灯会旧案的账册（第 3 章埋；计划第 20 章收，已经过了）”。不说后面的事。 */
    fun planLine(s: StaleForeshadow): String = buildString {
        append(s.entry.text.trim().trimEnd('。'))
        val parts = mutableListOf<String>()
        s.entry.from?.let { parts += "第 $it 章埋" }
        s.last?.let { parts += "最近推进在第 $it 章" }
        if (s.overdue) parts += "计划第 ${s.entry.payoff} 章收，已经过了" else parts += "已经 ${s.idle} 章没推进"
        append("（").append(parts.joinToString("；")).append("）")
    }
}

/**
 * 定稿时把这一章细纲卡里写了“推进”的伏笔动作（对得上账本 id 的）记成账本里的最近推进（[LedgerOp.Advance]）：
 * 细纲卡写了推进、正文也写了才算，所以等定稿再记，账本“伏笔”里的“最近推进”和线索体检、拟细纲看到的一致。
 * 没有这样的动作不写账本（不多存一个历史版本）。返回记了几条。
 */
fun WorkStore.advanceFromCard(workId: String, chapterId: String): Int {
    val work = get(workId) ?: return 0
    if (text(workId, chapterId).isBlank()) return 0
    val card = card(workId, chapterId)
    val number = work.chapterNo(chapterId, card) ?: return 0
    val ids = card.moves.filter { it.action == MoveAction.ADVANCE && it.ledgerId.isNotEmpty() }.map { it.ledgerId }.distinct()
    if (ids.isEmpty()) return 0
    val ledger = ledger(workId)
    val todo = ids.filter { id -> ledger.any { it.id == id && it.kind == LedgerKind.PROMISE && !it.done && (it.lastAdvanced ?: Int.MIN_VALUE) < number } }
    if (todo.isEmpty()) return 0
    // 不记成整理记录：这不是整理，撤回这一章的整理不动它（重新整理也不会再记一遍）。
    applyLedger(workId, todo.map { LedgerOp.Advance(it, number) }, "定稿第 $number 章：记下细纲卡里的伏笔推进")
    return todo.size
}

/**
 * 卷末伏笔盘点（收尾里作者逐条定了的）一批记进账本，记成“第 V 卷收尾盘点”（只存一个历史版本，能换回）。
 * 不记成整理记录：这不是哪一章的整理，撤回这一章的整理不动它。返回改了几条（都跳过了是 0，不写账本）。
 */
fun WorkStore.applyVolumeReview(workId: String, review: VolumeForeshadowReview): Int = withProcessLock {
    if (review.picks.isEmpty()) return@withProcessLock 0
    val ops = Foreshadows.reviewOps(ledger(workId), review.picks, review.chapter)
    if (ops.isEmpty()) return@withProcessLock 0
    applyLedger(workId, ops, review.label)
    ops.size
}
