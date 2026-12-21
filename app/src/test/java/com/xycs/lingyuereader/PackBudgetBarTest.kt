package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.AiProtocol
import com.xycs.lingyuereader.data.ChapterCard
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 设定包页“AI 每次带多少”（[WritingAi.packBudget]）：用虚构作品《渡灯》的设定包，再加几十万字的大设定，
 * 看按哪一章算、知识库放不下的标出来、几十万字也算得快、同一版直接用记着的、设定包一改就重算。不发请求。
 * 以前还拿编辑器里旧的“AI 写”真正发出去的系统提示逐段核对（PackBudgetRequestTest）；旧写正文删了（写作模式 v2 第 7 步），
 * 这个数怎么对上写作台要等设定包页重做（第 7 步最后一个 PR）。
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

    @Test
    fun theBarCountsTheLatestChapterAndTheFixturePackFits() {
        val b = budget()
        assertEquals("按最近写的这一章算", "第3章 空船", b.chapterTitle)
        assertTrue(b.briefChars > 0 && b.proseChars >= b.briefChars)
        assertTrue(b.slices.single { it.kind == PackKind.INSTRUCTION }.chars > 0)
        // 小设定包：知识库放得下，没有截掉的。
        assertTrue(b.knowledgeChars in 1..b.knowledgeLimit)
        assertTrue(b.misses.toString(), b.misses.none { it.whole })
    }

    @Test
    fun aBigPackShowsWhatDoesNotFitAndIsQuickToCount() {
        // 两份大设定，一共三十多万字，都标常用：知识库放不下。
        store.addPackDoc(workId, PackKind.CANON, "北岸地理", bigCanon(260))
        store.addPackDoc(workId, PackKind.REFERENCE, "渡口旧事", bigCanon(200), always = true)
        val total = store.pack(workId).sumOf { store.packText(workId, it.id).length }
        assertTrue("设定包 $total 字", total >= 300_000)

        // 量的是真正从头算的一次：放掉记着的设定包（切块、二元组、挑好的资料），换一个没算过的实例。
        store.trimMemory()
        writing = WritingAi(store, ai, scope) { }
        val started = System.nanoTime()
        val b = budget()
        val cold = (System.nanoTime() - started) / 1_000_000

        // 放不下的：大的常用文档改成按需查，标出来、说明为什么；本章资料里截短的段落也列出来。
        val whole = b.misses.filter { it.whole }
        assertTrue(b.misses.toString(), whole.any { it.title == "北岸地理" } || whole.any { it.title == "渡口旧事" })
        whole.forEach { assertTrue(it.reason, "知识库上限" in it.reason && it.chars > 100_000) }
        assertTrue(b.knowledgeChars <= b.knowledgeLimit)
        b.misses.filter { !it.whole }.forEach { m -> assertTrue(m.reason, "本章资料上限" in m.reason) }

        // 设定包刚读进来、挑资料都要算的一次，几十万字也在 3 秒内（这台机器上实测几百毫秒）；同一版再算直接用记着的。
        println("设定包 $total 字，从头算一次 $cold 毫秒")
        assertTrue("算一次 $cold 毫秒", cold < 3_000)
        val again = System.nanoTime()
        assertEquals(b, budget())
        assertTrue("再算一次", (System.nanoTime() - again) / 1_000_000 < 50)

        // 设定包一改就重算：新加一份写作规范，写作规范那段变长。
        val before = b.slices.firstOrNull { it.kind == PackKind.STYLE }?.chars ?: 0
        store.addPackDoc(workId, PackKind.STYLE, "补充规范", "对白里不用“不由得”。")
        val after = budget()
        assertTrue((after.slices.firstOrNull { it.kind == PackKind.STYLE }?.chars ?: 0) > before)
    }
}
