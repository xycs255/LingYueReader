package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiProtocol
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.ai.ContextPart
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.WritingContext
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.PackBudget
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 设定包页“AI 每次带多少”（[WritingAi.packBudget]）：用虚构作品《渡灯》的设定包，再加几十万字的大设定，
 * 看按哪一章算、和写作台在这一章点“写”时组装出来的请求一字不差、放不下省掉的设定按文档列出来、几十万字也算得快、
 * 作者设了资料上限就跟着省。不发请求。
 */
class PackBudgetBarTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var store: WorkStore
    private lateinit var writing: WritingAi
    private lateinit var ai: AiAssistant
    private var workId = ""
    private var chapterId = ""

    private fun res(path: String): String =
        requireNotNull(javaClass.getResourceAsStream("/prose-fixture/$path")) { "缺少 $path" }.use { it.readBytes().decodeToString() }

    @Before
    fun setUp() {
        ai = AiAssistant(scope, null, AiClient { _ -> error("不该发请求") }, bookFile = { _, _ -> null })
        ai.saveConfig(AiConfig(enabled = true, preset = AiPresets.DEEPSEEK, protocol = AiProtocol.OPENAI, baseUrl = "https://api.deepseek.com",
            model = AiPresets.DEEPSEEK_V4_PRO, keys = mapOf(AiPresets.DEEPSEEK to "sk-test")))
        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        workId = w.id
        val volume = w.volumes[0].id
        store.renameChapter(workId, w.chapters[0].id, "第1章 雾渡")
        val ch2 = store.addChapter(workId, volume)!!.second.id
        store.renameChapter(workId, ch2, "第2章 茶钱")
        chapterId = store.addChapter(workId, volume)!!.second.id
        store.renameChapter(workId, chapterId, "第3章 空船")
        listOf(
            "工作说明" to PackKind.INSTRUCTION, "正文创作提示词" to PackKind.INSTRUCTION, "总纲" to PackKind.OUTLINE, "不变量" to PackKind.INVARIANT,
            "第一卷细纲" to PackKind.VOLUME, "世界设定" to PackKind.CANON, "人物档案" to PackKind.CHARACTER, "察觉表" to PackKind.AWARENESS,
            "伏笔表" to PackKind.FORESHADOW, "写作规范" to PackKind.STYLE, "称谓与语气" to PackKind.VOICE, "检查规则" to PackKind.RULES,
        ).forEach { (name, kind) -> store.addPackDoc(workId, kind, name, res("pack/$name.md")) }
        store.saveText(workId, w.chapters[0].id, res("ch1.txt").trim(), count = false)
        store.saveText(workId, ch2, res("ch2.txt").trim(), count = false)
        store.saveCard(workId, chapterId, ChapterCard(
            facts = "卯时林月到渡口，老周的船拴在桩上但船上没人；沈默赶来，两人在船舱夹板里找到另半张药方。",
            boundary = "本章不到白沙渡。", pov = "林月", hook = "河上传来漕帮的号子。",
        ))
        store.saveText(workId, chapterId, res("ch1.txt").trim().take(300), count = false)
        writing = WritingAi(store, ai, scope) { }
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    /** 几十万字的虚构设定：每节写到林月、渡口，有的节很长（本章资料里会被截短）。 */
    private fun bigCanon(sections: Int): String = buildString {
        repeat(sections) { i ->
            append("## 渡口北岸第").append(i + 1).append("处\n")
            val line = "林月记得渡口北岸第${i + 1}处有一间茶棚，杜娘每天卯时开门，老周的船从这里出发去对岸。"
            repeat(if (i % 7 == 0) 60 else 8) { append(line) }
            append("\n\n")
        }
    }

    private fun budget(): PackBudget = runBlocking { writing.packBudget(workId) }

    /** 写作台在这一章点“写”（光标在章末、写下一条没写的要点）时会发的那一份。 */
    private fun deskSends(): ContextRecord {
        val src = WritingContext.gather(store, workId, chapterId)
        val point = src.points.first { !it.done }
        return runBlocking { WritingTaskRunner(store, ai).prepare(WritingTask.WritePoint(point), workId, chapterId) }
    }

    @Test
    fun theBarIsTheRequestTheDeskWouldSend() {
        val b = budget()
        assertEquals("按最近写的这一章算", "第3章 空船", b.chapterTitle)
        // 和写作台真发的是同一份：系统消息、用户消息、各块一字不差。
        val sent = deskSends()
        assertEquals(sent.system, b.record!!.system)
        assertEquals(sent.user, b.record!!.user)
        assertEquals(sent.sections, b.sections)
        assertEquals(sent.inputTokens, b.inputTokens)
        assertEquals(sent.budget.input, b.budgetTokens)
        // 条上的“资料”是写法、设定、状态、前情四层，就是系统消息里那几块。
        assertEquals(sent.sections.filter { it.part.system }.sumOf { it.chars }, b.materialChars)
        assertTrue(b.sections.map { it.part }.containsAll(listOf(ContextPart.SETTING, ContextPart.PAST, ContextPart.POINTS, ContextPart.TASK)))
        // 小设定包：没有省掉的设定；资料上限是自动。
        assertTrue(b.misses.toString(), b.misses.isEmpty())
        assertNull(b.materialLimit)
    }

    @Test
    fun aBigPackShowsWhatDoesNotFitAndIsQuickToCount() {
        // 两份大设定，一共三十多万字，每节都写到林月、渡口：和本章沾边，挑得上，放不下。
        store.addPackDoc(workId, PackKind.CANON, "北岸地理", bigCanon(260))
        store.addPackDoc(workId, PackKind.REFERENCE, "渡口旧事", bigCanon(200), always = true)
        val total = store.pack(workId).sumOf { store.packText(workId, it.id).length }
        assertTrue("设定包 $total 字", total >= 300_000)

        // 量的是真正从头算的一次：放掉记着的设定包（切块、二元组），换一个没算过的实例。
        store.trimMemory()
        writing = WritingAi(store, ai, scope) { }
        val started = System.nanoTime()
        val b = budget()
        val cold = (System.nanoTime() - started) / 1_000_000

        // 放不下的：按文档归，省了几节、多少字，和写作台那一次“放不下，省掉的”是同一批。
        assertTrue(b.misses.toString(), b.misses.any { it.title == "北岸地理" })
        b.misses.forEach { assertTrue(it.toString(), it.sections > 0 && it.chars > 0) }
        val sent = deskSends()
        assertEquals(sent.trimmed, b.record!!.trimmed)
        assertTrue(b.inputTokens <= b.budgetTokens)

        // 设定包刚读进来、切块都要算的一次，几十万字也在 3 秒内。
        println("设定包 $total 字，从头算一次 $cold 毫秒")
        assertTrue("算一次 $cold 毫秒", cold < 3_000)

        // 设定包一改就跟着变：作者设了资料上限，省得更多。
        store.updateAssist(workId) { it.copy(knowledgeLimit = 30_000) }
        val after = budget()
        assertEquals(30_000, after.materialLimit)
        assertTrue("${after.materialChars} < ${b.materialChars}", after.materialChars < b.materialChars)
        assertTrue(after.record!!.trimmed.size > b.record!!.trimmed.size)
    }
}
