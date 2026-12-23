package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 书架索引 `books/index.json`：书架上有哪些书、书名、来源、分组。只管读、解析和原子写；
 * 谁能写、什么时候不许写（有没撤销完的事务）由 [Library] 把关。
 */
internal class ShelfIndex(private val root: File) : SwapCatalog {
    val file = File(root, "index.json")

    /** 读得出的条目，和读不出的条目数。整份损坏或失踪时抛出。 */
    fun read(): Pair<List<BookEntry>, Int> {
        if (!file.isFile) {
            check(!file.exists() && !hasBookDirectories()) { MISSING }
            return emptyList<BookEntry>() to 0
        }
        return parse(file.readText())
    }

    fun hasBookDirectories(): Boolean = root.listFiles().orEmpty().any { it.isDirectory && StagedSwaps.BOOK_ID.matches(it.name) }

    fun parse(json: String): Pair<List<BookEntry>, Int> {
        val array = try {
            JSONArray(json)
        } catch (error: Exception) {
            throw IllegalStateException("书架索引损坏，已停止写入并保留原文件", error)
        }
        var damaged = 0
        val entries = (0 until array.length()).mapNotNull { i ->
            runCatching { entryOf(array.getJSONObject(i)) }.onFailure { damaged++ }.getOrNull()
        }
        return entries to damaged
    }

    fun write(entries: List<BookEntry>) {
        val array = JSONArray()
        entries.forEach { array.put(json(it)) }
        check(DurableFiles.write(file, array.toString().toByteArray())) { "无法保存书架索引" }
    }

    /** 第一次启动时就建立空索引。之后索引若失踪，不能把仍在磁盘上的书当作空书架改写。 */
    fun createIfNew() {
        if (!file.exists() && !hasBookDirectories()) {
            check(DurableFiles.write(file, "[]".toByteArray())) { "无法建立书架索引" }
        }
    }

    override fun snapshot(): ByteArray = file.readBytes()

    override fun ids(snapshot: ByteArray): Set<String> {
        val (entries, damaged) = parse(snapshot.toString(Charsets.UTF_8))
        check(damaged == 0) { "书架索引里有损坏记录，未替换书籍" }
        return entries.map { it.id }.toSet()
    }

    override fun isCurrent(snapshot: ByteArray): Boolean = file.isFile && file.readBytes().contentEquals(snapshot)

    override fun restore(snapshot: ByteArray) {
        check(DurableFiles.write(file, snapshot)) { "无法还原原书架索引" }
    }

    companion object {
        const val MISSING = "书架索引缺失；原书籍文件已保留，已停止写入，请先恢复索引"

        fun json(entry: BookEntry): JSONObject = JSONObject()
            .put("id", entry.id)
            .put("title", entry.title)
            .put("author", entry.author.orEmpty())
            .put("format", entry.format.name)
            .put("addedAt", entry.addedAt)
            .put("openedAt", entry.openedAt)
            .put("chapterCount", entry.chapterCount)
            .put("charCount", entry.charCount)
            .put("description", entry.description.orEmpty())
            .put("cover", entry.cover.orEmpty())
            .put("readMillis", entry.readMillis)
            .put("groups", JSONArray(entry.groups))
            .put("fresh", entry.fresh)
            .put("follow", entry.follow)
            .put("sources", JSONArray().apply {
                entry.sources.forEach { put(JSONObject().put("name", it.name).put("uri", it.uri.orEmpty()).put("file", it.file)) }
            })
            .apply {
                entry.progress?.let {
                    put("progress", JSONObject()
                        .put("chapter", it.chapterIndex)
                        .put("title", it.chapterTitle)
                        .put("item", it.itemIndex)
                        .put("offset", it.itemOffset)
                        .put("char", it.charOffset)
                        .put("anchorText", it.anchor.text)
                        .put("anchorOffset", it.anchor.offset))
                }
            }

        /** 缺必需的字段时抛出。 */
        fun entryOf(o: JSONObject): BookEntry {
            val src = o.getJSONArray("sources")
            return BookEntry(
                id = o.getString("id"),
                title = o.getString("title"),
                author = o.optString("author").ifEmpty { null },
                format = runCatching { BookFormat.valueOf(o.getString("format")) }.getOrDefault(BookFormat.TXT),
                sources = (0 until src.length()).map { i ->
                    val s = src.getJSONObject(i)
                    SourceRef(s.getString("name"), s.optString("uri").ifEmpty { null }, s.getString("file"))
                },
                addedAt = o.getLong("addedAt"),
                openedAt = o.optLong("openedAt"),
                chapterCount = o.optInt("chapterCount"),
                charCount = o.optInt("charCount"),
                description = o.optString("description").ifEmpty { null },
                cover = o.optString("cover").ifEmpty { null },
                readMillis = o.optLong("readMillis"),
                groups = o.optJSONArray("groups")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
                fresh = o.optInt("fresh"),
                follow = o.optBoolean("follow", true),
                progress = o.optJSONObject("progress")?.let {
                    ReadingProgress(
                        it.getInt("chapter"), it.optString("title"), it.optInt("item"), it.optInt("offset"), it.optInt("char"),
                        TextAnchor(it.optString("anchorText"), it.optInt("anchorOffset")),
                    )
                },
            )
        }
    }
}
