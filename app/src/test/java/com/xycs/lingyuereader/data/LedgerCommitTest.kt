package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ChapterSyncResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 账本按章能撤回：整理一章记一笔（ledger-commits.json），撤回这一章的整理只倒回这一章的；账本之后又改过就不撤。
 * 删章时这一章记进账本的一起撤掉或标待复核；重新整理时原句找不到了的提议撤掉；写正文前提醒账本落后。
 */
class LedgerCommitTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun WorkStore.sync(workId: String, items: List<SyncItem>): Map<String, Int> {
        val work = requireNotNull(get(workId))
        val sources = items.groupBy { it.chapterId }.map { (chapterId, proposals) ->
            val body = text(workId, chapterId)
            ChapterSyncResult(chapterId, work.chapter(chapterId)!!.title, proposals.first().chapter, ChapterSyncs.hash(body), proposals,
                sourceDigest = ChapterSyncs.digest(body))
        }
        return applySync(workId, items, sources)
    }

    private fun item(group: SyncGroup, kind: LedgerKind, text: String, chapterId: String, n: Int, quote: String, subject: String = "", aspect: String = "") =
        SyncItem(group, text, quote, PackKind.CANON, name = subject, text = text, chapterId = chapterId, chapter = n, place = SyncPlace.LEDGER,
            entry = LedgerEntry(kind = kind, text = text, subject = subject, aspect = aspect, from = n, quote = quote, chapterId = chapterId, origin = LedgerOrigin.SYNC))

    /** 《渡灯》两章：第一章林月受伤、老周死了；第二章伤好了、顾长风收了第一章埋的伏笔。 */
    private fun twoChapters(s: WorkStore): Triple<String, String, String> {
        val w = s.create("渡灯")
        val one = w.chapters[0].id
        s.renameChapter(w.id, one, "第1章 渡口")
        val two = s.addChapter(w.id, w.volumes[0].id, "第2章 茶馆")!!.second.id
        s.saveText(w.id, one, "林月左臂挨了一刀。老周死在渡口。顾长风说三日后再来。", count = false)
        s.saveText(w.id, two, "林月的伤好了。顾长风推门进来。", count = false)
        s.sync(w.id, listOf(
            item(SyncGroup.STATE, LedgerKind.STATE, "左臂受了伤", one, 1, "林月左臂挨了一刀。", "林月", "身体"),
            item(SyncGroup.EVENT, LedgerKind.EVENT, "老周死了", one, 1, "老周死在渡口。"),
            item(SyncGroup.PROMISE, LedgerKind.PROMISE, "顾长风说三日后再来", one, 1, "顾长风说三日后再来。"),
        ))
        val promise = s.ledger(w.id).single { it.kind == LedgerKind.PROMISE }
        s.sync(w.id, listOf(
            item(SyncGroup.STATE, LedgerKind.STATE, "伤好了", two, 2, "林月的伤好了。", "林月", "身体"),
            SyncItem(SyncGroup.PROMISE, "收起：顾长风说三日后再来", "顾长风推门进来。", PackKind.FORESHADOW, text = promise.text,
                chapterId = two, chapter = 2, place = SyncPlace.LEDGER, closes = promise),
        ))
        return Triple(w.id, one, two)
    }

    @Test
    fun eachChapterSyncIsOneCommitAndRevertingTheLaterChapterLeavesTheEarlierOne() {
        val s = WorkStore(tmp.newFolder())
        val (w, one, two) = twoChapters(s)
        s.updateAssist(w) { it.copy(synced = it.synced + (one to SyncMark(1, 1)) + (two to SyncMark(2, 2))) }
        assertEquals(listOf(one, two), s.ledgerCommits(w).map { it.chapterId })
        assertEquals(setOf(one, two), s.revertableChapters(w))
        assertEquals(listOf(1, 2), s.ledgerCommits(w).map { it.chapterNo })

        // 撤回第 2 章：伤好了那条删掉，伏笔改回还开着；第 1 章记的照旧。
        s.revertChapterSync(w, two)
        val after = s.ledger(w)
        assertEquals(listOf("左臂受了伤", "老周死了", "顾长风说三日后再来"), after.map { it.text })
        val promise = after.single { it.kind == LedgerKind.PROMISE }
        assertFalse(promise.done)
        assertNull(promise.closed)
        assertEquals(one, promise.chapterId)
        assertEquals("顾长风说三日后再来。", promise.quote)
        // 这一章不再算已整理，整理记录去掉；撤回前的账本存了一版历史。
        assertEquals(setOf(one), s.assist(w).synced.keys)
        assertEquals(listOf(one), s.ledgerCommits(w).map { it.chapterId })
        assertEquals("撤回第 2 章的整理", s.ledgerVersions(w).first().label)
        assertEquals("这一章没有能撤回的整理", runCatching { s.revertChapterSync(w, two) }.exceptionOrNull()?.message)

        // 再撤第 1 章：账本空了。
        s.revertChapterSync(w, one)
        assertTrue(s.ledger(w).isEmpty())
        assertTrue(s.ledgerCommits(w).isEmpty())
    }

    @Test
    fun revertingAnEarlierChapterThatALaterSyncChangedIsRejected() {
        val s = WorkStore(tmp.newFolder())
        val (w, one, _) = twoChapters(s)
        val before = s.ledger(w)
        val versions = s.ledgerVersions(w).size
        // 第 1 章埋的伏笔第 2 章收了：撤第 1 章会把收过的伏笔删掉，拒绝，账本不动。
        s.updateAssist(w) { it.copy(synced = it.synced + (one to SyncMark(1, 1))) }
        val failure = runCatching { s.revertChapterSync(w, one) }.exceptionOrNull()
        assertEquals(LedgerCommits.CONFLICT, failure?.message)
        assertEquals(before, s.ledger(w))
        assertEquals(versions, s.ledgerVersions(w).size)
        assertEquals(2, s.ledgerCommits(w).size)
        assertTrue(one in s.assist(w).synced)

        // 手动改过第 1 章记的事件，也一样拒绝。
        val (w2, one2, two2) = twoChapters(s)
        s.revertChapterSync(w2, two2)
        val event = s.ledger(w2).single { it.kind == LedgerKind.EVENT }
        s.applyLedger(w2, listOf(LedgerOp.Update(event.copy(text = "老周死在渡口的雾里"), expected = event)), "手动修改")
        assertEquals(LedgerCommits.CONFLICT, runCatching { s.revertChapterSync(w2, one2) }.exceptionOrNull()?.message)
        assertEquals("老周死在渡口的雾里", s.ledger(w2).single { it.kind == LedgerKind.EVENT }.text)
    }

    @Test
    fun commitsGoThroughTheBackupAndAnOldWorkWithoutThemStillReads() {
        val a = WorkStore(tmp.newFolder())
        val (w, _, two) = twoChapters(a)
        val b = WorkStore(tmp.newFolder())
        assertEquals(1, b.restoreBackup(String(a.backup()!!)))
        assertEquals(a.ledgerCommits(w), b.ledgerCommits(w))
        // 恢复过来的照样能撤回。
        b.revertChapterSync(w, two)
        assertEquals(listOf("左臂受了伤", "老周死了", "顾长风说三日后再来"), b.ledger(w).map { it.text })

        // 旧备份（没有整理记录这一项）：账本没换就留本机的；账本换成别的了，本机的整理记录对不上，去掉。
        val backup = JSONObject(String(a.backup()!!))
        val entry = backup.getJSONArray("works").getJSONObject(0)
        assertTrue(entry.has("ledgerCommits"))
        entry.remove("ledgerCommits")
        entry.put("updatedAt", b.get(w)!!.updatedAt + 1_000_000)
        assertEquals(1, b.restoreBackup(backup.toString()))
        assertEquals(a.ledger(w), b.ledger(w))
        assertTrue(b.ledgerCommits(w).isEmpty())

        val c = WorkStore(tmp.newFolder())
        val (w3, _, _) = twoChapters(c)
        val kept = c.ledgerCommits(w3)
        val old = JSONObject(String(c.backup()!!)).apply {
            getJSONArray("works").getJSONObject(0).apply { remove("ledgerCommits"); put("updatedAt", c.get(w3)!!.updatedAt + 1_000_000) }
        }
        assertEquals(1, c.restoreBackup(old.toString()))
        assertEquals(kept, c.ledgerCommits(w3))

        // 没有 ledger-commits.json 的旧作品：读成空的，整理照常记一笔。
        val root = tmp.newFolder()
        val d = WorkStore(root)
        val (w4, one4, _) = twoChapters(d)
        assertTrue(File(root, "works/$w4/ledger-commits.json").delete())
        assertTrue(d.ledgerCommits(w4).isEmpty())
        assertTrue(d.revertableChapters(w4).isEmpty())
        d.saveText(w4, one4, "林月左臂挨了一刀。老周死在渡口。顾长风说三日后再来。杜娘关了茶馆。", count = false)
        d.sync(w4, listOf(item(SyncGroup.EVENT, LedgerKind.EVENT, "杜娘关了茶馆", one4, 1, "杜娘关了茶馆。")))
        assertEquals(listOf(one4), d.ledgerCommits(w4).map { it.chapterId })
    }

    @Test
    fun aDamagedCommitLogIsKeptAsideAndOnlyLosesTheUndo() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val (w, _, two) = twoChapters(s)
        val file = File(root, "works/$w/ledger-commits.json")
        file.writeText("{\"commits\":[{\"chapterId\":\"$two\"")
        assertTrue(s.ledgerCommits(w).isEmpty())
        assertTrue(File(file.parentFile, "ledger-commits.json.damaged").isFile)
        assertEquals(4, s.ledger(w).size)
    }

    @Test
    fun deletingAChapterCanRetractWhatItPutInTheLedger() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val (w, one, two) = twoChapters(s)
        s.updateAssist(w) { it.copy(synced = it.synced + (two to SyncMark(2, 2))) }
        assertEquals(2, s.chapterLedgerCount(w, two))
        s.deleteChapter(w, two, LedgerOnDelete.RETRACT)
        val after = s.ledger(w)
        assertEquals(listOf("左臂受了伤", "老周死了", "顾长风说三日后再来"), after.map { it.text })
        assertFalse(after.single { it.kind == LedgerKind.PROMISE }.done)
        assertFalse(two in s.assist(w).synced)
        assertEquals(listOf(one), s.ledgerCommits(w).map { it.chapterId })

        // 没有整理记录（旧数据）的：按现在的样子删这一章的条目，收在这一章的旧伏笔改回开着。
        val (w2, _, two2) = twoChapters(s)
        // 删掉整理记录，当作没有整理记录的旧数据。
        assertTrue(File(root, "works/$w2/ledger-commits.json").delete())
        s.deleteChapter(w2, two2, LedgerOnDelete.RETRACT)
        val left = s.ledger(w2)
        assertEquals(listOf("左臂受了伤", "老周死了", "顾长风说三日后再来"), left.map { it.text })
        assertTrue(left.single { it.kind == LedgerKind.PROMISE }.let { !it.done && it.closed == null && it.quote.isEmpty() })
    }

    @Test
    fun deletingAChapterCanKeepItsEntriesFlaggedForRecheck() {
        val s = WorkStore(tmp.newFolder())
        val (w, _, two) = twoChapters(s)
        s.deleteChapter(w, two, LedgerOnDelete.FLAG)
        val ledger = s.ledger(w)
        assertEquals(4, ledger.size)
        val flagged = ledger.filter { it.recheck }
        assertEquals(listOf("顾长风说三日后再来", "伤好了"), flagged.map { it.text })
        // 写正文时不当定论；变更登记里记一笔。
        val change = s.changes(w).single()
        assertEquals(ChangeKind.CASCADE, change.kind)
        assertTrue(change.reason, change.reason.startsWith("第 2 章「第2章 茶馆」删掉了：这一章记进账本的 2 条留着，已在账本里标“待复核”"))
        // 删卷也一章一章这样处理。
        val (w2, _, two2) = twoChapters(s)
        val v2 = s.addVolume(w2, "第二卷")!!.volumes.last().id
        s.moveChapterTo(w2, two2, v2, 0)
        s.deleteVolume(w2, v2, LedgerOnDelete.RETRACT)
        assertEquals(listOf("左臂受了伤", "老周死了", "顾长风说三日后再来"), s.ledger(w2).map { it.text })
    }

    @Test
    fun deletingACustomTitledChapterInTheMiddleKeepsLaterChapterNumbers() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        s.renameChapter(w.id, w.chapters[0].id, "开端")
        val ids = listOf(w.chapters[0].id) + listOf("渡口", "夜雨", "归途").map { s.addChapter(w.id, w.volumes[0].id, it)!!.second.id }
        // 账本按章号记：第 3 章起林月在石桥。
        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(kind = LedgerKind.STATE, text = "在石桥", subject = "林月", aspect = "位置", from = 3))), "手动")
        assertEquals(listOf(1, 2, 3, 4), ids.map { s.chapterNo(s.get(w.id)!!, it) })
        s.deleteChapter(w.id, ids[1])
        val after = s.get(w.id)!!
        assertEquals(listOf("开端", "夜雨", "归途"), after.chapters.map { it.title })
        // 后面两章章号不变：账本里的“第 3 章”仍是夜雨。
        assertEquals(listOf(1, 3, 4), listOf(ids[0], ids[2], ids[3]).map { s.chapterNo(after, it) })
        assertEquals("3", s.card(w.id, ids[2]).plan)
        assertEquals("", s.card(w.id, ids[0]).plan)
    }

    @Test
    fun importingIntoANewWorkDropsTheBlankChapterWithoutPinningNumbers() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        // 设定文档和章名不带第几章的正文一起导：设定包不空了，删掉自带的空白“第1章”也不固定章号。
        s.importPack(w.id, listOf(
            PackImport.classify("细纲.md", "第1章：林月守渡口。\n第2章：沈默过河。"),
            PackImportItem("正文.md", "## 楔子\n林月等船。\n## 引子 雨夜\n沈默过河。\n## 尾声 归途\n老周回家。", PackKind.REFERENCE, asChapters = true),
        ))
        val work = s.get(w.id)!!
        assertEquals(listOf("楔子", "引子 雨夜", "尾声 归途"), work.chapters.map { it.title })
        assertEquals(listOf(1, 2, 3), work.chapters.map { s.chapterNo(work, it.id) })
        assertTrue(work.chapters.all { s.card(w.id, it.id).plan.isEmpty() })
    }

    @Test
    fun resyncingAfterAnEditOffersToRetractEntriesWhoseQuoteIsGone() {
        val s = WorkStore(tmp.newFolder())
        val (w, one, _) = twoChapters(s)
        s.revertChapterSync(w, s.ledgerCommits(w).last().chapterId)
        // 改稿：林月没受伤，老周也没死。
        val edited = "林月躲过了那一刀。顾长风说三日后再来。"
        s.saveText(w, one, edited, count = false)
        val ledger = s.ledger(w)
        val items = PackSync.retractions(edited, one, 1, ledger)
        assertEquals(listOf("撤掉：林月·身体：左臂受了伤", "撤掉：老周死了"), items.map { it.title })
        assertTrue(items.all { it.group == SyncGroup.RETRACT && it.writable && !it.defaultOn && it.where == "从故事账本撤掉" })
        // 人物状态、事件都删掉（不留一条过期的空壳）；都带着现在的样子。
        val state = ledger.single { it.kind == LedgerKind.STATE }
        val event = ledger.single { it.kind == LedgerKind.EVENT }
        assertEquals(listOf(LedgerOp.Remove(state.id, expected = state)), PackSync.ledgerOps(items[0], ledger))
        assertEquals(listOf(LedgerOp.Remove(event.id, expected = event)), PackSync.ledgerOps(items[1], ledger))
        assertEquals(items, PackSync.plan(items, emptyList(), ledger))

        assertEquals(mapOf(PackSync.LEDGER to 2), s.sync(w, items))
        val after = s.ledger(w)
        assertTrue(after.none { it.kind == LedgerKind.EVENT || it.kind == LedgerKind.STATE })
        assertTrue(StoryLedger.snapshot(after, 1).states.isEmpty())
        // 再写一次没有变化，也不再提议撤掉；撤掉也记成一笔，能再撤回来。
        assertEquals(emptyMap<String, Int>(), s.sync(w, items))
        assertTrue(PackSync.retractions(edited, one, 1, after).isEmpty())
        // 把那一句改回来再整理：同一条人物状态照样记得进去。
        s.saveText(w, one, "林月左臂挨了一刀。顾长风说三日后再来。", count = false)
        assertEquals(mapOf(PackSync.LEDGER to 1), s.sync(w, listOf(item(SyncGroup.STATE, LedgerKind.STATE, "左臂受了伤", one, 1, "林月左臂挨了一刀。", "林月", "身体"))))
        assertEquals(listOf("左臂受了伤"), StoryLedger.snapshot(s.ledger(w), 1).states.map { it.text })
        // 撤回这一章的整理是这一章记进去的全部（后记的先撤，最后撤最初那一笔）。
        s.revertChapterSync(w, one)
        assertTrue(s.ledger(w).isEmpty())
        // 收在这一章的旧伏笔，原句没了：撤掉是改回开着。
        val closed = LedgerEntry(id = "p", kind = LedgerKind.PROMISE, text = "沈默欠杜娘一坛酒", from = 1, done = true, closed = 5, quote = "沈默把酒坛放下。", chapterId = "c5", origin = LedgerOrigin.SYNC)
        val retract = PackSync.retractions("沈默没来。", "c5", 5, listOf(closed)).single()
        // 勾上是改回还开着，不是删掉：标题、写在哪都照实说。
        assertEquals("改回没收：沈默欠杜娘一坛酒", retract.title)
        assertEquals("在账本里改回还开着", retract.where)
        val op = PackSync.ledgerOps(retract, listOf(closed)).single() as LedgerOp.Update
        assertTrue(op.entry.let { !it.done && it.closed == null && it.chapterId.isEmpty() && it.quote.isEmpty() })
        assertEquals(closed, op.expected)
    }

    @Test
    fun theWritingTaskWarnsWhenEarlierFinalChaptersAreNotInTheLedger() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        val ids = listOf(w.chapters[0].id) + listOf("第2章", "第3章", "第4章").map { s.addChapter(w.id, w.volumes[0].id, it)!!.second.id }
        ids.take(3).forEachIndexed { i, id -> s.saveText(w.id, id, "第 ${i + 1} 章：林月在渡口。", count = false); s.setStatus(w.id, id, ChapterStatus.FINAL) }
        // 不用账本的作品：不提。
        val quiet = s.writingTask(w.id, ids[3])!!
        assertEquals("", quiet.ledgerLag)
        // 第 1 章整理过，第 2、3 章定稿了还没整理。
        s.updateAssist(w.id) { it.copy(synced = mapOf(ids[0] to SyncMark(ChapterSyncs.hash(s.text(w.id, ids[0])), 1))) }
        val task = s.writingTask(w.id, ids[3])!!
        assertEquals("第 2、3 章已定稿但还没整理进故事账本：账本只记到第 1 章，后面的人物状态、伏笔可能没跟上；可以先点作品页进度卡上的“章待整理”。", task.ledgerLag)
        assertTrue(task.ledgerLag in task.warnings)
        assertTrue(task.blocking.none { "账本" in it })
        // 提醒不进指纹：资料没变，只是提醒变了，旧的审读照样算数。
        assertEquals(quiet.fingerprint, task.fingerprint)
        // 整理以后正文又改过的也算没整理。
        s.updateAssist(w.id) { it.copy(synced = ids.take(3).associateWith { id -> SyncMark(ChapterSyncs.hash(s.text(w.id, id)), 1) }) }
        assertEquals("", s.writingTask(w.id, ids[3])!!.ledgerLag)
        s.setStatus(w.id, ids[0], ChapterStatus.DRAFT, reason = "改一处")
        s.saveText(w.id, ids[0], "第 1 章：林月离开了渡口。", count = false)
        s.setStatus(w.id, ids[0], ChapterStatus.FINAL)
        // 后面第 2、3 章整理过：不说账本记到哪一章。
        assertEquals("第 1 章已定稿但还没整理进故事账本，后面的人物状态、伏笔可能没跟上；可以先点作品页进度卡上的“章待整理”。",
            s.writingTask(w.id, ids[3])!!.ledgerLag)
        // 账本里有手记的条目、一章都没整理过。
        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(kind = LedgerKind.EVENT, text = "老周离开了渡口"))), "手动")
        s.updateAssist(w.id) { it.copy(synced = emptyMap()) }
        assertTrue(s.writingTask(w.id, ids[3])!!.ledgerLag.startsWith("第 1、2、3 章已定稿但还没整理进故事账本：账本里还没有整理过的章，"))
    }

    /** 删卷：整卷记进账本的一批处理、只存一个历史版本；后面的章先倒回，后一章收了前一章的伏笔也撤得干净。 */
    @Test
    fun deletingAVolumeUndoesLaterChaptersFirstAndStoresOneLedgerVersion() {
        val s = WorkStore(tmp.newFolder())
        // 第 1 章埋伏笔、第 2 章收了它，两章都在第二卷。
        val (w, one, two) = twoChapters(s)
        val v2 = s.addVolume(w, "第二卷")!!.volumes.last().id
        s.moveChapterTo(w, one, v2, 0)
        s.moveChapterTo(w, two, v2, 1)
        val versions = s.ledgerVersions(w).size
        s.deleteVolume(w, v2, LedgerOnDelete.RETRACT)
        // 一起撤掉：伏笔没有留成一条指向删掉的章、还开着的孤儿。
        assertTrue(s.ledger(w).toString(), s.ledger(w).isEmpty())
        assertTrue(s.ledgerCommits(w).isEmpty())
        assertEquals(versions + 1, s.ledgerVersions(w).size)
        assertEquals("删除第 2 卷「第二卷」：撤掉这一卷的整理", s.ledgerVersions(w).first().label)
    }

    @Test
    fun deletingABigVolumeKeepsTheLedgerVersionFromBeforeTheDelete() {
        LedgerOnDelete.entries.forEach { mode ->
            val s = WorkStore(tmp.newFolder())
            val w = s.create("渡灯")
            val v2 = s.addVolume(w.id, "第二卷")!!.volumes.last().id
            // 第二卷 32 章，每章整理进账本一条：比账本留的历史版本（30 版）还多。
            val ids = (1..32).map { n -> s.addChapter(w.id, v2, "第${n + 1}章")!!.second.id }
            ids.forEachIndexed { i, id ->
                val n = i + 2
                s.saveText(w.id, id, "老周第${n}次去了渡口。", count = false)
                s.sync(w.id, listOf(item(SyncGroup.EVENT, LedgerKind.EVENT, "老周第${n}次去了渡口", id, n, "老周第${n}次去了渡口。")))
            }
            val before = s.ledgerVersions(w.id)
            assertEquals(32, s.ledger(w.id).size)
            s.deleteVolume(w.id, v2, mode)
            val after = s.ledgerVersions(w.id)
            // 只多一版“删除第 2 卷”，删之前那一版还在，能换回去。
            assertEquals(mode.name, 1, after.count { it.label.startsWith("删除") })
            assertTrue(mode.name, after.first().label.startsWith("删除第 2 卷「第二卷」"))
            assertTrue(mode.name, before.first().at in after.map { it.at })
            if (mode == LedgerOnDelete.RETRACT) assertTrue(s.ledger(w.id).isEmpty())
            else {
                assertTrue(s.ledger(w.id).all { it.recheck })
                // 变更登记照旧一章记一笔。
                assertEquals(32, s.changes(w.id).count { it.kind == ChangeKind.CASCADE && "删掉了" in it.reason })
            }
        }
    }

    /** 整理记录只留最近几笔时按整章去：一章最早那一笔落到外面了，这一章后来的几笔也不留（只撤一半会把旧的永远留在账本里）。 */
    @Test
    fun trimmingTheCommitLogDropsWholeChapters() {
        fun commit(chapterId: String, n: Int) = LedgerCommit(chapterId, n, n.toLong(), "整理第 $n 章", listOf(LedgerOp.Remove("e$n")))
        val all = listOf(commit("c10", 10)) + (1..LedgerCommits.KEEP - 1).map { commit("x$it", 100 + it) } + commit("c10", 11) + commit("c11", 12)
        val kept = LedgerCommits.trim(all)
        assertTrue(kept.none { it.chapterId == "c10" })
        assertEquals(LedgerCommits.KEEP - 1, kept.size)
        assertEquals("c11", kept.last().chapterId)
        // 没超过就原样。
        assertEquals(all.take(5), LedgerCommits.trim(all.take(5)))

        // 存进去也是这样：这一章再撤回就是没有能撤回的整理，不会只撤一半报已撤回。
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val (w, one, _) = twoChapters(s)
        s.saveText(w, one, "林月左臂挨了一刀。老周死在渡口。顾长风说三日后再来。杜娘关了茶馆。", count = false)
        s.sync(w, listOf(item(SyncGroup.EVENT, LedgerKind.EVENT, "杜娘关了茶馆", one, 1, "杜娘关了茶馆。")))
        val others = (1..LedgerCommits.KEEP).map { commit("y$it", 200 + it) }
        val file = File(root, "works/$w/ledger-commits.json")
        file.writeText(LedgerCommits.toJson(s.ledgerCommits(w).take(1) + others.take(LedgerCommits.KEEP - 2) + s.ledgerCommits(w).drop(1)).toString())
        // 再记一笔：最早那笔（第 1 章的）落到外面，第 1 章后记的那笔也去掉。
        s.saveText(w, one, "林月左臂挨了一刀。老周死在渡口。顾长风说三日后再来。杜娘关了茶馆。沈默来了。", count = false)
        s.sync(w, listOf(item(SyncGroup.EVENT, LedgerKind.EVENT, "沈默来了", one, 1, "沈默来了。")))
        assertTrue(s.ledgerCommits(w).none { it.chapterId == one })
        assertEquals("这一章没有能撤回的整理", runCatching { s.revertChapterSync(w, one) }.exceptionOrNull()?.message)
    }

    /** 误会在哪一章解开的记在条目上：重写那一章时不算解开；重新整理时解开它的那句没了，提议改回还没解开。 */
    @Test
    fun aCorrectedBeliefFollowsTheChapterThatCorrectedIt() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        val ids = listOf(w.chapters[0].id) + (2..8).map { s.addChapter(w.id, w.volumes[0].id, "第${it}章")!!.second.id }
        val c3 = ids[2]
        val c7 = ids[6]
        s.saveText(w.id, c3, "林月认定老周是内鬼。", count = false)
        s.setStatus(w.id, c3, ChapterStatus.FINAL)
        // 第 3 章整理进来的误会。
        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(kind = LedgerKind.KNOW, text = "老周是内鬼", subject = "林月", from = 3,
            quote = "林月认定老周是内鬼。", chapterId = c3, origin = LedgerOrigin.SYNC, stance = KnowStance.MISTAKEN))), "整理第 3 章")
        val wrong = s.ledger(w.id).single()
        s.saveText(w.id, c7, "沈默拿出账册：老周不是内鬼。", count = false)
        s.sync(w.id, listOf(SyncItem(SyncGroup.AWARENESS, "林月 不再误会：老周是内鬼", "沈默拿出账册：老周不是内鬼。", PackKind.AWARENESS, name = "林月",
            text = "老周是内鬼", chapterId = c7, chapter = 7, place = SyncPlace.LEDGER, corrects = wrong)))
        val corrected = s.ledger(w.id).single()
        assertEquals(7, corrected.until)
        assertEquals(c7, corrected.correctedIn)
        assertEquals("沈默拿出账册：老周不是内鬼。", corrected.correctedQuote)
        // 存进去、读回来一样；旧账本没有这两项照样读。
        assertEquals(corrected, LedgerEntry.fromJson(JSONObject(corrected.toJson().toString())))
        assertEquals(wrong.copy(correctedIn = "", correctedQuote = ""), LedgerEntry.fromJson(JSONObject(wrong.toJson().toString())))

        // 重写第 7 章：误会还没解开（那是旧稿里的事）；写第 8 章时解开了。
        val work = s.get(w.id)!!
        val at7 = StoryLedger.established(s.ledger(w.id), work, c7, confirmedOnly = false)
        assertNull(at7.single().until)
        assertEquals(listOf("老周是内鬼"), StoryLedger.snapshot(at7, 7).known.map { it.text })
        assertEquals(7, StoryLedger.established(s.ledger(w.id), work, ids[7], confirmedOnly = false).single().until)
        // 第 7 章没定稿：只认定稿的时候也不算解开。
        assertNull(StoryLedger.established(s.ledger(w.id), work, ids[7], confirmedOnly = true).single().until)

        // 改稿后解开它的那一句没了：重新整理时提议改回还没解开，勾上就改回去。
        val edited = "沈默没来。"
        s.saveText(w.id, c7, edited, count = false)
        val retract = PackSync.retractions(edited, c7, 7, s.ledger(w.id)).single()
        assertEquals("改回没解开：林月：老周是内鬼", retract.title)
        assertEquals("在账本里改回还没解开", retract.where)
        assertEquals("沈默拿出账册：老周不是内鬼。", retract.quote)
        s.sync(w.id, listOf(retract))
        val back = s.ledger(w.id).single()
        assertNull(back.until)
        assertEquals("", back.correctedIn)
        assertEquals(c3, back.chapterId)
        assertTrue(StoryLedger.snapshot(s.ledger(w.id), 8).known.any { it.text == "老周是内鬼" })
    }
}
