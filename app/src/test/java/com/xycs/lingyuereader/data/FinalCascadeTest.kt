package com.xycs.lingyuereader.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 改过的章和账本对一对（[FinalCascade.check]，本机，不发请求）：原句找不到的账本条目、后面各章牵扯到这一章条目的；
 * 以前标下的过期（故事至今、卷摘要）下次收尾从头整理。定稿锁时代的 `cascadeFinal` 随定稿锁删了（第 7 步之四）。文字自造、人名虚构。
 */
class FinalCascadeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var store: WorkStore
    private var workId = ""
    private val ids = mutableListOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val original = "林月躲进旧仓。\n沈默替她挡了一刀。\n老周藏起的半本账册还在。"
    private val edited = "林月跑去了渡口。\n沈默替她挡了一刀。\n老周藏起的半本账册还在。"

    private val hide = LedgerEntry(id = "hide", kind = LedgerKind.STATE, text = "躲在旧仓", subject = "林月", aspect = "位置", from = 2, quote = "林月躲进旧仓。")
    private val blow = LedgerEntry(id = "blow", kind = LedgerKind.EVENT, text = "沈默替林月挡了一刀", from = 2, quote = "沈默替她挡了一刀。")
    private val book = LedgerEntry(id = "book", kind = LedgerKind.PROMISE, text = "老周藏起的半本账册", from = 2, lastAdvanced = 3, quote = "老周藏起的半本账册还在。")
    private val later = LedgerEntry(id = "later", kind = LedgerKind.STATE, text = "从旧仓出来，到了渡口", subject = "林月", aspect = "位置", from = 4)
    private val other = LedgerEntry(id = "other", kind = LedgerKind.EVENT, text = "杜娘关了茶馆", from = 3)

    @Before
    fun setUp() {
        store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        workId = w.id
        ids += w.chapters.single().id
        repeat(3) { ids += store.addChapter(workId, w.volumes.single().id)!!.second.id }
        ids.forEachIndexed { i, id ->
            store.renameChapter(workId, id, "第${i + 1}章 灯")
            store.saveText(workId, id, if (i == 1) original else "第${i + 1}章的正文。", count = false)
            store.saveCard(workId, id, ChapterCard(summary = "第${i + 1}章的摘要。"))
        }
        store.applyLedger(workId, listOf(
            LedgerOp.Add(hide.copy(chapterId = ids[1])), LedgerOp.Add(blow.copy(chapterId = ids[1])), LedgerOp.Add(book.copy(chapterId = ids[1])),
            LedgerOp.Add(later.copy(chapterId = ids[3])), LedgerOp.Add(other.copy(chapterId = ids[2])),
        ), "整理")
        val volume = store.get(workId)!!.volumes.single().id
        store.updateDigests(workId) { it.copy(story = StoryDigest("林月到渡灯镇找铜灯。", ids[2], 3), volumes = mapOf(volume to VolumeDigest("第一卷的卷摘要。", ids.take(3)))) }
        store.setStatus(workId, ids[1], ChapterStatus.FINAL)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun unlockAndEdit(text: String = edited) {
        store.setStatus(workId, ids[1], ChapterStatus.DRAFT, "林月改去渡口")
        store.saveText(workId, ids[1], text, count = false)
    }

    /** 原句不在了的算要复核，还在的不算、别的章的不碰；后面牵扯到这一章的列出来（第 4 章林月的位置、在第 3 章推进过的账册），不相干的不列。 */
    @Test
    fun aMissingQuoteNeedsARecheckAndLaterLinkedEntriesAreListed() {
        unlockAndEdit()
        val found = FinalCascade.check(edited, ids[1], 2, store.ledger(workId))
        assertEquals(listOf("hide"), found.recheck.map { it.id })
        assertEquals(listOf("book", "later"), found.affected.map { it.first.id }.sorted())
        assertEquals("hide", found.affected.single { it.first.id == "later" }.second.id)
        // 账本没被它改动：只是查。
        assertTrue(store.ledger(workId).none { it.recheck })
    }

    @Test
    fun aStaleStoryIsRebuiltFromTheStartOnTheNextFinish() {
        unlockAndEdit()
        // 以前定稿锁时代改过定稿章、重新定稿时标下的过期（那一套随定稿锁删了，存着的标记照读）。
        store.updateDigests(workId) { d -> d.copy(story = d.story!!.copy(stale = true), volumes = d.volumes.mapValues { it.value.copy(stale = true) }) }
        val work = store.get(workId)!!
        val summaries = ids.associateWith { store.card(workId, it).summary }
        val job = StoryDigests.plan(work, ids[1], "林月跑去了渡口。", summaries, store.digests(workId))
        // 从头整理到原来写到的第 3 章，不倒退；卷摘要也重新汇总。
        assertTrue(job.story)
        assertEquals("", job.oldStory)
        assertEquals(listOf("第1章 灯", "第2章 灯", "第3章 灯"), job.newChapters.map { it.first })
        assertEquals("林月跑去了渡口。", job.newChapters[1].second)
        assertEquals(ids[2], job.throughId)
        assertEquals(work.volumes.single().id, job.volumeId)
        // 存档读回来：过期标记还在，旧数据没有这一项读成没过期。
        assertTrue(StoryDigests.fromJson(JSONObject(StoryDigests.toJson(store.digests(workId)).toString())).story!!.stale)
        assertFalse(StoryDigests.fromJson(JSONObject().put("story", JSONObject().put("text", "旧的").put("throughId", ids[0]))).story!!.stale)
    }
}
