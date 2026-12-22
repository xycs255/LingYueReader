package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.TextDiff
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterMarks
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.ForeshadowMoves
import com.xycs.lingyuereader.data.PendingBlock
import com.xycs.lingyuereader.data.PendingBlocks
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.plannedCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

// ---------- 写作模式 v2：写作台（docs/writing-v2.md 第四节 1–3 和计数） ----------
//
// 编辑器就是写作台：正文上方一张“本章要点”卡，底栏一个主按钮“写”，AI 写的每一段先进一个“待收块”（挂在正文的锚点上，
// 不在正文里），作者收下才进正文；选中一段让 AI 改，结果是原地差异，逐处收。所有请求都走 [WritingTaskRunner]。
// 这里管状态和读写（排进 [WritingModel] 的写盘队列），界面在 ui/WritingDeskUi.kt。状态放在 ViewModel 里：转屏、离开页面都还在；
// 待收块随时写盘（写的途中隔一会儿存一次），进程死了回来也在。

/** 写作台上的本章要点：[saved] 为假是按旧细纲推导出来、还没存进卡的（作者一改才存）。 */
data class DeskPoints(val points: List<ChapterPoint>, val saved: Boolean)

/**
 * 要点卡下面“视角与伏笔”的三项：视角人物、伏笔动作（一行一条，“埋：……”“推进：……”）、事实边界（后文不能和哪些点冲突）。
 * 都是细纲卡上原有的字段，v2 上下文组装照读；细纲卡页删了以后在这里看、改。[moves] 是编辑框里的原文，存的时候才读成一条条。
 */
data class DeskFrame(val pov: String = "", val moves: String = "", val boundary: String = "") {
    companion object {
        /** 按 [card]（实际用的那张，含从细纲提取的几项）显示。 */
        fun of(card: ChapterCard) = DeskFrame(card.pov, ForeshadowMoves.format(card.moves), card.boundary)

        /**
         * 把写作台上改的三项写回细纲卡。[latest] 是盘上的卡，[planned] 是实际用的那张（跟着细纲走时多了从细纲提取的几项，否则就是 [latest]）。
         * 只写和实际用的不一样的项，别的字段（要点、摘要、节拍……）都用盘上的；一项都没变就原样返回。
         * 改了视角或事实边界、卡又还跟着细纲走时，从细纲提取的几项一起存下（和原来的细纲卡页一样：作者改过一项，这张卡就不再跟着细纲变），
         * 不然只存一项，别的提取项就没了。改过的卡算作者认过，不再标“AI 拟的”。
         */
        fun apply(latest: ChapterCard, planned: ChapterCard, frame: DeskFrame): ChapterCard {
            val outline = frame.pov != planned.pov || frame.boundary != planned.boundary
            val moves = ForeshadowMoves.parse(frame.moves, latest.moves)
            if (!outline && moves == latest.moves) return latest
            val base = if (!outline) latest else latest.copy(
                facts = planned.facts, countdown = planned.countdown, hook = planned.hook, threads = planned.threads, auto = planned.auto,
                pov = frame.pov, boundary = frame.boundary,
            )
            return base.copy(moves = moves, aiOutline = false)
        }
    }
}

/** 给我 3 个走向：[loading] 在问；[result] 问到的（读出了一部分时 [problems] 里说）；[error] 没问成。[requestId] 认“AI 收到了什么”。 */
data class DeskDirections(
    val loading: Boolean = true,
    val result: WritingTask.Directions? = null,
    val problems: List<String> = emptyList(),
    val error: String? = null,
    val requestId: String = "",
)

/** 选中改的一处改动：这一段现在的字里 [start] 到 [end]（不含）换成 [added]。 */
data class DeskHunk(val start: Int, val end: Int, val added: String)

/**
 * 选中改：按 [mode]（作者的一句要求 [ask]）改正文里的一段。[region] 是这一段现在的样子（收下几处以后跟着变），
 * 大约在正文的 [start]；[hunks] 是还没定的几处改动（位置相对 [region]）。[loading] 在等 AI，[error] 没改成。
 */
data class DeskRevision(
    val workId: String,
    val chapterId: String,
    val mode: WritingTask.EditMode,
    val ask: String,
    val start: Int,
    val region: String,
    val requestId: String,
    val loading: Boolean = true,
    val hunks: List<DeskHunk> = emptyList(),
    val error: String? = null,
    val problems: List<String> = emptyList(),
) {
    /** 这一段在正文 [text] 里的起点：原样找，几处都有挑离 [start] 最近的；找不到（作者改了这一段）为空。 */
    fun locate(text: String): Int? {
        if (region.isEmpty()) return start.takeIf { it in 0..text.length }
        if (start in 0..text.length && text.startsWith(region, start)) return start
        return generateSequence(text.indexOf(region).takeIf { it >= 0 }) { i -> text.indexOf(region, i + 1).takeIf { it >= 0 } }
            .minByOrNull { kotlin.math.abs(it - start) }
    }
}

/** 待收块、选中改的纯计算（界面、测试共用）。 */
object DeskBlocks {
    /** 光标在一段中间时，挪到这一段末尾再写（不把 AI 写的字插进半句话里）。 */
    fun snap(text: String, cursor: Int): Int {
        val at = cursor.coerceIn(0, text.length)
        if (at == 0 || at == text.length || text[at - 1] == '\n' || text[at] == '\n') return at
        return text.indexOf('\n', at).let { if (it < 0) text.length else it }
    }

    /** 新的待收块：挂在 [text] 的 [cursor]（按 [snap] 挪过）上；前后不是段落边界时块的字前后各带一个换行，收下以后自成一段。 */
    fun create(text: String, cursor: Int, pointId: String?, ask: String?, at: Long): PendingBlock {
        val p = snap(text, cursor)
        return PendingBlock(
            id = UUID.randomUUID().toString(), pointId = pointId, ask = ask?.takeIf { it.isNotBlank() },
            anchor = PendingBlocks.anchor(text, p), text = lead(text, p) + trail(text, p), state = BlockState.WRITING, at = at,
        )
    }

    private fun lead(text: String, at: Int) = if (at > 0 && text[at - 1] != '\n') "\n" else ""
    private fun trail(text: String, at: Int) = if (at < text.length && text[at] != '\n') "\n" else ""

    /** 块的字由三截组成：前面的换行、AI 写的、后面的换行。 */
    data class Shape(val lead: String, val trail: String)

    /**
     * 挂在 [text] 的 [at] 处的块该带哪几个换行（前后不是段落边界的那一头带一个）。还没写出字的块只有换行，
     * 从字上分不出是前面的还是后面的：写的时候按挂的地方算。
     */
    fun shapeAt(text: String, at: Int): Shape = Shape(lead(text, at), trail(text, at))

    fun shape(block: PendingBlock): Shape {
        val t = block.text
        val lead = if (t.startsWith("\n")) "\n" else ""
        val trail = if (t.length > lead.length && t.endsWith("\n")) "\n" else ""
        return Shape(lead, trail)
    }

    /** AI 写的那一截（去掉前后的换行）。 */
    fun body(block: PendingBlock): String {
        val s = shape(block)
        return block.text.substring(s.lead.length, block.text.length - s.trail.length)
    }

    fun withBody(block: PendingBlock, body: String, shape: Shape = shape(block)): PendingBlock =
        block.copy(text = shape.lead + body.trim('\n') + shape.trail)

    /**
     * 选中改的原地差异：原文 [original] 和改后 [replacement] 逐字比，分成几处改动；两处之间隔着不到两个相同的字就并成一处
     * （不把一个字一个字地拆开）。比不出来（改动太多）就整段一处。
     */
    fun hunks(original: String, replacement: String): List<DeskHunk> {
        if (original == replacement) return emptyList()
        val pieces = TextDiff.diff(original, replacement) ?: return listOf(DeskHunk(0, original.length, replacement))
        val out = mutableListOf<DeskHunk>()
        var o = 0
        var start = -1
        val added = StringBuilder()
        fun close() {
            if (start >= 0) out += DeskHunk(start, o, added.toString())
            start = -1
            added.setLength(0)
        }
        pieces.forEachIndexed { i, p ->
            when (p.kind) {
                TextDiff.Kind.SAME -> {
                    if (start >= 0 && p.text.length < 2 && i < pieces.lastIndex) added.append(p.text) else close()
                    o += p.text.length
                }
                TextDiff.Kind.DELETED -> { if (start < 0) start = o; o += p.text.length }
                TextDiff.Kind.INSERTED -> { if (start < 0) start = o; added.append(p.text) }
            }
        }
        close()
        return out
    }

    /** 选中改的结果对齐原文的头尾：原文前后的空白、换行照留（AI 回答会去掉），免得收下以后两段粘在一起。 */
    fun keepEdges(original: String, replacement: String): String {
        val head = original.takeWhile { it.isWhitespace() }
        val tail = original.takeLastWhile { it.isWhitespace() }.takeIf { head.length < original.length }.orEmpty()
        return head + replacement.trim() + tail
    }

    /** 一个走向变成几条要点：发生什么按句拆开，停在哪儿单独一条。 */
    fun directionPoints(d: WritingTask.Direction): List<String> {
        val sentences = Regex("[^。！？!?；;]+[。！？!?；;]*").findAll(d.what).map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val end = d.end.trim().takeIf { it.isNotEmpty() }?.let { if (it.startsWith("停")) it else "停在：$it" }
        return sentences + listOfNotNull(end)
    }
}

/**
 * 写作台：要点、待收块、选中改、给我 3 个走向，和每次请求的“AI 收到了什么”。
 * 读写都排进 [writing] 的写盘队列（和编辑器的自动保存按先后来）；请求走 [runner]。
 */
class WritingDesk(
    private val writing: WritingModel,
    private val runner: WritingTaskRunner,
    private val ai: AiAssistant,
    scope: CoroutineScope,
    private val clock: () -> Long,
    /** 停一下再存的那一停（[AppContainer.pause]）。 */
    private val pause: suspend (millis: Long) -> Unit = { delay(it) },
    private val message: (String) -> Unit,
) {
    /** 漏出来的异常记进闪退记录、告诉作者一声，不让 app 闪退。 */
    private val scope = CoroutineScope(scope.coroutineContext + CoroutineExceptionHandler { _, e ->
        CrashLog.caught(e)
        message("写作台出错了：" + (e.message ?: e.javaClass.simpleName))
    })

    private val _blocks = MutableStateFlow<Map<String, List<PendingBlock>>>(emptyMap())

    /** 各章的待收块（键是 [key]），按挂上去的先后。 */
    val blocks: StateFlow<Map<String, List<PendingBlock>>> = _blocks.asStateFlow()

    private val _points = MutableStateFlow<Map<String, DeskPoints>>(emptyMap())
    val points: StateFlow<Map<String, DeskPoints>> = _points.asStateFlow()

    private val _frames = MutableStateFlow<Map<String, DeskFrame>>(emptyMap())

    /** 各章要点卡下面的视角、伏笔动作、事实边界（见 [DeskFrame]）。 */
    val frames: StateFlow<Map<String, DeskFrame>> = _frames.asStateFlow()

    private val _directions = MutableStateFlow<Map<String, DeskDirections>>(emptyMap())
    val directions: StateFlow<Map<String, DeskDirections>> = _directions.asStateFlow()

    private val _revision = MutableStateFlow<DeskRevision?>(null)
    val revision: StateFlow<DeskRevision?> = _revision.asStateFlow()

    private val _marks = MutableStateFlow<Map<String, ChapterMarks?>>(emptyMap())

    /** 各章的来源标记（“你改过 x%”）。 */
    val marks: StateFlow<Map<String, ChapterMarks?>> = _marks.asStateFlow()

    /**
     * 来源标记每次从盘上读都在写盘队列里领一个号（队列一次只做一件事，号的先后就是读盘的先后），
     * 显示时只认比已显示的新的：收下待收块读完标记还要再排一次队算统计，排在它后面的自动保存先读到新标记、先显示，
     * 旧的那份后到也不会把“你改过 x%”盖回去。
     */
    private val marksRead = java.util.concurrent.atomic.AtomicLong()
    private val marksShown = HashMap<String, Long>()

    /** 在写盘队列里读来源标记，带上读的先后。 */
    private fun WorkStore.readMarks(workId: String, chapterId: String): Pair<Long, ChapterMarks?> =
        marksRead.incrementAndGet() to marks(workId, chapterId)

    private fun showMarks(k: String, read: Pair<Long, ChapterMarks?>) {
        synchronized(marksShown) {
            if ((marksShown[k] ?: 0L) > read.first) return
            marksShown[k] = read.first
            _marks.update { it + (k to read.second) }
        }
    }

    private val _records = MutableStateFlow<Map<String, ContextRecord>>(emptyMap())

    /** 每次请求“AI 收到了什么”：键是待收块 id、走向和选中改的 requestId。组装好就有，写着的时候也能看。 */
    val records: StateFlow<Map<String, ContextRecord>> = _records.asStateFlow()

    /** 正在写的待收块 id 和它的协程。 */
    private val jobs = ConcurrentHashMap<String, Job>()
    private val _writing = MutableStateFlow<Set<String>>(emptySet())
    val writingIds: StateFlow<Set<String>> = _writing.asStateFlow()

    /** 改了还没写盘的要点（停一下再存）。 */
    private val pendingPoints = ConcurrentHashMap<String, List<ChapterPoint>>()
    private val pointSaves = ConcurrentHashMap<String, Job>()

    /** 改了还没写盘的视角、伏笔动作、事实边界（停一下再存，和要点一样）。 */
    private val pendingFrames = ConcurrentHashMap<String, DeskFrame>()
    private val frameSaves = ConcurrentHashMap<String, Job>()

    private var revisionJob: Job? = null

    private val ready: Boolean
        get() = ai.currentConfig.ready.also { if (!it) message(NOT_READY) }

    /** 打开一章：从盘上读待收块（正在写的以内存里的为准）、要点、来源标记。 */
    fun open(workId: String, chapterId: String) {
        val k = key(workId, chapterId)
        scope.launch {
            val (disk, points, marks) = writing.onDisk { Triple(blocks(workId, chapterId), deskPoints(workId, chapterId), readMarks(workId, chapterId)) to null }
            val frame = writing.onDisk { deskFrame(workId, chapterId) to null }
            _blocks.update { all ->
                val memory = all[k].orEmpty().associateBy { it.id }
                val running = memory.filterKeys { jobs.containsKey(it) }
                // 盘上记着“在写”、这里却没有在写的（上次写到一半 app 被关、页面所在的进程没了）：写出来的字能收下，一个字没有算没写成。
                val merged = disk.map { b ->
                    running[b.id] ?: if (b.state != BlockState.WRITING) b
                    else b.copy(state = if (DeskBlocks.body(b).isBlank()) BlockState.FAILED else BlockState.READY)
                } + running.values.filter { r -> disk.none { it.id == r.id } }
                all + (k to merged)
            }
            if (pendingPoints[k] == null) _points.update { it + (k to points) }
            if (pendingFrames[k] == null) _frames.update { it + (k to frame) }
            showMarks(k, marks)
        }
    }

    /** 重读来源标记（正文存过以后）。 */
    fun refreshMarks(workId: String, chapterId: String) {
        scope.launch {
            val m = writing.onDisk { readMarks(workId, chapterId) to null }
            showMarks(key(workId, chapterId), m)
        }
    }

    // ---------- 要点 ----------

    /** 改要点（作者在要点卡上改、删、加，挑了一个走向）：马上显示，停一下再存进细纲卡。 */
    fun setPoints(workId: String, chapterId: String, list: List<ChapterPoint>) {
        val k = key(workId, chapterId)
        val clean = list.take(ChapterPoints.MAX)
        if (list.size > ChapterPoints.MAX) message("本章要点最多 ${ChapterPoints.MAX} 条")
        _points.update { it + (k to DeskPoints(clean, saved = true)) }
        pendingPoints[k] = clean
        pointSaves.remove(k)?.cancel()
        // 停一下在后台等（不占主线程的消息队列）。
        pointSaves[k] = scope.launch(Dispatchers.Default) {
            pause(POINTS_SAVE_DELAY)
            flushPoints(workId, chapterId)
        }
    }

    /** 改了、还没存上的要点（停一下才存；章纲页读盘时以它为准）；没有为空。 */
    fun unsavedPoints(workId: String, chapterId: String): List<ChapterPoint>? = pendingPoints[key(workId, chapterId)]

    /** 没存的要点马上存（写之前：请求按存盘的要点组装）。 */
    suspend fun flushPoints(workId: String, chapterId: String) {
        val k = key(workId, chapterId)
        val list = pendingPoints.remove(k) ?: return
        try {
            writing.onDisk { updateCard(workId, chapterId) { it.copy(points = list) } to null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message("要点没存上：" + (e.message ?: "写入出错"))
        }
    }

    private fun currentPoints(k: String): List<ChapterPoint> = _points.value[k]?.points.orEmpty()

    // ---------- 视角、伏笔动作、事实边界 ----------

    /** 改视角、伏笔动作、事实边界：马上显示，停一下再存进细纲卡（只存改了的那几项，见 [DeskFrame.apply]）。 */
    fun setFrame(workId: String, chapterId: String, frame: DeskFrame) {
        val k = key(workId, chapterId)
        _frames.update { it + (k to frame) }
        pendingFrames[k] = frame
        frameSaves.remove(k)?.cancel()
        frameSaves[k] = scope.launch(Dispatchers.Default) {
            pause(POINTS_SAVE_DELAY)
            flushFrame(workId, chapterId)
        }
    }

    /** 没存的视角、伏笔动作、事实边界马上存。 */
    suspend fun flushFrame(workId: String, chapterId: String) {
        val frame = pendingFrames.remove(key(workId, chapterId)) ?: return
        try {
            writing.onDisk { updateCard(workId, chapterId) { latest -> DeskFrame.apply(latest, plannedCard(workId, chapterId).card, frame) } to null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message("视角、伏笔没存上：" + (e.message ?: "写入出错"))
        }
    }

    /** 请求之前：没存的要点、视角、伏笔动作都先存上（请求按存盘的细纲卡组装）。 */
    private suspend fun flushCard(workId: String, chapterId: String) {
        flushPoints(workId, chapterId)
        flushFrame(workId, chapterId)
    }

    /** 给我 3 个走向：作者要了才问。 */
    fun askDirections(workId: String, chapterId: String, text: String) {
        if (!ready) return
        val k = key(workId, chapterId)
        if (_directions.value[k]?.loading == true) return
        val id = UUID.randomUUID().toString()
        _directions.update { it + (k to DeskDirections(requestId = id)) }
        scope.launch {
            flushCard(workId, chapterId)
            val next = try {
                val out = runner.run(WritingTask.ThreeDirections(), workId, chapterId, text, onRecord = { r -> record(id, r) })
                DeskDirections(loading = false, result = out.result.value, problems = out.result.problems, error = out.result.error, requestId = id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DeskDirections(loading = false, error = e.message ?: "请求失败", requestId = id)
            }
            _directions.update { if (it[k]?.requestId == id) it + (k to next) else it }
        }
    }

    fun closeDirections(workId: String, chapterId: String) = _directions.update { it - key(workId, chapterId) }

    /** 挑了第 [index] 个走向：按它填要点（接在已有的后面）。 */
    fun pickDirection(workId: String, chapterId: String, index: Int) {
        val k = key(workId, chapterId)
        val d = _directions.value[k]?.result?.options?.getOrNull(index) ?: return
        val kept = currentPoints(k).filter { it.text.isNotBlank() }
        setPoints(workId, chapterId, kept + DeskBlocks.directionPoints(d).map(ChapterPoints::point))
        closeDirections(workId, chapterId)
    }

    // ---------- 写：待收块 ----------

    /** 下一个该写的要点：没写过、不是空的、还没有待收块的第一条。没有时说为什么。 */
    private fun nextPoint(k: String): Pair<ChapterPoint?, String> {
        val points = currentPoints(k)
        val taken = _blocks.value[k].orEmpty().mapNotNull { it.pointId }.toSet()
        val left = points.filter { !it.done && it.text.isNotBlank() }
        val point = left.firstOrNull { it.id !in taken }
        val why = when {
            points.none { it.text.isNotBlank() } -> NO_POINTS
            left.isEmpty() -> "本章要点都写完了"
            else -> "剩下的要点都有待收块了：先收下或不要"
        }
        return point to why
    }

    /** 写下一个要点：从光标处（[text] 是编辑框里现在的正文），流式写进一个新的待收块。编辑器不锁。 */
    fun writeNext(workId: String, chapterId: String, text: String, cursor: Int) {
        if (!ready) return
        val k = key(workId, chapterId)
        scope.launch {
            flushCard(workId, chapterId)
            val (point, why) = nextPoint(k)
            if (point == null) {
                message(why)
                return@launch
            }
            val block = DeskBlocks.create(text, cursor, point.id, null, clock())
            if (!add(workId, chapterId, block)) return@launch
            val at = PendingBlocks.locate(text, block.anchor).offset
            stream(workId, chapterId, block, DeskBlocks.shapeAt(text, at), WritingTask.WritePoint(point, at = at), text, fallback = null)
        }
    }

    /** 长按“写”：写完本章剩下的要点，一条一个待收块（已经有待收块、空着的要点跳过）。一次请求，按【要点 k】分进各块。 */
    fun writeRest(workId: String, chapterId: String, text: String, cursor: Int) {
        if (!ready) return
        val k = key(workId, chapterId)
        scope.launch {
            flushCard(workId, chapterId)
            val points = currentPoints(k)
            val taken = _blocks.value[k].orEmpty().mapNotNull { it.pointId }.toSet()
            val todo = points.filter { !it.done && it.text.isNotBlank() && it.id !in taken }
            if (todo.isEmpty()) {
                message(nextPoint(k).second)
                return@launch
            }
            val skip = points.filter { !it.done && it.id !in todo.map(ChapterPoint::id) }.map { it.id }.toSet()
            val now = clock()
            val first = DeskBlocks.create(text, cursor, todo[0].id, null, now)
            val shape = DeskBlocks.shapeAt(text, PendingBlocks.locate(text, first.anchor).offset)
            val made = todo.mapIndexed { i, p -> if (i == 0) first else first.copy(id = UUID.randomUUID().toString(), pointId = p.id) }
            if (!add(workId, chapterId, *made.toTypedArray())) return@launch
            val byNumber = made.associateBy { b -> points.indexOfFirst { it.id == b.pointId } + 1 }
            val ids = made.map { it.id }
            val raw = StringBuilder()
            // 第一段字一来就写一次盘（写到一半 app 被关，回来也有字），以后隔一会儿写一次。
            var saved = 0L
            try {
                val out = runner.run(WritingTask.WriteRest(skip = skip), workId, chapterId, text, onRecord = { r -> ids.forEach { record(it, r) } }) { piece ->
                    raw.append(piece)
                    val parts = WritingTask.WriteRest.split(raw.toString()).second
                    _blocks.update { all ->
                        all + (k to all[k].orEmpty().map { b ->
                            val n = byNumber.entries.firstOrNull { it.value.id == b.id }?.key
                            val body = parts.lastOrNull { it.first == n }?.second
                            if (n != null && body != null) DeskBlocks.withBody(b, body, shape) else b
                        })
                    }
                    if (clock() - saved > PERSIST_EVERY) {
                        saved = clock()
                        persist(workId, chapterId, ids)
                    }
                }
                val written = out.result.value.orEmpty().associateBy { it.pointId }
                _blocks.update { all ->
                    all + (k to all[k].orEmpty().map { b ->
                        if (b.id !in ids) b
                        else written[b.pointId]?.let { DeskBlocks.withBody(b, it.text, shape).copy(state = BlockState.READY) } ?: b.copy(state = BlockState.FAILED)
                    })
                }
                (out.result.problems.firstOrNull() ?: out.result.error)?.let { message(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 程序错误（栈溢出这类）也在这里收住：块不能一直挂着“在写”。
                if (e !is Exception) CrashLog.caught(e)
                _blocks.update { all -> all + (k to all[k].orEmpty().map { if (it.id in ids) it.copy(state = BlockState.FAILED) else it }) }
                message("没写成：" + (e.message ?: e.javaClass.simpleName))
            } finally {
                ids.forEach(::finished)
            }
            persist(workId, chapterId, ids)
        }
    }

    /** 重写一个待收块（[ask] 是作者加的一句要求，可空）：同一个块里重新流式写；没写成就换回原来的字。 */
    fun rewrite(workId: String, chapterId: String, text: String, blockId: String, ask: String) {
        if (!ready) return
        val k = key(workId, chapterId)
        val old = _blocks.value[k].orEmpty().firstOrNull { it.id == blockId } ?: return
        if (jobs.containsKey(blockId)) {
            message("这一块还在写")
            return
        }
        scope.launch {
            flushCard(workId, chapterId)
            // 按块现在挂的地方定前后的换行（正文在它周围可能改过）。
            val shape = DeskBlocks.shapeAt(text, PendingBlocks.locate(text, old.anchor).offset)
            val fresh = DeskBlocks.withBody(old, "", shape).copy(state = BlockState.WRITING, ask = ask.takeIf { it.isNotBlank() }, at = clock())
            replace(k, fresh)
            persist(workId, chapterId, listOf(blockId))
            stream(workId, chapterId, fresh, shape, WritingTask.RewriteBlock(old, ask), text, fallback = old.takeIf { DeskBlocks.body(it).isNotBlank() })
        }
    }

    /**
     * 停下正在写的这一块：写出来的字留着（变成能收下、重写的块），一个字没有就标“没写成”。
     * 长按写的几块是同一次请求：一起停。
     */
    fun stop(workId: String, chapterId: String, blockId: String) {
        val k = key(workId, chapterId)
        val job = jobs[blockId] ?: return
        val ids = jobs.filterValues { it === job }.keys.toList()
        job.cancel()
        ids.forEach(::finished)
        _blocks.update { all ->
            all + (k to all[k].orEmpty().map { b ->
                if (b.id !in ids) b else b.copy(state = if (DeskBlocks.body(b).isBlank()) BlockState.FAILED else BlockState.READY)
            })
        }
        persist(workId, chapterId, ids)
    }

    /** 不要这一块：还在写就停下；从这一章拿掉。 */
    fun discard(workId: String, chapterId: String, blockId: String) {
        val k = key(workId, chapterId)
        // 长按写的几块是同一次请求：别的块还在等它，就只拿掉这一块，请求接着跑。
        jobs.remove(blockId)?.let { job -> if (jobs.values.none { it === job }) job.cancel() }
        finished(blockId)
        _blocks.update { all -> all + (k to all[k].orEmpty().filterNot { it.id == blockId }) }
        _records.update { it - blockId }
        scope.launch {
            try {
                writing.onDisk { updateBlocks(workId, chapterId) { list -> list.filterNot { it.id == blockId } } to null }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没删掉：" + (e.message ?: "写入出错"))
            }
        }
    }

    /**
     * 收下一个待收块：编辑器已经把块的字插进编辑框（[before] 是插之前编辑框里的正文），这里排进写盘队列：
     * 先把 [before] 存下（和自动保存一样），再收下（正文、待收块、来源标记一次写好，见 [WorkStore.acceptBlock]）：
     * 按编辑器插进去的这一份 [block] 插、标来源，不按盘上的（盘上的可能还是写到一半时存的）；
     * 挂在同一处、排在它后面的块挪到它后面；这一条要点记成已写。
     */
    fun accept(workId: String, chapterId: String, before: String, block: PendingBlock) {
        val k = key(workId, chapterId)
        if (jobs.containsKey(block.id)) {
            message("这一块还在写")
            return
        }
        val all = _blocks.value[k].orEmpty()
        val at = PendingBlocks.locate(before, block.anchor).offset
        val after = all.dropWhile { it.id != block.id }.drop(1).filter { PendingBlocks.locate(before, it.anchor).offset == at }.map { it.id }.toSet()
        // 排在它后面的块挂到收下的字后面（马上换，不等写盘：不然收下前一块的那一下，后面的块会跑到它前头）。
        val landed = before.substring(0, at) + block.text + before.substring(at)
        val moved = PendingBlocks.anchor(landed, at + block.text.length)
        _blocks.update { m -> m + (k to m[k].orEmpty().filterNot { it.id == block.id }.map { if (it.id in after) it.copy(anchor = moved) else it }) }
        val donePoints = block.pointId?.let { id -> currentPoints(k).map { if (it.id == id) it.copy(done = true) else it } }
        if (donePoints != null) _points.update { it + (k to DeskPoints(donePoints, saved = true)) }
        if (pendingPoints[k] != null && donePoints != null) pendingPoints[k] = donePoints
        scope.launch {
            try {
                val marks = writing.onDisk {
                    val saved = saveText(workId, chapterId, before)
                    val work = acceptBlock(workId, chapterId, block.id, shown = block) ?: saved
                    val now = text(workId, chapterId)
                    if (after.isNotEmpty()) {
                        val anchor = PendingBlocks.anchor(now, at + block.text.length)
                        updateBlocks(workId, chapterId) { list -> list.map { if (it.id in after) it.copy(anchor = anchor) else it } }
                    }
                    if (donePoints != null && pendingPoints[k] == null) updateCard(workId, chapterId) { it.copy(points = donePoints) }
                    readMarks(workId, chapterId) to work
                }
                showMarks(k, marks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没收下：" + (e.message ?: "写入出错"))
                open(workId, chapterId)
            }
        }
    }

    /** 新块进内存、写盘。写不下（章节不在了、存储坏了）就不写。 */
    private suspend fun add(workId: String, chapterId: String, vararg made: PendingBlock): Boolean {
        val k = key(workId, chapterId)
        // 先记成在写（重读盘上的块时不会把它当成上次没写完的）。
        made.forEach { started(it.id, kotlin.coroutines.coroutineContext[Job]) }
        _blocks.update { all -> all + (k to all[k].orEmpty() + made) }
        return try {
            writing.onDisk { updateBlocks(workId, chapterId) { list -> list + made.filter { m -> list.none { it.id == m.id } } } to null }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _blocks.update { all -> all + (k to all[k].orEmpty().filterNot { b -> made.any { it.id == b.id } }) }
            made.forEach { finished(it.id) }
            message("没写成：" + (e.message ?: "写入出错"))
            false
        }
    }

    /** 跑一个写正文的任务，字流进 [block]；没写成时有 [fallback] 就换回它，没有就标“没写成”。 */
    private suspend fun stream(workId: String, chapterId: String, block: PendingBlock, shape: DeskBlocks.Shape, task: WritingTask<String>, text: String, fallback: PendingBlock?) {
        val k = key(workId, chapterId)
        val id = block.id
        started(id, kotlin.coroutines.coroutineContext[Job])
        val raw = StringBuilder()
        var saved = 0L
        try {
            val out = runner.run(task, workId, chapterId, text, onRecord = { r -> record(id, r) }) { piece ->
                raw.append(piece)
                val body = raw.toString()
                _blocks.update { all -> all + (k to all[k].orEmpty().map { if (it.id == id) DeskBlocks.withBody(it, body, shape) else it }) }
                if (clock() - saved > PERSIST_EVERY) {
                    saved = clock()
                    persist(workId, chapterId, listOf(id))
                }
            }
            val value = out.result.value
            if (value != null) replaceById(k, id) { DeskBlocks.withBody(it, value, shape).copy(state = BlockState.READY) }
            else replaceById(k, id) { fallback?.copy(state = BlockState.READY) ?: it.copy(state = BlockState.FAILED) }
            (out.result.problems.firstOrNull() ?: out.result.error)?.let { message(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 程序错误（栈溢出这类）也在这里收住：块不能一直挂着“在写”。
            if (e !is Exception) CrashLog.caught(e)
            replaceById(k, id) { fallback?.copy(state = BlockState.READY) ?: it.copy(state = BlockState.FAILED) }
            message("没写成：" + (e.message ?: e.javaClass.simpleName))
        } finally {
            finished(id)
        }
        persist(workId, chapterId, listOf(id))
    }

    private fun started(id: String, job: Job?) {
        if (job != null) jobs[id] = job
        _writing.update { it + id }
    }

    private fun finished(id: String) {
        jobs.remove(id)
        _writing.update { it - id }
    }

    /** 记下一次请求的“AI 收到了什么”（体检、收尾的请求也记在这里，见 [WritingDeskWrap]）。 */
    internal fun record(id: String, r: ContextRecord) = _records.update { it + (id to r) }

    private fun replace(k: String, block: PendingBlock) = replaceById(k, block.id) { block }

    private fun replaceById(k: String, id: String, transform: (PendingBlock) -> PendingBlock) =
        _blocks.update { all -> all + (k to all[k].orEmpty().map { if (it.id == id) transform(it) else it }) }

    /**
     * 把内存里这几块的样子写盘（只改这几块，不动盘上别的块）；块已经不在了（收下、不要了）就不写。
     * 写什么在写盘队列里轮到这一次时才从内存里取：流式写时前一半到了是在 IO 线程上发起的，要绕回主线程才排进队列，
     * 可能排在写完以后那一次的后面；发起时就取好的话，晚到的这次会拿写到一半的样子把写完的盖掉。
     */
    private fun persist(workId: String, chapterId: String, ids: List<String>) {
        val k = key(workId, chapterId)
        if (_blocks.value[k].orEmpty().none { it.id in ids }) return
        scope.launch {
            try {
                writing.onDisk {
                    val now = _blocks.value[k].orEmpty().filter { it.id in ids }.associateBy { it.id }
                    if (now.isNotEmpty()) updateBlocks(workId, chapterId) { list -> list.map { now[it.id] ?: it } }
                    Unit to null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                CrashLog.caught(e)
            }
        }
    }

    // ---------- 选中改 ----------

    /** 选中改：正文 [text] 里 [start] 到 [end] 这一段按 [mode] 改；结果在编辑器里原地显示差异。 */
    fun revise(workId: String, chapterId: String, text: String, start: Int, end: Int, mode: WritingTask.EditMode, ask: String) {
        if (!ready) return
        if (start < 0 || end > text.length || start >= end) {
            message("先选中要改的文字")
            return
        }
        revisionJob?.cancel()
        val id = UUID.randomUUID().toString()
        val original = text.substring(start, end)
        _revision.value = DeskRevision(workId, chapterId, mode, ask, start, original, id)
        revisionJob = scope.launch {
            flushCard(workId, chapterId)
            val next = try {
                val out = runner.run(WritingTask.EditSelection(mode, start, end, ask), workId, chapterId, text, onRecord = { r -> record(id, r) })
                val r = out.result.value
                if (r == null) _revision.value?.copy(loading = false, error = out.result.error)
                else {
                    val hunks = DeskBlocks.hunks(original, DeskBlocks.keepEdges(original, r.text))
                    _revision.value?.copy(loading = false, hunks = hunks, problems = out.result.problems,
                        error = if (hunks.isEmpty()) "AI 没改动" else null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _revision.value?.copy(loading = false, error = e.message ?: "请求失败")
            }
            if (_revision.value?.requestId == id) _revision.value = next
        }
    }

    /**
     * 收下选中改的第 [index] 处（[all] 为真是剩下的都收）：编辑器已经把正文从 [before] 改成 [after]，[ai] 是新正文里 AI 改法的几段。
     * 先存 [before]，再存 [after] 并把这几段标成 AI 写的；都定了就收起差异。
     */
    fun takeHunks(revision: DeskRevision, taken: List<Int>, before: String, after: String, ai: List<IntRange>, regionStart: Int) {
        val chosen = taken.toSet()
        var region = revision.region
        var shift = 0
        val left = mutableListOf<DeskHunk>()
        revision.hunks.forEachIndexed { i, h ->
            val s = h.start + shift
            val e = h.end + shift
            if (i in chosen) {
                region = region.substring(0, s) + h.added + region.substring(e)
                shift += h.added.length - (h.end - h.start)
            } else left += h.copy(start = s, end = e)
        }
        _revision.value = if (left.isEmpty()) null else revision.copy(region = region, hunks = left, start = regionStart)
        val workId = revision.workId
        val chapterId = revision.chapterId
        scope.launch {
            try {
                val marks = writing.onDisk {
                    val saved = saveText(workId, chapterId, before)
                    (saveAiText(workId, chapterId, after, ai) ?: saved).let { w -> readMarks(workId, chapterId) to w }
                }
                showMarks(key(workId, chapterId), marks)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没收下：" + (e.message ?: "写入出错"))
            }
        }
    }

    /** 不要第 [index] 处；都定了就收起。 */
    fun dropHunk(revision: DeskRevision, index: Int) {
        val left = revision.hunks.filterIndexed { i, _ -> i != index }
        _revision.value = if (left.isEmpty()) null else revision.copy(hunks = left)
    }

    fun closeRevision() {
        revisionJob?.cancel()
        _revision.value = null
    }

    companion object {
        fun key(workId: String, chapterId: String) = "$workId/$chapterId"

        const val NO_POINTS = "先写两三句：这章发生什么、停在哪儿"
        const val NOT_READY = "先设置 AI 服务，才能让 AI 写。"

        /** 写着的待收块隔这么久写一次盘（进程死了回来，已经写出来的字都在）。 */
        const val PERSIST_EVERY = 1_500L

        /** 要点停笔这么久再存。 */
        const val POINTS_SAVE_DELAY = 400L

        /** 这一章现在的要点：卡上存过就用存的，没存过按旧细纲推导（不写盘）。 */
        /** 这一章现在的视角、伏笔动作、事实边界：按实际用的那张卡（跟着细纲走时含提取的几项）。 */
        fun WorkStore.deskFrame(workId: String, chapterId: String): DeskFrame =
            DeskFrame.of(runCatching { plannedCard(workId, chapterId).card }.getOrElse { card(workId, chapterId) })

        fun WorkStore.deskPoints(workId: String, chapterId: String): DeskPoints {
            val card = card(workId, chapterId)
            val planned = runCatching { plannedCard(workId, chapterId).card }.getOrNull()
            return DeskPoints(ChapterPoints.derive(card, planned), card.points != null)
        }
    }
}
