package com.xycs.lingyuereader.data

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 用户导入的字体（TTF/OTF/TTC），存在 files/fonts/。设置里按文件名引用；
 * 文件不在了（比如从自动备份恢复到新手机，字体没打包）就退回内置的宋体。
 */
class FontStore internal constructor(
    private val dir: File,
    private val replace: (File, File) -> Unit,
) {
    constructor(dir: File) : this(dir, { from, to ->
        // 同目录的原子替换：覆盖失败时旧字体仍在，绝不先删掉它。
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    })

    internal val swaps = StagedSwaps(dir, Listing(), Regex("""[^/\\.][^/\\]*"""), "字体")

    /** 恢复备份里的字体到一半被杀：打开时整组提交或退回。 */
    init {
        synchronized(LOCK) {
            swaps.recover()
            swaps.retired().forEach { it.deleteRecursively() }
        }
    }

    /** 字体没有另外的索引，目录里有哪些就是哪些。 */
    private inner class Listing : SwapCatalog {
        override fun snapshot() = org.json.JSONArray(list()).toString().toByteArray()

        override fun ids(snapshot: ByteArray): Set<String> =
            org.json.JSONArray(snapshot.toString(Charsets.UTF_8)).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }

        override fun isCurrent(snapshot: ByteArray) = ids(snapshot) == list().toSet()

        // 文件放回去就是还原了，没有别的要写。
        override fun restore(snapshot: ByteArray) = Unit
    }

    /**
     * 装上备份里的字体（[files] 已校验过），同名的换掉；整组成败，失败时旧字体都还在。
     * 文件从原处挪走。和本机一模一样的不动。
     */
    internal fun install(files: List<File>) = synchronized(LOCK) {
        val fresh = files.filter { f -> file(f.name)?.let { BookSources.sameFile(it, f) } != true }
        if (fresh.isEmpty()) return@synchronized
        check(dir.isDirectory || dir.mkdirs()) { "无法准备字体目录" }
        val staging = swaps.newStage()
        try {
            val next = File(staging, "next").apply { mkdirs() }
            swaps.swap(staging, fresh.associate { f ->
                val target = File(next, f.name)
                check(f.renameTo(target) || f.copyTo(target).isFile) { "无法复制字体：${f.name}" }
                f.name to target
            }) {}
        } finally {
            swaps.discardUnstarted(staging)
        }
    }

    fun list(): List<String> =
        dir.listFiles()?.filter { it.isFile && it.extension.lowercase() in EXTENSIONS }?.map { it.name }?.sortedWith(BookParser.NaturalOrder).orEmpty()

    fun file(name: String): File? = File(dir, name).takeIf { name.isNotEmpty() && it.isFile && it.parentFile == dir }

    /** 导入一个字体文件；不是字体时抛出异常。返回保存后的文件名。 */
    fun import(name: String, input: InputStream): String {
        check(dir.isDirectory || dir.mkdirs()) { "无法准备字体目录" }
        val safe = name.replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "font.ttf" }
        val target = File(dir, safe)
        val tmp = File.createTempFile("font-", ".tmp", dir)
        try {
            input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            require(isFont(tmp)) { "不是 TTF/OTF 字体文件" }
            synchronized(LOCK) {
                swaps.requireNoneUnfinished()
                swaps.clearCommitted()
                replace(tmp, target)
            }
            check(!tmp.exists() && target.isFile) { "无法安装字体文件" }
            return target.name
        } finally {
            tmp.delete()
        }
    }

    fun delete(name: String) = synchronized(LOCK) {
        // 上次的恢复没收完就不删：之后按旧的清单恢复会对不上。
        if (runCatching { swaps.requireNoneUnfinished(); swaps.clearCommitted() }.isSuccess) file(name)?.delete()
        Unit
    }

    companion object {
        /** 界面重建时会有第二个实例，恢复备份可能还在前一个上进行。 */
        private val LOCK = Any()

        val EXTENSIONS = setOf("ttf", "otf", "ttc", "otc")

        /** 显示用的名字：去掉扩展名。 */
        fun label(name: String): String = name.substringBeforeLast('.')

        /** 按文件头判断是不是字体：TrueType（00 01 00 00 / true）、OpenType（OTTO）、字体集合（ttcf）。 */
        fun isFont(file: File): Boolean {
            if (file.length() < 12) return false
            val head = ByteArray(4)
            file.inputStream().use { it.read(head) }
            val tag = String(head, Charsets.ISO_8859_1)
            return tag == "\u0000\u0001\u0000\u0000" || tag == "OTTO" || tag == "true" || tag == "ttcf"
        }
    }
}
