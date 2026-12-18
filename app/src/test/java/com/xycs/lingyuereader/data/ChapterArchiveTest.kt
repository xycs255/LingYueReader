package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.AiToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 定稿正文切窗口按 BM25 查（AI 的 search）、查阅次数有上限、审读回查最早写定的（[FactRecall]）。虚构作品《渡灯》。 */
class ChapterArchiveTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun windowsOverlapAndReachTheEnd() {
        assertEquals(listOf(0, 300, 600), Bm25Windows.windows("字".repeat(1_000)))
        assertEquals(listOf(0), Bm25Windows.windows("短短一章"))
        assertTrue(Bm25Windows.windows("  ").isEmpty())
        // 和读书那边的 BM25 是同一套：常见的词几乎不算，少见的词算得多。
        val index = Bm25Windows(listOf("老周在渡口。老周撑船。", "老周说铜钥匙在船舱里。", "林月回家。"))
        assertEquals(1, index.ranked("老周 铜钥匙").first())
        assertTrue(index.ranked("顾长风").isEmpty())
    }

    private fun filler(n: Int) = "老周撑船过河，林月坐在船头看雾。".repeat(n)

    private fun chapters(): List<Pair<WorkChapter, () -> String>> = (1..12).map { n ->
        val text = when (n) {
            7 -> filler(30) + "老周从怀里摸出一把铜钥匙，说是林守仁留下的。" + filler(30)
            else -> filler(60)
        }
        WorkChapter("c$n", "第${n}章", text.length) to { text }
    }

    @Test
    fun searchRanksChapterWindowsByRareWordsAndTagsChapterAndSource() {
        val list = chapters()
        val tools = PackTools(emptyList(), list)
        val hits = tools.run(AiToolCall("1", PackTools.SEARCH, JSONObject().put("query", "老周 铜钥匙")))
        val first = hits.substringBefore("\n\n")
        // 写到铜钥匙的那一段排第一，标明第几章和来源编号；老周到处都有，不占便宜。
        assertTrue(first, first.startsWith("正文 第7章：…") && "铜钥匙" in first)
        assertTrue(first, first.endsWith("[来源 ${ReviewEvidence.ref("C", "c7", list[6].second())}]"))
        assertTrue(hits.split("\n\n").size <= PackTools.MAX_HITS)
        // 叠着的窗口不重复给。
        assertEquals(1, Regex("铜钥匙").findAll(hits).count())
    }

    @Test
    fun eachKindOfLookupHasItsOwnLimitAndRepeatsAreNotRunAgain() {
        val tools = PackTools(listOf(PackDoc("v", PackKind.VOLUME, "第一卷细纲") to "## 第一章\n林月到渡口。"), chapters(), maxReads = 2, maxSearches = 2)
        fun call(name: String, args: JSONObject) = tools.run(AiToolCall("x", name, args))
        assertTrue(call(PackTools.READ_CHAPTER, JSONObject().put("chapter", "1")).startsWith("老周撑船"))
        // 一模一样再读一次：不再读、不算次数。
        assertEquals(PackTools.REPEATED, call(PackTools.READ_CHAPTER, JSONObject().put("chapter", "1")))
        assertTrue(call(PackTools.READ_CHAPTER, JSONObject().put("chapter", "2")).startsWith("老周撑船"))
        assertEquals(PackTools.LIMITED, call(PackTools.READ_CHAPTER, JSONObject().put("chapter", "3")))
        // 搜索另算次数；读设定包不受这两项限制。
        assertFalse(call(PackTools.SEARCH, JSONObject().put("query", "渡口")).startsWith("这一类"))
        assertEquals(PackTools.REPEATED, call(PackTools.SEARCH, JSONObject().put("query", "渡口")))
        assertFalse(call(PackTools.SEARCH, JSONObject().put("query", "雾")).startsWith("这一类"))
        assertEquals(PackTools.LIMITED, call(PackTools.SEARCH, JSONObject().put("query", "铜钥匙")))
        assertTrue(call(PackTools.READ_DOC, JSONObject().put("title", "第一卷细纲")).startsWith("## 第一章"))
        assertEquals(listOf("读正文 第1章", "读正文 第2章", "搜「渡口」", "搜「雾」", "读《第一卷细纲》"), tools.lookups)
        // 默认：正文读 3 次、搜 5 次、一次至多 8 条。
        assertEquals(3, PackTools.MAX_READS)
        assertEquals(5, PackTools.MAX_SEARCHES)
        assertEquals(8, PackTools.MAX_HITS)
    }

    @Test
    fun reviewRecallsWhatWasFirstEstablishedChaptersAgo() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        s.addPackDoc(w.id, PackKind.CHARACTER, "人物档案", "| 人物 | 身份 |\n|---|---|\n| 杜娘 | 渡口茶馆的老板娘 |\n| 林月 | 药铺女儿 |")
        val ids = mutableListOf(w.chapters[0].id)
        repeat(39) { ids += s.addChapter(w.id, w.volumes[0].id)!!.second.id }
        ids.forEachIndexed { i, id ->
            val n = i + 1
            s.renameChapter(w.id, id, "第${n}章")
            val text = when {
                n < 3 -> "林月在药铺里碾药，雾从门缝里钻进来。".repeat(20)
                n == 3 -> "林月推开茶馆的门。杜娘抬起左手招呼她，那只手缺了一根小指，是早年在铁锁关落下的。" + "雾很大。".repeat(40)
                n < 40 -> "杜娘给林月添了茶，说渡口今夜不太平。".repeat(15)
                else -> ""
            }
            if (n < 40) {
                s.saveText(w.id, id, text, count = false)
                s.setStatus(w.id, id, ChapterStatus.FINAL)
            }
        }
        val early = LedgerEntry(kind = LedgerKind.STATE, subject = "杜娘", aspect = "身体", text = "左手缺了一根小指", from = 3,
            quote = "那只手缺了一根小指", chapterId = ids[2], origin = LedgerOrigin.SYNC)
        val late = LedgerEntry(kind = LedgerKind.STATE, subject = "杜娘", aspect = "身体", text = "右腿受了伤，走路发跛", from = 30,
            quote = "杜娘走路有些跛", chapterId = ids[29], origin = LedgerOrigin.SYNC)
        s.applyLedger(w.id, listOf(LedgerOp.Add(early), LedgerOp.Add(late)), "整理")
        val manuscript = "杜娘用双手捧着茶碗递给林月，十根手指都冻得通红。"
        // 账本快照里同一人同一方面只留最新的一条：第 3 章写定的那一条看不到了。
        val snapshot = s.brief(w.id, ids[39], manuscript, confirmedOnly = true, prose = true)?.render(refs = true).orEmpty()
        assertFalse("缺了一根小指" in snapshot)

        val recall = assertNotNullAnd(s.factRecall(w.id, ids[39], manuscript, confirmedOnly = true))
        assertTrue(recall, recall.startsWith(FactRecall.HEADER))
        // 账本里最早的一条和定稿正文里最早写到她的一段，都带审读认得的来源编号。
        assertTrue(recall, "杜娘·身体：左手缺了一根小指" in recall && "[来源 ${ReviewEvidence.ledgerRef(s.ledger(w.id).first { it.from == 3 })}]" in recall)
        val three = s.get(w.id)!!.chapters[2]
        assertTrue(recall, "杜娘 最早写到：第3章「" in recall && "[来源 ${ReviewEvidence.chapter(three, s.text(w.id, three.id)).ref}]" in recall)
        assertFalse(recall, "右腿受了伤" in recall)
        assertTrue(recall.lines().count { it.startsWith("- ") } <= FactRecall.MAX)
        // 来源编号审读能核对：账本那条、第 3 章原文都认。
        val task = ChapterWritingTask("第40章", 40, 1, "", "", "", "", ChapterCard(), emptyList(), emptyList(), emptyList(), true, "fp")
        val evidence = s.reviewEvidence(w.id, ids[39], task)
        assertTrue(evidence.locates(ReviewEvidence.ledgerRef(s.ledger(w.id).first { it.from == 3 }), "那只手缺了一根小指"))
        assertTrue(evidence.locates(ReviewEvidence.chapter(three, s.text(w.id, three.id)).ref, "那只手缺了一根小指"))
        // 第 3 章还没定稿时（项目包只认定稿）：它的正文、它整理进来的那条都不算写定的。
        s.setStatus(w.id, ids[2], ChapterStatus.DRAFT, reason = "改第 3 章")
        val unsettled = s.factRecall(w.id, ids[39], manuscript, confirmedOnly = true).orEmpty()
        assertFalse(unsettled, "缺了一根小指" in unsettled)
        // 正文里没写到谁，就不回查。
        assertNull(s.factRecall(w.id, ids[39], "", confirmedOnly = true))
    }

    @Test
    fun recallLeavesOutWhatChangesAndMarksMisbeliefs() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        val ids = mutableListOf(w.chapters[0].id)
        repeat(39) { ids += s.addChapter(w.id, w.volumes[0].id)!!.second.id }
        ids.dropLast(1).forEachIndexed { i, id ->
            s.saveText(w.id, id, "林月和沈默在渡口说话，老周在船上。".repeat(10), count = false)
            s.setStatus(w.id, id, ChapterStatus.FINAL)
        }
        fun at(n: Int) = ids[n - 1]
        s.applyLedger(w.id, listOf(
            // 误会：林月一开始以为老周是内鬼。
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.KNOW, subject = "林月", text = "老周是内鬼", stance = KnowStance.MISTAKEN, from = 2,
                chapterId = at(2), origin = LedgerOrigin.SYNC)),
            // 位置随时在变；东西会换手；到第 10 章就不成立的伤：最早那条都不该拿来核对。
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.STATE, subject = "沈默", aspect = "位置", text = "在药铺", from = 1,
                chapterId = at(1), origin = LedgerOrigin.SYNC)),
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.STATE, subject = "沈默", aspect = "身体", text = "左肩中了一箭", from = 1, until = 10,
                chapterId = at(1), origin = LedgerOrigin.SYNC)),
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.HOLD, subject = "老周", aspect = "青铜灯", text = "持有", item = true, from = 1,
                chapterId = at(1), origin = LedgerOrigin.SYNC)),
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.HOLD, subject = "老周", aspect = "青铜灯", text = "没有了", item = true, from = 20,
                chapterId = at(20), origin = LedgerOrigin.SYNC)),
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.HOLD, subject = "沈默", aspect = "青铜灯", text = "持有", item = true, from = 20,
                chapterId = at(20), origin = LedgerOrigin.SYNC)),
            // 不大会变的身份照样回查。
            LedgerOp.Add(LedgerEntry(kind = LedgerKind.STATE, subject = "老周", aspect = "身份", text = "渡口的老船工", from = 1,
                chapterId = at(1), origin = LedgerOrigin.SYNC)),
        ), "整理")
        val manuscript = "沈默提着青铜灯走进京城，林月跟在后面，老周守着船，一句话也没说。"
        val recall = assertNotNullAnd(s.factRecall(w.id, at(40), manuscript, confirmedOnly = true))
        val mistaken = s.ledger(w.id).first { it.kind == LedgerKind.KNOW }
        assertTrue(recall, "- 林月以为老周是内鬼（其实不是）（第 2 章起） [来源 ${ReviewEvidence.ledgerRef(mistaken)}]" in recall)
        assertFalse(recall, "林月：老周是内鬼" in recall)
        assertTrue(recall, "老周·身份：渡口的老船工" in recall)
        assertFalse(recall, "在药铺" in recall)
        assertFalse(recall, "左肩中了一箭" in recall)
        assertFalse(recall, "持有" in recall || "在他手里" in recall)
        // 旧账本把“（误会）”写在内容前面的，照样认得是误会。
        val old = LedgerEntry(kind = LedgerKind.KNOW, subject = "林月", text = "（误会）老周是内鬼", from = 2)
        val archive = ChapterArchive.build(emptyList())
        assertEquals("$FACT_LINE${ReviewEvidence.ledgerRef(old)}]", FactRecall.recall(listOf("林月"), listOf(old), archive)!!.lines().last())
    }

    private val FACT_LINE = "- 林月以为老周是内鬼（其实不是）（第 2 章起） [来源 "

    private fun assertNotNullAnd(value: String?): String {
        assertNotNull(value)
        return value!!
    }
}
