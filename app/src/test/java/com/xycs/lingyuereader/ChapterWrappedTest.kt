package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.ChapterSyncs
import com.xycs.lingyuereader.data.PackImport
import com.xycs.lingyuereader.data.SyncMark
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.flagged
import com.xycs.lingyuereader.data.wrapped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * “已收尾”全书只有一个判断（[wrapped]：状态是已收尾）：作品页的“已收尾 N / 共 M 章”、竖条图、章纲状态点和卷上的计数
 * 都按它数，数出来一样。收好以后又改过正文的仍算已收尾，章纲上写“收尾后改过”、竖条图上标小红点；导入时标“已定”的、
 * 以前手动定稿的（没记过收尾指纹）也是已收尾。不起界面，人名虚构（《渡灯》）。
 */
class ChapterWrappedTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun everyPlaceCountsWrappedChaptersTheSameWay() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        val volume = w.volumes[0].id
        val ids = listOf(w.chapters[0].id) + List(4) { s.addChapter(w.id, volume)!!.second.id }
        val texts = listOf("林月在渡口等船。", "沈默撑伞过来。", "老周把门闩插上。", "杜娘在染坊晾布。", "")
        ids.zip(texts).forEach { (id, t) -> if (t.isNotEmpty()) s.saveText(w.id, id, t, count = false) }
        // 第 1 章：收好了（已收尾、记了指纹）。第 2 章：收好以后又改了正文。第 3 章：以前手动定稿，没记过指纹。
        // 第 4 章：旧版“整理进设定包”记过指纹，但没收尾（还是草稿）。第 5 章：没正文。
        listOf(0, 1, 2).forEach { s.setStatus(w.id, ids[it], ChapterStatus.FINAL, "测试") }
        s.updateAssist(w.id) { a ->
            a.copy(synced = listOf(0, 1, 3).associate { ids[it] to SyncMark(ChapterSyncs.hash(texts[it]), 1L) })
        }
        s.saveText(w.id, ids[1], "沈默撑伞过来，雨停了。", count = false)
        listOf(0, 1).forEach { i -> s.updateCard(w.id, ids[i]) { it.copy(summary = "第${i + 1}章的摘要。") } }

        val work = s.get(w.id)!!
        val rows = s.outlineRows(w.id)
        // 作品页和竖条图卷名旁的“已收尾 N / M”数的，和章纲状态点数的，是同一批。
        val wrapped = work.chapters.filter { it.wrapped }.map { it.id }
        assertEquals(ids.take(3), wrapped)
        assertEquals(wrapped, rows.filter { it.status == OutlineStatus.WRAPPED }.map { it.chapterId })
        assertEquals(listOf(OutlineStatus.WRAPPED, OutlineStatus.WRAPPED, OutlineStatus.WRAPPED, OutlineStatus.WRITING, OutlineStatus.UNWRITTEN),
            rows.map { it.status })
        // 收好以后又改过的：仍是已收尾，章纲上写“收尾后改过”；以前手动定稿的没有指纹，不算改过。
        assertEquals(listOf(false, true, false, false, false), rows.map { it.editedAfterWrap })
        assertEquals("已收尾 · 收尾后改过", com.xycs.lingyuereader.ui.outlineStatusLabel(rows[1]))
        assertEquals("已收尾", com.xycs.lingyuereader.ui.outlineStatusLabel(rows[2]))
        // 竖条图上的小红点：没收尾的（第 4 章，哪怕旧版整理过），和收好以后又改过的（第 2 章）。
        assertEquals(listOf(ids[1], ids[3]), s.flagged(w.id).map { it.id })
        assertTrue(ChapterSyncs.editedAfterWrap(work.chapters[1], s.assist(w.id).synced[ids[1]]) { s.text(w.id, ids[1]) })
        assertFalse(ChapterSyncs.editedAfterWrap(work.chapters[2], null) { error("没指纹的不用读正文") })
        // 补摘要：有正文、没摘要，正文也不是记过指纹的那份：手动定稿、没指纹的第 3 章要补；第 4 章旧版整理时写过（指纹对得上），不碰。
        assertEquals(listOf(ids[2]), OutlinePlan.needSummary(rows).map { it.chapterId })

        // 撤回收尾：改回修订，各处一起不算了。
        s.setStatus(w.id, ids[1], ChapterStatus.REVISION, "撤回收尾")
        val after = s.outlineRows(w.id)
        assertEquals(OutlineStatus.WRITING, after[1].status)
        assertFalse(after[1].editedAfterWrap)
        assertEquals(2, s.get(w.id)!!.chapters.count { it.wrapped })
        assertEquals(listOf(ids[1], ids[3]), s.flagged(w.id).map { it.id })
    }

    @Test
    fun importedSettledTextIsWrappedEverywhere() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        s.importPack(w.id, listOf(
            PackImport.classify("已定正文_第1-1章.md", "## 第一章 雾渡\n林月到了渡口。"),
            PackImport.classify("草稿_第2-2章.md", "## 第二章 茶钱\n杜娘把茶碗推过来。"),
        ))
        val work = s.get(w.id)!!
        val rows = s.outlineRows(w.id)
        // 导入时标“已定”的：状态是已收尾，章纲上也是已收尾（以前章纲按指纹算，显示“在写”），不标红点、不算收尾后改过。
        assertEquals(listOf(true, false), work.chapters.map { it.wrapped })
        assertEquals(listOf(OutlineStatus.WRAPPED, OutlineStatus.WRITING), rows.map { it.status })
        assertFalse(rows[0].editedAfterWrap)
        assertEquals(listOf(work.chapters[1].id), s.flagged(w.id).map { it.id })
        // 存储格式不变：还是那个状态值，没有另记什么。
        assertEquals(ChapterStatus.FINAL, work.chapters[0].status)
        assertTrue(s.assist(w.id).synced.isEmpty())
        // 导入的长书没摘要：两章都要补（已定的那章也补，它没收过尾）。
        assertEquals(work.chapters.map { it.id }, OutlinePlan.needSummary(rows).map { it.chapterId })
        s.updateCard(w.id, work.chapters[0].id) { ChapterCard(summary = "林月到了渡口。") }
        assertEquals(listOf(work.chapters[1].id), OutlinePlan.needSummary(s.outlineRows(w.id)).map { it.chapterId })
    }
}
