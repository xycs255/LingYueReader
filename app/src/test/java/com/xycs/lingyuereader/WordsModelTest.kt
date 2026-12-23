package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Vocabulary
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.dict.DictKey
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.FollowSettings
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.dict.OnlineDicts
import com.xycs.lingyuereader.dict.ZdicPage
import com.xycs.lingyuereader.testing.ZdicFixture
import com.xycs.lingyuereader.testing.PackFixture
import com.xycs.lingyuereader.dict.brief
import com.xycs.lingyuereader.testing.Held
import com.xycs.lingyuereader.testing.Inline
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

    private val dictionaries = Dictionaries(bench.app)
    private fun model(io: CoroutineDispatcher = Inline, online: OnlineDicts = OnlineDicts(base = { "http://127.0.0.1:1" }), keys: Map<FollowSource, DictKey> = emptyMap()) =
        WordsModel(bench.scope, io, dictionaries, vocabulary, marks, assistant, opened, bench.message, online) { keys }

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

    private fun WordsModel.select(block: Int, from: String, to: String) {
        pressText(0, block, at(block, from))
        dragText(block, at(block, to))
        releaseText()
        lookupSelection()
    }

    @Test
    fun aSelectionThatIsNotAWordOffersTheWordsItTouches() {
        val words = model()
        words.pressText(0, history, at(history, "究"))
        words.releaseText()
        words.adjustSelection(1, 1)
        assertEquals("究历", words.lookup.value!!.word)
        assertTrue(words.lookup.value!!.result!!.missing)
        assertEquals(listOf("研究", "历史"), words.lookup.value!!.nearby.map { it.first })
        words.lookupNearby(words.lookup.value!!.nearby.last().second)
        assertEquals("历史", words.lookup.value!!.word)
        assertTrue(words.lookup.value!!.nearby.isEmpty())
        assertNull("选偏了的不去问", words.follow.value)
    }

    @Test
    fun aMissingWordIsAskedOnlyWhenTheReaderSaysSo() {
        dictionaries.setFollow(FollowSettings(off = setOf("zdic")))
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                asked += ex.requestURI.path
                val body = (if (ex.requestURI.path == "/apihz") """{"code":400,"msg":"没有查询到数据"}""" else """{"code":200,"result":{"content":"修仙小说里的境界"}}""").toByteArray()
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            val online = OnlineDicts(base = { "http://127.0.0.1:${server.address.port}/${it.id}" })
            val words = model(online = online, keys = mapOf(FollowSource.APIHZ to DictKey("1", "k"), FollowSource.TIANAPI to DictKey(key = "k")))
            words.pressText(0, lamp, at(lamp, "船"))
            words.releaseText()
            words.lookupWord("元婴")
            assertTrue(words.lookup.value!!.result!!.missing)
            assertNull("没开自动就等着点", words.follow.value)
            words.followUp()
            waitUntil("问到了") { words.follow.value?.entry != null }
            assertEquals("前一家没有才问后一家", listOf("/apihz", "/tianapi"), asked.toList())
            assertEquals(FollowSource.TIANAPI, words.follow.value!!.source)
            words.addToVocabulary()
            assertEquals("修仙小说里的境界", vocabulary.words.value.first { it.word == "元婴" }.gloss)

            dictionaries.setFollow(FollowSettings(auto = true, off = setOf("zdic")))
            words.isPerson = { it == "顾长风" }
            words.lookupWord("顾长风")
            assertNull("人物不用问", words.follow.value)
            words.lookupWord("元婴丹")
            waitUntil("自动问") { words.follow.value?.entry != null }
            words.closeLookup()
            assertNull(words.follow.value)
        } finally {
            server.stop(0)
            dictionaries.setFollow(FollowSettings())
        }
    }

    /** 假的 AI 和两家接口共用一个本机服务器：[ai] 返回回答，为空就是出错。 */
    private fun withServer(ai: () -> String?, block: (OnlineDicts) -> Unit) {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = java.util.concurrent.Executors.newCachedThreadPool()
            createContext("/") { ex ->
                val (code, body) = if (ex.requestURI.path.startsWith("/v1")) {
                    ai()?.let { 200 to """data: {"choices":[{"delta":{"content":"$it"},"finish_reason":"stop"}]}\n\ndata: [DONE]\n\n""" } ?: (400 to """{"error":{"message":"用不了"}}""")
                } else {
                    200 to """{"code":200,"result":{"pinyin":"yuán yīng","content":"修仙小说里的境界"}}"""
                }
                if (code == 200 && ex.requestURI.path.startsWith("/v1")) ex.responseHeaders.add("Content-Type", "text/event-stream")
                val bytes = body.toByteArray()
                ex.sendResponseHeaders(code, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            start()
        }
        dictionaries.setFollow(FollowSettings(off = setOf("zdic")))
        assistant.saveConfig(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:${server.address.port}/v1", model = "chat"))
        try {
            block(OnlineDicts(base = { "http://127.0.0.1:${server.address.port}/${it.id}" }))
        } finally {
            (server.executor as java.util.concurrent.ExecutorService).shutdownNow()
            server.stop(0)
        }
    }

    /** AI 出错时接着问后一家，别停在错误上；问来的读音一起收下。 */
    @Test
    fun whenAiFailsTheNextSourceIsAsked() = withServer(ai = { null }) { online ->
        val words = model(online = online, keys = mapOf(FollowSource.TIANAPI to DictKey(key = "k")))
        words.pressText(0, lamp, at(lamp, "船"))
        words.releaseText()
        words.lookupWord("元婴")
        words.followUp()
        waitUntil("后一家答了") { words.follow.value?.entry != null }
        assertEquals(FollowSource.TIANAPI, words.follow.value!!.source)
        assertNull(assistant.gloss.value)
        words.addToVocabulary()
        val kept = vocabulary.words.value.first { it.word == "元婴" }
        assertEquals(Triple("修仙小说里的境界", FollowSource.TIANAPI.label, words.follow.value!!.entry!!.reading.ifEmpty { words.lookup.value!!.result!!.pinyin.orEmpty() }), Triple(kept.gloss, kept.source, kept.reading))
    }

    /** 还在问就点了收入：先收下，答了再补上释义；原来有释义的不动。 */
    @Test
    fun aWordKeptBeforeTheAnswerArrivesIsFilledIn() {
        val go = java.util.concurrent.CountDownLatch(1)
        withServer(ai = { go.await(); "修士的一个境界" }) { online ->
            val words = model(online = online)
            words.pressText(0, lamp, at(lamp, "船"))
            words.releaseText()
            words.lookupWord("元婴")
            words.followUp()
            words.addToVocabulary()
            fun kept() = vocabulary.words.value.first { it.word == "元婴" }
            assertEquals("", kept().gloss)
            go.countDown()
            waitUntil("补上释义") { kept().gloss.isNotEmpty() }
            assertEquals("修士的一个境界" to "AI", kept().gloss to kept().source)
        }
    }

    /** 只有英文释义的词：点了问汉典，收进生词本的是中文的；开了自动就不用点；查得到中文的不问。 */
    @Test
    fun zdicGivesChineseForAWordWithOnlyEnglish() {
        var go = java.util.concurrent.CountDownLatch(0)
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                asked += ex.requestURI.path
                go.await()
                val word = ex.requestURI.path.substringAfterLast('/')
                val body = (if (word == "研究") ZdicFixture.WORD else "").toByteArray()
                ex.sendResponseHeaders(if (body.isEmpty()) 404 else 200, if (body.isEmpty()) -1 else body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
        try {
            dictionaries.setFollow(FollowSettings())
            val words = model(online = OnlineDicts(base = { "http://127.0.0.1:${server.address.port}/${it.id}" }))
            words.pressText(0, history, at(history, "究"))
            words.releaseText()
            assertTrue(words.lookup.value!!.result!!.brief()!!.english)
            assertNull("没点就不问", words.follow.value)
            words.ask(FollowSource.ZDIC)
            waitUntil("汉典答了") { words.follow.value?.entry != null }
            words.addToVocabulary()
            val kept = vocabulary.words.value.single()
            assertEquals("拿不定主意，来回地想；得意的样子" to "汉典", kept.gloss to kept.source)
            assertEquals("释义换了，读音也用汉典的", "pīn yīn", kept.reading)

            // 还在问就收了：先是英文的，答了换成中文的。
            vocabulary.remove("研究")
            go = java.util.concurrent.CountDownLatch(1)
            words.zdic.forget()
            words.lookupWord("研究")
            words.ask(FollowSource.ZDIC)
            words.addToVocabulary()
            assertEquals("CC-CEDICT", vocabulary.words.value.single().source)
            go.countDown()
            waitUntil("换成中文的") { vocabulary.words.value.single().source == "汉典" }
            assertEquals("pīn yīn", vocabulary.words.value.single().reading)

            // 汉典的整页没写释义（只有康熙、音韵）：用手机里查到的；都没有的也收得进。
            vocabulary.remove("研究")
            words.addZdic(ZdicPage("研究"))
            words.addZdic(ZdicPage("渡"))
            assertEquals(mapOf("研究" to "CC-CEDICT", "渡" to ""), vocabulary.words.value.associate { it.word to it.source })
            vocabulary.remove("研究")
            vocabulary.remove("渡")
            asked.removeAt(0)

            dictionaries.setFollow(FollowSettings(auto = true))
            words.lookupWord("历史")
            waitUntil("自动问了，它没有") { words.follow.value?.none == true }
            assertEquals(listOf("/zdic/研究", "/zdic/历史"), asked.toList())

            PackFixture.installBoth(File(bench.app.filesDir, "dict-packs"))
            words.lookupWord("踌躇")
            assertFalse(words.lookup.value!!.result!!.brief()!!.english)
            assertNull("手机里有中文的，不自动问", words.follow.value)
        } finally {
            server.stop(0)
            dictionaries.setFollow(FollowSettings())
            File(bench.app.filesDir, "dict-packs").deleteRecursively()
        }
    }
}
