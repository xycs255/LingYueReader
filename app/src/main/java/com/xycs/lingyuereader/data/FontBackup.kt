package com.xycs.lingyuereader.data

import java.io.File

/** 导入的字体，放在包里的 `fonts/<文件名>`。同名的用备份里的换掉；整组换（见 [FontStore.install]）。 */
internal class FontBackup(
    private val fonts: FontStore,
    private val single: Long = MAX_FONT_BYTES,
    private val total: Long = MAX_FONTS_BYTES,
) : BackupPart {
    override val label = "字体"

    override fun pack(large: Boolean): PackedPart {
        if (!large) return PackedPart()
        val leftOut = mutableListOf<String>()
        var sum = 0L
        val files = fonts.list().mapNotNull { name ->
            val file = fonts.file(name) ?: return@mapNotNull null
            val size = file.length()
            val problem = when {
                !BackupService.safeFileName(name) -> "文件名太长"
                size > single -> "超过 ${BackupService.megabytes(single)}"
                sum + size > total -> "字体加起来超过 ${BackupService.megabytes(total)}"
                else -> null
            }
            if (problem != null) {
                leftOut += "字体 $name 没有放进备份（$problem）"
                return@mapNotNull null
            }
            sum += size
            PackedFile("$PREFIX$name", size) { file.inputStream() }
        }
        return PackedPart(body = files, leftOut = leftOut)
    }

    override fun restoring(dir: File): PartRestore = object : PartRestore {
        private val quota = LargeFileQuota(dir, single, total)
        private val names = mutableListOf<String>()
        private val tooLarge = mutableListOf<String>()

        override fun limit(name: String): Long? {
            val font = name.removePrefix(PREFIX)
            if (font == name || !BackupService.safeFileName(font) || font.substringAfterLast('.').lowercase() !in FontStore.EXTENSIONS) return null
            names += font
            return quota.next(name)
        }

        override fun oversized(name: String) {
            tooLarge += name.removePrefix(PREFIX)
        }

        override fun install(report: RestoreReport) {
            val (good, bad) = (names - tooLarge.toSet()).map { File(dir, "$PREFIX$it") }.partition { it.isFile && FontStore.isFont(it) }
            fonts.install(good)
            tooLarge.forEach { report.failed += "字体 $it（超过大小上限）" }
            bad.forEach { report.failed += "字体 ${it.name}（不是字体文件）" }
        }
    }

    companion object {
        private const val PREFIX = "fonts/"

        /** 一个字体、全部字体最多带这么大。中文字体一般 5–30 MB。 */
        const val MAX_FONT_BYTES = 100L * 1024 * 1024
        const val MAX_FONTS_BYTES = 400L * 1024 * 1024
    }
}
