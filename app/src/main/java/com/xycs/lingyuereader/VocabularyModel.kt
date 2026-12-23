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
import com.xycs.lingyuereader.dict.DictPacks
import com.xycs.lingyuereader.dict.brief
import com.xycs.lingyuereader.dict.reading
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

/** 接着问来的释义：读音（可能没有）、谁答的。 */
data class AskedGloss(val gloss: String, val reading: String, val source: String)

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

    /** 把查词面板里的词 [l] 收进生词本（[book] 是在哪本书里查的）：读音、释义和小卡片上显示的一样；手机里的词典都没有的，用接着问来的 [answer]。 */
    fun add(l: Lookup, book: BookEntry?, answer: AskedGloss? = null): VocabWord {
        val brief = l.result?.brief()
        // 手机里只有英文释义、又问来了中文的，收中文的。
        val better = brief?.english == true && answer != null
        val asked = answer?.takeIf { brief == null || brief.onlyThere || better }
        val own = brief?.takeIf { !it.onlyThere && !better }
        val reading = brief?.takeIf { !better }?.reading?.ifEmpty { null } ?: asked?.reading?.ifEmpty { null } ?: l.result?.reading().orEmpty()
        // 教育部那本的授权不许改动：摘哪几句，字和标点都照原样。
        val verbatim = brief?.source == DictPacks.MOE.title
        val gloss = own?.senses?.joinToString(if (verbatim) " " else "；") { if (verbatim) it.text else it.text.trimEnd('。') } ?: asked?.gloss.orEmpty()
        val source = if (verbatim) "中華民國教育部《重編國語辭典修訂本》" else own?.source ?: asked?.source.orEmpty()
        val entry = VocabWord(
            word = l.word,
            reading = reading,
            gloss = gloss,
            context = l.context,
            bookId = book?.id ?: "",
            bookTitle = book?.title ?: "",
            addedAt = clock.stamp(),
            source = if (gloss.isEmpty()) "" else source,
        )
        change("已收入生词本") { store.add(entry) }
        return entry
    }

    /** 收入时还没问到、后来答了的：释义还是收入时那样（空着，或是英文的 [kept]）才换上。 */
    fun fill(kept: VocabWord, answer: AskedGloss) {
        change {
            if (store.list().any { it.word == kept.word && it.gloss == kept.gloss }) {
                store.annotate(kept.word, gloss = answer.gloss, reading = answer.reading, source = answer.source, replaceReading = kept.gloss.isNotEmpty())
            }
        }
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
                    withContext(io) { got.forEach { (w, rg) -> store.annotate(w, gloss = rg.second, reading = rg.first, source = "AI") } }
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
