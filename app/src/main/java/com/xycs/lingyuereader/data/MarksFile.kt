package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 每本书的书签批注 `marks.json`：严格地读（字段类型、位置都查），读坏了先留一份，绝不当成空的写回去。 */
internal object MarksFile {
    const val NAME = "marks.json"

    /** 没有文件时是空的；读不出时抛 [Library.CorruptMarksException]，原文件另存一份。 */
    fun read(dir: File): Marks {
        val file = File(dir, NAME)
        if (!file.exists()) return Marks()
        return try {
            require(file.isFile) { "书签路径不是文件" }
            parse(JSONObject(file.readText()), requireArrays = false)
        } catch (error: Exception) {
            DurableFiles.keepDamaged(file)
            throw Library.CorruptMarksException(error)
        }
    }

    fun write(dir: File, marks: Marks) {
        // 即使调用方把读坏的书签当成空列表，也不能用它覆盖仍可人工恢复的原文件。
        read(dir)
        check(DurableFiles.write(File(dir, NAME), marks.toJson().toString().toByteArray())) { "无法保存书签与批注" }
    }

    /** 备份里一旦声明有书签文件，就必须能完整读回；坏书签不能替换本机的。 */
    fun validateBackup(dir: File) {
        val file = File(dir, NAME)
        if (!file.exists()) return
        require(file.isFile) { "书签文件无效" }
        parse(JSONObject(file.readText()), requireArrays = true)
    }

    /** 本机旧版可能缺少顶层数组；一旦字段存在，不能让 fromJson 的 opt* 静默替换错误值。 */
    private fun parse(json: JSONObject, requireArrays: Boolean): Marks {
        require((!requireArrays && !json.has("bookmarks") || json.optJSONArray("bookmarks") != null) &&
            (!requireArrays && !json.has("notes") || json.optJSONArray("notes") != null)) { "书签文件结构损坏" }
        fun longInteger(value: Any?): Boolean = value is Byte || value is Short || value is Int || value is Long
        fun intInteger(value: Any?): Boolean = longInteger(value) && (value as Number).toLong() in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()
        fun checkFields(item: JSONObject, requiredText: List<String>, requiredInt: List<String>,
                        optionalText: List<String>, optionalInt: List<String>, optionalLong: List<String>, optionalBool: List<String>) {
            requiredText.forEach { key -> require(item.opt(key) is String) { "书签字段 $key 类型错误" } }
            requiredInt.forEach { key -> require(intInteger(item.opt(key))) { "书签字段 $key 类型错误" } }
            optionalText.forEach { key -> require(!item.has(key) || item.opt(key) is String) { "书签字段 $key 类型错误" } }
            optionalInt.forEach { key -> require(!item.has(key) || intInteger(item.opt(key))) { "书签字段 $key 类型错误" } }
            optionalLong.forEach { key -> require(!item.has(key) || longInteger(item.opt(key))) { "书签字段 $key 类型错误" } }
            optionalBool.forEach { key -> require(!item.has(key) || item.opt(key) is Boolean) { "书签字段 $key 类型错误" } }
        }
        val bookmarks = json.optJSONArray("bookmarks") ?: JSONArray()
        for (i in 0 until bookmarks.length()) {
            val item = bookmarks.getJSONObject(i)
            checkFields(item, listOf("id", "title"), listOf("chapter", "item"),
                listOf("excerpt", "anchorText"), listOf("char", "anchorOffset"), listOf("at"), listOf("lost"))
        }
        val notes = json.optJSONArray("notes") ?: JSONArray()
        for (i in 0 until notes.length()) {
            val item = notes.getJSONObject(i)
            checkFields(item, listOf("id", "title", "quote"), listOf("chapter", "block", "start", "end"),
                listOf("text", "color"), emptyList(), listOf("at"), listOf("lost"))
            if (item.has("color")) require(MarkColor.values().any { it.name == item.getString("color") }) { "批注颜色无效" }
        }
        val marks = Marks.fromJson(json)
        // 只查位置是否自洽。章名、引文可以为空：EPUB 目录里的空标题会原样成为章名，
        // 应用自己就能写出这样的书签，不能因此把整本书挡在恢复之外。
        require(marks.bookmarks.all { mark ->
            mark.id.isNotBlank() && mark.chapterIndex >= 0 &&
                mark.itemIndex >= 0 && mark.charOffset >= 0 && mark.anchor.offset in 0..mark.anchor.text.length
        }) { "书签位置损坏" }
        require(marks.notes.all { note ->
            note.id.isNotBlank() && note.chapterIndex >= 0 &&
                note.blockIndex >= 0 && note.start >= 0 && note.end > note.start
        }) { "批注范围损坏" }
        return marks
    }
}
