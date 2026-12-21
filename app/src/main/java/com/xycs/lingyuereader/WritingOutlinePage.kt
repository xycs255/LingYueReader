package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.HandoffOrigin
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerIds
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOnDelete
import com.xycs.lingyuereader.data.MoveAction
import com.xycs.lingyuereader.data.PackDoc
import com.xycs.lingyuereader.data.PackGroup
import com.xycs.lingyuereader.data.PromiseState
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.chapterNo
import com.xycs.lingyuereader.data.plannedCard
import com.xycs.lingyuereader.data.syncNames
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

// ---------- 写作模式 v2：章纲页（docs/writing-v2.md 第五节：目录即章纲） ----------
//
// 每章一行：要点（第一条，点开整张改）、状态点（未写 / 在写 / 已收尾，按正文和收尾时记的正文指纹算）、挂的伏笔（账本里计划在这一章埋、收的，
// 细纲卡上的伏笔动作）、“可能过时”（这一章的要点存下以后，设定改过、前面收过尾的章又改过）。点一章去写作台。
// “接下来 10 章”：AI 按总纲、状态和已有的章纲给一版，作者逐条勾、改；勾了的建章（或填进还没要点的章），已有要点的章不勾“替换”不动。
// 都是算出来的，不另存什么：要点存在细纲卡上（和写作台同一份），“可能过时”按卡、设定包文档、作品里的时间算。
// 第 7 步起章纲就画在作品页上、占了原来规划树的位置（ui/WritingOutlinePageUi.kt），目录管理（改名、删、移卷、拖动排序、建卷、
// 单建一章、卷摘要、撤回收尾）都在章纲的行上；一章的交接卡也在这里看、改（[handoffEdit]）。

/** 一章写到哪儿：没正文是未写，有正文是在写，收尾时记的正文指纹对得上是已收尾。 */
enum class OutlineStatus(val label: String) { UNWRITTEN("未写"), WRITING("在写"), WRAPPED("已收尾") }

/** 一章挂的一条伏笔：[label] 是“埋”“收”“推进”这样的动作，[text] 是哪一条，[done] 是已经收了。 */
data class OutlinePromise(val label: String, val text: String, val done: Boolean = false)

/**
 * 章纲页的一行。[points] 是这一章现在的要点，[saved] 为假是按旧细纲推导、没存过的。[stale] 不为空是要点可能过时，写着为什么；
 * [stateStale] 为真是这一章收尾以后又改过（状态里这一章记的可能过时）。[number] 是目录里第几章（从 1 数）。
 */
data class OutlineRow(
    val chapterId: String,
    val title: String,
    val volumeTitle: String,
    val number: Int,
    val points: List<ChapterPoint>,
    val saved: Boolean,
    val status: OutlineStatus,
    val promises: List<OutlinePromise> = emptyList(),
    val stale: String? = null,
    val stateStale: Boolean = false,
    /** 细纲卡上有这一章的摘要（收尾、补摘要写的）。 */
    val summarized: Boolean = false,
) {
    /** 有字的要点。 */
    val written: List<ChapterPoint> get() = points.filter { it.text.isNotBlank() }
}

/**
 * “接下来几章”的一行：AI 给的这一章要点（[text] 作者能改），落到 [targetId] 那一章（空是要新建的一章，[targetTitle] 写“新的一章”）。
 * [existing] 是那一章已经有的要点（有的话不勾“替换”不动它）。[chosen] 是作者勾了收下，[replace] 是勾了替换。
 */
data class NextLine(
    val number: Int,
    val text: String,
    val targetId: String?,
    val targetTitle: String,
    val existing: List<String> = emptyList(),
    val chosen: Boolean = existing.isEmpty(),
    val replace: Boolean = false,
) {
    /** 收下时会写进去：勾了、有字，那一章没有要点或勾了替换。 */
    val writes: Boolean get() = chosen && text.isNotBlank() && (existing.isEmpty() || replace)
}

/** 一次“接下来几章”：[loading] 在问，[lines] 是 AI 给的（作者在改着），[problems] 读回答时丢了的，[error] 没问成。 */
data class NextProposal(
    val requestId: String,
    val first: Int,
    val loading: Boolean = true,
    val lines: List<NextLine> = emptyList(),
    val problems: List<String> = emptyList(),
    val error: String? = null,
    val saving: Boolean = false,
)

/** “接下来几章”收下了什么：新建了几章、填了几章、换了几章、勾了但那一章已有要点没动的几章。 */
data class NextSaved(val created: Int, val filled: Int, val replaced: Int, val kept: Int)

/** 章纲页的纯计算（界面、测试共用）。 */
object OutlinePlan {
    /**
     * 算全书的章纲行。[cards]、[planned] 是各章的细纲卡和实际用的卡（推导要点用），[texts] 读正文（只读收尾过的章：算已收尾和可能过时），
     * [ledger] 是账本（章 id 补过的），[docs] 是设定包文档，[synced] 是各章收尾时记的指纹。
     */
    fun rows(
        work: Work,
        cards: Map<String, ChapterCard>,
        planned: Map<String, ChapterCard?>,
        texts: (String) -> String,
        ledger: List<LedgerEntry>,
        docs: List<PackDoc>,
        synced: Map<String, SyncMark>,
    ): List<OutlineRow> {
        val chapters = work.chapters
        val settings = docs.filter { it.group == PackGroup.SETTING }
        // 收尾以后又改过的章（按目录先后），和它最后一次改的时间。
        val changed = HashMap<String, Boolean>()
        fun wrapped(id: String): Boolean? {
            val mark = synced[id] ?: return null
            return changed.getOrPut(id) { ChapterSyncs.isSynced(mark, texts(id)) }
        }
        val promises = ledger.filter { it.kind == LedgerKind.PROMISE && it.state != PromiseState.DROPPED }
        val numbers = chapters.associate { c -> c.id to (work.chapterNo(c.id, cards[c.id] ?: ChapterCard()) ?: (chapters.indexOf(c) + 1)) }
        val out = mutableListOf<OutlineRow>()
        chapters.forEachIndexed { i, c ->
            val card = cards[c.id] ?: ChapterCard()
            val points = ChapterPoints.derive(card, planned[c.id])
            val ok = wrapped(c.id)
            val status = when {
                c.words == 0 -> OutlineStatus.UNWRITTEN
                ok == true -> OutlineStatus.WRAPPED
                else -> OutlineStatus.WRITING
            }
            val number = numbers.getValue(c.id)
            fun here(id: String?, no: Int?) = if (id != null) id == c.id else no != null && no == number
            val attached = mutableListOf<OutlinePromise>()
            promises.forEach { e ->
                if (here(e.fromId, e.from)) attached += OutlinePromise("埋", e.text.trim(), e.done)
                if (here(e.payoffId, e.payoff)) attached += OutlinePromise("收", e.text.trim(), e.done)
            }
            card.moves.forEach { m ->
                val text = m.text.trim()
                val label = if (m.action == MoveAction.PAYOFF) "收" else m.action.label
                if (text.isNotEmpty() && attached.none { it.text == text && it.label == label }) attached += OutlinePromise(label, text)
            }
            // 要点可能过时：存过、有字，这一章还没收尾；存下以后设定改过，或者前面收过尾的章又改过。
            val stale = if (card.points == null || points.none { it.text.isNotBlank() } || status == OutlineStatus.WRAPPED) null else {
                val at = card.updatedAt
                settings.filter { it.updatedAt > at }.maxByOrNull { it.updatedAt }?.let { "设定《${it.title}》在要点存下以后改过" }
                    ?: chapters.take(i).lastOrNull { e -> e.updatedAt > at && wrapped(e.id) == false }?.let { "「${it.title}」收尾以后又改过" }
            }
            out += OutlineRow(c.id, c.title, work.volumeOf(c.id)?.title.orEmpty(), i + 1, points, card.points != null, status,
                attached, stale, stateStale = ok == false, summarized = card.summary.isNotBlank())
        }
        return out
    }

    /** 要补摘要的章：有正文、没收过尾、还没有摘要（导入的长书一下子几十章，见 [WritingAi.summarizeAll]）。 */
    fun needSummary(rows: List<OutlineRow>): List<OutlineRow> =
        rows.filter { it.status == OutlineStatus.WRITING && !it.summarized }

    /**
     * “接下来几章”从哪一章起：目录里第一章没正文、也没要点的（从 0 数）；都有就是目录末尾（全是新建的）。
     */
    fun start(rows: List<OutlineRow>): Int =
        rows.indexOfFirst { it.status == OutlineStatus.UNWRITTEN && it.written.isEmpty() }.let { if (it < 0) rows.size else it }

    /** 已有的章纲（给 AI 看）：每章一行“第k章「章名」：要点；要点”，到 [until]（不含）为止，没有要点的章写“（还没有要点）”。 */
    fun outline(rows: List<OutlineRow>, until: Int = rows.size): String = rows.take(until).joinToString("\n") { r ->
        "第${r.number}章「${r.title}」：" + (r.written.joinToString("；") { it.text.trim().replace("\n", " ") }.ifEmpty { "（还没有要点）" }) +
            (if (r.status == OutlineStatus.UNWRITTEN) "" else "（${r.status.label}）")
    }

    /** AI 给的几行落到哪几章：从 [first] 起（目录里的序号，从 1 数）按顺序，目录里有的就是那一章，过了目录末尾是新建的。 */
    fun targets(rows: List<OutlineRow>, lines: List<WritingTask.OutlineLine>): List<NextLine> = lines.map { l ->
        val row = rows.getOrNull(l.number - 1)
        NextLine(l.number, l.text, row?.chapterId, row?.title ?: "新的一章", row?.written.orEmpty().map { it.text })
    }

    /**
     * 收下“接下来几章”里会写的几行（[NextLine.writes]）：落在目录里的章换成这一行的要点，新建的在最后一卷末一次建好。
     * 一步出错就撤回（新建的删掉、改过的卡换回原来的要点），不留半截。返回收下了什么。
     */
    fun apply(store: WorkStore, workId: String, lines: List<NextLine>): NextSaved {
        val writes = lines.filter { it.writes }
        val kept = lines.count { it.chosen && it.text.isNotBlank() && it.existing.isNotEmpty() && !it.replace }
        val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
        val existing = writes.filter { it.targetId != null && work.chapter(it.targetId) != null }
        val fresh = writes.filter { it.targetId == null }
        val before = existing.associate { it.targetId!! to store.card(workId, it.targetId).points }
        val done = mutableListOf<String>()
        var added = emptyList<com.xycs.lingyuereader.data.WorkChapter>()
        try {
            existing.forEach { l ->
                store.updateCard(workId, l.targetId!!) { it.copy(points = listOf(ChapterPoints.point(l.text))) }
                done += l.targetId
            }
            if (fresh.isNotEmpty()) {
                val volume = work.volumes.lastOrNull() ?: throw IllegalStateException("作品里没有卷")
                added = store.addChapters(workId, volume.id, fresh.size)?.second ?: throw IllegalStateException("卷不在了")
                added.zip(fresh).forEach { (c, l) -> store.updateCard(workId, c.id) { it.copy(points = listOf(ChapterPoints.point(l.text))) } }
            }
        } catch (e: Exception) {
            done.forEach { id -> runCatching { store.updateCard(workId, id) { it.copy(points = before[id]) } } }
            added.forEach { c -> runCatching { store.deleteChapter(workId, c.id, LedgerOnDelete.RETRACT) } }
            throw e
        }
        val filled = existing.count { before[it.targetId].isNullOrEmpty() || before[it.targetId]!!.none { p -> p.text.isNotBlank() } }
        return NextSaved(created = fresh.size, filled = filled, replaced = existing.size - filled, kept = kept)
    }
}

/** 读全书的章纲行（在写盘队列里调）。 */
fun WorkStore.outlineRows(workId: String): List<OutlineRow> {
    val work = get(workId) ?: return emptyList()
    val cards = work.chapters.associate { it.id to card(workId, it.id) }
    val planned = work.chapters.associate { c -> c.id to runCatching { plannedCard(workId, c.id).card }.getOrNull() }
    val ledger = runCatching { LedgerIds.fill(ledger(workId), work, cards) }.getOrDefault(emptyList())
    return OutlinePlan.rows(work, cards, planned, { text(workId, it) }, ledger, pack(workId), assist(workId).synced)
}

/**
 * 章纲上一章的交接卡（这一章结尾的场面、在场人物、情绪、没了结的、章末钩子，给下一章开头接住）：[card] 是现在的那份——
 * 存着的（作者改过的，或正文没改过的），不然本机从结尾抽一份（不存）。[stored] 为真是存过；[outdated] 为真是作者改过的那份照用，
 * 但这一章正文之后又改过。没正文、也没存过的为空。
 */
data class HandoffEdit(val chapterId: String, val title: String, val card: ChapterHandoff, val stored: Boolean, val outdated: Boolean = false)

/** 读一章的交接卡（在写盘队列里调）。 */
fun WorkStore.handoffEdit(workId: String, chapterId: String): HandoffEdit? {
    val work = get(workId) ?: return null
    val c = work.chapter(chapterId) ?: return null
    val stored = handoff(workId, chapterId)
    var body: String? = null
    fun text() = body ?: text(workId, chapterId).also { body = it }
    val fresh = stored != null && Handoffs.fresh(stored, c.updatedAt, ::text)
    if (stored != null && (fresh || stored.edited)) return HandoffEdit(c.id, c.title, stored, stored = true, outdated = !fresh)
    if (text().isBlank()) return null
    // 账本里记过的地点（人物状态里“位置”那一方面、短的）：本机抽“场景”用。
    val places = runCatching { ledger(workId) }.getOrDefault(emptyList())
        .filter { it.kind == LedgerKind.STATE && it.aspect == "位置" && it.text.trim().length in 2..12 }.map { it.text.trim().trimEnd('。') }
    val hook = runCatching { plannedCard(workId, chapterId).card.hook }.getOrDefault("")
    return HandoffEdit(c.id, c.title, Handoffs.local(text(), syncNames(workId), places, hook), stored = false)
}

/**
 * 存作者改过的交接卡：记成“你改过的”（[HandoffOrigin.AUTHOR]，不会被自动重新整理盖掉），连同现在正文的指纹和章的修改时间。
 * [card] 为空是不要存着的那份了（以后本机从结尾抽）。
 */
fun WorkStore.saveHandoffEdit(workId: String, chapterId: String, card: ChapterHandoff?, now: Long = System.currentTimeMillis()) {
    val c = get(workId)?.chapter(chapterId) ?: throw IllegalStateException("章节不在了")
    if (card == null) {
        saveHandoff(workId, chapterId, null)
        return
    }
    val clean = card.copy(
        scene = card.scene.trim(), mood = card.mood.trim(), hook = card.hook.trim(),
        people = card.people.filter { it.name.isNotBlank() },
        open = card.open.map { it.trim() }.filter { it.isNotEmpty() }.take(Handoffs.MAX_OPEN),
        origin = HandoffOrigin.AUTHOR, hash = Handoffs.hash(text(workId, chapterId)), textAt = c.updatedAt, at = now,
    )
    saveHandoff(workId, chapterId, clean)
}

/**
 * 章纲页：各作品的章纲行、正开着的“接下来几章”。改要点走写作台（[desk]，和写作台同一份、停一下再存），
 * 请求走 [runner]，“AI 收到了什么”记进写作台的记录。
 */
class WritingOutlinePage(
    private val writing: WritingModel,
    private val runner: WritingTaskRunner,
    private val ai: AiAssistant,
    private val desk: WritingDesk,
    scope: CoroutineScope,
    private val message: (String) -> Unit,
) {
    private val scope = CoroutineScope(scope.coroutineContext + CoroutineExceptionHandler { _, e ->
        CrashLog.caught(e)
        message("章纲页出错了：" + (e.message ?: e.javaClass.simpleName))
    })

    private val _rows = MutableStateFlow<Map<String, List<OutlineRow>>>(emptyMap())

    /** 各作品的章纲行（键是作品 id）。 */
    val rows: StateFlow<Map<String, List<OutlineRow>>> = _rows.asStateFlow()

    private val _next = MutableStateFlow<Map<String, NextProposal>>(emptyMap())

    /** 各作品正开着的“接下来几章”。 */
    val next: StateFlow<Map<String, NextProposal>> = _next.asStateFlow()

    private val jobs = HashMap<String, Job>()

    /** 读（重读）这部作品的章纲行。 */
    fun load(workId: String) {
        scope.launch {
            val rows = try {
                writing.onDisk { outlineRows(workId) to null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLog.caught(e)
                message("章纲没读出来：" + (e.message ?: "读取出错"))
                return@launch
            }
            _rows.update { it + (workId to withDesk(workId, rows)) }
        }
    }

    /** 改了还没存上的要点（写作台停一下才存）以写作台的为准，读盘的不把刚改的盖回去。 */
    private fun withDesk(workId: String, rows: List<OutlineRow>): List<OutlineRow> = rows.map { r ->
        desk.unsavedPoints(workId, r.chapterId)?.let { r.copy(points = it, saved = true, stale = null) } ?: r
    }

    /**
     * 改一章的要点（章纲页上展开改）：马上显示，交给写作台停一下再存（和写作台的要点卡是同一份）。
     * 空行不存；一条都没有存成空的（作者删光了也算改过）。
     */
    fun setPoints(workId: String, chapterId: String, list: List<ChapterPoint>) {
        val clean = list.take(ChapterPoints.MAX)
        _rows.update { all ->
            all[workId]?.let { rows -> all + (workId to rows.map { if (it.chapterId == chapterId) it.copy(points = clean, saved = true, stale = null) else it }) } ?: all
        }
        desk.setPoints(workId, chapterId, clean)
    }

    /** 接下来 [count] 章：AI 按总纲、状态、已有的章纲给一版。没设置 AI 服务时说一声。 */
    fun proposeNext(workId: String, count: Int = WritingTask.DEFAULT_NEXT) {
        if (!ai.currentConfig.ready) {
            message(WritingDesk.NOT_READY)
            return
        }
        if (_next.value[workId]?.loading == true) return
        val id = UUID.randomUUID().toString()
        jobs.remove(workId)?.cancel()
        jobs[workId] = scope.launch {
            writing.works.value.firstOrNull { it.id == workId }?.chapters?.forEach { c -> desk.flushPoints(workId, c.id) }
            val rows = withDesk(workId, writing.onDisk { outlineRows(workId) to null })
            _rows.update { it + (workId to rows) }
            if (rows.isEmpty()) {
                message("作品里没有章")
                return@launch
            }
            val start = OutlinePlan.start(rows)
            val first = start + 1
            _next.update { it + (workId to NextProposal(id, first)) }
            // 组装按起头那一章（目录里有的话）算：状态、前情都到它前面为止；全是新章就按最后一章。
            val anchor = rows.getOrNull(start) ?: rows.last()
            val result: (NextProposal) -> NextProposal = try {
                val task = WritingTask.NextChapters(first, count, OutlinePlan.outline(rows, minOf(rows.size, start + count)))
                val out = runner.run(task, workId, anchor.chapterId, onRecord = { r -> desk.record(id, r) })
                val lines = OutlinePlan.targets(rows, out.result.value.orEmpty())
                val done: (NextProposal) -> NextProposal = { p -> p.copy(loading = false, lines = lines, problems = out.result.problems, error = out.result.error) }
                done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val failed: (NextProposal) -> NextProposal = { p -> p.copy(loading = false, error = e.message ?: "请求失败") }
                failed
            }
            _next.update { all -> all[workId]?.takeIf { it.requestId == id }?.let { all + (workId to result(it)) } ?: all }
        }
    }

    /** 作者改“接下来几章”的一行（勾、改字、勾替换）。 */
    fun editNext(workId: String, index: Int, transform: (NextLine) -> NextLine) = _next.update { all ->
        all[workId]?.let { p -> all + (workId to p.copy(lines = p.lines.mapIndexed { i, l -> if (i == index) transform(l) else l })) } ?: all
    }

    fun closeNext(workId: String) {
        jobs.remove(workId)?.cancel()
        _next.update { it - workId }
    }

    /** 收下勾了的几行：建章、填要点（已有要点的章勾了替换才换），一次写进去；成了收起、重读章纲行，告诉作者收下了什么。 */
    fun applyNext(workId: String) {
        val p = _next.value[workId] ?: return
        if (p.loading || p.saving) return
        if (p.lines.none { it.chosen && it.text.isNotBlank() }) {
            message("一条都没勾")
            return
        }
        _next.update { it + (workId to p.copy(saving = true)) }
        scope.launch {
            val saved = try {
                writing.onDisk { OutlinePlan.apply(this, workId, p.lines) to get(workId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _next.update { all -> all[workId]?.let { all + (workId to it.copy(saving = false)) } ?: all }
                message("没收下：" + (e.message ?: "写入出错") + "，什么都没改")
                return@launch
            }
            _next.update { it - workId }
            // 写作台记着的要点（打开过的章）换成刚存的。
            p.lines.filter { it.writes && it.targetId != null }.forEach { desk.open(workId, it.targetId!!) }
            load(workId)
            message(savedLine(saved))
        }
    }

    /** 读一章的交接卡（[handoffEdit]）；读不出说一声、为空。 */
    suspend fun handoff(workId: String, chapterId: String): HandoffEdit? = try {
        writing.onDisk { handoffEdit(workId, chapterId) to null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        message("交接卡没读出来：" + (e.message ?: "读取出错"))
        null
    }

    /** 存作者改过的交接卡（[card] 为空是不要存着的那份了），成了调 [then]。 */
    fun saveHandoff(workId: String, chapterId: String, card: ChapterHandoff?, then: () -> Unit = {}) {
        scope.launch {
            try {
                writing.onDisk { saveHandoffEdit(workId, chapterId, card) to null }
                message(if (card == null) "交接卡换回自动抽的" else "交接卡存好了")
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("交接卡没存上：" + (e.message ?: "写入出错"))
            }
        }
    }

    companion object {
        fun savedLine(s: NextSaved): String {
            val parts = listOfNotNull(
                s.created.takeIf { it > 0 }?.let { "新建 $it 章" },
                s.filled.takeIf { it > 0 }?.let { "填了 $it 章" },
                s.replaced.takeIf { it > 0 }?.let { "换了 $it 章" },
            )
            return (if (parts.isEmpty()) "没改什么" else "章纲收下了：" + parts.joinToString("、")) +
                if (s.kept > 0) "；${s.kept} 章已有要点，没勾替换，没动" else ""
        }
    }
}
