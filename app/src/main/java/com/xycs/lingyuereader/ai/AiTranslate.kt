package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.InlineText
import com.xycs.lingyuereader.data.spokenText
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 译成什么。 */
enum class TranslateTarget(val label: String, val instruction: String) {
    CHINESE("中文", "译成通顺的简体中文"),
    VERNACULAR("白话", "把文言或古白话译成通俗的现代汉语"),
    ENGLISH("English", "translate into natural English"),
}

/** 一本书的译文：第几章 → (章名, 第几块 → 译文)。章名用来核对（改稿后章序可能变了）。 */
data class Translations(
    val show: Boolean = true,
    val target: TranslateTarget = TranslateTarget.CHINESE,
    val chapters: Map<Int, Pair<String, Map<Int, String>>> = emptyMap(),
    /**
     * 译的时候每段原文的指纹（章 → 段 → 指纹）。书刷新后段落增删了，同一个段号已是别的段：指纹对不上就不显示那段译文。
     * 旧版存的没有指纹，照旧按段号对。
     */
    val hashes: Map<Int, Map<Int, Int>> = emptyMap(),
    /** 每章译成了什么（旧版存的没有记，那章再译就整章重译）。 */
    val targets: Map<Int, TranslateTarget> = emptyMap(),
    /** 没译完就停下的章：还有哪些段没轮到（重译时这些段可能还留着旧译文）。 */
    val todo: Map<Int, Set<Int>> = emptyMap(),
) {
    fun of(chapter: Int, title: String): Map<Int, String>? = chapters[chapter]?.takeIf { it.first == title }?.second
}

/**
 * 整章翻译：一章的段落按 [BATCH] 字一批编号发出，回答按编号对回段落；译文存在书目录里（ai-translation.json），
 * 对照显示时接在原文段落后面（见 [InlineText.withTranslation]），原文的字位不变，书签批注和进度都不受影响。
 */
object AiTranslate {
    const val FILE = "ai-translation.json"
    const val BATCH = 2_500

    /** 默认译成什么：正文以汉字为主时译白话，否则译中文。 */
    fun defaultTarget(content: BookContent, chapter: Int): TranslateTarget {
        val text = content.chapters.getOrNull(chapter)?.blocks?.take(40)?.joinToString("") { it.plainText }.orEmpty()
        if (text.isEmpty()) return TranslateTarget.CHINESE
        val han = text.count { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        return if (han * 3 > text.count { it.isLetter() }) TranslateTarget.VERNACULAR else TranslateTarget.CHINESE
    }

    /** 一章里要翻译的段落（块号 → 原文；[wanted] 说不要的跳过），按 [BATCH] 字分批。 */
    fun batches(blocks: List<Block>, wanted: (Int) -> Boolean = { true }): List<List<Pair<Int, String>>> {
        val out = ArrayList<List<Pair<Int, String>>>()
        var cur = ArrayList<Pair<Int, String>>()
        var size = 0
        blocks.forEachIndexed { i, b ->
            val text = b.spokenText?.trim()?.takeIf { it.isNotEmpty() && wanted(i) } ?: return@forEachIndexed
            if (size + text.length > BATCH && cur.isNotEmpty()) {
                out += cur
                cur = ArrayList()
                size = 0
            }
            cur += i to text
            size += text.length
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    fun prompt(batch: List<Pair<Int, String>>, target: TranslateTarget): String = buildString {
        append("下面是一本书里连续的几段，每段前有编号。请").append(target.instruction).append("。\n")
        append("逐段对应、不合并不拆分，保留编号，格式是“[[编号]] 译文”，每段一行。只输出译文，不加说明。\n\n")
        batch.forEachIndexed { k, (_, text) -> append("[[").append(k + 1).append("]] ").append(text.replace('\n', ' ')).append('\n') }
    }

    /** 按编号把回答对回块号；缺的段落不填。 */
    fun parse(answer: String, batch: List<Pair<Int, String>>): Map<Int, String> {
        val out = HashMap<Int, String>()
        val marks = Regex("""\[\[(\d{1,3})]]""").findAll(answer).toList()
        marks.forEachIndexed { i, m ->
            val k = m.groupValues[1].toInt() - 1
            val end = if (i + 1 < marks.size) marks[i + 1].range.first else answer.length
            val text = answer.substring(m.range.last + 1, end).trim()
            val block = batch.getOrNull(k)?.first ?: return@forEachIndexed
            if (text.isNotEmpty()) out[block] = text
        }
        return out
    }

    /** 把译文接到段落后面（[content] 是不带译文的正文）；没有译文的章节原样不动，章节仍按需加载。 */
    /** 一段原文的指纹（按原文，不按繁简转换后的显示文字）。 */
    fun hash(block: Block?): Int = block?.spokenText?.trim()?.hashCode() ?: 0

    /** [source] 是原文（没做繁简转换），用来核对段落指纹；不给时只按段号对。 */
    fun apply(content: BookContent, t: Translations, source: BookContent? = null): BookContent {
        if (!t.show || t.chapters.isEmpty()) return content
        return content.copy(
            chapters = content.chapters.mapIndexed { i, ch ->
                val map = t.of(i, ch.title) ?: return@mapIndexed ch
                val hashes = t.hashes[i]
                ch.mapped(ch.title) { blocks ->
                    val original = if (hashes != null) source?.chapters?.getOrNull(i)?.blocks else null
                    blocks.mapIndexed { b, block ->
                        val tr = map[b] ?: return@mapIndexed block
                        if (original != null && hashes!![b]?.let { it != hash(original.getOrNull(b)) } == true) return@mapIndexed block
                        when (block) {
                            is Block.Para -> block.copy(text = InlineText.withTranslation(block.text, tr))
                            is Block.Quote -> block.copy(text = InlineText.withTranslation(block.text, tr))
                            is Block.ListItem -> block.copy(text = InlineText.withTranslation(block.text, tr))
                            else -> block
                        }
                    }
                }
            },
        )
    }

    /** 显示用：读不出时按没有译文显示（坏文件已另存一份）。 */
    fun read(file: File?): Translations = runCatching { load(file) }.getOrDefault(Translations())

    /** 改了要存回去时用：读不出的坏文件另存一份后按空的算；连副本都存不下就抛出，不能当成空的写回去。 */
    fun load(file: File?): Translations = AiFiles.load(file, ::decode) ?: Translations()

    private fun decode(text: String): Translations {
        val o = JSONObject(text)
        val chapters = o.getJSONObject("chapters")
        return Translations(
            show = o.optBoolean("show", true),
            target = runCatching { TranslateTarget.valueOf(o.getString("target")) }.getOrDefault(TranslateTarget.CHINESE),
            chapters = chapters.keys().asSequence().associate { key ->
                val c = chapters.getJSONObject(key)
                val blocks = c.getJSONObject("blocks")
                key.toInt() to (c.getString("title") to blocks.keys().asSequence().associate { b -> b.toInt() to blocks.getString(b) })
            },
            hashes = chapters.keys().asSequence().mapNotNull { key ->
                val h = chapters.getJSONObject(key).optJSONObject("hashes") ?: return@mapNotNull null
                key.toInt() to h.keys().asSequence().associate { b -> b.toInt() to h.getInt(b) }
            }.toMap(),
            targets = chapters.keys().asSequence().mapNotNull { key ->
                val name = chapters.getJSONObject(key).optString("target")
                TranslateTarget.entries.firstOrNull { it.name == name }?.let { key.toInt() to it }
            }.toMap(),
            todo = chapters.keys().asSequence().mapNotNull { key ->
                val left = chapters.getJSONObject(key).optJSONArray("todo") ?: return@mapNotNull null
                key.toInt() to (0 until left.length()).map { left.getInt(it) }.toSet()
            }.toMap(),
        )
    }

    /** 原子写（见 [AiFiles.write]）：写不成就抛出，旧译文原样留着。 */
    fun write(file: File?, t: Translations) {
        val chapters = JSONObject()
        t.chapters.forEach { (i, pair) ->
            val blocks = JSONObject()
            pair.second.forEach { (b, text) -> blocks.put(b.toString(), text) }
            val c = JSONObject().put("title", pair.first).put("blocks", blocks)
            t.hashes[i]?.let { h -> c.put("hashes", JSONObject().apply { h.forEach { (b, v) -> put(b.toString(), v) } }) }
            t.targets[i]?.let { c.put("target", it.name) }
            t.todo[i]?.takeIf { it.isNotEmpty() }?.let { c.put("todo", JSONArray(it.sorted())) }
            chapters.put(i.toString(), c)
        }
        AiFiles.write(file, JSONObject().put("show", t.show).put("target", t.target.name).put("chapters", chapters).toString())
    }
}
