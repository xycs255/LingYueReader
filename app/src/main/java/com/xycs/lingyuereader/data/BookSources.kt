package com.xycs.lingyuereader.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.xycs.lingyuereader.remote.web.WebClient
import java.io.File
import java.io.InputStream

/** 书的来源：系统文件选择器给的地址、书源的下载地址。把它们复制成书目录里的副本，按大小上限和剩余空间把关。 */
internal class BookSources(private val context: Context) {
    /** 来自书源的书：来源地址是 http(s)（OPDS、WebDAV）或 webbook（网页书源），由书源客户端下载。没设时这类地址打不开。 */
    var remote: ((String) -> InputStream)? = null

    class TooLargeException(message: String) : IllegalArgumentException(message)

    fun describe(uris: List<Uri>): List<Library.Picked> =
        uris.map { Library.Picked(it, displayName(it) ?: it.lastPathSegment?.substringAfterLast('/') ?: "未命名.txt") }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun open(uri: Uri): InputStream? =
        if (uri.scheme == "http" || uri.scheme == "https" || uri.scheme == WebClient.SCHEME) requireNotNull(remote) { "书源不可用" }(uri.toString())
        else context.contentResolver.openInputStream(uri)

    fun copy(uri: Uri, name: String, target: File, checkCancelled: () -> Unit = {}, limit: Long = importLimit(name)): File {
        check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs()) { "无法准备书籍文件目录" }
        requireNotNull(open(uri)) { "无法打开文件：$name" }.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                while (true) {
                    checkCancelled()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > limit) throw TooLargeException("$name 文件过大，无法安全导入（上限 ${limit / 1024 / 1024} MB）")
                    output.write(buffer, 0, count)
                }
            }
        }
        return target
    }

    companion object {
        /** 新导入的单个来源文件的上限。 */
        fun importLimit(name: String): Long = when (BookParser.formatOf(name)) {
            BookFormat.EPUB -> 256L * 1024 * 1024
            BookFormat.PDF, BookFormat.CBZ -> 2L * 1024 * 1024 * 1024
            else -> 128L * 1024 * 1024
        }

        /**
         * 已在书架上的书（包括备份里的）单个来源文件的上限，比新导入的宽：旧版导入的大文件照样能打开、备份和恢复。
         * 漫画、PDF 按页从文件里读，只受剩余空间限制；其余格式要整份读进内存，以数组上限为准。
         */
        fun shelfLimit(name: String): Long = when (BookParser.formatOf(name)) {
            BookFormat.PDF, BookFormat.CBZ -> Long.MAX_VALUE
            else -> Int.MAX_VALUE - 8L
        }

        /** 逐字节一样；先比长度再分块比，长篇书不必全文读进内存。 */
        fun sameFile(a: File, b: File, checkCancelled: () -> Unit = {}): Boolean {
            if (!a.isFile || !b.isFile || a.length() != b.length()) return false
            a.inputStream().buffered().use { left ->
                b.inputStream().buffered().use { right ->
                    val first = ByteArray(DEFAULT_BUFFER_SIZE)
                    val second = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        checkCancelled()
                        val size = left.read(first)
                        if (size < 0) return true
                        var filled = 0
                        while (filled < size) {
                            val read = right.read(second, filled, size - filled)
                            if (read < 0) return false
                            filled += read
                        }
                        for (i in 0 until size) if (first[i] != second[i]) return false
                    }
                }
            }
        }
    }
}
