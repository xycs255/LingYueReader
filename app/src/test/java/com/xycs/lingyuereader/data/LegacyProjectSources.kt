package com.xycs.lingyuereader.data

/*
 * 改前（fec434e）的设定包筛选，原样抄来只改了名字：测试拿它和现在带缓存的实现（[ProjectSources]）比，
 * 同一输入筛出来的必须一模一样。别改这里的算法。项目包模式删了（写作模式 v2 第 7 步），编本章任务那一半跟着删了。
 */
object LegacyProjectSources {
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

    fun pieces(doc: PackDoc, text: String): List<Pair<PackDoc, String>> {
        val lines = text.removePrefix("\uFEFF").lines()
        val markers = lines.mapIndexedNotNull { i, line -> sourceMark.matchEntire(line.trim())?.let { i to it.groupValues[1] } }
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

    fun forPhase(docs: List<Pair<PackDoc, String>>, phase: WritingPhase): List<Pair<PackDoc, String>> {
        // Keep independent sources before their compilation copies regardless of import order.
        val ordered = docs.sortedWith(compareBy<Pair<PackDoc, String>>(
            { (_, text) -> text.lineSequence().filter { sourceMark.matches(it.trim()) }.take(2).count() >= 2 },
            { it.first.priority }, { it.first.title },
        ))
        val expanded = ordered.flatMap { (d, t) -> pieces(d, t) }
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
