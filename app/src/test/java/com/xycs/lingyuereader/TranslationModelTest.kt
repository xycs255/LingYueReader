package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiStore
import com.xycs.lingyuereader.ai.AiTranslate
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.ai.Translations
import com.xycs.lingyuereader.data.FontStore
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.Held
import com.xycs.lingyuereader.testing.waitUntil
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
import java.io.IOException
import java.util.concurrent.CountDownLatch

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class TranslationModelTest {
    private val bench = ModelBench()
    private val entry = bench.add("渡灯.txt", "第一章 起\n　　林月推开竹门。\n　　船头挂着一盏灯。\n")
    private val other = bench.add("暗夜.txt", "第一章 起\n　　夜里下着雨。\n")
    private val opened = MutableStateFlow<OpenBook?>(OpenBook(entry, bench.library.content(entry)))
    private var reloads = 0
    @Volatile private var release: CountDownLatch? = null
    private var answer = "[[1]] First.\n[[2]] Second."
    @Volatile private var failing = false
    private val ai = FakeAiTransport({ answer }, beforePiece = { _, _ ->
        release?.await()
        if (failing) throw IOException("连接断开")
    })
    private val assistant = AiAssistant(
        bench.scope,
        AiStore(bench.app).apply { save(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:9/v1", model = "chat")) },
        AiClient(ai),
    ) { id, name -> bench.library.bookFile(id, name) }
    private val translation = model(bench.io)
    private fun model(io: CoroutineDispatcher) = TranslationModel(
        bench.scope, io, bench.library,
        SettingsModel(bench.app, bench.scope, bench.io, bench.prefs, FontStore(File(bench.app.filesDir, "fonts")), bench.library::describe, bench.message, convertChanged = {}),
        ChineseViews(bench.app.assets::open), assistant, opened, reload = { reloads++ }, bench.message,
    )
    private val file = bench.library.bookFile(entry.id, AiTranslate.FILE)

    private fun translate() {
        translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil("译完") { translation.state.value.progress == null && translation.state.value.running == null }
    }

    @Test
    fun aTranslatedChapterIsSavedShownAndCanBeHiddenOrDeleted() {
        translate()
        waitUntil("提示译完") { bench.said.isNotEmpty() }
        assertTrue(bench.said.single(), bench.said.single().startsWith("已翻译本章"))
        assertTrue("First." in translation.state.value.translations.chapters.getValue(0).second.values)
        assertTrue(AiTranslate.read(file).show)
        waitUntil("重新排版") { reloads == 1 }

        translation.setShown(false)
        assertFalse(AiTranslate.read(file).show)
        translation.delete(0)
        assertTrue(AiTranslate.read(file).chapters.isEmpty())
        assertEquals("每改一次都重新排版", 3, reloads)
    }

    @Test
    fun finishingAfterTheReaderOpenedAnotherBookLeavesThatBookAlone() {
        val gate = CountDownLatch(1).also { release = it }
        translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil("发出请求") { ai.requests.isNotEmpty() }
        opened.value = OpenBook(other, bench.library.content(other))
        gate.countDown()
        waitUntil("译完") { bench.said.isNotEmpty() }
        waitUntil("译文存进原来那本书") { AiTranslate.read(file).chapters.isNotEmpty() }
        assertEquals("打开着的是别的书，不重新加载", 0, reloads)
    }

    @Test
    fun whenTheTextChangesTheOldTranslationIsStoppedAndForgotten() {
        val gate = CountDownLatch(1).also { release = it }
        translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil("发出请求") { ai.requests.isNotEmpty() }
        translation.contentChanged(other.id)
        assertEquals("别的书变了：照常译", entry.id, translation.state.value.bookId)
        translation.contentChanged(entry.id)
        gate.countDown()
        assertNull(translation.state.value.bookId)
        // 停掉以后马上就能重新开始，点一次就行。不能边等边点：要是正好在两次查看之间译完了，会再译一遍。
        release = null
        translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil("重新发出请求") { ai.requests.size > 1 }
        waitUntil("译完") { bench.said.isNotEmpty() }
        assertEquals(1, bench.said.size)
    }

    @Test
    fun resettingStopsTheTranslationAndLateAnswersOrErrorsDoNotComeBack() {
        for (fail in listOf(false, true)) {
            val gate = CountDownLatch(1).also { release = it }
            failing = fail
            ai.requests.clear()
            waitUntil("上一次停下") { translation.translate(0, TranslateTarget.ENGLISH); ai.requests.isNotEmpty() }
            translation.reset()
            assertEquals(TranslateState(), translation.state.value)
            gate.countDown()
            Thread.sleep(300)
            assertEquals(TranslateState(), translation.state.value)
            assertTrue("${bench.said}", bench.said.isEmpty())
            assertEquals(0, reloads)
        }
    }

    @Test
    fun whatWasReadOrSavedForTheLastBookIsNotShownInTheNewOne() {
        AiTranslate.write(file, Translations(chapters = mapOf(0 to ("第一章 起" to mapOf(1 to "First.")))))
        val io = Held()
        val slow = model(io)
        fun switch() {
            opened.value = OpenBook(other, bench.library.content(other))
            slow.reset()
            io.runAll()
            assertTrue(slow.state.value.translations.chapters.isEmpty())
            assertEquals("打开着的是别的书，不重新加载", 0, reloads)
            opened.value = OpenBook(entry, bench.library.content(entry))
            slow.reset()
        }
        slow.load()
        switch()
        slow.setShown(false)
        switch()
        assertFalse("改的照样存进原来那本", AiTranslate.read(file).show)
    }

    @Test
    fun anAnswerAlreadyInHandIsSavedEvenIfStoppedRightThen() {
        val io = Held()
        val slow = model(io)
        // 回答先扣着：来得快时，写盘会接在后面被 runAll 一起做掉，摆不出“拿到了还没写”。
        val held = CountDownLatch(1).also { release = it }
        slow.translate(0, TranslateTarget.ENGLISH)
        io.runAll() // 分好批，发出去
        held.countDown()
        waitUntil("回答到了，等着写盘") { io.count == 1 }
        slow.cancel()
        assertNull("停下就是停下", slow.state.value.running)
        io.runAll()
        assertTrue("First." in AiTranslate.read(file).chapters.getValue(0).second.values)
        assertTrue("没译完就停下的不提示译完", bench.said.isEmpty())
    }
}
