package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 账本条目的章 id（写作模式 v2，账本格式 2）：章号（“设定章号”，含细纲卡的细纲章号）照留，旁边补上对应的章 id。
 *
 * 备份里为了让旧版 App 也能恢复（旧版读账本只认它知道的字段，多一项整份拒绝），条目照旧只写章号那一份，
 * 章 id 另放在 `ledgerIds`、`ledgerCommitIds` 两个键里（旧版 App 不认这两个键，忽略）；新版恢复时再拼回去。
 */
object LedgerIds {
    /** 补章 id 时账本历史版本的说明。 */
    const val LABEL = "补章 id"

    /** 有章号、却还没有对应章 id 的：补的候选。 */
    fun missing(e: LedgerEntry): Boolean =
        (e.from != null && e.fromId == null) || (e.until != null && e.untilId == null) ||
            (e.payoff != null && e.payoffId == null) || (e.closed != null && e.closedId == null)

    /**
     * 按 [work] 现在的目录把章号映成章 id：章号按 [chapterNo] 算（细纲卡写了细纲章号的按它，见 [ChapterCard.planNumber]，
     * 挪章时固定下来的章号也在那里），[cards] 是各章的细纲卡（没有的按空卡算）。同一个章号对着几章（拆成上下章）取目录里最前的一章。
     * 映不上的（只知道第几卷、章号超出目录）留空；已经有的章 id 不动；章号一律不动。没变的条目原样返回（同一个对象）。
     */
    fun fill(entries: List<LedgerEntry>, work: Work, cards: Map<String, ChapterCard>): List<LedgerEntry> {
        if (entries.none(::missing)) return entries
        val byNumber = HashMap<Int, String>()
        work.chapters.forEach { c ->
            val n = work.chapterNo(c.id, cards[c.id] ?: ChapterCard()) ?: return@forEach
            byNumber.putIfAbsent(n, c.id)
        }
        return entries.map { e ->
            if (!missing(e)) return@map e
            val next = e.copy(
                fromId = e.fromId ?: e.from?.let(byNumber::get),
                untilId = e.untilId ?: e.until?.let(byNumber::get),
                payoffId = e.payoffId ?: e.payoff?.let(byNumber::get),
                closedId = e.closedId ?: e.closed?.let(byNumber::get),
            )
            if (next == e) e else next
        }
    }

    /**
     * 补了章 id 以后，整理记录里“整理后那一刻的样子”（[LedgerOp.Update.expected]、[LedgerOp.Remove.expected]）还是补之前的：
     * 和 [filled]（补之前 → 补之后）里对得上的换成补之后的，撤回时才对得上现在的账本。倒回去的样子本身不动。
     */
    fun refreshExpected(commits: List<LedgerCommit>, filled: Map<LedgerEntry, LedgerEntry>): List<LedgerCommit> = commits.map { c ->
        c.copy(inverse = c.inverse.map { op ->
            when (op) {
                is LedgerOp.Update -> op.expected?.let(filled::get)?.let { op.copy(expected = it) } ?: op
                is LedgerOp.Remove -> op.expected?.let(filled::get)?.let { op.copy(expected = it) } ?: op
                else -> op
            }
        })
    }

    /** 去掉章 id 的那一份（给旧版 App 读的）。 */
    fun strip(e: LedgerEntry): LedgerEntry = if (!e.hasChapterIds) e else e.copy(fromId = null, untilId = null, payoffId = null, closedId = null)

    /** 一条的章 id；一项都没有为空。 */
    fun idsJson(e: LedgerEntry): JSONObject? {
        if (!e.hasChapterIds) return null
        return JSONObject().apply {
            e.fromId?.let { put("fromId", it) }
            e.untilId?.let { put("untilId", it) }
            e.payoffId?.let { put("payoffId", it) }
            e.closedId?.let { put("closedId", it) }
        }
    }

    private val KEYS = setOf("fromId", "untilId", "payoffId", "closedId")
    private val ID = Regex("""[A-Za-z0-9-]{1,64}""")

    /** 把 [raw]（[idsJson] 写的那样，或者空）里的章 id 拼到 [e] 上；格式不对整份报错。 */
    fun withIds(e: LedgerEntry, raw: Any?): LedgerEntry {
        if (raw == null || raw == JSONObject.NULL) return e
        require(raw is JSONObject) { "备份账本的章 id 损坏" }
        val names = raw.keys()
        fun get(key: String): String? {
            if (!raw.has(key) || raw.isNull(key)) return null
            val value = raw.get(key)
            require(value is String && ID.matches(value)) { "备份账本的章 id 损坏" }
            return value
        }
        while (names.hasNext()) require(names.next() in KEYS) { "备份账本的章 id 损坏" }
        return e.copy(
            fromId = get("fromId") ?: e.fromId,
            untilId = get("untilId") ?: e.untilId,
            payoffId = get("payoffId") ?: e.payoffId,
            closedId = get("closedId") ?: e.closedId,
        )
    }

    /** 备份的 `ledgerIds`：和账本条目一一对应的数组（没有章 id 的是 null）；一条都没有为空，不放这个键。 */
    fun backupIds(entries: List<LedgerEntry>): JSONArray? {
        if (entries.none { it.hasChapterIds }) return null
        return JSONArray().apply { entries.forEach { put(idsJson(it) ?: JSONObject.NULL) } }
    }

    /** 恢复时把 `ledgerIds` 拼回去；数组长短和条目对不上整份报错。 */
    fun restoreIds(entries: List<LedgerEntry>, raw: JSONArray?): List<LedgerEntry> {
        if (raw == null) return entries
        require(raw.length() == entries.size) { "备份账本的章 id 数量不符" }
        return entries.mapIndexed { i, e -> withIds(e, raw.opt(i)) }
    }

    /** 整理记录里的条目都去掉章 id（给旧版 App 读的那一份）。 */
    fun stripCommits(commits: List<LedgerCommit>): List<LedgerCommit> = commits.map { c ->
        c.copy(inverse = c.inverse.map { op ->
            when (op) {
                is LedgerOp.Add -> op.copy(entry = strip(op.entry))
                is LedgerOp.Update -> op.copy(entry = strip(op.entry), expected = op.expected?.let(::strip))
                is LedgerOp.Remove -> op.copy(expected = op.expected?.let(::strip))
                else -> op
            }
        })
    }

    /**
     * 备份的 `ledgerCommitIds`：和整理记录一一对应（每笔一个数组，和它的倒回改动一一对应，每项 `{entry, expected}` 或 null）；
     * 一项章 id 都没有为空，不放这个键。
     */
    fun backupCommitIds(commits: List<LedgerCommit>): JSONArray? {
        fun of(op: LedgerOp): Any {
            val (entry, expected) = when (op) {
                is LedgerOp.Add -> op.entry to null
                is LedgerOp.Update -> op.entry to op.expected
                is LedgerOp.Remove -> null to op.expected
                else -> null to null
            }
            val a = entry?.let(::idsJson)
            val b = expected?.let(::idsJson)
            if (a == null && b == null) return JSONObject.NULL
            return JSONObject().apply { a?.let { put("entry", it) }; b?.let { put("expected", it) } }
        }
        val all = commits.map { c -> c.inverse.map(::of) }
        if (all.all { list -> list.all { it == JSONObject.NULL } }) return null
        return JSONArray().apply { all.forEach { list -> put(JSONArray().apply { list.forEach { put(it) } }) } }
    }

    /** 恢复时把 `ledgerCommitIds` 拼回去；长短对不上、格式不对整份报错。 */
    fun restoreCommitIds(commits: List<LedgerCommit>, raw: JSONArray?): List<LedgerCommit> {
        if (raw == null) return commits
        require(raw.length() == commits.size) { "备份账本整理记录的章 id 数量不符" }
        return commits.mapIndexed { i, c ->
            val ops = raw.opt(i)
            require(ops is JSONArray && ops.length() == c.inverse.size) { "备份账本整理记录的章 id 数量不符" }
            c.copy(inverse = c.inverse.mapIndexed { j, op ->
                val item = ops.opt(j)
                if (item == null || item == JSONObject.NULL) return@mapIndexed op
                require(item is JSONObject && item.keys().asSequence().all { it == "entry" || it == "expected" }) { "备份账本整理记录的章 id 损坏" }
                when (op) {
                    is LedgerOp.Add -> op.copy(entry = withIds(op.entry, item.opt("entry")))
                    is LedgerOp.Update -> op.copy(entry = withIds(op.entry, item.opt("entry")), expected = op.expected?.let { withIds(it, item.opt("expected")) })
                    is LedgerOp.Remove -> op.copy(expected = op.expected?.let { withIds(it, item.opt("expected")) })
                    else -> op
                }
            })
        }
    }
}
