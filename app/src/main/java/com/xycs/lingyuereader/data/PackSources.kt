package com.xycs.lingyuereader.data

import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

/**
 * 读出来的一份设定包，连同解析的结果：按阶段筛过的资料（[forPhase]）、细纲段落（[outlineEntries]）、挑好的本章资料（[brief]）。
 *
 * 为什么要记：整个设定包读一遍、合订本拆行逐行过正则、按阶段筛，再挑一遍本章资料，一百多万字的设定包要分配几百 MB，
 * 几次叠在一起能把 256 MB 的堆撑爆。设定包没变（[version] 一样）就用这一份，变了整份重算。每部作品只记当前这一份（见 [PackSourceCache]）。
 */
class PackSources internal constructor(
    val workId: String,
    internal val version: List<Any>,
    /** 设定包里的文档和正文，顺序同 [WorkStore.pack]。 */
    val raw: List<Pair<PackDoc, String>>,
) {
    /** 每份文档拆开合订本的结果，只拆一次。 */
    private val split: List<List<Pair<PackDoc, String>>> by lazy { raw.map { (d, t) -> ProjectSources.pieces(d, t) } }
    private val expanded: List<Pair<PackDoc, String>> by lazy { ProjectSources.expand(raw, split) }
    private val phases = HashMap<WritingPhase, List<Pair<PackDoc, String>>>()

    fun forPhase(phase: WritingPhase): List<Pair<PackDoc, String>> =
        synchronized(phases) { phases[phase] } ?: ProjectSources.select(expanded, phase).let { fresh ->
            synchronized(phases) { phases.getOrPut(phase) { fresh } }
        }

    val outlineEntries: List<OutlineEntry> by lazy { outlineEntriesOf(workId, forPhase(WritingPhase.CREATE)) }

    /** 挑本章资料用的切块、二元组、人物表：跟着这一版设定包走，每次挑资料不再整包重算。 */
    val prep = BriefPrep()

    /** 挑好的本章资料：同样的参数（[key] 里是挑资料用到的全部输入）只挑一次。最多记几份，旧的丢掉。 */
    private val briefs = object : LinkedHashMap<List<Any?>, ChapterBrief>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Any?>, ChapterBrief>?) = size > BRIEFS
    }

    fun brief(key: List<Any?>, build: () -> ChapterBrief): ChapterBrief =
        synchronized(briefs) { briefs[key] } ?: build().also { fresh -> synchronized(briefs) { briefs[key] = fresh } }

    companion object {
        private const val BRIEFS = 6

        /** 最近几份（弱引用）：传进来的列表就是某份的 [raw] 时，[ProjectSources] 直接用它算好的结果。 */
        private val recent = ArrayDeque<WeakReference<PackSources>>()

        internal fun remember(sources: PackSources) = synchronized(recent) {
            recent.removeAll { it.get().let { s -> s == null || s === sources } }
            recent.addFirst(WeakReference(sources))
            while (recent.size > 4) recent.removeLast()
        }

        /** 只认同一个列表对象（不比内容）：内容一样的另一份列表照常现算。 */
        internal fun of(docs: List<Pair<PackDoc, String>>): PackSources? = synchronized(recent) {
            recent.firstNotNullOfOrNull { ref -> ref.get()?.takeIf { it.raw === docs } }
        }
    }
}

/**
 * 每个 [WorkStore] 一个：只记当前作品的一份设定包（换了作品或设定包变了就换掉旧的），不会越攒越多。
 * [reads] 数设定包整份读了几次，测试拿来看有没有重复读。
 */
internal class PackSourceCache {
    @Volatile private var current: PackSources? = null
    val reads = AtomicInteger()

    fun cached(workId: String, version: List<Any>): PackSources? = current?.takeIf { it.workId == workId && it.version == version }

    /** 每部作品一把锁：同一部作品的设定包同时只读一份（几处几乎同时要用时，以前各读一整份）。 */
    private val reading = HashMap<String, Any>()

    fun readLock(workId: String): Any = synchronized(reading) { reading.getOrPut(workId) { Any() } }

    /** 读文档放在锁外（读的时候要拿 [WorkStore] 的锁），读完再放进来；两边同时读了同一版，留先放进来的那份。 */
    fun put(fresh: PackSources): PackSources = synchronized(this) {
        cached(fresh.workId, fresh.version) ?: fresh.also { current = it; PackSources.remember(it) }
    }

    /** 放掉记着的设定包（系统内存紧张、应用退到后台时）：下次用到再读。 */
    fun clear() { current = null }
}

/** One job has one stage. A chapter-writing template is not an instruction to its reviewer. */
enum class WritingPhase { CREATE, REVIEW, REVISE, ASSIST, SYNC }

/**
 * Select the current stage before constructing either the prompt prefix or read_doc/search tools.
 * Compilations with explicit “来源文件” boundaries are expanded so embedded stage templates cannot
 * leak through as an apparently ordinary reference document. Independent copies win exact duplicates.
 * 原来在 data/ChapterWritingTask.kt 里；项目包模式删了（写作模式 v2 第 7 步），按阶段筛资料、拆合订本是设定包解析的一部分，留在这里。
 */
object ProjectSources {
    private val sourceMark = Regex("^来源文件[：:]\\s*(.+?)\\s*$")
    private val collectionTitle = Regex("^【\\d{1,3}】.+$")
    private val decoration = Regex("^[═=─━—_-]{4,}$")
    private val archived = Regex("(?:^|[（(_/\\s-])(?:历史版本|旧版|归档|废弃)(?=$|[）)\\s_.-]|\\d|项目包|总纲|细纲|稿|备份)")
    private val reference = Regex("验证样章|参考样章|未定样章|试写样章|阅读边界|学习笔记|写作学习|维护记录")

    fun phaseOf(title: String): WritingPhase? {
        if (!Regex("提示词|(?i:prompt)").containsMatchIn(title)) return null
        return when {
            Regex("审读|审稿|审核|复核|(?i:review)").containsMatchIn(title) -> WritingPhase.REVIEW
            Regex("修订|修稿|改稿|(?i:revis)").containsMatchIn(title) -> WritingPhase.REVISE
            Regex("正文|创作|写章|写作|(?i:draft|creat)").containsMatchIn(title) -> WritingPhase.CREATE
            else -> null
        }
    }

    private fun name(path: String) = path.substringAfterLast('/').substringBeforeLast('.').trim()
    private fun normalized(text: String) = text.removePrefix("\uFEFF").replace(Regex("\\s|　"), "")

    /** 没有“来源文件”四个字，就不可能有来源行：大文档不必拆行、过正则。 */
    private const val MARK = "来源文件"

    private fun marker(line: String): String? =
        if (!line.contains(MARK)) null else sourceMark.matchEntire(line.trim())?.groupValues?.get(1)

    /** 至少两行来源行才算合订本（排序用：独立文件排在合订本前面）。 */
    internal fun compilation(text: String): Boolean =
        text.contains(MARK) && text.lineSequence().filter { marker(it) != null }.take(2).count() >= 2

    internal fun pieces(doc: PackDoc, text: String): List<Pair<PackDoc, String>> {
        // 绝大多数文档没有来源行：原样返回，不拆行、不跑正则（几十万字的文档拆行再逐行匹配，是真机上内存溢出的地方）。
        if (!text.contains(MARK)) return listOf(doc to text)
        val lines = text.removePrefix("\uFEFF").lines()
        // 只有含“来源文件”的行才过正则。
        val markers = lines.mapIndexedNotNull { i, line -> marker(line)?.let { i to it } }
        if (markers.size < 2) return listOf(doc to text)
        // An explicit source line must be part of an actual compilation, not two prose quotations.
        if (!doc.title.contains("合订本") && markers.none { (i, _) -> i > 0 && collectionTitle.matches(lines[i - 1].trim()) }) return listOf(doc to text)
        fun start(i: Int): Int {
            var at = i
            if (at > 0 && collectionTitle.matches(lines[at - 1].trim())) at--
            if (at > 0 && decoration.matches(lines[at - 1].trim())) at--
            return at
        }
        return markers.mapIndexedNotNull { index, (line, path) ->
            val end = markers.getOrNull(index + 1)?.first?.let(::start) ?: lines.size
            val body = lines.subList(line + 1, end).dropWhile { it.isBlank() || decoration.matches(it.trim()) }
                .dropLastWhile { it.isBlank() || decoration.matches(it.trim()) }.joinToString("\n").trim()
            if (body.isBlank()) return@mapIndexedNotNull null
            val classified = PackImport.classify(path, body)
            val label = name(path)
            val kind = if (path.startsWith("参考/") || reference.containsMatchIn(label)) PackKind.REFERENCE else classified.kind
            doc.copy(id = "${doc.id}::$path", title = label, kind = kind, priority = kind.priority, always = kind.always, words = body.length) to body
        }
    }

    /** 排好序、拆开合订本：各阶段共用这一份，只拆一次。[split] 是每份文档拆开的结果（缓存里已经拆过的直接给）。 */
    internal fun expand(docs: List<Pair<PackDoc, String>>, split: List<List<Pair<PackDoc, String>>> = docs.map { (d, t) -> pieces(d, t) }): List<Pair<PackDoc, String>> {
        // Keep independent sources before their compilation copies regardless of import order.
        // 排序键每份只算一次：以前比较一次就把整份文本按行扫一遍。
        val bundled = docs.map { (_, text) -> compilation(text) }
        return docs.indices.sortedWith(compareBy<Int>({ bundled[it] }, { docs[it].first.priority }, { docs[it].first.title }))
            .flatMap { split[it] }
    }

    fun forPhase(docs: List<Pair<PackDoc, String>>, phase: WritingPhase): List<Pair<PackDoc, String>> =
        PackSources.of(docs)?.forPhase(phase) ?: select(expand(docs), phase)

    internal fun select(expanded: List<Pair<PackDoc, String>>, phase: WritingPhase): List<Pair<PackDoc, String>> {
        val independent = expanded.filter { "::" !in it.first.id }.map { it.first.kind.name + "|" + normalized(it.first.title) }.toSet()
        val seen = HashSet<String>()
        return expanded.mapNotNull { (d, text) ->
            if (archived.containsMatchIn(d.title)) return@mapNotNull null
            // The independently supplied current outline is authoritative; a stale embedded copy
            // must not append a second or contradictory event.
            if ("::" in d.id && d.kind.name + "|" + normalized(d.title) in independent) return@mapNotNull null
            val template = phaseOf(d.title)
            if (template != null && template != phase) return@mapNotNull null
            val isReference = reference.containsMatchIn(d.title) || d.kind == PackKind.TECHNIQUE || d.kind == PackKind.REFERENCE
            val body = text.trim()
            // Identical material imported under different filenames is still one source of facts.
            val key = d.kind.name + "|" + normalized(body)
            if (!seen.add(key)) return@mapNotNull null
            val material = if (isReference && reference.containsMatchIn(d.title)) d.copy(kind = PackKind.REFERENCE, always = false) else d
            val qualifier = "【资料性质：方法或背景参考，不是用户已定正文；不得把其中样章与规划当作已发生事实】"
            material to if (isReference && !body.startsWith(qualifier)) "$qualifier\n$body" else body
        }
    }
}
