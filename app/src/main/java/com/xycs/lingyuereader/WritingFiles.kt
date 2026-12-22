package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.DurableFiles
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.PackImportItem
import com.xycs.lingyuereader.data.SafTree
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkExport
import com.xycs.lingyuereader.data.movedBy
import com.xycs.lingyuereader.data.previewChapterMoves
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.ui.HEADER_ITEMS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** 预览的作品在书架上的分组。 */
const val WORKS_GROUP = "我的作品"

/** 预览书目录里记着进度、书签按哪份章序记的（换算没做完时才有），见 [WritingFiles.preview]。 */
private const val PREVIEW_ORDER = "preview-order.json"

/** 作品和文件、书架之间：导出作品、设定包的导入导出、审稿和听稿。 */
class WritingFiles(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val library: Library,
    private val registry: TaskRegistry,
    private val writes: WriteQueue,
    private val writing: WritingModel,
    private val shelf: ShelfModel,
    private val reading: ReadingModel,
    private val voices: VoiceModel,
    private val jumps: PageJumps,
    private val contentChanged: (String) -> Unit,
    private val message: (String?) -> Unit,
) {
    /** 把作品导出到读者选的文件。 */
    fun export(workId: String, format: ExportFormat, uri: Uri) {
        registry.launch(scope, TaskKind.EXPORT_WORK) {
            try {
                withContext(io) {
                    stagedWritingExport(app.cacheDir, { app.contentResolver.openOutputStream(uri, "wt") }) {
                        writing.export(workId, format, it)
                    }
                }
                message("已导出 ${format.label}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("导出失败：${error.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 写作：设定包的导入导出 ----------

    /** 读者选的文件：文件名和打开方法，交给设定包导入去认。 */
    suspend fun readFiles(uris: List<Uri>): List<PackImportItem> {
        val files = withContext(io) { library.describe(uris).map { p -> p.name to { requireNotNull(app.contentResolver.openInputStream(p.uri)) { "无法打开 ${p.name}" } } } }
        return writing.parseImport(files)
    }

    /** 读者选的文件夹：往下几层里的 .md、.txt、.zip。 */
    suspend fun readFolder(tree: Uri): List<PackImportItem> {
        val files = withContext(io) {
            SafTree.files(app, tree).map { (name, uri) -> name to { requireNotNull(app.contentResolver.openInputStream(uri)) { "无法打开 $name" } } }
        }
        return writing.parseImport(files)
    }

    fun exportPack(workId: String, uri: Uri) {
        registry.launch(scope, TaskKind.EXPORT_PACK) {
            try {
                withContext(io) {
                    stagedWritingExport(app.cacheDir, { app.contentResolver.openOutputStream(uri, "wt") }) {
                        writing.exportPack(workId, it)
                    }
                }
                message("已导出设定包")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("导出失败：${error.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 写作：审稿（读稿、听稿） ----------

    /**
     * 审稿：把作品生成 EPUB 放进书架（分组“我的作品”），用阅读页打开到 [chapterId] 那一章（为空时从上次读到的地方）；
     * [listen] 为真时打开后从那里听（听稿）。第一次放进书架，之后刷新同一本书，阅读进度、书签照旧。
     * 生成期间离开了发起的那一页（[page]），做好了只说一声在书架上，不打开、也不出声。
     */
    fun preview(workId: String, chapterId: String?, listen: Boolean = false, page: Long? = null) {
        // 同一部作品的预览一次只跑一个：连点两下时两次会读到同一份旧顺序、各换算一遍，进度、书签被挪两次。
        // 写作页忙的时候没有遮罩，按钮也照样能点，由登记表挡掉第二下（[TaskKind.PREVIEW]）。
        val from = page ?: jumps.here
        registry.launch(scope, TaskKind.PREVIEW, key = workId) {
            try {
                val (work, entry) = making.withLock { makePreview(workId) }
                val index = chapterId?.let { id -> work.chapters.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
                val there = jumps.openFrom(from, Screen.Reader(entry.id, chapterIndex = index), otherwise = "《${work.title}》做好了，在书架的“$WORKS_GROUP”里")
                if (there && listen) {
                    val reader = jumps.here
                    val book = withTimeoutOrNull(30_000) { reading.book.first { it?.entry?.id == entry.id } }
                    // 等正文的工夫已经离开阅读页了：不再出声。
                    if (book != null && jumps.isHere(reader)) {
                        // 没指定哪一章的是“接着听”：从上次读到、听到的那个字起。
                        val p = book.entry.progress.takeIf { index == null }
                        voices.start(index ?: p?.chapterIndex ?: 0, (p?.itemIndex ?: 0) - HEADER_ITEMS, p?.charOffset ?: 0)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("没打开审稿：${error.message ?: "生成出错"}")
            }
        }
    }

    /** 生成预览、刷新书架上那一本：一次只做一个，悄悄重做的（[refresh]）和点开的（[preview]）排队来。 */
    private val making = Mutex()

    private suspend fun makePreview(workId: String): Pair<Work, BookEntry> {
        writing.flush()
        val (work, file) = writing.writePreview(workId)
        val uri = Uri.fromFile(file).toString()
        // 正在听这本预览书（暂停着也算）：先停下，等它把听到的位置存完，再读进度、换算。
        // 不然停下时按旧章序存的那一次会落在换算后面，把换好的进度盖回旧下标。
        work.previewBookId?.let { id ->
            if (ReadAloud.state.value?.bookId == id) {
                ReadAloud.stop()
                ReadAloud.flushSaves()
            }
        }
        val (entry, before) = withContext(io) {
            val list = library.list()
            val existing = list.firstOrNull { it.id == work.previewBookId } ?: list.firstOrNull { e -> e.sources.any { it.uri == uri } }
            // 书架上那本是上次生成的预览：先记下进度、书签是按哪份章序记的（上次没换算完的话是那时的顺序），
            // 刷新后按 id 换到同一章。换算完以前这份记录一直留在书目录里，中途失败了下次还能补算。
            val before = existing?.let { e -> previewOrders(e)?.also { savePreviewOrders(e.id, it) } }
            val entry = if (existing != null) {
                library.refresh(existing)
                if (existing.title != work.title) library.rename(existing.id, work.title)
                existing
            } else {
                library.add(listOf(Library.Picked(Uri.fromFile(file), "${work.title}.epub")), work.title).also { e ->
                    library.setGroups(e.id, listOf(WORKS_GROUP))
                }
            }
            if (entry.id != work.previewBookId) writing.setPreviewBook(workId, entry.id)
            entry to before
        }
        // 换到的是刷新后书里实际的章序（从书文件里读）：刷新没成功、书还是旧的，就和原来一样，不会照新顺序乱挪。
        if (before != null) followPreviewMoves(entry, before)
        shelf.load()
        contentChanged(entry.id)
        return work to entry
    }

    /**
     * 审稿时改过正文，离开阅读页、也不听了以后，悄悄把书架上那本重新生成一遍：下次从书架打开看到的是改过的。
     * 做不成不打扰，从作品页进审稿时总会重新生成。
     */
    suspend fun refresh(workId: String) {
        try {
            making.withLock { makePreview(workId) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            CrashLog.caught(error)
        }
    }

    /** 进度、书签各是按哪份章序记的。 */
    private data class PreviewOrders(val progress: List<String>, val marks: List<String>)

    /**
     * 预览书的进度、书签是按哪份章序（各章 id）记的：上次换算没做完留下的记录优先，没有就是书里现在的章序。
     * 都没有（旧版生成的预览书里没记章 id）时返回空，只能照旧按章名找。
     */
    private fun previewOrders(entry: BookEntry): PreviewOrders? {
        val now by lazy { previewChapterIds(entry) }
        val saved = runCatching {
            val f = library.bookFile(entry.id, PREVIEW_ORDER).takeIf { it.isFile } ?: return@runCatching null
            val json = JSONObject(f.readText())
            fun ids(key: String) = json.optJSONArray(key)?.let { a -> List(a.length()) { a.getString(it) } }
            ids("progress") to ids("marks")
        }.getOrNull()
        val progress = saved?.first ?: now ?: return null
        val marks = saved?.second ?: now ?: return null
        return PreviewOrders(progress, marks)
    }

    /** 记下（或改写）进度、书签各按哪份章序；[orders] 为空时删掉记录（都换算完了）。 */
    private fun savePreviewOrders(id: String, orders: PreviewOrders?) {
        val f = library.bookFile(id, PREVIEW_ORDER)
        if (orders == null) {
            f.delete()
            return
        }
        if (!f.parentFile!!.isDirectory) return
        val json = JSONObject()
            .put("progress", JSONArray(orders.progress))
            .put("marks", JSONArray(orders.marks))
        check(DurableFiles.write(f, json.toString().toByteArray())) { "无法记下预览书的章序" }
    }

    /** 书架上那本预览书里记的各章 id（见 [WorkExport.previewChapterIds]），和书里读出的章数对不上时不用。 */
    private fun previewChapterIds(entry: BookEntry): List<String>? {
        val file = entry.sources.singleOrNull()?.let { library.bookFile(entry.id, it.file) } ?: return null
        val ids = WorkExport.previewChapterIds(file) ?: return null
        return ids.takeIf { runCatching { library.content(entry).chapters.size }.getOrNull() == it.size }
    }

    /**
     * 挪过章再预览：把预览书的阅读进度、书签、批注从记下的章顺序 [before] 换到刷新后书里的顺序（见 [previewChapterMoves]）。
     * 在写盘队列上做，排在阅读页还没写完的进度、书签后面，读到的是最新的，也不会被它们盖回旧下标。
     * 进度、书签各换完一样就把记录改掉一样：中途写盘失败（比如磁盘满），下次预览从没换完的那一样接着补，换过的不会再换一遍。
     */
    private suspend fun followPreviewMoves(entry: BookEntry, before: PreviewOrders) {
        withContext(writes.disk) {
            // 章数和书里读出的对不上（previewChapterIds 返回空）就没法按 id 换，记录也作废，照旧按章名找。
            val after = previewChapterIds(entry)
            val titles = after?.let { runCatching { library.content(entry).chapters.map { it.title } }.getOrNull() }
            if (after == null || titles == null || titles.size != after.size) {
                savePreviewOrders(entry.id, null)
                return@withContext
            }
            fun moves(from: List<String>) = previewChapterMoves(from, after).filter { (a, b) -> a != b }
            val progressMoves = moves(before.progress)
            // 在书架的进度队列里改：排着还没写的进度先算进来，改完马上写，之后别处存的也排在它后面。
            if (progressMoves.isNotEmpty()) library.updateProgress(entry.id) { it.movedBy(progressMoves, titles) }
            if (before.marks != after) savePreviewOrders(entry.id, PreviewOrders(after, before.marks))
            val marksMoves = moves(before.marks)
            // 书签文件读坏了不动它（打开书时会提示；从备份恢复的书签按备份里那本书的章序，不用再换），进度照样换。
            if (marksMoves.isNotEmpty()) runCatching { library.marks(entry.id) }.getOrNull()?.let { marks ->
                val moved = marks.movedBy(marksMoves, titles)
                if (moved != marks) library.saveMarks(entry.id, moved)
            }
            savePreviewOrders(entry.id, null)
        }
    }
}
