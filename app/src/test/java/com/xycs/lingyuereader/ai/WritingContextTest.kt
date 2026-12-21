package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.HandoffPerson
import com.xycs.lingyuereader.data.saveHandoffEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 写作模式 v2 的上下文组装：固定顺序、前缀一字不差、隐藏不发、按本章挑、预算和省略次序，上一章的交接卡、事实边界。
 * 虚构作品《渡灯记》。
 */
class WritingContextTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var book: DuDengBook

    @Before
    fun setUp() {
        book = DuDengBook(tmp.newFolder("writing"))
    }

    private fun write(index: Int, point: Int, ask: String, text: String? = null): ContextRecord {
        val src = book.source(index, text)
        return WritingTask.WritePoint(src.points[point], ask).build(src, book.config)
    }

    @Test
    fun sectionsComeInTheFixedOrderAndTheMessagesAreExactlyTheSections() {
        val r = write(2, 0, "写得紧一点")
        val system = listOf("【写法】", "【设定】", "【状态】", "【前情】").map { r.system.indexOf(it) }
        assertTrue("系统消息里四层都在：$system", system.all { it > 0 })
        assertEquals(system.sorted(), system)
        val user = listOf("【本章要点】", "【这次的任务】", "【本章正文】", "【这次要写的】", "【作者这次的要求】").map { r.user.indexOf(it) }
        assertEquals(0, user.first())
        assertEquals(user.sorted(), user)
        assertEquals(listOf(ContextPart.METHOD, ContextPart.SETTING, ContextPart.STATE, ContextPart.PAST, ContextPart.POINTS,
            ContextPart.TASK, ContextPart.TEXT, ContextPart.POINT, ContextPart.ASK), r.sections.map { it.part })
        // 发出去的就是各块按顺序拼起来的，没有别的字。
        assertEquals(WritingContext.preamble("渡灯记") + r.sections.filter { it.part.system }.joinToString("") { "\n\n" + it.text }, r.system)
        assertEquals(r.sections.filter { !it.part.system }.joinToString("\n\n") { it.text }, r.user)
        assertTrue(r.sections.all { it.tokens > 0 && it.chars == it.text.length })
        // 写法里依次是样章、禁用套话、学到的偏好、口味。
        val method = r.sections.first { it.part == ContextPart.METHOD }.text
        val order = listOf("〔样章 1〕", "冷笑一声", "对白后面少写神态", "冷峻的江湖悬疑", "对白要短").map { method.indexOf(it) }
        assertTrue(order.toString(), order.all { it > 0 } && order == order.sorted())
    }

    @Test
    fun thePrefixIsByteIdenticalWhenOnlyThePointOrTheAskChanges() {
        val a = write(2, 0, "写得紧一点")
        val b = write(2, 1, "多写对白，少写景")
        assertEquals(a.system, b.system)
        assertEquals(a.prefix, b.prefix)
        assertTrue(a.prefix > 0 && a.prefix < a.user.length)
        assertEquals(a.user.substring(0, a.prefix), b.user.substring(0, b.prefix))
        assertNotEquals(a.user, b.user)
        // 不变的那段到任务说明为止，后面紧跟着正文、这次要写的、作者的要求。
        assertTrue(a.user.substring(0, a.prefix).endsWith(a.sections.first { it.part == ContextPart.TASK }.text))
        // 重新读一遍作品（另一次请求）也一字不差：里面没有时间、没有按哈希表的顺序排的东西。
        val again = WritingTask.WritePoint(ChapterPoint("x", "随便一条"), "").build(book.source(2), book.config)
        assertEquals(a.system, again.system)
        assertEquals(a.user.substring(0, a.prefix), again.user.substring(0, again.prefix))
        // 光标后的正文变了，也只变后面。
        val edited = write(2, 0, "写得紧一点", text = "林月站在渡口。\n雨还没停，沈默撑着伞过来。")
        assertEquals(a.system, edited.system)
        assertEquals(a.user.substring(0, a.prefix), edited.user.substring(0, edited.prefix))
    }

    @Test
    fun hiddenSettingsNeverGoBeforeTheirChapterAndGoFromItOn() {
        val secret = "灯主是沈默的师父"
        // 第 3 章（在“隐藏到第 4 章”之前）：不发，记下为什么。
        val before = write(2, 0, "")
        assertFalse(secret in book.sent(before))
        assertTrue(before.hidden.any { it.what == "《灯主之谜》" && "第4章" in it.why })
        // 第 4 章（到了那一章）、第 5 章（之后）：照发。
        assertTrue(secret in book.sent(WritingTask.ThreeDirections().build(book.source(3), book.config)))
        assertTrue(secret in book.sent(WritingTask.ThreeDirections().build(book.source(4), book.config)))
        // 结局那一节、附件、导入过的伏笔表：哪一章都不发。
        listOf(2, 4, 5).forEach { i ->
            val r = WritingTask.ThreeDirections().build(book.source(i), book.config)
            assertFalse("最后灯熄了" in book.sent(r))
            assertFalse("第3章：林月等船" in book.sent(r))
            assertFalse("| 玉佩 |" in book.sent(r))
            assertTrue(r.hidden.any { "结局" in it.what })
            assertTrue(r.skipped.any { it.what == "《卷纲细纲》" } && r.skipped.any { it.what == "《伏笔表》" })
        }
    }

    @Test
    fun aSettingHiddenUntilADeletedChapterStaysHidden() {
        val s = book.store
        val extra = s.addChapter(book.workId, book.volume2)!!.second.id
        s.updatePackDoc(book.workId, book.mysteryDoc) { it.copy(hideUntil = extra) }
        // 隐藏到的这一章在最后：前面几章都不发。
        assertFalse("灯主是沈默的师父" in book.sent(write(2, 0, "")))
        s.deleteChapter(book.workId, extra)
        val work = s.get(book.workId)!!
        val doc = s.pack(book.workId).first { it.id == book.mysteryDoc }
        assertTrue(doc.hideLost(work))
        (0..5).forEach { i ->
            val r = WritingTask.ThreeDirections().build(book.source(i), book.config)
            assertFalse("第 ${i + 1} 章", "灯主是沈默的师父" in book.sent(r))
            assertTrue(r.hidden.any { it.what == "《灯主之谜》" && "不在目录里" in it.why })
        }
    }

    @Test
    fun ledgerSecretsAndLaterFactsNeverGoBeforeTheirReveal() {
        // 第 3 章：林月还不知道沈默的身份（第 4 章才揭开）；杜娘的身世第 5 章才收；老周第 5 章才知道暗道。
        val three = WritingTask.WrapUp().build(book.source(2), book.config)
        val sent = book.sent(three)
        listOf("沈默就是灯主的徒弟", "杜娘是灯主的女儿", "老周知道渡口下面有暗道", "沈默埋下的那封信").forEach { assertFalse(it, it in sent) }
        // 章号说第 2 章就揭开、章 id 说第 5 章：按章 id，还藏着。
        assertFalse("沈默暗中投靠了盐帮" in sent)
        assertTrue(three.hidden.any { "沈默暗中投靠" in it.what && "第5章" in it.why })
        assertTrue(three.hidden.any { "那封信" in it.what && "没写揭晓章" in it.why })
        // 本章要收的伏笔、出场人物的现状照发，带编号。
        assertTrue("玉佩的来历（第 1 章埋）——本章要收" in sent)
        assertTrue("林月·身体：右臂受伤" in sent)
        assertTrue(three.refs.any { it.entry.text == "玉佩的来历" })

        // 第 4 章：林月知道了，秘密照发；杜娘的身世还藏着。
        val four = book.sent(WritingTask.WrapUp().build(book.source(3, "林月推开门。"), book.config))
        assertTrue("沈默就是灯主的徒弟" in four)
        assertFalse("杜娘是灯主的女儿" in four)
        // 第 5 章：都到了（这一章要点写到老周）。
        book.store.saveCard(book.workId, book.ch[4], com.xycs.lingyuereader.data.ChapterCard(points = listOf(ChapterPoint("r1", "老周带林月下暗道"))))
        val five = book.sent(WritingTask.WrapUp().build(book.source(4, "林月推开门。"), book.config))
        listOf("杜娘是灯主的女儿", "老周知道渡口下面有暗道", "沈默暗中投靠了盐帮").forEach { assertTrue(it, it in five) }
        assertFalse("沈默埋下的那封信" in five)
    }

    @Test
    fun settingAndStateArePickedByThePointsAndTheCast() {
        val r = write(2, 0, "")
        val setting = r.sections.first { it.part == ContextPart.SETTING }.text
        // 要点里有林月、沈默，上一章结尾有老周：他们的人物卡在；顾长风、杜娘没出场，不带。
        listOf("渡口茶馆的伙计", "常来喝茶的客人", "茶馆掌柜").forEach { assertTrue(it, it in setting) }
        listOf("京城来的捕头", "对岸染坊").forEach { assertFalse(it, it in setting) }
        // 硬性设定：要点写到渡口，渡口那节在；京城、盐税两大节不沾边，没带。不变量总在。
        assertTrue("渡口在城南" in setting)
        assertFalse("城墙很高" in setting || "盐税每年" in setting)
        assertTrue("灯一旦熄灭就不能再点" in setting)
        assertTrue(r.skipped.any { it.what.startsWith("《硬性设定》") } && r.skipped.any { it.what.startsWith("《人物档案》") })
        // 状态：林月的伤在，顾长风在哪不带。
        val state = r.sections.first { it.part == ContextPart.STATE }.text
        assertTrue("右臂受伤" in state)
        assertFalse("在京城衙门" in state)
        assertTrue(r.skipped.any { it.part == ContextPart.STATE && "无关" in it.why })
        // 写第 6 章（去染坊找杜娘）：杜娘的人物卡在了。
        val six = WritingTask.WritePoint(book.source(5).points[0]).build(book.source(5), book.config)
        assertTrue("对岸染坊" in six.sections.first { it.part == ContextPart.SETTING }.text)
    }

    @Test
    fun overBudgetTrimsInTheDocumentedOrderAndRecordsIt() {
        val src = book.source(5)
        val frame = WritingTask.WritePoint(src.points[0], "写得冷一点").frame(src)
        assertTrue(WritingContext.assemble(src, ContextBudget(100_000), frame).trimmed.isEmpty())
        // 刚好放得下的预算：再少一点，第一个省掉的是往卷的卷摘要。
        var lo = 1_000
        var hi = 100_000
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (WritingContext.assemble(src, ContextBudget(mid), frame).trimmed.isEmpty()) hi = mid else lo = mid + 1
        }
        val tight = WritingContext.assemble(src, ContextBudget(lo - 1), frame)
        assertEquals("「第一卷」的卷摘要", tight.trimmed.single().what)
        assertFalse("第一卷：林月发现渡口的灯" in tight.system)
        assertFalse(tight.over)
        // 少到放不下：能省的都省了，次序照文档；要点、任务、作者的要求、禁用套话、口味一样不少，记下超了。
        val tiny = WritingContext.assemble(src, ContextBudget(500), frame)
        val what = tiny.trimmed.map { it.what }
        fun at(label: String) = what.indexOfFirst { label in it }.also { assertTrue("$label 没省：$what", it >= 0) }
        val order = listOf("卷摘要", "「第3章」的摘要", "《硬性设定》·渡口", "《写作规范》", "全书梗概", "的结尾（缩短）", "〔样章").let { l ->
            l.map { if (it == "〔样章") at("第 1 段样章") else at(it) }
        }
        assertEquals(what.toString(), order.sorted(), order)
        assertTrue(tiny.over)
        listOf("林月过河去染坊找杜娘", "【这次的任务】", "写得冷一点").forEach { assertTrue(it, it in tiny.user) }
        listOf("冷笑一声", "冷峻的江湖悬疑").forEach { assertTrue(it, it in tiny.system) }
        assertTrue("上一章「第5章」的结尾" in tiny.system || tiny.trimmed.none { "第5章" in it.what })
        // 资料上限（字）：只管前四层。
        val capped = WritingContext.assemble(src, ContextBudget(100_000, material = 600), frame)
        assertTrue(capped.trimmed.isNotEmpty())
        assertTrue("林月过河去染坊找杜娘" in capped.user)
    }

    @Test
    fun theChapterTextIsCutFromTheFarEndAndRecorded() {
        val long = "林月数着渡口的船。".repeat(2_000)
        val src = book.source(2, long)
        val r = WritingContext.assemble(src, ContextBudget(6_000), WritingTask.StateCheck().frame(src))
        val text = r.sections.first { it.part == ContextPart.TEXT }.text
        assertTrue(text.endsWith("……（后面还有，没给）"))
        assertTrue(text.startsWith("【本章正文】\n本章正文：\n林月数着渡口的船。"))
        assertTrue(r.trimmed.any { it.part == ContextPart.TEXT && it.chars > 0 })
        // 写下一个要点：留靠近光标的结尾。
        val write = WritingContext.assemble(src, ContextBudget(1_200), WritingTask.WritePoint(src.points[0]).frame(src))
        val before = write.sections.first { it.part == ContextPart.TEXT }.text
        assertTrue(before.contains("\n……"))
        assertTrue(before.endsWith("林月数着渡口的船。"))
        assertTrue(write.trimmed.any { it.part == ContextPart.TEXT })
        // 这次要写的那一条不截。
        assertTrue(src.points[0].text in write.user)
    }

    @Test
    fun bannedPhrasesAreInTheGenerationInstructions() {
        listOf(
            WritingTask.WritePoint(book.source(2).points[0]),
            WritingTask.WriteRest(),
            WritingTask.EditSelection(WritingTask.EditMode.POLISH, 0, 4),
        ).forEach { t ->
            val r = t.build(book.source(2), book.config)
            val task = r.sections.first { it.part == ContextPart.TASK }.text
            assertTrue(t.label, "禁用套话一个都不要用" in task && "「冷笑一声」" in task)
            // 内置的 AI 腔清单（作品开着“查 AI 腔”）也在。
            assertTrue(t.label, "「嘴角勾起」" in task)
        }
        book.store.updateAssist(book.workId) { it.copy(aiCliche = false) }
        val off = WritingTask.WritePoint(book.source(2).points[0]).build(book.source(2), book.config)
        assertFalse("嘴角勾起" in off.user)
        assertTrue("冷笑一声" in off.user)
    }

    @Test
    fun thePreviousChaptersHandoffIsInThePastAndTheAuthorsVersionWins() {
        val head = WritingContext.HANDOFF + "「第2章」："
        // 第 3 章：上一章（第 2 章）没存过交接卡，带本机从它结尾抽的（在场的老周），排在上一章结尾后面。
        val auto = write(2, 0, "")
        val past = auto.sections.first { it.part == ContextPart.PAST }.text
        assertTrue(past, head + "\n在场人物：老周" in past)
        assertTrue(past, past.indexOf("上一章「第2章」的结尾") in 0 until past.indexOf(head))
        // 作者在章纲“交接卡”里改过的那份优先。
        book.store.saveHandoffEdit(book.workId, book.ch[1], ChapterHandoff(
            scene = "茶馆后门", people = listOf(HandoffPerson("老周", "插门闩")), mood = "压着火", open = listOf("今晚谁来过"), hook = "门外有人敲门",
        ))
        val edited = write(2, 0, "")
        val text = edited.sections.first { it.part == ContextPart.PAST }.text
        assertEquals(head + "\n场景：茶馆后门\n在场人物：老周：插门闩\n情绪基调：压着火\n没了结的：今晚谁来过\n章末钩子：门外有人敲门",
            text.substring(text.indexOf(head)))
        // 在系统消息里：同一章换一条要点、换一句要求，一字不差（前缀照样能缓存）。
        assertEquals(edited.system, write(2, 1, "多写对白").system)
        // 第 1 章没有上一章；第 5 章的上一章（第 4 章）没正文、也没存过：都不带。
        assertFalse(WritingContext.HANDOFF in book.sent(WritingTask.ThreeDirections().build(book.source(0), book.config)))
        assertFalse(WritingContext.HANDOFF in book.sent(WritingTask.ThreeDirections().build(book.source(4, "林月推开门。"), book.config)))
    }

    @Test
    fun theHandoffIsTrimmedOnlyInTheLastRoundLikeTheCastsState() {
        // 第 6 章：上一章（第 5 章）结尾在染坊，本机抽出在场的杜娘。
        val src = book.source(5)
        assertEquals(listOf("杜娘"), src.handoff!!.people.map { it.name })
        val frame = WritingTask.WritePoint(src.points[0]).frame(src)
        assertTrue(WritingContext.HANDOFF in WritingContext.assemble(src, ContextBudget(100_000), frame).system)
        // 放不下时最后一档才省它：卷摘要、章摘要、设定、全书梗概、上一章结尾缩短都在它前面。
        val tiny = WritingContext.assemble(src, ContextBudget(500), frame)
        val what = tiny.trimmed.map { it.what }
        val at = what.indexOf("上一章「第5章」的交接卡")
        assertTrue(what.toString(), at >= 0)
        listOf("卷摘要", "全书梗概", "的结尾（缩短）", "《硬性设定》").forEach { l ->
            assertTrue("$l 在交接卡前面省：$what", what.indexOfFirst { l in it } in 0 until at)
        }
        assertFalse(WritingContext.HANDOFF in tiny.system)
    }

    @Test
    fun theFactBoundaryGoesWithThePointsAndIsNeverTrimmed() {
        book.store.updateCard(book.workId, book.ch[1]) { it.copy(boundary = "老周不知道暗道") }
        book.store.updateCard(book.workId, book.ch[2]) { it.copy(boundary = "这一章不过河\n沈默不说出师父的名字") }
        val r = write(2, 0, "")
        val points = r.sections.first { it.part == ContextPart.POINTS }.text
        assertTrue(points, WritingContext.BOUNDARY + "这一章不过河 沈默不说出师父的名字" in points)
        assertTrue(points, "上一章「第2章」的事实边界（接着写不能和它冲突）：老周不知道暗道" in points)
        // 体检、收尾这些写某一章的任务也带；排章纲这种不是写某一章的不带要点一节。
        assertTrue("这一章不过河" in WritingTask.StateCheck().build(book.source(2), book.config).user)
        // 本章要点一节不省：预算再紧也在。
        val src = book.source(2)
        val tiny = WritingContext.assemble(src, ContextBudget(500), WritingTask.WritePoint(src.points[0]).frame(src))
        assertTrue(tiny.over)
        assertTrue("这一章不过河" in tiny.user && "老周不知道暗道" in tiny.user)
        // 空着就不写这一行。
        book.store.updateCard(book.workId, book.ch[1]) { it.copy(boundary = "") }
        book.store.updateCard(book.workId, book.ch[2]) { it.copy(boundary = " ") }
        assertFalse("事实边界" in book.sent(write(2, 0, "")))
    }

    @Test
    fun theBudgetFollowsTheModelAndTheMaterialLimit() {
        val assist = book.store.assist(book.workId)
        val deepseek = ContextBudget.of(book.config, assist, 2_000)
        assertEquals(32_000, deepseek.input)
        assertEquals(null, deepseek.material)
        val local = ContextBudget.of(book.config.copy(preset = AiPresets.LOCAL), assist, 2_000)
        assertEquals(8_000, local.input)
        val claude = ContextBudget.of(book.config.copy(preset = "claude", protocol = AiProtocol.ANTHROPIC), assist.copy(knowledgeLimit = 30_000), 2_000)
        assertEquals(40_000, claude.input)
        assertEquals(30_000, claude.material)
        assertTrue(claude.tokens("林月") > deepseek.tokens("林月"))
    }
}
