package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiTranslate
import com.xycs.lingyuereader.ai.AnswerLength
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.ai.Translations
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

/** 翻译的状态：这本书的译文、正在翻译哪章、进度、出错。 */
data class TranslateState(
    val bookId: String? = null,
    val translations: Translations = Translations(),
    val running: Int? = null,
    val progress: String? = null,
    val error: String? = null,
)

/** 整章翻译：译打开着的书（[opened]）的一章，和原文对照显示。[reload]：译文变了，打开着的书重新加载。 */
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
            _state.value = TranslateState(book.entry.id, t)
        }
    }

    /** 默认译成什么：看这一章正文以什么文字为主。 */
    fun defaultTarget(chapterIndex: Int): TranslateTarget =
        opened.value?.let { AiTranslate.defaultTarget(it.sourceContent, chapterIndex) } ?: TranslateTarget.CHINESE

    /** 翻译一章：分批发，全部译完存盘，再按对照显示重新排版（回到读到的位置）。 */
    fun translate(chapterIndex: Int, target: TranslateTarget) {
        val book = opened.value ?: return
        if (job?.isActive == true) return
        val aiBook = book.forAi()
        val chapter = book.sourceContent.chapters.getOrNull(chapterIndex) ?: return
        fun mine(change: (TranslateState) -> TranslateState) = _state.update { if (it.bookId == book.entry.id) change(it) else it }
        job = scope.launch {
            val file = library.bookFile(book.entry.id, AiTranslate.FILE)
            val batches = withContext(io) { AiTranslate.batches(chinese.convert(book.sourceContent, settings.reader.value.chineseConvert).chapters[chapterIndex].blocks) }
            _state.update { it.copy(bookId = book.entry.id, running = chapterIndex, progress = "0/${batches.size}", error = null) }
            val result = HashMap<Int, String>()
            try {
                batches.forEachIndexed { i, batch ->
                    mine { it.copy(progress = "${i}/${batches.size}") }
                    val answer = assistant.complete(aiBook, AiTranslate.prompt(batch, target), AnswerLength.LONG, feature = AiFeature.TRANSLATE)
                    result.putAll(AiTranslate.parse(answer, batch))
                }
                val hashes = result.keys.associateWith { b -> AiTranslate.hash(chapter.blocks.getOrNull(b)) }
                // 存不下就算没译成：不能提示“已翻译”，旧译文原样留着。
                val next = try {
                    withContext(io) {
                        val current = AiTranslate.load(file)
                        current.copy(
                            show = true, target = target,
                            chapters = current.chapters + (chapterIndex to (chapter.title to result)),
                            hashes = current.hashes + (chapterIndex to hashes),
                        ).also { AiTranslate.write(file, it) }
                    }
                } catch (e: IOException) {
                    throw AiException("译文没能保存（${e.message ?: e.javaClass.simpleName}），本章没有翻译成功")
                }
                mine { it.copy(translations = next, running = null, progress = null) }
                val missing = batches.sumOf { it.size } - result.size
                message(if (missing > 0) "已翻译本章，有 $missing 段没译出来" else "已翻译本章")
                if (opened.value?.entry?.id == book.entry.id) reload()
            } catch (e: CancellationException) {
                mine { it.copy(running = null, progress = null) }
                throw e
            } catch (e: Exception) {
                mine { it.copy(running = null, progress = null, error = (e as? AiException)?.message ?: "翻译失败：${e.message}") }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** 显示或隐藏译文（不删）。 */
    fun setShown(show: Boolean) = change { it.copy(show = show) }

    fun delete(chapterIndex: Int) = change { it.copy(chapters = it.chapters - chapterIndex, hashes = it.hashes - chapterIndex) }

    private fun change(transform: (Translations) -> Translations) {
        val book = opened.value ?: return
        scope.launch {
            val file = library.bookFile(book.entry.id, AiTranslate.FILE)
            val next = try {
                withContext(io) { transform(AiTranslate.load(file)).also { AiTranslate.write(file, it) } }
            } catch (e: IOException) {
                message("译文设置没能保存：${e.message ?: e.javaClass.simpleName}")
                return@launch
            }
            _state.update { it.copy(bookId = book.entry.id, translations = next) }
            if (opened.value != null) reload()
        }
    }

    /** 这本书的正文变了：停下，译文重读。 */
    fun contentChanged(id: String) {
        if (_state.value.bookId == id) { job?.cancel(); _state.value = TranslateState() }
    }

    /** 书架整个换过了（从备份恢复）：译文重读。 */
    fun reset() {
        _state.value = TranslateState()
    }
}
