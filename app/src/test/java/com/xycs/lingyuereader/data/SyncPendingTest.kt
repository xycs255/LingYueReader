package com.xycs.lingyuereader.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * 旧“整理”没写进去的结果（sync-pending.json）：旧的“整理”删掉以后（第 7 步之四）文件留在盘上不动，打开作品时说一次是哪几章、
 * 要补的在写作台再收一次尾；照旧走写作保存日志、删章时去掉、不进备份、恢复备份时清掉。人名虚构。
 */
class SyncPendingTest {
    @get:Rule val tmp = TemporaryFolder()

    private val body = "林月在渡口等老周。\n杜娘说沈默昨夜里走了。"

    private fun result(chapterId: String, text: String = body): ChapterSyncResult {
        val promise = LedgerEntry(id = "lamp", kind = LedgerKind.PROMISE, text = "铜灯底座的记号", from = 1)
        val wrong = LedgerEntry(id = "w", kind = LedgerKind.KNOW, text = "老周是内鬼", subject = "林月", from = 1, stance = KnowStance.MISTAKEN)
        val items = listOf(
            SyncItem(SyncGroup.EVENT, "沈默走了", "杜娘说沈默昨夜里走了", PackKind.CANON, text = "沈默走了", chapterId = chapterId, chapter = 2,
                place = SyncPlace.LEDGER, entry = LedgerEntry(kind = LedgerKind.EVENT, text = "沈默走了", from = 2, chapterId = chapterId, origin = LedgerOrigin.SYNC)),
            SyncItem(SyncGroup.PROMISE, "推进：铜灯底座的记号", "林月在渡口等老周", PackKind.FORESHADOW, text = "又看见了记号", chapterId = chapterId, chapter = 2,
                place = SyncPlace.LEDGER, advances = promise),
            SyncItem(SyncGroup.AWARENESS, "林月 不再误会：老周是内鬼", "林月在渡口等老周", PackKind.AWARENESS, name = "林月", text = "老周是内鬼",
                chapterId = chapterId, chapter = 2, volume = 1, place = SyncPlace.LEDGER, corrects = wrong),
            SyncItem(SyncGroup.NEW, "新人物：顾长风", "杜娘说沈默昨夜里走了", PackKind.CHARACTER, doc = "人物档案", name = "顾长风",
                fields = listOf("身份" to "船夫", "关系" to "杜娘的表哥"), text = "| 顾长风 | 船夫 |", chapterId = chapterId, chapter = 2,
                docId = null, docTitle = "人物档案", place = SyncPlace.ROW, plannedSectionExists = false),
        )
        return ChapterSyncResult(chapterId, "第二章 渡口", 2, ChapterSyncs.hash(text), items, dropped = 1, known = 2, sourceDigest = ChapterSyncs.digest(text),
            summary = "林月在渡口听说沈默走了。")
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun leftoverResultsAreAnnouncedOnceAndKeptOnDisk() {
        val root = tmp.newFolder()
        val store = WorkStore(root)
        val w = store.create("渡灯")
        val c = w.chapters.single().id
        store.renameChapter(w.id, c, "第2章 渡口")
        // 旧作品没有这个文件：读成空的，什么也不说。
        assertTrue(store.syncPending(w.id).isEmpty)
        assertTrue(store.syncPendingNotice(w.id).isEmpty())
        store.saveText(w.id, c, body, count = false)
        val r = result(c)
        val kept = PendingSync(r, picked = setOf(r.items[1].key), edits = mapOf(r.items[1].key to "记号又露出来了"), at = 100L)
        store.updateSyncPending(w.id) { it.copy(pending = listOf(kept)) }

        // 进程被杀：重新打开，结果、勾选、改动都在。
        val reopened = WorkStore(root)
        assertEquals(kept, reopened.syncPending(w.id).pending.single())
        // 打开作品时说一次：哪几章、怎么补。说过记下来，下次不再说；存着的结果一条不动、文件不删。
        val titles = reopened.syncPendingNotice(w.id)
        assertEquals(listOf("第2章 渡口"), titles)
        assertEquals("旧的“整理”已经去掉：《第2章 渡口》当时整理的结果还没写进设定包，存着没删。要补上，在写作台对这几章再收一次尾", syncPendingMessage(titles))
        assertTrue(WorkStore(root).syncPendingNotice(w.id).isEmpty())
        val after = WorkStore(root).syncPending(w.id)
        assertTrue(after.noticed)
        assertEquals(kept, after.pending.single())
        assertTrue(File(root, "works/${w.id}/sync-pending.json").isFile)
        // 正文改过也不删（不再有恢复整理的流程，没有对不上要清的）。
        store.saveText(w.id, c, body + "\n雾散了。", count = false)
        assertEquals(1, WorkStore(root).syncPending(w.id).pending.size)
        assertEquals(null, syncPendingMessage(emptyList()))
    }

    @Test
    fun moreThanThreeChaptersAreShortenedAndDeletedChaptersAreLeftOut() {
        val store = WorkStore(tmp.newFolder())
        val w = store.create("渡灯")
        val v = w.volumes.single().id
        val ids = listOf(w.chapters.single().id) + listOf("渡口", "夜渡", "客栈", "旧账").map { store.addChapter(w.id, v, it)!!.second.id }
        store.renameChapter(w.id, ids[0], "雪夜")
        store.updateSyncPending(w.id) { it.copy(pending = ids.map { id -> PendingSync(result(id), at = 1L) } + PendingSync(result("gone"), at = 1L)) }
        val titles = store.syncPendingNotice(w.id)
        assertEquals(listOf("雪夜", "渡口", "夜渡", "客栈", "旧账"), titles)
        assertTrue(syncPendingMessage(titles)!!.startsWith("旧的“整理”已经去掉：《雪夜》、《渡口》、《夜渡》等 5 章当时整理的结果"))
        // 记下说过了：存档读回来还在。
        assertTrue(SyncPendings.parse(SyncPendings.toJson(store.syncPending(w.id)).toString()).noticed)
        assertFalse(SyncPendings.parse(SyncPendings.toJson(SyncPendingState(pending = listOf(PendingSync(result("x"))))).toString()).noticed)
    }

    @Test
    fun theSaveGoesThroughTheJournalAndADamagedFileIsSetAside() {
        val root = tmp.newFolder()
        val store = WorkStore(root)
        val w = store.create("渡灯")
        val c = w.chapters.single().id
        store.saveText(w.id, c, body, count = false)
        val before = store.get(w.id)!!.updatedAt
        store.updateSyncPending(w.id) { it.copy(pending = listOf(PendingSync(result(c), at = 1L))) }
        // 只是本机的暂存：不改作品的修改时间（不该让本机的作品看起来比备份新）。
        assertEquals(before, store.get(w.id)!!.updatedAt)
        assertFalse(File(root, "works/${w.id}/.pending-save.json").exists())

        // 写到一半断电：日志还在、文件已经写好。重新打开时按日志修好，之后照常能存。
        val file = File(root, "works/${w.id}/sync-pending.json")
        val bytes = file.readBytes()
        File(root, "works/${w.id}/.pending-save.json").writeText(
            JSONObject().put("kind", "pending").put("id", w.id).put("digest", sha(bytes)).put("beforeDigest", sha(byteArrayOf())).toString(),
        )
        val reopened = WorkStore(root)
        assertFalse(File(root, "works/${w.id}/.pending-save.json").exists())
        assertEquals(1, reopened.syncPending(w.id).pending.size)
        // 修好暂存不算改了作品：修改时间不动，也不留“修复过”的标记（恢复备份时不该因此当本机较新、保留本机草稿）。
        assertEquals(before, reopened.get(w.id)!!.updatedAt)
        assertFalse(File(root, "works/${w.id}/.recovered-save.json").exists())
        reopened.updateSyncPending(w.id) { it.without(listOf(c)) }
        assertFalse(file.exists())

        // 读不出：另存坏文件，当作没有。
        file.writeText("{\"format\":1,\"pending\":[{\"result\":{}}]}")
        assertTrue(reopened.syncPending(w.id).isEmpty)
        assertTrue(File(file.parentFile, "sync-pending.json.damaged").isFile)
    }

    @Test
    fun deletingTheChapterAndRestoringABackupClearIt() {
        val dirs = listOf(tmp.newFolder("a"), tmp.newFolder("b"))
        val a = WorkStore(dirs[0])
        val w = a.create("渡灯")
        val first = w.chapters.single().id
        val second = a.addChapter(w.id, w.volumes.single().id)!!.second.id
        listOf(first, second).forEach { a.saveText(w.id, it, body, count = false) }
        // 上次写进去时两章各有没要的，又整理了两章还没写。
        a.updateSyncPending(w.id) {
            SyncPendingState(
                pending = listOf(PendingSync(result(first), at = 1L), PendingSync(result(second), at = 1L)),
                declined = mapOf(first to SyncDeclined(ChapterSyncs.hash(body), setOf("k1")), second to SyncDeclined(ChapterSyncs.hash(body), setOf("k2"))),
            )
        }
        assertEquals(2, a.syncPending(w.id).pending.size)

        // 删章：这一章的暂存和上次没要的一起去掉，别的章不动。
        a.deleteChapter(w.id, second)
        val left = a.syncPending(w.id)
        assertEquals(listOf(first), left.pending.map { it.result.chapterId })
        assertEquals(setOf(first), left.declined.keys)
        assertEquals(setOf("k1"), left.declinedOf(first, ChapterSyncs.hash(body)))
        // 正文哈希对不上：不算上次没要。
        assertTrue(left.declinedOf(first, ChapterSyncs.hash(body) + 1).isEmpty())

        // 不进备份；恢复备份时本机暂存的清掉。
        val backup = String(a.backup()!!)
        assertFalse("sync-pending" in backup || "sourceDigest" in backup)
        val b = WorkStore(dirs[1])
        assertEquals(1, b.restoreBackup(backup))
        assertTrue(b.syncPending(w.id).isEmpty)
        val later = JSONObject(backup).apply { getJSONArray("works").getJSONObject(0).put("updatedAt", a.get(w.id)!!.updatedAt + 1_000_000) }.toString()
        assertEquals(1, a.restoreBackup(later))
        assertFalse(File(dirs[0], "works/${w.id}/sync-pending.json").exists())
    }

    @Test
    fun savingAPendingResultTakesTheLocksInTheSameOrderAsOtherWrites() {
        val store = WorkStore(tmp.newFolder())
        val w = store.create("渡灯")
        val c = w.chapters.single().id
        store.saveText(w.id, c, body, count = false)
        val r = result(c)
        // 一边像正文自动保存那样先拿着本对象、再要同目录的锁；一边改暂存。顺序反了两边会互相等死。
        var saver: Thread? = null
        val holder = Thread {
            synchronized(store) {
                saver = Thread { store.updateSyncPending(w.id) { it.copy(pending = listOf(PendingSync(r, at = 1L))) } }.apply { isDaemon = true; start() }
                val until = System.currentTimeMillis() + 2_000
                while (saver!!.state != Thread.State.BLOCKED && saver!!.isAlive && System.currentTimeMillis() < until) Thread.sleep(5)
                store.withProcessLock { }
            }
        }.apply { isDaemon = true; start() }
        holder.join(5_000)
        saver?.join(5_000)
        assertFalse("拿着本对象的一边卡住了", holder.isAlive)
        assertFalse("改暂存的一边卡住了", saver!!.isAlive)
        assertEquals(r, store.syncPending(w.id).pending.single().result)
    }
}
