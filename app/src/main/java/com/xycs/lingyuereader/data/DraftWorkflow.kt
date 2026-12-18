package com.xycs.lingyuereader.data

import org.json.JSONObject
import java.security.MessageDigest

/** Candidate manuscripts never become confirmed story state merely because these checks passed. */
enum class DraftStage(val label: String) {
    IDLE("未审读"), PREPARING("核对本章任务"), CREATING("创作正文"),
    REVIEWING("审读本稿"), REVISING("按核实意见修订"), CHECKING("本机检查"),
    READY("待你采纳"), NEEDS_REVIEW("需要核对"), STOPPED("已停止，稿件保留"), ERROR("本次未完成"),
}

data class DraftFinding(
    val kind: String,
    val quote: String,
    val problem: String,
    val basis: String,
    val fix: String = "",
    val required: Boolean = false,
    /** A located quotation is evidence of source text, not proof that the inference is correct. */
    val sourceRef: String = "",
    val sourceQuote: String = "",
    val sourceLocated: Boolean? = null,
    /** 原句能否在本稿中找到；找不到的必改项只留作待核，不当作已核实的依据。 */
    val quoteLocated: Boolean = true,
    /** 哪一类问题（AI 标的；没标为空）。 */
    val category: ReviewCategory? = null,
    /** 轻重：[required] 为真时总是必改，否则是建议或可选。 */
    val severity: ReviewSeverity = if (required) ReviewSeverity.REQUIRED else ReviewSeverity.SUGGESTED,
) {
    /**
     * 作者标“不改”认的是这一条：事实还是写法、哪个类别，加原句（按 [QuoteMatch] 比）。重新审读挑出同一句、同一类，照旧算不改；
     * 同一句上不同类别的两条（比如一条时间线、一条命名与数量）各算各的。不带问题的说法：重新审读时 AI 换个说法，不该就不认了。
     */
    val key: String get() = kind + "\u0000" + category?.name.orEmpty() + "\u0000" + QuoteMatch.key(quote)

    /** 界面上的小标签：依据未核实、来源待核、必改，其余写轻重。 */
    val tag: String get() = when {
        !quoteLocated -> "依据未核实"
        sourceLocated == false -> "来源待核"
        required -> "必改"
        else -> severity.takeIf { it != ReviewSeverity.REQUIRED }?.label ?: "建议"
    }

    fun render(): String = buildString {
        append(when {
            !quoteLocated -> "依据未核实"
            sourceLocated == false -> "待核"
            required -> "必改"
            else -> severity.takeIf { it != ReviewSeverity.REQUIRED }?.label ?: "建议"
        }).append(" · ").append(kind)
        category?.let { append(" · ").append(it.label) }
        append("：").append(problem)
        if (quote.isNotBlank()) append("\n原句：").append(quote)
        if (basis.isNotBlank()) append("\n依据：").append(basis)
        if (sourceLocated == true) append("\n可定位原文（").append(sourceRef).append("）：").append(sourceQuote)
        if (!quoteLocated) append("\n原句在本稿中找不到：不能作为已核实的必改意见")
        if (sourceLocated == false) append("\n来源待核：不能作为已核实的必改意见")
        if (fix.isNotBlank()) append("\n可用改法：").append(fix)
    }
}

/** A report belongs to exactly one manuscript and one material snapshot. No persisted implicit pass. */
data class DraftAssessment(
    val manuscript: String,
    val materials: String,
    val summary: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
    val findings: List<DraftFinding> = emptyList(),
    val localIssues: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
    val round: Int = 0,
    /** 作者标了“不改”的几条（[DraftFinding.key]）：只在本机、跟着这一稿，重新审读时带过去；不算通过，只是修订时不发给 AI。 */
    val ignored: Set<String> = emptySet(),
) {
    val passed: Boolean get() = missing.isEmpty() && findings.none { it.required } && localIssues.isEmpty()
    fun matches(text: String, fingerprint: String): Boolean = manuscript == DraftChecks.hash(text) && materials == fingerprint
    fun ignored(finding: DraftFinding): Boolean = finding.key in ignored

    /** 还有可以交给 AI 修订的：没标不改的必改意见，或本机检查要处理的。 */
    val revisable: Boolean get() = findings.any { it.required && !ignored(it) } || localIssues.isNotEmpty()

    /**
     * [withFindings] 为假时不列一条条意见（草稿页把意见一条一行另列，能逐条处理），其余照旧。
     * [requiredOnly] 是交给修订的：只带没标不改的必改意见和本机检查，不带资料缺项（依据未核实的必改项也列在那里，不是修订依据）。
     */
    fun render(requiredOnly: Boolean = false, withFindings: Boolean = true): String = buildString {
        if (!requiredOnly && summary.isNotEmpty()) append("最影响本章的问题：\n").append(summary.joinToString("\n") { "- $it" }).append("\n\n")
        if (!requiredOnly && missing.isNotEmpty()) append("资料缺项（未判定为事实错误）：\n").append(missing.joinToString("\n") { "- $it" }).append("\n\n")
        // 必改的列在前面，其余照原来的先后（建议按轻重排过）。修订用的（[requiredOnly]）不带作者标了不改的。
        val shown = if (requiredOnly) findings.filter { it.required && !ignored(it) } else findings.sortedByDescending { it.required }
        if (withFindings) shown.forEach { append(it.render()).append("\n\n") }
        if (localIssues.isNotEmpty()) append("本机检查需要处理：\n").append(localIssues.joinToString("\n") { "- $it" }).append("\n\n")
        if (!requiredOnly && notes.isNotEmpty()) append("供作者核对：\n").append(notes.joinToString("\n") { "- $it" }).append('\n')
    }.trim()
}

/**
 * 审读意见里的“原句”能不能在正文里找到：去掉空白，全角字母数字与标点统一成半角，弯引号统一成直引号再比。
 * 本稿审读（[DraftChecks.parse]）、三道审稿（[com.xycs.lingyuereader.ai.WritePrompts.parseReview]）、AI 腔审读共用这一份。
 */
object QuoteMatch {
    private fun fold(ch: Char): Char? = if (ch.isWhitespace() || ch == '\u3000') null else when (ch) {
        in '\uFF01'..'\uFF5E' -> ch - 0xFEE0
        '。' -> '.'
        '、' -> ','
        '“', '”', '「', '」' -> '"'
        '‘', '’', '『', '』' -> '\''
        else -> ch
    }

    /** 比对用的键。 */
    fun key(text: String): String = buildString(text.length) { for (ch in text) fold(ch)?.let { append(it) } }

    fun found(text: String, quote: String): Boolean = key(quote).let { it.isNotEmpty() && it in key(text) }

    /** 原句在 [text] 里对应的那一段原文（按键比对，再映回原文的位置）；找不到为 null。界面上定位、选中用这一段。 */
    fun locate(text: String, quote: String): String? = range(text, quote)?.let { text.substring(it) }

    /** 同 [locate]，给的是那一段在 [text] 里的位置（第一处）：跨段（中间有换行）的也找得到。找不到为 null。 */
    fun range(text: String, quote: String): IntRange? {
        val q = key(quote)
        if (q.isEmpty()) return null
        val folded = StringBuilder(text.length)
        val at = IntArray(text.length)
        text.forEachIndexed { i, ch -> fold(ch)?.let { at[folded.length] = i; folded.append(it) } }
        val start = folded.indexOf(q)
        if (start < 0) return null
        return at[start]..at[start + q.length - 1]
    }
}

object DraftChecks {
    /** 可取舍的建议（写法关、本稿审读、AI 腔）一章最多列几条：必改的不限，建议多了作者看不过来。 */
    const val STYLE_MAX = 8

    fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    /**
     * Malformed answers are errors, never an empty successful review. 单条意见的原句对不上本稿时不作废整份：
     * 可取舍的建议直接丢掉；必改项保留、标“依据未核实”并列入缺项，这份审读不能通过，也不据它自动修订。
     */
    fun parse(answer: String, text: String, fingerprint: String, evidence: ReviewEvidence? = null): DraftAssessment {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        require(start >= 0 && end > start) { "审读回答不是要求的格式，尚未通过审读" }
        val root = try { JSONObject(answer.substring(start, end + 1)) }
        catch (e: Exception) { throw IllegalArgumentException("审读回答无法解析，尚未通过审读", e) }
        fun strings(key: String): List<String> {
            val a = root.optJSONArray(key) ?: throw IllegalArgumentException("审读回答缺少 $key，尚未通过审读")
            require(a.length() <= 100) { "审读回答条目过多，请重新审读" }
            return (0 until a.length()).map { i ->
                require(a.get(i) is String) { "审读回答的 $key 格式有误" }
                a.getString(i).trim()
            }.filter { it.isNotBlank() }
        }
        val summary = strings("summary").take(3)
        val missing = strings("missing").toMutableList()
        val notes = mutableListOf<String>()
        val items = root.optJSONArray("issues") ?: throw IllegalArgumentException("审读回答缺少 issues，尚未通过审读")
        require(items.length() <= 100) { "审读意见过多，请重新审读" }
        val manuscript = QuoteMatch.key(text)
        val findings = (0 until items.length()).mapNotNull { n ->
            val i = items.getJSONObject(n)
            val kind = i.getString("kind")
            require(kind in setOf("FACT", "CRAFT")) { "审读意见类别无法识别" }
            val quote = i.getString("quote").trim()
            val problem = i.getString("problem").trim()
            val basis = i.getString("basis").trim()
            require(problem.isNotBlank() && basis.isNotBlank()) { "审读意见没有问题说明或依据，尚未通过审读" }
            // 轻重：照旧认 required；新的回答带 severity（必改 / 建议 / 可选），只有 severity 时必改即 required。
            val severity = ReviewSeverity.of(i.optString("severity"))
            require(i.opt("required") is Boolean || severity != null) { "审读意见没有区分必改与建议" }
            val required = i.opt("required") as? Boolean ?: (severity == ReviewSeverity.REQUIRED)
            val quoteFound = QuoteMatch.key(quote).let { it.isNotEmpty() && it in manuscript }
            if (!quoteFound) {
                if (!required) return@mapNotNull null
                missing += "审读第 ${n + 1} 条必改意见的原句在本稿中找不到，依据未核实，请核对：$problem"
            }
            val sourceRef = i.optString("source_ref").trim()
            val sourceQuote = i.optString("source_quote").trim()
            val located = if (evidence != null && (required || kind == "FACT"))
                evidence.locates(sourceRef, sourceQuote, kind) else null
            if (located == false) {
                val warning = "审读第 ${n + 1} 条${if (kind == "FACT") "事实" else "写法"}意见的来源无法在本次资料中定位，请核对后再改：$problem"
                if (required) missing += warning else notes += warning
            }
            val kept = required && located != false && quoteFound
            required to DraftFinding(kind, quote, problem, basis, i.optString("fix"), kept,
                sourceRef, sourceQuote, located, quoteFound, ReviewCategory.of(i.optString("category")),
                if (kept) ReviewSeverity.REQUIRED else severity?.takeIf { it != ReviewSeverity.REQUIRED } ?: ReviewSeverity.SUGGESTED)
        }.let { all ->
            // 要求必改的（核没核实都算）全留着；其余按轻重排，最多 [STYLE_MAX] 条。
            all.filter { it.first }.map { it.second } +
                all.filterNot { it.first }.map { it.second }.sortedBy { it.severity.ordinal }.take(STYLE_MAX)
        }
        return DraftAssessment(hash(text), fingerprint, summary, missing.distinct(), findings, notes = notes.distinct())
    }

    /** Numerical targets are overridable per chapter; elastic targets remain notes, not hard quotas. */
    fun local(text: String, rules: RuleSet, target: String): Pair<List<String>, List<String>> {
        val single = Regex("^(?:约|大约|目标(?:字数|篇幅)?[：:]?|恰好|严格|正好)?\\s*([0-9０-９零〇一二两三四五六七八九十百千万]+)\\s*(汉字|字)?\\s*(?:左右|上下)?$").matchEntire(target.trim())
        val goal = single?.groupValues?.get(1)?.let { CheckRules.cn(it.replace('〇', '零')) }?.takeIf { it > 0 }
        val singleRule = goal?.let { CheckRule.Length(it, it, single?.groupValues?.get(2) == "汉字", RuleSource("本章目标篇幅", 1, target)) }
        val targetRule = CheckRules.parse("字数：$target", "本章目标篇幅").rules.filterIsInstance<CheckRule.Length>().firstOrNull() ?: singleRule
        val elastic = Regex("约|左右|弹性|建议|试写").containsMatchIn(target) || (singleRule != null && !Regex("恰好|严格|正好").containsMatchIn(target))
        val base = if (targetRule == null) rules else rules.copy(rules = rules.rules.filterNot { it is CheckRule.Length } + if (elastic) emptyList() else listOf(targetRule))
        val issues = CheckRules.check(text, base).hits.map { it.message }.toMutableList()
        val notes = mutableListOf<String>()
        if (rules.unknown.isNotEmpty()) notes += "${rules.unknown.size} 条检查规则尚未识别，需作者核对；本机未对这些规则给出通过结论"
        if (targetRule != null && elastic) notes += CheckRules.check(text, RuleSet(listOf(targetRule))).hits.map { "弹性篇幅：${it.message}" }
        if (text.isBlank()) issues += "本稿没有完整正文"
        if (Regex("(?m)^\\s*(?:#{1,6}\\s+|```|【(?:写作说明|创作说明|审读报告|修订说明)】|(?:分析|写作思路|审稿报告|修订说明)[：:])").containsMatchIn(text)) {
            issues += "正文混入分析、报告或 Markdown 标记，请分开保存"
        }
        if (Regex("\\*\\*[^*\\n]+\\*\\*").containsMatchIn(text)) issues += "正文含 Markdown 强调标记，请保留纯正文"
        if (text.trimStart().startsWith("{") && Regex("\"(?:issues|summary|missing|analysis)\"\\s*:").containsMatchIn(text)) issues += "本稿返回的是分析或审读数据，尚未得到完整正文"
        if (Regex("\\[(?:待补|待填写|此处填写|角色[AB甲乙])[^\\]]*]|TODO|（回答太长，后面被截断了。\uFF09|（模型中途停止了回答。\uFF09").containsMatchIn(text)) {
            issues += "本稿含占位说明或未完成标记，不能作为完整章节"
        }
        return issues.distinct() to notes.distinct()
    }
}

data class DraftWorkflowResult(val text: String, val assessment: DraftAssessment, val stage: DraftStage)

/**
 * Three actual stages. Re-review after a revision; do not reuse the earlier draft's report.
 * 默认审完就停（[autoRevise] 为假）：有必改意见也等作者一条条看，点了“按必改意见修订”“按这条修订”才改
 * （[reviseWith] 是交给修订的意见，先按它改 [initial]，再审一遍）。作者开着“审读后自动修订一轮”时照原来，最多自动改一轮。
 * [ignored] 是作者标了不改的几条（[DraftFinding.key]），审出来照样列着，只是不拿去自动修订。
 */
object DraftWorkflow {
    const val MAX_REVISIONS = 1

    suspend fun run(
        task: ChapterWritingTask,
        rules: RuleSet,
        initial: String? = null,
        create: suspend () -> String,
        review: suspend (String) -> String,
        revise: suspend (String, String) -> String,
        onStage: suspend (DraftStage, String, DraftAssessment?) -> Unit = { _, _, _ -> },
        evidence: ReviewEvidence? = null,
        autoRevise: Boolean = false,
        reviseWith: String? = null,
        ignored: Set<String> = emptySet(),
    ): DraftWorkflowResult {
        require(task.blocking.isEmpty()) { task.blocking.joinToString("；") }
        var text = initial?.takeIf { it.isNotBlank() } ?: run {
            require(reviseWith == null) { "没有可修订的稿子" }
            onStage(DraftStage.CREATING, "", null)
            create().trim().also { require(it.isNotBlank()) { "AI 没有返回正文" } }
        }
        var round = 0
        if (reviseWith != null) {
            // 作者点的修订：改完一定再审一遍（改出来和原稿一样也审，给的是这一稿的新结果）。
            onStage(DraftStage.REVISING, text, null)
            text = revise(text, reviseWith).trim().also { require(it.isNotBlank()) { "修订未返回完整正文，原稿已保留" } }
            round = 1
        }
        while (true) {
            onStage(DraftStage.CHECKING, text, null)
            val (local, notes) = DraftChecks.local(text, rules, task.targetLength)
            onStage(DraftStage.REVIEWING, text, null)
            val assessment = DraftChecks.parse(review(text), text, task.fingerprint, evidence).let { parsed ->
                parsed.copy(localIssues = local, notes = (parsed.notes + notes).distinct(), round = round, ignored = ignored)
            }
            if (assessment.passed || assessment.missing.isNotEmpty() || !autoRevise || round >= MAX_REVISIONS || !assessment.revisable) {
                val stage = if (assessment.passed) DraftStage.READY else DraftStage.NEEDS_REVIEW
                onStage(stage, text, assessment)
                return DraftWorkflowResult(text, assessment, stage)
            }
            onStage(DraftStage.REVISING, text, assessment)
            val revised = revise(text, assessment.render(requiredOnly = true)).trim()
            require(revised.isNotBlank()) { "修订未返回完整正文，原稿已保留" }
            if (revised == text) {
                onStage(DraftStage.NEEDS_REVIEW, text, assessment)
                return DraftWorkflowResult(text, assessment, DraftStage.NEEDS_REVIEW)
            }
            text = revised
            round++
        }
    }
}
