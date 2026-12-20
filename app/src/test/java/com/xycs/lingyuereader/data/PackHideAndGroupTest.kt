package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 写作模式 v2 的设定隐藏（[PackDoc.hideUntil]）和分组（[PackGroup]）。 */
class PackHideAndGroupTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun everyKindHasAGroupAndTheLedgerExportIsAnAttachment() {
        val expected = mapOf(
            PackKind.OUTLINE to PackGroup.SETTING, PackKind.INVARIANT to PackGroup.SETTING, PackKind.CANON to PackGroup.SETTING,
            PackKind.CHARACTER to PackGroup.SETTING, PackKind.VOICE to PackGroup.SETTING, PackKind.REFERENCE to PackGroup.SETTING,
            PackKind.STYLE to PackGroup.METHOD, PackKind.RULES to PackGroup.METHOD, PackKind.TECHNIQUE to PackGroup.METHOD,
            PackKind.AWARENESS to PackGroup.STATE_SOURCE, PackKind.FORESHADOW to PackGroup.STATE_SOURCE,
            PackKind.INSTRUCTION to PackGroup.ATTACHMENT, PackKind.VOLUME to PackGroup.ATTACHMENT,
        )
        assertEquals(PackKind.entries.toSet(), expected.keys)
        expected.forEach { (kind, group) -> assertEquals(kind.name, group, kind.group) }
        assertEquals(PackGroup.ATTACHMENT, PackDoc("a", PackKind.REFERENCE, LEDGER_EXPORT_TITLE).group)
        assertEquals(PackGroup.SETTING, PackDoc("a", PackKind.REFERENCE, "渡口地图").group)
    }

    @Test
    fun hideUntilRoundTripsAndOldIndexesReadAsNotHidden() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val volume = w.volumes.single().id
        val second = s.addChapter(w.id, volume)!!.second.id
        val doc = s.addPackDoc(w.id, PackKind.OUTLINE, "总纲", "结局：沈默是灯主。")
        assertNull(doc.hideUntil)
        s.updatePackDoc(w.id, doc.id) { it.copy(hideUntil = second) }
        assertEquals(second, WorkStore(root).pack(w.id).single().hideUntil)
        // 别的改动不把它丢掉。
        s.updatePackDoc(w.id, doc.id) { it.copy(title = "总纲（改）") }
        assertEquals(second, s.pack(w.id).single().hideUntil)

        // 旧版写的索引：没有这一项，读成不隐藏。
        val index = File(root, "works/${w.id}/pack/index.json")
        val raw = JSONArray(index.readText())
        raw.getJSONObject(0).remove("hideUntil")
        index.writeText(raw.toString())
        assertNull(WorkStore(root).pack(w.id).single().hideUntil)
    }

    @Test
    fun hiddenOnlyBeforeTheChapterAndADeletedChapterUnhides() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val volume = w.volumes.single().id
        val first = w.chapters.single().id
        val second = s.addChapter(w.id, volume)!!.second.id
        val third = s.addChapter(w.id, volume)!!.second.id
        val doc = PackDoc("d", PackKind.OUTLINE, "总纲", hideUntil = second)
        val work = s.get(w.id)!!
        assertTrue(doc.hiddenFor(work, first))
        assertFalse(doc.hiddenFor(work, second))
        assertFalse(doc.hiddenFor(work, third))
        assertFalse(doc.hideLost(work))
        assertFalse(PackDoc("d", PackKind.OUTLINE, "总纲").hiddenFor(work, first))

        val after = s.deleteChapter(w.id, second)!!
        assertFalse(doc.hiddenFor(after, first))
        assertTrue(doc.hideLost(after))
    }

    @Test
    fun hideUntilTravelsWithTheBackupAndABadValueIsRejected() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val chapter = w.chapters.single().id
        val doc = s.addPackDoc(w.id, PackKind.CHARACTER, "人物", "沈默：灯主。")
        s.updatePackDoc(w.id, doc.id) { it.copy(hideUntil = chapter) }
        val backup = String(s.backup()!!)
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(backup))
        assertEquals(chapter, other.pack(w.id).single().hideUntil)
        assertEquals("沈默：灯主。", other.packText(w.id, doc.id))

        val bad = JSONObject(backup)
        bad.getJSONArray("works").getJSONObject(0).getJSONArray("pack").getJSONObject(0).put("hideUntil", 12)
        assertTrue(runCatching { WorkStore(tmp.newFolder()).restoreBackup(bad.toString()) }.isFailure)
    }

    @Test
    fun aDamagedHideUntilQuarantinesTheIndex() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        s.addPackDoc(w.id, PackKind.CHARACTER, "人物", "沈默：灯主。")
        val index = File(root, "works/${w.id}/pack/index.json")
        val raw = JSONArray(index.readText())
        raw.getJSONObject(0).put("hideUntil", "不是/章 id")
        index.writeText(raw.toString())
        assertTrue(WorkStore(root).pack(w.id).isEmpty())
        assertTrue(File(index.parentFile, "index.json.damaged").isFile)
    }
}
