package com.xycs.lingyuereader.data

import java.io.File

/**
 * 书架上各书的阅读进度：每本书一个 `progress.json`（[ProgressFile]）、合并写的队列（[ProgressQueue]），
 * 以及旧版写在索引条目里的旧字段。
 *
 * 锁的次序和队列里说的一样：队列的写锁 → [lock]（书架的锁）→ 队列内部的锁。读盘上的进度要在 [lock] 里。
 */
internal class ShelfProgress(
    private val root: File,
    private val index: ShelfIndex,
    /** 书架的锁。 */
    private val lock: Any,
    /** 有没撤销完的事务时抛出：回滚会换掉书目录，这时写进去的进度会跟着被换走。 */
    private val requireWritable: () -> Unit,
    /** 只有像素偏移的旧进度新格式记不下，照旧写进索引的旧字段。 */
    private val writeLegacy: (String, SavedProgress) -> Unit,
    private val stamp: () -> Long,
    schedule: (Long, () -> Unit) -> Unit,
    report: (Throwable?) -> Unit,
) {
    private val queue = ProgressQueue(
        write = ::write,
        schedule = schedule,
        now = { System.nanoTime() / 1_000_000 },
        interval = COALESCE_MILLIS,
        report = report,
    )

    fun save(id: String, progress: ReadingProgress) = queue.put(id, SavedProgress(progress, stamp()))

    fun offer(id: String, progress: ReadingProgress) = queue.offer(id, SavedProgress(progress, stamp()))

    fun flush(id: String?) = queue.flush(id)

    fun update(id: String, transform: (ReadingProgress) -> ReadingProgress?) =
        queue.update(id, current = { synchronized(lock) { onDisk(id) } }) { saved ->
            transform(saved.progress)?.let { SavedProgress(it, stamp()) }
        }

    /** 不再写这些书排着的进度（书删了、从备份恢复换掉了）。 */
    fun drop(ids: Collection<String>) = queue.drop(ids)

    /** 书架条目带上现在的进度：还没写下去的那一份优先，再是新文件，读不出或没有时退回索引里的旧字段。 */
    fun applyTo(entry: BookEntry): BookEntry = ProgressFile.choose(entry, queue.pending(entry.id) ?: readFile(entry.id))

    /** 这本书现在的进度，排着没写的也算。 */
    fun current(id: String): SavedProgress? = queue.pending(id) ?: onDisk(id)

    private fun readFile(id: String): SavedProgress? {
        val file = File(File(root, id), ProgressFile.NAME)
        if (!file.exists()) return null
        return try {
            require(file.isFile) { "进度路径不是文件" }
            ProgressFile.decode(file.readText())
        } catch (_: Exception) {
            // 读坏了先另存一份，退回索引里的旧字段；下次存进度时覆盖掉坏文件。
            DurableFiles.keepDamaged(file)
            null
        }
    }

    /** 盘上这本书的进度（新文件和旧字段按 [ProgressFile.choose] 选），不含还排着没写的。 */
    private fun onDisk(id: String): SavedProgress? {
        val entry = index.read().first.firstOrNull { it.id == id } ?: return null
        val chosen = ProgressFile.choose(entry, readFile(id))
        return chosen.progress?.let { SavedProgress(it, chosen.openedAt) }
    }

    /** 由 [queue] 调用：拿着书架的锁写，不会和换书目录（刷新、改规则、恢复、删书）撞上。 */
    private fun write(id: String, saved: SavedProgress) {
        synchronized(lock) {
            // 排着的期间书被删了、被备份恢复换掉了：不再写。
            if (!queue.isCurrent(id, saved)) return
            requireWritable()
            val dir = File(root, id).takeIf { it.isDirectory } ?: return
            if (ProgressFile.storable(saved.progress)) {
                check(DurableFiles.write(File(dir, ProgressFile.NAME), ProgressFile.encode(saved))) { "无法保存阅读进度" }
            } else {
                writeLegacy(id, saved)
            }
        }
    }

    /** 见 [Library.migrateProgress]。 */
    fun migrate(ids: Set<String>?): Int = synchronized(lock) {
        requireWritable()
        var converted = 0
        for (entry in index.read().first) {
            if (ids != null && entry.id !in ids) continue
            val legacy = entry.progress ?: continue
            if (!ProgressFile.storable(legacy) || queue.pending(entry.id) != null) continue
            val dir = File(root, entry.id).takeIf { it.isDirectory } ?: continue
            val current = readFile(entry.id)
            if (current != null && current.at >= entry.openedAt) continue
            if (DurableFiles.write(File(dir, ProgressFile.NAME), ProgressFile.encode(SavedProgress(legacy, entry.openedAt)))) converted++
        }
        converted
    }

    private companion object {
        /** 翻页时进度最多攒这么久写一次盘：进程被杀最多丢这一段。 */
        const val COALESCE_MILLIS = 2_000L
    }
}
