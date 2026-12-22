package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.SettingPart
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.LedgerOnDelete
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.WorkStore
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

// ---------- 写作模式 v2：开书向导（docs/writing-v2.md 第五节） ----------
//
// 一屏一步，每步都能跳过：1. 书名、类型、一句卖点；2. AI 起草设定的四节（总纲、主角、主要人物、世界），作者一节一节收、改、重写、不要；
// 3. AI 给第一卷章纲（每章一行要点），作者删、改、挪，点“建好”建出卷和章、要点存进各章的卡。
// 收下的一节马上存进设定包（中途不开了也留着）；“建好”之前不建章，建到一半出错就撤回已经建的，不留半截。
// 状态放在 ViewModel 里（转屏还在）；请求走 [WritingTaskRunner]，“AI 收到了什么”记进写作台的记录（[record]）。

/** 向导的三步。 */
enum class OpenBookStep(val title: String) { BRIEF("书名和卖点"), SETTING("设定"), VOLUME("第一卷章纲") }

/** 设定一节的样子：[WAITING] 还没起草，[WRITING] 在写，[READY] 写好了等作者定，[ACCEPTED] 收下了（存进了设定包），[DROPPED] 不要，[FAILED] 没写成。 */
enum class SlotState { WAITING, WRITING, READY, ACCEPTED, DROPPED, FAILED }

/** 设定的一节：[docId] 是收下后存成的那份设定包文档（再改再收就存回这一份）。[requestId] 认“AI 收到了什么”。 */
data class SettingSlot(
    val part: SettingPart,
    val text: String = "",
    val state: SlotState = SlotState.WAITING,
    val docId: String? = null,
    val requestId: String = "",
    val error: String? = null,
)

/** 第一卷章纲的一行（[id] 只给界面认行）。 */
data class PlanLine(val id: String, val text: String)

/**
 * 开书向导的状态：在第几步，第一步填的，设定四节，第一卷章纲。[workId] 在第一步过了以后才有（作品那时才建）。
 * [drafting]、[planning] 是在问 AI；[problems] 是读回答时丢了的；[requestId] 认这一步的“AI 收到了什么”。
 */
data class OpenBookState(
    val step: OpenBookStep = OpenBookStep.BRIEF,
    val workId: String? = null,
    val title: String = "",
    val author: String = "",
    val genre: String = "",
    val pitch: String = "",
    val slots: List<SettingSlot> = SettingPart.entries.map { SettingSlot(it) },
    val drafting: Boolean = false,
    val draftProblems: List<String> = emptyList(),
    val draftRequestId: String = "",
    val count: Int = WritingTask.DEFAULT_CHAPTERS,
    val lines: List<PlanLine> = emptyList(),
    val planning: Boolean = false,
    val planProblems: List<String> = emptyList(),
    val planError: String? = null,
    val planRequestId: String = "",
    val building: Boolean = false,
) {
    fun slot(part: SettingPart): SettingSlot = slots.first { it.part == part }
}

/** 开书、排章纲建章的读写（[WorkStore] 上的纯操作，测试直接调）。 */
object OpenBookStore {
    /**
     * 第一卷建好：第一卷（新作品只有一卷“正文”，改名“第一卷”）里开头空着的章（没正文、没存过要点）挨个用上，不够的在卷末新建；
     * 每章一条要点（[lines] 一行一章）。一步出错就撤回：新建的章删掉、用上的章要点改回去、卷名改回去。返回建好的作品和这几章。
     */
    fun firstVolume(store: WorkStore, workId: String, lines: List<String>): Pair<Work, List<WorkChapter>> {
        val texts = lines.map { it.trim() }.filter { it.isNotEmpty() }
        val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
        val volume = work.volumes.firstOrNull() ?: throw IllegalStateException("作品里没有卷")
        if (texts.isEmpty()) return work to emptyList()
        val reuse = volume.chapters.takeWhile { c -> c.words == 0 && store.card(workId, c.id).points.isNullOrEmpty() }.take(texts.size)
        val renamed = work.volumes.size == 1 && volume.title == WorkStore.DEFAULT_VOLUME
        val added = mutableListOf<WorkChapter>()
        try {
            if (renamed) store.renameVolume(workId, volume.id, FIRST_VOLUME)
            if (texts.size > reuse.size) added += store.addChapters(workId, volume.id, texts.size - reuse.size)?.second ?: throw IllegalStateException("卷不在了")
            val targets = reuse + added
            targets.zip(texts).forEach { (c, t) -> store.updateCard(workId, c.id) { it.copy(points = listOf(ChapterPoints.point(t))) } }
            return (store.get(workId) ?: throw IllegalStateException("作品不在了")) to targets
        } catch (e: Exception) {
            runCatching { reuse.forEach { c -> store.updateCard(workId, c.id) { it.copy(points = null) } } }
            added.forEach { c -> runCatching { store.deleteChapter(workId, c.id, LedgerOnDelete.RETRACT) } }
            if (renamed) runCatching { store.renameVolume(workId, volume.id, WorkStore.DEFAULT_VOLUME) }
            throw e
        }
    }

    /** 收下一节设定：存成设定包里的一份文档（[docId] 不为空是再收一次，存回那一份）。返回文档 id。 */
    fun accept(store: WorkStore, workId: String, part: SettingPart, text: String, docId: String?): String {
        val body = text.trim()
        val existing = docId?.let { id -> store.pack(workId).firstOrNull { it.id == id } }
        if (existing != null) {
            store.savePackText(workId, existing.id, body)
            return existing.id
        }
        return store.addPackDoc(workId, part.kind, part.title, body).id
    }

    const val FIRST_VOLUME = "第一卷"
}

/**
 * 开书向导。读写排进 [writing] 的写盘队列，请求走 [runner]。[record] 记“AI 收到了什么”（写作台的那一份记录）。
 * 界面在 ui/WritingOpenBookUi.kt；建好、不开了以后去哪儿由界面定（作品页）。
 */
class WritingOpenBook(
    private val writing: WritingModel,
    private val runner: WritingTaskRunner,
    private val ai: AiAssistant,
    scope: CoroutineScope,
    private val message: (String) -> Unit,
    private val record: (String, ContextRecord) -> Unit,
) {
    private val scope = CoroutineScope(scope.coroutineContext + CoroutineExceptionHandler { _, e ->
        CrashLog.caught(e)
        message("开书向导出错了：" + (e.message ?: e.javaClass.simpleName))
    })

    private val _state = MutableStateFlow<OpenBookState?>(null)

    /** 开着的向导；没开为空。 */
    val state: StateFlow<OpenBookState?> = _state.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()

    private var creating = false

    private val ready: Boolean get() = ai.currentConfig.ready

    private fun edit(transform: (OpenBookState) -> OpenBookState) = _state.update { it?.let(transform) }

    /** 打开向导（[title] 是新建对话框里填的书名，可空）。已经开着就接着开着的。 */
    fun start(title: String = "") {
        if (_state.value == null) _state.value = OpenBookState(title = title)
    }

    /** 第一步填的：书名、笔名、类型、卖点。 */
    fun brief(title: String = current().title, author: String = current().author, genre: String = current().genre, pitch: String = current().pitch) =
        edit { it.copy(title = title, author = author, genre = genre, pitch = pitch) }

    private fun current(): OpenBookState = _state.value ?: OpenBookState()

    /**
     * 第一步过了：建作品（书名空着叫“未命名作品”），类型记成作品的口味、卖点记成简介（[skip] 为真是跳过这一步：只建作品，
     * 填了的也不记）。到第二步，设置了 AI 服务就开始起草。
     */
    fun submitBrief(skip: Boolean = false) {
        val s = _state.value ?: return
        if (s.workId != null) {
            edit { it.copy(step = OpenBookStep.SETTING) }
            return
        }
        // 连点两下只建一部。
        if (creating) return
        creating = true
        scope.launch {
            val work = try {
                writing.onDisk {
                    val w = create(if (skip) "" else s.title, if (skip) "" else s.author)
                    if (!skip && s.pitch.isNotBlank()) update(w.id) { it.copy(synopsis = s.pitch.trim()) }
                    if (!skip && s.genre.isNotBlank()) updateAssist(w.id) { a -> if (a.flavor.isBlank()) a.copy(flavor = s.genre.trim()) else a }
                    w to get(w.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("新建失败：" + (e.message ?: "写入出错"))
                return@launch
            } finally {
                creating = false
            }
            edit { it.copy(workId = work.id, step = OpenBookStep.SETTING, genre = if (skip) "" else it.genre, pitch = if (skip) "" else it.pitch) }
            if (ready) draft()
        }
    }

    // ---------- 第二步：设定 ----------

    /** 起草还没定的几节（没起草的、没写成的）；[parts] 给了就只起草这几节（重写一节）。 */
    fun draft(parts: List<SettingPart>? = null, ask: String = "") {
        val s = _state.value ?: return
        val workId = s.workId ?: return
        if (!ready) {
            message(WritingDesk.NOT_READY)
            return
        }
        val todo = parts ?: s.slots.filter { it.state == SlotState.WAITING || it.state == SlotState.FAILED }.map { it.part }
        if (todo.isEmpty()) return
        val busy = s.slots.filter { it.part in todo && it.state == SlotState.WRITING }
        if (busy.isNotEmpty()) return
        val id = UUID.randomUUID().toString()
        val chapterId = firstChapter(workId) ?: return
        edit { st ->
            st.copy(
                drafting = parts == null || st.drafting, draftRequestId = if (parts == null) id else st.draftRequestId, draftProblems = if (parts == null) emptyList() else st.draftProblems,
                slots = st.slots.map { if (it.part in todo) it.copy(state = SlotState.WRITING, text = "", requestId = id, error = null) else it },
            )
        }
        val key = todo.joinToString { it.name }
        jobs.remove(key)?.cancel()
        jobs[key] = scope.launch {
            val raw = StringBuilder()
            try {
                val task = WritingTask.DraftSetting(todo, s.pitch, ask)
                val out = runner.run(task, workId, chapterId, onRecord = { r -> record(id, r) }) { piece ->
                    raw.append(piece)
                    val parts0 = WritingTask.DraftSetting.split(raw.toString())
                    val bodies = if (todo.size == 1 && parts0.second.isEmpty()) mapOf(todo[0] to parts0.first)
                    else parts0.second.mapNotNull { (n, b) -> SettingPart.of(n)?.let { it to b } }.toMap()
                    edit { st -> st.copy(slots = st.slots.map { sl -> bodies[sl.part]?.takeIf { sl.requestId == id && sl.state == SlotState.WRITING }?.let { sl.copy(text = WritingTask.DraftSetting.clean(it)) } ?: sl }) }
                }
                val got = out.result.value.orEmpty().associateBy { it.part }
                edit { st ->
                    st.copy(
                        drafting = if (parts == null) false else st.drafting,
                        draftProblems = if (parts == null) out.result.problems else st.draftProblems,
                        slots = st.slots.map { sl ->
                            if (sl.requestId != id || sl.part !in todo || sl.state != SlotState.WRITING) sl
                            else got[sl.part]?.let { sl.copy(text = it.text, state = SlotState.READY) }
                                ?: sl.copy(state = SlotState.FAILED, error = out.result.error ?: "这一节没写出来")
                        },
                    )
                }
                if (parts != null) (out.result.problems.firstOrNull() ?: out.result.error)?.let(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { st ->
                    st.copy(drafting = if (parts == null) false else st.drafting, slots = st.slots.map { sl ->
                        if (sl.requestId == id && sl.state == SlotState.WRITING) sl.copy(state = SlotState.FAILED, error = e.message ?: "请求失败") else sl
                    })
                }
                message("没起草成：" + (e.message ?: "请求失败"))
            } finally {
                jobs.remove(key)
            }
        }
    }

    /** 作者改一节的字（改了就等作者收；收下过的再改，要再收一次才存）。 */
    fun editSlot(part: SettingPart, text: String) = edit { st ->
        st.copy(slots = st.slots.map { if (it.part == part) it.copy(text = text, state = if (it.state == SlotState.WRITING) it.state else SlotState.READY) else it })
    }

    /** 收下一节：马上存进设定包（中途不开了也留着）。空的收不下。 */
    fun accept(part: SettingPart) {
        val s = _state.value ?: return
        val workId = s.workId ?: return
        val slot = s.slot(part)
        if (slot.text.isBlank()) {
            message("这一节是空的，写几句再收")
            return
        }
        if (slot.state == SlotState.WRITING) return
        scope.launch {
            val docId = try {
                writing.onDisk { OpenBookStore.accept(this, workId, part, slot.text, slot.docId) to get(workId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没收下：" + (e.message ?: "写入出错"))
                return@launch
            }
            edit { st -> st.copy(slots = st.slots.map { if (it.part == part) it.copy(state = SlotState.ACCEPTED, docId = docId) else it }) }
            writing.loadPack(workId)
        }
    }

    /** 不要这一节（收下过的从设定包里删掉）。 */
    fun drop(part: SettingPart) {
        val s = _state.value ?: return
        val workId = s.workId ?: return
        val slot = s.slot(part)
        // 只重写这一节的请求停下；四节一起写的那一次接着写别的几节，这一节写出来的不再要。
        jobs.remove(part.name)?.cancel()
        edit { st -> st.copy(slots = st.slots.map { if (it.part == part) it.copy(state = SlotState.DROPPED, docId = null, requestId = "") else it }) }
        val doc = slot.docId ?: return
        scope.launch {
            try {
                writing.onDisk { deletePackDoc(workId, doc) to get(workId) }
                writing.loadPack(workId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没删掉：" + (e.message ?: "写入出错"))
            }
        }
    }

    /** 不要了的那一节再拿回来（空着等起草或自己写）。 */
    fun restore(part: SettingPart) = edit { st -> st.copy(slots = st.slots.map { if (it.part == part) it.copy(state = if (it.text.isBlank()) SlotState.WAITING else SlotState.READY) else it }) }

    /** 到第三步（没收下的几节不存）；设置了 AI 服务、还没有章纲就开始排。 */
    fun toVolume() {
        edit { it.copy(step = OpenBookStep.VOLUME) }
        val s = _state.value ?: return
        if (ready && s.lines.isEmpty() && !s.planning) plan()
    }

    /** 回上一步看看（已经建的作品、收下的设定都留着）。 */
    fun backStep() = edit { st ->
        when (st.step) {
            OpenBookStep.BRIEF -> st
            OpenBookStep.SETTING -> st.copy(step = OpenBookStep.BRIEF)
            OpenBookStep.VOLUME -> st.copy(step = OpenBookStep.SETTING)
        }
    }

    // ---------- 第三步：第一卷章纲 ----------

    fun setCount(n: Int) = edit { it.copy(count = n.coerceIn(1, WritingTask.MAX_CHAPTERS)) }

    /** AI 排第一卷章纲（[count] 章）；排好的换掉现在的几行。 */
    fun plan(ask: String = "") {
        val s = _state.value ?: return
        val workId = s.workId ?: return
        if (!ready) {
            message(WritingDesk.NOT_READY)
            return
        }
        if (s.planning) return
        val chapterId = firstChapter(workId) ?: return
        val id = UUID.randomUUID().toString()
        val count = s.count
        edit { it.copy(planning = true, planError = null, planProblems = emptyList(), planRequestId = id) }
        jobs.remove(PLAN)?.cancel()
        jobs[PLAN] = scope.launch {
            val raw = StringBuilder()
            try {
                val out = runner.run(WritingTask.FirstVolume(count, s.pitch, ask), workId, chapterId, onRecord = { r -> record(id, r) }) { piece ->
                    raw.append(piece)
                    // 写着就一行一行显示（最后一行可能还没写完）。
                    val partial = WritingTask.lines(raw.toString(), 1, count).value.orEmpty()
                    edit { st -> if (st.planRequestId == id) st.copy(lines = partial.map { PlanLine(UUID.randomUUID().toString(), it.text) }) else st }
                }
                val got = out.result.value.orEmpty()
                edit { st ->
                    if (st.planRequestId != id) st
                    else st.copy(planning = false, planProblems = out.result.problems, planError = out.result.error,
                        lines = if (got.isEmpty()) st.lines else got.map { PlanLine(UUID.randomUUID().toString(), it.text) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { st -> if (st.planRequestId == id) st.copy(planning = false, planError = e.message ?: "请求失败") else st }
            } finally {
                jobs.remove(PLAN)
            }
        }
    }

    fun editLine(id: String, text: String) = edit { st -> st.copy(lines = st.lines.map { if (it.id == id) it.copy(text = text.replace("\n", "")) else it }) }

    fun deleteLine(id: String) = edit { st -> st.copy(lines = st.lines.filterNot { it.id == id }) }

    fun addLine() = edit { st -> if (st.lines.size >= WritingTask.MAX_CHAPTERS) st else st.copy(lines = st.lines + PlanLine(UUID.randomUUID().toString(), "")) }

    /** 一行往上（[delta] = −1）、往下挪。 */
    fun moveLine(id: String, delta: Int) = edit { st ->
        val i = st.lines.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in st.lines.indices) st
        else st.copy(lines = st.lines.toMutableList().also { l -> val x = l[i]; l[i] = l[j]; l[j] = x })
    }

    /**
     * 建好：按章纲建第一卷的章、要点存进各章的卡（空的行不算），关掉向导，[then] 拿到作品 id。
     * 一行都没有就只关掉向导（作品已经建了）。
     */
    fun build(then: (String) -> Unit) {
        val s = _state.value ?: return
        val workId = s.workId ?: return
        if (s.building || s.planning) return
        val texts = s.lines.map { it.text.trim() }.filter { it.isNotEmpty() }
        edit { it.copy(building = true) }
        scope.launch {
            val made = try {
                writing.onDisk { OpenBookStore.firstVolume(this, workId, texts).let { (w, list) -> list.size to w } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit { it.copy(building = false) }
                message("没建好：" + (e.message ?: "写入出错") + "，什么都没建")
                return@launch
            }
            // 建的工夫作者可能离开、又开了一本新的：只关自己这一个。
            if (_state.value?.workId == workId) finish()
            if (made > 0) message("第一卷建好了：$made 章，要点存进了各章")
            then(workId)
        }
    }

    /** 关掉向导（不开了、跳过最后一步）：在问的停下；收下的设定、建了的作品都留着。返回作品 id（还没建为空）。 */
    fun finish(): String? {
        jobs.values.toList().forEach { it.cancel() }
        jobs.clear()
        val id = _state.value?.workId
        _state.value = null
        return id
    }

    /** 向导的请求挂在新作品的第一章上（拿它取设定、口味；那一章还没字）。 */
    private fun firstChapter(workId: String): String? = writing.works.value.firstOrNull { it.id == workId }?.chapters?.firstOrNull()?.id
        ?: null.also { message("作品里没有章") }

    private companion object {
        const val PLAN = "plan"
    }
}
