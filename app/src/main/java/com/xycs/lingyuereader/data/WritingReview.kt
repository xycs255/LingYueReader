package com.xycs.lingyuereader.data

import org.json.JSONArray
import com.xycs.lingyuereader.ai.AiCost
import com.xycs.lingyuereader.ai.AiUsage
import com.xycs.lingyuereader.ai.ContextSummary
import com.xycs.lingyuereader.ai.UsageRow
import org.json.JSONObject

/**
 * 三道审稿，照“先核事实、因果、视角和承接，再审写法，最后对照规则”的次序：
 * 前两道请 AI 对照设定资料和写作规范挑问题，第三道用本机的检查规则。
 */
enum class ReviewGate(val label: String, val hint: String) {
    FACT("事实关", "对照设定资料、细纲卡、察觉表和上一章：事实、因果、视角、承接、人物有没有提前知道"),
    CRAFT("写法关", "只按设定包里的写作规范、称谓与语气：对白、旁白、场面、套话"),
    RULES("规则关", "检查规则，在本机算"),
}

/**
 * 审读意见是哪一类（事实关、本稿审读里写给作者看的小标签）。写法上的毛病另有 [ToneKind]；认不出的算 [OTHER]。
 */
enum class ReviewCategory(val label: String) {
    TIMELINE("时间线"), KNOWLEDGE("人物认知"), POWER("能力/境界"), NAMES("命名与数量"), WORLD("世界规则"),
    POV("视角漂移"), ADDRESS("称谓不一致"), OTHER("其他");

    companion object {
        /** 模型写的类别名（或旧存档里的枚举名）；空着为 null，认不出的算“其他”。 */
        fun of(s: String?): ReviewCategory? {
            val t = s?.trim().orEmpty()
            if (t.isEmpty() || t == "null") return null
            return entries.firstOrNull { it.name == t || it.label == t } ?: OTHER
        }

        val labels: String get() = entries.joinToString("、") { it.label }
    }
}

/** 审读意见轻重：必改、建议、可选。只有必改算“要改的”（[DraftFinding.required]）；排序也按这个。 */
enum class ReviewSeverity(val label: String) {
    REQUIRED("必改"), SUGGESTED("建议"), OPTIONAL("可选");

    companion object {
        /** 模型写的“必改 / 建议 / 可选”（或旧存档里的枚举名）；空着、认不出为 null。 */
        fun of(s: String?): ReviewSeverity? = s?.trim()?.let { t -> entries.firstOrNull { it.name == t || it.label == t } }

        /** 排序用：必改在前，没写的当建议。 */
        fun rank(s: ReviewSeverity?): Int = (s ?: SUGGESTED).ordinal
    }
}

/**
 * 一处问题：原文里的一句、问题在哪、怎么改（可无）；[state] 是作者标的：已改、不改，空着是还没处理。
 * [category]、[severity] 是 AI 标的类别和轻重（旧存档没有，为空）。[located] 为假时原句在正文里对不上，只留作待核；
 * 事实关带了 [sourceRef]、[sourceQuote]（冲突的资料原文）时，[sourceLocated] 是本机在这次的资料里找没找到那句原文，
 * 找到了 [sourceLabel] 是出处（“故事账本·第3章”“已定正文《……》”）。原句对不上的（[pending]）不算要改的问题。
 */
data class ReviewIssue(
    val quote: String,
    val problem: String,
    val fix: String = "",
    val state: String = "",
    val category: ReviewCategory? = null,
    val severity: ReviewSeverity? = null,
    val located: Boolean = true,
    val sourceRef: String = "",
    val sourceQuote: String = "",
    val sourceLabel: String = "",
    val sourceLocated: Boolean? = null,
) {
    val open: Boolean get() = state.isEmpty()

    /** 原句在正文里对不上：只留作待核，不算要改的问题（收尾时不拦着）。冲突来源找不到的照旧算，只是标“来源待核”。 */
    val pending: Boolean get() = !located

    /** 必改，且原句、冲突来源都核得上。 */
    val required: Boolean get() = severity == ReviewSeverity.REQUIRED && !pending && sourceLocated != false

    fun toJson(): JSONObject = JSONObject().put("quote", quote).put("problem", problem).put("fix", fix).put("state", state).apply {
        // 后加的几项只在有值时写：旧版本读到也只是忽略。
        category?.let { put("category", it.name) }
        severity?.let { put("severity", it.name) }
        if (!located) put("located", false)
        if (sourceRef.isNotEmpty()) put("sourceRef", sourceRef)
        if (sourceQuote.isNotEmpty()) put("sourceQuote", sourceQuote)
        if (sourceLabel.isNotEmpty()) put("sourceLabel", sourceLabel)
        sourceLocated?.let { put("sourceLocated", it) }
    }

    companion object {
        const val FIXED = "fixed"
        const val IGNORED = "ignored"
        /** 原句在正文里对不上的事实意见，问题前面加这一句。 */
        const val UNLOCATED = "原句对不上，待核："

        fun fromJson(o: JSONObject): ReviewIssue = ReviewIssue(
            o.optString("quote"), o.optString("problem"), o.optString("fix"), o.optString("state"),
            ReviewCategory.of(o.optString("category")), ReviewSeverity.of(o.optString("severity")),
            o.optBoolean("located", true), o.optString("sourceRef"), o.optString("sourceQuote"), o.optString("sourceLabel"),
            if (o.has("sourceLocated") && !o.isNull("sourceLocated")) o.optBoolean("sourceLocated") else null,
        )
    }
}

/** 一道审稿的结果：问题，或出错的原因。 */
data class GateResult(val gate: ReviewGate, val issues: List<ReviewIssue> = emptyList(), val error: String? = null, val at: Long = 0)

/** 一章最近一次审稿：审的是哪一版正文（[textHash]），各道的结果。 */
data class ChapterReview(val textHash: Int, val at: Long, val gates: List<GateResult>) {
    fun gate(g: ReviewGate): GateResult? = gates.firstOrNull { it.gate == g }

    fun toJson(): JSONObject = JSONObject().put("textHash", textHash).put("at", at).put(
        "gates",
        JSONArray().apply {
            gates.forEach { g ->
                put(
                    JSONObject().put("gate", g.gate.name).put("at", g.at).put("error", g.error ?: JSONObject.NULL).put(
                        "issues",
                        JSONArray().apply { g.issues.forEach { put(it.toJson()) } },
                    ),
                )
            }
        },
    )

    companion object {
        fun fromJson(o: JSONObject): ChapterReview {
            val gates = o.optJSONArray("gates") ?: JSONArray()
            return ChapterReview(
                o.optInt("textHash"),
                o.optLong("at"),
                (0 until gates.length()).mapNotNull { i ->
                    val g = gates.optJSONObject(i) ?: return@mapNotNull null
                    val gate = runCatching { ReviewGate.valueOf(g.optString("gate")) }.getOrNull() ?: return@mapNotNull null
                    val issues = g.optJSONArray("issues") ?: JSONArray()
                    GateResult(
                        gate,
                        // 旧版本把模型重复输出的同一条问题原样存了下来；问题面板按“原文 + 问题”认条目，重复的会让列表撞键闪退，读的时候去掉。
                        (0 until issues.length()).mapNotNull { j ->
                            issues.optJSONObject(j)?.let(ReviewIssue::fromJson)
                        }.distinctBy { it.quote to it.problem },
                        if (g.isNull("error")) null else g.optString("error"),
                        g.optLong("at"),
                    )
                },
            )
        }
    }
}

/**
 * 写作 AI 的一条记录（灵感、读者点评、写本章；以前还有“矛盾检查”，[kind] 是存下的名字，旧记录照常显示）：哪一章、做了什么、AI 的回答，以及作者觉得有没有用
 * （[rating] 1 有用、-1 没用、0 没评）。存在本机，方便回头翻，也方便作者判断哪些提示词好用。
 */
data class WriteRecord(
    val id: String,
    val at: Long,
    val chapterId: String,
    val chapterTitle: String,
    val kind: String,
    val ask: String,
    val text: String,
    val rating: Int = 0,
    /** 这次请求的用量、约多少钱（只有数字；旧记录没有）。 */
    val usage: AiUsage? = null,
    val cost: AiCost? = null,
    /**
     * 写作模式 v2 的请求记下的“看 AI 收到了什么”（各块字数、没发的和为什么、省掉的，见 [ContextSummary]）。
     * 旧记录没有；旧版 App 读到这一项不认，照常忽略。
     */
    val context: ContextSummary? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("at", at).put("chapterId", chapterId).put("chapterTitle", chapterTitle)
        .put("kind", kind).put("ask", ask).put("text", text).put("rating", rating)
        .apply { usage?.let { u -> put("usage", UsageRow("", "", u, cost ?: AiCost()).toJson()) } }
        .apply { context?.let { put("context", it.toJson()) } }

    companion object {
        const val KEEP = 100

        fun fromJson(o: JSONObject): WriteRecord? = o.optString("id").takeIf { it.isNotEmpty() }?.let {
            val usage = o.optJSONObject("usage")?.let(UsageRow::fromJson)
            // 看不懂的“看 AI 收到了什么”（以后的版本、坏了）当作没有，记录本身照常读。
            val context = o.optJSONObject("context")?.let { c -> runCatching { ContextSummary.fromJson(c) }.getOrNull() }
            WriteRecord(it, o.optLong("at"), o.optString("chapterId"), o.optString("chapterTitle"), o.optString("kind"), o.optString("ask"), o.optString("text"), o.optInt("rating"), usage?.usage, usage?.cost, context)
        }
    }
}
