package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.BriefPrep
import com.xycs.lingyuereader.data.ChapterBriefs
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.CharacterEntry
import com.xycs.lingyuereader.data.CheckRule
import com.xycs.lingyuereader.data.ForeshadowMoves
import com.xycs.lingyuereader.data.Holdings
import com.xycs.lingyuereader.data.KnowStance
import com.xycs.lingyuereader.data.LEDGER_ASPECTS
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerIds
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.MoveAction
import com.xycs.lingyuereader.data.PackDoc
import com.xycs.lingyuereader.data.PackGroup
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.PackUnits
import com.xycs.lingyuereader.data.PromiseState
import com.xycs.lingyuereader.data.StoryDigests
import com.xycs.lingyuereader.data.StoryLedger
import com.xycs.lingyuereader.data.StyleSample
import com.xycs.lingyuereader.data.StyleSamples
import com.xycs.lingyuereader.data.VolumeLayer
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.chapterNo
import com.xycs.lingyuereader.data.handoffEdit
import com.xycs.lingyuereader.data.plannedCard
import com.xycs.lingyuereader.data.stylePick
import com.xycs.lingyuereader.data.volumeNumber
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

// ---------- 写作模式 v2：上下文组装（docs/writing-v2.md 第六节） ----------
//
// 一次写作请求 = 系统消息 + 一条用户消息，内容按固定顺序排：
//   系统消息：开头一段说明，然后 写法 → 设定 → 状态 → 前情（同一章里每次一样，服务商按相同开头缓存）；
//   用户消息：本章要点 → 这次的任务（同一种任务每次一样）→ 本章正文 → 这次要写的那一条 → 作者这次的一句要求（每次都变）。
// 稳定的在前，常变的在后；组装是纯函数，里面不放时间、不按哈希表的顺序排，同样的输入拼出一字不差的请求。

/** 请求里的一块。[stable] 为真的在同一章（同一种任务）的请求之间不变，排在前面。 */
enum class ContextPart(val title: String, val stable: Boolean) {
    METHOD("写法", true),
    SETTING("设定", true),
    STATE("状态", true),
    PAST("前情", true),
    POINTS("本章要点", true),
    TASK("这次的任务", true),
    TEXT("本章正文", false),
    POINT("这次要写的", false),
    ASK("作者这次的要求", false),
    ;

    /** 放在系统消息里的（其余在用户消息里）。 */
    val system: Boolean get() = ordinal <= PAST.ordinal
}

/** 发出去的一块：标题、原文（就是消息里的那一段）、估的 token。 */
data class SentSection(val part: ContextPart, val text: String, val tokens: Int) {
    val chars: Int get() = text.length
}

/** 没发的一样东西：[what] 是哪一份、哪一条，[why] 是为什么没发。 */
data class LeftOut(val part: ContextPart, val what: String, val why: String)

/** 因为放不下省掉的一样：[what] 是哪一份、哪一条，[chars] 省了多少字。 */
data class Trimmed(val part: ContextPart, val what: String, val chars: Int)

/** 状态里的一条编号（“状3”）对着账本里的哪一条：[entry] 是账本里存着的样子（收尾提议写回账本时拿它比对）。 */
data class StateRef(val tag: String, val entry: LedgerEntry, val label: String)

/**
 * 一次请求的“看 AI 收到了什么”：发出去的系统消息、用户消息，各块的字数和 token，没发的（隐藏的、没挑上的）和为什么，
 * 因为预算省掉的。[system]、[user] 就是发给服务商的原文（[sections] 按顺序拼起来）。
 * [prefix] 是用户消息开头有多少字在同一章、同一种任务的请求之间不变（系统消息整段都不变）。
 */
data class ContextRecord(
    val task: String,
    val workId: String,
    val chapterId: String,
    val chapterTitle: String,
    val system: String,
    val user: String,
    val sections: List<SentSection>,
    val hidden: List<LeftOut>,
    val skipped: List<LeftOut>,
    val trimmed: List<Trimmed>,
    val refs: List<StateRef>,
    val budget: ContextBudget,
    val inputTokens: Int,
    val prefix: Int,
    /** 组装时这一章的正文（解析回答时找原句用；不进记录）。 */
    val chapterText: String,
    /** 作者这次的一句要求（记进 AI 记录）。 */
    val ask: String,
    /** 下面三项也只给解析回答用，不进记录：本章的章号、本章要点、禁用套话。 */
    val chapterNo: Int = 0,
    val points: List<ChapterPoint> = emptyList(),
    val banned: List<String> = emptyList(),
) {
    /** 删到不能再删还是超出预算。 */
    val over: Boolean get() = inputTokens > budget.input

    fun ref(tag: String): StateRef? {
        val t = tag.trim().trim('〔', '〕', '[', ']', '【', '】', '(', ')', '（', '）').let { if (it.startsWith("状")) it else "状$it" }
        return refs.firstOrNull { it.tag == t }
    }

    /** 记进 AI 记录（ailog.json）的那一份：只有数字、标题、原因和指纹，不带资料原文（一百条记录不能撑大文件）。 */
    fun summary(): ContextSummary = ContextSummary(
        task = task,
        budget = budget.input,
        input = inputTokens,
        prefix = prefix,
        systemHash = sha256(system),
        userHash = sha256(user),
        sections = sections.map { ContextSummary.Section(it.part, it.chars, it.tokens) },
        hidden = hidden,
        skipped = skipped,
        trimmed = trimmed,
        refs = refs.map { it.tag to it.entry.id },
    )

    companion object {
        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}

/** “看 AI 收到了什么”记进 AI 记录的样子（见 [ContextRecord.summary]）；旧记录没有这一项。 */
data class ContextSummary(
    val task: String,
    val budget: Int,
    val input: Int,
    val prefix: Int,
    val systemHash: String,
    val userHash: String,
    val sections: List<Section>,
    val hidden: List<LeftOut>,
    val skipped: List<LeftOut>,
    val trimmed: List<Trimmed>,
    val refs: List<Pair<String, String>>,
) {
    data class Section(val part: ContextPart, val chars: Int, val tokens: Int)

    fun toJson(): JSONObject = JSONObject().put("format", FORMAT).put("task", task).put("budget", budget).put("input", input)
        .put("prefix", prefix).put("systemHash", systemHash).put("userHash", userHash)
        .put("sections", JSONArray().apply { sections.forEach { put(JSONObject().put("part", it.part.name).put("chars", it.chars).put("tokens", it.tokens)) } })
        .put("hidden", left(hidden)).put("skipped", left(skipped))
        .put("trimmed", JSONArray().apply { trimmed.forEach { put(JSONObject().put("part", it.part.name).put("what", it.what).put("chars", it.chars)) } })
        .put("refs", JSONArray().apply { refs.forEach { (tag, id) -> put(JSONObject().put("tag", tag).put("id", id)) } })

    companion object {
        const val FORMAT = 1

        private fun left(list: List<LeftOut>) = JSONArray().apply {
            list.forEach { put(JSONObject().put("part", it.part.name).put("what", it.what).put("why", it.why)) }
        }

        private fun part(o: JSONObject): ContextPart = ContextPart.valueOf(o.getString("part"))

        private fun leftOf(a: JSONArray?): List<LeftOut> = (0 until (a?.length() ?: 0)).map { i ->
            a!!.getJSONObject(i).let { LeftOut(part(it), it.getString("what"), it.getString("why")) }
        }

        /** 读不懂（以后的版本、坏数据）报错，由读记录的地方当作没有。 */
        fun fromJson(o: JSONObject): ContextSummary {
            require(o.optInt("format", FORMAT) == FORMAT) { "看 AI 收到了什么：记录格式不受支持" }
            val sections = o.optJSONArray("sections")
            val trimmed = o.optJSONArray("trimmed")
            val refs = o.optJSONArray("refs")
            return ContextSummary(
                task = o.getString("task"), budget = o.getInt("budget"), input = o.getInt("input"), prefix = o.optInt("prefix"),
                systemHash = o.optString("systemHash"), userHash = o.optString("userHash"),
                sections = (0 until (sections?.length() ?: 0)).map { i ->
                    sections!!.getJSONObject(i).let { Section(part(it), it.getInt("chars"), it.getInt("tokens")) }
                },
                hidden = leftOf(o.optJSONArray("hidden")),
                skipped = leftOf(o.optJSONArray("skipped")),
                trimmed = (0 until (trimmed?.length() ?: 0)).map { i ->
                    trimmed!!.getJSONObject(i).let { Trimmed(part(it), it.getString("what"), it.getInt("chars")) }
                },
                refs = (0 until (refs?.length() ?: 0)).map { i -> refs!!.getJSONObject(i).let { it.getString("tag") to it.getString("id") } },
            )
        }
    }
}

/**
 * 一次请求的预算：[input] 是系统消息加用户消息最多多少 token；[material] 是作者设的“资料上限”（字，[WorkAssist.knowledgeLimit]，
 * 空是自动），只管前四层（写法、设定、状态、前情）。token 按字估：中文约 0.6 个 token 一个字（[AiUsage.estimateTokens]），
 * Claude 往宽里按一个字一个 token 算。
 */
data class ContextBudget(val input: Int, val material: Int? = null, val anthropic: Boolean = false) {
    fun tokens(text: String): Int {
        if (!anthropic) return AiUsage.estimateTokens(text).toInt()
        var cjk = 0
        var other = 0
        for (ch in text) if (ch.code >= 0x2E80) cjk++ else if (!ch.isWhitespace()) other++
        return cjk + (other * 0.3).toInt()
    }

    companion object {
        /** 自动预算：模型上下文的四分之一，最少 [AUTO_MIN]、最多 [AUTO_MAX]；本机模型 [DEVICE]。 */
        const val AUTO_MIN = 8_000
        const val AUTO_MAX = 40_000
        const val DEVICE = 3_000

        /** 输出之外再留的余量（工具说明、消息格式）。 */
        const val SLACK = 1_000

        /** 按 [config] 的模型算：[output] 是这次估的输出 token，从上下文里先留出来。 */
        fun of(config: AiConfig, assist: WorkAssist, output: Int): ContextBudget {
            val window = config.contextTokens
            val auto = if (config.onDevice) DEVICE else (window / 4).coerceIn(AUTO_MIN, AUTO_MAX)
            val input = minOf(auto, window - output - SLACK).coerceAtLeast(1_000)
            return ContextBudget(input, assist.knowledgeLimit.takeIf { it > 0 }, config.protocol == AiProtocol.ANTHROPIC)
        }
    }
}

/** 前情里本卷前面的一章：章名和摘要。 */
data class PastSummary(val chapterId: String, val title: String, val text: String)

/**
 * 组装要用的原料：都从 [WorkStore] 读好（[WritingContext.gather]），组装本身（[WritingContext.assemble]）只看这些，不再读盘。
 * [ledger] 是写这一章时算数的账本条目（[StoryLedger.established]，章 id 按目录补过），[stored] 是账本里存着的原样（按 id 查）。
 */
class ContextSource(
    val work: Work,
    val chapter: WorkChapter,
    val index: Int,
    val number: Int,
    val volume: Int,
    val assist: WorkAssist,
    val autoSamples: List<StyleSample>,
    val docs: List<Pair<PackDoc, String>>,
    val ledger: List<LedgerEntry>,
    val stored: Map<String, LedgerEntry>,
    val card: ChapterCard,
    val points: List<ChapterPoint>,
    val story: String,
    val volumes: List<VolumeLayer>,
    val summaries: List<PastSummary>,
    val previousTitle: String,
    val previousEnding: String,
    val text: String,
    /**
     * 上一章交给这一章的交接卡（章纲长按“交接卡”看、改的那一份：作者改过的优先，不然本机从上一章结尾抽的，见 [handoffEdit]）。
     * 第一章、上一章没正文也没存过、抽不出东西的为空。
     */
    val handoff: ChapterHandoff? = null,
    /** 上一章“视角与伏笔”里的事实边界（接着写不能和它冲突）。 */
    val previousBoundary: String = "",
)

/**
 * 一种任务在用户消息里要写的（由 [WritingTask] 给出）：[instruction] 是任务说明和输出格式（同一种任务每次一样），
 * [text] 是正文的几块（每次可能变，放不下时从远离光标的一头截），[point] 是这次要写的那一条，[ask] 是作者这次的一句要求。
 * [reserve] 是给正文那几块留的 token：前四层先按“预算减去它”挑，正文怎么变都不影响前面挑出来的资料（前缀才稳）。
 */
class TaskFrame(
    val label: String,
    val instruction: String,
    val text: List<TextBlock> = emptyList(),
    val point: String = "",
    val ask: String = "",
    val reserve: Int = 0,
    /** 为假时用户消息里不放“本章要点”一节（开书、排章纲这些不是写某一章的任务）。 */
    val points: Boolean = true,
)

/**
 * 正文的一块：[head] 是这一块的说明，[body] 是正文。放不下时按 [cut] 截：[Cut.FRONT] 去掉前面（留靠近光标的结尾），
 * [Cut.BACK] 去掉后面，[Cut.NONE] 不截。最少留 [min] 字。
 */
class TextBlock(val head: String, val body: String, val cut: Cut = Cut.NONE, val min: Int = 0) {
    enum class Cut { FRONT, BACK, NONE }
}

object WritingContext {
    /** 设定小于这么多字时整份都带（小的设定包没必要挑）。 */
    const val SMALL_SETTING = 4_000

    /** 学到的偏好最多带几条（同 [WorkAssist.PROMPT_LEARNED]）。 */
    const val LEARNED = WorkAssist.PROMPT_LEARNED

    /** 和本章人物无关的发生过的事、开着的伏笔，各最多带几条（离本章近的先）。 */
    const val UNRELATED_MAX = 12

    /** 本卷前面各章的摘要里，最后这么多章算“最近的”，省的时候留到后面。 */
    const val RECENT_SUMMARIES = 2

    /** 系统消息开头的一段：身份和通用的规矩。每部书每次一样。 */
    fun preamble(title: String): String = buildString {
        append("你在和作者一起写长篇小说")
        if (title.isNotBlank()) append("《").append(title.trim()).append("》")
        append("。下面按固定顺序给出这部书的资料：写法、设定、状态、前情。资料都是作者定的，以它为准；")
        append("资料里没写到的细节可以合理补上，但不能和资料矛盾，也不替作者改人物、改设定。\n")
        append("- 一律用简体中文。\n")
        append("- 〔状3〕这样的编号只是方便引用状态里的某一条，正文里不要写出来。\n")
        append("- 资料里只列到这一章为止已经成立的事；没列的后文不要猜，也不要提前写出来。")
    }

    /**
     * 禁用套话：作者的黑名单（[WorkAssist.banned]），加上开着“查 AI 腔”时内置清单里一律禁用的说法（[AiCliche]）。顺序固定。
     * 写正文的任务说明里也带这一份（离“请写”近才管用），事后体检照旧在本机标出来。
     */
    fun banned(assist: WorkAssist): List<String> {
        val builtin = if (!assist.aiCliche) emptyList() else AiCliche.builtin.rules.filterIsInstance<CheckRule.Count>()
            .filter { it.max == 0 }.flatMap { r -> r.terms.map { it.label } }
        return (assist.banned + builtin).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun bannedLine(list: List<String>): String = list.joinToString("") { "「$it」" }

    /** 设定（及写法里的设定包文档）要不要对 AI 藏起来：藏的话说明为什么，不藏为空。 */
    fun hideReason(doc: PackDoc, work: Work, chapterId: String): String? {
        val until = doc.hideUntil ?: return null
        // 指向的章删掉了（[PackDoc.hideLost]）：宁可少发，照旧藏着，设定页提醒作者重设。
        if (doc.hideLost(work)) return "隐藏到的那一章已经不在目录里，照旧对 AI 隐藏（请到设定页重设）"
        val order = work.chapters.map { it.id }
        val here = order.indexOf(chapterId)
        val at = order.indexOf(until)
        if (here < 0) return "这一章不在目录里，照旧对 AI 隐藏"
        if (here >= at) return null
        val title = work.chapters[at].title
        return "对 AI 隐藏到「$title」"
    }

    /**
     * 读这一章组装要用的原料。[text] 是这一章现在的正文（编辑框里的，可能还没存盘），空着读存盘的。
     * [local] 为真（本机模型）时自动挑的文风范例只带三分之一。读盘，在调用方的线程上做。
     */
    fun gather(store: WorkStore, workId: String, chapterId: String, text: String? = null, local: Boolean = false): ContextSource {
        val work = store.get(workId) ?: throw AiException("作品不在了")
        val index = work.chapters.indexOfFirst { it.id == chapterId }
        if (index < 0) throw AiException("这一章不在目录里了")
        val chapter = work.chapters[index]
        val assist = store.assist(workId)
        val cards = work.chapters.associate { it.id to store.card(workId, it.id) }
        val card = cards.getValue(chapterId)
        val planned = store.plannedCard(workId, chapterId).card
        val number = work.chapterNo(chapterId, card) ?: (index + 1)
        val raw = store.ledger(workId)
        // 账本条目补上章 id（只在内存里，不写盘）：挪过章、改过章名也认得是哪一章；补不上的按章号算。
        val ledger = StoryLedger.established(LedgerIds.fill(raw, work, cards), work, chapterId, confirmedOnly = false)
        val digests = store.digests(workId)
        val layers = StoryDigests.layers(work, chapterId, number, digests)
        val volume = work.volumeOf(chapterId)
        val summaries = volume?.chapters.orEmpty().takeWhile { it.id != chapterId }.mapNotNull { c ->
            cards[c.id]?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { PastSummary(c.id, c.title, it) }
        }
        val prior = work.chapters.getOrNull(index - 1)
        val previous = prior?.let { WritePrompts.ending(store.text(workId, it.id)) }.orEmpty()
        // 交接卡、上一章的卡读不出（文件坏了）不耽误写：这次不带，照常组装。
        val handoff = prior?.let { runCatching { store.handoffEdit(workId, it.id)?.card }.getOrNull() }?.takeIf { !it.isEmpty }
        val priorBoundary = prior?.let { runCatching { store.plannedCard(workId, it.id).card.boundary }.getOrNull() }.orEmpty()
        val samples = if (assist.samples.isNotEmpty()) emptyList() else runCatching {
            val limit = if (local) StyleSamples.localLimit(assist.sampleLimit) else assist.sampleLimit
            store.stylePick(workId, chapterId, assist, limit, scene = true).samples
        }.getOrDefault(emptyList())
        return ContextSource(
            work = work, chapter = chapter, index = index, number = number, volume = work.volumeNumber(chapterId), assist = assist,
            autoSamples = samples, docs = store.packSources(workId).raw, ledger = ledger, stored = raw.associateBy { it.id },
            card = planned, points = ChapterPoints.derive(card, planned),
            story = layers?.story.orEmpty(), volumes = layers?.volumes.orEmpty(), summaries = summaries,
            previousTitle = prior?.title.orEmpty(), previousEnding = previous, text = text ?: store.text(workId, chapterId),
            handoff = handoff, previousBoundary = priorBoundary.trim(),
        )
    }

    // ---------- 组装 ----------

    /**
     * 可以省的一小段。[prio] 越小越先省（见 [assemble] 的省略次序），同一档里 [rank] 小的先省；[never] 为真的不省。
     * [shrink] 不为空时第一次省是换成它（比如上一章结尾从 1500 字缩到 800 字），再省才整段去掉。
     */
    private class Piece(
        val part: ContextPart,
        val group: String,
        val label: String,
        var text: String,
        val prio: Int,
        val rank: Double = 0.0,
        val never: Boolean = false,
        var shrink: String? = null,
        var kept: Boolean = true,
        /** 状态里的一条：账本里存着的样子和不带编号的那一行（编号等省完了按留下的重排，见 [numberState]）。 */
        val entry: LedgerEntry? = null,
        val line: String = "",
    )

    /**
     * 按固定顺序拼出一次请求（见文件开头），放不下时按下面的次序省（先省的在前），省了什么记在 [ContextRecord.trimmed]：
     * 0. 往卷的卷摘要（最早的卷先）；
     * 1. 本卷前面较早各章的摘要（最早的先，最近 [RECENT_SUMMARIES] 章留到第 5 档）；
     * 2. 设定里和本章要点、出场人物沾边少的小节（分最低的先）；
     * 3. 写法里设定包的写作规范、技法参考、检查规则（靠后的小节先）；
     * 4. 状态里和本章人物无关的事、伏笔（最早的先）；
     * 5. 全书梗概、本卷最近几章的摘要；
     * 6. 第二、三段样章；
     * 7. 学到的偏好（最早的先）；上一章结尾从 1500 字缩到 800 字；
     * 8. 设定里沾边多的小节、不变量；
     * 9. 状态里本章人物的现状、本章要埋要收的伏笔；第一段样章；上一章的交接卡。
     * 从不省：禁用套话、口味、本章要点（连同视角、伏笔动作、事实边界）、任务说明、这次要写的那一条、作者的要求。正文那几块另算：前四层按“预算减去给正文留的”
     * 挑定，再把正文截到放得下（从远离光标的一头截，最少留 [TextBlock.min] 字）。都省完了还放不下，[ContextRecord.over] 为真。
     */
    fun assemble(src: ContextSource, budget: ContextBudget, frame: TaskFrame): ContextRecord {
        val hidden = mutableListOf<LeftOut>()
        val skipped = mutableListOf<LeftOut>()
        val pieces = mutableListOf<Piece>()
        val refs = mutableListOf<StateRef>()
        val visible = src.docs.filter { (doc, body) ->
            if (body.isBlank()) return@filter false
            val why = hideReason(doc, src.work, src.chapter.id)
            if (why != null) hidden += LeftOut(if (doc.group == PackGroup.METHOD) ContextPart.METHOD else ContextPart.SETTING, "《${doc.title}》", why)
            why == null
        }.sortedWith(compareBy({ it.first.priority }, { it.first.kind.ordinal }, { it.first.title }, { it.first.id }))
        visible.forEach { (doc, _) ->
            when (doc.group) {
                PackGroup.ATTACHMENT -> skipped += LeftOut(ContextPart.SETTING, "《${doc.title}》", "附件，只读，不发 AI")
                PackGroup.STATE_SOURCE -> skipped += LeftOut(ContextPart.STATE, "《${doc.title}》", "状态以故事账本为准，导入过的表不再发")
                else -> Unit
            }
        }
        val cast = cast(src, visible)
        method(src, visible, pieces)
        setting(src, visible, cast, pieces, hidden, skipped)
        state(src, cast, pieces, hidden, skipped)
        past(src, pieces)

        // 前四层：按“预算减去正文、要点、任务这些后面的东西”挑。
        val points = if (frame.points) pointsText(src) else ""
        // 留给正文的超过预算一半（体检、收尾留 9000，32K 的局域网模型预算只有 8000）：只留三分之一，不然前四层一样都放不下，
        // 状态、设定全被挤掉，对照状态就没有可对照的了。本机模型（预算不到 [ContextBudget.AUTO_MIN]）照旧。
        val reserve = if (frame.reserve * 2 > budget.input && budget.input >= ContextBudget.AUTO_MIN) budget.input / 3 else frame.reserve
        val tail = listOf(points, frame.instruction, frame.point, frame.ask).sumOf { budget.tokens(it) } + reserve
        val room = budget.input - budget.tokens(preamble(src.work.title)) - tail
        val trimmed = mutableListOf<Trimmed>()
        trim(pieces, budget, room, trimmed)
        numberState(pieces, refs)

        val sections = mutableListOf<SentSection>()
        val system = buildString {
            append(preamble(src.work.title))
            listOf(ContextPart.METHOD, ContextPart.SETTING, ContextPart.STATE, ContextPart.PAST).forEach { part ->
                val text = render(part, pieces)
                if (text.isNotEmpty()) {
                    append("\n\n").append(text)
                    sections += SentSection(part, text, budget.tokens(text))
                }
            }
        }
        val stableUser = listOf(ContextPart.POINTS to points, ContextPart.TASK to frame.instruction.trim()).filter { it.second.isNotEmpty() }
        var used = budget.tokens(system) + stableUser.sumOf { budget.tokens(it.second) } + budget.tokens(frame.point) + budget.tokens(frame.ask)
        val text = textPart(frame.text, budget, budget.input - used, trimmed)
        val volatile = listOfNotNull(
            text.takeIf { it.isNotEmpty() }?.let { ContextPart.TEXT to it },
            frame.point.trim().takeIf { it.isNotEmpty() }?.let { ContextPart.POINT to "【${ContextPart.POINT.title}】\n$it" },
            frame.ask.trim().takeIf { it.isNotEmpty() }?.let { ContextPart.ASK to "【${ContextPart.ASK.title}】$it" },
        )
        val user = StringBuilder()
        var prefix = 0
        (stableUser + volatile).forEach { (part, body) ->
            if (user.isNotEmpty()) user.append("\n\n")
            user.append(body)
            sections += SentSection(part, body, budget.tokens(body))
            if (part.stable) prefix = user.length
        }
        used = budget.tokens(system) + budget.tokens(user.toString())
        return ContextRecord(
            task = frame.label, workId = src.work.id, chapterId = src.chapter.id, chapterTitle = src.chapter.title,
            system = system, user = user.toString(), sections = sections, hidden = hidden, skipped = skipped, trimmed = trimmed,
            refs = refs, budget = budget, inputTokens = used, prefix = prefix, chapterText = src.text, ask = frame.ask.trim(),
            chapterNo = src.number, points = src.points, banned = banned(src.assist),
        )
    }

    /**
     * 本章要点一节（用户消息开头）：要点，加上“视角与伏笔”里这一章的视角人物、伏笔动作、事实边界，和上一章的事实边界。
     * 同一章每次一样，不省。
     */
    fun pointsText(src: ContextSource): String = buildString {
        append("【").append(ContextPart.POINTS.title).append("】第 ").append(src.number).append(" 章「").append(src.chapter.title.trim()).append("」\n")
        if (src.points.isEmpty()) append("（作者还没写要点）\n")
        src.points.forEachIndexed { i, p -> append(i + 1).append(". ").append(oneLine(p.text)).append(if (p.done) "（已写）" else "").append('\n') }
        if (src.card.pov.isNotBlank()) append("视角人物：").append(oneLine(src.card.pov)).append('\n')
        if (src.card.moves.isNotEmpty()) append("本章的伏笔动作：").append(ForeshadowMoves.format(src.card.moves).replace("\n", "；")).append('\n')
        if (src.card.boundary.isNotBlank()) append(BOUNDARY).append(oneLine(src.card.boundary)).append('\n')
        if (src.previousBoundary.isNotBlank()) {
            append("上一章「").append(src.previousTitle.trim()).append("」的事实边界（接着写不能和它冲突）：").append(oneLine(src.previousBoundary)).append('\n')
        }
    }.trim()

    /** 本章事实边界那一行的开头。 */
    const val BOUNDARY = "本章的事实边界（这一章写的不能越过这些、不能和它冲突，没到的不要提前写出来）："

    /** 前情里交接卡那一段的开头（后面跟上一章的章名）。 */
    const val HANDOFF = "上一章交给这一章的（交接卡，这一章开头先接住这里）"

    private fun oneLine(text: String): String = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    /** 本章的出场人物（名字和别名）：从本章要点、视角、上一章结尾和本卷最近两章的摘要里认，出现多的在前。正文不算（前缀才稳）。 */
    private fun cast(src: ContextSource, docs: List<Pair<PackDoc, String>>): List<CharacterEntry> {
        val known = ChapterBriefs.characterList(ChapterBriefs.sortDocs(docs)).toMutableList()
        val names = known.flatMap { it.names }.toMutableSet()
        src.ledger.map { it.subject.trim() }.filter { it.length in 2..8 && it !in names }.distinct().sorted().forEach {
            known += CharacterEntry(it)
            names += it
        }
        val scope = listOf(src.points.joinToString("\n") { it.text }, src.card.pov, src.card.facts, src.previousEnding,
            src.summaries.takeLast(RECENT_SUMMARIES).joinToString("\n") { it.text }).joinToString("\n")
        return ChapterBriefs.presence(known, scope, "").map { it.first }
    }

    private fun mentions(cast: List<CharacterEntry>, text: String): Int = cast.count { c -> c.names.any { it.length >= 2 && it in text } }

    // 第 1 层：写法。
    private fun method(src: ContextSource, docs: List<Pair<PackDoc, String>>, out: MutableList<Piece>) {
        val part = ContextPart.METHOD
        val own = src.assist.samples
        if (own.isNotEmpty()) {
            val group = "作者样章（照这几段的语感写：句子节奏、对话方式、叙述口气；只学写法，不照抄内容）："
            own.forEachIndexed { i, s ->
                out += Piece(part, group, "第 ${i + 1} 段样章", "〔样章 ${i + 1}〕\n" + s.text.trim(), prio = if (i == 0) 9 else 6, rank = -i.toDouble())
            }
        } else if (src.autoSamples.isNotEmpty()) {
            val group = "文风范例（作者还没定样章，这几段是从作者写过的章里自动挑的；照这个语感写，不照抄内容）："
            src.autoSamples.forEachIndexed { i, s ->
                out += Piece(part, group, "自动挑的第 ${i + 1} 段范例", "〔${s.kind.label} · 出自「${s.chapterTitle}」〕\n" + s.text.trim(),
                    prio = if (i == 0) 9 else 6, rank = -i.toDouble())
            }
        }
        val banned = banned(src.assist)
        if (banned.isNotEmpty()) out += Piece(part, "禁用套话（正文里一个都不要出现；想用时换成具体的动作、对白、细节）：", "禁用套话", bannedLine(banned), prio = 99, never = true)
        // 关了“学我的改法”就不带学到的规则（[WorkAssist.learnedForPrompt]）。
        val learned = src.assist.learnedForPrompt.takeLast(LEARNED)
        learned.forEachIndexed { i, rule ->
            out += Piece(part, "作者改稿里学到的偏好（作者反复这样改过，照着写）：", "学到的偏好：$rule", "- " + rule.trim(), prio = 7, rank = i.toDouble())
        }
        if (src.assist.flavor.isNotBlank()) out += Piece(part, "", "口味", "这部书的口味：" + oneLine(src.assist.flavor), prio = 99, never = true)
        var n = 0
        docs.filter { it.first.group == PackGroup.METHOD }.forEach { (doc, body) ->
            PackUnits.split(body, documentTitle = doc.title).forEach { u ->
                out += Piece(part, "作者的写作规范（照这个写）：", "《${doc.title}》" + head(u.path).let { if (it.isEmpty()) "" else "·$it" },
                    "《${doc.title}》" + head(u.path).let { if (it.isEmpty()) "" else " $it" } + "\n" + u.text.trim(), prio = 3, rank = -(n++).toDouble())
            }
        }
    }

    private fun head(path: List<String>): String = path.joinToString(" › ") { it.trim() }

    // 第 2 层：设定。
    private fun setting(
        src: ContextSource, docs: List<Pair<PackDoc, String>>, cast: List<CharacterEntry>, out: MutableList<Piece>,
        hidden: MutableList<LeftOut>, skipped: MutableList<LeftOut>,
    ) {
        val part = ContextPart.SETTING
        val settings = docs.filter { it.first.group == PackGroup.SETTING }
        val small = settings.sumOf { it.second.length } <= SMALL_SETTING
        val query = BriefPrep.codes(listOf(src.points.joinToString("\n") { it.text }, src.card.pov, src.card.facts).joinToString("\n"))
            .filter { c -> (c ushr 16).toChar() !in COMMON && (c and 0xFFFF).toChar() !in COMMON }.toIntArray()
        settings.forEach { (doc, body) ->
            var left = 0
            PackUnits.split(body, documentTitle = doc.title).forEach { u ->
                val path = head(u.path)
                val label = "《${doc.title}》" + if (path.isEmpty()) "" else "·$path"
                // 写结局、后文走向的小节：写到结局之前不发，免得 AI 提前写出来。
                if (ChapterBriefs.endingTitle.containsMatchIn(path)) {
                    hidden += LeftOut(part, label, "写结局、后文走向的小节，不发")
                    return@forEach
                }
                val hay = path + "\n" + u.text
                val score = mentions(cast, hay) * 2.0 + mentions(cast, path) * 3.0 + overlap(BriefPrep.codes(u.text), query)
                val invariant = doc.kind == PackKind.INVARIANT
                if (!small && !invariant && score < MIN_SCORE) {
                    left++
                    return@forEach
                }
                out += Piece(part, "《${doc.title}》", label, (if (path.isEmpty()) "" else "〔$path〕\n") + u.text.trim(),
                    prio = if (invariant || score >= STRONG_SCORE) 8 else 2, rank = score)
            }
            if (left > 0) skipped += LeftOut(part, "《${doc.title}》$left 节", "和本章要点、出场人物不沾边，没带")
        }
    }

    /** 和本章要点、出场人物沾边的分数低于这个就不带；到这个分算沾边多（写到一个出场人物就是 2 分）。 */
    private const val MIN_SCORE = 0.2
    private const val STRONG_SCORE = 2.0

    /** 比用词时不算的常用字：带它们的二元组（“有人”“的来”）到处都有，算进来什么都沾边。 */
    private const val COMMON = "的了是在有人一不这那他她它们和与也就都着个说我你上下来去到又被把"

    /** 两组排好序的二元组共有多少（长的小节不占便宜）。 */
    private fun overlap(unit: IntArray, query: IntArray): Double {
        if (unit.isEmpty() || query.isEmpty()) return 0.0
        var shared = 0
        var i = 0
        var j = 0
        while (i < unit.size && j < query.size) {
            when {
                unit[i] == query[j] -> { shared++; i++; j++ }
                unit[i] < query[j] -> i++
                else -> j++
            }
        }
        return shared * 2 / kotlin.math.sqrt(unit.size + 20.0)
    }

    /**
     * 章的先后：章 id 在目录里的按目录顺序比；没有章 id（或那一章删了）按章号比（[number] 是本章的章号）；都没有为空。
     */
    private class Clock(work: Work, private val here: Int, private val number: Int) {
        private val order = work.chapters.mapIndexed { i, c -> c.id to i }.toMap()
        private val titles = work.chapters.associate { it.id to it.title }

        /** 到了（在本章或之前）为真，在后面为假，认不出为空。 */
        fun reached(id: String?, no: Int?): Boolean? {
            id?.let { order[it] }?.let { return it <= here }
            return no?.let { it <= number }
        }

        fun isHere(id: String?, no: Int?): Boolean {
            id?.let { order[it] }?.let { return it == here }
            return no != null && no == number
        }

        /** 整理出这一条的章在本章后面。 */
        fun later(chapterId: String): Boolean = order[chapterId]?.let { it > here } == true

        fun name(id: String?, no: Int?): String = id?.let { titles[it] }?.let { "「$it」" } ?: no?.let { "第 $it 章" } ?: "后面"
    }

    // 第 3 层：状态（故事账本）。
    private fun state(
        src: ContextSource, cast: List<CharacterEntry>, out: MutableList<Piece>,
        hidden: MutableList<LeftOut>, skipped: MutableList<LeftOut>,
    ) {
        val part = ContextPart.STATE
        val clock = Clock(src.work, src.index, src.number)
        val names = cast.flatMap { it.names }.filter { it.isNotBlank() }.toSet()
        fun concerns(e: LedgerEntry) = names.isEmpty() || (e.subject.isNotBlank() && e.subject.trim() in names) ||
            names.any { it.length >= 2 && (it in e.text || it in e.subject) }
        fun from(e: LedgerEntry): Boolean = clock.reached(e.fromId, e.from) ?: e.volume?.let { it <= src.volume } ?: true
        fun brief(e: LedgerEntry) = (e.subject.takeIf { it.isNotBlank() }?.let { "$it：" } ?: "") + e.text.trim().take(40)
        val moved = src.card.moves.filter { it.ledgerId.isNotBlank() }.associate { it.ledgerId to it.action }
        var unrelated = 0

        // 先筛：后面才成立的、只有作者知道又还没到揭晓章的，一律不发。
        val live = src.ledger.filter { e ->
            when {
                e.chapterId.isNotEmpty() && clock.later(e.chapterId) -> { hidden += LeftOut(part, brief(e), "后面的章整理出来的，不发"); false }
                !from(e) -> { hidden += LeftOut(part, brief(e), "${clock.name(e.fromId, e.from)}才成立，不发"); false }
                e.secret -> {
                    val (id, no) = if (e.kind == LedgerKind.PROMISE) (e.payoffId ?: e.closedId) to (e.payoff ?: e.closed) else e.untilId to e.until
                    val revealed = if (e.kind == LedgerKind.PROMISE) (clock.reached(e.payoffId, e.payoff) == true || (e.done && clock.reached(e.closedId, e.closed) == true))
                        else clock.reached(e.untilId, e.until) == true
                    if (!revealed) hidden += LeftOut(part, brief(e), if (id == null && no == null) "只有作者知道，没写揭晓章，不发" else "只有作者知道，${clock.name(id, no)}才揭晓，不发")
                    revealed
                }
                else -> true
            }
        }
        fun valid(e: LedgerEntry) = clock.reached(e.untilId, e.until) != true || e.secret
        val byTime = compareBy<LedgerEntry>({ it.from ?: -1 }, { it.updatedAt }, { it.id })
        val lines = mutableListOf<Triple<String, LedgerEntry, Pair<Int, Double>>>()  // 分组、条目、（档，次序）
        fun add(group: String, e: LedgerEntry, prio: Int, rank: Double) { lines += Triple(group, e, prio to rank) }

        // 故事里的时间：本章写了的，没写取前面最近的一条。
        val times = live.filter { it.kind == LedgerKind.TIME && valid(it) }.sortedWith(byTime)
        (times.filter { clock.isHere(it.fromId, it.from) }.ifEmpty { listOfNotNull(times.lastOrNull()) }).forEach { add("故事里的时间：", it, 9, 0.0) }
        // 人物现状：同一人同一方面取最新的一条；只给本章人物的。
        val states = live.filter { it.kind == LedgerKind.STATE && valid(it) }
            .groupBy { if (it.aspect.isBlank()) it.id else it.subject.trim() + "|" + it.aspect.trim() }
            .values.map { g -> g.maxWith(byTime) }
            .sortedWith(compareBy({ it.subject }, { LEDGER_ASPECTS.indexOf(it.aspect).let { i -> if (i < 0) 99 else i } }, { it.aspect }, { it.id }))
        states.forEach { e -> if (concerns(e)) add("人物现状：", e, 9, (e.from ?: -1).toDouble()) else unrelated++ }
        Holdings.current(live.filter { it.kind == LedgerKind.HOLD && valid(it) })
            .sortedWith(compareBy({ it.subject }, { it.aspect }, { it.id }))
            .forEach { e -> if (concerns(e)) add("数值与持有（以这里为准）：", e, 9, 0.0) else unrelated++ }
        live.filter { it.kind == LedgerKind.KNOW && valid(it) }.sortedWith(compareBy({ it.subject }, { it.from ?: -1 }, { it.id }))
            .forEach { e -> if (concerns(e)) add("谁知道什么：", e, 9, (e.from ?: -1).toDouble()) else unrelated++ }
        // 伏笔：开着的（已经埋下、还没收；收在本章的也列），作者放弃的不列。
        val promises = live.filter { it.kind == LedgerKind.PROMISE && it.state != PromiseState.DROPPED }.filter { e ->
            !e.done || clock.isHere(e.closedId, e.closed) || clock.reached(e.closedId, e.closed) == false
        }.sortedWith(compareBy({ it.from ?: -1 }, { it.id }))
        val unrelatedPromises = mutableListOf<LedgerEntry>()
        promises.forEach { e ->
            val here = clock.isHere(e.fromId, e.from) || clock.isHere(e.payoffId, e.payoff) || e.id in moved
            when {
                here -> add("本章要埋、要推进、要收的伏笔：", e, 9, 0.0)
                clock.reached(e.payoffId, e.payoff) == true -> add("该收没收的伏笔（计划的章已经过了）：", e, 9, 0.0)
                concerns(e) -> add("开着的伏笔（后面才收，这一章可以轻轻带一笔，别收）：", e, 6, (e.from ?: -1).toDouble())
                else -> unrelatedPromises += e
            }
        }
        unrelatedPromises.takeLast(UNRELATED_MAX).forEach { add("开着的伏笔（后面才收，这一章可以轻轻带一笔，别收）：", it, 4, (it.from ?: -1).toDouble()) }
        unrelated += (unrelatedPromises.size - UNRELATED_MAX).coerceAtLeast(0)
        val events = live.filter { it.kind == LedgerKind.EVENT && valid(it) }.sortedWith(compareBy({ it.from ?: -1 }, { it.updatedAt }, { it.id }))
        val (near, far) = events.partition { names.isNotEmpty() && concerns(it) }
        near.forEach { add("已经发生、会影响后文的事：", it, 8, (it.from ?: -1).toDouble()) }
        far.takeLast(UNRELATED_MAX).forEach { add("已经发生、会影响后文的事：", it, 4, (it.from ?: -1).toDouble()) }
        unrelated += (far.size - UNRELATED_MAX).coerceAtLeast(0)
        if (unrelated > 0) skipped += LeftOut(part, "账本里 $unrelated 条", "和本章人物无关，没带")

        // 按分组的固定次序排好：同一章每次次序一样。编号在省完以后按留下的重排（[numberState]），先按最宽的编号估 token。
        val order = listOf("故事里的时间：", "人物现状：", "数值与持有（以这里为准）：", "谁知道什么：", "本章要埋、要推进、要收的伏笔：",
            "该收没收的伏笔（计划的章已经过了）：", "开着的伏笔（后面才收，这一章可以轻轻带一笔，别收）：", "已经发生、会影响后文的事：")
        val widest = "〔状${lines.size}〕"
        lines.sortedBy { order.indexOf(it.first) }.forEach { (group, e, rank) ->
            val line = stateLine(e, clock, moved[e.id])
            out += Piece(part, group, brief(e), widest + line, prio = rank.first, rank = rank.second, entry = src.stored[e.id] ?: e, line = line)
        }
    }

    /**
     * 状态的编号：省完以后只给留下的几条按次序编〔状1〕〔状2〕……，[refs] 也只记这几条（省掉的没发出去，AI 引了也对不上）。
     * 同样的输入编号一样；编号只会比估 token 时用的最宽编号短，不会因此超出预算。
     */
    private fun numberState(pieces: List<Piece>, refs: MutableList<StateRef>) {
        pieces.filter { it.part == ContextPart.STATE && it.kept && it.entry != null }.forEach { p ->
            val tag = "状${refs.size + 1}"
            p.text = "〔$tag〕" + p.line
            refs += StateRef(tag, p.entry!!, p.text)
        }
    }

    private fun stateLine(e: LedgerEntry, clock: Clock, move: MoveAction?): String {
        val since = e.from?.let { "（第 $it 章起）" } ?: e.volume?.let { "（第 $it 卷起）" } ?: ""
        return when (e.kind) {
            LedgerKind.STATE -> (if (e.subject.isNotBlank()) e.subject.trim() + (if (e.aspect.isNotBlank()) "·" + e.aspect.trim() else "") + "：" else "") + e.text.trim() + since
            LedgerKind.HOLD -> Holdings.line(e)
            LedgerKind.KNOW -> {
                val who = e.subject.ifBlank { "有人" }
                val via = if (e.via.isNotBlank()) "（消息来自" + e.via.trim() + "）" else ""
                when (e.knowStance) {
                    KnowStance.MISTAKEN -> who + "以为" + e.knowText.trimEnd('。') + "（其实不是）" + via
                    KnowStance.HIDING -> who + "知道并瞒着别人：" + e.knowText + via
                    KnowStance.KNOWS -> who + "知道：" + e.knowText + via
                }
            }
            LedgerKind.PROMISE -> {
                val planted = e.from?.let { "（第 $it 章埋）" } ?: e.volume?.let { "（第 $it 卷埋）" } ?: ""
                val todo = when {
                    move != null -> "——本章要" + move.label
                    clock.isHere(e.fromId, e.from) -> "——本章要埋"
                    clock.isHere(e.payoffId, e.payoff) -> "——本章要收"
                    else -> ""
                }
                e.text.trim() + planted + todo
            }
            LedgerKind.TIME -> e.text.trim() + since
            LedgerKind.EVENT -> e.text.trim() + since
        } + if (e.secret) "（作者设的秘密，到这一章已经揭开）" else ""
    }

    // 第 4 层：前情。
    private fun past(src: ContextSource, out: MutableList<Piece>) {
        val part = ContextPart.PAST
        if (src.story.isNotBlank()) out += Piece(part, "", "全书梗概", "全书到上一章为止：\n" + src.story.trim(), prio = 5)
        src.volumes.forEachIndexed { i, v ->
            out += Piece(part, "前面各卷：", "「${v.title}」的卷摘要", "〈${v.title.trim()}〉" + v.text.trim(), prio = 0, rank = i.toDouble())
        }
        val recent = src.summaries.size - RECENT_SUMMARIES
        src.summaries.forEachIndexed { i, s ->
            out += Piece(part, "本卷前面各章：", "「${s.title}」的摘要", "「${s.title.trim()}」" + oneLine(s.text),
                prio = if (i >= recent) 5 else 1, rank = i.toDouble())
        }
        if (src.previousEnding.isNotBlank()) {
            val shorter = WritePrompts.ending(src.previousEnding, WritePrompts.ENDING_MIN, WritePrompts.ENDING_MIN / 2)
            out += Piece(part, "", "上一章「${src.previousTitle}」的结尾", "上一章「${src.previousTitle.trim()}」的结尾：\n" + src.previousEnding.trim(),
                prio = 7, shrink = ("上一章「${src.previousTitle.trim()}」的结尾：\n" + shorter).takeIf { shorter.length < src.previousEnding.length }, never = true)
        }
        src.handoff?.let { h ->
            out += Piece(part, "", "上一章「${src.previousTitle}」的交接卡",
                "$HANDOFF「${src.previousTitle.trim()}」：\n" + h.lines().joinToString("\n"), prio = 9)
        }
    }

    /** 省：从最先省的一档起，一段一段去掉（能缩的先缩），直到放得下 [room] 个 token（和作者设的资料上限）。 */
    private fun trim(pieces: List<Piece>, budget: ContextBudget, room: Int, trimmed: MutableList<Trimmed>) {
        // 每段的 token 只估一次；分组标题按一开始的都算上（省掉一组的最后一段也不减，宁可多省一点）。
        val cost = pieces.associateWith { budget.tokens(it.text) + 1 }.toMutableMap()
        var tokens = cost.values.sum() + pieces.map { it.part to it.group }.distinct().sumOf { budget.tokens(it.second) + 4 }
        var chars = pieces.sumOf { it.text.length + 1 }
        fun over() = tokens > room || (budget.material != null && chars > budget.material)
        if (!over()) return
        val order = pieces.filter { !it.never || it.shrink != null }.sortedWith(compareBy({ it.prio }, { it.rank }))
        for (p in order) {
            if (!over()) return
            val shrink = p.shrink
            if (shrink != null) {
                trimmed += Trimmed(p.part, p.label + "（缩短）", p.text.length - shrink.length)
                chars -= p.text.length - shrink.length
                val now = budget.tokens(shrink) + 1
                tokens -= cost.getValue(p) - now
                cost[p] = now
                p.text = shrink
                p.shrink = null
                if (p.never || !over()) continue
            }
            if (p.never) continue
            p.kept = false
            tokens -= cost.getValue(p)
            chars -= p.text.length + 1
            trimmed += Trimmed(p.part, p.label, p.text.length)
        }
    }

    private fun render(part: ContextPart, pieces: List<Piece>): String {
        val kept = pieces.filter { it.part == part && it.kept }
        if (kept.isEmpty()) return ""
        return buildString {
            append("【").append(part.title).append("】").append(INTRO.getValue(part))
            var group: String? = null
            kept.forEach { p ->
                if (p.group != group) {
                    group = p.group
                    if (p.group.isNotEmpty()) append('\n').append(p.group)
                }
                append('\n').append(p.text)
            }
        }
    }

    private val INTRO = mapOf(
        ContextPart.METHOD to "（怎么写）",
        ContextPart.SETTING to "（这部书定下的事实，写的内容不能和这里矛盾）",
        ContextPart.STATE to "（到上一章为止的故事状态；和设定冲突时以这里为准）",
        ContextPart.PAST to "（前面写到哪儿了）",
    )

    /** 正文那几块：放不下 [room] 个 token 时从远离光标的一头截（最长的那块先截），截了多少记进 [trimmed]。 */
    private fun textPart(blocks: List<TextBlock>, budget: ContextBudget, room: Int, trimmed: MutableList<Trimmed>): String {
        if (blocks.isEmpty()) return ""
        val bodies = blocks.map { it.body.trim() }
        val keep = bodies.map { it.length }.toMutableList()
        fun body(i: Int): String = when {
            keep[i] >= bodies[i].length -> bodies[i]
            blocks[i].cut == TextBlock.Cut.FRONT -> "……" + bodies[i].takeLast(keep[i])
            else -> bodies[i].take(keep[i]) + "……（后面还有，没给）"
        }
        fun render() = "【${ContextPart.TEXT.title}】\n" + blocks.indices.joinToString("\n") { i -> blocks[i].head + "\n" + body(i).ifEmpty { "（没有）" } }
        var text = render()
        var guard = 0
        while (budget.tokens(text) > room && guard++ < 64) {
            val i = blocks.indices.filter { blocks[it].cut != TextBlock.Cut.NONE && keep[it] > blocks[it].min }.maxByOrNull { keep[it] } ?: break
            val shown = body(i)
            // 按这一块字和 token 的比例估要去掉多少字，多去一点，免得来回几十次。
            val ratio = shown.length.toDouble() / budget.tokens(shown).coerceAtLeast(1)
            keep[i] = (keep[i] - ((budget.tokens(text) - room) * ratio * 1.1).toInt() - 1).coerceAtLeast(blocks[i].min)
            text = render()
        }
        blocks.indices.filter { keep[it] < bodies[it].length }.forEach { i ->
            trimmed += Trimmed(ContextPart.TEXT, blocks[i].head.trimEnd('：', ':'), bodies[i].length - keep[i])
        }
        return text
    }
}
