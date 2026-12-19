package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ChapterSyncResult
import com.xycs.lingyuereader.SyncSession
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
 * 还没写进去的整理结果（sync-pending.json）：进程被杀以后还在、按正文指纹认、走写作保存日志、删章时去掉、不进备份、恢复备份时清掉；
 * 写进去时没要的条目记下来，正文没改又整理一次时默认不勾。人名虚构。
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
    fun aPendingResultSurvivesARestartUntilTheTextChanges() {
        val root = tmp.newFolder()
        val store = WorkStore(root)
        val w = store.create("渡灯")
        val c = w.chapters.single().id
        // 整理结果记的是第 2 章（[result]）：章名照它起，章号对得上。
        store.renameChapter(w.id, c, "第2章 渡口")
        // 旧作品没有这个文件：读成空的。
        assertTrue(store.syncPending(w.id).isEmpty)
        store.saveText(w.id, c, body, count = false)
        val r = result(c)
        val session = SyncSession(w.id, total = 1, done = 1).with(r)
            .let { it.copy(picked = it.picked - r.items[0].key, edits = mapOf(r.items[1].key to "记号又露出来了"), payoffs = mapOf("别的章|x" to 3)) }
        store.keepSyncPending(w.id, session.pending(100L))

        // 进程被杀：重新打开，结果、勾选、改动都在，别的章的改动不带过来。
        val (list, declined) = WorkStore(root).restorableSyncPending(w.id)
        val back = list.single()
        assertEquals(r, back.result)
        assertEquals(session.picked, back.picked)
        assertEquals(mapOf(r.items[1].key to "记号又露出来了"), back.edits)
        assertTrue(back.payoffs.isEmpty())
        assertTrue(declined.isEmpty())
        val restored = SyncSession.restored(w.id, list)
        assertEquals(session.picked, restored.picked)
        assertEquals(session.edits, restored.edits)

        // 正文改过：对不上，不恢复，顺手清掉。
        store.saveText(w.id, c, body + "\n雾散了。", count = false)
        assertTrue(store.restorableSyncPending(w.id).first.isEmpty())
        assertTrue(store.syncPending(w.id).pending.isEmpty())
    }

    @Test
    fun theSaveGoesThroughTheJournalAndADamagedFileIsSetAside() {
        val root = tmp.newFolder()
        val store = WorkStore(root)
        val w = store.create("渡灯")
        val c = w.chapters.single().id
        store.saveText(w.id, c, body, count = false)
        val before = store.get(w.id)!!.updatedAt
        store.keepSyncPending(w.id, SyncSession(w.id).with(result(c)).pending(1L))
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
        reopened.forgetSyncPending(w.id, listOf(c))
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
        // 上次写进去时两章各有没要的，这次又整理了两章还没写。
        a.forgetSyncPending(w.id, emptyList(), mapOf(first to SyncDeclined(ChapterSyncs.hash(body), setOf("k1")), second to SyncDeclined(ChapterSyncs.hash(body), setOf("k2"))))
        a.keepSyncPending(w.id, SyncSession(w.id).with(result(first)).with(result(second)).pending(1L))
        assertEquals(2, a.syncPending(w.id).pending.size)

        // 删章：这一章的暂存和上次没要的一起去掉，别的章不动。
        a.deleteChapter(w.id, second)
        val left = a.syncPending(w.id)
        assertEquals(listOf(first), left.pending.map { it.result.chapterId })
        assertEquals(setOf(first), left.declined.keys)
        // 写进去了：这一章的暂存去掉，“上次没要”换成这次没要的。
        val written = a.forgetSyncPending(w.id, listOf(first), mapOf(first to SyncDeclined(ChapterSyncs.hash(body), setOf("k3"))))
        assertTrue(written.pending.isEmpty())
        assertEquals(setOf("k3"), written.declinedOf(first, ChapterSyncs.hash(body)))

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
    fun itemsLeftOutLastTimeStartUncheckedWhenTheTextIsTheSame() {
        val r = result("c")
        val key = r.items[0].key
        val fresh = SyncSession("w").with(r)
        assertTrue(key in fresh.picked)
        val again = SyncSession("w").with(r, declined = setOf(key))
        assertFalse(key in again.picked)
        assertTrue(key in again.declined)
        assertTrue(r.items[1].key in again.picked)
        // 同一章再整理一次：换掉这一章原来的“上次没要”。
        assertTrue(again.with(r).declined.isEmpty())
        // 正文哈希对不上：不算上次没要。
        val state = SyncPendingState(declined = mapOf("c" to SyncDeclined(r.hash, setOf(key))))
        assertEquals(setOf(key), state.declinedOf("c", r.hash))
        assertTrue(state.declinedOf("c", r.hash + 1).isEmpty())
    }

    @Test
    fun savingAPendingResultTakesTheLocksInTheSameOrderAsOtherWrites() {
        val store = WorkStore(tmp.newFolder())
        val w = store.create("渡灯")
        val c = w.chapters.single().id
        store.saveText(w.id, c, body, count = false)
        val r = result(c)
        // 一边像正文自动保存那样先拿着本对象、再要同目录的锁；一边暂存整理结果。顺序反了两边会互相等死。
        var saver: Thread? = null
        val holder = Thread {
            synchronized(store) {
                saver = Thread { store.keepSyncPending(w.id, listOf(PendingSync(r, at = 1L))) }.apply { isDaemon = true; start() }
                val until = System.currentTimeMillis() + 2_000
                while (saver!!.state != Thread.State.BLOCKED && saver!!.isAlive && System.currentTimeMillis() < until) Thread.sleep(5)
                store.withProcessLock { }
            }
        }.apply { isDaemon = true; start() }
        holder.join(5_000)
        saver?.join(5_000)
        assertFalse("拿着本对象的一边卡住了", holder.isAlive)
        assertFalse("暂存整理结果的一边卡住了", saver!!.isAlive)
        assertEquals(r, store.syncPending(w.id).pending.single().result)
    }

    /** 存下以后前面删了一章、这一章挪了：章号对不上了，不恢复（条目会按旧章号记进账本），顺手清掉。 */
    @Test
    fun aPendingResultIsDroppedWhenTheChapterNumberChanged() {
        val store = WorkStore(tmp.newFolder())
        val w = store.create("渡灯")
        val first = w.chapters.single().id
        store.renameChapter(w.id, first, "楔子")
        val second = store.addChapter(w.id, w.volumes.single().id, "渡口")!!.second.id
        store.saveText(w.id, second, body, count = false)
        store.keepSyncPending(w.id, SyncSession(w.id).with(result(second)).pending(1L))
        assertEquals(listOf(second), store.restorableSyncPending(w.id).first.map { it.result.chapterId })

        // 删了前面那一章：这一章成了第 1 章，正文没变也不恢复。
        store.deleteChapter(w.id, first)
        assertTrue(store.restorableSyncPending(w.id).first.isEmpty())
        assertTrue(store.syncPending(w.id).pending.isEmpty())

        // 挪到第二卷：章号没变、卷号变了，也不恢复。
        val third = store.addChapter(w.id, w.volumes.single().id, "茶馆")!!.second.id
        store.saveText(w.id, third, body, count = false)
        store.keepSyncPending(w.id, SyncSession(w.id).with(result(third)).pending(1L))
        assertEquals(listOf(third), store.restorableSyncPending(w.id).first.map { it.result.chapterId })
        val v2 = store.addVolume(w.id, "第二卷")!!.volumes.last().id
        store.moveChapterTo(w.id, third, v2, 0)
        assertEquals(2, store.chapterNo(store.get(w.id)!!, third))
        assertTrue(store.restorableSyncPending(w.id).first.isEmpty())
    }
}
