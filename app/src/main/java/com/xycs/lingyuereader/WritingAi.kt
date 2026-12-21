package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiCost
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiMeter
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiPricing
import com.xycs.lingyuereader.ai.AiRequestBudget
import com.xycs.lingyuereader.ai.AiTool
import com.xycs.lingyuereader.ai.AiUsage
import com.xycs.lingyuereader.ai.BibleProposal
import com.xycs.lingyuereader.ai.DocAiKind
import com.xycs.lingyuereader.ai.PackDocAi
import com.xycs.lingyuereader.ai.ProseSampling
import com.xycs.lingyuereader.ai.WritePrompts
import com.xycs.lingyuereader.data.ChapterBrief
import com.xycs.lingyuereader.data.ChapterBriefs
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
import com.xycs.lingyuereader.data.forgetSyncPending
import com.xycs.lingyuereader.data.keepSyncPending
import com.xycs.lingyuereader.data.restorableSyncPending
import com.xycs.lingyuereader.data.volumeNumber
import com.xycs.lingyuereader.data.plannedCard
import com.xycs.lingyuereader.ai.AiProtocol
import com.xycs.lingyuereader.data.PackBudget
import com.xycs.lingyuereader.data.PackBudgets
import com.xycs.lingyuereader.data.PackKnowledge
import com.xycs.lingyuereader.data.PackImport
import com.xycs.lingyuereader.data.ProseLengths
import com.xycs.lingyuereader.data.ProsePack
import com.xycs.lingyuereader.data.PackTools
import com.xycs.lingyuereader.data.aiPack
import com.xycs.lingyuereader.data.chapterHints
import com.xycs.lingyuereader.data.packTools
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.stylePick
import com.xycs.lingyuereader.data.SamplePick
import com.xycs.lingyuereader.data.StyleSample
import com.xycs.lingyuereader.data.StyleSamples
import com.xycs.lingyuereader.data.sampleChoices
import com.xycs.lingyuereader.data.FinishOptions
import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.HandoffOrigin
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.LearnCandidate
import com.xycs.lingyuereader.data.LearnKind
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.WriteRecord
import com.xycs.lingyuereader.data.brief
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.PackSync
import com.xycs.lingyuereader.data.SyncItem
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.SyncPlace
import com.xycs.lingyuereader.data.applySync
import com.xycs.lingyuereader.data.chapterNo
import com.xycs.lingyuereader.data.syncLedger
import com.xycs.lingyuereader.data.syncNames
import com.xycs.lingyuereader.data.unsynced
import com.xycs.lingyuereader.data.WritingPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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

/**
 * 写作的旧 AI 部分（写作模式 v2 的写作台、体检、收尾不走这里）：作品 AI 设置的读写、设定包的 AI（整理人物、起草检查规则、
 * 起草、改写、压缩设定包文档）、文风范例、AI 记录，以及还没删的整理进设定包、旧收尾、补写摘要。都是作者点了才发请求。
 * 编辑器里旧的 AI 写、改稿、灵感、写作建议、去 AI 腔、AI 查 AI 腔删了（写作模式 v2 第 7 步）。
 */
class WritingAi(
    private val store: WorkStore,
    private val ai: AiAssistant,
    scope: CoroutineScope,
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
    }

    private suspend fun assistOf(workId: String): WorkAssist =
        _assists.value[workId] ?: withContext(Dispatchers.IO) { store.assist(workId) }.also { a -> _assists.update { it + (workId to a) } }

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
     * 整理这一章要带给 AI 的资料：本章提示（或本章资料）加细纲卡和上一章的钩子。[upTo] 为真时章目录只列到这一章（查阅工具也只能读到这一章）。
     */
    private fun chapterContext(workId: String, chapterId: String, text: String, upTo: Boolean = false): String? {
        val work = store.get(workId) ?: return null
        val chapters = work.chapters
        val i = chapters.indexOfFirst { it.id == chapterId }
        val prev = chapters.getOrNull(i - 1)
        val card = WritePrompts.card(store.plannedCard(workId, chapterId).card, prev?.title, prev?.let { store.plannedCard(workId, it.id).card })
        // 能查设定包的模型：设定包整份在前面，这里只给本章提示（细纲原文、察觉、伏笔、前情、章目录）；
        // 本机模型：按章挑选的资料。
        val brief = if (canUsePack) store.chapterHints(workId, chapterId, text, upTo)
            else store.brief(workId, chapterId, text, if (localModel) LOCAL_BRIEF_LIMIT else null)?.render()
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
        /** 关掉思考（见 [quiet]）：整理、摘要这类要完整 JSON 或一段短答的请求。 */
        noThinking: Boolean = false,
        onText: (String) -> Unit = {},
    ): String {
        val sent = SentRequest(label, system, prompt, System.currentTimeMillis())
        _lastRequest.value = sent
        checkFits(system, prompt, emptyList())
        try {
            return withContext(meter) { ai.ask(system, prompt, whole, quiet(noThinking), onText) }
        } finally {
            noteUsage(sent.id, meter)
        }
    }

    /**
     * 整理、摘要这类请求的采样：不带温度，只在能开关思考的官方 V4 上写 `thinking: disabled`（[AiWire.switchableThinking]，别的模型什么都不写）。
     * 它们只是从正文里摘事实、写一段概括，用不着先想；V4 默认开着思考，思考的 token 也算进上限，整理那 5120 的上限
     * 会被思考吃光，作者看到的是“回答太长”。审稿不关：要判断前后矛盾，思考有用，而且审稿不设上限，吃不光。
     * 这里不当成写正文的请求：没写出东西时照原来的报错，不说“没写出正文”。
     */
    private fun quiet(on: Boolean): ProseSampling? = if (on) ProseSampling(temperature = null, thinking = false) else null

    /** 把这次的用量写进“最近一次发给 AI 的内容”（还是这一次的话）。 */
    private fun noteUsage(id: String, meter: AiMeter) {
        if (meter.usage.isEmpty) return
        _lastRequest.update { r -> if (r?.id == id) r.copy(usage = meter.usage, cost = meter.cost) else r }
    }

    /** 请求的名字对应的功能（按功能累计用量）。 */
    private fun featureOf(label: String): AiFeature = when (label) {
        "整理本章", "从改稿学", "整理交接", "整理前情" -> AiFeature.SYNC
        "章节摘要" -> AiFeature.PLAN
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
     * 带设定包的请求（整理本章用）：作者的工作说明和知识库放在系统提示最前面（文档不改就每次一样，服务商能按相同开头缓存），
     * 后面是这次的规矩 [rest]（作品、本章提示、细纲卡）；AI 可以用工具读按需的文档、搜关键词、读某一章正文（只到 [toolsUpTo]）。
     */
    private suspend fun askWithPack(
        label: String,
        workId: String,
        rest: String,
        prompt: String,
        whole: Boolean = false,
        maxTokens: Int? = null,
        maxRounds: Int = 6,
        toolsUpTo: String? = null,
        meter: AiMeter = AiMeter(featureOf(label), workId),
        /** 模型不支持工具、这次没带工具就答了。 */
        onToolsDropped: () -> Unit = {},
        /** 关掉思考（见 [quiet]）。 */
        noThinking: Boolean = false,
    ): String {
        if (!canUsePack) return ask(label, workId, rest, prompt, whole, meter, noThinking)
        val budget = knowledgeBudget(workId)
        val (prefix, tools) = withContext(Dispatchers.IO) {
            store.aiPack(workId, budget, WritingPhase.SYNC).prefix to store.packTools(workId, toolsUpTo, phase = WritingPhase.SYNC)
        }
        val system = prefix + "\n\n=== 这次的工作 ===\n" + rest.trim() + "\n\n" + WritePrompts.TOOL_GUIDE
        val sent = SentRequest(label, system, prompt, System.currentTimeMillis())
        _lastRequest.value = sent
        checkFits(system, prompt, PackTools.TOOLS)
        try {
            // 工具多轮的几次请求都加在这一个计量器上。
            return withContext(meter) { ai.converse(
                system, prompt, PackTools.TOOLS,
                run = { call ->
                    val out = withContext(Dispatchers.IO) { tools.run(call) }
                    _lookup.value = tools.lookups.lastOrNull()
                    _lastRequest.update { it?.copy(lookups = tools.lookups.toList()) }
                    out
                },
                cachePrefix = prefix.length,
                whole = whole,
                maxTokens = maxTokens,
                maxRounds = maxRounds,
                onToolsDropped = onToolsDropped,
                prose = quiet(noThinking),
            ) }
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

    /**
     * 写正文时随系统提示带上的设定资料：作者的说明（[author]）、写作规范与检查规则（[normPieces] 连起来是 [norms]）、
     * 按章挑的本章资料（[brief]，拼成 [material]）。设定包页的“AI 每次带多少”（[packBudget]）从这里取（旧写正文删了，按它当时带的算）。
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

    /** 写正文时本章资料的上限：作品设的本章资料上限的一半（本机模型另有上限）。 */
    private fun proseBriefLimit(assist: WorkAssist): Int =
        if (localModel) LOCAL_BRIEF_LIMIT else (assist.briefLimit / 2).coerceIn(PROSE_BRIEF_MIN, PROSE_BRIEF_MAX)

    /** 读盘、挑资料，在调用方的线程上做。 */
    private fun proseMaterial(workId: String, chapterId: String, text: String, assist: WorkAssist, phase: WritingPhase): ProseMaterial {
        val limit = proseBriefLimit(assist)
        val brief = store.brief(workId, chapterId, text, limit, prose = true, proseStyle = proseStyleLimit())
        // 作者的写作规范、称谓与语气、检查规则：只放这一份，去掉整章字数（篇幅只在任务卡里说）。
        return ProseMaterial(ProsePack.instructions(store.packSources(workId).raw, phase), writingRulePieces(workId), brief, limit)
    }

    /** 上一次算的“AI 每次带多少”和它的输入：设定包版本、章、上限都没变就直接用（设定包几十万字时挑一次资料要几百毫秒）。 */
    @Volatile private var budgetMemo: Pair<List<Any?>, PackBudget>? = null

    /**
     * 设定包页顶上“AI 每次带多少”：按作者最近写的那一章（作品页“继续写”的那章）算写正文时带上的资料，
     * 用 [proseMaterial]；知识库用审稿、整理时的同一份 [aiPack] 和上限。在后台线程算，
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
            val m = chapter?.let { proseMaterial(workId, it.id, store.text(workId, it.id), assist, WritingPhase.CREATE) }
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

    // ---------- 作者样章 ----------

    /**
     * 写法页“从写过的章里挑一段”的候选：按挑文风范例的办法从定稿章（没有定稿章时从字数最多的章）挑，
     * 字数放宽到 [StyleSamples.LIMITS] 的最大一档，多给几段挑；已经是样章的、超过 [WorkAssist.SAMPLE_CHARS] 字的不列（[sampleChoices]）。
     */
    suspend fun sampleCandidates(workId: String): List<StyleSample> {
        val assist = assistOf(workId)
        val pick = withContext(Dispatchers.IO) { store.stylePick(workId, null, assist.copy(sampleFallback = true), StyleSamples.LIMITS.max(), scene = false) }
        return sampleChoices(pick.samples, assist.samples)
    }

    /** 加一段作者样章（[from] 是出自哪一章，自己贴的为空）。加不了（空的、太长、满了、重复）返回给作者看的原因，加上了返回空。 */
    fun addSample(workId: String, text: String, from: String? = null): String? {
        (_assists.value[workId] ?: WorkAssist()).sampleProblem(text)?.let { return it }
        // 写盘时按盘上最新的再查一遍：别处刚好也加了一段时不超过上限（超了就不加，不报错）。
        updateAssist(workId) { a -> if (a.sampleProblem(text) == null) a.addSample(text, from) else a }
        return null
    }

    /** 去掉一段作者样章。 */
    fun removeSample(workId: String, id: String) = updateAssist(workId) { it.removeSample(id) }

    /** “换一段”：这一类往后挪一段。 */
    fun shiftSample(workId: String, kind: String) =
        updateAssist(workId) { a -> a.copy(sampleShift = a.sampleShift + (kind to (a.sampleShift[kind] ?: 0) + 1)) }

    /** “不用这段”：记住，以后不再挑它。 */
    fun skipSample(workId: String, key: String) =
        updateAssist(workId) { a -> a.copy(sampleSkip = (a.sampleSkip + key).distinct()) }

    /** 不用的段、换过的段都恢复。 */
    fun resetSamples(workId: String) = updateAssist(workId) { it.copy(sampleSkip = emptyList(), sampleShift = emptyMap()) }

    /** 记一条写作 AI 的结果（现在只有设定文档的起草、改、精简走这里）。 */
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
     * 写作规范、称谓与语气（太长时按小节先后节选）。设定包页“AI 每次带多少”算写正文的系统提示开头时用这份，
     * 每章一样；写到出场人物的小节随本章资料带（[proseStyleLimit]）。
     */
    private fun styleRules(workId: String): String {
        val docs = store.packSources(workId).raw.filter { it.first.kind == PackKind.STYLE || it.first.kind == PackKind.VOICE }
        if (docs.none { it.second.isNotBlank() }) return ""
        return ChapterBriefs.styleFor(docs, emptyList(), proseStyleLimit())
    }

    /** 写作规范最多带多少字（本机模型另有上限）：写正文系统提示开头那份按它挑，本章资料补写到出场人物的小节时按它对照。 */
    private fun proseStyleLimit(): Int = if (localModel) LOCAL_STYLE_LIMIT else ChapterBriefs.STYLE_LIMIT

    /**
     * [writingRules] 的各段：（"style" 是写作规范与称谓语气的节选，其余是检查规则的文档 id，这一段的文字），空的不算。
     * 规范节选不看出场人物（[styleRules]）：写正文时它在系统提示开头，每章一样。
     */
    private fun writingRulePieces(workId: String): List<Pair<String, String>> {
        val rules = store.pack(workId).filter { it.kind == PackKind.RULES }
            .map { it.id to "【${it.title}】\n" + store.packText(workId, it.id).trim() }
            .filter { it.second.substringAfter('\n').isNotBlank() }
        return (listOf("style" to styleRules(workId)) + rules).filter { it.second.isNotBlank() }
    }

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
    /** 这一章能不能从改稿学：作品开着“学我的改法”，并且记下过这章的 AI 原稿。 */
    private suspend fun hasOriginals(workId: String, chapterId: String): Boolean = assistOf(workId).learnEdits &&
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
     * 停下收尾就什么都不写。只用定稿章的摘要。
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

        /** 整理本章：回答最长多少 token、最多查几轮设定包。 */
        const val SYNC_TOKENS = 4_096
        const val SYNC_ROUNDS = 2
        /** 整理时顺带写摘要（150 到 300 字）多留的 token。 */
        const val SUMMARY_TOKENS = 1_024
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

