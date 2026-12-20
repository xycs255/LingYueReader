package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.BlockAnchor
import com.xycs.lingyuereader.data.LedgerConflict
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.PendingBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 写作模式 v2 各个 AI 任务读回答：好的、只对一半的、乱写的，都不崩、说清楚。虚构作品《渡灯记》。 */
class WritingTasksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var book: DuDengBook

    @Before
    fun setUp() {
        book = DuDengBook(tmp.newFolder("writing"))
    }

    private val garbage = listOf("", "   ", "好的", "{", "{\"x\":", "[1,2]", "```json\n{\"options\": 3}\n```", "null", "\u0000\uFFFF")

    private fun <T> sent(task: WritingTask<T>, index: Int = 2, text: String? = null) = task.build(book.source(index, text), book.config)

    @Test
    fun writePointReadsProseAndFlagsProblems() {
        val t = WritingTask.WritePoint(book.source(2).points[0])
        val r = sent(t)
        val good = t.parse("```\n林月把灯往里挪了挪。\n\n沈默没有回头。\n```", r)
        assertTrue(good.ok)
        assertEquals("林月把灯往里挪了挪。\n沈默没有回头。", good.value)
        val partial = t.parse("林月冷笑一声。〔状2〕\n沈默没有回头。", r)
        assertTrue(partial.partial)
        assertEquals("林月冷笑一声。\n沈默没有回头。", partial.value)
        assertTrue(partial.problems.any { "冷笑一声" in it } && partial.problems.any { "状态编号" in it })
        val long = t.parse("雨。".repeat(1_000), r)
        assertTrue(long.problems.any { "写长了" in it })
        garbage.filter { it.isBlank() }.forEach { assertEquals("AI 没有写出正文", t.parse(it, r).error) }
    }

    @Test
    fun writeRestSplitsOneBlockPerPoint() {
        val t = WritingTask.WriteRest()
        val r = sent(t)
        assertTrue("【要点 1】林月在渡口等船，遇见沈默" in r.user)
        val good = t.parse("【要点 1】\n林月看见了船。\n【要点 2】\n沈默说起玉佩。\n【要点 3】\n门外有人敲门。", r)
        assertTrue(good.ok)
        assertEquals(listOf("p1", "p2", "p3"), good.value!!.map { it.pointId })
        assertEquals("沈默说起玉佩。", good.value[1].text)
        val partial = t.parse("先说一句。\n【要点 2】\n沈默说起玉佩。\n【要点 9】\n多写的。\n[要点 1]\n林月看见了船。", r)
        assertTrue(partial.partial)
        assertEquals(listOf(1, 2), partial.value!!.map { it.number })
        assertTrue(partial.problems.any { "要点 3】没写" in it } && partial.problems.any { "要点 9" in it } && partial.problems.any { "前面多了" in it })
        val unmarked = t.parse("林月看见了船。\n沈默说起玉佩。", r)
        assertNull(unmarked.value)
        assertTrue("分块" in unmarked.error!!)
        garbage.forEach { assertNotNull(t.parse(it, r).error) }
        // 都写完了：组装时就说清楚。
        book.store.updateCard(book.workId, book.ch[2]) { c -> c.copy(points = c.points!!.map { it.copy(done = true) }) }
        assertEquals("本章要点都写完了", assertThrows(AiException::class.java) { sent(WritingTask.WriteRest()) }.message)
        // 只剩一条：没写标记也算那一条。
        book.store.updateCard(book.workId, book.ch[2]) { c -> c.copy(points = c.points!!.mapIndexed { i, p -> p.copy(done = i != 2) }) }
        val one = WritingTask.WriteRest().let { it.parse("门外有人敲门。", sent(it)) }
        assertEquals("p3", one.value!!.single().pointId)
    }

    @Test
    fun rewriteBlockGivesTheBlockAndItsPlace() {
        val block = PendingBlock("b1", pointId = "p2", anchor = BlockAnchor("林月站在渡口。\n", "雨还没停。", 8), text = "沈默说起玉佩的事。")
        val t = WritingTask.RewriteBlock(block, "让沈默少说两句")
        val r = sent(t)
        assertTrue("要重写的这一块：\n沈默说起玉佩的事。" in r.user)
        assertTrue("第 2 条：两人谈起玉佩的来历" in r.user)
        assertTrue("让沈默少说两句" in r.user)
        assertTrue(t.parse("沈默只看了玉佩一眼。", r).ok)
        assertTrue(t.parse("沈默说起玉佩的事。", r).problems.any { "一字不差" in it })
        garbage.filter { it.isBlank() }.forEach { assertNotNull(t.parse(it, r).error) }
    }

    @Test
    fun editSelectionReturnsTheReplacementForAnInlineDiff() {
        val text = book.store.text(book.workId, book.ch[2])
        val start = text.indexOf("雨还没停")
        val t = WritingTask.EditSelection(WritingTask.EditMode.EXPAND, start, start + 4)
        val r = sent(t)
        assertTrue("要改的文字：\n雨还没停" in r.user && "扩写" in r.user)
        val good = t.parse("修改后：雨还没停，檐下的水一串串往下掉。", r)
        assertEquals(WritingTask.Replacement(start, start + 4, "雨还没停", "雨还没停，檐下的水一串串往下掉。"), good.value)
        assertTrue(good.ok)
        assertTrue(t.parse("雨还没停", r).problems.any { "没改动" in it })
        assertEquals("AI 没有改出东西", t.parse("", r).error)
        garbage.forEach { t.parse(it, r) }
        assertThrows(AiException::class.java) { sent(WritingTask.EditSelection(WritingTask.EditMode.POLISH, 5, 9_999)) }
        assertThrows(AiException::class.java) { sent(WritingTask.EditSelection(WritingTask.EditMode.CUSTOM, 0, 2)) }
    }

    @Test
    fun threeDirectionsMustBeDistinct() {
        val t = WritingTask.ThreeDirections()
        val r = sent(t)
        val good = t.parse("""好的：{"options":[
            {"title":"夜渡","what":"林月独自撑船过河，在对岸撞见杜娘烧信。","end":"信纸上有沈默的名字。"},
            {"title":"敲门","what":"门外是京城来的捕头，要搜茶馆。","end":"老周把账本塞进灶膛。"},
            {"title":"灯灭","what":"渡口的灯忽然灭了，沈默不见了。","end":"林月在水边捡到他的伞。"}]}""", r)
        assertTrue(good.problems.toString(), good.ok)
        assertEquals(3, good.value!!.options.size)
        val same = "林月在渡口等船，遇见沈默，两人谈起玉佩。"
        val partial = t.parse("""{"options":[{"title":"一","what":"$same","end":"停在门外。"},{"title":"二","what":"$same","end":"停在门外。"}]}""", r)
        assertTrue(partial.partial)
        assertEquals(listOf(0 to 1), partial.value!!.similar)
        assertTrue(partial.problems.any { "只给了 2 个" in it } && partial.problems.any { "太像" in it })
        assertTrue(t.parse("""{"options":[{"title":"","what":"","end":""}]}""", r).error!!.isNotEmpty())
        garbage.forEach { assertNotNull(it, t.parse(it, r).error) }
    }

    @Test
    fun stateCheckCitesTheTextAndTheLedgerEntry() {
        val text = "林月站在渡口，右臂一点也不疼，抬手就把船桨举了起来。"
        val t = WritingTask.StateCheck()
        val r = sent(t, text = text)
        val tag = r.refs.first { it.entry.text == "右臂受伤" }.tag
        val good = t.parse("""{"issues":[{"quote":"抬手就把船桨举了起来","ref":"$tag","problem":"林月右臂有伤，举不起船桨。"}]}""", r)
        assertTrue(good.ok)
        val issue = good.value!!.single()
        assertEquals("抬手就把船桨举了起来", text.substring(issue.range))
        assertEquals(book.store.ledger(book.workId).first { it.text == "右臂受伤" }.id, issue.entryId)
        val partial = t.parse("""{"issues":[{"quote":"抬手就把船桨举了起来","ref":"〔$tag〕","problem":"举不起"},
            {"quote":"林月飞上了天","ref":"$tag","problem":"编的"},{"quote":"右臂一点也不疼","ref":"状99","problem":"编号不对"},
            {"quote":"右臂","ref":"$tag","problem":""}, 3]}""", r)
        assertEquals(1, partial.value!!.size)
        assertEquals(4, partial.problems.size)
        assertTrue(partial.problems.any { "找不到" in it } && partial.problems.any { "状99" in it })
        assertTrue(t.parse("""{"issues":[]}""", r).ok)
        garbage.forEach { assertNotNull(it, t.parse(it, r).error) }
    }

    @Test
    fun checksAndWrapStillSendTheStateOnASmallContextModel() {
        // 32K 的局域网模型：自动预算 8000，体检、收尾给正文留的 9000 超过了预算，只留三分之一，状态照样发得出去。
        val local = book.config.copy(preset = AiPresets.LOCAL)
        val text = "林月站在渡口，右臂一点也不疼。\n她把玉佩翻过来，背面刻着杜字。"
        listOf(WritingTask.StateCheck(), WritingTask.ReaderCheck(), WritingTask.WrapUp()).forEach { t ->
            val r = t.build(book.source(2, text), local)
            assertEquals(8_000, r.budget.input)
            assertTrue(t.label, "右臂受伤" in r.system && "玉佩的来历" in r.system)
            assertTrue(t.label, text in r.user)
        }
        // 预算宽的模型：照旧留 9000，不受影响。
        assertEquals(32_000, WritingTask.StateCheck().build(book.source(2, text), book.config).budget.input)
    }

    @Test
    fun readerCheckAsksThreeThingsWithQuotes() {
        val text = "林月站在渡口。\n门外有人敲了三下。"
        val t = WritingTask.ReaderCheck()
        val r = sent(t, text = text)
        val good = t.parse("""{"hook":{"line":"敲门声留住了人","quote":"门外有人敲了三下。"},
            "payoff":{"line":"这一章没给什么满足","quote":"林月站在渡口。"},"pacing":{"line":"太短","quote":"林月站在渡口"}}""", r)
        assertTrue(good.problems.toString(), good.ok)
        assertEquals("门外有人敲了三下。", good.value!!.hook!!.quote)
        val partial = t.parse("""{"hook":{"line":"敲门声","quote":"不存在的句子"},"pacing":{"line":"太短","quote":"林月站在渡口"}}""", r)
        assertTrue(partial.partial)
        assertNull(partial.value!!.payoff)
        assertNull(partial.value.hook!!.range)
        assertTrue(partial.problems.any { "爽点" in it } && partial.problems.any { "找不到" in it })
        garbage.forEach { assertNotNull(it, t.parse(it, r).error) }
    }

    @Test
    fun wrapUpProposalsApplyThroughTheLedgerAfterConfirmation() {
        val s = book.store
        val text = "林月把玉佩翻过来，背面刻着杜字。\n沈默终于开口：“我师父死在这个渡口。”\n林月右臂的伤好了。"
        val t = WritingTask.WrapUp()
        val r = sent(t, text = text)
        val jade = r.refs.first { it.entry.text == "玉佩的来历" }.tag
        val arm = r.refs.first { it.entry.text == "右臂受伤" }.tag
        val answer = """{"summary":"林月在渡口看清了玉佩背面的字，沈默说出师父死在渡口。",
            "updates":[
              {"op":"close","ref":"$jade","quote":"背面刻着杜字"},
              {"op":"add","kind":"知情","subject":"林月","text":"沈默的师父死在渡口","quote":"我师父死在这个渡口"},
              {"op":"add","kind":"伏笔","text":"玉佩背面的杜字","quote":"背面刻着杜字"},
              {"op":"end","ref":"$arm","quote":"林月右臂的伤好了"},
              {"op":"close","ref":"$arm"},
              {"op":"add","kind":"天气","text":"下雨"},
              {"op":"fly","ref":"$jade"}],
            "next":["林月过河去找杜娘","沈默跟在后面"]}"""
        val result = t.parse(answer, r)
        assertTrue(result.partial)
        val p = result.value!!
        assertEquals(4, p.updates.size)
        assertEquals(3, result.problems.size)
        assertEquals(listOf("林月过河去找杜娘", "沈默跟在后面"), p.next)
        assertEquals(listOf("伏笔·玉佩的来历：已回收", "林月：沈默的师父死在渡口", "新伏笔：玉佩背面的杜字", "林月·身体：不再是“右臂受伤”"), p.updates.map { it.label })

        // 作者勾了第 1、2、4 条（新伏笔没勾），一次写进账本，能按章撤。
        val before = s.ledger(book.workId)
        val added = p.commit(s, book.workId, listOf(0, 1, 3))
        assertEquals(1, added)
        val after = s.ledger(book.workId)
        val jadeEntry = after.first { it.text == "玉佩的来历" }
        assertTrue(jadeEntry.done)
        assertEquals(3, jadeEntry.closed)
        assertEquals(book.ch[2], jadeEntry.closedId)
        assertEquals("背面刻着杜字", jadeEntry.quote)
        val know = after.first { it.text == "沈默的师父死在渡口" }
        assertEquals(LedgerKind.KNOW, know.kind)
        assertEquals(3, know.from)
        assertEquals(book.ch[2], know.fromId)
        assertEquals(book.ch[2], know.chapterId)
        assertEquals("我师父死在这个渡口", know.quote)
        assertEquals(book.ch[2], after.first { it.text == "右臂受伤" }.untilId)
        assertFalse(after.any { it.text == "玉佩背面的杜字" })
        // 第 3 章写好以后，第 4 章的状态里玉佩不再算开着，林月的伤也不在了。
        val four = WritingTask.WritePoint(com.xycs.lingyuereader.data.ChapterPoint("x", "林月过河")).build(book.source(3), book.config)
        assertFalse("右臂受伤" in four.system)
        assertFalse("玉佩的来历" in four.system)
        assertTrue("沈默的师父死在渡口" in four.system)
        // 按章撤回：回到收尾前的样子。
        assertTrue(s.revertChapterSync(book.workId, book.ch[2]) > 0)
        assertEquals(before.map { it.copy(updatedAt = 0) }.toSet(), s.ledger(book.workId).map { it.copy(updatedAt = 0) }.toSet())

        // 提议以后账本里那一条被改过：整批不写，不拿旧的覆盖。
        val again = t.parse(answer, sent(t, text = text)).value!!
        s.applyLedger(book.workId, listOf(LedgerOp.Update(s.ledger(book.workId).first { it.text == "玉佩的来历" }.copy(text = "玉佩的来历（改）"))), "作者改")
        val count = s.ledger(book.workId).size
        assertThrows(LedgerConflict::class.java) { again.commit(s, book.workId, again.updates.indices.toList()) }
        assertEquals(count, s.ledger(book.workId).size)
        assertEquals(0, again.commit(s, book.workId, emptyList()))

        // 读不懂的：不崩。
        garbage.forEach { assertNotNull(it, t.parse(it, r).error) }
        val onlySummary = t.parse("""{"summary":"只写了摘要"}""", r)
        assertTrue(onlySummary.partial)
        assertTrue(onlySummary.value!!.updates.isEmpty())
        assertNull(t.parse("""{"summary":"","updates":[],"next":[]}""", r).value)
    }

    @Test
    fun theWrapKindsAcceptNamesAndLabels() {
        assertEquals(LedgerKind.STATE, WritingTask.WrapUp.kindOf("STATE"))
        assertEquals(LedgerKind.STATE, WritingTask.WrapUp.kindOf("人物状态"))
        assertEquals(LedgerKind.PROMISE, WritingTask.WrapUp.kindOf("新伏笔"))
        assertNull(WritingTask.WrapUp.kindOf("天气"))
        // 新加的条目照记来源章，原句没对上的不记原句。
        val add = WritingTask.StateUpdate.Add(LedgerEntry(kind = LedgerKind.EVENT, text = "渡口塌了")).op("c", 7) as LedgerOp.Add
        assertEquals(7, add.entry.from)
        assertEquals("c", add.entry.fromId)
    }

    @Test
    fun aTrimmedStateEntryHasNoTagAndAnIssueCitingItIsDropped() {
        val text = "林月站在渡口，右臂一点也不疼，抬手就把船桨举了起来。"
        val src = book.source(2, text)
        val t = WritingTask.StateCheck()
        val frame = t.frame(src)
        val full = WritingContext.assemble(src, ContextBudget(100_000), frame)
        assertTrue(full.trimmed.none { it.part == ContextPart.STATE })
        // 资料上限（字）一点点收紧，到状态里省掉了几条、还留着几条为止。
        val tight = (20_000 downTo 0 step 20).asSequence().map { WritingContext.assemble(src, ContextBudget(100_000, material = it), frame) }
            .first { r -> r.trimmed.any { it.part == ContextPart.STATE } && r.refs.isNotEmpty() }
        val n = tight.refs.size
        assertTrue(n < full.refs.size)
        // 编号按留下的几条重排：〔状1〕到〔状n〕，发出去的状态里正好是这几个编号，refs 记的也是这几条。
        assertEquals((1..n).map { "状$it" }, tight.refs.map { it.tag })
        val state = tight.sections.first { it.part == ContextPart.STATE }.text
        assertEquals(tight.refs.map { it.tag }.toSet(), Regex("〔(状\\d+)〕").findAll(state).map { it.groupValues[1] }.toSet())
        assertTrue(tight.refs.all { it.label in state })
        val gone = full.refs.filter { f -> tight.refs.none { it.entry.id == f.entry.id } }
        assertTrue(gone.isNotEmpty())
        gone.forEach { g -> assertFalse(g.entry.text, g.entry.text in state) }
        // 记录（AI 记录里存的那份）也只有发出去的。
        assertEquals(tight.refs.map { it.tag }, tight.summary().refs.map { it.first })
        // 引了一条没发出去的（按全部编号它本来有号）：对不上，不要。
        val cited = t.parse("""{"issues":[{"quote":"抬手就把船桨举了起来","ref":"状${n + 1}","problem":"引了省掉的那条"}]}""", tight)
        assertTrue(cited.value.orEmpty().isEmpty())
        assertTrue(cited.problems.toString(), cited.problems.any { "状${n + 1}" in it })
        // 引留下的那几条照收。
        val kept = t.parse("""{"issues":[{"quote":"抬手就把船桨举了起来","ref":"状1","problem":"对不上"}]}""", tight)
        assertEquals(tight.refs[0].entry.id, kept.value!!.single().entryId)
    }

    @Test
    fun draftSettingSplitsTheSectionsAndSaysWhatWasLeftOut() {
        val t = WritingTask.DraftSetting(pitch = "渡口茶馆的伙计追查一盏夜里自己亮起来的灯")
        val r = sent(t)
        assertTrue("卖点：渡口茶馆的伙计追查一盏夜里自己亮起来的灯" in r.user)
        assertTrue(listOf("【总纲】", "【主角】", "【主要人物】", "【世界】").all { it in r.user })
        assertTrue("开书不是写某一章：不放本章要点", r.sections.none { it.part == ContextPart.POINTS })
        val good = t.parse("【总纲】\n## 主线\n林月追查渡口的灯。\n【主角】\n## 林月\n茶馆伙计，说话快。\n" +
            "【主要人物】\n## 沈默\n话少的茶客。\n## 老周\n胆小的掌柜。\n【世界】\n## 渡口\n入夜就没有船。", r)
        assertTrue(good.problems.toString(), good.ok)
        assertEquals(SettingPart.entries, good.value!!.map { it.part })
        assertEquals("## 沈默\n话少的茶客。\n## 老周\n胆小的掌柜。", good.value[2].text)
        // 只对一半：前面多了话、节名换了说法、不是要的节、写了两遍、空的、缺了一节。
        val partial = t.parse("好的，下面是设定。\n【总纲】\n林月追查渡口的灯。〔状2〕\n[配角]\n## 杜娘\n嗓门大。\n【天气】\n多雨。\n" +
            "【总纲】\n又写一遍。\n【主角】\n\n", r)
        assertTrue(partial.partial)
        assertEquals(listOf(SettingPart.OUTLINE, SettingPart.CAST), partial.value!!.map { it.part })
        assertEquals("林月追查渡口的灯。", partial.value[0].text)
        listOf("前面多了", "【天气】不是这次要起草的", "【总纲】写了两遍", "【主角】是空的", "【世界】没写").forEach { w ->
            assertTrue("$w：${partial.problems}", partial.problems.any { w in it })
        }
        // 重写一节：没写节名，整段算这一节。
        val one = WritingTask.DraftSetting(listOf(SettingPart.WORLD))
        val single = one.parse("```\n## 渡口\n渡口在城南，入夜就没有船。\n```", sent(one))
        assertEquals("## 渡口\n渡口在城南，入夜就没有船。", single.value!!.single().text)
        assertEquals(SettingPart.WORLD, single.value.single().part)
        // 乱写的：不崩，说清楚。
        assertTrue("分节" in t.parse("林月追查渡口的灯。", r).error!!)
        garbage.forEach { assertNotNull(it, t.parse(it, r).error) }
        assertEquals(SettingPart.CAST, SettingPart.of("人物"))
        assertEquals(SettingPart.WORLD, SettingPart.of(" 世界观 "))
        assertNull(SettingPart.of("天气"))
        assertThrows(AiException::class.java) { WritingTask.DraftSetting(emptyList()).frame(book.source(2)) }
    }

    @Test
    fun firstVolumeReadsOneLinePerChapter() {
        val t = WritingTask.FirstVolume(count = 3, pitch = "渡口的灯")
        val r = sent(t)
        assertTrue("排 3 章" in r.user && "第k章：" in r.user && "卖点：渡口的灯" in r.user)
        assertTrue(r.sections.none { it.part == ContextPart.POINTS })
        val good = t.parse("第1章：林月在渡口等船\n第2章：沈默来喝茶，说起玉佩\n第3章：门外有人敲门", r)
        assertTrue(good.problems.toString(), good.ok)
        assertEquals(listOf(1, 2, 3), good.value!!.map { it.number })
        assertEquals("沈默来喝茶，说起玉佩", good.value[1].text)
        // 只对一半：开头的客套、中文章号、光写数字、重复的、编号外的、混进来的状态编号。
        val partial = t.parse("好的，第一卷如下：\n第一章：林月在渡口等船\n2. 沈默来喝茶\n第2章：又写一遍\n第9章：多出来的\n- 第三章 〔状1〕门外有人敲门", r)
        assertTrue(partial.partial)
        assertEquals(listOf("林月在渡口等船", "沈默来喝茶", "门外有人敲门"), partial.value!!.map { it.text })
        listOf("1 行不是章纲", "第 2 章写了两遍", "第 9 章不在", "状态编号").forEach { w -> assertTrue("$w：${partial.problems}", partial.problems.any { w in it }) }
        // 没写章号：按先后算；“1990 年”这样的开头不当章号。
        val bare = t.parse("1990 年，林月在渡口等船\n沈默来喝茶", r)
        assertEquals(listOf(1, 2), bare.value!!.map { it.number })
        assertEquals("1990 年，林月在渡口等船", bare.value[0].text)
        assertTrue(bare.problems.any { "没有写章号" in it } && bare.problems.any { "少了 1 章：第 3 章" in it })
        // 读不出：不崩。
        listOf("", "   ", "```\n```", "第1章：\n第2章：").forEach { assertNotNull(it, t.parse(it, r).error) }
        garbage.forEach { val g = t.parse(it, r); assertTrue(it, g.error != null || g.problems.isNotEmpty()) }
        assertThrows(AiException::class.java) { WritingTask.FirstVolume(count = 0).frame(book.source(2)) }
    }

    @Test
    fun nextChaptersContinueFromTheGivenChapter() {
        val outline = "第1章「第1章」：林月擦桌子（已收尾）\n第2章「第2章」：（还没有要点）（在写）"
        val t = WritingTask.NextChapters(first = 3, count = 2, outline = outline)
        val r = sent(t)
        assertTrue("已有的章纲" in r.user && outline in r.user && "第 3 到第 4 章" in r.user)
        assertTrue(r.sections.none { it.part == ContextPart.POINTS })
        assertEquals("章纲·接下来 2 章", t.label)
        val good = t.parse("第3章：林月在渡口等船\n第4章：沈默说起玉佩", r)
        assertTrue(good.ok)
        assertEquals(listOf(3, 4), good.value!!.map { it.number })
        val partial = t.parse("第1章：重排了前面的\n第3章：林月在渡口等船", r)
        assertEquals(listOf(3), partial.value!!.map { it.number })
        assertTrue(partial.problems.any { "第 1 章不在这次要排的第 3 到第 4 章里" in it } && partial.problems.any { "少了 1 章：第 4 章" in it })
        assertNotNull(t.parse("第1章：都在范围外", r).error)
    }
}
