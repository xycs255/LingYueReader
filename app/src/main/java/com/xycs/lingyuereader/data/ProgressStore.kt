package com.xycs.lingyuereader.data

import org.json.JSONObject

/** 存下的一次进度和存的时间（[AppClock.stamp]，和书架条目的 openedAt 同一把尺子）。 */
data class SavedProgress(val progress: ReadingProgress, val at: Long)

/**
 * 每本书一份的阅读进度文件 `books/<id>/progress.json`。只记排版无关的位置：
 *
 * ```json
 * {"format":1,"chapter":3,"chapterTitle":"第三章 夜渡","para":5,"char":12,
 *  "anchorText":"……","anchorOffset":24,"at":1765000000000}
 * ```
 *
 * - `chapter` 章序；`chapterTitle` 章名，书里的章没有别的 id，章序对不上时按章名找；
 * - `para` 章内第几块（0 起；-1 是章名那一行）；
 * - `char` 块内第几个字（原文坐标，不含排版缩进）；
 * - `anchorText` / `anchorOffset` 位置附近的一小段原文和位置在其中的下标，重新分章、改净化规则后靠它找回来。
 *
 * 不记像素、页码：换字号、换翻页方式都从这几样重新排出来。
 */
internal object ProgressFile {
    const val NAME = "progress.json"
    const val FORMAT = 1

    /**
     * 新格式记得下的进度。只有像素偏移、没有锚点的旧进度（很旧的版本留下、还没在新版里打开过）记不下：
     * 它们留在书架索引的旧字段里，打开那本书、按排版换成字位置后再存成新格式。
     */
    fun storable(progress: ReadingProgress): Boolean = progress.anchor.text.isNotEmpty() || progress.itemOffset == 0

    fun encode(saved: SavedProgress): ByteArray {
        val p = saved.progress
        return JSONObject()
            .put("format", FORMAT)
            .put("chapter", p.chapterIndex)
            .put("chapterTitle", p.chapterTitle)
            .put("para", p.itemIndex - 1)
            .put("char", p.charOffset)
            .put("anchorText", p.anchor.text)
            .put("anchorOffset", p.anchor.offset)
            .put("at", saved.at)
            .toString()
            .toByteArray()
    }

    /** 读不出（不是 JSON、缺字段、类型或范围不对）时抛出。 */
    fun decode(text: String): SavedProgress {
        val o = JSONObject(text)
        fun int(key: String): Int {
            val v = o.opt(key)
            require((v is Int || v is Long) && (v as Number).toLong() in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "进度字段 $key 类型错误" }
            return v.toInt()
        }
        fun long(key: String): Long {
            val v = o.opt(key)
            require(v is Int || v is Long) { "进度字段 $key 类型错误" }
            return (v as Number).toLong()
        }
        fun string(key: String): String = o.opt(key).let { require(it is String) { "进度字段 $key 类型错误" }; it as String }
        require(int("format") >= 1) { "进度格式号无效" }
        val chapter = int("chapter")
        val para = int("para")
        val char = int("char")
        val anchorText = string("anchorText")
        val anchorOffset = int("anchorOffset")
        require(chapter >= 0 && para >= -1 && char >= 0 && anchorOffset in 0..anchorText.length) { "进度位置损坏" }
        return SavedProgress(
            ReadingProgress(chapter, string("chapterTitle"), para + 1, 0, char, TextAnchor(anchorText, anchorOffset)),
            long("at"),
        )
    }

    /**
     * 新文件和书架索引里的旧字段选哪个：新文件优先；只有旧字段比新文件晚（装回旧版本又读过，旧版只会写旧字段）时用旧字段。
     * 新文件读不出（[saved] 为空）时退回旧字段。
     */
    fun choose(entry: BookEntry, saved: SavedProgress?): BookEntry {
        if (saved == null) return entry
        if (entry.progress != null && entry.openedAt > saved.at) return entry
        return entry.copy(progress = saved.progress, openedAt = maxOf(entry.openedAt, saved.at))
    }
}

/**
 * 进度的写盘队列：翻页时进度一直在变，不必每次都写。每本书只留最新的一份，
 * 离上次写盘不到 [interval] 就等到那时一起写（第一次马上写），进程被杀最多丢最后这一小段。
 * 离开阅读页、进后台时 [flush] 马上写。
 *
 * 写盘一次只有一处在写（[writeLock]），写之前才取这本书最新的一份，所以晚到的旧值盖不掉新值。
 * 写不进去时进度留在队列里（读书架时照样读得到，见 [pending]），隔一会儿重试，不丢。
 *
 * 锁的次序：[writeLock] → [write] 里要拿的锁（书架的锁）→ [lock]；[lock] 里不拿别的锁。
 */
internal class ProgressQueue(
    /** 写一份进度；写之前用 [isCurrent] 确认它还是这本书最新的一份（中途被删、被恢复替换掉的不写）。 */
    private val write: (String, SavedProgress) -> Unit,
    /** 过 [Long] 毫秒在后台调一次（生产里是应用级协程）。 */
    private val schedule: (Long, () -> Unit) -> Unit,
    private val now: () -> Long,
    private val interval: Long,
    /** 后台那次写盘的结果：成功为空，失败是错误。 */
    private val report: (Throwable?) -> Unit = {},
) {
    private val lock = Any()
    private val writeLock = Any()
    private val pending = LinkedHashMap<String, SavedProgress>()
    private var scheduled = false
    private var lastDrain = Long.MIN_VALUE

    /** 记下最新进度，按节流排一次写盘。 */
    fun offer(id: String, saved: SavedProgress) {
        val delay = synchronized(lock) {
            pending[id] = saved
            if (scheduled) return
            scheduled = true
            if (lastDrain == Long.MIN_VALUE) 0L else (lastDrain + interval - now()).coerceIn(0L, interval)
        }
        schedule(delay, ::drain)
    }

    /** 还没写下去的那一份。 */
    fun pending(id: String): SavedProgress? = synchronized(lock) { pending[id] }

    fun isCurrent(id: String, saved: SavedProgress): Boolean = synchronized(lock) { pending[id] === saved }

    /** 不再写这本书排着的进度（书删了、从备份恢复换掉了）。 */
    fun drop(ids: Collection<String>) = synchronized(lock) { ids.forEach { pending.remove(it) } }

    /** 记下 [saved] 并马上写（[id] 只写这一本）；写不进去时抛出，进度留在队列里稍后重试。 */
    fun put(id: String, saved: SavedProgress) {
        synchronized(lock) { pending[id] = saved }
        flush(id)
    }

    /**
     * 在 [writeLock] 里取这本书现在的那份（排着的，否则 [current]），换成 [transform] 的结果马上写。
     * 期间别处存的进度排在它后面，不会被它盖掉，也不会盖掉它。
     */
    fun update(id: String, current: () -> SavedProgress?, transform: (SavedProgress) -> SavedProgress?) {
        synchronized(writeLock) {
            val now = pending(id) ?: current() ?: return
            val next = transform(now) ?: return
            synchronized(lock) { pending[id] = next }
            flushLocked(id)
        }
    }

    /** 马上写 [id]（为空时全部）。 */
    fun flush(id: String? = null) {
        synchronized(writeLock) { flushLocked(id) }
    }

    private fun flushLocked(id: String?) {
        val batch = synchronized(lock) {
            if (id == null) pending.entries.map { it.key to it.value } else listOfNotNull(pending[id]?.let { id to it })
        }
        var failure: Throwable? = null
        for ((key, saved) in batch) {
            try {
                write(key, saved)
                synchronized(lock) { if (pending[key] === saved) pending.remove(key) }
            } catch (error: Exception) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let {
            retryLater()
            throw it
        }
    }

    private fun drain() {
        val any = synchronized(lock) {
            scheduled = false
            lastDrain = now()
            pending.isNotEmpty()
        }
        if (!any) return
        try {
            flush()
            report(null)
        } catch (error: Exception) {
            report(error)
        }
    }

    /** 写失败后隔一会儿再试；磁盘一直写不进去时也不会每秒刷一遍。 */
    private fun retryLater() {
        synchronized(lock) {
            if (scheduled || pending.isEmpty()) return
            scheduled = true
        }
        schedule(interval * RETRY_FACTOR, ::drain)
    }

    private companion object {
        const val RETRY_FACTOR = 5
    }
}
