package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ShelfPrefs
import com.xycs.lingyuereader.data.ShelfSort
import com.xycs.lingyuereader.remote.web.WebClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.Collator
import java.util.Locale

/** 书架上一本书变了，别处（阅读页、听书、搜索、返回栈）要跟着做的事；由 [AppViewModel] 接上。 */
interface BookChanges {
    /** 正文变了（刷新、改分章规则、从备份恢复）。 */
    fun contentChanged(id: String)

    /** 就要移除了：正在后台打开的、它的 AI 任务先停下。 */
    fun removing(id: String)

    /** 已经从书架上移除。 */
    fun removed(id: String)
}

/** 书架：有哪些书、怎么排怎么找、分组，以及改名、刷新、移除一本书。 */
class ShelfModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val library: Library,
    private val store: Prefs,
    private val registry: TaskRegistry,
    private val writes: WriteQueue,
    private val changes: BookChanges,
    private val message: (String?) -> Unit,
) {
    private val _books = MutableStateFlow<List<BookEntry>>(emptyList())
    val books: StateFlow<List<BookEntry>> = _books.asStateFlow()
    /** 读书架的几次排队进行，见 [load]。 */
    private val loading = Mutex()

    private val _prefs = MutableStateFlow(store.shelf())
    val prefs: StateFlow<ShelfPrefs> = _prefs.asStateFlow()

    /** 书架上实际显示的书：按分组筛选、按所选方式排序。 */
    val visible: StateFlow<List<BookEntry>> = combine(_books, _prefs) { all, p ->
        val books = when (p.group) {
            null -> all
            ShelfPrefs.UNGROUPED -> all.filter { it.groups.isEmpty() }
            else -> all.filter { p.group in it.groups }
        }
        when (p.sort) {
            ShelfSort.RECENT -> books.sortedByDescending { maxOf(it.openedAt, it.addedAt) }
            ShelfSort.ADDED -> books.sortedByDescending { it.addedAt }
            ShelfSort.TITLE -> {
                val collator = Collator.getInstance(Locale.CHINA)
                books.sortedWith { a, b -> collator.compare(a.title, b.title) }
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** 所有分组：按设定的顺序，书上有、顺序里没有的接在后面。 */
    val groups: StateFlow<List<String>> = combine(_books, _prefs) { books, p ->
        (p.groups + books.flatMap { it.groups }).distinct()
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _loaded = MutableStateFlow(false)
    /** 启动后头一次读书架读完了（读不出来也算）。 */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** 启动时读一次书架，读好了 [loaded] 才为真。 */
    suspend fun start() {
        // 旧版的进度在书架索引里：读书架前一次性转成每本书一个进度文件（幂等，旧字段留着）。
        // 转不了（书架只读、写不进去）也照常读书架：读的时候新文件没有就用旧字段。
        withContext(io) { runCatching { library.migrateProgress() } }
        load()
        // 启动时没撤销完的书架事务：书架降为只读，告诉读者。
        library.startupProblem?.let { message(it) }
        // 上次没收拾完的临时目录、无主的书目录，在后台清理。
        scope.launch(io) { runCatching { library.cleanUpLeftovers() } }
        _loaded.value = true
    }

    /**
     * 重新读书架。索引整份损坏时书架保持原样并提示（[Library] 已停止写入、保留原文件）；
     * 个别条目读不出时照常显示其余的书，同样提示。读失败不往外抛，免得在协程里让应用崩溃。
     * 读和写回 [_books] 一起排队（[loading]）：几次同时读时，先读完旧索引、却晚回到主线程的那次
     * （比如启动时的这次赶上了“用灵阅打开”的导入）不能把刚导入后读到的书架盖回去，
     * 否则书架上没了这本书，阅读页也找不到它、一直转圈。
     */
    suspend fun load() {
        try {
            loading.withLock {
                val (shelf, damaged) = withContext(io) { library.list() to library.damagedEntries() }
                _books.value = shelf
                if (damaged > 0) message("书架索引里有 $damaged 本书的记录读不出，已暂停改动书架，原文件已保留")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message(error.message ?: "书架读取失败；原文件已保留")
        }
    }

    /** 只改内存里的这一本（写盘另有人管）：阅读进度、阅读时长。 */
    fun change(id: String, change: (BookEntry) -> BookEntry) {
        _books.update { list -> list.map { if (it.id == id) change(it) else it } }
    }

    /** [list] 里书名或作者含有 [word] 的。 */
    fun matching(list: List<BookEntry>, word: String): List<BookEntry> = word.trim().let { w ->
        if (w.isEmpty()) emptyList() else list.filter { it.title.contains(w, ignoreCase = true) || it.author?.contains(w, ignoreCase = true) == true }
    }

    fun updatePrefs(transform: (ShelfPrefs) -> ShelfPrefs) {
        _prefs.update(transform)
        store.saveShelf(_prefs.value)
    }

    /** 从备份恢复以后重读排序、分组这些设置（书另由 [load] 读）。 */
    fun reloadPrefs() {
        _prefs.value = store.shelf()
    }

    fun bookFile(id: String, name: String): File = library.bookFile(id, name)

    // ---------- 分组 ----------

    fun selectGroup(group: String?) = updatePrefs { it.copy(group = group) }

    fun setGroups(entry: BookEntry, groups: List<String>) {
        val clean = groups.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        updatePrefs { p -> p.copy(groups = (p.groups + clean).distinct()) }
        change(entry.id) { it.copy(groups = clean) }
        writes.later("保存分组") { library.setGroups(entry.id, clean) }
    }

    /** 分组改名；[to] 为空即删除分组（书不删）。 */
    fun renameGroup(from: String, to: String?) {
        val target = to?.trim()?.takeIf { it.isNotEmpty() }
        updatePrefs { p ->
            p.copy(
                groups = p.groups.flatMap { if (it == from) listOfNotNull(target) else listOf(it) }.distinct(),
                group = if (p.group == from) target else p.group,
            )
        }
        _books.update { list ->
            list.map { e -> if (from !in e.groups) e else e.copy(groups = e.groups.flatMap { g -> if (g == from) listOfNotNull(target) else listOf(g) }.distinct()) }
        }
        writes.later("修改分组") { library.renameGroup(from, target) }
    }

    // ---------- 一本书 ----------

    /** 读者打开了这本：新章节的记号去掉。 */
    fun seen(id: String) {
        if (_books.value.none { it.id == id && it.fresh > 0 }) return
        change(id) { it.copy(fresh = 0) }
        writes.later("保存书架") { library.seen(id) }
    }

    /** 检查新章节时带不带上这本。 */
    fun setFollow(id: String, follow: Boolean) {
        change(id) { it.copy(follow = follow, fresh = if (follow) it.fresh else 0) }
        writes.later("保存书架") { library.setFollow(id, follow) }
    }

    /** [updated]：换上了新内容时怎么说。 */
    fun refresh(entry: BookEntry, updated: String? = null): Job? =
        registry.launch(scope, TaskKind.REFRESH, entry.title) {
            val result = withContext(io) { runCatching { library.refresh(entry) } }
            load()
            if (result.getOrNull()?.changed?.let { it > 0 } == true) changes.contentChanged(entry.id)
            message(result.fold(
                onSuccess = {
                    when {
                        it.failed > 0 && entry.sources.any { s -> s.uri?.let { u -> u.startsWith("http") || u.startsWith("${WebClient.SCHEME}://") } == true } -> "有 ${it.failed} 份文件没能从书源重新下载（网络不通，或文件已移走）"
                        it.failed > 0 -> "有 ${it.failed} 份文件无法从原位置读取（授权可能已失效），请重新导入"
                        it.changed == 0 -> "已是最新"
                        else -> updated ?: "已更新 ${it.changed} 份文件"
                    }
                },
                onFailure = { "刷新失败：${it.message}" },
            ))
        }

    fun rename(entry: BookEntry, title: String) {
        if (title.isBlank()) return
        scope.launch {
            withContext(io) { runCatching { library.rename(entry.id, title.trim()) } }
                .onFailure { message("改名失败：${it.message ?: "写入出错"}") }
            load()
        }
    }

    fun remove(entry: BookEntry) {
        scope.launch {
            changes.removing(entry.id)
            val removed = withContext(io) { runCatching { library.remove(entry.id) } }
            removed.onFailure { message("移除失败：${it.message ?: "写入出错"}") }
            if (removed.isSuccess) changes.removed(entry.id)
            load()
        }
    }
}
