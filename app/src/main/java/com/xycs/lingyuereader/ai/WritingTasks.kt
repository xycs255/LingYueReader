package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.BriefPrep
import com.xycs.lingyuereader.data.ChapterLedgerOps
import com.xycs.lingyuereader.data.ChapterRefs
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.DigestJob
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.LearnCandidate
import com.xycs.lingyuereader.data.StoryDigests
import com.xycs.lingyuereader.data.KnowStance
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.LedgerOrigin
import com.xycs.lingyuereader.data.PendingBlock
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.PendingBlocks
import com.xycs.lingyuereader.data.PromiseState
import com.xycs.lingyuereader.data.QuoteMatch
import com.xycs.lingyuereader.data.WordCount
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WorkStore
import org.json.JSONArray
import org.json.JSONObject

// ---------- 写作模式 v2：AI 任务规格 ----------
//
// 主循环（docs/writing-v2.md 第四节）要的每一种 AI 任务一个小类：说清这次要 AI 做什么（任务说明和输出格式，
// 进用户消息的“这次的任务”一节）、正文给哪几块、这次要写的那一条和作者的一句要求，再把回答读成后面几步能直接用的结果。
// 资料（写法、设定、状态、前情、本章要点）都由 [WritingContext.assemble] 按固定顺序拼，任务自己不碰。

/**
 * 读回答的结果：[value] 是读出来的东西（读不出为空），[problems] 是读的时候发现的问题（缺了几项、引的原句找不到、
 * 两个走向太像……），给作者看的话。有 [value] 又有 [problems] 是“读出了一部分”。
 */
data class TaskResult<T>(val value: T?, val problems: List<String> = emptyList()) {
    val ok: Boolean get() = value != null && problems.isEmpty()
    val partial: Boolean get() = value != null && problems.isNotEmpty()

    /** 读不出时给作者看的一句；读出了为空。 */
    val error: String? get() = if (value != null) null else problems.firstOrNull() ?: "没读懂 AI 的回答"

    companion object {
        fun <T> fail(reason: String): TaskResult<T> = TaskResult(null, listOf(reason))
    }
}

/**
 * 一种任务的规格。[label] 是任务名（记进 AI 记录、“看 AI 收到了什么”里显示），[kind] 是哪种活（用量记在哪、要不要先思考），
 * [output] 是估的输出 token（预算里先留出来），[prose] 为真的用作品设的写正文采样（温度、先思考），
 * [whole] 为真的回答被截断就报错（要完整 JSON 的）。
 */
sealed class WritingTask<T>(val label: String, val kind: AiJob) {
    val feature: AiFeature get() = kind.feature

    abstract val output: Int
    open val prose: Boolean get() = false
    open val whole: Boolean get() = false

    /** 用户消息里任务这一份（见 [TaskFrame]）。资料不全、做不了这件事时抛 [AiException]，话是给作者看的。 */
    abstract fun frame(src: ContextSource): TaskFrame

    /** 读回答。不抛异常：读不出、读出一部分都在 [TaskResult] 里说清楚。 */
    abstract fun parse(answer: String, sent: ContextRecord): TaskResult<T>

    /** 组装这次的请求：预算按 [config] 的模型和这次估的输出算（[ContextBudget.of]）。 */
    fun build(src: ContextSource, config: AiConfig): ContextRecord {
        val frame = frame(src)
        return WritingContext.assemble(src, ContextBudget.of(config, src.assist, output), frame)
    }

    companion object {
        /** “写下一个要点”默认写多少字：作品没设“每次写多少”时用它（[WorkAssist.pointRange]）。 */
        val POINT_LENGTH = WorkAssist().pointRange

        /** 光标前、光标后最多带多少字（放不下时再截）。 */
        const val BEFORE_CHARS = 3_000
        const val AFTER_CHARS = 300

        /** 体检、读者快检、收尾时一章正文最多带多少字。 */
        const val CHAPTER_CHARS = 14_000

        /** 写正文类任务说明里共用的几条：照写法、禁用套话、只输出正文。 */
        fun proseRules(src: ContextSource): String = buildString {
            append("- 照【写法】写；人物、设定、状态以资料为准，不和它们矛盾。\n")
            val banned = WritingContext.banned(src.assist)
            if (banned.isNotEmpty()) append("- 禁用套话一个都不要用：").append(WritingContext.bannedLine(banned)).append('\n')
            append("- 只输出正文本身：一行一段，段与段之间不空行，段首不空格；不加标题、序号、引号，不写任何解释。")
        }

        /** 光标前、光标后的正文两块。 */
        fun around(text: String, at: Int, beforeHead: String = "光标前的正文（本章写到这里）："): List<TextBlock> {
            val cut = at.coerceIn(0, text.length)
            val before = text.substring(0, cut).takeLast(BEFORE_CHARS)
            val after = text.substring(cut).take(AFTER_CHARS)
            return listOfNotNull(
                TextBlock(beforeHead, before.ifBlank { "（本章还没开始写）" }, TextBlock.Cut.FRONT, min = 600),
                after.takeIf { it.isNotBlank() }?.let { TextBlock("光标后面已有的正文（只用来衔接，不要重复）：", it, TextBlock.Cut.BACK) },
            )
        }

        /**
         * 写好的正文：去掉 ``` 包裹、章名、“本章完”，去掉误写进来的状态编号；空的读不出。
         * 没写完就停了（截断、中途拒答）由 [WritingTaskRunner] 写进 problems。
         */
        fun prose(answer: String, src: List<String> = emptyList()): TaskResult<String> {
            val tagged = TAG.containsMatchIn(answer)
            val text = WritePrompts.cleanDraft(answer.replace(TAG, ""))
            if (text.isBlank()) return TaskResult.fail("AI 没有写出正文")
            val problems = mutableListOf<String>()
            if (tagged) problems += "正文里混进了状态编号，已经去掉"
            val used = src.flatMap { it.split('／') }.map { it.trim() }.filter { it.length >= 2 && '…' !in it && it in text }.distinct()
            if (used.isNotEmpty()) problems += "用了禁用套话：" + used.joinToString("") { "「$it」" }
            return TaskResult(text, problems)
        }

        private val TAG = Regex("〔状\\d+〕")

        /** 开书时第一卷默认排几章；一次最多排几章；“接下来几章”默认几章。 */
        const val DEFAULT_CHAPTERS = 10
        const val MAX_CHAPTERS = 30
        const val DEFAULT_NEXT = 10

        /** 排章纲的任务说明里共用的几条。 */
        private const val LINE_RULES = "- 每行写这一章发生的一件事和它停在哪儿，一两句、四十字以内；写具体的人和事，不写空话。\n" +
            "- 章与章接得上，一章推一步；不提前揭开设定、状态里还没到的秘密。\n"

        private fun lineFormat(first: Int, count: Int): String =
            "- 只输出 $count 行，每行以“第k章：”开头（k 从 $first 到 ${first + count - 1}），不加标题，不写解释。"

        // “第k章”后面的标点可有可无；光写数字的，后面得跟“.”“、”这样的标点（“1990 年……”不算章号）。
        private val LINE_HEAD = Regex("^\\s*(?:[-*•]\\s*)?(?:(第\\s*[0-9一二三四五六七八九十百零〇两]+\\s*章)\\s*[.、．:：)）\\]】\\-—]*|(\\d+)\\s*[.、．:：)）\\]】]+)\\s*")

        /**
         * 读章纲：一行一章，“第k章：要点”（也认“k.”“k、”开头的），k 要在 [first] 到 [first] + [count] − 1 里。
         * 编号外的、重复的、空的不要；少了几章、多了几章、前后多了几行都写进 problems。一行都没编号时按先后算（problems 里说）。
         * 误写进来的状态编号去掉。一行都读不出才算失败。
         */
        fun lines(answer: String, first: Int, count: Int): TaskResult<List<OutlineLine>> {
            val raw = answer.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("```") }
            if (raw.isEmpty()) return TaskResult.fail("AI 没有给出章纲")
            val problems = mutableListOf<String>()
            val tagged = raw.any { TAG.containsMatchIn(it) }
            fun body(text: String) = text.replace(TAG, "").trim().trim('“', '”', '「', '」', '"').trim()
            val numbered = raw.mapNotNull { line ->
                val m = LINE_HEAD.find(line) ?: return@mapNotNull null
                val n = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { ChapterRefs.number(it.replace(" ", "")) } ?: m.groupValues[2].toIntOrNull()
                n?.let { it to body(line.substring(m.range.last + 1)) }
            }
            val range = first until first + count
            val out = mutableListOf<OutlineLine>()
            if (numbered.isEmpty()) {
                problems += "AI 没有写章号，按先后算"
                raw.map(::body).filter { it.isNotEmpty() }.forEachIndexed { i, t -> if (i < count) out += OutlineLine(first + i, t) }
                if (raw.size > count) problems += "多给了 ${raw.size - count} 行，只要前 $count 行"
            } else {
                if (numbered.size < raw.size) problems += "有 ${raw.size - numbered.size} 行不是章纲，没要"
                numbered.forEach { (n, t) ->
                    when {
                        n !in range -> problems += "第 $n 章不在这次要排的第 $first 到第 ${range.last} 章里，没要"
                        out.any { it.number == n } -> problems += "第 $n 章写了两遍，只要第一遍"
                        t.isEmpty() -> problems += "第 $n 章是空的"
                        else -> out += OutlineLine(n, t)
                    }
                }
            }
            if (tagged) problems += "章纲里混进了状态编号，已经去掉"
            val missing = range.filter { n -> out.none { it.number == n } }
            if (out.isNotEmpty() && missing.isNotEmpty()) problems += "少了 ${missing.size} 章：" + missing.joinToString("、") { "第 $it 章" }
            if (out.isEmpty()) return TaskResult(null, problems.ifEmpty { listOf("AI 没有给出章纲") })
            return TaskResult(out.sortedBy { it.number }, problems)
        }

        fun JSONObject.text(key: String): String = optString(key).trim().takeIf { it != "null" }.orEmpty()

        /** 原句：去掉两头的引号。 */
        fun quote(raw: String): String = raw.trim().trim('“', '”', '「', '」', '"', '\'', '‘', '’').trim()

        fun points(src: ContextSource, point: ChapterPoint): String {
            val n = src.points.indexOfFirst { it.id == point.id }
            return (if (n >= 0) "第 ${n + 1} 条：" else "") + point.text.trim()
        }
    }

    /**
     * 写下一个要点：把 [point] 写成约 [length] 字的正文，从光标 [at]（空着是本章末尾）接着写，流进一个待收块。
     * [length] 空着时按作品设的“每次写多少”（[WorkAssist.pointRange]，组装请求时从作品设置里读）。
     * 输出：只有正文，一行一段（[TaskResult.value] 是清理好的正文）。用了禁用套话、混进状态编号时照样给正文，问题写在 problems。
     */
    class WritePoint(val point: ChapterPoint, val ask: String = "", val at: Int? = null, val length: IntRange? = null) :
        WritingTask<String>("写下一个要点", AiJob.WRITE) {
        /** 这次写多少字：[length] 给了用它，没给在 [frame] 里按作品设置定。 */
        private var span: IntRange = length ?: POINT_LENGTH
        override val output: Int get() = span.last * 2 + 500
        override val prose: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            span = length ?: src.assist.pointRange
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】写下一个要点：把下面“这次要写的”那一条写成小说正文，约 ${span.first}–${span.last} 字。\n" +
                    "- 只写这一条里的事，写到它落地就停；本章后面的要点留给后面，不要抢先写。\n" +
                    "- 接着光标前的正文往下写：场面、人物在哪、情绪都接得上；光标后面已有的文字不要重复。\n" + proseRules(src),
                text = around(src.text, at ?: src.text.length),
                point = points(src, point),
                ask = ask,
                reserve = 2_500,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<String> = prose(answer, sent.banned).let { r ->
            val words = r.value?.let(WordCount::of) ?: 0
            if (words > span.last * 2) r.copy(problems = r.problems + "写长了（$words 字）") else r
        }
    }

    /** 写完本章剩下的一个要点：哪一条（[pointId]、在本章要点里的编号 [number]）、正文。 */
    data class PointBlock(val pointId: String, val number: Int, val text: String)

    /**
     * 写完本章剩下的要点：没写的要点（[ChapterPoint.done] 为假的）依次写完，一条一块（每块进一个待收块）。
     * 输出：每块开头单独一行“【要点 k】”（k 是本章要点里的编号），下面是这一条的正文。
     * 只剩一条又没写标记的，整段算这一条；缺了几条、编号不对的写进 problems。
     * [skip] 是这次不写的几条（写作台上已经有待收块的、空着的），按没写的要点算时跳过。
     * [length] 是每块写多少，空着时按作品设的“每次写多少”（[WorkAssist.pointRange]）。
     */
    class WriteRest(val ask: String = "", val length: IntRange? = null, val skip: Set<String> = emptySet()) :
        WritingTask<List<PointBlock>>("写完本章剩下的要点", AiJob.WRITE) {
        private var left = 1
        private var span: IntRange = length ?: POINT_LENGTH
        override val output: Int get() = left * (span.last * 2 + 300)
        override val prose: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            val rest = src.points.withIndex().filter { !it.value.done && it.value.id !in skip }
            if (rest.isEmpty()) throw AiException(if (src.points.isEmpty()) "先写两三条本章要点，再让 AI 写" else "本章要点都写完了")
            left = rest.size
            span = length ?: src.assist.pointRange
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】写完本章剩下的要点：把下面列出的几条依次写成小说正文，一条一块，每块约 ${span.first}–${span.last} 字。\n" +
                    "- 每块开头单独一行写【要点 k】（k 用下面列的编号），下一行起是这一条的正文；除了这一行不加别的标题。\n" +
                    "- 一块只写那一条的事，块与块接得上；最后一块写到本章结尾。\n" + proseRules(src),
                text = listOf(TextBlock("本章已经写到这里：", src.text.takeLast(BEFORE_CHARS).ifBlank { "（本章还没开始写）" }, TextBlock.Cut.FRONT, 600)),
                point = rest.joinToString("\n") { "【要点 ${it.index + 1}】" + it.value.text.trim() },
                ask = ask,
                reserve = 2_500,
            )
        }

        companion object {
            private val MARKER = Regex("^\\s*[【\\[]\\s*要点\\s*(\\d+)\\s*[】\\]]\\s*$")

            /**
             * 按“【要点 k】”一行分块：第一个标记前面的几行、各块（编号和正文）。写到一半的回答也能分
             * （写作台流式显示时，每块的字进各自的待收块）。
             */
            fun split(answer: String): Pair<String, List<Pair<Int, String>>> {
                val parts = mutableListOf<Pair<Int, StringBuilder>>()
                val head = StringBuilder()
                answer.lines().forEach { line ->
                    val m = MARKER.find(line)
                    if (m != null) parts += m.groupValues[1].toInt() to StringBuilder() else (parts.lastOrNull()?.second ?: head).append(line).append('\n')
                }
                return head.toString() to parts.map { it.first to it.second.toString() }
            }
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<List<PointBlock>> {
            val rest = sent.points.withIndex().filter { !it.value.done && it.value.id !in skip }
            if (rest.isEmpty()) return TaskResult.fail("本章要点都写完了")
            val (head, parts) = split(answer)
            if (parts.isEmpty()) {
                if (rest.size != 1) return TaskResult.fail("AI 没有按【要点 k】分块，读不出哪段是哪一条")
                return prose(head.toString(), sent.banned).let { r ->
                    r.value?.let { TaskResult(listOf(PointBlock(rest[0].value.id, rest[0].index + 1, it)), r.problems) } ?: TaskResult.fail(r.error!!)
                }
            }
            val problems = mutableListOf<String>()
            if (head.isNotBlank()) problems += "第一个【要点】前面多了几行，没要"
            val out = mutableListOf<PointBlock>()
            parts.forEach { (k, body) ->
                val p = rest.firstOrNull { it.index + 1 == k }
                val r = prose(body.toString(), sent.banned)
                when {
                    p == null -> problems += "【要点 $k】不在这次要写的几条里，没要"
                    out.any { it.number == k } -> problems += "【要点 $k】写了两遍，只要第一遍"
                    r.value == null -> problems += "【要点 $k】是空的"
                    else -> { out += PointBlock(p.value.id, k, r.value); problems += r.problems.map { "【要点 $k】$it" } }
                }
            }
            rest.filter { r -> out.none { it.pointId == r.value.id } }.forEach { problems += "【要点 ${it.index + 1}】没写" }
            if (out.isEmpty()) return TaskResult(null, problems)
            return TaskResult(out.sortedBy { it.number }, problems)
        }
    }

    /**
     * 重写块：待收块 [block] 换一种写法重写（同一条要点；[ask] 是作者加的一句要求，可空）。
     * 输出：只有正文，同 [WritePoint]；和原来一字不差时 problems 里说一声。
     */
    class RewriteBlock(val block: PendingBlock, val ask: String = "") : WritingTask<String>("重写块", AiJob.REWRITE) {
        override val output: Int get() = block.text.length * 2 + 800
        override val prose: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            val at = PendingBlocks.locate(src.text, block.anchor).offset
            val point = block.pointId?.let { id -> src.points.firstOrNull { it.id == id } }
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】重写块：下面“要重写的这一块”是上次写的，作者不满意。写同一件事，换一种写法重写，长短差不多。\n" +
                    "- 作者这次的要求优先；没有要求时，换个切入的角度、节奏或细节，不要只改几个词。\n" +
                    "- 和前后的正文接得上。\n" + proseRules(src),
                text = around(src.text, at, "这一块前面的正文：").take(1) + TextBlock("要重写的这一块：", block.text) + around(src.text, at).drop(1),
                point = point?.let { points(src, it) }.orEmpty(),
                ask = ask,
                reserve = 2_500,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<String> = prose(answer, sent.banned).let { r ->
            if (r.value != null && r.value.trim() == block.text.trim()) r.copy(problems = r.problems + "和原来的一字不差") else r
        }
    }

    /** 选中改的几种做法。 */
    enum class EditMode(val label: String, val rule: String) {
        POLISH("润色", "润色：意思、情节、人称不变，把句子改得顺、准、有画面，去掉啰嗦和套话；长短差不多。"),
        EXPAND("扩写", "扩写：情节不变，补上动作、对白、感官细节，写到原来的一倍半到两倍长。"),
        CONDENSE("缩写", "缩写：情节和关键对白留着，删掉重复和可有可无的话，压到原来的一半左右。"),
        CUSTOM("按要求改", "按作者这次的要求改。"),
    }

    /** 选中改的结果：正文里 [start] 到 [end]（不含）原来是 [original]，换成 [text]。界面拿它出原地差异。 */
    data class Replacement(val start: Int, val end: Int, val original: String, val text: String)

    /**
     * 选中改：正文里 [start] 到 [end] 这一段按 [mode] 改（[EditMode.CUSTOM] 时 [ask] 必填）。
     * 输出：只有改好的这一段（不带前后文、不带“修改后：”），[TaskResult.value] 是替换用的 [Replacement]。
     */
    class EditSelection(val mode: EditMode, val start: Int, val end: Int, val ask: String = "") : WritingTask<Replacement>("选中改·${mode.label}", AiJob.EDIT) {
        private var size = 0
        override val output: Int get() = size * 2 + 600
        override val prose: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (start < 0 || end > src.text.length || start >= end) throw AiException("选中的文字不在正文里了，重新选一下")
            if (mode == EditMode.CUSTOM && ask.isBlank()) throw AiException("写一句要怎么改")
            val selected = src.text.substring(start, end)
            size = selected.length
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】选中改·${mode.label}：只改下面“要改的文字”这一段。${mode.rule}\n" +
                    "- 前后文只用来看语境，不要改、不要重复。\n" +
                    "- 只输出改好的这一段，不加“修改后：”之类的话。\n" + proseRules(src),
                text = listOfNotNull(
                    src.text.substring(0, start).takeLast(1_000).takeIf { it.isNotBlank() }?.let { TextBlock("前文（不要改）：", it, TextBlock.Cut.FRONT, 200) },
                    TextBlock("要改的文字：", selected),
                    src.text.substring(end).take(AFTER_CHARS).takeIf { it.isNotBlank() }?.let { TextBlock("后文（不要改）：", it, TextBlock.Cut.BACK) },
                ),
                ask = ask,
                reserve = 1_500,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<Replacement> {
            val stripped = answer.lines().joinToString("\n").replace(Regex("^\\s*(修改后|改好的|改后|改写后|润色后|扩写后|缩写后)[：:]\\s*"), "")
            val r = prose(stripped, sent.banned)
            val text = r.value ?: return TaskResult.fail(if (answer.isBlank()) "AI 没有改出东西" else r.error!!)
            val text0 = sent.chapterText
            if (end > text0.length) return TaskResult.fail("选中的文字不在正文里了")
            val original = text0.substring(start, end)
            val problems = r.problems.toMutableList()
            if (text.trim() == original.trim()) problems += "AI 没改动"
            return TaskResult(Replacement(start, end, original, text), problems)
        }
    }

    /** 审稿改一句的结果：换上去的话和一句理由（AI 没说就为空）。 */
    data class LineEdit(val text: String, val reason: String)

    /**
     * 审稿改一句：正文里 [start] 到 [end] 这一句，按作者记的“哪儿不对”（[ask]，可空）改，并说一句为什么这么改。
     * [avoid] 是这次已经给过、作者要“换个说法”的几种。输出两行：“理由：……”“改后：……”；没按格式写的整段算改后的话。
     */
    class ReviewLine(val start: Int, val end: Int, val ask: String = "", val avoid: List<String> = emptyList()) : WritingTask<LineEdit>("审稿改一句", AiJob.EDIT) {
        private var size = 0
        override val output: Int get() = size * 2 + 400
        override val prose: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (start < 0 || end > src.text.length || start >= end) throw AiException("这一句不在正文里了")
            val line = src.text.substring(start, end)
            size = line.length
            val banned = WritingContext.banned(src.assist)
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】作者在审稿，觉得下面“要改的这一句”不对。只改这一句。\n" +
                    "- 作者说了哪儿不对的，就改那一处；没说的，自己找出最别扭的一处改。能少动就少动，意思、情节、人称不变，长短差不多。\n" +
                    "- 照【写法】写；人物、设定、状态以资料为准。前后文只用来看语境，不要改、不要重复。\n" +
                    (if (banned.isEmpty()) "" else "- 禁用套话一个都不要用：${WritingContext.bannedLine(banned)}\n") +
                    (if (avoid.isEmpty()) "" else "- 这几种说法作者看过了，换一种：" + avoid.joinToString("；") { it.replace('\n', ' ') } + "\n") +
                    "- 只输出两行，第一行“理由：”后面用不到二十五个字说改了什么、为什么；第二行“改后：”后面是改好的这一句。",
                text = listOfNotNull(
                    src.text.substring(0, start).takeLast(1_000).takeIf { it.isNotBlank() }?.let { TextBlock("前文（不要改）：", it, TextBlock.Cut.FRONT, 200) },
                    TextBlock("要改的这一句：", line),
                    src.text.substring(end).take(AFTER_CHARS).takeIf { it.isNotBlank() }?.let { TextBlock("后文（不要改）：", it, TextBlock.Cut.BACK) },
                ),
                ask = ask,
                reserve = 1_500,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<LineEdit> {
            val reason = REASON.find(answer)?.groupValues?.get(1)?.trim()?.trim('*').orEmpty()
            val at = AFTER.find(answer)
            // 没写“改后：”的，去掉理由那一行，剩下的都算改好的话。
            val body = if (at != null) answer.substring(at.range.last + 1).replace(REASON, "") else answer.replace(REASON, "")
            val r = prose(body, sent.banned)
            val text = r.value ?: return TaskResult.fail(if (answer.isBlank()) "AI 没有改出东西" else r.error!!)
            return TaskResult(LineEdit(text.trim(), reason), r.problems)
        }

        private companion object {
            val REASON = Regex("^[ \\t*]*(?:理由|原因)[ *]*[：:][ *]*(.*)$", RegexOption.MULTILINE)
            val AFTER = Regex("^[ \\t*]*(?:改后|改好的|修改后)[ *]*[：:][ *]*", RegexOption.MULTILINE)
        }
    }

    /** 一个走向：几个字的名字、两三句发生什么、停在哪儿。 */
    data class Direction(val title: String, val what: String, val end: String)

    /** 给我 3 个走向的结果：[similar] 是在本机比出来太像的两两（从 0 数），作者看时标出来。 */
    data class Directions(val options: List<Direction>, val similar: List<Pair<Int, Int>> = emptyList())

    /**
     * 给我 3 个走向：这一章接下来怎么走，给三条情节上明显不同的。
     * 输出：JSON `{"options":[{"title":"","what":"","end":""}]}`，正好三条。本机便宜地查一遍是不是真不同：
     * 两条“发生什么 + 停在哪儿”的字的二元组重合超过 [SIMILAR]，算太像，写进 [Directions.similar] 和 problems（结果照给）。
     * 少于三条也照给，problems 里说少了几条；一条都读不出才算失败。
     */
    class ThreeDirections(val ask: String = "") : WritingTask<Directions>("给我 3 个走向", AiJob.PLAN) {
        override val output: Int get() = 1_500
        override val whole: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame = TaskFrame(
            label = label,
            instruction = "【${ContextPart.TASK.title}】给我 3 个走向：照资料和本章要点，给出这一章接下来的三种走法，给作者挑。\n" +
                "- 三条在情节上要明显不同：发生的事、冲突落在谁身上、停在哪儿，至少两样不一样；不要只换个说法。\n" +
                "- 都要和设定、状态对得上，不提前揭开还没到的秘密。\n" +
                "- title 四到八个字；what 两三句，写清发生什么、冲突在哪；end 一句，写这一章停在哪儿。\n" +
                "- 只输出 JSON：{\"options\":[{\"title\":\"\",\"what\":\"\",\"end\":\"\"},{\"title\":\"\",\"what\":\"\",\"end\":\"\"},{\"title\":\"\",\"what\":\"\",\"end\":\"\"}]}",
            text = listOf(TextBlock("本章已经写到这里：", src.text.takeLast(1_500).ifBlank { "（本章还没开始写）" }, TextBlock.Cut.FRONT, 300)),
            ask = ask,
            reserve = 1_200,
        )

        override fun parse(answer: String, sent: ContextRecord): TaskResult<Directions> {
            val o = AiJson.find(answer) ?: return TaskResult.fail("AI 没有按格式给走向")
            val a = o.optJSONArray("options") ?: return TaskResult.fail("AI 的回答里没有走向")
            val options = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Direction(it.text("title"), it.text("what"), it.text("end")) }
                .filter { it.what.isNotEmpty() }
            if (options.isEmpty()) return TaskResult.fail("AI 给的走向是空的")
            val problems = mutableListOf<String>()
            if (options.size < 3) problems += "只给了 ${options.size} 个走向"
            val shown = options.take(3)
            if (options.size > 3) problems += "多给了 ${options.size - 3} 个，只要前三个"
            val similar = mutableListOf<Pair<Int, Int>>()
            for (i in shown.indices) for (j in i + 1 until shown.size) {
                if (similarity(shown[i], shown[j]) > SIMILAR) {
                    similar += i to j
                    problems += "第 ${i + 1}、${j + 1} 个走向太像，情节上没拉开"
                }
            }
            return TaskResult(Directions(shown, similar), problems)
        }

        companion object {
            /** 两条走向字的二元组重合（交集比并集）超过这个算太像。 */
            const val SIMILAR = 0.5

            fun similarity(a: Direction, b: Direction): Double {
                val x = BriefPrep.codes(a.what + a.end).toSet()
                val y = BriefPrep.codes(b.what + b.end).toSet()
                if (x.isEmpty() || y.isEmpty()) return if (a.what == b.what) 1.0 else 0.0
                return (x intersect y).size.toDouble() / (x union y).size
            }
        }
    }

    /** 体检·对照状态查出的一条矛盾：正文原句（[range] 是它在正文里的位置）、违背的状态条目（账本 id）、哪里不对。 */
    data class StateIssue(val quote: String, val range: IntRange, val entryId: String, val tag: String, val entry: String, val problem: String)

    /**
     * 体检·对照状态：这一章正文和发去的状态（人物在哪、知道什么、伏笔）有没有对不上的。
     * 输出：JSON `{"issues":[{"quote":"正文原句","ref":"状3","problem":"哪里不对"}]}`；没有问题是空数组。
     * 每条都要能在正文里找到原句、编号是这次发去的状态里的，不然不要（problems 里说丢了几条、为什么）。
     */
    class StateCheck : WritingTask<List<StateIssue>>("体检·对照状态", AiJob.CHECK) {
        override val output: Int get() = 2_000
        override val whole: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (src.text.isBlank()) throw AiException("这一章还没有正文")
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】体检·对照状态：这次你当核对的人，不替作者写。逐条对照【状态】（也参考【设定】），找出本章正文里和它对不上的地方：" +
                    "人物在哪、身体怎样、带着什么，谁知道什么、不该知道什么，伏笔的埋和收。\n" +
                    "- 每条都要引正文原句（一字不差地摘，越短越好）和它违背的那条状态的编号（如 状3）；对不上编号的不要列。\n" +
                    "- 只列核得上的矛盾，拿不准的不列；没有就输出空数组，不用凑。\n" +
                    "- 只输出 JSON：{\"issues\":[{\"quote\":\"\",\"ref\":\"状1\",\"problem\":\"\"}]}",
                text = listOf(TextBlock("本章正文：", src.text.take(CHAPTER_CHARS), TextBlock.Cut.BACK, 2_000)),
                reserve = 9_000,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<List<StateIssue>> {
            val o = AiJson.find(answer) ?: return TaskResult.fail("AI 没有按格式回答体检结果")
            val a = o.optJSONArray("issues") ?: return TaskResult.fail("AI 的回答里没有体检结果")
            val problems = mutableListOf<String>()
            val out = (0 until a.length()).mapNotNull { i ->
                val item = a.optJSONObject(i) ?: return@mapNotNull null.also { problems += "第 ${i + 1} 条格式不对，没要" }
                val quote = quote(item.text("quote"))
                val ref = sent.ref(item.text("ref"))
                val range = quote.takeIf { q -> q.length >= 2 }?.let { q -> QuoteMatch.range(sent.chapterText, q) }
                val problem = item.text("problem")
                when {
                    problem.isEmpty() -> null.also { problems += "第 ${i + 1} 条没说哪里不对，没要" }
                    ref == null -> null.also { problems += "第 ${i + 1} 条引的状态编号「${item.text("ref")}」不在发去的状态里，没要" }
                    range == null -> null.also { problems += "第 ${i + 1} 条引的原句在正文里找不到，没要" }
                    else -> StateIssue(sent.chapterText.substring(range), range, ref.entry.id, ref.tag, ref.label, problem)
                }
            }
            return TaskResult(out, problems)
        }
    }

    /** 读者快检的一项：一句话、引的原句（[range] 找不到为空）。 */
    data class ReaderNote(val line: String, val quote: String, val range: IntRange?)

    /** 读者快检：钩子、爽点（这一章给读者的满足）、节奏，各一句。 */
    data class ReaderNotes(val hook: ReaderNote?, val payoff: ReaderNote?, val pacing: ReaderNote?)

    /**
     * 读者快检：只问三件，每件一句话、引一句正文原句为证。
     * 输出：JSON `{"hook":{"line":"","quote":""},"payoff":{…},"pacing":{…}}`。缺哪一项、原句找不到都照给其余的，problems 里说。
     */
    class ReaderCheck : WritingTask<ReaderNotes>("读者快检", AiJob.CHECK) {
        override val output: Int get() = 1_000
        override val whole: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (src.text.isBlank()) throw AiException("这一章还没有正文")
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】读者快检：这次你当追更的读者，读完本章正文，只回答三件事，每件一句话，各引一句正文原句为证：\n" +
                    "- hook 钩子：章末让不让人想往下翻，靠的是哪一句；\n" +
                    "- payoff 爽点：这一章给了读者什么满足（揭开、反转、出气、收获），在哪一句；没有就直说；\n" +
                    "- pacing 节奏：哪里拖、哪里赶，或者正好，指出一句。\n" +
                    "- 原句一字不差地摘。只输出 JSON：{\"hook\":{\"line\":\"\",\"quote\":\"\"},\"payoff\":{\"line\":\"\",\"quote\":\"\"},\"pacing\":{\"line\":\"\",\"quote\":\"\"}}",
                text = listOf(TextBlock("本章正文：", src.text.take(CHAPTER_CHARS), TextBlock.Cut.BACK, 2_000)),
                reserve = 9_000,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<ReaderNotes> {
            val o = AiJson.find(answer) ?: return TaskResult.fail("AI 没有按格式回答读者快检")
            val problems = mutableListOf<String>()
            fun note(key: String, name: String): ReaderNote? {
                val n = o.optJSONObject(key)
                val line = n?.text("line").orEmpty()
                if (line.isEmpty()) {
                    problems += "缺了“$name”这一项"
                    return null
                }
                val q = quote(n!!.text("quote"))
                val range = q.takeIf { it.length >= 2 }?.let { QuoteMatch.range(sent.chapterText, it) }
                if (range == null) problems += "“$name”引的原句在正文里找不到"
                return ReaderNote(line, range?.let { sent.chapterText.substring(it) } ?: q, range)
            }
            val notes = ReaderNotes(note("hook", "钩子"), note("payoff", "爽点"), note("pacing", "节奏"))
            if (notes.hook == null && notes.payoff == null && notes.pacing == null) return TaskResult(null, problems)
            return TaskResult(notes, problems)
        }
    }

    /**
     * 收尾提议里的一条状态更新：作者逐条勾，勾了的变成账本改动（[op]），走 [WorkStore.applyLedgerByChapter] 一次写入（能按章撤）。
     * [label] 是给作者看的一行（“林月·身体：右臂受伤”“伏笔·玉佩：已回收”）。
     */
    sealed interface StateUpdate {
        val label: String
        val quote: String

        /** 这一条变成的账本改动：[chapterId]、[chapterNo] 是收尾的这一章。 */
        fun op(chapterId: String, chapterNo: Int): LedgerOp

        /** 新加一条（人物现状、发生的事、知情、新伏笔、时间、数值）。 */
        data class Add(val entry: LedgerEntry) : StateUpdate {
            override val quote: String get() = entry.quote
            override val label: String
                get() = when (entry.kind) {
                    LedgerKind.PROMISE -> "新伏笔：" + entry.text
                    else -> (if (entry.subject.isNotBlank()) entry.subject + (if (entry.aspect.isNotBlank()) "·" + entry.aspect else "") + "：" else entry.kind.label + "：") + entry.text
                }

            override fun op(chapterId: String, chapterNo: Int): LedgerOp = LedgerOp.Add(
                entry.copy(from = chapterNo, fromId = chapterId, chapterId = chapterId, origin = LedgerOrigin.SYNC),
            )
        }

        /** 伏笔在这一章收了：[entry] 是账本里那一条（提议时的样子，写入时对不上就整批拒绝，见 [LedgerOp.Update.expected]）。 */
        data class Close(val entry: LedgerEntry, override val quote: String) : StateUpdate {
            override val label: String get() = "伏笔·" + entry.text.take(20) + "：已回收"
            override fun op(chapterId: String, chapterNo: Int): LedgerOp = LedgerOp.Update(
                entry.copy(done = true, closed = chapterNo, closedId = chapterId, state = entry.state.takeUnless { it == PromiseState.DROPPED },
                    quote = quote.ifEmpty { entry.quote }),
                expected = entry,
            )
        }

        /** 伏笔在这一章有了实质推进。 */
        data class Advance(val entry: LedgerEntry, override val quote: String) : StateUpdate {
            override val label: String get() = "伏笔·" + entry.text.take(20) + "：推进"
            override fun op(chapterId: String, chapterNo: Int): LedgerOp = LedgerOp.Advance(entry.id, chapterNo, quote)
        }

        /** 这一条从这一章起不再成立（伤好了、离开了、误会解开了）。 */
        data class End(val entry: LedgerEntry, override val quote: String) : StateUpdate {
            override val label: String
                get() = (if (entry.subject.isNotBlank()) entry.subject + (if (entry.aspect.isNotBlank()) "·" + entry.aspect else "") + "：" else "") +
                    "不再是“" + entry.text.take(20) + "”"

            override fun op(chapterId: String, chapterNo: Int): LedgerOp =
                LedgerOp.Update(entry.copy(until = chapterNo, untilId = chapterId), expected = entry)
        }
    }

    /**
     * 收尾提议：本章摘要（约 150 字）、状态更新清单、下一章要点草稿。都要作者确认：摘要作者可改，状态更新逐条勾
     * （[ops]、[commit]），下一章要点作者改过再存进下一章的卡。
     */
    data class WrapProposal(
        val chapterId: String,
        val chapterNo: Int,
        val summary: String,
        val updates: List<StateUpdate>,
        val next: List<String>,
        /** 这一章新出场的人物、新出现的设定：作者勾了才写进设定包（见 [com.xycs.lingyuereader.WrapSettings]）。 */
        val settings: List<SettingNote> = emptyList(),
    ) {
        /** 作者勾了的几条（[updates] 里的下标）变成的账本改动，次序同 [updates]。 */
        fun ops(chosen: Collection<Int>): List<LedgerOp> = updates.filterIndexed { i, _ -> i in chosen }.map { it.op(chapterId, chapterNo) }

        /** 把勾了的写进账本：一批写入、记一版账本历史、这一章记一笔能撤回的整理记录。返回新加了几条。 */
        fun commit(store: WorkStore, workId: String, chosen: Collection<Int>, label: String = "收尾"): Int {
            val ops = ops(chosen)
            if (ops.isEmpty()) return 0
            return store.applyLedgerByChapter(workId, listOf(ChapterLedgerOps(chapterId, chapterNo, label, ops)), label)
        }
    }

    /**
     * 收尾提议里的一条新设定：[character] 为真是新人物（[name] 是名字，[text] 是身份、和谁什么关系），否则是新的地点、物件、势力、规矩。
     * [quote] 是正文里的原句（找不到为空）。
     */
    data class SettingNote(val character: Boolean, val name: String, val text: String, val quote: String = "") {
        val label: String get() = (if (character) "新人物" else "新设定") + "：" + (if (name.isNotBlank()) "$name——" else "") + text
    }

    /**
     * 收尾提议：读完这一章，给本章摘要、状态更新、下一章要点草稿，和这一章新出现的人物、设定。
     * 输出：JSON
     * `{"summary":"约150字","updates":[{"op":"add","kind":"人物状态","subject":"","aspect":"","text":"","quote":""},`
     * `{"op":"close|advance|end","ref":"状3","quote":""}],"next":["",""]}`。
     * add 的 kind 是 [LedgerKind] 的名字或中文名；close、advance 只对伏笔，end 只对不是伏笔的。读不懂的条目不要，problems 里说；
     * 摘要、状态更新、下一章要点三样里读出一样就算读出了。
     */
    class WrapUp : WritingTask<WrapProposal>("收尾提议", AiJob.WRAP_UP) {
        override val output: Int get() = 2_500
        override val whole: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (src.text.isBlank()) throw AiException("这一章还没有正文")
            val kinds = LedgerKind.entries.joinToString("、") { it.label }
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】收尾提议：这一章写完了，读本章正文，给作者整理三样，作者会逐条确认：\n" +
                    "1. summary：本章摘要，150 字左右，写发生了什么、结果怎样、留下什么悬念。\n" +
                    "2. updates：这一章让【状态】变了什么。op 是 add（新的一条：kind 取 $kinds 之一，subject 谁，aspect 哪一方面，text 一句话）、" +
                    "close（某条伏笔在这一章收了）、advance（某条伏笔有了实质推进）、end（某条状态从这一章起不再成立）；" +
                    "close、advance、end 用 ref 写状态编号（如 状3）。每条都带 quote：正文里能证明它的原句，一字不差。只列正文里写到了的，没把握的不列。\n" +
                    "3. next：下一章的要点草稿，2 到 4 条，每条一句，接着这一章的结尾和没收的伏笔往下走。\n" +
                    "4. settings：这一章新出场的人物、新出现的设定（地点、物件、势力、规矩），【设定】里还没有的才列，最多 $SETTINGS_MAX 条：" +
                    "kind 是 人物 或 设定，name 名字，text 一两句（人物写身份、和谁什么关系；设定写它是什么），quote 正文里的原句。没有就给空数组。\n" +
                    "- 只输出 JSON：{\"summary\":\"\",\"updates\":[{\"op\":\"add\",\"kind\":\"人物状态\",\"subject\":\"\",\"aspect\":\"\",\"text\":\"\",\"quote\":\"\"}," +
                    "{\"op\":\"close\",\"ref\":\"状1\",\"quote\":\"\"}],\"next\":[\"\"],\"settings\":[{\"kind\":\"人物\",\"name\":\"\",\"text\":\"\",\"quote\":\"\"}]}",
                text = listOf(TextBlock("本章正文：", src.text.take(CHAPTER_CHARS), TextBlock.Cut.BACK, 2_000)),
                reserve = 9_000,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<WrapProposal> {
            val o = AiJson.find(answer) ?: return TaskResult.fail("AI 没有按格式回答收尾提议")
            val problems = mutableListOf<String>()
            val summary = o.text("summary")
            if (summary.isEmpty()) problems += "没有本章摘要"
            else if (summary.length > SUMMARY_MAX) problems += "本章摘要写长了（${summary.length} 字）"
            val updates = mutableListOf<StateUpdate>()
            val list = o.optJSONArray("updates") ?: JSONArray().also { problems += "没有状态更新" }
            for (i in 0 until list.length()) {
                val u = list.optJSONObject(i)
                val n = i + 1
                if (u == null) { problems += "第 $n 条状态更新格式不对，没要"; continue }
                val raw = quote(u.text("quote"))
                val range = raw.takeIf { it.length >= 2 }?.let { QuoteMatch.range(sent.chapterText, it) }
                val quote = range?.let { sent.chapterText.substring(it) }.orEmpty()
                if (raw.isNotEmpty() && range == null) problems += "第 $n 条引的原句在正文里找不到，原句没记"
                when (val op = u.text("op").lowercase()) {
                    "add" -> {
                        val kind = kindOf(u.text("kind"))
                        val text = u.text("text")
                        when {
                            kind == null -> problems += "第 $n 条的类别「${u.text("kind")}」认不出，没要"
                            text.isEmpty() -> problems += "第 $n 条是空的，没要"
                            else -> updates += StateUpdate.Add(LedgerEntry(
                                kind = kind, text = text, subject = u.text("subject"), aspect = u.text("aspect"), quote = quote,
                                stance = if (kind == LedgerKind.KNOW) KnowStance.of(u.text("stance")).takeIf { it != KnowStance.KNOWS } else null,
                            ))
                        }
                    }
                    "close", "advance", "end" -> {
                        val ref = sent.ref(u.text("ref"))
                        val promise = ref?.entry?.kind == LedgerKind.PROMISE
                        when {
                            ref == null -> problems += "第 $n 条引的状态编号「${u.text("ref")}」不在发去的状态里，没要"
                            op != "end" && !promise -> problems += "第 $n 条：${ref.tag} 不是伏笔，不能“${if (op == "close") "收" else "推进"}”，没要"
                            op == "end" && promise -> problems += "第 $n 条：${ref.tag} 是伏笔，收伏笔用 close，没要"
                            op == "close" -> updates += StateUpdate.Close(ref.entry, quote)
                            op == "advance" -> updates += StateUpdate.Advance(ref.entry, quote)
                            else -> updates += StateUpdate.End(ref.entry, quote)
                        }
                    }
                    else -> problems += "第 $n 条的 op「$op」认不出，没要"
                }
            }
            val nextRaw = o.optJSONArray("next")
            val next = (0 until (nextRaw?.length() ?: 0)).map { nextRaw!!.optString(it).trim() }.filter { it.isNotEmpty() && it != "null" }
            if (nextRaw == null) problems += "没有下一章要点"
            // 新人物、新设定：旧的回答没有这一项，不算问题。
            val settings = mutableListOf<SettingNote>()
            o.optJSONArray("settings")?.let { a ->
                for (i in 0 until a.length()) {
                    val n = i + 1
                    val x = a.optJSONObject(i)
                    if (x == null) { problems += "第 $n 条新设定格式不对，没要"; continue }
                    val name = x.text("name")
                    val text = x.text("text")
                    if (name.isEmpty() && text.isEmpty()) { problems += "第 $n 条新设定是空的，没要"; continue }
                    val character = x.text("kind").let { it == "人物" || it.equals("character", true) || it == "角色" }
                    if (character && name.isEmpty()) { problems += "第 $n 条新人物没写名字，没要"; continue }
                    val raw = quote(x.text("quote"))
                    val range = raw.takeIf { it.length >= 2 }?.let { QuoteMatch.range(sent.chapterText, it) }
                    if (raw.isNotEmpty() && range == null) problems += "第 $n 条新设定引的原句在正文里找不到，原句没记"
                    settings += SettingNote(character, name, text, range?.let { sent.chapterText.substring(it) }.orEmpty())
                }
            }
            if (settings.size > SETTINGS_MAX) problems += "新设定列多了，只留前 $SETTINGS_MAX 条"
            if (summary.isEmpty() && updates.isEmpty() && next.isEmpty() && settings.isEmpty()) return TaskResult(null, problems)
            return TaskResult(WrapProposal(sent.chapterId, sent.chapterNo, summary, updates, next, settings.take(SETTINGS_MAX)), problems)
        }

        companion object {
            /** 摘要超过这么多字提醒一声（约 150 字，给一倍的余地）。 */
            const val SUMMARY_MAX = 300

            /** 新人物、新设定一次最多列几条。 */
            const val SETTINGS_MAX = 8

            fun kindOf(raw: String): LedgerKind? = raw.trim().let { k ->
                LedgerKind.entries.firstOrNull { it.name.equals(k, ignoreCase = true) || it.label == k }
                    ?: when (k) { "伏笔", "新伏笔" -> LedgerKind.PROMISE; "时间" -> LedgerKind.TIME; "现状", "状态" -> LedgerKind.STATE; "事件" -> LedgerKind.EVENT; else -> null }
            }
        }
    }

    /**
     * 从改稿学（收尾时，作品开着“学我的改法”才做）：几对“AI 原来写的 → 作者改成的”（[pairs]），归纳作者反复的改法，
     * [known] 是已经记下的（黑名单、学到的），不再重复。输出同旧收尾：`{"rules":[{"kind":"rule|ban","text":"","p":1}]}`，
     * 读法见 [EditLearning.parseAi]（指不到那一对的、黑名单词在原段里找不到的、规则抄了正文的都不要）。
     */
    class LearnRules(val pairs: List<Pair<String, String>>, val known: List<String> = emptyList()) :
        WritingTask<List<LearnCandidate>>("从改稿学", AiJob.WRAP_UP) {
        override val output: Int get() = 600
        override val whole: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (pairs.isEmpty()) throw AiException("这一章没有能比对的 AI 原稿")
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】从改稿学：" + WritePrompts.learnRules(pairs, known),
                reserve = 500,
                points = false,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<List<LearnCandidate>> = try {
            TaskResult(EditLearning.parseAi(answer, pairs))
        } catch (e: EditLearning.ParseError) {
            TaskResult.fail(e.message ?: "AI 没有按格式回答")
        }
    }

    /**
     * 整理前情（收尾收好以后）：按 [StoryDigests.plan] 定下的 [job] 更新故事至今、汇总卷摘要。只给章摘要和旧梗概（[WritePrompts.digest]），
     * 输出 `{"story":["一句"],"volume":"卷摘要"}`，读法见 [StoryDigests.parse]（要了的那项读不出就算没读出）。
     */
    class Digest(val job: DigestJob) : WritingTask<Pair<String?, String?>>("整理前情", AiJob.WRAP_UP) {
        override val output: Int get() = 1_500
        override val whole: Boolean get() = true

        override fun frame(src: ContextSource): TaskFrame {
            if (job.isEmpty) throw AiException("这次不用整理前情")
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】整理前情：\n" + WritePrompts.digest(job),
                reserve = 500,
                points = false,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<Pair<String?, String?>> = try {
            TaskResult(StoryDigests.parse(answer, job.story, job.volumeId != null))
        } catch (e: StoryDigests.ParseError) {
            TaskResult.fail(e.message ?: "AI 没有按格式回答")
        }
    }

    // ---------- 开书与规划（docs/writing-v2.md 第五节） ----------

    /** 开书向导起草出来的设定一节：哪一节、正文（可以带 ## 小标题）。 */
    data class SettingDraft(val part: SettingPart, val text: String)

    /**
     * 开书·起草设定：照书名、口味（类型，在【写法】里）和一句卖点 [pitch]，起草设定的几节 [parts]（默认四节都要）。
     * 一次请求流式出来，作者一节一节收、改、重写、不要；重写某一节就是 [parts] 只有那一节（[ask] 是作者加的一句要求）。
     * 已经收下的几节存进了设定包，组装时在【设定】里，AI 照着写、不重复。
     * 输出：每节开头单独一行“【总纲】”这样的节名，下面是这一节的正文。只要一节又没写节名的，整段算这一节；
     * 缺了几节、节名认不出、写了两遍的写进 problems。
     */
    class DraftSetting(val parts: List<SettingPart> = SettingPart.entries, val pitch: String = "", val ask: String = "") :
        WritingTask<List<SettingDraft>>("开书·起草设定", AiJob.OPEN_BOOK) {
        override val output: Int get() = parts.size * 1_200 + 300

        override fun frame(src: ContextSource): TaskFrame {
            if (parts.isEmpty()) throw AiException("没有要起草的设定")
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】开书·起草设定：这是一部刚开的书。照书名、【写法】里的口味（类型）和下面的卖点，" +
                    "起草设定的这几节：${parts.joinToString("、") { it.label }}。作者会一节一节看，收下的才算数。\n" +
                    parts.joinToString("") { "- ${it.label}：${it.guide}\n" } +
                    "- 写具体的名字、地方、规矩，不写“某某”“待定”；人物名字两三个字，彼此好分。\n" +
                    "- 【设定】里已经有的照着它写，不矛盾、不重复。\n" +
                    "- 每节开头单独一行写节名（${parts.joinToString("") { "【${it.label}】" }}），下一行起是这一节的正文，可以用 ## 小标题；节名以外不写别的话。",
                point = pitch.trim().takeIf { it.isNotEmpty() }?.let { "卖点：$it" }.orEmpty(),
                ask = ask,
                reserve = 200,
                points = false,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<List<SettingDraft>> {
            val (head, sections) = split(answer)
            if (sections.isEmpty()) {
                if (parts.size != 1) return TaskResult.fail("AI 没有按【总纲】这样分节，读不出哪段是哪一节")
                val text = clean(head)
                return if (text.isEmpty()) TaskResult.fail("AI 没有写出设定") else TaskResult(listOf(SettingDraft(parts[0], text)))
            }
            val problems = mutableListOf<String>()
            if (clean(head).isNotEmpty()) problems += "第一个节名前面多了几行，没要"
            val out = mutableListOf<SettingDraft>()
            sections.forEach { (name, body) ->
                val part = SettingPart.of(name)
                val text = clean(body)
                when {
                    part == null || part !in parts -> problems += "【$name】不是这次要起草的，没要"
                    out.any { it.part == part } -> problems += "【$name】写了两遍，只要第一遍"
                    text.isEmpty() -> problems += "【$name】是空的"
                    else -> out += SettingDraft(part, text)
                }
            }
            parts.filter { p -> out.none { it.part == p } }.forEach { problems += "【${it.label}】没写" }
            if (out.isEmpty()) return TaskResult(null, problems)
            return TaskResult(out.sortedBy { it.part.ordinal }, problems)
        }

        companion object {
            private val MARKER = Regex("^\\s*[【\\[]\\s*([^】\\]]{1,8}?)\\s*[】\\]]\\s*$")

            /** 按“【节名】”一行分节：第一个节名前面的几行、各节（节名和正文）。写到一半的回答也能分（流式显示时各节的字进各自的格）。 */
            fun split(answer: String): Pair<String, List<Pair<String, String>>> {
                val parts = mutableListOf<Pair<String, StringBuilder>>()
                val head = StringBuilder()
                answer.lines().forEach { line ->
                    val m = MARKER.find(line)
                    if (m != null) parts += m.groupValues[1].trim() to StringBuilder()
                    else (parts.lastOrNull()?.second ?: head).append(line).append('\n')
                }
                return head.toString() to parts.map { it.first to it.second.toString() }
            }

            /** 一节的正文：去掉 ``` 包裹、误写进来的状态编号、两头的空行。 */
            fun clean(body: String): String = body.replace(TAG, "").lines().filterNot { it.trim().startsWith("```") }.joinToString("\n").trim()
        }
    }

    /** 章纲的一行：章号（这一章在目录里的序号，从 1 数）和这一章的要点。 */
    data class OutlineLine(val number: Int, val text: String)

    /**
     * 开书·第一卷章纲：照设定（总纲、人物、世界）和卖点 [pitch]，给第一卷排 [count] 章，每章一行要点。
     * 输出：[count] 行，每行“第k章：要点”（k 从 1 起），见 [lines]。
     */
    class FirstVolume(val count: Int = DEFAULT_CHAPTERS, val pitch: String = "", val ask: String = "") :
        WritingTask<List<OutlineLine>>("开书·第一卷章纲", AiJob.PLAN) {
        override val output: Int get() = count * 80 + 300

        override fun frame(src: ContextSource): TaskFrame {
            if (count !in 1..MAX_CHAPTERS) throw AiException("一次排 1 到 $MAX_CHAPTERS 章")
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】开书·第一卷章纲：照【设定】（总纲、人物、世界）和下面的卖点，给第一卷排 $count 章，每章一行要点。\n" +
                    LINE_RULES +
                    "- 前三章就把主角推进主要冲突；卷末一章留一个让人想往下看的钩子。\n" +
                    lineFormat(1, count),
                point = pitch.trim().takeIf { it.isNotEmpty() }?.let { "卖点：$it" }.orEmpty(),
                ask = ask,
                reserve = 200,
                points = false,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<List<OutlineLine>> = lines(answer, 1, count)
    }

    /**
     * 接下来几章：照总纲、状态和已有的章纲 [outline]（目录里前面各章的章名和要点），给第 [first] 章起的 [count] 章各排一行要点。
     * 输出同 [FirstVolume]：每行“第k章：要点”，k 从 [first] 到 [first] + [count] − 1。
     */
    class NextChapters(val first: Int, val count: Int = DEFAULT_NEXT, val outline: String = "", val ask: String = "") :
        WritingTask<List<OutlineLine>>("章纲·接下来 $count 章", AiJob.PLAN) {
        override val output: Int get() = count * 80 + 300

        override fun frame(src: ContextSource): TaskFrame {
            if (count !in 1..MAX_CHAPTERS) throw AiException("一次排 1 到 $MAX_CHAPTERS 章")
            val last = first + count - 1
            return TaskFrame(
                label = label,
                instruction = "【${ContextPart.TASK.title}】接下来 $count 章：照【设定】里的总纲、【状态】和下面已有的章纲，接着排第 $first 到第 $last 章，每章一行要点。\n" +
                    LINE_RULES +
                    "- 接着已有的章纲和写到的地方往下走，朝总纲的方向推；开着的伏笔挑合适的章埋、推、收，写明是哪一条。\n" +
                    "- 不重复已有章纲里写过的事。\n" +
                    lineFormat(first, count),
                text = listOf(TextBlock("已有的章纲（按目录）：", outline.ifBlank { "（还没有）" }, TextBlock.Cut.FRONT, 300)),
                ask = ask,
                reserve = 1_500,
                points = false,
            )
        }

        override fun parse(answer: String, sent: ContextRecord): TaskResult<List<OutlineLine>> = lines(answer, first, count)
    }
}

/**
 * 开书向导起草的设定四节：[label] 是节名（给作者看、也是 AI 回答里的节名），收下后存成设定包里 [kind] 类、标题 [title] 的一份文档
 * （人物两节存成两份人物档案，每个人一个“## 名字”小节，上下文组装照常认得出人物）。[guide] 是让 AI 写什么。
 */
enum class SettingPart(val label: String, val kind: PackKind, val title: String, val guide: String) {
    OUTLINE("总纲", PackKind.OUTLINE, "总纲", "全书的主线、主要冲突和大致走向（分三四个阶段），四五百字；用“## 主线”“## 走向”这样的小标题分节，结局只写方向，不写细节。"),
    HERO("主角", PackKind.CHARACTER, "主角", "主角一人，用“## 名字”开头一节：身份、想要什么、怕什么、性格、说话方式、一样标志性的东西，三百字左右。"),
    CAST("主要人物", PackKind.CHARACTER, "主要人物", "主角以外的三到五个主要人物，每人一节，用“## 名字”开头：和主角什么关系、想要什么、说话方式，每人一百来字。"),
    WORLD("世界", PackKind.CANON, "世界", "故事发生的世界：时代和地方、要紧的规矩、几股势力；用“## 小标题”分节，只写会影响情节的，四五百字。"),
    ;

    companion object {
        fun of(name: String): SettingPart? = name.trim().let { n -> entries.firstOrNull { it.label == n } ?: if (n == "人物" || n == "配角") CAST else if (n == "世界观") WORLD else null }
    }
}
