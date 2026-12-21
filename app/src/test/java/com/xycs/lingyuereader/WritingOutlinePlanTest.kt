package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.DuDengBook
import com.xycs.lingyuereader.ai.SettingPart
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.LedgerIds
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.plannedCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 写作模式 v2 第 6 步的读写：章纲行（状态点、挂的伏笔、可能过时）、“接下来几章”落到哪几章、收下时只写勾了的、
 * 已有要点的不勾替换不动；开书向导建第一卷、收下设定。虚构作品《渡灯记》。
 */
class WritingOutlinePlanTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var book: DuDengBook
    private val store get() = book.store
    private val workId get() = book.workId

    @Before
    fun setUp() {
        book = DuDengBook(tmp.newFolder("writing"))
        // 第 1 章收过尾（标成已收尾，记了正文指纹）。
        store.setStatus(workId, book.ch[0], ChapterStatus.FINAL, "收尾")
        store.updateAssist(workId) { it.copy(synced = it.synced + (book.ch[0] to SyncMark(ChapterSyncs.hash(store.text(workId, book.ch[0])), 1L))) }
    }

    /** 按给定的卡、设定包文档、作品算章纲行（时间都由测试定）。 */
    private fun rows(work: Work = store.get(workId)!!, cards: Map<String, ChapterCard> = work.chapters.associate { it.id to store.card(workId, it.id) },
                     docs: List<com.xycs.lingyuereader.data.PackDoc> = store.pack(workId)): List<OutlineRow> {
        val planned = work.chapters.associate { c -> c.id to runCatching { store.plannedCard(workId, c.id).card }.getOrNull() }
        val ledger = LedgerIds.fill(store.ledger(workId), work, cards)
        return OutlinePlan.rows(work, cards, planned, { store.text(workId, it) }, ledger, docs, store.assist(workId).synced)
    }

    @Test
    fun rowsShowPointsStatusAndAttachedPromises() {
        val r = store.outlineRows(workId)
        assertEquals((1..6).toList(), r.map { it.number })
        assertEquals(listOf(OutlineStatus.WRAPPED, OutlineStatus.WRITING, OutlineStatus.WRITING, OutlineStatus.UNWRITTEN, OutlineStatus.WRITING, OutlineStatus.UNWRITTEN),
            r.map { it.status })
        assertEquals(listOf("林月在渡口等船，遇见沈默", "两人谈起玉佩的来历", "门外有人敲门"), r[2].points.map { it.text })
        assertTrue(r[2].saved)
        assertEquals("第一卷", r[0].volumeTitle)
        assertEquals("第二卷", r[3].volumeTitle)
        // 伏笔：账本里计划在这一章埋、收的。
        assertTrue(OutlinePromise("埋", "玉佩的来历") in r[0].promises)
        assertTrue(OutlinePromise("收", "玉佩的来历") in r[2].promises)
        assertTrue(OutlinePromise("收", "杜娘是灯主的女儿") in r[4].promises)
        assertTrue(r[3].promises.isEmpty())
        // 细纲卡上的伏笔动作也挂着。
        store.updateCard(workId, book.ch[3]) { it.copy(moves = listOf(com.xycs.lingyuereader.data.ForeshadowMove(com.xycs.lingyuereader.data.MoveAction.PAYOFF, "沈默的信"))) }
        assertTrue(OutlinePromise("收", "沈默的信") in store.outlineRows(workId)[3].promises)
        // 刚读的书什么都不过时。
        assertTrue(r.all { it.stale == null })
    }

    @Test
    fun pointsGoStaleWhenTheSettingOrAWrappedEarlierChapterChangesAfterThem() {
        val work = store.get(workId)!!
        val cards = work.chapters.associate { it.id to store.card(workId, it.id) }
        val at = cards.getValue(book.ch[2]).updatedAt
        val outline = store.pack(workId).first { it.title == "总纲" }
        // 总纲在第 3 章要点存下以后改过：第 3 章、第 6 章（都存过要点、都没收尾）标可能过时，写着为什么。
        val later = store.pack(workId).map { if (it.id == outline.id) it.copy(updatedAt = at + 10_000) else it.copy(updatedAt = 0) }
        val stale = rows(work, cards, later)
        assertEquals("设定《总纲》在要点存下以后改过", stale[2].stale)
        assertTrue(stale[5].stale != null)
        // 没存过要点（按旧细纲推导的）、没要点的不标。
        assertNull(stale[3].stale)
        assertNull(stale[0].stale)
        // 设定包里不算设定的（伏笔表、卷纲细纲）改了不算。
        val notSetting = store.pack(workId).map { if (it.kind == PackKind.FORESHADOW) it.copy(updatedAt = at + 10_000) else it.copy(updatedAt = 0) }
        assertTrue(rows(work, cards, notSetting).all { it.stale == null })
        // 要点在设定改了以后再存过：不过时。
        val resaved = cards + (book.ch[2] to cards.getValue(book.ch[2]).copy(updatedAt = at + 20_000))
        assertNull(rows(work, resaved, later)[2].stale)

        // 第 1 章收尾以后又改过（指纹对不上），改的时间在第 3 章要点存下以后：第 3 章标可能过时；第 1 章自己标状态可能过时。
        val docs = store.pack(workId).map { it.copy(updatedAt = 0) }
        store.saveText(workId, book.ch[0], "林月在渡口茶馆擦桌子。\n沈默进门要了两壶茶。", count = false)
        val edited = store.get(workId)!!.let { w ->
            w.copy(volumes = w.volumes.map { v -> v.copy(chapters = v.chapters.map { c -> if (c.id == book.ch[0]) c.copy(updatedAt = at + 5_000) else c }) })
        }
        val after = rows(edited, cards, docs)
        assertEquals("「第1章」收尾以后又改过", after[2].stale)
        assertTrue(after[0].stateStale)
        // 收尾以后改过正文仍是已收尾，只是多一个“收尾后改过”。
        assertEquals(OutlineStatus.WRAPPED, after[0].status)
        assertTrue(after[0].editedAfterWrap)
        // 收尾过的章自己的要点不标（已经写完了）。
        store.updateAssist(workId) { it.copy(synced = it.synced + (book.ch[2] to SyncMark(ChapterSyncs.hash(store.text(workId, book.ch[2])), 1L))) }
        val wrappedThird = edited.copy(volumes = edited.volumes.map { v -> v.copy(chapters = v.chapters.map { c -> if (c.id == book.ch[2]) c.copy(status = ChapterStatus.FINAL) else c }) })
        assertNull(rows(wrappedThird, cards, docs)[2].stale)
    }

    @Test
    fun theNextChaptersStartAtTheFirstEmptyChapterAndLandOnExistingOrNewOnes() {
        val r = store.outlineRows(workId)
        assertEquals(3, OutlinePlan.start(r))
        val text = OutlinePlan.outline(r, 4)
        assertTrue(text, "第3章「第3章」：林月在渡口等船，遇见沈默；两人谈起玉佩的来历；门外有人敲门（在写）" in text)
        assertTrue(text, "第4章「第4章」：（还没有要点）" in text)
        assertFalse("第5章" in text)
        val lines = OutlinePlan.targets(r, (4..7).map { WritingTask.OutlineLine(it, "第${it}章的事") })
        assertEquals(listOf(book.ch[3], book.ch[4], book.ch[5], null), lines.map { it.targetId })
        assertEquals("新的一章", lines[3].targetTitle)
        // 已有要点的那一章：默认不勾，要勾了“替换”才写。
        assertEquals(listOf("林月过河去染坊找杜娘", "渡口的灯又亮了"), lines[2].existing)
        assertEquals(listOf(true, true, false, true), lines.map { it.chosen })
        assertFalse(lines[2].copy(chosen = true).writes)
        assertTrue(lines[2].copy(chosen = true, replace = true).writes)
        // 都有要点：从目录末尾起，全是新章。
        val full = r.map { it.copy(points = listOf(com.xycs.lingyuereader.data.ChapterPoints.point("有了"))) }
        assertEquals(6, OutlinePlan.start(full))
    }

    @Test
    fun applyingWritesOnlyTheTickedLinesAndReplacesOnlyWhenAsked() {
        val r = store.outlineRows(workId)
        val lines = OutlinePlan.targets(r, (4..9).map { WritingTask.OutlineLine(it, "第${it}章：林月过河") })
            .mapIndexed { i, l ->
                when (l.number) {
                    5 -> l.copy(chosen = false)
                    6 -> l.copy(chosen = true)
                    8 -> l.copy(chosen = false)
                    else -> l
                }.also { assertEquals(4 + i, it.number) }
            }
        val saved = OutlinePlan.apply(store, workId, lines)
        assertEquals(NextSaved(created = 2, filled = 1, replaced = 0, kept = 1), saved)
        assertEquals("章纲收下了：新建 2 章、填了 1 章；1 章已有要点，没勾替换，没动", WritingOutlinePage.savedLine(saved))
        val w = store.get(workId)!!
        assertEquals(8, w.chapters.size)
        assertEquals(listOf("第7章", "第8章"), w.volumes.last().chapters.takeLast(2).map { it.title })
        assertEquals(listOf("第4章：林月过河"), store.card(workId, book.ch[3]).points!!.map { it.text })
        assertNull("没勾的不写", store.card(workId, book.ch[4]).points)
        assertEquals("已有要点、没勾替换：不动", listOf("林月过河去染坊找杜娘", "渡口的灯又亮了"), store.card(workId, book.ch[5]).points!!.map { it.text })
        assertEquals(listOf("第7章：林月过河"), store.card(workId, w.chapters[6].id).points!!.map { it.text })
        assertEquals(listOf("第9章：林月过河"), store.card(workId, w.chapters[7].id).points!!.map { it.text })
        // 勾了替换：换成这一行。
        val again = OutlinePlan.targets(store.outlineRows(workId), listOf(WritingTask.OutlineLine(6, "林月在染坊等到天亮")))
            .map { it.copy(chosen = true, replace = true) }
        assertEquals(NextSaved(created = 0, filled = 0, replaced = 1, kept = 0), OutlinePlan.apply(store, workId, again))
        assertEquals(listOf("林月在染坊等到天亮"), store.card(workId, book.ch[5]).points!!.map { it.text })
        // 一条都没勾、空的行：什么都不写。
        val before = store.get(workId)!!.chapters.size
        val none = OutlinePlan.targets(store.outlineRows(workId), listOf(WritingTask.OutlineLine(9, "  "), WritingTask.OutlineLine(10, "不要")))
            .map { if (it.number == 10) it.copy(chosen = false) else it }
        assertEquals(NextSaved(0, 0, 0, 0), OutlinePlan.apply(store, workId, none))
        assertEquals(before, store.get(workId)!!.chapters.size)
    }

    @Test
    fun theFirstVolumeReusesTheEmptyFirstChapterAndPutsOnePointOnEach() {
        val s = WorkStore(tmp.newFolder("fresh"))
        val w = s.create("渡灯记")
        val first = w.chapters.single().id
        val (built, list) = OpenBookStore.firstVolume(s, w.id, listOf("林月在渡口等船", "  ", "沈默来喝茶", "门外有人敲门"))
        assertEquals(listOf("第一卷"), built.volumes.map { it.title })
        assertEquals(3, built.chapters.size)
        assertEquals(first, list.first().id)
        assertEquals(listOf("第1章", "第2章", "第3章"), built.chapters.map { it.title })
        assertEquals(listOf("林月在渡口等船", "沈默来喝茶", "门外有人敲门"), built.chapters.map { s.card(w.id, it.id).points!!.single().text })
        // 一行都没有：什么都不动（作品照旧是一卷一章）。
        val blank = s.create("空白")
        val (same, none) = OpenBookStore.firstVolume(s, blank.id, listOf("", " "))
        assertTrue(none.isEmpty())
        assertEquals(listOf(WorkStore.DEFAULT_VOLUME), same.volumes.map { it.title })
        assertNull(s.card(blank.id, blank.chapters.single().id).points)
        // 第一章已经有字：不占它，在卷末新建。
        val typed = s.create("有字的")
        s.saveText(typed.id, typed.chapters.single().id, "林月擦桌子。", count = false)
        val (more, added) = OpenBookStore.firstVolume(s, typed.id, listOf("沈默来喝茶"))
        assertEquals(2, more.chapters.size)
        assertFalse(added.single().id == typed.chapters.single().id)
        assertNull(s.card(typed.id, typed.chapters.single().id).points)
    }

    @Test
    fun acceptingASectionSavesItAsItsOwnPackDocAndAgainIntoTheSameOne() {
        val s = WorkStore(tmp.newFolder("fresh"))
        val w = s.create("渡灯记")
        val id = OpenBookStore.accept(s, w.id, SettingPart.HERO, "## 林月\n茶馆伙计。\n", null)
        val doc = s.pack(w.id).single()
        assertEquals(id, doc.id)
        assertEquals(PackKind.CHARACTER, doc.kind)
        assertEquals("主角", doc.title)
        assertEquals(id, OpenBookStore.accept(s, w.id, SettingPart.HERO, "## 林月\n茶馆伙计，说话快。", id))
        assertEquals(1, s.pack(w.id).size)
        assertEquals("## 林月\n茶馆伙计，说话快。", s.packText(w.id, id))
        // 存过的那一份被删了：另存一份。
        s.deletePackDoc(w.id, id)
        assertFalse(OpenBookStore.accept(s, w.id, SettingPart.HERO, "## 林月", id) == id)
    }
}
