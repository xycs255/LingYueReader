package com.xycs.lingyuereader.data

import org.json.JSONObject
import java.io.File

/**
 * 对所有书生效的净化规则（应用文件目录下的 `text-rules.json`）。排在每本书自己的规则后面做；
 * 哪本书不想用，在它的“净化与分章”里关掉（[TextRules.skipGlobal]）。
 * 改了以后各书下次打开时才重新整理：缓存的指纹带着这份规则（见 [BookContentStore]）。
 */
internal class GlobalRules(private val file: File) {
    /** 读坏了先另存一份、当作没有：书照样能看，只是没净化。 */
    fun read(): List<ReplaceRule> {
        if (!file.isFile) return emptyList()
        return try {
            decode(file.readText())
        } catch (_: Exception) {
            DurableFiles.keepDamaged(file)
            emptyList()
        }
    }

    /** 写不进去时抛出，原来的规则还在。返回和原来的是否不同。 */
    fun write(rules: List<ReplaceRule>): Boolean {
        if (rules == read()) return false
        check(DurableFiles.write(file, encode(rules).toByteArray())) { "无法保存规则" }
        return true
    }

    /** 备份用；没有规则时为空，读不出时抛出。 */
    fun raw(): ByteArray? = if (file.isFile) decode(file.readText()).takeIf { it.isNotEmpty() }?.let { encode(it).toByteArray() } else null

    fun validateBackup(json: String) {
        decode(json)
    }

    /** 备份里的在前，本机有而备份里没有的接在后面。 */
    fun merge(json: String) {
        fun key(rule: ReplaceRule) = rule.copy(enabled = true)
        val packed = decode(json)
        val known = packed.map(::key).toSet()
        write(packed + read().filter { key(it) !in known })
    }

    private fun encode(rules: List<ReplaceRule>): String =
        JSONObject().put("replace", TextRules(rules).toJson().getJSONArray("replace")).toString()

    private fun decode(json: String): List<ReplaceRule> =
        TextRules.fromJson(JSONObject(json).also { it.getJSONArray("replace") }).replace

    companion object {
        const val FILE = "text-rules.json"
    }
}
