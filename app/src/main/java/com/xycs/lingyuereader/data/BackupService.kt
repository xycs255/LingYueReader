package com.xycs.lingyuereader.data

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 备份包里的一个条目；[open] 在写到它时才打开，大文件不进内存。[gone]：可有可无的文件、或整本书，列出以后被删掉了，跳过它；
 * 少了它整本就不全的，[book] 是那本书的书名，在结果里说明。
 */
internal class PackedFile(
    val name: String, val size: Long, val gone: () -> Boolean = { false }, val book: String? = null, val open: () -> InputStream,
) {
    constructor(name: String, bytes: ByteArray) : this(name, bytes.size.toLong(), open = { bytes.inputStream() })
}

/**
 * 一个部件要放进包里的东西。[head] 是索引、JSON 这些小的，排在前面；[body] 是书、字体、词典的正文件，各部件依次排在后面。
 * [leftOut] 是没放进去的，整句话，最后告诉读者。
 */
internal class PackedPart(
    val head: List<PackedFile> = emptyList(),
    val body: List<PackedFile> = emptyList(),
    val leftOut: List<String> = emptyList(),
    /** 打包了几本书。 */
    val books: Int = 0,
)

/**
 * 备份里的一个部件：书、生词本、词典、字体……自己说清叫什么、怎么写进包、怎么校验、怎么恢复。
 * 加一种要备份的数据，写一个部件登记进 [BackupService] 就行。
 *
 * 新部件只加新的条目名，不动旧部件的条目：旧版本恢复新备份时跳过不认识的条目，别的照常。
 */
internal interface BackupPart {
    /** 给人看的名字：“生词本”。 */
    val label: String

    /** 少了它就不算一份备份（书）：打包、校验失败时整件事作罢；其余部件出错只少它一样，在结果里说明。 */
    val essential: Boolean get() = false

    /** 列出要打包的。[large] 为 false（自动备份）时不带导入的字体、词典这类大文件。 */
    fun pack(large: Boolean): PackedPart

    /** 开始恢复：[dir] 是解包的地方，条目按包里的路径放。这时本机的数据一样都还没动。 */
    fun restoring(dir: File): PartRestore
}

/** 恢复一个部件的过程：逐个认领条目 → [check] → [install]。 */
internal interface PartRestore {
    /** 这个条目归这个部件时返回它的大小上限（0 是认得、但不要了），不归它的返回空。名字的格式必须在这里查死，防止“../”之类路径。 */
    fun limit(name: String): Long?

    /** 认领过的条目超过了上限，没有解出来。 */
    fun oversized(name: String)

    /** 整包解完后校验；不过就抛出。不许改本机的数据。 */
    fun check() {}

    /** 换到本机上。要么全成、要么抛出并保持原样。 */
    fun install(report: RestoreReport)
}

/** 恢复的结果，也负责把它说成一句话。 */
class RestoreReport {
    var books = 0
    var skippedBooks = 0

    /** 跳过的书的书名。 */
    var skippedTitles: List<String> = emptyList()

    /** 没恢复成的部件，如“生词本（格式不对）”。 */
    val failed = mutableListOf<String>()

    /** 恢复好了、但还要读者自己补一下的，如重填密钥。 */
    val notes = mutableListOf<String>()

    fun message(): String = buildString {
        append("已恢复 $books 本书")
        if (skippedBooks > 0) {
            append("；备份中另有 $skippedBooks 本无法读取或过大，已跳过")
            if (skippedTitles.isNotEmpty()) {
                append("：").append(skippedTitles.take(5).joinToString("、") { "《$it》" })
                if (skippedTitles.size > 5) append("等")
            }
        }
        notes.forEach { append("；").append(it) }
        if (failed.isNotEmpty()) append("，但附加数据恢复失败：").append(failed.joinToString("；"))
    }
}

/** 备份的结果：几本书、哪些没放进去。 */
class BackupReport(val books: Int, val leftOut: List<String>) {
    /** 接在“已备份 3 本书”后面的话；都放进去了是空的。 */
    fun note(): String = buildString {
        leftOut.take(MAX_NOTES).forEach { append("；").append(it) }
        if (leftOut.size > MAX_NOTES) append("；另有 ${leftOut.size - MAX_NOTES} 处没有放进备份")
    }

    private companion object {
        const val MAX_NOTES = 6
    }
}

/** 恢复时解包的地方：和书在同一分区，解出的书改名就能就位，不必再复制一份。 */
internal interface BackupRoom {
    /** 建一个空目录给 [block] 用，用完删掉。 */
    fun <T> unpack(block: (File) -> T): T

    fun freeSpace(): Long
}

/**
 * 备份与恢复：把各部件（[BackupPart]）写成一个 zip、再从 zip 里装回来。这里只管包本身——清单、条目顺序、大小和路径的把关、
 * 剩余空间——每样数据怎么写怎么装是部件自己的事。
 *
 * 恢复先把整包解开、逐个部件校验，都没碰本机的数据；再换书（整组成败），最后逐个装其余部件，各自要么成、要么保持原样。
 * 设置放在清单里（旧版就是这样），由 [settings]、[applySettings] 读写。
 */
internal class BackupService(
    private val room: BackupRoom,
    private val books: BackupPart,
    private val others: List<BackupPart>,
    private val settings: () -> JSONObject,
    private val applySettings: (JSONObject) -> Unit,
    private val now: () -> Long,
) {
    private val parts = listOf(books) + others

    /**
     * 写一份备份。[large] 见 [BackupPart.pack]；[freeSpace] 是写到的地方还剩多少空间：
     * 放不下书和小数据以外的大文件时，不带它们，书照常备份。
     */
    fun backup(out: OutputStream, large: Boolean, freeSpace: Long = Long.MAX_VALUE): BackupReport {
        val leftOut = mutableListOf<String>()
        // 写出之前按恢复时的规则查一遍：超过上限就当场报错，不写出一个恢复不了的备份。
        val manifest = JSONObject().put("format", 1).put("createdAt", now()).put("settings", settings()).toString().toByteArray()
        check(manifest.size <= MAX_MANIFEST_BYTES) { "设置超过 ${megabytes(MAX_MANIFEST_BYTES)}，备份后无法恢复" }
        val packed = parts.map { part ->
            try {
                part.pack(large).also { p ->
                    p.head.firstOrNull { it.size > MAX_JSON_BYTES }?.let {
                        error("${it.name.substringAfterLast('/')} 超过 ${megabytes(MAX_JSON_BYTES)}，备份后无法恢复")
                    }
                    leftOut += p.leftOut
                }
            } catch (error: Exception) {
                if (part.essential) throw error
                leftOut += "${part.label}没有放进备份（${error.message ?: "读不出"}）"
                PackedPart()
            }
        }
        // 打包途中被整本删掉的书：目录 → 书名。索引已经写出去了，恢复时因为文件不全会跳过它们。
        val removed = LinkedHashMap<String, String>()
        var entries = 1
        var room = freeSpace - MIN_FREE_BYTES - packed.sumOf { p -> p.head.sumOf { it.size } }
        ZipOutputStream(out).use { zip ->
            val buffer = ByteArray(BUFFER)
            fun put(file: PackedFile, optional: Boolean): Boolean {
                // 可有可无的文件先打开再写条目：这时才发现它没了，只少这一个，不会写出半个条目、整份失败。
                val input = try {
                    file.open()
                } catch (error: Exception) {
                    if (optional || file.gone()) return false else throw error
                }
                input.use {
                    zip.putNextEntry(ZipEntry(file.name))
                    while (true) {
                        val read = it.read(buffer)
                        if (read < 0) break
                        zip.write(buffer, 0, read)
                    }
                    zip.closeEntry()
                }
                return true
            }
            check(1 + packed.sumOf { it.head.size } + packed[0].body.size <= MAX_ENTRIES) { "书架上的文件超过 $MAX_ENTRIES 个，备份后无法恢复" }
            put(PackedFile(MANIFEST, manifest), optional = false)
            packed.forEach { p -> p.head.forEach { put(it, optional = false) } }
            entries += packed.sumOf { it.head.size }
            parts.zip(packed).forEach { (part, p) ->
                if (p.body.isEmpty()) return@forEach
                val size = p.body.sumOf { it.size }
                if (!part.essential && (size > room || entries + p.body.size > MAX_ENTRIES)) {
                    leftOut += "存储空间不够，${part.label}没有放进备份"
                    return@forEach
                }
                room -= size
                entries += p.body.size
                p.body.forEach { file ->
                    if (put(file, optional = !part.essential)) return@forEach
                    if (!file.gone()) leftOut += "${part.label} ${file.name.substringAfterLast('/')} 读不出，没有放进备份"
                    else if (file.book != null) removed[file.name.substringBeforeLast('/')] = file.book
                }
            }
        }
        val books = packed.sumOf { it.books }
        check(removed.isEmpty() || removed.size < books) { "书在备份途中都被删掉了" }
        removed.values.forEach { leftOut += "《$it》在备份途中被删掉，没有放进备份" }
        return BackupReport(books - removed.size, leftOut)
    }

    /**
     * 从备份恢复。包里不认识的条目读过去、不写出；重复的条目、写到解包目录以外的路径一律不认。
     * 单个文件超过上限只跳过那一样；不按固定的总量上限拒绝整份备份，改为解包时检查剩余空间。
     * [onBooks] 在书换好、其余部件还没装时叫一次：之后再出错，也说得清书已经恢复了。
     */
    fun restore(input: InputStream, onBooks: (RestoreReport) -> Unit = {}): RestoreReport {
        val report = RestoreReport()
        return room.unpack { dir ->
            val restores = parts.map { it to it.restoring(dir) }
            unpack(input, dir, restores.map { it.second })
            val manifestFile = File(dir, MANIFEST)
            require(manifestFile.isFile) { "不是灵阅的备份文件" }
            val packedSettings = JSONObject(manifestFile.readText()).optJSONObject("settings")
            val ready = restores.filter { (part, restore) ->
                try {
                    restore.check()
                    true
                } catch (error: Exception) {
                    if (part.essential) throw error
                    report.failed += "${part.label}（${error.message ?: "读取失败"}）"
                    false
                }
            }
            // 书先换：这一步出错，别的都还没动，整份作罢。
            ready.first { it.first === books }.second.install(report)
            onBooks(report)
            ready.filter { it.first !== books }.forEach { (part, restore) ->
                try {
                    restore.install(report)
                } catch (error: Exception) {
                    report.failed += "${part.label}（${error.message ?: "读取失败"}）"
                }
            }
            packedSettings?.let {
                try {
                    applySettings(it)
                } catch (error: Exception) {
                    report.failed += "设置（${error.message ?: "读取失败"}）"
                }
            }
            report
        }
    }

    private fun unpack(input: InputStream, dir: File, restores: List<PartRestore>) {
        val inside = dir.canonicalPath + File.separator
        ZipInputStream(input).use { zip ->
            var count = 0
            val names = HashSet<String>()
            val buffer = ByteArray(BUFFER)
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                require(++count <= MAX_ENTRIES) { "备份条目过多，未修改现有数据" }
                require(names.add(name)) { "备份包含重复文件，未修改现有数据" }
                val owner = if (entry.isDirectory) null else restores.firstNotNullOfOrNull { r -> r.limit(name)?.let { r to it } }
                val limit = if (name == MANIFEST) MAX_MANIFEST_BYTES else owner?.second ?: 0L
                if (limit <= 0L) {
                    // 不认识的、不要的：下一个 nextEntry 会读过去，不写出。
                    owner?.first?.oversized(name)
                    continue
                }
                val target = File(dir, name)
                // 名字的格式各部件已经查过，这里再兜一层。
                require(target.canonicalPath.startsWith(inside)) { "备份里的路径不对，未修改现有数据" }
                target.parentFile!!.mkdirs()
                var size = 0L
                var unchecked = 0L
                target.outputStream().use { output ->
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        size += read
                        if (size > limit) continue
                        // 小的 JSON 不查空间：没有书、只有设置的备份在空间紧时也能恢复。
                        if (limit > MAX_JSON_BYTES || name.count { it == '/' } > 1) {
                            if (unchecked <= 0) {
                                requireFreeSpace()
                                unchecked = FREE_SPACE_CHECK_BYTES
                            }
                            unchecked -= read
                        }
                        output.write(buffer, 0, read)
                    }
                }
                if (size > limit) {
                    target.delete()
                    requireNotNull(owner) { "备份解压内容过大，未修改现有数据" }.first.oversized(name)
                }
            }
        }
    }

    private fun requireFreeSpace() = requireFreeSpace(room.freeSpace())

    companion object {
        const val MANIFEST = "lingyue-backup.json"
        const val MAX_MANIFEST_BYTES = 1024 * 1024L
        const val MAX_JSON_BYTES = 64L * 1024 * 1024
        private const val MAX_ENTRIES = 50_000

        /** 至少给系统留这么多剩余空间。 */
        private const val MIN_FREE_BYTES = 256L * 1024 * 1024

        /** 解包时每写这么多检查一次剩余空间。 */
        private const val FREE_SPACE_CHECK_BYTES = 16L * 1024 * 1024
        private const val BUFFER = 64 * 1024

        fun megabytes(bytes: Long): String = "${bytes / 1024 / 1024} MB"

        fun requireFreeSpace(free: Long) = check(free >= MIN_FREE_BYTES) { "存储空间不足，无法恢复备份，未修改现有数据" }

        /**
         * 字体、词典在包里的文件名：导入时已换掉路径符号，这里照样查死。不许有路径分隔、控制字符，不许以点开头（`.`、`..`、临时文件），
         * 按 UTF-8 算不超过文件系统的上限。
         */
        fun safeFileName(name: String): Boolean = name.isNotBlank() && !name.startsWith('.') &&
            name.none { it == '/' || it == '\\' || it.isISOControl() } && name.toByteArray().let { it.size <= 200 && String(it) == name }
    }
}
