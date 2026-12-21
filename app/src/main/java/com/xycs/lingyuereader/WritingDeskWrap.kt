package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.CheckRule
import com.xycs.lingyuereader.data.LedgerConflict
import com.xycs.lingyuereader.data.QuoteMatch
import com.xycs.lingyuereader.data.RepeatReport
import com.xycs.lingyuereader.data.RuleHit
import com.xycs.lingyuereader.data.RuleReport
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.DigestJob
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.LearnCandidate
import com.xycs.lingyuereader.data.LearnKind
import com.xycs.lingyuereader.data.PackDoc
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.PackSync
import com.xycs.lingyuereader.data.StoryDigest
import com.xycs.lingyuereader.data.StoryDigests
import com.xycs.lingyuereader.data.SyncGroup
import com.xycs.lingyuereader.data.SyncItem
import com.xycs.lingyuereader.data.VolumeDigest
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.addPackNotes
import com.xycs.lingyuereader.data.chapterNo
import com.xycs.lingyuereader.data.staleLedger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// ---------- 写作模式 v2：体检和收尾（docs/writing-v2.md 第四节 4、5） ----------
//
// 体检不拦人：本机的几样（禁用套话、本书高频说法、检查规则、AI 腔句式）由编辑器随写随算，这里只把它们换成一条条可以
// 定位、让 AI 改这句、不改的“体检项”；AI 的两样（对照状态查矛盾、读者快检）作者点了“体检”或打开收尾时各发一次。
// 收尾一屏：本章摘要、状态更新清单（逐条勾、改）、下一章要点草稿，“收好”一次写进去：账本按章写（能撤回），摘要进本章细纲卡，
// 要点进下一章的卡，再记下这一章收尾时正文的指纹（以后改了这一章，状态里这一章的那几条就标“可能过时”）。

/** 体检项的几类：[ai] 为真的是 AI 查的（对照状态、读者快检），其余在本机算。 */
enum class CheckKind(val label: String, val ai: Boolean = false) {
    BANNED("禁用套话"),
    REPEAT("本书高频"),
    RULE("规则"),
    VOICE("AI 腔句式"),
    STATE("对照状态", ai = true),
    HOOK("钩子", ai = true),
    PAYOFF("爽点", ai = true),
    PACING("节奏", ai = true),
}

/**
 * 体检的一条：[title] 是一句话（哪里不对、读者快检的那一句），[quote] 是正文里标出来的字，[range] 是体检那一刻它在正文里的位置
 * （整章的规则，比如篇幅，没有位置）。对照状态的还带着违背的那条状态（[evidence]，〔状N〕和它的内容；[entryId] 是账本 id）。
 * [key] 认“不改”：哪一类、哪条规则、所在的那一句（那一句改了就对不上，又会列出来）。
 */
data class CheckItem(
    val kind: CheckKind,
    val title: String,
    val quote: String,
    val range: IntRange?,
    val key: String,
    val evidence: String = "",
    val entryId: String? = null,
) {
    /** 在现在的正文 [text] 里在哪：原位置上还是这几个字就用原位置，否则按字找（找不到为空：那一句已经改过了）。 */
    fun locate(text: String): IntRange? {
        val r = range ?: return null
        if (quote.isEmpty()) return null
        if (r.first >= 0 && r.last < text.length && text.regionMatches(r.first, quote, 0, quote.length) && r.last - r.first + 1 == quote.length) return r
        return QuoteMatch.range(text, quote)
    }

    /** “AI 改这句”时给 AI 的要求。 */
    val ask: String
        get() = when (kind) {
            CheckKind.BANNED -> "这句里的「$quote」是禁用套话：换成具体的写法，意思、人称不变，别的字尽量不动。"
            CheckKind.VOICE -> "这句有 AI 腔（$title）：改得像人写的，意思不变，别的字尽量不动。"
            CheckKind.RULE -> "这句不合作者的检查规则（$title）：按规则改这句，意思不变。"
            CheckKind.REPEAT -> "「$quote」是这本书里反复用的说法：换个说法，意思不变，别的字尽量不动。"
            CheckKind.STATE -> "这句和故事状态对不上：$title（状态：${evidence.substringAfter('〕')}）。改这句，让它和状态一致，别的情节不动。"
            CheckKind.HOOK, CheckKind.PAYOFF, CheckKind.PACING -> "读者快检（${kind.label}）：$title。照这一条改这句。"
        }
}

/** 体检项的纯计算（编辑器、测试共用）。 */
object DeskChecks {
    /** 本机的一次最多列这么多条（一条规则超了很多处时，前面的先列）。 */
    const val LOCAL_MAX = 60

    /** 同一条规则最多列几处。 */
    const val PER_RULE = 8

    private const val ENDS = "。！？!?…"
    private const val CLOSE = "”」』\"’"

    /** [range] 所在的那一句（到句末标点、后引号为止，不跨段）。 */
    fun sentence(text: String, range: IntRange): IntRange {
        val from = range.first.coerceIn(0, text.length)
        val to = (range.last + 1).coerceIn(from, text.length)
        var s = from
        while (s > 0 && text[s - 1] !in ENDS && text[s - 1] != '\n') s--
        while (s < from && (text[s].isWhitespace() || text[s] in CLOSE)) s++
        var e = to
        while (e < text.length && text[e] !in ENDS && text[e] != '\n') e++
        while (e < text.length && (text[e] in ENDS || text[e] in CLOSE)) e++
        return s until e
    }

    /** “不改”的键：类、规则（或状态条目）、所在的那一句；没有位置的（整章的规则）带上整章正文的指纹。 */
    fun key(kind: CheckKind, rule: String, text: String, range: IntRange?): String {
        val where = range?.let { r -> text.substring(sentence(text, r)).take(120) } ?: ("章#" + ChapterSyncs.hash(text))
        return kind.name + "|" + rule + "|" + where
    }

    /** 规则命中算哪一类：我的黑名单、内置清单里的禁用说法算禁用套话，内置清单的其余（至多几次、短段）算 AI 腔句式，别的是作者的检查规则。 */
    fun kindOf(hit: RuleHit): CheckKind = when {
        AiCliche.isBanned(hit) -> CheckKind.BANNED
        hit.rule.source.doc == AiCliche.DOC -> if ((hit.rule as? CheckRule.Count)?.max == 0) CheckKind.BANNED else CheckKind.VOICE
        else -> CheckKind.RULE
    }

    /**
     * 本机的几样：[report] 是检查规则（作者的规则、内置 AI 腔清单、我的黑名单，编辑器一直在算的那一份），
     * [repeats] 是本书高频说法（这一章里出现了的才列）。每处一条（同一条规则最多 [PER_RULE] 处），一共最多 [LOCAL_MAX] 条。
     */
    fun local(text: String, report: RuleReport?, repeats: RepeatReport?): List<CheckItem> {
        val out = mutableListOf<CheckItem>()
        report?.hits.orEmpty().forEach { h ->
            val kind = kindOf(h)
            val ranges = h.ranges.filter { it.first >= 0 && it.last < text.length && !it.isEmpty() }
            if (ranges.isEmpty()) {
                if (h.ranges.isEmpty()) out += CheckItem(kind, h.message, "", null, key(kind, h.key, text, null))
                return@forEach
            }
            ranges.take(PER_RULE).forEach { r ->
                out += CheckItem(kind, h.message, text.substring(r), r, key(kind, h.key, text, r))
            }
        }
        repeats?.phrases.orEmpty().forEach { p ->
            val r = p.here.firstOrNull { it.first >= 0 && it.last < text.length } ?: return@forEach
            out += CheckItem(CheckKind.REPEAT, "「${p.phrase}」近 ${com.xycs.lingyuereader.data.RepeatScan.WINDOW} 章用了 ${p.total} 次", text.substring(r), r,
                key(CheckKind.REPEAT, p.phrase, text, r))
        }
        return out.take(LOCAL_MAX)
    }

    /** 对照状态查出的矛盾：每条带原句和违背的那条状态。 */
    fun state(text: String, issues: List<WritingTask.StateIssue>): List<CheckItem> = issues.map { i ->
        CheckItem(CheckKind.STATE, i.problem, i.quote, i.range, key(CheckKind.STATE, i.entryId, text, i.range), evidence = i.entry, entryId = i.entryId)
    }

    /** 读者快检的三句：钩子、爽点、节奏（缺哪项就少哪条），各带引的原句（找不到原句的没有位置）。 */
    fun reader(text: String, notes: WritingTask.ReaderNotes): List<CheckItem> =
        listOf(CheckKind.HOOK to notes.hook, CheckKind.PAYOFF to notes.payoff, CheckKind.PACING to notes.pacing).mapNotNull { (kind, n) ->
            n ?: return@mapNotNull null
            CheckItem(kind, n.line, n.quote, n.range, key(kind, "", text, n.range))
        }
}

/** AI 查的一样（对照状态、读者快检）：[loading] 在问；[items] 查出的；[problems] 读回答时丢了几条、为什么；[error] 没问成。 */
data class CheckRun(
    val loading: Boolean = true,
    val items: List<CheckItem> = emptyList(),
    val problems: List<String> = emptyList(),
    val error: String? = null,
    val requestId: String = "",
)

/** 一章的体检里 AI 那两样：没设置 AI 服务时两样都是空的（只有本机的）。 */
data class DeskCheck(val state: CheckRun?, val reader: CheckRun?) {
    val loading: Boolean get() = state?.loading == true || reader?.loading == true
}

/**
 * 收尾清单里的一行：AI 提的一条状态更新，[chosen] 是作者勾没勾；新加的一条（[WritingTask.StateUpdate.Add]）作者能改字（[text]），
 * 别的几种（收伏笔、推进、不再成立）对着账本里已有的那一条，只勾不改。
 */
data class WrapLine(val update: WritingTask.StateUpdate, val text: String, val chosen: Boolean = true) {
    val editable: Boolean get() = update is WritingTask.StateUpdate.Add

    /** 作者改过以后的这一条。 */
    fun edited(): WritingTask.StateUpdate {
        val u = update
        return if (u is WritingTask.StateUpdate.Add && text.isNotBlank() && text.trim() != u.entry.text) u.copy(entry = u.entry.copy(text = text.trim())) else u
    }

    /** 给作者看的一行（改过的按改后的）。 */
    val label: String get() = edited().label
}

/**
 * 收尾清单里的一条新人物、新设定：AI 提的 [note]，作者能改那一句（[text]），[chosen] 是勾没勾，[where] 是写进设定包的哪儿
 * （“写进《人物档案》· 追加到末尾”）。勾了的“收好”时按那时的设定包再定一次位置写进去，已经有了的不再写。
 */
data class WrapSetting(val note: WritingTask.SettingNote, val text: String, val where: String, val chosen: Boolean = true) {
    /** 作者改过以后的这一条。 */
    fun edited(): WritingTask.SettingNote = if (text.isNotBlank() && text.trim() != note.text) note.copy(text = text.trim()) else note
}

/**
 * 收尾里的“从改稿学”（作品开着“学我的改法”才有）：本机把这一章记下的 AI 原稿和正文逐段比、跨章累积出来的，加上 AI 归纳的（[candidates]）。
 * [picked] 是勾了的（本机比对来的默认勾，AI 归纳的默认不勾），[declined] 是作者取消过勾选的（收好时记进“不再提”）。
 * [loading] 在比、在问，[note] 是没做全的原因（对不齐、AI 没归纳成）。
 */
data class WrapLearn(
    val loading: Boolean = true,
    val candidates: List<LearnCandidate> = emptyList(),
    val picked: Set<String> = emptySet(),
    val declined: Set<String> = emptySet(),
    val note: String? = null,
) {
    /** 勾上、取消一条：取消勾选算作者明确不要。 */
    fun toggle(key: String, on: Boolean): WrapLearn =
        copy(picked = if (on) picked + key else picked - key, declined = if (on) declined - key else declined + key)

    /** 收好时记进“不再提”的：没勾的本机比对来的，和作者取消过勾选的 AI 归纳的（没看就收好的 AI 归纳不记，下次还能再提）。 */
    val dismissed: List<String> get() = candidates.filter { it.key !in picked && (it.source != EditLearning.FROM_AI || it.key in declined) }.map { it.key }
}

/** 收尾的新设定、新人物怎么变成设定包里的一条（纯计算，界面、测试共用）。 */
object WrapSettings {
    /** 一条变成定位用的整理条目（新设定一组）：人物带身份，设定带一句。 */
    fun item(note: WritingTask.SettingNote, chapterId: String, chapterNo: Int): SyncItem = SyncItem(
        group = SyncGroup.NEW,
        title = (if (note.character) "新人物：" else "新设定：") + note.name.ifBlank { note.text.take(12) },
        quote = note.quote,
        kind = if (note.character) PackKind.CHARACTER else PackKind.CANON,
        name = note.name.trim(),
        fields = if (note.character) listOf("身份" to note.text.trim()) else emptyList(),
        text = if (note.character) "" else note.text.trim(),
        chapterId = chapterId,
        chapter = chapterNo,
    )

    /**
     * 按现在的设定包 [docs] 给 [notes] 定位置：设定包里已经有的（同名的人物、提到过的设定）不要，返回留下的几条和它们写在哪。
     */
    fun plan(notes: List<WritingTask.SettingNote>, chapterId: String, chapterNo: Int, docs: List<Pair<PackDoc, String>>): List<Pair<WritingTask.SettingNote, SyncItem>> {
        val items = notes.map { it to item(it, chapterId, chapterNo) }
        val planned = PackSync.plan(items.map { it.second }, docs).associateBy { it.key }
        return items.mapNotNull { (n, i) -> planned[i.key]?.let { n to it } }
    }
}

/** 下一章要点存到哪：[chapterId] 为空是这一章已经是最后一章，收好时新建一章。[points] 是那一章已经存着的要点条数。 */
data class WrapNext(val chapterId: String?, val title: String, val points: Int)

/**
 * 一章的收尾：AI 的提议（[loading] 在问，[error] 没问成，[problems] 读回答时丢了的），作者改着的摘要、清单、下一章要点。
 * [saveNext] 是要不要把要点存进下一章（下一章已经有要点时默认不存，免得换掉作者写的）。[stale] 是这一章上次收尾记的条目里
 * 可能过时的条数。[conflict] 为真是上次“收好”时账本在提议以后被改过，什么都没写。[shown] 为假是作者暂时去看体检。
 */
data class DeskWrap(
    val requestId: String,
    val loading: Boolean = true,
    val proposal: WritingTask.WrapProposal? = null,
    val problems: List<String> = emptyList(),
    val error: String? = null,
    val summary: String = "",
    val lines: List<WrapLine> = emptyList(),
    val next: List<String> = emptyList(),
    val target: WrapNext? = null,
    val saveNext: Boolean = true,
    val stale: Int = 0,
    val saving: Boolean = false,
    val conflict: Boolean = false,
    val shown: Boolean = true,
    /** 新人物、新设定（勾了的写进设定包）。 */
    val settings: List<WrapSetting> = emptyList(),
    /** 从改稿学；作品关着“学我的改法”、这一章没有记下的 AI 原稿时为空。 */
    val learn: WrapLearn? = null,
) {
    /** 勾了的几条在提议里的下标。 */
    val chosen: List<Int> get() = lines.indices.filter { lines[it].chosen }
}

/**
 * “收好”写进去了什么：新加了几条状态、改了几条、要点存进了哪一章（没存为空），设定包里写了几条（[pack]：文档标题 → 条数），
 * 学到了几条（[learned]），设定包没写成的原因（[packError]：状态、摘要照样写了）。
 */
data class WrapSaved(
    val added: Int,
    val changed: Int,
    val nextTitle: String?,
    val nextId: String?,
    val pack: Map<String, Int> = emptyMap(),
    val learned: Int = 0,
    val packError: String? = null,
)

/**
 * 写作台的体检和收尾。请求走 [runner]，“AI 收到了什么”记进写作台的记录（[record]）；读写排进 [writing] 的写盘队列。
 * [changed] 在收好、读回以后调（重读账本、作品 AI 设置；[String] 是作品 id，第二个是下一章 id，没存要点为空）。
 */
class WritingDeskWrap(
    private val writing: WritingModel,
    private val runner: WritingTaskRunner,
    private val ai: AiAssistant,
    scope: CoroutineScope,
    private val clock: () -> Long,
    private val message: (String) -> Unit,
    private val record: (String, ContextRecord) -> Unit,
    private val changed: (String, String?) -> Unit = { _, _ -> },
) {
    private val scope = CoroutineScope(scope.coroutineContext + CoroutineExceptionHandler { _, e ->
        CrashLog.caught(e)
        message("体检、收尾出错了：" + (e.message ?: e.javaClass.simpleName))
    })

    private val _checks = MutableStateFlow<Map<String, DeskCheck>>(emptyMap())

    /** 各章体检里 AI 的那两样（键是 [WritingDesk.key]）；没点过体检的章没有。 */
    val checks: StateFlow<Map<String, DeskCheck>> = _checks.asStateFlow()

    private val _skips = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** 各章体检里点了“不改”的（[CheckItem.key]），存在细纲卡上。 */
    val skips: StateFlow<Map<String, Set<String>>> = _skips.asStateFlow()

    private val _stale = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** 各章收尾记的状态里可能过时的条数（收尾以后又改过这一章）。 */
    val stale: StateFlow<Map<String, Int>> = _stale.asStateFlow()

    private val _wraps = MutableStateFlow<Map<String, DeskWrap>>(emptyMap())

    /** 各章正开着的收尾。 */
    val wraps: StateFlow<Map<String, DeskWrap>> = _wraps.asStateFlow()

    private val checkJobs = ConcurrentHashMap<String, List<Job>>()
    private val wrapJobs = ConcurrentHashMap<String, Job>()
    private val learnJobs = ConcurrentHashMap<String, Job>()

    private fun key(workId: String, chapterId: String) = WritingDesk.key(workId, chapterId)

    /** 打开一章：读“不改”的记录、可能过时的条数。 */
    fun open(workId: String, chapterId: String) {
        val k = key(workId, chapterId)
        scope.launch {
            val (skips, stale) = writing.onDisk { (card(workId, chapterId).checkSkips.toSet() to staleLedger(workId, chapterId).size) to null }
            _skips.update { it + (k to skips) }
            _stale.update { it + (k to stale) }
        }
    }

    /** 正文存过以后重算可能过时的条数（[text] 是存下的正文）。 */
    fun refreshStale(workId: String, chapterId: String, text: String) {
        val k = key(workId, chapterId)
        scope.launch {
            val n = try {
                writing.onDisk { staleLedger(workId, chapterId, text).size to null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLog.caught(e)
                return@launch
            }
            _stale.update { it + (k to n) }
            _wraps.update { all -> all[k]?.let { all + (k to it.copy(stale = n)) } ?: all }
        }
    }

    // ---------- 体检 ----------

    /**
     * 体检里 AI 的两样：对照状态查矛盾、读者快检，同时发（[text] 是编辑框里现在的正文）。没设置 AI 服务时只有本机的，不发。
     * 上一次还在问就换成这一次的。
     */
    fun check(workId: String, chapterId: String, text: String) {
        val k = key(workId, chapterId)
        checkJobs.remove(k)?.forEach { it.cancel() }
        if (!ai.currentConfig.ready || text.isBlank()) {
            _checks.update { it + (k to DeskCheck(null, null)) }
            return
        }
        val stateId = UUID.randomUUID().toString()
        val readerId = UUID.randomUUID().toString()
        _checks.update { it + (k to DeskCheck(CheckRun(requestId = stateId), CheckRun(requestId = readerId))) }
        val state = scope.launch {
            val run = ask(stateId, WritingTask.StateCheck(), workId, chapterId, text) { DeskChecks.state(text, it) }
            _checks.update { all -> all[k]?.takeIf { it.state?.requestId == stateId }?.let { all + (k to it.copy(state = run)) } ?: all }
        }
        val reader = scope.launch {
            val run = ask(readerId, WritingTask.ReaderCheck(), workId, chapterId, text) { DeskChecks.reader(text, it) }
            _checks.update { all -> all[k]?.takeIf { it.reader?.requestId == readerId }?.let { all + (k to it.copy(reader = run)) } ?: all }
        }
        checkJobs[k] = listOf(state, reader)
    }

    private suspend fun <T> ask(id: String, task: WritingTask<T>, workId: String, chapterId: String, text: String, items: (T) -> List<CheckItem>): CheckRun =
        try {
            val out = runner.run(task, workId, chapterId, text, onRecord = { r -> record(id, r) })
            val v = out.result.value
            CheckRun(loading = false, items = v?.let(items).orEmpty(), problems = out.result.problems, error = out.result.error, requestId = id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CheckRun(loading = false, error = e.message ?: "请求失败", requestId = id)
        }

    /** 收起体检：还在问的停下。 */
    fun closeCheck(workId: String, chapterId: String) {
        val k = key(workId, chapterId)
        checkJobs.remove(k)?.forEach { it.cancel() }
        _checks.update { it - k }
    }

    /** 这一条不改：这一章以后不再列（记在细纲卡上，[CheckItem.key]）。 */
    fun skip(workId: String, chapterId: String, item: CheckItem) {
        val k = key(workId, chapterId)
        _skips.update { it + (k to it[k].orEmpty() + item.key) }
        scope.launch {
            try {
                writing.onDisk { updateCard(workId, chapterId) { it.skipCheck(item.key) } to null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没记下：" + (e.message ?: "写入出错"))
            }
        }
    }

    // ---------- 收尾 ----------

    /**
     * 打开收尾：问 AI 要摘要、状态更新、下一章要点草稿（没设置 AI 服务时空着，作者自己写），顺带跑一次体检。
     * 这一章已经开着收尾就只是显示出来。[again] 为真是“重新整理”：换一份新的提议。
     */
    fun wrap(workId: String, chapterId: String, text: String, again: Boolean = false) {
        val k = key(workId, chapterId)
        val open = _wraps.value[k]
        if (open != null && !again) {
            _wraps.update { it + (k to open.copy(shown = true)) }
            return
        }
        wrapJobs.remove(k)?.cancel()
        val id = UUID.randomUUID().toString()
        val ready = ai.currentConfig.ready && text.isNotBlank()
        _wraps.update { it + (k to DeskWrap(requestId = id, loading = ready, stale = _stale.value[k] ?: 0,
            error = if (ready) null else if (text.isBlank()) "这一章还没有正文" else "设置了 AI 服务，AI 才能起草摘要和状态更新；也可以自己写。")) }
        if (!again || _checks.value[k] == null) check(workId, chapterId, text)
        learnJobs.remove(k)?.cancel()
        learnJobs[k] = scope.launch { learn(workId, chapterId, text, id) }
        wrapJobs[k] = scope.launch {
            val (target, stale) = writing.onDisk { nextOf(workId, chapterId) to staleLedger(workId, chapterId, text).size to null }
            _stale.update { it + (k to stale) }
            _wraps.update { all -> all[k]?.takeIf { it.requestId == id }?.let { all + (k to it.copy(target = target, stale = stale, saveNext = target.points == 0)) } ?: all }
            if (!ready) return@launch
            val next = try {
                val out = runner.run(WritingTask.WrapUp(), workId, chapterId, text, onRecord = { r -> record(id, r) })
                val p = out.result.value
                // 新人物、新设定按现在的设定包定位置：已经有了的不列。
                val settings = p?.settings.orEmpty().takeIf { it.isNotEmpty() }?.let { notes ->
                    runCatching {
                        writing.onDisk { WrapSettings.plan(notes, p!!.chapterId, p.chapterNo, pack(workId).map { it to packText(workId, it.id) }) to null }
                    }.getOrElse { e -> if (e is CancellationException) throw e else emptyList() }
                }.orEmpty().map { (n, item) -> WrapSetting(n, n.text, item.where) }
                val apply: (DeskWrap) -> DeskWrap = { w ->
                    w.copy(loading = false, proposal = p, problems = out.result.problems, error = out.result.error,
                        summary = p?.summary.orEmpty(), lines = p?.updates.orEmpty().map { u -> WrapLine(u, (u as? WritingTask.StateUpdate.Add)?.entry?.text.orEmpty()) },
                        next = p?.next.orEmpty().take(ChapterPoints.MAX), conflict = false, settings = settings)
                }
                apply
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                { w: DeskWrap -> w.copy(loading = false, error = e.message ?: "请求失败") }
            }
            _wraps.update { all -> all[k]?.takeIf { it.requestId == id }?.let { all + (k to next(it)) } ?: all }
        }
    }

    /** 作者在收尾页上改：摘要、勾、改字、下一章要点、存不存进下一章。 */
    fun edit(workId: String, chapterId: String, transform: (DeskWrap) -> DeskWrap) {
        val k = key(workId, chapterId)
        _wraps.update { all -> all[k]?.let { all + (k to transform(it)) } ?: all }
    }

    /** 收尾页暂时收起（去看体检、看“AI 收到了什么”），开着的提议和作者改的都留着。 */
    fun show(workId: String, chapterId: String, shown: Boolean) = edit(workId, chapterId) { it.copy(shown = shown) }

    /** 不收了：提议和改的都丢掉。 */
    fun closeWrap(workId: String, chapterId: String) {
        val k = key(workId, chapterId)
        wrapJobs.remove(k)?.cancel()
        learnJobs.remove(k)?.cancel()
        _wraps.update { it - k }
    }

    /**
     * 收尾里的“从改稿学”（旧收尾的“从这章的改稿里学”搬过来）：作品开着“学我的改法”、这一章记下过 AI 原稿才做。
     * 本机把原稿和正文 [text] 按段对齐、数出作者的改法，记进跨章的累积数（同一章再收尾是重算，不叠加）；设置了联网的 AI 服务时
     * 再挑几对“原段 → 改后”请 AI 归纳（[WritingTask.LearnRules]）。本机来的默认勾，AI 归纳的默认不勾。没做全不拦收尾，原因写在收尾页上。
     */
    private suspend fun learn(workId: String, chapterId: String, text: String, id: String) {
        val k = key(workId, chapterId)
        fun set(transform: (WrapLearn?) -> WrapLearn?) =
            _wraps.update { all -> all[k]?.takeIf { it.requestId == id }?.let { all + (k to it.copy(learn = transform(it.learn))) } ?: all }
        try {
            val (data, assist) = writing.onDisk { (learning(workId) to assist(workId)) to null }
            val originals = data.originals[chapterId].orEmpty()
            if (!assist.learnEdits || originals.isEmpty()) return
            set { WrapLearn() }
            val edits = EditLearning.compare(originals, text)
            val observed = if (edits == null) emptyList() else EditLearning.observe(edits, text)
            val updated = writing.onDisk { updateLearning(workId) { EditLearning.tally(it, chapterId, observed, clock()) } to null }
            val notes = mutableListOf<String>()
            if (edits == null) notes += "AI 原稿和正文对不齐（改动太多或正文是空的），这一章没法逐段比对"
            var fromAi = emptyList<LearnCandidate>()
            val pairs = edits?.let { EditLearning.pairsForAi(it) }.orEmpty()
            if (pairs.isNotEmpty() && ai.currentConfig.ready && !ai.currentConfig.onDevice) {
                try {
                    val known = assist.banned.takeLast(30).map { "「$it」" } + assist.learned.takeLast(WorkAssist.PROMPT_LEARNED)
                    val out = runner.run(WritingTask.LearnRules(pairs, known), workId, chapterId, text, onRecord = { r -> record(id + LEARN, r) })
                    fromAi = out.result.value.orEmpty()
                    out.result.error?.let { notes += "AI 归纳没成：$it" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    notes += "AI 归纳没成：" + (e.message ?: "请求失败")
                }
            }
            val list = EditLearning.candidates(updated, assist, fromAi)
            set { WrapLearn(loading = false, candidates = list, picked = list.filter { c -> c.source != EditLearning.FROM_AI }.map { c -> c.key }.toSet(),
                note = notes.joinToString("；").ifEmpty { null }) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CrashLog.caught(e)
            set { WrapLearn(loading = false, note = "比对出错：" + (e.message ?: e.javaClass.simpleName)) }
        }
    }

    /**
     * 收好：一次写进去。先按章写账本（勾了的几条，能按章撤；提议以后账本被改过
     * 就整批不写，报 [LedgerConflict]：什么都不写，收尾页留着，让作者重新整理），再存这一章的正文（[text]，编辑框里现在的），摘要进本章细纲卡，下一章要点进下一章的卡
     * （最后一章就在同一卷末新建一章），最后记下这一章收尾时正文的指纹（以后改了这一章，这几条标“可能过时”）。
     * 成了收起收尾页，[then] 拿到写了什么。
     */
    fun commit(workId: String, chapterId: String, text: String, then: (WrapSaved) -> Unit = {}) {
        val k = key(workId, chapterId)
        val w = _wraps.value[k] ?: return
        if (w.saving || w.loading) return
        _wraps.update { it + (k to w.copy(saving = true)) }
        scope.launch {
            try {
                val saved = writing.onDisk {
                    val p = w.proposal
                    val chosen = w.chosen
                    // 账本先写：对不上（LedgerConflict）就在这里停下，别的一样都还没动。
                    val added = p?.copy(updates = w.lines.map { it.edited() })?.commit(this, workId, chosen) ?: 0
                    saveText(workId, chapterId, text)
                    updateCard(workId, chapterId) { it.copy(summary = w.summary.trim()) }
                    val points = w.next.map { it.trim() }.filter { it.isNotEmpty() }.take(ChapterPoints.MAX)
                    var nextId: String? = null
                    var nextTitle: String? = null
                    if (w.saveNext && points.isNotEmpty()) {
                        val target = nextOf(workId, chapterId).chapterId?.let { id -> get(workId)?.chapter(id) }
                            ?: get(workId)?.volumeOf(chapterId)?.let { v -> addChapter(workId, v.id)?.second }
                        if (target != null) {
                            updateCard(workId, target.id) { it.copy(points = points.map(ChapterPoints::point)) }
                            nextId = target.id
                            nextTitle = target.title
                        }
                    }
                    // 新人物、新设定：按现在的设定包再定一次位置写进去。写不成不拦别的（账本已经写了），说清楚没写成。
                    val notes = w.settings.filter { it.chosen }.map { it.edited() }
                    var packError: String? = null
                    val packed = if (p == null || notes.isEmpty()) emptyMap() else try {
                        val planned = WrapSettings.plan(notes, chapterId, p.chapterNo, pack(workId).map { it to packText(workId, it.id) })
                        addPackNotes(workId, planned.map { it.second })
                    } catch (e: Exception) {
                        packError = e.message ?: "写入出错"
                        emptyMap()
                    }
                    // 从改稿学：勾了的记进黑名单、学到的规则，作者不要的记进“不再提”。
                    val learn = w.learn?.takeIf { !it.loading }
                    val learned = learn?.candidates.orEmpty().filter { it.key in learn!!.picked }
                    updateAssist(workId) { a ->
                        learned.fold(a) { acc, c -> if (c.kind == LearnKind.BAN) acc.ban(c.text) else acc.learn(c.text) }
                            .copy(synced = a.synced + (chapterId to SyncMark(ChapterSyncs.hash(text), clock())))
                    }
                    learn?.dismissed?.takeIf { it.isNotEmpty() }?.let { keys -> runCatching { updateLearning(workId) { EditLearning.dismiss(it, keys) } } }
                    // 收好就算“已收尾”（章的状态记成 FINAL，以前叫定稿）：文风范例、卷写完了没有照旧按它判断。没有锁，以后照样能改。
                    setStatus(workId, chapterId, ChapterStatus.FINAL)
                    WrapSaved(added, chosen.count { w.lines[it].update !is WritingTask.StateUpdate.Add }, nextTitle, nextId, packed, learned.size, packError) to get(workId)
                }
                _wraps.update { it - k }
                learnJobs.remove(k)?.cancel()
                _stale.update { it + (k to 0) }
                changed(workId, saved.nextId)
                then(saved)
                saved.packError?.let { message("设定包没写成：$it；状态、摘要照样收好了") }
                digest(workId, chapterId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: LedgerConflict) {
                _wraps.update { all -> all[k]?.let { all + (k to it.copy(saving = false, conflict = true)) } ?: all }
                message(CONFLICT)
            } catch (e: Exception) {
                _wraps.update { all -> all[k]?.let { all + (k to it.copy(saving = false)) } ?: all }
                message("没收好：" + (e.message ?: "写入出错"))
                changed(workId, null)
            }
        }
    }

    /**
     * 整理前情（旧收尾的“整理前情”搬过来）：收好以后，按 [StoryDigests.plan] 看这一次要不要更新故事至今、要不要汇总这一卷的卷摘要，
     * 要的话发一次小请求（[WritingTask.Digest]）。只用已收尾（状态是 FINAL）的章的摘要；作者改过的故事至今、卷摘要不盖掉
     * （整理途中改了也不盖）。没设置 AI 服务、用的是本机模型时不做；没成只说一声，下次收尾时没并进去的章一起补上。
     */
    private fun digest(workId: String, chapterId: String) {
        val config = ai.currentConfig
        if (!config.ready || config.onDevice) return
        scope.launch {
            try {
                val (job, number) = writing.onDisk {
                    val w = get(workId) ?: return@onDisk (DigestJob(false, "", emptyList()) to 0) to null
                    val summaries = w.chapters.filter { it.status == ChapterStatus.FINAL }.associate { c -> c.id to card(workId, c.id).summary }
                    val job = StoryDigests.plan(w, chapterId, summaries[chapterId].orEmpty(), summaries, digests(workId), chapterNo(w, chapterId))
                    (job to (chapterNo(w, job.throughId.ifEmpty { chapterId }) ?: 0)) to null
                }
                if (job.isEmpty) return@launch
                val id = UUID.randomUUID().toString()
                val out = runner.run(WritingTask.Digest(job), workId, chapterId, onRecord = { r -> record(id, r) })
                val (story, volume) = out.result.value ?: run {
                    message("前情没整理成：" + (out.result.error ?: "没读懂 AI 的回答") + "；下次收尾再补")
                    return@launch
                }
                val throughId = job.throughId.ifEmpty { chapterId }
                val now = clock()
                writing.onDisk {
                    updateDigests(workId) { d ->
                        var next = d
                        if (story != null && d.story?.edited != true) next = next.copy(story = StoryDigest(story, throughId, number, at = now))
                        val vid = job.volumeId
                        if (volume != null && vid != null && d.volumes[vid]?.edited != true) next = next.copy(volumes = next.volumes + (vid to VolumeDigest(volume, job.volumeChapterIds, at = now)))
                        next
                    } to null
                }
                writing.loadDigests(workId)
                val notes = listOfNotNull("故事至今更新到这一章".takeIf { story != null }, "《${job.volumeTitle}》的卷摘要汇总好了".takeIf { volume != null })
                if (notes.isNotEmpty()) message(notes.joinToString("；") + "，写后面的章时当前情带上")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("前情没整理成：" + (e.message ?: "请求失败") + "；下次收尾再补")
            }
        }
    }

    companion object {
        const val CONFLICT = "AI 整理以后账本又改过（手动改了、别的章收尾了），这次什么都没写。点“重新整理”再来一次。"

        /** 收尾里“从改稿学”那一次请求的记录 id：收尾提议的 id 加上它。 */
        const val LEARN = "#learn"

        /** 这一章后面那一章（目录顺序）；最后一章时为空、标题写“新的一章”。 */
        fun com.xycs.lingyuereader.data.WorkStore.nextOf(workId: String, chapterId: String): WrapNext {
            val chapters = get(workId)?.chapters.orEmpty()
            val next = chapters.getOrNull(chapters.indexOfFirst { it.id == chapterId }.takeIf { it >= 0 }?.plus(1) ?: -1)
                ?: return WrapNext(null, "新的一章", 0)
            return WrapNext(next.id, next.title, card(workId, next.id).points.orEmpty().count { it.text.isNotBlank() })
        }
    }
}
