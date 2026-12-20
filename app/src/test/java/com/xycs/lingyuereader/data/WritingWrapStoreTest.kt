package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.CheckKind
import com.xycs.lingyuereader.DeskChecks
import com.xycs.lingyuereader.ai.DuDengBook
import com.xycs.lingyuereader.ai.WritingTask
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 体检、收尾存下的（写作模式 v2 第 5 步）：体检里“不改”的记在细纲卡上（[ChapterCard.checkSkips]），
 * “可能过时”不另存，按收尾时记的正文指纹（[WorkAssist.synced]）算。两样都跟着备份走，旧版本写的读成没有。虚构作品《渡灯记》。
 */
class WritingWrapStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun skippedCheckItemsStayOnTheChapterCardAndTravelWithTheBackup() {
        val root = tmp.newFolder("writing")
        val book = DuDengBook(root)
        val s = book.store
        val w = book.workId
        val c = book.ch[2]
        val text = "林月站在渡口，冷笑一声。\n门外有人敲了三下。"
        val hook = DeskChecks.key(CheckKind.HOOK, "", text, text.indexOf("门外").let { it until it + 2 })
        assertEquals("HOOK||门外有人敲了三下。", hook)
        s.updateCard(w, c) { it.skipCheck(hook).skipCheck("BANNED|冷笑一声|林月站在渡口，冷笑一声。").skipCheck(hook) }
        // 同一条再记一次不重复，挪到最后。
        assertEquals(listOf("BANNED|冷笑一声|林月站在渡口，冷笑一声。", hook), s.card(w, c).checkSkips)
        // 别的章不受影响。
        assertTrue(s.card(w, book.ch[3]).checkSkips.isEmpty())
        // 记多了只留最近的。
        val many = (0 until ChapterCard.CHECK_SKIPS + 5).fold(ChapterCard()) { card, i -> card.skipCheck("k$i") }
        assertEquals(ChapterCard.CHECK_SKIPS, many.checkSkips.size)
        assertEquals("k5", many.checkSkips.first())

        // 换手机恢复：跟着走。
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(String(s.backup()!!)))
        assertEquals(s.card(w, c).checkSkips, other.card(w, c).checkSkips)

        // 旧版本写的卡片、旧备份没有这一项：读成没有，别的照旧。
        val file = File(root, "works/$w/$c.card.json")
        file.writeText(JSONObject(file.readText()).apply { remove("checkSkips") }.toString())
        val reopened = WorkStore(root).card(w, c)
        assertTrue(reopened.checkSkips.isEmpty())
        assertEquals(3, reopened.points.orEmpty().size)
        // 没有“不改”的卡不写这一项（旧版本读到的和以前一样）。
        assertTrue(!JSONObject(file.readText()).has("checkSkips"))

        // 备份里这一项不是数组：整份不认。
        s.updateCard(w, c) { it.skipCheck(hook) }
        val broken = JSONObject(String(s.backup()!!))
        broken.getJSONArray("works").getJSONObject(0).getJSONObject("cards").getJSONObject(c).put("checkSkips", "门外")
        assertTrue(runCatching { WorkStore(tmp.newFolder()).restoreBackupReport(broken.toString()) }.let { r ->
            r.isFailure || r.getOrNull()?.restored == 0
        })
    }

    @Test
    fun entriesOfAChapterEditedAfterItsWrapArePossiblyStaleAndTheMarkTravelsWithTheBackup() {
        val book = DuDengBook(tmp.newFolder("writing"))
        val s = book.store
        val w = book.workId
        val c = book.ch[2]
        val text = "林月把玉佩翻过来，背面刻着杜字。\n林月右臂的伤好了。"
        s.saveText(w, c, text, count = false)
        val t = WritingTask.WrapUp()
        val r = t.build(book.source(2, text), book.config)
        val jade = r.refs.first { it.entry.text == "玉佩的来历" }.tag
        val arm = r.refs.first { it.entry.text == "右臂受伤" }.tag
        val p = t.parse("""{"summary":"林月看清了玉佩背面的杜字。","updates":[
            {"op":"close","ref":"$jade","quote":"背面刻着杜字"},
            {"op":"add","kind":"知情","subject":"林月","text":"玉佩背面刻着杜字","quote":"背面刻着杜字"},
            {"op":"end","ref":"$arm","quote":"林月右臂的伤好了"}],"next":[]}""", r).value!!
        // 没收尾过：不算过时。
        s.saveText(w, c, text + "\n雨停了。", count = false)
        assertTrue(s.staleLedger(w, c).isEmpty())
        s.saveText(w, c, text, count = false)
        // 收尾（和写作台收好一样）：写账本，记下这一章正文的指纹。
        p.commit(s, w, p.updates.indices.toList())
        s.updateAssist(w) { it.copy(synced = it.synced + (c to SyncMark(ChapterSyncs.hash(text), 1L))) }
        assertTrue(s.staleLedger(w, c).isEmpty())
        assertTrue(s.staleLedger(w).isEmpty())

        // 收尾以后改了这一章：这一章记的（新加的、收掉的伏笔、不再成立的伤）都可能过时；别的条目不算。
        s.saveText(w, c, text + "\n雨停了。", count = false)
        val ledger = s.ledger(w)
        val expected = ledger.filter { it.text in setOf("玉佩的来历", "右臂受伤", "玉佩背面刻着杜字") }.map { it.id }.toSet()
        assertEquals(expected, s.staleLedger(w, c))
        assertEquals(expected, s.staleLedger(w))
        // 按编辑框里还没存的正文算也一样；改回去就不算了。
        assertTrue(s.staleLedger(w, c, text).isEmpty())

        // 换手机恢复：指纹、账本、整理记录跟着走，还是那几条。
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(String(s.backup()!!)))
        assertEquals(expected, other.staleLedger(w, c))
        assertEquals(expected, other.staleLedger(w))

        // 再收尾一次（换成新正文的指纹）：不再标。
        s.updateAssist(w) { it.copy(synced = it.synced + (c to SyncMark(ChapterSyncs.hash(text + "\n雨停了。"), 2L))) }
        assertTrue(s.staleLedger(w).isEmpty())
        // 按章撤回收尾：指纹一起去掉，也不再标。
        other.revertChapterSync(w, c)
        assertTrue(other.staleLedger(w).isEmpty())
    }
}
