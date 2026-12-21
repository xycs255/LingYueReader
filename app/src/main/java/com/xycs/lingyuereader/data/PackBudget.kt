package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.ContextPart
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.SentSection

/**
 * 设定包页顶上那根“AI 每次带多少”：按 [chapterTitle] 那一章（作者最近写的一章）组装一次写作台“写下一个要点”的请求——
 * 和写作台真发的是同一套读原料、预算和省略（[com.xycs.lingyuereader.ai.WritingContext.assemble]），只是不发出去。
 * [record] 就是组装出来的那一份（同一章、同样的资料，写作台那次“AI 收到了什么”里的各块和它一样）；作品还没有章为空。
 */
data class PackBudget(val chapterTitle: String?, val record: ContextRecord?) {
    /** 发出去的各块：写法、设定、状态、前情、本章要点、这次的任务、本章正文、这次要写的。 */
    val sections: List<SentSection> get() = record?.sections.orEmpty()

    /** 写法、设定、状态、前情（“资料上限”管的这四层，在系统消息里）一共多少字。 */
    val materialChars: Int get() = sections.filter { it.part.system }.sumOf { it.chars }

    /** 这次估约多少 token、最多多少（模型上下文的四分之一，8000 到 40000；本机模型 3000）。 */
    val inputTokens: Int get() = record?.inputTokens ?: 0
    val budgetTokens: Int get() = record?.budget?.input ?: 0

    /** 作者设的“资料上限”（字）；自动（按模型）为空。 */
    val materialLimit: Int? get() = record?.budget?.material

    /**
     * 设定包文档里放不下、省掉的小节，按文档归（写法里的写作规范、设定里的各份）。
     * [BudgetMiss.whole] 为真是这份一节都没带上。
     */
    val misses: List<BudgetMiss> get() {
        val r = record ?: return emptyList()
        return r.trimmed.filter { (it.part == ContextPart.SETTING || it.part == ContextPart.METHOD) && it.what.startsWith("《") }
            .groupBy { it.what.substringAfter('《').substringBefore('》') }
            .map { (doc, list) -> BudgetMiss(doc, list.sumOf { it.chars }, list.size, whole = "《$doc》" !in r.system) }
    }
}

/** 放不下的一份设定包文档：[title] 是文档标题，省掉了 [sections] 节、[chars] 字；[whole] 为真是一节都没带上。 */
data class BudgetMiss(val title: String, val chars: Int, val sections: Int, val whole: Boolean)

/** 九宫格里一类的统计：几份、多少字、其中几份常用。 */
data class PackKindStat(val kind: PackKind, val docs: Int, val words: Int, val always: Int) {
    val empty: Boolean get() = docs == 0

    /** 卡片上的小标记：都常用、都按需、有常用有按需；空的类按这类新建时的默认。 */
    val mode: String get() = when {
        docs == 0 -> if (kind.always) "常用" else "按需"
        always == docs -> "常用"
        always == 0 -> "按需"
        else -> "常用 $always"
    }
}

object PackBudgets {
    /** 每一类的统计，顺序同 [PackKind]（没有文档的类也列出来，九宫格里淡显）。 */
    fun stats(docs: List<PackDoc>): List<PackKindStat> {
        val byKind = docs.groupBy { it.kind }
        return PackKind.entries.map { k ->
            val list = byKind[k].orEmpty()
            PackKindStat(k, list.size, list.sumOf { it.words }, list.count { it.always })
        }
    }
}
