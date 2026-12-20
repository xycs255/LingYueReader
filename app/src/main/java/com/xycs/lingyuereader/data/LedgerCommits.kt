package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/**
 * 一章整理进账本的那一批改动，记成能撤回的一笔（存在 ledger-commits.json，见 [WorkStore.ledgerCommits]）。
 * [inverse] 是倒回去的改动：加的删掉、改了（收伏笔、推进、改章号）的原样换回（连同修改时间），每条都带着整理后那一刻的样子
 * （[LedgerOp.Update.expected]、[LedgerOp.Remove.expected]）：之后账本又改过（手动改、后面章的整理、换回旧版本），撤回时整批拒绝。
 * 只记账本；设定包的文档有自己的历史版本和变更登记。
 */
data class LedgerCommit(
    val chapterId: String,
    /** 整理时这一章按设定算第几章。 */
    val chapterNo: Int,
    val at: Long,
    val label: String,
    val inverse: List<LedgerOp>,
)

/** 一章的一组账本改动（[WorkStore.applyLedgerByChapter]）：整理哪一章、第几章、记成哪一笔。 */
data class ChapterLedgerOps(val chapterId: String, val chapterNo: Int, val label: String, val ops: List<LedgerOp>)

/** 删章时这一章记进账本的条目怎么办：一起撤掉，或者留着标待复核。 */
enum class LedgerOnDelete { RETRACT, FLAG }

object LedgerCommits {
    /** 整理记录文件的格式版本。 */
    const val FORMAT = 1

    /** 最多留这么多笔（新的留着）：再早的章撤回不了，只能从账本的历史版本核对。 */
    const val KEEP = 300

    /**
     * 只留最近 [KEEP] 笔，按整章去：一章有一笔落到外面了，这一章还留着的几笔也去掉。只撤回留下的那几笔会报“已撤回”，
     * 落到外面那一笔记进去的却还在账本里（重新整理时又当作账本里已经有了），再也撤不回。
     */
    fun trim(commits: List<LedgerCommit>): List<LedgerCommit> {
        if (commits.size <= KEEP) return commits
        val dropped = commits.dropLast(KEEP).mapTo(HashSet()) { it.chapterId }
        return commits.takeLast(KEEP).filter { it.chapterId !in dropped }
    }

    /** 撤回整理在账本被改过时的说明。 */
    const val CONFLICT = "这一章整理后账本又改过，请从历史版本核对"

    /** 一批改动碰到的条目 id，按先后、不重复。 */
    fun touched(ops: List<LedgerOp>): List<String> = ops.map { op ->
        when (op) {
            is LedgerOp.Add -> op.entry.id
            is LedgerOp.Update -> op.entry.id
            is LedgerOp.Close -> op.id
            is LedgerOp.Remove -> op.id
            is LedgerOp.Advance -> op.id
        }
    }.distinct()

    /**
     * 从 [before] 改成 [after] 以后，把 [ids] 这几条倒回去的改动：新加的删掉、删了的加回来、改了的换回原样；没变的不管。
     * 删、改都带着 [after] 里的样子，撤回时账本里那一条已经不是这样就整批不撤。
     */
    fun inverse(before: List<LedgerEntry>, after: List<LedgerEntry>, ids: Collection<String>): List<LedgerOp> {
        val was = before.associateBy { it.id }
        val now = after.associateBy { it.id }
        return ids.toList().asReversed().mapNotNull { id ->
            val b = was[id]
            val a = now[id]
            when {
                b == null && a != null -> LedgerOp.Remove(id, expected = a)
                b != null && a == null -> LedgerOp.Add(b, exact = true)
                b != null && a != null && b != a -> LedgerOp.Update(b, expected = a, exact = true)
                else -> null
            }
        }
    }

    private fun opJson(op: LedgerOp): JSONObject = when (op) {
        is LedgerOp.Add -> JSONObject().put("op", "add").put("entry", op.entry.toJson()).apply { if (op.exact) put("exact", true) }
        is LedgerOp.Update -> JSONObject().put("op", "update").put("entry", op.entry.toJson()).apply {
            op.expected?.let { put("expected", it.toJson()) }
            if (op.exact) put("exact", true)
        }
        is LedgerOp.Remove -> JSONObject().put("op", "remove").put("id", op.id).apply { op.expected?.let { put("expected", it.toJson()) } }
        // 倒回去的改动只有加、改、删三种（见 [inverse]）。
        else -> throw IllegalArgumentException("整理记录只记加、改、删")
    }

    private fun entry(o: JSONObject, key: String): LedgerEntry = requireNotNull(LedgerEntry.fromJson(o.getJSONObject(key))) { "账本整理记录里的条目无效" }

    private fun op(o: JSONObject): LedgerOp {
        val expected = if (o.has("expected") && !o.isNull("expected")) entry(o, "expected") else null
        return when (o.optString("op")) {
            "add" -> LedgerOp.Add(entry(o, "entry"), o.optBoolean("exact"))
            "update" -> LedgerOp.Update(entry(o, "entry"), expected, o.optBoolean("exact"))
            "remove" -> LedgerOp.Remove(o.getString("id").also { require(it.isNotEmpty()) { "账本整理记录无效" } }, expected)
            else -> throw IllegalArgumentException("账本整理记录无效")
        }
    }

    fun toJson(commits: List<LedgerCommit>): JSONObject = JSONObject().put("format", FORMAT).put("commits", JSONArray().apply {
        commits.forEach { c ->
            put(JSONObject().put("chapterId", c.chapterId).put("chapterNo", c.chapterNo).put("at", c.at).put("label", c.label)
                .put("inverse", JSONArray().apply { c.inverse.forEach { put(opJson(it)) } }))
        }
    })

    /** 读整理记录；任一笔读不出整份报错（由调用方另存原文件）。 */
    fun parse(raw: String): List<LedgerCommit> {
        val o = JSONObject(raw)
        if (o.has("format")) {
            require(runCatching { BigDecimal(o.get("format").toString()).intValueExact() == FORMAT }.getOrDefault(false)) { "账本整理记录格式版本不受支持" }
        }
        val a = o.getJSONArray("commits")
        return (0 until a.length()).map { i ->
            val c = a.getJSONObject(i)
            val ops = c.getJSONArray("inverse")
            LedgerCommit(
                chapterId = c.getString("chapterId").also { require(it.isNotEmpty()) { "账本整理记录无效" } },
                chapterNo = c.getInt("chapterNo"),
                at = c.getLong("at"),
                label = c.optString("label"),
                inverse = (0 until ops.length()).map { op(ops.getJSONObject(it)) },
            )
        }
    }

    /**
     * 撤掉账本里这一条（删章、改稿后原句找不到了）：收在这一章的旧伏笔（埋在前面）改回还开着，依据清掉（那是收的那一句）；
     * 前面章的误会在这一章（[chapterId]）解开的，改回还没解开；其余删掉。都带着现在的样子，别处改过就整批不写。
     * [chapter] 是这一章按设定算第几章。
     */
    fun retract(e: LedgerEntry, chapter: Int?, chapterId: String? = null): LedgerOp = when {
        uncorrects(e, chapterId) -> LedgerOp.Update(e.copy(until = null, correctedIn = "", correctedQuote = ""), expected = e)
        reopens(e, chapter) -> LedgerOp.Update(e.copy(done = false, closed = null, quote = "", chapterId = "", recheck = false), expected = e)
        else -> LedgerOp.Remove(e.id, expected = e)
    }

    /** [retract] 是把收在第 [chapter] 章的旧伏笔改回还开着（不是删掉）。 */
    fun reopens(e: LedgerEntry, chapter: Int?): Boolean =
        e.kind == LedgerKind.PROMISE && e.done && (e.from == null || (chapter != null && e.from < chapter))

    /** [retract] 是把前面章记的、在 [chapterId] 这一章解开的误会改回还没解开（不是删掉）。 */
    fun uncorrects(e: LedgerEntry, chapterId: String?): Boolean =
        !chapterId.isNullOrEmpty() && e.correctedIn == chapterId && e.chapterId != chapterId
}

/** 这一章记进故事账本的有几条：整理出来的（[LedgerEntry.chapterId] 是这一章的），加上整理记录里这一章改过、现在还在的。删章前问作者用。 */
fun WorkStore.chapterLedgerCount(workId: String, chapterId: String): Int {
    val ledger = runCatching { ledger(workId) }.getOrDefault(emptyList())
    if (ledger.isEmpty()) return 0
    return chapterLedgerIds(ledger, ledgerCommits(workId), chapterId).size
}

/** [ledger] 里这一章记进去的条目 id：[LedgerEntry.chapterId] 是这一章的，加上整理记录里这一章改过、现在还在的（收、推进、不再成立）。 */
fun chapterLedgerIds(ledger: List<LedgerEntry>, commits: List<LedgerCommit>, chapterId: String): Set<String> {
    val ids = ledger.mapTo(HashSet()) { it.id }
    val own = ledger.filter { it.chapterId == chapterId }.map { it.id }
    val touched = commits.filter { it.chapterId == chapterId }.flatMap { c -> LedgerCommits.touched(c.inverse) }.filter { it in ids }
    return (own + touched).toCollection(LinkedHashSet())
}

/**
 * 状态里“可能过时”的条目（写作模式 v2，没有定稿锁）：一章收尾（或旧的整理进设定包）时记下了正文的指纹
 * （[WorkAssist.synced]），以后又改了这一章（排版不算），这一章记进账本的那几条（[chapterLedgerIds]）就可能过时了。
 * 只是显示，不改账本；下次收尾这一章，指纹换成新的就不再标。没收尾过、收尾后没改过的章没有。
 * 不另存标记：全靠收尾时记的指纹算（旧版 App、备份都照旧带着这份指纹）。
 */
object StaleLedger {
    /** 这一章正文 [text] 和收尾时的不一样了：这一章记进 [ledger] 的条目 id；没收尾过、没改过为空。 */
    fun chapter(mark: SyncMark?, text: String, ledger: List<LedgerEntry>, commits: List<LedgerCommit>, chapterId: String): Set<String> {
        if (mark == null || ChapterSyncs.isSynced(mark, text)) return emptySet()
        return chapterLedgerIds(ledger, commits, chapterId)
    }
}

/** 这一章可能过时的条目 id（见 [StaleLedger]）；[text] 是这一章现在的正文（空着读存盘的）。没收尾过的章不读账本。 */
fun WorkStore.staleLedger(workId: String, chapterId: String, text: String? = null): Set<String> {
    val mark = assist(workId).synced[chapterId] ?: return emptySet()
    val now = text ?: text(workId, chapterId)
    if (ChapterSyncs.isSynced(mark, now)) return emptySet()
    val ledger = runCatching { ledger(workId) }.getOrDefault(emptyList())
    if (ledger.isEmpty()) return emptySet()
    return StaleLedger.chapter(mark, now, ledger, ledgerCommits(workId), chapterId)
}

/** 整部作品里可能过时的条目 id（账本页标出来用，见 [StaleLedger]）。 */
fun WorkStore.staleLedger(workId: String): Set<String> {
    val work = get(workId) ?: return emptySet()
    val marks = assist(workId).synced
    val changed = work.chapters.filter { c -> marks[c.id]?.let { !ChapterSyncs.isSynced(it, text(workId, c.id)) } == true }
    if (changed.isEmpty()) return emptySet()
    val ledger = runCatching { ledger(workId) }.getOrDefault(emptyList())
    if (ledger.isEmpty()) return emptySet()
    val commits = ledgerCommits(workId)
    return changed.flatMapTo(LinkedHashSet()) { c -> chapterLedgerIds(ledger, commits, c.id) }
}

/** 有整理记录、能撤回整理的章（id）。 */
fun WorkStore.revertableChapters(workId: String): Set<String> = ledgerCommits(workId).mapTo(HashSet()) { it.chapterId }
