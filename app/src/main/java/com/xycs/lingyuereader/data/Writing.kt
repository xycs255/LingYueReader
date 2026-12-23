package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 一章的状态：以前是细纲、草稿、修订、定稿四样，定稿后正文锁定。写作模式 v2 没有定稿锁：写作台“收好”就记成 [FINAL]，
 * 显示成“已收尾”，以后照样能改。存盘照旧按名字存（旧数据、旧备份照读），文风范例只从已收尾的章里挑、卷写完了没有，照旧按它判断。
 */
enum class ChapterStatus(val label: String) { OUTLINE("细纲"), DRAFT("草稿"), REVISION("修订"), FINAL("已收尾") }

/**
 * 一章算不算“已收尾”：全书只按这一个判断（作品页进度环和“已收尾 N / 共 M 章”、色块、章纲的状态点和卷上的计数、
 * 文风范例、“卷写完了没有”）。就是状态记成 [ChapterStatus.FINAL]：写作台“收尾 → 收好”记上，撤回收尾改回修订；
 * 导入时文件名写着“已定”的、以前手动定稿的也是。收好以后又改过正文的仍算已收尾，另用小红点、“收尾后改过”提示
 * （[ChapterSyncs.editedAfterWrap]）。
 */
val WorkChapter.wrapped: Boolean get() = status == ChapterStatus.FINAL

/** 作品里的一章。正文另存一个文件，这里只记章名、字数、最后修改时间和状态。 */
data class WorkChapter(
    val id: String,
    val title: String,
    val words: Int = 0,
    val updatedAt: Long = 0,
    val status: ChapterStatus = ChapterStatus.OUTLINE,
)

/**
 * 一章的细纲卡：细纲只划事实边界，不管怎么写。
 * [facts] 本章发生了什么、结果是什么；[boundary] 后文承接时不能与之冲突的点；[pov] 视角人物；
 * [countdown] 章首的倒计时；[hook] 章末钩子；[threads] 推进了哪几条线。
 */
data class ChapterCard(
    val facts: String = "",
    val boundary: String = "",
    val pov: String = "",
    val countdown: String = "",
    val hook: String = "",
    val threads: String = "",
    /** 写完以后的本章摘要（发生了什么、结果、留下什么）：写后面的章时当前情带给 AI。 */
    val summary: String = "",
    /** 细纲章号：发布章号顺延（比如大场面拆成上下章）以后，设定里的“第几章”按它算。空着按章名、目录顺序。 */
    val plan: String = "",
    /** 从卷纲细纲自动提取时，前六项的指纹；作者改过前六项就对不上了，以后不再跟着细纲变。0 表示不是提取的。 */
    val auto: Int = 0,
    /** 独立于正文的修改时间；恢复旧备份时不能用正文时间覆盖后来写的细纲。 */
    val updatedAt: Long = 0,
    /**
     * 节拍：一行一拍，写这一章的哪一步（比如“沈默赶到渡口，发现船不见了（800字）”），见 [Beats]。
     * 不算进 [auto] 的指纹：节拍是作者自己拆的，细纲文档改了也不跟着变。
     */
    val beats: String = "",
    /** 哪几拍已经写进正文（拍的序号，从 1 数）。节拍条数变了就清空，见 [withBeats]。 */
    val beatsDone: List<Int> = emptyList(),
    /**
     * 前六项是以前“一键写本章”时 AI 拟的，作者还没确认：细纲卡上挂“AI 拟的”小标签（草稿页删了，旧数据照读）。
     * 作者在细纲卡里改过这几项或点了确认就清掉。和 [auto] 分开：[auto] 是从细纲文档提取的指纹，文档改了要跟着变；
     * AI 拟的是存死的一份，不跟细纲文档变，只等作者看。
     */
    val aiOutline: Boolean = false,
    /** 节拍是以前一键写本章时 AI 拆的，作者还没确认（改过节拍或点了确认就清掉，见 [withBeats]）。 */
    val aiBeats: Boolean = false,
    /**
     * 本章改变了什么：一两句话，写这一章过后人物关系、处境、知道的事有什么变化。连写几百章容易出“热闹了一章、什么都没变”的水章，
     * 写明这一项，写正文时放进任务卡。不算进 [auto] 的指纹（细纲文档里没有这一项）。
     */
    val change: String = "",
    /** 伏笔动作：这一章对哪些伏笔做什么（埋、推进、回收、暂缓），见 [ForeshadowMoves]。同样不算进 [auto] 的指纹。 */
    val moves: List<ForeshadowMove> = emptyList(),
    /**
     * 本章摘要过期了：定稿章解锁改过、重新定稿时标上（见 [FinalCascade]），下次收尾或作者改摘要时重新写。
     * 摘要一改就清掉（[WorkStore.saveCard]、[WorkStore.updateCard]）。
     */
    val summaryStale: Boolean = false,
    /**
     * 本章要点（写作模式 v2 的章纲），见 [ChapterPoints]。空（null）是还没存过要点：旧卡、没写过要点的章都是这样，
     * 这时按旧细纲推导（[ChapterPoints.derive]），不写盘；作者一改就存下来，最多 [ChapterPoints.MAX] 条。旧字段照留。
     */
    val points: List<ChapterPoint>? = null,
    /**
     * 体检（写作模式 v2）里作者点了“不改”的几条（[com.xycs.lingyuereader.CheckItem.key]：哪一类、哪条规则、所在的那一句），
     * 这一章以后体检不再列；那一句改了，键就对不上，又会列出来。最多 [CHECK_SKIPS] 条，留最近的。旧卡没有，读成空的。
     */
    val checkSkips: List<String> = emptyList(),
) {
    /** 写之前的六项是不是都空着：判断要不要从细纲提取、算不算作者手写的细纲时看它。 */
    val outlineEmpty: Boolean get() = listOf(facts, boundary, pov, countdown, hook, threads).all { it.isBlank() }

    /** 细纲卡是不是空的：六项和节拍都没写；摘要不算。只写了节拍也算有内容。 */
    val isEmpty: Boolean get() = outlineEmpty && beats.isBlank()

    /**
     * 把 AI 拟的细纲补进来：[planned] 是写之前这一章实际用的细纲卡（含从细纲文档提取的项），已经有的项照旧，只补空着的；
     * 补完就是一份存死的卡（[auto] 清零，不再跟细纲文档变），标成 AI 拟的、待作者确认。摘要、细纲章号、节拍不动。
     */
    fun withAiOutline(planned: ChapterCard, ai: ChapterCard): ChapterCard = copy(
        facts = planned.facts.ifBlank { ai.facts },
        boundary = planned.boundary.ifBlank { ai.boundary },
        pov = planned.pov.ifBlank { ai.pov },
        countdown = planned.countdown.ifBlank { ai.countdown },
        hook = planned.hook.ifBlank { ai.hook },
        threads = planned.threads.ifBlank { ai.threads },
        change = planned.change.ifBlank { ai.change },
        moves = planned.moves.ifEmpty { ai.moves },
        auto = 0,
        aiOutline = true,
    )

    /** 记下一条体检“不改”（[checkSkips]）：去重，最多留最近 [CHECK_SKIPS] 条。 */
    fun skipCheck(key: String): ChapterCard = copy(checkSkips = (checkSkips - key + key).takeLast(CHECK_SKIPS))

    companion object {
        /** 一章最多记多少条体检“不改”。 */
        const val CHECK_SKIPS = 200
    }
}

/** 变更登记的种类。UNLOCK、FINALIZE 是以前定稿锁的“解锁修改”“定稿”（第 7 步之四去掉了锁），名字照旧存，显示成改回修订、收尾。 */
enum class ChangeKind(val label: String) { UNLOCK("改回修订"), FINALIZE("收尾"), CANON("设定变更"), CASCADE("改定稿后核对") }

/**
 * 一条变更登记：哪一章、为什么改。[canon] 为真表示改动涉及不变量或设定，要同步改设定包（不变量、细纲、人物档案、察觉表），
 * 改完标 [synced]。
 */
data class ChangeEntry(
    val id: String,
    val at: Long,
    val kind: ChangeKind,
    val chapterId: String = "",
    val chapterTitle: String = "",
    val reason: String = "",
    val canon: Boolean = false,
    val synced: Boolean = false,
    /** 解锁时正文的指纹（[ChapterSyncs.hash]）：重新定稿时比一比，改过才做级联核对（[FinalCascade]）。旧登记没有，为空。 */
    val textHash: Int? = null,
    /**
     * 解锁时细纲卡摘要的指纹：重新定稿时摘要已经换过（收尾写了新摘要）就不再标过期（[FinalCascade]）。旧登记没有，为空。
     */
    val summaryHash: Int? = null,
) {
    val pending: Boolean get() = canon && !synced
}

/** 一卷：长篇常按卷分，只有一卷时就是“正文”。 */
data class Volume(val id: String, val title: String, val chapters: List<WorkChapter> = emptyList())

/** 一部作品。[previewBookId] 是审稿时放进书架的那本书。 */
data class Work(
    val id: String,
    val title: String,
    val author: String = "",
    val synopsis: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val volumes: List<Volume> = emptyList(),
    val previewBookId: String? = null,
) {
    val chapters: List<WorkChapter> get() = volumes.flatMap { it.chapters }
    val words: Int get() = volumes.sumOf { v -> v.chapters.sumOf { it.words } }

    fun chapter(id: String): WorkChapter? = volumes.firstNotNullOfOrNull { v -> v.chapters.firstOrNull { it.id == id } }
    fun volumeOf(chapterId: String): Volume? = volumes.firstOrNull { v -> v.chapters.any { it.id == chapterId } }
}

/** 设定集里的条目类别。 */
enum class BibleKind(val label: String) { CHARACTER("人物"), WORLD("世界观"), OUTLINE("大纲"), FORESHADOW("伏笔"), OTHER("其他") }

/** 设定集里的一条：人物、地点势力、大纲、伏笔……写作时作为 AI 的参考。 */
data class BibleEntry(val id: String, val kind: BibleKind, val name: String, val text: String)

/** 作者采纳过的一次 AI 修改：润色时拿最近几条当例子，让 AI 贴近作者的改法。 */
data class StyleExample(val action: String, val before: String, val after: String, val at: Long)

/**
 * 作者样章（写作模式 v2 的“写法”）：作者自己写的一段，AI 照着它的语感写。[from] 是从哪一章挑出来的（章 id），自己贴的为空。
 * 一部作品最多 [WorkAssist.MAX_SAMPLES] 段、每段最多 [WorkAssist.SAMPLE_CHARS] 字。
 */
data class AuthorSample(val id: String, val text: String, val from: String? = null)

/** 以前作者在草稿页为本章候选稿填的要求；草稿页删了，照读照存、随作品备份。 */
data class DraftIntent(val instruction: String = "", val targetLength: String = "", val workflowChoice: Boolean? = null)

/**
 * “这章写完了”收尾页上的勾选项（按作品记住）：整理入账（账本和设定包）、写本章摘要。
 * 定稿是收尾本身，总要做，不在这里。前两项默认勾。[review] 是以前的“顺带三道审稿”：审读删了，照读照存，不再做。
 * [learn] 是“从这章的改稿里学”（这章有 AI 原稿时才显示）：本机比对不花钱，默认勾。
 * [handoff] 是“整理交接卡”（要 AI）：记下这一章结尾的场面、人物、情绪和悬念，写下一章时开头接住；默认勾。
 */
data class FinishOptions(val sync: Boolean = true, val summary: Boolean = true, val review: Boolean = false, val learn: Boolean = true,
                         val handoff: Boolean = true)

/**
 * 一部作品的 AI 设置和资料：写作建议开没开（默认关，开了才会自动把刚写的段落发给服务商）、
 * 作者写的文风偏好、设定集、采纳过的修改。
 */
data class WorkAssist(
    val realtime: Boolean = false,
    val style: String = "",
    /** 这部书的口味：作者写的一两句话（“轻松带吐槽的穿越历史爽文……”）。写正文时放在任务卡上方，AI 照这个口味写；空的不带。 */
    val flavor: String = "",
    val entries: List<BibleEntry> = emptyList(),
    val accepted: List<StyleExample> = emptyList(),
    val rejected: Int = 0,
    /** 作者没采纳的修改（最近 [KEEP_REJECTED] 条）：再改时告诉 AI 别这样改。 */
    val declined: List<StyleExample> = emptyList(),
    /** 本章资料最多带多少字（上下文长的模型可以放宽）。 */
    val briefLimit: Int = 12_000,
    /** 设定包的知识库最多整份放多少字；0 按模型的上下文算。 */
    val knowledgeLimit: Int = 0,
    /** 写作建议查哪几类（SuggestKind 的名字）。 */
    val suggestKinds: List<String> = SUGGEST_KINDS,
    /** 写作建议两次请求至少隔多少秒。 */
    val suggestGap: Int = 20,
    /** 写作建议一天最多发多少次（0 不限）。 */
    val suggestCap: Int = 50,
    /** 整理进设定包过的章（章id → 整理时正文的哈希）：正文改过就对不上，又算没整理。 */
    val synced: Map<String, SyncMark> = emptyMap(),
    /** 把一章标为定稿时，问一句“要不要顺手整理进设定包”。 */
    val syncTip: Boolean = true,
    /** 自动排版的规则和“输入时自动排版”（作品级，随备份走）。 */
    val format: FormatSettings = FormatSettings(),
    /** 文风范例（从定稿章里挑几段给 AI 学写法）一共带多少字；0 是不带。见 [StyleSamples]。 */
    val sampleLimit: Int = StyleSamples.DEFAULT_LIMIT,
    /** 没有定稿章时，退回用字数最多的几章。 */
    val sampleFallback: Boolean = true,
    /** 作者点了“不用这段”的范例（[StyleSample.key]）。 */
    val sampleSkip: List<String> = emptyList(),
    /** 各类范例点了几次“换一段”（[SampleKind] 的名字 → 次数）。 */
    val sampleShift: Map<String, Int> = emptyMap(),
    /** 以前草稿页用的：这些章的候选稿必须重新审读后才能采纳。草稿页删了（写作模式 v2 第 7 步），照读照存、随备份，不再用。 */
    val draftWorkflows: Set<String> = emptySet(),
    /** 以前草稿页上每章的作者要求和目标篇幅。草稿页删了，照读照存、随备份，不再用（“带进下一章”改成加要点）。 */
    val draftIntents: Map<String, DraftIntent> = emptyMap(),
    /** 查 AI 腔：编辑器里按内置清单（[AiCliche]）在本机标出套话，生成正文时带上去 AI 腔的写法要求。 */
    val aiCliche: Boolean = true,
    /** 我的黑名单：作者不想再看到的说法（最旧的在前，最多 [KEEP_BANNED] 条）。本机全文禁用，生成时也告诉 AI 别用。 */
    val banned: List<String> = emptyList(),
    /**
     * 写正文的温度：只用在写正文、改正文的请求上（写作台的写这一段、写下去、改这段，见 [com.xycs.lingyuereader.ai.WritingTaskRunner]），
     * 整理、设定包的 AI 这些求稳的不用。空是服务商默认（请求里不带这个参数）。见 [TEMPERATURES]。
     */
    val temperature: Float? = null,
    /**
     * 写正文时先思考：用的范围和 [temperature] 一样。默认关——DeepSeek V4 默认开着思考，思考的 token 也算进输出上限，
     * 还会忽略温度；关着时给官方 DeepSeek V4 的写正文请求写上“不思考”，别的服务商、别的模型什么都不写。
     */
    val thinking: Boolean = false,
    /** 编辑器“写这一拍…”里勾了“出 3 个方向的版本”：按作品记住，下次打开还是这样。 */
    val beatVariants: Boolean = false,
    /** “这章写完了”收尾页上次的勾选。 */
    val finish: FinishOptions = FinishOptions(),
    /** 以前“一键写本章”的准备（缺事实先拟、缺节拍先拆）。草稿页删了，设置项也删了；照读照存，不再用。 */
    val draftPrep: Boolean = true,
    /**
     * 从改稿学到的写法规则（最旧的在前，最多 [KEEP_LEARNED] 条）：收尾时作者勾了才进来，也能在作品 AI 设置里看、删、手动加。
     * 写正文、改稿时带最近 [PROMPT_LEARNED] 条（见 [com.xycs.lingyuereader.ai.WritingContext]）。
     */
    val learned: List<String> = emptyList(),
    /**
     * 数值与持有（[LedgerKind.HOLD]）：整理入账时让 AI 提议境界、钱财、关键物品在谁手里，写正文时带上出场人物的当前值。
     * 默认关：只对有修炼、金手指、货币、关键物品体系的书有用，别的书打开只多噪音。
     */
    val holdings: Boolean = false,
    /** 以前拟细纲前先给 3 个走向的开关。写作台有自己的“给我 3 个走向”，这个设置项删了；照读照存，不再用。 */
    val planOptions: Boolean = false,
    /** 以前整章草稿审读后自动修订一轮的开关。草稿页、审读都删了；照读照存（只在打开时写进存盘），不再用。 */
    val autoRevise: Boolean = false,
    /**
     * 伏笔隔多少章没推进算冷了：线索体检标“冷了”、拟细纲挑旧伏笔都按这个数（[STALE_FORESHADOWS] 里挑）。
     * 长篇伏笔埋二三十章很正常，默认 30。只在改过时写进存盘。
     */
    val staleForeshadow: Int = Foreshadows.STALE,
    /**
     * 作者样章（[AuthorSample]，写作模式 v2）：空的时候写法页请作者从自己写的章里挑一段（候选来自 [StyleSamples.pick]，作者确认才存）。
     * 旧数据没有，空着；和自动挑的文风范例（[sampleLimit] 那几项）是两回事，那几项照旧。
     */
    val samples: List<AuthorSample> = emptyList(),
    /**
     * 写作台“写”一次写多少字（每块的上限，[POINT_LENGTHS] 里挑；实际按 [pointRange]，上限的一半到上限）。
     * 旧数据没有，按 [POINT_LENGTH]（400 到 800 字，和以前写死的一样）。只在改过时写进存盘。
     */
    val pointLength: Int = POINT_LENGTH,
    /**
     * 学我的改法：开着时记下 AI 写的段落和作者改后的样子（learn.json），收尾时能从改稿学，学到的规则写正文时带上；
     * 关了就不记、不学、不带（已经学到的留着，开回来照用）。旧数据没有，开着。只在关了时写进存盘。
     */
    val learnEdits: Boolean = true,
) {
    /** 挑文风范例用的设置。 */
    val sampleOptions: SampleOptions get() = SampleOptions(sampleLimit, sampleSkip.toSet(), sampleShift)

    /** 写作台“写”一次写多少字：上限的一半到上限；存着的数不在常理范围里（坏数据）按默认。 */
    val pointRange: IntRange get() = (pointLength.takeIf { it in POINT_MIN..POINT_MAX } ?: POINT_LENGTH).let { (it / 2)..it }

    /** 写正文时带的学到的规则（[learned]）：关了“学我的改法”就不带。 */
    val learnedForPrompt: List<String> get() = if (learnEdits) learned else emptyList()

    /** 把 [phrase] 加进黑名单：已有的挪到最后（最近加的），超过上限丢最旧的。 */
    fun ban(phrase: String): WorkAssist = copy(banned = cleanBanned(banned.filter { it != phrase.trim() } + phrase))

    /** 从黑名单里去掉 [phrase]。 */
    fun unban(phrase: String): WorkAssist = copy(banned = banned - phrase)

    /** 记一条学到的写法规则：已有的挪到最后，超过上限丢最旧的。 */
    fun learn(rule: String): WorkAssist = copy(learned = cleanLearned(learned.filter { it != rule.trim() } + rule))

    /** 去掉一条学到的规则。 */
    fun unlearn(rule: String): WorkAssist = copy(learned = learned - rule)

    /** 加一段作者样章（去掉两头空白）。已经有 [MAX_SAMPLES] 段、这段超过 [SAMPLE_CHARS] 字或是空的都报错，不悄悄截。 */
    fun addSample(text: String, from: String? = null): WorkAssist =
        copy(samples = samples + AuthorSample(java.util.UUID.randomUUID().toString(), text.trim(), from)).also { checkSamples(it.samples) }

    /** 去掉一段作者样章。 */
    fun removeSample(id: String): WorkAssist = copy(samples = samples.filterNot { it.id == id })

    /** 这段能不能加成作者样章：能加为空，不能加是给作者看的原因（空的、太长、已经满了、已经有了）。 */
    fun sampleProblem(text: String): String? {
        val t = text.trim()
        return when {
            t.isEmpty() -> "这段是空的"
            t.length > SAMPLE_CHARS -> "一段样章最多 $SAMPLE_CHARS 字，这段有 ${t.length} 字，删短一点再加"
            samples.size >= MAX_SAMPLES -> "样章最多 $MAX_SAMPLES 段，先去掉一段再加"
            samples.any { it.text == t } -> "这段已经是样章了"
            else -> null
        }
    }

    companion object {
        /** 采纳的修改最多记这么多条。 */
        const val KEEP_EXAMPLES = 20
        const val KEEP_REJECTED = 10
        /** 黑名单最多记这么多条。 */
        const val KEEP_BANNED = 200
        /** 学到的写法规则最多记这么多条；写正文时只带最近的 [PROMPT_LEARNED] 条（多了模型顾不过来，也挤占篇幅）。 */
        const val KEEP_LEARNED = 50
        const val PROMPT_LEARNED = 12
        /** 写作台“写”一次写多少字（上限）的默认值和可选的几档；[POINT_MIN]、[POINT_MAX] 外的存盘值按默认。 */
        const val POINT_LENGTH = 800
        val POINT_LENGTHS = listOf(400, 800, 1_200, 2_000)
        const val POINT_MIN = 200
        const val POINT_MAX = 4_000
        /** 作者样章最多几段、每段最多多少字。 */
        const val MAX_SAMPLES = 3
        const val SAMPLE_CHARS = 1500

        /** 要存的作者样章：最多 [MAX_SAMPLES] 段，每段不空、不超过 [SAMPLE_CHARS] 字，id 不空不重复。 */
        fun checkSamples(samples: List<AuthorSample>) {
            require(samples.size <= MAX_SAMPLES) { "作者样章最多 $MAX_SAMPLES 段" }
            require(samples.all { it.text.isNotBlank() && it.text.length <= SAMPLE_CHARS }) { "作者样章每段不能空着，也不能超过 $SAMPLE_CHARS 字" }
            require(samples.all { it.id.isNotBlank() } && samples.map { it.id }.toSet().size == samples.size) { "作者样章的 id 无效" }
        }

        /** 学到的规则整理：同黑名单，去空白、去重、超过上限丢最旧的。 */
        fun cleanLearned(list: List<String>): List<String> =
            list.map { it.trim() }.filter { it.isNotEmpty() }.asReversed().distinct().asReversed().takeLast(KEEP_LEARNED)

        /** 黑名单整理：去掉两头空白和空的、去重（留后加的那个位置），超过 [KEEP_BANNED] 条丢最旧的。 */
        fun cleanBanned(list: List<String>): List<String> =
            list.map { it.trim() }.filter { it.isNotEmpty() }.asReversed().distinct().asReversed().takeLast(KEEP_BANNED)
        val BRIEF_LIMITS = listOf(6_000, 12_000, 20_000, 32_000)
        val KNOWLEDGE_LIMITS = listOf(0, 30_000, 60_000, 100_000, 150_000, 300_000)
        /** 写作建议默认查的几类。以前还有 CANON（查设定），现在交给审稿的事实关，读旧设置时去掉（[SUGGESTABLE]）。 */
        val SUGGEST_KINDS = listOf("TYPO", "STYLE", "VOICE")
        /** 写作建议能选的几类：旧设置里存着别的（CANON）读的时候忽略。 */
        val SUGGESTABLE = com.xycs.lingyuereader.ai.SuggestKind.entries.filter { it.realtime }.map { it.name }.toSet()
        val SUGGEST_GAPS = listOf(10, 20, 40, 60, 120)
        val SUGGEST_CAPS = listOf(50, 100, 200, 500, 0)
        /** 伏笔多少章没动算冷了，可选的几档。 */
        val STALE_FORESHADOWS = listOf(10, 20, 30, 50, 80)
        /** 写正文的温度可选的几档（空是服务商默认）。DeepSeek 建议创作类用 1.5 左右。 */
        val TEMPERATURES: List<Float?> = listOf(null, 0.7f, 0.9f, 1.0f, 1.1f)

        /**
         * 写正文的温度最高给到这里。DeepSeek V4 关掉思考时温度原样起作用：设到 1.3、1.5，写出来就成了一串读不通的字
         * （作者真机上 1.5 整章乱码）。旧版本里存的 1.3、1.5 读出来按 1.0 算，发请求时也不超过这个数。
         */
        const val MAX_TEMPERATURE = 1.1f

        /** 读进来的温度：不是 0 到 2 之间的数（坏数据）当作服务商默认。 */
        fun cleanTemperature(t: Double?): Float? = t?.takeIf { it.isFinite() && it in 0.0..2.0 }?.toFloat()
            ?.let { if (it > MAX_TEMPERATURE) 1.0f else it }
    }
}

/** 历史版本：[at] 是存下的时间，也是文件名。 */
data class Snapshot(val at: Long, val words: Int)

/**
 * 备份或恢复写作时没有处理的一项：[work] 是作品名（作品信息读不出时尽量从文件里认出书名，认不出是“作品 + id 开头”；码字统计为空），
 * [file] 是作品文件夹里的哪个文件（恢复时整部跳过为空），[reason] 是为什么。
 */
data class WritingSkip(val work: String, val file: String, val reason: String) {
    /** 给人看的一句：“《长夜》abc.card.json：「第3章」的要点卡读不出，没有放进备份”。 */
    val label: String get() = listOf(if (work.isEmpty()) "" else "《$work》", file).joinToString("").let { if (it.isEmpty()) reason else "$it：$reason" }
}

/** 写作部分的备份：[bytes] 放进灵阅的备份（writing.json）；[skipped] 是读不出、没放进去或只放了空的文件，要告诉作者。 */
class WritingBackup(val bytes: ByteArray, val skipped: List<WritingSkip>)

/** 从备份恢复写作的结果：恢复了 [restored] 部；[skipped] 是整部没有恢复的作品（本机的较新，或本机的文件读不出）。 */
data class WritingRestore(val restored: Int, val skipped: List<WritingSkip>)

/** 码字统计：每天净增的字数和每天的目标。 */
data class WritingStats(val days: Map<LocalDate, Int> = emptyMap(), val goal: Int = 0) {
    fun on(day: LocalDate): Int = days[day] ?: 0

    /** 连续达标（没设目标时是连续有码字）的天数；今天还没写不算断。 */
    fun streak(today: LocalDate): Int {
        val ok = { d: LocalDate -> on(d) > 0 && on(d) >= goal }
        var day = if (ok(today)) today else today.minusDays(1)
        var n = 0
        while (ok(day)) {
            n++
            day = day.minusDays(1)
        }
        return n
    }

    /** 到 [today] 为止最近 [count] 天每天写了多少，最早的在前；删得比写得多的那天算 0。 */
    fun recent(today: LocalDate, count: Int): List<Int> = List(count) { on(today.minusDays(count - 1L - it)).coerceAtLeast(0) }
}

object WordCount {
    /** 网文平台的算法：不算空白，标点算字。 */
    fun of(text: String): Int = text.count { !it.isWhitespace() }

    /** 最后 [count] 个字符，空白（换行、段首缩进）和看不见的零宽字符去掉。从后往前找，不整章过一遍。 */
    fun tail(text: String, count: Int): String {
        val out = StringBuilder()
        var i = text.length
        while (i > 0 && out.length < count) {
            val ch = text[--i]
            if (!ch.isWhitespace() && ch != '\u200B' && ch != '\uFEFF') out.append(ch)
        }
        out.reverse()
        // 占两个字符的字只截到后一半时，那一半不要。
        return if (out.isNotEmpty() && out[0].isLowSurrogate()) out.substring(1) else out.toString()
    }
}

/**
 * 作品都存在 [root] 下：
 * - works/作品id/work.json：作品信息、卷章结构；works/作品id/章id.txt：每章正文；
 * - history/作品id/章id/时间.txt：历史版本（大，不进系统云备份）；
 * - preview/作品id.epub：审稿时生成的 EPUB（随时可以重新生成）；
 * - stats.json：每天码字数和目标。
 * 写盘都先写临时文件再改名（[DurableFiles]），写到一半断电也不会坏稿。
 */
class WorkStore(
    private val root: File,
    private val savePhaseHook: ((String) -> Unit)? = null,
    // Keep this last: existing restore fault injection uses a trailing lambda.
    private val restoreSwapHook: ((String) -> Unit)? = null,
) {

    private val works = File(root, "works")
    private val history = File(root, "history")
    private val statsFile = File(root, "stats.json")
    private val clock: () -> Long = System::currentTimeMillis
    private val processLock = processLocks.computeIfAbsent(root.canonicalPath) { Any() }
    /** 同一目录的 WorkStore 共用：设定包每写一次加一，解析缓存据此作废（见 [packSources]）。 */
    private val packEpoch = packEpochs.computeIfAbsent(root.canonicalPath) { AtomicLong() }
    /** 设定包解析的结果，只记当前作品的一份。 */
    internal val packCache = PackSourceCache()

    /**
     * Keep a read/validate/write sequence atomic with other stores rooted at the same directory.
     * 加锁顺序全店统一：先本对象（[Synchronized]），再 [processLock]。这里自己先拿本对象，所以从外面直接调它的（比如整理写入
     * [applySync]）和先进 @Synchronized 方法再调它的（移动、撤销移动），顺序都一样，不会互相等着对方的锁。
     */
    @Synchronized
    internal fun <T> withProcessLock(block: () -> T): T = synchronized(processLock) { block() }

    init {
        synchronized(processLock) {
            recoverInterruptedRestore()
            works.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }.forEach { work ->
                // A failed repair remains journaled. Restore must then leave this work alone.
                runCatching { recoverPendingSave(work.name) }
            }
        }
    }

    /** A marker is durable before component data changes and is cleared only after work.json commits. */
    private fun pendingSave(workId: String) = File(dir(workId), PENDING_SAVE)
    private fun recoveredSave(workId: String) = File(dir(workId), RECOVERED_SAVE)
    private fun draftPrevious(workId: String) = File(dir(workId), DRAFT_PREVIOUS)

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    private fun componentFile(workId: String, kind: String, id: String): File = when (kind) {
        "text" -> chapterFile(workId, id)
        "pack" -> packFile(workId, id)
        "draft" -> draftFile(workId, id)
        "ledger" -> File(dir(workId), LEDGER)
        "commits" -> File(dir(workId), LEDGER_COMMITS)
        "pending" -> File(dir(workId), SYNC_PENDING)
        "blocks" -> blocksFile(workId, id)
        "marks" -> marksFile(workId, id)
        else -> error("写作保存日志的组件类型无效")
    }

    /**
     * 和主组件一起保存的附带文件（同一章的待收块 `blocks`、来源标记 `marks`）：[bytes] 为空是删掉这个文件。
     * 附带文件先写、主组件（正文）最后写：主组件写好了就是整次保存成了，没写好就把附带文件换回原样（见 [recoverPendingSaveLocked]）。
     */
    private class SavePart(val kind: String, val bytes: ByteArray?)

    private fun beginSave(workId: String, kind: String, componentId: String, bytes: ByteArray,
                          day: LocalDate? = null, statsBefore: Int? = null, statsAfter: Int? = null,
                          draftSource: ByteArray? = null, draftRevision: ByteArray? = null, parts: List<SavePart> = emptyList()) {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能覆盖作品" }
        val component = componentFile(workId, kind, componentId)
        val original = component.takeIf { it.isFile }?.readBytes() ?: byteArrayOf()
        val marker = JSONObject().put("kind", kind).put("id", componentId).put("digest", digest(bytes))
            .put("beforeDigest", digest(original))
        if (parts.isNotEmpty()) {
            require(kind != "draft") { "草稿不能附带别的文件" }
            // 附带文件原来的样子先暂存（和草稿共用暂存区）：正文没写成时换回去。
            val previous = draftPrevious(workId)
            check(!previous.exists() || previous.deleteRecursively()) { "无法清理旧的保存暂存区" }
            check(previous.mkdirs()) { "无法暂存原文件" }
            marker.put("parts", JSONArray().apply {
                parts.forEach { part ->
                    val file = componentFile(workId, part.kind, componentId)
                    val before = file.takeIf { it.isFile }?.readBytes()
                    if (before != null) check(DurableFiles.write(File(previous, PART_PREFIX + part.kind), before)) { "无法暂存原文件" }
                    put(JSONObject().put("kind", part.kind).put("exists", part.bytes != null).put("digest", digest(part.bytes ?: byteArrayOf()))
                        .put("beforeExists", before != null).put("beforeDigest", digest(before ?: byteArrayOf())))
                }
            })
        }
        if (kind == "draft") {
            require(bytes.isEmpty() == (draftSource == null)) { "草稿正文与来源必须一起保存" }
            require(bytes.isNotEmpty() || draftRevision == null) { "空草稿不能附带创作初稿" }
            val previous = draftPrevious(workId)
            check(!previous.exists() || previous.deleteRecursively()) { "无法清理旧草稿保存暂存区" }
            check(previous.mkdirs()) { "无法暂存原草稿" }
            val source = draftReferenceFile(workId, componentId)
            val oldSource = source.takeIf { it.isFile }?.readBytes()
            val revision = draftRevisionFile(workId, componentId)
            val oldRevision = revision.takeIf { it.isFile }?.readBytes()
            if (component.isFile) check(DurableFiles.write(File(previous, "body"), original)) { "无法暂存原草稿正文" }
            if (oldSource != null) check(DurableFiles.write(File(previous, "source"), oldSource)) { "无法暂存原草稿来源" }
            if (oldRevision != null) check(DurableFiles.write(File(previous, "revision"), oldRevision)) { "无法暂存原稿版本" }
            marker.put("bodyExists", bytes.isNotEmpty()).put("sourceExists", draftSource != null)
                .put("sourceDigest", digest(draftSource ?: byteArrayOf()))
                .put("beforeBodyExists", component.isFile).put("beforeSourceExists", oldSource != null)
                .put("beforeSourceDigest", digest(oldSource ?: byteArrayOf()))
                .put("revisionExists", draftRevision != null).put("revisionDigest", digest(draftRevision ?: byteArrayOf()))
                .put("beforeRevisionExists", oldRevision != null).put("beforeRevisionDigest", digest(oldRevision ?: byteArrayOf()))
        }
        if (day != null && statsBefore != null && statsAfter != null) {
            marker.put("day", day.toString()).put("statsBefore", statsBefore).put("statsAfter", statsAfter)
        }
        check(DurableFiles.write(pendingSave(workId), marker.toString().toByteArray())) { "无法建立写作保存日志" }
    }

    private fun completeSave(workId: String) {
        check(pendingSave(workId).delete()) { "无法清理写作保存日志" }
        // Later edits to another component do not make an older backup safe for recovered prose.
        val previous = draftPrevious(workId)
        if (previous.exists()) check(previous.deleteRecursively()) { "无法清理草稿保存暂存区" }
    }

    /** Restore all previous draft components if an interruption left a partial new version. */
    private fun recoverDraftPair(workId: String, chapterId: String, marker: JSONObject): Boolean {
        val body = draftFile(workId, chapterId)
        val source = draftReferenceFile(workId, chapterId)
        val revision = draftRevisionFile(workId, chapterId)
        fun matches(file: File, exists: Boolean, hash: String): Boolean =
            if (!exists) !file.exists() else file.isFile && digest(file.readBytes()) == hash
        if (matches(body, marker.getBoolean("bodyExists"), marker.getString("digest")) &&
            matches(source, marker.getBoolean("sourceExists"), marker.getString("sourceDigest")) &&
            (!marker.has("revisionDigest") || matches(revision, marker.getBoolean("revisionExists"), marker.getString("revisionDigest")))) return true

        val previous = draftPrevious(workId)
        fun previousBytes(name: String, exists: Boolean, hash: String): ByteArray? {
            if (!exists) return null
            val file = File(previous, name)
            check(file.isFile) { "原草稿暂存文件丢失，已保留保存日志" }
            return file.readBytes().also { check(digest(it) == hash) { "原草稿暂存文件损坏，已保留保存日志" } }
        }
        val oldBody = previousBytes("body", marker.getBoolean("beforeBodyExists"), marker.getString("beforeDigest"))
        val oldSource = previousBytes("source", marker.getBoolean("beforeSourceExists"), marker.getString("beforeSourceDigest"))
        val oldRevision = if (marker.has("beforeRevisionDigest"))
            previousBytes("revision", marker.getBoolean("beforeRevisionExists"), marker.getString("beforeRevisionDigest")) else null
        fun restore(file: File, old: ByteArray?) {
            if (old == null) check(!file.exists() || file.delete()) { "无法删除未完成的草稿组件" }
            else if (!file.isFile || !file.readBytes().contentEquals(old))
                check(DurableFiles.write(file, old)) { "无法找回原草稿组件" }
        }
        restore(body, oldBody)
        restore(source, oldSource)
        if (marker.has("beforeRevisionDigest")) restore(revision, oldRevision)
        return false
    }

    /**
     * 带附带文件的保存（收下待收块：正文 + 待收块 + 来源标记）中断以后：主组件和附带文件都是新的，返回 true，照常往下修复；
     * 主组件还是原样（附带文件先写，可能写了一半），把附带文件换回原样、清掉日志，返回 false（整次保存当没发生）；
     * 别的样子（主组件既不是新的也不是原样）留着日志不动，返回 false。
     */
    private fun recoverParts(workId: String, id: String, component: File, marker: JSONObject): Boolean {
        val raw = marker.getJSONArray("parts")
        val parts = (0 until raw.length()).map { raw.getJSONObject(it) }.map { it to componentFile(workId, it.getString("kind"), id) }
        fun matches(file: File, exists: Boolean, hash: String): Boolean =
            if (!exists) !file.exists() else file.isFile && digest(file.readBytes()) == hash
        val actual = digest(component.takeIf { it.isFile }?.readBytes() ?: byteArrayOf())
        if (actual == marker.getString("digest") && parts.all { (p, f) -> matches(f, p.getBoolean("exists"), p.getString("digest")) }) return true
        if (actual != marker.getString("beforeDigest")) return false
        val previous = draftPrevious(workId)
        parts.forEach { (p, file) ->
            if (!p.getBoolean("beforeExists")) {
                check(!file.exists() || file.delete()) { "无法删除未完成的附带文件" }
                return@forEach
            }
            val saved = File(previous, PART_PREFIX + p.getString("kind"))
            check(saved.isFile) { "原文件暂存丢失，已保留保存日志" }
            val bytes = saved.readBytes()
            check(digest(bytes) == p.getString("beforeDigest")) { "原文件暂存损坏，已保留保存日志" }
            if (!file.isFile || !file.readBytes().contentEquals(bytes)) check(DurableFiles.write(file, bytes)) { "无法找回原文件" }
        }
        check(pendingSave(workId).delete()) { "无法清理已回退的写作保存日志" }
        check(!previous.exists() || previous.deleteRecursively()) { "无法清理保存暂存区" }
        return false
    }

    /** Repair a committed component; roll back a draft only when its body/source pair is incomplete. */
    private fun recoverPendingSave(workId: String) = synchronized(processLock) { recoverPendingSaveLocked(workId) }

    private fun recoverPendingSaveLocked(workId: String) {
        val markerFile = pendingSave(workId)
        if (!markerFile.isFile) {
            if (markerFile.exists()) return // An invalid journal path must not discard a draft rollback snapshot.
            val previous = draftPrevious(workId)
            if (previous.exists()) check(previous.deleteRecursively()) { "无法清理草稿保存暂存区" }
            return
        }
        val marker = JSONObject(markerFile.readText())
        val kind = marker.getString("kind")
        val id = marker.getString("id")
        require(ID.matches(id)) { "写作保存日志的组件 id 无效" }
        val component = componentFile(workId, kind, id)
        if (kind == "draft" && marker.has("sourceDigest") && !recoverDraftPair(workId, id, marker)) {
            check(markerFile.delete()) { "无法清理已回退的草稿保存日志" }
            val previous = draftPrevious(workId)
            check(!previous.exists() || previous.deleteRecursively()) { "无法清理原草稿暂存区" }
            return
        }
        if (marker.has("parts") && !recoverParts(workId, id, component, marker)) return
        val actualDigest = digest(component.takeIf { it.isFile }?.readBytes() ?: byteArrayOf())
        if (actualDigest != marker.getString("digest")) {
            // A crash before the first component write leaves the original bytes intact.
            // Older draft journals did not track the provenance pair.
            if (actualDigest == marker.getString("beforeDigest")) check(markerFile.delete()) { "无法清理未开始的写作保存" }
            return
        }
        if (kind == "pending" || kind == "marks") {
            // 暂存的整理结果只是本机的草稿状态；单独保存的来源标记跟着正文走，也一样：文件已经写好，清掉日志就完了。不改作品的修改时间、不留修复标记
            // （不该让本机的作品看起来比备份新，也不该让恢复备份时把本机当成修复过的）。
            check(markerFile.delete()) { "无法清理写作保存日志" }
            val previous = draftPrevious(workId)
            if (previous.exists()) check(previous.deleteRecursively()) { "无法清理草稿保存暂存区" }
            return
        }
        val old = read(workId)
        var repaired = old
        when (kind) {
            "text" -> {
                require(old.chapter(id) != null) { "写作保存日志指向不存在的章节" }
                val words = WordCount.of(component.readText())
                repaired = repaired.copy(volumes = repaired.volumes.map { volume ->
                    volume.copy(chapters = volume.chapters.map { chapter ->
                        if (chapter.id != id) chapter else chapter.copy(words = words,
                            updatedAt = maxOf(clock(), chapter.updatedAt + 1),
                            status = if (chapter.status == ChapterStatus.OUTLINE && words > 0) ChapterStatus.DRAFT else chapter.status)
                    })
                })
            }
            "pack" -> {
                packEpoch.incrementAndGet()
                val index = File(packDir(workId), PACK_INDEX)
                val raw = JSONArray(index.readText())
                val docs = (0 until raw.length()).map { requireNotNull(raw.getJSONObject(it).toPackDoc()) { "设定索引损坏" } }
                require(docs.any { it.id == id }) { "写作保存日志指向不存在的设定文档" }
                val words = WordCount.of(component.readText())
                val updated = docs.map { doc -> if (doc.id != id) doc else doc.copy(words = words, updatedAt = maxOf(clock(), doc.updatedAt + 1)) }
                check(DurableFiles.write(index, JSONArray().apply { updated.forEach { put(it.toJson()) } }.toString().toByteArray())) {
                    "无法修复设定索引"
                }
            }
            "draft" -> require(old.chapter(id) != null) { "写作保存日志指向不存在的章节" }
        }
        if (marker.has("day")) {
            val day = LocalDate.parse(marker.getString("day"))
            val before = marker.getInt("statsBefore")
            val after = marker.getInt("statsAfter")
            val stats = strictStats()
            when (stats.on(day)) {
                before -> saveStats(stats.copy(days = stats.days + (day to after)))
                after -> Unit
                else -> error("码字统计在中断后发生变化，已保留日志供人工核对")
            }
        }
        write(repaired.copy(updatedAt = maxOf(clock(), old.updatedAt + 1)))
        // 留一个修复标记：时间写错（写成将来）的备份恢复时，修复出来的正文、设定、账本先存进历史版本，
        // 候选稿保留本机的，不会被悄悄换掉。恢复成功后标记随旧目录换掉（见 stageRestoreWork）。
        val guard = recoveredSave(workId)
        if (guard.exists()) {
            // The guard means at least one local component was recovered. Keep it even if
            // another component recovers later; its contents are not used for restore matching.
            check(markerFile.delete()) { "无法完成写作保存修复" }
        } else check(markerFile.renameTo(guard)) { "无法完成写作保存修复" }
        val previous = draftPrevious(workId)
        if (previous.exists()) check(previous.deleteRecursively()) { "无法清理原草稿暂存区" }
    }

    /** A restore is swapped one work at a time; this journal restores the old set after a crash. */
    private fun recoverInterruptedRestore() {
        root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(RESTORE_PREFIX) }.forEach { stage ->
            val journal = File(stage, "journal.json")
            if (!journal.isFile) {
                check(stage.deleteRecursively()) { "无法清理未完成的写作恢复暂存区" }
                return@forEach
            }
            if (!File(stage, "committed").isFile) rollbackRestore(stage)
            // Removing the journal first makes cleanup safe even if the process dies
            // while deleting stage files (including the committed marker).
            if (journal.delete()) check(stage.deleteRecursively()) { "无法清理写作恢复暂存区" }
        }
    }

    private fun rollbackRestore(stage: File) {
        val journal = JSONObject(File(stage, "journal.json").readText())
        val ids = journal.getJSONArray("ids")
        val existing = journal.optJSONArray("existing")?.let { list ->
            (0 until list.length()).map { list.getString(it) }.toSet()
        }.orEmpty()
        val prepared = File(stage, "prepared")
        val previous = File(stage, "previous")
        for (i in 0 until ids.length()) {
            val id = ids.getString(i)
            check(ID.matches(id)) { "恢复日志中的作品 id 无效" }
            val old = File(previous, id)
            val target = dir(id)
            if (old.exists()) {
                check(!target.exists() || target.deleteRecursively()) { "无法回滚写作作品" }
                check(old.renameTo(target)) { "无法找回恢复前的作品" }
            } else if (id !in existing && !File(prepared, id).exists() && target.exists()) {
                // This work did not exist before the restore, and was already installed.
                check(target.deleteRecursively()) { "无法回滚新恢复的作品" }
            }
        }
        if (journal.optBoolean("stats")) {
            val old = File(stage, "stats.previous")
            val preparedStats = File(stage, "stats.prepared")
            if (old.exists()) {
                check(!statsFile.exists() || statsFile.delete()) { "无法回滚码字统计" }
                check(old.renameTo(statsFile)) { "无法找回恢复前的码字统计" }
            } else if (!journal.optBoolean("statsExisted") && !preparedStats.exists() && statsFile.exists()) {
                check(statsFile.delete()) { "无法回滚码字统计" }
            }
        }
    }

    private fun dir(workId: String): File {
        require(ID.matches(workId)) { "作品 id 无效" }
        return File(works, workId)
    }

    /** 范本书与分析独立于设定包、账本和正文；只在作者明确选择范本时读取。 */
    internal fun referenceRoot(workId: String): File {
        require(get(workId) != null) { "作品不在了" }
        return File(dir(workId), WritingReferences.DIRECTORY)
    }

    private fun chapterFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId.txt")
    }

    /** 一章的待收块（写作模式 v2，见 [PendingBlocks]）。 */
    private fun blocksFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId$BLOCKS_SUFFIX")
    }

    /** 一章的来源标记（写作模式 v2，见 [SourceMarks]）。 */
    private fun marksFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId$MARKS_SUFFIX")
    }

    private fun historyDir(workId: String, chapterId: String): File {
        require(ID.matches(workId) && ID.matches(chapterId)) { "id 无效" }
        return File(File(history, workId), chapterId)
    }

    fun previewFile(workId: String): File {
        require(ID.matches(workId)) { "作品 id 无效" }
        return File(File(root, "preview"), "$workId.epub")
    }

    // ---------- 作品 ----------

    @Synchronized
    fun list(): List<Work> = works.listFiles().orEmpty()
        .filter { it.isDirectory && ID.matches(it.name) }
        .mapNotNull { d -> runCatching { read(d.name) }.getOrNull() }
        .sortedByDescending { it.updatedAt }

    @Synchronized
    fun get(workId: String): Work? = runCatching { read(workId) }.getOrNull()

    private fun read(workId: String): Work {
        val file = File(dir(workId), WORK)
        return try {
            JSONObject(file.readText()).toWork()
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            throw e
        }
    }

    private fun write(work: Work) {
        val d = dir(work.id).apply { mkdirs() }
        check(DurableFiles.write(File(d, WORK), work.toJson().toString().toByteArray())) { "无法保存作品信息" }
    }

    /** 新作品：一卷“正文”、一个空的第 1 章。 */
    @Synchronized
    fun create(title: String, author: String = ""): Work {
        val now = clock()
        val work = Work(
            id = newId(),
            title = title.trim().ifEmpty { "未命名作品" },
            author = author.trim(),
            createdAt = now,
            updatedAt = now,
            volumes = listOf(Volume(newId(), DEFAULT_VOLUME, listOf(WorkChapter(newId(), "第1章", 0, now)))),
        )
        write(work)
        return work
    }

    /** 改作品信息、卷章结构（不含正文）。返回改后的作品；作品不在了返回空。 */
    @Synchronized
    fun update(workId: String, touch: Boolean = true, transform: (Work) -> Work): Work? {
        val old = get(workId) ?: return null
        // Consecutive edits can happen within one millisecond. The restore conflict check
        // needs a strictly newer revision even when the wall clock has not advanced.
        val next = transform(old).let { if (touch) it.copy(updatedAt = maxOf(clock(), old.updatedAt + 1)) else it }
        if (next != old) write(next)
        return next
    }

    @Synchronized
    fun delete(workId: String) = synchronized(processLock) { deleteLocked(workId) }

    private fun deleteLocked(workId: String) {
        dir(workId).deleteRecursively()
        File(history, workId).deleteRecursively()
        previewFile(workId).delete()
    }

    // ---------- 卷章 ----------

    /** 在 [volumeId] 卷末加一章；章名默认按全书章数往下编。 */
    fun addChapter(workId: String, volumeId: String, title: String? = null): Pair<Work, WorkChapter>? {
        var added: WorkChapter? = null
        val work = update(workId) { w ->
            val c = WorkChapter(newId(), title?.trim()?.ifEmpty { null } ?: "第${w.chapters.size + 1}章", 0, clock())
            added = c
            w.copy(volumes = w.volumes.map { v -> if (v.id == volumeId) v.copy(chapters = v.chapters + c) else v })
        } ?: return null
        val c = added ?: return null
        return if (work.chapter(c.id) != null) work to c else null
    }

    /**
     * 在 [volumeId] 卷末一次加 [count] 章（一次写作品信息：开书向导、章纲页“接下来几章”建章用），章名按全书章数往下编。
     * 返回加好的作品和新章；卷不在了返回空。
     */
    fun addChapters(workId: String, volumeId: String, count: Int): Pair<Work, List<WorkChapter>>? {
        if (count <= 0) return get(workId)?.let { it to emptyList() }
        var added = emptyList<WorkChapter>()
        val work = update(workId) { w ->
            if (w.volumes.none { it.id == volumeId }) return@update w
            val now = clock()
            added = (1..count).map { i -> WorkChapter(newId(), "第${w.chapters.size + i}章", 0, now) }
            w.copy(volumes = w.volumes.map { v -> if (v.id == volumeId) v.copy(chapters = v.chapters + added) else v })
        } ?: return null
        return if (added.isNotEmpty() && added.all { work.chapter(it.id) != null }) work to added else null
    }

    fun addVolume(workId: String, title: String): Work? = update(workId) { w ->
        w.copy(volumes = w.volumes + Volume(newId(), title.trim().ifEmpty { "第${w.volumes.size + 1}卷" }))
    }

    fun renameChapter(workId: String, chapterId: String, title: String): Work? = update(workId) { w ->
        w.copy(volumes = w.volumes.map { v -> v.copy(chapters = v.chapters.map { if (it.id == chapterId) it.copy(title = title.trim()) else it }) })
    }

    fun renameVolume(workId: String, volumeId: String, title: String): Work? = update(workId) { w ->
        w.copy(volumes = w.volumes.map { if (it.id == volumeId) it.copy(title = title.trim()) else it })
    }

    /**
     * 删一章：正文先存进历史版本（误删了还能从文件里找回），再删。
     * 这一章记进故事账本的条目按 [ledger] 一起撤掉，或者留着标待复核（另记一笔变更登记），不会悄悄留在账本里当定论；
     * 这一章的“已整理”标记、整理记录一起去掉。作品里有按章号引用章的记录时，章号会因此变的章先固定细纲章号（同 [moveChapterTo]）。
     */
    @Synchronized
    fun deleteChapter(workId: String, chapterId: String, ledger: LedgerOnDelete = LedgerOnDelete.FLAG): Work? =
        synchronized(processLock) { deleteChapterLocked(workId, chapterId, ledger) }

    /** [pin] 为 false：不固定后面章的细纲章号（导入时删新建作品自带的空白“第1章”，它从来不是正经的一章，没有记录按它的章号算）。 */
    /** [skipLedger]：账本已经由调用方整批处理过（删卷，见 [deleteVolume]），这里不再动。 */
    private fun deleteChapterLocked(workId: String, chapterId: String, ledger: LedgerOnDelete, pin: Boolean = true, skipLedger: Boolean = false): Work? {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能删除章节" }
        val text = text(workId, chapterId)
        if (text.isNotBlank()) snapshot(workId, chapterId, text)
        val before = get(workId)
        // 账本先处理：写不进去就不删，免得章没了、它的条目还当定论留着。
        if (!skipLedger && before?.chapter(chapterId) != null) forgetChaptersLedger(workId, before, listOf(chapterId), ledger)
        // 章号会变的章先固定细纲章号（卡片先写，中途断电时卡上的章号和旧顺序也一致）。
        if (pin && before != null && before.chapter(chapterId) != null && numberedRecords(workId)) {
            val next = before.copy(volumes = before.volumes.map { v -> v.copy(chapters = v.chapters.filterNot { it.id == chapterId }) })
            val newIndex = next.chapters.withIndex().associate { it.value.id to it.index }
            val cards = before.chapters.withIndex().filter { it.value.id != chapterId && newIndex[it.value.id] != it.index }
                .associate { it.value.id to card(workId, it.value.id) }
            if (cards.isNotEmpty()) numberPins(before, next, cards).filterKeys { it in cards }.forEach { (id, plan) -> writeCardPlan(workId, id, plan) }
        }
        val work = update(workId) { w -> w.copy(volumes = w.volumes.map { v -> v.copy(chapters = v.chapters.filterNot { it.id == chapterId }) }) }
        chapterFile(workId, chapterId).delete()
        cardFile(workId, chapterId).delete()
        reviewFile(workId, chapterId).delete()
        draftFile(workId, chapterId).delete()
        draftReferenceFile(workId, chapterId).delete()
        draftRevisionFile(workId, chapterId).delete()
        blocksFile(workId, chapterId).delete()
        marksFile(workId, chapterId).delete()
        // 指向这章的范本分析一起清掉；清不掉也不挡删章，备份和恢复会跳过这类孤儿分析。
        runCatching { WritingReferences.forgetTarget(File(dir(workId), WritingReferences.DIRECTORY), chapterId) }
        // 这章的 AI 原稿和改法计数也清掉；清不掉也不挡删章（备份时按现有的章过滤）。
        runCatching { if (File(dir(workId), LEARN).isFile) updateLearning(workId) { EditLearning.forgetChapter(it, chapterId) } }
        // 这章的交接卡也清掉；清不掉也不挡删章（备份时按现有的章过滤）。
        runCatching { if (File(dir(workId), HANDOFFS).isFile) saveHandoff(workId, chapterId, null) }
        // 分层前情里这章的内容也要去掉；清不掉也不挡删章。
        runCatching { if (before != null && work != null && File(dir(workId), DIGESTS).isFile) forgetDigestChapter(workId, before, work, chapterId) }
        // 审稿记在这章的待改也去掉；清不掉也不挡删章。
        runCatching { if (File(dir(workId), REVIEWS).isFile) updateReviews(workId) { all -> all.filter { it.chapterId != chapterId } } }
        // 这章的“已整理”标记和整理记录也去掉；清不掉也不挡删章。
        runCatching { if (chapterId in assist(workId).synced) updateAssist(workId) { it.copy(synced = it.synced - chapterId) } }
        runCatching { ledgerCommits(workId).let { all -> if (all.any { it.chapterId == chapterId }) saveCommits(workId, all.filter { it.chapterId != chapterId }) } }
        // 这章还没写进去的整理结果、上次没要的也去掉；清不掉也不挡删章（恢复时按正文指纹认，对不上不恢复）。
        runCatching { updateSyncPending(workId) { it.without(listOf(chapterId), declinedToo = true) } }
        return work
    }

    /**
     * 删章前处理这几章记进账本的：[LedgerOnDelete.RETRACT] 先按整理记录倒回去（账本之后又改过的倒不了，跳过），
     * 剩下的这一章的条目删掉（收在这一章的旧伏笔改回还开着，见 [LedgerCommits.retract]）；[LedgerOnDelete.FLAG] 标待复核，每章记一笔变更登记。
     * 几章一起处理（删卷）：后面的章先倒（后面章的整理改过前面章记的，比如收了前面埋的伏笔，先倒回它，前面那章才对得上），
     * 整批在内存里改好一次写进去、只存一个历史版本 [volumeLabel]，删一大卷也不会把删之前那一版和更早的挤掉。
     */
    private fun forgetChaptersLedger(workId: String, work: Work, chapterIds: List<String>, mode: LedgerOnDelete, volumeLabel: String? = null) {
        if (!File(dir(workId), LEDGER).isFile) return
        checkLedgerWritable(workId)
        val before = ledger(workId)
        val commits = if (mode == LedgerOnDelete.RETRACT) ledgerCommits(workId) else emptyList()
        val now = clock()
        var working = before
        val flagged = mutableMapOf<String, List<LedgerEntry>>()
        chapterIds.asReversed().forEach { chapterId ->
            val number = chapterNo(work, chapterId) ?: (work.chapters.indexOfFirst { it.id == chapterId } + 1)
            when (mode) {
                LedgerOnDelete.RETRACT -> {
                    val mine = commits.filter { it.chapterId == chapterId }
                    if (mine.isNotEmpty()) try {
                        working = StoryLedger.apply(working, mine.asReversed().flatMap { it.inverse }, now).first
                    } catch (_: LedgerConflict) {
                        // 之后又改过：不按记录倒回，下面按现在的样子删这一章的条目。
                    }
                    val own = working.filter { it.chapterId == chapterId || LedgerCommits.uncorrects(it, chapterId) }
                    if (own.isNotEmpty()) working = StoryLedger.apply(working, own.map { LedgerCommits.retract(it, number, chapterId) }, now).first
                }
                LedgerOnDelete.FLAG -> {
                    val own = working.filter { it.chapterId == chapterId && !it.recheck }
                    if (own.isNotEmpty()) {
                        working = StoryLedger.apply(working, own.map { LedgerOp.Update(it.copy(recheck = true), expected = it) }, now).first
                        flagged[chapterId] = own
                    }
                }
            }
        }
        if (working == before) return
        val label = volumeLabel ?: run {
            val number = chapterNo(work, chapterIds.single()) ?: (work.chapters.indexOfFirst { it.id == chapterIds.single() } + 1)
            if (mode == LedgerOnDelete.RETRACT) "删除第 $number 章：撤掉这一章的整理" else "删除第 $number 章：这一章记进账本的标待复核"
        }
        saveLedger(workId, before, working, label)
        chapterIds.forEach { chapterId ->
            val own = flagged[chapterId] ?: return@forEach
            val number = chapterNo(work, chapterId) ?: (work.chapters.indexOfFirst { it.id == chapterId } + 1)
            val title = work.chapter(chapterId)?.title.orEmpty()
            runCatching {
                addChange(workId, ChangeEntry(newId(), clock(), ChangeKind.CASCADE, "", title,
                    "第 $number 章「$title」删掉了：这一章记进账本的 ${own.size} 条留着，已在账本里标“待复核”：" +
                        own.take(5).joinToString("；") { it.text.take(30) } + if (own.size > 5) "……" else "",
                    canon = true))
            }
        }
    }

    /**
     * 删章以后整理分层前情：卷摘要的 [VolumeDigest.chapters] 去掉这一章，卷摘要标过期（里面还有这章的事，下次收尾重新汇总）；
     * 故事至今盖到了这一章（写到这章或更后面）也标过期；写到的正是这一章，改成写到它前面那一章（章号跟着改），
     * “写到哪”不丢，回头重收旧章时不动梗概的保护照样成立。作者改过的不标过期（下次也不会自动重整），只改章列表、写到哪。
     */
    private fun forgetDigestChapter(workId: String, before: Work, after: Work, chapterId: String) {
        val index = before.chapters.indexOfFirst { it.id == chapterId }
        updateDigests(workId) { d ->
            val volumes = d.volumes.mapValues { (_, v) ->
                if (chapterId !in v.chapters) v else v.copy(chapters = v.chapters - chapterId, stale = v.stale || !v.edited)
            }
            val story = d.story?.let { s ->
                val at = before.chapters.indexOfFirst { it.id == s.throughId }
                if (index < 0 || at < index) return@let s
                // 写到的正是这一章而前面没有章了：梗概只剩这章的事，去掉。
                val through = if (s.throughId != chapterId) s.throughId else before.chapters.getOrNull(index - 1)?.id ?: return@let null
                // 后面的章章号往前挪了一位，写到哪的章号跟着改。
                s.copy(throughId = through, throughNo = chapterNo(after, through) ?: s.throughNo, stale = s.stale || !s.edited)
            }
            d.copy(story = story, volumes = volumes)
        }
    }

    // ---------- 状态与变更登记 ----------

    /**
     * 改一章的状态（写作台收好时记成已收尾，导入时按文件名记）。没有定稿锁了：改出已收尾不用写原因（[reason] 有就记上），
     * 照旧记一条登记；[canon] 为真表示改动涉及设定。记成已收尾时把正文存一个历史版本，记一条登记。状态没变不记。
     * [currentText] 不为空时先在同一把锁里存下眼前的正文（存不成就不改状态）。
     */
    @Synchronized
    fun setStatus(workId: String, chapterId: String, status: ChapterStatus, reason: String = "", canon: Boolean = false, currentText: String? = null): Work? {
        var work = get(workId) ?: return null
        var c = work.chapter(chapterId) ?: return null
        if (currentText != null) {
            work = requireNotNull(saveText(workId, chapterId, currentText)) { "章节不在了" }
            c = requireNotNull(work.chapter(chapterId)) { "章节不在了" }
        }
        if (c.status == status) return work
        val wasFinal = c.status == ChapterStatus.FINAL
        when {
            wasFinal -> addChange(workId, ChangeEntry(newId(), clock(), ChangeKind.UNLOCK, c.id, c.title, reason.trim(), canon,
                textHash = ChapterSyncs.hash(text(workId, chapterId)), summaryHash = ChapterSyncs.hash(card(workId, chapterId).summary)))
            status == ChapterStatus.FINAL -> {
                text(workId, chapterId).takeIf { it.isNotBlank() }?.let { snapshot(workId, chapterId, it) }
                addChange(workId, ChangeEntry(newId(), clock(), ChangeKind.FINALIZE, c.id, c.title, reason.trim(), canon))
            }
        }
        return update(workId) { w -> w.copy(volumes = w.volumes.map { v -> v.copy(chapters = v.chapters.map { if (it.id == chapterId) it.copy(status = status) else it }) }) }
    }

    private val changesFile get() = "changes.json"

    @Synchronized
    fun changes(workId: String): List<ChangeEntry> {
        val file = File(dir(workId), changesFile)
        if (!file.isFile) return emptyList()
        return try {
            val a = JSONArray(file.readText())
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.toChange() }.sortedByDescending { it.at }
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            emptyList()
        }
    }

    private fun writeChanges(workId: String, list: List<ChangeEntry>) {
        check(DurableFiles.write(File(dir(workId), changesFile), JSONArray().apply { list.forEach { put(it.toJson()) } }.toString().toByteArray())) { "无法保存变更登记" }
        update(workId) { it }
    }

    /** 记一条登记（也用于和章节无关的设定变更）。 */
    @Synchronized
    fun addChange(workId: String, entry: ChangeEntry) {
        require(get(workId) != null) { "作品不在了" }
        val list = changes(workId)
        // 新登记排最前：同一毫秒里连记两条时，时间往后挪一毫秒。
        val at = maxOf(entry.at, (list.maxOfOrNull { it.at } ?: 0L) + 1)
        writeChanges(workId, list + entry.copy(at = at))
    }

    @Synchronized
    fun markSynced(workId: String, changeId: String, synced: Boolean = true) =
        writeChanges(workId, changes(workId).map { if (it.id == changeId) it.copy(synced = synced) else it })

    // ---------- 故事账本 ----------

    private fun ledgerHistoryDir(workId: String) = File(dir(workId), LEDGER_HISTORY)

    /** 故事账本（见 [StoryLedger]）；还没有是空的。读不出时另存坏文件、当作空的。 */
    @Synchronized
    fun ledger(workId: String): List<LedgerEntry> {
        val file = File(dir(workId), LEDGER)
        if (!file.isFile) return emptyList()
        return try {
            StoryLedger.parse(file.readText())
        } catch (e: Exception) {
            check(DurableFiles.keptDamaged(file, file.readBytes())) { "故事账本损坏，且无法保存原件" }
            emptyList()
        }
    }

    /**
     * 改账本：一批改动 [ops] 一起写进去（写不进去就都不算），改之前的样子存进历史（[label] 说明为什么改）。
     * 返回实际新加了几条（重复的不加）。
     */
    @Synchronized
    fun applyLedger(workId: String, ops: List<LedgerOp>, label: String): Int =
        synchronized(processLock) { applyLedgerLocked(workId, ops, label) }

    /** 改账本之前：作品还在、账本读得出（读不出另存原件、报错，不拿空账本覆盖坏文件）。 */
    private fun checkLedgerWritable(workId: String) {
        require(File(dir(workId), WORK).isFile) { "作品不在了" }
        val source = File(dir(workId), LEDGER)
        if (source.isFile) {
            val raw = source.readBytes()
            try { StoryLedger.parse(raw.toString(Charsets.UTF_8)) } catch (failure: Exception) {
                check(DurableFiles.keptDamaged(source, raw)) { "故事账本损坏，且无法保存原件" }
                throw IllegalStateException("故事账本损坏，已保存原件，请先核对后再修改", failure)
            }
        }
    }

    private fun applyLedgerLocked(workId: String, ops: List<LedgerOp>, label: String): Int {
        checkLedgerWritable(workId)
        val before = ledger(workId)
        val (after, added) = StoryLedger.apply(before, ops, clock())
        if (after == before) return 0
        saveLedger(workId, before, after, label)
        return added
    }

    /**
     * 整理进账本：一章一组改动（[groups]，按章号先后），整批一起写进去、只存一个历史版本（[label]），
     * 每章另记一笔能撤回的整理记录（[LedgerCommit]，见 [revertChapterSync]）。返回实际新加了几条（重复的不加）。
     */
    @Synchronized
    fun applyLedgerByChapter(workId: String, groups: List<ChapterLedgerOps>, label: String): Int = synchronized(processLock) {
        checkLedgerWritable(workId)
        val before = ledger(workId)
        val now = clock()
        var working = before
        var added = 0
        val commits = mutableListOf<LedgerCommit>()
        groups.forEach { g ->
            val (next, n) = StoryLedger.apply(working, g.ops, now)
            val inverse = LedgerCommits.inverse(working, next, LedgerCommits.touched(g.ops))
            if (inverse.isNotEmpty()) commits += LedgerCommit(g.chapterId, g.chapterNo, now, g.label, inverse)
            working = next
            added += n
        }
        if (working == before) return@synchronized 0
        saveLedger(workId, before, working, label)
        // 整理记录写不进去不挡整理：账本已经写好了，只是这几章撤回不了，要从历史版本核对。
        if (commits.isNotEmpty()) runCatching { saveCommits(workId, ledgerCommits(workId) + commits) }
        added
    }

    private fun commitsFile(workId: String) = File(dir(workId), LEDGER_COMMITS)

    /** 各章整理进账本的记录（能撤回的，见 [LedgerCommit]），先记的在前；还没有是空的。读不出时另存坏文件、当作空的（只是撤回不了）。 */
    @Synchronized
    fun ledgerCommits(workId: String): List<LedgerCommit> {
        val file = commitsFile(workId)
        if (!file.isFile) return emptyList()
        return try {
            LedgerCommits.parse(file.readText())
        } catch (e: Exception) {
            check(DurableFiles.keptDamaged(file, file.readBytes())) { "账本的整理记录损坏，且无法保存原件" }
            emptyList()
        }
    }

    private fun syncPendingFile(workId: String) = File(dir(workId), SYNC_PENDING)

    /**
     * 还没写进去的整理结果、各章上次没要的（[SyncPendingState]）；还没有是空的。读不出时另存坏文件、当作空的（只是要再整理一次）。
     * 只存在本机：不进备份，从备份恢复时清掉（恢复后的正文、账本和它对不上）。
     */
    @Synchronized
    fun syncPending(workId: String): SyncPendingState {
        val file = syncPendingFile(workId)
        if (!file.isFile) return SyncPendingState()
        return try {
            SyncPendings.parse(file.readText())
        } catch (e: Exception) {
            check(DurableFiles.keptDamaged(file, file.readBytes())) { "暂存的整理结果损坏，且无法保存原件" }
            SyncPendingState()
        }
    }

    /** 改暂存的整理结果：读改写在同一把锁里（先本对象再 [processLock]，和别的写一样），和账本一样走写作保存日志。没变就不写。返回改后的。 */
    fun updateSyncPending(workId: String, transform: (SyncPendingState) -> SyncPendingState): SyncPendingState = withProcessLock {
        require(File(dir(workId), WORK).isFile) { "作品不在了" }
        val old = syncPending(workId)
        val next = transform(old)
        if (next == old) return@withProcessLock old
        val file = syncPendingFile(workId)
        if (next.isEmpty) {
            if (file.exists()) check(file.delete()) { "无法清理暂存的整理结果" }
            return@withProcessLock next
        }
        val bytes = SyncPendings.toJson(next).toString().toByteArray()
        beginSave(workId, "pending", workId, bytes)
        check(DurableFiles.write(file, bytes)) { "无法暂存整理结果" }
        // 不改作品信息的修改时间：这只是本机的暂存，不该让本机的作品看起来比备份新。
        completeSave(workId)
        next
    }

    /** 存整理记录（只留最近 [LedgerCommits.KEEP] 笔，按整章去，见 [LedgerCommits.trim]），和账本一样走写作保存日志。 */
    private fun saveCommits(workId: String, commits: List<LedgerCommit>) {
        val file = commitsFile(workId)
        if (commits.isEmpty() && !file.exists()) return
        val bytes = LedgerCommits.toJson(LedgerCommits.trim(commits)).toString().toByteArray()
        beginSave(workId, "commits", workId, bytes)
        check(DurableFiles.write(file, bytes)) { "无法保存账本的整理记录" }
        update(workId) { it }
        completeSave(workId)
    }

    /**
     * 撤回这一章的整理：这一章的各笔整理记录（后记的先倒）一批倒回账本（改之前的样子照样存一版历史），这一章不再算已整理。
     * 之后账本里这些条目又被改过（手动改、后面章的整理、换回旧版本）：整批不撤，报 [LedgerCommits.CONFLICT]。返回倒回了几处。
     */
    @Synchronized
    fun revertChapterSync(workId: String, chapterId: String): Int = synchronized(processLock) {
        val all = ledgerCommits(workId)
        val mine = all.filter { it.chapterId == chapterId }
        check(mine.isNotEmpty()) { "这一章没有能撤回的整理" }
        val ops = mine.asReversed().flatMap { it.inverse }
        checkLedgerWritable(workId)
        // 先在内存里试一遍：账本之后改过就整批不撤，什么都不动。
        try {
            StoryLedger.apply(ledger(workId), ops, clock())
        } catch (e: LedgerConflict) {
            throw IllegalStateException(LedgerCommits.CONFLICT, e)
        }
        // 先去掉整理记录和“已整理”标记，再倒回账本：中途断电最多是这一章没撤成、要重新整理，
        // 不会留下一笔已经倒回去、再撤就对不上的记录，也不会账本撤了这一章还算已整理。
        val mark = assist(workId).synced[chapterId]
        saveCommits(workId, all.filter { it.chapterId != chapterId })
        if (mark != null) updateAssist(workId) { it.copy(synced = it.synced - chapterId) }
        try {
            applyLedgerLocked(workId, ops, "撤回第 ${mine.last().chapterNo} 章的整理")
        } catch (e: Exception) {
            // 账本没写成：整理记录和标记放回去。
            runCatching {
                saveCommits(workId, all)
                if (mark != null) updateAssist(workId) { it.copy(synced = it.synced + (chapterId to mark)) }
            }
            throw if (e is LedgerConflict) IllegalStateException(LedgerCommits.CONFLICT, e) else e
        }
        ops.size
    }

    /** 把账本 [entries] 存成 [folder] 里的一个历史版本（[label] 说明之后为什么改），只留最近 [LEDGER_KEEP] 版。 */
    private fun archiveLedger(folder: File, entries: List<LedgerEntry>, label: String) {
        folder.mkdirs()
        val taken = folder.listFiles().orEmpty().mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }.toSet()
        var at = clock()
        while (at in taken) at++
        val old = StoryLedger.toJson(entries).put("label", label)
        check(DurableFiles.write(File(folder, "$at.json"), old.toString().toByteArray())) { "无法保存账本的历史版本" }
        folder.listFiles().orEmpty().filter { it.name.removeSuffix(".json").toLongOrNull() != null }
            .sortedByDescending { it.name.removeSuffix(".json").toLong() }.drop(LEDGER_KEEP).forEach { it.delete() }
    }

    private fun saveLedger(workId: String, before: List<LedgerEntry>, after: List<LedgerEntry>, label: String) {
        if (File(dir(workId), LEDGER).isFile) archiveLedger(ledgerHistoryDir(workId), before, label)
        val bytes = StoryLedger.toJson(after).toString().toByteArray()
        beginSave(workId, "ledger", workId, bytes)
        check(DurableFiles.write(File(dir(workId), LEDGER), bytes)) { "无法保存故事账本" }
        savePhaseHook?.invoke("ledger-body")
        update(workId) { it }
        completeSave(workId)
    }

    /** 账本的历史版本（每次改之前的样子），新的在前。 */
    @Synchronized
    fun ledgerVersions(workId: String): List<LedgerVersion> =
        ledgerHistoryDir(workId).listFiles().orEmpty().mapNotNull { f ->
            val at = f.name.removeSuffix(".json").toLongOrNull() ?: return@mapNotNull null
            runCatching {
                val o = JSONObject(f.readText())
                LedgerVersion(at, o.optString("label"), o.optJSONArray("entries")?.length() ?: 0)
            }.getOrNull()
        }.sortedByDescending { it.at }

    /** 某个历史版本的账本；读不出返回 null。 */
    @Synchronized
    fun ledgerVersion(workId: String, at: Long): List<LedgerEntry>? =
        File(ledgerHistoryDir(workId), "$at.json").takeIf { it.isFile }?.let { runCatching { StoryLedger.parse(it.readText()) }.getOrNull() }

    /** 换回某个历史版本（现在的样子也存进历史，可以再换回来）。 */
    @Synchronized
    fun restoreLedger(workId: String, at: Long): Boolean = synchronized(processLock) { restoreLedgerLocked(workId, at) }

    private fun restoreLedgerLocked(workId: String, at: Long): Boolean {
        val old = ledgerVersion(workId, at) ?: return false
        val now = ledger(workId)
        if (old == now) return true
        saveLedger(workId, now, old, "换回旧版本")
        return true
    }

    /**
     * 给账本补章 id（写作模式 v2，[LedgerIds.fill]）：有条目缺章 id、又能按现在的目录补上时补一次，走 [applyLedger]
     * （改之前的样子存一版历史，说明“补章 id”），章号不动。打开作品时调。没有可补的什么都不写。返回补了几条。
     */
    @Synchronized
    fun fillLedgerIds(workId: String): Int = synchronized(processLock) {
        if (!File(dir(workId), LEDGER).isFile) return@synchronized 0
        val work = get(workId) ?: return@synchronized 0
        checkLedgerWritable(workId)
        val before = ledger(workId)
        if (before.none(LedgerIds::missing)) return@synchronized 0
        val after = LedgerIds.fill(before, work, work.chapters.associate { it.id to card(workId, it.id) })
        val changed = before.indices.filter { after[it] !== before[it] }
        if (changed.isEmpty()) return@synchronized 0
        applyLedgerLocked(workId, changed.map { LedgerOp.Update(after[it], expected = before[it], exact = true) }, LedgerIds.LABEL)
        // 各章的整理记录带着整理后那一刻的样子（撤回时比对）：补了章 id 的条目，记录里的样子跟着换，不然补完以后哪一章都撤不回了。
        // 写不进去不挡补章 id（和整理时一样：只是这几章撤回不了，要从历史版本核对）。
        val filled = changed.associate { before[it] to after[it] }
        runCatching {
            val commits = ledgerCommits(workId)
            val next = LedgerIds.refreshExpected(commits, filled)
            if (next != commits) saveCommits(workId, next)
        }
        changed.size
    }

    private fun cardFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId.card.json")
    }

    /** 细纲卡文件的指纹（修改时间和大小，不读内容）：体检这类只想知道卡变没变的用。没有卡为 0。 */
    fun cardStamp(workId: String, chapterId: String): Long =
        cardFile(workId, chapterId).let { f -> if (f.isFile) f.lastModified() * 31 + f.length() else 0L }

    @Synchronized
    fun card(workId: String, chapterId: String): ChapterCard {
        val file = cardFile(workId, chapterId)
        if (!file.isFile) return ChapterCard()
        return try {
            JSONObject(file.readText()).toCard()
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            ChapterCard()
        }
    }

    // ---------- 写作 AI 记录 ----------

    private fun logFile(workId: String) = File(dir(workId), "ailog.json")

    /** 写作 AI 的记录，新的在前。 */
    @Synchronized
    fun aiLog(workId: String): List<WriteRecord> {
        val file = logFile(workId)
        if (!file.isFile) return emptyList()
        return runCatching {
            val a = JSONArray(file.readText())
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(WriteRecord::fromJson) }
        }.getOrDefault(emptyList()).sortedByDescending { it.at }
    }

    private fun writeLog(workId: String, list: List<WriteRecord>) {
        require(File(dir(workId), WORK).isFile) { "作品不在了" }
        check(DurableFiles.write(logFile(workId), JSONArray().apply { list.take(WriteRecord.KEEP).forEach { put(it.toJson()) } }.toString().toByteArray())) { "无法保存记录" }
    }

    @Synchronized
    fun addAiLog(workId: String, record: WriteRecord) = writeLog(workId, listOf(record) + aiLog(workId))

    @Synchronized
    fun deleteAiLog(workId: String, id: String) = writeLog(workId, aiLog(workId).filterNot { it.id == id })

    private fun draftFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId.draft.txt")
    }

    private fun draftReferenceFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId.draft.reference.json")
    }

    private fun draftRevisionFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId.draft.revision.json")
    }

    /** 以前草稿页上 AI 写的本章草稿。草稿页删了：打开作品时存成一个历史版本（[migrateDrafts]），文件照留、随备份。 */
    @Synchronized
    fun draft(workId: String, chapterId: String): String = draftFile(workId, chapterId).takeIf { it.isFile }?.readText().orEmpty()

    /**
     * 草稿页删了（写作模式 v2 第 7 步）：把各章留着的 AI 草稿存成该章的历史版本，作者在“历史版本”里还能看、能换回。
     * 先存 `<章>.draft.revision.json` 里的创作初稿、对照版本（有、读得出、和草稿不一样才存），最后存草稿本身，
     * 历史里最新的一版是草稿。历史版本没有标签，存的时间是现在（[snapshot] 只能往最新的后面加，不能按草稿原来的时间插），
     * 每章仍最多留 [KEEP_SNAPSHOTS] 版：历史满了时最旧的一版会被挤掉。
     *
     * 草稿文件、来源记录、备份键一样不动。转过的记在作品目录的 [DRAFTS_CONVERTED] 里（章 id → 转的那几份文字的指纹），
     * 同样的草稿下次打开不再转；这个文件不进备份，恢复一份带草稿的旧备份后作品目录是新装的，打开时再转一次。
     * 历史里已经有一模一样的一版就不再存（恢复不动历史目录），所以转几次都不重复。打开作品时调；返回这次新存了几版。
     */
    @Synchronized
    fun migrateDrafts(workId: String): Int = synchronized(processLock) {
        val work = get(workId) ?: return@synchronized 0
        val marker = File(dir(workId), DRAFTS_CONVERTED)
        val done: Map<String, String> = runCatching {
            JSONObject(marker.readText()).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
        }.getOrDefault(emptyMap())
        val next = done.toMutableMap()
        var saved = 0
        for (chapter in work.chapters) {
            val body = draft(workId, chapter.id)
            if (body.isBlank()) continue
            val revisionFile = draftRevisionFile(workId, chapter.id)
            // 只读：读不出的创作初稿不留底、不另存（那是以前草稿页的事），只转草稿本身。
            val revision = revisionFile.takeIf { it.isFile }
                ?.let { f -> runCatching { DraftRevisionCodec.decode(f.readText(), body) }.getOrNull() }
            val texts = listOfNotNull(revision?.initialText, revision?.alternateText, body)
                .filter { it.isNotBlank() }.distinct().let { list -> list.filter { it != body } + body }
            val stamp = WritingReferences.fingerprint(texts.joinToString("\u0000"))
            if (done[chapter.id] == stamp) continue
            val known = history(workId, chapter.id).mapNotNull { snapshotText(workId, chapter.id, it.at) }.toSet()
            for (text in texts) if (text !in known && snapshot(workId, chapter.id, text)) saved++
            next[chapter.id] = stamp
        }
        if (next != done) {
            val json = JSONObject().apply { next.forEach { (k, v) -> put(k, v) } }
            check(DurableFiles.write(marker, json.toString().toByteArray())) { "无法记下草稿已转成历史版本" }
        }
        saved
    }

    /** A damaged or mismatched provenance file is an adoption blocker, not an absent reference. */
    @Synchronized
    fun draftContent(workId: String, chapterId: String): DraftContent {
        val body = draft(workId, chapterId)
        if (body.isEmpty()) return DraftContent(body)
        val file = draftReferenceFile(workId, chapterId)
        val provenance = if (!file.isFile) DraftContent(body,
            provenanceError = "旧草稿缺少来源记录，无法核验范本，请重新生成后采纳", blocked = true)
        else try {
            DraftReferenceCodec.decode(file.readText(), body)
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            DraftContent(body, provenanceError = "草稿的范本来源记录损坏或与正文不一致，请重新生成", blocked = true)
        }
        val revision = draftRevisionFile(workId, chapterId)
        if (!revision.exists()) return provenance
        return try {
            provenance.copy(revision = DraftRevisionCodec.decode(revision.readText(), body))
        } catch (e: Exception) {
            val kept = revision.isFile && runCatching { DurableFiles.keptDamaged(revision, revision.readBytes()) }.getOrDefault(false)
            provenance.copy(revisionError = if (kept) "创作初稿或对照版本损坏，已另存问题文件；请检查备份"
                else "创作初稿或对照版本损坏，无法安全留底；已阻止草稿覆盖")
        }
    }

    @Synchronized
    fun saveDraft(workId: String, chapterId: String, text: String, reference: DraftReferenceProvenance? = null,
                  blocked: Boolean = false, revision: DraftRevisionSnapshot? = null, beats: DraftBeats? = null) =
        synchronized(processLock) { saveDraftLocked(workId, chapterId, text, reference, blocked, revision, beats) }

    /** [beats] 是逐拍写的进度：和正文、来源记录在同一次保存里落盘（见 [DraftBeats]）。 */
    private fun saveDraftLocked(workId: String, chapterId: String, text: String, reference: DraftReferenceProvenance?,
                                blocked: Boolean, revision: DraftRevisionSnapshot?, beats: DraftBeats?) {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能覆盖草稿" }
        require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        val file = draftFile(workId, chapterId)
        val source = draftReferenceFile(workId, chapterId)
        val revisionFile = draftRevisionFile(workId, chapterId)
        // A readable draft must not make its only damaged revision snapshot disappear.
        // This guard also covers callers that never opened the draft screen.
        if (revisionFile.exists()) {
            check(revisionFile.isFile) { "创作初稿文件不是普通文件，已阻止覆盖" }
            val oldBytes = revisionFile.readBytes()
            val oldBody = file.takeIf { it.isFile }?.readText().orEmpty()
            if (runCatching { DraftRevisionCodec.decode(oldBytes.toString(Charsets.UTF_8), oldBody) }.isFailure)
                check(DurableFiles.keptDamaged(revisionFile, oldBytes)) { "损坏的创作初稿无法安全留底，已阻止覆盖" }
        }
        if (text.isEmpty()) {
            require(revision == null) { "空草稿不能附带创作初稿" }
            if (!file.exists() && !source.exists() && !revisionFile.exists()) return
            beginSave(workId, "draft", chapterId, byteArrayOf(), draftSource = null)
            try {
                check(!file.exists() || file.delete()) { "无法删除草稿" }
                savePhaseHook?.invoke("draft-body")
                check(!source.exists() || source.delete()) { "无法删除草稿范本来源" }
                check(!revisionFile.exists() || revisionFile.delete()) { "无法删除创作初稿" }
            } catch (failure: Exception) {
                runCatching { recoverPendingSave(workId) }
                throw failure
            }
        } else {
            val provenance = DraftReferenceCodec.encode(text, reference, blocked, beats).toString()
            val snapshot = revision?.let { DraftRevisionCodec.encode(text, it.initialText, it.alternateText).toString() }
            if (file.isFile && source.isFile && file.readText() == text && source.readText() == provenance &&
                (if (snapshot == null) !revisionFile.exists() else revisionFile.isFile && revisionFile.readText() == snapshot)) return
            beginSave(workId, "draft", chapterId, text.toByteArray(), draftSource = provenance.toByteArray(),
                draftRevision = snapshot?.toByteArray())
            try {
                if (!file.isFile || file.readText() != text) {
                    check(DurableFiles.write(file, text.toByteArray())) { "无法保存草稿" }
                }
                savePhaseHook?.invoke("draft-body")
                check(DurableFiles.write(source, provenance.toByteArray())) { "无法保存草稿范本来源" }
                if (snapshot == null) check(!revisionFile.exists() || revisionFile.delete()) { "无法清理旧创作初稿" }
                else check(DurableFiles.write(revisionFile, snapshot.toByteArray())) { "无法保存创作初稿" }
            } catch (failure: Exception) {
                runCatching { recoverPendingSave(workId) }
                throw failure
            }
        }
        // 草稿也是作者的内容：仅改草稿或明确删除草稿时，备份也必须算新版本。
        update(workId) { it }
        completeSave(workId)
    }

    /** 以前三道审稿存的结果（`<章>.review.json`，不进备份）：审读删了，文件留在盘上不读；删章时跟着删。 */
    private fun reviewFile(workId: String, chapterId: String): File {
        require(ID.matches(chapterId)) { "章节 id 无效" }
        return File(dir(workId), "$chapterId.review.json")
    }

    @Synchronized
    fun saveCard(workId: String, chapterId: String, card: ChapterCard) {
        require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        val old = card(workId, chapterId)
        if (card.points != old.points) card.points?.let(ChapterPoints::check)
        val next = linkMoves(workId, card).let { if (it.summary != old.summary) it.copy(summaryStale = false) else it }
            .copy(updatedAt = maxOf(clock(), old.updatedAt + 1))
        check(DurableFiles.write(cardFile(workId, chapterId), next.toJson().toString().toByteArray())) { "无法保存本章要点" }
        update(workId) { it }
    }

    /** 伏笔动作里还没对上账本的，按内容对一次（见 [ForeshadowMoves.link]）；都对上了、没有账本时不读账本。 */
    private fun linkMoves(workId: String, card: ChapterCard): ChapterCard {
        if (card.moves.none { it.ledgerId.isEmpty() } || !File(dir(workId), LEDGER).isFile) return card
        val ledger = runCatching { ledger(workId) }.getOrNull() ?: return card
        return card.copy(moves = ForeshadowMoves.link(card.moves, ledger))
    }

    /**
     * 按字段改细纲卡：在同一把锁里读出现在的卡、改、写回，只动 [transform] 改到的字段
     * （比如 `updateCard(w, c) { it.copy(summary = 摘要) }`），不会拿旧卡片把别处刚写的字段盖掉。
     * 返回改后的卡；没改动不写盘，返回原卡。
     */
    @Synchronized
    fun updateCard(workId: String, chapterId: String, transform: (ChapterCard) -> ChapterCard): ChapterCard {
        require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        val old = card(workId, chapterId)
        val changed = transform(old).let { if (it.moves != old.moves) linkMoves(workId, it) else it }
            .let { if (it.summary != old.summary) it.copy(summaryStale = false) else it }
        if (changed.copy(updatedAt = old.updatedAt) == old) return old
        if (changed.points != old.points) changed.points?.let(ChapterPoints::check)
        val next = changed.copy(updatedAt = maxOf(clock(), old.updatedAt + 1))
        check(DurableFiles.write(cardFile(workId, chapterId), next.toJson().toString().toByteArray())) { "无法保存本章要点" }
        update(workId) { it }
        return next
    }

    /** 删一卷，连同卷里的章。至少留一卷。 */
    @Synchronized
    fun deleteVolume(workId: String, volumeId: String, ledger: LedgerOnDelete = LedgerOnDelete.FLAG): Work? {
        val work = get(workId) ?: return null
        if (work.volumes.size <= 1) return work
        val volume = work.volumes.firstOrNull { it.id == volumeId }
        if (volume != null && volume.chapters.isNotEmpty()) synchronized(processLock) {
            recoverPendingSave(workId)
            check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能删除章节" }
            // 整卷记进账本的一批处理、只存一个历史版本（见 [forgetChaptersLedger]）；写不进去就不删。
            val n = work.volumes.indexOfFirst { it.id == volumeId } + 1
            val what = if (ledger == LedgerOnDelete.RETRACT) "撤掉这一卷的整理" else "这一卷记进账本的标待复核"
            forgetChaptersLedger(workId, work, volume.chapters.map { it.id }, ledger, "删除第 $n 卷「${volume.title}」：$what")
            // 再一章一章删：章号会变的章固定细纲章号（见 [deleteChapter]）。
            volume.chapters.forEach { deleteChapterLocked(workId, it.id, ledger, skipLedger = true) }
        }
        val next = update(workId) { w -> w.copy(volumes = w.volumes.filterNot { it.id == volumeId }) }
        // 这一卷的卷摘要一起清掉；清不掉也不挡删卷（备份时按现有的卷过滤）。
        runCatching { if (File(dir(workId), DIGESTS).isFile) updateDigests(workId) { it.copy(volumes = it.volumes - volumeId) } }
        return next
    }

    /**
     * 章往前（[delta] < 0）或往后挪一位；在卷首往前挪就挪到上一卷末尾，卷末往后挪就到下一卷开头。
     * 和拖动一样走 [moveChapterTo]（章号会变的章固定细纲章号），返回改后的作品；到头了不动，返回原作品。
     */
    fun moveChapter(workId: String, chapterId: String, delta: Int): Work? {
        val w = get(workId) ?: return null
        val vi = w.volumes.indexOfFirst { v -> v.chapters.any { it.id == chapterId } }
        if (vi < 0) return w
        val ci = w.volumes[vi].chapters.indexOfFirst { it.id == chapterId }
        val target = ci + delta.coerceIn(-1, 1)
        val size = w.volumes[vi].chapters.size
        val (volume, index) = when {
            target in 0 until size -> w.volumes[vi].id to target
            target < 0 && vi > 0 -> w.volumes[vi - 1].id to w.volumes[vi - 1].chapters.size
            target >= size && vi < w.volumes.lastIndex -> w.volumes[vi + 1].id to 0
            else -> return w
        }
        moveChapterTo(workId, chapterId, volume, index)
        return get(workId)
    }

    /**
     * 把一章移到 [volumeId] 卷的第 [index] 个（从 0 数，按去掉这一章后的那一卷算）：本卷内调顺序、跨卷都用它。
     * 位置没变、章或卷不在了返回空，什么都不写。
     *
     * 按“第几章”引用章的记录（账本、设定包，见 [ChapterMove]）不能跟着改，所以章号会因为这次移动而变的章，
     * 先把原来的章号写进细纲卡的细纲章号，再换目录顺序：两步都在作品锁里；卡片先写，中途断电时卡上的章号和旧顺序也一致。
     * 定稿只锁正文，不锁顺序：定稿的章照样能移动，正文不动。
     */
    @Synchronized
    fun moveChapterTo(workId: String, chapterId: String, volumeId: String, index: Int): ChapterMove? = withProcessLock {
        val work = get(workId) ?: return@withProcessLock null
        val chapter = work.chapter(chapterId) ?: return@withProcessLock null
        val next = work.withChapterAt(chapterId, volumeId, index) ?: return@withProcessLock null
        if (next.order() == work.order()) return@withProcessLock null
        // 只读目录位置会变的那几章的卡（持着锁，不多读）。
        val newIndex = next.chapters.withIndex().associate { it.value.id to it.index }
        val cards = if (numberedRecords(workId)) work.chapters.withIndex().filter { newIndex[it.value.id] != it.index }
            .associate { it.value.id to card(workId, it.value.id) } else emptyMap()
        val pins = if (cards.isEmpty()) emptyMap() else numberPins(work, next, cards)
        pins.forEach { (id, plan) -> writeCardPlan(workId, id, plan) }
        val saved = requireNotNull(update(workId) { w -> w.withChapterAt(chapterId, volumeId, index) ?: w }) { "作品不在了" }
        val replaced = pins.keys.mapNotNull { id -> cards[id]?.plan?.takeIf { it.isNotBlank() }?.let { id to it } }.toMap()
        ChapterMove(chapterId, chapter.title, work.order(), saved.order(), pins, saved.chapters.indexOfFirst { it.id == chapterId } + 1, replaced)
    }

    /** 只改一张细纲卡的细纲章号（整张写临时文件再改名），写不成抛出。 */
    private fun writeCardPlan(workId: String, chapterId: String, plan: String) {
        val old = card(workId, chapterId)
        val next = old.copy(plan = plan, updatedAt = maxOf(clock(), old.updatedAt + 1))
        check(DurableFiles.write(cardFile(workId, chapterId), next.toJson().toString().toByteArray())) { "无法保存本章要点" }
    }

    /** 按 [order]（每卷的章 id 顺序）重排目录；章名、字数、状态用现在的。 */
    private fun reorder(workId: String, order: List<Pair<String, List<String>>>): Work = requireNotNull(update(workId) { w ->
        val byId = w.chapters.associateBy { it.id }
        val titles = w.volumes.associate { it.id to it.title }
        w.copy(volumes = order.map { (vid, ids) -> Volume(vid, titles.getValue(vid), ids.map { byId.getValue(it) }) })
    }) { "作品不在了" }

    /**
     * 撤销一次移动：目录还是移动后的样子（[ChapterMove.after]）才换回原来的顺序，否则抛 [ChapterMoveConflict]，不覆盖后来的修改。
     * 这次写进去的细纲章号，卡上还是那个值的清掉（原来写着“楔子”这类的写回原来的）；作者之后自己改过的留着。章名、字数、状态都用现在的。
     *
     * 顺序和 [moveChapterTo] 反过来：先换回目录顺序，再清细纲章号。固定的章号就是这些章在原来顺序里的章号，
     * 所以换回顺序以后、清到一半时，清了的和没清的章号都对。清的时候有一张写不成：已清的写回去、目录换回移动后的样子，
     * 再报错（“没有撤销”）；写回也不成时就停在“已换回顺序”，这时卡上留着的章号和顺序仍对得上。哪一步断电都不会让章号错位。
     */
    @Synchronized
    fun undoChapterMove(workId: String, move: ChapterMove): Work = withProcessLock {
        val work = requireNotNull(get(workId)) { "作品不在了" }
        if (work.order() != move.after) throw ChapterMoveConflict()
        val restored = reorder(workId, move.before)
        val cleared = ArrayList<Pair<String, String>>()
        try {
            move.pinned.forEach { (id, plan) ->
                if (card(workId, id).plan == plan) {
                    writeCardPlan(workId, id, move.replaced[id].orEmpty())
                    cleared += id to plan
                }
            }
        } catch (e: Exception) {
            val back = runCatching { cleared.forEach { (id, plan) -> writeCardPlan(workId, id, plan) } }.isSuccess
            if (back) runCatching { reorder(workId, move.after) }
            throw e
        }
        get(workId) ?: restored
    }

    /** 作品里有没有按章号引用章的记录：账本里写了章号的条目，或者设定包里有文档（细纲、伏笔表、察觉表常按“第几章”写）。读不出时按有算。 */
    private fun numberedRecords(workId: String): Boolean =
        pack(workId).isNotEmpty() || runCatching {
            ledger(workId).any { it.from != null || it.until != null || it.payoff != null || it.closed != null }
        }.getOrDefault(true)

    /**
     * 从 [before] 换成 [after] 时章号会变的章（细纲章号读不出数字、章名里没写第几章、目录位置变了），
     * 返回章 id → 要写进细纲卡的细纲章号，写进去章号就保持不变。[cards] 是各章的细纲卡。
     * 细纲章号空着的写原来的章号；写着“楔子”“番外一”这类读不出数字的（章号照样按目录走）写成“第N章（楔子）”，作者写的字还在。
     */
    private fun numberPins(before: Work, after: Work, cards: Map<String, ChapterCard>): Map<String, String> {
        val old = before.chapters.withIndex().associate { it.value.id to it.index }
        val new = after.chapters.withIndex().associate { it.value.id to it.index }
        return before.chapters.filter { old[it.id] != new[it.id] && cards[it.id]?.planNumber() == null }
            .mapNotNull { c ->
                val was = before.chapterNumber(c.id) ?: return@mapNotNull null
                if (after.chapterNumber(c.id) == was) return@mapNotNull null
                val plan = cards[c.id]?.plan?.trim().orEmpty()
                c.id to if (plan.isEmpty()) was.toString() else "第${was}章（$plan）"
            }.toMap()
    }

    // ---------- 正文 ----------

    @Synchronized
    fun text(workId: String, chapterId: String): String =
        chapterFile(workId, chapterId).takeIf { it.isFile }?.readText().orEmpty()

    /** 存一章正文，更新字数，并把净增的字数记到今天。返回改后的作品；正文没变返回原作品。 */
    @Synchronized
    fun saveText(workId: String, chapterId: String, text: String, today: LocalDate = LocalDate.now(), count: Boolean = true): Work? =
        synchronized(processLock) { saveTextLocked(workId, chapterId, text, today, count) }

    /**
     * [parts] 是和正文同一次保存的附带文件（收下待收块时的待收块、来源标记）：先写它们，正文最后写，中断了要么都成、要么都没发生。
     * 调用方没带来源标记、这一章又有来源标记文件时，标记按这次的改动平移（[SourceMarks.rebase]），一起保存。
     */
    private fun saveTextLocked(workId: String, chapterId: String, text: String, today: LocalDate, count: Boolean,
                               parts: List<SavePart> = emptyList()): Work? {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能覆盖正文" }
        val work = get(workId) ?: return null
        val old = work.chapter(chapterId) ?: return null
        val file = chapterFile(workId, chapterId)
        val words = WordCount.of(text)
        val oldText = if (file.isFile) file.readText() else null
        val sameText = oldText == text
        if (sameText && old.words == words && parts.isEmpty()) return work
        val all = if (sameText || parts.any { it.kind == "marks" }) parts
            else parts + listOfNotNull(rebasedMarks(workId, chapterId, oldText.orEmpty(), text))
        // 统计坏了（原文件已另存一份）：正文照常保存，只是这次不计数，也不覆盖坏的统计文件。
        val previousStats = if (count && words != old.words) statsOrDamaged() else null
        val before = previousStats?.on(today)
        beginSave(workId, "text", chapterId, text.toByteArray(), today, before, before?.plus(words - old.words), parts = all)
        all.forEach { part ->
            val target = componentFile(workId, part.kind, chapterId)
            val bytes = part.bytes
            if (bytes == null) check(!target.exists() || target.delete()) { "无法删除附带文件" }
            else check(DurableFiles.write(target, bytes)) { "无法保存附带文件" }
            savePhaseHook?.invoke("part-${part.kind}")
        }
        check(DurableFiles.write(file, text.toByteArray())) { "无法保存正文" }
        previousStats?.let { s -> saveStats(s.copy(days = s.days + (today to s.on(today) + words - old.words))) }
        val saved = update(workId) { w ->
            w.copy(volumes = w.volumes.map { v ->
                v.copy(chapters = v.chapters.map {
                    if (it.id != chapterId) it
                    else it.copy(words = words, updatedAt = clock(), status = if (it.status == ChapterStatus.OUTLINE && words > 0) ChapterStatus.DRAFT else it.status)
                })
            })
        }
        completeSave(workId)
        return saved
    }

    /**
     * 正文从 [oldText] 改成 [newText] 时这一章的来源标记跟着平移（[SourceMarks.rebase]）；没有标记文件为空。
     * 标记文件读不出：另存原件、这次不动它（读的时候再按改稿学习推断）。
     */
    private fun rebasedMarks(workId: String, chapterId: String, oldText: String, newText: String): SavePart? {
        val file = marksFile(workId, chapterId)
        if (!file.isFile) return null
        val current = try {
            SourceMarks.parse(file.readText())
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            return null
        }
        val synced = SourceMarks.sync(current, oldText)
        val next = synced.copy(textHash = SourceMarks.hash(newText), spans = SourceMarks.rebase(oldText, newText, synced.spans))
        return SavePart("marks", SourceMarks.toJson(next).toString().toByteArray())
    }

    // ---------- 待收块与来源标记（写作模式 v2） ----------

    /**
     * 这一章的待收块（[PendingBlock]），按存的先后。没有为空。上次进程死的时候还在写的，按写完了显示（[PendingBlocks.interrupted]）。
     * 读不出时另存原件（存不下就报错），当作没有：之后的保存不会把唯一的一份盖掉。
     */
    @Synchronized
    fun blocks(workId: String, chapterId: String): List<PendingBlock> {
        val file = blocksFile(workId, chapterId)
        if (!file.isFile) return emptyList()
        val raw = file.readBytes()
        return try {
            PendingBlocks.interrupted(PendingBlocks.parse(raw.toString(Charsets.UTF_8)), PROCESS_START)
        } catch (e: Exception) {
            check(DurableFiles.keptDamaged(file, raw)) { "待收块损坏，且无法保存原件" }
            emptyList()
        }
    }

    /** 存这一章的待收块（空的就删掉文件）：走写作保存日志，改作品时间（待收块也是要进备份的内容）。没变不写。 */
    @Synchronized
    fun saveBlocks(workId: String, chapterId: String, blocks: List<PendingBlock>) = synchronized(processLock) { saveBlocksLocked(workId, chapterId, blocks) }

    /** 按 [transform] 改这一章的待收块：读改写在同一把锁里。返回改后的。 */
    @Synchronized
    fun updateBlocks(workId: String, chapterId: String, transform: (List<PendingBlock>) -> List<PendingBlock>): List<PendingBlock> =
        synchronized(processLock) {
            val old = blocks(workId, chapterId)
            val next = transform(old)
            if (next != old) saveBlocksLocked(workId, chapterId, next)
            next
        }

    private fun saveBlocksLocked(workId: String, chapterId: String, blocks: List<PendingBlock>) {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能保存待收块" }
        require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        require(blocks.all { ID.matches(it.id) } && blocks.map { it.id }.toSet().size == blocks.size) { "待收块的 id 无效或重复" }
        val file = blocksFile(workId, chapterId)
        if (file.isFile) {
            val raw = file.readBytes()
            if (runCatching { PendingBlocks.parse(raw.toString(Charsets.UTF_8)) }.isFailure)
                check(DurableFiles.keptDamaged(file, raw)) { "待收块损坏，且无法保存原件" }
        }
        val bytes = if (blocks.isEmpty()) null else PendingBlocks.toJson(blocks).toString().toByteArray()
        if (bytes == null && !file.exists()) return
        if (bytes != null && file.isFile && file.readBytes().contentEquals(bytes)) return
        beginSave(workId, "blocks", chapterId, bytes ?: byteArrayOf())
        if (bytes == null) check(file.delete()) { "无法删除待收块" } else check(DurableFiles.write(file, bytes)) { "无法保存待收块" }
        update(workId) { it }
        completeSave(workId)
    }

    /**
     * 收下一个待收块：在锚点处（[PendingBlocks.locate]，找不到落在章末）把块的字插进正文（现在的正文先存一个历史版本），
     * 删掉这个块，这段字标成 AI 写的（[SourceMarks.insert]）。正文、待收块、来源标记是同一次保存（写作保存日志），
     * 中断了下次启动要么都成、要么都没发生。[count] 同 [saveText]（AI 写的字计不计今天的码字数，现在按不计）。
     * [shown] 是编辑器已经插进编辑框的那一份（写作台内存里的）：给了就按它的字和锚点插、按它标来源，
     * 盘上的只用来确认这个块还在——盘上的可能还是流式写到一半时存的，按它标，标记就和编辑器里的字对不上。
     * 返回改后的作品；块不在了报错。
     */
    @Synchronized
    fun acceptBlock(workId: String, chapterId: String, blockId: String, today: LocalDate = LocalDate.now(), count: Boolean = false,
                    shown: PendingBlock? = null): Work? =
        synchronized(processLock) {
            require(shown == null || shown.id == blockId) { "收下的待收块对不上" }
            recoverPendingSave(workId)
            check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能收下待收块" }
            val work = get(workId) ?: return@synchronized null
            if (work.chapter(chapterId) == null) return@synchronized null
            val all = blocks(workId, chapterId)
            val block = (all.firstOrNull { it.id == blockId } ?: throw IllegalStateException("这个待收块不在了")).let { shown ?: it }
            val text = text(workId, chapterId)
            val (next, at) = PendingBlocks.insert(text, block)
            val base = currentMarks(workId, chapterId, text) ?: ChapterMarks(SourceMarks.hash(text), emptyList())
            val lead = block.text.length - block.text.trimStart('\n').length
            val trail = if (lead == block.text.length) 0 else block.text.length - block.text.trimEnd('\n').length
            val marks = ChapterMarks(SourceMarks.hash(next), SourceMarks.insert(base.spans, next, at, block.text.length, MarkOrigin.AI, clock(), lead, trail), base.inferred)
            val rest = all.filterNot { it.id == blockId }
            if (text.isNotBlank()) snapshot(workId, chapterId, text)
            val saved = saveTextLocked(workId, chapterId, next, today, count, parts = listOf(
                SavePart("blocks", if (rest.isEmpty()) null else PendingBlocks.toJson(rest).toString().toByteArray()),
                SavePart("marks", SourceMarks.toJson(marks).toString().toByteArray()),
            ))
            // 改稿学习记下这段 AI 原稿（作品关了“学我的改法”就不记）；记不下不挡收下。
            if (block.text.isNotBlank()) runCatching { if (assist(workId).learnEdits) updateLearning(workId) { EditLearning.record(it, chapterId, block.text, clock()) } }
            saved
        }

    /**
     * 存一章正文，其中 [ai] 这几段（新正文里的位置，终点含）是刚收下的 AI 改法（写作台的选中改）：来源标记先按这次的改动平移，
     * 再把这几段标成 AI 写的，和正文同一次保存。[count] 同 [saveText]（AI 的字不计今天的码字数）。返回改后的作品。
     */
    @Synchronized
    fun saveAiText(workId: String, chapterId: String, text: String, ai: List<IntRange>, today: LocalDate = LocalDate.now(), count: Boolean = false): Work? =
        synchronized(processLock) {
            recoverPendingSave(workId)
            check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能覆盖正文" }
            val work = get(workId) ?: return@synchronized null
            if (work.chapter(chapterId) == null) return@synchronized null
            val old = text(workId, chapterId)
            val base = currentMarks(workId, chapterId, old) ?: ChapterMarks(SourceMarks.hash(old), emptyList())
            val spans = SourceMarks.overwrite(SourceMarks.rebase(old, text, base.spans), text, ai, MarkOrigin.AI, clock())
            val marks = ChapterMarks(SourceMarks.hash(text), spans, base.inferred)
            saveTextLocked(workId, chapterId, text, today, count, parts = listOf(SavePart("marks", SourceMarks.toJson(marks).toString().toByteArray())))
        }

    /**
     * 现在的来源标记，对上正文 [text]：有标记文件的按它（指纹对不上的重新定位，[SourceMarks.sync]）；读不出的另存原件（存不下就报错），
     * 当作没有；没有的按改稿学习推断（[SourceMarks.infer]）。都没有为空。
     */
    private fun currentMarks(workId: String, chapterId: String, text: String): ChapterMarks? {
        val file = marksFile(workId, chapterId)
        if (file.isFile) {
            val raw = file.readBytes()
            try {
                return SourceMarks.sync(SourceMarks.parse(raw.toString(Charsets.UTF_8)), text)
            } catch (e: Exception) {
                check(DurableFiles.keptDamaged(file, raw)) { "来源标记损坏，且无法保存原件" }
            }
        }
        val originals = learning(workId).originals[chapterId].orEmpty()
        return if (originals.isEmpty()) null else SourceMarks.infer(originals, text)
    }

    /**
     * 这一章的来源标记（[ChapterMarks]），对上现在的正文。没有标记文件的章按改稿学习记下的 AI 原稿推断（标“推断”，不写盘）；
     * 都没有为空。
     */
    @Synchronized
    fun marks(workId: String, chapterId: String): ChapterMarks? = currentMarks(workId, chapterId, text(workId, chapterId))

    // ---------- 历史版本 ----------

    /** 存一个历史版本；和最近一版一样就不存。每章最多留 [KEEP_SNAPSHOTS] 版。 */
    @Synchronized
    fun snapshot(workId: String, chapterId: String, text: String, at: Long = clock()): Boolean {
        val d = historyDir(workId, chapterId)
        val latest = history(workId, chapterId).firstOrNull()
        if (latest != null && File(d, "${latest.at}.txt").readText() == text) return false
        d.mkdirs()
        val stamp = if (latest != null && at <= latest.at) latest.at + 1 else at
        check(DurableFiles.write(File(d, "$stamp.txt"), text.toByteArray())) { "无法保存历史版本" }
        history(workId, chapterId).drop(KEEP_SNAPSHOTS).forEach { File(d, "${it.at}.txt").delete() }
        return true
    }

    /** 历史版本，新的在前。 */
    @Synchronized
    fun history(workId: String, chapterId: String): List<Snapshot> =
        historyDir(workId, chapterId).listFiles().orEmpty()
            .mapNotNull { f -> f.name.removeSuffix(".txt").takeIf { f.name.endsWith(".txt") }?.toLongOrNull()?.let { Snapshot(it, WordCount.of(f.readText())) } }
            .sortedByDescending { it.at }

    @Synchronized
    fun snapshotText(workId: String, chapterId: String, at: Long): String? =
        File(historyDir(workId, chapterId), "$at.txt").takeIf { it.isFile }?.readText()

    /** 换回某个历史版本：现在的正文先存一版，换错了还能换回来。 */
    @Synchronized
    fun restore(workId: String, chapterId: String, at: Long): Work? {
        val text = snapshotText(workId, chapterId, at) ?: return null
        snapshot(workId, chapterId, text(workId, chapterId))
        return saveText(workId, chapterId, text)
    }

    // ---------- AI 设置与设定集 ----------

    @Synchronized
    fun assist(workId: String): WorkAssist {
        val file = File(dir(workId), ASSIST)
        if (!file.isFile) return WorkAssist()
        return try {
            JSONObject(file.readText()).toAssist()
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            WorkAssist()
        }
    }

    @Synchronized
    fun updateAssist(workId: String, transform: (WorkAssist) -> WorkAssist): WorkAssist {
        val d = dir(workId)
        require(File(d, WORK).isFile) { "作品不在了" }
        val old = assist(workId)
        val next = transform(old)
        // 样章只在改了的时候核对：以后的版本放宽了上限、存了更多段，这一版改别的设置时不该因此存不进去。
        if (next.samples != old.samples) WorkAssist.checkSamples(next.samples)
        check(DurableFiles.write(File(d, ASSIST), next.toJson().toString().toByteArray())) { "无法保存设定" }
        update(workId) { it }
        return next
    }

    /** 记住候选稿的审读要求；不改稿件，也不把任何旧报告变成有效的通过记录。 */
    @Synchronized
    fun setDraftWorkflow(workId: String, chapterId: String, required: Boolean): WorkAssist {
        require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        val old = assist(workId)
        val chapters = if (required) old.draftWorkflows + chapterId else old.draftWorkflows - chapterId
        if (chapters == old.draftWorkflows) return old
        return updateAssist(workId) { it.copy(draftWorkflows = chapters) }
    }

    @Synchronized
    fun draftIntent(workId: String, chapterId: String): DraftIntent? = assist(workId).draftIntents[chapterId]

    /** 请求发出前保存作者本次构思，避免关闭页面后仅留下正文、丢掉写作任务。 */
    @Synchronized
    fun setDraftIntent(workId: String, chapterId: String, instruction: String, targetLength: String, workflowChoice: Boolean? = null): WorkAssist {
        require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        val old = assist(workId)
        val next = DraftIntent(instruction, targetLength, workflowChoice)
        val intents = if (next == DraftIntent()) old.draftIntents - chapterId else old.draftIntents + (chapterId to next)
        if (intents == old.draftIntents) return old
        return updateAssist(workId) { it.copy(draftIntents = intents) }
    }

    // ---------- 从改稿里学 ----------

    /** 这部作品的改稿学习数据（[EditLearning]）：没有为空；读不出时坏文件另存一份，当作空的。 */
    @Synchronized
    fun learning(workId: String): LearnData {
        val file = File(dir(workId), LEARN)
        if (!file.isFile) return LearnData()
        return try {
            EditLearning.fromJson(JSONObject(file.readText()))
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            LearnData()
        }
    }

    /** 改学习数据：读、改、整份写临时文件再改名。不改作品的修改时间（原稿是跟着正文一起变的，正文保存时已经改过）。 */
    @Synchronized
    fun updateLearning(workId: String, transform: (LearnData) -> LearnData): LearnData {
        val d = dir(workId)
        require(File(d, WORK).isFile) { "作品不在了" }
        val old = learning(workId)
        val next = transform(old)
        if (next != old) check(DurableFiles.write(File(d, LEARN), EditLearning.toJson(next).toString().toByteArray())) { "无法保存改稿学习的记录" }
        return next
    }

    /**
     * 记一段采纳进 [chapterId] 正文的 AI 原稿。以前编辑器里“AI 写”、逐拍写的采纳和草稿页的放进正文走这里，都删了；
     * 写作台收下待收块在 [acceptBlock] 里记。[replace] 为真是整章替换，这章以前记的作废。章不在了不记。
     */
    @Synchronized
    fun recordAiText(workId: String, chapterId: String, text: String, replace: Boolean = false) {
        if (get(workId)?.chapter(chapterId) == null) return
        // 作品关了“学我的改法”：不记。
        if (!assist(workId).learnEdits) return
        updateLearning(workId) { EditLearning.record(it, chapterId, text, clock(), replace) }
    }

    // ---------- 交接卡 ----------

    /** 这部作品各章的交接卡（章 id → 卡）：没有为空；读不出时坏文件另存一份，当作空的。 */
    @Synchronized
    fun handoffs(workId: String): Map<String, ChapterHandoff> {
        val file = File(dir(workId), HANDOFFS)
        if (!file.isFile) return emptyMap()
        return try {
            Handoffs.fromJsonAll(JSONObject(file.readText()))
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            emptyMap()
        }
    }

    /** 一章的交接卡；没有为空。 */
    fun handoff(workId: String, chapterId: String): ChapterHandoff? = handoffs(workId)[chapterId]

    /**
     * 存一章的交接卡（[card] 为空是删掉）：整份读、改、写临时文件再改名。章不在了不存。
     * 不改作品的修改时间：交接卡是从正文整理出来的附属物，不算作者改了作品。
     */
    @Synchronized
    fun saveHandoff(workId: String, chapterId: String, card: ChapterHandoff?) {
        val d = dir(workId)
        require(File(d, WORK).isFile) { "作品不在了" }
        if (card != null) require(get(workId)?.chapter(chapterId) != null) { "章节不在了" }
        val old = handoffs(workId)
        val next = if (card == null) old - chapterId else old + (chapterId to card)
        if (next == old) return
        check(DurableFiles.write(File(d, HANDOFFS), Handoffs.toJson(next).toString().toByteArray())) { "无法保存交接卡" }
    }

    // ---------- 分层前情：故事至今、卷摘要 ----------

    /** 这部作品的故事至今和卷摘要（[StoryDigests]）：没有为空；读不出时坏文件另存一份，当作空的（下次收尾重新整理）。 */
    @Synchronized
    fun digests(workId: String): Digests {
        val file = File(dir(workId), DIGESTS)
        if (!file.isFile) return Digests()
        return try {
            StoryDigests.fromJson(JSONObject(file.readText()))
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            Digests()
        }
    }

    /**
     * 改分层前情：整份读、改、写临时文件再改名。不在了的卷顺手去掉。返回改后的。
     * 不改作品的修改时间：和交接卡一样，是从摘要整理出来的附属物。
     */
    @Synchronized
    fun updateDigests(workId: String, transform: (Digests) -> Digests): Digests {
        val d = dir(workId)
        require(File(d, WORK).isFile) { "作品不在了" }
        val volumeIds = get(workId)?.volumes?.map { it.id }?.toSet().orEmpty()
        val old = digests(workId)
        val next = transform(old).let { it.copy(volumes = it.volumes.filterKeys { id -> id in volumeIds }) }
        if (next == old) return old
        check(DurableFiles.write(File(d, DIGESTS), StoryDigests.toJson(next).toString().toByteArray())) { "无法保存前情" }
        return next
    }

    // ---------- 审稿：待改 ----------

    /** 审稿时记下的待改和改过的（[ReviewMark]），整部作品一份：没有为空；读不出时坏文件另存一份，当作空的。 */
    @Synchronized
    fun reviews(workId: String): List<ReviewMark> {
        val file = File(dir(workId), REVIEWS)
        if (!file.isFile) return emptyList()
        return try {
            ReviewMarks.fromJson(JSONObject(file.readText()))
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            emptyList()
        }
    }

    /** 改待改：整份读、改、写临时文件再改名；不在了的章顺手去掉。返回改后的。不改作品的修改时间。 */
    @Synchronized
    fun updateReviews(workId: String, transform: (List<ReviewMark>) -> List<ReviewMark>): List<ReviewMark> = synchronized(processLock) {
        val d = dir(workId)
        val work = requireNotNull(get(workId)) { "作品不在了" }
        val old = reviews(workId)
        val next = ReviewMarks.tidy(transform(old), work.chapters.map { it.id }.toSet())
        if (next != old) check(DurableFiles.write(File(d, REVIEWS), ReviewMarks.toJson(next).toString().toByteArray())) { "无法保存待改" }
        next
    }

    // ---------- 文风范例的挑选缓存 ----------

    /** 挑好的文风范例（[StyleSamples.encodeCache] 的格式）；没有或读不出为空。不进备份：丢了就重挑。 */
    @Synchronized
    fun sampleCache(workId: String): String? = File(dir(workId), SAMPLES).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    @Synchronized
    fun saveSampleCache(workId: String, raw: String) {
        val d = dir(workId)
        if (!File(d, WORK).isFile) return
        DurableFiles.write(File(d, SAMPLES), raw.toByteArray())
    }

    // ---------- 设定包 ----------

    private fun packDir(workId: String) = File(dir(workId), PACK)

    private fun packFile(workId: String, docId: String): File {
        require(ID.matches(docId)) { "文档 id 无效" }
        return File(packDir(workId), "$docId.md")
    }

    /** 文档的历史版本和章节放在同一处，键加个前缀分开。 */
    fun docKey(docId: String) = "pack-$docId"

    private fun readPack(workId: String): List<PackDoc>? {
        val file = File(packDir(workId), PACK_INDEX)
        if (!file.isFile) return null
        return try {
            val a = JSONArray(file.readText())
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.toPackDoc() }
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            emptyList()
        }
    }

    private fun writePack(workId: String, docs: List<PackDoc>) {
        val d = packDir(workId).apply { mkdirs() }
        packEpoch.incrementAndGet()
        check(DurableFiles.write(File(d, PACK_INDEX), JSONArray().apply { docs.forEach { put(it.toJson()) } }.toString().toByteArray())) { "无法保存设定包" }
        update(workId) { it }
    }

    /**
     * 设定包现在的版本：写入次数、索引和每份文档（id、标题、类别、更新时间、字数）以及文件的大小和改动时间。
     * 只看文件信息，不读正文；别的途径（恢复备份、另一个窗口）改了文件，大小或改动时间也会变。
     */
    private fun packVersion(workId: String, docs: List<PackDoc>): List<Any> {
        val index = File(packDir(workId), PACK_INDEX)
        return listOf<Any>(packEpoch.get(), index.length(), index.lastModified()) +
            docs.map { d -> packFile(workId, d.id).let { f -> listOf(d, f.length(), f.lastModified()) } }
    }

    /**
     * 设定包和它解析的结果（按阶段筛的资料、细纲段落、版本差异提示……）。设定包没变就用记着的，变了整份重读重算。
     * 先取版本再读正文：读的途中又改了，记下的版本只会比正文旧，下次一看版本不同就重算，不会拿旧正文冒充新版本。
     */
    fun packSources(workId: String): PackSources {
        val docs = pack(workId)
        val version = packVersion(workId, docs)
        packCache.cached(workId, version)?.let { return it }
        // 同一部作品同时只读一份：另一个线程正在读，等它读完直接用（以前两边各读一整份，峰值是两份整包）。
        // 不能在拿着 WorkStore 的锁时调这里（读文档要拿那把锁）；现在的调用方都没有。
        synchronized(packCache.readLock(workId)) {
            val again = pack(workId)
            val now = packVersion(workId, again)
            packCache.cached(workId, now)?.let { return it }
            packCache.reads.incrementAndGet()
            return packCache.put(PackSources(workId, now, again.map { it to packText(workId, it.id) }))
        }
    }

    /** 放掉记着的设定包和挑好的资料（系统内存紧张时）：下次用到再读。 */
    fun trimMemory() = packCache.clear()

    /**
     * 设定包里的文档，按优先级排好。第一次打开时，把旧版“设定集”里的条目按类别并成几份文档
     * （人物 → 人物档案，世界观 → 硬性设定，大纲 → 总纲，伏笔和其他 → 资料）。
     */
    @Synchronized
    fun pack(workId: String): List<PackDoc> {
        synchronized(processLock) {
        readPack(workId)?.let { return it.sorted() }
        val entries = assist(workId).entries
        if (entries.isEmpty()) return emptyList()
        val docs = mutableListOf<PackDoc>()
        val groups = listOf(
            BibleKind.CHARACTER to (PackKind.CHARACTER to "人物"),
            BibleKind.WORLD to (PackKind.CANON to "世界观"),
            BibleKind.OUTLINE to (PackKind.OUTLINE to "大纲"),
            BibleKind.FORESHADOW to (PackKind.REFERENCE to "伏笔"),
            BibleKind.OTHER to (PackKind.REFERENCE to "其他设定"),
        )
        groups.forEach { (bk, target) ->
            val list = entries.filter { it.kind == bk }
            if (list.isEmpty()) return@forEach
            val text = list.joinToString("\n\n") { e -> "## ${e.name.ifBlank { "（无标题）" }}\n${e.text}".trim() }
            val doc = PackDoc(newId(), target.first, target.second, updatedAt = clock(), words = WordCount.of(text))
            check(DurableFiles.write(packFile(workId, doc.id).also { it.parentFile?.mkdirs() }, text.toByteArray())) { "无法保存设定" }
            docs += doc
        }
        writePack(workId, docs)
        updateAssist(workId) { it.copy(entries = emptyList()) }
        return docs.sorted()
        }
    }

    private fun List<PackDoc>.sorted() = sortedWith(compareBy({ it.priority }, { it.kind.ordinal }, { it.title }))

    @Synchronized
    fun packText(workId: String, docId: String): String = packFile(workId, docId).takeIf { it.isFile }?.readText().orEmpty()

    /** 新建一份文档。 */
    @Synchronized
    fun addPackDoc(workId: String, kind: PackKind, title: String, text: String = "", priority: Int = kind.priority, always: Boolean = kind.always): PackDoc {
        synchronized(processLock) {
        require(get(workId) != null) { "作品不在了" }
        val doc = PackDoc(newId(), kind, title.trim().ifEmpty { kind.label }, priority.coerceIn(1, 9), always, clock(), WordCount.of(text))
        check(DurableFiles.write(packFile(workId, doc.id).also { it.parentFile?.mkdirs() }, text.toByteArray())) { "无法保存设定" }
        writePack(workId, pack(workId) + doc)
        return doc
        }
    }

    /** 改文档的类型、标题、优先级、常用与否。 */
    @Synchronized
    fun updatePackDoc(workId: String, docId: String, transform: (PackDoc) -> PackDoc): PackDoc? {
        synchronized(processLock) {
        val docs = pack(workId)
        val old = docs.firstOrNull { it.id == docId } ?: return null
        val next = transform(old).let { it.copy(id = old.id, priority = it.priority.coerceIn(1, 9), title = it.title.trim().ifEmpty { old.title }) }
        if (next == old) return old
        val stamped = next.copy(updatedAt = maxOf(clock(), old.updatedAt + 1, next.updatedAt))
        writePack(workId, docs.map { if (it.id == docId) stamped else it })
        return stamped
        }
    }

    /** 存文档正文。没变就不写。 */
    @Synchronized
    fun savePackText(workId: String, docId: String, text: String): PackDoc? = synchronized(processLock) { savePackTextLocked(workId, docId, text) }

    private fun savePackTextLocked(workId: String, docId: String, text: String): PackDoc? {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能覆盖设定" }
        val file = packFile(workId, docId)
        if (file.isFile && file.readText() == text) {
            val doc = pack(workId).firstOrNull { it.id == docId }
            if (doc == null || doc.words == WordCount.of(text)) return doc
        }
        if (pack(workId).none { it.id == docId }) return null
        beginSave(workId, "pack", docId, text.toByteArray())
        check(DurableFiles.write(file, text.toByteArray())) { "无法保存设定" }
        val saved = updatePackDoc(workId, docId) { it.copy(words = WordCount.of(text), updatedAt = maxOf(clock(), it.updatedAt + 1)) }
        completeSave(workId)
        return saved
    }

    /** 删一份文档：正文先存进历史版本。 */
    @Synchronized
    fun deletePackDoc(workId: String, docId: String) = synchronized(processLock) { deletePackDocLocked(workId, docId) }

    private fun deletePackDocLocked(workId: String, docId: String) {
        recoverPendingSave(workId)
        check(!pendingSave(workId).exists()) { "上次写作保存未能修复，暂不能删除设定文档" }
        val text = packText(workId, docId)
        if (text.isNotBlank()) snapshot(workId, docKey(docId), text)
        writePack(workId, pack(workId).filterNot { it.id == docId })
        packFile(workId, docId).delete()
    }

    /** 换回文档的某个历史版本（现在的先存一版）。 */
    @Synchronized
    fun restorePackDoc(workId: String, docId: String, at: Long): PackDoc? {
        synchronized(processLock) {
        val text = snapshotText(workId, docKey(docId), at) ?: return null
        snapshot(workId, docKey(docId), packText(workId, docId))
        return savePackText(workId, docId, text)
        }
    }

    /**
     * 导入：设定类的文件，同名（标题相同）的替换（旧版存进历史），没有的新加；正文类的拆成章节，接在最后一卷后面，
     * 不算进今天的码字数。同一次导入里新加的文档和章不参与同名匹配，导入项之间重名的加编号（见 [PackImport.docTitles]）。
     */
    @Synchronized
    fun importPack(workId: String, items: List<PackImportItem>): PackImportResult {
        require(items.none { it.include && it.text.isBlank() }) { "空白的 Markdown/TXT 文件不能导入或覆盖现有资料" }
        synchronized(processLock) {
        var added = 0
        var replaced = 0
        var chapters = 0
        val renamed = mutableListOf<String>()
        // 新建作品自带的空白“第1章”：导入正文时用不上，删掉；它也不参与同名匹配（不然同名的第1章会写进它再被删掉）。
        val blank = get(workId)?.chapters?.singleOrNull()?.takeIf { it.words == 0 && it.title == "第1章" && text(workId, it.id).isBlank() }
        val included = items.filter { it.include }
        // 正文文件按去掉文件夹的文件名里的数字排（“第6-10章”在“第11-15章”前面），设定文档保持原来的顺序。
        val manuscripts = included.filter { it.asChapters }.sortedWith(
            compareBy<PackImportItem, String>(BookParser.NaturalOrder) { it.fileName.substringAfterLast('/') }
                .thenBy(BookParser.NaturalOrder) { it.fileName },
        )
        val createdChapters = HashSet<String>()
        val chapterTitles = HashSet<String>()
        manuscripts.forEach { item ->
            val fileName = item.fileName.substringAfterLast('/')
            PackImport.chapters(item.text, item.title, markdown = item.fileName.endsWith(".md", true) ||
                item.fileName.endsWith(".markdown", true)).forEach { (heading, body) ->
                val work = get(workId) ?: return@forEach
                // 两卷都从“第1章”编号这类：后一章加编号另起一章，不把本次前面导入的那章盖掉。
                val title = if (heading in chapterTitles) PackImport.uniqueTitle(heading, chapterTitles + work.chapters.map { it.title }) else heading
                chapterTitles += title
                if (title != heading) renamed += title
                // 同名的章再导一次：换成新稿（旧稿进历史），不重复加。
                val same = if (title != heading) null
                else work.chapters.firstOrNull { it.title == title && it.id != blank?.id && it.id !in createdChapters }
                val c = same ?: addChapter(workId, work.volumes.last().id, title)?.second?.also { createdChapters += it.id } ?: return@forEach
                if (same != null) {
                    val old = text(workId, c.id)
                    if (old == body) return@forEach
                    if (old.isNotBlank()) snapshot(workId, c.id, old)
                    // 已收尾（以前的定稿）的章换稿：不再算收尾过，变更登记里记一笔。
                    if (same.status == ChapterStatus.FINAL) setStatus(workId, c.id, ChapterStatus.REVISION, "重新导入正文：$fileName")
                }
                saveText(workId, c.id, body, count = false)
                // 文件名（不看文件夹）写着“已定”“定稿”的正文，导进来就是定稿；“未定稿”“待定稿”不算。
                if (FINAL_NAME.containsMatchIn(fileName)) setStatus(workId, c.id, ChapterStatus.FINAL, "导入已定正文")
                chapters++
            }
        }
        val docs = included.filterNot { it.asChapters }
        val titles = PackImport.docTitles(docs, pack(workId).map { it.title }.toSet())
        val createdDocs = HashSet<String>()
        docs.forEachIndexed { i, item ->
            val title = titles[i]
            if (title != item.title) renamed += title
            val existing = if (title != item.title) null else pack(workId).firstOrNull { it.title == title && it.id !in createdDocs }
            if (existing != null) {
                val old = packText(workId, existing.id)
                if (old.isNotBlank() && old != item.text) snapshot(workId, docKey(existing.id), old)
                savePackText(workId, existing.id, item.text)
                updatePackDoc(workId, existing.id) { it.copy(kind = item.kind, priority = item.priority, always = item.always) }
                replaced++
            } else {
                createdDocs += addPackDoc(workId, item.kind, title, item.text, item.priority, item.always).id
                added++
            }
        }
        // 删之前再看一眼：空白章确实还空着才删。
        val stillBlank = blank?.let { b -> get(workId)?.chapter(b.id)?.let { it.words == 0 && text(workId, it.id).isBlank() } } == true
        if (blank != null && stillBlank && chapters > 0 && (get(workId)?.chapters?.size ?: 0) > 1) {
            // 占位的空白章：删掉以后导进来的章从第 1 章算起，不固定章号。
            deleteChapterLocked(workId, blank.id, LedgerOnDelete.FLAG, pin = false)
        }
        return PackImportResult(added, replaced, chapters, renamed)
        }
    }

    // ---------- 码字统计 ----------

    @Synchronized
    fun stats(): WritingStats {
        if (!statsFile.isFile) return WritingStats()
        return try {
            val json = JSONObject(statsFile.readText())
            val days = json.optJSONObject("days") ?: JSONObject()
            WritingStats(
                days.keys().asSequence().mapNotNull { k -> runCatching { LocalDate.parse(k) to days.getInt(k) }.getOrNull() }.toMap(),
                json.optInt("goal", 0),
            )
        } catch (e: Exception) {
            DurableFiles.keepDamaged(statsFile)
            WritingStats()
        }
    }

    private fun saveStats(stats: WritingStats) {
        root.mkdirs()
        val days = JSONObject()
        stats.days.toSortedMap().forEach { (d, n) -> days.put(d.toString(), n) }
        check(DurableFiles.write(statsFile, JSONObject().put("goal", stats.goal).put("days", days).toString().toByteArray())) { "无法保存码字统计" }
    }

    private fun strictStats(): WritingStats {
        if (!statsFile.isFile) return WritingStats()
        val raw = JSONObject(statsFile.readText())
        val rawDays = if (raw.has("days")) raw.getJSONObject("days") else JSONObject()
        val days = rawDays.keys().asSequence().associate { key ->
            val value = rawDays.checkedInteger(key, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), "码字统计损坏")
            LocalDate.parse(key) to value!!.toInt()
        }
        val goal = raw.checkedInteger("goal", 0, Int.MAX_VALUE.toLong(), "码字目标损坏") ?: 0
        return WritingStats(days, goal.toInt())
    }

    /** Check actual JSON number types and ranges; optInt/optLong silently default or truncate. */
    private fun JSONObject.checkedInteger(key: String, min: Long, max: Long, error: String): Long? {
        if (!has(key)) return null
        val value = (opt(key) as? Number)?.toString()?.toLongOrNull()
        require(value != null && value in min..max) { error }
        return value
    }

    /**
     * 改统计前严格读一次。文件读不出时先另存一份（[DurableFiles.keepDamaged]；已有的副本内容不同就另起一个名字），
     * 存下了返回 null，由调用方跳过计数或从空的重新记；连副本都存不下就报错，绝不覆盖唯一的一份。
     */
    private fun statsOrDamaged(): WritingStats? = try {
        strictStats()
    } catch (e: Exception) {
        DurableFiles.keepDamaged(statsFile)
        val bytes = statsFile.readBytes()
        val copies = root.listFiles().orEmpty().filter { it.isFile && it.name.startsWith(statsFile.name + ".damaged") }
        if (copies.none { it.readBytes().contentEquals(bytes) }) {
            val extra = File(root, statsFile.name + ".damaged-" + clock())
            check(runCatching { statsFile.copyTo(extra) }.isSuccess) { "码字统计损坏，且无法另存一份" }
        }
        null
    }

    /** 记净增的字数。统计文件坏了时跳过（坏文件已另存一份）。 */
    @Synchronized
    fun addWords(day: LocalDate, delta: Int) {
        if (delta == 0) return
        val s = statsOrDamaged() ?: return
        saveStats(s.copy(days = s.days + (day to s.on(day) + delta)))
    }

    /** 设每天的目标。统计文件坏了时（坏文件已另存一份）从空的统计重新记，作者设目标就是一条修好的路。 */
    @Synchronized
    fun setGoal(goal: Int) = saveStats((statsOrDamaged() ?: WritingStats()).copy(goal = goal.coerceAtLeast(0)))

    // ---------- 备份 ----------

    /** 所有作品（含正文，不含历史版本）和码字统计打成一个 JSON，放进灵阅的备份。没有作品时为空。读不出的文件见 [backupReport]。 */
    @Synchronized
    fun backup(): ByteArray? = backupReport()?.bytes

    /**
     * 同 [backup]，另外报告没能放进去的文件。某个文件读不出时不再让整份备份失败：
     * - 作品信息（work.json）读不出：这部作品整部不放；
     * - 细纲卡读不出：这张卡不放；变更登记、AI 设置、设定包索引读不出：这一项不放（恢复时保留那台手机上的）；
     * - 码字统计读不出：统计不放；
     * - 章节正文、设定文档的文件不见了：放空的，也报告出来。
     * 读不出的文件都先另存一份（.damaged）。
     */
    @Synchronized
    fun backupReport(): WritingBackup? = synchronized(processLock) { backupReportLocked() }

    private fun backupReportLocked(): WritingBackup? {
        works.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }.forEach { work ->
            runCatching { recoverPendingSave(work.name) }
        }
        val dirs = works.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }
        if (dirs.isEmpty() && !statsFile.isFile) return null
        val skipped = mutableListOf<WritingSkip>()
        // list() is deliberately tolerant for the shelf UI. A backup must not silently
        // omit a work whose metadata failed to parse: it is reported to the caller instead.
        val all = dirs.mapNotNull { d ->
            if (pendingSave(d.name).exists()) {
                val title = runCatching { read(d.name).title }.getOrDefault("作品 ${d.name.take(8)}")
                skipped += WritingSkip(title, PENDING_SAVE, "上次写作保存尚未修复，整部作品没有放进备份")
                return@mapNotNull null
            }
            try {
                read(d.name)
            } catch (e: Exception) {
                // 读不出也尽量认出书名，好让作者知道是哪一部。
                val raw = runCatching { File(d, WORK).readText() }.getOrDefault("")
                val title = Regex(""""title"\s*:\s*"([^"\\]+)"""").find(raw)?.groupValues?.get(1) ?: "作品 ${d.name.take(8)}"
                skipped += WritingSkip(title, WORK, "作品信息读不出，整部作品没有放进备份")
                null
            }
        }
        val array = JSONArray()
        all.forEach { w ->
            fun skip(file: String, reason: String) { skipped += WritingSkip(w.title, file, reason) }
            /** 读一个附加文件；读不出就另存一份、记下来，返回 null。 */
            fun <T> component(file: File, reason: String, parse: (String) -> T): T? = try {
                parse(file.readText())
            } catch (e: Exception) {
                DurableFiles.keepDamaged(file)
                skip(file.relativeTo(dir(w.id)).path, reason)
                null
            }
            val index = File(packDir(w.id), PACK_INDEX)
            val packReadable = !index.isFile || component(index, "设定包索引读不出，设定包没有放进备份") { raw ->
                val docs = JSONArray(raw)
                (0 until docs.length()).forEach { i -> requireNotNull(docs.getJSONObject(i).toPackDoc()) { "设定包索引损坏" } }
            } != null
            val texts = JSONObject()
            val drafts = JSONObject()
            val draftSources = JSONObject()
            val draftRevisions = JSONObject()
            w.chapters.forEach { c ->
                val source = chapterFile(w.id, c.id)
                if (!source.isFile && c.words > 0) skip(source.name, "「${c.title}」的正文文件不见了，备份里这一章是空的")
                texts.put(c.id, text(w.id, c.id))
                val draftSource = draftFile(w.id, c.id)
                // 空字符串明确表示没有草稿（包括作者点了“不要这版”）；读不出的
                // 草稿不放这个键，恢复时保留另一台手机上的原稿。
                val draft = if (draftSource.isFile) component(draftSource, "「${c.title}」的 AI 草稿读不出，没有放进备份") { it } else ""
                val revisionFile = draftRevisionFile(w.id, c.id)
                val hadRevision = revisionFile.exists()
                val revision = if (draft != null && hadRevision)
                    component(revisionFile, "「${c.title}」的创作初稿快照损坏，草稿及初稿均未放进备份") { raw ->
                        DraftRevisionCodec.decode(raw, draft)
                        JSONObject(raw)
                    } else null
                val sourceFile = draftReferenceFile(w.id, c.id)
                val provenance = if (draft != null && draft.isNotEmpty() && sourceFile.isFile) {
                    component(sourceFile, "「${c.title}」的范本来源记录损坏，已保留候选稿但恢复后禁止采纳") { raw ->
                        DraftReferenceCodec.decode(raw, draft)
                        JSONObject(raw)
                    }
                } else null
                if (draft != null && (!hadRevision || revision != null)) {
                    if (draft.isNotEmpty() && !sourceFile.isFile)
                        skip(sourceFile.name, "「${c.title}」的草稿来源记录缺失，已保留候选稿但恢复后禁止采纳")
                    // Keep readable prose while explicitly blocking adoption when the marker was lost or damaged.
                    val safeProvenance = if (draft.isNotEmpty())
                        provenance ?: DraftReferenceCodec.encode(draft, null, blocked = true)
                    else JSONObject.NULL
                    drafts.put(c.id, draft)
                    draftSources.put(c.id, safeProvenance)
                    draftRevisions.put(c.id, revision ?: JSONObject.NULL)
                }
            }
            val pack = if (!packReadable) null else JSONArray().apply { pack(w.id).forEach { d ->
                val source = packFile(w.id, d.id)
                if (!source.isFile && d.words > 0) skip("$PACK/${source.name}", "设定文档「${d.title}」的文件不见了，备份里是空的")
                put(d.toJson().put("text", packText(w.id, d.id)))
            } }
            val cards = JSONObject().apply { w.chapters.forEach { c ->
                val source = cardFile(w.id, c.id)
                val card = if (source.isFile) component(source, "「${c.title}」的要点卡读不出，没有放进备份") { JSONObject(it).toCard() } else ChapterCard()
                // 除了修改时间以外有任何一项不是默认值就放进去：以前只看六项、节拍、摘要、细纲章号、指纹和已写的拍，
                // 只写了“本章改变了什么”、伏笔动作、AI 拟的标记、摘要过期标记的卡会被漏掉；要点也要带上。
                card?.takeIf { it.copy(updatedAt = 0) != ChapterCard() }
                    ?.let { put(c.id, it.toJson()) }
            } }
            // 待收块、来源标记（写作模式 v2）：每章都放一项，没有文件的放空的（恢复时把那台手机上的也清掉）；读不出的不放这一章
            // （恢复时保留那台手机上原来的），报告出来。
            val blocks = JSONObject()
            val marks = JSONObject()
            w.chapters.forEach { c ->
                val blockSource = blocksFile(w.id, c.id)
                if (!blockSource.isFile) blocks.put(c.id, JSONArray())
                else component(blockSource, "「${c.title}」的待收块读不出，没有放进备份") { PendingBlocks.parse(it) }
                    ?.let { blocks.put(c.id, PendingBlocks.toJson(it).getJSONArray("blocks")) }
                val markSource = marksFile(w.id, c.id)
                if (!markSource.isFile) marks.put(c.id, JSONObject.NULL)
                else component(markSource, "「${c.title}」的来源标记读不出，没有放进备份") { SourceMarks.parse(it) }
                    ?.let { marks.put(c.id, SourceMarks.toJson(it)) }
            }
            val changesSource = File(dir(w.id), changesFile)
            val changes = if (changesSource.isFile) component(changesSource, "变更登记读不出，没有放进备份") { text ->
                JSONArray(text).also { raw -> (0 until raw.length()).forEach { i -> requireNotNull(raw.getJSONObject(i).toChange()) { "变更登记损坏" } } }
            } else JSONArray()
            val assistSource = File(dir(w.id), ASSIST)
            val assist = if (assistSource.isFile) component(assistSource, "写作 AI 设置读不出，没有放进备份") { JSONObject(it).toAssist() } else WorkAssist()
            // pack() may migrate an old settings bundle and touch the work timestamp.
            // 读不出的项不放这个键：恢复时没有这个键就保留那台手机上原来的。
            val entry = read(w.id).toJson().put("texts", texts).put("cards", cards).put("drafts", drafts)
                .put("draftSources", draftSources).put("draftRevisions", draftRevisions)
                .put("blocks", blocks).put("marks", marks)
            assist?.let { entry.put("assist", it.toJson()) }
            pack?.let { entry.put("pack", it) }
            changes?.let { entry.put("changes", it) }
            val ledgerSource = File(dir(w.id), LEDGER)
            // 条目照旧只写章号那一份（旧版 App 读账本只认它知道的字段，多一项整份拒绝），章 id 另放 ledgerIds，见 [LedgerIds]。
            if (ledgerSource.isFile) component(ledgerSource, "故事账本读不出，没有放进备份") { StoryLedger.parse(it) }
                ?.let { all ->
                    entry.put("ledger", JSONArray().apply { all.forEach { put(it.toJson(chapterIds = false)) } })
                    LedgerIds.backupIds(all)?.let { entry.put("ledgerIds", it) }
                }
            // 各章整理进账本的记录（撤回整理用）：只带还在的章。读不出就不放这个键，恢复时按账本换没换决定留不留本机的。
            val commitsSource = File(dir(w.id), LEDGER_COMMITS)
            if (commitsSource.isFile) component(commitsSource, "账本的整理记录读不出，没有放进备份") { LedgerCommits.parse(it) }
                ?.let { all ->
                    val kept = all.filter { c -> w.chapter(c.chapterId) != null }
                    entry.put("ledgerCommits", LedgerCommits.toJson(LedgerIds.stripCommits(kept)).getJSONArray("commits"))
                    LedgerIds.backupCommitIds(kept)?.let { entry.put("ledgerCommitIds", it) }
                }
            // 改稿学习（AI 原稿、改法计数、不再提的）：只带还在的章。读不出就不放这个键，恢复时保留那台手机上原来的。
            val learnSource = File(dir(w.id), LEARN)
            if (learnSource.isFile) component(learnSource, "改稿学习的记录读不出，没有放进备份") { EditLearning.fromJson(JSONObject(it)) }
                ?.let { entry.put("learn", EditLearning.toJson(it.keep(w.chapters.map { c -> c.id }.toSet()))) }
            // 交接卡：只带还在的章。读不出就不放这个键，恢复时保留那台手机上原来的。
            val handoffSource = File(dir(w.id), HANDOFFS)
            if (handoffSource.isFile) component(handoffSource, "交接卡读不出，没有放进备份") { Handoffs.fromJsonAll(JSONObject(it)) }
                ?.let { all -> entry.put("handoffs", Handoffs.toJson(all.filterKeys { id -> w.chapter(id) != null })) }
            // 故事至今和卷摘要：只带还在的卷。读不出就不放这个键，恢复时保留那台手机上原来的。
            val digestSource = File(dir(w.id), DIGESTS)
            if (digestSource.isFile) component(digestSource, "故事至今和卷摘要读不出，没有放进备份") { StoryDigests.fromJson(JSONObject(it)) }
                ?.let { d -> entry.put("digests", StoryDigests.toJson(d.copy(volumes = d.volumes.filterKeys { id -> w.volumes.any { v -> v.id == id } }))) }
            // 审稿的待改：只带还在的章。读不出就不放这个键，恢复时保留那台手机上原来的。
            val reviewSource = File(dir(w.id), REVIEWS)
            if (reviewSource.isFile) component(reviewSource, "审稿的待改读不出，没有放进备份") { ReviewMarks.fromJson(JSONObject(it)) }
                ?.let { all -> entry.put("reviews", ReviewMarks.toJson(ReviewMarks.tidy(all, w.chapters.map { c -> c.id }.toSet()))) }
            array.put(entry)
        }
        val backup = JSONObject().put("format", 1).put("works", array)
        val stats = try {
            strictStats()
        } catch (e: Exception) {
            DurableFiles.keepDamaged(statsFile)
            skipped += WritingSkip("", statsFile.name, "码字统计读不出，没有放进备份")
            null
        }
        stats?.let { value ->
            val days = JSONObject()
            value.days.forEach { (d, n) -> days.put(d.toString(), n) }
            backup.put("goal", value.goal).put("days", days)
        }
        // 外层备份把 writing.json 当作最多 64 MiB 的 JSON 读入。先给作者正文等原有内容
        // 留足空间，再按整份备份 24 MiB 的预算收范本；大范本逐部报告，不产生无法恢复的备份。
        val originalBytes = backup.toString().toByteArray().size.toLong()
        check(originalBytes <= WritingReferenceBackup.MAX_WRITING_JSON_BYTES) { "写作数据超过 64 MB，无法生成可恢复的备份" }
        var referenceBudget = minOf(WritingReferences.MAX_BACKUP_BYTES,
            (WritingReferenceBackup.MAX_WRITING_JSON_BYTES - originalBytes - 1024 * 1024).coerceAtLeast(0))
        all.forEachIndexed { i, work ->
            try {
                val snapshot = WritingReferenceBackup.snapshot(File(dir(work.id), WritingReferences.DIRECTORY), referenceBudget,
                    work.chapters.map { it.id }.toSet()) { title, reason ->
                    skipped += WritingSkip(work.title, "${WritingReferences.DIRECTORY}/$title", reason)
                }
                if (snapshot != null) {
                    val bytes = snapshot.toString().toByteArray().size + 32L
                    if (bytes <= referenceBudget) {
                        array.getJSONObject(i).put("references", snapshot)
                        referenceBudget -= bytes
                    }
                }
            } catch (failure: Exception) {
                skipped += WritingSkip(work.title, WritingReferences.DIRECTORY, "范本或分析索引读不出，没有放进备份：${failure.message.orEmpty()}")
            }
        }
        val bytes = backup.toString().toByteArray()
        check(bytes.size.toLong() <= WritingReferenceBackup.MAX_WRITING_JSON_BYTES) { "写作数据超过 64 MB，无法生成可恢复的备份" }
        return WritingBackup(bytes, skipped)
    }

    private data class RestoreWork(
        val incoming: Work,
        val local: Work?,
        val texts: Map<String, String>,
        val drafts: Map<String, String>?,
        val draftSources: Map<String, String?>?,
        val draftRevisions: Map<String, String?>?,
        val cards: Map<String, ChapterCard>?,
        val changes: List<ChangeEntry>?,
        val ledger: List<LedgerEntry>?,
        val pack: List<Pair<PackDoc, String>>?,
        val localPack: List<PackDoc>,
        val assist: WorkAssist?,
        val references: ReferenceArchive?,
        /** 改稿学习的数据；旧备份没有这一项（空），恢复时保留本机的。 */
        val learn: LearnData? = null,
        /** 各章的交接卡；旧备份没有这一项（空），恢复时保留本机的。 */
        val handoffs: Map<String, ChapterHandoff>? = null,
        /** 故事至今和卷摘要；旧备份没有这一项（空），恢复时保留本机的。 */
        val digests: Digests? = null,
        /** 各章整理进账本的记录；旧备份没有这一项（空），账本没换时保留本机的。 */
        val commits: List<LedgerCommit>? = null,
        /** 各章的待收块（空列表是那一章没有）；旧备份没有这一项（空），保留本机的。备份里没有的章也保留本机的。 */
        val blocks: Map<String, List<PendingBlock>>? = null,
        /** 各章的来源标记（null 是那一章没有）；旧备份没有这一项（空），保留本机的。 */
        val marks: Map<String, ChapterMarks?>? = null,
        /** 审稿的待改；旧备份没有这一项（空），恢复时保留本机的。 */
        val reviews: List<ReviewMark>? = null,
    )

    /**
     * Reject malformed archive components before changing any live work.
     * 返回 null 表示这部不恢复：本机的较新、或本机的文件读不出时，记进 [skipped] 告诉作者。
     */
    private fun parseRestoreWork(o: JSONObject, skipped: MutableList<WritingSkip>): RestoreWork? {
        val incoming = o.toWork()
        require(ID.matches(incoming.id)) { "备份作品 id 无效" }
        val volumeIds = incoming.volumes.map { it.id }
        val chapterIds = incoming.chapters.map { it.id }
        require(volumeIds.all(ID::matches) && volumeIds.size == volumeIds.toSet().size) { "备份卷 id 无效或重复" }
        require(chapterIds.all(ID::matches) && chapterIds.size == chapterIds.toSet().size) { "备份章节 id 无效或重复" }
        require(incoming.chapters.all { it.words >= 0 }) { "备份章节字数无效" }
        val textObject = o.getJSONObject("texts")
        val texts = chapterIds.associateWith { id ->
            require(textObject.has(id) && textObject.opt(id) is String) { "备份章节正文缺失或损坏" }
            textObject.getString(id)
        }
        val drafts = if (o.has("drafts")) {
            val raw = o.getJSONObject("drafts")
            raw.keys().asSequence().associateWith { id ->
                require(id in chapterIds && raw.opt(id) is String) { "备份 AI 草稿缺失或损坏" }
                raw.getString(id)
            }
        } else null
        val draftSources = if (o.has("draftSources") && drafts != null) {
            val raw = o.getJSONObject("draftSources")
            require(raw.length() == drafts.size) { "备份草稿来源数量不符" }
            raw.keys().asSequence().associateWith { id ->
                require(id in drafts) { "备份草稿来源指向未知章节" }
                val value = raw.get(id)
                if (value == JSONObject.NULL) null else {
                    require(value is JSONObject && drafts.getValue(id).isNotEmpty()) { "备份草稿来源格式无效" }
                    DraftReferenceCodec.decode(value.toString(), drafts.getValue(id))
                    value.toString()
                }
            }
        } else null // Backups made before this feature, or without a drafts component, preserve local drafts.
        val draftRevisions = if (o.has("draftRevisions") && drafts != null) {
            val raw = o.getJSONObject("draftRevisions")
            require(raw.length() == drafts.size) { "备份草稿版本数量不符" }
            raw.keys().asSequence().associateWith { id ->
                require(id in drafts) { "备份草稿版本指向未知章节" }
                val value = raw.get(id)
                if (value == JSONObject.NULL) null else {
                    require(value is JSONObject && drafts.getValue(id).isNotEmpty()) { "备份草稿版本格式无效" }
                    DraftRevisionCodec.decode(value.toString(), drafts.getValue(id))
                    value.toString()
                }
            }
        } else null
        val cards = if (o.has("cards")) {
            val raw = o.getJSONObject("cards")
            raw.keys().asSequence().associateWith { id ->
                require(id in chapterIds) { "备份要点卡引用未知章节" }
                val cardJson = raw.getJSONObject(id)
                listOf("facts", "boundary", "pov", "countdown", "hook", "threads", "summary", "plan", "beats", "change").forEach { key ->
                    require(!cardJson.has(key) || cardJson.opt(key) is String) { "备份要点卡结构损坏" }
                }
                if (cardJson.has("beatsDone")) {
                    val done = cardJson.opt("beatsDone")
                    require(done is JSONArray && (0 until done.length()).all { (done.opt(it) as? Number)?.toLong() in 1L..Beats.MAX.toLong() }) { "备份要点卡节拍损坏" }
                }
                listOf("aiOutline", "aiBeats", "summaryStale").forEach { key ->
                    require(!cardJson.has(key) || cardJson.opt(key) is Boolean) { "备份要点卡标记损坏" }
                }
                require(!cardJson.has("moves") || cardJson.opt("moves") is JSONArray) { "备份要点卡伏笔动作损坏" }
                require(!cardJson.has("checkSkips") || cardJson.opt("checkSkips") is JSONArray) { "备份要点卡体检记录损坏" }
                cardJson.checkedInteger("auto", Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), "备份要点卡指纹损坏")
                cardJson.checkedInteger("updatedAt", 0, Long.MAX_VALUE, "备份要点卡时间损坏")
                cardJson.toCard()
            }
        } else null

        val pack = if (o.has("pack")) {
            val raw = o.getJSONArray("pack")
            val docs = (0 until raw.length()).map { index ->
                val item = raw.getJSONObject(index)
                item.checkedInteger("priority", 0, 9, "备份设定优先级损坏")
                require(!item.has("always") || item.opt("always") is Boolean) { "备份设定常用标记损坏" }
                item.checkedInteger("updatedAt", 0, Long.MAX_VALUE, "备份设定时间损坏")
                item.checkedInteger("words", 0, Int.MAX_VALUE.toLong(), "备份设定字数损坏")
                val doc = requireNotNull(item.toPackDoc()) { "备份设定文档无效" }
                require(ID.matches(doc.id) && doc.words >= 0 && item.opt("text") is String) { "备份设定正文缺失或损坏" }
                require(runCatching { PackKind.valueOf(item.getString("kind")) }.isSuccess) { "备份设定类型无效" }
                doc to item.getString("text")
            }
            require(docs.map { it.first.id }.distinct().size == docs.size) { "备份设定文档 id 重复" }
            docs
        } else null

        val changes = if (o.has("changes")) {
            val raw = o.getJSONArray("changes")
            (0 until raw.length()).map { index ->
                requireNotNull(raw.getJSONObject(index).toChange()) { "备份变更记录无效" }
            }
        } else null
        val ledger = if (o.has("ledger")) {
            val raw = o.getJSONArray("ledger")
            val entries = (0 until raw.length()).map { index ->
                requireNotNull(LedgerEntry.fromJson(raw.getJSONObject(index))) { "备份故事账本无效" }
            }
            // 章 id 另放在 ledgerIds（见 [LedgerIds]）；旧备份没有。
            LedgerIds.restoreIds(entries, if (o.has("ledgerIds")) o.getJSONArray("ledgerIds") else null)
        } else null
        val commits = if (o.has("ledgerCommits")) LedgerCommits.parse(JSONObject().put("commits", o.getJSONArray("ledgerCommits")).toString())
            .let { LedgerIds.restoreCommitIds(it, if (o.has("ledgerCommitIds")) o.getJSONArray("ledgerCommitIds") else null) }
            .filter { it.chapterId in chapterIds } else null
        val blocks = if (o.has("blocks")) {
            val raw = o.getJSONObject("blocks")
            raw.keys().asSequence().associateWith { id ->
                require(id in chapterIds) { "备份待收块引用未知章节" }
                PendingBlocks.fromJsonArray(raw.getJSONArray(id))
            }
        } else null
        val marks = if (o.has("marks")) {
            val raw = o.getJSONObject("marks")
            raw.keys().asSequence().associateWith { id ->
                require(id in chapterIds) { "备份来源标记引用未知章节" }
                if (raw.isNull(id)) null else SourceMarks.fromJson(raw.getJSONObject(id))
            }
        } else null
        val assist = if (o.has("assist")) o.getJSONObject("assist").toAssist() else null
        val learn = if (o.has("learn")) EditLearning.fromJson(o.getJSONObject("learn")).keep(chapterIds.toSet()) else null
        val handoffs = if (o.has("handoffs")) Handoffs.fromJsonAll(o.getJSONObject("handoffs")).filterKeys { it in chapterIds } else null
        val digests = if (o.has("digests")) StoryDigests.fromJson(o.getJSONObject("digests")).let { d -> d.copy(volumes = d.volumes.filterKeys { it in volumeIds }) } else null
        val reviews = if (o.has("reviews")) ReviewMarks.tidy(ReviewMarks.fromJson(o.getJSONObject("reviews")), chapterIds.toSet()) else null
        val references = if (o.has("references")) WritingReferenceBackup.parse(o.getJSONObject("references"), chapterIds.toSet()) { title, reason ->
            skipped += WritingSkip(incoming.title, "${WritingReferences.DIRECTORY}/$title", reason)
        } else null

        val localDir = dir(incoming.id)
        if (localDir.exists()) require(localDir.isDirectory) { "本机作品路径无效" }
        if (pendingSave(incoming.id).exists()) {
            skipped += WritingSkip(incoming.title, "", "本机有中断后保留的写作内容；为避免覆盖，已跳过这部作品")
            return null
        }
        // 中断后修复过的作品：正文、设定文档、账本恢复前照常存进历史版本，候选稿和备份不同的保留本机的；
        // 恢复成功后这个标记随旧作品目录一起换掉，不会让这部作品以后每次恢复都被跳过。
        val recovered = recoveredSave(incoming.id).exists()
        // Do not use get(): a damaged local work must never be mistaken for an absent one.
        // 本机的作品信息或设定索引读不出：这一部原样不动（坏文件另存一份），报告出来，不让整份恢复失败。
        fun <T> readLocal(file: File, parse: (String) -> T): T? = try {
            parse(file.readText())
        } catch (e: Exception) {
            DurableFiles.keepDamaged(file)
            skipped += WritingSkip(incoming.title, file.relativeTo(localDir).path, "本机的这个文件读不出，这部作品没有用备份覆盖")
            null
        }
        val local = if (localDir.exists()) readLocal(File(localDir, WORK)) { JSONObject(it).toWork() } ?: return null else null
        val localIndex = File(File(localDir, PACK), PACK_INDEX)
        val localPack = if (local == null || !localIndex.isFile) emptyList() else readLocal(localIndex) { text ->
            val raw = JSONArray(text)
            (0 until raw.length()).map { indexAt ->
                requireNotNull(raw.getJSONObject(indexAt).toPackDoc()) { "本机设定索引损坏" }
            }
        } ?: return null

        // Old app versions did not touch Work.updatedAt for pack/card edits. A backup
        // cannot replace a component whose own timestamp does not prove it newer.
        if (local != null && local.updatedAt >= incoming.updatedAt) {
            // 时间一样是同一版，不用提；本机的更新才告诉作者。
            if (local.updatedAt > incoming.updatedAt) skipped += WritingSkip(local.title, "", "本机的比备份里的新，保留本机的")
            return null
        }
        val removedDraftChapter = local?.chapters?.firstOrNull { chapter ->
            if (incoming.chapter(chapter.id) != null) false else {
                val revision = draftRevisionFile(incoming.id, chapter.id)
                val draft = draftFile(incoming.id, chapter.id)
                revision.exists() || draft.exists() &&
                    (!draft.isFile || runCatching { draft.readText().isNotBlank() }.getOrDefault(true))
            }
        }
        if (removedDraftChapter != null) {
            skipped += WritingSkip(incoming.title, removedDraftChapter.id + ".draft.txt",
                "备份删除的章节仍有本机候选稿或创作初稿；整部作品暂不恢复")
            return null
        }
        if (local != null) {
            val incomingDocs = pack?.associate { it.first.id to it.first }
            if (incomingDocs != null) {
                val hasUnresolvedDoc = localPack.any { current ->
                    val replacement = incomingDocs[current.id]
                    if (replacement == null) current.updatedAt == 0L || current.updatedAt >= incoming.updatedAt
                    else {
                        val currentText = File(File(localDir, PACK), current.id + ".md").takeIf { it.isFile }?.readText().orEmpty()
                        val incomingText = pack.first { it.first.id == current.id }.second
                        (current != replacement || currentText != incomingText) && replacement.updatedAt <= current.updatedAt
                    }
                }
                if (hasUnresolvedDoc) {
                    skipped += WritingSkip(local.title, "", "本机有设定文档比备份里的新，保留本机的")
                    return null
                }
            }
            if (cards != null) {
                val hasUnresolvedCard = cards.any { (chapterId, replacement) ->
                    val source = File(localDir, chapterId + ".card.json")
                    if (!source.isFile) false else {
                        // 本机的卡读不出：另存一份，用备份里的。
                        val current = runCatching { JSONObject(source.readText()).toCard() }
                            .onFailure { DurableFiles.keepDamaged(source) }.getOrNull() ?: return@any false
                        current != replacement && replacement.updatedAt <= current.updatedAt
                    }
                }
                if (hasUnresolvedCard) {
                    skipped += WritingSkip(local.title, "", "本机的要点卡比备份里的新，保留本机的")
                    return null
                }
            }
        }
        // The restore history does not archive AI candidate versions. Keep a local pair if
        // either side of an incoming pair differs. A damaged local snapshot must be backed up
        // before other components of this work can be restored over it.
        val omittedDrafts = mutableSetOf<String>()
        if (local != null && drafts != null) drafts.forEach { (id, incomingBody) ->
            val revision = draftRevisionFile(incoming.id, id)
            if (!revision.exists()) return@forEach
            if (!revision.isFile) {
                skipped += WritingSkip(incoming.title, revision.name, "本机创作初稿路径无效，无法留底；整部作品暂不恢复")
                return null
            }
            val localBytes = runCatching { revision.readBytes() }.getOrNull()
            val localBody = runCatching { draftFile(incoming.id, id).readText() }.getOrNull()
            if (localBytes == null || localBody == null) {
                skipped += WritingSkip(incoming.title, revision.name, "本机草稿或初稿读不出，无法留底；整部作品暂不恢复")
                return null
            }
            val localSnapshot = runCatching { DraftRevisionCodec.decode(localBytes.toString(Charsets.UTF_8), localBody) }.getOrNull()
            if (localSnapshot == null) {
                if (!DurableFiles.keptDamaged(revision, localBytes)) {
                    skipped += WritingSkip(incoming.title, revision.name, "损坏的本机创作初稿无法安全留底；整部作品暂不恢复")
                    return null
                }
                omittedDrafts += id
                skipped += WritingSkip(incoming.title, revision.name, "本机创作初稿损坏，已留底并保留本机草稿与初稿")
                return@forEach
            }
            val incomingSnapshot = draftRevisions?.get(id)?.let { DraftRevisionCodec.decode(it, incomingBody) }
            if (incomingBody != localBody || incomingSnapshot != null && incomingSnapshot != localSnapshot) {
                omittedDrafts += id
                skipped += WritingSkip(incoming.title, "$id.draft.txt", "备份候选稿与本机不同，且本机有创作初稿；保留本机草稿与初稿")
            }
        }
        // 候选稿不进历史版本：中断后修复的作品，本机候选稿和备份不同就保留本机的。
        if (recovered && local != null && drafts != null) drafts.forEach { (id, incomingBody) ->
            val file = draftFile(incoming.id, id)
            if (id in omittedDrafts || !file.exists()) return@forEach
            val localBody = runCatching { file.readText() }.getOrNull()
            if (localBody == null) {
                skipped += WritingSkip(incoming.title, "$id.draft.txt", "本机中断后修复的候选稿读不出，无法留底；整部作品暂不恢复")
                return null
            }
            if (localBody != incomingBody) {
                omittedDrafts += id
                skipped += WritingSkip(incoming.title, "$id.draft.txt", "本机候选稿是中断后修复的，和备份里的不同；保留本机草稿")
            }
        }
        return RestoreWork(incoming, local, texts, drafts?.filterKeys { it !in omittedDrafts },
            draftSources?.filterKeys { it !in omittedDrafts }, draftRevisions?.filterKeys { it !in omittedDrafts }, cards, changes, ledger,
            pack, localPack, assist, references, learn, handoffs, digests, commits, blocks, marks, reviews)
    }

    /** Validate writing data before the outer app restore replaces any books. */
    @Synchronized
    fun validateBackup(json: String) {
        require(json.toByteArray().size.toLong() <= WritingReferenceBackup.MAX_WRITING_JSON_BYTES) { "备份写作数据超过 64 MB" }
        preflightRestoreBackup(JSONObject(json))
    }

    private class RestorePreflight(val plans: List<RestoreWork>, val days: Map<LocalDate, Int>?, val skipped: List<WritingSkip>)

    private fun preflightRestoreBackup(backup: JSONObject): RestorePreflight {
        val array = if (backup.has("works")) backup.getJSONArray("works") else JSONArray()
        val seen = mutableSetOf<String>()
        val skipped = mutableListOf<WritingSkip>()
        var referenceBytes = 0L
        val plans = (0 until array.length()).mapNotNull { index ->
            val entry = array.getJSONObject(index)
            val id = entry.getString("id")
            require(seen.add(id)) { "备份作品 id 重复" }
            if (entry.has("references")) {
                referenceBytes += entry.getJSONObject("references").toString().toByteArray().size
                require(referenceBytes <= WritingReferences.MAX_BACKUP_BYTES) { "备份范本总量超过安全上限" }
            }
            parseRestoreWork(entry, skipped)
        }
        val days = if (backup.has("days")) {
            val raw = backup.getJSONObject("days")
            raw.keys().asSequence().associate { key ->
                val day = LocalDate.parse(key)
                val value = raw.checkedInteger(key, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), "备份码字统计损坏")!!
                day to value.toInt()
            }
        } else null
        backup.checkedInteger("goal", 0, Int.MAX_VALUE.toLong(), "备份码字目标损坏")
        return RestorePreflight(plans, days, skipped)
    }

    private fun stageRestoreWork(plan: RestoreWork, destination: File) {
        if (plan.local != null) {
            check(dir(plan.incoming.id).copyRecursively(destination, overwrite = true)) { "无法暂存本机作品" }
        } else check(destination.mkdirs()) { "无法创建作品暂存区" }
        val incoming = plan.incoming
        plan.local?.chapters?.filter { incoming.chapter(it.id) == null }?.forEach { old ->
            listOf(old.id + ".txt", old.id + ".card.json", old.id + ".review.json", old.id + ".draft.txt",
                old.id + ".draft.reference.json", old.id + ".draft.revision.json", old.id + BLOCKS_SUFFIX, old.id + MARKS_SUFFIX)
                .forEach { name -> check(!File(destination, name).exists() || File(destination, name).delete()) { "无法暂存章节删除" } }
        }
        // 正文被备份换掉的章（改稿学习用：本机记的 AI 原稿对的是换掉之前的正文）。
        val replacedTexts = plan.texts.filter { (id, body) -> File(destination, id + ".txt").let { !it.isFile || it.readText() != body } }.keys
        plan.texts.forEach { (id, body) ->
            check(DurableFiles.write(File(destination, id + ".txt"), body.toByteArray())) { "无法暂存章节正文" }
        }
        plan.drafts?.forEach { (id, body) ->
            val file = File(destination, id + ".draft.txt")
            val revision = File(destination, id + ".draft.revision.json")
            val keepLocalRevision = plan.draftRevisions?.get(id) == null && revision.isFile && file.isFile && file.readText() == body
            if (body.isEmpty()) check(!file.exists() || file.delete()) { "无法暂存草稿删除" }
            else check(DurableFiles.write(file, body.toByteArray())) { "无法暂存 AI 草稿" }
            val provenance = File(destination, id + ".draft.reference.json")
            val source = plan.draftSources?.get(id)
            if (source == null) check(!provenance.exists() || provenance.delete()) { "无法暂存草稿来源删除" }
            else check(DurableFiles.write(provenance, source.toByteArray())) { "无法暂存草稿来源" }
            val snapshot = plan.draftRevisions?.get(id)
            when {
                snapshot != null -> check(DurableFiles.write(revision, snapshot.toByteArray())) { "无法暂存创作初稿" }
                keepLocalRevision -> Unit
                else -> check(!revision.exists() || revision.delete()) { "无法暂存创作初稿删除" }
            }
        }
        plan.cards?.forEach { (id, card) ->
            check(DurableFiles.write(File(destination, id + ".card.json"), card.toJson().toString().toByteArray())) { "无法暂存要点卡" }
        }
        // 待收块、来源标记：备份里有这一章的就用备份的（空的、null 是没有，删掉本机的），没有的章保留本机的。
        plan.blocks?.forEach { (id, list) ->
            val file = File(destination, id + BLOCKS_SUFFIX)
            if (list.isEmpty()) check(!file.exists() || file.delete()) { "无法暂存待收块删除" }
            else check(DurableFiles.write(file, PendingBlocks.toJson(list).toString().toByteArray())) { "无法暂存待收块" }
        }
        plan.marks?.forEach { (id, marks) ->
            val file = File(destination, id + MARKS_SUFFIX)
            if (marks == null) check(!file.exists() || file.delete()) { "无法暂存来源标记删除" }
            else check(DurableFiles.write(file, SourceMarks.toJson(marks).toString().toByteArray())) { "无法暂存来源标记" }
        }
        plan.changes?.let { entries ->
            val value = JSONArray().apply { entries.forEach { put(it.toJson()) } }
            check(DurableFiles.write(File(destination, changesFile), value.toString().toByteArray())) { "无法暂存变更登记" }
        }
        // 账本换成了和本机不同的：本机的整理记录对的是换掉之前的账本，备份里没带整理记录时不留。
        var ledgerReplaced = false
        plan.ledger?.let { entries ->
            val target = File(destination, LEDGER)
            // 本机账本和备份里的不同：先存进账本的历史版本（照正文、设定文档恢复前留底），恢复后在“历史版本”里找得回来。
            // 账本历史在作品目录里，要写进暂存的这一份，才会随恢复一起换上去。
            if (target.isFile) {
                val raw = target.readBytes()
                val local = runCatching { StoryLedger.parse(raw.toString(Charsets.UTF_8)) }.getOrNull()
                if (local == null) check(DurableFiles.keptDamaged(target, raw)) { "本机故事账本损坏，且无法保存原件" }
                else if (local != entries) archiveLedger(File(destination, LEDGER_HISTORY), local, "从备份恢复")
                ledgerReplaced = local != entries
            } else ledgerReplaced = entries.isNotEmpty()
            check(DurableFiles.write(target, StoryLedger.toJson(entries).toString().toByteArray())) { "无法暂存故事账本" }
        }
        // 整理记录：备份里有就用备份的；没有（旧备份）时账本没换就留本机的，只去掉恢复后不在了的章。本机的读不出就原样留着。
        val commitsTarget = File(destination, LEDGER_COMMITS)
        val commits = plan.commits ?: commitsTarget.takeIf { it.isFile }?.let { f ->
            if (ledgerReplaced) emptyList()
            else runCatching { LedgerCommits.parse(f.readText()).filter { incoming.chapter(it.chapterId) != null } }.getOrNull()
        }
        commits?.let { check(DurableFiles.write(commitsTarget, LedgerCommits.toJson(it).toString().toByteArray())) { "无法暂存账本的整理记录" } }
        // 还没写进去的整理结果只在本机：恢复以后正文、账本换了，它对不上，清掉（不进备份，也不从备份来）。
        val pendingTarget = File(destination, SYNC_PENDING)
        check(!pendingTarget.exists() || pendingTarget.delete()) { "无法清理暂存的整理结果" }
        plan.pack?.let { docs ->
            val folder = File(destination, PACK)
            check(!folder.exists() || folder.deleteRecursively()) { "无法暂存设定包" }
            check(folder.mkdirs()) { "无法创建设定包暂存区" }
            docs.forEach { (doc, body) ->
                check(DurableFiles.write(File(folder, doc.id + ".md"), body.toByteArray())) { "无法暂存设定正文" }
            }
            val index = JSONArray().apply { docs.forEach { put(it.first.toJson()) } }
            check(DurableFiles.write(File(folder, PACK_INDEX), index.toString().toByteArray())) { "无法暂存设定索引" }
        }
        plan.assist?.let {
            check(DurableFiles.write(File(destination, ASSIST), it.toJson().toString().toByteArray())) { "无法暂存设定" }
        }
        // 改稿学习：备份里有就用备份的；没有（旧备份）就留本机的，只去掉恢复后不在了的章。本机的读不出就原样留着。
        // 留本机的时候，正文被备份换成旧版的章，原稿和累积的次数也清掉（“不再提”、“这段不行”的次数照留）：
        // 备份之后才采纳的 AI 原稿在恢复后的正文里没有，留着下次收尾会被当成作者整段删掉。
        val learnTarget = File(destination, LEARN)
        val chapterIds = incoming.chapters.map { it.id }.toSet()
        val learn = plan.learn ?: learnTarget.takeIf { it.isFile }?.let { f ->
            runCatching {
                replacedTexts.fold(EditLearning.fromJson(JSONObject(f.readText())).keep(chapterIds)) { d, id -> EditLearning.forgetChapter(d, id) }
            }.getOrNull()
        }
        learn?.let { check(DurableFiles.write(learnTarget, EditLearning.toJson(it).toString().toByteArray())) { "无法暂存改稿学习的记录" } }
        // 交接卡：备份里有就用备份的；没有（旧备份）就留本机的，只去掉恢复后不在了的章。正文被换掉的章，卡按指纹自然算过期。
        val handoffTarget = File(destination, HANDOFFS)
        val handoffs = plan.handoffs ?: handoffTarget.takeIf { it.isFile }?.let { f ->
            runCatching { Handoffs.fromJsonAll(JSONObject(f.readText())).filterKeys { it in chapterIds } }.getOrNull()
        }
        handoffs?.let { check(DurableFiles.write(handoffTarget, Handoffs.toJson(it).toString().toByteArray())) { "无法暂存交接卡" } }
        // 故事至今和卷摘要：备份里有就用备份的；没有（旧备份）就留本机的，只去掉恢复后不在了的卷。
        val digestTarget = File(destination, DIGESTS)
        val volumeIds = incoming.volumes.map { it.id }.toSet()
        val digests = plan.digests ?: digestTarget.takeIf { it.isFile }?.let { f ->
            runCatching { StoryDigests.fromJson(JSONObject(f.readText())).let { d -> d.copy(volumes = d.volumes.filterKeys { it in volumeIds }) } }.getOrNull()
        }
        digests?.let { check(DurableFiles.write(digestTarget, StoryDigests.toJson(it).toString().toByteArray())) { "无法暂存前情" } }
        // 审稿的待改：备份里有就用备份的；没有（旧备份）就留本机的，只去掉恢复后不在了的章。
        val reviewTarget = File(destination, REVIEWS)
        val reviews = plan.reviews ?: reviewTarget.takeIf { it.isFile }?.let { f ->
            runCatching { ReviewMarks.tidy(ReviewMarks.fromJson(JSONObject(f.readText())), chapterIds) }.getOrNull()
        }
        reviews?.let { check(DurableFiles.write(reviewTarget, ReviewMarks.toJson(it).toString().toByteArray())) { "无法暂存审稿的待改" } }
        // 中断修复的标记只留在换下来的旧目录里：提交后恢复的作品不再带着它；回滚时旧目录连同标记一起换回来。
        val guard = File(destination, RECOVERED_SAVE)
        check(!guard.exists() || guard.delete()) { "无法清理中断修复标记" }
        plan.references?.let { WritingReferenceBackup.stage(it, File(destination, WritingReferences.DIRECTORY), incoming.chapters.map { chapter -> chapter.id }.toSet()) }
        val metadata = incoming.copy(previewBookId = plan.local?.previewBookId ?: incoming.previewBookId)
        check(DurableFiles.write(File(destination, WORK), metadata.toJson().toString().toByteArray())) { "无法暂存作品信息" }
    }

    private fun snapshotBeforeRestore(plan: RestoreWork) {
        plan.local?.chapters?.forEach { chapter ->
            val source = chapterFile(plan.incoming.id, chapter.id)
            source.takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
                ?.let { snapshot(plan.incoming.id, chapter.id, it) }
        }
        plan.localPack.forEach { doc ->
            val source = packFile(plan.incoming.id, doc.id)
            source.takeIf { it.isFile }?.readText()?.takeIf { it.isNotBlank() }
                ?.let { snapshot(plan.incoming.id, docKey(doc.id), it) }
        }
    }

    /**
     * Validate the whole archive, stage every selected work, then swap with a rollback
     * journal. On process death the next WorkStore initialization restores all old works.
     */
    @Synchronized
    fun restoreBackup(json: String): Int = restoreBackupReport(json).restored

    /** 同 [restoreBackup]，另外报告整部没有恢复的作品（本机的较新，或本机的文件读不出）。 */
    @Synchronized
    fun restoreBackupReport(json: String): WritingRestore = synchronized(processLock) { restoreBackupReportLocked(json) }

    private fun restoreBackupReportLocked(json: String): WritingRestore {
        require(json.toByteArray().size.toLong() <= WritingReferenceBackup.MAX_WRITING_JSON_BYTES) { "备份写作数据超过 64 MB" }
        val backup = JSONObject(json)
        val preflight = preflightRestoreBackup(backup)
        val plans = preflight.plans
        val days = preflight.days
        if (plans.isEmpty() && days == null) return WritingRestore(0, preflight.skipped)
        val mergedStats = days?.let { incoming ->
            // 本机的统计读不出（已另存一份）：直接用备份里的。
            val current = statsOrDamaged() ?: WritingStats()
            val combined = current.days.toMutableMap()
            incoming.forEach { (day, count) -> combined[day] = maxOf(combined[day] ?: 0, count) }
            current.copy(days = combined, goal = if (current.goal == 0) backup.optInt("goal", 0) else current.goal)
        }

        val stage = File(root, RESTORE_PREFIX + newId())
        val prepared = File(stage, "prepared")
        val previous = File(stage, "previous")
        check(prepared.mkdirs() && previous.mkdirs()) { "无法创建写作恢复暂存区" }
        var journaled = false
        try {
            plans.forEach { plan -> stageRestoreWork(plan, File(prepared, plan.incoming.id)) }
            plans.forEach(::snapshotBeforeRestore)
            mergedStats?.let { value ->
                if (statsFile.exists()) statsFile.copyTo(File(stage, "stats.previous"))
                val rawDays = JSONObject().apply { value.days.forEach { (day, count) -> put(day.toString(), count) } }
                val raw = JSONObject().put("goal", value.goal).put("days", rawDays)
                check(DurableFiles.write(File(stage, "stats.prepared"), raw.toString().toByteArray())) { "无法暂存码字统计" }
            }
            // A durable journal is written only after all staging is complete.
            val ids = JSONArray().apply { plans.forEach { put(it.incoming.id) } }
            val existing = JSONArray().apply { plans.filter { it.local != null }.forEach { put(it.incoming.id) } }
            val record = JSONObject().put("ids", ids).put("existing", existing)
                .put("stats", mergedStats != null).put("statsExisted", statsFile.exists())
            check(DurableFiles.write(File(stage, "journal.json"), record.toString().toByteArray())) { "无法建立恢复日志" }
            journaled = true
            works.mkdirs()
            plans.forEach { plan ->
                plan.local?.let {
                    check(dir(it.id).renameTo(File(previous, it.id))) { "无法暂存恢复前的作品" }
                }
                check(File(prepared, plan.incoming.id).renameTo(dir(plan.incoming.id))) { "无法安装恢复的作品" }
                restoreSwapHook?.invoke(plan.incoming.id)
            }
            if (mergedStats != null) {
                if (statsFile.exists()) check(statsFile.delete()) { "无法替换码字统计" }
                check(File(stage, "stats.prepared").renameTo(statsFile)) { "无法安装码字统计" }
                restoreSwapHook?.invoke("stats")
            }
            check(DurableFiles.write(File(stage, "committed"), byteArrayOf(1))) { "无法完成恢复提交" }
        } catch (failure: Throwable) {
            if (journaled) {
                try { rollbackRestore(stage) } catch (rollback: Throwable) {
                    failure.addSuppressed(rollback)
                    throw failure
                }
            }
            if (!journaled || File(stage, "journal.json").delete()) stage.deleteRecursively()
            throw failure
        }
        if (File(stage, "journal.json").delete()) stage.deleteRecursively()
        return WritingRestore(plans.size, preflight.skipped)
    }

    companion object {
        /** Multiple WorkStore instances can share one directory (including multiwindow activities). */
        private val processLocks = ConcurrentHashMap<String, Any>()
        private val packEpochs = ConcurrentHashMap<String, AtomicLong>()
        const val DEFAULT_VOLUME = "正文"
        const val KEEP_SNAPSHOTS = 40
        /** 各章草稿已转成历史版本的记录（[migrateDrafts]）：章 id → 转的那几份文字的指纹。只在本机，不进备份。 */
        const val DRAFTS_CONVERTED = "drafts-history.json"
        private const val WORK = "work.json"
        private const val ASSIST = "assist.json"
        /** 文风范例的挑选缓存。 */
        private const val SAMPLES = "style-samples.json"
        private const val LEDGER = "ledger.json"
        private const val LEARN = "learn.json"
        /** 各章的交接卡（章 id → 卡），见 [ChapterHandoff]。 */
        private const val HANDOFFS = "handoffs.json"
        private const val DIGESTS = "digests.json"
        /** 审稿时记下的待改（[ReviewMarks]）。 */
        private const val REVIEWS = "review-marks.json"
        private const val LEDGER_HISTORY = "ledger-history"
        /** 各章整理进账本的记录（能撤回，见 [LedgerCommit]）。 */
        private const val LEDGER_COMMITS = "ledger-commits.json"
        private const val SYNC_PENDING = "sync-pending.json"
        /** 账本留几个历史版本。 */
        private const val LEDGER_KEEP = 30
        private const val PACK = "pack"
        private const val PACK_INDEX = "index.json"
        private const val PENDING_SAVE = ".pending-save.json"
        private const val RECOVERED_SAVE = ".recovered-save.json"
        private const val DRAFT_PREVIOUS = ".draft-save-previous"
        /** 附带文件原来的样子在暂存区里的文件名前缀（见 [SavePart]）。 */
        private const val PART_PREFIX = "part-"
        private const val BLOCKS_SUFFIX = ".blocks.json"
        private const val MARKS_SUFFIX = ".marks.json"
        /** 这个进程开始用写作数据的时间：比它早开始写、还标着“在写”的待收块，是上次进程死的时候断下的。 */
        private val PROCESS_START = System.currentTimeMillis()
        private const val RESTORE_PREFIX = ".restore-writing-"
        /** 文件名写着“已定”“定稿”的正文是定稿；前面是“未”“待”“非”“不”的不算。 */
        private val FINAL_NAME = Regex("(?<![未待非不])(?:已定|定稿)")
        private val ID = Regex("""[A-Za-z0-9-]{1,64}""")

        internal fun newId() = UUID.randomUUID().toString()

        private fun Work.toJson(): JSONObject = JSONObject()
            .put("id", id).put("title", title).put("author", author).put("synopsis", synopsis)
            .put("createdAt", createdAt).put("updatedAt", updatedAt)
            .put("previewBookId", previewBookId ?: "")
            .put("volumes", JSONArray().apply {
                volumes.forEach { v ->
                    put(JSONObject().put("id", v.id).put("title", v.title).put("chapters", JSONArray().apply {
                        v.chapters.forEach { c -> put(JSONObject().put("id", c.id).put("title", c.title).put("words", c.words).put("updatedAt", c.updatedAt).put("status", c.status.name)) }
                    }))
                }
            })

        private fun ChapterCard.toJson(): JSONObject = JSONObject()
            .put("facts", facts).put("boundary", boundary).put("pov", pov).put("countdown", countdown).put("hook", hook).put("threads", threads)
            .put("summary", summary).put("plan", plan).put("auto", auto).put("updatedAt", updatedAt)
            .put("beats", beats).put("beatsDone", JSONArray(beatsDone))
            .put("aiOutline", aiOutline).put("aiBeats", aiBeats)
            .put("change", change).put("moves", ForeshadowMoves.toJson(moves))
            .apply { if (summaryStale) put("summaryStale", true) }
            .apply { points?.let { put("points", ChapterPoints.toJson(it)) } }
            .apply { if (checkSkips.isNotEmpty()) put("checkSkips", JSONArray(checkSkips)) }

        // 旧卡片没有节拍两项、AI 拟的两个标记、本章改变了什么和伏笔动作：读成空的、没标。
        private fun JSONObject.toCard() =
            ChapterCard(optString("facts"), optString("boundary"), optString("pov"), optString("countdown"), optString("hook"), optString("threads"), optString("summary"), optString("plan"), optInt("auto"), optLong("updatedAt"),
                beats = optString("beats"),
                beatsDone = optJSONArray("beatsDone")?.let { a -> (0 until a.length()).mapNotNull { (a.opt(it) as? Number)?.toInt() } }.orEmpty(),
                aiOutline = optBoolean("aiOutline"), aiBeats = optBoolean("aiBeats"),
                change = optString("change"), moves = ForeshadowMoves.fromJson(optJSONArray("moves")),
                summaryStale = optBoolean("summaryStale"),
                // 旧卡片没有要点：空着（按旧细纲推导，见 [ChapterPoints.derive]）。有却损坏的整张按读不出处理，另存原件。
                points = if (!has("points") || isNull("points")) null else opt("points").let { raw ->
                    require(raw is JSONArray) { "本章要点损坏" }
                    ChapterPoints.fromJson(raw)
                },
                // 体检“不改”的几条：只认字符串，别的丢掉（不要紧的显示记录，不为它整张卡读不出）。
                checkSkips = optJSONArray("checkSkips")?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } }.orEmpty())

        private fun ChangeEntry.toJson(): JSONObject = JSONObject()
            .put("id", id).put("at", at).put("kind", kind.name).put("chapterId", chapterId).put("chapterTitle", chapterTitle)
            .put("reason", reason).put("canon", canon).put("synced", synced)
            .apply { textHash?.let { put("textHash", it) } }
            .apply { summaryHash?.let { put("summaryHash", it) } }

        private fun JSONObject.toChange(): ChangeEntry? {
            val id = optString("id").takeIf { it.isNotEmpty() } ?: return null
            val kind = runCatching { ChangeKind.valueOf(optString("kind")) }.getOrDefault(ChangeKind.CANON)
            return ChangeEntry(id, optLong("at"), kind, optString("chapterId"), optString("chapterTitle"), optString("reason"), optBoolean("canon"), optBoolean("synced"),
                textHash = if (has("textHash") && !isNull("textHash")) (opt("textHash") as? Number)?.toInt() else null,
                summaryHash = if (has("summaryHash") && !isNull("summaryHash")) (opt("summaryHash") as? Number)?.toInt() else null)
        }

        private fun PackDoc.toJson(): JSONObject = JSONObject()
            .put("id", id).put("kind", kind.name).put("title", title).put("priority", priority).put("always", always)
            .put("updatedAt", updatedAt).put("words", words)
            .apply { hideUntil?.let { put("hideUntil", it) } }

        private fun JSONObject.toPackDoc(): PackDoc? {
            val kind = runCatching { PackKind.valueOf(optString("kind")) }.getOrDefault(PackKind.REFERENCE)
            val id = optString("id").takeIf { it.isNotEmpty() } ?: return null
            // 旧索引没有“隐藏到哪一章”：不隐藏。有却不是章 id 的是坏数据，整份按读不出处理（另存原件），不悄悄当成不隐藏。
            val hideUntil = if (!has("hideUntil") || isNull("hideUntil")) null else opt("hideUntil").let { value ->
                require(value is String && (value.isEmpty() || ID.matches(value))) { "设定文档的隐藏章节无效" }
                value.ifEmpty { null }
            }
            return PackDoc(id, kind, optString("title"), optInt("priority", kind.priority).coerceIn(0, 9), optBoolean("always", kind.always), optLong("updatedAt"), optInt("words"),
                hideUntil)
        }

        private fun WorkAssist.toJson(): JSONObject = JSONObject()
            .put("realtime", realtime).put("style", style).put("flavor", flavor).put("rejected", rejected)
            .put("entries", JSONArray().apply { entries.forEach { e -> put(JSONObject().put("id", e.id).put("kind", e.kind.name).put("name", e.name).put("text", e.text)) } })
            .put("accepted", JSONArray().apply { accepted.forEach { e -> put(JSONObject().put("action", e.action).put("before", e.before).put("after", e.after).put("at", e.at)) } })
            .put("declined", JSONArray().apply { declined.forEach { e -> put(JSONObject().put("action", e.action).put("before", e.before).put("after", e.after).put("at", e.at)) } })
            .put("briefLimit", briefLimit)
            .put("knowledgeLimit", knowledgeLimit)
            .put("suggestKinds", JSONArray(suggestKinds))
            .put("suggestGap", suggestGap)
            .put("suggestCap", suggestCap)
            .put("synced", JSONObject().apply { synced.forEach { (id, m) -> put(id, JSONObject().put("hash", m.hash).put("at", m.at)) } })
            .put("syncTip", syncTip)
            .put("format", format.toJson())
            .put("sampleLimit", sampleLimit)
            .put(SAMPLE_LIMIT_KEY, sampleLimit)
            .put("sampleFallback", sampleFallback)
            .put("sampleSkip", JSONArray(sampleSkip))
            .put("sampleShift", JSONObject().apply { sampleShift.forEach { (k, v) -> put(k, v) } })
            .put("draftWorkflows", JSONArray(draftWorkflows.sorted()))
            .put("aiCliche", aiCliche)
            .put("banned", JSONArray(banned))
            .apply { temperature?.let { put("temperature", it.toString().toDouble()) } }
            .put("thinking", thinking)
            .put("beatVariants", beatVariants)
            .put("finish", JSONObject().put("sync", finish.sync).put("summary", finish.summary).put("review", finish.review).put("learn", finish.learn)
                .put("handoff", finish.handoff))
            .put("draftPrep", draftPrep)
            .put("learned", JSONArray(learned))
            .put("holdings", holdings).put("planOptions", planOptions)
            .apply { if (autoRevise) put("autoRevise", true) }
            .apply { if (staleForeshadow != Foreshadows.STALE) put("staleForeshadow", staleForeshadow) }
            .apply { if (pointLength != WorkAssist.POINT_LENGTH) put("pointLength", pointLength) }
            .apply { if (!learnEdits) put("learnEdits", false) }
            .apply { if (samples.isNotEmpty()) put("samples", JSONArray().apply { samples.forEach { e ->
                put(JSONObject().put("id", e.id).put("text", e.text).apply { e.from?.let { put("from", it) } })
            } }) }
            .put("draftIntents", JSONObject().apply { draftIntents.forEach { (id, intent) ->
                put(id, JSONObject().put("instruction", intent.instruction).put("targetLength", intent.targetLength).apply {
                    intent.workflowChoice?.let { put("workflowChoice", it) }
                })
            } })

        /**
         * 文风范例带多少字。以前每次存盘都写“sampleLimit”，存着的是旧默认 1500 还是作者挑的分不出来；
         * 现在另存一份 [SAMPLE_LIMIT_KEY]。只有旧字段、又正好是旧默认的，按没改过算，用新的默认值；作者挑过别的照旧。
         */
        private fun sampleLimitOf(o: JSONObject): Int = when {
            o.has(SAMPLE_LIMIT_KEY) -> o.optInt(SAMPLE_LIMIT_KEY, StyleSamples.DEFAULT_LIMIT)
            o.has("sampleLimit") -> o.optInt("sampleLimit").let { if (it == StyleSamples.OLD_DEFAULT_LIMIT) StyleSamples.DEFAULT_LIMIT else it }
            else -> StyleSamples.DEFAULT_LIMIT
        }

        private const val SAMPLE_LIMIT_KEY = "sampleLimit2"

        private fun JSONObject.toAssist(): WorkAssist {
            val es = optJSONArray("entries") ?: JSONArray()
            val ac = optJSONArray("accepted") ?: JSONArray()
            return WorkAssist(
                realtime = optBoolean("realtime"),
                style = optString("style"),
                flavor = optString("flavor"),
                rejected = optInt("rejected"),
                entries = (0 until es.length()).mapNotNull { i ->
                    val e = es.optJSONObject(i) ?: return@mapNotNull null
                    val kind = runCatching { BibleKind.valueOf(e.optString("kind")) }.getOrDefault(BibleKind.OTHER)
                    BibleEntry(e.optString("id").ifEmpty { newId() }, kind, e.optString("name"), e.optString("text"))
                },
                accepted = (0 until ac.length()).mapNotNull { i ->
                    val e = ac.optJSONObject(i) ?: return@mapNotNull null
                    StyleExample(e.optString("action"), e.optString("before"), e.optString("after"), e.optLong("at"))
                },
                declined = (optJSONArray("declined") ?: JSONArray()).let { dc ->
                    (0 until dc.length()).mapNotNull { i ->
                        val e = dc.optJSONObject(i) ?: return@mapNotNull null
                        StyleExample(e.optString("action"), e.optString("before"), e.optString("after"), e.optLong("at"))
                    }
                },
                briefLimit = optInt("briefLimit", 12_000),
                knowledgeLimit = optInt("knowledgeLimit", 0),
                suggestKinds = optJSONArray("suggestKinds")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it in WorkAssist.SUGGESTABLE } } ?: WorkAssist.SUGGEST_KINDS,
                suggestGap = optInt("suggestGap", 20),
                suggestCap = optInt("suggestCap", 50),
                synced = optJSONObject("synced")?.let { o ->
                    o.keys().asSequence().mapNotNull { id -> o.optJSONObject(id)?.let { m -> id to SyncMark(m.optInt("hash"), m.optLong("at")) } }.toMap()
                }.orEmpty(),
                syncTip = optBoolean("syncTip", true),
                format = FormatSettings.fromJson(optJSONObject("format")),
                sampleLimit = sampleLimitOf(this),
                sampleFallback = optBoolean("sampleFallback", true),
                sampleSkip = optJSONArray("sampleSkip")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() } }.orEmpty(),
                sampleShift = optJSONObject("sampleShift")?.let { o -> o.keys().asSequence().associateWith { o.optInt(it) } }.orEmpty(),
                draftWorkflows = if (has("draftWorkflows")) getJSONArray("draftWorkflows").let { a ->
                    (0 until a.length()).map { i ->
                        require(a.get(i) is String && ID.matches(a.getString(i))) { "草稿审读状态损坏" }
                        a.getString(i)
                    }.toSet()
                } else emptySet(),
                draftIntents = if (has("draftIntents")) getJSONObject("draftIntents").let { intents ->
                    intents.keys().asSequence().associateWith { id ->
                        require(ID.matches(id)) { "草稿写作要求章节 ID 损坏" }
                        val value = intents.getJSONObject(id)
                        val instruction = value.get("instruction")
                        val targetLength = value.get("targetLength")
                        require(instruction is String && targetLength is String) { "草稿写作要求损坏" }
                        val choice = if (value.has("workflowChoice")) value.get("workflowChoice").let {
                            require(it is Boolean) { "草稿写作选项损坏" }
                            it
                        } else null
                        DraftIntent(instruction, targetLength, choice)
                    }
                } else emptyMap(),
                // 旧数据没有这两项：默认查 AI 腔、黑名单空着。
                aiCliche = optBoolean("aiCliche", true),
                banned = WorkAssist.cleanBanned(optJSONArray("banned")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()),
                // 旧数据没有这两项：温度按服务商默认，“3 个方向”不勾。
                temperature = WorkAssist.cleanTemperature(if (has("temperature") && !isNull("temperature")) optDouble("temperature") else null),
                beatVariants = optBoolean("beatVariants", false),
                // 旧数据没有这一项：写正文时不先思考。
                thinking = optBoolean("thinking", false),
                // 旧数据没有收尾的勾选：按默认（整理、摘要勾上，审稿不勾）。
                finish = optJSONObject("finish")?.let { f ->
                    val d = FinishOptions()
                    FinishOptions(f.optBoolean("sync", d.sync), f.optBoolean("summary", d.summary), f.optBoolean("review", d.review), f.optBoolean("learn", d.learn),
                        f.optBoolean("handoff", d.handoff))
                } ?: FinishOptions(),
                // 旧数据没有这一项：一键写本章先补细纲、节拍（默认开）。
                draftPrep = optBoolean("draftPrep", true),
                // 旧数据没有这一项：还没学到什么。
                learned = WorkAssist.cleanLearned(optJSONArray("learned")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()),
                // 旧数据没有这两项：数值与持有、先给 3 个走向都关着。
                holdings = optBoolean("holdings", false),
                planOptions = optBoolean("planOptions", false),
                // 旧数据没有这一项：审读后不自动修订。
                autoRevise = optBoolean("autoRevise", false),
                // 旧数据没有这一项：伏笔 30 章没推进算冷了。坏数据（不是正数）也按默认。
                staleForeshadow = optInt("staleForeshadow", Foreshadows.STALE).takeIf { it > 0 } ?: Foreshadows.STALE,
                // 旧数据没有这两项：每次写 400 到 800 字（以前写死的数），学我的改法开着。
                pointLength = optInt("pointLength", WorkAssist.POINT_LENGTH),
                learnEdits = optBoolean("learnEdits", true),
                // 旧数据没有作者样章：空着。有却损坏的（不是数组、哪一段缺 id 或正文）整份按读不出处理、另存原件，不悄悄丢掉几段。
                samples = if (!has("samples") || isNull("samples")) emptyList() else opt("samples").let { raw ->
                    require(raw is JSONArray) { "作者样章损坏" }
                    (0 until raw.length()).map { i ->
                        val e = raw.opt(i)
                        require(e is JSONObject) { "作者样章损坏" }
                        val id = e.opt("id")
                        val text = e.opt("text")
                        require(id is String && id.isNotBlank() && text is String) { "作者样章损坏" }
                        val from = if (!e.has("from") || e.isNull("from")) null else e.get("from").let {
                            require(it is String && (it.isEmpty() || ID.matches(it))) { "作者样章的来源章节损坏" }
                            it.ifEmpty { null }
                        }
                        AuthorSample(id, text, from)
                    }
                },
            )
        }

        private fun JSONObject.toWork(): Work {
            val vs = getJSONArray("volumes")
            return Work(
                id = getString("id"),
                title = getString("title"),
                author = optString("author"),
                synopsis = optString("synopsis"),
                createdAt = optLong("createdAt"),
                updatedAt = optLong("updatedAt"),
                previewBookId = optString("previewBookId").ifEmpty { null },
                volumes = (0 until vs.length()).map { i ->
                    val v = vs.getJSONObject(i)
                    val cs = v.getJSONArray("chapters")
                    Volume(v.getString("id"), v.getString("title"), (0 until cs.length()).map { j ->
                        val c = cs.getJSONObject(j)
                        val words = c.optInt("words")
                        // 旧数据没有状态：有字的算草稿，没字的算细纲。
                        val status = runCatching { ChapterStatus.valueOf(c.optString("status")) }.getOrNull()
                            ?: if (words > 0) ChapterStatus.DRAFT else ChapterStatus.OUTLINE
                        WorkChapter(c.getString("id"), c.getString("title"), words, c.optLong("updatedAt"), status)
                    })
                },
            )
        }
    }
}

/** 导出作品：TXT（网文平台常用的格式）、Markdown、EPUB。正文里的一行就是一段。 */
object WorkExport {

    private val sceneBreak = Regex("""^\s*([*＊\-—_·•]\s*){3,}$""")

    /** 正文里的段落：去掉首尾空白（含全角空格），空行不算。 */
    fun paragraphs(text: String): List<String> =
        text.lines().map { it.trim().trim('　').trim() }.filter { it.isNotEmpty() }

    /** 卷名要不要单独印出来：只有一卷且叫“正文”时不印。 */
    private fun Work.showVolumes() = volumes.size > 1 || volumes.singleOrNull()?.title != WorkStore.DEFAULT_VOLUME

    /** 去掉轻量 Markdown 的标记（**粗体**、*斜体*、行首的 #），给 TXT 用。 */
    private fun plain(line: String): String =
        line.replace(Regex("""\*\*(.+?)\*\*"""), "$1").replace(Regex("""(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?![*\w])"""), "$1")
            .replace(Regex("""^#{1,6}\s+"""), "")

    fun txt(work: Work, text: (WorkChapter) -> String): String = buildString {
        append(work.title).append('\n')
        if (work.author.isNotBlank()) append("作者：").append(work.author).append('\n')
        if (work.synopsis.isNotBlank()) append('\n').append("简介：\n").append(paragraphs(work.synopsis).joinToString("\n") { "　　$it" }).append('\n')
        val volumes = work.showVolumes()
        work.volumes.forEach { v ->
            if (volumes) append("\n\n").append(v.title).append('\n')
            v.chapters.forEach { c ->
                append("\n\n").append(c.title).append("\n\n")
                paragraphs(text(c)).forEach { p ->
                    if (sceneBreak.matches(p)) append("\n　　* * *\n") else append("　　").append(plain(p)).append('\n')
                }
            }
        }
    }

    fun markdown(work: Work, text: (WorkChapter) -> String): String = buildString {
        append("# ").append(work.title).append('\n')
        if (work.author.isNotBlank()) append("\n> 作者：").append(work.author).append('\n')
        if (work.synopsis.isNotBlank()) paragraphs(work.synopsis).forEach { append("\n> ").append(it).append('\n') }
        val volumes = work.showVolumes()
        work.volumes.forEach { v ->
            if (volumes) append("\n# ").append(v.title).append('\n')
            v.chapters.forEach { c ->
                append("\n## ").append(c.title).append('\n')
                paragraphs(text(c)).forEach { p -> append('\n').append(if (sceneBreak.matches(p)) "* * *" else p).append('\n') }
            }
        }
    }

    /**
     * EPUB 3（带 EPUB 2 的 NCX 目录，老阅读器也认）。[placeholders] 为真时空章也放一段说明——
     * 审稿时用，这样预览里的章和作品里的章一一对应；预览还在 OPF 里记下各章的 id（见 [previewChapterIds]）。
     */
    fun epub(work: Work, text: (WorkChapter) -> String, out: OutputStream, placeholders: Boolean = false, modified: Long = System.currentTimeMillis()) {
        val volumes = work.showVolumes()
        data class Page(val file: String, val title: String, val body: String, val volume: Volume?)
        val pages = mutableListOf<Page>()
        var n = 0
        work.volumes.forEachIndexed { vi, v ->
            if (volumes) pages += Page("v${vi + 1}.xhtml", v.title, "<h1>${esc(v.title)}</h1>", v)
            v.chapters.forEach { c ->
                n++
                pages += Page("c$n.xhtml", c.title, chapterBody(c.title, text(c), placeholders), null)
            }
        }
        val uid = "urn:uuid:${work.id}"
        val stamp = java.time.Instant.ofEpochMilli(modified).truncatedTo(java.time.temporal.ChronoUnit.SECONDS).toString()
        ZipOutputStream(out).use { zip ->
            // mimetype 必须是第一个、不压缩。
            val mime = "application/epub+zip".toByteArray()
            zip.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = mime.size.toLong()
                crc = CRC32().apply { update(mime) }.value
            })
            zip.write(mime)
            zip.closeEntry()
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
            put(
                "META-INF/container.xml",
                """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>
""",
            )
            put("OEBPS/style.css", "body{line-height:1.8;} h1,h2{text-align:center;} p{text-indent:2em;margin:0 0 .4em 0;} hr{border:none;text-align:center;margin:1em 0;} hr:after{content:'* * *';}\n")
            pages.forEach { p ->
                put(
                    "OEBPS/${p.file}",
                    """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh-CN"><head><meta charset="UTF-8"/><title>${esc(p.title)}</title><link rel="stylesheet" type="text/css" href="style.css"/></head>
<body>
${p.body}</body></html>
""",
                )
            }
            // 目录：分卷时卷下套章。
            val nav = StringBuilder()
            val ncx = StringBuilder()
            var order = 0
            var openVolume = false
            pages.forEach { p ->
                if (p.volume != null) {
                    if (openVolume) {
                        nav.append("</ol></li>\n")
                        ncx.append("</navPoint>\n")
                    }
                    order++
                    nav.append("<li><a href=\"${p.file}\">${esc(p.title)}</a><ol>\n")
                    ncx.append("<navPoint id=\"n$order\" playOrder=\"$order\"><navLabel><text>${esc(p.title)}</text></navLabel><content src=\"${p.file}\"/>\n")
                    openVolume = true
                } else {
                    order++
                    nav.append("<li><a href=\"${p.file}\">${esc(p.title)}</a></li>\n")
                    ncx.append("<navPoint id=\"n$order\" playOrder=\"$order\"><navLabel><text>${esc(p.title)}</text></navLabel><content src=\"${p.file}\"/></navPoint>\n")
                }
            }
            if (openVolume) {
                nav.append("</ol></li>\n")
                ncx.append("</navPoint>\n")
            }
            put(
                "OEBPS/nav.xhtml",
                """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh-CN"><head><meta charset="UTF-8"/><title>目录</title></head>
<body><nav epub:type="toc" id="toc"><h1>目录</h1><ol>
$nav</ol></nav></body></html>
""",
            )
            put(
                "OEBPS/toc.ncx",
                """<?xml version="1.0" encoding="UTF-8"?>
<ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head><meta name="dtb:uid" content="$uid"/></head>
<docTitle><text>${esc(work.title)}</text></docTitle><navMap>
$ncx</navMap></ncx>
""",
            )
            val manifest = pages.joinToString("\n") { "<item id=\"${it.file.substringBefore('.')}\" href=\"${it.file}\" media-type=\"application/xhtml+xml\"/>" }
            val spine = pages.joinToString("\n") { "<itemref idref=\"${it.file.substringBefore('.')}\"/>" }
            val meta = buildString {
                append("<dc:identifier id=\"uid\">$uid</dc:identifier>\n")
                append("<dc:title>${esc(work.title)}</dc:title>\n")
                append("<dc:language>zh-CN</dc:language>\n")
                if (work.author.isNotBlank()) append("<dc:creator>${esc(work.author)}</dc:creator>\n")
                if (work.synopsis.isNotBlank()) append("<dc:description>${esc(work.synopsis)}</dc:description>\n")
                append("<meta property=\"dcterms:modified\">$stamp</meta>\n")
                val ids = work.chapters.map { it.id }
                if (placeholders && ids.none { id -> id.isEmpty() || id.any { it.isWhitespace() } }) {
                    append("<meta name=\"$PREVIEW_CHAPTERS\" content=\"${esc(ids.joinToString(" "))}\"/>\n")
                }
            }
            put(
                "OEBPS/content.opf",
                """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="uid" xml:lang="zh-CN">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
$meta</metadata>
<manifest>
<item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
<item id="css" href="style.css" media-type="text/css"/>
$manifest
</manifest>
<spine toc="ncx">
$spine
</spine>
</package>
""",
            )
        }
    }

    /** 一章在 EPUB 里的正文（章名在最前面）。 */
    private fun chapterBody(title: String, text: String, placeholders: Boolean): String {
        val paras = paragraphs(text)
        val body = StringBuilder("<h2>").append(esc(title)).append("</h2>\n")
        if (paras.isEmpty() && placeholders) body.append("<p>（这一章还没有内容）</p>\n")
        paras.forEach { p -> body.append(if (sceneBreak.matches(p)) "<hr/>" else "<p>${inline(p)}</p>").append('\n') }
        return body.toString()
    }

    /**
     * 正文 [text] 在审稿用的预览书里读出来是哪几块：和生成 EPUB 再打开一样。审稿改了一句，阅读页只换掉这一章，
     * 不用整本重新生成、重新打开。
     */
    fun previewBlocks(title: String, text: String): List<Block> =
        EpubParser.chapterOf(title, HtmlText.toBlocks(chapterBody(title, text, placeholders = true))).blocks

    private const val PREVIEW_CHAPTERS = "lingyue:chapters"

    /**
     * 审稿用的预览书的 EPUB 里记的各章 id，按书里的顺序；不是预览、旧版生成的预览或读不出时为空。
     * 挪章后再预览，靠它把书架上那本书的阅读进度换到同一章（见 [previewChapterMoves]）。
     */
    fun previewChapterIds(file: File): List<String>? = runCatching {
        java.util.zip.ZipFile(file).use { zip ->
            val opf = zip.getEntry("OEBPS/content.opf")?.let { e -> zip.getInputStream(e).use { it.readBytes().decodeToString() } } ?: return null
            val tag = Regex("""<meta\b[^>]*\bname="${Regex.escape(PREVIEW_CHAPTERS)}"[^>]*>""").find(opf)?.value ?: return null
            val content = Regex("""\bcontent="([^"]*)"""").find(tag)?.groupValues?.get(1) ?: return null
            content.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&").split(' ').filter { it.isNotEmpty() }
        }
    }.getOrNull()

    private fun esc(s: String): String = buildString {
        s.forEach { ch ->
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                // XML 不许的控制字符直接丢掉，不然整本 EPUB 打不开。
                else -> if (ch == '\t' || ch == '\n' || ch == '\r' || ch >= ' ') append(ch)
            }
        }
    }

    /** 段内的轻量 Markdown：**粗体**、*斜体*；行首的 # 当小标题去掉。 */
    private fun inline(line: String): String =
        esc(line.replace(Regex("""^#{1,6}\s+"""), ""))
            .replace(Regex("""\*\*(.+?)\*\*"""), "<b>$1</b>")
            .replace(Regex("""(?<![*\w])\*(?!\s)(.+?)(?<!\s)\*(?![*\w])"""), "<i>$1</i>")
}
