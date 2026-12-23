package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.AppClock
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.math.BigDecimal

/** 生词本里的一个词：查词时收进来，带上释义摘要和它在书里的原句。 */
data class VocabWord(
    val word: String,
    /** 读音（拼音等），可能为空。 */
    val reading: String,
    /** 释义摘要。 */
    val gloss: String,
    /** 原句。 */
    val context: String,
    val bookId: String,
    val bookTitle: String,
    val addedAt: Long,
    /** 查过几次（收入后再查会累加）。 */
    val lookups: Int = 1,
    val mastered: Boolean = false,
    val reviewedAt: Long = 0,
    /** 复习间隔（天）：0 表示刚收进来或上次没记住。 */
    val interval: Int = 0,
    /** AI 给的例句和用法（可能为空）。 */
    val example: String = "",
    /** 下次该复习的时间；0 表示随时。 */
    val due: Long = 0,
    /** 释义出自哪里（词典名、AI），可能为空。 */
    val source: String = "",
) {
    /** 学习中、且到了该复习的时候。 */
    fun isDue(now: Long): Boolean = !mastered && due <= now
}

/** 生词本，存在 files/vocabulary.json。按词去重，后收的覆盖原句与释义。 */
class Vocabulary internal constructor(
    private val file: File,
    private val atomicFile: AtomicFile,
    /** 掌握、复习的时间从这里取（见 [AppClock]）。 */
    private val clock: AppClock = AppClock(),
) {
    constructor(file: File, clock: AppClock = AppClock()) : this(file, AtomicFile(file), clock)

    @Synchronized
    fun list(): List<VocabWord> {
        if (!file.exists() && !File(file.path + ".bak").exists()) return emptyList()
        // 文件存在时，读盘失败不能当作空生词本：下一次更新会覆盖原有记录。
        return try {
            parse(atomicFile.readFully().toString(Charsets.UTF_8))
        } catch (error: Exception) {
            DurableFiles.keepDamaged(file)
            throw IllegalStateException("生词本读取失败，原文件已保留，未写入新数据", error)
        }
    }

    fun contains(word: String): Boolean = list().any { it.word == word }

    @Synchronized
    fun add(w: VocabWord) = update { list ->
        val old = list.firstOrNull { it.word == w.word }
        if (old == null) {
            listOf(w) + list
        } else {
            listOf(w.copy(addedAt = old.addedAt, lookups = old.lookups + 1, mastered = false)) + list.filterNot { it.word == w.word }
        }
    }

    /** 已收入的词又查了一次。 */
    /** AI 补的释义、读音、例句：给了的才改，原有的读音不覆盖。 */
    fun annotate(word: String, gloss: String? = null, reading: String? = null, example: String? = null, source: String = "", replaceReading: Boolean = false) = update { list ->
        list.map { w ->
            if (w.word != word) w else w.copy(
                gloss = gloss?.takeIf { it.isNotBlank() } ?: w.gloss,
                source = if (gloss.isNullOrBlank()) w.source else source,
                reading = if (replaceReading && !reading.isNullOrBlank()) reading else w.reading.ifBlank { reading.orEmpty() },
                example = example ?: w.example,
            )
        }
    }

    fun touch(word: String) = update { list -> list.map { if (it.word == word) it.copy(lookups = it.lookups + 1) else it } }

    fun remove(word: String) = update { list -> list.filterNot { it.word == word } }

    /** 撤销删除：把删掉的词原样放回第 [index] 个位置；这期间又收进了同一个词，就以新收的为准。 */
    fun restore(w: VocabWord, index: Int) = update { list ->
        if (list.any { it.word == w.word }) list else list.toMutableList().apply { add(index.coerceIn(0, size), w) }
    }

    fun setMastered(word: String, mastered: Boolean, now: Long = clock.now()) = update { list ->
        list.map { if (it.word == word) it.copy(mastered = mastered, reviewedAt = now, interval = if (mastered) it.interval else 0, due = if (mastered) it.due else 0) else it }
    }

    /**
     * 复习了一次（按遗忘曲线排下次）：记得就把间隔拉长（1 天 → 3 天 → 约 2.5 倍），到期日从当天零点算起；
     * 没记住就从头来，今天还会再出现。间隔超过两个月就算掌握了。
     */
    fun review(word: String, known: Boolean, now: Long = clock.now()) = update { list ->
        list.map { w ->
            if (w.word != word) return@map w
            if (!known) return@map w.copy(interval = 0, due = now, reviewedAt = now, mastered = false)
            val interval = nextInterval(w.interval)
            w.copy(interval = interval, due = startOfDay(now) + interval * DAY, reviewedAt = now, mastered = interval > MASTERED_AFTER)
        }
    }

    /**
     * 恢复备份：按词合并，两边都有时取较新的。
     * 本机生词本坏了（读得出文件、解析不了）时直接采用备份里的：坏文件先另存，这正是“从备份恢复”要修的情况。
     * 读盘本身失败（不是内容坏）仍然报错，不覆盖。
     */
    @Synchronized
    fun merge(json: String) {
        val incoming = parse(json)
        val local = if (!file.exists() && !File(file.path + ".bak").exists()) emptyList() else {
            val bytes = atomicFile.readFully()
            try {
                parse(bytes.toString(Charsets.UTF_8))
            } catch (error: Exception) {
                check(DurableFiles.keptDamaged(file, bytes)) { "本机生词本已损坏，且无法另存原文件，未恢复" }
                emptyList()
            }
        }
        val byWord = LinkedHashMap<String, VocabWord>()
        (local + incoming).forEach { w ->
            val old = byWord[w.word]
            if (old == null || maxOf(w.addedAt, w.reviewedAt) > maxOf(old.addedAt, old.reviewedAt)) byWord[w.word] = w
        }
        write(byWord.values.sortedByDescending { it.addedAt })
    }

    /** 在替换任何本机书籍前先验证备份结构；不读取或修改本机生词本。 */
    fun validateBackup(json: String) {
        parse(json)
    }

    @Synchronized
    fun raw(): ByteArray? = if (file.isFile || File(file.path + ".bak").isFile) atomicFile.readFully() else null

    fun toMarkdown(words: List<VocabWord> = list()): String = buildString {
        append("# 生词本\n\n")
        words.forEach { w ->
            append("## ").append(w.word)
            if (w.reading.isNotBlank()) append("（").append(w.reading).append("）")
            append("\n\n")
            if (w.gloss.isNotBlank()) append(w.gloss).append(if (w.source.isNotBlank()) "（释义：${w.source}）\n\n" else "\n\n")
            if (w.context.isNotBlank()) append("> ").append(w.context).append("\n>\n> ——《").append(w.bookTitle).append("》\n\n")
        }
    }

    @Synchronized
    private fun update(transform: (List<VocabWord>) -> List<VocabWord>) = write(transform(list()))

    private fun write(words: List<VocabWord>) {
        val array = JSONArray()
        words.forEach { w ->
            array.put(
                JSONObject().put("word", w.word).put("reading", w.reading).put("gloss", w.gloss).put("context", w.context)
                    .put("bookId", w.bookId).put("bookTitle", w.bookTitle).put("addedAt", w.addedAt)
                    .put("lookups", w.lookups).put("mastered", w.mastered).put("reviewedAt", w.reviewedAt)
                    .put("interval", w.interval).put("due", w.due).put("example", w.example).put("source", w.source),
            )
        }
        file.parentFile?.mkdirs()
        val bytes = array.toString().toByteArray(Charsets.UTF_8)
        val output: FileOutputStream = atomicFile.startWrite()
        try {
            output.write(bytes)
        } catch (error: Exception) {
            // 仅写入阶段可以回滚；旧版 Android 的 finishWrite 已删除 .bak。
            atomicFile.failWrite(output)
            throw error
        }
        atomicFile.finishWrite(output)
        check(atomicFile.readFully().contentEquals(bytes)) { "无法保存生词本" }
    }

    private fun parse(json: String): List<VocabWord> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val word = textField(o, "word").takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("第 ${i + 1} 条生词记录缺少词语")
            VocabWord(
                word = word,
                reading = textField(o, "reading"),
                gloss = textField(o, "gloss"),
                context = textField(o, "context"),
                bookId = textField(o, "bookId"),
                bookTitle = textField(o, "bookTitle"),
                addedAt = nonNegativeLong(o, "addedAt"),
                lookups = nonNegativeLong(o, "lookups", 1).also { require(it >= 1 && it <= Int.MAX_VALUE) { "生词记录的 lookups 无效" } }.toInt(),
                mastered = booleanField(o, "mastered"),
                reviewedAt = nonNegativeLong(o, "reviewedAt"),
                interval = nonNegativeLong(o, "interval").also { require(it <= Int.MAX_VALUE) { "生词记录的 interval 太大" } }.toInt(),
                due = nonNegativeLong(o, "due"),
                example = textField(o, "example"),
                source = textField(o, "source"),
            )
        }
    }

    private fun textField(json: JSONObject, key: String): String {
        if (!json.has(key)) return "" // 兼容旧版本没有新增字段的记录。
        val value = json.get(key)
        require(value is String) { "生词记录的 $key 不是文字" }
        return value
    }

    private fun booleanField(json: JSONObject, key: String): Boolean {
        if (!json.has(key)) return false
        val value = json.get(key)
        require(value is Boolean) { "生词记录的 $key 不是布尔值" }
        return value
    }

    private fun nonNegativeLong(json: JSONObject, key: String, default: Long = 0): Long {
        if (!json.has(key)) return default
        val value = json.get(key)
        require(value is Number) { "生词记录的 $key 不是数字" }
        val number = try {
            BigDecimal(value.toString()).toBigIntegerExact().let { whole ->
                require(whole.bitLength() <= 63) { "生词记录的 $key 超出整数范围" }
                whole.toLong()
            }
        } catch (error: ArithmeticException) {
            throw IllegalArgumentException("生词记录的 $key 不是有效整数", error)
        } catch (error: NumberFormatException) {
            throw IllegalArgumentException("生词记录的 $key 不是有效整数", error)
        }
        require(number >= 0) { "生词记录的 $key 不能为负数" }
        return number
    }

    companion object {
        const val DAY = 24 * 60 * 60 * 1000L

        /** 间隔超过这么多天就算掌握。 */
        const val MASTERED_AFTER = 60

        fun nextInterval(current: Int): Int = when {
            current <= 0 -> 1
            current == 1 -> 3
            else -> kotlin.math.round(current * 2.5).toInt()
        }

        fun startOfDay(time: Long): Long = java.util.Calendar.getInstance().apply {
            timeInMillis = time
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        /** 取 [range] 所在的那一句作原句，太长就截取词前后各一段。 */
        fun contextOf(text: String, range: IntRange, maxLength: Int = 80): String {
            if (text.isEmpty()) return ""
            val enders = "。！？!?；;…\n"
            var start = range.first.coerceIn(0, text.length)
            while (start > 0 && text[start - 1] !in enders) start--
            var end = (range.last + 1).coerceIn(0, text.length)
            while (end < text.length && text[end] !in enders) end++
            if (end < text.length) end++ // 带上句末标点
            // 句末的引号也带上。
            while (end < text.length && text[end] in "”’」』\"") end++
            var s = text.substring(start, end).trim()
            if (s.length > maxLength) {
                val wordStart = range.first - start
                val from = (wordStart - maxLength / 2).coerceIn(0, s.length - maxLength)
                s = (if (from > 0) "…" else "") + s.substring(from, from + maxLength) + (if (from + maxLength < s.length) "…" else "")
            }
            return s
        }
    }
}
