package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Vocabulary
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.testing.Held
import com.xycs.lingyuereader.testing.Inline
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 在正文里选字、查词、收生词：不起界面，书是真的，词典是内置的。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class WordsModelTest {
    private val bench = ModelBench()
    private val entry = bench.add("渡灯.txt", "第一章 起\n　　他喜欢研究历史。\n　　船头挂着一盏灯。\n")
    private val content = bench.library.content(entry)
    private val opened = MutableStateFlow<OpenBook?>(OpenBook(entry, content))
    private val assistant = AiAssistant(bench.scope, null) { id, name -> bench.library.bookFile(id, name) }
    private val vocabulary = VocabularyModel(
        bench.scope, bench.io, bench.clock,
        Vocabulary(File(bench.app.cacheDir, "bench-vocabulary.json").apply { delete() }, bench.clock), assistant, bench.message,
    )
    private val marks = MarksModel(bench.clock, bench.library, bench.writes, current = { opened.value }, bench.message).apply { opened(Marks(), null) }

    private fun model(io: CoroutineDispatcher = Inline) =
        WordsModel(bench.scope, io, Dictionaries(bench.app), vocabulary, marks, assistant, opened, bench.message)

    private fun block(text: String) = content.chapters[0].blocks.indexOfFirst { it.displayText?.contains(text) == true }
    private val history = block("研究历史")
    private val lamp = block("一盏灯")
    private fun at(block: Int, word: String) = content.chapters[0].blocks[block].displayText!!.indexOf(word)

    @Test
    fun aLongPressLooksUpTheWholeWord() {
        val words = model()
        words.pressText(0, history, at(history, "究"))
        assertEquals("研究", words.selectionText())
        words.releaseText()
        assertNull("没拖动：直接查，选区收起", words.selection.value)
        assertEquals("研究", words.lookup.value!!.word)
        assertTrue(words.lookup.value!!.result!!.words.isNotEmpty())

        // 手动把范围往右伸一个字，再收进生词本：带着原句和书名。
        words.adjustSelection(0, 1)
        assertEquals("研究历", words.lookup.value!!.word)
        words.adjustSelection(0, -1)
        words.addToVocabulary()
        val kept = vocabulary.words.value.single()
        assertEquals("研究" to "渡灯", kept.word to kept.bookTitle)
        assertTrue(kept.context, "研究" in kept.context)
        assertTrue(kept.gloss.isNotBlank())
        assertEquals("已收入生词本", bench.said.last())
        words.closeLookup()
        assertNull(words.lookup.value)
    }

    @Test
    fun whileReviewingALongPressTakesTheWholeSentence() {
        val words = model()
        words.wholeSentence = { true }
        words.pressText(0, history, at(history, "究"))
        words.releaseText()
        assertEquals("他喜欢研究历史。", words.selectionText()!!.trim('　'))
        assertNull(words.lookup.value)
        // “查词”查的还是按住的那个词。
        words.lookupPressed()
        assertEquals("研究", words.lookup.value!!.word)
        assertNull(words.selection.value)
    }

    @Test
    fun draggingAcrossParagraphsKeepsTheSelectionAndMarksEachOne() {
        val words = model()
        words.pressText(0, history, at(history, "研"))
        words.dragText(lamp, at(lamp, "头"))
        words.releaseText()
        val selection = words.selection.value!!
        assertFalse("拖过：留着选区", selection.dragging)
        assertNull(words.lookup.value)
        assertEquals("研究历史。\n船头", words.selectionText()!!.replace("　", ""))

        // 跨段不能查词，选区不动。
        words.lookupSelection()
        assertEquals(selection, words.selection.value)

        words.annotateSelection(MarkColor.entries.last(), "记一笔")
        assertNull(words.selection.value)
        val notes = marks.all.value.notes.sortedBy { it.blockIndex }
        assertEquals(listOf(history, lamp), notes.map { it.blockIndex })
        assertEquals("批注只记在最后一段", listOf("", "记一笔"), notes.map { it.text })
        assertEquals("已划线 2 段", bench.said.last())
        assertEquals("存进了书目录", 2, bench.library.marks(entry.id).notes.size)
    }

    @Test
    fun aDragThatStartsBeforeTheWordIsFoundIsNotLost() {
        val io = Held()
        val words = model(io)
        words.pressText(0, history, at(history, "究"))
        assertEquals("先选中按住的那个字", "究", words.selectionText())
        words.dragText(history, at(history, "历"))
        io.runAll()
        assertEquals("找到词以后，起点补齐到整个词", "研究历", words.selectionText())
    }
}
