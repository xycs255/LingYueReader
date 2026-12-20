package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.saveDocFromAi
import com.xycs.lingyuereader.data.ChangeEntry
import com.xycs.lingyuereader.data.CascadeReport
import com.xycs.lingyuereader.data.HoldIssue
import com.xycs.lingyuereader.data.Holdings
import com.xycs.lingyuereader.data.advanceFromCard
import com.xycs.lingyuereader.data.LedgerOnDelete
import com.xycs.lingyuereader.data.chapterLedgerCount
import com.xycs.lingyuereader.data.revertableChapters
import com.xycs.lingyuereader.data.cascadeFinal
import com.xycs.lingyuereader.data.refinalPending
import com.xycs.lingyuereader.data.Digests
import com.xycs.lingyuereader.data.DraftIntent
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.PulseChapter
import com.xycs.lingyuereader.data.PulseRow
import com.xycs.lingyuereader.data.RepeatReport
import com.xycs.lingyuereader.data.RepeatScan
import com.xycs.lingyuereader.data.StoryDigest
import com.xycs.lingyuereader.data.StoryPulse
import com.xycs.lingyuereader.data.VolumeDigest
import com.xycs.lingyuereader.data.syncNames
import com.xycs.lingyuereader.data.ChangeKind
import com.xycs.lingyuereader.data.ChapterBrief
import com.xycs.lingyuereader.data.ChapterBriefs
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterMove
import com.xycs.lingyuereader.data.ChapterMoveConflict
import com.xycs.lingyuereader.data.ChapterTreeMarks
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.CheckRules
import com.xycs.lingyuereader.data.Foreshadow
import com.xycs.lingyuereader.data.Foreshadows
import com.xycs.lingyuereader.data.FormatKind
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.LedgerVersion
import com.xycs.lingyuereader.data.exportLedgerToPack
import com.xycs.lingyuereader.data.importLedger
import com.xycs.lingyuereader.data.ledgerImportPreview
import com.xycs.lingyuereader.data.volumeNumber
import com.xycs.lingyuereader.data.FormatResult
import com.xycs.lingyuereader.data.FormatSettings
import com.xycs.lingyuereader.data.TextFormat
import com.xycs.lingyuereader.data.PackDoc
import com.xycs.lingyuereader.data.PackImport
import com.xycs.lingyuereader.data.PlannedCard
import com.xycs.lingyuereader.data.outlineEntries
import com.xycs.lingyuereader.data.plannedCard
import com.xycs.lingyuereader.data.PackImportItem
import com.xycs.lingyuereader.data.PackImportResult
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.RuleReport
import com.xycs.lingyuereader.data.RuleSet
import com.xycs.lingyuereader.data.Snapshot
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.WorkExport
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.staleLedger
import com.xycs.lingyuereader.data.WritingReference
import com.xycs.lingyuereader.data.ReferencePart
import com.xycs.lingyuereader.data.ReferenceExcerpt
import com.xycs.lingyuereader.data.ReferenceAnalysis
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.referenceAnalysisCurrent
import com.xycs.lingyuereader.data.writingTask
import com.xycs.lingyuereader.data.references
import com.xycs.lingyuereader.data.importReference
import com.xycs.lingyuereader.data.importBookReference
import com.xycs.lingyuereader.data.referenceText
import com.xycs.lingyuereader.data.selectedChapterExcerpt
import com.xycs.lingyuereader.data.deleteReference
import com.xycs.lingyuereader.data.referenceAnalyses
import com.xycs.lingyuereader.data.setReferenceAnalysisApplied
import com.xycs.lingyuereader.data.deleteReferenceAnalysis
import com.xycs.lingyuereader.data.WritingBackup
import com.xycs.lingyuereader.data.WritingRestore
import com.xycs.lingyuereader.data.WritingStats
import com.xycs.lingyuereader.data.brief
import com.xycs.lingyuereader.data.chapterNo
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.unsynced
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

/** 导出的格式。 */
enum class ExportFormat(val label: String, val ext: String, val mime: String) {
    TXT("TXT", "txt", "text/plain"),
    EPUB("EPUB", "epub", "application/epub+zip"),
    MARKDOWN("Markdown", "md", "text/markdown"),
}

/**
 * 写作：作品列表、码字统计，以及改作品、存正文。读写盘都排成一队在后台做（先改的先落盘），
 * 改完再更新界面看的 [works]、[stats]。出错时用 [message] 告诉读者。
 */
/** 一次读四样（[WritingModel.repeatScan] 里用）。 */
private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

class WritingModel(
    private val store: WorkStore,
    private val scope: CoroutineScope,
    private val message: (String) -> Unit,
) {
    private val disk = Dispatchers.IO.limitedParallelism(1)

    private val _works = MutableStateFlow<List<Work>>(emptyList())
    val works: StateFlow<List<Work>> = _works.asStateFlow()
    private val _stats = MutableStateFlow(WritingStats())
    val stats: StateFlow<WritingStats> = _stats.asStateFlow()
    private val _loaded = MutableStateFlow(false)
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** 每章上次存历史版本的时间：写着写着每隔一阵存一版。 */
    private val lastSnapshot = HashMap<String, Long>()

    fun reload() {
        scope.launch {
            val (works, stats) = withContext(disk) { store.list() to store.stats() }
            _works.value = works
            _stats.value = stats
            _loaded.value = true
        }
    }

    fun work(id: String): Work? = _works.value.firstOrNull { it.id == id }

    private fun publish(work: Work?) {
        if (work == null) return
        _works.update { list -> (listOf(work) + list.filterNot { it.id == work.id }).sortedByDescending { it.updatedAt } }
    }

    /**
     * 写作台（[WritingDesk]）的读写也排进同一条写盘队列：收下待收块、选中改收下时先存编辑框里的正文再改，
     * 和自动保存按先后来，不会拿旧正文把刚收下的盖掉。改了作品的把它交回来（[Pair.second]），更新作品列表。
     */
    internal suspend fun <T> onDisk(block: WorkStore.() -> Pair<T, Work?>): T {
        val (value, work) = withContext(disk) { store.block() }
        publish(work)
        if (work != null) _stats.value = withContext(disk) { store.stats() }
        return value
    }

    /** 在写盘队列里做 [block]；做完更新作品列表。 */
    private fun change(failure: String, block: () -> Work?, then: (Work) -> Unit = {}) {
        scope.launch {
            try {
                val work = withContext(disk) { block() }
                publish(work)
                work?.let(then)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("$failure：${e.message ?: "写入出错"}")
            }
        }
    }

    fun create(title: String, author: String, then: (Work) -> Unit) = change("新建失败", { store.create(title, author) }, then)

    fun updateInfo(workId: String, title: String, author: String, synopsis: String) = change("保存失败", {
        store.update(workId) { it.copy(title = title.trim().ifEmpty { it.title }, author = author.trim(), synopsis = synopsis.trim()) }
    })

    /** 记下预览用的书（不算改动作品）。 */
    internal fun setPreviewBook(workId: String, bookId: String?) = store.update(workId, touch = false) { it.copy(previewBookId = bookId) }.also(::publish)

    fun delete(workId: String) {
        scope.launch {
            try {
                withContext(disk) { store.delete(workId) }
                _works.update { list -> list.filterNot { it.id == workId } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("删除失败：${e.message ?: "写入出错"}")
            }
        }
    }

    fun addChapter(workId: String, volumeId: String, then: (WorkChapter) -> Unit = {}) {
        var added: WorkChapter? = null
        change("加章失败", { store.addChapter(workId, volumeId)?.let { (w, c) -> added = c; w } }) { added?.let(then) }
    }

    fun addVolume(workId: String, title: String) = change("加卷失败", { store.addVolume(workId, title) })
    fun renameChapter(workId: String, chapterId: String, title: String) {
        if (title.isBlank()) return
        change("改名失败", { store.renameChapter(workId, chapterId, title) })
    }

    fun renameVolume(workId: String, volumeId: String, title: String) {
        if (title.isBlank()) return
        change("改名失败", { store.renameVolume(workId, volumeId, title) })
    }

    /** 删一章；这一章记进账本的按 [ledger] 一起撤掉或标待复核（[WorkStore.deleteChapter]），账本页跟着重读。 */
    fun deleteChapter(workId: String, chapterId: String, ledger: LedgerOnDelete = LedgerOnDelete.FLAG) =
        change("删除失败", { store.deleteChapter(workId, chapterId, ledger) }) { loadLedger(workId) }
    fun deleteVolume(workId: String, volumeId: String, ledger: LedgerOnDelete = LedgerOnDelete.FLAG) =
        change("删除失败", { store.deleteVolume(workId, volumeId, ledger) }) { loadLedger(workId) }

    /** 这几章记进故事账本的一共几条（删章、删卷前问作者用）。 */
    suspend fun chapterLedgerCount(workId: String, chapterIds: List<String>): Int =
        withContext(disk) { chapterIds.sumOf { store.chapterLedgerCount(workId, it) } }

    /** 有整理记录、能撤回整理的章。 */
    suspend fun revertableChapters(workId: String): Set<String> = withContext(disk) { store.revertableChapters(workId) }
    fun moveChapter(workId: String, chapterId: String, delta: Int) = change("移动失败", { store.moveChapter(workId, chapterId, delta) })

    /**
     * 拖动规划树：把一章移到 [volumeId] 卷的第 [index] 个（见 [WorkStore.moveChapterTo]）。真的动了才调 [then]，
     * 带着撤销用的记录；拖回原位什么都不写，也不调。
     */
    fun moveChapterTo(workId: String, chapterId: String, volumeId: String, index: Int, then: (ChapterMove) -> Unit = {}) {
        var move: ChapterMove? = null
        change("移动失败", {
            move = store.moveChapterTo(workId, chapterId, volumeId, index)
            if (move != null) store.get(workId) else null
        }) { move?.let(then) }
    }

    /** 撤销一次拖动；目录之后又改过时不撤（[ChapterMoveConflict]），提示作者。 */
    fun undoChapterMove(workId: String, move: ChapterMove, then: () -> Unit = {}) =
        change("没有撤销", { store.undoChapterMove(workId, move) }) { then() }

    /**
     * 规划树上每章的小标记（细纲卡、节拍、AI 拟的、账本里的伏笔），按章 id。每章的细纲卡只读一次（章号也从这张卡算）；
     * 作品又变了、上一轮还没算完时，上一轮在章与章之间停下，不在写盘队列里白占着。
     */
    // ---------- 分层前情：故事至今、卷摘要 ----------

    private val _digests = MutableStateFlow<Map<String, Digests>>(emptyMap())
    /** 各作品的故事至今和卷摘要（规划树、卷菜单上看、改）。 */
    val digests: StateFlow<Map<String, Digests>> = _digests.asStateFlow()

    fun loadDigests(workId: String) {
        scope.launch {
            val d = withContext(disk) { runCatching { store.digests(workId) }.getOrNull() } ?: return@launch
            _digests.update { it + (workId to d) }
        }
    }

    /** 改分层前情（作者改的、改回自动的）：存好再换掉页面上的。 */
    private fun changeDigests(workId: String, done: String?, transform: (Digests) -> Digests) {
        scope.launch {
            try {
                val d = withContext(disk) { store.updateDigests(workId, transform) }
                _digests.update { it + (workId to d) }
                done?.let(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存失败：${e.message ?: "写入出错"}")
            }
        }
    }

    /**
     * 作者改故事至今：存成“你改过的”，收尾时不再自动更新。清空就是删掉（下次收尾从头整理）。
     * 写到哪一章照旧（作者改的是内容，不是范围）；还没有时按现在写到的最后一章算。
     */
    fun saveStory(workId: String, text: String) = changeDigests(workId, "故事至今存好了") { d ->
        val t = text.trim()
        if (t.isEmpty()) return@changeDigests d.copy(story = null)
        val old = d.story
        val through = old?.let { it.throughId to it.throughNo } ?: run {
            val w = store.get(workId)
            val last = w?.chapters?.lastOrNull { it.words > 0 }
            (last?.id.orEmpty()) to (last?.let { w.chapterNo(it.id, store.card(workId, it.id)) } ?: 0)
        }
        d.copy(story = StoryDigest(t, through.first, through.second, edited = true, at = System.currentTimeMillis()))
    }

    /** 作者改一卷的卷摘要：存成“你改过的”，之后收尾不再自动汇总这一卷。清空就是删掉。 */
    fun saveVolumeDigest(workId: String, volumeId: String, text: String) = changeDigests(workId, "卷摘要存好了") { d ->
        val t = text.trim()
        if (t.isEmpty()) d.copy(volumes = d.volumes - volumeId)
        else d.copy(volumes = d.volumes + (volumeId to VolumeDigest(t, d.volumes[volumeId]?.chapters.orEmpty(), edited = true, at = System.currentTimeMillis())))
    }

    /** “改回自动”：留着现在的内容，去掉“你改过的”，下次收尾接着自动更新（[volumeId] 为空是故事至今）。 */
    fun resumeDigest(workId: String, volumeId: String?) = changeDigests(workId, "下次收尾时接着自动整理") { d ->
        if (volumeId == null) d.copy(story = d.story?.copy(edited = false))
        else d.copy(volumes = d.volumes[volumeId]?.let { d.volumes + (volumeId to it.copy(edited = false)) } ?: d.volumes)
    }

    // ---------- 本书高频说法、句式单调 ----------

    private val repeatCache = RepeatScan.Cache()

    /**
     * 查当前这一章（编辑器里的 [text]）的本书高频说法和句式单调：最近 [RepeatScan.WINDOW] 章（含这一章）的叙述部分。
     * 在后台算；别的章按章的修改时间记着算过的 n-gram，没改就不重算，正文在变时只重算这一章。
     */
    suspend fun repeatScan(workId: String, chapterId: String, text: String): RepeatReport = withContext(Dispatchers.Default) {
        val (work, names, assist, dismissed) = withContext(disk) {
            val w = store.get(workId)
            val places = runCatching { store.ledger(workId) }.getOrDefault(emptyList())
                .filter { it.kind == LedgerKind.STATE && it.aspect == "位置" && it.text.trim().length in 2..12 }.map { it.text.trim().trimEnd('。') }
            Quad(w, runCatching { store.syncNames(workId) }.getOrDefault(emptySet()) + places, store.assist(workId),
                runCatching { store.learning(workId).dismissed.toSet() }.getOrDefault(emptySet()))
        }
        if (work == null) return@withContext RepeatReport()
        val i = work.chapters.indexOfFirst { it.id == chapterId }
        if (i < 0) return@withContext RepeatReport()
        val window = work.chapters.subList(maxOf(0, i - RepeatScan.WINDOW + 1), i).filter { it.words > 0 }
        val nameKey = names.sorted().hashCode().toString()
        val grams = window.map { c ->
            ensureActive()
            c.title to repeatCache.get(c.id, "${c.updatedAt}:$nameKey") { RepeatScan.grams(store.text(workId, c.id), names) }
        } + (work.chapters[i].title to repeatCache.get(chapterId, "${text.hashCode()}:${text.length}:$nameKey") { RepeatScan.grams(text, names) })
        RepeatReport(RepeatScan.phrases(grams, text, names, assist.banned, dismissed), RepeatScan.monotony(text, dismissed))
    }

    /** 本书高频、句式单调点了“不再提”：记进改稿学习的“不再提”（随备份走），以后不再列。 */
    fun dismissRepeat(workId: String, key: String, then: () -> Unit = {}) {
        scope.launch {
            try {
                withContext(disk) { store.updateLearning(workId) { EditLearning.dismiss(it, listOf(key)) } }
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没记下：${e.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 线索与节奏体检 ----------

    private val pulseCache = HashMap<String, Pair<Int, List<PulseRow>>>()

    /** 体检读盘用的队列：只读，和写盘的 [disk] 分开，几百章的细纲卡读一遍也不压住保存、定稿。 */
    private val pulseDisk = Dispatchers.IO.limitedParallelism(1)

    /**
     * 线索与节奏体检（[StoryPulse]）：到现在写到的这一章（有正文的最后一章）为止。在后台算；
     * 目录、各章细纲卡文件（只看修改时间和大小，不读内容）、细纲和账本都没变就用上次算的。
     */
    suspend fun pulse(workId: String): List<PulseRow> = withContext(pulseDisk) {
        val work = store.get(workId) ?: return@withContext emptyList()
        val last = work.chapters.indexOfLast { it.words > 0 }
        if (last < 0) return@withContext emptyList()
        val ledger = runCatching { store.ledger(workId) }.getOrDefault(emptyList())
        val entries = runCatching { store.outlineEntries(workId) }.getOrDefault(emptyList())
        val cold = runCatching { store.assist(workId).staleForeshadow }.getOrDefault(Foreshadows.STALE)
        val shown = work.chapters.take(last + 1)
        val stamp = listOf(shown.map { listOf(it.id, it.title, store.cardStamp(workId, it.id)) }, entries, ledger, cold).hashCode()
        pulseCache[workId]?.takeIf { it.first == stamp }?.let { return@withContext it.second }
        val chapters = shown.map { c ->
            ensureActive()
            val card = store.plannedCard(workId, c.id, entries).card
            PulseChapter(c.id, work.chapterNo(c.id, card) ?: 0, c.title, card.threads, card.change, card.moves)
        }
        val rows = withContext(Dispatchers.Default) { StoryPulse.check(chapters, ledger, cold) }
        pulseCache[workId] = stamp to rows
        rows
    }

    /**
     * 体检表里点“带进下一章”：把这一条写进下一章（现在写到的这一章后面那一章）草稿页的“作者这次的要求”，
     * 写本章、AI 拟细纲时都会照办。复用现有的作者要求，不另造机制；已经写过同一句的不重复加。
     */
    fun carryToNext(workId: String, row: PulseRow, then: (String) -> Unit = {}) {
        scope.launch {
            try {
                val title = withContext(disk) {
                    val work = store.get(workId) ?: error("作品不在了")
                    val last = work.chapters.indexOfLast { it.words > 0 }
                    val next = work.chapters.getOrNull(last + 1) ?: error("后面还没有下一章：先在规划树里加一章")
                    val old = store.draftIntent(workId, next.id) ?: DraftIntent()
                    val line = row.request()
                    if (line !in old.instruction) {
                        val joined = listOf(old.instruction.trim(), line).filter { it.isNotEmpty() }.joinToString("；")
                        store.setDraftIntent(workId, next.id, joined, old.targetLength, old.workflowChoice)
                    }
                    next.title
                }
                then(title)
                message("已写进《$title》的作者要求")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(e.message ?: "没写进去")
            }
        }
    }

    suspend fun treeMarks(workId: String): Map<String, ChapterTreeMarks> = withContext(disk) {
        val work = store.get(workId) ?: return@withContext emptyMap()
        val ledger = runCatching { store.ledger(workId) }.getOrDefault(emptyList())
        work.chapters.associate { c ->
            ensureActive()
            val card = store.card(workId, c.id)
            c.id to ChapterTreeMarks.of(card, work.chapterNo(c.id, card), ledger)
        }
    }

    // ---------- 正文 ----------

    /** 打开一章来写：先把现在的正文存一个历史版本，这次写坏了能回到开写前。 */
    suspend fun open(workId: String, chapterId: String): String = withContext(disk) {
        val text = store.text(workId, chapterId)
        if (text.isNotBlank()) runCatching { store.snapshot(workId, chapterId, text) }
        lastSnapshot[chapterId] = System.currentTimeMillis()
        text
    }

    /** 自动保存。每写 [SNAPSHOT_EVERY] 存一个历史版本；[closing] 为真（离开这一章）时也存一版。 */
    fun save(workId: String, chapterId: String, text: String, closing: Boolean = false, onSaved: () -> Unit = {}) {
        scope.launch {
            try {
                val work = withContext(disk) {
                    // 撤销、重做一次排版（正文在排版前后两版之间来回）：不算码字数。
                    val count = formatSteps[chapterId]?.let { steps ->
                        val old = store.text(workId, chapterId)
                        steps.none { (a, b) -> (old == a && text == b) || (old == b && text == a) }
                    } ?: true
                    val saved = requireNotNull(store.saveText(workId, chapterId, text, count = count)) { "章节不在了" }
                    val now = System.currentTimeMillis()
                    if (text.isNotBlank() && (closing || now - (lastSnapshot[chapterId] ?: 0) >= SNAPSHOT_EVERY)) {
                        store.snapshot(workId, chapterId, text)
                        lastSnapshot[chapterId] = now
                    }
                    saved to store.stats()
                }
                publish(work.first)
                _stats.value = work.second
                onSaved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存失败：${e.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 自动排版 ----------

    /** 每章最近几次排版的前后两版（只在写盘队列里读写）：撤销、重做排版时认出来，不算码字数。 */
    private val formatSteps = HashMap<String, ArrayDeque<Pair<String, String>>>()

    /**
     * 一键排版写进正文：先把排版前的正文照常存（这之前打的字照常算码字数），存一个历史版本，
     * 再存排好的——排版改的标点、空格不算码字数。[then] 在写好以后调用。
     */
    fun applyFormat(workId: String, chapterId: String, before: String, after: String, then: () -> Unit = {}) {
        scope.launch {
            try {
                val (work, stats) = withContext(disk) {
                    requireNotNull(store.saveText(workId, chapterId, before)) { "章节不在了" }
                    if (before.isNotBlank()) store.snapshot(workId, chapterId, before)
                    val saved = requireNotNull(store.saveText(workId, chapterId, after, count = false)) { "章节不在了" }
                    formatSteps.getOrPut(chapterId) { ArrayDeque() }.apply {
                        addLast(before to after)
                        while (size > KEEP_FORMAT_STEPS) removeFirst()
                    }
                    saved to store.stats()
                }
                publish(work)
                _stats.value = stats
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("排版没存上：${e.message ?: "写入出错"}")
            }
        }
    }

    /** 全书排版前先看看：各章排出来的样子（存盘的正文），定稿的章单列（不排）。 */
    suspend fun previewFormat(workId: String, settings: FormatSettings, kinds: Set<FormatKind> = settings.kinds): BookFormat {
        val (chapters, texts) = withContext(disk) {
            val work = store.get(workId) ?: return@withContext emptyList<WorkChapter>() to emptyMap()
            work.chapters to work.chapters.filter { !it.locked }.associate { it.id to store.text(workId, it.id) }
        }
        return withContext(Dispatchers.Default) {
            BookFormat(
                chapters.filter { !it.locked }.map { c -> ChapterFormat(c, TextFormat.format(texts[c.id].orEmpty(), settings, kinds)) },
                chapters.filter { it.locked },
            )
        }
    }

    private val _formatRun = MutableStateFlow<FormatRun?>(null)
    /** 全书排版的进度（没在排、也没排完等着看结果时为空）。 */
    val formatRun: StateFlow<FormatRun?> = _formatRun.asStateFlow()
    private var formatJob: kotlinx.coroutines.Job? = null

    /**
     * 全书排版：按目录顺序一章章排（读存盘的正文，排之前存一个历史版本，排版改的不算码字数），跳过定稿的章；中途可以停（[stopFormat]）。
     */
    fun formatAll(workId: String, settings: FormatSettings, kinds: Set<FormatKind> = settings.kinds) {
        if (formatJob?.isActive == true) return
        val work = work(workId) ?: return
        val todo = work.chapters.filter { !it.locked }
        _formatRun.value = FormatRun(workId, total = todo.size, skipped = work.chapters.filter { it.locked }.map { it.title })
        formatJob = scope.launch {
            try {
                todo.forEachIndexed { i, c ->
                    _formatRun.update { it?.copy(done = i, current = c.title) }
                    val result = withContext(disk) {
                        val now = store.get(workId)?.chapter(c.id)
                        // 排到这一章时刚好被定稿了：也跳过。
                        if (now == null || now.locked) return@withContext null
                        val old = store.text(workId, c.id)
                        val r = TextFormat.format(old, settings, kinds)
                        if (!r.changed) return@withContext r to null
                        if (old.isNotBlank()) store.snapshot(workId, c.id, old)
                        r to store.saveText(workId, c.id, r.text, count = false)
                    }
                    result?.second?.let(::publish)
                    if (result != null && result.first.changed) {
                        _formatRun.update { it?.copy(changed = it.changed + 1, edits = it.edits + result.first.changes.size) }
                    }
                }
                _formatRun.update { it?.copy(done = todo.size, current = null) }
            } catch (e: CancellationException) {
                _formatRun.update { it?.copy(current = null, stopped = true) }
                throw e
            } catch (e: Exception) {
                _formatRun.update { it?.copy(current = null, stopped = true) }
                message("全书排版没排完：${e.message ?: "写入出错"}")
            }
        }
    }

    fun stopFormat() {
        formatJob?.cancel()
    }

    /** 看过结果了：收起进度。 */
    fun clearFormatRun() {
        if (formatJob?.isActive != true) _formatRun.value = null
    }

    /** 等前面排着的保存都写完（预览、导出前用）。 */
    suspend fun flush() = withContext(disk) { }

    suspend fun history(workId: String, chapterId: String): List<Snapshot> = withContext(disk) { store.history(workId, chapterId) }

    suspend fun snapshotText(workId: String, chapterId: String, at: Long): String? = withContext(disk) { store.snapshotText(workId, chapterId, at) }

    fun restore(workId: String, chapterId: String, at: Long, then: () -> Unit) {
        scope.launch {
            try {
                val (work, stats) = withContext(disk) { store.restore(workId, chapterId, at) to store.stats() }
                publish(work)
                _stats.value = stats
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("恢复失败：${e.message ?: "写入出错"}")
            }
        }
    }

    fun setGoal(goal: Int) {
        scope.launch {
            try {
                _stats.value = withContext(disk) {
                    store.setGoal(goal)
                    store.stats()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存目标失败：${e.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 状态、细纲卡、变更登记 ----------

    private val _changes = MutableStateFlow<Map<String, List<ChangeEntry>>>(emptyMap())
    /** 各作品的变更登记（打开过的才有），新的在前。 */
    val changes: StateFlow<Map<String, List<ChangeEntry>>> = _changes.asStateFlow()

    fun loadChanges(workId: String) {
        scope.launch {
            runCatching { withContext(disk) { store.changes(workId) } }.onSuccess { list -> _changes.update { it + (workId to list) } }
        }
    }

    private fun refreshChanges(workId: String) {
        _changes.update { it + (workId to store.changes(workId)) }
    }

    /** 改章节状态。从定稿改出去要写 [reason]；[canon] 为真表示改动涉及设定，登记里会提醒同步设定包。 */
    fun setStatus(workId: String, chapterId: String, status: ChapterStatus, reason: String = "", canon: Boolean = false, currentText: String? = null, then: () -> Unit = {}) {
        scope.launch {
            try {
                setStatusNow(workId, chapterId, status, reason, canon, currentText)
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("改状态失败：${e.message ?: "写入出错"}")
            }
        }
    }

    /**
     * 同 [setStatus]，但等它写完、失败时抛出来（不另提示）：“这章写完了”收尾要知道定稿这一步成没成，没成可以重试。
     */
    suspend fun setStatusNow(workId: String, chapterId: String, status: ChapterStatus, reason: String = "", canon: Boolean = false, currentText: String? = null) {
        val (work, stats, refinal) = withContext(disk) {
            // 解锁改过的定稿章重新定稿：定稿以后做一次级联核对（[cascade]）。看的是定稿前的登记，所以先判断再改状态。
            val refinal = status == ChapterStatus.FINAL && store.get(workId)?.chapter(chapterId)?.locked == false &&
                runCatching { store.refinalPending(workId, chapterId, currentText) }.getOrDefault(false)
            val updated = requireNotNull(store.setStatus(workId, chapterId, status, reason, canon, currentText)) { "章节不在了" }
            refreshChanges(workId)
            // 定稿：细纲卡里写了“推进”的伏笔记成账本里的最近推进（写不进去不挡定稿）。
            if (status == ChapterStatus.FINAL && runCatching { store.advanceFromCard(workId, chapterId) }.getOrDefault(0) > 0 &&
                _ledgers.value.containsKey(workId)) _ledgers.update { it + (workId to store.ledger(workId)) }
            Triple(updated, store.stats(), refinal)
        }
        publish(work)
        _stats.value = stats
        // 等级联核对做完再返回：收尾接着用定稿后的摘要整理前情，要在它标完过期之后做，不然刚整理好的又被标成过期。
        // 核对本身没成不往外抛（[cascade] 自己报），不挡定稿。
        if (refinal) cascade(workId, chapterId).join()
    }

    /**
     * 定稿章改过、重新定稿以后的级联核对（[cascadeFinal]）：本机做，不发请求，在写盘队列里跑，不挡定稿。
     * 账本、变更登记、前情有人在看就刷新；做完说一句标了什么。[then] 给测试等结果用。
     */
    fun cascade(workId: String, chapterId: String, then: (CascadeReport) -> Unit = {}): Job =
        scope.launch {
            try {
                val (report, title) = withContext(disk) {
                    val r = store.cascadeFinal(workId, chapterId)
                    refreshChanges(workId)
                    if (_ledgers.value.containsKey(workId)) _ledgers.update { it + (workId to store.ledger(workId)) }
                    if (_digests.value.containsKey(workId)) _digests.update { it + (workId to store.digests(workId)) }
                    r to store.get(workId)?.chapter(chapterId)?.title.orEmpty()
                }
                if (!report.isEmpty) message(report.message(title))
                then(report)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("改定稿后的核对没做成：${e.message ?: "读写出错"}")
            }
        }

    /**
     * 数值与持有的本机对账（[Holdings.check]）：牵涉到 [chapterId] 这一章的那几处（问题面板“事实”一组）。
     * 账本里没有这一类的条目时为空。在后台算。
     */
    suspend fun holdIssues(workId: String, chapterId: String): List<HoldIssue> = withContext(disk) {
        val ledger = runCatching { store.ledger(workId) }.getOrDefault(emptyList())
        if (ledger.none { it.kind == LedgerKind.HOLD }) return@withContext emptyList()
        withContext(Dispatchers.Default) { Holdings.check(ledger).filter { chapterId in it.chapterIds } }
    }

    /** 账本里可能过时的条目 id：收尾以后又改过的章，那一章记的几条（见 [com.xycs.lingyuereader.data.StaleLedger]）。 */
    suspend fun staleLedger(workId: String): Set<String> = withContext(disk) { store.staleLedger(workId) }

    /** 手动登记一条设定变更（和章节无关的也行）。 */
    fun addCanonChange(workId: String, reason: String) {
        scope.launch {
            try {
                withContext(disk) {
                    store.addChange(workId, ChangeEntry(WorkStore.newId(), System.currentTimeMillis(), ChangeKind.CANON, reason = reason.trim(), canon = true))
                    refreshChanges(workId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("登记失败：${e.message ?: "写入出错"}")
            }
        }
    }

    fun markSynced(workId: String, changeId: String, synced: Boolean = true) {
        scope.launch {
            runCatching {
                withContext(disk) {
                    store.markSynced(workId, changeId, synced)
                    refreshChanges(workId)
                }
            }.onFailure { message("保存失败：${it.message ?: "写入出错"}") }
        }
    }

    /** 页面编辑时同时保留盘上的原卡。自动提取的字段只存在于 [PlannedCard]，首次保存需要这个基线。 */
    data class CardSnapshot(
        val planned: PlannedCard,
        val stored: ChapterCard,
        val previous: Pair<WorkChapter, ChapterCard>?,
    )

    suspend fun cardSnapshot(workId: String, chapterId: String): CardSnapshot = withContext(disk) {
        val chapters = store.get(workId)?.chapters.orEmpty()
        val i = chapters.indexOfFirst { it.id == chapterId }
        val stored = store.card(workId, chapterId)
        CardSnapshot(
            store.plannedCard(workId, chapterId),
            stored,
            chapters.getOrNull(i - 1)?.let { it to store.plannedCard(workId, it.id).card },
        )
    }

    /** 这一章和上一章的细纲卡（上一章的钩子和承接边界写这一章时要接上）。没写过的按设定包里的细纲提取。 */
    suspend fun cards(workId: String, chapterId: String): Pair<PlannedCard, Pair<WorkChapter, ChapterCard>?> =
        cardSnapshot(workId, chapterId).let { it.planned to it.previous }

    fun saveCard(workId: String, chapterId: String, card: ChapterCard) {
        scope.launch {
            runCatching { withContext(disk) { store.saveCard(workId, chapterId, card) } }.onFailure { message("保存失败：${it.message ?: "写入出错"}") }
        }
    }

    /**
     * 按字段改细纲卡（见 [WorkStore.updateCard]）：在写盘队列里读出现在的卡再改，只动 [transform] 改到的字段，
     * 不会拿页面上的旧卡片把 AI 刚写的摘要盖掉。[then] 只在落盘成功后拿到改后的卡；
     * [onFailure] 让页面保留未保存状态并提供重试。
     */
    fun updateCard(
        workId: String,
        chapterId: String,
        transform: (ChapterCard) -> ChapterCard,
        then: (ChapterCard) -> Unit = {},
        onFailure: (Exception) -> Unit = {},
    ) {
        scope.launch {
            val merged = try {
                withContext(disk) { store.updateCard(workId, chapterId, transform) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存失败：${e.message ?: "写入出错"}")
                onFailure(e)
                return@launch
            }
            then(merged)
        }
    }

    // ---------- 设定包 ----------

    private val _packs = MutableStateFlow<Map<String, List<PackDoc>>>(emptyMap())
    /** 各作品的设定包（打开过的才有），按优先级排好。 */
    val packs: StateFlow<Map<String, List<PackDoc>>> = _packs.asStateFlow()

    fun loadPack(workId: String) {
        scope.launch {
            try {
                val docs = withContext(disk) { store.pack(workId) }
                _packs.update { it + (workId to docs) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("读取设定包失败：${e.message ?: "读取出错"}")
            }
        }
    }

    /** 在写盘队列里改设定包，改完刷新列表。 */
    private fun changePack(workId: String, failure: String, block: () -> Unit, then: () -> Unit = {}) {
        scope.launch {
            try {
                val docs = withContext(disk) {
                    block()
                    store.pack(workId)
                }
                _packs.update { it + (workId to docs) }
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("$failure：${e.message ?: "写入出错"}")
            }
        }
    }

    fun addDoc(workId: String, kind: PackKind, title: String, then: (PackDoc) -> Unit) {
        var added: PackDoc? = null
        changePack(workId, "新建失败", { added = store.addPackDoc(workId, kind, title, PackImport.template(kind)) }) { added?.let(then) }
    }

    fun updateDoc(workId: String, docId: String, transform: (PackDoc) -> PackDoc) =
        changePack(workId, "保存失败", { store.updatePackDoc(workId, docId, transform) })

    fun deleteDoc(workId: String, docId: String) = changePack(workId, "删除失败", { store.deletePackDoc(workId, docId) })

    /** 打开一份文档来改：先存一版，改坏了能回到打开前。 */
    suspend fun openDoc(workId: String, docId: String): String = withContext(disk) {
        val text = store.packText(workId, docId)
        if (text.isNotBlank()) runCatching { store.snapshot(workId, store.docKey(docId), text) }
        lastSnapshot[store.docKey(docId)] = System.currentTimeMillis()
        text
    }

    /** 自动保存文档（不算码字数）。每写 [SNAPSHOT_EVERY] 和离开时存一版。 */
    fun saveDoc(workId: String, docId: String, text: String, closing: Boolean = false, onSaved: () -> Unit = {}) {
        val key = store.docKey(docId)
        changePack(workId, "保存失败", {
            requireNotNull(store.savePackText(workId, docId, text)) { "设定文档不在了" }
            val now = System.currentTimeMillis()
            if (text.isNotBlank() && (closing || now - (lastSnapshot[key] ?: 0) >= SNAPSHOT_EVERY)) {
                store.snapshot(workId, key, text)
                lastSnapshot[key] = now
            }
        }, onSaved)
    }

    /**
     * AI 起草、改、精简的结果写进文档（和“撤回”）：写之前把 [before] 存进历史版本（[saveDocFromAi]），改坏了能回退。
     * 写完把这一刻记成刚存过一版，免得紧跟着的自动保存又存一版一样的。
     */
    fun saveDocFromAi(workId: String, docId: String, before: String, after: String, then: () -> Unit = {}) {
        val key = store.docKey(docId)
        changePack(workId, "写入失败", {
            store.saveDocFromAi(workId, docId, before, after)
            lastSnapshot[key] = System.currentTimeMillis()
        }, then)
    }

    fun docKey(docId: String) = store.docKey(docId)

    fun restoreDoc(workId: String, docId: String, at: Long, then: () -> Unit) =
        changePack(workId, "恢复失败", { store.restorePackDoc(workId, docId, at) }, then)

    /** 读选中的文件：zip 按设定包（或一包文本）读，文本文件按文件名认类型。 */
    suspend fun parseImport(files: List<Pair<String, () -> java.io.InputStream>>): List<PackImportItem> = withContext(Dispatchers.IO) {
        require(files.size <= PackImport.MAX_IMPORT_SOURCES) { "一次最多导入 ${PackImport.MAX_IMPORT_SOURCES} 个源文件" }
        val items = ArrayList<PackImportItem>()
        var storedBytes = 0L
        var expandedBytes = 0L
        files.forEach { (name, open) ->
            if (!name.endsWith(".zip", ignoreCase = true) && !PackImport.isText(name)) return@forEach
            val remaining = PackImport.MAX_IMPORT_BYTES - storedBytes
            val left = PackImport.MAX_IMPORT_FILES - items.size
            require(remaining > 0 && left > 0) { "设定包超过 ${PackImport.MAX_IMPORT_FILES} 份或 ${PackImport.MAX_IMPORT_BYTES / (1024 * 1024)} MB 导入上限" }
            val remainingArchive = PackImport.MAX_ARCHIVE_EXPANDED_BYTES - expandedBytes
            require(remainingArchive > 0) { "这批文件解压后超过 ${PackImport.MAX_ARCHIVE_EXPANDED_BYTES / (1024 * 1024)} MB 上限" }
            val zip = name.endsWith(".zip", ignoreCase = true)
            val parsed = when {
                zip -> try {
                    PackImport.readZipMeasured(open, remaining.toInt(), left, remainingArchive.toInt()).let { (inside, used) ->
                        expandedBytes += used
                        inside
                    }
                } catch (error: IllegalArgumentException) {
                    if (error.message?.startsWith("ZIP 解压后超过") == true) {
                        throw IllegalArgumentException("这批文件解压后超过 ${PackImport.MAX_ARCHIVE_EXPANDED_BYTES / (1024 * 1024)} MB 上限", error)
                    }
                    throw error
                }
                PackImport.isText(name) -> listOf(PackImport.classify(name, open().use {
                    PackImport.readText(name, it, minOf(PackImport.MAX_TEXT_BYTES, remaining.toInt(), remainingArchive.toInt()))
                }))
                else -> emptyList()
            }
            parsed.forEach { item ->
                val utf8Bytes = item.text.toByteArray(Charsets.UTF_8).size
                storedBytes += utf8Bytes
                if (!zip) expandedBytes += utf8Bytes
                require(storedBytes <= PackImport.MAX_IMPORT_BYTES && items.size < PackImport.MAX_IMPORT_FILES) {
                    "设定包超过 ${PackImport.MAX_IMPORT_FILES} 份或 ${PackImport.MAX_IMPORT_BYTES / (1024 * 1024)} MB 导入上限"
                }
                require(expandedBytes <= PackImport.MAX_ARCHIVE_EXPANDED_BYTES) {
                    "这批文件解压后超过 ${PackImport.MAX_ARCHIVE_EXPANDED_BYTES / (1024 * 1024)} MB 上限"
                }
                items += item
            }
        }
        items
    }

    fun importPack(workId: String, items: List<PackImportItem>, then: (PackImportResult) -> Unit) {
        var result: PackImportResult? = null
        var work: Work? = null
        changePack(workId, "导入失败", {
            result = store.importPack(workId, items)
            work = store.get(workId)
        }) {
            // 正文拆成的章节也要刷新作品列表。
            publish(work)
            result?.let(then)
        }
    }

    suspend fun exportPack(workId: String, out: java.io.OutputStream) = withContext(disk) {
        PackImport.writeZip(store.pack(workId).map { it to store.packText(workId, it.id) }, out)
    }

    // ---------- 故事账本 ----------

    private val _ledgers = MutableStateFlow<Map<String, List<LedgerEntry>>>(emptyMap())
    /** 各作品的故事账本（打开过的才有）。 */
    val ledgers: StateFlow<Map<String, List<LedgerEntry>>> = _ledgers.asStateFlow()

    /** 这次启动以来打开过的作品：账本的章 id 每部只在第一次打开时补一次（见 [openWork]）。 */
    private val ledgerIdsFilled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * 打开作品（作品页）：给账本补一次章 id（写作模式 v2，[WorkStore.fillLedgerIds]：能补的才补，记一版账本历史“补章 id”，章号不动）。
     * 每部作品这次启动只补一次，不在每次重读账本时补（不然每整理一章都多一版历史）。补不成不挡打开；补了就重读账本。
     */
    fun openWork(workId: String) {
        if (!ledgerIdsFilled.add(workId)) return
        scope.launch {
            val filled = withContext(disk) { runCatching { store.fillLedgerIds(workId) }.getOrDefault(0) }
            if (filled > 0) loadLedger(workId)
        }
    }

    fun loadLedger(workId: String) {
        scope.launch {
            try {
                val list = withContext(disk) { store.ledger(workId) }
                _ledgers.update { it + (workId to list) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("读取故事账本失败：${e.message ?: "读取出错"}")
            }
        }
    }

    /**
     * 在写盘队列里改账本，改完重读刷新页面；[then] 拿到 [block] 的结果。没改成也重读一遍（条目可能已经被别处改过），
     * 再调 [failed]。
     */
    private fun <T> changeLedger(workId: String, failure: String, block: () -> T, failed: () -> Unit = {}, then: (T) -> Unit = {}) {
        scope.launch {
            try {
                val (result, list) = withContext(disk) { block() to store.ledger(workId) }
                _ledgers.update { it + (workId to list) }
                then(result)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("$failure：${e.message ?: "写入出错"}")
                runCatching { withContext(disk) { store.ledger(workId) } }.getOrNull()?.let { list -> _ledgers.update { it + (workId to list) } }
                failed()
            }
        }
    }

    /**
     * 手动改账本（加、改、删一条）；[then] 拿到实际新加了几条（重复的不加）。改、删带着改之前的样子（[LedgerOp.Update.expected]）时，
     * 那一条已经被改过就不写，提示刷新后再改，调 [failed]。
     */
    fun editLedger(workId: String, ops: List<LedgerOp>, label: String, failed: () -> Unit = {}, then: (Int) -> Unit = {}) =
        changeLedger(workId, "保存失败", { store.applyLedger(workId, ops, label) }, failed, then)

    /** 设定包的察觉表、伏笔表里有、账本里还没有的条目（导入前给作者勾选）。 */
    suspend fun ledgerImportPreview(workId: String): List<LedgerEntry> = withContext(disk) { store.ledgerImportPreview(workId) }

    fun importLedger(workId: String, entries: List<LedgerEntry>, then: (Int) -> Unit) =
        changeLedger(workId, "导入失败", { store.importLedger(workId, entries) }, then = then)

    /** 把账本导出成设定包里的一份资料；设定包也跟着刷新。 */
    fun exportLedger(workId: String, then: (PackDoc) -> Unit) {
        var docs: List<PackDoc> = emptyList()
        changeLedger(workId, "导出失败", {
            store.exportLedgerToPack(workId).also { docs = store.pack(workId) }
        }) { doc ->
            _packs.update { it + (workId to docs) }
            then(doc)
        }
    }

    suspend fun ledgerVersions(workId: String): List<LedgerVersion> = withContext(disk) { store.ledgerVersions(workId) }

    suspend fun ledgerVersion(workId: String, at: Long): List<LedgerEntry>? = withContext(disk) { store.ledgerVersion(workId, at) }

    /** 换回某个历史版本（现在的样子也存进历史）。 */
    fun restoreLedger(workId: String, at: Long, then: () -> Unit) =
        changeLedger(workId, "换回失败", { check(store.restoreLedger(workId, at)) { "那个版本读不出来了" } }) { then() }

    /** 账本页“看到第几章”能选的章：按目录顺序，带按设定算的章号（见 [chapterNo]）和第几卷。 */
    suspend fun ledgerChapters(workId: String): List<LedgerChapter> = withContext(disk) {
        val work = store.get(workId) ?: return@withContext emptyList()
        work.chapters.mapNotNull { c -> store.chapterNo(work, c.id)?.let { LedgerChapter(c.id, c.title, it, work.volumeNumber(c.id)) } }
    }

    // ---------- 本章资料、伏笔、审稿跳转 ----------

    /** 写这一章时带给 AI 的资料（[text] 为空时用存盘的正文）。 */
    suspend fun brief(workId: String, chapterId: String, text: String? = null): ChapterBrief? = withContext(disk) { store.brief(workId, chapterId, text) }

    /** 存盘的正文（排在还没写完的保存后面读）。 */
    suspend fun savedText(workId: String, chapterId: String): String = withContext(disk) { store.text(workId, chapterId) }

    /** 有正文、还没整理进设定包（或整理以后正文改过）的章的 id。[marks] 是界面上看到的 AI 设置里记的（可能还没落盘）。 */
    suspend fun unsynced(workId: String, marks: Map<String, SyncMark>): Set<String> = withContext(disk) { store.unsynced(workId, marks).map { it.id }.toSet() }

    /** 从审稿页点了一处问题：回到编辑器，选中原文里的这一句；带了 [Jump.instruction] 时接着按它让 AI 改。编辑器用掉后清空。 */
    val jump = MutableStateFlow<Jump?>(null)

    /** 从审稿页的规则关点“在问题面板里看”：回到编辑器，打开问题面板的“规则”（值是哪一章）。编辑器用掉后清空。 */
    val showProblems = MutableStateFlow<String?>(null)

    /** 伏笔表里的伏笔（[Foreshadow.doc] 是文档 id），以及写到了第几章（有字的章里最大的章号）。 */
    suspend fun foreshadows(workId: String): Pair<List<Foreshadow>, Int> = withContext(disk) {
        val docs = store.pack(workId).filter { it.kind == PackKind.FORESHADOW }.map { it.id to store.packText(workId, it.id) }
        val work = store.get(workId)
        val latest = work?.chapters?.filter { it.words > 0 }?.mapNotNull { store.chapterNo(work, it.id) }?.maxOrNull() ?: 0
        ChapterBriefs.foreshadows(docs) to latest
    }

    /** 把一条伏笔标为已回收：改伏笔表那一行（原来的文字先存一版）。 */
    fun markForeshadow(workId: String, f: Foreshadow, then: () -> Unit = {}) = changePack(workId, "保存失败", {
        val old = store.packText(workId, f.doc)
        val new = ChapterBriefs.markDone(old, f, null)
        if (new != old) {
            store.snapshot(workId, store.docKey(f.doc), old)
            store.savePackText(workId, f.doc, new)
        }
    }, then)

    /**
     * AI 写的草稿放进正文：[replace] 为真时替换整章，否则接在后面。原来的正文先存一个历史版本；
     * AI 写的字不算码字数。
     */
    fun applyDraft(workId: String, chapterId: String, draft: String, replace: Boolean, then: () -> Unit = {}) =
        change("放进正文失败", {
            val old = store.text(workId, chapterId)
            if (old.isNotBlank()) store.snapshot(workId, chapterId, old)
            val text = if (replace || old.isBlank()) draft.trim() else old.trimEnd() + "\n" + draft.trim()
            store.saveText(workId, chapterId, text, count = false).also {
                // 记下放进正文的 AI 原稿，收尾时和定稿比对学作者的改法；替换整章时以前记的作废。记不上不影响正文。
                runCatching { store.recordAiText(workId, chapterId, draft, replace = replace || old.isBlank()) }
            }
        }) { then() }

    // ---------- 检查规则 ----------

    /** 设定包里各份“检查规则”文档的规则，合在一起。 */
    suspend fun rules(workId: String): RuleSet = withContext(disk) { readRules(workId) }

    private fun readRules(workId: String): RuleSet =
        CheckRules.parseDocs(store.pack(workId).filter { it.kind == PackKind.RULES }.map { d -> d.title to store.packText(workId, d.id) })

    /** 按规则检查一章（存盘的正文）。没有规则时返回 null。 */
    suspend fun checkChapter(workId: String, chapterId: String): RuleReport? {
        val (rules, text) = withContext(disk) { readRules(workId) to store.text(workId, chapterId) }
        if (rules.isEmpty) return null
        return withContext(Dispatchers.Default) { CheckRules.check(text, rules) }
    }

    /** 按规则检查全书（存盘的正文），按目录顺序。正文在写盘队列里读，检查放到后台算，不耽误保存。 */
    suspend fun checkAll(workId: String): List<Pair<WorkChapter, RuleReport>> {
        val (rules, texts) = withContext(disk) {
            val work = store.get(workId) ?: return@withContext RuleSet() to emptyList()
            readRules(workId) to work.chapters.map { it to store.text(workId, it.id) }
        }
        if (rules.isEmpty) return emptyList()
        return withContext(Dispatchers.Default) { texts.map { (c, t) -> c to CheckRules.check(t, rules) } }
    }

    /** 存规则（AI 整理、作者看过的）：写进第一份“检查规则”文档，没有就新建一份；原来的文字先存一版。 */
    fun saveRules(workId: String, text: String, then: (PackDoc) -> Unit = {}) {
        var saved: PackDoc? = null
        changePack(workId, "保存规则失败", {
            val doc = store.pack(workId).firstOrNull { it.kind == PackKind.RULES }
            saved = if (doc == null) {
                store.addPackDoc(workId, PackKind.RULES, PackKind.RULES.label, text)
            } else {
                val old = store.packText(workId, doc.id)
                if (old.isNotBlank()) store.snapshot(workId, store.docKey(doc.id), old)
                store.savePackText(workId, doc.id, text)
            }
        }) { saved?.let(then) }
    }

    // ---------- 写作范本 ----------

    /** 范本存放在作品自己的独立目录，不作为本作的设定或正文。 */
    suspend fun references(workId: String): List<WritingReference> = withContext(disk) { store.references(workId) }

    /** [file] 是选文件时复制出的临时副本：TXT 按行流式解码，EPUB 只解压正文用到的文本条目。 */
    suspend fun importReference(workId: String, fileName: String, file: java.io.File): WritingReference =
        withContext(disk) { store.importReference(workId, fileName, file) }

    suspend fun importBookReference(workId: String, bookId: String, content: BookContent, sourceName: String = "书架"): WritingReference =
        withContext(disk) { store.importBookReference(workId, bookId, content, sourceName) }

    suspend fun referenceText(workId: String, referenceId: String, chapterId: String): String? =
        withContext(disk) { store.referenceText(workId, referenceId, chapterId) }

    suspend fun selectedChapterExcerpt(
        workId: String, referenceId: String, chapterId: String,
        part: ReferencePart = ReferencePart.OPENING, maxChars: Int = 2400, start: Int = 0, end: Int = 0,
    ): ReferenceExcerpt? = withContext(disk) {
        store.selectedChapterExcerpt(workId, referenceId, chapterId, part, maxChars, start, end)
    }

    suspend fun deleteReference(workId: String, referenceId: String): Boolean =
        withContext(disk) { store.deleteReference(workId, referenceId) }

    suspend fun referenceAnalyses(workId: String, targetChapterId: String? = null): List<ReferenceAnalysis> =
        withContext(disk) { store.referenceAnalyses(workId, targetChapterId) }

    suspend fun referenceAnalysisCurrent(workId: String, analysis: ReferenceAnalysis): Boolean = withContext(disk) {
        val task = store.writingTask(workId, analysis.targetChapterId) ?: return@withContext false
        val target = WritingReferenceAi.targetFingerprint(task, store.text(workId, analysis.targetChapterId))
        store.referenceAnalysisCurrent(workId, analysis, target)
    }

    suspend fun setReferenceAnalysisApplied(workId: String, id: String, applied: Boolean): Boolean =
        withContext(disk) { store.setReferenceAnalysisApplied(workId, id, applied) }

    suspend fun deleteReferenceAnalysis(workId: String, id: String): Boolean =
        withContext(disk) { store.deleteReferenceAnalysis(workId, id) }

    // ---------- 导出、预览、备份 ----------

    suspend fun export(workId: String, format: ExportFormat, out: OutputStream) = withContext(disk) {
        val work = requireNotNull(store.get(workId)) { "作品不在了" }
        val text = { c: WorkChapter -> store.text(workId, c.id) }
        when (format) {
            ExportFormat.TXT -> out.write(WorkExport.txt(work, text).toByteArray())
            ExportFormat.MARKDOWN -> out.write(WorkExport.markdown(work, text).toByteArray())
            ExportFormat.EPUB -> WorkExport.epub(work, text, out)
        }
    }

    /** 生成预览用的 EPUB，返回作品和文件。 */
    internal suspend fun writePreview(workId: String): Pair<Work, java.io.File> = withContext(disk) {
        val work = requireNotNull(store.get(workId)) { "作品不在了" }
        val file = store.previewFile(workId)
        file.parentFile?.mkdirs()
        val tmp = java.io.File(file.parentFile, file.name + ".tmp")
        tmp.outputStream().use { WorkExport.epub(work, { c -> store.text(workId, c.id) }, it, placeholders = true) }
        check(tmp.renameTo(file)) { "无法写入预览文件" }
        work to file
    }

    internal fun backup(): ByteArray? = store.backup()

    /** 同 [backup]，另外报告读不出、没放进备份的文件（[WritingBackup.skipped]），好告诉作者。 */
    internal fun backupReport(): WritingBackup? = store.backupReport()

    internal fun validateBackup(json: String) = store.validateBackup(json)

    internal fun restoreBackup(json: String): Int = restoreBackupReport(json).restored

    /** 同 [restoreBackup]，另外报告整部没有恢复的作品（[WritingRestore.skipped]：本机的较新，或本机的文件读不出）。 */
    internal fun restoreBackupReport(json: String): WritingRestore = store.restoreBackupReport(json).also {
        _packs.value = emptyMap()
        reload()
    }

    companion object {
        const val SNAPSHOT_EVERY = 10 * 60_000L
        /** 每章记着最近几次排版的前后两版。 */
        const val KEEP_FORMAT_STEPS = 5
    }
}

/** 全书排版前的预览：要排的各章、定稿不排的章。 */
data class BookFormat(val chapters: List<ChapterFormat>, val locked: List<WorkChapter>)

/** 一章排出来的样子。 */
data class ChapterFormat(val chapter: WorkChapter, val result: FormatResult)

/**
 * 全书排版的进度：排到第 [done] 章（共 [total] 章），正在排 [current]；改了 [changed] 章、[edits] 处；
 * [skipped] 是定稿没排的章；[stopped] 为真表示中途停了。[current] 为空且没停时表示排完了。
 */
data class FormatRun(
    val workId: String,
    val done: Int = 0,
    val total: Int = 0,
    val current: String? = null,
    val changed: Int = 0,
    val edits: Int = 0,
    val skipped: List<String> = emptyList(),
    val stopped: Boolean = false,
) {
    val running: Boolean get() = current != null || (done < total && !stopped)
}

/** 回到编辑器要选中的一句：哪一章、原文、要不要按一条意见让 AI 改。 */
data class Jump(val chapterId: String, val quote: String, val instruction: String? = null, val reviewFix: ReviewFix? = null)

/** 账本页能翻到的一章：[no] 是按设定算的章号，[volume] 是第几卷。 */
data class LedgerChapter(val id: String, val title: String, val no: Int, val volume: Int)
