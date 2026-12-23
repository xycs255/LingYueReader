package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.remote.Unreachable
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebOutline
import com.xycs.lingyuereader.remote.web.newChapters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 追更：看看书架上网页书源的书有没有新章节，有就接在末尾（整本取好的顺手把这几章取来），记下多了几章；原来的章节不动。
 * 读者点了才查，或者读者开了 [com.xycs.lingyuereader.data.ShelfPrefs.autoCheck]、打开书架时查；没有后台定时。
 * 正用着的书（在读、在听、AI 在读）不在眼前换掉，等用完再换。
 */
class UpdatesModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val library: Library,
    private val shelf: ShelfModel,
    private val registry: TaskRegistry,
    private val store: Prefs,
    private val source: (String) -> Catalog?,
    private val look: suspend (Catalog, String) -> WebOutline,
    /** 在书架上那本的末尾接上新的几章，见 [WebClient.append]。 */
    private val append: suspend (Catalog, WebOutline, List<WebOutline.Item>, File, File) -> WebClient.Taken,
    /** 正用着的书。 */
    private val inUse: StateFlow<Set<String>>,
    private val temp: File,
    private val now: () -> Long,
    private val contentChanged: (String) -> Unit,
    private val message: (String?) -> Unit,
    /** 离开一本书以后等多久再换：让切页动画走完。 */
    private val settle: Long = 600L,
) {
    /** 查过几本、共几本；[quiet] 是打开书架时自己查的，不在界面上占地方。 */
    data class Checking(val done: Int, val all: Int, val quiet: Boolean)

    private val _checking = MutableStateFlow<Checking?>(null)
    val checking: StateFlow<Checking?> = _checking.asStateFlow()

    /** 上次没查成的书和原因。 */
    private val _failed = MutableStateFlow<Map<String, String>>(emptyMap())
    val failed: StateFlow<Map<String, String>> = _failed.asStateFlow()

    /** 新目录取好了，等读者用完再换上的。 */
    private val waiting = HashMap<String, Job>()

    /** 接上去的章节里还有几章没有正文：没有别的问题时，一直说着这一句。 */
    private val gaps = HashMap<String, Int>()

    /** 上次检查是什么时候。还有书等着换时，存下来的是 0：没换上应用就关了，下次打开书架再查一回。 */
    private var checkedAt = store.checkedAt
        set(value) {
            field = value
            remember()
        }

    private fun remember() {
        store.checkedAt = if (waiting.isEmpty()) checkedAt else 0L
    }

    /** 读者点了“检查新章节”。 */
    fun check() {
        // 正自己悄悄查着：接着查，这回让读者看见。
        if (_checking.value != null) return _checking.update { it?.copy(quiet = false) }
        if (following().isEmpty()) return message("书架上没有要检查的书：在书籍详情里打开“检查新章节”")
        run(quiet = false)
    }

    /** 打开书架时：读者开了自动检查、离上次够久了才查。 */
    fun auto() {
        if (!shelf.prefs.value.autoCheck || !shelf.loaded.value || _checking.value != null) return
        if (now() - checkedAt in 0 until EVERY_MS || following().isEmpty()) return
        run(quiet = true)
    }

    /** 读者自己更新过、换过书源了：上次的原因不再算数。 */
    fun forget(id: String) {
        gaps -= id
        _failed.update { it - id }
    }

    /** 这回查成了：只剩“有几章没取到正文”还要说。 */
    private fun settled(id: String) = _failed.update { all ->
        gaps[id]?.let { all + (id to "新的有 $it 章没取到正文，过些时候点“从原文件刷新”") } ?: (all - id)
    }

    fun stop() = registry.cancel(TaskKind.NEW_CHAPTERS)

    /** 要查的书，刚读过的在前。 */
    private fun following(): List<BookEntry> = shelf.books.value.filter { it.follow && it.webUri != null }.sortedByDescending { it.openedAt }

    private fun run(quiet: Boolean) {
        val books = following()
        registry.launch(scope, TaskKind.NEW_CHAPTERS) {
            checkedAt = now()
            _checking.value = Checking(0, books.size, quiet)
            try {
                // 上次没换完应用就关了，剩下的不要。
                if (waiting.isEmpty()) withContext(io) { temp.deleteRecursively() }
                val turns = Semaphore(AT_ONCE)
                val found = coroutineScope {
                    books.map { book ->
                        async { turns.withPermit { one(book) }.also { _checking.update { c -> c?.copy(done = c.done + 1) } } }
                    }.awaitAll()
                }
                // 一本都连不上，多半是手机没有网：过一会儿再打开书架就再查一次，不用等上半天。
                val offline = found.none { it.fresh != null } && found.any { it.offline }
                if (offline) checkedAt = now() - EVERY_MS + AGAIN_MS
                tell(books, found, offline, quiet = _checking.value?.quiet ?: quiet)
            } finally {
                _checking.value = null
            }
        }
    }

    private fun tell(books: List<BookEntry>, found: List<Found>, offline: Boolean, quiet: Boolean) {
        val bad = found.count { it.fresh == null }
        val why = books.mapNotNull { _failed.value[it.id] }.distinct()
        val news = books.zip(found).filter { (_, f) -> (f.fresh ?: 0) > 0 }
        val missed = (if (bad == 0 || quiet) "" else "，$bad 本没查成") + if (news.any { (_, f) -> f.waits }) "；正用着的，用完再接上" else ""
        when {
            news.size == 1 -> message("《${news[0].first.title}》有 ${news[0].second.fresh} 章新的$missed")
            news.isNotEmpty() -> message("${news.size} 本有新章节$missed")
            quiet -> Unit
            bad == 0 -> message("都看过了，没有新章节")
            bad < books.size -> message("没有新章节$missed，原因写在书籍详情里")
            books.size > 1 && offline -> message("一本都没查成：先看看手机有没有网")
            why.size == 1 -> message("没查成：${why[0]}")
            else -> message("一本都没查成，原因写在书籍详情里")
        }
    }

    /** 查一本的结果：多了几章，没查成为空（原因记到 [failed]）；[waits]：正用着，还没换上；[offline]：连不上。 */
    private class Found(val fresh: Int?, val waits: Boolean = false, val offline: Boolean = false)

    private suspend fun one(entry: BookEntry): Found {
        val file = File(temp, "${entry.id}-${System.nanoTime()}.epub")
        var kept = false
        try {
            val uri = entry.webUri!!
            val catalog = source(uri) ?: throw RemoteException("这本书的书源已经删除")
            val shelved = library.webBook(entry)!!
            val known = withContext(io) { library.webChapters(shelved) } ?: throw RemoteException("读不出书架上这本的目录")
            val outline = look(catalog, uri)
            val fresh = newChapters(known, outline.chapters) ?: throw RemoteException("网站上的目录和书架上的对不上：去网站上看看，再决定更新还是换源")
            if (fresh.inside > 0) throw RemoteException("新章节插在目录中间，接不到末尾：点“${if (known.urls.isEmpty()) "从原文件刷新" else "更新目录"}”")
            if (fresh.items.isEmpty()) {
                settled(entry.id)
                return Found(0)
            }
            val added = append(catalog, outline, fresh.items, shelved, file)
            // 正用着的等用完再换；备好了正要换时才打开的也一样。
            val put = if (entry.id in inUse.value) null else put(entry, file, added.missing)
            if (put == null) {
                kept = true
                later(entry, file, added.missing)
            }
            settled(entry.id)
            return Found(put ?: added.chapters, waits = put == null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _failed.update { it + (entry.id to (e.message ?: "出错了")) }
            return Found(null, offline = e is Unreachable)
        } finally {
            if (!kept) withContext(NonCancellable + io) { file.delete() }
        }
    }

    /** 换上接好的那份（其中 [missing] 章没有正文），返回多了几章；这本正用着就不换，返回空。换到一半不停下：盘上换了，书架和阅读页也要跟上。 */
    private suspend fun put(entry: BookEntry, file: File, missing: Int): Int? {
        currentCoroutineContext().ensureActive()
        return withContext(NonCancellable) {
            withContext(io) { library.extend(entry, file) { entry.id !in inUse.value } }.also {
                if (it != null && it > 0) {
                    shelf.load()
                    val empty = (gaps[entry.id] ?: 0) + missing
                    contentChanged(entry.id)
                    if (empty > 0) gaps[entry.id] = empty
                    settled(entry.id)
                }
            }
        }
    }

    /** 等这本书用完再换上。没换成也不要紧，下次检查还会看到。 */
    private fun later(entry: BookEntry, file: File, missing: Int) {
        waiting.remove(entry.id)?.cancel()
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                do {
                    inUse.first { entry.id !in it }
                    delay(settle)
                } while (entry.id in inUse.value || put(entry, file, missing) == null)
                waiting -= entry.id
                remember()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                waiting -= entry.id
                remember()
                _failed.update { it + (entry.id to (e.message ?: "没有换上新目录")) }
            } finally {
                withContext(NonCancellable + io) { file.delete() }
            }
        }
        waiting[entry.id] = job
        remember()
        job.start()
    }

    private companion object {
        /** 自动检查隔多久一次；没有网时隔多久再试。 */
        const val EVERY_MS = 4 * 60 * 60_000L
        const val AGAIN_MS = 10 * 60_000L
        const val AT_ONCE = 6
    }
}

/** 来自网页书源的书，它的来源地址；别的书为空。 */
internal val BookEntry.webUri: String? get() = sources.singleOrNull()?.uri?.takeIf { WebClient.catalogOf(it) != null }
