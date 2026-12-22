package com.xycs.lingyuereader

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.DuDengBook
import com.xycs.lingyuereader.ai.QuickAsk
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.DigestJob
import com.xycs.lingyuereader.data.FontStore
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.VocabWord
import com.xycs.lingyuereader.data.Vocabulary
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/**
 * 哪些 AI 请求关思考：官方 DeepSeek V4 默认开着思考，按输出价计费。查词、改写检索词、前情、摘要、人物、翻译这类小活关掉；
 * 问答、伴读、体检、开书这类要推理的照服务商默认。都从真正发出去的请求体上看；别的服务商一个字都不多写。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SmallJobsThinkingTest {
    private val bench = ModelBench()
    private val entry = bench.add("渡灯.txt", "第一章 起\n　　林月推开竹门。\n　　船头挂着一盏灯，沈默坐在灯下。\n")
    private val opened = MutableStateFlow<OpenBook?>(OpenBook(entry, bench.library.content(entry)))
    private val official = AiConfig(enabled = true).withKey("sk-test")
    private val ai = FakeAiTransport({ r ->
        when {
            "characters" in r.body -> """{"characters":[{"name":"林月","role":"伙计"}]}"""
            "entries" in r.body -> """{"entries":[{"name":"林月","text":"渡口的伙计。"}]}"""
            else -> "好。"
        }
    })
    private val assistant = AiAssistant(bench.scope, null, AiClient(ai)) { id, name -> bench.library.bookFile(id, name) }.also { it.saveConfig(official) }
    private val book = opened.value!!.forAi()
    private val end = com.xycs.lingyuereader.ai.ReadPos(0, book.content.chapters[0].blocks.lastIndex)

    /** 做一件事，等它发出 [count] 个请求、[done]，返回各请求的 thinking.type（没写是 null）。 */
    private fun thinking(what: String, count: Int = 1, done: () -> Boolean = { true }, start: () -> Unit): List<String?> {
        ai.requests.clear()
        start()
        waitUntil(what) { ai.requests.size >= count && done() }
        return ai.requests.map { JSONObject(it.body).optJSONObject("thinking")?.getString("type") }
    }

    private fun answered() = assistant.session.value?.turns?.lastOrNull()?.loading == false

    @Test
    fun readingChoresDoNotThinkButQuestionsDo() {
        assertEquals("查词释义", listOf("disabled"),
            thinking("释义", done = { assistant.gloss.value?.turn?.loading == false }) { assistant.gloss(book, "竹门", "林月推开竹门。") })
        assertEquals("问这本书：先改写检索词（不想），再回答（照想）", listOf("disabled", null),
            thinking("问书", 2, ::answered) { assistant.startAskBook(book, end); assistant.ask("沈默在哪？") })
        assertEquals("前情提要", listOf("disabled"), thinking("提要", done = ::answered) { assistant.startRecap(book, end) })
        assertEquals("提要后面接着问是问答", listOf(null), thinking("追问", done = ::answered) { assistant.ask("灯是谁挂的？") })
        assertEquals("划选问 AI 是问答", listOf(null), thinking("划选", done = ::answered) {
            assistant.startSelection(book, "一盏灯", "船头挂着一盏灯。", "第一章 起")
            assistant.ask(QuickAsk.DEFAULTS[0])
        })
    }

    @Test
    fun studyChoresDoNotThinkButCompanionAndNotesDo() {
        val marks = MarksModel(bench.clock, bench.library, bench.writes, current = { opened.value }, bench.message).apply { opened(Marks(), null) }
        val study = StudyModel(bench.scope, bench.io, bench.clock, bench.library, assistant, opened, marks)
        assertEquals("章节速读", listOf("disabled"), thinking("速读", done = { !study.summaries.value.running }) { study.buildSummaries(listOf(0)) })
        assertEquals("人物表", listOf("disabled"), thinking("人物", done = { !study.characters.value.running }) { study.buildCharacters(0, end.block) })
        assertEquals("伴读", listOf(null), thinking("伴读", done = { !study.companion.value.loading }) { study.openCompanion(0) })
        marks.addNote(0, end.block, 0, 2, "灯", MarkColor.BLUE)
        assertEquals("读书笔记", listOf(null), thinking("笔记", done = { !study.notes.value.loading }) { study.buildNotes() })
    }

    @Test
    fun translatingAndVocabularyDoNotThink() {
        val translation = TranslationModel(
            bench.scope, bench.io, bench.library,
            SettingsModel(bench.app, bench.scope, bench.io, bench.prefs, FontStore(File(bench.app.filesDir, "fonts")), bench.library::describe, bench.message, convertChanged = {}),
            ChineseViews(bench.app.assets::open), assistant, opened, reload = {}, bench.message,
        )
        assertEquals("翻译", listOf("disabled"),
            thinking("翻译", done = { translation.state.value.running == null }) { translation.translate(0, TranslateTarget.ENGLISH) })

        val store = Vocabulary(File(bench.app.cacheDir, "bench-vocabulary.json").apply { delete() }, bench.clock)
        store.add(VocabWord("竹门", "", "", "林月推开竹门。", entry.id, entry.title, 1))
        val vocabulary = VocabularyModel(bench.scope, bench.io, bench.clock, store, assistant, bench.message).apply { reload() }
        assertEquals("生词例句", listOf("disabled"), thinking("例句", done = { vocabulary.examples.value.isEmpty() }) { vocabulary.example("竹门") })
        assertEquals("补释义", listOf("disabled"), thinking("补释义", done = { !vocabulary.filling.value }) { vocabulary.fillGlosses() })
    }

    @Test
    fun writingChoresDoNotThinkButChecksAndPlanningDo() {
        val du = DuDengBook(File(bench.app.cacheDir, "bench-writing").apply { deleteRecursively() })
        val writing = WritingAi(du.store, assistant, bench.scope) { }
        assertEquals("整理人物", listOf("disabled"), thinking("整理人物") { runBlocking { writing.extractCharacters(du.workId) } })
        assertEquals("章节摘要", listOf("disabled"), thinking("章节摘要") { runBlocking { writing.summarize(du.workId, du.ch[2]) } })

        val runner = WritingTaskRunner(du.store, assistant) { 1_000L }
        fun task(t: WritingTask<*>) = thinking(t.label) { runBlocking { runner.run(t, du.workId, du.ch[2]) } }
        val job = DigestJob(story = true, oldStory = "", newChapters = listOf("第1章" to "林月在渡口等船。"))
        for (t in listOf(WritingTask.WrapUp(), WritingTask.Digest(job), WritingTask.LearnRules(listOf("灯冷冷地亮着。" to "灯亮着。"))))
            assertEquals(t.label, listOf("disabled"), task(t))
        for (t in listOf(WritingTask.StateCheck(), WritingTask.ReaderCheck(), WritingTask.ThreeDirections(), WritingTask.DraftSetting(), WritingTask.FirstVolume(), WritingTask.NextChapters(4)))
            assertEquals(t.label, listOf<String?>(null), task(t))
    }

    /** 别的服务商、自建地址上同名的模型不认这个参数：小活的请求体里也没有它，温度也不带。 */
    @Test
    fun otherProvidersNeverSeeTheSwitch() {
        val others = listOf(
            AiConfig(enabled = true).withPreset(AiPresets.of("qwen")).withKey("k"),
            AiConfig(enabled = true).withPreset(AiPresets.of("kimi")).withKey("k"),
            AiConfig(enabled = true, preset = AiPresets.CUSTOM, baseUrl = "https://other.example/v1", model = AiPresets.DEEPSEEK_V4_PRO).withKey("k"),
            official.copy(model = "deepseek-other"),
        )
        for (c in others) {
            assistant.saveConfig(c)
            assistant.clearGloss()
            ai.requests.clear()
            assistant.gloss(book, "竹门", "林月推开竹门。")
            waitUntil("释义") { ai.requests.size == 1 && assistant.gloss.value?.turn?.loading == false }
            val body = JSONObject(ai.requests.single().body)
            assertFalse(c.model, body.has("thinking"))
            assertFalse(c.model, body.has("temperature"))
        }
    }
}
