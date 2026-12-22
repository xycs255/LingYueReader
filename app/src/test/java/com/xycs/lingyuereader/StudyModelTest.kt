package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiCharacters
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiStore
import com.xycs.lingyuereader.ai.AiStudy
import com.xycs.lingyuereader.ai.AiSummaries
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.Held
import com.xycs.lingyuereader.testing.Inline
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch

/** 笔记、速读、伴读、人物表：停下以后迟到的结果不写回来，拿到手的照存。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StudyModelTest {
    private val bench = ModelBench()
    private val entry = bench.add("渡灯.txt", "第一章 柳岸\n　　沈默撑着船。\n第二章 渡口\n　　林月提着灯。\n")
    private val other = bench.add("暗夜.txt", "第一章 起\n　　夜里下着雨。\n")
    private val opened = MutableStateFlow<OpenBook?>(OpenBook(entry, bench.library.content(entry)))
    private val marks = MarksModel(bench.clock, bench.library, bench.writes, current = { opened.value }, bench.message).apply {
        opened(Marks(), null)
        addNote(0, opened.value!!.content.chapters[0].blocks.lastIndex, 2, 4, "撑船的人", MarkColor.entries.first())
    }

    /** 到了服务商、正等着回答的请求在这里排着；放行后 [failing] 为真就断线。 */
    @Volatile private var gate: CountDownLatch? = null
    @Volatile private var failing = false
    private val ai = FakeAiTransport({ request ->
        when {
            "summaries" in request.body -> """{"summaries":[{"i":1,"s":"沈默撑船。"},{"i":2,"s":"林月提灯。"}]}"""
            "points" in request.body -> """{"points":["沈默撑船"],"questions":["他要去哪？"]}"""
            "characters" in request.body -> """{"characters":[{"name":"沈默","role":"船夫","summary":"撑船"}]}"""
            else -> "# 整理好的笔记"
        }
    }, beforePiece = { _, _ ->
        gate?.await()
        if (failing) throw IOException("连接断开")
    })
    private val assistant = AiAssistant(
        bench.scope,
        AiStore(bench.app).apply { save(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:9/v1", model = "chat")) },
        AiClient(ai),
    ) { id, name -> bench.library.bookFile(id, name) }

    private fun model(io: CoroutineDispatcher = Inline) = StudyModel(bench.scope, io, bench.clock, bench.library, assistant, opened, marks)
    private fun file(name: String) = bench.library.bookFile(entry.id, name)

    /** 迟到的回答从后台走完那一小截。 */
    private fun settle() = Thread.sleep(300)

    private fun StudyModel.assertCleared() {
        assertEquals(SummaryState(), summaries.value)
        assertEquals(CompanionState(), companion.value)
        assertEquals(CharacterState(), characters.value)
        assertEquals(NotesState(), notes.value)
    }

    @Test
    fun resettingStopsEverythingAndLateAnswersOrErrorsDoNotComeBack() {
        for (fail in listOf(false, true)) {
            val study = model()
            val held = CountDownLatch(1).also { gate = it }
            failing = fail
            ai.requests.clear()
            study.buildSummaries(listOf(0, 1))
            study.openCompanion(0)
            study.buildCharacters(1, 1)
            study.buildNotes()
            waitUntil("四件都发出去") { ai.requests.size == 4 }
            study.reset()
            study.assertCleared()
            held.countDown()
            settle()
            study.assertCleared()
        }
    }

    @Test
    fun aChangedTextStopsWhatWasReadFromTheOldOneButNotTheNotes() {
        val study = model()
        val held = CountDownLatch(1).also { gate = it }
        study.buildSummaries(listOf(0, 1))
        study.openCompanion(0)
        study.buildCharacters(1, 1)
        study.buildNotes()
        waitUntil("四件都发出去") { ai.requests.size == 4 }
        study.contentChanged(other.id)
        assertTrue("别的书变了不管", study.summaries.value.running && study.companion.value.loading && study.characters.value.running)

        study.contentChanged(entry.id)
        assertFalse("人物表按旧段号整理的，停下", study.characters.value.running)
        held.countDown()
        // 笔记只看划线，和段号无关：照常整理完、存下。
        waitUntil("笔记整理完") { !study.notes.value.loading }
        assertEquals("# 整理好的笔记", study.notes.value.text)
        assertEquals("# 整理好的笔记", file(AiStudy.NOTES_FILE).readText())
        settle()
        assertEquals(SummaryState(), study.summaries.value)
        assertEquals(CompanionState(), study.companion.value)
        assertFalse(study.characters.value.running)
        assertEquals(null, study.characters.value.table)
    }

    @Test
    fun anAnswerAlreadyInHandIsSavedEvenIfStoppedRightThen() {
        val io = Held()
        val study = model(io)
        // 回答先扣着：来得快时，写盘会接在后面被 runAll 一起做掉，摆不出“拿到了还没写”。
        val held = CountDownLatch(1).also { gate = it }
        study.buildSummaries(listOf(0, 1))
        io.runAll() // 分好批，发出去
        held.countDown()
        waitUntil("回答到了，等着写盘") { io.count == 1 }
        study.cancelSummaries()
        io.runAll()
        assertEquals(setOf(0, 1), AiSummaries.read(file(AiSummaries.FILE)).keys)
        assertFalse(study.summaries.value.running)

        study.buildCharacters(1, 1)
        repeat(2) { io.runNext() } // 读旧表、切段
        waitUntil("回答到了，等着写盘") { io.count == 1 }
        study.reset()
        io.runAll()
        assertEquals("沈默", AiCharacters.read(file(AiCharacters.FILE))!!.characters.single().name)
        study.assertCleared()
    }

    @Test
    fun aSlowReadOfTheLastBookIsNotShownInTheNewOne() {
        val io = Held()
        val study = model(io)
        AiSummaries.write(file(AiSummaries.FILE), mapOf(0 to ("第一章 柳岸" to "旧的。")))
        study.loadSummaries()
        study.loadNotes()
        opened.value = OpenBook(other, bench.library.content(other))
        study.reset()
        io.runAll()
        study.assertCleared()
    }

    @Test
    fun switchingScriptsWhileReadingTheFileDoesNotLoseIt() {
        val io = Held()
        val study = model(io)
        AiSummaries.write(file(AiSummaries.FILE), mapOf(0 to ("第一章 柳岸" to "旧的。")))
        study.loadSummaries()
        opened.value = opened.value!!.run { copy(content = content.copy()) } // 切了繁简：原文还是那一份
        io.runAll()
        assertEquals(mapOf(0 to "旧的。"), study.summaries.value.summaries)
    }

    @Test
    fun notesThatCannotBeSavedAreShownAndSaidSo() {
        // 存笔记的位置被一个文件夹占着。
        File(file(AiStudy.NOTES_FILE), "占着").mkdirs()
        val study = model()
        study.buildNotes()
        waitUntil("整理完") { !study.notes.value.loading }
        assertEquals("花了钱的结果照样给看", "# 整理好的笔记", study.notes.value.text)
        assertTrue("${study.notes.value.error}", study.notes.value.error.orEmpty().startsWith("笔记没能保存"))
    }
}
