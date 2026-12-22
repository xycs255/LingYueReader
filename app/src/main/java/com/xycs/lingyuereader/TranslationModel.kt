package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiJob
import com.xycs.lingyuereader.ai.AiTranslate
import com.xycs.lingyuereader.ai.AnswerLength
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.ai.Translations
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.spokenText
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 翻译的状态：这本书的译文、正在翻译哪章、进度、出错。 */
data class TranslateState(
    val bookId: String? = null,
    val translations: Translations = Translations(),
    val running: Int? = null,
    val progress: String? = null,
    val error: String? = null,
)

/** 整章翻译：译打开着的书（[opened]）的一章，和原文对照显示。[reload]：译文变了，打开着的书跟着换。 */
class TranslationModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val library: Library,
    private val settings: SettingsModel,
    private val chinese: ChineseViews,
    private val assistant: AiAssistant,
    private val opened: StateFlow<OpenBook?>,
    private val reload: () -> Unit,
    private val message: (String?) -> Unit,
) {
    private val _state = MutableStateFlow(TranslateState())
    val state: StateFlow<TranslateState> = _state.asStateFlow()
    private var job: Job? = null

    fun load() {
        val book = opened.value ?: return
        if (_state.value.bookId == book.entry.id) return
        scope.launch {
            val t = withContext(io) { AiTranslate.read(library.bookFile(book.entry.id, AiTranslate.FILE)) }
            // 读的工夫换了书、换了正文就不要了。
            if (opened.value?.sourceContent !== book.sourceContent) return@launch
            _state.update { if (it.bookId == book.entry.id) it.copy(translations = t) else TranslateState(book.entry.id, t) }
        }
    }

    /** 默认译成什么：看这一章正文以什么文字为主。 */
    fun defaultTarget(chapterIndex: Int): TranslateTarget =
        opened.value?.let { AiTranslate.defaultTarget(it.sourceContent, chapterIndex) } ?: TranslateTarget.CHINESE

    /**
     * 翻译一章：分批发，译好一批存一批，译完按对照显示重新排版（回到读到的位置）。
     * 断网、停下、退出时已译好的留着，再点只发还没译的段（见 [remaining]）。
     */
    fun translate(chapterIndex: Int, target: TranslateTarget) {
        val book = opened.value ?: return
        if (job?.isActive == true) return
        val aiBook = book.forAi()
        val chapter = book.sourceContent.chapters.getOrNull(chapterIndex) ?: return
        // 先记下是哪本书的：还在分批时正文变了，也认得出要停下。
        _state.update { if (it.bookId == book.entry.id) it else TranslateState(book.entry.id) }
        val previous = job
        job = scope.launch {
            // 停下以后迟到的结果、错误不写回来（同 [StudyModel]）。
            fun mine(change: (TranslateState) -> TranslateState) { if (isActive) _state.update(change) }
            // 译出来的接到正文后面；换了书、正文变了时状态已清掉，不动。
            fun showSaved() { if (_state.value.bookId == book.entry.id && opened.value?.entry?.id == book.entry.id) reload() }
            var saved: Translations? = null
            var done = 0
            // 读者点了停止：已经存下的接上。
            fun stopped() {
                val next = saved ?: return
                _state.update { if (it.bookId == book.entry.id) it.copy(translations = next) else it }
                showSaved()
            }
            try {
                previous?.join() // 上一次停下时可能还有一批正在存
                if (chapter.pending) throw AiException("这一章还没取来，等正文出来再译")
                val batches = withContext(io) {
                    val left = remaining(AiTranslate.read(library.bookFile(book.entry.id, AiTranslate.FILE)), chapterIndex, chapter, target)
                    AiTranslate.batches(chinese.convert(book.sourceContent, settings.reader.value.chineseConvert).chapters[chapterIndex].blocks) { it in left }
                }
                val left = batches.flatten().map { it.first }.toMutableSet()
                mine { it.copy(running = chapterIndex, progress = "0/${batches.size}", error = null) }
                batches.forEachIndexed { i, batch ->
                    mine { it.copy(progress = "${i}/${batches.size}") }
                    val answer = assistant.complete(aiBook, AiTranslate.prompt(batch, target), AnswerLength.LONG, job = AiJob.TRANSLATE)
                    val got = AiTranslate.parse(answer, batch)
                    if (got.isEmpty()) return@forEachIndexed
                    left -= got.keys
                    // 存不下就停：接着译的也存不下，白花钱；旧译文原样留着。
                    val next = try {
                        store(book.entry.id, stored = { saved = it }) { merged(it, chapterIndex, chapter, target, got, left.toSet(), show = done == 0 || it.show) }
                    } catch (e: IOException) {
                        throw AiException("译文没能保存（${e.message ?: e.javaClass.simpleName}），已停止翻译")
                    }
                    done += got.size
                    mine { it.copy(translations = next) }
                }
                mine { it.copy(running = null, progress = null) }
                message(if (left.isNotEmpty()) "已翻译本章，有 ${left.size} 段没译出来" else "已翻译本章")
                showSaved()
            } catch (e: CancellationException) {
                mine { it.copy(running = null, progress = null) }
                stopped()
                throw e
            } catch (e: Exception) {
                if (!isActive) return@launch stopped()
                val why = (e as? AiException)?.message ?: "翻译失败：${e.message}"
                val error = if (done == 0) why else "$why。已译好的 $done 段留着，再点只补没译的"
                mine { it.copy(running = null, progress = null, error = error) }
                if (done > 0) showSaved()
            }
        }
    }

    /**
     * 这一章还要译哪些段：上次译成同一种、没译完的，只补没轮到的、没译出来的、原文变了的；
     * 都译好了再点就是整章重译；换了一种、章名变了、旧版存的也整章译。
     */
    private fun remaining(t: Translations, index: Int, chapter: Chapter, target: TranslateTarget): Set<Int> {
        val all = chapter.blocks.indices.filter { !chapter.blocks[it].spokenText.isNullOrBlank() }.toSet()
        val have = t.of(index, chapter.title)?.takeIf { t.targets[index] == target } ?: return all
        val left = t.todo[index].orEmpty()
        val hashes = t.hashes[index].orEmpty()
        return all.filter { it in left || it !in have || hashes[it] != AiTranslate.hash(chapter.blocks[it]) }.toSet().ifEmpty { all }
    }

    /** 新译好的一批 [got] 并进去：盖掉同一段的旧译文，别的段的旧译文留着（原文变了的不留）；[left] 是还没轮到的。 */
    private fun merged(t: Translations, index: Int, chapter: Chapter, target: TranslateTarget, got: Map<Int, String>, left: Set<Int>, show: Boolean): Translations {
        fun hash(block: Int) = AiTranslate.hash(chapter.blocks.getOrNull(block))
        val hashes = t.hashes[index].orEmpty()
        val old = t.of(index, chapter.title).orEmpty().filterKeys { b -> hashes[b]?.let { it == hash(b) } ?: (b in chapter.blocks.indices) }
        val blocks = old + got
        return t.copy(
            show = show, target = target,
            chapters = t.chapters + (index to (chapter.title to blocks)),
            hashes = t.hashes + (index to blocks.keys.filter { it in got || it in hashes }.associateWith(::hash)),
            targets = t.targets + (index to target),
            todo = if (left.isEmpty()) t.todo - index else t.todo + (index to left),
        )
    }

    private val writing = Mutex()

    /**
     * 改存着的译文：读、改、写排着做，翻译到一半时隐藏或删除译文不会互相盖掉；停下也写完。写不成时抛出，旧的原样留着。
     * [stored]：写成以后就地记下（停下时返回值送不到）。
     */
    private suspend fun store(bookId: String, stored: (Translations) -> Unit = {}, transform: (Translations) -> Translations): Translations = withContext(NonCancellable + io) {
        val file = library.bookFile(bookId, AiTranslate.FILE)
        writing.withLock { transform(AiTranslate.load(file)).also { AiTranslate.write(file, it) } }.also(stored)
    }

    fun cancel() {
        job?.cancel()
        _state.update { it.copy(running = null, progress = null) }
    }

    /** 显示或隐藏译文（不删）。 */
    fun setShown(show: Boolean) = change { it.copy(show = show) }

    fun delete(chapterIndex: Int) = change {
        it.copy(chapters = it.chapters - chapterIndex, hashes = it.hashes - chapterIndex, targets = it.targets - chapterIndex, todo = it.todo - chapterIndex)
    }

    private fun change(transform: (Translations) -> Translations) {
        val book = opened.value ?: return
        scope.launch {
            val next = try {
                store(book.entry.id, transform = transform)
            } catch (e: IOException) {
                message("译文设置没能保存：${e.message ?: e.javaClass.simpleName}")
                return@launch
            }
            // 存的工夫换了书：那本的译文不能写进这本的状态，也不用重新加载这本。
            _state.update { if (it.bookId == book.entry.id) it.copy(translations = next) else it }
            if (opened.value?.entry?.id == book.entry.id) reload()
        }
    }

    /** 这本书的正文变了：停下，译文重读。 */
    fun contentChanged(id: String) {
        if (_state.value.bookId == id) reset()
    }

    /** 换了书，或书架整个换过了（从备份恢复）：停下，译文重读。 */
    fun reset() {
        job?.cancel()
        _state.value = TranslateState()
    }
}
