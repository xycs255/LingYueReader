package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 账本格式 2：条目带章 id（[LedgerIds]），格式 1 照读；补章 id；备份里旧版 App 也读得懂的那一份。 */
class LedgerIdsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 旧版（格式 1）认的字段：备份里的账本条目只能有这些，旧版 App 才恢复得了。 */
    private val formatOneFields = setOf(
        "id", "kind", "text", "subject", "aspect", "from", "volume", "until", "payoff", "done", "closed",
        "via", "secret", "quote", "chapterId", "origin", "updatedAt", "lastAdvanced", "state", "recheck", "before", "delta", "item",
        "stance", "correctedIn", "correctedQuote",
    )

    /** 《渡灯记》三章，章名里不写第几章：章号按目录顺序。 */
    private fun threeChapters(s: WorkStore): Pair<Work, List<String>> {
        val w = s.create("渡灯记")
        val first = w.chapters.single().id
        s.renameChapter(w.id, first, "渡口")
        val second = s.addChapter(w.id, w.volumes.single().id, "灯市")!!.second.id
        val third = s.addChapter(w.id, w.volumes.single().id, "归舟")!!.second.id
        return s.get(w.id)!! to listOf(first, second, third)
    }

    @Test
    fun formatOneLedgersStillReadAndWritesAreFormatTwo() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val (w, _) = threeChapters(s)
        val file = File(root, "works/${w.id}/ledger.json")
        val old = JSONObject().put("format", 1).put("entries", JSONArray().put(
            JSONObject().put("id", "e1").put("kind", "STATE").put("text", "在渡口").put("subject", "林月").put("from", 1).put("updatedAt", 3)))
        file.writeText(old.toString())
        val entries = s.ledger(w.id)
        assertEquals(listOf("在渡口"), entries.map { it.text })
        assertNull(entries.single().fromId)
        // 没有 format 的更旧的账本也读。
        file.writeText(JSONObject().put("entries", old.getJSONArray("entries")).toString())
        assertEquals(entries, s.ledger(w.id))

        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(kind = LedgerKind.EVENT, text = "灯市失火", from = 2))), "加一条")
        val written = JSONObject(file.readText())
        assertEquals(2, written.getInt("format"))
        // 历史版本里存的改之前的样子也读得回来。
        assertEquals(entries, s.ledgerVersion(w.id, s.ledgerVersions(w.id).first().at))
    }

    @Test
    fun chapterIdsRoundTripAndBadIdsRejectTheWholeLedger() {
        val e = LedgerEntry(id = "e", kind = LedgerKind.PROMISE, text = "玉佩的来历", from = 1, payoff = 3, fromId = "c1", payoffId = "c3")
        assertEquals(e, LedgerEntry.fromJson(e.toJson()))
        assertEquals(listOf(e), StoryLedger.parse(StoryLedger.toJson(listOf(e)).toString()))
        val stripped = e.toJson(chapterIds = false)
        assertTrue(stripped.keys().asSequence().all { it in formatOneFields })
        val bad = e.toJson().put("fromId", "不是 id")
        assertTrue(runCatching { StoryLedger.parse(JSONObject().put("format", 2).put("entries", JSONArray().put(bad)).toString()) }.isFailure)
        assertTrue(runCatching { LedgerEntry.fromJson(e.toJson().put("untilId", 7)) }.isFailure)
    }

    @Test
    fun fillMapsNumbersToChaptersAndLeavesTheRestAlone() {
        val s = WorkStore(tmp.newFolder())
        val (w, ids) = threeChapters(s)
        val cards = mapOf(ids[2] to ChapterCard(plan = "12"))
        val entries = listOf(
            LedgerEntry(id = "a", kind = LedgerKind.STATE, text = "在渡口", from = 1, until = 2),
            LedgerEntry(id = "b", kind = LedgerKind.PROMISE, text = "玉佩", from = 2, payoff = 12, closed = 12, done = true),
            // 只知道第几卷：映不上。
            LedgerEntry(id = "c", kind = LedgerKind.KNOW, text = "沈默知道了", volume = 2),
            // 章号超出目录：映不上，章号不动。
            LedgerEntry(id = "d", kind = LedgerKind.EVENT, text = "后来的事", from = 40),
            // 已经有的章 id 不动（哪怕和现在的目录对不上）。
            LedgerEntry(id = "e", kind = LedgerKind.EVENT, text = "挪过的", from = 1, fromId = "kept-id"),
            LedgerEntry(id = "f", kind = LedgerKind.EVENT, text = "一开始就成立"),
        )
        val filled = LedgerIds.fill(entries, w, cards)
        assertEquals(ids[0], filled[0].fromId)
        assertEquals(ids[1], filled[0].untilId)
        assertEquals(ids[1], filled[1].fromId)
        // 细纲章号写着 12 的那一章：按细纲章号认。
        assertEquals(ids[2], filled[1].payoffId)
        assertEquals(ids[2], filled[1].closedId)
        assertSame(entries[2], filled[2])
        assertNull(filled[3].fromId)
        assertEquals(40, filled[3].from)
        assertSame(entries[4], filled[4])
        assertSame(entries[5], filled[5])
        // 章号一律不动。
        assertEquals(entries.map { listOf(it.from, it.until, it.payoff, it.closed, it.volume) },
            filled.map { listOf(it.from, it.until, it.payoff, it.closed, it.volume) })
        // 补过一次就不再变。
        assertEquals(filled, LedgerIds.fill(filled, w, cards))
    }

    @Test
    fun fillFollowsTheNumbersPinnedWhenAChapterMoved() {
        val s = WorkStore(tmp.newFolder())
        val (w, ids) = threeChapters(s)
        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(id = "x", kind = LedgerKind.EVENT, text = "灯市失火", from = 2))), "加一条")
        // 把第 2 章“灯市”挪到最后：章号会变的章先把原章号写进细纲章号（numberPins），账本的“第 2 章”仍指灯市。
        s.moveChapterTo(w.id, ids[1], w.volumes.single().id, 2)
        val moved = s.get(w.id)!!
        assertEquals(listOf(ids[0], ids[2], ids[1]), moved.chapters.map { it.id })
        assertEquals("2", s.card(w.id, ids[1]).plan)
        assertEquals(1, s.fillLedgerIds(w.id))
        assertEquals(ids[1], s.ledger(w.id).single().fromId)
    }

    @Test
    fun storeFillsOnceWithAHistoryVersionAndTheOldNumbersStay() {
        val s = WorkStore(tmp.newFolder())
        val (w, ids) = threeChapters(s)
        s.applyLedger(w.id, listOf(
            LedgerOp.Add(LedgerEntry(id = "a", kind = LedgerKind.STATE, text = "在渡口", subject = "林月", from = 1)),
            LedgerOp.Add(LedgerEntry(id = "b", kind = LedgerKind.EVENT, text = "后来的事", from = 40)),
        ), "导入")
        val before = s.ledger(w.id)
        val versions = s.ledgerVersions(w.id).size
        assertEquals(1, s.fillLedgerIds(w.id))
        val after = s.ledger(w.id)
        assertEquals(ids[0], after.single { it.id == "a" }.fromId)
        assertEquals(before.map { it.copy(fromId = null) }, after.map { it.copy(fromId = null) })
        assertEquals(versions + 1, s.ledgerVersions(w.id).size)
        assertEquals(LedgerIds.LABEL, s.ledgerVersions(w.id).first().label)
        assertEquals(before, s.ledgerVersion(w.id, s.ledgerVersions(w.id).first().at))
        // 再打开一次：补不了的那条（超出目录）不再记历史。
        assertEquals(0, s.fillLedgerIds(w.id))
        assertEquals(versions + 1, s.ledgerVersions(w.id).size)
        // 没有账本的作品什么都不写。
        val empty = s.create("空的")
        assertEquals(0, s.fillLedgerIds(empty.id))
        assertTrue(s.ledgerVersions(empty.id).isEmpty())
    }

    @Test
    fun fillingIdsKeepsEarlierChapterSyncsRevertable() {
        val s = WorkStore(tmp.newFolder())
        val (w, ids) = threeChapters(s)
        s.applyLedgerByChapter(w.id, listOf(ChapterLedgerOps(ids[0], 1, "整理第 1 章", listOf(
            LedgerOp.Add(LedgerEntry(id = "a", kind = LedgerKind.STATE, text = "在渡口", subject = "林月", from = 1, chapterId = ids[0], origin = LedgerOrigin.SYNC)),
        ))), "整理")
        assertEquals(1, s.fillLedgerIds(w.id))
        assertEquals(ids[0], s.ledger(w.id).single().fromId)
        // 补章 id 改了条目，整理记录里的样子跟着换：第 1 章的整理照样撤得回去。
        assertEquals(1, s.revertChapterSync(w.id, ids[0]))
        assertTrue(s.ledger(w.id).isEmpty())
    }

    @Test
    fun backupCarriesIdsBesideFormatOneEntriesAndOldBackupsStillRestore() {
        val s = WorkStore(tmp.newFolder())
        val (w, ids) = threeChapters(s)
        s.applyLedgerByChapter(w.id, listOf(ChapterLedgerOps(ids[0], 1, "整理第 1 章", listOf(
            LedgerOp.Add(LedgerEntry(id = "a", kind = LedgerKind.STATE, text = "在渡口", subject = "林月", from = 1, chapterId = ids[0], origin = LedgerOrigin.SYNC)),
        ))), "整理")
        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(id = "b", kind = LedgerKind.EVENT, text = "灯市失火", from = 2))), "加一条")
        s.fillLedgerIds(w.id)
        // 整理一章后再补一次章 id 时那一笔整理记录也带上章 id 的条目（再整理第 2 章，记录里是带章 id 的样子）。
        val withIds = s.ledger(w.id).single { it.id == "b" }
        s.applyLedgerByChapter(w.id, listOf(ChapterLedgerOps(ids[1], 2, "整理第 2 章", listOf(
            LedgerOp.Update(withIds.copy(text = "灯市大火"), expected = withIds),
        ))), "整理")
        val ledger = s.ledger(w.id)
        val commits = s.ledgerCommits(w.id)
        assertTrue(ledger.all { it.hasChapterIds })

        val backup = String(s.backup()!!)
        val work = JSONObject(backup).getJSONArray("works").getJSONObject(0)
        // 给旧版 App 读的那一份：条目和整理记录里都只有格式 1 的字段。
        val raw = work.getJSONArray("ledger")
        (0 until raw.length()).forEach { i -> assertTrue(raw.getJSONObject(i).keys().asSequence().all { it in formatOneFields }) }
        val rawCommits = work.getJSONArray("ledgerCommits").toString()
        listOf("fromId", "untilId", "payoffId", "closedId").forEach { assertTrue(it !in rawCommits) }
        assertTrue(work.has("ledgerIds"))
        assertTrue(work.has("ledgerCommitIds"))

        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(backup))
        assertEquals(ledger, other.ledger(w.id))
        assertEquals(commits, other.ledgerCommits(w.id))
        // 恢复出来的整理记录照样撤得回去（乐观并发比对的是带章 id 的样子）。
        assertTrue(other.revertChapterSync(w.id, ids[1]) > 0)
        assertEquals("灯市失火", other.ledger(w.id).single { it.id == "b" }.text)

        // 旧版 App 的备份（没有 ledgerIds）：照常恢复，章 id 空着，打开作品时再补。
        val old = JSONObject(backup)
        old.getJSONArray("works").getJSONObject(0).apply { remove("ledgerIds"); remove("ledgerCommitIds") }
        val third = WorkStore(tmp.newFolder())
        assertEquals(1, third.restoreBackup(old.toString()))
        assertTrue(third.ledger(w.id).none { it.hasChapterIds })
        assertEquals(2, third.fillLedgerIds(w.id))
        assertEquals(ledger.map { it.fromId }, third.ledger(w.id).map { it.fromId })

        // 章 id 的数组对不上条目：整份拒绝，不悄悄丢。
        val bad = JSONObject(backup)
        bad.getJSONArray("works").getJSONObject(0).put("ledgerIds", JSONArray().put(JSONObject.NULL))
        assertTrue(runCatching { WorkStore(tmp.newFolder()).restoreBackup(bad.toString()) }.isFailure)
    }
}
