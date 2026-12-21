package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.DigestJob
import com.xycs.lingyuereader.data.ForeshadowMoves
import com.xycs.lingyuereader.data.StoryDigests
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.ChapterRefs
import com.xycs.lingyuereader.data.ChapterTitles
import com.xycs.lingyuereader.data.LEDGER_ASPECTS
import com.xycs.lingyuereader.data.KnowStance
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOrigin
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.SyncGroup
import com.xycs.lingyuereader.data.SyncItem
import com.xycs.lingyuereader.data.SyncPlace
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WordCount
import org.json.JSONArray
import org.json.JSONObject

/**
 * 写作建议的几类。写作建议、去 AI 腔都删了（写作模式 v2 第 7 步）：这几类留着，是写作台体检的线形、颜色按它分
 * （[com.xycs.lingyuereader.ui.suggestColor]），旧设置里存着的（[com.xycs.lingyuereader.data.WorkAssist.suggestKinds]）也照读照存。
 * [CANON]（查设定）以前交给三道审稿的事实关（审读已删）。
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

/** 设定集里 AI 从正文整理出的一条：[existing] 为真时是更新已有的条目。 */
data class BibleProposal(val name: String, val text: String, val existing: Boolean)

/**
 * 写作助手发给模型的话：设定包的 AI（起草、改、精简设定文档，整理人物、检查规则）、整理本章、交接、前情、摘要、从改稿学。
 * 写正文、改正文的请求在 v2 的 [WritingTask] 里（ai/WritingTasks.kt），不在这里。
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
     */
    fun system(title: String, assist: WorkAssist, pack: String? = null): String = buildString {
        append("你是写作软件“灵阅”里的编辑助手，在帮作者写长篇小说")
        if (title.isNotBlank()) append("《").append(title).append("》")
        append("。\n")
        append("- 用简体中文。尊重作者：保留作者的文风、人称、时态和用词习惯，不擅自改变情节和人物设定，不说教。\n")
        append("- 要你改写或续写时，只输出正文本身：不要解释，不要加标题、引号、序号或“修改后：”之类的话，不用 Markdown。\n")
        append("- 一行就是一段，段与段之间换行，不要空行，段首不要空格。\n")
        if (!pack.isNullOrBlank()) append("\n").append(pack).append("\n写的内容不要和这些设定矛盾。\n")
    }

    /** 上一章结尾最多、最少带多少字。 */
    const val ENDING_MAX = 1_500
    const val ENDING_MIN = 800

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

    /** 卡片里的一项写成一行。 */
    private fun line(text: String): String = text.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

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

    /** 从模型回答里取出 JSON 对象：容忍前后多余的话和 ```json 包裹。 */
    private fun json(answer: String): JSONObject {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        if (start < 0 || end <= start) throw AiException("模型没有按格式回答")
        return runCatching { JSONObject(answer.substring(start, end + 1)) }.getOrElse { throw AiException("模型没有按格式回答") }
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
