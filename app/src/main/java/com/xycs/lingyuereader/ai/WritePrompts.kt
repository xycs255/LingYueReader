package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.BeatTask
import com.xycs.lingyuereader.data.Beats
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.DigestJob
import com.xycs.lingyuereader.data.ForeshadowMoves
import com.xycs.lingyuereader.data.StoryDigests
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.ChapterWritingTask
import com.xycs.lingyuereader.data.ChapterRefs
import com.xycs.lingyuereader.data.ChapterTitles
import com.xycs.lingyuereader.data.LEDGER_ASPECTS
import com.xycs.lingyuereader.data.KnowStance
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOrigin
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.ProseBudget
import com.xycs.lingyuereader.data.ProseLengths
import com.xycs.lingyuereader.data.QuoteMatch
import com.xycs.lingyuereader.data.StyleExample
import com.xycs.lingyuereader.data.SyncGroup
import com.xycs.lingyuereader.data.SyncItem
import com.xycs.lingyuereader.data.SyncPlace
import com.xycs.lingyuereader.data.ToneIssue
import com.xycs.lingyuereader.data.ToneKind
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WordCount
import com.xycs.lingyuereader.data.beats
import org.json.JSONArray
import org.json.JSONObject

/** 改一段文字的几种做法。[instruction] 是发给模型的要求。 */
enum class WriteAction(val label: String, val instruction: String) {
    POLISH("润色", "润色这段文字：让句子更通顺、用词更准确、节奏更好，改掉啰嗦和重复。不改变意思、情节和人称，保留作者的口吻和风格，能不改的地方就不改。"),
    EXPAND("扩写", "扩写这段：补充动作、神态、环境和心理细节，篇幅扩到原来的一倍半到两倍。不添加新的情节转折，不改变人物性格。"),
    CONDENSE("缩写", "精简这段：删去重复、拖沓和可有可无的话，篇幅减到原来的一半到三分之二，保留关键情节和对话。"),
    CONTINUE("续写", "接着上文往下写大约 300 字。顺着已有的情节和人物性格，不要跳到大结局，不要另起炉灶，也不要重复上文。只写续写的部分。"),
    CUSTOM("按要求改", ""),
}

/** 灵感面板里的几种问法。 */
enum class IdeaKind(val label: String) {
    NEXT("接下来怎么写"),
    DETAIL("细节和描写"),
    NAMES("起名"),
    STUCK("卡文了"),
    ASK("随便问"),
}

/** 写作建议找出的一处问题：在哪段（段落原文）、哪几个字、改成什么、为什么。 */
data class WriteIssue(
    val paragraph: String,
    val wrong: String,
    val right: String,
    val reason: String,
    /** 哪类建议（[SuggestKind] 的名字）。 */
    val kind: String = SuggestKind.TYPO.name,
    /** 依据：出自设定包哪份文档、哪一节（AI 写的，可能为空）。 */
    val source: String = "",
)

/**
 * 写作建议的几类：[realtime] 的几类作者可以分别开关，停笔时自动查；
 * [CLICHE] 是作者点“去 AI 腔”才查的，结果和写作建议一样一条条改或忽略，不在设置里开关。
 * [CANON]（查设定）以前交给三道审稿的事实关（审读已删），不再能选、也不再要 AI 查；留着这一类，是为了以前的建议、
 * 旧设置里存着它时照常显示（颜色、划线）而不报错。
 */
enum class SuggestKind(val label: String, val ask: String, val realtime: Boolean = true) {
    TYPO("错字", "错别字、用错的词、漏字多字、标点误用、明显的病句"),
    CANON("设定", "和设定包冲突的：人数、生死、日期、地点、官职、称呼、物件；人物知道了按察觉表这时还不该知道的事；提前写出后面才发生的事", realtime = false),
    STYLE("规范", "违反作者写作约定、写作规范的：禁用词、对白写法、旁白腔、篇幅节奏这类明写了的规矩（只按作者写明的规矩，不按你自己的口味）"),
    VOICE("口吻", "人物说话不像他：和设定包里这个人的身份、称谓、说话方式不符"),
    CLICHE("AI 腔", "套话、神态模板、替读者解释和点题的句子", realtime = false),
    ;

    companion object {
        fun of(name: String): SuggestKind = entries.firstOrNull { it.name == name } ?: TYPO
    }
}

/** 在编辑器里让 AI 在光标处写（“AI 写”面板）：写多少。 */
enum class InlineMode(val label: String) {
    SCENE("写下一场"),
    TO_END("写到本章结尾"),
    WORDS("写 500 字左右"),
    CUSTOM("按要求写…"),
    /** 写细纲卡里的某一拍：“AI 写”面板上面列的节拍，或智能推荐的“写第 N 拍”。 */
    BEAT("写这一拍…"),
}

/**
 * 一拍出几个版本时的方向：同样的资料、节拍、细纲和写法要求，各按一个方向写一版，作者挑。
 * [rule] 写进提示词，放在节拍、模式要求之后、写法要求之前。
 */
enum class WriteDirection(val label: String, val rule: String) {
    CONFLICT("冲突升级", "让这一段里的矛盾更尖锐：人物更主动地顶上去，把话说重、把事做绝一点，冲突在这一段里往上走一级。"),
    RESTRAIN("按下不发", "写得克制：情绪和信息压着不说破，用动作、细节和留白让读者自己读出来，不替人物把心里话说出来。"),
    SURPRISE("意外插入", "插入一个合理的小意外（一个人、一件东西或一个消息），改变这一段的走向；意外要在细纲卡的事实边界之内，不提前写后面的事。"),
}

/** 写一次正文写多少：任务卡按它写“写到哪里停”。 */
enum class ProseScope {
    /** 细纲卡里的某一拍（逐拍写、编辑器里写这一拍）。 */
    BEAT,
    /** 整章（没有节拍时写整章草稿）。 */
    CHAPTER,
    /** 写到本章结尾（编辑器里写到本章结尾、草稿接着写完）。 */
    TO_END,
    SCENE,
    WORDS,
    CUSTOM,
    /** 项目包流程里按审读意见修订整章。 */
    REVISE,
}

/**
 * 写一次正文的任务，[WritePrompts.taskCard] 照它出任务卡。[beat]：[ProseScope.BEAT] 时是这次写第几拍，
 * [ProseScope.TO_END] 时是从第几拍写起（前面的算已写，空是看细纲卡里勾的）。[length] 是这一次唯一的篇幅（算好的，
 * 比如“约 800 字”），空的不写。[opening] 为真时从本章开头写，[previous] 为真时前面给了上一章结尾，
 * [after] 为真时光标后面还有已写的；[previousHook] 是上一章的章末钩子；[handoff] 为真时前面给了上一章的交接卡。
 */
data class ProseTask(
    val chapter: Int?,
    val title: String,
    val card: ChapterCard,
    val scope: ProseScope,
    /** 写哪一拍（[ProseScope.BEAT]）或从哪一拍接（[ProseScope.TO_END]）；写到本章结尾时拍数加一表示各拍都写了。 */
    val beat: Int? = null,
    val length: String = "",
    val opening: Boolean = false,
    val previous: Boolean = false,
    val after: Boolean = false,
    val previousHook: String = "",
    val instruction: String = "",
    val direction: WriteDirection? = null,
    /** 这一章可以埋的伏笔（[com.xycs.lingyuereader.data.ChapterBrief.seeds]）：只点到为止。 */
    val seeds: List<String> = emptyList(),
    val handoff: Boolean = false,
    /** 不可违背的（[com.xycs.lingyuereader.data.ChapterBrief.hardFacts]：故事账本到上一章为止的位置、身体、身份、持有、还不知道的事），列在任务卡最后。 */
    val hard: List<String> = emptyList(),
)

/** 设定集里 AI 从正文整理出的一条：[existing] 为真时是更新已有的条目。 */
data class BibleProposal(val name: String, val text: String, val existing: Boolean)

/**
 * 写作助手发给模型的话。原则：保留作者的文风，不擅自改情节；改稿类只输出结果。
 * 写正文（编辑器里写、逐拍写）的请求以任务卡收尾（[taskCard]），前面紧挨着写法要求（[proseTail]）；
 * 改稿类的请求最后接上写法要求（[voiceTail]：文风、范例、采纳过的改法、去 AI 腔、黑名单）。
 */
object WritePrompts {
    /** 改稿时带上前文多少字、后文多少字。 */
    const val BEFORE_CHARS = 1_500
    const val AFTER_CHARS = 300
    /** 整章点评最多发多少字。 */
    const val CHAPTER_CHARS = 14_000

    /** 能查设定包时加在系统提示后面：要用就查，别凭印象编；查完直接作答。 */
    const val TOOL_GUIDE = "设定包里没整份给出的内容（某一章正文、细纲原文、某个人物、某个数字、谁什么时候知道了什么），" +
        "拿不准就先用工具查，不要凭印象编。查够了就直接作答：回答里不要复述查到的资料，也不要说你查了什么。"

    /**
     * [pack] 是拼好的设定包（见 [com.xycs.lingyuereader.data.PackContext]），为空时不带设定。
     * 文风范例、作者采纳过和没采纳的改法不在这里：生成正文时放在请求的最后（[voiceTail]），离“请写”近才管用。
     */
    fun system(title: String, assist: WorkAssist, pack: String? = null, writer: Boolean = false): String = buildString {
        if (writer) {
            // 写正文：是一起写书的人，不是审稿的。“编辑助手”会把模型往说明、核对的口气上推。
            append("你是和作者一起写这部小说")
            if (title.isNotBlank()) append("《").append(title).append("》")
            append("的合写搭档，负责先写出好看的初稿，作者再改。\n")
            append("- 用简体中文。照作者定下的人物、设定、人称和用词习惯写，不擅自改情节和人物设定。\n")
            append("- 只输出正文本身：不要解释，不要加标题、引号、序号或“好的”之类的话，不用 Markdown。\n")
        } else {
            append("你是写作软件“灵阅”里的编辑助手，在帮作者写长篇小说")
            if (title.isNotBlank()) append("《").append(title).append("》")
            append("。\n")
            append("- 用简体中文。尊重作者：保留作者的文风、人称、时态和用词习惯，不擅自改变情节和人物设定，不说教。\n")
            append("- 要你改写或续写时，只输出正文本身：不要解释，不要加标题、引号、序号或“修改后：”之类的话，不用 Markdown。\n")
        }
        append("- 一行就是一段，段与段之间换行，不要空行，段首不要空格。\n")
        // 写正文时文风要求在请求最后（[proseTail]），这里不重复。
        if (assist.style.isNotBlank() && !writer) append("\n作者对文风的要求（最优先，和下面的设定资料冲突时以这里为准）：").append(assist.style.trim()).append('\n')
        if (!pack.isNullOrBlank()) append("\n").append(pack).append("\n写的内容不要和这些设定矛盾。\n")
    }

    /**
     * 审读用的系统提示（AI 腔审读的开头；以前事实关、写法关、本稿审读也用）：独立审读员，不站在“帮作者写”的一边——
     * 自认是合写的人审自己人的稿子容易手软；也不讲“保留作者的文风”（那是改稿的规矩）。没有问题返回空数组是正常结果。
     * [pack] 同 [system]。
     */
    fun reviewerSystem(title: String, assist: WorkAssist, pack: String? = null): String = buildString {
        append("你是独立审读员，审一份长篇小说")
        if (title.isNotBlank()) append("《").append(title).append("》")
        append("的章节稿，不关心稿件出自谁手。\n")
        append("- 用简体中文。只依据给出的资料和作者定的规范挑问题，不用你自己的口味，不替作者重写，不说教。\n")
        append("- 只列核得上的问题：原句照正文一字不差地摘，资料不足、拿不准的不当成错误。没有问题返回空数组是正常结果，不用凑。\n")
        if (assist.style.isNotBlank()) append("\n作者定的文风要求（审写法时当作规范之一）：").append(assist.style.trim()).append('\n')
        if (!pack.isNullOrBlank()) append("\n").append(pack).append("\n核对时以这些资料为准。\n")
    }

    /**
     * 改稿（润色、扩写这类）和去 AI 腔时带的写法要求（作品开了“查 AI 腔”时带）。写正文用的是 [VOICE_RULES]：
     * 这几条压情绪，改一段时求稳还行，写正文会把人物写成木头。
     */
    val EDIT_RULES = listOf(
        "人物的反应用动作、对白和具体细节写出来，不写“嘴角勾起”“眼中闪过一丝”“瞳孔骤缩”这类神态套话。",
        "不替读者解释人物心理和言外之意；段尾不总结、不点题、不升华，不写“他知道，……”“或许这就是……”。",
        "少用“仿佛、宛如、一丝、一抹、不禁、莫名”；比喻一章不超过两三处，要贴合人物的身份和眼界。",
        "对白要像人说话：短句、口语，可以答半句、打岔，不用书面语和成语堆砌。",
        "不用排比收尾，不写“这一刻……”式的抒情句，不写“空气仿佛凝固”“死一般的寂静”这类氛围套话。",
        "句子长短交错，不要每段都是“动作＋神态＋心理”三件套。",
        "能删的形容词、副词就删：写一个准确的细节，不写三个泛泛的。",
    )

    /** 写法要求的标题：测试、发送内容里认它。 */
    const val VOICE_HEADER = "【写法要求】（落笔时照这些写，和上面的事实、细纲不冲突）"

    /**
     * 改稿的写法要求：接在改稿请求的最末尾，什么都没有时是空串。依次是：
     * 1. 作者对文风的要求 [WorkAssist.style]（系统提示里那份也留着，这里再说一遍）；
     * 2. 文风范例 [samples]（[com.xycs.lingyuereader.data.StyleSamples.render] 的结果，可空）；
     * 3. [examples] 为真时，作者以前采纳过的修改、没采纳的改法（续写这类没有原文可比的传假）；
     * 4. [WorkAssist.aiCliche] 开着时，去 AI 腔的写法要求（[EDIT_RULES]）；
     * 5. 我的黑名单 [WorkAssist.banned]：一个都不要用。
     *
     * 用在润色扩写这类改稿和去 AI 腔；写正文（编辑器里写、逐拍写）用 [proseTail]，
     * 审稿、拟细纲、摘要、整理、写作建议、挑错都不用。
     */
    fun voiceTail(assist: WorkAssist, samples: String?, examples: Boolean = true): String = buildString {
        if (assist.style.isNotBlank()) append("作者对文风的要求：").append(assist.style.trim()).append("\n\n")
        if (!samples.isNullOrBlank()) append(samples.trim()).append("\n\n")
        if (examples) append(examples(assist))
        if (assist.aiCliche) {
            append("去掉 AI 腔：\n")
            EDIT_RULES.forEach { append("- ").append(it).append('\n') }
            append('\n')
        }
        if (assist.banned.isNotEmpty()) append("下面这些说法一个都不要用：").append(assist.banned.joinToString("、") { "「$it」" }).append('\n')
        append(learned(assist))
    }.trim().let { if (it.isEmpty()) it else "$VOICE_HEADER\n$it" }

    /** 学到的规则那一节的标题：测试、发送内容里认它。 */
    const val LEARNED_HEADER = "作者改稿里学到的（作者反复这样改过，照着写）："

    /**
     * 从改稿学到的写法规则（[WorkAssist.learned] 最近 [WorkAssist.PROMPT_LEARNED] 条）：接在写法要求后面；没有为空。
     * 写正文（[proseTail]）和改稿（[voiceTail]）带，审稿、拟细纲、整理不带。
     */
    private fun learned(assist: WorkAssist): String = assist.learned.takeLast(WorkAssist.PROMPT_LEARNED).let { list ->
        if (list.isEmpty()) "" else buildString {
            append('\n').append(LEARNED_HEADER).append('\n')
            list.forEach { append("- ").append(it.trim()).append('\n') }
        }
    }

    /** 作者以前采纳过的修改、没采纳的改法（最近几条，太长的不要），各一段；都没有为空。 */
    private fun examples(assist: WorkAssist): String = buildString {
        val picked = assist.accepted.filter { it.before.length <= 200 && it.after.length <= 260 }.takeLast(3)
        if (picked.isNotEmpty()) {
            append("作者以前采纳过的修改（照这个分寸来改）：\n")
            picked.forEach { e -> append("原文：").append(e.before).append("\n改为：").append(e.after).append('\n') }
            append('\n')
        }
        val declined = assist.declined.filter { it.before.length <= 200 && it.after.length <= 260 }.takeLast(2)
        if (declined.isNotEmpty()) {
            append("作者没有采纳的改法（不要这样改）：\n")
            declined.forEach { e -> append("原文：").append(e.before).append("\n没采纳的改法：").append(e.after).append('\n') }
            append('\n')
        }
    }

    /** 请求最后接上写法要求 [voice]（空的不接）。 */
    fun withVoice(prompt: String, voice: String): String = if (voice.isBlank()) prompt else prompt.trimEnd() + "\n\n" + voice.trim()

    // ---------- 写正文（编辑器里写、逐拍写） ----------
    //
    // 一次写正文的请求：系统提示是“合写搭档”的身份、作者的说明和写作规范、本章用得上的资料（[proseSystem]）；
    // 请求里依次是前文（上一章结尾、已写的部分或光标前后）、范本的要求、写法要求（[proseTail]：口味、文风范例、
    // 写法要求和黑名单），最后一段永远是任务卡（[taskCard]）：这次写什么、写到哪里停、写多少，只在这里说一次。

    /** 任务卡的标题：测试、找位置用。 */
    const val CARD_HEADER = "【这次要写的】"

    /** 写正文时写法要求的标题（改稿用 [VOICE_HEADER]）。 */
    const val PROSE_HEADER = "【写法要求】"

    /** 口味那一行的开头。 */
    const val FLAVOR_HEADER = "这部书的口味："

    /** 上一章结尾最多、最少带多少字。 */
    const val ENDING_MAX = 1_500
    const val ENDING_MIN = 800

    /** 写本章开头的请求里，上一章交接卡那一节的标题（接在上一章结尾后面）。 */
    const val HANDOFF_HEADER = "上一章交接："

    /** 任务卡里接上一章的那一句：从本章开头写、前面给了上一章结尾或交接卡时才有。 */
    const val CONTINUITY = "开头先接住上一章的场面和情绪，再往下走；悬念可以先放着，但不能当没发生过。"

    /**
     * 上一章结尾：只留最后 [max] 字，从完整的一段（找不到就从完整的一句）起，至少留 [min] 字。
     * 要接上的只是最后两三段，整章给出去只会离指令更远。
     */
    fun ending(text: String, max: Int = ENDING_MAX, min: Int = ENDING_MIN): String {
        val t = text.trim()
        if (t.length <= max) return t
        val window = t.takeLast(max)
        val room = window.length - min
        val paragraph = window.indexOf('\n')
        if (paragraph in 0 until room) return window.substring(paragraph + 1).trim()
        val end = window.indexOfFirst { it in SENTENCE_END }
        if (end in 0 until room) {
            var j = end + 1
            while (j < window.length && (window[j] in SENTENCE_END || window[j] in "”」』")) j++
            if (j <= room) return window.substring(j).trim()
        }
        return window.trim()
    }

    private const val SENTENCE_END = "。！？!?…"

    /** 章名里的“第3章”去掉，只留名字（任务卡里章号另写）。只有章号时原样。 */
    private fun chapterName(title: String): String =
        title.replace(Regex("^\\s*第[0-9０-９零〇一二两三四五六七八九十百千]+章[\\s:：、.．]*"), "").trim().ifEmpty { title.trim() }

    /** 卡片里的一项写成一行。 */
    private fun line(text: String): String = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    /** 这一拍的篇幅（细纲卡里写了就照它，没写按全章平均分）：区间加上限，见 [ProseBudget.card]；分不出为空。 */
    fun beatLength(beat: BeatTask): String = beatBudget(beat)?.card("这一拍的事").orEmpty()

    /** 这一拍的篇幅；分不出为空。 */
    fun beatBudget(beat: BeatTask): ProseBudget? = beat.length?.let { ProseBudget.of(it) }

    /**
     * 全章篇幅：读得出字数的写成区间加上限（区间就用作者的区间），读不出但写了数字的照写，没有数字（“依本章细纲……”）为空。
     */
    fun chapterLength(length: String): String =
        ProseBudget.parse(length)?.card("这一章的事") ?: length.trim().takeIf { t -> t.any { it.isDigit() } }.orEmpty()

    /** 写到本章结尾时还剩多少字：全章篇幅（范围取中间）减去已写的，上限也减去已写的；算不出来、所剩无几为空。 */
    fun remaining(chapterLength: String, written: String): String =
        remainingBudget(chapterLength, written)?.card("剩下的事").orEmpty()

    fun remainingBudget(chapterLength: String, written: String): ProseBudget? =
        ProseBudget.parse(chapterLength)?.let { ProseBudget.remaining(it, WordCount.of(written)) }

    /** 编辑器里“写 500 字左右”的篇幅。 */
    val WORDS_BUDGET = ProseBudget.of(500)

    /**
     * 编辑器里“写下一场”：卡上不写数字（一场多长由场面定），只在本机按这个上限把关，写成大半章时在句末收住。
     */
    val SCENE_BUDGET = ProseBudget.of(1_500)

    /**
     * 本次写作任务卡：所有写正文的请求都以它收尾。用大白话写这一章是第几章、视角、全章节拍（标出已写、这次写哪一拍、
     * 哪几拍后面再写、在哪个钩子上收）、从哪里接、写到哪里停、篇幅（整个请求里唯一的篇幅数字）、本章必须成立的事。
     * 没有节拍时用细纲卡的事实、视角、钩子拼出同样的卡。
     */
    fun taskCard(t: ProseTask): String = buildString {
        val list = beats(t.card)
        val hook = line(t.card.hook)
        val n = t.beat?.takeIf { it in 1..list.size }
        val beatScope = t.scope == ProseScope.BEAT && n != null
        // 写到本章结尾、估计各拍都写了（[ProseTask.beat] 是拍数加一）：各拍全标已写，只把这一章收住，不重写最后一拍。
        val allWritten = t.scope == ProseScope.TO_END && list.isNotEmpty() && t.beat == list.size + 1
        append(CARD_HEADER).append('\n')
        append(t.chapter?.let { "第 $it 章" } ?: "这一章")
        chapterName(t.title).takeIf { it.isNotEmpty() }?.let { append("《").append(it).append("》") }
        if (t.card.pov.isNotBlank()) append("，视角：").append(line(t.card.pov))
        append('\n')
        if (t.opening && t.previousHook.isNotBlank()) append("上一章停在：").append(line(t.previousHook)).append('\n')
        val done: Set<Int> = when {
            allWritten -> (1..list.size).toSet()
            beatScope || (t.scope == ProseScope.TO_END && n != null) -> (1 until n!!).toSet()
            t.scope == ProseScope.REVISE -> emptySet()
            else -> t.card.beatsDone.toSet()
        }
        val end = if (hook.isNotEmpty()) "本章结尾，停在钩子上：$hook" else "本章结尾"
        if (list.isNotEmpty()) {
            // 写到本章结尾、又不知道写到哪一拍了：让模型从上文停下的地方接，别从第一拍重写。
            append(when {
                allWritten -> "全章节拍（各拍都写了）：\n"
                t.scope == ProseScope.TO_END && done.isEmpty() && !t.opening -> "全章节拍（从上文停下的地方接着写，没写到的拍都要写到）：\n"
                else -> "全章节拍：\n"
            })
            list.forEach { b ->
                append("  ").append(b.index).append(". ").append(line(b.text))
                val last = b.index == list.size
                when {
                    beatScope && b.index == n -> append("  ← 这次写这一拍").append(if (last) "（$end）" else "")
                    b.index in done -> append("（已写）")
                    beatScope && b.index > n!! -> append(if (last) "（后面再写；$end）" else "（后面再写，这次别写到）")
                    last -> append("（").append(end).append("）")
                }
                append('\n')
            }
        } else if (hook.isNotEmpty() && t.scope in setOf(ProseScope.CHAPTER, ProseScope.TO_END, ProseScope.REVISE)) {
            append("章末停在：").append(hook).append('\n')
        }
        append("从哪里接：").append(
            when {
                t.scope == ProseScope.REVISE -> "在上面这一版稿子上改"
                t.opening && t.previous -> "本章开头，紧接上一章结尾（见前面）"
                t.opening -> "本章开头"
                t.after -> "紧接光标前最后一句；光标后面已经写了的（见前面）要能接上"
                else -> "紧接上文最后一句（上文见前面）"
            },
        ).append('\n')
        if (t.opening && (t.previous || t.handoff) && t.scope != ProseScope.REVISE) append(CONTINUITY).append('\n')
        val atHook = if (hook.isNotEmpty()) "，停在章末钩子上" else ""
        append("写到哪里停：").append(
            when (t.scope) {
                ProseScope.BEAT -> when {
                    !beatScope -> "写完这一段就停"
                    n!! < list.size -> "这次只写第 $n 拍，写完它的事就停，别开始第 ${n + 1} 拍"
                    hook.isNotEmpty() -> "这次只写第 $n 拍，它是本章最后一拍，写完停在章末钩子上"
                    else -> "这次只写第 $n 拍，它是本章最后一拍，写完本章就结束"
                }
                ProseScope.CHAPTER -> "写完整章$atHook"
                ProseScope.TO_END -> when {
                    allWritten -> "各拍都写了，别再重写哪一拍；把这一章收住$atHook"
                    list.isNotEmpty() -> "把剩下的各拍都写完$atHook"
                    else -> "把这一章写完$atHook"
                }
                ProseScope.SCENE -> "写完眼下这一场就停，停在场面自然收住的地方"
                ProseScope.WORDS -> "写够篇幅，在一句话说完的地方停"
                ProseScope.CUSTOM -> "照作者这次的要求写，写完就停"
                ProseScope.REVISE -> "改完整章，交出修订后的完整正文"
            },
        ).append('\n')
        if (t.length.isNotBlank()) append("篇幅：").append(t.length.trim()).append('\n')
        if (t.instruction.isNotBlank()) append("作者这次的要求：").append(line(t.instruction)).append('\n')
        t.direction?.let { append(directionRule(it)).append('\n') }
        val facts = line(ProseLengths.strip(t.card.facts))
        if (facts.isNotEmpty()) {
            append("本章必须成立的事：").append(facts)
            if (beatScope && list.size > 1) append("（分在各拍里写，这次只写第 $n 拍的部分）")
            append('\n')
        }
        // 本章改变了什么：写正文时要用场面写出来的变化（细纲卡新加的一栏，空着不写）。
        if (t.card.change.isNotBlank()) append(CHANGE_HEAD).append(line(t.card.change)).append('\n')
        if (t.card.moves.isNotEmpty() && t.scope != ProseScope.REVISE) {
            append(MOVES_HEAD).append('\n')
            t.card.moves.forEach { append("- ").append(line(it.line())).append('\n') }
        }
        if (t.card.boundary.isNotBlank()) append("这一章不写到：").append(line(t.card.boundary)).append('\n')
        if (t.card.countdown.isNotBlank()) append("时间：").append(line(t.card.countdown)).append('\n')
        // 后面的剧情只用来铺垫：能埋就埋一笔，但不能写到它发生。
        if (t.seeds.isNotEmpty() && t.scope != ProseScope.REVISE) {
            append(SEEDS_HEAD).append('\n')
            t.seeds.forEach { append("- ").append(line(it)).append("（只点到为止）\n") }
        }
        if (facts.isNotEmpty()) append("这些事要写出来，但写成场面和对话，不要列清单式交代。")
        // 账本里写定了的硬事实放在最后，紧挨着要写的这一次：写岔了就是前后矛盾。
        if (t.hard.isNotEmpty()) {
            append('\n').append(HARD_HEAD).append('\n')
            t.hard.forEach { append("- ").append(line(it)).append('\n') }
        }
    }.trim()

    /** 任务卡最后“不可违背”一节的开头。 */
    const val HARD_HEAD = "不可违背（故事账本，到上一章为止）："

    /** 任务卡里“本章改变了什么”那一行的开头。 */
    const val CHANGE_HEAD = "这一章过后要变的（人物关系、处境、知道的事，用场面写出来，别靠旁白交代）："

    /** 任务卡里“伏笔动作”一节的开头：埋只留细节，推进要有新东西，回收要说破，暂缓的只能轻轻带过。 */
    const val MOVES_HEAD = "这一章对伏笔做的事（埋：留个细节就行；推进：给出新线索或新变化；回收：写出答案；暂缓：只轻轻带过，别推进）："

    /** 任务卡里“可以埋的伏笔”一节的开头，顺带一句铺垫的规矩。 */
    const val SEEDS_HEAD = "这一章可以埋的伏笔（后面的事只用来铺垫：留个细节或疑点就行，别收、别说破、别让人物提前知道）："

    /** 写正文时后文的用法：工具能查到后面的细纲、结局，只能拿来铺垫。 */
    const val FORESHADOW_RULE = "后面的剧情只用来埋伏笔、做铺垫：可以留细节、留疑点，点到为止；不能让人物提前知道，不能说破，不能写出后面才发生的事。"


    /** 一拍出几个版本时这一版的方向（写进任务卡）：方向只管这一版怎么写，写什么、写到哪里照卡上的。 */
    fun directionRule(direction: WriteDirection): String = "【这一版的方向：${direction.label}】${direction.rule}"

    /** 拼一次写正文的请求：前文、范本的要求、写法要求、任务卡（最后），空的不拼。 */
    private fun prose(head: String, reference: String, voice: String, card: String): String =
        listOf(head, reference, voice, card).map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")

    /**
     * 上一章交接卡写成请求里的一节：[previousHook] 是任务卡里已经写了的上一章钩子，交接卡的钩子和它一样时不再重复。
     * 卡是空的为空。
     */
    fun handoffSection(card: ChapterHandoff?, previousHook: String = ""): String {
        val lines = card?.lines(withHook = card.hook.isNotBlank() && card.hook.trim() != previousHook.trim()).orEmpty()
        return if (lines.isEmpty()) "" else HANDOFF_HEADER + "\n" + lines.joinToString("\n") { "- $it" }
    }

    /**
     * 请 AI 整理上一章的交接卡：只给最后约 [Handoffs.AI_CHARS] 字（[ending] 截的）和细纲卡的章末钩子 [hook]，[names] 是认得的人名
     * （帮模型别把称呼认错，可空）。只要 JSON，按 [Handoffs.parse] 读。求稳：不带温度、能关思考的模型关掉思考。
     */
    fun handoff(title: String, text: String, hook: String, names: List<String> = emptyList()): String = buildString {
        if (title.isNotBlank()) append("章节：").append(title.trim()).append('\n')
        append("这一章的最后一部分：\n").append(ending(text, Handoffs.AI_CHARS, Handoffs.AI_CHARS / 2)).append("\n\n")
        if (hook.isNotBlank()) append("细纲卡里本章的章末钩子：").append(line(hook)).append('\n')
        if (names.isNotEmpty()) append("书里的人名：").append(names.take(40).joinToString("、")).append('\n')
        append("请整理这一章结尾时的状态，交给下一章接着写：\n")
        append("- scene：结尾时在哪、什么时间\n")
        append("- people：结尾时在场的人，各自在做什么（doing）、什么状态（state，比如受伤、情绪）\n")
        append("- mood：结尾的情绪基调，一句话\n")
        append("- open：没说完的话、没解决的悬念或冲突，最多 ${Handoffs.MAX_OPEN} 条，每条一句\n")
        append("- hook：章末停在哪个钩子上（细纲卡写了就照细纲卡）\n")
        append("只写正文里看得出来的；看不出来的留空字符串或空数组，不要编。\n")
        append("只输出 JSON：{\"scene\":\"\",\"people\":[{\"name\":\"\",\"doing\":\"\",\"state\":\"\"}],\"mood\":\"\",\"open\":[],\"hook\":\"\"}")
    }

    /**
     * 编辑器里从光标处接着写：[before] 是光标前的正文（不够长时前面接上一章结尾），[after] 是光标后面已经写了的。
     * [handoff] 是上一章交接卡那一节（[handoffSection]）：只在从本章开头写（[ProseTask.opening]）时带。
     */
    fun continueAt(before: String, after: String, task: ProseTask, voice: String = "", reference: String = "", handoff: String = ""): String {
        val withHandoff = task.opening && handoff.isNotBlank()
        val head = buildString {
            append("这一章写到光标处的正文：\n").append(before).append("\n【光标在这里】")
            if (withHandoff) append("\n\n").append(handoff.trim())
            if (after.isNotBlank()) append("\n\n光标后面已经写了（只作语境，不要重复它）：\n").append(after)
        }
        return prose(head, reference, voice, taskCard(task.copy(after = after.isNotBlank(), handoff = withHandoff)))
    }

    /**
     * 写正文的系统提示：合写搭档的身份，作者写给 AI 的说明（[author]，去掉了整章字数），作者的写作规范和检查规则
     * （[norms]，只放这一份），本章用得上的资料（[material]）。前面三样同一部作品每次一样，服务商能按相同开头缓存；
     * [material] 为空时就是那段稳定的开头。
     */
    fun proseSystem(title: String, assist: WorkAssist, author: String, norms: String, material: String): String = buildString {
        append(system(title, assist, writer = true).trim())
        if (author.isNotBlank()) append("\n\n【作者写给 AI 的说明】\n").append(author.trim())
        if (norms.isNotBlank()) append("\n\n【作者的写作规范】（照这个写；和后面的写法要求说得不一样时，以这里为准）\n").append(norms.trim())
        if (material.isNotBlank()) append("\n\n").append(material.trim())
    }

    /** 写正文时的查阅说明：一两句，需要核对时再查，查完直接写。 */
    fun proseToolGuide(catalog: List<String>): String = buildString {
        append("细节拿不准（人物、地名、前面写过的事）时再查：read_doc 读资料，search 搜关键词，read_chapter 读前面某一章的正文。")
        if (catalog.isNotEmpty()) append("能查的资料：").append(catalog.joinToString("") { "《$it》" }).append("。")
        append("查到的资料里可能有后面章节的细纲和结局：").append(FORESHADOW_RULE)
        append("查完直接写正文。")
    }

    /**
     * 写正文的一条写法要求：[text] 是要求；作者的规范里写了同类规矩时（[topic] 在作者规范里找得到）换成 [yielded]，
     * 空的就不发。作者自己写的规范优先：同一件事不给模型两个说法。
     */
    class VoiceRule(val text: String, val topic: Regex? = null, val yielded: String = "", val cue: Regex? = null, val cued: String = "")

    /** 写正文的写法要求：说“要什么”，短、具体、能照着做。和作者规范冲突时见 [VoiceRule]。 */
    val VOICE_RULES = listOf(
        VoiceRule(
            "人物有情绪、有心思：会急、会怕、会得意、会犹豫、会嘴硬。用心里想的、嘴上说的、手上做的一起写出来，可以直接写他在想什么。",
            Regex("心理|心里|内心|想法"),
            "人物有情绪、有心思：会急、会怕、会得意、会犹豫、会嘴硬。用嘴上说的、手上做的写出来，心里想的写多少照作者的规范。",
        ),
        VoiceRule("对话要像活人说话：有来有回，带着情绪和没说出口的意思；可以抢话、顶嘴、打岔、开玩笑。每个人的口气都不一样。"),
        VoiceRule("每一场都往前走：主角想要什么、碰上什么阻碍、做了什么、结果怎样，读者要看得明白。关键的信息一出现，就让读者明白它为什么要紧。"),
        // 穿越、重生的书才提“历史知识”：别的书提了，模型会以为要往这上面靠。
        VoiceRule(
            "主角要主动：会盘算，会拿自己知道的东西想办法，不光是看着事情发生。",
            cue = Regex("穿越|重生|穿书"),
            cued = "主角要主动：会盘算，会拿自己知道的东西想办法（穿越过来的就用上历史知识），不光是看着事情发生。",
        ),
        VoiceRule("节奏有快有慢：紧的地方短句快推，松的地方可以有闲笔和吐槽。", Regex("句子|长句|短句|句长"), "节奏有快有慢：紧的地方快推，松的地方可以有闲笔和吐槽。"),
        VoiceRule("叙述可以有态度：叙述者偶尔吐槽、玩个梗都行，但别打断正在进行的场面。", Regex("吐槽|玩梗|调侃")),
        VoiceRule("写具体的东西：具体的动作、物件、声音、气味，少用空泛的形容词。"),
    )

    /**
     * 按作者的规范 [norms] 挑出这次要发的写法要求：作者写了同类规矩的那条换成让步的说法，或者不发；
     * [context]（口味）或作者规范里有 [VoiceRule.cue] 的换成 [VoiceRule.cued]。
     */
    fun voiceRules(norms: String, context: String = ""): List<String> = VOICE_RULES.mapNotNull { r ->
        when {
            r.topic != null && r.topic.containsMatchIn(norms) -> r.yielded.ifEmpty { null }
            r.cue != null && r.cue.containsMatchIn(norms + "\n" + context) -> r.cued
            else -> r.text
        }
    }

    /**
     * 写正文的请求里接在任务卡前面的一段，依次是：这部书的口味（[WorkAssist.flavor]）、作者对文风的要求、文风范例 [samples]、
     * 作者采纳过和没采纳的改法、写法要求（[voiceRules]，按作者的规范 [norms] 让步）、去套话的一句（开着“查 AI 腔”时）和黑名单。
     */
    fun proseTail(assist: WorkAssist, samples: String?, norms: String = ""): String = buildString {
        if (assist.flavor.isNotBlank()) append(FLAVOR_HEADER).append(line(assist.flavor)).append("\n\n")
        if (assist.style.isNotBlank()) append("作者对文风的要求：").append(assist.style.trim()).append("\n\n")
        if (!samples.isNullOrBlank()) append(samples.trim()).append("\n\n")
        append(examples(assist))
        append(PROSE_HEADER).append('\n')
        voiceRules(norms + "\n" + assist.style, assist.flavor).forEach { append("- ").append(it).append('\n') }
        if (assist.aiCliche) append("- 避开“嘴角勾起”“眼中闪过”这类套话。\n")
        if (assist.banned.isNotEmpty()) append("- 下面这些说法一个都不要用：").append(assist.banned.joinToString("、") { "「$it」" }).append('\n')
        append(learned(assist))
    }.trim()


    /**
     * 细纲卡带给 AI：本章的事实边界，加上一章留下的钩子和承接边界。都空着时为空。
     * 细纲只管“发生了什么”，不管怎么写；写的内容不能和它冲突。
     */
    fun card(card: ChapterCard, previousTitle: String?, previous: ChapterCard?): String? = buildString {
        val lines = listOf(
            "本章事实与结果" to card.facts, "后文承接边界" to card.boundary, "视角人物" to card.pov,
            "倒计时" to card.countdown, "章末钩子" to card.hook, "推进的线" to card.threads,
            "本章改变了什么" to card.change, "伏笔动作" to ForeshadowMoves.format(card.moves).replace("\n", "；"),
        ).filter { it.second.isNotBlank() }
        if (lines.isNotEmpty()) {
            append("本章细纲卡（事实边界：写的内容不能和它冲突；场面怎么写可以自由发挥）：\n")
            lines.forEach { (k, v) -> append("- ").append(k).append("：").append(v.trim()).append('\n') }
        }
        if (previous != null && (previous.hook.isNotBlank() || previous.boundary.isNotBlank())) {
            append("上一章").append(previousTitle?.let { "「$it」" }.orEmpty()).append("留下的：\n")
            if (previous.hook.isNotBlank()) append("- 钩子：").append(previous.hook.trim()).append('\n')
            if (previous.boundary.isNotBlank()) append("- 承接边界：").append(previous.boundary.trim()).append('\n')
        }
    }.trim().ifEmpty { null }

    /**
     * 改一段：[target] 是要改的文字（续写时是光标前的上文），[before]、[after] 是它前后的原文。
     * [voice] 是写法要求（[voiceTail]），接在最后（改稿都要写出新句子：润色、扩写、缩写、按要求改、续写都带）。
     */
    fun edit(action: WriteAction, target: String, before: String, after: String, chapterTitle: String, instruction: String = "", voice: String = ""): String = withVoice(buildString {
        if (chapterTitle.isNotBlank()) append("章节：").append(chapterTitle).append('\n')
        if (action == WriteAction.CONTINUE) {
            append("上文：\n").append((before + target).takeLast(BEFORE_CHARS * 2)).append("\n\n")
            if (after.isNotBlank()) append("（光标后面还有：").append(after.take(AFTER_CHARS)).append("）\n\n")
            append(action.instruction)
            if (instruction.isNotBlank()) append("\n作者的要求：").append(instruction.trim())
            return@buildString
        }
        if (before.isNotBlank()) append("前文（只作语境，不要改）：\n").append(before.takeLast(BEFORE_CHARS)).append("\n\n")
        append("要改的文字：\n").append(target).append("\n\n")
        if (after.isNotBlank()) append("后文（只作语境，不要改）：\n").append(after.take(AFTER_CHARS)).append("\n\n")
        append(if (action == WriteAction.CUSTOM) "按作者的要求改这段文字：" + instruction.trim() else action.instruction)
        append("\n只输出改好的“要改的文字”这一部分。")
    }, voice)

    /**
     * 从改稿里学：[pairs] 是几对“AI 原段 → 作者改后”（改后是 [com.xycs.lingyuereader.data.EditLearning.DELETED] 的是整段删了），
     * 让 AI 归纳作者反复的改法，最多 5 条；[known] 是已经记下的（黑名单和学到的规则），不要重复。只要 JSON，
     * 按 [com.xycs.lingyuereader.data.EditLearning.parseAi] 读。求稳：不带温度、能关思考的模型关掉思考。
     */
    fun learnRules(pairs: List<Pair<String, String>>, known: List<String>): String = buildString {
        append("下面是 AI 写的小说段落和作者改过以后的样子，每对前面是编号：\n\n")
        pairs.forEachIndexed { i, (b, a) ->
            append(i + 1).append(". AI 原来写的：").append(b.trim()).append('\n')
            append("   作者改成：").append(a.trim()).append("\n\n")
        }
        if (known.isNotEmpty()) append("这些已经记下了，不要重复：").append(known.joinToString("；")).append("\n\n")
        append("请归纳作者反复的改法，写成以后写正文时照着做的规则，最多 5 条，宁缺毋滥：只写几对里都看得出来的，一对里偶然的不写。\n")
        append("每条二选一：kind 是 ban 时，text 是作者一再删掉的一个说法（原段里一字不差的两到二十个字）；")
        append("kind 是 rule 时，text 是一句写法要求（三十字以内，说怎么写，不要照抄正文）。p 是最能说明这条的那一对的编号。\n")
        append("只输出 JSON：{\"rules\":[{\"kind\":\"rule\",\"text\":\"\",\"p\":1}]}，看不出来就输出 {\"rules\":[]}。")
    }

    /** 灵感：[recent] 是写到这里的原文（本章已写的部分，前面接上一章的结尾）。 */
    fun idea(kind: IdeaKind, recent: String, chapterTitle: String, extra: String = ""): String = buildString {
        if (chapterTitle.isNotBlank()) append("正在写的章节：").append(chapterTitle).append('\n')
        append("写到这里的原文：\n").append(recent.ifBlank { "（这一章还没开始写）" }).append("\n\n")
        when (kind) {
            IdeaKind.NEXT -> append("给出接下来剧情的 3 个不同走向，每个两三句话，写清楚冲突在哪、能带来什么看点；再用一句话说你更推荐哪个、为什么。")
            IdeaKind.DETAIL -> append("针对最后一段场景，给出 5 条可以加进去的具体细节（动作、神态、环境、声音气味、心理），每条一句话，作者可以直接拿去用。")
            IdeaKind.NAMES -> append("帮作者起名：").append(extra.ifBlank { "给接下来可能出场的人物" }).append("。给 8 个候选，贴合作品的时代和风格，每个后面用几个字说寓意或感觉。")
            IdeaKind.STUCK -> append("作者卡文了。不要替他写，而是像编辑一样问 3 到 5 个能帮他理清思路的问题（比如这一章要完成什么、人物此刻想要什么、什么在阻碍他），每个问题后面给一个可能的方向。")
            IdeaKind.ASK -> append("作者的问题：").append(extra.trim())
        }
        append("\n用纯文本分条回答，简洁，不要客套话。")
    }

    /** 没有设定包时的写作建议：几段刚写的文字，让模型挑出明显的错字、用词和标点错误，回 JSON。 */
    /**
     * 写作建议：作者刚写的几段，按开着的几类挑问题。设定、规范、口吻都要有依据（设定包里写明的），
     * 拿不准的不提；只挑问题，不改文风。
     */
    fun suggest(paragraphs: List<String>, kinds: Set<SuggestKind>): String = buildString {
        append("下面是作者刚写的几段小说正文，每段前面是编号：\n\n")
        paragraphs.forEachIndexed { i, p -> append(i + 1).append(". ").append(p).append('\n') }
        append("\n只找下面这几类问题，别的不要管（不要改文风、不要提“可以写得更好”的建议、不要改人物故意的说法）：\n")
        kinds.forEach { append("- ").append(it.label).append("：").append(it.ask).append('\n') }
        // 写作建议发得勤，不给工具（一次请求就答）：只按上面整份给出的设定判断。
        if (kinds.any { it == SuggestKind.STYLE || it == SuggestKind.VOICE }) append("规范、口吻这两类必须在上面给出的设定里有明确依据，拿不准就不提。\n")
        append("wrong 必须是原文里一字不差的一小段（尽量短，三五个字到一句话），right 是改好的这一小段，reason 用一句话说原因，")
        append("kind 是 ").append(kinds.joinToString("、") { it.name + "（" + it.label + "）" }).append(" 之一，source 写依据出自哪份文档哪一节（错字不用写）。\n")
        append("每段最多 3 处；没有问题的段不要列。只输出 JSON：{\"issues\":[{\"p\":1,\"wrong\":\"\",\"right\":\"\",\"reason\":\"\",\"kind\":\"\",\"source\":\"\"}]}，全都没问题就输出 {\"issues\":[]}。")
    }

    fun proofread(paragraphs: List<String>): String = buildString {
        append("下面是作者刚写的几段小说正文，每段前面是编号：\n\n")
        paragraphs.forEachIndexed { i, p -> append(i + 1).append(". ").append(p).append('\n') }
        append("\n只找明显的错误：错别字、用错的词、漏字多字、标点误用、明显的病句。不要管文风、不要提修改建议、不要改对话里人物故意的说法。\n")
        append("wrong 必须是原文里一字不差的一小段（尽量短，三五个字到一句话），right 是改好的这一小段，reason 用几个字说原因。\n")
        append("每段最多 3 处；没有问题的段不要列。只输出 JSON：{\"issues\":[{\"p\":1,\"wrong\":\"\",\"right\":\"\",\"reason\":\"\"}]}，全都没问题就输出 {\"issues\":[]}。")
    }

    /** 从正文整理人物到设定集。 */
    fun extract(text: String, names: List<String>): String = buildString {
        append("下面是作者写的小说正文：\n\n").append(text).append("\n\n")
        append("请整理其中的人物，给作者的设定集用。")
        if (names.isNotEmpty()) append("设定集里已有：").append(names.joinToString("、")).append("。已有的人物如果正文里有了新信息，也列出来（用同样的名字）。")
        append("\n只收有名字的、有戏份的人物，最多 20 个。text 一两句话写身份、性格、外貌特征和与他人的关系，只依据正文，不要编。\n")
        append("只输出 JSON：{\"entries\":[{\"name\":\"\",\"text\":\"\"}]}")
    }

    // ---------- 设定文档：起草、按要求改、精简 ----------

    /**
     * 写设定文档时的系统提示：身份、作品信息、输出格式，后面接按预算挑的设定（[knowledge]）。设定是全书范围的资料，
     * 不按章防剧透；但只给设定和摘要，不给正文全文（起草设定用不着，也太长）。设定文档是 Markdown，空行、标题、表格照常用，
     * 和写正文“一行一段、不要空行”的规矩不同，所以不用 [system]。
     */
    fun packSystem(title: String, synopsis: String, knowledge: String): String = buildString {
        append("你是写作软件“灵阅”里的设定助手，在帮作者整理长篇小说")
        if (title.isNotBlank()) append("《").append(title).append("》")
        append("的设定包。\n")
        append("- 用简体中文。设定是给作者和写正文的 AI 查的资料：写事实、规则、关系、数字，不写成小说，不抒情，不说教。\n")
        append("- 和已有设定保持一致；已有设定没说的可以补，但不能推翻；拿不准的写成“待定：……”，不要硬编。\n")
        append("- 只输出文档正文本身（Markdown），不要解释、不要“好的”、不要用代码块包起来。\n")
        if (synopsis.isNotBlank()) append("\n作品简介：").append(synopsis.trim()).append('\n')
        if (knowledge.isNotBlank()) append("\n").append(knowledge.trim()).append('\n')
    }

    /** 这一类文档该怎么写：类型的说明，加上新建时的模板（有的话）当格式参考。 */
    fun packFormat(kind: PackKind, template: String): String = buildString {
        append("文档类型：").append(kind.label).append("（").append(kind.hint).append("）")
        if (template.isNotBlank()) append("\n格式参考（可以增减小节，照这个样子写）：\n").append(template.trim())
    }

    /**
     * 起草一份设定文档。[request] 是作者的一句要求，[sameKind] 是同类的已有文档（系统提示里放不下、整份给的），
     * [plan] 是规划树和已写章节的摘要，[current] 是这份文档现在的内容（空或只有模板）。
     */
    fun packDraft(kind: PackKind, docTitle: String, request: String, format: String, sameKind: String, plan: String, current: String = ""): String = buildString {
        append("请起草设定包里的一份文档：《").append(docTitle).append("》。\n")
        append(format).append("\n\n")
        if (sameKind.isNotBlank()) append("同类的已有文档（新写的不要和它们重复、矛盾）：\n").append(sameKind.trim()).append("\n\n")
        if (plan.isNotBlank()) append("规划树和已写章节的摘要（只作依据）：\n").append(plan.trim()).append("\n\n")
        if (current.isNotBlank()) append("这份文档现在的内容（可以照它的结构往里填）：\n").append(current.trim()).append("\n\n")
        append("作者的要求：").append(request.trim().ifEmpty { "按文档类型写一份完整的初稿" }).append('\n')
        append("依据上面的设定和摘要来写，能对上的人名、地名、数字照原样用。只输出这份文档的全文。")
    }

    /**
     * 按作者的要求改一份设定文档。[selection] 不为空时只改这一段（[text] 是全文，只作语境），否则改全文。
     */
    fun packRevise(kind: PackKind, docTitle: String, text: String, request: String, selection: String? = null): String = buildString {
        append("设定包里的文档《").append(docTitle).append("》（").append(kind.label).append("）")
        if (selection == null) {
            append("全文：\n").append(text.trim()).append("\n\n")
            append("按作者的要求改这份文档：").append(request.trim()).append('\n')
            append("没提到的部分一字不动，原有的事实不要删；只输出改好的全文。")
        } else {
            append("全文（只作语境，不要改）：\n").append(text.trim()).append("\n\n")
            append("要改的这一段：\n").append(selection.trim()).append("\n\n")
            append("按作者的要求只改这一段：").append(request.trim()).append('\n')
            append("和前后接得上，不要重复前后已有的内容；只输出改好的这一段。")
        }
    }

    /**
     * 精简一份设定文档到约 [target] 字。设定事实一个不丢：只删重复和描写性的话。[keep] 是本机从原文认出来的专名和数字，
     * 明说必须留下（精简完本机还会再核对一遍）。
     */
    fun packCondense(kind: PackKind, docTitle: String, text: String, target: Int, keep: List<String>): String = buildString {
        append("设定包里的文档《").append(docTitle).append("》（").append(kind.label).append("，共 ").append(WordCount.of(text)).append(" 字）：\n")
        append(text.trim()).append("\n\n")
        append("把它精简到约 ").append(target).append(" 字。\n")
        append("- 设定事实一个不丢：人名、地名、组织、数值、年份、关系、规则、谁知道什么，都要留下。\n")
        append("- 只删重复的说法、描写性和抒情的话、举例和铺垫；长句改短，能合并的条目合并，能做成表格、列表的就做成表格、列表。\n")
        append("- 不添原文没有的设定，不改原有的事实和数字。标题层级照原文。\n")
        if (keep.isNotEmpty()) append("下面这些专名和数字必须原样出现在精简稿里：").append(keep.joinToString("、")).append('\n')
        append("只输出精简后的全文。")
    }

    /** 本章摘要的要求：单独写摘要（[summary]）和整理时顺带写（[sync] 的 summary 字段）用同一句，两边写出来的一个样。 */
    private const val SUMMARY_RULE = "用 150 到 300 字概括这一章：谁、在哪、做了什么、结果怎样；人数、伤亡、得失、谁知道了什么这类会影响后文的事实要写准；" +
        "章末留下的钩子写一句。只写事实，不评价写法，不猜后文。"

    /**
     * 整理前情（“这章写完了”收尾时顺带做，见 [com.xycs.lingyuereader.data.StoryDigests.plan]）：更新故事至今、汇总一卷的卷摘要，
     * 一次请求做完。只给章摘要和旧梗概，不给正文、不给查阅工具：输入小，也天然不含后文。只要 JSON，按
     * [com.xycs.lingyuereader.data.StoryDigests.parse] 读。求稳：不带温度、能关思考的模型关掉思考。
     */
    fun digest(job: DigestJob): String = buildString {
        if (job.story) {
            if (job.pastVolumes.isNotEmpty()) {
                append("前面各卷的卷摘要：\n")
                job.pastVolumes.forEach { (t, s) -> append("《").append(t.trim()).append("》").append(line(s)).append('\n') }
                append('\n')
            }
            if (job.oldStory.isNotBlank()) append("到目前为止的故事梗概（“故事至今”）：\n").append(job.oldStory.trim()).append("\n\n")
            append(if (job.oldStory.isNotBlank()) "之后新写的几章的摘要：\n" else "已经写了的各章的摘要：\n")
            job.newChapters.forEach { (t, s) -> append("「").append(t.trim()).append("」").append(line(s)).append('\n') }
            append('\n')
        }
        if (job.volumeId != null) {
            append("《").append(job.volumeTitle.trim()).append("》这一卷各章的摘要：\n")
            job.volumeChapters.forEach { (t, s) -> append("「").append(t.trim()).append("」").append(line(s)).append('\n') }
            append('\n')
        }
        append("请整理这部小说的前情，给写后面的章当背景：\n")
        if (job.story) {
            append("- story：").append(if (job.oldStory.isNotBlank()) "更新故事梗概：" else "写一份故事梗概：")
            append("不超过 ").append(StoryDigests.STORY_SENTENCES).append(" 句，一句一件会影响后文的事（谁、做了什么、结果怎样），按发生的先后排；")
            if (job.oldStory.isNotBlank()) append("旧梗概里已经不要紧的细节合并或删掉，新几章里要紧的事补进去；")
            append("人物关系、谁知道了什么、没了结的悬念要留着。\n")
        }
        if (job.volumeId != null) {
            append("- volume：按《").append(job.volumeTitle.trim()).append("》各章的摘要写这一卷的卷摘要，300 到 600 字：主线走到哪了、")
            append("人物有什么变化（只写变了的）、世界有什么变化、埋下还没收的伏笔、留给下一卷的悬念。\n")
        }
        append("只用上面摘要里有的事实，不评价写法，不猜后文，不加没写到的事。\n")
        append("只输出 JSON：{")
        val keys = listOfNotNull("\"story\":[\"一句\",\"一句\"]".takeIf { job.story }, "\"volume\":\"卷摘要\"".takeIf { job.volumeId != null })
        append(keys.joinToString(",")).append("}")
    }

    /** 本章摘要：给写后面的章当前情用，只写事实。 */
    fun summary(text: String, title: String): String = buildString {
        append("下面是小说的一章「").append(title).append("」：\n\n").append(text).append("\n\n")
        append("请").append(SUMMARY_RULE).append("只输出摘要本身。")
    }

    /** AI 腔审读最多几条：全是审美建议，多了作者看不过来（和以前写法关、本稿审读的建议同一个上限）。 */
    const val TONE_MAX = 8

    /**
     * AI 腔审读（问题面板“建议”里点“AI 查 AI 腔”才发）：用一组固定的问题（[ToneKind]）查语义层面的 AI 腔，
     * 都算建议，不算必改。[norms] 是作者的写作规范：规范里明确允许的写法（直写心理、吐槽、旁白点评）不算问题。
     * 求稳：不带温度、能关思考的模型关掉思考，只要 JSON，按 [parseTone] 读。
     * [local] 是本机已经标出来的套话、高频说法（问题面板里已经有了），告诉 AI 不必再列；[avoid] 是作者常标不改的几类。
     */
    fun toneReview(text: String, title: String, norms: String = "", local: List<String> = emptyList(), avoid: String = ""): String = buildString {
        if (norms.isNotBlank()) append("作者的写作规范（规范里明确要的、允许的写法不算问题，规范优先）：\n\n").append(norms.trim()).append("\n\n")
        append("下面是这一章「").append(title).append("」的正文：\n\n").append(text.take(CHAPTER_CHARS)).append("\n\n")
        val marked = local.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(LOCAL_MAX)
        if (marked.isNotEmpty()) append("本机已标出的套话（不必重复列出）：").append(marked.joinToString("、") { "「$it」" }).append("\n\n")
        append("请逐段读，只按下面这几问找“像 AI 写的”地方：\n")
        ToneKind.entries.forEachIndexed { i, k -> append(i + 1).append(". ").append(k.label).append("：").append(k.ask).append("。\n") }
        append("只挑最明显的，至多 ").append(TONE_MAX).append(" 条，没有就给空列表；不提错字、事实和情节安排，不要求换掉作者的风格。")
        if (avoid.isNotBlank()) append(avoid.trim())
        append("kind 写上面的类别名；quote 摘正文里的原句，一字不差，不超过 40 字；problem 写哪里像 AI 写的；fix 写怎么改，一句话。\n")
        append("只输出 JSON：{\"issues\":[{\"kind\":\"").append(ToneKind.LABEL.label).append("\",\"quote\":\"\",\"problem\":\"\",\"fix\":\"\"}]}")
    }

    /** AI 腔审读里列出本机已标出的套话最多几个（多了请求变长，也没必要）。 */
    const val LOCAL_MAX = 30

    /**
     * AI 腔审读的回答：原句在正文 [text] 里找不到的丢掉（防编造，按 [QuoteMatch] 比），没写问题的丢掉，最多 [TONE_MAX] 条。
     * 原句和本机已标出的地方（[local]，正文里的位置）重叠的也丢掉：问题面板里已经有那一条了。
     * 回答里找不到 {"issues":[…]} 时返回 null（不能当成“没有 AI 腔”）。
     */
    fun parseTone(answer: String, text: String, local: List<IntRange> = emptyList()): List<ToneIssue>? {
        val issues = runCatching { json(answer).optJSONArray("issues") }.getOrNull() ?: return null
        return (0 until issues.length()).mapNotNull { i ->
            val o = issues.optJSONObject(i) ?: return@mapNotNull null
            val problem = o.optString("problem").trim()
            val quote = o.optString("quote").trim().trim('“', '”', '「', '」', '"')
            // 原句按 [QuoteMatch] 找（空白、全半角标点不同也认），存正文里的那一段，问题面板才定位得到。
            val found = if (problem.isEmpty() || quote.length < 2) null else QuoteMatch.locate(text, quote)
            if (found == null) return@mapNotNull null
            val at = text.indexOf(found)
            if (at >= 0 && local.any { it.first <= at + found.length - 1 && at <= it.last }) return@mapNotNull null
            ToneIssue(found, ToneKind.of(o.optString("kind")), problem, o.optString("fix").trim())
        }.distinctBy { it.key }.take(TONE_MAX)
    }

    /** 从写作规范里挑出能逐章数出来的硬规则，改写成灵阅的检查规则格式（见 [com.xycs.lingyuereader.data.CheckRules]）。 */
    fun rules(docs: String): String = buildString {
        append("下面是作者的写作规范：\n\n").append(docs).append("\n\n")
        append("请从中挑出能逐章机械检查的硬性规则：篇幅字数、某些说法每章至多或至少几次、禁用的词、称谓和句式、短段长段、对白占比。")
        append("按下面的格式改写，每行一条：\n")
        append("字数：3000-6000（只数汉字时写“汉字：3500-6000”）\n")
        append("至多 1：词甲、词乙（每个词各自计数）\n")
        append("合计至多 1：词甲、词乙（几个词加起来计数）\n")
        append("至少 1：词甲\n")
        append("禁用：词甲、词乙\n")
        append("句式：不是……而是……\n")
        append("短段：12 字以内至多 5 处\n")
        append("长段：300 字以上至多 2 处\n")
        append("对白占比：20%-40%\n\n")
        append("写法：词里的“……”代表一句之内中间的几个字，“某人”代表一个称呼，例如“看了某人一眼”；同一个词的几种写法用“／”连起来，例如“顿了顿／一顿”；")
        append("有不算的情况写在词后的括号里，例如“大概（除外：大概在今天）”；只限对白或只限叙述的规则，在前面加“对白”或“叙述”，例如“对白禁用：词甲”。\n")
        append("规范前后冲突时，以后写的、写明以它为准的为准。只收数得出来的规则，审美建议和写法要求不收；不要编规范里没有的规则。")
        append("可以用“#”开头的行简短注明出处。只输出规则文本，不要别的解释。")
    }

    /** 写好的草稿：去掉 ``` 包裹、章名、“本章完”，一行一段、段首不空格。 */
    fun cleanDraft(answer: String): String =
        answer.trim().lines().mapNotNull(::draftLine).filterIndexed { i, l -> keepDraftLine(l, first = i == 0) }.joinToString("\n")

    /** 一行去掉前后空白（全角空格也算）；空行、``` 围栏那一行（连同 `markdown`、`text` 标记）不要，返回空。 */
    private fun draftLine(raw: String): String? =
        raw.trim().trim('　').trim().takeIf { it.isNotEmpty() && !it.startsWith("```") && !it.startsWith("~~~") }

    /**
     * 这一行留不留：第一行（[first]）是章名的不要；“本章完”这类不要；
     * 兜底：连接层给问答加的拒答、中途停止提示不是正文（整稿请求遇到拒答本该已经报错）。
     */
    private fun keepDraftLine(line: String, first: Boolean): Boolean =
        !(first && (line.startsWith("#") || ChapterTitles.isTxtChapterTitle(line))) && !DRAFT_END.matches(line) && line !in CLIENT_NOTES

    private val DRAFT_END = Regex("^[（(]?(本章完|未完待续|全章完)[）)]?$")
    private val CLIENT_NOTES = setOf("模型拒绝回答这个问题。", "（模型中途停止了回答。）")

    /** 去掉模型回答里的 ``` 包裹和前后空行。 */
    fun cleanRules(answer: String): String =
        answer.trim().removePrefix("```text").removePrefix("```markdown").removePrefix("```").removeSuffix("```").trim() + "\n"

    /** 人物档案里已有的人名：整行只有名字的二级以下标题（“## 林月”；一级标题是文档名）、“- 林月：”这样的条目，或表格的第一列。 */
    fun characterNames(text: String): List<String> {
        val name = """([\p{IsHan}A-Za-z·]{1,8})"""
        val patterns = listOf(Regex("""^#{2,4}\s*$name\s*$"""), Regex("""^[-*]\s*$name[：:]"""), Regex("""^\|\s*$name\s*\|"""))
        return text.lines().mapNotNull { l -> patterns.firstNotNullOfOrNull { it.find(l.trim())?.groupValues?.get(1) } }
            .filter { it !in setOf("人物名", "人物", "姓名", "名字") }.distinct()
    }

    /** 采纳的整理结果写成人物档案的几节：已有的人物在后面补一段“（AI 整理，日期）”。 */
    fun appendCharacters(text: String, picked: List<BibleProposal>, date: String): String {
        if (picked.isEmpty()) return text
        val add = picked.joinToString("\n\n") { p -> "## ${p.name}\n${p.text}" + if (p.existing) "\n（AI 整理补充，$date）" else "" }
        return if (text.isBlank()) add else text.trimEnd() + "\n\n" + add
    }

    /**
     * 人物档案里已有这个人：把他那一节（“## 林月”标题下面、到下一个标题之前的文字）或那一条（“- 林月：……”）
     * 换成 [body]，后面注明“（AI 整理，日期）”。没有这样的一节（找不到，或只在表格里）返回空。
     */
    fun replaceCharacter(text: String, name: String, body: String, date: String): String? {
        val lines = text.lines()
        val mark = "（AI 整理，$date）"
        val newBody = body.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
        val heading = Regex("""^#{2,4}\s*${Regex.escape(name)}\s*$""")
        val h = lines.indexOfFirst { heading.matches(it.trim()) }
        if (h >= 0) {
            var end = h + 1
            while (end < lines.size && !lines[end].trim().startsWith("#")) end++
            val tail = lines.subList(end, lines.size)
            return (lines.subList(0, h + 1) + newBody + mark + (if (tail.isEmpty()) emptyList() else listOf("") + tail)).joinToString("\n")
        }
        val item = Regex("""^([-*]\s*)${Regex.escape(name)}\s*[：:]""")
        val i = lines.indexOfFirst { item.containsMatchIn(it.trim()) }
        if (i >= 0) {
            val indent = lines[i].takeWhile { it == ' ' || it == '\t' }
            val bullet = item.find(lines[i].trim())!!.groupValues[1]
            return lines.toMutableList().apply { this[i] = indent + bullet + name + "：" + newBody.joinToString(" ") + mark }.joinToString("\n")
        }
        return null
    }

    /** 整理本章时，提议能写进的几类文档（AI 在 kind 里写其中一个）。 */
    private val SYNC_KINDS = listOf(PackKind.CHARACTER, PackKind.CANON, PackKind.VOICE, PackKind.INVARIANT, PackKind.FORESHADOW, PackKind.AWARENESS, PackKind.REFERENCE)

    /**
     * 写完一章，整理进设定包：设定包整份在系统提示里（可以查），这里给这一章的正文和到上一章为止的故事账本（[ledger]，
     * 见 [com.xycs.lingyuereader.data.ChapterSyncs.ledgerView]，空的不给）。
     * 只要正文里明写了的：新出现的设定、和设定包对不上的写进设定包；人物状态的变化、发生的事、谁知道了什么、
     * 新埋和收掉的伏笔、故事里的时间记进账本。每条带正文原句，解析时核对。
     */
    fun sync(title: String, number: Int, text: String, part: Int = 1, parts: Int = 1, before: String = "", ledger: String = "", summary: Boolean = false,
             holdings: Boolean = false): String = buildString {
        if (parts > 1) {
            // 太长的章分几段整理：每段一次请求，带上前一段的末尾接上文。
            append("这一章「").append(title).append("」（按设定算第 ").append(number).append(" 章）太长，分 ").append(parts).append(" 段整理")
            append("，下面是第 ").append(part).append(" 段。")
            if (before.isNotBlank()) append("上一段的末尾（只用来接上文，不用整理）：\n\n").append(before.trim()).append("\n\n这一段的正文：")
            append("\n\n")
        } else {
            append("下面是这一章「").append(title).append("」（按设定算第 ").append(number).append(" 章）的正文：\n\n")
        }
        append(text.take(CHAPTER_CHARS)).append("\n\n")
        if (ledger.isNotBlank()) append(ledger.trim()).append("\n\n")
        append("作者写完了这一章，请整理它：新设定和冲突写进设定包（设定包在上面），随章变化的记进故事账本。")
        append(if (parts > 1) "只整理这一段里写到的，" else "").append("只找这几类：\n")
        append("1. new（新设定）：正文里新出现、设定包里还没有的人物（称呼、身份、和谁什么关系、本章做了什么）、地名、物件、组织、规矩或设定。\n")
        append("2. conflicts（冲突）：正文和设定包写法对不上的（人数、生死、身份、称呼、年代、地点、物件下落、谁什么时候知道了什么）。")
        append("pack 摘设定包里的原话（一字不差，便于找到它），doc、section 写它在哪份文档哪一节，chapter 写正文怎么写的；")
        append("判断该改设定包（fix 写 pack，text 写改成什么）还是正文写错了（fix 写 text）。\n")
        append("3. states（人物状态）：这一章里人物的状态有了变化的。who 写谁；aspect 从这几项里选一个：").append(LEDGER_ASPECTS.joinToString("、"))
        append("；now 写现在怎样（一句话，比如“左臂受了伤，还没好”）。没变的不提。\n")
        append("4. events（发生的事）：已经发生、会影响后文的事，或世界的变化（谁死了、哪座城破了、东西到了谁手里）。what 写一句话。日常琐事不提。\n")
        append("5. awareness（察觉）：这一章里谁知道了什么、从第几章起、消息从哪来；谁对谁隐瞒、误会了什么（type 写 隐瞒 或 误会，what 写清楚瞒着谁、误会成什么）。")
        append("察觉表里已有的不要再提；和察觉表对不上的（比如表上写第 30 章才知道，这一章就说破了）放进 conflicts。\n")
        append("5b. beliefs_corrected（误会解开）：上面账本“人物现在误会着的”里列出的，这一章里这个人弄清了真相、不再误会的。")
        append("id 只能写上面列出的编号（比如 B1）；quote 摘弄清真相的那一句。没列出的不要提，账本里没有列出误会时给空列表。\n")
        append("6. threads_opened（新伏笔）：这一章新埋下的伏笔、悬念、约定。what 写埋了什么；正文里写明了何时兑现、能确定是第几章的，payoff 写章号，否则空着。")
        append("账本“开着的伏笔”里已有的不要在这里另开一条：这一章推进了写进 threads_advanced，收了写进 threads_closed。\n")
        append("7. threads_closed（收伏笔）：这一章收掉的伏笔。id 只能写上面账本“开着的伏笔”里列出的编号（比如 P1）；")
        append("没列出的不要提，账本里没有列出伏笔时给空列表。\n")
        append("7b. threads_advanced（推进伏笔）：上面账本“开着的伏笔”里列出的伏笔，这一章有了实质推进的——出现了新证据、风险变大变小了、人物之间的关系因它变了、离揭开近了一步。")
        append("id 只能写上面列出的编号；how 写推进了什么（一句话）；quote 摘推进的那一句。只是又提了一句、人物想起来一下、换个说法重复一遍的，不算推进，不要列。\n")
        append("8. time（时间）：这一章在故事里是什么时候，或者离上一章过了多久。when 写一句话；正文没写就空着。\n")
        // “这章写完了”：整理和写摘要合成一次请求，省一次把整章正文再发一遍。
        if (summary) append("9. summary（本章摘要）：给写后面的章当前情用。").append(SUMMARY_RULE).append("写成一段话，不分条。\n")
        if (holdings) {
            append("10. holdings（数值与持有）：这一章里人物的境界、等级、修为、钱财数目、关键物品在谁手里有了变化的。who 写谁；item 写哪一项（境界、灵石、某件法宝的名字）；")
            append("kind 写“数值”或“物品”；before 写这一章开始时的值（账本里列了的照抄），change 写怎么变的，after 写这一章结束时的值。")
            append("物品的 before、after 写“持有”或“没有了”；交给了别人的，给出去的人和拿到的人各写一条。没变的不提。\n")
        }
        append("规矩：\n")
        append("- 只提正文里明确写到的，不推测、不补全、不替作者发明设定；拿不准就不提。\n")
        append("- 设定包里已经有的不要重复提。")
        append(if (ledger.isNotBlank()) "账本里已有的（上面列出的状态、知情、开着的伏笔）也不要重复提。\n" else "\n")
        append("- 人名、称呼和设定包统一，照《称谓与语气》《人物档案》的写法；正文里用了别的称呼的写进 alias。\n")
        append("- 防剧透：只按这一章和之前的正文判断，不要用后面章节的内容。要查前文可以用工具，但最多查一两次，查不到就按已有的资料答。\n")
        append("- 每条都要带 quote：正文里一字不差的原句（一句话以内，不超过 60 字）；找不到原句的不要提。\n")
        append("- kind 从这几类里选：").append(SYNC_KINDS.joinToString("、") { it.label }).append("；人物写人物档案，地名、物件、组织、规矩写硬性设定，称呼写称谓与语气。")
        append("doc 写要写进的文档标题（设定包里有的照抄标题，没有就空着），section 写追加到哪一节（照文档里已有的小标题，没有就空着）。\n")
        append("- text 写要写进设定包的文字：一两句，只写事实，照设定包的口吻。\n")
        append("- now、what、when 都只写一句事实，人名照设定包。\n")
        append("只输出 JSON，没有的类给空列表（time 没有就给空对象）：\n")
        append("{\"new\":[{\"type\":\"人物\",\"name\":\"\",\"kind\":\"人物档案\",\"doc\":\"\",\"section\":\"\",\"alias\":\"\",\"identity\":\"\",\"relation\":\"\",\"did\":\"\",\"text\":\"\",\"quote\":\"\"}],")
        append("\"conflicts\":[{\"title\":\"\",\"kind\":\"\",\"doc\":\"\",\"section\":\"\",\"pack\":\"\",\"chapter\":\"\",\"fix\":\"pack\",\"text\":\"\",\"quote\":\"\"}],")
        append("\"states\":[{\"who\":\"\",\"aspect\":\"位置\",\"now\":\"\",\"quote\":\"\"}],")
        append("\"events\":[{\"what\":\"\",\"quote\":\"\"}],")
        append("\"awareness\":[{\"who\":\"\",\"what\":\"\",\"type\":\"知道\",\"since\":\"第").append(number).append("章\",\"source\":\"\",\"quote\":\"\"}],")
        append("\"beliefs_corrected\":[{\"id\":\"B1\",\"quote\":\"\"}],")
        append("\"threads_opened\":[{\"what\":\"\",\"payoff\":null,\"quote\":\"\"}],")
        append("\"threads_closed\":[{\"id\":\"P1\",\"quote\":\"\"}],")
        append("\"threads_advanced\":[{\"id\":\"P1\",\"how\":\"\",\"quote\":\"\"}],")
        if (holdings) append("\"holdings\":[{\"who\":\"\",\"item\":\"\",\"kind\":\"数值\",\"before\":\"\",\"change\":\"\",\"after\":\"\",\"quote\":\"\"}],")
        append("\"time\":{\"when\":\"\",\"quote\":\"\"}")
        append(if (summary) ",\"summary\":\"\"}" else "}")
    }

    /** 分段整理时带上前一段末尾多少字（接上文用）。 */
    const val SYNC_OVERLAP = 400

    /**
     * 整理本章要分几段发：不超过 [limit] 字的一段就是整章；更长的在段落（换行）处切成每段不超过 [limit] 字，
     * 一段本身就超长的才从中间硬切。
     */
    fun syncParts(text: String, limit: Int = CHAPTER_CHARS): List<String> {
        if (text.length <= limit) return listOf(text)
        val out = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            if (text.length - start <= limit) {
                out += text.substring(start)
                break
            }
            val cut = text.lastIndexOf('\n', start + limit - 1).takeIf { it > start + limit / 2 }?.plus(1) ?: (start + limit)
            out += text.substring(start, cut)
            start = cut
        }
        return out.filter { it.isNotBlank() }
    }

    /** 整理本章的解析结果：[dropped] 是正文里找不到原句、丢掉的条数；[summary] 是顺带写的本章摘要（没要、没回是空的）。 */
    data class SyncParse(val items: List<SyncItem>, val dropped: Int, val summary: String = "")

    /** 原句至少要有几个字（不算标点、空白）；不到这么长的，得是正文里完整的一句。 */
    const val QUOTE_CHARS = 6

    /** 短句最少几个字：“渡口起了雾。”这样完整的一句可以，“他说”“林月”不行。 */
    private const val QUOTE_SENTENCE_CHARS = 4

    /** 一句开头前面、结尾后面的字（或者在段首、段尾）。 */
    private const val SENTENCE_OPEN = "。！？!?…；;\n“「『：:"
    private const val SENTENCE_CLOSE = "。！？!?…；;\n”」』"

    /**
     * 正文里找原句：去掉两头的引号、书名号；末尾“……”省略的，按前面那截找。找不到返回空。
     * 依据要够长：去掉标点、空白至少 [QUOTE_CHARS] 字，或者是正文里完整的一句（至少 [QUOTE_SENTENCE_CHARS] 字）；
     * 去掉人名（[names]）以后不能只剩一个字——只引一个名字、一句“他说”，正文里一定找得到，证明不了什么。
     */
    fun findQuote(text: String, quote: String, names: Collection<String> = emptyList()): String? {
        val q = quote.trim().trim('“', '”', '「', '」', '『', '』', '"', '\'').trim()
        val cut = q.removeSuffix("……").removeSuffix("...").removeSuffix("…").trim()
        return listOf(q, cut).distinct().firstOrNull { enough(text, it, names) }
    }

    private fun enough(text: String, q: String, names: Collection<String>): Boolean {
        val content = q.replace(Regex("[\\p{P}\\p{S}\\s]"), "")
        if (content.length < QUOTE_SENTENCE_CHARS || q !in text) return false
        val rest = names.filter { it.length >= 2 }.sortedByDescending { it.length }.fold(content) { s, n -> s.replace(n, "") }
        if (rest.length < 2) return false
        if (content.length >= QUOTE_CHARS) return true
        // 短的：正文里有一处前后都是句子的边界（标点、段首段尾）。
        var at = text.indexOf(q)
        while (at >= 0) {
            val opens = at == 0 || text[at - 1] in SENTENCE_OPEN
            val end = at + q.length
            val closes = q.last() in SENTENCE_CLOSE || end == text.length || text[end] in SENTENCE_CLOSE
            if (opens && closes) return true
            at = text.indexOf(q, at + 1)
        }
        return false
    }

    /**
     * 整理本章的回答：容忍 ``` 包裹、前后多余的话、字段缺失；一类都没有时当作没按格式回（报错，不当成“没什么要整理”）。
     * 只回了 new、conflicts、awareness 的（旧的回法）照样能用。
     * 依据（quote）在正文 [text] 里找不到、太短或只是人名（[names]）的丢掉（[findQuote]），防止模型编造。收伏笔的编号按 [codes]（[com.xycs.lingyuereader.data.SyncLedger.codes]）
     * 认回账本里那一条，认不出的丢掉。
     */
    fun parseSync(answer: String, text: String, chapterId: String, chapter: Int, codes: Map<String, LedgerEntry> = emptyMap(), names: Collection<String> = emptyList(),
                  holdings: Boolean = false): SyncParse {
        val o = json(answer)
        fun arr(vararg keys: String): JSONArray? = keys.firstNotNullOfOrNull { o.optJSONArray(it) }
        val news = arr("new", "news", "新设定")
        val conflicts = arr("conflicts", "conflict", "冲突")
        val aware = arr("awareness", "aware", "察觉")
        val states = arr("states", "state", "人物状态")
        val events = arr("events", "event", "发生的事")
        val opened = arr("threads_opened", "opened", "新伏笔")
        val closed = arr("threads_closed", "closed", "收伏笔")
        val advanced = arr("threads_advanced", "advanced", "推进伏笔")
        val corrected = arr("beliefs_corrected", "corrected", "误会解开")
        // 数值与持有：作品没开这一类时不认（模型多回了也不要）。
        val holds = if (holdings) arr("holdings", "holds", "数值与持有") else null
        // 时间：一个对象，也认只有一个对象的列表。
        val time = listOf("time", "时间").firstNotNullOfOrNull { k -> o.optJSONObject(k) ?: o.optJSONArray(k)?.optJSONObject(0) }
        val any = listOf(news, conflicts, aware, states, events, opened, closed, advanced, corrected, holds).any { it != null } || time != null || o.has("time")
        if (!any) throw AiException("模型没有按格式回答")
        fun objects(a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
        fun JSONObject.s(vararg keys: String) = keys.firstNotNullOfOrNull { k -> optString(k).trim().takeIf { it.isNotEmpty() && it != "null" } }.orEmpty()
        fun kindOf(raw: String, fallback: PackKind): PackKind {
            val k = raw.trim().trim('《', '》')
            return PackKind.entries.firstOrNull { it.name.equals(k, ignoreCase = true) || it.label == k }
                ?: PackKind.entries.firstOrNull { k.isNotEmpty() && (it.label in k || k in it.label) } ?: fallback
        }
        var dropped = 0
        val out = mutableListOf<SyncItem>()
        fun add(o: JSONObject, make: (String) -> SyncItem?) {
            val q = findQuote(text, o.s("quote", "依据", "原句"), names)
            if (q == null) {
                dropped++
                return
            }
            make(q)?.let { out += it }
        }
        objects(news).forEach { n ->
            add(n) { q ->
                val type = n.s("type", "类型")
                val name = n.s("name", "名字", "名称")
                val person = type.contains("人") || kindOf(n.s("kind"), PackKind.CANON) == PackKind.CHARACTER
                val kind = if (person) PackKind.CHARACTER else kindOf(n.s("kind"), if ("称" in type) PackKind.VOICE else PackKind.CANON)
                val fields = if (person) listOf("称呼" to n.s("alias", "称呼"), "身份" to n.s("identity", "身份"), "关系" to n.s("relation", "关系"), "本章" to n.s("did", "本章", "text"))
                else emptyList()
                val body = n.s("text", "说明", "did")
                if (name.isEmpty() && body.isEmpty()) return@add null
                val label = if (person) "新人物" else type.ifEmpty { kind.label }.let { if (it.startsWith("新")) it else "新$it" }
                SyncItem(SyncGroup.NEW, "$label：${name.ifEmpty { body.take(12) }}", q, kind, n.s("doc"), n.s("section"), name, fields, body, chapterId = chapterId, chapter = chapter)
            }
        }
        objects(conflicts).forEach { c ->
            add(c) { q ->
                val fix = c.s("fix", "建议").lowercase()
                val fixText = fix == "text" || "正文" in fix
                val title = c.s("title", "标题").ifEmpty { c.s("chapter").take(20) }.ifEmpty { return@add null }
                SyncItem(
                    SyncGroup.CONFLICT, title, q, kindOf(c.s("kind"), PackKind.CANON), c.s("doc"), c.s("section"),
                    text = if (fixText) "" else c.s("text", "改成"), packSays = c.s("pack", "设定包"), textSays = c.s("chapter", "正文"),
                    fixText = fixText, chapterId = chapterId, chapter = chapter,
                )
            }
        }
        objects(aware).forEach { a ->
            add(a) { q ->
                val who = a.s("who", "人物", "谁")
                val what = a.s("what", "知道什么", "内容")
                if (who.isEmpty() || what.isEmpty()) return@add null
                val type = a.s("type", "类型")
                val since = a.s("since", "从第几章起").let { s -> s.toIntOrNull()?.let { "第${it}章" } ?: s }.ifEmpty { "第${chapter}章" }
                // 误会、隐瞒记在知情的 stance 上，内容只写事情本身（以前写成“（误会）……”前缀，旧账本照样认）。
                val stance = KnowStance.of(type)
                val shown = if (stance != KnowStance.KNOWS) "（${stance.label}）$what" else what
                val source = a.s("source", "消息从哪来", "来源")
                // 记进账本的知情：从第几章起按 since 的章号，认不出就是这一章。
                val from = ChapterRefs.number(since) ?: chapter
                SyncItem(
                    SyncGroup.AWARENESS, "$who：$shown", q, PackKind.AWARENESS, name = who,
                    fields = listOf("人物" to who, "知道什么" to what, "从第几章起" to since, "消息从哪来" to source),
                    text = what, chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER,
                    entry = ledgerEntry(LedgerKind.KNOW, what, q, chapterId, from).copy(subject = who, via = source, stance = stance.takeIf { it != KnowStance.KNOWS }),
                )
            }
        }
        objects(states).forEach { st ->
            add(st) { q ->
                val who = st.s("who", "人物", "谁")
                val now = st.s("now", "现在", "状态", "what")
                if (who.isEmpty() || now.isEmpty()) return@add null
                val raw = st.s("aspect", "方面")
                // 方面照 LEDGER_ASPECTS 写；写成“所在位置”“身体状况”的认成那一项，别的照写。
                val aspect = LEDGER_ASPECTS.firstOrNull { it == raw } ?: LEDGER_ASPECTS.firstOrNull { raw.isNotEmpty() && (it in raw || raw in it) } ?: raw
                SyncItem(
                    SyncGroup.STATE, "$who" + (if (aspect.isNotEmpty()) "·$aspect" else "") + "：$now", q, PackKind.CHARACTER, name = who,
                    text = now, chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER,
                    entry = ledgerEntry(LedgerKind.STATE, now, q, chapterId, chapter).copy(subject = who, aspect = aspect),
                )
            }
        }
        objects(events).forEach { e ->
            add(e) { q ->
                val what = e.s("what", "事", "内容", "text").ifEmpty { return@add null }
                SyncItem(
                    SyncGroup.EVENT, what, q, PackKind.CANON, text = what, chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER,
                    entry = ledgerEntry(LedgerKind.EVENT, what, q, chapterId, chapter),
                )
            }
        }
        objects(opened).forEach { p ->
            add(p) { q ->
                val what = p.s("what", "内容", "text").ifEmpty { return@add null }
                val raw = p.s("payoff", "计划第几章收")
                val payoff = (raw.toIntOrNull() ?: ChapterRefs.number(raw) ?: ChapterRefs.number("第${raw}章"))?.takeIf { it > 0 }
                SyncItem(
                    SyncGroup.PROMISE, "埋下：$what", q, PackKind.FORESHADOW, text = what, chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER,
                    entry = ledgerEntry(LedgerKind.PROMISE, what, q, chapterId, chapter).copy(payoff = payoff),
                )
            }
        }
        objects(closed).forEach { c ->
            // 编号认不出（编的、没列出的）丢掉，不算“找不到原句”。
            val code = c.s("id", "编号").uppercase().let { if (it.firstOrNull()?.isDigit() == true) "P$it" else it }
            val promise = codes[code]?.takeIf { it.kind == LedgerKind.PROMISE } ?: return@forEach
            add(c) { q ->
                SyncItem(
                    SyncGroup.PROMISE, "收起：${promise.text}", q, PackKind.FORESHADOW, text = promise.text,
                    chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER, closes = promise,
                )
            }
        }
        objects(advanced).forEach { a ->
            // 推进必须引用账本里已有伏笔的编号：认不出的（编的、没列出的）丢掉，不另开新条目。
            val code = a.s("id", "编号").uppercase().let { if (it.firstOrNull()?.isDigit() == true) "P$it" else it }
            val promise = codes[code]?.takeIf { it.kind == LedgerKind.PROMISE } ?: return@forEach
            add(a) { q ->
                val how = a.s("how", "推进了什么", "what", "text")
                SyncItem(
                    SyncGroup.PROMISE, "推进：${promise.text}", q, PackKind.FORESHADOW, text = how.ifEmpty { promise.text },
                    chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER, advances = promise,
                )
            }
        }
        objects(corrected).forEach { b ->
            // 误会解开必须引用账本里列出的误会编号（B1……）：认不出的丢掉。
            val code = b.s("id", "编号").uppercase().let { if (it.firstOrNull()?.isDigit() == true) "B$it" else it }
            val belief = codes[code]?.takeIf { it.kind == LedgerKind.KNOW && it.knowStance == KnowStance.MISTAKEN } ?: return@forEach
            add(b) { q ->
                val who = belief.subject.ifBlank { "有人" }
                SyncItem(
                    SyncGroup.AWARENESS, "$who 不再误会：${belief.knowText}", q, PackKind.AWARENESS, name = belief.subject, text = belief.knowText,
                    chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER, corrects = belief,
                )
            }
        }
        objects(holds).forEach { h ->
            add(h) { q ->
                val who = h.s("who", "人物", "谁")
                val item = h.s("item", "项目", "什么")
                val after = h.s("after", "期末", "now")
                if (who.isEmpty() || item.isEmpty() || after.isEmpty()) return@add null
                val thing = h.s("kind", "类型").contains("物")
                val before = h.s("before", "期初")
                val change = h.s("change", "变化")
                val title = "$who·$item：" + listOf(before, change, after).filter { it.isNotEmpty() }.joinToString(" → ")
                SyncItem(
                    SyncGroup.HOLD, title, q, PackKind.CANON, name = who, text = after, chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER,
                    entry = ledgerEntry(LedgerKind.HOLD, after, q, chapterId, chapter).copy(subject = who, aspect = item, before = before, delta = change, item = thing),
                )
            }
        }
        time?.let { t ->
            val at = t.s("when", "time", "时间", "text")
            if (at.isEmpty()) return@let
            add(t) { q ->
                SyncItem(
                    SyncGroup.TIME, "时间：$at", q, PackKind.CANON, text = at, chapterId = chapterId, chapter = chapter, place = SyncPlace.LEDGER,
                    entry = ledgerEntry(LedgerKind.TIME, at, q, chapterId, chapter),
                )
            }
        }
        // 摘要不用核对原句：它是概括，不是摘抄；作者在收尾页上看过、改过才存。
        val summary = listOf("summary", "摘要", "本章摘要").firstNotNullOfOrNull { k -> o.optString(k).trim().takeIf { it.isNotEmpty() && it != "null" } }.orEmpty()
        return SyncParse(out.distinctBy { it.key }, dropped, summary)
    }

    /** 整理出来、要记进账本的一条：第 [from] 章起，依据是正文原句 [quote]。 */
    private fun ledgerEntry(kind: LedgerKind, text: String, quote: String, chapterId: String, from: Int) =
        LedgerEntry(kind = kind, text = text, from = from.takeIf { it > 0 }, quote = quote, chapterId = chapterId, origin = LedgerOrigin.SYNC)

    /** 从模型回答里取出 JSON 对象：容忍前后多余的话和 ```json 包裹。 */
    private fun json(answer: String): JSONObject {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        if (start < 0 || end <= start) throw AiException("模型没有按格式回答")
        return runCatching { JSONObject(answer.substring(start, end + 1)) }.getOrElse { throw AiException("模型没有按格式回答") }
    }

    /** 写作建议的回答：只留原文里真找得到、确实有改动的。 */
    fun parseIssues(answer: String, paragraphs: List<String>): List<WriteIssue> {
        val a = json(answer).optJSONArray("issues") ?: throw AiException("写作建议回答缺少 issues 数组，尚未完成检查")
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: throw AiException("写作建议回答的 issues 条目格式有误，尚未完成检查")
            val index = when (val value = o.opt("p")) {
                is Int -> value
                is Long -> value.takeIf { it in 1L..paragraphs.size.toLong() }?.toInt()
                else -> null
            }?.takeIf { it in 1..paragraphs.size }
                ?: throw AiException("写作建议回答的段落编号格式有误，尚未完成检查")
            val wrong = (o.opt("wrong") as? String)?.trim()?.takeIf { it.isNotEmpty() }
                ?: throw AiException("写作建议回答缺少要修改的原文，尚未完成检查")
            // Empty replacement is a valid deletion; the field itself must still be a string.
            val right = (o.opt("right") as? String)?.trim()
                ?: throw AiException("写作建议回答缺少修改内容，尚未完成检查")
            val p = paragraphs[index - 1]
            if (wrong == right || wrong !in p) return@mapNotNull null
            WriteIssue(p, wrong, right, o.optString("reason").trim(), SuggestKind.of(o.optString("kind").trim().uppercase()).name, o.optString("source").trim())
        }.distinctBy { it.paragraph to it.wrong }
    }

    fun parseProposals(answer: String, existing: List<String>): List<BibleProposal> {
        val a = json(answer).optJSONArray("entries") ?: JSONArray()
        val names = existing.map { it.trim() }.toSet()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            val text = o.optString("text").trim()
            if (name.isEmpty() || text.isEmpty()) null else BibleProposal(name, text, name in names)
        }.distinctBy { it.name }.take(20)
    }

    /** 模型有时还是会加“修改后：”或把整段包进引号：去掉。 */
    fun clean(answer: String, original: String): String {
        var t = answer.trim()
        t = t.removePrefix("```").removeSuffix("```").trim()
        t = Regex("""^(修改后|改写后|润色后|改后|续写|结果)[：:]\s*""").replace(t, "")
        val quoted = (t.startsWith("「") && t.endsWith("」")) || (t.startsWith("“") && t.endsWith("”")) || (t.startsWith("\"") && t.endsWith("\""))
        val originallyQuoted = original.trim().let { it.isNotEmpty() && it.first() == t.first() && it.last() == t.last() }
        if (quoted && !originallyQuoted && t.length > 2) t = t.substring(1, t.length - 1).trim()
        // 一行一段：去掉空行和段首空格。
        return t.lines().map { it.trim().trim('　').trim() }.filter { it.isNotEmpty() }.joinToString("\n")
    }

    /** 记一条采纳的修改：只留最近 [WorkAssist.KEEP_EXAMPLES] 条，太长的截断。 */
    fun remember(assist: WorkAssist, action: WriteAction, before: String, after: String, at: Long): WorkAssist =
        if (action == WriteAction.CONTINUE) assist else remember(assist, action.label, before, after, at)

    /** 记一条采纳的修改，[label] 是哪种改法（“润色”“去 AI 腔”）。 */
    fun remember(assist: WorkAssist, label: String, before: String, after: String, at: Long): WorkAssist {
        if (before.isBlank()) return assist
        val e = StyleExample(label, before.take(300), after.take(400), at)
        return assist.copy(accepted = (assist.accepted + e).takeLast(WorkAssist.KEEP_EXAMPLES))
    }

    /**
     * 去 AI 腔：[paragraphs] 是含标出说法的段落（段落原文、标出的那几处）。只改标出的说法和它所在的那一句，
     * 最小改动；回答和写作建议一样的 JSON，按 [parseIssues] 读。[voice] 是写法要求（[voiceTail]）：放在格式要求前面，
     * “只输出 JSON”永远是最后一句——写法要求开头是“落笔时照这些写”，接在最后模型容易回一段改好的正文。
     */
    fun decliche(paragraphs: List<Pair<String, List<String>>>, voice: String = ""): String = buildString {
        append("下面是作者小说里的几段正文，每段前面是编号，后面方括号里是本机标出的 AI 腔说法：\n\n")
        paragraphs.forEachIndexed { i, (p, marks) ->
            append(i + 1).append(". ").append(p).append('\n')
            append("   [标出：").append(marks.joinToString("、") { "「$it」" }).append("]\n")
        }
        append("\n请去掉这些 AI 腔：只改标出的说法和它所在的那一句，能少改就少改。")
        append("换成具体的动作、细节或直接删掉；不改情节，不改对白的内容，不动没标出的句子，不加新的比喻和形容词。\n")
        append("wrong 必须是原文里一字不差的一小段（包含标出的说法，最长一句），right 是改好的这一小段（删掉就写空串），reason 用几个字说怎么改的。\n")
        append("每处标出的说法最多一条；改不好、改了反而别扭的就不列。")
        if (voice.isNotBlank()) append("\n\n").append(voice.trim()).append("\n\n")
        append("只输出 JSON：{\"issues\":[{\"p\":1,\"wrong\":\"\",\"right\":\"\",\"reason\":\"\"}]}，都不用改就输出 {\"issues\":[]}。")
    }
}

/** 文字对比：按字比，标出删掉的和加上的，给“采纳前看看改了哪里”用。 */
object TextDiff {
    enum class Kind { SAME, DELETED, INSERTED }
    data class Piece(val kind: Kind, val text: String)

    /**
     * 改动太多（编辑距离超过 [maxEdits]）时返回空，界面就只显示改后的全文。
     * 用 Myers 的“中间蛇”二分（线性空间）：内存只和 [maxEdits] 成正比；超过上限时在找的途中就放弃，不先算完。
     */
    fun diff(a: String, b: String, maxEdits: Int = 3_000): List<Piece>? {
        val out = Out()
        return if (compare(a, 0, a.length, b, 0, b.length, maxEdits, out)) out.done() else null
    }

    /** 收集结果：相邻同类的合成一段。 */
    private class Out {
        private val pieces = mutableListOf<Piece>()
        private var kind: Kind? = null
        private val buf = StringBuilder()

        fun add(k: Kind, s: CharSequence) {
            if (s.isEmpty()) return
            if (k != kind) flush()
            kind = k
            buf.append(s)
        }

        fun done(): List<Piece> {
            flush()
            return pieces
        }

        private fun flush() {
            kind?.let { if (buf.isNotEmpty()) pieces += Piece(it, buf.toString()) }
            buf.setLength(0)
            kind = null
        }
    }

    /** 比 a[a0, a1) 和 b[b0, b1)，结果按次序放进 [out]。改动超过 [maxEdits] 时返回假。 */
    private fun compare(a: String, a0: Int, a1: Int, b: String, b0: Int, b1: Int, maxEdits: Int, out: Out): Boolean {
        // 去掉相同的头尾，只比中间。
        var aS = a0
        var bS = b0
        while (aS < a1 && bS < b1 && a[aS] == b[bS]) { aS++; bS++ }
        var aE = a1
        var bE = b1
        while (aE > aS && bE > bS && a[aE - 1] == b[bE - 1]) { aE--; bE-- }
        out.add(Kind.SAME, a.subSequence(a0, aS))
        val n = aE - aS
        val m = bE - bS
        when {
            n == 0 -> out.add(Kind.INSERTED, b.subSequence(bS, bE))
            m == 0 -> out.add(Kind.DELETED, a.subSequence(aS, aE))
            else -> {
                val split = bisect(a, aS, n, b, bS, m, maxEdits)
                when {
                    split != null -> {
                        val (x, y) = split
                        if (!compare(a, aS, aS + x, b, bS, bS + y, maxEdits, out)) return false
                        if (!compare(a, aS + x, aE, b, bS + y, bE, maxEdits, out)) return false
                    }
                    // 一个字都不一样：全删全加。
                    n + m <= maxEdits -> {
                        out.add(Kind.DELETED, a.subSequence(aS, aE))
                        out.add(Kind.INSERTED, b.subSequence(bS, bE))
                    }
                    else -> return false
                }
            }
        }
        out.add(Kind.SAME, a.subSequence(aE, a1))
        return true
    }

    /**
     * 找 a[aS, aS+n) 和 b[bS, bS+m) 最短编辑路径的中点（从两头同时往中间找），返回中点在两段里的位置。
     * 两段没有一个字相同，或者改动超过 [maxEdits]（找到一半还没碰头）时返回空。
     */
    private fun bisect(a: String, aS: Int, n: Int, b: String, bS: Int, m: Int, maxEdits: Int): Pair<Int, Int>? {
        // 前后各走 d 步碰头时，编辑距离约为 2d：超过上限的一半就不用再找了。
        val dMax = minOf((n + m + 1) / 2, maxEdits / 2 + 2)
        val offset = dMax
        val size = 2 * dMax + 2
        val v1 = IntArray(size) { -1 }
        val v2 = IntArray(size) { -1 }
        v1[offset + 1] = 0
        v2[offset + 1] = 0
        val delta = n - m
        // 差的长度是奇数时，从前往后走的那一头先碰上。
        val front = delta % 2 != 0
        var k1start = 0
        var k1end = 0
        var k2start = 0
        var k2end = 0
        for (d in 0 until dMax) {
            // 从前往后。
            var k1 = -d + k1start
            while (k1 <= d - k1end) {
                val k1o = offset + k1
                var x1 = if (k1 == -d || (k1 != d && v1[k1o - 1] < v1[k1o + 1])) v1[k1o + 1] else v1[k1o - 1] + 1
                var y1 = x1 - k1
                while (x1 < n && y1 < m && a[aS + x1] == b[bS + y1]) { x1++; y1++ }
                v1[k1o] = x1
                if (x1 > n) {
                    k1end += 2
                } else if (y1 > m) {
                    k1start += 2
                } else if (front) {
                    val k2o = offset + delta - k1
                    if (k2o in 0 until size && v2[k2o] != -1 && x1 >= n - v2[k2o]) return x1 to y1
                }
                k1 += 2
            }
            // 从后往前。
            var k2 = -d + k2start
            while (k2 <= d - k2end) {
                val k2o = offset + k2
                var x2 = if (k2 == -d || (k2 != d && v2[k2o - 1] < v2[k2o + 1])) v2[k2o + 1] else v2[k2o - 1] + 1
                var y2 = x2 - k2
                while (x2 < n && y2 < m && a[aS + n - x2 - 1] == b[bS + m - y2 - 1]) { x2++; y2++ }
                v2[k2o] = x2
                if (x2 > n) {
                    k2end += 2
                } else if (y2 > m) {
                    k2start += 2
                } else if (!front) {
                    val k1o = offset + delta - k2
                    if (k1o in 0 until size && v1[k1o] != -1) {
                        val x1 = v1[k1o]
                        val y1 = x1 - (k1o - offset)
                        if (x1 >= n - x2) return x1 to y1
                    }
                }
                k2 += 2
            }
        }
        return null
    }
}
