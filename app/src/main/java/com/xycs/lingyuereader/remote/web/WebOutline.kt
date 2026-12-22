package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * 边看边取的一本书的目录：每章的网址，和取正文时规则、脚本要用的变量。
 * 放在书架上那份 EPUB 里（[ENTRY]）：里面有它，这本书就还是边看边取的；换成整本以后就没有了。
 */
class WebOutline internal constructor(
    /** 书的网址。 */
    val url: String,
    val title: String,
    val author: String?,
    val intro: String,
    val chapters: List<Item>,
    /** 跳过了几章付费的。 */
    val paid: Int,
    /** 取完目录时的变量，和脚本里的 book。 */
    internal val variables: Map<String, String>,
    internal val book: Map<String, String>,
) {
    class Item internal constructor(val name: String, val url: String, internal val kept: Map<String, String> = emptyMap())

    /** 顺序固定：目录没变时一个字节都不差，“更新目录”才看得出有没有新章节。 */
    internal fun toJson(): String = JSONObject()
        .put("url", url).put("title", title).put("author", author.orEmpty()).put("intro", intro).put("paid", paid)
        .put("vars", JSONObject(variables.toSortedMap() as Map<*, *>)).put("book", JSONObject(book.toSortedMap() as Map<*, *>))
        .put("chapters", JSONArray().also { list ->
            chapters.forEach { c -> list.put(JSONArray().put(c.name).put(c.url).also { if (c.kept.isNotEmpty()) it.put(JSONObject(c.kept.toSortedMap() as Map<*, *>)) }) }
        }).toString()

    companion object {
        internal const val ENTRY = "lingyue/outline.json"

        private fun mapOf(o: JSONObject?): Map<String, String> = o?.keys()?.asSequence()?.associateWith { o.optString(it) }.orEmpty()

        internal fun fromJson(text: String): WebOutline {
            val o = JSONObject(text)
            val list = o.getJSONArray("chapters")
            return WebOutline(
                o.getString("url"), o.getString("title"), o.optString("author").ifEmpty { null }, o.optString("intro"),
                List(list.length()) { i -> list.getJSONArray(i).let { Item(it.getString(0), it.getString(1), mapOf(it.optJSONObject(2))) } },
                o.optInt("paid"), mapOf(o.optJSONObject("vars")), mapOf(o.optJSONObject("book")),
            )
        }

        /** 书架上的这份 EPUB 里带的目录；不是边看边取的、读不出时为空。 */
        fun of(epub: File): WebOutline? = runCatching {
            ZipFile(epub).use { zip -> zip.getEntry(ENTRY)?.let { e -> zip.getInputStream(e).use { fromJson(it.readBytes().decodeToString()) } } }
        }.getOrNull()
    }
}

/** 书架上一本边看边取的书：目录，和取过的章节放在哪（[folder]，一章一个文件）。 */
class OnlineBook(val outline: WebOutline, val folder: File) {
    private val names by lazy { outline.chapters.map { WebClient.chapterFile(it.url) } }

    fun file(index: Int) = File(folder, names[index])

    /** 取过几章。 */
    fun fetched(): Int {
        val there = folder.list().orEmpty().toHashSet()
        return names.count { it in there }
    }

    /**
     * 书架上那份只有目录：把取过的章节盖上去。没取的还是一句说明（[Chapter.pending]），取来以后再读就是正文。
     * 字数先估着，全书进度才不会乱跳：取过的按文件大小（一个汉字三个字节），没取的按取过的平均。
     */
    internal fun over(base: BookContent): BookContent {
        if (base.chapters.size != names.size) return base
        val sizes = folder.listFiles().orEmpty().associate { it.name to it.length() }
        val known = names.mapNotNull { sizes[it] }
        val average = if (known.isEmpty()) USUAL_CHARS else (known.average() / 3).toInt().coerceAtLeast(1)
        return base.copy(chapters = base.chapters.mapIndexed { i, c ->
            val file = file(i)
            Chapter(c.title, c.number, c.part, sizes[names[i]]?.let { (it / 3).toInt().coerceAtLeast(1) } ?: average, arrived = { file.isFile }) {
                if (file.isFile) blocks(outline.chapters[i].name, file.readLines()) else listOf(Block.Para(PENDING))
            }
        })
    }

    companion object {
        private const val PENDING = "这一章还没取来。"

        /** 一章都没取时，当一章有这么多字。 */
        private const val USUAL_CHARS = 2_500

        /** 和整本下载后从 EPUB 里读出来的一样（见 [WebEpub]），书签、进度换成整本以后还在原处。 */
        internal fun blocks(name: String, lines: List<String>): List<Block> =
            WebEpub.body(name, lines).map { Block.Para(it.replace(Regex("\\s+"), " ")) }
    }
}
