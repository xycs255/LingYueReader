package com.xycs.lingyuereader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 写正文时带的本章资料：不带后面章节的细纲、后面卷的细纲、全书结局和“只有作者知道的”；别的路径照旧。 */
class ProseBriefTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val volume = """
        # 第一卷 雾渡 细纲
        本卷四十章，卷末老周被带走。
        ### 第3章 空船
        事实：林月到渡口，船上没人；沈默赶来。
        ### 第4章 盐引
        事实：白先生在黑水湾换走账本。
        ### 第10章 夜航
        事实：顾长风在夜里截住沈默。
    """.trimIndent()
    private val second = "# 第二卷 漕影 细纲\n### 第50章 盐账\n事实：顾北山套出林月的腰牌，有人被沉河。\n"
    private val outline = "# 总纲\n## 主线\n林月追查父亲失踪。\n## 结局\n林守仁为保女儿自愿入狱，沈默留在青石镇。\n"
    private val canon = """
        # 世界设定
        ## 铁锁关沉船案
        十年前一艘官盐船在铁锁关沉没，三十七人遇难，其中有杜娘的丈夫。此案是全书最后的谜底。第12章顾长风在渡口叛帮。
        ## 漕帮
        漕帮总舵在白沙渡，见玉如见少当家；杜娘的茶馆在渡口边上。
    """.trimIndent()
    private val people = """
        ## 林月
        - 想要：找到父亲。
        - 变化：从只想找爹，到为整个镇子提灯。
        ## 老周
        - 说话：先咳一声。第九章战死。
        ## 沈默
        - 说话：半句话。
        ## 杜娘
        - 说话：先损人再帮人。
    """.trimIndent()
    private val seen = """
        | 章 | 人物 | 知道什么 |
        | --- | --- | --- |
        | 第2章 | 林月 | 老周约她卯时见 |
        | 第20章 | 林月 | 沈默是朝廷暗探 |
        | 第21章 | 林守仁 | 老周还活着 |
    """.trimIndent()

    private val docs = listOf(
        PackDoc("o", PackKind.OUTLINE, "总纲") to outline,
        PackDoc("v1", PackKind.VOLUME, "第一卷细纲") to volume,
        PackDoc("v2", PackKind.VOLUME, "第二卷细纲") to second,
        PackDoc("w", PackKind.CANON, "世界设定") to canon,
        PackDoc("c", PackKind.CHARACTER, "人物档案") to people,
        PackDoc("a", PackKind.AWARENESS, "察觉表") to seen,
    )
    private val card = "林月到渡口，杜娘说老周走了，沈默赶来。铁锁关的旧事。"

    @Test
    fun proseMaterialStopsAtThisChapter() {
        val b = ChapterBriefs.build(docs, "", card, chapter = 3, volume = 1, ahead = false)
        val text = b.render(prose = true)!!
        // 后面章节的细纲、后面卷的细纲、全书结局都不在。
        listOf("白先生在黑水湾换走账本", "顾长风在夜里截住沈默", "顾北山套出林月的腰牌", "自愿入狱", "卷末老周被带走").forEach { assertFalse(it, it in text) }
        // 设定里写到后面的句子、写谜底的句子、人物后来怎样的条目去掉，其余留着。
        assertTrue("三十七人遇难" in text)
        assertFalse("全书最后的谜底" in text)
        assertFalse("第12章顾长风在渡口叛帮" in text)
        assertTrue("想要：找到父亲" in text)
        assertFalse("为整个镇子提灯" in text)
        assertFalse("战死" in text)
        // 只有作者知道的（结局、后文走向）不带。
        assertTrue(b.hidden.isEmpty())
        assertFalse("只有作者知道" in text)
        // 人物还不知道的：只说出场人物的，不带章号。
        assertTrue("林月还不知道：沈默是朝廷暗探" in text)
        assertFalse("老周还活着" in text)
        assertFalse("第20章" in text)
        // 开头一句只说这是什么资料，不讲“以前面的为准”。
        assertTrue(text.startsWith("写第 3 章用得上的资料"))
        assertFalse("以前面的为准" in text)
    }

    @Test
    fun otherPathsStillSeeEverything() {
        val b = ChapterBriefs.build(docs, "", card, chapter = 3, volume = 1)
        val text = b.render()!!
        assertTrue("以前面的为准" in text)
        assertTrue("第20章" in text)
        assertTrue(b.hidden.any { "第九章战死" in it })
    }

    @Test
    fun theStoreBuildsProseMaterialFromTheCreateStageOnly() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        s.addChapter(w.id, w.volumes[0].id)
        val (_, three) = s.addChapter(w.id, w.volumes[0].id)!!
        s.renameChapter(w.id, three.id, "第3章 空船")
        docs.forEach { (d, t) -> s.addPackDoc(w.id, d.kind, d.title, t) }
        s.addPackDoc(w.id, PackKind.INSTRUCTION, "章节审读提示词", "审读时核对出处。")
        s.saveCard(w.id, three.id, ChapterCard(facts = card, beats = "林月到渡口\n杜娘开门"))
        val prose = s.brief(w.id, three.id, "", limit = 6_000, prose = true)!!.render(prose = true)!!
        assertFalse("审读时核对出处" in prose)
        assertFalse("白先生在黑水湾换走账本" in prose)
        assertTrue("杜娘" in prose)
        // 不写正文的路径照旧拿到全部。
        assertTrue("第20章" in s.brief(w.id, three.id)!!.render()!!)
    }

    private fun state(who: String, aspect: String, text: String, from: Int) =
        LedgerEntry(kind = LedgerKind.STATE, subject = who, aspect = aspect, text = text, from = from, origin = LedgerOrigin.IMPORT)

    /** 任务卡最后的“不可违背”：出场人物到上一章为止最新的位置、身体、身份，持有的东西，还不知道的事；最多 8 条，每条不超过 60 字。 */
    @Test
    fun hardFactsComeFromTheLedgerUpToTheLastChapter() {
        val ledger = listOf(
            state("林月", "位置", "在药铺", 1),
            state("林月", "位置", "在渡口", 2),
            state("林月", "情绪", "心里发慌", 2),
            state("杜娘", "身体", "左手缺了一根小指", 1),
            state("沈默", "身份", "自称药材商，" + "来历说得含糊，".repeat(10), 1),
            // 这一章才成立的（设定包里写的本章去向）不算“到上一章为止”。
            state("老周", "位置", "被带去白沙渡", 3),
            LedgerEntry(kind = LedgerKind.HOLD, subject = "林月", aspect = "半张药方", text = "持有", item = true, from = 1, origin = LedgerOrigin.IMPORT),
            LedgerEntry(kind = LedgerKind.KNOW, subject = "林月", text = "老周是父亲托付的人", from = 9, origin = LedgerOrigin.IMPORT),
        )
        val b = ChapterBriefs.build(docs, "", card, chapter = 3, volume = 1, ahead = false, ledger = ledger)
        val hard = b.hardFacts()
        assertTrue(hard.toString(), "林月·位置：在渡口" in hard && "杜娘·身体：左手缺了一根小指" in hard)
        assertTrue(hard.toString(), hard.any { it.startsWith("林月·半张药方：") })
        assertTrue(hard.toString(), "林月还不知道：老周是父亲托付的人" in hard)
        // 察觉表里写明的“还不知道”也算。
        assertTrue(hard.toString(), "林月还不知道：沈默是朝廷暗探" in hard)
        assertFalse(hard.toString(), hard.any { "在药铺" in it || "心里发慌" in it || "白沙渡" in it })
        assertTrue(hard.all { it.length <= ChapterBrief.HARD_LINE })
        assertTrue(hard.toString(), hard.any { it.startsWith("沈默·身份：自称药材商") && it.endsWith("…") })
        assertTrue(hard.size <= ChapterBrief.HARD)
        // 条数有上限时各类轮着取：状态、持有、还不知道的各有一条。
        val three = b.hardFacts(3)
        assertEquals(3, three.size)
        assertTrue(three.toString(), three[1].startsWith("林月·半张药方：") && "还不知道" in three[2])
        // 没有账本也没有察觉表：空的，任务卡里不出这一节。
        assertTrue(ChapterBriefs.build(docs.filter { it.first.kind != PackKind.AWARENESS }, "", card, chapter = 3, volume = 1, ahead = false).hardFacts().isEmpty())
    }

    /** 写正文：故事至今、卷摘要（收尾时才更新）放在每章不一样的开头前面；审读、普通路径照旧。设定包页按段算的字数对得上。 */
    @Test
    fun storySoFarComesBeforeThePerChapterHead() {
        val layers = PastLayers("林月追查父亲失踪，渡口一带暗流涌动。", listOf(VolumeLayer("v0", "第零卷 序", "林守仁离家，药方被撕成两半。")))
        val b = ChapterBriefs.build(docs, "", card, chapter = 3, volume = 1, ahead = false, layers = layers,
            summaries = listOf(ChapterSummary(2, "第2章 茶钱", "杜娘转述老周的话。")))
        val prose = b.render(prose = true)!!
        assertTrue(prose, prose.startsWith(ChapterBrief.LAYERS_HEAD + "\n林月追查父亲失踪"))
        assertTrue(prose.indexOf("【第零卷 序（卷摘要）】") < prose.indexOf("写第 3 章用得上的资料"))
        // 最近几章的章摘要每章不一样，照旧在开头后面。
        assertTrue(prose.indexOf("写第 3 章用得上的资料") < prose.indexOf("杜娘转述老周的话"))
        assertEquals(1, Regex("林月追查父亲失踪").findAll(prose).count())
        // 拆成段的连起来就是发出去的；故事至今、卷摘要仍按项算。
        assertEquals(prose, b.renderParts(prose = true).joinToString("") { it.text }.trim())
        assertEquals(2, b.renderParts(prose = true).takeWhile { it.key != BriefPart.Key.HEAD }.count { it.key == BriefPart.Key.ITEM })
        // 不写正文的路径不变：开头在最前。
        assertTrue(b.render()!!.startsWith("下面是写第 3 章"))
    }

    /** 写作规范太长时，系统提示开头那份不看出场人物（每章一样）；写到这一章出场人物、开头没放进去的小节随本章资料带。 */
    @Test
    fun styleSectionsAboutTheCastMoveIntoTheBrief() {
        val voice = "# 称谓与语气\n" + listOf("林月", "沈默", "老周", "杜娘", "顾长风").joinToString("\n") { n ->
            "## $n\n" + "${n}说话的样子：" + "短句，少用语气词。".repeat(300)
        }
        val style = PackDoc("sv", PackKind.VOICE, "称谓与语气") to voice
        val head = ChapterBriefs.styleFor(listOf(style), emptyList(), ChapterBriefs.STYLE_LIMIT)
        // 不看出场人物：两章拿到的开头一字不差。
        assertEquals(head, ChapterBriefs.styleFor(listOf(style), emptyList(), ChapterBriefs.STYLE_LIMIT))
        assertTrue(voice.length > ChapterBriefs.STYLE_LIMIT && "林月说话的样子" !in head && "顾长风说话的样子" in head)
        val withStyle = docs + style
        val b = ChapterBriefs.build(withStyle, "", "林月到渡口。", chapter = 3, volume = 1, limit = 16_000, ahead = false,
            proseStyle = ChapterBriefs.STYLE_LIMIT)
        val item = b.items.single { it.group == "写作规范" }
        assertTrue(item.text, item.text.startsWith("【称谓与语气（节选）】\n## 称谓与语气 › 林月\n林月说话的样子"))
        assertFalse(item.text, "沈默" in item.text || "顾长风" in item.text)
        // 开头已经放了的小节不重复带。
        assertFalse(ChapterBriefs.build(withStyle, "", "顾长风到渡口。", chapter = 3, volume = 1, limit = 16_000, ahead = false,
            proseStyle = ChapterBriefs.STYLE_LIMIT).items.any { it.group == "写作规范" })
        // 规范整份放得进开头：本章资料里不再带。
        val small = PackDoc("s2", PackKind.STYLE, "写作规范") to "## 林月\n短句。"
        assertFalse(ChapterBriefs.build(docs + small, "", "林月到渡口。", chapter = 3, volume = 1, ahead = false,
            proseStyle = ChapterBriefs.STYLE_LIMIT).items.any { it.group == "写作规范" })
    }
}
