package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.HandoffOrigin
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.handoffEdit
import com.xycs.lingyuereader.data.saveHandoffEdit
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 章纲上的交接卡（第 7 步之四）：没存过时本机从结尾抽一份给作者看（不存）；作者改了存下记成“你改过的”，正文之后改了照用、标一句；
 * 换回自动抽的就删掉存着的那份。人名虚构。
 */
class OutlineHandoffTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ending = "林月把灯笼挂上船头。\n沈默站在渡口，问她：“你到底要去哪？”"

    private fun book(): Triple<WorkStore, String, String> {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        val c = w.chapters.single().id
        s.renameChapter(w.id, c, "第一章 渡口")
        s.addPackDoc(w.id, PackKind.CHARACTER, "人物档案", "# 人物档案\n## 林月\n渡口茶馆的伙计。\n## 沈默\n常来喝茶的客人。")
        return Triple(s, w.id, c)
    }

    @Test
    fun anEmptyChapterHasNoCardAndAWrittenOneGetsALocalDraft() {
        val (s, w, c) = book()
        assertNull(s.handoffEdit(w, c))
        s.saveText(w, c, ending, count = false)
        val edit = s.handoffEdit(w, c)!!
        assertFalse(edit.stored)
        assertEquals("第一章 渡口", edit.title)
        assertEquals(HandoffOrigin.LOCAL, edit.card.origin)
        // 在场的人从人物档案里认，没了结的接住结尾那句问话。
        assertTrue(edit.card.people.map { it.name }.toString(), edit.card.people.any { it.name == "沈默" })
        // 只是给作者看：读一次不存。
        assertNull(s.handoff(w, c))
    }

    @Test
    fun theAuthorsCardIsKeptAcrossEditsAndCanBeDropped() {
        val (s, w, c) = book()
        s.saveText(w, c, ending, count = false)
        val draft = s.handoffEdit(w, c)!!.card
        s.saveHandoffEdit(w, c, draft.copy(scene = "  渡口  ", hook = "门外有人喊“月丫头”", open = listOf("林月要去哪", " ", "沈默的来历")), now = 42L)
        val saved = s.handoff(w, c)!!
        assertEquals(HandoffOrigin.AUTHOR, saved.origin)
        assertEquals("渡口", saved.scene)
        assertEquals(listOf("林月要去哪", "沈默的来历"), saved.open)
        assertEquals(Handoffs.hash(ending), saved.hash)
        assertEquals(42L, saved.at)
        val edit = s.handoffEdit(w, c)!!
        assertTrue(edit.stored)
        assertFalse(edit.outdated)
        assertEquals("门外有人喊“月丫头”", edit.card.hook)

        // 正文之后又改了：作者那份照用，标一句看看还对不对。
        s.saveText(w, c, "$ending\n雾散了。", count = false)
        val later = s.handoffEdit(w, c)!!
        assertTrue(later.stored && later.outdated)
        assertEquals("门外有人喊“月丫头”", later.card.hook)

        // 换回自动抽的：存着的删掉，又是本机抽的那份。
        s.saveHandoffEdit(w, c, null)
        assertNull(s.handoff(w, c))
        assertFalse(s.handoffEdit(w, c)!!.stored)
    }

    @Test
    fun noMoreThanTheLimitOfOpenThreadsIsKept() {
        val (s, w, c) = book()
        s.saveText(w, c, ending, count = false)
        s.saveHandoffEdit(w, c, ChapterHandoff(open = List(Handoffs.MAX_OPEN + 2) { "第${it + 1}件没了结的事" }))
        assertEquals(Handoffs.MAX_OPEN, s.handoff(w, c)!!.open.size)
    }
}
