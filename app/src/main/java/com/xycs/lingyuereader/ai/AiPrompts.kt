package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Bm25Windows
import com.xycs.lingyuereader.data.spokenText

/** 已读边界：[char] 是当前块可见原文（去掉格式标记）的 UTF-16 坐标。旧调用默认包含整块。 */
data class ReadPos(val chapter: Int, val block: Int, val char: Int = Int.MAX_VALUE)

/** 问这本书时引用的一段原文：在第几章第几块开始。 */
data class AiSource(val index: Int, val chapter: Int, val chapterTitle: String, val block: Int, val text: String)

object AiPrompts {
    /** 发给模型的原文最多这么多字（约等于一两万 token），够前情提要，也不至于太贵。 */
    const val RECAP_CHARS = 16_000
    const val CONTEXT_CHARS = 600

    fun system(title: String, author: String?, length: AnswerLength = AnswerLength.MEDIUM): String = buildString {
        append("你是阅读软件“灵阅”里的读书助手。")
        if (title.isNotBlank()) {
            append("读者正在读《").append(title).append("》")
            if (!author.isNullOrBlank()) append("（").append(author).append("）")
            append("。")
        }
        append("\n")
        append("- 用简体中文回答，清楚、简洁，不说客套话；用纯文本，不用 Markdown 标题和表格。\n")
        append("- 只依据给出的原文和常识回答。即使你知道这本书，也绝不透露读者还没读到的情节、人物结局或谜底。\n")
        append("- 不确定时直说不确定，不要编造。\n")
        append("- ").append(length.instruction)
    }

    /** 划选后问 AI：选中的文字连同所在段落一起发，模型才知道语境。 */
    fun selection(chapterTitle: String, context: String, selected: String, question: String): String = buildString {
        if (chapterTitle.isNotBlank()) append("章节：").append(chapterTitle).append('\n')
        if (context.isNotBlank() && context.trim() != selected.trim()) append("上下文：").append(context.trim()).append('\n')
        append("选中的文字：「").append(selected.trim()).append("」\n\n")
        append(question.trim())
    }

    /** 查词时的 AI 释义。 */
    fun gloss(word: String, sentence: String): String = buildString {
        append("词语：").append(word.trim()).append('\n')
        if (sentence.isNotBlank()) append("原句：").append(sentence.trim()).append('\n')
        append("\n用中文解释这个词：第一行写拼音（外文词写音标）和词性；")
        append(if (sentence.isNotBlank()) "接着用一两句话说它在原句里的意思；" else "接着用一两句话说它的基本意思；")
        append("有常用的其他义项再简短列一两条。总共不超过 120 字，不要复述原句。")
    }

    fun recap(text: String, chapterTitle: String): String = buildString {
        append("下面是读者最近读过的内容，截止到他现在停下的地方（「").append(chapterTitle).append("」）。【】里是章名。\n\n")
        append(text)
        append("\n\n请写一段前情提要，帮读者接上：先用 3 到 6 条要点讲清主要人物、发生了什么、还悬着的问题，")
        append("再用一句话说读者停在哪里。只根据上面的原文，不要猜测后面的情节。")
    }

    fun askBook(sources: List<AiSource>, question: String): String = buildString {
        append("下面是从读者已读部分里找出的相关原文片段，按在书中的先后排列：\n\n")
        sources.forEach { s -> append('[').append(s.index).append("]（").append(s.chapterTitle).append("）").append(s.text).append("\n\n") }
        append("读者的问题：").append(question.trim()).append("\n\n")
        append("只根据这些片段回答；用到哪个片段，就在那句话末尾标上编号，如 [2]。")
        append("片段里找不到答案时，直说“读过的部分里没有提到”，可以讲讲相关的线索。")
    }

    /** 某块的正文；图片、分隔线没有字。 */
    private fun textOf(b: Block): String = b.spokenText ?: b.plainText

    /**
     * 前情提要用的原文：从读者停下的地方往回取，最多 [limit] 字；跨章时插入【章名】。
     * 只取 [pos] 之前的内容；当前块只取 [ReadPos.char] 之前的原文。
     */
    fun recentText(content: BookContent, pos: ReadPos, limit: Int = RECAP_CHARS): String {
        val parts = ArrayDeque<String>()
        var used = 0
        var ch = pos.chapter.coerceIn(0, content.chapters.lastIndex.coerceAtLeast(0))
        if (content.chapters.isEmpty()) return ""
        var first = true
        while (ch >= 0 && used < limit) {
            val chapter = content.chapters[ch]
            // 边看边取的书里没取来的章，没有正文可给。
            if (chapter.pending) {
                first = false
                ch--
                continue
            }
            val blocks = chapter.blocks
            val last = if (first) pos.block.coerceIn(-1, blocks.lastIndex) else blocks.lastIndex
            var b = last
            val chapterParts = ArrayDeque<String>()
            while (b >= 0 && used < limit) {
                val raw = textOf(blocks[b])
                val t = (if (first && b == last) raw.take(pos.char.coerceIn(0, raw.length)) else raw).trim()
                if (t.isNotEmpty()) {
                    val room = limit - used
                    val piece = if (t.length > room) "……" + t.takeLast(room) else t
                    chapterParts.addFirst(piece)
                    used += piece.length
                }
                b--
            }
            if (chapterParts.isNotEmpty()) {
                parts.addFirst(chapterParts.joinToString("\n"))
                parts.addFirst("【${chapter.title}】")
            }
            first = false
            ch--
        }
        return parts.joinToString("\n")
    }

    /** 让模型把问题改写成检索词：补上人名、别称、同义说法；追问里的“他”“那件事”换成具体的。 */
    fun keywords(question: String, previous: List<String>): String = buildString {
        if (previous.isNotEmpty()) {
            append("之前的问题：\n")
            previous.takeLast(3).forEach { append("- ").append(it).append('\n') }
        }
        append("现在的问题：").append(question.trim()).append("\n\n")
        append("为了在小说原文里检索相关段落，列出 3 到 12 个检索词：问题里的人名、地名、物件、事件，它们的别称和同义说法；")
        append("追问里的代词换成具体的人或事。只输出用空格分隔的词，不要解释。")
    }

    /** 回答里引用的片段编号 [n]，按出现先后、不重复。 */
    fun citations(answer: String): List<Int> =
        Regex("""\[(\d{1,2})]""").findAll(answer).mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().toList()
}

/**
 * 问这本书时找相关原文：把已读部分切成几百字一段，按问题里的词（中文按相邻两字）用 BM25 打分，取最相关的几段。
 * 只收 [ReadPos] 之前的内容，问到后面的情节也找不到。
 */
class BookIndex private constructor(
    private val passages: List<Passage>,
) {
    /**
     * 一段原文。只存文字和位置，不存每段的词表：读到几百万字时，每段一张词表要几百 MB 内存。
     * 问的时候只数问句里那几个词在各段出现几次（见 [Bm25Windows]）。
     */
    private class Passage(val chapter: Int, val chapterTitle: String, val block: Int, val text: String)

    private val bm25 = Bm25Windows(passages.map { it.text })

    val size: Int get() = passages.size

    /** 各段原文（建向量索引用）。 */
    val texts: List<String> get() = bm25.texts

    /** 和 [question] 最相关的至多 [limit] 段，按在书中的先后排好、编号从 1 起。 */
    fun search(question: String, limit: Int = 8): List<AiSource> = sources(ranked(question, limit))

    /** 按 BM25 分数从高到低，至多 [limit] 段的下标。 */
    fun ranked(question: String, limit: Int = 30): List<Int> = bm25.ranked(question, limit)

    /** 把选出的段落按在书中的先后排好、编号从 1 起。 */
    fun sources(indices: List<Int>): List<AiSource> = indices.distinct().sorted().mapIndexed { k, i ->
        val p = passages[i]
        AiSource(k + 1, p.chapter, p.chapterTitle, p.block, p.text)
    }

    companion object {
        private const val PASSAGE = 400

        fun build(content: BookContent, pos: ReadPos): BookIndex {
            val passages = ArrayList<Passage>()
            val last = pos.chapter.coerceAtMost(content.chapters.lastIndex)
            for (ch in 0..last) {
                val chapter = content.chapters[ch]
                if (chapter.pending) continue
                val blocks = chapter.blocks
                val end = if (ch == last) pos.block.coerceAtMost(blocks.lastIndex) else blocks.lastIndex
                val buf = StringBuilder()
                var start = -1
                fun flush() {
                    if (buf.isNotBlank()) {
                        val text = buf.toString().trim()
                        passages += Passage(ch, chapter.title, start, text)
                    }
                    buf.setLength(0)
                    start = -1
                }
                for (b in 0..end) {
                    val raw = blocks[b].spokenText ?: blocks[b].plainText
                    val t = (if (ch == last && b == end) raw.take(pos.char.coerceIn(0, raw.length)) else raw).trim()
                    if (t.isEmpty()) continue
                    if (start < 0) start = b
                    if (buf.isNotEmpty()) buf.append('\n')
                    buf.append(t)
                    if (buf.length >= PASSAGE) flush()
                }
                flush()
            }
            return BookIndex(passages)
        }

        /** [text] 里按 [terms] 的切法共有几个词（BM25 的段长），不建词表。 */
        internal fun termCount(text: String): Int = Bm25Windows.termCount(text)

        /** 词 [t] 在 [text] 里出现几次，和 [terms] 的数法一致。 */
        internal fun count(text: String, t: String): Int = Bm25Windows.count(text, t)

        /** 中文按单字和相邻两字，拉丁字母和数字按整词（小写）。 */
        internal fun terms(text: String): Map<String, Int> = Bm25Windows.terms(text)
    }
}
