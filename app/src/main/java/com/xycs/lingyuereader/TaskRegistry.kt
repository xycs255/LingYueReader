package com.xycs.lingyuereader

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * 后台任务的种类。[label] 接在“正在”后面说给读者听。
 *
 * 谁挡谁（[blockedBy]）：
 * - 导入书：有任何一件动书架、动文件的（[busy]）就不开，不能两边一起写；
 * - 书源下载：同上，再加上一次只下一本；
 * - 生成预览：同一部作品一次一件（见 [Task.key]），别的作品可以同时；
 * - 边看边取的书取目录：一次一本，又点了别的就停下手上这本；
 * - 下载、导入模型，下载词典：离线语音、本机 AI、词典各自一次一件。取消了、正在停的不挡新的，新的等它真的停下再开始（它可能还在写同一个文件）；
 * - 检查新章节：一次一件，不算忙，边查边能看书；
 * - 自动备份：一次一件，悄悄做，不算忙；
 * - 其余的（刷新、整理、备份、恢复、导出……）不挑，可以同时。
 */
enum class TaskKind(
    val label: String,
    /** 算不算“忙”：界面上有进度条、“+”点不了，导入和书源下载要等它。 */
    val busy: Boolean = true,
    /** 读者能取消（[TaskRegistry.cancel]）。 */
    val cancellable: Boolean = false,
    /** 取消了还没停下时，新的一件排在后面等，而不是不让开。 */
    val queuesAfterCancel: Boolean = false,
) {
    IMPORT("导入书", cancellable = true),
    REFRESH("刷新"),
    BOOK_RULES("重新整理"),
    GLOBAL_RULES("保存净化规则"),
    OPEN_FILE("打开文件"),
    DICTIONARIES("导入词典"),
    BACKUP("备份"),
    RESTORE("从备份恢复"),
    EXPORT_WORK("导出作品"),
    EXPORT_PACK("导出设定包"),
    PREVIEW("生成预览"),
    DOWNLOAD("从书源下载", busy = false, cancellable = true),
    OPEN_WEB("取目录", busy = false, cancellable = true, queuesAfterCancel = true),
    NEW_CHAPTERS("检查新章节", busy = false, cancellable = true, queuesAfterCancel = true),
    AUTO_BACKUP("自动备份", busy = false),
    VOICE_MODEL("安装离线语音", busy = false, cancellable = true, queuesAfterCancel = true),
    DEVICE_MODEL("安装本机模型", busy = false, cancellable = true, queuesAfterCancel = true),
    DICT_PACK("下载词典", busy = false, cancellable = true, queuesAfterCancel = true);

    /** [other] 正在做的时候不能开这一种（[key] 是这一件的）。 */
    fun blockedBy(other: Task, key: String): Boolean = when (this) {
        IMPORT -> other.kind.busy
        DOWNLOAD -> other.kind.busy || other.kind == DOWNLOAD
        PREVIEW -> other.kind == PREVIEW && other.key == key
        AUTO_BACKUP -> other.kind == AUTO_BACKUP
        OPEN_WEB, NEW_CHAPTERS, VOICE_MODEL, DEVICE_MODEL, DICT_PACK -> other.kind == this && !other.stopping
        else -> false
    }
}

/**
 * 正在做的一件。[name] 是给人看的（书名、模型名），[key] 认是哪一件（文件地址、作品 id）。
 * [progress] 是做了几成，说不出来为空；[stopping] 是取消了、还在收尾。
 */
data class Task(
    val id: Long,
    val kind: TaskKind,
    val name: String = "",
    val key: String = "",
    val progress: Float? = null,
    val stopping: Boolean = false,
)

/**
 * 后台任务的登记表：在忙什么、能不能再开一件、取消，都看这里。
 *
 * 用 [launch] 开的任务，做完、出错、取消（连还没开始就取消）都会自己注销，不会卡在“忙”。
 */
class TaskRegistry {
    private class Running(var task: Task, var job: Job? = null)

    private val running = mutableListOf<Running>()
    private val views = mutableListOf<() -> Unit>()
    private var lastId = 0L

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    /** 正在做的，先开的在前。 */
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    /** 有没有算“忙”的（见 [TaskKind.busy]）。 */
    val busy: StateFlow<Boolean> = view { list -> list.any { it.kind.busy } }

    /** 从登记表里算出来的一样状态，和 [tasks] 同时变（不隔一拍）。 */
    fun <T> view(pick: (List<Task>) -> T): StateFlow<T> = synchronized(this) {
        val state = MutableStateFlow(pick(_tasks.value))
        views += { state.value = pick(_tasks.value) }
        state.asStateFlow()
    }

    private fun publish() {
        _tasks.value = running.map { it.task }
        views.forEach { it() }
    }

    /** 挡着、不让现在开 [kind] 的那一件；能开就是空。 */
    fun blocker(kind: TaskKind, key: String = ""): Task? = _tasks.value.firstOrNull { kind.blockedBy(it, key) }

    /** 正在做的任务里用的：报进度，问自己还是不是最新的一件。 */
    inner class Handle internal constructor(private val id: Long, private val kind: TaskKind) {
        fun progress(fraction: Float) = synchronized(this@TaskRegistry) {
            val r = running.firstOrNull { it.task.id == id } ?: return@synchronized
            r.task = r.task.copy(progress = fraction.coerceIn(0f, 1f))
            publish()
        }

        /** 取消以后又开了一件同一种的：为假，收尾时不要去改那一件的进度、结果。 */
        val current: Boolean get() = synchronized(this@TaskRegistry) { latest[kind] == id }
    }

    /** 每一种最后开的是哪一件。 */
    private val latest = mutableMapOf<TaskKind, Long>()

    /** 登记一件、马上开始做；有别的挡着就不开，返回空（是谁见 [blocker]）。 */
    fun launch(scope: CoroutineScope, kind: TaskKind, name: String = "", key: String = "", work: suspend Handle.() -> Unit): Job? {
        val mine: Running
        val before: List<Job>
        synchronized(this) {
            if (blocker(kind, key) != null) return null
            before = if (kind.queuesAfterCancel) running.filter { it.task.kind == kind }.mapNotNull { it.job } else emptyList()
            mine = Running(Task(++lastId, kind, name, key))
            latest[kind] = mine.task.id
            running += mine
            publish()
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            before.joinAll()
            Handle(mine.task.id, kind).work()
        }
        synchronized(this) { mine.job = job }
        // 注销放在这里不放在 finally 里：还没开始就取消的任务，里面的 finally 一次都不会走到。
        job.invokeOnCompletion {
            synchronized(this) {
                running -= mine
                publish()
            }
        }
        job.start()
        return job
    }

    /** 取消正在做的这一种。登记留到它真的停下（可能还要收拾写到一半的文件）。 */
    fun cancel(kind: TaskKind) {
        if (!kind.cancellable) return
        val jobs = synchronized(this) {
            running.filter { it.task.kind == kind }.also { list ->
                list.forEach { it.task = it.task.copy(stopping = true) }
                if (list.isNotEmpty()) publish()
            }.mapNotNull { it.job }
        }
        jobs.forEach { it.cancel() }
    }
}
