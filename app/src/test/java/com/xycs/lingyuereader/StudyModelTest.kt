package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiStore
import com.xycs.lingyuereader.ai.AiStudy
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** 笔记：存不下时照样给看，说一声。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StudyModelTest {
    private val bench = ModelBench()
    private val entry = bench.add("渡灯.txt", "第一章 柳岸\n　　沈默撑着船。\n第二章 渡口\n　　林月提着灯。\n")
    private val opened = MutableStateFlow<OpenBook?>(OpenBook(entry, bench.library.content(entry)))
    private val marks = MarksModel(bench.clock, bench.library, bench.writes, current = { opened.value }, bench.message).apply {
        opened(Marks(), null)
        addNote(0, opened.value!!.content.chapters[0].blocks.lastIndex, 2, 4, "撑船的人", MarkColor.entries.first())
    }

    private val ai = FakeAiTransport({ "# 整理好的笔记" })
    private val assistant = AiAssistant(
        bench.scope,
        AiStore(bench.app).apply { save(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:9/v1", model = "chat")) },
        AiClient(ai),
    ) { id, name -> bench.library.bookFile(id, name) }

    private fun model() = StudyModel(bench.scope, bench.io, bench.clock, bench.library, assistant, opened, marks)
    private fun file(name: String) = bench.library.bookFile(entry.id, name)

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
