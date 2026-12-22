package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.AiCost
import com.xycs.lingyuereader.ai.AiEnd
import com.xycs.lingyuereader.ai.AiUsage
import com.xycs.lingyuereader.ai.ContextSummary
import com.xycs.lingyuereader.ai.UsageRow
import org.json.JSONObject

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
    /** 回答没说完就停了（截断、中途拒答）；正常说完的、旧记录没有。旧版 App 不认，照常忽略。 */
    val end: AiEnd? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("at", at).put("chapterId", chapterId).put("chapterTitle", chapterTitle)
        .put("kind", kind).put("ask", ask).put("text", text).put("rating", rating)
        .apply { usage?.let { u -> put("usage", UsageRow("", "", u, cost ?: AiCost()).toJson()) } }
        .apply { context?.let { put("context", it.toJson()) } }
        .apply { end?.let { put("end", it.name) } }

    companion object {
        const val KEEP = 100

        fun fromJson(o: JSONObject): WriteRecord? = o.optString("id").takeIf { it.isNotEmpty() }?.let {
            val usage = o.optJSONObject("usage")?.let(UsageRow::fromJson)
            // 看不懂的“看 AI 收到了什么”（以后的版本、坏了）当作没有，记录本身照常读。
            val context = o.optJSONObject("context")?.let { c -> runCatching { ContextSummary.fromJson(c) }.getOrNull() }
            WriteRecord(it, o.optLong("at"), o.optString("chapterId"), o.optString("chapterTitle"), o.optString("kind"), o.optString("ask"), o.optString("text"), o.optInt("rating"), usage?.usage, usage?.cost, context, AiEnd.of(o.optString("end")))
        }
    }
}
