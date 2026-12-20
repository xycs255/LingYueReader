package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.WritingModel
import com.xycs.lingyuereader.testing.waitUntil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 草稿页删了以后的旧数据（写作模式 v2 第 7 步）：各章留着的 AI 草稿打开作品时存成历史版本，转一次、不重复，
 * 恢复带草稿的旧备份也转；草稿文件、备份键、旧设置照读照存；体检表“带进下一章”改成加要点。文本自造、人名虚构。
 */
class LegacyDraftDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private val body = "林月推开客栈的门，雨还在下。"
    private val draft = "老周把灯挂上船头。\n沈默站在渡口，没有上船。"

    private fun history(store: WorkStore, workId: String, chapterId: String): List<String> =
        store.history(workId, chapterId).map { store.snapshotText(workId, chapterId, it.at)!! }

    @Test fun anOldDraftBecomesOneMoreHistoryVersionAndItsFilesStay() {
        val dir = tmp.newFolder("writing")
        val store = WorkStore(dir)
        val w = store.create("渡灯")
        val c = w.chapters[0].id
        store.saveText(w.id, c, body, count = false)
        store.snapshot(w.id, c, body)
        store.saveDraft(w.id, c, draft)
        assertEquals(1, store.migrateDrafts(w.id))
        assertEquals(listOf(draft, body), history(store, w.id, c))
        // 正文不动；草稿文件、备份里的草稿都还在。
        assertEquals(body, store.text(w.id, c))
        assertEquals(draft, store.draft(w.id, c))
        val backup = JSONObject(String(store.backup()!!))
        assertTrue(backup.toString().contains("\"drafts\""))
        // 没有草稿的作品、空章什么都不写。
        val empty = store.create("空的")
        assertEquals(0, store.migrateDrafts(empty.id))
        assertFalse(File(dir, "works/${empty.id}/${WorkStore.DRAFTS_CONVERTED}").exists())
    }

    @Test fun theFirstDraftAndTheAlternateAreKeptBeforeTheDraft() {
        val store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        val c = w.chapters[0].id
        store.saveDraft(w.id, c, draft, revision = DraftRevisionSnapshot("老周挂灯。", alternateText = "老周挂灯，沈默不走。"))
        assertEquals(3, store.migrateDrafts(w.id))
        // 新的在前：最新的一版是草稿本身。
        assertEquals(listOf(draft, "老周挂灯，沈默不走。", "老周挂灯。"), history(store, w.id, c))
        // 初稿和草稿一样的不重复存。
        val other = store.addChapter(w.id, w.volumes[0].id, "第二章")!!.second.id
        store.saveDraft(w.id, other, draft, revision = DraftRevisionSnapshot(draft))
        assertEquals(1, store.migrateDrafts(w.id))
        assertEquals(listOf(draft), history(store, w.id, other))
    }

    @Test fun runningItAgainAddsNothing() {
        val dir = tmp.newFolder("writing")
        val store = WorkStore(dir)
        val w = store.create("渡灯")
        val c = w.chapters[0].id
        store.saveDraft(w.id, c, draft)
        assertEquals(1, store.migrateDrafts(w.id))
        assertEquals(0, store.migrateDrafts(w.id))
        // 重启以后、标记丢了：历史里已经有一模一样的一版，也不再存。
        assertEquals(0, WorkStore(dir).migrateDrafts(w.id))
        assertTrue(File(dir, "works/${w.id}/${WorkStore.DRAFTS_CONVERTED}").delete())
        store.snapshot(w.id, c, body)
        assertEquals(0, store.migrateDrafts(w.id))
        assertEquals(listOf(body, draft), history(store, w.id, c))
        // 草稿变了（比如旧版 App 又写了一份）：再转这一份。
        store.saveDraft(w.id, c, "杜娘在岸上喊了一声。")
        assertEquals(1, store.migrateDrafts(w.id))
        assertEquals(3, store.history(w.id, c).size)
    }

    @Test fun restoringAnOldBackupWithDraftsConvertsThemOnce() {
        val store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        val c = w.chapters[0].id
        store.saveText(w.id, c, body, count = false)
        store.saveDraft(w.id, c, draft)
        // 旧版 App 做的备份：那时还没转过。
        val old = String(store.backup()!!)

        // 恢复到另一台机器（空的）：打开作品时转，转一次。
        val fresh = WorkStore(tmp.newFolder("fresh"))
        assertEquals(1, fresh.restoreBackup(old))
        assertEquals(draft, fresh.draft(w.id, c))
        assertEquals(1, fresh.migrateDrafts(w.id))
        assertEquals(0, fresh.migrateDrafts(w.id))
        assertEquals(listOf(draft), history(fresh, w.id, c).filter { it == draft })

        // 本机转过以后，又恢复一份更新的旧备份（另一台还是旧版 App 的机器上做的，草稿一样）：
        // 再转一遍，历史里已经有，不重复。标记按草稿内容记，备份里的草稿换了也会再转（见上一个测试）。
        assertEquals(1, store.migrateDrafts(w.id))
        val elsewhere = WorkStore(tmp.newFolder("elsewhere"))
        assertEquals(1, elsewhere.restoreBackup(old))
        elsewhere.update(w.id) { it }
        assertEquals(1, store.restoreBackup(String(elsewhere.backup()!!)))
        assertEquals(0, store.migrateDrafts(w.id))
        assertEquals(1, history(store, w.id, c).count { it == draft })
    }

    @Test fun openingAWorkConvertsItsDrafts() {
        val store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        val c = w.chapters[0].id
        store.saveDraft(w.id, c, draft)
        val model = WritingModel(store, scope) { throw AssertionError(it) }
        model.openWork(w.id)
        waitUntil("转成历史版本") { store.history(w.id, c).isNotEmpty() }
        // 同一次启动里恢复了带另一份草稿的备份，再打开也转。
        val other = WorkStore(tmp.newFolder("other"))
        other.restoreBackup(String(store.backup()!!))
        other.saveDraft(w.id, c, "杜娘在岸上喊了一声。")
        store.restoreBackup(String(other.backup()!!))
        model.openWork(w.id)
        waitUntil("再转一次") { store.history(w.id, c).size == 2 }
        assertEquals("杜娘在岸上喊了一声。", history(store, w.id, c).first())
    }

    @Test fun carryingAColdThreadAddsAPointToTheNextChapter() {
        val store = WorkStore(tmp.newFolder("writing"))
        val w = store.create("渡灯")
        store.saveText(w.id, w.chapters[0].id, body, count = false)
        val next = store.addChapter(w.id, w.volumes[0].id, "第二章 夜渡")!!.second.id
        store.saveCard(w.id, next, ChapterCard(facts = "沈默把船撑到北岸"))
        val model = WritingModel(store, scope) { }
        val row = PulseRow(PulseKind.THREAD, "暗线", PulseState.COLD, lastNo = 1, idle = 11)
        val done = mutableListOf<String>()
        model.carryToNext(w.id, row) { id, _ -> done += id }
        waitUntil("加进要点") { done.isNotEmpty() }
        assertEquals(listOf(next), done)
        // 没存过要点的卡：按旧细纲推导的那条先存下，再接上这一条。
        assertEquals(listOf("沈默把船撑到北岸", "推进「暗线」这条线（已经 11 章没动）"), store.card(w.id, next).points!!.map { it.text })
        // 再点一次不重复加。
        model.carryToNext(w.id, row) { id, _ -> done += id }
        waitUntil("再点一次") { done.size == 2 }
        assertEquals(2, store.card(w.id, next).points!!.size)
    }

    /** 以前整章草稿“审读后自动修订”的开关：设置项删了，存着的照读照存、随备份。 */
    @Test fun theOldAutoReviseSettingStillRoundTrips() {
        assertFalse(WorkAssist().autoRevise)
        val dir = tmp.newFolder("writing")
        val store = WorkStore(dir)
        val w = store.create("渡灯")
        val file = File(dir, "works/${w.id}/assist.json")
        store.updateAssist(w.id) { it.copy(learned = listOf("对白说完就收住")) }
        assertFalse(JSONObject(file.readText()).has("autoRevise"))
        store.updateAssist(w.id) { it.copy(autoRevise = true, draftPrep = false, planOptions = true) }
        assertTrue(JSONObject(file.readText()).getBoolean("autoRevise"))
        WorkStore(dir).assist(w.id).let {
            assertTrue(it.autoRevise)
            assertFalse(it.draftPrep)
            assertTrue(it.planOptions)
        }
        val other = WorkStore(tmp.newFolder("restored"))
        assertEquals(1, other.restoreBackup(String(store.backup()!!)))
        assertTrue(other.assist(w.id).autoRevise)
    }
}
