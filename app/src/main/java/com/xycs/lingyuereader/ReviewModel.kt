package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.ReviewMarks
import com.xycs.lingyuereader.data.ReviewPage
import com.xycs.lingyuereader.data.ReviewReason
import com.xycs.lingyuereader.data.ReviewState
import com.xycs.lingyuereader.data.ReviewText
import com.xycs.lingyuereader.data.Utterance
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkExport
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.tts.ListeningNotes
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.ui.HEADER_ITEMS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 阅读页上打开着的是自己的作品：哪一部，书里第几章是作品的哪一章。 */
data class ReviewBook(val bookId: String, val workId: String, val title: String, val chapterIds: List<String>)

/** 要改的一句：[range] 是它在那一章正文里的位置，[text] 是现在的字。改的是记过的一处时带着 [markId]。 */
data class ReviewLine(val workId: String, val chapterId: String, val range: IntRange, val text: String, val markId: String? = null, val ask: String = "")

/** 审稿时开着的那一层。[place] 是这一句在阅读页的哪里；待改页上的为空。 */
sealed interface ReviewPanel {
    val place: TextSelection?

    /** 刚记下（[fresh]），或点了页上一处待改：选原因、写一句。 */
    data class Noted(val workId: String, val markId: String, val fresh: Boolean, override val place: TextSelection?) : ReviewPanel

    /** 就在原处改。 */
    data class Edit(val line: ReviewLine, override val place: TextSelection?) : ReviewPanel

    /** AI 改这一句：[loading] 在等；好了是 [text] 和一句 [reason]；没改成是 [error]。[seen] 是这次已经给过的说法。 */
    data class Ai(
        val line: ReviewLine,
        override val place: TextSelection?,
        val loading: Boolean = true,
        val text: String? = null,
        val reason: String = "",
        val error: String? = null,
        val seen: List<String> = emptyList(),
        val requestId: String = UUID.randomUUID().toString(),
    ) : ReviewPanel
}

/** 改了一句以后能撤销的一步：那一章改前改后的正文，和改之前的待改。 */
data class ReviewUndo(val workId: String, val chapterId: String, val before: String, val after: String, val marks: List<ReviewMark>)

/** 待改页上的一处：原句在那一章的哪里、那一章的正文。 */
data class ReviewItem(val mark: ReviewMark, val chapterTitle: String, val text: String, val range: IntRange)

/** 待改页：这一趟要过的几处（开始时定好），过到第几处（[index] 等于总数是过完了）。 */
data class ReviewRound(val workId: String, val chapterId: String?, val ids: List<String>, val index: Int = 0, val item: ReviewItem? = null)

/**
 * 审稿：读稿、听稿时记下待改，当场改一句写回那一章，或让 AI 改；之后一处一处过。
 *
 * 待改存在作品里（[WorkStore.reviews]）。正文都走写作的写盘队列（[WritingModel.onDisk]），和编辑器的自动保存按先后来；
 * 改之前存一个历史版本。改完只把阅读页、听书手上的那一章换掉，不整本重新生成；离开阅读页、也不听了，再悄悄重新生成书架上那本。
 */
class ReviewModel(
    scope: CoroutineScope,
    private val appScope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val store: WorkStore,
    private val library: Library,
    private val writing: WritingModel,
    private val reading: ReadingModel,
    private val voices: VoiceModel,
    private val words: WordsModel,
    private val files: WritingFiles,
    private val runner: WritingTaskRunner,
    private val ai: AiAssistant,
    stack: StateFlow<List<Screen>>,
    private val record: (id: String, ContextRecord) -> Unit,
    private val message: (String) -> Unit,
) {
    private val scope = CoroutineScope(scope.coroutineContext + CoroutineExceptionHandler { _, e ->
        CrashLog.caught(e)
        message("审稿出错了：" + (e.message ?: e.javaClass.simpleName))
    })

    private val _marks = MutableStateFlow<Map<String, List<ReviewMark>>>(emptyMap())

    /** 各作品的待改和改过的；没读过的作品没有键。 */
    val marks: StateFlow<Map<String, List<ReviewMark>>> = _marks.asStateFlow()

    private val _book = MutableStateFlow<ReviewBook?>(null)

    /** 阅读页上打开着的是自己的作品时不为空：页上才有待改这些。 */
    val book: StateFlow<ReviewBook?> = _book.asStateFlow()

    private val _panel = MutableStateFlow<ReviewPanel?>(null)
    val panel: StateFlow<ReviewPanel?> = _panel.asStateFlow()

    private val _undo = MutableStateFlow<ReviewUndo?>(null)

    /** 刚改的一句：界面提示“改好了”带“撤销”，提示过调 [undoShown]。 */
    val undo: StateFlow<ReviewUndo?> = _undo.asStateFlow()

    private val _round = MutableStateFlow<ReviewRound?>(null)
    val round: StateFlow<ReviewRound?> = _round.asStateFlow()

    /** 审稿里改过、书架上那本还没重新生成的作品。 */
    private val stale = MutableStateFlow<Set<String>>(emptySet())
    private var aiJob: Job? = null

    init {
        words.wholeSentence = { _book.value != null && _book.value?.bookId == reading.book.value?.entry?.id }
        voices.notes = { open -> workOf(open.entry)?.let { heard(it.id, open) } }
        scope.launch {
            combine(reading.book, writing.works) { open, _ -> open?.entry }
                .map { e -> e?.let { it to workOf(it) } }
                .distinctUntilChanged { a, b -> a?.first?.id == b?.first?.id && a?.second?.id == b?.second?.id && a?.second?.title == b?.second?.title && a?.first?.sources == b?.first?.sources }
                .collect { found ->
                    val work = found?.second
                    if (work == null) {
                        _book.value = null
                        return@collect
                    }
                    val ids = withContext(io) { chapterFile(found.first)?.let { runCatching { WorkExport.previewChapterIds(it) }.getOrNull() } }
                    _book.value = ids?.let { ReviewBook(found.first.id, work.id, work.title, it) }
                    load(work.id)
                }
        }
        // 离开待改页，这一趟就收了：下次进来按那时的待改重新定。
        scope.launch {
            stack.map { pages -> pages.any { it is Screen.Review } }.distinctUntilChanged().collect { if (!it && _round.value != null) endRound() }
        }
        // 听稿记的（界面关着时也在记）：读进来。
        scope.launch { HeardNotes.changed.collect { read(it) } }
        scope.launch {
            combine(stack, ReadAloud.state.map { it?.bookId }.distinctUntilChanged(), stale) { pages, listening, todo ->
                todo.filter { id ->
                    val bookId = writing.work(id)?.previewBookId
                    bookId != null && bookId != listening && pages.none { it.ofBook == bookId }
                }
            }.distinctUntilChanged().collect { ready ->
                ready.forEach { id ->
                    stale.update { it - id }
                    files.refresh(id)
                }
            }
        }
    }

    private fun workOf(entry: BookEntry): Work? = writing.works.value.firstOrNull { it.previewBookId == entry.id }

    private fun chapterFile(entry: BookEntry): File? = entry.sources.singleOrNull()?.let { library.bookFile(entry.id, it.file) }

    private fun heard(workId: String, open: OpenBook): ListeningNotes? =
        chapterFile(open.entry)?.let { HeardNotes(store, appScope, io, clock, workId, it, open.sourceContent) }

    // ---------- 读、收拾 ----------

    /** 读一部作品的待改，顺手收拾：原句已经改掉、删掉的就是处理过了，不再留着。 */
    fun load(workId: String) {
        scope.launch {
            if (writing.work(workId) == null) return@launch
            val all = writing.onDisk { settle(workId) to null }
            _marks.update { it + (workId to all) }
        }
    }

    /** 书架上那本读到的地方 [at] 在它那一章的百分之几（0–1）；那几个字已经改掉了、对不上为空。 */
    suspend fun readFraction(workId: String, at: ReadingProgress): Float? {
        val chapter = writing.work(workId)?.chapters?.firstOrNull { it.title == at.chapterTitle } ?: return null
        return withContext(io) {
            val text = store.text(workId, chapter.id)
            if (at.itemIndex < HEADER_ITEMS || text.isEmpty()) return@withContext if (text.isEmpty()) null else 0f
            ReviewText(text).find(at.anchor.text)?.let { (it.first + at.anchor.offset).toFloat() / text.length }
        }
    }

    private suspend fun read(workId: String) {
        val all = writing.onDisk { reviews(workId) to null }
        _marks.update { it + (workId to all) }
    }

    private fun change(workId: String, then: suspend (List<ReviewMark>) -> Unit = {}, transform: (List<ReviewMark>) -> List<ReviewMark>) {
        scope.launch {
            try {
                val all = writing.onDisk { updateReviews(workId, transform) to null }
                _marks.update { it + (workId to all) }
                then(all)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没记上：" + (e.message ?: "写入出错"))
            }
        }
    }

    // ---------- 在阅读页上 ----------

    private fun open(): Pair<ReviewBook, OpenBook>? {
        val review = _book.value ?: return null
        val open = reading.book.value?.takeIf { it.entry.id == review.bookId } ?: return null
        return review to open
    }

    /** 划着的这一段是作品正文里的哪一句；对不上（正文在编辑器里又改过）说一声。 */
    private suspend fun lineAt(at: TextSelection): ReviewLine? {
        val (review, open) = open() ?: return null
        val chapterId = review.chapterIds.getOrNull(at.chapterIndex) ?: return null
        val content = open.sourceContent
        val line = withContext(io) {
            val raw = store.text(review.workId, chapterId)
            ReviewPage(content.chapters[at.chapterIndex].blocks).inWork(raw, at.start.block, at.start.char, at.end.block, at.end.char)
                ?.let { ReviewLine(review.workId, chapterId, it, raw.substring(it)) }
        }
        if (line == null) message("这句在正文里已经改过了，从作品页重新进审稿就能看到")
        return line
    }

    /** 选字操作条上的“待改”：马上记下，再问哪儿不对（不选也行）。 */
    fun note(at: TextSelection) {
        scope.launch {
            words.clearSelection()
            val line = lineAt(at) ?: return@launch
            var id = ""
            change(line.workId, then = { _panel.value = ReviewPanel.Noted(line.workId, id, fresh = true, at) }) { all ->
                val raw = store.text(line.workId, line.chapterId)
                val (next, mark) = ReviewMarks.add(all, ReviewMarks.of(UUID.randomUUID().toString(), line.chapterId, raw, line.range, heard = false, now = clock()), raw)
                id = mark.id
                next
            }
        }
    }

    /** 点了页上一处待改。 */
    fun openMark(markId: String, at: TextSelection) {
        val workId = _book.value?.workId ?: return
        _panel.value = ReviewPanel.Noted(workId, markId, fresh = false, at)
    }

    /** “改”：就在原处改划着的这一句。 */
    fun edit(at: TextSelection) {
        scope.launch {
            words.clearSelection()
            lineAt(at)?.let { _panel.value = ReviewPanel.Edit(it, at) }
        }
    }

    /** 让 AI 改划着的这一句。 */
    fun askAi(at: TextSelection) {
        scope.launch {
            words.clearSelection()
            lineAt(at)?.let { askAi(it, at) }
        }
    }

    fun close() {
        aiJob?.cancel()
        _panel.value = null
    }

    // ---------- 一处待改 ----------

    fun mark(workId: String, markId: String): ReviewMark? = _marks.value[workId]?.firstOrNull { it.id == markId }

    private fun update(workId: String, markId: String, transform: (ReviewMark) -> ReviewMark) =
        change(workId) { all -> all.map { if (it.id == markId) transform(it) else it } }

    /** 选上、去掉一个原因。写盘排队，连着点的都算。 */
    fun toggleReason(workId: String, markId: String, reason: ReviewReason) =
        update(workId, markId) { it.copy(reasons = if (reason in it.reasons) it.reasons - reason else it.reasons + reason) }

    fun setNote(workId: String, markId: String, note: String) {
        if (mark(workId, markId)?.note != note.trim()) update(workId, markId) { it.copy(note = note.trim()) }
    }

    /** 撤销刚记的，或“这样就好，不改”。 */
    fun drop(workId: String, markId: String) {
        if ((_panel.value as? ReviewPanel.Noted)?.markId == markId) _panel.value = null
        change(workId, then = { if (_round.value?.item?.mark?.id == markId) step() }) { all -> all.filterNot { it.id == markId } }
    }

    /** 改一处记过的（[at] 是它在阅读页的哪里）；[byAi] 让 AI 改。 */
    fun fix(workId: String, markId: String, byAi: Boolean, at: TextSelection? = null) {
        scope.launch {
            // 刚写的那句备注还在排队存：排在它后面读。
            read(workId)
            val mark = mark(workId, markId) ?: return@launch
            val line = withContext(io) {
                val raw = store.text(workId, mark.chapterId)
                ReviewMarks.locate(raw, mark)?.let { ReviewLine(workId, mark.chapterId, it, raw.substring(it), mark.id, mark.ask) }
            }
            when {
                line == null -> { message("这句在正文里已经改过了"); load(workId) }
                byAi -> askAi(line, at)
                else -> _panel.value = ReviewPanel.Edit(line, at)
            }
        }
    }

    // ---------- 改 ----------

    /** AI 改这一句。[seen] 是要避开的说法（“换个说法”）。 */
    fun askAi(line: ReviewLine, place: TextSelection?, seen: List<String> = emptyList()) {
        if (!ai.currentConfig.ready) {
            message(WritingDesk.NOT_READY)
            return
        }
        aiJob?.cancel()
        val panel = ReviewPanel.Ai(line, place, seen = seen)
        _panel.value = panel
        aiJob = scope.launch {
            val next = try {
                val raw = withContext(io) { store.text(line.workId, line.chapterId) }
                val out = runner.run(
                    WritingTask.ReviewLine(line.range.first, line.range.last + 1, line.ask, seen), line.workId, line.chapterId, raw,
                    onRecord = { record(panel.requestId, it) },
                )
                val edit = out.result.value
                when {
                    edit == null -> panel.copy(loading = false, error = out.result.error)
                    edit.text == line.text.trim() -> panel.copy(loading = false, error = "AI 觉得这句不用改")
                    else -> panel.copy(loading = false, text = DeskBlocks.keepEdges(line.text, edit.text), reason = edit.reason, seen = seen + edit.text)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                panel.copy(loading = false, error = e.message ?: "请求失败")
            }
            _panel.update { if ((it as? ReviewPanel.Ai)?.requestId == panel.requestId) next else it }
        }
    }

    /** “我自己改”：不用 AI 的说法，从原句改起。 */
    fun editInstead(panel: ReviewPanel.Ai) {
        aiJob?.cancel()
        _panel.value = ReviewPanel.Edit(panel.line, panel.place)
    }

    /** 把 [line] 换成 [text] 写回那一章。正文在别处又改过、那一句不在了就不写，说一声。 */
    fun apply(line: ReviewLine, text: String, byAi: Boolean) {
        if (text.trim() == line.text.trim()) {
            close()
            return
        }
        scope.launch {
            val done = try {
                writing.onDisk { rewrite(line, text, byAi) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没改成：" + (e.message ?: "写入出错"))
                return@launch
            }
            if (done == null) {
                message("这句在正文里已经改过了，没有动它")
                return@launch
            }
            close()
            _undo.value = done
            read(line.workId)
            show(line.workId, line.chapterId, done.after)
            if (_round.value?.item?.mark?.id == line.markId) step()
        }
    }

    private fun WorkStore.rewrite(line: ReviewLine, text: String, byAi: Boolean): Pair<ReviewUndo?, Work?> {
        val now = text(line.workId, line.chapterId)
        val at = line.range.takeIf { now.regionMatches(it.first, line.text, 0, line.text.length) }
            ?: ReviewText(now).find(line.text, near = line.range.first) ?: return null to null
        val old = now.substring(at)
        val body = DeskBlocks.keepEdges(old, text)
        val (after, placed) = ReviewMarks.replace(now, at, body)
        val before = reviews(line.workId)
        snapshot(line.workId, line.chapterId, now)
        val work = if (byAi && placed != null) {
            var shift = placed.first
            val added = DeskBlocks.hunks(old, body).mapNotNull { h ->
                val s = h.start + shift
                shift += h.added.length - (h.end - h.start)
                if (h.added.isEmpty()) null else s until s + h.added.length
            }
            saveAiText(line.workId, line.chapterId, after, added)
        } else {
            saveText(line.workId, line.chapterId, after)
        }
        updateReviews(line.workId) { all ->
            val mark = all.firstOrNull { it.id == line.markId } ?: ReviewMark(UUID.randomUUID().toString(), line.chapterId, "", createdAt = clock())
            val rest = all.filter { it.id != mark.id }
            val page = ReviewText(after)
            // 换掉的字里别的几处（重叠着记的、以前改过的）跟着没了。
            val kept = rest.filter { it.chapterId != line.chapterId || page.find(it) != null }
            if (placed == null) kept else kept + ReviewMarks.place(mark.copy(state = ReviewState.EDITED, original = old), after, placed)
        }
        return ReviewUndo(line.workId, line.chapterId, now, after, before) to work
    }

    fun undoShown() {
        _undo.value = null
    }

    /** 撤销刚改的一句：那一章之后没再动过才撤，不把别处改的一起冲掉。 */
    fun undo(step: ReviewUndo) {
        scope.launch {
            val ok = try {
                writing.onDisk {
                    if (text(step.workId, step.chapterId) != step.after) false to null
                    else {
                        val work = saveText(step.workId, step.chapterId, step.before)
                        // 提示还在的这几秒里新记的（听稿时一直能记）留着。
                        updateReviews(step.workId) { now -> step.marks + now.filter { m -> m.open && step.marks.none { it.id == m.id } } }
                        true to work
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message("没撤成：" + (e.message ?: "写入出错"))
                return@launch
            }
            if (!ok) {
                message("这一章之后又改过，撤不了；可以到历史版本里找")
                return@launch
            }
            read(step.workId)
            show(step.workId, step.chapterId, step.before)
            _round.value?.takeIf { it.workId == step.workId }?.let { r ->
                val back = step.marks.firstOrNull { m -> m.open && m.id in r.ids && _marks.value[step.workId]?.any { it.id == m.id } == true && r.ids.indexOf(m.id) == r.index - 1 }
                if (back != null) goTo(r.index - 1)
            }
        }
    }

    /** 阅读页、听书手上的那一章换成新的；书架上那本回头再重新生成。 */
    private suspend fun show(workId: String, chapterId: String, text: String) {
        stale.update { it + workId }
        val review = _book.value?.takeIf { it.workId == workId } ?: return
        val index = review.chapterIds.indexOf(chapterId).takeIf { it >= 0 } ?: return
        val title = writing.work(workId)?.chapter(chapterId)?.title ?: return
        val blocks = withContext(io) { WorkExport.previewBlocks(title, text) }
        reading.replaceChapter(review.bookId, index, blocks)?.let { voices.chapterReplaced(it, index) }
    }

    // ---------- 一处一处过 ----------

    /** 打开待改页：定下这一趟过哪几处，从第一处开始。已经在过这一趟的（旋转、返回）接着过。 */
    fun startRound(workId: String, chapterId: String?) {
        if (_round.value?.let { it.workId == workId && it.chapterId == chapterId } == true) return
        _round.value = null
        _panel.value = null
        scope.launch {
            val chapters = writing.work(workId)?.chapters?.map { it.id }?.filter { chapterId == null || it == chapterId } ?: return@launch
            val all = writing.onDisk { settle(workId) to null }
            _marks.update { it + (workId to all) }
            val ids = withContext(io) { ReviewMarks.inOrder(all, chapters) { store.text(workId, it) } }.map { it.first.id }
            _round.value = ReviewRound(workId, chapterId, ids)
            goTo(0)
        }
    }

    /** 离开待改页。 */
    fun endRound() {
        _round.value = null
        close()
    }

    /** 过下一处（“先放着”也是它：还留着待改）。 */
    fun step() {
        val r = _round.value ?: return
        close()
        scope.launch { goTo(r.index + 1) }
    }

    private suspend fun goTo(index: Int) {
        val r = _round.value ?: return
        var i = index
        while (i < r.ids.size) {
            val item = item(r.workId, r.ids[i])
            if (item != null) {
                _round.update { if (it?.ids === r.ids) it.copy(index = i, item = item) else it }
                return
            }
            i++
        }
        _round.update { if (it?.ids === r.ids) it.copy(index = r.ids.size, item = null) else it }
    }

    private suspend fun item(workId: String, markId: String): ReviewItem? {
        val mark = mark(workId, markId)?.takeIf { it.open } ?: return null
        val title = writing.work(workId)?.chapter(mark.chapterId)?.title ?: return null
        return withContext(io) {
            val text = store.text(workId, mark.chapterId)
            ReviewMarks.locate(text, mark)?.let { ReviewItem(mark, title, text, it) }
        }
    }

    /** “是前一句”：听的时候按晚了，挪到前面那一句。 */
    fun moveToPrevious(item: ReviewItem) {
        val r = _round.value ?: return
        val previous = ReviewMarks.previousSentence(item.text, item.range) ?: return message("前面没有句子了")
        change(r.workId, then = { _round.value?.let { goTo(it.index) } }) { all ->
            all.map { if (it.id == item.mark.id) ReviewMarks.place(it, item.text, previous) else it }
        }
    }

    companion object {
        /** 去掉原句已经不在正文里的（改掉、删掉就是处理过了）；只读有待改的那几章。 */
        internal fun WorkStore.settle(workId: String): List<ReviewMark> {
            val all = reviews(workId)
            if (all.isEmpty()) return all
            val texts = HashMap<String, ReviewText>()
            val kept = all.filter { m -> texts.getOrPut(m.chapterId) { ReviewText(text(workId, m.chapterId)) }.find(m) != null }
            return if (kept.size == all.size) all else updateReviews(workId) { now -> now.filter { m -> kept.any { it.id == m.id } || all.none { it.id == m.id } } }
        }
    }
}

/** 听稿时记一处：界面关了、ViewModel 没了也照记，所以只拿着写盘要用的几样。按先后一处一处写。 */
internal class HeardNotes(
    private val store: WorkStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: () -> Long,
    private val workId: String,
    /** 预览书的文件：书里第几章是作品的哪一章记在里面。 */
    private val book: File,
    private val content: BookContent,
) : ListeningNotes {
    private val order = Mutex()
    private val chapterIds by lazy { WorkExport.previewChapterIds(book) }
    private var last: String? = null

    override fun note(chapterIndex: Int, sentence: Utterance) = inOrder {
        last = null
        val chapterId = chapterIds?.getOrNull(chapterIndex) ?: return@inOrder
        val raw = store.text(workId, chapterId)
        val range = ReviewPage(content.chapters[chapterIndex].blocks)
            .inWork(raw, sentence.block, sentence.start, sentence.block, (sentence.end - 1).coerceAtLeast(sentence.start)) ?: return@inOrder
        val mark = ReviewMarks.of(UUID.randomUUID().toString(), chapterId, raw, range, heard = true, now = clock())
        store.updateReviews(workId) { all -> ReviewMarks.add(all, mark, raw).also { (_, kept) -> last = mark.id.takeIf { it == kept.id } }.first }
    }

    override fun undo() = inOrder {
        val id = last ?: return@inOrder
        last = null
        store.updateReviews(workId) { all -> all.filterNot { it.id == id } }
    }

    private fun inOrder(block: () -> Unit) {
        scope.launch(io) {
            order.withLock { runCatching(block).onFailure(CrashLog::caught) }
            _changed.emit(workId)
        }
    }

    companion object {
        private val _changed = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        /** 哪部作品的待改在听稿时变了。 */
        val changed: SharedFlow<String> = _changed.asSharedFlow()
    }
}
