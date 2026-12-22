package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiCharacters
import com.xycs.lingyuereader.ai.AiCompanion
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiFiles
import com.xycs.lingyuereader.ai.AiJob
import com.xycs.lingyuereader.ai.AiStudy
import com.xycs.lingyuereader.ai.AiSummaries
import com.xycs.lingyuereader.ai.AnswerLength
import com.xycs.lingyuereader.ai.BookCharacter
import com.xycs.lingyuereader.ai.ChapterCompanion
import com.xycs.lingyuereader.ai.CharacterTable
import com.xycs.lingyuereader.ai.ReadPos
import com.xycs.lingyuereader.ai.SummaryRange
import com.xycs.lingyuereader.ai.chapterExcerpt
import com.xycs.lingyuereader.data.Library
import java.io.IOException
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

/** AI 整理的读书笔记：上次生成的（存在书目录里）、生成中边出边显示。 */
data class NotesState(
    val bookId: String? = null,
    val text: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val at: Long = 0L,
    /** 这本书有没有划线批注（没有就没法整理）。 */
    val hasMarks: Boolean = false,
)

/** 速读：这本书各章的摘要（章名对得上的）、正在生成时的进度。 */
data class SummaryState(
    val bookId: String? = null,
    val summaries: Map<Int, String> = emptyMap(),
    val running: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
)

/** 伴读：哪一章、要点和思考题（没生成时为空）、生成中、出错。 */
data class CompanionState(
    val bookId: String? = null,
    val chapter: Int = -1,
    val data: ChapterCompanion? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** 人物表的状态：表（没整理过时为空）、正在整理时的进度、出错、读到处还有多少字没整理。 */
data class CharacterState(
    val bookId: String? = null,
    val table: CharacterTable? = null,
    val running: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
    val pendingChars: Int = 0,
    val pendingChunks: Int = 0,
)

/** AI 帮着读（[opened] 是打开着的书）：整理读书笔记、章节速读、伴读、人物表；做好的存在书目录里，换书时停下。 */
class StudyModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: AppClock,
    private val library: Library,
    private val assistant: AiAssistant,
    private val opened: StateFlow<OpenBook?>,
    private val marks: MarksModel,
) {
    /** 换了一本书：在跑的停下，已完成的部分已存盘。不停的话结果会写进新打开这本书的状态。 */
    fun stop() {
        notesJob?.cancel()
        summaryJob?.cancel()
        characterJob?.cancel()
    }

    /** 这本书的正文变了：按章号记着的速读、伴读清掉重读。 */
    fun contentChanged(id: String) {
        if (_summaries.value.bookId == id) { summaryJob?.cancel(); _summaries.value = SummaryState() }
        if (_companion.value.bookId == id) _companion.value = CompanionState()
    }

    /** 书架整个换过了（从备份恢复）：速读、伴读重读。 */
    fun reset() {
        _summaries.value = SummaryState()
        _companion.value = CompanionState()
    }

    // ---------- 读书笔记 ----------

    private val _notes = MutableStateFlow(NotesState())
    val notes: StateFlow<NotesState> = _notes.asStateFlow()
    private var notesJob: Job? = null

    fun loadNotes() {
        val book = opened.value ?: return
        if (_notes.value.bookId == book.entry.id && _notes.value.loading) return
        scope.launch {
            val file = library.bookFile(book.entry.id, AiStudy.NOTES_FILE)
            val (text, at) = withContext(io) { if (file.isFile) file.readText() to file.lastModified() else "" to 0L }
            _notes.value = NotesState(book.entry.id, text, at = at, hasMarks = marks.all.value.notes.isNotEmpty())
        }
    }

    fun buildNotes() {
        val book = opened.value ?: return
        val written = marks.markdown()
        if (marks.all.value.notes.isEmpty() || written.isNullOrBlank()) {
            _notes.update { it.copy(error = "这本书还没有划线和批注") }
            return
        }
        notesJob?.cancel()
        val aiBook = book.forAi()
        _notes.value = NotesState(book.entry.id, "", loading = true, hasMarks = true)
        notesJob = scope.launch {
            try {
                val text = assistant.complete(aiBook, AiStudy.notes(book.entry.title, written), AnswerLength.LONG, whole = false, onEnd = { end -> _notes.update { if (it.bookId == book.entry.id) it.copy(error = end.note) else it } }) { piece ->
                    _notes.update { if (it.bookId == book.entry.id) it.copy(text = it.text + piece) else it }
                }
                val file = library.bookFile(book.entry.id, AiStudy.NOTES_FILE)
                // 存不下也先给读者看（已经花了钱），上次整理的原样留着，说一声。
                val saveError = withContext(io) { runCatching { AiFiles.write(file, text) } }.exceptionOrNull()
                    ?.let { "笔记没能保存（${it.message ?: it.javaClass.simpleName}），下次打开要重新整理" }
                _notes.update { if (it.bookId == book.entry.id) it.copy(text = text, loading = false, at = clock.now(), error = listOfNotNull(it.error, saveError).joinToString("；").ifEmpty { null }) else it }
            } catch (e: CancellationException) {
                _notes.update { if (it.bookId == book.entry.id) it.copy(loading = false) else it }
                throw e
            } catch (e: Exception) {
                _notes.update { if (it.bookId == book.entry.id) it.copy(loading = false, error = (e as? AiException)?.message ?: "整理失败：${e.message}") else it }
            }
        }
    }

    // ---------- 章节速读 ----------

    private val _summaries = MutableStateFlow(SummaryState())
    val summaries: StateFlow<SummaryState> = _summaries.asStateFlow()
    private var summaryJob: Job? = null

    fun loadSummaries() {
        val book = opened.value ?: return
        if (_summaries.value.bookId == book.entry.id) return
        scope.launch {
            val map = withContext(io) { AiSummaries.valid(book.content, AiSummaries.read(library.bookFile(book.entry.id, AiSummaries.FILE))) }
            _summaries.value = SummaryState(book.entry.id, map)
        }
    }

    /** 要速读哪些章：读过的、从当前起接下来 10 章、全书；已有摘要的不再生成。 */
    fun summaryTargets(range: SummaryRange, chapterIndex: Int): List<Int> {
        val book = opened.value ?: return emptyList()
        val all = book.content.chapters.indices
        val wanted = when (range) {
            SummaryRange.READ -> 0..chapterIndex
            SummaryRange.NEXT -> chapterIndex..(chapterIndex + 9).coerceAtMost(all.last)
            SummaryRange.ALL -> all
        }
        val have = _summaries.value.takeIf { it.bookId == book.entry.id }?.summaries.orEmpty()
        return wanted.filter { it !in have }
    }

    /** 这些章大约多少字。 */
    fun summarySize(indices: List<Int>): Int = opened.value?.let { AiSummaries.size(it.content, indices) } ?: 0

    fun buildSummaries(indices: List<Int>) {
        val book = opened.value ?: return
        if (summaryJob?.isActive == true || indices.isEmpty()) return
        val aiBook = book.forAi()
        // 结果只写回这本书的状态：生成期间换了一本书，不能把这本的摘要显示到那本上。
        fun mine(change: (SummaryState) -> SummaryState) = _summaries.update { if (it.bookId == book.entry.id) change(it) else it }
        summaryJob = scope.launch {
            val file = library.bookFile(book.entry.id, AiSummaries.FILE)
            val packs = withContext(io) { AiSummaries.packs(book.content, indices) }
            _summaries.update { it.copy(bookId = book.entry.id, running = true, error = null, progress = "0/${indices.size}") }
            var done = 0
            try {
                packs.forEach { pack ->
                    val got = AiSummaries.parse(assistant.complete(aiBook, AiSummaries.prompt(pack), AnswerLength.SHORT, job = AiJob.CHAPTER_GIST), pack)
                    // 存不下就停：接着生成的也存不下，白花钱。
                    try {
                        withContext(io) {
                            val stored = AiSummaries.load(file).toMutableMap()
                            got.forEach { (i, text) -> stored[i] = book.content.chapters[i].title to text }
                            AiSummaries.write(file, stored)
                        }
                    } catch (e: IOException) {
                        throw AiException("速读没能保存（${e.message ?: e.javaClass.simpleName}），已停止生成")
                    }
                    done += pack.chapters.size
                    mine { it.copy(summaries = it.summaries + got, progress = "$done/${indices.size}") }
                }
                mine { it.copy(running = false, progress = null) }
            } catch (e: CancellationException) {
                mine { it.copy(running = false, progress = null) }
                throw e
            } catch (e: Exception) {
                mine { it.copy(running = false, progress = null, error = (e as? AiException)?.message ?: "生成失败：${e.message}") }
            }
        }
    }

    fun cancelSummaries() {
        summaryJob?.cancel()
    }

    // ---------- AI 伴读 ----------

    private val _companion = MutableStateFlow(CompanionState())
    val companion: StateFlow<CompanionState> = _companion.asStateFlow()
    private var companionJob: Job? = null

    /** 打开某章的伴读：存过的直接显示，没有就生成。 */
    fun openCompanion(chapterIndex: Int, regenerate: Boolean = false) {
        val book = opened.value ?: return
        val chapter = book.content.chapters.getOrNull(chapterIndex) ?: return
        val aiBook = book.forAi()
        companionJob?.cancel()
        _companion.value = CompanionState(book.entry.id, chapterIndex, loading = true)
        companionJob = scope.launch {
            val file = library.bookFile(book.entry.id, AiCompanion.FILE)
            try {
                val cached = if (regenerate) null else withContext(io) { AiCompanion.read(file)[chapterIndex]?.takeIf { it.first == chapter.title }?.second }
                var saveError: String? = null
                val data = cached ?: run {
                    val previous = _summaries.value.takeIf { it.bookId == book.entry.id }?.summaries?.get(chapterIndex - 1)
                    val text = withContext(io) { chapterExcerpt(chapter, AiCompanion.LIMIT) }
                    val answer = assistant.complete(aiBook, AiCompanion.prompt(chapter.title, text, previous), AnswerLength.MEDIUM)
                    val parsed = AiCompanion.parse(answer) ?: throw AiException("AI 没有按格式回答，请重试")
                    // 存不下也先显示（已经花了钱），只说一声下次要重新生成。
                    withContext(io) { runCatching { AiCompanion.write(file, AiCompanion.load(file) + (chapterIndex to (chapter.title to parsed))) } }.onFailure { e ->
                        saveError = "伴读没能保存（${e.message ?: e.javaClass.simpleName}），下次打开要重新生成"
                    }
                    parsed
                }
                _companion.update { it.copy(data = data, loading = false, error = saveError) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _companion.update { it.copy(loading = false, error = (e as? AiException)?.message ?: "生成失败：${e.message}") }
            }
        }
    }

    // ---------- 人物表 ----------

    private val _characters = MutableStateFlow(CharacterState())
    val characters: StateFlow<CharacterState> = _characters.asStateFlow()
    private var characterJob: Job? = null

    /** 读这本书的人物表（打开书、打开人物表时调用）；[chapterIndex]、[block] 给出时顺便算还有多少没整理。 */
    fun loadCharacters(chapterIndex: Int? = null, block: Int? = null, char: Int = Int.MAX_VALUE) {
        val book = opened.value ?: return
        scope.launch {
            try {
                val (table, pending) = withContext(io) {
                    val table = AiCharacters.read(library.bookFile(book.entry.id, AiCharacters.FILE))
                    val pending = if (chapterIndex != null && block != null) {
                        AiCharacters.chunks(book.content, table?.let { ReadPos(it.chapter, it.block, it.char) }, ReadPos(chapterIndex, block, char))
                    } else null
                    table to pending
                }
                if (opened.value?.entry?.id != book.entry.id) return@launch
                _characters.update {
                    val base = if (it.bookId == book.entry.id) it else CharacterState(bookId = book.entry.id)
                    base.copy(
                        table = if (base.running) base.table else table,
                        pendingChars = pending?.sumOf { c -> c.text.length } ?: base.pendingChars,
                        pendingChunks = pending?.size ?: base.pendingChunks,
                        error = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (opened.value?.entry?.id == book.entry.id) {
                    _characters.value = CharacterState(book.entry.id, error = "人物表读取失败，原文件已保留：${error.message ?: "请检查文件"}")
                }
            }
        }
    }

    /** 整理人物表：从上次整理到的地方到读者读到的地方，分段发，每段整理完就存盘。 */
    fun buildCharacters(chapterIndex: Int, block: Int, char: Int = Int.MAX_VALUE) {
        val book = opened.value ?: return
        if (characterJob?.isActive == true) return
        val aiBook = book.forAi()
        characterJob = scope.launch {
            val file = library.bookFile(book.entry.id, AiCharacters.FILE)
            try {
                val initial = withContext(io) { AiCharacters.read(file) }
                var table = initial
                val chunks = withContext(io) {
                    AiCharacters.chunks(book.content, table?.let { ReadPos(it.chapter, it.block, it.char) }, ReadPos(chapterIndex, block, char))
                }
                _characters.value = CharacterState(book.entry.id, table, running = true, pendingChars = chunks.sumOf { it.text.length }, pendingChunks = chunks.size)
                chunks.forEachIndexed { i, chunk ->
                    _characters.update { it.copy(progress = "正在整理第 ${i + 1}/${chunks.size} 段") }
                    val answer = assistant.complete(aiBook, AiCharacters.prompt(table?.characters.orEmpty(), chunk.text), AnswerLength.LONG, job = AiJob.CHARACTERS)
                    val list = AiCharacters.parse(answer)
                    val next = CharacterTable(list, chunk.end.chapter, chunk.end.block, clock.now(), chunk.end.char)
                    withContext(io) { AiCharacters.write(file, next) }
                    table = next
                    val rest = chunks.drop(i + 1)
                    _characters.update { it.copy(table = next, pendingChars = rest.sumOf { c -> c.text.length }, pendingChunks = rest.size) }
                }
                _characters.update { it.copy(running = false, progress = null, error = null) }
            } catch (e: CancellationException) {
                _characters.update { it.copy(running = false, progress = null) }
                throw e
            } catch (e: Exception) {
                _characters.update { it.copy(running = false, progress = null, error = (e as? AiException)?.message ?: "整理失败：${e.message}") }
            }
        }
    }

    fun cancelCharacters() {
        characterJob?.cancel()
    }

    /** 查词时认出人名：这本书的人物表里有这个名字或别称。 */
    fun characterFor(word: String): BookCharacter? {
        val s = _characters.value
        if (s.bookId != opened.value?.entry?.id) return null
        return s.table?.find(word)
    }
}
