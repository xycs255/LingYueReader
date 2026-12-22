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
import com.xycs.lingyuereader.testing.waitUntil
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

/** 整章翻译译好一批存一批：断网、停下以后已译好的留着，再点只补没译的。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class TranslationResumeTest {
    private val bench = ModelBench()
    /** 六段，每段一千来字：甲乙一批、丙丁一批、戊己一批。 */
    private fun text(vararg first: String) = "第一章 起\n" + first.joinToString("") { "　　$it，" + "夜".repeat(1000) + "。\n" }
    private val names = listOf("甲", "乙", "丙", "丁", "戊", "己")
    private val entry = bench.add("长夜.txt", text(*names.toTypedArray()))
    private val opened = MutableStateFlow<OpenBook?>(OpenBook(entry, bench.library.content(entry)))
    private var reloads = 0

    /** 请求里有这一段就断线、就先等着、就漏掉不译。 */
    @Volatile private var failAt: String? = null
    @Volatile private var holdAt: String? = null
    @Volatile private var skip: String? = null
    private val gate = CountDownLatch(1)
    /** 第几轮：译文里带上，看得出是哪轮译的。 */
    @Volatile private var round = 1
    private val ai = FakeAiTransport({ request ->
        PARA.findAll(request.body).filter { it.groupValues[2] != skip }.joinToString("\n") { "[[${it.groupValues[1]}]] $round${it.groupValues[2]}" }
    }, beforePiece = { request, _ ->
        if (holdAt?.let { sent(request.body).contains(it) } == true) gate.await()
        if (failAt?.let { sent(request.body).contains(it) } == true) throw IOException("连接断开")
    })
    private val translation = TranslationModel(
        bench.scope, bench.io, bench.library,
        SettingsModel(bench.app, bench.scope, bench.io, bench.prefs, FontStore(File(bench.app.filesDir, "fonts")), bench.library::describe, bench.message, convertChanged = {}),
        ChineseViews(bench.app.assets::open),
        AiAssistant(
            bench.scope,
            AiStore(bench.app).apply { save(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:9/v1", model = "chat")) },
            AiClient(ai),
        ) { id, name -> bench.library.bookFile(id, name) },
        opened, reload = { reloads++ }, bench.message,
    )
    private val file = bench.library.bookFile(entry.id, AiTranslate.FILE)

    /** 一次请求里发了哪些段。 */
    private fun sent(body: String) = PARA.findAll(body).map { it.groupValues[2] }.toList()
    private val asked get() = ai.requests.map { sent(it.body) }

    /** 盘上存着的译文，按段的先后；断网以后重新打开这本书看到的也是它。 */
    private fun saved() = AiTranslate.read(file).chapters[0]?.second.orEmpty().toSortedMap().values.toList()

    private fun translate(target: TranslateTarget = TranslateTarget.ENGLISH) {
        ai.requests.clear()
        translation.translate(0, target)
        waitUntil("这一轮停下") { ai.requests.isNotEmpty() && translation.state.value.running == null }
    }

    @Test
    fun aBrokenConnectionKeepsTheFinishedBatchesAndTheNextTryOnlySendsTheRest() {
        failAt = "丙"
        translate()
        assertEquals(listOf(listOf("甲", "乙"), listOf("丙", "丁")), asked)
        assertEquals("第一批已经付过钱，留着", listOf("1甲", "1乙"), saved())
        val error = translation.state.value.error.orEmpty()
        assertTrue(error, "连接" in error || "网络" in error)
        assertTrue(error, "2 段" in error)
        assertFalse("没译完不能提示已翻译", bench.said.any { it.startsWith("已翻译") })
        assertEquals("译出来的接到正文后面", 1, reloads)

        failAt = null
        round = 2
        translate()
        assertEquals("只补没译的", listOf(listOf("丙", "丁"), listOf("戊", "己")), asked)
        assertEquals(listOf("1甲", "1乙", "2丙", "2丁", "2戊", "2己"), saved())
        assertNull(translation.state.value.error)
        assertEquals("已翻译本章", bench.said.last())
    }

    @Test
    fun stoppingKeepsTheFinishedBatchesToo() {
        holdAt = "丙"
        translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil("第二批发出去") { ai.requests.size == 2 }
        assertEquals("第一批译好就存了", listOf("1甲", "1乙"), saved())
        translation.cancel()
        assertNull(translation.state.value.running)
        gate.countDown() // 真的请求这时已断开，不会再有回答
        waitUntil("译出来的接到正文后面") { reloads == 1 }
        holdAt = null
        round = 2
        translate()
        assertEquals("只补没译的", listOf(listOf("丙", "丁"), listOf("戊", "己")), asked)
        assertEquals(listOf("1甲", "1乙", "2丙", "2丁", "2戊", "2己"), saved())
    }

    @Test
    fun leavingTheAppKeepsTheFinishedBatches() {
        holdAt = "丙"
        translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil("第二批发出去") { ai.requests.size == 2 }
        translation.reset() // 换了书、退出
        gate.countDown()
        assertEquals(listOf("1甲", "1乙"), saved())
        assertEquals(0, reloads)
    }

    @Test
    fun anotherLanguageReplacesTheOldOneOnlyAsItArrives() {
        translate()
        val old = names.map { "1$it" }
        assertEquals(old, saved())

        round = 2
        failAt = "甲"
        translate(TranslateTarget.VERNACULAR)
        assertEquals("一批都没译出来：旧的原样留着", old, saved())

        failAt = "丙"
        translate(TranslateTarget.VERNACULAR)
        assertEquals("译出一批换一批", listOf("2甲", "2乙", "1丙", "1丁", "1戊", "1己"), saved())

        failAt = null
        round = 3
        translate(TranslateTarget.VERNACULAR)
        assertEquals("接着换没换完的", listOf(listOf("丙", "丁"), listOf("戊", "己")), asked)
        assertEquals(listOf("2甲", "2乙", "3丙", "3丁", "3戊", "3己"), saved())
    }

    @Test
    fun aFinishedChapterIsTranslatedAgainInFullAndCanAlsoStopHalfway() {
        translate()
        round = 2
        failAt = "丙"
        translate()
        assertEquals(listOf(listOf("甲", "乙"), listOf("丙", "丁")), asked)
        assertEquals(listOf("2甲", "2乙", "1丙", "1丁", "1戊", "1己"), saved())
        failAt = null
        round = 3
        translate()
        assertEquals("接着重译剩下的", listOf(listOf("丙", "丁"), listOf("戊", "己")), asked)
    }

    @Test
    fun afterTheTextChangedOnlyTheChangedParagraphsAreSentAndTheirOldTranslationGoes() {
        translate()
        val refreshed = bench.add("长夜新版.txt", text("甲", "乙", "庚", "丁", "戊", "己"))
        opened.value = OpenBook(entry, bench.library.content(refreshed))
        translation.contentChanged(entry.id)
        round = 2
        failAt = "庚"
        translate()
        assertEquals(listOf(listOf("庚")), asked)
        failAt = null
        translate()
        assertEquals(listOf(listOf("庚")), asked)
        assertEquals(listOf("1甲", "1乙", "2庚", "1丁", "1戊", "1己"), saved())
    }

    @Test
    fun aParagraphTheModelLeftOutIsSentAloneNextTime() {
        skip = "丁"
        translate()
        assertEquals("已翻译本章，有 1 段没译出来", bench.said.last())
        skip = null
        round = 2
        translate()
        assertEquals(listOf(listOf("丁")), asked)
        assertEquals(listOf("1甲", "1乙", "1丙", "2丁", "1戊", "1己"), saved())
    }

    @Test
    fun whenABatchCannotBeSavedNothingMoreIsSent() {
        File(file.parentFile, file.name + ".tmp").mkdirs() // 写临时文件的位置被占住
        translate()
        assertEquals("存不下就停，接着译也是白花钱", 1, asked.size)
        assertTrue(translation.state.value.error, "没能保存" in translation.state.value.error.orEmpty())
        assertFalse(file.exists())
    }

    @Test
    fun aFileFromAnOlderVersionStillReadsAndIsTranslatedAgainInFull() {
        AiTranslate.write(file, Translations(target = TranslateTarget.ENGLISH, chapters = mapOf(0 to ("第一章 起" to mapOf(0 to "旧甲", 1 to "旧乙")))))
        failAt = "丙"
        translate()
        assertEquals(listOf("甲", "乙"), asked.first())
        assertEquals(listOf("1甲", "1乙"), saved())
    }

    private companion object {
        val PARA = Regex("""\[\[(\d+)]] (.)""")
    }
}
