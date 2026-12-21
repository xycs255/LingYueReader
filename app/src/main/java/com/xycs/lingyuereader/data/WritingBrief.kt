package com.xycs.lingyuereader.data

/**
 * 一个人物：名字、别名（字、小名……）、设定文档里写到他的几段（表格行、列表项、小节）。
 * [later] 是表格里“结局”“下场”“怎么变”这类写后文走向的格子：只给 AI 把握方向，不能写进正文。
 */
data class CharacterEntry(val name: String, val aliases: List<String> = emptyList(), val notes: List<String> = emptyList(), val later: List<String> = emptyList()) {
    val names: List<String> get() = listOf(name) + aliases
}

/**
 * 察觉表里的一条：谁、什么事、从第几章（或第几卷）起。[secret] 是“××这一面”“真相”这类视角人物不知道的格子。
 * 下面几项导入故事账本、和账本比对时用：[what] 只是内容那几格（不带谁、章号、消息来源、视角人物不知道的格子），
 * [holders] 是写明知道的人（小节标题里的人名、“人物”“谁”那一列），[via] 是消息从哪来，
 * [hiddenWhat] 是视角人物不知道的格子（不带前缀），[quote] 是原文那一行、那一项。
 */
data class KnowledgeItem(
    val text: String,
    val who: Set<String>,
    val chapter: Int? = null,
    val volume: Int? = null,
    val secret: String = "",
    val what: String = "",
    val holders: Set<String> = emptySet(),
    val via: String = "",
    val hiddenWhat: String = "",
    val quote: String = "",
)

/**
 * 一条伏笔：什么、第几章埋下、计划第几章回收、回收了没有。[doc]、[line] 记它在哪份文档的哪一行（标为已回收时改那一行）。
 * [closed] 是状态里写了的“第几章回收的”（“已回收（第21章）”）；没写为空。
 */
data class Foreshadow(
    val what: String,
    val planted: Int? = null,
    val payoff: Int? = null,
    val done: Boolean = false,
    val doc: String = "",
    val line: Int = -1,
    val statusColumn: Int = -1,
    val closed: Int? = null,
)

/** 前面一章的摘要（细纲卡里写完以后的那一栏）。[volumeId] 是它在哪一卷：那一卷有卷摘要时，前情用卷摘要替它。 */
data class ChapterSummary(val number: Int, val title: String, val summary: String, val volumeId: String = "", val chapterId: String = "")

/** 本章资料里的一项：哪一类、标题、内容、为什么带上它。 */
data class BriefItem(val group: String, val title: String, val text: String, val reason: String)

/** [ChapterBrief.renderParts] 的一段：哪一种、文字、是哪一项（[Key.ITEM] 时）。 */
data class BriefPart(val key: Key, val text: String, val item: BriefItem? = null) {
    enum class Key { HEAD, ITEM, LEDGER, FORESHADOW, NOT_YET, HIDDEN }
}

/**
 * 写某一章时要带给 AI 的资料：常用文档、出场人物的人物卡、故事账本到这一章为止的快照、到这一章为止知道的事、
 * 到这一章还不该知道的事、没回收的伏笔、提到这一章的细纲和设定。
 */
data class ChapterBrief(
    val chapter: Int,
    val volume: Int,
    val present: List<String>,
    val items: List<BriefItem>,
    val notYet: List<String>,
    val open: List<Foreshadow>,
    val due: List<Foreshadow>,
    /** 作者知道、正文里还不能写出的：出场人物的结局和后文走向、对手的底牌。 */
    val hidden: List<String> = emptyList(),
    /** 故事账本到这一章为止的快照（只有作者知道的已并进 [hidden]，这里不再有）；账本是空的为 null。 */
    val ledger: LedgerSnapshot? = null,
    /** 账本快照最多拼多少字（从本章资料的字数里扣）。 */
    val ledgerLimit: Int = 0,
    /** 账本快照放在 [items] 的第几项前面（前情之后）。 */
    val ledgerAt: Int = 0,
) {
    val isEmpty: Boolean get() = items.isEmpty() && notYet.isEmpty() && open.isEmpty() && due.isEmpty() && hidden.isEmpty() && (ledger == null || ledger.isEmpty)

    /** 账本快照拼成的文字；没有为 null。 */
    val ledgerText: String? get() = ledger?.render(ledgerLimit)

    /** 账本快照拼成的文字，[prose] 为真时是写正文的说法，[refs] 为真时每条带来源编号（审读用，见 [LedgerSnapshot.render]）。 */
    fun ledgerText(prose: Boolean, refs: Boolean = false): String? = ledger?.render(ledgerLimit, prose, refs)

    /**
     * 这一章可以埋的伏笔（写进任务卡）：账本里、伏笔表里还没收的，挑和这一章出场人物、所在地点相关的，最多 [max] 条。
     * 计划这一章收的、过了期该收的不算（那是要收的，不是要埋的）；只有作者知道的不在里面。
     */
    fun seeds(max: Int = SEEDS): List<String> {
        val places = ledger?.states.orEmpty().filter { it.aspect == "位置" && it.text.length in 2..12 }.map { it.text.trimEnd('。') }
        val keys = (present + places).filter { it.length >= 2 }.distinct()
        fun related(subject: String, text: String) = subject in present || keys.any { it in text || it in subject }
        val fromLedger = ledger?.let { s -> s.open - s.due.toSet() - s.overdue.toSet() }.orEmpty()
            .filter { related(it.subject, it.text) }.map { it.text }
        val fromPack = (open - due.toSet()).filter { f -> f.payoff == null || f.payoff > chapter }.filter { related("", it.what) }.map { it.what }
        return (fromLedger + fromPack).map { it.trim().trimEnd('。') }.filter { it.isNotEmpty() }.distinct().take(max)
    }

    /**
     * 写正文时任务卡最后列的“不可违背”（故事账本，到上一章为止）：出场人物最新的位置、身体、身份，数值与持有，
     * 人物现在还不知道的事，各类轮着取，最多 [max] 条，每条不超过 [HARD_LINE] 字。只从写定了的账本来（[ledger] 已经筛过，
     * 见 [StoryLedger.established]），这一章才成立的状态不算；察觉表里的“还不知道”也算上。
     */
    fun hardFacts(max: Int = HARD): List<String> {
        fun short(s: String) = s.trim().let { if (it.length > HARD_LINE) it.take(HARD_LINE - 1) + "…" else it }
        val states = ledger?.states.orEmpty()
            .filter { it.subject.isNotBlank() && it.aspect in HARD_ASPECTS && (it.from ?: 0) < chapter }
            .map { it.subject.trim() + "·" + it.aspect + "：" + it.text.trim().trimEnd('。') }
        val holds = ledger?.holds.orEmpty().map { Holdings.line(it) }
        // 误会不写成“还不知道”（那是后面会误以为的事，见 [LedgerSnapshot.render]）。
        val unknown = ledger?.notYet.orEmpty().filter { it.knowStance != KnowStance.MISTAKEN }
            .map { it.subject.ifBlank { "人物" }.trim() + "还不知道：" + it.knowText.trim().trimEnd('。') } + notYet
        val groups = listOf(states, holds, unknown).map { g -> g.map(::short).distinct() }
        val out = mutableListOf<String>()
        var round = 0
        while (out.size < max && groups.any { it.size > round }) {
            groups.forEach { g -> g.getOrNull(round)?.let { if (out.size < max && it !in out) out += it } }
            round++
        }
        return out
    }

    /**
     * 拼成给 AI 的文字。[prose] 为真时是写正文用的（见 [ChapterBriefs.build] 的 `ahead`）：开头一句只说这是什么，
     * 不讲优先级——写正文的模型拿到“以前面的为准”这类话，只会多一层核对的心思。
     */
    fun render(prose: Boolean = false, waitingMax: Int = Int.MAX_VALUE, refs: Boolean = false): String? =
        if (isEmpty) null else renderParts(prose, waitingMax, refs).joinToString("") { it.text }.trim()

    /**
     * [render] 拆成一段段（开头、每一项、账本、伏笔、察觉、只有作者知道的），连起来去掉首尾空白就是 [render] 的结果。
     * 设定包页“AI 每次带多少”按这个分各类各占多少字，和真正发出去的是同一份文字。
     */
    fun renderParts(prose: Boolean = false, waitingMax: Int = Int.MAX_VALUE, refs: Boolean = false): List<BriefPart> {
        if (isEmpty) return emptyList()
        val parts = mutableListOf<BriefPart>()
        fun part(key: BriefPart.Key, item: BriefItem? = null, build: StringBuilder.() -> Unit) {
            val text = StringBuilder().apply(build).toString()
            if (text.isNotEmpty()) parts += BriefPart(key, text, item)
        }
        // 写正文：故事至今、往卷的卷摘要只在收尾时更新，章与章之间多半一样，放在每章都不一样的开头前面（服务商能按相同开头多缓存一段）。
        val layers = if (!prose) emptySet() else items.indices.filter { items[it].reason == ChapterBriefs.STORY_REASON || items[it].reason == ChapterBriefs.VOLUME_REASON }.toSet()
        layers.forEachIndexed { k, i ->
            val it = items[i]
            part(BriefPart.Key.ITEM, it) {
                if (k == 0) append(LAYERS_HEAD).append('\n')
                if (it.reason == ChapterBriefs.STORY_REASON) append(it.text).append('\n')
                else append("\n【").append(it.title).append("】\n").append(it.text).append('\n')
            }
        }
        part(BriefPart.Key.HEAD) {
            if (layers.isNotEmpty()) append('\n')
            append(
                if (prose) "写第 $chapter 章用得上的资料（出场人物、设定、到这一章为止的进展）：\n"
                else "下面是写第 $chapter 章（第 $volume 卷）要用到的设定资料，按优先级排列；资料之间有冲突时，以前面的为准。\n",
            )
            if (present.isNotEmpty()) append("这一章出场或提到的人物：").append(present.joinToString("、")).append("。\n")
        }
        // 账本是最新进展：放在前情之后、察觉和伏笔之前。
        val ledgerText = ledgerText(prose, refs)
        items.forEachIndexed { i, it ->
            if (i == ledgerAt && ledgerText != null) part(BriefPart.Key.LEDGER) { append('\n').append(ledgerText).append('\n') }
            if (i in layers) return@forEachIndexed
            part(BriefPart.Key.ITEM, it) { append("\n【").append(it.group).append("·").append(it.title).append("】\n").append(it.text).append('\n') }
        }
        if (ledgerAt >= items.size && ledgerText != null) part(BriefPart.Key.LEDGER) { append('\n').append(ledgerText).append('\n') }
        part(BriefPart.Key.FORESHADOW) {
            if (due.isNotEmpty()) {
                append("\n【计划在这一章回收的伏笔】\n")
                due.forEach { append("- ").append(it.what).append(foreshadowWhen(it)).append('\n') }
            }
            val waitingAll = open - due.toSet()
            val waiting = waiting(waitingAll, waitingMax)
            if (waiting.isNotEmpty() && prose) {
                // 写正文：不说计划哪章收（那是后文），只说这一章能做到哪一步。
                append("\n【已经埋下、还没回收的伏笔（后面才收：这一章可以轻轻提一笔，别收、别揭开）】\n")
                waiting.forEach { append("- ").append(it.what).append(it.planted?.let { p -> "（第${p}章埋下）" }.orEmpty()).append('\n') }
            } else if (waiting.isNotEmpty()) {
                append("\n【已经埋下、还没回收的伏笔（别忘了，也别提前揭开）】\n")
                waiting.forEach { append("- ").append(it.what).append(foreshadowWhen(it)).append('\n') }
            }
            if (waitingAll.size > waiting.size) append("- 另有 ").append(waitingAll.size - waiting.size)
                .append(" 条埋下还没收的伏笔没列出（不涉及出场人物、离这一章远），要核对时查伏笔表。\n")
        }
        part(BriefPart.Key.NOT_YET) {
            if (notYet.isNotEmpty()) {
                append(if (prose) "\n【人物现在还不知道的（后面才会知道：这一章别让他们知道或说破，可以留个引子）】\n" else "\n【到这一章为止还没发生、人物还不知道的事（不要让人物提前知道或说破）】\n")
                notYet.forEach { append("- ").append(it).append('\n') }
            }
        }
        part(BriefPart.Key.HIDDEN) {
            if (hidden.isNotEmpty()) {
                append("\n【只有作者知道的（人物的结局和后文走向、对手的底牌）：只用来把握方向，不能写进正文，不能让视角人物知道，旁白也不能说破】\n")
                hidden.forEach { append("- ").append(it).append('\n') }
            }
        }
        return parts
    }

    /**
     * 列出来的“埋下还没收的伏笔”：最多 [max] 条（写正文、审读发给模型的用 [WAITING]）。真机上伏笔表几百条，原样全列，
     * 一份本章资料光伏笔就近两万字，审读、写正文每次都发。先挑写到出场人物的，再挑计划回收最近的（过了期还没收的排最前），
     * 其余只说一句有多少条。列出来的照原来的顺序。默认不限：本章任务里记的那份（进资料指纹）照旧全列，旧审读不因此失效。
     */
    private fun waiting(all: List<Foreshadow>, max: Int): List<Foreshadow> {
        if (all.size <= max) return all
        val keys = present.filter { it.length >= 2 }
        val picked = all.withIndex().sortedWith(compareBy<IndexedValue<Foreshadow>>(
            { f -> if (keys.any { it in f.value.what }) 0 else 1 },
            { f -> f.value.payoff ?: Int.MAX_VALUE },
            { f -> -(f.value.planted ?: 0) },
        )).take(max).map { it.index }.toSet()
        return all.filterIndexed { i, _ -> i in picked }
    }

    companion object {
        /** 任务卡里“这一章可以埋的伏笔”最多几条。 */
        const val SEEDS = 5

        /** 本章资料里“埋下还没收的伏笔”最多列几条（见 [waiting]）。 */
        const val WAITING = 30

        /** 写正文时放在本章资料最前面的故事至今、卷摘要的小标题（见 [renderParts]）。 */
        const val LAYERS_HEAD = "【故事至今】"

        /** 任务卡里“不可违背”最多几条、每条最多几个字（见 [hardFacts]）。 */
        const val HARD = 8
        const val HARD_LINE = 60

        /** “不可违背”里列的人物状态方面。 */
        private val HARD_ASPECTS = setOf("位置", "身体", "身份")

        fun foreshadowWhen(f: Foreshadow): String = listOfNotNull(f.planted?.let { "第${it}章埋下" }, f.payoff?.let { "计划第${it}章回收" })
            .joinToString("，").let { if (it.isEmpty()) "" else "（$it）" }
    }
}

/** 从设定包的文档里认出人物、察觉、伏笔，再按章挑资料。 */
object ChapterBriefs {
    private fun fencedLines(lines: List<String>): BooleanArray = MarkdownFences.mask(lines)
    const val LIMIT = 12_000

    // ---------- 人物 ----------

    /** 列表、加粗里常见的小标签，不是人名。 */
    private val labels = setOf(
        "人物", "主角", "配角", "姓名", "名字", "出身", "性格", "长处", "短处", "外貌", "经历", "关系", "动机", "目标", "弱点", "口头禅",
        "说话", "结局", "下场", "背景", "身份", "定位", "年龄", "备注", "注", "说明", "例", "例如", "想要", "害怕", "标志物", "怎么变",
        "怎么说话", "总规则", "原则", "要点", "注意", "补记", "附", "附注", "处境", "事业", "后续", "作用", "用法", "改动", "变更",
        "人物档案", "人物设定", "人物关系", "核心人物", "主要人物", "次要人物", "角色档案", "角色设定", "角色关系",
        "察觉表", "知情表", "人物知情", "知情状态", "故事账本",
    )
    private val nameChars = Regex("^[\\p{IsHan}·]{1,6}$")
    private val aliasPattern = Regex("(?:^|[，、（(\\s；;])(?:字|小名|乳名|又名|别名|外号|人称|绰号)[：:]?[“「]?(\\p{IsHan}{2,3})")

    /** 写明的称呼：“称呼：顾、顾兄、老顾”（一个字的也算：作者写明了）。 */
    private val calledPattern = Regex("(?:称呼|别称|又称|简称|旁人叫|大家叫)[：:]\\s*([^。\\n|]+)")

    /** 表格里写称呼、别名的列。 */
    private val aliasColumn = Regex("称呼|别称|别名|又名|外号|小名|字号")

    private fun splitNames(cell: String): List<String> =
        cell.split('、', '，', ',', '／', '/', '；', ';', ' ', '　').map { it.trim().trim('“', '”', '「', '」', '"') }
            .filter { it.isNotEmpty() && it.length <= 4 && it.all { ch -> Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN || ch == '·' } }

    /** “林月（原创，药铺女儿）”“**沈默**，字子静”“1. 老周”→ 名字；不像名字就是 null。 */
    internal fun cleanName(raw: String): String? {
        var s = raw.replace("*", "").trim()
        s = s.replace(Regex("^\\d+[.、)）]\\s*"), "")
        s = s.split('（', '(', '：', ':', '，', ',', ' ', '　').first().trim()
        return s.takeIf { nameChars.matches(it) && it !in labels && !it.startsWith("第") && it.length >= 2 }
    }

    private fun aliases(text: String, name: String) =
        (aliasPattern.findAll(text).map { it.groupValues[1] } + calledPattern.findAll(text).flatMap { splitNames(it.groupValues[1]) })
            .filter { it != name }.distinct().toList()

    /**
     * 人物文档里的人物：表格（表头有“人物”“角色”“姓名”的列，一行一人）、
     * 列表项和段落（“- **林月（原创）：** ……”“**林月**：……”，连同下面缩进的几行）、只写名字的小标题。
     * 同一个人写在几处的，合在一起。
     */
    fun characters(docs: List<Pair<String, String>>): List<CharacterEntry> {
        val found = LinkedHashMap<String, MutableList<String>>()
        val later = HashMap<String, MutableList<String>>()
        val called = HashMap<String, MutableList<String>>()
        fun add(name: String?, note: String) {
            if (name == null || note.isBlank()) return
            found.getOrPut(name) { mutableListOf() } += note.trim()
        }
        // 列表项里加粗的不一定是人名（“**出身：**”“**锋芒与越线：**”这类小标签）：带“与、的、及、和、之”的不算，
        // 名字后面带括号注（“林月（原创）”）或者在表格、标题里也出现过的一定算。
        val bullets = mutableListOf<Triple<String, String, Boolean>>()
        for ((documentTitle, text) in docs) {
            MdTable.parse(text).forEach { t ->
                val col = t.column("人物", "角色", "姓名", "名字")
                if (col < 0) return@forEach
                val future = t.header.indices.filter { it != col && futureColumn.containsMatchIn(t.header[it]) }.toSet()
                val aliasCols = t.header.indices.filter { it != col && aliasColumn.containsMatchIn(t.header[it]) }
                t.rows.forEach { row ->
                    fun cells(cols: List<Int>) = cols.filter { t.cell(row, it).isNotBlank() && t.cell(row, it) != "—" }.joinToString("；") { "${t.header[it]}：${t.cell(row, it)}" }
                    val name = cleanName(t.cell(row, col))
                    val note = cells(t.header.indices.filter { it != col && it !in future })
                    add(name, t.cell(row, col) + if (note.isEmpty()) "" else "——$note")
                    val ahead = cells(future.sorted())
                    if (name != null && ahead.isNotEmpty()) later.getOrPut(name) { mutableListOf() } += ahead
                    if (name != null) aliasCols.forEach { c -> called.getOrPut(name) { mutableListOf() } += splitNames(t.cell(row, c)) }
                }
            }
            val lines = text.lines()
            val fenced = fencedLines(lines)
            var i = 0
            while (i < lines.size) {
                if (fenced[i]) { i++; continue }
                val line = lines[i]
                val bold = Regex("^(?:[-*]\\s+)?\\*\\*(.+?)\\*\\*").find(line.trim())
                val top = !line.startsWith(" ") && !line.startsWith("\t")
                if (bold != null && top) {
                    val name = cleanName(bold.groupValues[1])
                    // 连同下面缩进的子项。
                    val block = StringBuilder(line.trim().removePrefix("- ").removePrefix("* "))
                    var j = i + 1
                    while (j < lines.size && !fenced[j] && (lines[j].startsWith(" ") || lines[j].startsWith("\t")) && lines[j].isNotBlank()) {
                        block.append('\n').append(lines[j].trim())
                        j++
                    }
                    if (name != null) {
                        val after = line.substringAfter("**$name", "")
                        val noted = bold.groupValues[1].contains('（') || bold.groupValues[1].contains('(') ||
                            Regex("^[^：:]{0,3}[（(]|^\\*\\*[，,]?(?:字|小名|乳名|又名|别名)").containsMatchIn(after)
                        bullets += Triple(name, block.toString(), noted)
                    }
                    i = j
                    continue
                }
                i++
            }
            // 封面和资料分类的一级标题（“# 长夜人物”“# 反派”）不是人物。
            val headingLines = text.removePrefix("\uFEFF").lines()
            val cover = PackCover.line(headingLines, fenced, documentTitle)
            PackSections.split(text).forEach { s ->
                val name = s.title.let { t -> cleanName(t)?.takeIf { t.replace(Regex("[（(].*"), "").trim().replace("*", "") == it } }
                val person = PackCover.mayBePerson(headingLines, fenced, s.line, cover)
                if (name != null && person && !s.text.trimStart().startsWith("|")) add(name, s.text)
            }
        }
        val confirmed = found.keys.toSet()
        bullets.forEach { (name, note, noted) -> if (noted || name in confirmed || !Regex("[与的及和之]").containsMatchIn(name)) add(name, note) }
        return found.map { (name, notes) ->
            val all = notes.distinct()
            val alias = (all.flatMap { aliases(it, name) } + called[name].orEmpty()).distinct().filter { a -> a != name && a !in found.keys }
            CharacterEntry(name, alias, all, later[name].orEmpty().distinct())
        }
    }

    /** 写后文走向的表头：结局、下场、怎么变、记忆止于、后续…… */
    private val futureColumn = Regex("结局|下场|怎么变|记忆止于|后续|终局|命运|归宿|死于|死因")

    /** 视角人物不知道的表头：“曹操这一面”“对方”“真相”“内心”“底牌”…… */
    private val secretColumn = Regex("这一面|对方|真相|内心|底牌|暗线|作者")

    /** 一段设定里写到后面章节的句子（提到的章号都在 [chapter] 之后）挑出来：返回（现在可用的，后文的）。 */
    internal fun splitByChapter(text: String, chapter: Int): Pair<String, String> {
        val now = StringBuilder()
        val later = StringBuilder()
        Regex("[^。；;\n]+[。；;]?\n?").findAll(text).forEach { m ->
            val refs = ChapterRefs.find(m.value)
            (if (refs.isNotEmpty() && refs.min() > chapter) later else now).append(m.value)
        }
        return now.toString().trim() to later.toString().trim()
    }

    /** 人物在这一章出现几次（名字和别名都算）。 */
    fun mentions(c: CharacterEntry, text: String): Int = c.names.sumOf { n -> count(text, n) }

    private fun count(text: String, word: String): Int {
        if (word.isEmpty()) return 0
        var n = 0
        var at = text.indexOf(word)
        while (at >= 0) {
            n++
            at = text.indexOf(word, at + word.length)
        }
        return n
    }

    // ---------- 察觉 ----------

    private val volumeRef = Regex("第([^卷第\\n]{1,8}?)卷")

    /** “四至五”“十四（二〇九年）”“一（第十三章，本轮新增）”→ 卷号（范围取开头）。 */
    internal fun volumeOf(cell: String): Int? {
        volumeRef.find(cell)?.let { m -> CheckRules.cn(m.groupValues[1].split('至', '-', '—', '、').first().trim())?.let { return it } }
        val head = cell.replace("*", "").split('（', '(').first().split('至', '-', '—', '~', '、').first().trim()
        return CheckRules.cn(head)
    }

    /** 察觉表里写消息来源的表头：“消息从哪来”“来源”“怎么得知”…… */
    private val viaColumn = Regex("从哪|来源|得知|途径|消息")

    /**
     * 察觉表里的条目：表格每行一条（“卷”或“章”那列定时间，小节标题里的人名、“人物”“谁”那一列和行里提到的人名算“谁”）；
     * 列表项里带章号或卷号的也算一条。
     */
    fun knowledge(docs: List<Pair<String, String>>, people: Collection<String>): List<KnowledgeItem> {
        val out = mutableListOf<KnowledgeItem>()
        fun names(text: String) = people.filter { it.length >= 2 && it in text }.toSet()
        for ((documentTitle, text) in docs) {
            val sections = PackSections.split(text, chunk = Int.MAX_VALUE)
            val tables = MdTable.parse(text)
            val lines = text.lines()
            val fenced = fencedLines(lines)
            tables.forEach { t ->
                val firstLine = t.lines.firstOrNull() ?: return@forEach
                val section = sections.lastOrNull { it.line <= firstLine }
                val coverTitle = documentTitle.replace(Regex("\\.(?:md|markdown|txt)$", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("[《》「」\\s]"), "")
                val owners = section?.path.orEmpty().filter {
                    it.replace(Regex("[《》「」\\s]"), "") != coverTitle && !PackCover.looksLikeCategory(it)
                }.mapNotNull { cleanName(it) }.toSet()
                val timeCol = t.column("章", "卷", "时间", "从")
                val secretCols = t.header.indices.filter { it != timeCol && secretColumn.containsMatchIn(t.header[it]) }.toSet()
                val whoCol = t.header.indices.firstOrNull { it != timeCol && it !in secretCols && ("人物" in t.header[it] || "谁" in t.header[it]) } ?: -1
                val viaCol = t.header.indices.firstOrNull { it != timeCol && it != whoCol && it !in secretCols && viaColumn.containsMatchIn(t.header[it]) } ?: -1
                t.rows.forEachIndexed { r, row ->
                    val cell = t.cell(row, timeCol)
                    fun filled(cols: List<Int>) = cols.filter { t.cell(row, it).isNotBlank() && t.cell(row, it) !in setOf("—", "无", "-") }
                    fun cells(cols: List<Int>) = filled(cols).joinToString("；") { "${t.header[it]}：${t.cell(row, it)}" }
                    // 只有一格的直接用那一格，几格的带上表头。
                    fun plain(cols: List<Int>) = filled(cols).let { f -> if (f.size == 1) t.cell(row, f[0]) else cells(f) }
                    val body = cells(t.header.indices.filter { it != timeCol && it !in secretCols })
                    val secret = cells(secretCols.sorted())
                    val chapter = ChapterRefs.find(cell).minOrNull()
                    val volume = if (t.header.getOrNull(timeCol)?.contains("卷") == true) volumeOf(cell) else volumeRef.find(cell)?.let { volumeOf(it.value) }
                    val label = listOfNotNull(volume?.let { "第${it}卷" }, chapter?.let { "第${it}章" }).joinToString("")
                    val head = (if (owners.isEmpty()) "" else owners.joinToString("、") + "，") + (if (label.isEmpty()) "" else "$label：")
                    val listed = t.cell(row, whoCol).split('、', '，', ',', '／', '/', '；', ';').mapNotNull { cleanName(it) }.toSet()
                    out += KnowledgeItem(
                        head + body, owners + listed + names(body), chapter, volume, if (secret.isEmpty()) "" else head + secret,
                        what = plain(t.header.indices.filter { it != timeCol && it != whoCol && it != viaCol && it !in secretCols }),
                        holders = owners + listed,
                        via = t.cell(row, viaCol).takeIf { it !in setOf("—", "无", "-") }.orEmpty(),
                        hiddenWhat = plain(secretCols.sorted()),
                        quote = lines.getOrNull(t.lines[r]).orEmpty().trim(),
                    )
                }
            }
            val inTable = tables.flatMap { it.lines }.toSet()
            lines.forEachIndexed { i, raw ->
                val line = raw.trim()
                if (fenced[i] || i in inTable || line.startsWith("|") || line.startsWith("#") || !Regex("^(?:[-*]|\\d+[.、])\\s*").containsMatchIn(line)) return@forEachIndexed
                val chapter = ChapterRefs.find(line).minOrNull()
                val volume = volumeRef.find(line)?.let { volumeOf(it.value) }
                if (chapter == null && volume == null) return@forEachIndexed
                val body = line.replace(Regex("^(?:[-*]|\\d+[.、])\\s*"), "").replace("**", "")
                out += KnowledgeItem(body, names(body), chapter, volume, what = body, quote = line)
            }
        }
        return out
    }

    // ---------- 伏笔 ----------

    private val doneWords = Regex("已回收|已兑现|已揭|已完成|✓|✔")

    /** “已回收（第21章）”里写的第几章回收的：回收字样后面的第一个章号；没写为空。 */
    private fun closedAt(text: String): Int? = doneWords.find(text)?.let { m -> ChapterRefs.find(text.substring(m.range.last + 1)).firstOrNull() }

    /** 伏笔表：表格（伏笔、埋下、回收、状态几列）或列表项（“- 玉佩：第3章埋，第20章回收”）。 */
    fun foreshadows(docs: List<Pair<String, String>>): List<Foreshadow> {
        val out = mutableListOf<Foreshadow>()
        for ((doc, text) in docs) {
            val tables = MdTable.parse(text)
            tables.forEach { t ->
                val whatCol = t.column("伏笔", "线索", "物件", "内容", "什么").takeIf { it >= 0 } ?: 0
                val plantCol = t.column("埋", "铺", "出现")
                val payCol = t.column("回收", "兑现", "揭", "收")
                val stateCol = t.column("状态", "进度", "回收了")
                if (plantCol < 0 && payCol < 0) return@forEach
                t.rows.forEachIndexed { r, row ->
                    val what = t.cell(row, whatCol).replace("**", "")
                    if (what.isBlank()) return@forEachIndexed
                    out += Foreshadow(
                        what,
                        ChapterRefs.find(t.cell(row, plantCol)).minOrNull() ?: t.cell(row, plantCol).toIntOrNull(),
                        ChapterRefs.find(t.cell(row, payCol)).minOrNull() ?: t.cell(row, payCol).toIntOrNull(),
                        doneWords.containsMatchIn(t.cell(row, stateCol)) || doneWords.containsMatchIn(t.cell(row, payCol)),
                        doc,
                        t.lines[r],
                        stateCol,
                        closedAt(t.cell(row, stateCol)) ?: closedAt(t.cell(row, payCol)),
                    )
                }
            }
            val inTable = tables.flatMap { it.lines }.toSet()
            val lines = text.lines()
            val fenced = fencedLines(lines)
            lines.forEachIndexed { i, raw ->
                val line = raw.trim()
                if (fenced[i] || i in inTable || !Regex("^[-*]\\s+").containsMatchIn(line)) return@forEachIndexed
                val refs = ChapterRefs.find(line)
                if (refs.isEmpty()) return@forEachIndexed
                val body = line.replace(Regex("^[-*]\\s+"), "").replace("**", "")
                val what = body.split('：', ':', '（', '(').first().trim().ifEmpty { body }
                out += Foreshadow(what, refs.first(), refs.getOrNull(1), doneWords.containsMatchIn(line), doc, i, closed = closedAt(line))
            }
        }
        return out
    }

    /** 标为已回收：表格改“状态”那格（没有状态列就在表头、分隔行和这一行最后补一列“状态”），列表项在行尾加“（已回收）”。 */
    fun markDone(text: String, f: Foreshadow, chapter: Int?): String {
        val lines = text.lines()
        if (f.line !in lines.indices) return text
        val mark = "已回收" + (chapter?.let { "（第${it}章）" } ?: "")
        val table = MdTable.parse(text).firstOrNull { f.line in it.lines }
        return if (table != null) {
            if (f.statusColumn >= 0) return MdTable.setCell(text, f.line, f.statusColumn, mark)
            // 只补这一行的话，多出的那格在表头之外，读的时候读不到：表头和分隔行也补上。
            val col = table.header.size
            val head = table.lines.first() - 2
            val withHeader = MdTable.setCell(MdTable.setCell(text, head, col, "状态"), head + 1, col, "---")
            MdTable.setCell(withHeader, f.line, col, mark)
        } else {
            lines.toMutableList().also { it[f.line] = it[f.line].trimEnd() + "（$mark）" }.joinToString("\n")
        }
    }

    // ---------- 按章挑资料 ----------

    private val structured = setOf(PackKind.CHARACTER, PackKind.AWARENESS, PackKind.FORESHADOW, PackKind.RULES)

    /** 写作规范、称谓与语气另外节选，不进按块挑的资料。 */
    private val styleKinds = setOf(PackKind.STYLE, PackKind.VOICE)

    /** 总纲、卷纲细纲：写正文时不挑（本章细纲在任务卡里，前面的章有前情，后面的是剧透）。 */
    private val plans = setOf(PackKind.OUTLINE, PackKind.VOLUME)

    /** 人物卡最多带几个（出场多的在前，其余只列名字）。 */
    const val MAX_CHARACTERS = 8

    /** 常用文档在这个字数以内的整份带上；更长的切块，和别的文档一起按这一章挑。 */
    const val SMALL_DOC = 2_500

    /** 按块挑的资料，分数到这个才带上。 */
    private const val MIN_SCORE = 2.5

    /** 写正文时“人物还不知道的事”最多列几条。 */
    private const val PROSE_NOT_YET = 6

    /** 写正文时按块挑的门槛高一些：只带和这一章真有关的，别的让模型需要时自己查。 */
    private const val PROSE_MIN_SCORE = 3.5

    /** 写全书结局、后文走向的小节标题。 */
    internal val endingTitle = Regex("结局|终局|尾声|大结局|后文走向|全书走向")

    /** 写结局、谜底的句子。 */
    private val endingWords = Regex("结局|终局|谜底|最后的真相")

    /** 写人物、事情后来怎样的条目（“- 变化：……”“**结局：**……”）。 */
    private val laterLabel = Regex("^\\s*(?:[-*+]\\s*)?(?:\\*\\*)?(?:变化|怎么变|结局|下场|后续|终局|命运|归宿|走向|人物弧光?|成长线)(?:\\*\\*)?[：:]")

    /**
     * 写正文时用，防剧透：一段设定里只留到第 [chapter] 章（第 [volume] 卷）为止的。写到后面任何一章、后面任何一卷的句子，
     * 写结局、谜底的句子，写人物后来怎样的条目（“变化：”“结局：”）都去掉。
     */
    internal fun upTo(text: String, chapter: Int, volume: Int): String = buildString {
        val kept = text.lines().filterNot { laterLabel.containsMatchIn(it) }.joinToString("\n")
        upToSentence.findAll(kept).forEach { m ->
            val chapters = ChapterRefs.find(m.value)
            val volumes = PackRanking.volumes(m.value)
            val later = chapters.any { it > chapter } || volumes.any { it > volume } || endingWords.containsMatchIn(m.value)
            // 去掉的一句是一行的末尾时，换行留着，下一行不接到上一行后面。
            if (!later) append(m.value) else if (m.value.endsWith("\n")) append('\n')
        }
    }.replace(blankLines, "\n").trim()

    private val upToSentence = Regex("[^。；;\n]+[。；;]?\n?")
    private val blankLines = Regex("\n{2,}")

    /** 挑资料时文档的先后：优先级、类别、标题。 */
    internal fun sortDocs(docs: List<Pair<PackDoc, String>>): List<Pair<PackDoc, String>> =
        docs.filter { it.second.isNotBlank() }.sortedWith(compareBy({ it.first.priority }, { it.first.kind.ordinal }, { it.first.title }))

    /** 人物从人物档案认；称谓与语气文档里写到的人（怎么说话、怎么称呼）也并进来。[sorted] 是 [sortDocs] 排好的。 */
    internal fun characterList(sorted: List<Pair<PackDoc, String>>, prep: BriefPrep? = null): List<CharacterEntry> {
        val input = sorted.filter { it.first.kind == PackKind.CHARACTER || it.first.kind == PackKind.VOICE }.map { it.first.title to it.second }
        return prep?.memo("characters", input, null) { characters(input) } ?: characters(input)
    }

    /** 本章出场的人物和出现次数（细纲卡加正文里数），多的在前。挑资料只用到正文的这一点（加上结尾那段比用词）。 */
    internal fun presence(characters: List<CharacterEntry>, card: String, text: String): List<Pair<CharacterEntry, Int>> {
        val scope = "$card\n$text"
        return characters.map { it to mentions(it, scope) }.filter { it.second > 0 }.sortedByDescending { it.second }
    }

    /**
     * 挑第 [chapter] 章（第 [volume] 卷）要带的资料。[text] 是这一章的正文，[card] 是细纲卡的文字（出场人物也从这里认），
     * [query] 是拿来比用词的（细纲卡、前一两章的细纲或摘要、正文结尾），[skip] 是细纲卡里已经有的段落（不再重复带）。
     * 先放短的常用文档，再放写作规范节选（[style] 为真时）、前情、故事账本的快照（[ledger] 不为空时）、
     * 出场人物的人物卡、到这一章为止知道的事和伏笔，最后把其余文档切块，按写没写到这一章、写没写到出场人物、
     * 和细纲用词重合多少打分，分高的先放。察觉表、伏笔表里和账本重复的条目不再列（账本优先）。
     */
    fun build(
        docs: List<Pair<PackDoc, String>>,
        text: String,
        card: String,
        chapter: Int,
        volume: Int,
        limit: Int = LIMIT,
        summaries: List<ChapterSummary> = emptyList(),
        query: String = card,
        skip: List<String> = emptyList(),
        style: Boolean = false,
        ledger: List<LedgerEntry> = emptyList(),
        /**
         * 带不带后文：为假时（写正文）不带本章之后的章节细纲、后面卷的细纲、全书结局和“只有作者知道的”，
         * 总纲、卷纲细纲整份不挑（本章细纲在任务卡里，前面的章有前情），别的资料里只写到后面的句子也去掉。
         */
        ahead: Boolean = true,
        /** 只跟设定包这一版有关的中间结果（切块、二元组、人物表），[PackSources.prep] 里记着；为空时现算。 */
        prep: BriefPrep? = null,
        /** 分层前情：故事至今、往卷的卷摘要（[StoryDigests.layers]，只含本章之前的）。为空时前情照旧只用章摘要。 */
        layers: PastLayers? = null,
        /**
         * 写正文时系统提示开头放的写作规范按多少字挑（[styleFor] 不传出场人物，每章一样）：不为空时，写到出场人物、
         * 开头没挑进去的小节随本章资料带上（[styleForCast]）。[styleDocs] 是开头挑的那几份（为空用 [docs] 里的）。
         */
        proseStyle: Int? = null,
        styleDocs: List<Pair<PackDoc, String>>? = null,
    ): ChapterBrief {
        val items = mutableListOf<BriefItem>()
        val hidden = mutableListOf<String>()
        var left = limit
        val sorted = sortDocs(docs)
        val characters = characterList(sorted, prep)
        val present = presence(characters, card, text).map { it.first }
        val presentNames = present.map { it.name }

        // 一、短的常用文档整份带上；长的切块和别的文档一起挑（只截开头多半是说明和原则，用不上）。
        // 这一章还认不出人物时，短的人物文档也整份带。
        var budget = limit / 4
        val whole = mutableSetOf<String>()
        sorted.filter { (d, t) ->
            d.always && (d.kind !in structured || (d.kind == PackKind.CHARACTER && present.isEmpty())) && d.kind !in styleKinds && t.trim().length <= SMALL_DOC &&
                (ahead || d.kind !in plans)
        }.forEach { (d, t) ->
            val body = if (ahead) t.trim() else upTo(t, chapter, volume)
            if (body.isEmpty()) return@forEach
            if (body.length > budget) return@forEach
            items += BriefItem(d.kind.label, d.title, body, "常用（优先级 ${d.priority}）")
            whole += d.id
            budget -= body.length
            left -= body.length
        }
        // 写作规范、称谓与语气：节选（写到出场人物的小节、后补的小节优先）。写正文、写法关另外带全，这里不重复。
        if (style) {
            val rules = styleFor(sorted.filter { it.first.kind in styleKinds }, presentNames, minOf(STYLE_IN_BRIEF, left / 5))
            if (rules.isNotBlank()) {
                items += BriefItem("写作规范", "节选", rules, "写作规范、称谓与语气")
                left -= rules.length
            }
        }
        // 写正文：写作规范在系统提示开头，太长按小节挑时不看出场人物（每章一样，能缓存）；写到出场人物、开头没挑进去的小节在这里补上。
        if (proseStyle != null) {
            val rules = styleForCast(styleDocs ?: sorted.filter { it.first.kind in styleKinds }, presentNames, proseStyle, minOf(STYLE_IN_BRIEF, left / 4))
            if (rules.isNotBlank()) {
                items += BriefItem("写作规范", "节选", rules, "写作规范、称谓与语气里写到出场人物的")
                left -= rules.length
            }
        }

        // 二、前情：最近几章的摘要，更早的章里写到出场人物的也带（离这一章近的在前）。
        val before = summaries.filter { it.number < chapter && it.summary.isNotBlank() }.sortedByDescending { it.number }
        if (layers == null || layers.isEmpty) {
            val recent = before.take(RECENT_SUMMARIES)
            val older = before.drop(RECENT_SUMMARIES).filter { s -> presentNames.any { it in s.summary } }
            var pastBudget = left / 4
            (recent + older).forEach { s ->
                if (pastBudget <= 100) return@forEach
                val body = cut(s.summary.trim(), minOf(pastBudget, 600))
                items += BriefItem("前情", "第 ${s.number} 章 ${s.title}".trim(), body, if (s in recent) "最近几章" else "写到" + presentNames.filter { it in s.summary }.joinToString("、"))
                pastBudget -= body.length
                left -= body.length
            }
        } else {
            left -= layered(items, before, layers, presentNames, left / 4)
        }

        // 故事账本：到这一章为止的快照，是最新进展，紧跟前情。最多占剩下的三分之一、不超过 LEDGER_LIMIT。
        // 只有作者知道的条目并进 hidden，放在最前面（账本优先），快照里不再重复。
        // 数值与持有取到上一章末为止（和整理时的 [ChapterSyncs.ledgerView] 一个口径）：本章已经整理入账的期末是本章写完的结果，
        // 当成“以这里为准”的现值给 AI，会把本章里的突破、花销提前写出来。
        val snapshot = if (ledger.isEmpty()) null else present.flatMap { it.names }.let { names ->
            StoryLedger.snapshot(ledger, chapter, volume, names).copy(holds = StoryLedger.snapshot(ledger, chapter - 1, volume, names).holds)
        }
        val ledgerAt = items.size
        val ledgerLimit = minOf(LEDGER_LIMIT, left / 3)
        val shown = snapshot?.copy(secrets = emptyList())?.takeIf { !it.isEmpty }
        val ledgerText = shown?.render(ledgerLimit, prose = !ahead)
        ledgerText?.let { left -= it.length }
        if (ahead) snapshot?.secrets?.forEach { e -> hidden += (if (e.subject.isNotBlank()) e.subject + "——" else "") + cut(e.text, 300) }
        // 只用本章实际展示的快照替代察觉表。快照被预算截短时，保守保留察觉表，避免删掉恰好没列出的那条。
        // 审读（不是写正文）还会按同一上限带来源编号再拼一遍（[ChapterBrief.ledgerText] 的 refs）：每条长出原句和编号，
        // 末尾的知情、还不知道可能放不下，所以两种拼法都放得下、都列出了这一条才算。
        val refsText = if (ahead) shown?.render(ledgerLimit, refs = true) else ledgerText
        fun listed(e: LedgerEntry) = ledgerText?.contains(e.text) == true && refsText?.contains(e.text) == true
        val completeSnapshot = shown?.takeIf { (it.render(Int.MAX_VALUE)?.length ?: 0) <= ledgerLimit &&
            (!ahead || (it.render(Int.MAX_VALUE, refs = true)?.length ?: 0) <= ledgerLimit) }
        val ledgerKnow = completeSnapshot?.known.orEmpty().filter(::listed)
        val ledgerNotYet = completeSnapshot?.notYet.orEmpty().filter { it.until == null || it.until > chapter }.filter(::listed)
        val ledgerSecret = ledger.filter { it.secret }.map { it.text }
        val ledgerPromise = ledger.filter { it.kind == LedgerKind.PROMISE }.map { it.text }
        fun hide(h: String) {
            if (ahead && ledgerSecret.none { same(it, h) }) hidden += h
        }

        // 三、出场人物的人物卡：出现次数多的在前。写到后面章节的句子、“结局”“怎么变”这类格子另列为只有作者知道的。
        var charBudget = left / 3
        present.take(MAX_CHARACTERS).forEach { c ->
            if (charBudget <= 100) return@forEach
            val (now, later) = splitByChapter(c.notes.joinToString("\n"), chapter)
            val body = cut(if (ahead) now else upTo(now, chapter, volume), minOf(charBudget, 800))
            items += BriefItem("人物", c.name, body, "本章出场" + if (c.aliases.isEmpty()) "" else "（也叫${c.aliases.joinToString("、")}）")
            charBudget -= body.length
            left -= body.length
            (c.later + listOf(later)).filter { it.isNotBlank() }.forEach { hide(c.name + "——" + cut(it, 300)) }
        }

        // 三、察觉：出场人物到这一章为止知道的（离这一章近的在前），以及还不该知道的。
        val allNames = characters.flatMap { it.names }
        val canonical = characters.flatMap { c -> c.names.map { it to c.name } }.toMap()
        fun people(names: Collection<String>): Set<String> = names
            .map { it.replace(Regex("[《》「」“”\\s*]"), "") }
            .filter { it.isNotBlank() && (canonical.isEmpty() || it in canonical) }
            .map { canonical[it] ?: it }.toSet()
        fun holders(k: KnowledgeItem): Set<String> = people(k.holders).ifEmpty { people(k.who) }
        fun subject(e: LedgerEntry): Set<String> = people(e.subject.split('、', '，', ',', '／', '/', '；', ';'))
        val knowledgeDocs = sorted.filter { it.first.kind == PackKind.AWARENESS }.map { it.first.title to it.second }
        val knowledge = prep?.memo("knowledge", knowledgeDocs, allNames) { knowledge(knowledgeDocs, allNames) } ?: knowledge(knowledgeDocs, allNames)
        fun reached(k: KnowledgeItem) = k.chapter?.let { it <= chapter } ?: k.volume?.let { it <= volume } ?: true
        val presentAll = present.flatMap { it.names }.toSet()
        // 同一事实由不同人物知道，不能互相替代；一行写了多人时，只有每个人都已在快照中才整行省去。
        // 已知与尚未知分开匹配：未生效或已经失效的账本记录不能吞掉人物当前的知情。
        fun inLedger(k: KnowledgeItem): Boolean {
            val candidates = if (reached(k)) ledgerKnow else ledgerNotYet.filter { it.from == k.chapter && (it.from != null || it.volume == k.volume) }
            val matching = candidates.filter { same(it.text, k.what.ifBlank { k.text }) || same(it.text, k.text) }
            val who = holders(k)
            return if (who.isEmpty()) matching.any { it.subject.isBlank() }
            else who.all { name -> matching.any { name in subject(it) } }
        }
        val relevant = knowledge.filter { k -> k.who.isEmpty() || k.who.any { it in presentAll } }
        val reachedAll = relevant.filter(::reached).sortedByDescending { it.chapter ?: ((it.volume ?: 0) * 1000) }
        reachedAll.filter { it.secret.isNotBlank() && ledgerSecret.none { s -> same(s, it.hiddenWhat.ifBlank { it.secret }) } }
            .take(8).forEach { hide(cut(it.secret, 200)) }
        val known = reachedAll.filterNot(::inLedger)
        var knowBudget = left / 3
        val knownText = StringBuilder()
        known.forEach { k ->
            val line = "- " + cut(k.text, 300) + "\n"
            if (knowBudget - line.length < 0) return@forEach
            knownText.append(line)
            knowBudget -= line.length
        }
        if (knownText.isNotEmpty()) {
            items += BriefItem("察觉", "到第 $chapter 章为止知道的", knownText.toString().trim(), "出场人物的察觉表")
            left -= knownText.length
        }
        val notYet = if (ahead) relevant.filterNot(::reached).filterNot(::inLedger)
            .sortedBy { it.chapter ?: ((it.volume ?: 0) * 1000) }
            .take(12)
            .map { cut(it.text, 160) }
        // 写正文：只说出场人物现在还不知道什么，不带章号（带了就是告诉模型后面第几章发生什么），也不列别人的。
        else relevant.filterNot(::reached).filterNot(::inLedger)
            .sortedBy { it.chapter ?: ((it.volume ?: 0) * 1000) }
            .mapNotNull { k ->
                // 只认写明了“谁”的（人物那一列、小节标题）；没写明的，正文里提到的人不一定是不知道的那个。
                val who = people(k.holders).filter { it in presentNames }
                if (who.isEmpty()) null else who.joinToString("、") + "还不知道：" + cut(k.what.ifBlank { k.text }, 120)
            }
            .distinct().take(PROSE_NOT_YET)
        left -= notYet.sumOf { it.length }

        // 四、伏笔：埋下了还没回收的；计划这一章回收的另列。
        val foreshadowDocs = sorted.filter { it.first.kind == PackKind.FORESHADOW }.map { it.first.title to it.second }
        val foreshadows = (prep?.memo("foreshadows", foreshadowDocs, null) { foreshadows(foreshadowDocs) } ?: foreshadows(foreshadowDocs))
            .filter { f -> ledgerPromise.none { same(it, f.what) } }
        val open = foreshadows.filter { !it.done && (it.planted ?: 0) <= chapter }
        val due = open.filter { it.payoff == chapter }
        left -= open.sumOf { it.what.length + 20 }

        // 五、其余文档切块打分：写到这一章（单独写到的最算数，大范围几乎不算）、写到出场人物、和细纲卡用词重合。
        val skipKeys = skip.map { it.replace(Regex("\\s"), "").take(24) }.filter { it.length >= 4 }
        // 账本导出的那份资料和上面的快照重复，账本不空时不再挑。
        val pool = sorted.filter { (d, _) -> d.id !in whole && d.kind !in structured && d.kind !in styleKinds && (ledger.isEmpty() || d.title != LEDGER_EXPORT_TITLE) &&
            (ahead || d.kind !in plans) }.flatMap { (d, t) ->
            // 切块、每块的二元组、章号卷号只跟设定包有关，按版本记住（[BriefPrep]）：以前每次请求都把整包重切、重算一遍。
            (prep?.units(d, t) ?: BriefPrep.unitsOf(d, t)).filter { u -> skipKeys.none { it in u.flat } }
                .let { units -> if (ahead) units else units.filter { u -> !u.ending } }
        }
        val lexicon = prep?.lexicon(pool) ?: BriefPrep.UnitLexicon(pool)
        val asked = BriefPrep.codes(query)
        val ranked = pool.mapNotNull { p ->
            val d = p.doc
            val u = p.unit
            val head = p.head
            val refs = p.refs
            val (chapterScore, chapterWhy) = PackRanking.chapterScore(refs, chapter)
            val names = presentNames.filter { it in u.text }.take(3)
            val similar = minOf(4.0, lexicon.overlap(p.grams, asked) * 2.0)
            var score = chapterScore + names.size * 0.8 + similar + (7 - d.priority) * 0.2 + if (d.always) 0.5 else 0.0
            // 别的卷（标题、粗体小标题里写着“第七卷”）：前面的卷少算，后面隔了一卷以上的是后文，不带。
            val volumes = p.headVolumes
            if (volumes.isNotEmpty() && volume !in volumes) {
                if (volumes.all { it > volume + 1 }) return@mapNotNull null
                score -= if (volumes.all { it < volume }) 1.5 else 0.5
            }
            // 正文里只说到后面隔了一卷以上的（“第十一至十二卷”），多半是后文。
            val mentioned = p.textVolumes
            if (volumes.isEmpty() && mentioned.isNotEmpty() && mentioned.all { it > volume + 1 }) score -= 1.5
            // 只写到远处几章的：离这一章远的少算，只写后面几章的多半是后文，也少算。
            if (chapterScore == 0.0 && refs.isNotEmpty()) {
                if (refs.minOf { r -> if (chapter < r.first) r.first - chapter else chapter - r.last } > 10) score -= 2.0
                if (refs.all { it.first > chapter + 3 }) score -= 2.0
            }
            // 写正文：只写到后面的章、后面的卷的块不带。
            if (!ahead && ((refs.isNotEmpty() && refs.all { it.first > chapter }) || (volumes.isNotEmpty() && volumes.all { it > volume }))) return@mapNotNull null
            if (score < if (ahead) MIN_SCORE else PROSE_MIN_SCORE) return@mapNotNull null
            val why = chapterWhy ?: if (names.isNotEmpty()) "写到" + names.joinToString("、") else "和本章细纲相关"
            Triple(score, d to u, why)
        }.sortedWith(compareByDescending<Triple<Double, Pair<PackDoc, PackUnit>, String>> { it.first }.thenBy { it.second.first.priority })
        ranked.forEach { (_, du, why) ->
            val (d, u) = du
            if (left <= 200) return@forEach
            val body = cut(if (ahead) u.text else upTo(u.text, chapter, volume), minOf(left, 1_500))
            if (body.isEmpty()) return@forEach
            items += BriefItem(d.kind.label, (listOf(d.title) + u.path).joinToString(" › "), body, why)
            left -= body.length
        }
        // 只有作者知道的也算字数，限一段，不挤掉别的。
        val hiddenCut = mutableListOf<String>()
        var hiddenBudget = minOf(1_500, maxOf(left, 300))
        hidden.forEach { h ->
            if (hiddenBudget - h.length < 0) return@forEach
            hiddenCut += h
            hiddenBudget -= h.length
        }
        return ChapterBrief(chapter, volume, presentNames, items, notYet, open, due, hiddenCut, shown, ledgerLimit, ledgerAt)
    }

    /** 账本快照最多拼多少字。 */
    const val LEDGER_LIMIT = 4_000

    /** 两段文字说的是同一件事：规范化以后相同，或一方包含另一方（短的那段至少两个字）。比对账本和设定包用。 */
    internal fun same(a: String, b: String): Boolean {
        val x = ChapterSyncs.normalize(a)
        val y = ChapterSyncs.normalize(b)
        if (x.isEmpty() || y.isEmpty()) return false
        // 包含也算重复，但短的一方要够长、占长的一方的四成以上：只写“玉佩”的一条不能把所有提到玉佩的都去掉。
        val short = minOf(x.length, y.length)
        return x == y || (short >= 4 && short * 5 >= maxOf(x.length, y.length) * 2 && (x in y || y in x))
    }

    /**
     * 写作规范、称谓与语气太长时节选：每份不超过剩下的字数就整份带；超了就按小节挑——
     * 先挑写到出场人物（[present]）的小节，再从后往前挑（规范后面写的多是新补充、以它为准的），按原来的顺序拼回去。
     * 写正文的系统提示开头不传出场人物（每章一样，服务商能按相同开头缓存）：写到出场人物、没挑进去的小节随本章资料带（[styleForCast]）。
     */
    fun styleFor(docs: List<Pair<PackDoc, String>>, present: Collection<String>, limit: Int = STYLE_LIMIT): String = buildString {
        stylePicks(docs, present, limit).forEach { p ->
            if (p.picked == null) {
                append("【").append(p.doc.title).append("】\n").append(p.text).append("\n\n")
            } else {
                append("【").append(p.doc.title).append("（节选）】\n")
                p.picked.forEach { i -> append("## ").append(p.sections[i].path.joinToString(" › ")).append('\n').append(p.sections[i].text).append("\n\n") }
            }
        }
    }.trim()

    /**
     * 写作规范、称谓与语气里写到出场人物（[present]）、却没挑进 [styleFor]（不传出场人物、上限 [shown]，即写正文系统提示开头那份）的小节，
     * 至多 [limit] 字。规范整份都放进开头了就是空的。
     */
    fun styleForCast(docs: List<Pair<PackDoc, String>>, present: Collection<String>, shown: Int, limit: Int): String {
        val names = present.filter { it.length >= 2 }
        if (names.isEmpty() || limit <= 200) return ""
        val inHead = stylePicks(docs, emptyList(), shown).associateBy { it.doc.id }
        val out = StringBuilder()
        var left = limit
        docs.filter { it.second.isNotBlank() }.sortedBy { it.first.priority }.forEach { (d, t) ->
            val head = inHead[d.id]
            if (head != null && head.picked == null) return@forEach
            val sections = head?.sections ?: PackSections.split(t.trim())
            val picked = mutableListOf<Int>()
            sections.indices.filter { i -> i !in head?.picked.orEmpty() && names.any { it in sections[i].text } }.forEach { i ->
                val n = sections[i].text.length + 20
                if (n <= left) { picked += i; left -= n }
            }
            if (picked.isEmpty()) return@forEach
            out.append("【").append(d.title).append("（节选）】\n")
            picked.forEach { i -> out.append("## ").append(sections[i].path.joinToString(" › ")).append('\n').append(sections[i].text).append("\n\n") }
        }
        return out.toString().trim()
    }

    /** [styleFor] 挑出来的一份：整份带（[picked] 为空）或带其中几节（小节的下标，按原来的顺序）。 */
    private class StylePick(val doc: PackDoc, val text: String, val sections: List<PackSection>, val picked: Set<Int>?)

    private fun stylePicks(docs: List<Pair<PackDoc, String>>, present: Collection<String>, limit: Int): List<StylePick> {
        val out = mutableListOf<StylePick>()
        var left = limit
        docs.filter { it.second.isNotBlank() }.sortedBy { it.first.priority }.forEach { (d, t) ->
            if (left <= 200) return@forEach
            val text = t.trim()
            if (text.length <= left) {
                out += StylePick(d, text, emptyList(), null)
                left -= text.length
                return@forEach
            }
            val sections = PackSections.split(text)
            val picked = sortedSetOf<Int>()
            var budget = left
            fun take(i: Int) {
                val n = sections[i].text.length + 20
                if (i !in picked && n <= budget) { picked += i; budget -= n }
            }
            sections.indices.filter { i -> present.any { it.length >= 2 && it in sections[i].text } }.forEach(::take)
            sections.indices.reversed().forEach(::take)
            if (picked.isEmpty()) return@forEach
            out += StylePick(d, text, sections, picked)
            left = budget
        }
        return out
    }

    /** 写作规范最多带多少字。 */
    const val STYLE_LIMIT = 12_000

    /** 本章资料里带的写作规范节选（改稿、灵感这些不另带规范的时候用）。 */
    const val STYLE_IN_BRIEF = 2_500

    /** 带上的前情摘要：前面这几章的都带。 */
    const val RECENT_SUMMARIES = 5

    /** 分层前情里，卷首几章也至少带紧挨着的这几章摘要（上一卷有卷摘要时，最近几章就只剩卷首这一两章了）。 */
    const val MIN_RECENT = 2

    /** 分层前情里，更早写到出场人物的章摘要最多带几条：往卷已经有卷摘要、全书有故事至今，只补分量最重的几条。 */
    const val OLDER_MAX = 3

    /** 前情里分层的那几项的说明（[BriefItem.reason]），排序、界面上认它们用。 */
    const val STORY_REASON = "全书梗概"
    const val VOLUME_REASON = "往卷摘要"
    const val GAP_REASON = "卷摘要还没汇总到"

    /**
     * 分层前情：按“故事至今 → 往卷的卷摘要 → 本卷最近几章的章摘要 → 更早写到出场人物的章摘要”的顺序放进 [items]，
     * 返回一共用了多少字。总共不超过 [budget]（和只用章摘要时同一个上限：前情只会更省，不会更多）。
     * 字数紧时先保最近几章（接得上），再保故事至今、离得近的卷，最后才是写到出场人物的旧章。
     * 卷摘要盖到的章（[VolumeLayer.chapters]），章摘要不再单列（卷摘要替它们，不叠加）；卷首章仍带上一卷最后 [MIN_RECENT] 章。
     * 往卷里卷摘要没盖到的章（卷摘要没汇总成、没汇总全，下次收尾再补）照旧带章摘要，排在卷摘要后面，前情不断档。
     */
    private fun layered(items: MutableList<BriefItem>, before: List<ChapterSummary>, layers: PastLayers, presentNames: List<String>, budget: Int): Int {
        // 按章算盖没盖到：卷摘要只汇总了这一卷的一部分章时，没汇总进去的章不能跟着整卷去掉。
        val coveredIds = layers.volumes.flatMap { it.chapters }.toSet()
        val wholeVolumes = layers.volumes.filter { it.chapters.isEmpty() }.map { it.volumeId }.toSet()
        val layerVolumes = layers.volumes.map { it.volumeId }.toSet()
        fun covered(s: ChapterSummary) = if (s.chapterId.isEmpty()) s.volumeId.isNotEmpty() && s.volumeId in layerVolumes
            else s.chapterId in coveredIds || s.volumeId in wholeVolumes
        val open = before.filter { !covered(it) }
        // 最近几章只在紧挨着本章的那几章里挑：中间隔着一卷有卷摘要的，更早那卷的章不算“最近”。
        var recent = before.take(RECENT_SUMMARIES).filter { it in open }
        if (recent.size < MIN_RECENT) recent = (recent + before.filter { it !in recent }.take(MIN_RECENT - recent.size)).sortedByDescending { it.number }
        val gap = open.filter { it !in recent && it.volumeId in layers.past }
        val older = open.filter { it !in recent && it !in gap && presentNames.any { n -> n in it.summary } }
            .sortedByDescending { s -> presentNames.sumOf { n -> s.summary.split(n).size - 1 } }.take(OLDER_MAX)
        var left = budget
        fun take(text: String, max: Int): String? {
            if (left <= 100) return null
            return cut(text.trim(), minOf(left, max)).also { left -= it.length }
        }
        val recentItems = recent.mapNotNull { s -> take(s.summary, 600)?.let { BriefItem("前情", "第 ${s.number} 章 ${s.title}".trim(), it, "最近几章") } }
        val story = layers.story.takeIf { it.isNotBlank() }?.let { take(it, StoryDigests.STORY_MAX) }?.let { BriefItem("前情", "故事至今", it, STORY_REASON) }
        val volumeItems = layers.volumes.asReversed().mapNotNull { v -> take(v.text, StoryDigests.VOLUME_MAX)?.let { v to it } }
            .asReversed().map { (v, text) -> BriefItem("前情", v.title.trim() + "（卷摘要）", text, VOLUME_REASON) }
        val gapItems = gap.mapNotNull { s -> take(s.summary, 600)?.let { s to it } }.asReversed()
            .map { (s, text) -> BriefItem("前情", "第 ${s.number} 章 ${s.title}".trim(), text, GAP_REASON) }
        val olderItems = older.sortedByDescending { it.number }.mapNotNull { s ->
            take(s.summary, 600)?.let { BriefItem("前情", "第 ${s.number} 章 ${s.title}".trim(), it, "写到" + presentNames.filter { n -> n in s.summary }.joinToString("、")) }
        }
        items += listOfNotNull(story) + volumeItems + gapItems + recentItems + olderItems
        return budget - left
    }

    /** 前情各项怎么排（章目录式的前情列表用）：故事至今、卷摘要在前，章摘要按章号。 */
    fun pastOrder(item: BriefItem): Int = when (item.reason) {
        STORY_REASON -> -2
        VOLUME_REASON -> -1
        else -> ChapterRefs.number(item.title) ?: 0
    }

    private fun cut(text: String, max: Int): String = if (text.length <= max) text else text.take(maxOf(max, 0)) + "……（后面省略）"
}

/** 第几章、第几卷：章名、卷名里写了“第X章”“第X卷”的照写的算，没写的按目录顺序。 */
fun Work.chapterNumber(chapterId: String): Int? {
    val i = chapters.indexOfFirst { it.id == chapterId }
    if (i < 0) return null
    return ChapterRefs.number(chapters[i].title) ?: (i + 1)
}

fun Work.volumeNumber(chapterId: String): Int {
    val i = volumes.indexOfFirst { v -> v.chapters.any { it.id == chapterId } }
    return volumes.getOrNull(i)?.title?.let { t -> Regex("第(.{1,6}?)卷").find(t)?.let { CheckRules.cn(it.groupValues[1]) } } ?: (i + 1)
}

/** 这一章按设定算是第几章：细纲卡里写了细纲章号就按它，否则按章名、目录顺序。 */
fun WorkStore.chapterNo(work: Work, chapterId: String): Int? = work.chapterNo(chapterId, card(work.id, chapterId))

/** 同 [WorkStore.chapterNo]，细纲卡已经读好了（规划树一次算全书时不用每章再读一遍）。 */
fun Work.chapterNo(chapterId: String, card: ChapterCard): Int? = card.planNumber() ?: chapterNumber(chapterId)

/** 细纲卡上的细纲章号是第几章；没写、读不出数字（“楔子”“番外一”这类）为空，这时章号按章名、目录顺序算。 */
fun ChapterCard.planNumber(): Int? {
    val plan = plan.trim()
    if (plan.isEmpty()) return null
    return CheckRules.cn(plan) ?: ChapterRefs.number(plan) ?: ChapterRefs.number("第${plan}章")
}

/**
 * 读设定包、细纲卡和这一章，挑本章资料。[text] 为空时用存盘的正文；[limit] 为空时按作品里设的上限；
 * [style] 为真时带写作规范节选（写正文、写法关另外带全，不用）。
 * [confirmedOnly] 为真时，前情只用已定稿章的摘要，不把未定稿的摘要或细纲计划当作已经发生的事实。
 * [prose] 为真时是写正文用的：只用写正文这一阶段的资料（[ProjectSources.forPhase]，不含工作说明和各阶段的提示词），
 * 不带后文（见 [ChapterBriefs.build] 的 `ahead`），出场人物也从节拍里认；[proseStyle] 不为空时，写作规范里写到出场人物、
 * 系统提示开头（按 [proseStyle] 字挑）没放进去的小节随本章资料带（见 [ChapterBriefs.styleForCast]）。
 */
fun WorkStore.brief(workId: String, chapterId: String, text: String? = null, limit: Int? = null, style: Boolean = false, confirmedOnly: Boolean = false,
                    prose: Boolean = false, proseStyle: Int? = null): ChapterBrief? {
    val work = get(workId) ?: return null
    val number = chapterNo(work, chapterId) ?: return null
    val sources = packSources(workId)
    val docs = sources.raw.let { all ->
        if (!prose) all
        else sources.forPhase(WritingPhase.CREATE).filter { it.first.kind != PackKind.INSTRUCTION && ProjectSources.phaseOf(it.first.title) == null }
    }
    val entries = outlineEntries(workId)
    val planned = plannedCard(workId, chapterId, entries)
    val card = planned.card.let { listOf(it.facts, it.boundary, it.pov, it.countdown, it.hook, it.threads).plus(if (prose) listOf(it.beats) else emptyList()).joinToString("\n") }
    val own = chapterOutlineEntries(work, chapterId, entries)
    // Only this chapter's matched outline can override the catalog volume. A nearby earlier
    // outline may belong to another volume and cannot establish the current chapter's scope.
    val volume = own.firstNotNullOfOrNull { it.volume }
        ?: work.volumeNumber(chapterId)
    // 前情：写了摘要的章用摘要；最近几章没写摘要的，用它的细纲卡（从细纲提取的也算）。
    val index = work.chapters.indexOfFirst { it.id == chapterId }
    val before = work.chapters.take(index).filter { !confirmedOnly || it.status == ChapterStatus.FINAL }
    val volumeOf = work.volumes.flatMap { v -> v.chapters.map { it.id to v.id } }.toMap()
    val summaries = before.mapIndexedNotNull { i, c ->
        val stored = card(workId, c.id)
        val no = chapterNo(work, c.id) ?: 0
        when {
            stored.summary.isNotBlank() -> ChapterSummary(no, c.title, stored.summary, volumeOf[c.id].orEmpty(), c.id)
            !confirmedOnly && i >= before.size - ChapterBriefs.RECENT_SUMMARIES ->
                plannedCard(workId, c.id, entries).card.facts.takeIf { it.isNotBlank() }?.let { ChapterSummary(no, c.title, "（按细纲）$it", volumeOf[c.id].orEmpty(), c.id) }
            else -> null
        }
    }
    // 分层前情：故事至今、往卷的卷摘要（只用本章之前的）。
    val layers = StoryDigests.layers(work, chapterId, number, digests(workId), confirmedOnly)
    val body = text ?: text(workId, chapterId)
    val query = listOf(card, summaries.takeLast(2).joinToString("\n") { it.summary }, body.takeLast(1_500)).joinToString("\n")
    val budget = limit ?: assist(workId).briefLimit
    val skip = own.map { it.text }
    // 账本只带写定了的（[StoryLedger.established]）：这一章自己整理进去的不带（重写时那是旧稿里的事），
    // 只认定稿时（[confirmedOnly]）没定稿的章整理进去的也不带，待复核的不当定论。
    val ledger = StoryLedger.established(ledger(workId), work, chapterId, confirmedOnly)
    // 同样的输入（设定包同一版）只挑一次：写正文的一次流程里要拿好几次。
    // 键里不放整章正文：挑资料只用到正文里各出场人物出现几次（排谁在前）和结尾那段（在 query 里），别的字改了结果一样。
    val presence = ChapterBriefs.presence(ChapterBriefs.characterList(ChapterBriefs.sortDocs(docs), sources.prep), card, body)
        .map { (c, n) -> c.name to n }
    // 写正文时系统提示开头那份写作规范（[proseStyle] 字，挑的是设定包里全部的写作规范、称谓与语气）。
    val styleShown = proseStyle?.takeIf { prose }
    val styleDocs = styleShown?.let { sources.raw.filter { it.first.kind == PackKind.STYLE || it.first.kind == PackKind.VOICE } }
    return sources.brief(listOf("brief", prose, style, presence, card, number, volume, budget, summaries, query, skip, ledger, layers, styleShown)) {
        ChapterBriefs.build(docs, body, card, number, volume, budget, summaries, query, skip, style && !prose, ledger, ahead = !prose, prep = sources.prep, layers = layers,
            proseStyle = styleShown, styleDocs = styleDocs)
    }
}

/**
 * 本章出场人物（出现多的在前），和 [brief] 不写正文时（`prose = false`）算出来的 `present` 一样，但不挑资料：
 * 写正文时节选写作规范只要这个，以前为它另挑一整份本章资料。
 */
fun WorkStore.briefPresent(workId: String, chapterId: String, text: String? = null): List<String> {
    val work = get(workId) ?: return emptyList()
    chapterNo(work, chapterId) ?: return emptyList()
    val sources = packSources(workId)
    val card = plannedCard(workId, chapterId, outlineEntries(workId)).card
        .let { listOf(it.facts, it.boundary, it.pov, it.countdown, it.hook, it.threads).joinToString("\n") }
    val characters = ChapterBriefs.characterList(ChapterBriefs.sortDocs(sources.raw), sources.prep)
    return ChapterBriefs.presence(characters, card, text ?: text(workId, chapterId)).map { it.first.name }
}

/**
 * 挑本章资料时只跟设定包这一版有关的中间结果：每份文档切的块、每块的二元组和章号卷号、人物表、察觉表、伏笔表，
 * 以及一批块合起来的区分度表。记在 [PackSources.prep] 里，设定包一变整份换掉。
 *
 * 为什么要记：写正文时每次请求都要挑一次本章资料（正文一改就是新的输入），以前每次都把整包重新切块、
 * 每块建一个字符串二元组集合。一百多万字的设定包挑一次要分配三百多 MB，真机上和内存溢出是同一类问题。
 * 二元组改用整数编码（两个字的 UTF-16 码拼成一个 Int），排好序存成数组，比字符串集合小一个数量级。
 */
class BriefPrep internal constructor() {
    /** 一块：所在文档、块本身，和挑的时候要用、只跟这块文字有关的几样。 */
    class Piece internal constructor(val doc: PackDoc, val unit: PackUnit) {
        val head: String = unit.path.joinToString(" ")
        val refs: List<IntRange> = PackRanking.refs(head + "\n" + unit.text)
        val headVolumes: Set<Int> = PackRanking.volumes(head)
        val textVolumes: Set<Int> = PackRanking.volumes(unit.text)
        /** 去掉空白的文字：和细纲卡里已有的段落比，重复的不带。 */
        val flat: String = unit.text.replace(SPACE, "")
        /** 写结局、后文走向的小节：写正文时不带。 */
        val ending: Boolean = ChapterBriefs.endingTitle.containsMatchIn(head)
        val grams: IntArray = codes(unit.text)
    }

    /** 一批块里各二元组的区分度，算法同 [PackRanking.Lexicon]。 */
    class UnitLexicon(units: List<Piece>) {
        private val df = HashMap<Int, Int>()
        private val n = units.size.coerceAtLeast(1)

        init {
            units.forEach { u -> u.grams.forEach { df[it] = (df[it] ?: 0) + 1 } }
        }

        private fun idf(code: Int): Double = kotlin.math.ln((n + 1.0) / ((df[code] ?: 0) + 0.5))

        /** 这一块和 [query] 用词重合多少（按区分度加权，长块不占便宜）。两边都是排好序的，一趟走完。 */
        fun overlap(unit: IntArray, query: IntArray): Double {
            if (unit.isEmpty() || query.isEmpty()) return 0.0
            var s = 0.0
            var i = 0
            var j = 0
            while (i < unit.size && j < query.size) {
                val a = unit[i]
                val b = query[j]
                when {
                    a == b -> { s += idf(a); i++; j++ }
                    a < b -> i++
                    else -> j++
                }
            }
            return s / kotlin.math.sqrt(unit.size + 20.0)
        }
    }

    private val units = HashMap<PackDoc, Pair<String, List<Piece>>>()
    private val memos = HashMap<List<Any?>, Any>()
    private val lexicons = object : LinkedHashMap<List<Piece>, UnitLexicon>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Piece>, UnitLexicon>?) = size > 4
    }

    /** 一份文档切好的块（同一份文字只切一次）。 */
    fun units(doc: PackDoc, text: String): List<Piece> =
        synchronized(units) { units[doc]?.takeIf { it.first === text || it.first == text }?.second }
            ?: unitsOf(doc, text).also { fresh -> synchronized(units) { units[doc] = text to fresh } }

    /** 一批块的区分度表：同一批块（写正文时多半每次都一样）只算一次。 */
    fun lexicon(pool: List<Piece>): UnitLexicon =
        synchronized(lexicons) { lexicons[pool] } ?: UnitLexicon(pool).also { fresh -> synchronized(lexicons) { lexicons[pool] = fresh } }

    /** 人物表、察觉表、伏笔表这类按文档解析的结果：同样的输入只算一次。 */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> memo(kind: String, input: List<Pair<String, String>>, extra: Any?, compute: () -> T): T {
        val key = listOf(kind, input, extra)
        return synchronized(memos) { memos[key] as T? } ?: compute().also { fresh -> synchronized(memos) { memos[key] = fresh } }
    }

    companion object {
        private val SPACE = Regex("\\s")

        fun unitsOf(doc: PackDoc, text: String): List<Piece> = PackUnits.split(text, documentTitle = doc.title).map { Piece(doc, it) }

        /** 字的二元组（只取汉字、字母、数字连着的部分），同 [PackRanking.bigrams]，编成 Int 排好序。 */
        fun codes(text: String): IntArray {
            val out = HashSet<Int>()
            var prev = ' '
            for (ch in text) {
                val ok = Character.isLetterOrDigit(ch)
                if (ok && Character.isLetterOrDigit(prev)) out += (prev.code shl 16) or ch.code
                prev = if (ok) ch else ' '
            }
            return out.toIntArray().also { it.sort() }
        }
    }
}
