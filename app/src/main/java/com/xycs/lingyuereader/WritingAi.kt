package com.xycs.lingyuereader

import android.content.SharedPreferences
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiCost
import com.xycs.lingyuereader.ai.AiEmptyAnswerException
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiMeter
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiPricing
import com.xycs.lingyuereader.ai.AiRequestBudget
import com.xycs.lingyuereader.ai.AiTool
import com.xycs.lingyuereader.ai.AiTruncatedException
import com.xycs.lingyuereader.ai.AiUsage
import com.xycs.lingyuereader.ai.AiWire
import com.xycs.lingyuereader.ai.BibleProposal
import com.xycs.lingyuereader.ai.DocAiKind
import com.xycs.lingyuereader.ai.PackDocAi
import com.xycs.lingyuereader.ai.IdeaKind
import com.xycs.lingyuereader.ai.ProseCut
import com.xycs.lingyuereader.ai.ProseCutoff
import com.xycs.lingyuereader.ai.ProseSampling
import com.xycs.lingyuereader.ai.WriteAction
import com.xycs.lingyuereader.ai.WriteIssue
import com.xycs.lingyuereader.ai.WritePrompts
import com.xycs.lingyuereader.ai.ProseScope
import com.xycs.lingyuereader.ai.ProseTask
import com.xycs.lingyuereader.data.BeatTask
import com.xycs.lingyuereader.data.Beats
import com.xycs.lingyuereader.data.ChapterBrief
import com.xycs.lingyuereader.data.ChapterBriefs
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.StoryDigest
import com.xycs.lingyuereader.data.StoryDigests
import com.xycs.lingyuereader.data.VolumeDigest
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.Foreshadows
import com.xycs.lingyuereader.data.PromiseState
import com.xycs.lingyuereader.data.VolumeForeshadowReview
import com.xycs.lingyuereader.data.applyVolumeReview
import com.xycs.lingyuereader.data.PendingSync
import com.xycs.lingyuereader.data.SyncDeclined
import com.xycs.lingyuereader.data.SyncPendingState
import com.xycs.lingyuereader.data.forgetSyncPending
import com.xycs.lingyuereader.data.keepSyncPending
import com.xycs.lingyuereader.data.restorableSyncPending
import com.xycs.lingyuereader.data.ToneIssue
import com.xycs.lingyuereader.data.volumeNumber
import com.xycs.lingyuereader.data.beats
import com.xycs.lingyuereader.data.plannedCard
import com.xycs.lingyuereader.data.withBeatDone
import com.xycs.lingyuereader.data.withBeats
import com.xycs.lingyuereader.ai.AiProtocol
import com.xycs.lingyuereader.ai.SuggestKind
import com.xycs.lingyuereader.ai.InlineMode
import com.xycs.lingyuereader.ai.WriteDirection
import com.xycs.lingyuereader.data.AiPack
import com.xycs.lingyuereader.data.PackBudget
import com.xycs.lingyuereader.data.PackBudgets
import com.xycs.lingyuereader.data.PackKnowledge
import com.xycs.lingyuereader.data.PackImport
import com.xycs.lingyuereader.data.ProseBudget
import com.xycs.lingyuereader.data.ProseLengths
import com.xycs.lingyuereader.data.ProsePack
import com.xycs.lingyuereader.data.PackTools
import com.xycs.lingyuereader.data.aiPack
import com.xycs.lingyuereader.data.chapterHints
import com.xycs.lingyuereader.data.packTools
import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.CheckRule
import com.xycs.lingyuereader.data.CheckRules
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.ReviewEvidence
import com.xycs.lingyuereader.data.RuleSet
import com.xycs.lingyuereader.data.stylePick
import com.xycs.lingyuereader.data.SamplePick
import com.xycs.lingyuereader.data.StyleExample
import com.xycs.lingyuereader.data.StyleSamples
import com.xycs.lingyuereader.data.FinishOptions
import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.HandoffOrigin
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.ReviewTallies
import com.xycs.lingyuereader.data.FixReason
import com.xycs.lingyuereader.data.LearnCandidate
import com.xycs.lingyuereader.data.LearnKind
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WordCount
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.WriteRecord
import com.xycs.lingyuereader.data.brief
import com.xycs.lingyuereader.data.briefPresent
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.PackSync
import com.xycs.lingyuereader.data.SyncItem
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.SyncPlace
import com.xycs.lingyuereader.data.applySync
import com.xycs.lingyuereader.data.chapterNo
import com.xycs.lingyuereader.data.syncLedger
import com.xycs.lingyuereader.data.syncNames
import com.xycs.lingyuereader.data.volumeNumber
import com.xycs.lingyuereader.data.unsynced
import com.xycs.lingyuereader.data.ChapterWritingTask
import com.xycs.lingyuereader.data.factRecall
import com.xycs.lingyuereader.data.reviewEvidence
import com.xycs.lingyuereader.data.reviewTask
import com.xycs.lingyuereader.data.DraftReferenceProvenance
import com.xycs.lingyuereader.data.DraftContent
import com.xycs.lingyuereader.data.DraftBeats
import com.xycs.lingyuereader.data.Beat
import com.xycs.lingyuereader.data.DraftRevisionSnapshot
import com.xycs.lingyuereader.data.WritingPhase
import com.xycs.lingyuereader.data.writingTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 写作助手面板在做的事。 */
sealed interface WriteAiTask {
    val title: String

    /**
     * 改一段：[original] 是原文（续写时为空），在正文的 [start]..[end]（不含）。
     * 采纳时按位置换；正文在那之后又改过、位置对不上时，按原文找。
     */
    data class Edit(
        val action: WriteAction,
        val original: String,
        val start: Int,
        val end: Int,
        val instruction: String = "",
        val continuationBase: String? = null,
    ) : WriteAiTask {
        override val title: String get() = if (action == WriteAction.CUSTOM) "按要求改" else action.label
    }

    data class Idea(val kind: IdeaKind, val extra: String = "") : WriteAiTask {
        override val title: String get() = kind.label
    }
}

/** 写作助手面板：结果一段段长出来。 */
data class WriteAiState(
    val workId: String,
    val chapterId: String,
    val task: WriteAiTask,
    val text: String = "",
    val loading: Boolean = true,
    val error: String? = null,
    /** 这次用了多少、约多少钱（写完才有）。 */
    val usage: AiUsage? = null,
    val cost: AiCost? = null,
)

/**
 * 在编辑器里直接写：AI 写的字先显示在 [at]（开始时的光标处），浅色，不进正文；作者采纳才插进去。
 * [base] 是开始时的正文：采纳时正文没变就插在 [at]，变了（不该发生，写的时候正文只读）就不插。
 */
data class InlineWrite(
    val workId: String,
    val chapterId: String,
    val at: Int,
    val base: String,
    val mode: InlineMode,
    val instruction: String = "",
    val text: String = "",
    val loading: Boolean = true,
    val error: String? = null,
    /** 写完以后的说明（被截断了、停下了）。 */
    val note: String? = null,
    /** 这次用了多少、约多少钱（写完、停下以后才有）。 */
    val usage: AiUsage? = null,
    val cost: AiCost? = null,
    val referenceAnalysisId: String? = null,
    val referenceFingerprint: String? = null,
    val referenceChapterLength: Int? = null,
    /** A stopped/failed stream based on a reference has not passed the source-copy check. */
    val referenceValidated: Boolean = false,
    /** 写的是细纲卡里的第几拍（[InlineMode.BEAT]，从 1 数）；采纳时记进细纲卡的“已写”。 */
    val beat: Int? = null,
    /** 写的时候细纲卡一共几拍：采纳时条数变了（节拍改过）就不记，免得记错拍。 */
    val beatTotal: Int = 0,
    /**
     * 一拍出几个方向的版本时的各版（空是只写一版）。这时上面的 [text]、[loading]、[error]、[note]、[referenceValidated]
     * 是选中那一版（[selected]）的，[usage]、[cost] 是各版合计；采纳、重写都对选中的那一版。
     */
    val variants: List<InlineVariant> = emptyList(),
    val selected: Int = 0,
) {
    /** 要改的是哪一版：只写一版时为空，出几个版本时是选中的那一版。 */
    val slot: Int? get() = if (variants.isEmpty()) null else selected

    /** 还有在写的（出几个版本时任一版在写）：“停止”要能停下它们。 */
    val anyLoading: Boolean get() = if (variants.isEmpty()) loading else variants.any { it.loading }

    /** 改第 [slot] 版（空是只写一版时的那一版），再把选中那一版同步到上面。 */
    fun edit(slot: Int?, transform: (InlineVariant) -> InlineVariant): InlineWrite {
        if (slot == null) {
            val v = transform(InlineVariant(null, text, loading, error, note, usage, cost, referenceValidated))
            return copy(text = v.text, loading = v.loading, error = v.error, note = v.note, usage = v.usage, cost = v.cost,
                referenceValidated = v.referenceValidated)
        }
        if (slot !in variants.indices) return this
        return copy(variants = variants.mapIndexed { i, v -> if (i == slot) transform(v) else v }).synced()
    }

    /** 上面那几项换成选中那一版的，用量和花费是各版合计（三版按三次算钱）。 */
    fun synced(): InlineWrite {
        val v = variants.getOrNull(selected) ?: return this
        val usages = variants.mapNotNull { it.usage }
        val costs = variants.mapNotNull { it.cost }
        return copy(text = v.text, loading = v.loading, error = v.error, note = v.note, referenceValidated = v.referenceValidated,
            usage = usages.takeIf { it.isNotEmpty() }?.reduce { a, b -> a + b },
            cost = costs.takeIf { it.isNotEmpty() }?.reduce { a, b -> a + b })
    }
}

/** 一拍出几个版本时的一版：哪个方向（只写一版时为空）、写了什么、在写没有、出的错、写完的说明、这一版的用量。 */
data class InlineVariant(
    val direction: WriteDirection?,
    val text: String = "",
    val loading: Boolean = true,
    val error: String? = null,
    val note: String? = null,
    val usage: AiUsage? = null,
    val cost: AiCost? = null,
    val referenceValidated: Boolean = false,
) {
    val label: String get() = direction?.label.orEmpty()
}

/** 写作建议的状态：哪一章、找出的问题、正在查没有、上次出的错。 */
data class RealtimeState(
    val chapterId: String = "",
    val issues: List<WriteIssue> = emptyList(),
    val checking: Boolean = false,
    val error: String? = null,
    /** 没查是因为什么（离上次太近、今天的次数用完了）。 */
    val waiting: String? = null,
    /** 今天发了几次。 */
    val today: Int = 0,
    /** 正在去 AI 腔（作者点的，结果作为 [SuggestKind.CLICHE] 的建议放进 [issues]）。 */
    val cliche: Boolean = false,
    /** 去 AI 腔没成：原因。 */
    val clicheError: String? = null,
    /** 去 AI 腔做完了的一句话（“AI 觉得这几处不用改”这类）。 */
    val clicheNote: String? = null,
)

/** Upper bound for one complete chapter response, including V4's thinking tokens. */
internal fun draftOutputTokenLimit(config: AiConfig): Int? {
    val deepseek = config.preset == "deepseek" ||
        runCatching { java.net.URI(config.baseUrl.trim()).host.equals("api.deepseek.com", ignoreCase = true) }.getOrDefault(false)
    if (deepseek) {
        return when (config.model.trim().lowercase()) {
            "deepseek-v4-pro" -> 32_768
            "deepseek-flash", "deepseek-v4-flash" -> 16_384
            else -> 8_192
        }
    }
    return if (config.preset in setOf("qwen", "kimi")) 8_192 else null
}

/**
 * 编辑器里写一段的输出上限：一般压到 8192，写一段用不了整章那么多。开着“写正文时先思考”、又是会思考的 V4
 * （[AiWire.switchableThinking]）时不压：思考的 token 也算进上限，压到 8192 会全用在思考上、一个字也没写。
 */
internal fun inlineOutputTokenLimit(config: AiConfig, thinking: Boolean): Int? {
    val draft = draftOutputTokenLimit(config)
    return if (thinking && AiWire.switchableThinking(config)) draft else draft?.coerceAtMost(8_192)
}

/**
 * 写正文的请求没写出正文时怎么说：[truncated] 是到了输出上限（正文一个字没有，上限全用在思考上了），
 * 否则是模型正常收尾、却没写正文。[suggestThinkingOff] 为真（作品开着“写正文时先思考”、模型能关）时再告诉作者可以关掉它。
 */
internal fun emptyProseMessage(truncated: Boolean, suggestThinkingOff: Boolean): String = when {
    !truncated -> "AI 没有写出正文，再试一次"
    suggestThinkingOff -> "模型把这次的输出上限都用在思考上，没写出正文。可以在作品 AI 设置里关掉“写正文时先思考”再试"
    else -> "模型把这次的输出上限都用在思考上，没写出正文"
}

/**
 * 流式出字时的节流：[due] 为真才刷新界面，第一块马上刷，之后至少隔 [every] 毫秒。
 * 模型去查资料、回答从头来时 [reset]，新的第一块也马上刷。
 */
internal class StreamTick(private val every: Long = WritingAi.STREAM_REFRESH_MS, private val now: () -> Long = System::currentTimeMillis) {
    private var last = 0L
    private var started = false

    fun due(): Boolean {
        val t = now()
        if (started && t - last < every) return false
        started = true
        last = t
        return true
    }

    fun reset() {
        started = false
    }
}

/**
 * 编本章任务时出的 Error（内存不够、栈溢出）换成的普通异常：各处只接 Exception 的地方也接得住，
 * 界面上显示 [message]，不闪退。原来的 Error 在 [cause] 里，已经记进闪退记录。
 */
class TaskCompileError(message: String, cause: Throwable) : IllegalStateException(message, cause)

/**
 * 写作的 AI：选中文字改写、灵感、写作建议、整理设定集。
 * 除了写作建议（每部作品单独开，默认关），都是作者点了才发请求；结果只给作者看，作者点“采纳”才改稿。
 */
class WritingAi(
    private val store: WorkStore,
    private val ai: AiAssistant,
    scope: CoroutineScope,
    /** 记写作建议每天发了几次（按作品、按日期，进程重启也接着算）；为空时只记在内存里。 */
    private val prefs: SharedPreferences? = null,
    private val message: (String) -> Unit,
) {
    /**
     * 写作 AI 的协程都在这里起。外面给的（viewModelScope）没有异常处理器：哪个协程漏出一个没接住的异常，整个 app 就闪退。
     * 写正文的几条路径自己接住了（见 [failure]），这里是最后一道：记进闪退记录，在写的都停下报错，告诉作者一声。
     */
    private val scope = CoroutineScope(scope.coroutineContext + CoroutineExceptionHandler { _, e -> escaped(e) })

    /** 没接住、漏到 [scope] 的异常：记下来（不带正文），在写的都标成出错，不让 app 闪退。 */
    private fun escaped(e: Throwable) {
        CrashLog.caught(e)
        val reason = unexpected(e)
        _inline.update { w ->
            w?.takeIf { it.anyLoading }?.let { d ->
                if (d.variants.isEmpty()) d.copy(loading = false, error = reason)
                else d.copy(variants = d.variants.map { v -> if (v.loading) v.copy(loading = false, error = reason) else v }).synced()
            } ?: w
        }
        _state.update { s -> s?.takeIf { it.loading }?.copy(loading = false, error = reason) ?: s }
        // 收尾停在“在做”“正在写入”会卡住（停不了、换不了章）：退回能重试的地方。
        _finish.update { r ->
            when (r?.stage) {
                FinishStage.RUNNING -> r.copy(stage = FinishStage.AI_FAILED,
                    sync = if (r.sync == StepState.RUNNING) StepState.FAILED else r.sync,
                    summary = if (r.summary == StepState.RUNNING) StepState.FAILED else r.summary,
                    syncError = if (r.sync == StepState.RUNNING) reason else r.syncError,
                    summaryError = if (r.summary == StepState.RUNNING) reason else r.summaryError)
                FinishStage.APPLYING -> r.copy(stage = FinishStage.CONFIRM, writeError = reason)
                else -> r
            }
        }
        message(reason)
    }

    /**
     * 写正文时出的错换成给作者看的一句话。平常的出错（网络、服务商、资料不全、写盘失败）照原来的说明；
     * 意料之外的（下标越界、空指针、内存不够、栈溢出这类程序的毛病）记进闪退记录，以后好查，界面上只说出了意外、已经停下。
     */
    private fun failure(e: Throwable): String {
        if (e is Exception && !CrashLog.isBug(e)) return e.message ?: "请求失败"
        CrashLog.caught(e)
        return unexpected(e)
    }

    private fun unexpected(e: Throwable) = "出了意外（${e.javaClass.simpleName}），已经停下；详情记在“我的 → 闪退记录”里"

    /** 整理写进了故事账本（作品 id）：账本页据此重读。 */
    var ledgerChanged: (String) -> Unit = {}

    val ready: Boolean get() = ai.currentConfig.ready

    /** 用的是本机模型：上下文短，资料、规范都少带。 */
    private val localModel: Boolean get() = ai.currentConfig.onDevice

    private val _assists = MutableStateFlow<Map<String, WorkAssist>>(emptyMap())
    /** 各作品的 AI 设置和设定集（打开过的才有）。 */
    val assists: StateFlow<Map<String, WorkAssist>> = _assists.asStateFlow()

    private val _state = MutableStateFlow<WriteAiState?>(null)
    val state: StateFlow<WriteAiState?> = _state.asStateFlow()
    private var job: Job? = null
    /** 上一次请求的参数：“再来一次”用。 */
    private var lastRun: (() -> Unit)? = null

    private val _realtime = MutableStateFlow(RealtimeState())
    val realtime: StateFlow<RealtimeState> = _realtime.asStateFlow()
    private var realtimeJob: Job? = null
    /** 停笔事件可能在上一请求尚未结束时到达，只保留最新的正文，避免漏检和重复计费。 */
    private data class PendingRealtime(val workId: String, val chapterId: String, val text: String)
    private var pendingRealtime: PendingRealtime? = null
    /** 离开编辑器后，旧请求的完成回调不能启动新的检查。 */
    private var realtimeGeneration = 0
    /** 查过的段落（作品id、章id → 段落原文）：没改过的段不再发。 */
    private val checked = HashMap<Pair<String, String>, MutableSet<String>>()

    /** 改过几次设置：读盘前后对不上，说明读的期间有人改了，读到的是旧的，不拿它盖界面。 */
    private val assistEdits = java.util.concurrent.atomic.AtomicLong()

    fun loadAssist(workId: String) {
        scope.launch {
            val before = assistEdits.get()
            val a = withContext(Dispatchers.IO) { runCatching { store.assist(workId) }.getOrDefault(WorkAssist()) }
            _assists.update { if (assistEdits.get() != before && workId in it) it else it + (workId to a) }
        }
    }

    fun updateAssist(workId: String, transform: (WorkAssist) -> WorkAssist) {
        assistEdits.incrementAndGet()
        // 先改界面看到的，再写盘；写盘失败就提示。
        _assists.update { m -> m + (workId to transform(m[workId] ?: WorkAssist())) }
        scope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { store.updateAssist(workId, transform) }
                _assists.update { it + (workId to saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存失败：${e.message ?: "写入出错"}")
            }
        }
    }

    /** 从备份恢复后：缓存的设定作废，用到时重读。 */
    fun forget() {
        _assists.value = emptyMap()
        checked.clear()
    }

    private suspend fun assistOf(workId: String): WorkAssist =
        _assists.value[workId] ?: withContext(Dispatchers.IO) { store.assist(workId) }.also { a -> _assists.update { it + (workId to a) } }

    // ---------- 面板 ----------

    /**
     * 开始一个任务。[text] 是这一章现在的全文（编辑框里的，可能还没存盘）。
     */
    fun run(workId: String, chapterId: String, text: String, task: WriteAiTask) {
        if (!ready) {
            message("先在“我的 → AI 服务”里开启并填好服务商和密钥")
            return
        }
        job?.cancel()
        lastRun = { run(workId, chapterId, text, task) }
        _state.value = WriteAiState(workId, chapterId, task)
        job = scope.launch {
            try {
                val work = withContext(Dispatchers.IO) { store.get(workId) } ?: throw IllegalStateException("作品不在了")
                val chapter = work.chapter(chapterId)
                val title = chapter?.title.orEmpty()
                val assist = assistOf(workId)
                val taskSnapshot = writingTask(workId, chapterId)
                val previous = withContext(Dispatchers.IO) {
                    val chapters = work.chapters
                    val i = chapters.indexOfFirst { it.id == chapterId }
                    if (taskSnapshot?.project == true) taskSnapshot.previous else chapters.getOrNull(i - 1)?.let { store.text(workId, it.id) }.orEmpty()
                }
                // 本章资料（常用文档、出场人物、察觉、伏笔、提到这一章的小节），加上这一章的细纲卡：改稿、灵感都带上。
                val pack = withContext(Dispatchers.IO) { chapterContext(workId, chapterId, text, style = true, task = taskSnapshot) }
                // 改稿类带上定稿章里挑的文风范例。
                val samples = if (task is WriteAiTask.Edit) samplesFor(workId, chapterId) else null
                val (system, prompt) = when (task) {
                    is WriteAiTask.Edit -> {
                        val before = text.substring(0, task.start.coerceIn(0, text.length))
                        val after = text.substring(task.end.coerceIn(0, text.length))
                        // 本章开头的话，前文接上一章的结尾。
                        val context = if (before.length < WritePrompts.BEFORE_CHARS && previous.isNotBlank()) previous.takeLast(WritePrompts.BEFORE_CHARS - before.length) + "\n" + before else before
                        // 文风范例、采纳过的改法、去 AI 腔和黑名单都接在请求最后。
                        val voice = WritePrompts.voiceTail(assist, samples, examples = task.action != WriteAction.CONTINUE)
                        WritePrompts.system(work.title, assist, pack) to
                            WritePrompts.edit(task.action, task.original, context, after, title, task.instruction, voice)
                    }
                    is WriteAiTask.Idea -> {
                        val recent = (if (text.length < 6_000 && previous.isNotBlank()) previous.takeLast(6_000 - text.length) + "\n【" + title + "】\n" else "") + text.takeLast(6_000)
                        WritePrompts.system(work.title, assist, pack) to WritePrompts.idea(task.kind, recent, title, task.extra)
                    }
                }
                val label = when (task) {
                    is WriteAiTask.Edit -> task.action.label
                    is WriteAiTask.Idea -> task.kind.label
                }
                val onPiece: (String) -> Unit = { piece -> _state.update { s -> s?.takeIf { it.task === task }?.copy(text = s.text + piece) ?: s } }
                val feature = when (task) {
                    is WriteAiTask.Edit -> if (task.action == WriteAction.CONTINUE) AiFeature.INLINE else AiFeature.EDIT
                    else -> AiFeature.IDEA
                }
                val meter = AiMeter(feature, workId)
                // 改稿类的结果要换进正文：被截断、拒答或中途断开（whole）就报错，不给采纳；灵感只给人看，截断了照样显示。
                val answer = askWithPack(label, workId, system, prompt, whole = task is WriteAiTask.Edit, toolsUpTo = chapterId,
                    confirmedOnly = taskSnapshot?.project == true, requireTools = taskSnapshot?.project == true,
                    meter = meter,
                    // 润色、扩写、续写这类改正文的用作品设的温度和思考开关；灵感不用。
                    prose = proseOf(assist).takeIf { task is WriteAiTask.Edit },
                    onReset = { _state.update { s -> s?.takeIf { it.task === task }?.copy(text = "") ?: s } }, onText = onPiece)
                val final = if (task is WriteAiTask.Edit) WritePrompts.clean(answer, task.original) else answer.trim()
                _state.update { s -> s?.takeIf { it.task === task }?.copy(text = final, loading = false, usage = meter.usage, cost = meter.cost) ?: s }
                // 灵感记下来，关了面板还能回头翻。
                if (task !is WriteAiTask.Edit) log(workId, chapterId, label, (task as? WriteAiTask.Idea)?.extra.orEmpty(), final, meter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s -> s?.takeIf { it.task === task }?.copy(loading = false, error = e.message ?: "请求失败") ?: s }
            }
        }
    }

    fun retry() {
        lastRun?.invoke()
    }

    /** 关面板。改稿类的结果没采纳就算一次“没用上”。 */
    fun close() {
        val s = _state.value
        job?.cancel()
        _state.value = null
        val task = s?.task
        if (s != null && task is WriteAiTask.Edit && !s.loading && s.error == null && s.text.isNotBlank()) {
            // 没采纳的改法记下来（续写不算），下次告诉 AI 别这样改。
            val example = StyleExample(task.action.label, task.original.take(300), s.text.take(400), System.currentTimeMillis())
            updateAssist(s.workId) { a ->
                a.copy(
                    rejected = a.rejected + 1,
                    declined = if (task.action == WriteAction.CONTINUE || task.original.isBlank()) a.declined else (a.declined + example).takeLast(WorkAssist.KEEP_REJECTED),
                )
            }
        }
    }

    /** 离开编辑器、旋转屏幕：只停下、收起面板，不算作者“不采纳”（作者没看完，不能当成不要这种改法）。 */
    fun dismiss() {
        job?.cancel()
        _state.value = null
    }

    private val learnDisk = Dispatchers.IO.limitedParallelism(1)

    /**
     * 编辑器里采纳了 AI 改的字（AI 面板的改稿、接着写、插到光标处，写作建议、去 AI 腔的“改”）：[before] 换成了 [after]。
     * 学习数据里记成 AI 原稿（[EditLearning.aiEdited]），收尾比对时不把 AI 的改法当成作者的。记不上不影响正文。
     */
    fun recordAiEdit(workId: String, chapterId: String, before: String, after: String) {
        if (after.isBlank() && before.isBlank()) return
        val at = System.currentTimeMillis()
        // 排成一队按采纳的先后记：连着采纳两处时，后一处要在前一处换好的原稿上换。
        scope.launch(learnDisk) {
            runCatching {
                if (store.get(workId)?.chapter(chapterId) != null) store.updateLearning(workId) { EditLearning.aiEdited(it, chapterId, before, after, at) }
            }
        }
    }

    /** 采纳了改稿：记下这次改法，以后润色时照这个分寸。 */
    fun accepted(workId: String, action: WriteAction, before: String, after: String) {
        job?.cancel()
        _state.value = null
        updateAssist(workId) { WritePrompts.remember(it, action, before, after, System.currentTimeMillis()) }
    }

    // ---------- 写作建议 ----------

    private var lastSuggest = 0L
    /** 作者标了“不改”的（段落、那几个字）：同一处不再提。 */
    private val dismissed = HashSet<Pair<String, String>>()
    /** 写作建议各作品今天发了几次（日期 → 次数），[prefs] 里也存一份。 */
    private val suggestCounts = HashMap<String, Pair<String, Int>>()

    /** [workId] 在 [day]（yyyy-MM-dd）发了几次写作建议。 */
    private fun suggestCount(workId: String, day: String): Int {
        val saved = suggestCounts[workId]
            ?: prefs?.getString(SUGGEST_COUNT_KEY + workId, null)?.split('|')?.takeIf { it.size == 2 }?.let { it[0] to (it[1].toIntOrNull() ?: 0) }
        return saved?.takeIf { it.first == day }?.second ?: 0
    }

    /** 记一次，返回今天发到第几次。 */
    private fun countSuggest(workId: String, day: String): Int {
        val n = suggestCount(workId, day) + 1
        suggestCounts[workId] = day to n
        prefs?.edit()?.putString(SUGGEST_COUNT_KEY + workId, "$day|$n")?.apply()
        return n
    }

    private fun paragraphsOf(text: String) = text.lines().map { it.trim() }.filter { it.length >= MIN_PARAGRAPH }

    /** 打开一章：已经写好的段落算查过，写作建议只查打开以后改过、新写的段。 */
    fun baseline(workId: String, chapterId: String, text: String) {
        checked.getOrPut(workId to chapterId) { HashSet() } += paragraphsOf(text)
    }

    /**
     * 查这一章里改过、还没查过的段落（最多 [REALTIME_BATCH] 段，从后往前，刚写的多在后面）。
     * 只在作品开了写作建议、AI 可用时调用；上一次还没查完就记下最新正文，完成后再检查。
     */
    fun checkRealtime(workId: String, chapterId: String, text: String) {
        if (!ready) return
        if (realtimeJob?.isActive == true) {
            pendingRealtime = PendingRealtime(workId, chapterId, text)
            return
        }
        // 当前这次调用已经比先前排队的停笔事件更新，不再回放旧正文。
        pendingRealtime = null
        val paragraphs = paragraphsOf(text)
        // 换了一章：问题清空。还在的问题里，段落已经改掉、错的字不在了的去掉。
        _realtime.update { r ->
            if (r.chapterId != chapterId) RealtimeState(chapterId, today = suggestCount(workId, java.time.LocalDate.now().toString()))
            else {
                // 去 AI 腔挑的段不按长短筛（“他嘴角勾起。”这种短段也挑）：只看段还在不在正文里，不受 [MIN_PARAGRAPH] 限制。
                val all by lazy { text.lines().map { it.trim() }.toHashSet() }
                r.copy(issues = r.issues.filter { i ->
                    i.wrong in i.paragraph && (i.paragraph in paragraphs || (i.kind == SuggestKind.CLICHE.name && i.paragraph.trim() in all))
                })
            }
        }
        val seen = checked.getOrPut(workId to chapterId) { HashSet() }
        val todo = paragraphs.filter { it !in seen }.takeLast(REALTIME_BATCH)
        if (todo.isEmpty()) return
        val generation = realtimeGeneration
        var checkedSuccessfully = false
        val launched = scope.launch {
            val assist = assistOf(workId)
            if (!assist.realtime) return@launch
            val kinds = assist.suggestKinds.mapNotNull { k -> SuggestKind.entries.firstOrNull { it.name == k && it.realtime } }.toSet()
            if (kinds.isEmpty()) return@launch
            // 省钱：两次至少隔几秒，一天最多几次（按作品、按日期记在盘上）。
            val today = java.time.LocalDate.now().toString()
            if (assist.suggestCap > 0 && suggestCount(workId, today) >= assist.suggestCap) {
                _realtime.update { it.copy(waiting = "今天的 ${assist.suggestCap} 次用完了，明天再查（作品的 AI 设置里能改）") }
                return@launch
            }
            val wait = lastSuggest + assist.suggestGap * 1_000L - System.currentTimeMillis()
            if (wait > 0) {
                _realtime.update { it.copy(waiting = null) }
                delay(wait)
            }
            val count = countSuggest(workId, today)
            lastSuggest = System.currentTimeMillis()
            _realtime.update { it.copy(checking = true, waiting = null, error = null, today = count) }
            try {
                val work = withContext(Dispatchers.IO) { store.get(workId) }
                // 只查错字（或本机模型）：不带设定包，一问一答。要查规范、口吻：带上设定包和本章提示，
                // 但不给工具，一次请求就答（写作建议发得勤，不能每次查好几轮）。
                val typoOnly = !canUsePack || kinds == setOf(SuggestKind.TYPO)
                val answer = if (!typoOnly) {
                    val hints = withContext(Dispatchers.IO) { chapterContext(workId, chapterId, text) }
                    askWithPack("写作建议", workId, WritePrompts.system(work?.title.orEmpty(), assist, hints), WritePrompts.suggest(todo, kinds), whole = true, useTools = false)
                } else {
                    ask("写作建议", workId, WritePrompts.system(work?.title.orEmpty(), assist), WritePrompts.proofread(todo), whole = true)
                }
                // 只有结构正确的回答才算查过；格式错误显示出来，等下一次停笔由作者决定是否重试。
                val found = WritePrompts.parseIssues(answer, todo)
                    .filter { (it.paragraph to it.wrong) !in dismissed && SuggestKind.of(it.kind) in (if (typoOnly) setOf(SuggestKind.TYPO) else kinds) }
                if (generation != realtimeGeneration) return@launch
                seen += todo
                checkedSuccessfully = true
                _realtime.update { r ->
                    if (r.chapterId != chapterId) r else r.copy(issues = (r.issues + found).distinctBy { it.paragraph to it.wrong }, error = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == realtimeGeneration) {
                    _realtime.update { r -> if (r.chapterId == chapterId) r.copy(error = e.message ?: "检查失败") else r }
                }
            } finally {
                if (generation == realtimeGeneration) {
                    _realtime.update { r -> if (r.chapterId == chapterId) r.copy(checking = false) else r }
                }
            }
        }
        realtimeJob = launched
        launched.invokeOnCompletion { cause ->
            // 完成回调可能不在主线程；交回 ViewModel 的 scope 后才读取排队状态。
            scope.launch {
                if (realtimeJob !== launched) return@launch
                realtimeJob = null
                if (cause is CancellationException || generation != realtimeGeneration) return@launch
                // 失败时保留最新待检正文，但不自动重发收费请求；下一次停笔才重试。
                if (!checkedSuccessfully) return@launch
                val pending = pendingRealtime ?: return@launch
                pendingRealtime = null
                checkRealtime(pending.workId, pending.chapterId, pending.text)
            }
        }
    }

    /**
     * 正文排过版：写作建议是按段落原文认的，段落文字变了就对不上。查过的段换成排好的样子也算查过（不为排版多花一次请求）；
     * 找出的问题在排好的段里还找得到的留着（错的字也排过的按排好的认），找不到的去掉，那段重查。[reformat] 把一段排成排好的样子。
     */
    fun afterFormat(workId: String, chapterId: String, reformat: (String) -> String) {
        val seen = checked.getOrPut(workId to chapterId) { HashSet() }
        seen += seen.map(reformat)
        dismissed += dismissed.map { (p, w) -> reformat(p) to w }
        _realtime.update { r ->
            if (r.chapterId != chapterId) return@update r
            r.copy(issues = r.issues.mapNotNull { i ->
                val p = reformat(i.paragraph)
                when {
                    i.wrong in p -> i.copy(paragraph = p)
                    reformat(i.wrong).let { it.isNotEmpty() && it in p } -> i.copy(paragraph = p, wrong = reformat(i.wrong), right = reformat(i.right))
                    else -> {
                        seen -= p
                        null
                    }
                }
            })
        }
    }

    /** 这一类建议以后不提（作品的 AI 设置里能再打开）。 */
    fun muteKind(workId: String, kind: String) {
        updateAssist(workId) { a -> a.copy(suggestKinds = a.suggestKinds - kind) }
        _realtime.update { r -> r.copy(issues = r.issues.filter { it.kind != kind }) }
    }

    fun dismissIssue(issue: WriteIssue) {
        _realtime.update { r -> r.copy(issues = r.issues - issue) }
    }

    /** 作者看了说“不改”：去掉，同一处以后也不再提。 */
    fun ignoreIssue(issue: WriteIssue) {
        dismissed += issue.paragraph to issue.wrong
        dismissIssue(issue)
    }

    /** 离开编辑器、关了写作建议：停下正在查的。 */
    fun stopRealtime() {
        realtimeGeneration++
        pendingRealtime = null
        realtimeJob?.cancel()
        clicheJob?.cancel()
        _realtime.value = RealtimeState()
    }

    // ---------- 去 AI 腔 ----------

    private var clicheJob: Job? = null

    /**
     * 去 AI 腔：[ranges] 是正文 [text] 里本机标出的 AI 腔、黑名单命中，把含它们的段落（最多 [CLICHE_BATCH] 段）发给 AI，
     * 只改标出的说法和它所在的那一句。结果放进写作建议的列表（[SuggestKind.CLICHE]），作者一条条改或忽略；
     * 上一次去 AI 腔的结果换成这一次的。写作建议没开也能用：这是作者自己点的。定稿的章不给。
     */
    fun decliche(workId: String, chapterId: String, text: String, ranges: List<IntRange>) {
        if (!ready) {
            message("先在“我的 → AI 服务”里开启并填好服务商和密钥")
            return
        }
        val picked = AiCliche.paragraphs(text, ranges, CLICHE_BATCH)
        if (picked.isEmpty()) {
            message("这一章没有标出的 AI 腔")
            return
        }
        clicheJob?.cancel()
        _realtime.update { r -> (if (r.chapterId != chapterId) RealtimeState(chapterId, today = r.today) else r).copy(cliche = true, clicheError = null, clicheNote = null) }
        clicheJob = scope.launch {
            try {
                val work = withContext(Dispatchers.IO) { store.get(workId) } ?: throw IllegalStateException("作品不在了")
                if (work.chapter(chapterId)?.locked == true) throw IllegalStateException("这一章已定稿：要改先解锁并登记原因")
                val assist = assistOf(workId)
                val paragraphs = picked.map { it.first }
                // 只看这几段，不带设定包、不给工具：一问一答。写法要求（含黑名单）照样接在最后。
                val answer = ask("去 AI 腔", workId, WritePrompts.system(work.title, assist),
                    WritePrompts.decliche(picked, WritePrompts.voiceTail(assist, null)),
                    whole = true, meter = AiMeter(AiFeature.CLICHE, workId))
                val found = WritePrompts.parseIssues(answer, paragraphs)
                    .map { it.copy(kind = SuggestKind.CLICHE.name, source = AiCliche.DOC) }
                    .filter { (it.paragraph to it.wrong) !in dismissed }
                _realtime.update { r ->
                    if (r.chapterId != chapterId) r
                    else r.copy(
                        issues = (r.issues.filter { it.kind != SuggestKind.CLICHE.name } + found).distinctBy { it.paragraph to it.wrong },
                        cliche = false,
                        clicheNote = if (found.isEmpty()) "AI 觉得标出的这几处不用改" else null,
                    )
                }
            } catch (e: CancellationException) {
                _realtime.update { r -> if (r.chapterId == chapterId) r.copy(cliche = false) else r }
                throw e
            } catch (e: Exception) {
                _realtime.update { r -> if (r.chapterId == chapterId) r.copy(cliche = false, clicheError = e.message ?: "请求失败") else r }
            }
        }
    }

    /** 收起去 AI 腔的提示（出错、不用改）。 */
    fun clearClicheNote() {
        _realtime.update { it.copy(clicheError = null, clicheNote = null) }
    }

    /** 作者点“改”采纳了一条去 AI 腔：记进采纳过的修改（那一句的前后），以后当例子学。 */
    fun acceptCliche(workId: String, issue: WriteIssue) {
        val before = AiCliche.sentence(issue.paragraph, issue.wrong)
        val after = before.replaceFirst(issue.wrong, issue.right)
        updateAssist(workId) { WritePrompts.remember(it, "去 AI 腔", before, after, System.currentTimeMillis()) }
    }

    // ---------- 在编辑器里写 ----------

    private val _inline = MutableStateFlow<InlineWrite?>(null)
    /** 在编辑器里正在写（或写完等作者采纳）的那一段。 */
    val inline: StateFlow<InlineWrite?> = _inline.asStateFlow()
    /** 正在写的请求：键是第几版（只写一版时是空）。准备资料时几版共用一个，发出去以后各版一个。 */
    private val inlineJobs = HashMap<Int?, Job>()
    /** 第几次让 AI 在编辑器里写：每次写只认自己这一次。主线程改，流式出字时 IO 线程读。 */
    @Volatile private var inlineRun = 0
    /** 各版这一次写的编号：只重写一版时，那一版旧的请求不能再改它。主线程改，IO 线程读（键里有空，不能用 ConcurrentHashMap）。 */
    private val inlineSlots: MutableMap<Int?, Int> = java.util.Collections.synchronizedMap(HashMap())
    private var inlineSlotSeq = 0

    /** 写之前算好、几版共用的东西：系统提示（和它稳定的开头）、光标前后、任务卡、写法要求、这一拍、范本、写正文的采样。 */
    private class InlinePrep(
        val system: String,
        val stable: String,
        val before: String,
        val after: String,
        val task: ProseTask,
        val voice: String,
        val beat: BeatTask?,
        val reference: ReferenceWritingMaterial?,
        val project: Boolean,
        val prose: ProseSampling,
        /** 本机收住的字数（见 [ProseCutoff]）；为空不收。 */
        val cap: Int? = null,
        /** 在章首写时上一章交接卡那一节（[WritePrompts.handoffSection]）；不在章首为空。 */
        val handoff: String = "",
    )

    /**
     * 从光标 [at] 处接着写：[text] 是编辑框里现在的全文。带设定包、细纲卡、写作规范和检查规则；
     * 写的字一段段显示在光标处，作者采纳才进正文。[variants] 为真时按 [WriteDirection] 的三个方向各写一版（并发，各自显示），作者挑一版采纳。
     */
    fun writeInline(workId: String, chapterId: String, text: String, at: Int, mode: InlineMode, instruction: String = "", referenceAnalysisId: String? = null, beat: Int? = null,
                    variants: Boolean = false) {
        if (!ready) {
            message("先在“我的 → AI 服务”里开启并填好服务商和密钥")
            return
        }
        cancelInline()
        // 这一次的编号：旧的那次被取消（停下的说明）、出错时，不能去改新的这一次。
        val run = ++inlineRun
        val cursor = at.coerceIn(0, text.length)
        val d = InlineWrite(workId, chapterId, cursor, text, mode, instruction, referenceAnalysisId = referenceAnalysisId, beat = beat,
            variants = if (variants) WriteDirection.entries.map { InlineVariant(it) } else emptyList())
        _inline.value = d
        startInline(run, d, if (variants) d.variants.indices.toList() else listOf(null))
    }

    /** 改第 [slot] 版（空是只写一版）：只认这一次、这一版最新的请求。 */
    private fun updateInline(run: Int, slot: Int?, token: Int, transform: (InlineVariant) -> InlineVariant) {
        if (run == inlineRun && inlineSlots[slot] == token) _inline.update { d -> d?.edit(slot, transform) }
    }

    /** 写 [slots] 这几版：先准备一次资料，再各版各发一个请求（并发）；一版出错不影响别的版。 */
    private fun startInline(run: Int, d: InlineWrite, slots: List<Int?>) {
        val tokens = slots.associateWith { ++inlineSlotSeq }
        inlineSlots.putAll(tokens)
        val head = d.base.substring(0, d.at)
        val prepJob = scope.launch {
            val prep = try {
                prepareInline(run, d)
            } catch (e: CancellationException) {
                slots.forEach { s -> updateInline(run, s, tokens.getValue(s)) { it.copy(loading = false) } }
                throw e
            } catch (e: Throwable) {
                val error = failure(e)
                slots.forEach { s -> updateInline(run, s, tokens.getValue(s)) { it.copy(loading = false, error = error) } }
                return@launch
            }
            if (run != inlineRun) return@launch
            slots.forEach { s ->
                if (inlineSlots[s] != tokens.getValue(s)) return@forEach
                inlineJobs[s] = scope.launch { writeVersion(run, s, tokens.getValue(s), d, head, prep) }
            }
        }
        slots.forEach { inlineJobs[it] = prepJob }
    }

    /** 几版共用的资料：作品、本章、细纲卡、规范、上一章结尾、文风范例、范本。章定稿了、节拍改过了就报错。 */
    private suspend fun prepareInline(run: Int, d: InlineWrite): InlinePrep {
        val workId = d.workId
        val chapterId = d.chapterId
        val text = d.base
        val work = withContext(Dispatchers.IO) { store.get(workId) } ?: throw IllegalStateException("作品不在了")
        val chapter = work.chapter(chapterId) ?: throw IllegalStateException("章节不在了")
        if (chapter.locked) throw IllegalStateException("这一章已定稿：要改先解锁并登记原因")
        val taskSnapshot = writingTask(workId, chapterId, d.instruction)
        val reference = d.referenceAnalysisId?.let { withContext(Dispatchers.IO) { ReferenceWriting.load(store, workId, chapterId, it) } }
        if (reference != null && run == inlineRun) _inline.update { w -> w?.copy(referenceFingerprint = reference.excerpt.fingerprint,
            referenceChapterLength = reference.excerpt.chapterLength) }
        val length = chapterLengthOf(workId, taskSnapshot)
        val kit = proseKit(workId, chapterId, text, taskSnapshot, length, reference != null)
        // 在章首写：带上一章的交接卡。编辑器里不为它另发请求：用存着的（作者改过的、没过期的），没有就本机从结尾抽。
        val handoff = if (text.substring(0, d.at).isBlank()) handoffView(workId, chapterId)?.card else null
        // 写某一拍：按现在细纲卡里的节拍算这一拍、前后两拍和篇幅；节拍改过、这一拍没了就不写。
        val beatTask = d.beat?.let { n ->
            val list = beats(kit.card)
            if (n !in 1..list.size) throw IllegalStateException("细纲卡的节拍改过了，没有第 $n 拍，重新选一拍")
            if (run == inlineRun) _inline.update { w -> w?.copy(beatTotal = list.size) }
            Beats.task(list, n, length)
        }
        val prose = proseOf(assistOf(workId))
        // 下面要扫一遍光标前的全文（估写到第几拍、数已写的字）：长章节里不放在主线程上算。
        return withContext(Dispatchers.Default) {
            val head = text.substring(0, d.at)
            // 光标前不够长：前面接上一章的结尾（截好的最后一段）。
            val withPrevious = head.length < WritePrompts.ENDING_MAX && kit.previous.isNotBlank()
            val previousLabel = if (kit.previousTentative) "（上一章结尾，未定稿，只接场面和语气）\n" else "（上一章结尾）\n"
            val before = (if (withPrevious) previousLabel + kit.previous + "\n（本章）\n" else "") + head.takeLast(INLINE_BEFORE)
            val after = text.substring(d.at).take(800)
            val scope = when (d.mode) {
                InlineMode.SCENE -> ProseScope.SCENE
                InlineMode.TO_END -> ProseScope.TO_END
                InlineMode.WORDS -> ProseScope.WORDS
                InlineMode.CUSTOM -> ProseScope.CUSTOM
                InlineMode.BEAT -> ProseScope.BEAT
            }
            // 写到本章结尾：作者没勾“已写”时，按正文估一估已经写到第几拍，剩下的才算这次要写的；都写了是拍数加一（见 [WritePrompts.taskCard]）。
            val from = if (d.mode != InlineMode.TO_END || kit.card.beatsDone.isNotEmpty()) null
                else beats(kit.card).let { list -> Beats.covered(list, head).takeIf { it > 0 }?.let { minOf(it + 1, list.size + 1) } }
            val task = ProseTask(
                kit.chapter, chapter.title, kit.card, scope, beat = beatTask?.beat?.index ?: from,
                length = when (d.mode) {
                    InlineMode.BEAT -> beatTask?.let(WritePrompts::beatLength).orEmpty()
                    // 写到本章结尾：只给剩下的字数（全章篇幅减去已写的），模型不用自己算。
                    InlineMode.TO_END -> WritePrompts.remaining(length, head)
                    InlineMode.WORDS -> WritePrompts.WORDS_BUDGET.card("这一段")
                    InlineMode.SCENE, InlineMode.CUSTOM -> ""
                },
                opening = head.isBlank(), previous = head.isBlank() && withPrevious, previousHook = kit.previousHook, instruction = d.instruction,
                seeds = kit.seeds,
            )
            // 本机收住：各按自己的篇幅；写下一场卡上不写数字，只在本机把关；按作者要求写的不收（作者可能就要长的）。
            val chapterBudget = ProseBudget.parse(length)
            val cap = when (d.mode) {
                InlineMode.BEAT -> beatTask?.let(WritePrompts::beatBudget)?.cutoff
                InlineMode.TO_END -> WritePrompts.remainingBudget(length, head)?.cutoff ?: chapterBudget?.let { WritePrompts.SCENE_BUDGET.cutoff }
                InlineMode.WORDS -> WritePrompts.WORDS_BUDGET.cutoff
                InlineMode.SCENE -> WritePrompts.SCENE_BUDGET.cutoff
                InlineMode.CUSTOM -> null
            }
            InlinePrep(kit.system, kit.stable, before, after, task, kit.tail, beatTask, reference, kit.project, prose, cap,
                if (head.isBlank()) WritePrompts.handoffSection(handoff, kit.previousHook) else "")
        }
    }

    /** 写一版：[slot] 是第几版（空是只写一版）。停下、出错只改这一版。 */
    private suspend fun writeVersion(run: Int, slot: Int?, token: Int, d: InlineWrite, head: String, prep: InlinePrep) {
        val direction = slot?.let { d.variants.getOrNull(it)?.direction }
        val reference = prep.reference
        // 收到的字攒在这里（每块都拼一个新字符串，长回答里是平方级的复制）。
        val written = StringBuilder()
        val meter = AiMeter(AiFeature.INLINE, d.workId)
        fun update(transform: (InlineVariant) -> InlineVariant) = updateInline(run, slot, token, transform)
        try {
            val prompt = withContext(Dispatchers.Default) {
                WritePrompts.continueAt(prep.before, prep.after, prep.task.copy(direction = direction), prep.voice, referenceText(reference), prep.handoff)
            }
            if (reference != null) withContext(Dispatchers.IO) { ReferenceWriting.ensureCurrent(store, d.workId, d.chapterId, reference) }
            // 长章节里每显示一次都要整章重排：流式的字最多每 [STREAM_REFRESH_MS] 毫秒更新一次显示。
            val tick = StreamTick()
            val cut = cutoff(prep.cap)
            var capped = false
            val answer = try {
                askWithPack(
                    "在编辑器里写" + (direction?.let { " · ${it.label}" } ?: ""), d.workId, prep.system, prompt,
                    maxTokens = inlineOutputTokenLimit(ai.currentConfig, prep.prose.thinking), meter = meter,
                    toolsUpTo = d.chapterId, phase = WritingPhase.CREATE, confirmedOnly = true,
                    requireTools = prep.project, prose = prep.prose, lean = true, stable = prep.stable,
                    onReset = {
                        written.setLength(0)
                        cut?.reset()
                        tick.reset()
                        update { it.copy(text = "") }
                    },
                ) { piece ->
                    cut?.feed(piece)
                    written.append(piece)
                    if (tick.due()) update { it.copy(text = joinAt(head, written.toString())) }
                }
            } catch (e: ProseCut) {
                // 写长了：在句末收住，请求已经断开；收住的这一段照常可以采纳。
                capped = true
                e.text
            }
            val truncated = !capped && answer.endsWith(TRUNCATED_NOTE)
            val note = when {
                capped -> cutNote(if (prep.beat != null) "这一拍" else "这次", WordCount.of(WritePrompts.cleanDraft(answer)))
                truncated -> "写到长度上限停了，可以采纳后再接着写"
                answer.endsWith(STOPPED_NOTE) -> "模型中途停了"
                else -> null
            }
            val clean = WritePrompts.cleanDraft(answer.removeSuffix(TRUNCATED_NOTE).removeSuffix(STOPPED_NOTE))
            // 一个字没写（多半是输出上限全用在思考上了）：不是“写了 0 字可以采纳”，是出错；花了的钱照样显示。
            if (clean.isBlank()) {
                update { it.copy(text = "", loading = false, note = null, error = emptyProse(truncated, prep.prose),
                    usage = meter.usage.takeIf { u -> !u.isEmpty }, cost = meter.cost) }
                return
            }
            if (reference != null) {
                verifyOffMain(clean, reference)
                withContext(Dispatchers.IO) { ReferenceWriting.ensureCurrent(store, d.workId, d.chapterId, reference) }
            }
            // 写成了：清掉之前兜底处理器标的“出了意外”（那时这一版其实还在写），不然写好的这一版采纳不了。
            update { it.copy(text = joinAt(head, clean), loading = false, note = note, error = null,
                referenceValidated = reference != null, usage = meter.usage, cost = meter.cost) }
            log(d.workId, d.chapterId, "在编辑器里写", (prep.beat?.let { "写第 ${it.beat.index} 拍：${it.beat.text}" } ?: d.mode.label) +
                (direction?.let { "（${it.label}）" } ?: "") + d.instruction.let { if (it.isBlank()) "" else "：$it" }, clean, meter)
        } catch (e: CancellationException) {
            // 停下：已经写出来的（可能还没显示出来）留着。
            val shownText = joinAt(head, written.toString())
            update { it.copy(text = shownText, loading = false, note = if (shownText.isEmpty()) null else "停下了", usage = meter.usage.takeIf { u -> !u.isEmpty }, cost = meter.cost) }
            throw e
        } catch (e: RejectedReferenceWriting) {
            written.setLength(0)
            update { it.copy(text = "", loading = false, error = e.message, usage = meter.usage.takeIf { u -> !u.isEmpty }, cost = meter.cost) }
        } catch (e: Throwable) {
            update { it.copy(loading = false, error = failure(e), usage = meter.usage.takeIf { u -> !u.isEmpty }, cost = meter.cost) }
        }
    }

    /** 取消正在写的各版（准备资料的、各版的请求）。 */
    private fun cancelInline() {
        inlineJobs.values.toSet().forEach { it.cancel() }
        inlineJobs.clear()
    }

    /**
     * 写的字接在光标处怎么接：光标前一段已经说完（句号、问号、引号收尾）、AI 又没换行，就另起一段；
     * 光标前是一段没写完的话，就接着写。
     */
    private fun joinAt(head: String, written: String): String {
        val w = written.trimEnd()
        if (w.isEmpty() || head.isEmpty() || head.endsWith("\n")) return w.trimStart('\n')
        val done = head.trimEnd().lastOrNull()?.let { it in "。！？…”」』）" } == true
        return if (done && !w.startsWith("\n")) "\n" + w else w
    }

    /** 停下：已经写出来的留着，作者可以采纳或撤回。出几个版本时几版一起停。 */
    fun stopInline() {
        cancelInline()
    }

    /** 撤回：AI 写的不要了（几个版本都不要）。 */
    fun discardInline() {
        cancelInline()
        _inline.value = null
    }

    /** 出几个版本时换看哪一版：正文里的浅色预览、采纳、重写都跟着换。 */
    fun selectInline(index: Int) {
        _inline.update { d -> d?.takeIf { index in it.variants.indices }?.copy(selected = index)?.synced() ?: d }
    }

    /** 重写：同样的位置、同样的要求再写一次。出几个版本时只重写选中的那一版，别的版留着。 */
    fun retryInline() {
        val d = _inline.value ?: return
        if (d.variants.isEmpty()) {
            writeInline(d.workId, d.chapterId, d.base, d.at, d.mode, d.instruction, d.referenceAnalysisId, d.beat)
            return
        }
        if (!ready) {
            message("先在“我的 → AI 服务”里开启并填好服务商和密钥")
            return
        }
        val slot = d.selected
        // 这一版的旧请求（准备资料时几版共用一个，那时别的版还要它，不取消）。
        inlineJobs.remove(slot)?.takeIf { job -> inlineJobs.values.none { it === job } }?.cancel()
        val restarted = d.edit(slot) { InlineVariant(it.direction) }
        _inline.value = restarted
        startInline(inlineRun, restarted, listOf(slot))
    }

    /**
     * 采纳：AI 写的（出几个版本时是选中的那一版）插进正文，存一版（采纳前的正文先存进历史），AI 写的字不算码字数。
     * 返回插好以后的全文和光标位置；正文已经变了、插不进去时返回空。
     */
    fun acceptInline(current: String): Pair<String, Int>? {
        val d = _inline.value ?: return null
        if (d.loading || d.error != null || d.text.isBlank() || (d.referenceAnalysisId != null && !d.referenceValidated)) return null
        if (current != d.base) return null
        if (d.referenceAnalysisId != null) {
            try {
                ReferenceWriting.ensureSnapshot(store, d.workId, d.chapterId, d.referenceAnalysisId,
                    d.referenceFingerprint ?: return null, d.referenceChapterLength ?: return null)
            } catch (e: Exception) {
                _inline.value = d.edit(d.slot) { it.copy(error = e.message ?: "范本来源已变化，请重新生成", referenceValidated = false) }
                return null
            }
        }
        val text = current.substring(0, d.at) + d.text + current.substring(d.at)
        // 别的版还在写：不要了，停下。
        cancelInline()
        _inline.value = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (current.isNotBlank()) store.snapshot(d.workId, d.chapterId, current)
                    store.saveText(d.workId, d.chapterId, text, count = false)
                    // 记下采纳的 AI 原稿（编辑器里写、逐拍写都走这里），收尾时和定稿比对学作者的改法。记不上不影响正文。
                    runCatching { store.recordAiText(d.workId, d.chapterId, d.text) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存失败：${e.message ?: "写入出错"}")
                return@launch
            }
            // 正文存好了才把这一拍记成“已写”；记不上只提示，不影响已经放进正文的字。
            val beat = d.beat ?: return@launch
            try {
                withContext(Dispatchers.IO) {
                    store.updateCard(d.workId, d.chapterId) { card ->
                        if (beats(card).size == d.beatTotal) card.withBeatDone(beat, true) else card
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("第 $beat 拍没记成已写：${e.message ?: "写入出错"}")
            }
        }
        return text to d.at + d.text.length
    }

    // ---------- 设定集 ----------

    /** 让 AI 从最近写的正文里整理人物，返回建议（作者勾选后才加进设定集）。 */
    suspend fun extractCharacters(workId: String): List<BibleProposal> {
        if (!ready) throw IllegalStateException("先在“我的 → AI 服务”里开启并填好服务商和密钥")
        val (title, text) = withContext(Dispatchers.IO) {
            val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
            // 从后往前取，最近写的优先，够 EXTRACT_CHARS 字为止。
            val parts = ArrayDeque<String>()
            var total = 0
            for (c in work.chapters.asReversed()) {
                val t = store.text(workId, c.id).trim()
                if (t.isEmpty()) continue
                val piece = "【${c.title}】\n$t"
                if (total + piece.length > EXTRACT_CHARS && parts.isNotEmpty()) break
                parts.addFirst(piece.take(EXTRACT_CHARS))
                total += piece.length
            }
            work.title to parts.joinToString("\n\n")
        }
        if (text.isBlank()) throw IllegalStateException("还没有正文可以整理")
        val assist = assistOf(workId)
        val names = withContext(Dispatchers.IO) { characterNames(workId) }
        val answer = ask("整理人物", workId, WritePrompts.system(title, assist), WritePrompts.extract(text, names), whole = true)
        return WritePrompts.parseProposals(answer, names)
    }

    /** 让 AI 从写作规范、称谓与语气文档里整理出检查规则，返回规则文本（作者看过、改过再存）。 */
    suspend fun draftRules(workId: String): String {
        if (!ready) throw IllegalStateException("先在“我的 → AI 服务”里开启并填好服务商和密钥")
        val (title, docs) = withContext(Dispatchers.IO) {
            val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
            val text = store.pack(workId).filter { it.kind == PackKind.STYLE || it.kind == PackKind.VOICE }
                .map { "【${it.title}】\n" + store.packText(workId, it.id).trim() }
                .filter { it.lines().size > 1 && it.substringAfter('\n').isNotBlank() }
                .joinToString("\n\n")
            work.title to text.take(RULE_SOURCE_CHARS)
        }
        if (docs.isBlank()) throw IllegalStateException("设定包里还没有写作规范或称谓与语气文档")
        val answer = ask("整理检查规则", workId, WritePrompts.system(title, assistOf(workId)), WritePrompts.rules(docs), whole = true)
        return WritePrompts.cleanRules(answer)
    }

    // ---------- 设定文档：起草、按要求改、精简 ----------

    /** 写一份设定文档时带给 AI 的资料（[docMaterial]）。 */
    internal class DocMaterial(
        val doc: com.xycs.lingyuereader.data.PackDoc,
        val system: String,
        val sameKind: String,
        val plan: String,
        /** 人物档案里的人名（精简后核对专名用）。 */
        val names: List<String>,
    )

    /**
     * 起草、改一份设定文档要带的资料：作品信息；按知识库上限挑的常用设定（和审稿、整理同一个预算，见 [PackKnowledge]），
     * 不含这份文档自己；同类的其余文档（知识库里没整份放进去的，按 [DOC_SAME_KIND_CHARS] 截）；规划树和已写章节的摘要。
     * 设定是全书范围的，不按章防剧透；正文全文一概不带。[related] 为假时（精简）只要作品信息。
     */
    private suspend fun docMaterial(workId: String, docId: String, related: Boolean): DocMaterial {
        val budget = if (localModel) LOCAL_BRIEF_LIMIT else knowledgeBudget(workId)
        return withContext(Dispatchers.IO) {
            val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
            val raw = store.packSources(workId).raw
            val doc = raw.firstOrNull { it.first.id == docId }?.first ?: throw IllegalStateException("设定文档不在了")
            val names = raw.filter { it.first.kind == PackKind.CHARACTER }.flatMap { WritePrompts.characterNames(it.second) }.distinct()
            if (!related) return@withContext DocMaterial(doc, WritePrompts.packSystem(work.title, work.synopsis, ""), "", "", names)
            val others = raw.filter { it.first.id != docId }
            val knowledge = PackKnowledge.build(others, budget)
            val inKnowledge = (knowledge.instructions + knowledge.knowledge).map { it.id }.toSet()
            val sameKind = StringBuilder()
            others.filter { it.first.kind == doc.kind && it.first.id !in inKnowledge && it.second.isNotBlank() }.forEach { (d, t) ->
                val left = DOC_SAME_KIND_CHARS - sameKind.length
                if (left <= 0) return@forEach
                val piece = "【${d.title}】\n${t.trim()}"
                sameKind.append(if (piece.length > left) piece.take(left) + "……（后面省略）" else piece).append("\n\n")
            }
            DocMaterial(doc, WritePrompts.packSystem(work.title, work.synopsis, knowledge.prefix), sameKind.toString().trim(), planDigest(work), names)
        }
    }

    /**
     * 规划树和已写章节的摘要：按卷列每一章的章名、写了多少，跟着本章摘要（没有摘要用细纲卡里“发生了什么”）。
     * 只取细纲卡，不读正文；超过 [DOC_PLAN_CHARS] 时后面的章只列章名。
     */
    private fun planDigest(work: Work): String = buildString {
        work.volumes.forEach { v ->
            if (work.volumes.size > 1) append("【").append(v.title).append("】\n")
            v.chapters.forEach { c ->
                append("- ").append(c.title).append(if (c.words > 0) "（已写 ${c.words} 字）" else "（未写）")
                if (length < DOC_PLAN_CHARS) {
                    val card = store.card(work.id, c.id)
                    val gist = card.summary.ifBlank { card.facts }.replace('\n', ' ').trim()
                    if (gist.isNotEmpty()) append("：").append(gist.take(DOC_PLAN_LINE))
                }
                append('\n')
            }
        }
    }.trim()

    /** 设定文档三种请求的名字（用量记在“设定文档”，见 [featureOf]）。 */
    private fun docLabel(kind: DocAiKind) = when (kind) {
        DocAiKind.DRAFT -> "起草设定"
        DocAiKind.REVISE -> "改设定"
        DocAiKind.CONDENSE -> "精简设定"
    }

    /**
     * 发一次设定文档的请求，结果先清理、过格式检查（[PackDocAi.problem]），不合格的抛出原因，界面上如实报、不写入。
     * 不带温度；能开关思考的官方 V4 上关掉思考（和整理、摘要一样：要完整的一份文档，思考会吃掉输出上限）。
     */
    private suspend fun askDoc(kind: DocAiKind, workId: String, system: String, prompt: String, request: String, onText: (String) -> Unit): String {
        if (!ready) throw IllegalStateException("先在“我的 → AI 服务”里开启并填好服务商和密钥")
        val label = docLabel(kind)
        val meter = AiMeter(featureOf(label), workId)
        val answer = PackDocAi.clean(ask(label, workId, system, prompt, whole = true, meter = meter, noThinking = true, onText = onText))
        PackDocAi.problem(answer)?.let { throw AiException(it) }
        log(workId, "", label, request, answer, meter)
        return answer
    }

    /** 起草一份设定文档（新建时、空文档）：返回全文，作者点“用这个”才写入。 */
    suspend fun draftDoc(workId: String, docId: String, request: String, onText: (String) -> Unit = {}): String {
        val m = docMaterial(workId, docId, related = true)
        val current = withContext(Dispatchers.IO) { store.packText(workId, docId) }.takeUnless { PackDocAi.isBlank(it, m.doc.kind) }.orEmpty()
        val prompt = WritePrompts.packDraft(m.doc.kind, m.doc.title, request, WritePrompts.packFormat(m.doc.kind, PackImport.template(m.doc.kind)), m.sameKind, m.plan, current)
        return askDoc(DocAiKind.DRAFT, workId, m.system, prompt, request, onText)
    }

    /**
     * 按要求改一份设定文档：[text] 是编辑器里现在的全文，[selection] 不为空时只改这一段。返回改好的全文（只改一段时把这一段换掉）。
     */
    suspend fun reviseDoc(workId: String, docId: String, text: String, request: String, selection: IntRange? = null, onText: (String) -> Unit = {}): String {
        val m = docMaterial(workId, docId, related = true)
        val part = selection?.takeIf { !it.isEmpty() && it.first >= 0 && it.last < text.length }
        val prompt = WritePrompts.packRevise(m.doc.kind, m.doc.title, text, request, part?.let { text.substring(it) })
        val answer = askDoc(DocAiKind.REVISE, workId, m.system, prompt, request, onText)
        return if (part == null) answer else text.replaceRange(part, answer.trim())
    }

    /** 精简结果：新稿，和核对出来新稿里找不到的专名、数字。 */
    data class Condensed(val text: String, val missing: List<String>)

    /** 精简一份设定文档到约 [target] 字，精简后在本机核对专名、数字（[PackDocAi.missing]）。 */
    suspend fun condenseDoc(workId: String, docId: String, text: String, target: Int, onText: (String) -> Unit = {}): Condensed {
        val m = docMaterial(workId, docId, related = false)
        val keep = PackDocAi.keyTerms(text, m.names).take(PackDocAi.KEEP_MAX)
        val prompt = WritePrompts.packCondense(m.doc.kind, m.doc.title, text, target, keep)
        val answer = askDoc(DocAiKind.CONDENSE, workId, m.system, prompt, "精简到约 $target 字", onText)
        return Condensed(answer, PackDocAi.missing(text, answer, m.names))
    }

    private fun characterDocs(workId: String) = store.pack(workId).filter { it.kind == PackKind.CHARACTER }

    private fun characterNames(workId: String): List<String> =
        characterDocs(workId).flatMap { WritePrompts.characterNames(store.packText(workId, it.id)) }.distinct()

    /**
     * 写这一章要带给 AI 的资料：本章资料（按章挑的设定）加细纲卡和上一章的钩子。[upTo] 为真时章目录只列到这一章（查阅工具也只能读到这一章）。
     * [task] 是调用方刚编好的本章任务（不带要求、篇幅的那份）：有就直接用，不再编一次。
     */
    private suspend fun chapterContext(workId: String, chapterId: String, text: String, style: Boolean = false, upTo: Boolean = false,
                                       task: ChapterWritingTask? = null, refs: Boolean = false): String? {
        val work = store.get(workId) ?: return null
        val project = task ?: writingTask(workId, chapterId)
        if (project?.project == true) return if (!refs) project.render() else store.reviewTask(workId, chapterId, project).let { t ->
            // 事实关：附上这一章写到的人和物最早写定的样子（[FactRecall]，带来源编号）。
            store.factRecall(workId, chapterId, text, confirmedOnly = true)?.let { t.copy(context = listOf(t.context, it).filter { c -> c.isNotBlank() }.joinToString("\n\n")) } ?: t
        }.render()
        val chapters = work.chapters
        val i = chapters.indexOfFirst { it.id == chapterId }
        val prev = chapters.getOrNull(i - 1)
        val card = WritePrompts.card(store.plannedCard(workId, chapterId).card, prev?.title, prev?.let { store.plannedCard(workId, it.id).card })
        // 能查设定包的模型：设定包整份在前面，这里只给本章提示（细纲原文、察觉、伏笔、前情、章目录）；
        // 本机模型：按章挑选的资料。
        // [refs]：事实关用，账本每条带来源编号，审读意见引账本时本机能核对。
        val brief = if (canUsePack) store.chapterHints(workId, chapterId, text, upTo, refs = refs)
            else store.brief(workId, chapterId, text, if (localModel) LOCAL_BRIEF_LIMIT else null, style)?.render(refs = refs)
        return listOfNotNull(brief, card).filter { it.isNotBlank() }.joinToString("\n\n").ifEmpty { null }
    }

    // ---------- 发请求 ----------

    private val _lastRequest = MutableStateFlow<SentRequest?>(null)
    /** 最近一次发给 AI 的内容（系统提示和请求），作者可以看看到底发了什么。 */
    val lastRequest: StateFlow<SentRequest?> = _lastRequest.asStateFlow()

    /**
     * 发请求，并记下发了什么；用量按 [meter] 记（算在哪个功能、哪部作品上），发完（停下、出错也是）把用量写进“最近一次发给 AI 的内容”。
     */
    private suspend fun ask(
        label: String,
        workId: String,
        system: String,
        prompt: String,
        whole: Boolean = false,
        meter: AiMeter = AiMeter(featureOf(label), workId),
        /** 写正文的采样（[proseOf]）：只有写正文、改正文的请求才传，别的都空着。 */
        prose: ProseSampling? = null,
        /** 关掉思考（见 [quiet]）：整理、摘要这类要完整 JSON 或一段短答的请求。 */
        noThinking: Boolean = false,
        onText: (String) -> Unit = {},
    ): String {
        val sent = SentRequest(label, system, prompt, System.currentTimeMillis())
        _lastRequest.value = sent
        checkFits(system, prompt, emptyList())
        try {
            return withContext(meter) { proseErrors(prose) { ai.ask(system, prompt, whole, prose ?: quiet(noThinking), onText) } }
        } finally {
            noteUsage(sent.id, meter)
        }
    }

    /** 作品设的写正文采样：“写正文的温度”和“写正文时先思考”。 */
    private fun proseOf(assist: WorkAssist) = ProseSampling(assist.temperature, assist.thinking)

    /**
     * 整理、摘要这类请求的采样：不带温度，只在能开关思考的官方 V4 上写 `thinking: disabled`（[AiWire.switchableThinking]，别的模型什么都不写）。
     * 它们只是从正文里摘事实、写一段概括，用不着先想；V4 默认开着思考，思考的 token 也算进上限，整理那 5120 的上限
     * 会被思考吃光，作者看到的是“回答太长”。审稿不关：要判断前后矛盾，思考有用，而且审稿不设上限，吃不光。
     * 这里不当成写正文的请求：没写出东西时照原来的报错，不说“没写出正文”。
     */
    private fun quiet(on: Boolean): ProseSampling? = if (on) ProseSampling(temperature = null, thinking = false) else null

    /** 写正文没写出正文时的报错（见 [emptyProseMessage]）：只有开着思考、模型又能关思考时，才建议去关。 */
    private fun emptyProse(truncated: Boolean, prose: ProseSampling): String =
        emptyProseMessage(truncated, prose.thinking && AiWire.switchableThinking(ai.currentConfig))

    /**
     * 写正文的请求（[prose] 不为空）一个字没写就结束了：换成说清楚原因的报错。到了输出上限、一个字没有（要完整结果的整章、改稿）
     * 是上限全用在思考上了；正常结束却没有字是没写出来。别的请求、别的错误照原样抛出。
     */
    private suspend fun <T> proseErrors(prose: ProseSampling?, block: suspend () -> T): T = try {
        block()
    } catch (e: AiTruncatedException) {
        if (prose == null || !e.empty) throw e
        throw AiException(emptyProse(true, prose))
    } catch (e: AiEmptyAnswerException) {
        if (prose == null) throw e
        throw AiException(emptyProse(false, prose))
    }

    /** 把这次的用量写进“最近一次发给 AI 的内容”（还是这一次的话）。 */
    private fun noteUsage(id: String, meter: AiMeter) {
        if (meter.usage.isEmpty) return
        _lastRequest.update { r -> if (r?.id == id) r.copy(usage = meter.usage, cost = meter.cost) else r }
    }

    /** 请求的名字对应的功能（按功能累计用量）。 */
    private fun featureOf(label: String): AiFeature = when (label) {
        "写作建议" -> AiFeature.SUGGEST
        "去 AI 腔" -> AiFeature.CLICHE
        "在编辑器里写" -> AiFeature.INLINE
        "写本章", "接着写" -> AiFeature.DRAFT
        "事实关", "写法关", "AI 腔审读" -> AiFeature.REVIEW
        "整理本章", "从改稿学", "整理交接", "整理前情" -> AiFeature.SYNC
        "重写这段" -> AiFeature.DRAFT
        "拟细纲", "章节摘要", "拆节拍", "给走向" -> AiFeature.PLAN
        "整理人物", "整理检查规则" -> AiFeature.PACK
        "起草设定", "改设定", "精简设定" -> AiFeature.SETTING
        else -> AiFeature.OTHER
    }

    /** 知识库最多整份放多少字：作品里设了按设的，没设按模型的上下文算。 */
    private suspend fun knowledgeBudget(workId: String): Int {
        val set = assistOf(workId).knowledgeLimit
        val c = ai.currentConfig
        return if (set > 0) set else PackKnowledge.budget(c.contextTokens, c.protocol == AiProtocol.ANTHROPIC)
    }

    private val _lookup = MutableStateFlow<String?>(null)
    /** AI 正在查什么（“读《第一卷细纲》 › 细纲”“搜「渡口」”）：界面上显示，查完清空。 */
    val lookup: StateFlow<String?> = _lookup.asStateFlow()

    /** 能用设定包工具的模型（联网的服务商）；本机模型上下文小、不能用工具，走按章挑选的资料。 */
    private val canUsePack: Boolean get() = !localModel

    /**
     * 带设定包的请求：作者的工作说明和知识库放在系统提示最前面（文档不改就每次一样，服务商能按相同开头缓存），
     * 后面是这次的规矩 [rest]（作品、文风、本章提示、细纲卡）；AI 可以用工具读按需的文档、搜关键词、读某一章正文。
     * AI 决定去查时调 [onReset]：之前流出来的话不是回答，清掉。[useTools] 为假时不给工具，一次请求就答。
     */
    private suspend fun askWithPack(
        label: String,
        workId: String,
        rest: String,
        prompt: String,
        whole: Boolean = false,
        maxTokens: Int? = null,
        useTools: Boolean = true,
        maxRounds: Int = 6,
        toolsUpTo: String? = null,
        phase: WritingPhase? = null,
        confirmedOnly: Boolean = false,
        /** Project tasks must not silently continue without access to the confirmed source documents. */
        requireTools: Boolean = false,
        stable: String? = null,
        meter: AiMeter = AiMeter(featureOf(label), workId),
        /**
         * 写正文：[rest] 已经是完整的系统提示（[WritePrompts.proseSystem]），不再在前面放整份设定包，
         * 只在后面接一两句查阅说明和能查的资料清单；[stable] 是它每次一样的开头（缓存边界）。
         */
        lean: Boolean = false,
        /** [lean] 时接在系统提示后面的查阅说明；为空用写正文的那份（[WritePrompts.proseToolGuide]）。审读用自己的（带来源编号）。 */
        guide: String? = null,
        /** 模型不支持工具、这次没带工具就答了（只有 [requireTools] 为假时会发生）。 */
        onToolsDropped: () -> Unit = {},
        /**
         * 写正文的采样（[proseOf]：温度、写正文时先思考）。只有写正文、改正文的请求传它：编辑器里接着写、写本章、项目包的创作、
         * 润色扩写这类改稿；审稿、修订、拟细纲、拆节拍、整理、写作建议、去 AI 腔都不传（空是服务商默认）。
         */
        prose: ProseSampling? = null,
        /** 关掉思考（见 [quiet]）。 */
        noThinking: Boolean = false,
        onReset: () -> Unit = {},
        onText: (String) -> Unit = {},
    ): String {
        if (!canUsePack) {
            if (requireTools) throw AiException("本次项目任务需要设定包查阅工具；本机模型无法完成，请选支持工具调用的模型")
            return ask(label, workId, rest, prompt, whole, meter, prose, noThinking, onText)
        }
        val budget = knowledgeBudget(workId)
        val stage = phase ?: when (label) {
            "写本章", "接着写", "在编辑器里写", "续写" -> WritingPhase.CREATE
            "事实关", "写法关", "写作建议" -> WritingPhase.REVIEW
            "整理本章" -> WritingPhase.SYNC
            "润色", "扩写", "缩写", "按要求改" -> WritingPhase.REVISE
            else -> WritingPhase.ASSIST
        }
        val (prefix, tools) = withContext(Dispatchers.IO) {
            val tools = store.packTools(workId, toolsUpTo, phase = stage, confirmedOnly = confirmedOnly)
            if (lean) "" to tools else store.aiPack(workId, budget, stage).prefix to tools
        }
        // [lean]：查阅说明和资料清单每次一样，紧跟在稳定的开头（[stable]）后面，缓存边界也跟着往后挪；按章挑的资料放在最后。
        val toolGuide = if (lean && useTools) guide ?: WritePrompts.proseToolGuide(proseCatalog(workId)) else null
        val head = if (lean) stable?.trim()?.takeIf { it.isNotEmpty() && rest.trim().startsWith(it) } else null
        val system = when {
            !lean -> prefix + "\n\n=== 这次的工作 ===\n" + rest.trim() + if (useTools) "\n\n" + WritePrompts.TOOL_GUIDE else ""
            toolGuide == null -> rest.trim()
            head != null -> head + "\n\n" + toolGuide + rest.trim().substring(head.length)
            else -> rest.trim() + "\n\n" + toolGuide
        }
        val leanPrefix = if (head != null && toolGuide != null) head.length + 2 + toolGuide.length else stableLength(system, stable)
        val sent = SentRequest(label, system, prompt, System.currentTimeMillis())
        _lastRequest.value = sent
        checkFits(system, prompt, if (useTools) PackTools.TOOLS else emptyList())
        try {
            // 工具多轮的几次请求都加在这一个计量器上。
            return withContext(meter) { proseErrors(prose) { ai.converse(
                system, prompt, if (useTools) PackTools.TOOLS else emptyList(),
                run = { call ->
                    val out = withContext(Dispatchers.IO) { tools.run(call) }
                    _lookup.value = tools.lookups.lastOrNull()
                    _lastRequest.update { it?.copy(lookups = tools.lookups.toList()) }
                    out
                },
                // 写正文：稳定的开头是身份、作者的说明和写作规范（[stable]），连同后面的查阅说明；别的请求是整份设定包。
                cachePrefix = if (lean) leanPrefix else prefix.length,
                // 系统提示里知识库之后还有一段稳定的文字时（[stable]），Anthropic 上在它后面再标一处缓存。
                cacheExtra = if (lean) 0 else stable?.let { s -> system.indexOf(s).takeIf { it >= 0 }?.plus(s.length) } ?: 0,
                whole = whole,
                maxTokens = maxTokens,
                maxRounds = maxRounds,
                requireTools = requireTools,
                onToolsDropped = onToolsDropped,
                onLookup = { onReset() },
                prose = prose ?: quiet(noThinking),
                onText = onText,
            ) } }
        } finally {
            _lookup.value = null
            noteUsage(sent.id, meter)
        }
    }

    /**
     * 发之前先估一估：这次要发的（系统提示、请求、工具说明，按真发的请求体估）超过模型的上下文（[AiConfig.contextTokens]，
     * DeepSeek 按 128K）就不发，白发只会被服务商退回来，还可能照样计费。按真发的请求体估（[AiRequestBudget]）。
     * 自定义服务商不知道模型多大、本机模型另有截断，不拦。看发给 AI 的内容仍能看到这次要发什么。
     */
    private fun checkFits(system: String, prompt: String, tools: List<AiTool>) {
        val config = ai.currentConfig
        if (config.onDevice || config.preset == AiPresets.CUSTOM) return
        val preview = AiRequestBudget.preview(config, system, prompt, tools, maxTokens = null, workflow = false)
        if (preview.inputTokens > preview.planningTokens) throw AiException(
            "资料太多，超过模型上限：这次要发约 ${AiPricing.tokens(preview.inputTokens)} token（${system.length + prompt.length} 字），" +
                "${config.providerLabel} 按 ${AiPricing.tokens(preview.planningTokens.toLong())} token 算。没有发送；请减少常驻资料或缩小范围")
    }

    /** 系统提示开头那段稳定的文字有多长（[stable] 不是它的开头时为 0，不标缓存）。 */
    private fun stableLength(system: String, stable: String?): Int =
        stable?.trim()?.takeIf { it.isNotEmpty() && system.startsWith(it) }?.length ?: 0

    /** 写正文时能用工具查的资料（文档名）。 */
    private suspend fun proseCatalog(workId: String): List<String> = withContext(Dispatchers.IO) {
        ProsePack.catalog(store.packSources(workId).raw)
    }

    // ---------- 写正文共用的资料 ----------

    /**
     * 编辑器里写正文的几种写法共用的：系统提示（[WritePrompts.proseSystem]）
     * 和它稳定的开头、上一章结尾（截好的）、上一章的钩子、写法要求（[WritePrompts.proseTail]）、第几章、细纲卡、全章篇幅。
     */
    private class ProseKit(
        val system: String,
        val stable: String,
        val previous: String,
        val previousHook: String,
        val tail: String,
        val chapter: Int?,
        val card: ChapterCard,
        val length: String,
        val project: Boolean,
        /** 这一章可以埋的伏笔（任务卡里列出，只点到为止）。 */
        val seeds: List<String> = emptyList(),
        /** 本章用得上的资料（写正文的说法已经在 [system] 里）；审读用同一份，换成核对的说法。 */
        val brief: ChapterBrief? = null,
        /** [previous] 是项目包里还没定稿的上一章结尾：请求里写明只接场面和语气。 */
        val previousTentative: Boolean = false,
    )

    /**
     * 写正文时随系统提示带上的设定资料：作者的说明（[author]）、写作规范与检查规则（[normPieces] 连起来是 [norms]）、
     * 按章挑的本章资料（[brief]，拼成 [material]）。[proseKit] 和设定包页的“AI 每次带多少”（[packBudget]）都从这里取，数字和真正发出去的对得上。
     */
    internal class ProseMaterial(
        val author: String,
        val normPieces: List<Pair<String, String>>,
        val brief: ChapterBrief?,
        val briefLimit: Int,
    ) {
        val norms: String = ProsePack.tidy(ProseLengths.strip(normPieces.joinToString("\n\n") { it.second }))
        val material: String = brief?.render(prose = true, waitingMax = ChapterBrief.WAITING).orEmpty()
    }

    /** 读盘、挑资料，在调用方的线程上做（[proseKit] 已在 IO 线程）。 */
    /** 写正文时本章资料的上限：作品设的本章资料上限的一半（本机模型另有上限）。 */
    private fun proseBriefLimit(assist: WorkAssist): Int =
        if (localModel) LOCAL_BRIEF_LIMIT else (assist.briefLimit / 2).coerceIn(PROSE_BRIEF_MIN, PROSE_BRIEF_MAX)

    private fun proseMaterial(workId: String, chapterId: String, text: String, assist: WorkAssist, project: Boolean, phase: WritingPhase): ProseMaterial {
        val limit = proseBriefLimit(assist)
        val brief = store.brief(workId, chapterId, text, limit, confirmedOnly = project, prose = true, proseStyle = proseStyleLimit())
        // 作者的写作规范、称谓与语气、检查规则：只放这一份，去掉整章字数（篇幅只在任务卡里说）。
        return ProseMaterial(ProsePack.instructions(store.packSources(workId).raw, phase), writingRulePieces(workId, chapterId, text), brief, limit)
    }

    /** 上一次算的“AI 每次带多少”和它的输入：设定包版本、章、上限都没变就直接用（设定包几十万字时挑一次资料要几百毫秒）。 */
    @Volatile private var budgetMemo: Pair<List<Any?>, PackBudget>? = null

    /**
     * 设定包页顶上“AI 每次带多少”：按作者最近写的那一章（作品页“继续写”的那章）算写正文时带上的资料，
     * 用和 [proseKit] 同一份 [proseMaterial]；知识库用审稿、整理时的同一份 [aiPack] 和上限。在后台线程算，
     * 结果按设定包版本、章和正文的修改时间、两个上限、服务商记住，设定包一改就重算。
     */
    suspend fun packBudget(workId: String): PackBudget {
        val assist = assistOf(workId)
        val knowledgeLimit = knowledgeBudget(workId)
        return withContext(Dispatchers.Default) {
            val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
            // 最近写的一章；同一毫秒存的（快手机上连着存两章就会撞上）按书里靠后的那章算，不看列表先后碰运气。
            val chapter = work.chapters.withIndex().maxWithOrNull(compareBy({ it.value.updatedAt }, { it.index }))?.value
            val sources = store.packSources(workId)
            val key = listOf(workId, sources.version, chapter?.id, chapter?.updatedAt, chapter?.words, assist.briefLimit, knowledgeLimit, localModel)
            budgetMemo?.takeIf { it.first == key }?.let { return@withContext it.second }
            val m = chapter?.let { proseMaterial(workId, it.id, store.text(workId, it.id), assist, sources.project, WritingPhase.CREATE) }
            val docs = sources.raw.map { it.first }
            val pieces = m?.normPieces.orEmpty().map { (id, text) ->
                if (id == "style") PackBudgets.splitStyle(text, docs) else listOf(PackKind.RULES to text)
            }
            val author = m?.author ?: ProsePack.instructions(sources.raw, WritingPhase.CREATE)
            val budget = PackBudgets.build(
                chapter?.title, author, m?.norms.orEmpty(), pieces, m?.brief, m?.material.orEmpty(),
                m?.briefLimit ?: if (localModel) LOCAL_BRIEF_LIMIT else (assist.briefLimit / 2).coerceIn(PROSE_BRIEF_MIN, PROSE_BRIEF_MAX),
                assist.briefLimit, store.aiPack(workId, knowledgeLimit), sources.raw,
            )
            budgetMemo = key to budget
            budget
        }
    }

    /**
     * 算 [ProseKit]：[text] 是这一章现在的正文（挑本章资料、出场人物用），[task] 是 [writingTask] 的结果（项目包作品的
     * 上一章只认定稿），[length] 是全章篇幅，[reference] 为真时这次照范本写；[phase] 是创作还是修订（带哪一阶段的作者提示词）。
     * 本章资料不带后文（[brief] 的 `prose`），上限是作品设的本章资料上限的一半：其余的让模型需要时自己查。
     */
    private suspend fun proseKit(workId: String, chapterId: String, text: String, task: ChapterWritingTask?, length: String, reference: Boolean,
                                 phase: WritingPhase = WritingPhase.CREATE): ProseKit {
        val assist = assistOf(workId)
        val samples = samplesFor(workId, chapterId, scene = true)
        return withContext(Dispatchers.IO) {
            val work = store.get(workId) ?: throw IllegalStateException("作品不在了")
            val i = work.chapters.indexOfFirst { it.id == chapterId }
            val prior = work.chapters.getOrNull(i - 1)
            val project = task?.project == true
            // 项目包：上一章定稿了带定稿正文；没定稿带它现在的结尾（本章任务里已经截好），标明未定稿。
            val tentative = project && task!!.previous.isBlank() && task.previousDraft.isNotBlank()
            val previous = WritePrompts.ending(if (project) task!!.previous.ifBlank { task.previousDraft } else prior?.let { store.text(workId, it.id) }.orEmpty())
            val previousHook = prior?.let { store.plannedCard(workId, it.id).card.hook }.orEmpty()
            val card = store.plannedCard(workId, chapterId).card
            val m = proseMaterial(workId, chapterId, text, assist, project, phase)
            val brief = m.brief
            val stable = WritePrompts.proseSystem(work.title, assist, m.author, m.norms, "")
            val system = WritePrompts.proseSystem(work.title, assist, m.author, m.norms, m.material) +
                (if (reference) "\n\n" + ReferenceWriting.SYSTEM_RULE else "")
            ProseKit(system, stable, previous, previousHook, WritePrompts.proseTail(assist, samples, m.norms + "\n" + m.author),
                task?.chapter ?: store.chapterNo(work, chapterId), card, length, project, brief?.seeds().orEmpty(), brief, tentative)
        }
    }

    /**
     * 照范本写的核验（有没有成段抄范本）：要把范本按窗口建集合、把正文逐位置比一遍，一章几万个小字符串，
     * 逐拍写时每拍对累计的全文再做一遍。不放在主线程上。
     */
    private suspend fun verifyOffMain(prose: String, reference: ReferenceWritingMaterial) =
        withContext(Dispatchers.Default) { ReferenceWriting.verifyProse(prose, reference) }

    /** 本机收住用的计数器（[cap] 为空不收）：服务商、客户端追加的说明不算正文。 */
    private fun cutoff(cap: Int?): ProseCutoff? = cap?.takeIf { it > 0 }?.let { ProseCutoff(it, CUT_IGNORE) }

    /** 收住以后给作者看的一句：“这一拍写长了，在 1300 字处收住了”。 */
    private fun cutNote(what: String, words: Int) = "${what}写长了，在 $words 字处收住了"

    /**
     * 写正文用的全章篇幅：本章任务里有就用它（项目包、作者的说明、细纲、检查规则都在里面找过），没有才只看检查规则。
     * 以前只有项目章用本章任务的篇幅，普通作品把“每章3000-4000字”写在说明里时，拆节拍和编辑器里写都拿不到全章目标。
     */
    private suspend fun chapterLengthOf(workId: String, task: ChapterWritingTask?): String =
        task?.targetLength?.takeIf { it.isNotBlank() && (task.project || ProseBudget.parse(it) != null) }
            ?: withContext(Dispatchers.IO) { lengthOf(workId) }

    /** 范本的要求（接在写法要求前面）；没有范本为空。 */
    private fun referenceText(reference: ReferenceWritingMaterial?): String = reference?.let { ReferenceWriting.prompt(it) }.orEmpty()

    /** 逐拍写某一拍的任务。 */
    private fun beatTask(kit: ProseKit, title: String, beat: BeatTask, instruction: String) = ProseTask(
        kit.chapter, title, kit.card, ProseScope.BEAT, beat = beat.beat.index, length = WritePrompts.beatLength(beat),
        previousHook = kit.previousHook, instruction = instruction, seeds = kit.seeds, hard = kit.brief?.hardFacts().orEmpty(),
    )

    // ---------- 文风范例 ----------

    /**
     * 写 [chapterId] 时带的文风范例（[chapterId] 为空时按“写下一章”挑，设置页预览用）。本机模型只带三分之一。
     * 挑选结果按来源章（id、字数、修改时间、状态）和设置缓存在作品目录里：定稿章没变就不重读正文、不重挑。
     * [scene] 为真时（写正文）避开和这一章细纲、节拍高度重合的段，也不挑上一章结尾里已经带了的段。
     */
    suspend fun stylePick(workId: String, chapterId: String?, local: Boolean = localModel, scene: Boolean = false): SamplePick {
        val assist = assistOf(workId)
        val limit = if (local) StyleSamples.localLimit(assist.sampleLimit) else assist.sampleLimit
        if (limit <= 0) return SamplePick(emptyList())
        return withContext(Dispatchers.IO) { store.stylePick(workId, chapterId, assist, limit, scene) }
    }

    /** 接在请求最后的文风范例；没有、挑的时候出错（读不出正文）都不带，不耽误请求。 */
    private suspend fun samplesFor(workId: String, chapterId: String, scene: Boolean = false): String? = try {
        StyleSamples.render(stylePick(workId, chapterId, scene = scene).samples)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** “换一段”：这一类往后挪一段。 */
    fun shiftSample(workId: String, kind: String) =
        updateAssist(workId) { a -> a.copy(sampleShift = a.sampleShift + (kind to (a.sampleShift[kind] ?: 0) + 1)) }

    /** “不用这段”：记住，以后不再挑它。 */
    fun skipSample(workId: String, key: String) =
        updateAssist(workId) { a -> a.copy(sampleSkip = (a.sampleSkip + key).distinct()) }

    /** 不用的段、换过的段都恢复。 */
    fun resetSamples(workId: String) = updateAssist(workId) { it.copy(sampleSkip = emptyList(), sampleShift = emptyMap()) }

    /** 这部作品现在给 AI 的设定包（看“本章资料”用）；本机模型不用这一套，返回空。 */
    suspend fun aiPack(workId: String): AiPack? {
        if (!canUsePack) return null
        val budget = knowledgeBudget(workId)
        return withContext(Dispatchers.IO) { store.aiPack(workId, budget) }
    }

    /** 记一条写作 AI 的结果（灵感、点评、写本章）。 */
    private suspend fun log(workId: String, chapterId: String, kind: String, ask: String, text: String, meter: AiMeter? = null) {
        if (text.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching {
                val title = store.get(workId)?.chapter(chapterId)?.title.orEmpty()
                val usage = meter?.usage?.takeIf { !it.isEmpty }
                store.addAiLog(workId, WriteRecord(java.util.UUID.randomUUID().toString(), System.currentTimeMillis(), chapterId, title, kind, ask, text, usage = usage, cost = usage?.let { meter.cost }))
            }
        }
        _logChanged.value = _logChanged.value + 1
    }

    private val _logChanged = MutableStateFlow(0)
    /** 记录有变化时加一（记录页据此刷新）。 */
    val logChanged: StateFlow<Int> = _logChanged.asStateFlow()

    suspend fun aiLog(workId: String): List<WriteRecord> = withContext(Dispatchers.IO) { store.aiLog(workId) }

    fun deleteLog(workId: String, id: String) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { store.deleteAiLog(workId, id) } }
            _logChanged.value = _logChanged.value + 1
        }
    }

    // ---------- 章节摘要 ----------

    /** 让 AI 概括一章（存盘的正文），返回摘要文字，不存（作者看过、改过再存进细纲卡）。 */
    suspend fun summarize(workId: String, chapterId: String): String {
        if (!ready) throw IllegalStateException("先在“我的 → AI 服务”里开启并填好服务商和密钥")
        val (work, text) = withContext(Dispatchers.IO) { store.get(workId) to store.text(workId, chapterId) }
        if (work == null) throw IllegalStateException("作品不在了")
        if (text.isBlank()) throw IllegalStateException("这一章还没有正文")
        val title = work.chapter(chapterId)?.title.orEmpty()
        return ask("章节摘要", workId, WritePrompts.system(work.title, assistOf(workId)), WritePrompts.summary(text, title), whole = true, noThinking = true).trim()
    }

    /**
     * AI 查 AI 腔（问题面板“建议”里点了才发，默认不跑）：按固定问题（[com.xycs.lingyuereader.data.ToneKind]）查这一章 [text] 的语义层 AI 腔，
     * 带上作者的写作规范（规范优先）。不带温度，能关思考的官方 V4 关掉思考，只要 JSON，用量记在“审稿”类。结果只是建议。
     * [local] 是本机已经在 [text] 里标出来的套话、高频说法的位置（问题面板里的 AI 腔、本书高频）：
     * 告诉 AI 不必再列，AI 列了和它们重叠的也丢掉，免得一处问题出两条。作者常标不改的几类，请求里叫 AI 除非很明显不要提。
     */
    suspend fun toneReview(workId: String, chapterId: String, text: String, local: List<IntRange> = emptyList()): List<ToneIssue> {
        if (!ready) throw IllegalStateException("先在“我的 → AI 服务”里开启并填好服务商和密钥")
        if (text.isBlank()) throw IllegalStateException("这一章还没有正文")
        val (work, norms) = withContext(Dispatchers.IO) { store.get(workId) to styleRules(workId, chapterId, text) }
        if (work == null) throw IllegalStateException("作品不在了")
        val avoid = withContext(Dispatchers.IO) { runCatching { ReviewTallies.hint(store.learning(workId), tone = true) }.getOrDefault("") }
        val ranges = local.filter { it.first >= 0 && it.last < text.length && it.first <= it.last }
        val phrases = ranges.map { text.substring(it.first, it.last + 1) }
        val title = work.chapter(chapterId)?.title.orEmpty()
        val meter = AiMeter(AiFeature.REVIEW, workId)
        val answer = ask("AI 腔审读", workId, WritePrompts.reviewerSystem(work.title, assistOf(workId)), WritePrompts.toneReview(text, title, norms, phrases, avoid),
            whole = true, noThinking = true, meter = meter)
        val issues = WritePrompts.parseTone(answer, text, ranges) ?: throw IllegalStateException("AI 的回答不是要求的格式，没读懂。可以再查一次，或换个模型。")
        log(workId, chapterId, "AI 腔审读", "", answer.trim(), meter)
        return issues
    }

    private val _summaries = MutableStateFlow<SummaryProgress?>(null)
    /** 批量补写摘要的进度。 */
    val summaries: StateFlow<SummaryProgress?> = _summaries.asStateFlow()
    private var summaryJob: Job? = null

    /** 给有正文、还没有摘要的章依次写摘要，写一章存一章（作者之后可以在细纲卡里改）。 */
    fun summarizeAll(workId: String) {
        if (!ready) {
            message("先在“我的 → AI 服务”里开启并填好服务商和密钥")
            return
        }
        if (summaryJob?.isActive == true) return
        summaryJob = scope.launch {
            val todo = withContext(Dispatchers.IO) {
                val work = store.get(workId) ?: return@withContext emptyList()
                work.chapters.filter { it.words > 0 && store.card(workId, it.id).summary.isBlank() }
            }
            if (todo.isEmpty()) {
                message("有正文的章都已经有摘要了")
                return@launch
            }
            var failed = 0
            // 批量写要很久：这期间作者自己在细纲卡里写了摘要的章，跳过，不覆盖。
            var skipped = 0
            try {
                todo.forEachIndexed { i, c ->
                    _summaries.value = SummaryProgress(workId, i, todo.size, c.title)
                    try {
                        if (withContext(Dispatchers.IO) { store.card(workId, c.id).summary.isNotBlank() }) {
                            skipped++
                            return@forEachIndexed
                        }
                        val text = summarize(workId, c.id)
                        // 写入前重新读一次卡片：只填摘要，别的项用最新的；摘要已经有了就不动。
                        // 在同一把锁里读改写：细纲卡页面这时存卡也不会和这里互相盖掉。
                        val wrote = withContext(Dispatchers.IO) {
                            store.updateCard(workId, c.id) { latest -> if (latest.summary.isBlank()) latest.copy(summary = text) else latest }.summary == text
                        }
                        if (!wrote) skipped++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        if (failed >= 3) throw e
                    }
                }
                val done = todo.size - failed - skipped
                val kept = if (skipped > 0) "；$skipped 章你已经写了摘要，没动" else ""
                message((if (failed == 0) "写好了 $done 章的摘要，可以在各章细纲卡里改" else "写好了 $done 章的摘要，$failed 章没写成") + kept)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("写摘要停下了：${e.message ?: "请求失败"}")
            } finally {
                _summaries.value = null
            }
        }
    }

    fun stopSummaries() {
        summaryJob?.cancel()
        _summaries.value = null
    }

    /**
     * 写作规范、称谓与语气（太长时节选：写到本章出场人物的小节、后补的小节优先）。[cast] 为假时不看出场人物，只按小节先后挑：
     * 写正文的系统提示开头用这份，每章一样，服务商能按相同开头缓存；写到出场人物的小节随本章资料带（[proseStyleLimit]）。
     */
    private fun styleRules(workId: String, chapterId: String, text: String, cast: Boolean = true): String {
        val docs = store.packSources(workId).raw.filter { it.first.kind == PackKind.STYLE || it.first.kind == PackKind.VOICE }
        if (docs.none { it.second.isNotBlank() }) return ""
        // 只要出场人物：不再为它另挑一整份本章资料（人物表和写正文那份资料共用设定包这一版的缓存）。
        val present = if (cast) store.briefPresent(workId, chapterId, text) else emptyList()
        return ChapterBriefs.styleFor(docs, present, proseStyleLimit())
    }

    /** 写作规范最多带多少字（本机模型另有上限）：写正文系统提示开头那份按它挑，本章资料补写到出场人物的小节时按它对照。 */
    private fun proseStyleLimit(): Int = if (localModel) LOCAL_STYLE_LIMIT else ChapterBriefs.STYLE_LIMIT

    /**
     * [writingRules] 的各段：（"style" 是写作规范与称谓语气的节选，其余是检查规则的文档 id，这一段的文字），空的不算。
     * 规范节选不看出场人物（[styleRules] 的 `cast`）：写正文时它在系统提示开头，每章一样。
     */
    private fun writingRulePieces(workId: String, chapterId: String, text: String): List<Pair<String, String>> {
        val rules = store.pack(workId).filter { it.kind == PackKind.RULES }
            .map { it.id to "【${it.title}】\n" + store.packText(workId, it.id).trim() }
            .filter { it.second.substringAfter('\n').isNotBlank() }
        return (listOf("style" to styleRules(workId, chapterId, text, cast = false)) + rules).filter { it.second.isNotBlank() }
    }

    /** 篇幅要求：检查规则里写了字数就照它，没写按 3000 到 5000 字。 */
    private fun lengthOf(workId: String): String {
        val rule = store.pack(workId).filter { it.kind == PackKind.RULES }
            .flatMap { CheckRules.parse(store.packText(workId, it.id)).rules }
            .filterIsInstance<CheckRule.Length>().firstOrNull()
        val unit = if (rule?.han == true) "个汉字" else "字"
        return when {
            rule?.min != null && rule.max != null -> "${rule.min} 到 ${rule.max} $unit"
            rule?.min != null -> "不少于 ${rule.min} $unit"
            rule?.max != null -> "不超过 ${rule.max} $unit"
            else -> "依本章细纲；没有明确数字时，以完整自然的章节为准"
        }
    }

    /** 正在编的本章任务，按参数记：参数一样的一起等这一次，没人等了就停掉。 */
    private class TaskCompile(val job: Deferred<ChapterWritingTask?>) { var waiters = 0 }
    private val taskCompiles = HashMap<List<String>, TaskCompile>()

    /**
     * 编本章任务的协程：同一时间只编一份（编一次要把设定包过一遍，几份叠在一起就是真机上内存溢出的原因），
     * 一份出错不连累别的。
     */
    private val compileScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.IO.limitedParallelism(1) +
        CoroutineExceptionHandler { _, e -> CrashLog.caught(e) })

    /**
     * Build the same explicit task that the next workflow request will use. Never calls an AI.
     *
     * 单飞：参数相同、正在编的，等那一次的结果；等的人都走了（比如作者停下了，旧的那次协程被取消），这次编译就停下。
     * 编的时候内存不够、栈溢出这类 Error 换成 [TaskCompileError]（普通异常，带一句作者能照着做的话），各处照常接住，不闪退。
     */
    suspend fun writingTask(workId: String, chapterId: String, instruction: String = "", targetLength: String = ""): ChapterWritingTask? {
        val key = listOf(workId, chapterId, instruction, targetLength)
        val compile = synchronized(taskCompiles) {
            taskCompiles.getOrPut(key) {
                TaskCompile(compileScope.async(start = CoroutineStart.LAZY) { compileTask(workId, chapterId, instruction, targetLength) })
            }.also { it.waiters++ }
        }
        compile.job.start()
        try {
            return compile.job.await()
        } finally {
            synchronized(taskCompiles) {
                if (--compile.waiters == 0) {
                    if (taskCompiles[key] === compile) taskCompiles.remove(key)
                    compile.job.cancel()
                }
            }
        }
    }

    /** 真正编本章任务的那一步（参数：作品、章、要求、篇幅、检查点）。测试换成数次数的、会抛内存不够的。 */
    internal var compiler: (String, String, String, String, () -> Unit) -> ChapterWritingTask? =
        { workId, chapterId, instruction, targetLength, checkpoint -> store.writingTask(workId, chapterId, instruction, targetLength, checkpoint) }

    private suspend fun compileTask(workId: String, chapterId: String, instruction: String, targetLength: String): ChapterWritingTask? {
        val job = currentCoroutineContext().job
        return try {
            compiler(workId, chapterId, instruction, targetLength) { job.ensureActive() }
        } catch (e: OutOfMemoryError) {
            CrashLog.caught(e)
            throw TaskCompileError(TASK_TOO_LARGE, e)
        } catch (e: Error) {
            CrashLog.caught(e)
            throw TaskCompileError("本章任务没编成（${e.javaClass.simpleName}），详情记在“我的 → 闪退记录”里", e)
        }
    }

    private val _reviewMuted = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** 各作品里作者常标不改的几类写法意见（[ReviewTallies.muted]）：界面上没处理的这类折起来。先 [loadReviewMuted]。 */
    val reviewMuted: StateFlow<Map<String, Set<String>>> = _reviewMuted.asStateFlow()

    /** 读写取舍和刷新 [reviewMuted] 排成一队：连点几下时，界面上最后看到的就是最后记下的那一份。 */
    private val reviewTallyLock = Any()

    fun loadReviewMuted(workId: String) {
        scope.launch(Dispatchers.IO) {
            synchronized(reviewTallyLock) {
                runCatching { ReviewTallies.muted(store.learning(workId)) }.getOrNull()?.let { muted -> _reviewMuted.update { it + (workId to muted) } }
            }
        }
    }

    /** 记一条写法意见的取舍（[before] → [after]，见 [ReviewTallies.decide]），记完刷新 [reviewMuted]。记不下来不打扰作者。 */
    private fun decideReview(workId: String, key: String, before: Boolean?, after: Boolean?) {
        if (before == after) return
        scope.launch(Dispatchers.IO) {
            synchronized(reviewTallyLock) {
                runCatching { store.updateLearning(workId) { ReviewTallies.decide(it, key, before, after) } }.getOrNull()
                    ?.let { data -> _reviewMuted.update { it + (workId to ReviewTallies.muted(data)) } }
            }
        }
    }

    /** AI 腔审读的一条：作者点了“这段不行”（[fixed] 为真）或“忽略”；[previous] 是这一条上一次记下的（没记过为空），改主意按最后一次算。 */
    fun decideTone(workId: String, issue: ToneIssue, fixed: Boolean, previous: Boolean? = null) =
        decideReview(workId, ReviewTallies.tone(issue.kind), previous, fixed)

    /** 把勾选的建议写进设定包的人物档案（没有就新建一份）。旧的文字先存一个历史版本。 */
    fun addProposals(workId: String, picked: List<BibleProposal>, then: () -> Unit = {}) {
        if (picked.isEmpty()) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val date = java.time.LocalDate.now().toString()
                    val docs = characterDocs(workId)
                    // 改好的文字（文档id → 全文）：已有的人物在所有人物档案里找他那一节换掉，找不到的和新人物一起追加到第一份。
                    val changed = LinkedHashMap<String, String>()
                    val rest = picked.filterNot { p ->
                        p.existing && docs.any { d ->
                            WritePrompts.replaceCharacter(changed[d.id] ?: store.packText(workId, d.id), p.name, p.text, date)?.also { changed[d.id] = it } != null
                        }
                    }
                    if (rest.isNotEmpty()) {
                        val doc = docs.firstOrNull() ?: store.addPackDoc(workId, PackKind.CHARACTER, PackKind.CHARACTER.label)
                        changed[doc.id] = WritePrompts.appendCharacters(changed[doc.id] ?: store.packText(workId, doc.id), rest, date)
                    }
                    changed.forEach { (id, text) ->
                        val old = store.packText(workId, id)
                        if (old.isNotBlank()) store.snapshot(workId, store.docKey(id), old)
                        store.savePackText(workId, id, text)
                    }
                }
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("保存失败：${e.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 整理进设定包 ----------

    private val _sync = MutableStateFlow<SyncSession?>(null)
    /** 整理进设定包的结果（一章，或批量整理的几章），作者勾选、改过再写进设定包；写完清空。 */
    val sync: StateFlow<SyncSession?> = _sync.asStateFlow()
    private var syncJob: Job? = null

    /** 暂存整理结果（sync-pending.json）的队列：一次只写一份，和别的写盘分开。 */
    private val pendingDisk = Dispatchers.IO.limitedParallelism(1)
    /** 还没落盘的暂存（整理页一份、收尾一份）：连着改几下只存最后那一次。 */
    private val pendingJobs = HashMap<String, Job>()

    /**
     * 把还没写进去的整理结果存下来（[WorkStore.keepSyncPending]）：进程被杀以后回到整理页、收尾确认页还在，不用再花一次钱。
     * [slot] 分开整理页和收尾的两份；连着勾、改几下，隔 [PENDING_DELAY_MS] 毫秒只存最后那一次。存不下只是到时候要重新整理，不报错。
     */
    private fun keepPending(slot: String, session: SyncSession?) {
        val s = session ?: return
        val list = s.pending(System.currentTimeMillis()).ifEmpty { return }
        pendingJobs.remove(slot)?.cancel()
        pendingJobs[slot] = scope.launch(pendingDisk) {
            delay(PENDING_DELAY_MS)
            runCatching { store.keepSyncPending(s.workId, list) }
        }
    }

    /** 写进去之前：还没落盘的暂存先停下、等它写完，免得写进去以后又把这几章存回去。 */
    private suspend fun settlePending() {
        val jobs = pendingJobs.values.toList()
        pendingJobs.clear()
        jobs.forEach { it.cancelAndJoin() }
    }

    /** 这一章上次整理（正文没改过）时作者没要的条目（[SyncPendingState.declinedOf]）；读不出当没有。 */
    private suspend fun declinedOf(workId: String, result: ChapterSyncResult): Set<String> =
        if (result.error != null) emptySet()
        else withContext(pendingDisk) { runCatching { store.syncPending(workId).declinedOf(result.chapterId, result.hash) }.getOrDefault(emptySet()) }

    /**
     * 打开整理页：内存里没有整理结果（进程被杀过）时，把暂存的、正文没改过的各章恢复回来（连同勾选和改动）。
     * 内存里已经有（正在整理、刚整理完）的不动。
     */
    fun restoreSync(workId: String) {
        if (_sync.value != null || syncJob?.isActive == true) return
        scope.launch {
            val (list, declined) = withContext(pendingDisk) {
                runCatching { store.restorableSyncPending(workId) }.getOrDefault(emptyList<PendingSync>() to emptySet())
            }
            if (list.isEmpty()) return@launch
            _sync.update { s -> s ?: SyncSession.restored(workId, list, declined) }
        }
    }

    /**
     * 整理一章：读这一章（[text] 是编辑框里现在的正文），带上设定包，一次请求，最多查两轮。
     * 太长的章（超过 [WritePrompts.CHAPTER_CHARS] 字）在段落处分几段，每段一次请求（带上前一段的末尾），合起来去重；
     * 花费记在同一个计量器上。有一段没整理成：其余几段的提议仅供核对；整章重试成功前不写入。
     */
    private suspend fun syncOne(workId: String, chapterId: String, text: String, summary: Boolean = false): ChapterSyncResult {
        if (!canUsePack) throw IllegalStateException("本机模型上下文太小、不能查设定包，整理本章要用联网的 AI 服务商")
        val work = withContext(Dispatchers.IO) { store.get(workId) } ?: throw IllegalStateException("作品不在了")
        val chapter = work.chapter(chapterId) ?: throw IllegalStateException("章节不在了")
        val number = withContext(Dispatchers.IO) { store.chapterNo(work, chapterId) } ?: (work.chapters.indexOfFirst { it.id == chapterId } + 1)
        val base = ChapterSyncResult(chapterId, chapter.title, number, ChapterSyncs.hash(text), sourceDigest = ChapterSyncs.digest(text))
        if (text.isBlank()) return base.copy(error = "这一章还没有正文")
        val hints = withContext(Dispatchers.IO) { chapterContext(workId, chapterId, text, upTo = true) }
        val system = WritePrompts.system(work.title, assistOf(workId), hints)
        // 到上一章为止的账本：开着的伏笔带编号，收伏笔时 AI 用编号指认。人名：核对原句不能只是人名。
        val (ledger, names) = withContext(Dispatchers.IO) { store.syncLedger(workId, chapterId, number, text) to store.syncNames(workId) }
        // 数值与持有：作品打开了这一类才让 AI 提、才认。
        val holdings = assistOf(workId).holdings
        // 这一章在第几卷：账本里只写了“第几卷起”的知情按卷号判断到没到。
        val volume = work.volumeNumber(chapterId)
        val parts = WritePrompts.syncParts(text)
        // 顺带写摘要（[summary]）只在整章一次发完时：分了段的，最后一段概括不了全章，摘要由调用处另发一次。
        val withSummary = summary && parts.size == 1
        var summaryText = ""
        val meter = AiMeter(AiFeature.SYNC, workId)
        val found = mutableListOf<SyncItem>()
        var dropped = 0
        var answered = 0
        var failed: Pair<Int, Exception>? = null
        var noTools = false
        parts.forEachIndexed { i, part ->
            try {
                val before = parts.getOrNull(i - 1)?.takeLast(WritePrompts.SYNC_OVERLAP).orEmpty()
                // 不要求工具：设定包的常用部分整份在系统提示里，本章资料也带着，模型不支持工具时去掉工具照样能整理；
                // 只是没法按需查，结果页提示“没能查设定包”，由作者勾选前核对。
                val answer = askWithPack(
                    "整理本章", workId, system, WritePrompts.sync(chapter.title, number, part, i + 1, parts.size, before, ledger.text, summary = withSummary, holdings = holdings),
                    whole = true, maxTokens = if (withSummary) SYNC_TOKENS + SUMMARY_TOKENS else SYNC_TOKENS, maxRounds = SYNC_ROUNDS, toolsUpTo = chapterId,
                    meter = meter, onToolsDropped = { noTools = true }, noThinking = true,
                )
                // 原句在整章里核对（可能落在和前一段接上的那几百字里）。
                val parsed = WritePrompts.parseSync(answer, text, chapterId, number, ledger.codes, names, holdings)
                found += parsed.items.map { it.copy(volume = volume) }
                dropped += parsed.dropped
                if (withSummary) summaryText = parsed.summary
                answered++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (failed == null) failed = i + 1 to e
            }
        }
        // 一段都没整理成：和整章没整理成一样，报错。
        failed?.let { (_, e) -> if (answered == 0) throw e }
        val merged = withContext(Dispatchers.Default) { PackSync.merge(found) }
        val (docs, entries) = withContext(Dispatchers.IO) { store.pack(workId).map { it to store.packText(workId, it.id) } to store.ledger(workId) }
        // 查重要和账本几千条比：不放在主线程上。
        val planned = withContext(Dispatchers.Default) { PackSync.plan(merged, docs, entries) }
        // 改过稿再整理：这一章以前记进账本、原句现在找不到了的，列出来让作者决定撤不撤（默认不勾）。
        val retracts = withContext(Dispatchers.Default) { PackSync.retractions(text, chapterId, number, entries, volume) }
        return base.copy(
            items = planned + retracts, dropped = dropped, known = merged.size - planned.size, parts = parts.size, noTools = noTools, summary = summaryText,
            error = failed?.let { (i, e) -> "第 $i 段（共 ${parts.size} 段）没整理成：${e.message ?: "请求失败"}；这一章先不记为已整理" },
        )
    }

    /** 现在不能整理的原因（没设 AI、用的是本机模型）；能整理时为空。 */
    val syncBlocked: String?
        get() = when {
            !ready -> "先在“我的 → AI 服务”里开启并填好服务商和密钥"
            !canUsePack -> "本机模型上下文太小、不能查设定包，整理进设定包要用联网的 AI 服务商"
            else -> null
        }

    /** 整理这一章（编辑器“更多”里、定稿时的提示）。[text] 为空时用存盘的正文。 */
    fun syncChapter(workId: String, chapterId: String, text: String? = null) {
        syncBlocked?.let {
            message(it)
            return
        }
        if (syncJob?.isActive == true && _sync.value?.batch == true) {
            message("正在批量整理章节，等它整理完或停下再来")
            return
        }
        syncJob?.cancel()
        // 还有没写进设定包的结果（批量整理的几章、别的章）：这一章并进去，不冲掉。
        val kept = _sync.value?.takeIf { s -> s.workId == workId && s.results.any { it.chapterId != chapterId } }
        if (kept != null) {
            val others = kept.results.count { it.chapterId != chapterId }
            _sync.value = kept.copy(running = "", done = others, total = others + 1)
            message("已并进还没写入的整理结果")
        } else {
            _sync.value = SyncSession(workId, running = "", total = 1)
        }
        syncJob = scope.launch {
            val (title, body) = withContext(Dispatchers.IO) { store.get(workId)?.chapter(chapterId)?.title.orEmpty() to (text ?: store.text(workId, chapterId)) }
            _sync.update { s -> s?.copy(running = title) }
            val result = try {
                syncOne(workId, chapterId, body)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ChapterSyncResult(chapterId, title, 0, ChapterSyncs.hash(body), error = e.message ?: "请求失败", sourceDigest = ChapterSyncs.digest(body))
            }
            val declined = declinedOf(workId, result)
            _sync.update { s -> s?.takeIf { it.workId == workId }?.with(result, declined)?.let { it.copy(running = null, done = it.results.size, total = it.results.size) } ?: s }
            keepPending(PENDING_SYNC, _sync.value)
        }
    }

    /**
     * 整理没整理的章（作品页）：按目录顺序一章一次请求，整理一章攒一章的提议，最后统一勾选。
     * 连着 3 章没整理成就停下；这期间作者自己整理了的章跳过。
     */
    fun syncAll(workId: String) {
        syncBlocked?.let {
            message(it)
            return
        }
        if (syncJob?.isActive == true) return
        syncJob = scope.launch {
            val todo = withContext(Dispatchers.IO) { store.unsynced(workId, assistOf(workId).synced) }
            if (todo.isEmpty()) {
                message("有正文的章都整理过了")
                return@launch
            }
            _sync.value = SyncSession(workId, batch = true, total = todo.size)
            var failed = 0
            try {
                todo.forEachIndexed { i, c ->
                    _sync.update { it?.copy(running = c.title, done = i) }
                    val text = withContext(Dispatchers.IO) { store.text(workId, c.id) }
                    if (ChapterSyncs.isSynced(assistOf(workId).synced[c.id], text)) return@forEachIndexed
                    val result = try {
                        syncOne(workId, c.id, text).also { failed = 0 }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        ChapterSyncResult(c.id, c.title, 0, ChapterSyncs.hash(text), error = e.message ?: "请求失败", sourceDigest = ChapterSyncs.digest(text))
                    }
                    val declined = declinedOf(workId, result)
                    _sync.update { it?.with(result, declined) }
                    keepPending(PENDING_SYNC, _sync.value)
                    if (failed >= 3) throw IllegalStateException(result.error)
                }
                val s = _sync.value
                message("整理完 ${s?.results?.size ?: 0} 章，有 ${s?.items?.size ?: 0} 条提议，勾选后写进设定包")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("整理停下了：${e.message ?: "请求失败"}")
            } finally {
                _sync.update { s -> s?.copy(running = null, done = s.results.size) }
            }
        }
    }

    /** 停下：已经整理完的章留着，可以勾选写进去。 */
    fun stopSync() {
        syncJob?.cancel()
        _sync.update { s -> s?.copy(running = null) }
    }

    /** 不要这次的结果了：暂存的也去掉（上次没要的照旧记着）。 */
    fun clearSync() {
        syncJob?.cancel()
        val dropped = _sync.value
        _sync.value = null
        pendingJobs.remove(PENDING_SYNC)?.cancel()
        if (dropped != null && dropped.results.isNotEmpty()) scope.launch(pendingDisk) {
            runCatching { store.forgetSyncPending(dropped.workId, dropped.results.map { it.chapterId }) }
        }
    }

    /** 勾上、取消一条。 */
    fun toggleSync(key: String, on: Boolean) {
        if (on && _sync.value?.results?.any { result -> result.error != null && result.items.any { it.key == key } } == true) return
        _sync.update { s -> s?.copy(picked = if (on) s.picked + key else s.picked - key) }
        keepPending(PENDING_SYNC, _sync.value?.takeIf { it.running == null })
    }

    /** 改一条要写进去的文字。 */
    fun editSync(key: String, text: String) {
        _sync.update { s -> s?.copy(edits = s.edits + (key to text)) }
        keepPending(PENDING_SYNC, _sync.value?.takeIf { it.running == null })
    }

    /** 改一条人物状态是哪一方面。 */
    fun editSyncAspect(key: String, aspect: String) {
        _sync.update { s -> s?.copy(aspects = s.aspects + (key to aspect)) }
        keepPending(PENDING_SYNC, _sync.value?.takeIf { it.running == null })
    }

    /** 改一条新伏笔计划第几章收（空着是没定）。 */
    fun editSyncPayoff(key: String, payoff: Int?) {
        _sync.update { s -> s?.copy(payoffs = s.payoffs + (key to payoff)) }
        keepPending(PENDING_SYNC, _sync.value?.takeIf { it.running == null })
    }

    /**
     * 把勾选的写进设定包、记进故事账本（改过的按改过的写），写设定包之前存历史版本、每条记一笔变更登记，账本一章一批；
     * 这次整理的各章（没出错的）记成已整理。[then] 拿到一句“写了几条进哪几份文档”；写失败调 [failed]（界面把按钮放开，
     * 可以重试，已经写进去的重试时跳过）。
     */
    fun applySync(workId: String, failed: () -> Unit = {}, then: (String) -> Unit = {}) {
        val session = _sync.value?.takeIf { it.workId == workId && it.running == null } ?: return
        scope.launch {
            try {
                val summary = commitSync(workId, session)
                _sync.value = null
                then(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("写进设定包失败：${e.message ?: "写入出错"}")
                failed()
            }
        }
    }

    /**
     * 把一次整理里勾选的写进去（[applySync] 和“这章写完了”共用）：写设定包、记账本，各章（没出错、正文没变的）记成已整理。
     * 返回一句“写了几条进哪几份文档”；写失败抛出来。
     */
    private suspend fun commitSync(workId: String, session: SyncSession): String {
        val picked = session.chosen
        val counts = withContext(Dispatchers.IO) { store.applySync(workId, picked, session.results) }
        // 账本页可能已经读过整理前的账本：重读，免得拿旧条目再改、再撤销。
        if (picked.any { it.place == SyncPlace.LEDGER }) ledgerChanged(workId)
        val now = System.currentTimeMillis()
        // Unselected chapters may have changed since review; never mark those stale results as synced.
        val successful = session.results.filter { it.error == null }
        val currentResults = withContext(Dispatchers.IO) {
            val work = store.get(workId)
            successful.filter { result ->
                work?.chapter(result.chapterId) != null && store.text(workId, result.chapterId).let { body ->
                    result.sourceDigest.matches(Regex("[0-9a-f]{64}")) &&
                        ChapterSyncs.digest(body) == result.sourceDigest
                }
            }
        }
        val marks = currentResults.associate { it.chapterId to SyncMark(it.hash, now) }
        val staleCount = successful.size - currentResults.size
        updateAssist(workId) { it.copy(synced = it.synced + marks) }
        // 写进去了：暂存的这几章去掉；记为已整理的各章记下这次没要的条目（正文没改又整理一次时默认不勾）。存不下不拦写入。
        settlePending()
        val declined = currentResults.associate { r ->
            r.chapterId to SyncDeclined(r.hash, r.items.filter { it.writable && it.key !in session.picked }.map { it.key }.toSet())
        }
        withContext(pendingDisk) { runCatching { store.forgetSyncPending(workId, session.results.map { it.chapterId }, declined) } }
        val summary = if (counts.isEmpty()) "没有写进设定包，${marks.size} 章记为已整理"
            else "写进了 ${counts.values.sum()} 条：" + counts.entries.joinToString("、") { (k, n) ->
                if (k == PackSync.LEDGER) "$k $n 条" else "《$k》$n 条"
            }
        return summary + if (staleCount > 0) "；$staleCount 章正文已变化，未记为已整理" else ""
    }

    /**
     * 撤回这一章的整理（规划树章菜单）：按整理记录把这一章记进账本的倒回去，这一章不再算已整理（[WorkStore.revertChapterSync]）。
     * 账本之后又改过就整批不撤，提示从历史版本核对。成了调 [then]。
     */
    fun revertChapterSync(workId: String, chapterId: String, then: () -> Unit = {}) {
        scope.launch {
            try {
                val assist = withContext(Dispatchers.IO) {
                    store.revertChapterSync(workId, chapterId)
                    store.assist(workId)
                }
                _assists.update { it + (workId to assist) }
                ledgerChanged(workId)
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("撤回失败：${e.message ?: "写入出错"}")
                ledgerChanged(workId)
            }
        }
    }

    // ---------- 交接卡 ----------

    /** 交接卡、前情这些收尾写的小文件排成一队写盘，和别的写盘分开。 */
    private val finishDisk = Dispatchers.IO.limitedParallelism(1)

    /**
     * 写 [chapterId] 时用的上一章交接卡（“上一章”永远按目录里的前一章算）：存着的、作者改过的或正文没改过的，直接用；
     * 没有、或者上一章正文在整理之后改过，就本机从结尾抽一份（不存）。上一章不存在或是空章为空。
     * 读盘、比指纹都在后台：章的修改时间没变就不读正文。
     */
    suspend fun handoffView(workId: String, chapterId: String): HandoffView? = withContext(Dispatchers.IO) {
        val work = store.get(workId) ?: return@withContext null
        val i = work.chapters.indexOfFirst { it.id == chapterId }
        val prior = work.chapters.getOrNull(i - 1)?.takeIf { i > 0 } ?: return@withContext null
        val stored = store.handoff(workId, prior.id)
        var body: String? = null
        fun text() = body ?: store.text(workId, prior.id).also { body = it }
        val fresh = stored != null && Handoffs.fresh(stored, prior.updatedAt, ::text)
        if (!fresh && text().isBlank()) return@withContext null
        val hook = store.plannedCard(workId, prior.id).card.hook
        val card = if (stored != null && (fresh || stored.edited)) stored
            else Handoffs.local(text(), store.syncNames(workId), handoffPlaces(workId), hook)
        HandoffView(prior.id, prior.title, Handoffs.withCardHook(card, hook), stale = stored != null && !fresh && !stored.edited,
            outdated = stored != null && !fresh && stored.edited)
    }

    /** 账本里记过的地点（人物状态里“位置”那一方面、短的）：本机抽交接卡的“场景”用。 */
    private fun handoffPlaces(workId: String): List<String> =
        store.ledger(workId).filter { it.kind == LedgerKind.STATE && it.aspect == "位置" && it.text.trim().length in 2..12 }.map { it.text.trim().trimEnd('。') }

    /**
     * 请 AI 整理 [priorId] 这一章的交接卡并存下：只给最后约 [Handoffs.AI_CHARS] 字和细纲卡的钩子，不带温度、能关思考的关掉思考，
     * 只要 JSON，读不出照实报错（[Handoffs.ParseError]）。用量记在“整理”类。[force] 为假时作者改过的不盖掉（整理途中作者改了也不盖）。
     */
    private suspend fun generateHandoff(workId: String, priorId: String, force: Boolean): ChapterHandoff {
        val (work, prior, text) = withContext(Dispatchers.IO) {
            val w = store.get(workId) ?: error("作品不在了")
            val c = w.chapter(priorId) ?: error("章节不在了")
            Triple(w, c, store.text(workId, priorId))
        }
        check(text.isNotBlank()) { "上一章是空的，没有可交接的" }
        val (hook, names) = withContext(Dispatchers.IO) { store.plannedCard(workId, priorId).card.hook to store.syncNames(workId).toList() }
        val assist = assistOf(workId)
        val present = names.filter { it in text.takeLast(Handoffs.AI_CHARS) }
        val answer = ask("整理交接", workId, WritePrompts.system(work.title, assist), WritePrompts.handoff(prior.title, text, hook, present),
            whole = true, noThinking = true)
        val card = Handoffs.withCardHook(Handoffs.parse(answer), hook)
            .copy(origin = HandoffOrigin.AI, hash = Handoffs.hash(text), textAt = prior.updatedAt, at = System.currentTimeMillis())
        return withContext(finishDisk) {
            val now = store.handoff(workId, priorId)
            if (!force && now?.edited == true) now else card.also { store.saveHandoff(workId, priorId, it) }
        }
    }

    // ---------- 这章写完了 ----------

    private val _finish = MutableStateFlow<FinishRun?>(null)
    /** 正在收尾的一章（同一时间只有一章）：离开收尾页再回来还在，写完、换一章收尾才换掉。 */
    val finish: StateFlow<FinishRun?> = _finish.asStateFlow()
    private var finishJob: Job? = null

    /** 收尾里能不能写摘要（要 AI）：不能时是原因，能时为空。整理入账另看 [syncBlocked]。 */
    val finishAiBlocked: String?
        get() = if (!ready) "没设置 AI：先在“我的 → AI 服务”里填好服务商和密钥" else null

    /** 这次实际能做的：AI 没配置（或本机模型不能整理）时去掉做不了的；这章没有 AI 原稿时不学。 */
    private fun usable(options: FinishOptions, learnable: Boolean) = options.copy(
        sync = options.sync && syncBlocked == null,
        summary = options.summary && ready,
        learn = options.learn && learnable,
        handoff = options.handoff && ready && !localModel,
    )

    /** 整理前情（故事至今、卷摘要）跟着“写本章摘要”走：要联网的服务商，本机模型不做。 */
    private fun digestOn(o: FinishOptions) = o.summary && ready && !localModel

    /** 这章有没有采纳进正文的 AI 原稿（读盘，在后台读）。 */
    private suspend fun hasOriginals(workId: String, chapterId: String): Boolean =
        withContext(Dispatchers.IO) { runCatching { store.learning(workId).originals[chapterId].orEmpty().isNotEmpty() }.getOrDefault(false) }

    /**
     * 打开收尾页：同一章接着上次的；上次已经收完或没开始的从头来，勾选项用作品记住的。
     * 别的章还在收尾（[FinishRun.busy]）时不动它：以前这里直接取消，正在写入的那一章会写进去一半、没定稿，也没有重试的入口。
     * 收尾页上看到的是“《A》正在收尾，等它完成或先停下”；它完成或停下以后再打开。返回真表示打开了这一章。
     */
    fun openFinish(workId: String, chapterId: String): Boolean {
        val now = _finish.value
        if (now != null && now.workId == workId && now.chapterId == chapterId && now.stage != FinishStage.DONE) {
            // 还在勾选：回编辑器又采纳了 AI 的字（或原稿被清掉）再回来，“从这章的改稿里学”那一项跟着变。
            if (now.stage == FinishStage.SETUP) scope.launch {
                val learnable = hasOriginals(workId, chapterId)
                _finish.update { r -> if (r?.workId == workId && r.chapterId == chapterId && r.stage == FinishStage.SETUP) r.copy(learnable = learnable) else r }
            }
            return true
        }
        if (now != null && now.busy) return false
        finishJob?.cancel()
        _finish.value = FinishRun(workId, chapterId, _assists.value[workId]?.finish ?: FinishOptions())
        scope.launch {
            val saved = assistOf(workId).finish
            val learnable = hasOriginals(workId, chapterId)
            _finish.update { r -> if (r?.workId == workId && r.chapterId == chapterId && r.stage == FinishStage.SETUP) r.copy(options = saved, learnable = learnable) else r }
        }
        return true
    }

    /** 改勾选项：这一次用，也按作品记住。 */
    fun setFinishOptions(options: FinishOptions) {
        val run = _finish.value?.takeIf { it.stage == FinishStage.SETUP } ?: return
        _finish.value = run.copy(options = options)
        updateAssist(run.workId) { it.copy(finish = options) }
    }

    private fun updateFinish(workId: String, chapterId: String, transform: (FinishRun) -> FinishRun) {
        _finish.update { r -> if (r != null && r.workId == workId && r.chapterId == chapterId) transform(r) else r }
    }

    /** 点“开始”：按勾选的整理入账和写摘要（合成一次请求）；只勾了定稿就直接到确认。 */
    fun startFinish() {
        val run = _finish.value?.takeIf { it.stage == FinishStage.SETUP } ?: return
        val o = usable(run.options, run.learnable)
        fun state(on: Boolean) = if (on) StepState.WAITING else StepState.SKIPPED
        val next = FinishRun(run.workId, run.chapterId, o, FinishStage.RUNNING, state(o.sync), state(o.summary),
            learnable = run.learnable, learn = state(o.learn), handoff = state(o.handoff), digest = state(digestOn(o)),
            digestNote = DIGEST_LATER.takeIf { digestOn(o) })
        _finish.value = next
        finishJob = scope.launch { finishAi(next.workId, next.chapterId) }
    }

    /** 有一步没成（整理、摘要）：只重做没成的。 */
    fun retryFinish() {
        val run = _finish.value?.takeIf { it.stage == FinishStage.AI_FAILED } ?: return
        _finish.value = run.copy(stage = FinishStage.RUNNING)
        finishJob = scope.launch { finishAi(run.workId, run.chapterId) }
    }

    /** 停下、从头来：正在发的请求取消，回到勾选（勾选项用作品记住的）。正在写入时不能停。 */
    fun stopFinish() {
        val run = _finish.value ?: return
        if (run.stage == FinishStage.APPLYING) return
        finishJob?.cancel()
        _finish.value = FinishRun(run.workId, run.chapterId, _assists.value[run.workId]?.finish ?: run.options, learnable = run.learnable)
    }

    /**
     * 整理入账和写摘要：两样都要时合成一次请求（整理的提示词里多要一个 summary）；章太长、分了段整理的，
     * 摘要另发一次（照单独写摘要的办法）；只要摘要时只发摘要请求。存盘的正文为准（进收尾页前已经存了）。
     * 已经好了的不再做：重试只补没成的。
     */
    private suspend fun finishAi(workId: String, chapterId: String) {
        val run = _finish.value?.takeIf { it.workId == workId && it.chapterId == chapterId } ?: return
        val o = run.options
        val needSync = o.sync && run.sync != StepState.DONE
        val needSummary = o.summary && run.summary != StepState.DONE
        var summaryText: String? = null
        if (needSync) {
            updateFinish(workId, chapterId) {
                it.copy(
                    sync = StepState.RUNNING, syncError = null,
                    summary = if (needSummary) StepState.RUNNING else it.summary, summaryError = if (needSummary) null else it.summaryError,
                )
            }
            try {
                // 上次整理好、还没写进去的（进程被杀过）：正文没改过就接着用，不再花一次钱。
                val (saved, savedDeclined) = withContext(pendingDisk) {
                    runCatching { store.restorableSyncPending(workId, chapterId) }.getOrDefault(emptyList<PendingSync>() to emptySet())
                }
                val restored = saved.singleOrNull()?.takeIf { !needSummary || it.result.summary.isNotBlank() }
                val text = if (restored == null) withContext(Dispatchers.IO) { store.text(workId, chapterId) } else ""
                val result = restored?.result ?: syncOne(workId, chapterId, text, summary = needSummary)
                summaryText = result.summary.takeIf { it.isNotBlank() }
                val session = restored?.let { SyncSession.restored(workId, listOf(it), savedDeclined) }
                    ?: SyncSession(workId, total = 1, done = 1).with(result, declinedOf(workId, result))
                updateFinish(workId, chapterId) {
                    if (result.error != null) it.copy(sync = StepState.FAILED, syncError = result.error)
                    else it.copy(sync = StepState.DONE, session = session)
                }
                if (result.error == null) keepPending(PENDING_FINISH, session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 内存不够这类 Error 也接住：停在“没成、可以重试”，不留在“在做”。
                updateFinish(workId, chapterId) { it.copy(sync = StepState.FAILED, syncError = finishError(e, "请求失败")) }
            }
        }
        if (needSummary) {
            if (summaryText == null) {
                // 分了段整理、整理没成、或者模型没回 summary：另发一次写摘要的请求。
                updateFinish(workId, chapterId) { it.copy(summary = StepState.RUNNING, summaryError = null) }
                summaryText = try {
                    summarize(workId, chapterId).takeIf { it.isNotBlank() } ?: throw IllegalStateException("AI 没写出摘要")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    updateFinish(workId, chapterId) { it.copy(summary = StepState.FAILED, summaryError = finishError(e, "请求失败")) }
                    null
                }
            }
            summaryText?.let { t -> updateFinish(workId, chapterId) { it.copy(summary = StepState.DONE, draft = t) } }
        }
        // 从改稿里学：本机比对加（有 AI 时）AI 归纳。没做全也不拦收尾，原因写在确认页上。
        if (o.learn && run.learn != StepState.DONE) finishLearn(workId, chapterId)
        // 整理交接卡：给下一章接着写。没成不拦收尾，原因写在确认页上。
        if (o.handoff && run.handoff != StepState.DONE) finishHandoff(workId, chapterId)
        // 整理前情（故事至今、卷摘要）不在这里做：要等作者确认摘要、定稿以后，用写进细纲卡的那份摘要（见 [applyFinish]）。
        val now = _finish.value?.takeIf { it.workId == workId && it.chapterId == chapterId } ?: return
        if (now.sync == StepState.FAILED || now.summary == StepState.FAILED) {
            updateFinish(workId, chapterId) { it.copy(stage = FinishStage.AI_FAILED) }
            return
        }
        // 确认前读一次细纲卡：已经有摘要的，确认页上给“用新的 / 留旧的”，默认留旧的，不盖掉作者写的。
        // 旧摘要标了过期（定稿后又改过，见 [com.xycs.lingyuereader.data.FinalCascade]）：默认用新的，作者还能选留旧的。
        val card = if (o.summary) withContext(Dispatchers.IO) { runCatching { store.card(workId, chapterId) }.getOrNull() } else null
        val old = card?.summary.orEmpty()
        // 写完一卷：还开着的伏笔在确认页上逐条盘点（重试时留着上次选的）。读不出账本就不盘点，不拦收尾。
        val review = now.volumeReview ?: withContext(Dispatchers.IO) { runCatching { volumeReviewFor(workId, chapterId) }.getOrNull() }
        updateFinish(workId, chapterId) {
            it.copy(stage = FinishStage.CONFIRM, oldSummary = old, keepOld = old.isNotBlank() && card?.summaryStale != true, volumeReview = review)
        }
    }

    /** 收尾 [chapterId] 时这一卷写完了（[StoryDigests.volumeEnd]）：到这一章还开着的伏笔，没有就是空的。 */
    private fun volumeReviewFor(workId: String, chapterId: String): VolumeForeshadowReview? {
        val work = store.get(workId) ?: return null
        val volume = StoryDigests.volumeEnd(work, chapterId) ?: return null
        val number = store.chapterNo(work, chapterId) ?: return null
        val volumeNo = work.volumeNumber(chapterId)
        val rows = Foreshadows.volumeOpen(store.ledger(workId), number, volumeNo).ifEmpty { return null }
        return VolumeForeshadowReview(volumeNo, volume.title, number, rows)
    }

    /** 确认页上本卷伏笔盘点里定一条（[to] 为空是不动）；写进去以后不能再改。 */
    fun pickFinishForeshadow(id: String, to: PromiseState?) = _finish.update { r ->
        val review = r?.volumeReview
        if (r != null && review != null && r.stage == FinishStage.CONFIRM && FinishWrite.FORESHADOW !in r.wrote && review.rows.any { it.id == id })
            r.copy(volumeReview = review.copy(picks = if (to == null) review.picks - id else review.picks + (id to to))) else r
    }

    /**
     * 收尾里的“从这章的改稿里学”：把这章的 AI 原稿和存盘的定稿按段对齐、数出作者的改法（在后台算），记进跨章的累积数；
     * 有 AI（不是本机模型）时再挑几对“原段 → 改后”请 AI 归纳。候选里本机比对和“这段不行”来的默认勾上（统计站得住），
     * AI 归纳的默认不勾（等作者看过）。AI 归纳没成只记原因，本机的照样给。
     */
    private suspend fun finishLearn(workId: String, chapterId: String) {
        updateFinish(workId, chapterId) { it.copy(learn = StepState.RUNNING, learnError = null) }
        try {
            val (data, text) = withContext(Dispatchers.IO) { store.learning(workId) to store.text(workId, chapterId) }
            val assist = assistOf(workId)
            val edits = withContext(Dispatchers.Default) { EditLearning.compare(data.originals[chapterId].orEmpty(), text) }
            val observed = if (edits == null) emptyList() else withContext(Dispatchers.Default) { EditLearning.observe(edits, text) }
            val now = System.currentTimeMillis()
            val updated = withContext(Dispatchers.IO) { store.updateLearning(workId) { EditLearning.tally(it, chapterId, observed, now) } }
            val notes = mutableListOf<String>()
            if (edits == null) notes += "AI 原稿和定稿对不齐（改动太多或正文是空的），这一章没法逐段比对"
            var ai = emptyList<LearnCandidate>()
            if (edits != null && ready && !localModel) {
                val pairs = EditLearning.pairsForAi(edits)
                if (pairs.isNotEmpty()) try {
                    ai = learnByAi(workId, pairs, assist)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    notes += "AI 归纳没成：${finishError(e, "请求失败")}"
                }
            }
            val list = EditLearning.candidates(updated, assist, ai)
            updateFinish(workId, chapterId) {
                it.copy(learn = StepState.DONE, candidates = list, learnError = notes.joinToString("；").ifEmpty { null },
                    learnPicked = list.filter { c -> c.source != EditLearning.FROM_AI }.map { c -> c.key }.toSet(), learnDeclined = emptySet())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // 学不成不拦收尾：停在“出错”，确认页上照实说。
            updateFinish(workId, chapterId) { it.copy(learn = StepState.FAILED, learnError = finishError(e, "比对出错")) }
        }
    }

    /**
     * 收尾里的“整理交接卡”：这一章就是下一章的“上一章”。作者改过的交接卡不盖掉。
     * 整理好就存下（和正文指纹一起）；没成只记原因。
     */
    private suspend fun finishHandoff(workId: String, chapterId: String) {
        updateFinish(workId, chapterId) { it.copy(handoff = StepState.RUNNING, handoffError = null, handoffNote = null) }
        try {
            val stored = withContext(Dispatchers.IO) { store.handoff(workId, chapterId) }
            if (stored?.edited == true) {
                updateFinish(workId, chapterId) { it.copy(handoff = StepState.DONE, handoffNote = "交接卡你改过，留着你改的") }
                return
            }
            generateHandoff(workId, chapterId, force = false)
            updateFinish(workId, chapterId) { it.copy(handoff = StepState.DONE, handoffNote = "交接卡整理好了，写下一章时开头接住它") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            updateFinish(workId, chapterId) { it.copy(handoff = StepState.FAILED, handoffError = "交接卡没整理成：${finishError(e, "请求失败")}") }
        }
    }

    /**
     * 收尾里的“整理前情”：按 [StoryDigests.plan] 看这一次要不要更新故事至今、要不要汇总本卷的卷摘要，要的话合成一次小请求。
     * 只给章摘要和旧梗概（[WritePrompts.digest]），不带温度，能关思考的官方 V4 关掉思考，只要 JSON，用量记在“整理”类。
     * 整理好就存下；作者改过的不盖掉（整理途中改了也不盖）。没成只记原因，不拦收尾，下次收尾时没并进去的章一起补上。
     * 在定稿（连同改定稿后的级联核对）之后做，用细纲卡里最终的摘要：作者在确认页改过的、选了留旧的，都以写进去的为准；
     * 停下收尾就什么都不写。只用定稿章的摘要（和项目包流程只认定稿的前情一个标准）。
     */
    private suspend fun finishDigest(workId: String, chapterId: String) {
        updateFinish(workId, chapterId) { it.copy(digest = StepState.RUNNING, digestError = null, digestNote = null) }
        try {
            val (work, job) = withContext(Dispatchers.IO) {
                val w = store.get(workId) ?: error("作品不在了")
                val summaries = w.chapters.filter { it.status == ChapterStatus.FINAL }.associate { c -> c.id to store.card(workId, c.id).summary }
                val summary = summaries[chapterId].orEmpty()
                w to StoryDigests.plan(w, chapterId, summary, summaries, store.digests(workId), store.chapterNo(w, chapterId))
            }
            if (job.isEmpty) {
                // 这次不用整理（章还少、旧章重收尾）就不占一行；作者改过的故事至今照实说一句留着了。
                val note = digestSkipNote(workId)
                updateFinish(workId, chapterId) { it.copy(digest = if (note == null) StepState.SKIPPED else StepState.DONE, digestNote = note) }
                return
            }
            val answer = ask("整理前情", workId, WritePrompts.system(work.title, assistOf(workId)), WritePrompts.digest(job), whole = true, noThinking = true)
            val (story, volume) = StoryDigests.parse(answer, job.story, job.volumeId != null)
            // 故事至今写到哪一章：一般是收尾的这一章；过期重整时可能是原来写到的更后面那一章。
            val throughId = job.throughId.ifEmpty { chapterId }
            val number = withContext(Dispatchers.IO) { store.chapterNo(work, throughId) } ?: 0
            val now = System.currentTimeMillis()
            withContext(finishDisk) {
                store.updateDigests(workId) { d ->
                    var next = d
                    if (story != null && d.story?.edited != true) next = next.copy(story = StoryDigest(story, throughId, number, at = now))
                    val vid = job.volumeId
                    if (volume != null && vid != null && d.volumes[vid]?.edited != true) next = next.copy(volumes = next.volumes + (vid to VolumeDigest(volume, job.volumeChapterIds, at = now)))
                    next
                }
            }
            val notes = listOfNotNull("故事至今更新到这一章".takeIf { story != null }, "《${job.volumeTitle}》的卷摘要汇总好了".takeIf { volume != null })
            updateFinish(workId, chapterId) { it.copy(digest = StepState.DONE, digestNote = notes.joinToString("；") + "，写后面的章时当前情带上") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            updateFinish(workId, chapterId) { it.copy(digest = StepState.FAILED, digestError = "前情没整理成：${finishError(e, "请求失败")}；下次收尾再补") }
        }
    }

    /** 这次不用整理前情时：故事至今是作者改过的，说一句留着了；别的情况（章还少、旧章重收尾）不用说。 */
    private suspend fun digestSkipNote(workId: String): String? = withContext(Dispatchers.IO) {
        if (store.digests(workId).story?.edited == true) "故事至今你改过，留着你改的" else null
    }

    /** 请 AI 归纳改法：不走写正文的路径，不带温度，能关思考的官方 V4 关掉思考（[quiet]）。回的不是约定的 JSON 就照实报错。 */
    private suspend fun learnByAi(workId: String, pairs: List<Pair<String, String>>, assist: WorkAssist): List<LearnCandidate> {
        val title = withContext(Dispatchers.IO) { store.get(workId)?.title.orEmpty() }
        val known = (assist.banned.takeLast(30).map { "「$it」" } + assist.learned.takeLast(WorkAssist.PROMPT_LEARNED))
        val answer = ask("从改稿学", workId, WritePrompts.system(title, assist), WritePrompts.learnRules(pairs, known), whole = true, noThinking = true)
        return EditLearning.parseAi(answer, pairs)
    }

    /** 确认页上勾、不勾一条学到的；写进去以后不能再改。取消勾选算作者明确不要（[FinishRun.learnDeclined]）。 */
    fun toggleFinishLearn(key: String, on: Boolean) = _finish.update { r ->
        if (r != null && r.stage == FinishStage.CONFIRM && FinishWrite.LEARN !in r.wrote)
            r.copy(learnPicked = if (on) r.learnPicked + key else r.learnPicked - key,
                learnDeclined = if (on) r.learnDeclined - key else r.learnDeclined + key) else r
    }

    /** 确认页上 AI 归纳的一条点“不要”（再点一次收回）：点过的完成收尾时记进“不再提”，没点的下次还能再提。 */
    fun declineFinishLearn(key: String, declined: Boolean) = _finish.update { r ->
        if (r != null && r.stage == FinishStage.CONFIRM && FinishWrite.LEARN !in r.wrote)
            r.copy(learnPicked = r.learnPicked - key, learnDeclined = if (declined) r.learnDeclined + key else r.learnDeclined - key) else r
    }

    /**
     * 把勾了的记进黑名单、学到的规则；作者明确不要的记进“不再提”：本机比对、“这段不行”来的默认勾上，没勾就是作者取消了；
     * AI 归纳的默认不勾，作者没看就完成收尾的不记，取消过勾选或点了“不要”的才记。返回一句说明（什么都没提时为空）。
     */
    private suspend fun commitLearn(workId: String, run: FinishRun): String? {
        if (run.candidates.isEmpty()) return null
        val picked = run.candidates.filter { it.key in run.learnPicked }
        val rest = run.candidates.filter { it.key !in run.learnPicked && (it.source != EditLearning.FROM_AI || it.key in run.learnDeclined) }.map { it.key }
        val saved = withContext(Dispatchers.IO) {
            val a = if (picked.isEmpty()) store.assist(workId) else store.updateAssist(workId) { assist ->
                picked.fold(assist) { acc, c -> if (c.kind == LearnKind.BAN) acc.ban(c.text) else acc.learn(c.text) }
            }
            if (rest.isNotEmpty()) store.updateLearning(workId) { EditLearning.dismiss(it, rest) }
            a
        }
        _assists.update { it + (workId to saved) }
        return if (picked.isNotEmpty()) "从改稿里学到 ${picked.size} 条" else if (rest.isNotEmpty()) "学到的这次都没要，以后不再提" else "学到的这次都没要"
    }

    /** 收尾里一步没成的原因：平常的出错照原话；程序的毛病、内存不够这类记进闪退记录，只说出了意外。 */
    private fun finishError(e: Throwable, fallback: String): String =
        if (e is Exception && !CrashLog.isBug(e)) e.message ?: fallback else unexpected(e).also { CrashLog.caught(e) }

    /** 确认页上改摘要。 */
    fun editFinishSummary(text: String) = _finish.update { r -> r?.takeIf { it.stage == FinishStage.CONFIRM }?.copy(draft = text) ?: r }

    /** 细纲卡里已经有摘要时：留旧的（真）还是用新的（假）。 */
    fun keepOldSummary(keep: Boolean) = _finish.update { r -> r?.takeIf { it.stage == FinishStage.CONFIRM }?.copy(keepOld = keep) ?: r }

    /** 确认页上改整理结果（勾选、改文字、改方面、改计划收章），和整理页一样的几样；已经写进去了就不能再改。 */
    private fun editFinishSync(transform: (SyncSession) -> SyncSession) {
        _finish.update { r ->
            val s = r?.session
            if (r != null && s != null && r.stage == FinishStage.CONFIRM && FinishWrite.SYNC !in r.wrote) r.copy(session = transform(s)) else r
        }
        keepPending(PENDING_FINISH, _finish.value?.takeIf { it.stage == FinishStage.CONFIRM && FinishWrite.SYNC !in it.wrote }?.session)
    }

    fun toggleFinishSync(key: String, on: Boolean) = editFinishSync { s ->
        if (on && s.results.any { result -> result.error != null && result.items.any { it.key == key } }) s
        else s.copy(picked = if (on) s.picked + key else s.picked - key)
    }

    fun editFinishSyncText(key: String, text: String) = editFinishSync { it.copy(edits = it.edits + (key to text)) }

    fun editFinishSyncAspect(key: String, aspect: String) = editFinishSync { it.copy(aspects = it.aspects + (key to aspect)) }

    fun editFinishSyncPayoff(key: String, payoff: Int?) = editFinishSync { it.copy(payoffs = it.payoffs + (key to payoff)) }

    /**
     * 点“完成收尾”：依次写入勾选的整理条目（同整理页，变更登记、记为已整理照旧）、把摘要写进细纲卡（只改摘要这一项，
     * 别的项用最新的）、定稿（[finalize]，存历史版本、记登记照旧）。哪一步没成就停下，报出哪步没成；再点只做剩下的，
     * 已经写成的不重复写。全部写完调 [then]，拿到一句说明。
     */
    fun applyFinish(finalize: suspend (workId: String, chapterId: String) -> Unit, then: (String) -> Unit = {}) {
        val run = _finish.value?.takeIf { it.stage == FinishStage.CONFIRM } ?: return
        val (workId, chapterId) = run.workId to run.chapterId
        _finish.value = run.copy(stage = FinishStage.APPLYING, failedWrite = null, writeError = null)
        finishJob = scope.launch {
            val notes = mutableListOf<String>()
            for (step in FinishWrite.entries) {
                if (step in run.wrote) continue
                // 没勾“从这章的改稿里学”：这一步不算做过。
                if (step == FinishWrite.LEARN && !run.options.learn) continue
                // 不是卷末（没有本卷伏笔盘点）：这一步也不算做过。
                if (step == FinishWrite.FORESHADOW && run.volumeReview == null) continue
                try {
                    when (step) {
                        FinishWrite.SYNC -> run.session?.takeIf { run.options.sync }?.let { notes += commitSync(workId, it) }
                        FinishWrite.FORESHADOW -> run.volumeReview?.takeIf { it.picks.isNotEmpty() }?.let { review ->
                            val n = withContext(Dispatchers.IO) { store.applyVolumeReview(workId, review) }
                            if (n > 0) {
                                ledgerChanged(workId)
                                notes += "本卷伏笔盘点记进账本 $n 条"
                            }
                        }
                        FinishWrite.SUMMARY -> if (run.options.summary && !run.keepOld && run.draft.isNotBlank()) {
                            val text = run.draft.trim()
                            withContext(Dispatchers.IO) {
                                // 在同一把锁里读改写：只填摘要，别的项（作者等待时在细纲卡页改的）用最新的。
                                // 进确认以后摘要又被改过的，不盖掉，请作者再选一次。
                                store.updateCard(workId, chapterId) { latest ->
                                    check(latest.summary.isBlank() || latest.summary == run.oldSummary || latest.summary == text) {
                                        "细纲卡里的摘要刚被改过，看一眼再选用新的还是留旧的"
                                    }
                                    latest.copy(summary = text)
                                }
                            }
                            notes += "摘要写进了细纲卡"
                        }
                        FinishWrite.LEARN -> commitLearn(workId, run)?.let { notes += it }
                        FinishWrite.FINAL -> finalize(workId, chapterId)
                    }
                } catch (e: CancellationException) {
                    // 写入时不会被收尾页取消（停不了、换章也不掐）；真被取消了（页面所在的 ViewModel 没了）也退回确认，
                    // 写成了的已经记在 wrote 里，重试从没写的那步接着。
                    updateFinish(workId, chapterId) { it.copy(stage = FinishStage.CONFIRM, failedWrite = step, writeError = "${step.label}没成：停下了") }
                    throw e
                } catch (e: Throwable) {
                    // Error（写大设定包时内存不够、栈溢出）也接住：以前漏到兜底处理器，页面一直停在“正在写入”，停也停不了。
                    // 摘要被改过：把细纲卡里现在的摘要读回来，确认页上重新给“用新的 / 留旧的”。
                    val latest = if (step == FinishWrite.SUMMARY) withContext(Dispatchers.IO) { runCatching { store.card(workId, chapterId).summary }.getOrNull() } else null
                    updateFinish(workId, chapterId) {
                        it.copy(
                            stage = FinishStage.CONFIRM, failedWrite = step, writeError = "${step.label}没成：${finishError(e, "写入出错")}",
                            oldSummary = latest ?: it.oldSummary, keepOld = if (!latest.isNullOrBlank() && latest != it.oldSummary) true else it.keepOld,
                        )
                    }
                    return@launch
                }
                updateFinish(workId, chapterId) { it.copy(wrote = it.wrote + step) }
            }
            // 定稿以后整理前情：没成不拦收尾，原因记在收尾结果里。
            if (digestOn(run.options) && run.digest != StepState.DONE) {
                finishDigest(workId, chapterId)
                _finish.value?.takeIf { it.workId == workId && it.chapterId == chapterId }?.let { r ->
                    (r.digestError ?: r.digestNote)?.let { notes += it }
                }
            }
            updateFinish(workId, chapterId) { it.copy(stage = FinishStage.DONE) }
            then((listOf("这一章定稿了") + notes).joinToString("；"))
        }
    }

    companion object {
        /** 暂存整理结果：连着勾、改几下，隔这么久只存最后那一次。 */
        const val PENDING_DELAY_MS = 400L
        private const val PENDING_SYNC = "sync"
        private const val PENDING_FINISH = "finish"

        /** 收尾进行中“整理前情”这一步的说明：前情要等确认、定稿以后用最终的摘要整理。 */
        const val DIGEST_LATER = "确认、定稿以后用最终的摘要整理"

        /** 写作建议一次最多发几段。 */
        const val REALTIME_BATCH = 6
        /** 去 AI 腔一次最多发几段。 */
        const val CLICHE_BATCH = 20
        /** 太短的段（一两个字、一句短对话）不查。 */
        const val MIN_PARAGRAPH = 8
        const val EXTRACT_CHARS = 15_000

        /** 起草、改设定文档时同类文档最多带多少字（其余的常用设定按知识库上限另算）。 */
        const val DOC_SAME_KIND_CHARS = 12_000
        /** 起草、改设定文档时规划树和摘要最多多少字、每章摘要最多多少字。 */
        const val DOC_PLAN_CHARS = 6_000
        const val DOC_PLAN_LINE = 120

        /** 整理检查规则时最多带多少字的规范。 */
        const val RULE_SOURCE_CHARS = 30_000

        /** 本机模型上下文短：写作规范、本章资料各只带这么多字（放不下的再由 [com.xycs.lingyuereader.ai.DevicePrompt] 截短）。 */
        const val LOCAL_STYLE_LIMIT = 1_200
        const val LOCAL_BRIEF_LIMIT = 1_500

        /** 写正文时本章资料的上下限（作品设的本章资料上限的一半，落在这中间）：其余的让模型需要时自己查。 */
        const val PROSE_BRIEF_MIN = 3_000
        const val PROSE_BRIEF_MAX = 16_000

        /** 编辑器里写时带光标前多少字。 */
        const val INLINE_BEFORE = 4_000

        /** 整理本章：回答最长多少 token、最多查几轮设定包。 */
        const val SYNC_TOKENS = 4_096
        const val SYNC_ROUNDS = 2
        /** 整理时顺带写摘要（150 到 300 字）多留的 token。 */
        const val SUMMARY_TOKENS = 1_024

        /**
         * AI 写正文（编辑器里写）时，流式的字最多隔这么久刷新一次显示：
         * 每刷新一次，编辑器都要把整章重新排一遍，一块一刷，长章节里就卡。
         */
        const val STREAM_REFRESH_MS = 150L

        /** [com.xycs.lingyuereader.ai.AiClient] 在回答后面加的说明：被截断了、模型中途停了。 */
        private const val TRUNCATED_NOTE = "\n\n（回答太长，后面被截断了。）"
        private const val STOPPED_NOTE = "\n\n（模型中途停止了回答。）"
        /** 本机收住时不算正文的几句（见 [cutoff]）。 */
        private val CUT_IGNORE = setOf(TRUNCATED_NOTE, STOPPED_NOTE, "模型拒绝回答这个问题。")

        /** 编本章任务时内存不够：告诉作者能做什么，不只说出错了。 */
        const val TASK_TOO_LARGE = "资料太大，内存不够，本章任务没编成：先把设定包里用不到的大文档（旧版、重复的合订本）删掉或拆小，再试一次"

        /** 写作建议今天发了几次存在偏好里的键（后面接作品id）。 */
        private const val SUGGEST_COUNT_KEY = "suggest_count."
    }
}

/** 批量写摘要的进度：第 [done] 章（从 0 数）/ 共 [total] 章，正在写 [title]。 */
data class SummaryProgress(val workId: String, val done: Int, val total: Int, val title: String)

/**
 * 写 [chapterId] 那一章时看到的上一章交接卡：[chapterId] 是上一章（被交接的那一章）的 id，[card] 是现在会用的那份
 * （钩子已按细纲卡换好）。[stale] 为真：存着的是 AI 整理的、上一章正文后来改过，现在给的是本机抽的，写本章时会重新整理；
 * [outdated] 为真：作者改过的那份照用，但上一章正文后来又改过。
 */
data class HandoffView(val chapterId: String, val chapterTitle: String, val card: ChapterHandoff, val stale: Boolean = false, val outdated: Boolean = false)

/** 发给 AI 的一次请求：做什么、系统提示、请求正文。 */
data class SentRequest(
    val label: String,
    val system: String,
    val prompt: String,
    val at: Long,
    /** AI 用工具查了什么（读了哪份文档、哪一节，搜了什么，读了哪一章）。 */
    val lookups: List<String> = emptyList(),
    /** 用了多少 token、约多少钱（发完才有；工具多轮的加在一起）。只有数字。 */
    val usage: AiUsage? = null,
    val cost: AiCost? = null,
    /** 认这一次请求用（用量回来时只写进同一次）。 */
    val id: String = java.util.UUID.randomUUID().toString(),
) {
    val size: Int get() = system.length + prompt.length
}

/**
 * 一章的整理结果：[hash] 是整理时正文的哈希（[ChapterSyncs.hash]）；[dropped] 是正文里找不到原句丢掉的，[known] 是设定包里已有、没再列的；
 * [parts] 是分了几段整理（太长的章）。有 [error] 的不记为已整理；其余段的 [items] 仅供核对，重试成功后才能写入。
 */
data class ChapterSyncResult(
    val chapterId: String,
    val title: String,
    val number: Int,
    val hash: Int,
    val items: List<SyncItem> = emptyList(),
    val dropped: Int = 0,
    val known: Int = 0,
    val error: String? = null,
    val parts: Int = 1,
    /** Session-only SHA-256 of exact source text; old normalized SyncMark hashes remain unchanged. */
    val sourceDigest: String = "",
    /** 模型不支持工具，这次没带工具整理：没能按需查设定包，结果可能漏掉冲突。 */
    val noTools: Boolean = false,
    /** 顺带写的本章摘要（“这章写完了”才要；没要、分了段、模型没回都是空的）。 */
    val summary: String = "",
) {
    companion object {
        /** 没带工具整理时结果页的提示。 */
        const val NO_TOOLS_NOTE = "这次没能查设定包（模型不支持工具调用），结果可能漏掉冲突"
    }
}

/**
 * 一次整理（一章，或批量的几章）：[running] 是正在整理的章名（整理完是 null）；
 * [picked] 是勾上的提议（按 [SyncItem.key]），[edits] 是作者改过的文字，[aspects] 是改过的人物状态方面，[payoffs] 是改过的新伏笔计划第几章收。
 * [declined] 是上次整理这一章（正文没改过）时作者没要的：默认不勾，标“上次没要”。
 */
data class SyncSession(
    val workId: String,
    val results: List<ChapterSyncResult> = emptyList(),
    val running: String? = null,
    val done: Int = 0,
    val total: Int = 0,
    val batch: Boolean = false,
    val picked: Set<String> = emptySet(),
    val edits: Map<String, String> = emptyMap(),
    val aspects: Map<String, String> = emptyMap(),
    val payoffs: Map<String, Int?> = emptyMap(),
    val declined: Set<String> = emptySet(),
) {
    val items: List<SyncItem> get() = results.flatMap { it.items }

    /** 存起来的样子（[PendingSync]）：没出错、有原文指纹的各章，连同这一章条目上的勾选和改动。 */
    fun pending(at: Long): List<PendingSync> = results.filter { it.error == null && it.sourceDigest.matches(Regex("[0-9a-f]{64}")) }.map { r ->
        val keys = r.items.map { it.key }.toSet()
        PendingSync(r, picked.intersect(keys), edits.filterKeys { it in keys }, aspects.filterKeys { it in keys }, payoffs.filterKeys { it in keys }, at)
    }

    /** 一条按作者改过的样子：文字、人物状态的方面、新伏笔计划第几章收。 */
    fun edited(item: SyncItem): SyncItem {
        val text = edits[item.key] ?: item.text
        val entry = item.entry?.let { e ->
            e.copy(aspect = aspects[item.key] ?: e.aspect, payoff = if (item.key in payoffs) payoffs[item.key] else e.payoff)
        }
        return item.copy(text = text, entry = entry)
    }

    /** 要写进去的：勾上的、能写的，按作者改过的样子。 */
    val chosen: List<SyncItem> get() = items.filter { it.writable && it.key in picked }.map { edited(it) }

    /**
     * 前面的章已经提过的同一个新人物、同一处地方、同一件事（按章号，同一章号按整理的先后）：
     * 后面章的这几条默认不勾，结果页标“前面章已有”（勾上了，写的时候也会再查一遍，不会写出两份）。
     */
    val repeats: Set<String>
        get() {
            val seen = mutableListOf<SyncItem>()
            val out = HashSet<String>()
            results.withIndex().filter { it.value.error == null }.sortedWith(compareBy({ it.value.number }, { it.index })).forEach { (_, r) ->
                val current = r.items.map(::edited)
                current.forEach { i -> if (PackSync.repeatedBefore(i, seen)) out += i.key }
                seen += current
            }
            return out
        }

    /**
     * 加上一章的结果（同一章再整理一次的换掉原来的）：默认勾上新设定和记进账本的，前面章已有的不勾；
     * 并进来的是更前面的章时，后面章因此变成重复的几条也取消勾选。
     */
    fun with(r: ChapterSyncResult, declined: Set<String> = emptySet()): SyncSession {
        val next = copy(results = results.filterNot { it.chapterId == r.chapterId } + r,
            declined = this.declined.filterNot { it.startsWith(r.chapterId + "|") }.toSet() + declined)
        val repeats = next.repeats
        val writableKeys = next.results.filter { it.error == null }.flatMap { result -> result.items.map { it.key } }.toSet()
        // 后补了中间一章后，原先判重的状态也可能变成了真正的新变化，恢复默认勾选。
        val restored = this.repeats - repeats
        val defaults = next.items.filter {
            it.key in writableKeys && it.defaultOn && it.key !in repeats && it.key !in next.declined && (it.key in restored || it.chapterId == r.chapterId)
        }.map { it.key }
        return next.copy(picked = picked.intersect(writableKeys) - (repeats - this.repeats) + defaults)
    }

    companion object {
        /** 从暂存恢复（[WorkStore.restorableSyncPending]）：各章的结果连同当时的勾选和改动。 */
        fun restored(workId: String, list: List<PendingSync>, declined: Set<String> = emptySet()): SyncSession = SyncSession(
            workId, results = list.map { it.result }, done = list.size, total = list.size, batch = list.size > 1,
            picked = list.flatMap { it.picked }.toSet(), edits = list.fold(emptyMap()) { m, p -> m + p.edits },
            aspects = list.fold(emptyMap()) { m, p -> m + p.aspects }, payoffs = list.fold(emptyMap()) { m, p -> m + p.payoffs },
            declined = declined,
        )
    }
}

