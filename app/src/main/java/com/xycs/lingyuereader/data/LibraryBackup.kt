package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/** 书架的备份与恢复：索引、每本书的来源副本、进度、书签批注、规则和 AI 数据。缓存和解出的插图可重建，不打包。 */
internal class LibraryBackup(
    private val root: File,
    private val index: ShelfIndex,
    private val swaps: StagedSwaps,
    private val contents: BookContentStore,
    private val progress: ShelfProgress,
    private val lock: Any,
    private val now: () -> Long,
) {
    /** 书架所在分区的剩余空间；测试里可以换掉。 */
    var freeSpace: () -> Long = { root.usableSpace }

    /** 已在书架上的书单个来源文件的上限；测试里可以换小。 */
    var shelfSourceLimit: (String) -> Long = BookSources::shelfLimit

    /**
     * 备份里不留书源的下载地址：有的书源（如 Kavita）把 API 密钥写在下载链接的路径里，
     * 备份文件常被存到云盘、发给别人。恢复后这些书不能“从原文件刷新”，从书源重新下载即可。
     */
    private fun withoutRemoteAddresses(indexBytes: ByteArray): ByteArray {
        val array = runCatching { JSONArray(indexBytes.toString(Charsets.UTF_8)) }.getOrNull() ?: return indexBytes
        for (i in 0 until array.length()) {
            val sources = array.optJSONObject(i)?.optJSONArray("sources") ?: continue
            for (k in 0 until sources.length()) {
                val source = sources.optJSONObject(k) ?: continue
                val uri = source.optString("uri")
                if (uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)) source.put("uri", "")
            }
        }
        return array.toString().toByteArray()
    }

    /** 备份里一个书籍文件的上限。备份和恢复用同一套规则：备份写得出的，恢复就收得下。 */
    private fun backupFileLimit(fileName: String): Long = when {
        BACKUP_SOURCE_FILE.matches(fileName) -> shelfSourceLimit(fileName)
        fileName.endsWith(".json") -> MAX_BACKUP_JSON_BYTES
        else -> MAX_BACKUP_EXTRA_BYTES
    }

    private fun megabytes(bytes: Long): String = "${bytes / 1024 / 1024} MB"

    private fun requireFreeSpace() {
        check(freeSpace() >= MIN_FREE_BYTES) { "存储空间不足，无法恢复备份，未修改现有数据" }
    }

    fun backup(out: java.io.OutputStream, settings: JSONObject, data: Map<String, ByteArray>): Int {
        // 排着没写的进度先写下去再打包；写不进去时照样备份盘上那一份。
        runCatching { progress.flush(null) }
        val indexBytes = if (index.file.isFile) index.file.readBytes() else {
            check(!index.hasBookDirectories()) { "书架索引缺失；原书籍文件已保留，请先恢复索引" }
            "[]".toByteArray()
        }
        // 读不出的个别条目原样留在打包的索引里，能读的书照常备份：书架出问题时正是最需要备份的时候。
        val entries = index.parse(indexBytes.toString(Charsets.UTF_8)).first
        // 来源副本是恢复阅读所必需的，任何缺失都必须使整份备份失败。
        entries.forEach { entry ->
            check(StagedSwaps.BOOK_ID.matches(entry.id) && entry.sources.isNotEmpty()) { "书架包含无效的书籍记录" }
            entry.sources.forEach { source ->
                check(BACKUP_SOURCE_FILE.matches(source.file) && File(File(root, entry.id), source.file).isFile) {
                    "书籍来源文件缺失：${entry.title} / ${source.name}"
                }
            }
        }
        // 写出之前按恢复时的规则查一遍：超过上限就当场报错，不写出一个恢复不了的备份。
        val manifest = JSONObject().put("format", 1).put("createdAt", now()).put("settings", settings).toString().toByteArray()
        check(manifest.size <= MAX_BACKUP_MANIFEST_BYTES) { "设置超过 ${megabytes(MAX_BACKUP_MANIFEST_BYTES)}，备份后无法恢复" }
        val packedIndex = withoutRemoteAddresses(indexBytes)
        check(packedIndex.size <= MAX_BACKUP_JSON_BYTES) { "书架索引超过 ${megabytes(MAX_BACKUP_JSON_BYTES)}，备份后无法恢复" }
        data.forEach { (name, bytes) ->
            check(bytes.size <= MAX_BACKUP_JSON_BYTES) { "$name 超过 ${megabytes(MAX_BACKUP_JSON_BYTES)}，备份后无法恢复" }
        }
        val bookFiles = entries.map { e ->
            val dir = File(root, e.id)
            val extras = (listOf(MarksFile.NAME, BookContentStore.RULES, ProgressFile.NAME) + dir.list { _, n -> AI_BOOK_FILE.matches(n) }.orEmpty().sorted())
                .filter { File(dir, it).isFile }
            val names = e.sources.map { it.file } + extras
            names.forEach { name ->
                val limit = backupFileLimit(name)
                check(File(dir, name).length() <= limit) { "《${e.title}》的 $name 超过 ${megabytes(limit)}，备份后无法恢复" }
            }
            e to names
        }
        check(2 + data.size + bookFiles.sumOf { it.second.size } <= MAX_BACKUP_ENTRIES) {
            "书架上的文件超过 $MAX_BACKUP_ENTRIES 个，备份后无法恢复"
        }
        java.util.zip.ZipOutputStream(out).use { zip ->
            fun put(name: String, write: (java.io.OutputStream) -> Unit) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                write(zip)
                zip.closeEntry()
            }
            put(BACKUP_MANIFEST) { it.write(manifest) }
            put("books/index.json") { it.write(packedIndex) }
            data.forEach { (name, bytes) -> put("data/$name") { it.write(bytes) } }
            bookFiles.forEach { (e, names) ->
                val dir = File(root, e.id)
                e.sources.forEach { source ->
                    check(File(dir, source.file).isFile) { "书籍来源文件缺失：${e.title} / ${source.name}" }
                }
                names.forEach { name ->
                    val f = File(dir, name)
                    if (f.isFile) put("books/${e.id}/$name") { o -> f.inputStream().use { it.copyTo(o) } }
                }
            }
        }
        return entries.size
    }

    /**
     * 恢复：备份里的书加回书架，同一本书（同一 id）用备份里的版本整体替换。
     * 只接受固定格式的条目路径，防止压缩包里的“../”之类路径写到书架目录之外。
     * 单本书的文件超过上限、读不出正文时只跳过那一本（列在结果里）；附加数据超过上限时不读出、列在结果里。
     * 不再按固定的总量上限拒绝整份备份，改为解压时检查剩余空间。
     */
    fun restore(input: java.io.InputStream, validateData: (Map<String, String>) -> Unit): Library.RestoreResult = synchronized(lock) {
        swaps.requireNoneUnfinished()
        // 解压到书架所在的分区：解出的书改名就能就位，不必在缓存目录和书架里各占一份空间。
        val staging = File(root, "$UNPACK${UUID.randomUUID()}").apply { mkdirs() }
        try {
            var manifest: JSONObject? = null
            var packedIndex: JSONArray? = null
            val data = HashMap<String, String>()
            val skippedData = mutableListOf<String>()
            // 有文件超过上限的书：整本跳过。
            val oversized = HashSet<String>()
            java.util.zip.ZipInputStream(input).use { zip ->
                var entryCount = 0
                val names = HashSet<String>()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)

                /** 读完当前条目；超过 [entryLimit] 的部分不再写出，返回 false。写到磁盘时（[onDisk]）边写边查剩余空间。 */
                fun consume(output: java.io.OutputStream? = null, entryLimit: Long = Long.MAX_VALUE, onDisk: Boolean = false): Boolean {
                    var entryBytes = 0L
                    var unchecked = FREE_SPACE_CHECK_BYTES
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        if (output == null || entryBytes > entryLimit) continue
                        if (onDisk && unchecked >= FREE_SPACE_CHECK_BYTES) {
                            requireFreeSpace()
                            unchecked = 0
                        }
                        unchecked += read
                        output.write(buffer, 0, read)
                    }
                    return entryBytes <= entryLimit
                }
                fun readSmall(limit: Long): ByteArray? = ByteArrayOutputStream().let { if (consume(it, limit)) it.toByteArray() else null }
                fun readRequired(limit: Long): String =
                    requireNotNull(readSmall(limit)) { "备份解压内容过大，未修改现有数据" }.toString(Charsets.UTF_8)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(++entryCount <= MAX_BACKUP_ENTRIES) { "备份条目过多，未修改现有数据" }
                    require(names.add(name)) { "备份包含重复文件，未修改现有数据" }
                    when {
                        entry.isDirectory -> consume()
                        name == BACKUP_MANIFEST -> manifest = JSONObject(readRequired(MAX_BACKUP_MANIFEST_BYTES))
                        name == "books/index.json" -> packedIndex = JSONArray(readRequired(MAX_BACKUP_JSON_BYTES))
                        BACKUP_DATA_FILE.matches(name) -> {
                            val bytes = readSmall(MAX_BACKUP_JSON_BYTES)
                            if (bytes != null) data[name.removePrefix("data/")] = bytes.toString(Charsets.UTF_8)
                            else skippedData += name.removePrefix("data/")
                        }
                        BACKUP_BOOK_FILE.matches(name) -> {
                            val id = name.removePrefix("books/").substringBefore('/')
                            if (id in oversized) {
                                consume()
                            } else {
                                val target = File(staging, name)
                                target.parentFile!!.mkdirs()
                                val fits = target.outputStream().use { consume(it, backupFileLimit(name.substringAfterLast('/')), onDisk = true) }
                                if (!fits) {
                                    oversized += id
                                    target.delete()
                                }
                            }
                        }
                        else -> consume() // 不认识的条目读过去，不写出
                    }
                }
            }
            // 调用方可在任何目录交换前验证书外数据；验证失败时本次恢复不修改旧书。
            validateData(data)
            val books = packedIndex ?: throw IllegalArgumentException("不是灵阅的备份文件")
            requireNotNull(manifest) { "不是灵阅的备份文件" }
            val settings = manifest?.optJSONObject("settings")
            // 同一目录不能安装两次：重复 ID 会让回滚把刚还原的旧书再次移走。
            val seenIds = HashSet<String>()
            for (i in 0 until books.length()) {
                val id = books.optJSONObject(i)?.optString("id").orEmpty()
                if (StagedSwaps.BOOK_ID.matches(id)) require(seenIds.add(id)) { "备份索引包含重复书籍 ID，未修改现有数据" }
            }
            /** 备份索引里没有恢复的书的书名，告诉读者跳过了哪些。 */
            fun skippedTitles(restoredIds: Set<String>): List<String> = (0 until books.length()).mapNotNull { i ->
                val item = books.optJSONObject(i)
                if (item?.optString("id").orEmpty() in restoredIds) null else item?.optString("title").orEmpty().ifBlank { "未命名" }
            }
            val candidates = (0 until books.length()).mapNotNull { i ->
                val e = runCatching { ShelfIndex.entryOf(books.getJSONObject(i)) }.getOrNull() ?: return@mapNotNull null
                if (!StagedSwaps.BOOK_ID.matches(e.id) || e.id in oversized) return@mapNotNull null
                val from = File(staging, "books/${e.id}")
                if (e.sources.isEmpty() || e.sources.any { !BACKUP_SOURCE_FILE.matches(it.file) || !File(from, it.file).isFile }) return@mapNotNull null
                e
            }
            if (candidates.isEmpty()) {
                // 书全都因为超过上限被跳过时，设置和附加数据照常返回；书的文件不全才是坏备份。
                val allOversized = (0 until books.length()).all { i -> books.optJSONObject(i)?.optString("id").orEmpty() in oversized }
                require(books.length() == 0 || allOversized) { "备份中的书籍文件不完整，未修改现有数据" }
                return Library.RestoreResult(0, settings, data, books.length(), skippedTitles(emptySet()), skippedData)
            }
            val transaction = swaps.newStage()
            val prepared = File(transaction, "prepared")
            val restored = mutableListOf<BookEntry>()
            try {
                // 先把所有书完整放到 books/ 所在文件系统（同一分区，改名即可），失败不影响现有书籍。
                for (e in candidates) {
                    requireFreeSpace()
                    val from = File(staging, "books/${e.id}")
                    val next = File(prepared, e.id)
                    check(prepared.isDirectory || prepared.mkdirs()) { "无法准备书籍恢复目录" }
                    check(from.renameTo(next) || from.copyRecursively(next)) { "无法复制备份书籍：${e.title}" }
                    val existing = File(root, e.id)
                    // 新书也须读得出正文；不能把损坏的 EPUB 等报作“已恢复”。
                    val content = runCatching {
                        if (existing.isDirectory) {
                            require(e.sources.none { source ->
                                val old = File(existing, source.file)
                                File(next, source.file).length() == 0L && old.isFile && old.length() > 0L
                            }) { "来源文件为空" }
                        }
                        MarksFile.validateBackup(next)
                        // 旧版备份可能没有 marks.json；缺席不代表同意清空本机已有书签。
                        val oldMarks = File(existing, MarksFile.NAME)
                        if (!File(next, MarksFile.NAME).exists() && oldMarks.exists()) {
                            require(oldMarks.isFile) { "本机书签文件无效" }
                            oldMarks.copyTo(File(next, MarksFile.NAME))
                        }
                        // 备份里没有的 AI 数据（旧版备份不含这些，或备份之后才生成的）沿用本机的，不随整个目录一起被换掉。
                        existing.listFiles { f -> f.isFile && AI_BOOK_FILE.matches(f.name) }?.forEach { f ->
                            val target = File(next, f.name)
                            if (!target.exists()) f.copyTo(target)
                        }
                        // 备份里的进度文件读不出时不用它，退回备份索引里的旧字段。
                        val backedUpProgress = File(next, ProgressFile.NAME)
                        if (backedUpProgress.exists() &&
                            runCatching { require(backedUpProgress.isFile); ProgressFile.decode(backedUpProgress.readText()) }.isFailure
                        ) {
                            check(backedUpProgress.deleteRecursively()) { "无法清理备份里读不出的进度" }
                        }
                        val parsed = contents.build(next, e.sources)
                        require(parsed.chapters.isNotEmpty()) { "没有读出正文" }
                        parsed
                    }.getOrNull()
                    if (content == null) {
                        next.deleteRecursively()
                        continue
                    }
                    // 备份里这本书没有任何进度（备份时还没读过）：本机读过的进度留着，不跟着清空。
                    val kept = if (e.progress == null && !File(next, ProgressFile.NAME).exists()) progress.current(e.id) else null
                    val withProgress = when {
                        kept == null -> e
                        ProgressFile.storable(kept.progress) && DurableFiles.write(File(next, ProgressFile.NAME), ProgressFile.encode(kept)) -> e
                        else -> e.copy(progress = kept.progress, openedAt = maxOf(e.openedAt, kept.at))
                    }
                    restored += withProgress.copy(chapterCount = content.chapters.size, charCount = content.charCount,
                        cover = content.cover, description = content.description)
                }
                require(restored.isNotEmpty()) { "备份中的书籍均无法读取（正文或书签损坏），未修改现有数据" }
                val ids = restored.map { it.id }.toSet()
                swaps.swap(transaction, restored.associate { it.id to File(prepared, it.id) }) {
                    index.write(index.read().first.filterNot { it.id in ids } + restored)
                }
                // 恢复前排着的进度是换掉之前那本的，不再写；旧备份里的旧字段进度转成新格式。
                progress.drop(ids)
                runCatching { progress.migrate(ids) }
                return Library.RestoreResult(restored.size, settings, data, books.length() - restored.size,
                    skippedTitles(restored.map { it.id }.toSet()), skippedData)
            } finally {
                // 有日志的事务留给之后重试（写书架前、下次启动）；未开始目录交换的临时副本可以删除。
                swaps.discardUnstarted(transaction)
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        /** 恢复时解压备份的临时目录：和书在同一分区，解出的书改名就能就位，不必再复制一份。 */
        const val UNPACK = ".unpack-"
        private const val BACKUP_MANIFEST = "lingyue-backup.json"
        private const val MAX_BACKUP_ENTRIES = 50_000
        private const val MAX_BACKUP_MANIFEST_BYTES = 1024 * 1024L
        private const val MAX_BACKUP_JSON_BYTES = 64L * 1024 * 1024
        /** 每本书的 AI 数据里 .md、.bin 文件的上限。 */
        private const val MAX_BACKUP_EXTRA_BYTES = 1024L * 1024 * 1024
        /** 恢复时至少给系统留这么多剩余空间；不再按固定的总量上限拒绝大书架。 */
        private const val MIN_FREE_BYTES = 256L * 1024 * 1024
        /** 解压时每写这么多检查一次剩余空间。 */
        private const val FREE_SPACE_CHECK_BYTES = 16L * 1024 * 1024
        private val BACKUP_SOURCE_FILE = Regex("""s\d{1,4}\.[A-Za-z0-9]{1,10}""")
        /** 书以外的应用数据（生词本、阅读统计、写作的作品），按文件名放在 data/ 下。 */
        private val BACKUP_DATA_FILE = Regex("""data/(vocabulary|stats|writing)\.json""")
        private val BACKUP_BOOK_FILE = Regex("""books/[A-Za-z0-9-]{1,64}/(s\d{1,4}\.[A-Za-z0-9]{1,10}|marks\.json|rules\.json|progress\.json|ai-[a-z0-9-]{1,40}\.(json|md|bin))""")

        /** 每本书的 AI 数据（读书笔记、整章翻译、讲书稿、人物表等）：备份时打包，恢复时保留本机已有的。 */
        private val AI_BOOK_FILE = Regex("""ai-[a-z0-9-]{1,40}\.(json|md|bin)""")
    }
}
