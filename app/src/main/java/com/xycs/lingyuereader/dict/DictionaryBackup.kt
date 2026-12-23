package com.xycs.lingyuereader.dict

import com.xycs.lingyuereader.data.BackupPart
import com.xycs.lingyuereader.data.BackupService
import com.xycs.lingyuereader.data.LargeFileQuota
import com.xycs.lingyuereader.data.PackedFile
import com.xycs.lingyuereader.data.PackedPart
import com.xycs.lingyuereader.data.PartRestore
import com.xycs.lingyuereader.data.RestoreReport
import java.io.File

/**
 * 导入的词典：清单在 `dicts/dicts.json`，文件在 `dicts/<id>/`。一本词典要么整本带上、要么不带。
 * 我们自己建的索引（.idx）不带，恢复时重建——顺便就查过词典读不读得出。自带的词库在安装包里，下载的中文词典再下一次就有，都只带开关和先后。
 */
internal class DictionaryBackup(
    private val dictionaries: Dictionaries,
    private val single: Long = MAX_DICT_BYTES,
    private val total: Long = MAX_DICTS_BYTES,
) : BackupPart {
    override val label = "词典"

    override fun pack(large: Boolean): PackedPart {
        val settings = dictionaries.settings()
        val leftOut = mutableListOf<String>()
        var sum = 0L
        val packed = if (!large) emptyList() else settings.dicts.mapNotNull { d ->
            val files = names(d).map { dictionaries.file(d, it) }
            val size = files.sumOf { it.length() }
            val problem = when {
                !usable(d) || files.any { !it.isFile } -> "文件不全"
                size > single -> "超过 ${BackupService.megabytes(single)}"
                sum + size > total -> "词典加起来超过 ${BackupService.megabytes(total)}"
                else -> null
            }
            if (problem != null) {
                leftOut += "词典《${d.title}》没有放进备份（$problem）"
                return@mapNotNull null
            }
            sum += size
            d to files.map { file -> PackedFile("$PREFIX${d.id}/${file.name}", file.length()) { file.inputStream() } }
        }
        val list = Dictionaries.encode(settings.copy(dicts = packed.map { it.first }))
        return PackedPart(head = listOf(PackedFile(LIST, list)), body = packed.flatMap { it.second }, leftOut = leftOut)
    }

    override fun restoring(dir: File): PartRestore = object : PartRestore {
        private val quota = LargeFileQuota(dir, single, total)
        private val tooLarge = HashSet<String>()
        private var ready = DictSettings()
        private val failed = mutableListOf<String>()

        override fun limit(name: String): Long? {
            if (name == LIST) return BackupService.MAX_JSON_BYTES
            val parts = name.split('/')
            if (parts.size != 3 || parts[0] + "/" != PREFIX || !ID.matches(parts[1]) || !BackupService.safeFileName(parts[2])) return null
            // 一本里已有文件太大：剩下的不必再解。
            return if (parts[1] in tooLarge) 0L else quota.next(name)
        }

        override fun oversized(name: String) {
            require(name != LIST) { "词典清单过大" }
            tooLarge += name.split('/')[1]
        }

        override fun check() {
            val list = File(dir, LIST)
            if (!list.isFile) return
            val packed = Dictionaries.decode(list.readText(), missing = dictionaries.settings())
            require(packed.dicts.map { it.id }.distinct().size == packed.dicts.size) { "词典清单有重复" }
            val good = packed.dicts.mapNotNull { d ->
                if (d.id in tooLarge) {
                    failed += "词典《${d.title}》（超过大小上限）"
                    return@mapNotNull null
                }
                try {
                    require(usable(d) && names(d).all { File(dir, "$PREFIX${d.id}/$it").isFile }) { "文件不全" }
                    prepare(d)
                } catch (error: Throwable) {
                    failed += "词典《${d.title}》（${error.message ?: "无法读取"}）"
                    null
                }
            }
            ready = packed.copy(dicts = good)
        }

        /** 建好索引；目录里只留清单上写着的文件。本机已有同一本时不必建（见 [Dictionaries.install]）。 */
        private fun prepare(d: DictInfo): DictInfo {
            val home = File(dir, "$PREFIX${d.id}")
            if (dictionaries.sameAs(d, home) != null) return d
            home.listFiles().orEmpty().filter { it.name !in names(d) }.forEach { it.deleteRecursively() }
            return d.copy(entries = Dictionaries.index(home, d.mdx, d.mdds).entryCount)
        }

        override fun install(report: RestoreReport) {
            if (File(dir, LIST).isFile) dictionaries.install(ready) { d -> File(dir, "$PREFIX${d.id}") }
            report.failed += failed
        }
    }

    private fun names(d: DictInfo) = listOf(d.mdx) + d.mdds + d.loose

    private fun usable(d: DictInfo): Boolean {
        val names = names(d)
        return ID.matches(d.id) && names.distinct().size == names.size && names.all(BackupService::safeFileName)
    }

    companion object {
        private const val PREFIX = "dicts/"
        private const val LIST = "dicts/dicts.json"
        val ID = Regex("""[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}""")

        /** 一本词典、全部词典最多带这么大。带发音的 .mdd 常有一两 GB，不带。 */
        const val MAX_DICT_BYTES = 512L * 1024 * 1024
        const val MAX_DICTS_BYTES = 1024L * 1024 * 1024

    }
}
