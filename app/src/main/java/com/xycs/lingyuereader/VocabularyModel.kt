package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiEnd
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiJob
import com.xycs.lingyuereader.ai.AiStudy
import com.xycs.lingyuereader.ai.AiTurn
import com.xycs.lingyuereader.ai.AnswerLength
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.DictGloss
import com.xycs.lingyuereader.data.VocabWord
import com.xycs.lingyuereader.data.Vocabulary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 生词本：收词、删词、复习，AI 给例句、补释义。 */
class VocabularyModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: AppClock,
    private val store: Vocabulary,
    private val assistant: AiAssistant,
    private val message: (String?) -> Unit,
) {
    private val _words = MutableStateFlow<List<VocabWord>>(emptyList())
    val words: StateFlow<List<VocabWord>> = _words.asStateFlow()

    fun reload() {
        scope.launch {
            try {
                _words.value = withContext(io) { store.list() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("生词本读取失败，原文件已保留：${error.message ?: "请从备份恢复"}")
            }
        }
    }

    private fun change(success: String? = null, action: () -> Unit) {
        scope.launch {
            try {
                _words.value = withContext(io) { action(); store.list() }
                if (success != null) message(success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message("生词本保存失败，原文件已保留：${error.message ?: "写入出错"}")
            }
        }
    }

    /** 把查词面板里的词 [l] 收进生词本（[book] 是在哪本书里查的）：释义摘要取内置词典或导入词典的第一条。 */
    fun add(l: Lookup, book: BookEntry?) {
        val r = l.result
        val word = r?.words?.firstOrNull()
        val char = r?.chars?.firstOrNull()?.takeIf { l.word.codePointCount(0, l.word.length) == 1 }
        // 导入词典的一条往往先是目录、部首笔画，挑出读音和带义项编号的那几段。
        val imported = r?.imported?.firstOrNull()?.second?.firstOrNull()?.html?.let { DictGloss.summarize(it) }
        val reading = word?.pinyin ?: char?.readings?.firstOrNull() ?: imported?.reading ?: ""
        val gloss = when {
            word != null -> word.definitions.take(3).joinToString("；")
            char != null && char.definition.isNotBlank() -> char.definition
            else -> imported?.gloss ?: ""
        }
        val entry = VocabWord(
            word = l.word,
            reading = reading,
            gloss = gloss,
            context = l.context,
            bookId = book?.id ?: "",
            bookTitle = book?.title ?: "",
            addedAt = clock.stamp(),
        )
        change("已收入生词本") { store.add(entry) }
    }

    fun remove(word: String) {
        change { store.remove(word) }
    }

    /** 撤销删除：[w] 是删除前的那条记录，原样放回第 [index] 个位置。 */
    fun restore(w: VocabWord, index: Int) {
        change { store.restore(w, index) }
    }

    fun setMastered(word: String, mastered: Boolean) {
        change { store.setMastered(word, mastered) }
    }

    fun review(word: String, known: Boolean) {
        change { store.review(word, known) }
    }

    fun markdown(words: List<VocabWord>): String = store.toMarkdown(words)

    // ---------- AI 例句、补释义 ----------

    /** 正在生成的生词例句：词 → 进行中的回答。 */
    private val _examples = MutableStateFlow<Map<String, AiTurn>>(emptyMap())
    val examples: StateFlow<Map<String, AiTurn>> = _examples.asStateFlow()
    private val _filling = MutableStateFlow(false)
    val filling: StateFlow<Boolean> = _filling.asStateFlow()

    /** 生词的 AI 例句和用法：边出边显示，答完存进生词本。 */
    fun example(word: String) {
        val w = _words.value.firstOrNull { it.word == word } ?: return
        if (_examples.value[word]?.loading == true) return
        _examples.update { it + (word to AiTurn(word)) }
        scope.launch {
            try {
                var end: AiEnd? = null
                val text = assistant.complete(null, AiStudy.example(w.word, DictGloss.clean(w.gloss), w.context), AnswerLength.SHORT, whole = false, job = AiJob.VOCABULARY, onEnd = { end = it }) { piece ->
                    _examples.update { m -> m[word]?.let { t -> m + (word to t.copy(answer = t.answer + piece)) } ?: m }
                }
                _words.value = withContext(io) { store.annotate(word, example = text.trim()); store.list() }
                _examples.update { it - word }
                end?.let { message(it.note) }
            } catch (e: CancellationException) {
                _examples.update { it - word }
                throw e
            } catch (e: Exception) {
                val message = (e as? AiException)?.message ?: "出错了：${e.message}"
                _examples.update { m -> m + (word to AiTurn(word, loading = false, error = message)) }
            }
        }
    }

    /** 给没有释义的生词一批批补上中文释义（带原句，按语境释义）。 */
    fun fillGlosses() {
        if (_filling.value) return
        val blanks = _words.value.filter { DictGloss.clean(it.gloss).isBlank() }
        if (blanks.isEmpty()) {
            message("每个词都有释义了")
            return
        }
        _filling.value = true
        scope.launch {
            var filled = 0
            try {
                for (batch in blanks.chunked(AiStudy.GLOSS_BATCH)) {
                    val answer = assistant.complete(null, AiStudy.glosses(batch.map { it.word to it.context }), AnswerLength.SHORT, job = AiJob.VOCABULARY)
                    val got = AiStudy.parseGlosses(answer, batch.map { it.word }.toSet())
                    withContext(io) { got.forEach { (w, rg) -> store.annotate(w, gloss = rg.second, reading = rg.first) } }
                    filled += got.size
                    _words.value = withContext(io) { store.list() }
                }
                message(if (filled > 0) "已给 $filled 个词补上释义" else "没能补上释义，请稍后再试")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message(((e as? AiException)?.message ?: "补释义失败：${e.message}") + if (filled > 0) "（已补 $filled 个）" else "")
            } finally {
                _filling.value = false
            }
        }
    }
}
