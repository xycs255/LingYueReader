package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.AiToolCall
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReviewEvidenceTest {
    @get:Rule val tmp = TemporaryFolder()

    private val task = ChapterWritingTask(
        title = "第二章 雨夜", chapter = 2, volume = 1, instruction = "", targetLength = "依细纲",
        previous = "", previousLabel = "承接前文", card = ChapterCard(facts = "主角在雨夜交出钥匙"),
        sourceNames = emptyList(), warnings = emptyList(), blocking = emptyList(), project = true,
        fingerprint = "snapshot-1",
    )

    @Test fun taskSourceExcludesInferredHandoffAndUnconfirmedContext() {
        val brief = task.copy(
            instruction = "对白必须保留人物自己的语气",
            previousLabel = "以细纲结果承接；前章没有可核验的定稿正文",
            context = "未定草稿写主角已经烧掉了地图。",
            previous = "用户已定前章写主角把地图交给朋友。",
        )
        val source = ReviewEvidence.task(brief)
        val evidence = ReviewEvidence(listOf(source))
        assertTrue(evidence.locates(source.ref, "主角在雨夜交出钥匙"))
        assertTrue(evidence.locates(source.ref, "用户已定前章写主角把地图交给朋友"))
        assertTrue(evidence.locates(source.ref, "对白必须保留人物自己的语气", "CRAFT"))
        assertFalse(evidence.locates(source.ref, "主角在雨夜交出钥匙", "CRAFT"))
        assertFalse(evidence.locates(source.ref, "用户已定前章写主角把地图交给朋友", "CRAFT"))
        assertFalse(evidence.locates(source.ref, "前章没有可核验的定稿正文"))
        assertFalse(evidence.locates(source.ref, "未定草稿写主角已经烧掉了地图"))
        assertFalse(evidence.locates(source.ref, "规划、参考样章、草稿和待核增量"))
    }

    @Test fun inlineTaskAndCurrentPackAndConfirmedPastChapterAreLocatable() {
        val store = WorkStore(tmp.newFolder())
        val work = store.create("雨夜")
        val past = work.chapters.single()
        store.saveText(work.id, past.id, "此前主角把地图交给朋友。")
        store.setStatus(work.id, past.id, ChapterStatus.FINAL)
        val (_, target) = store.addChapter(work.id, work.volumes.single().id, "第二章 雨夜")!!
        store.saveText(work.id, target.id, "尚未采纳的第二章事实。")
        val (_, future) = store.addChapter(work.id, work.volumes.single().id, "第三章 日出")!!
        store.saveText(work.id, future.id, "未来主角到达终点。")
        store.setStatus(work.id, future.id, ChapterStatus.FINAL)
        val packText = "## 第二章 雨夜\n主角先交出钥匙，然后离开旅馆。"
        val doc = store.addPackDoc(work.id, PackKind.VOLUME, "第二章细纲", packText)
        val rulesText = "禁用空泛总结这句话。"
        val rules = store.addPackDoc(work.id, PackKind.RULES, "检查规则", rulesText)
        val character = store.addPackDoc(work.id, PackKind.CHARACTER, "人物档案", "主角害怕雨夜中的钟声。")
        val reference = store.addPackDoc(work.id, PackKind.TECHNIQUE, "写法分析", "样章里主角改写了整个故事。")

        val evidence = store.reviewEvidence(work.id, target.id, task)
        val taskRef = ReviewEvidence.task(task).ref
        val packRef = ReviewEvidence.ref("P", doc.id, packText)
        val rulesRef = ReviewEvidence.ref("P", rules.id, rulesText)
        val pastRef = ReviewEvidence.ref("C", past.id, store.text(work.id, past.id))
        assertTrue(evidence.locates(taskRef, "主角在雨夜交出钥匙"))
        assertTrue(evidence.locates(packRef, "主角先交出钥匙，然后离开旅馆"))
        assertTrue(evidence.locates(pastRef, "此前主角把地图交给朋友"))
        assertTrue(evidence.locates(rulesRef, "禁用空泛总结这句话", "CRAFT"))
        assertFalse(evidence.locates(rulesRef, "禁用空泛总结这句话", "FACT"))
        val characterRef = ReviewEvidence.ref("P", character.id, "主角害怕雨夜中的钟声。")
        assertTrue(evidence.locates(characterRef, "主角害怕雨夜中的钟声", "FACT"))
        assertFalse(evidence.locates(characterRef, "主角害怕雨夜中的钟声", "CRAFT"))
        assertFalse(evidence.locates(ReviewEvidence.ref("C", target.id, store.text(work.id, target.id)), "尚未采纳的第二章事实"))
        assertFalse(evidence.locates(ReviewEvidence.ref("C", future.id, store.text(work.id, future.id)), "未来主角到达终点"))
        assertFalse(evidence.locates(ReviewEvidence.ref("P", reference.id, store.packText(work.id, reference.id)), "样章里主角改写了整个故事"))

        val tools = store.packTools(work.id, target.id, WritingPhase.REVIEW, confirmedOnly = true)
        val docResult = tools.run(AiToolCall("d", PackTools.READ_DOC, JSONObject().put("title", doc.title)))
        val rulesResult = tools.run(AiToolCall("r", PackTools.READ_DOC, JSONObject().put("title", rules.title)))
        val chapterResult = tools.run(AiToolCall("c", PackTools.READ_CHAPTER, JSONObject().put("chapter", past.title)))
        assertTrue(docResult.contains("[来源 $packRef]"))
        assertTrue(rulesResult.contains("[来源 $rulesRef]"))
        assertTrue(chapterResult.contains("[来源 $pastRef]"))
    }

    @Test fun sourceReferenceChangesWithEditedMaterialAndShortQuotesAreRejected() {
        val store = WorkStore(tmp.newFolder())
        val work = store.create("雨夜")
        val chapterId = work.chapters.single().id
        val doc = store.addPackDoc(work.id, PackKind.VOLUME, "章节细纲", "主角在旧桥旁交出钥匙。")
        val before = store.reviewEvidence(work.id, chapterId, task)
        val oldRef = ReviewEvidence.ref("P", doc.id, "主角在旧桥旁交出钥匙。")
        assertTrue(before.locates(oldRef, "主角在旧桥旁交出钥匙"))
        assertTrue(before.locates(oldRef, "主角在旧桥旁 交出钥匙"))
        assertFalse(before.locates(oldRef, "交出"))
        assertFalse(before.locates("P_forged", "主角在旧桥旁交出钥匙"))
        assertFalse(ReviewEvidence(listOf(ReviewSource("P_marks", "标点", "………………")))
            .locates("P_marks", "………………"))

        store.savePackText(work.id, doc.id, "主角在新桥旁收回钥匙。")
        val after = store.reviewEvidence(work.id, chapterId, task)
        assertFalse(after.locates(oldRef, "主角在旧桥旁交出钥匙"))
        assertTrue(after.locates(ReviewEvidence.ref("P", doc.id, "主角在新桥旁收回钥匙。"), "主角在新桥旁收回钥匙"))
    }

    @Test fun ledgerEntriesAreSourcesButOnlyEstablishedOnesSupportFact() {
        val store = WorkStore(tmp.newFolder())
        val work = store.create("渡灯")
        val one = work.chapters.single()
        store.renameChapter(work.id, one.id, "第一章 渡口")
        store.saveText(work.id, one.id, "林月在渡口摔断了右臂。")
        store.setStatus(work.id, one.id, ChapterStatus.FINAL)
        val (_, two) = store.addChapter(work.id, work.volumes.single().id, "第二章 茶馆")!!
        val (_, three) = store.addChapter(work.id, work.volumes.single().id, "第三章 雨夜")!!
        val fact = LedgerEntry(id = "arm", kind = LedgerKind.STATE, subject = "林月", aspect = "身体", text = "右臂断了", from = 1,
            quote = "林月在渡口摔断了右臂。", chapterId = one.id, origin = LedgerOrigin.SYNC)
        val draft = LedgerEntry(id = "boat", kind = LedgerKind.EVENT, text = "老周把渡船卖给了杜娘", from = 2,
            quote = "老周把渡船卖给了杜娘。", chapterId = two.id, origin = LedgerOrigin.SYNC)
        val own = draft.copy(id = "own", text = "顾长风在雨夜里离开了渡灯镇", quote = "", from = 3, chapterId = three.id)
        val secret = LedgerEntry(id = "spy", kind = LedgerKind.EVENT, text = "沈默是朝廷派来的卧底", secret = true)
        val stale = fact.copy(id = "jade", aspect = "随身", text = "林月腰间挂着半块玉佩", quote = "", recheck = true)
        store.applyLedger(work.id, listOf(fact, draft, own, secret, stale).map { LedgerOp.Add(it) }, "测试")

        val evidence = store.reviewEvidence(work.id, three.id, task)
        val ledger = store.ledger(work.id)
        fun ref(id: String) = ReviewEvidence.ledgerRef(ledger.single { it.id == id })
        // 条目的内容、原句都能引；出处写成“故事账本·第几章”。
        assertTrue(evidence.locates(ref("arm"), "林月在渡口摔断了右臂"))
        assertEquals("故事账本·第1章", evidence.sources.single { it.ref == ref("arm") }.label)
        // 没定稿的章整理进来的、这一章自己的、只有作者知道的、待复核的：能看，不能当事实依据。
        assertFalse(evidence.locates(ref("boat"), "老周把渡船卖给了杜娘"))
        assertFalse(evidence.locates(ref("own"), "顾长风在雨夜里离开了渡灯镇"))
        assertFalse(evidence.locates(ref("spy"), "沈默是朝廷派来的卧底"))
        assertFalse(evidence.locates(ref("jade"), "林月腰间挂着半块玉佩"))
        // 普通作品（写的时候没定稿的前几章也算前文）：审的时候也一样，第二章整理进来的能当依据；这一章自己的照旧不能。
        val ordinary = store.reviewEvidence(work.id, three.id, task.copy(project = false))
        assertTrue(ordinary.locates(ref("boat"), "老周把渡船卖给了杜娘"))
        assertFalse(ordinary.locates(ref("own"), "顾长风在雨夜里离开了渡灯镇"))
        // 事实关看的本章任务：账本这一条带原句和同一个编号；编任务时（写正文也用）不带，指纹不变。
        val compiled = store.writingTask(work.id, three.id)!!
        assertTrue("右臂断了" in compiled.context)
        assertFalse("[来源 L_" in compiled.context)
        val forReview = store.reviewTask(work.id, three.id, compiled)
        assertTrue("原句「林月在渡口摔断了右臂。」 [来源 ${ref("arm")}]" in forReview.context)
        assertEquals(compiled.fingerprint, forReview.fingerprint)
        // 第二章定稿以后就能引了；条目改了编号就变，旧编号找不到。
        store.setStatus(work.id, two.id, ChapterStatus.FINAL)
        assertTrue(store.reviewEvidence(work.id, three.id, task).locates(ref("boat"), "老周把渡船卖给了杜娘"))
        val oldRef = ref("arm")
        store.applyLedger(work.id, listOf(LedgerOp.Update(ledger.single { it.id == "arm" }.copy(text = "右臂好了"))), "改")
        assertFalse(store.reviewEvidence(work.id, three.id, task).locates(oldRef, "林月在渡口摔断了右臂"))
    }

    @Test fun cardChangesAndForeshadowMovesAreTaskPassagesOnlyWhenWritten() {
        val plain = ReviewEvidence.task(task)
        val moved = ReviewEvidence.task(task.copy(card = task.card.copy(change = "主角和朋友从此不再说话")))
        assertTrue(ReviewEvidence(listOf(moved)).locates(moved.ref, "主角和朋友从此不再说话"))
        // 没写这两项时编号和以前一样（旧的审读不失效）。
        assertEquals(ReviewEvidence.ref("T", task.fingerprint, "主角在雨夜交出钥匙"), plain.ref)
    }
}
