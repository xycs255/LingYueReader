package com.xycs.lingyuereader.data

import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** 一组成套替换的文件（或目录）登记在哪里：书架和词典各有一份索引，字体没有索引、以目录里有哪些文件为准。 */
internal interface SwapCatalog {
    /** 交换前存下、回滚时写回的那份内容；读不出时抛出，不开始交换。 */
    fun snapshot(): ByteArray

    /** 快照里登记了哪些；损坏时抛出。 */
    fun ids(snapshot: ByteArray): Set<String>

    /** 现在的内容还是不是这份快照。 */
    fun isCurrent(snapshot: ByteArray): Boolean

    /** 写回快照；写不进去时抛出。 */
    fun restore(snapshot: ByteArray)
}

/** 更早的版本留下的、布局不同的事务目录（见 [LegacyRulesStages]）。 */
internal interface LegacyStages {
    fun owns(name: String): Boolean

    fun ids(name: String): List<String>

    /** 换到一半、既没提交也没回滚完。 */
    fun unfinished(staging: File): Boolean

    /** 做完或撤销它，此后可以退役；做不到时抛出。 */
    fun settle(staging: File)
}

/**
 * 成套替换 [root] 下的几个目录或文件（书、词典、字体）的事务。刷新、改规则、从备份恢复都走这一套，
 * 任何一步被杀、磁盘写满，下次都能认出该提交还是该整组退回。
 *
 * 新内容先在 [root] 里的暂存目录备好（同一分区，之后全是改名），然后：
 *
 * 1. `index-before.json`（旧索引）、`ids.json`（要换哪几个）、`prepared-swap`；
 * 2. 旧的改名进 `previous/<id>`，新的改名就位，写新索引；
 * 3. `index-after.json`、`committed-swap`；
 * 4. 暂存目录改名成 `.swap-cleanup-…` 再删：删到一半被杀时，不会留下没有提交标记、却已残缺的旧副本。
 *
 * 有 `prepared-swap` 而没有 `committed-swap` 的一律整组退回。回滚自己被杀了可以重来：放回去的旧目录已不在 previous 里。
 * 布局和标记名与以前的版本一样：旧版留下的暂存目录照样能恢复，新版做到一半装回旧版也认得。
 *
 * 不自己加锁：调用方（书架、词典、字体）在各自的锁里调用。[guard] 在换这几个之前拿它们各自的锁。
 */
internal class StagedSwaps(
    private val root: File,
    private val catalog: SwapCatalog,
    private val idPattern: Regex,
    /** 给人看的说法：“书架”“词典”“字体”。 */
    private val what: String,
    private val legacy: LegacyStages? = null,
    private val guard: (ids: List<String>, block: () -> Unit) -> Unit = { _, block -> block() },
) {
    /** 可注入目录改名失败，验证已提交但未清理时不会允许后续索引写入。 */
    var retireRename: (File, File) -> Boolean = { from, to -> from.renameTo(to) }

    /** 每落一步盘叫一次（测试用）：在这里抓下目录的样子，就是那一刻被杀的现场；抛出就是那一步写不进去。 */
    var onStep: (String) -> Unit = {}

    /** 正在进行的事务目录：事务自己写索引时不算“未完成的事务”。 */
    private var active: File? = null

    /** 只换一个时用带 id 的名字（旧版也认得）。 */
    fun newStage(id: String? = null): File {
        require(id == null || BOOK_ID.matches(id)) { "事务 ID 无效" }
        return File(root, if (id != null) ".refresh-$id-${UUID.randomUUID()}" else "$RESTORE${UUID.randomUUID()}")
    }

    private fun isSwap(name: String) = REFRESH.matches(name) || name.startsWith(RESTORE)

    private fun stages(): List<File> = root.listFiles().orEmpty().filter { it.isDirectory && (isSwap(it.name) || legacy?.owns(it.name) == true) }

    /** 有没有任何事务目录（清理无主的书目录前要问）。 */
    fun hasStages(): Boolean = stages().isNotEmpty()

    /** 已经开始换（[swap] 写过标记，或旧版的 previous 还在）的不能删，留给恢复；没开始的临时副本可以清掉。 */
    fun discardUnstarted(staging: File) {
        if (!File(staging, PREPARED).isFile && !File(staging, PREVIOUS).exists()) staging.deleteRecursively()
    }

    /**
     * 把 [next] 里的新内容（id → 备好的目录或文件，同一分区）整组换到 [root] 下，再由 [finish] 写新索引。
     * [finish] 返回之前任何一步出错都整组退回并抛出；退也退不回来时现场留在盘上，之后写之前、下次启动再试。
     */
    fun <T> swap(staging: File, next: Map<String, File>, finish: () -> T): T {
        val ids = next.keys.toList()
        var result: Result<T>? = null
        active = staging
        try {
            // 换上之后旧副本就要删了：新内容先真正落盘，断电也不会只剩一堆空文件。
            next.values.forEach(::sync)
            guard(ids) {
                try {
                    prepare(staging, ids)
                    val previous = File(staging, PREVIOUS)
                    for ((id, fresh) in next) {
                        val current = File(root, id)
                        if (current.exists()) {
                            check(previous.isDirectory || previous.mkdirs()) { "无法准备事务目录" }
                            check(current.renameTo(File(previous, id))) { "无法保存旧文件：$id" }
                            onStep("moved-old:$id")
                        }
                        check(fresh.renameTo(current)) { "无法换上新文件：$id" }
                        onStep("installed:$id")
                    }
                    val value = finish()
                    onStep("indexed")
                    commit(staging)
                    result = Result.success(value)
                } catch (error: Throwable) {
                    if (File(staging, PREPARED).isFile && !File(staging, COMMITTED).isFile) {
                        try {
                            rollback(staging)
                        } catch (rollbackError: Throwable) {
                            error.addSuppressed(rollbackError)
                        }
                    }
                    throw error
                }
            }
        } finally {
            active = null
        }
        return result!!.getOrThrow()
    }

    private fun prepare(staging: File, ids: List<String>) {
        requireNoneUnfinished()
        clearCommitted()
        require(ids.isNotEmpty() && ids.size == ids.distinct().size && ids.all(idPattern::matches)) { "事务 ID 无效" }
        check(staging.isDirectory || staging.mkdirs()) { "无法准备事务目录" }
        val before = catalog.snapshot()
        val known = catalog.ids(before)
        write(staging, INDEX_BEFORE, before)
        write(staging, IDS, JSONArray(ids).toString().toByteArray())
        write(staging, PREPARED, byteArrayOf(1))
        // 不在索引里的同名目录（删到一半被杀留下的）不让整个事务失败：挪进 discard，随事务一起清掉。
        // 旧索引不认识它，回滚时也不会把它放回来。
        ids.filter { it !in known && File(root, it).exists() }.forEach { discard(staging, it) }
    }

    private fun write(staging: File, name: String, bytes: ByteArray) {
        check(DurableFiles.write(File(staging, name), bytes)) { "无法记录事务（$name）" }
        onStep(name)
    }

    private fun discard(staging: File, id: String) {
        val discard = File(staging, "discard")
        check(discard.isDirectory || discard.mkdirs()) { "无法准备事务回滚目录" }
        check(File(root, id).renameTo(File(discard, "$id-${UUID.randomUUID()}"))) { "无法挪开未提交的文件：$id" }
        onStep("discarded:$id")
    }

    private fun commit(staging: File) {
        write(staging, INDEX_AFTER, catalog.snapshot())
        write(staging, COMMITTED, byteArrayOf(1))
        retire(staging)
    }

    private fun idsOf(staging: File): List<String> {
        val array = JSONArray(File(staging, IDS).readText())
        val ids = (0 until array.length()).map { array.getString(it) }
        require(ids.isNotEmpty() && ids.size == ids.distinct().size && ids.all(idPattern::matches)) { "事务记录损坏" }
        return ids
    }

    /**
     * 把没提交的整组退回原样。旧的用改名放回（同一分区，不需要再占一份空间）；
     * 回滚自己再次被杀时可以重来：已放回的不在 previous 里了，按“索引里有、东西在”通过。
     */
    private fun rollback(staging: File, deleteNow: Boolean = true) {
        val before = File(staging, INDEX_BEFORE).readBytes()
        val oldIds = catalog.ids(before)
        val previous = File(staging, PREVIOUS)
        idsOf(staging).forEach { id ->
            val current = File(root, id)
            val old = File(previous, id)
            if (old.exists()) {
                if (current.exists()) discard(staging, id)
                check(old.renameTo(current)) { "无法还原：$id" }
                onStep("restored:$id")
            } else if (id !in oldIds) {
                // 这次新加的也要撤掉；旧索引并不认识它。
                if (current.exists()) discard(staging, id)
            } else {
                check(current.exists()) { "原来的文件失踪：$id" }
            }
        }
        if (!catalog.isCurrent(before)) {
            catalog.restore(before)
            check(catalog.isCurrent(before)) { "索引回读不一致" }
        }
        write(staging, ROLLED_BACK, byteArrayOf(1))
        retire(staging, deleteNow)
    }

    /**
     * 先改掉目录名再删。[deleteNow] 为 false 时只改名，留给后台清（启动恢复在主线程上，旧副本可能很大）。
     */
    private fun retire(staging: File, deleteNow: Boolean = true): Boolean {
        if (!staging.exists()) return true
        val retired = File(root, "$CLEANUP${UUID.randomUUID()}")
        if (!retireRename(staging, retired)) return false
        onStep("retired")
        if (deleteNow) retired.deleteRecursively()
        return true
    }

    private fun committed(staging: File): Boolean {
        val after = File(staging, INDEX_AFTER)
        return File(staging, COMMITTED).isFile && after.isFile && catalog.isCurrent(after.readBytes()) &&
            idsOf(staging).all { File(root, it).exists() }
    }

    /** 提交后旧副本还没退役的，先清理完：不能让后续合法的写入改掉 index-after 对得上的那份索引。 */
    fun clearCommitted() {
        stages().filter { isSwap(it.name) && File(it, COMMITTED).isFile }.forEach { staging ->
            check(committed(staging)) { "上次的${what}操作尚未确认，已停止后续写入" }
            check(retire(staging)) { "上次的${what}操作已提交，但旧副本清理失败，已停止后续写入" }
        }
    }

    /**
     * 事务失败、回滚也失败（多半是存储空间满了）时，文件和索引可能新旧混杂，暂存目录留在盘上。
     * 这时继续写，下次启动会按旧索引快照整组回滚，把期间的进度、新导入的书一起冲掉。
     * 所以写之前先重试回滚（用户可能已经清出了空间），仍不成功就拒绝写入。
     */
    fun requireNoneUnfinished() {
        stages().forEach { staging ->
            if (staging == active) return@forEach
            val old = legacy?.takeIf { it.owns(staging.name) }
            val unfinished = old?.unfinished(staging)
                ?: (File(staging, PREPARED).isFile && !File(staging, COMMITTED).isFile && !File(staging, ROLLED_BACK).isFile)
            if (!unfinished) return@forEach
            try {
                if (old != null) {
                    guard(old.ids(staging.name)) { old.settle(staging) }
                    retire(staging)
                } else {
                    guard(idsOf(staging)) { rollback(staging) }
                }
            } catch (error: Exception) {
                throw IllegalStateException("上次的${what}操作失败后没能撤销，已停止写入$what；请清理存储空间后重启应用", error)
            }
        }
    }

    /**
     * 进程死亡后按标记决定整组提交还是整组退回，每个事务各自处理，一个出错不耽误别的。
     * 只做改名和小文件写入，整目录的删除留给后台。返回第一个没能恢复的错误。
     */
    fun recover(): Throwable? {
        var failure: Throwable? = null
        stages().forEach { staging -> runCatching { recover(staging) }.onFailure { if (failure == null) failure = it } }
        return failure
    }

    private fun recover(staging: File) {
        val old = legacy?.takeIf { it.owns(staging.name) }
        when {
            old != null -> {
                old.settle(staging)
                retire(staging, deleteNow = false)
            }
            File(staging, ROLLED_BACK).isFile -> retire(staging, deleteNow = false)
            File(staging, PREPARED).isFile ->
                if (committed(staging)) check(retire(staging, deleteNow = false)) { "已提交的${what}操作清理失败，已停止后续写入" }
                else rollback(staging, deleteNow = false)
            else -> recoverUnjournaled(staging)
        }
    }

    /** 很早的版本换目录时不记日志：仅在正式目录失踪时找回 previous，不猜测目录内容。 */
    private fun recoverUnjournaled(staging: File) {
        val previous = File(staging, PREVIOUS)
        val single = REFRESH.matchEntire(staging.name)?.groupValues?.get(1)
        if (single != null) {
            val current = File(root, single)
            // 只换一本时 previous 本身就是那本书的目录。
            if (previous.isDirectory && !current.exists()) previous.renameTo(current)
        } else {
            previous.listFiles().orEmpty().forEach { old ->
                if (old.isDirectory && idPattern.matches(old.name) && !File(root, old.name).exists()) old.renameTo(File(root, old.name))
            }
        }
        // 还没放回去的（原处已有目录）留着，不删唯一可能的旧副本；放回了就清掉整个临时目录。
        if (previous.list().isNullOrEmpty() && !retire(staging, deleteNow = false)) staging.deleteRecursively()
    }

    /** 退役了、等着后台删的目录。 */
    fun retired(): List<File> = root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith(CLEANUP) }

    /** 改成退役的名字，返回新位置；改不了返回空。 */
    fun retireLoose(dir: File): File? = File(root, "$CLEANUP${UUID.randomUUID()}").takeIf { dir.renameTo(it) }

    private fun sync(target: File) {
        val files = if (target.isDirectory) target.listFiles().orEmpty().filter { it.isFile && it.name != BookContentStore.CACHE } else listOf(target)
        files.forEach { file -> FileOutputStream(file, true).use { it.fd.sync() } }
    }

    companion object {
        const val INDEX_BEFORE = "index-before.json"
        const val INDEX_AFTER = "index-after.json"
        const val IDS = "ids.json"
        const val PREPARED = "prepared-swap"
        const val COMMITTED = "committed-swap"
        const val ROLLED_BACK = "rolled-back-swap"
        const val PREVIOUS = "previous"
        const val CLEANUP = ".swap-cleanup-"
        private const val RESTORE = ".restore-"
        private val REFRESH = Regex("""\.refresh-([A-Za-z0-9-]{1,64})-[0-9a-fA-F-]{36}""")
        val BOOK_ID = Regex("""[A-Za-z0-9-]{1,64}""")
    }
}

/**
 * 以前改净化与分章规则用的另一套布局：`.rules-<id>-<uuid>/` 里 `next`、`previous` 直接是书目录，标记叫 `committed`、`rolled-back`，
 * 回滚时新目录先挪成 `abandoned`。现在改规则走 [StagedSwaps]，这里只负责把旧版留下的收完：
 * 没提交的恢复旧目录和旧索引；已提交的保留新的，新目录却失踪了就救回旧副本。
 */
internal class LegacyRulesStages(private val root: File, private val catalog: SwapCatalog) : LegacyStages {
    private fun bookId(name: String): String? = STAGE.matchEntire(name)?.groupValues?.get(1)

    override fun owns(name: String): Boolean = bookId(name) != null

    override fun ids(name: String): List<String> = listOfNotNull(bookId(name))

    override fun unfinished(staging: File): Boolean = !File(staging, "committed").isFile && !File(staging, "rolled-back").isFile &&
        (File(staging, "previous").exists() || File(staging, "abandoned").exists())

    override fun settle(staging: File) {
        val dir = File(root, bookId(staging.name)!!)
        if (File(staging, "committed").isFile && dir.isDirectory || File(staging, "rolled-back").isFile) return
        val previous = File(staging, "previous")
        val abandoned = File(staging, "abandoned")
        val changed = previous.isDirectory || abandoned.isDirectory
        if (previous.isDirectory) {
            if (dir.exists()) check(!abandoned.exists() && dir.renameTo(abandoned)) { "无法暂存未提交的规则目录：${dir.name}" }
            check(previous.renameTo(dir)) { "无法还原旧书籍文件：${dir.name}" }
        } else {
            check(dir.isDirectory) { "规则事务的旧书籍目录失踪：${dir.name}" }
        }
        val snapshot = File(staging, "index-before.json")
        if (changed && snapshot.isFile) {
            val bytes = snapshot.readBytes()
            // 只要还是一份完整的索引就写回：旧版那时不要求每条记录都读得出。
            JSONArray(bytes.toString(Charsets.UTF_8))
            if (!catalog.isCurrent(bytes)) catalog.restore(bytes)
        }
        // 记下已回滚：清理事务目录失败时，之后不能再拿旧索引快照覆盖期间写下的新索引。
        check(DurableFiles.write(File(staging, "rolled-back"), byteArrayOf(1))) { "无法完成文本规则回滚" }
    }

    private companion object {
        val STAGE = Regex("""\.rules-([A-Za-z0-9-]{1,64})-([0-9a-fA-F-]{36})""")
    }
}
