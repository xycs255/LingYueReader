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
 * 起草、改写、压缩设定包文档）、文风范例、作者样章、AI 记录、补写章节摘要、撤回一章的收尾。都是作者点了才发请求。
 * 编辑器里旧的 AI 写、改稿、灵感、写作建议、去 AI 腔、AI 查 AI 腔，旧的整理进设定包、“这章写完了”收尾都删了（写作模式 v2 第 7 步）。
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

    /**
     * 给有正文、没收过尾、还没有摘要的章依次写摘要，写一章存一章（导入的长书一下子几十章，一章章收尾太慢）。
     * 中途能停（[stopSummaries]）；再点一次接着来：写好的章有了摘要，自然跳过。收过尾的章摘要由收尾写，这里不碰。
     */
    fun summarizeAll(workId: String) {
        if (!ready) {
            message("先在“我的 → AI 服务”里开启并填好服务商和密钥")
            return
        }
        if (summaryJob?.isActive == true) return
        summaryJob = scope.launch {
            val todo = withContext(Dispatchers.IO) {
                val work = store.get(workId) ?: return@withContext emptyList()
                val marks = store.assist(workId).synced
                work.chapters.filter { c ->
                    c.words > 0 && store.card(workId, c.id).summary.isBlank() &&
                        marks[c.id]?.let { ChapterSyncs.isSynced(it, store.text(workId, c.id)) } != true
                }
            }
            if (todo.isEmpty()) {
                message("没收尾的章都已经有摘要了")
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
                message((if (failed == 0) "写好了 $done 章的摘要，写后面的章时当前情用" else "写好了 $done 章的摘要，$failed 章没写成，再点一次接着补") + kept)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("补摘要停下了：${e.message ?: "请求失败"}；写好的存着，再点一次接着补")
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

    /**
     * 撤回这一章的收尾（章纲的章菜单、收好以后提示条上的“撤销”）：按收尾记录把这一章记进账本的倒回去，这一章不再算已收尾（[WorkStore.revertChapterSync]）。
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

    companion object {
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
    }
}

/** 批量写摘要的进度：第 [done] 章（从 0 数）/ 共 [total] 章，正在写 [title]。 */
data class SummaryProgress(val workId: String, val done: Int, val total: Int, val title: String)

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
