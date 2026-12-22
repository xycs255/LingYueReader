package com.xycs.lingyuereader.data

import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** 只备份书架、连同给定的设置和 `data/` 下的几份数据，返回打包了几本书。走的是正式的 [BackupService]。 */
internal fun Library.backup(out: OutputStream, settings: JSONObject, data: Map<String, ByteArray> = emptyMap()): Int = BackupService(
    backupRoom, archive,
    data.map { (name, bytes) ->
        object : BackupPart {
            override val label = name
            override val essential = true
            override fun pack(large: Boolean) = PackedPart(head = listOf(PackedFile("data/$name", bytes)))
            override fun restoring(dir: File) = error("只用来写")
        }
    },
    settings = { settings }, applySettings = {}, now = { 1L },
).backup(out, large = true).books

class RestoreResult(
    val books: Int,
    val settings: JSONObject?,
    val data: Map<String, String>,
    val skippedBooks: Int,
    val skippedTitles: List<String>,
    /** 超过上限、没有读出的附加数据（data/ 下的文件名）。 */
    val skippedData: List<String>,
)

/** 只恢复书架，设置和几份数据原样交回来看。[validateData] 在换书之前叫，抛出时整份作罢。 */
fun Library.restore(input: InputStream, validateData: (Map<String, String>) -> Unit = {}): RestoreResult {
    var settings: JSONObject? = null
    val data = HashMap<String, String>()
    val skipped = mutableListOf<String>()
    val capture = object : BackupPart {
        override val label = "附加数据"
        override val essential = true
        override fun pack(large: Boolean) = PackedPart()
        override fun restoring(dir: File) = object : PartRestore {
            override fun limit(name: String): Long? = BackupService.MAX_JSON_BYTES.takeIf { Regex("""data/(vocabulary|stats|writing)\.json""").matches(name) }
            override fun oversized(name: String) {
                skipped += name.removePrefix("data/")
            }
            override fun check() {
                File(dir, "data").listFiles().orEmpty().forEach { data[it.name] = it.readText() }
                validateData(data)
            }
            override fun install(report: RestoreReport) = Unit
        }
    }
    val report = BackupService(backupRoom, archive, listOf(capture), { JSONObject() }, { settings = it }, { 1L }).restore(input)
    return RestoreResult(report.books, settings, data, report.skippedBooks, report.skippedTitles, skipped)
}
