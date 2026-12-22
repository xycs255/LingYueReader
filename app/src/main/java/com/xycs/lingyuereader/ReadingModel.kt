package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiTranslate
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.ChineseConvert
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.ReadingPositions
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.ui.HEADER_ITEMS
import com.xycs.lingyuereader.ui.looksChinese
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 正在读的书：显示正文和未转换的来源正文共享块坐标；标记与进度锚在来源正文。
 * [chinese]：正文像不像中文（排版按中文还是西文断行），打开书时在后台看第一章定下，不在界面线程上读正文。
 */
data class OpenBook(
    val entry: BookEntry,
    val content: BookContent,
    val sourceContent: BookContent = content,
    val chinese: Boolean = true,
)

/** 打开着的那本书：在后台读正文、换书和重新加载，接上阅读会话（[ReadingSession]）的存进度、统计和换页。 */
class ReadingModel(
    private val scope: CoroutineScope,
    /** 应用级协程（见 [AppContainer.appScope]）：离开时存进度，页面关了、ViewModel 清掉也会写完。 */
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: AppClock,
    private val library: Library,
    private val shelf: ShelfModel,
    private val stats: StatsModel,
    private val settings: SettingsModel,
    private val chinese: ChineseViews,
    private val marks: MarksModel,
    private val writes: WriteQueue,
    private val navigator: Navigator,
    /** 换成这一页阅读页（不叠加返回栈）。 */
    private val show: (Screen.Reader) -> Unit,
    /** 打不开时退出阅读页。 */
    private val back: () -> Unit,
    /** 换了一本书：上一本还在跑的 AI 任务停下（见 [ensureLoaded]）。 */
    private val bookSwitched: () -> Unit,
    /** 手上的正文要换掉了（换了书，或同一本重新加载）：按章号、段号记着的选区放掉。 */
    private val textReplaced: () -> Unit,
    /** 原文没变，只是换了个样子显示（见 [refreshView]）：选区、正在查的词留着。 */
    private val textRedrawn: (before: OpenBook, now: OpenBook) -> Unit,
    private val message: (String?) -> Unit,
) {
    private val _book = MutableStateFlow<OpenBook?>(null)
    /** 打开着的书；没打开、正在读正文时为空。 */
    val book: StateFlow<OpenBook?> = _book.asStateFlow()
    private var loadJob: Job? = null
    /** 正在后台打开的书。 */
    var loadingId: String? = null
        private set
    private var generation = 0L

    /** 最近打开的书（重新加载同一本书时 [book] 会暂时为空，靠它分辨是不是换了书）。 */
    private var lastBookId: String? = null

    /** 停下正在后台打开的那本。 */
    fun cancelLoad() {
        generation++
        loadJob?.cancel()
        loadJob = null
        loadingId = null
        viewJob?.cancel()
    }

    /** 放下打开着的、正在打开的书，返回是哪本。 */
    fun close(): String? {
        val open = _book.value?.entry?.id ?: loadingId
        _book.value = null
        cancelLoad()
        return open
    }

    /** 原文 [source] 按设置显示成什么样、像不像中文（见 [OpenBook.chinese]）：转繁简，AI 译文（开了对照显示时）接在段落后面，原文字位不变。在后台线程上调。 */
    private fun shownAs(id: String, source: BookContent, mode: ChineseConvert): Pair<BookContent, Boolean> {
        val content = AiTranslate.apply(chinese.convert(source, mode), AiTranslate.read(library.bookFile(id, AiTranslate.FILE)), source)
        return content to looksChinese(content.chapters.firstOrNull()?.blocks.orEmpty())
    }

    private var viewJob: Job? = null

    /**
     * 打开着的书原文没变，只是换个样子显示（切繁简、译文增删或开关）：好了才换上，途中旧正文照样显示、照样能读能记，
     * 阅读页（连同开着的设置面板）不拆。又换了一次的以最后一次为准；换了书、原文作废重新加载时不再换。
     * 原文是同一份，进度、批注、选区的章、段、字都接着用；读到哪接着读见 [ReadingSession.place]。
     */
    fun refreshView() {
        val open = _book.value
        if (open == null) {
            // 头一次还没加载完：按新的设置重来。
            loadingId?.let { cancelLoad(); ensureLoaded(it) }
            return
        }
        viewJob?.cancel()
        viewJob = scope.launch {
            val mode = settings.reader.value.chineseConvert
            try {
                val (content, chinese) = withContext(io) {
                    // 正在读的那章先读好，换上时不用再等。
                    shownAs(open.entry.id, open.sourceContent, mode).also { (c, _) -> c.chapters.getOrNull(open.entry.progress?.chapterIndex ?: 0)?.blocks }
                }
                val before = _book.value?.takeIf { it.sourceContent === open.sourceContent } ?: return@launch
                val now = before.copy(content = content, chinese = chinese)
                _book.value = now
                textRedrawn(before, now)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("正文没能换过来：${error.message ?: "读取失败"}")
            }
        }
    }

    /**
     * 审稿改了一句：打开着的这本书只换掉第 [index] 章，阅读页不拆、不转圈，还停在原来的地方。
     * 这本没打开着就什么也不做（下次打开读的是重新生成的预览）。返回换好的原文，听书跟着用。
     */
    suspend fun replaceChapter(bookId: String, index: Int, blocks: List<Block>): OpenBook? {
        viewJob?.join()
        val open = _book.value?.takeIf { it.entry.id == bookId } ?: return null
        val chapter = open.sourceContent.chapters.getOrNull(index) ?: return null
        val source = open.sourceContent.withChapter(index, chapter.withBlocks(blocks))
        val (content, chinese) = withContext(io) { shownAs(bookId, source, settings.reader.value.chineseConvert).also { (c, _) -> c.chapters[index].blocks } }
        // 换的工夫又换了书、重新加载了：不要了。
        val now = _book.value?.takeIf { it.sourceContent === open.sourceContent }?.copy(content = content, sourceContent = source, chinese = chinese) ?: return null
        _book.value = now
        // 这一章的划线、书签按原文重新认位置：改的那一段后面的字挪了。
        marks.follow(source)
        return now
    }

    /** 这本书的正文变了：打开着（或正在打开）就重新加载。 */
    fun contentChanged(id: String) {
        if (_book.value?.entry?.id == id || loadingId == id) {
            _book.value = null
            cancelLoad()
            ensureLoaded(id)
        }
    }

    /** 这本书就要移除了：正在打开的停下；最近读的就是它时，它的 AI 任务（翻译、速读这些）也停下，不再花钱、不往删掉的目录里写。 */
    fun removing(id: String) {
        if (loadingId == id) cancelLoad()
        if (lastBookId == id) {
            lastBookId = null
            bookSwitched()
        }
    }

    /** 这本书已经从书架上移除。 */
    fun removed(id: String) {
        if (_book.value?.entry?.id == id) _book.value = null
    }

    /** 阅读页进来时调用；已加载的同一本书不重复解析。 */
    fun ensureLoaded(bookId: String) {
        if (_book.value?.entry?.id == bookId) {
            // 刚回到这本已加载的书时，先取消仍在后台加载的另一本书。
            if (loadingId != null && loadingId != bookId) cancelLoad()
            return
        }
        if (loadingId == bookId && loadJob?.isActive == true) return
        cancelLoad()
        val mine = generation
        val entry = shelf.books.value.firstOrNull { it.id == bookId } ?: return
        // 换了一本书：上一本还在跑的 AI 任务停下（已完成的部分已存盘），免得结果写进这本书的状态。
        if (lastBookId != null && lastBookId != bookId) bookSwitched()
        lastBookId = bookId
        textReplaced()
        _book.value = null
        loadingId = bookId
        loadJob = scope.launch {
            try {
                val mode = settings.reader.value.chineseConvert
                val (loaded, marks, corruptMarks) = withContext(io) {
                    val source = library.content(entry)
                    val (content, looksChinese) = shownAs(entry.id, source, mode)
                    val (stored, corruptMarks) = try {
                        library.marks(entry.id) to false
                    } catch (_: Library.CorruptMarksException) {
                        Marks() to true
                    }
                    val direct = stored.resolve(source)
                    val directProgress = entry.progress?.let { TextAnchors.rebaseProgress(source, it) }
                    // 旧版可能把显示态的繁简文字写进锚点；等长转换视图只作定位，
                    // 成功后统一换算回来源文字，不能在切换显示设置时改写 marks.json。
                    val needsAlternates = direct.bookmarks.any { it.lost } || direct.notes.any { it.lost } ||
                        (entry.progress != null && directProgress == null)
                    val alternates = if (needsAlternates) listOf(
                        chinese.convert(source, ChineseConvert.TO_SIMPLIFIED),
                        chinese.convert(source, ChineseConvert.TO_TRADITIONAL),
                    ) else emptyList()
                    val marks = if (direct.bookmarks.any { it.lost } || direct.notes.any { it.lost })
                        stored.resolve(source, alternates) else direct
                    // 原文都找不到（章被删了、整段被净化掉）：退到原章原段或原章序那一章的开头（见 ReadingPositions.fallback）。
                    // 在这里一次定好，阅读页起点（ReadingSession.kt 的 startOf）就不必在界面线程上再读正文找一遍。
                    val progress = directProgress ?: entry.progress?.let { TextAnchors.rebaseProgress(source, it, alternates) }
                        ?: entry.progress?.let { ReadingPositions.fallback(source, it) }
                    Triple(OpenBook(if (progress != null) entry.copy(progress = progress) else entry, content, source, looksChinese), marks, corruptMarks)
                }
                if (mine != generation) return@launch
                this@ReadingModel.marks.opened(marks, corruptBookId = if (corruptMarks) entry.id else null)
                // 从搜索结果打开的：“回到刚才”记的是书架上存着的进度，书重新分过章的话章号已经不对，换成刚按正文找回的。
                if (sessions.returnPoint.value != null && sessions.returnPoint.value == pointOf(entry)) sessions.returnPoint.value = pointOf(loaded.entry)
                _book.value = loaded
                // 打开时按新的全局规则重新整理过：书架上的章数跟着变。
                if (loaded.content.chapters.size != entry.chapterCount) shelf.load()
                if (corruptMarks) message("《${entry.title}》的书签批注文件损坏，原文件已保留；已停止写入，可从备份恢复")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (mine == generation) {
                    message("打不开《${entry.title}》：${error.message ?: "读取失败"}")
                    if ((navigator.top.screen as? Screen.Reader)?.bookId == bookId) back()
                }
            } finally {
                if (mine == generation) {
                    loadingId = null
                    loadJob = null
                }
            }
        }
    }

    // ---------- 阅读会话 ----------

    /** 听书存下的进度（[ReadAloud][com.xycs.lingyuereader.tts.ReadAloud] 写盘）：打开着的这本书跟着更新。 */
    fun heard(id: String, progress: ReadingProgress) {
        _book.update { b -> if (b?.entry?.id == id) b.copy(entry = b.entry.copy(progress = progress)) else b }
    }

    /** 读到哪、存进度、时长字数、“回到刚才”都在会话里定（[ReadingSession]），这里只接上书架、统计和换页。 */
    private val host = object : ReadingHost {
        override fun openBook(bookId: String) = _book.value?.takeIf { it.entry.id == bookId }
        override fun page(bookId: String) = navigator.stack.value.filterIsInstance<Screen.Reader>().lastOrNull { it.bookId == bookId }
        override fun show(page: Screen.Reader) = this@ReadingModel.show(page)

        override fun progressChanged(bookId: String, progress: ReadingProgress) {
            _book.update { b -> if (b?.entry?.id == bookId) b.copy(entry = b.entry.copy(progress = progress)) else b }
            shelf.change(bookId) { it.copy(progress = progress, openedAt = clock.stamp()) }
        }

        override fun queueProgress(bookId: String, progress: ReadingProgress) = library.queueProgress(bookId, progress)

        /**
         * 写在应用级协程（[AppContainer.appScope]）里：页面关了、ViewModel 清掉也会写完；
         * 磁盘被恢复事务占用时等它放开再写。
         */
        override fun flushProgress(bookId: String): Job = appScope.launch {
            val result = runCatching { library.flushProgress(bookId) }
            reportProgressWrite(result.exceptionOrNull())
        }

        override fun addReadChars(chars: Long) = this@ReadingModel.addReadChars(chars)
        override fun addReadingTime(bookId: String, millis: Long) = this@ReadingModel.addReadingTime(bookId, millis)
    }
    private val sessions = ReadingSessions(host)
    val returnPoint: StateFlow<ReturnPoint?> = sessions.returnPoint.asStateFlow()

    /** 这本书的阅读会话：从打开到离开一直是同一份。 */
    internal fun session(bookId: String): ReadingSession = sessions.of(bookId)

    fun markJump(from: ReturnPoint) = sessions.markJump(from)

    fun clearReturnPoint() {
        sessions.returnPoint.value = null
    }

    fun jumpBack() = sessions.jumpBack()

    fun landedOn(screen: Screen.Reader): Boolean = sessions.landedOn(screen)

    fun saveProgress(chapterIndex: Int, itemIndex: Int, itemOffset: Int, charOffset: Int = 0) {
        val bookId = _book.value?.entry?.id ?: return
        saveProgressFor(bookId, chapterIndex, itemIndex, itemOffset, charOffset)
    }

    fun saveProgressFor(bookId: String, chapterIndex: Int, itemIndex: Int, itemOffset: Int, charOffset: Int, screenSeq: Long? = null) =
        session(bookId).save(chapterIndex, itemIndex, itemOffset, charOffset, screenSeq)

    fun flushProgressFor(bookId: String, chapterIndex: Int, itemIndex: Int, itemOffset: Int, charOffset: Int, screenSeq: Long): Job? =
        session(bookId).flush(chapterIndex, itemIndex, itemOffset, charOffset, screenSeq)

    /** 存进度成功了（[error] 为空）就清掉提示过的记号；失败只在头一次提示。 */
    fun reportProgressWrite(error: Throwable?) = writes.report("保存阅读进度", error)

    /** 这本书存着的进度（读到的地方），没读过的为空。打开着的那本用打开时按现在的正文找回过的，别的从书架上取。 */
    fun pointOf(bookId: String): ReturnPoint? =
        (_book.value?.entry?.takeIf { it.id == bookId } ?: shelf.books.value.firstOrNull { it.id == bookId })?.let(::pointOf)

    private fun pointOf(entry: BookEntry): ReturnPoint? = entry.progress?.let { p ->
        ReturnPoint(entry.id, p.chapterIndex, p.itemIndex - HEADER_ITEMS, p.itemOffset, p.charOffset, p.chapterTitle)
    }

    /** 顺着往下读过的字数记进统计（攒批、口径见 [ReadingSessions]）。 */
    private fun addReadChars(chars: Long) {
        scope.launch(io) { stats.record { addChars(chars) } }
    }

    private fun addReadingTime(bookId: String, millis: Long) {
        shelf.change(bookId) { it.copy(readMillis = it.readMillis + millis) }
        scope.launch(io) {
            // 书架索引写不进去时，阅读统计照样记。
            runCatching { library.addReadingTime(bookId, millis) }
            stats.record { addTime(bookId, millis) }
        }
    }
}
