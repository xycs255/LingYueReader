package com.xycs.lingyuereader.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** 写作模式 v2 的待收块：挂在锚点上（正文怎么改都重新找得到），收下是正文 + 待收块 + 来源标记一次保存。 */
class PendingBlocksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class SimulatedProcessDeath : Error()

    private val text = "林月提着灯走到渡口。河面上起了雾，看不见对岸。她把灯举高了一点，等沈默的船。远处传来老周的咳嗽声。"

    private fun block(text: String, at: Int, body: String = "雾里有一盏灯慢慢近了。", id: String = "b1", state: BlockState = BlockState.READY, time: Long = 1) =
        PendingBlock(id, pointId = "p1", ask = "写得冷一点", anchor = PendingBlocks.anchor(text, at), text = body, state = state, at = time)

    @Test
    fun anchorSurvivesInsertionsBeforeAndAfterAndEditsNearIt() {
        val at = text.indexOf("她把灯")
        val anchor = PendingBlocks.anchor(text, at)
        assertEquals(BlockPlace(at), PendingBlocks.locate(text, anchor))
        // 前面加了一段：跟着往后挪。
        val before = "序：那年冬天。\n$text"
        assertEquals(BlockPlace(before.indexOf("她把灯")), PendingBlocks.locate(before, anchor))
        // 后面加了字：位置不变。
        val after = "$text\n老周走过来。"
        assertEquals(BlockPlace(at), PendingBlocks.locate(after, anchor))
        // 锚点前面紧挨着的几个字删掉了：按后文找。
        val cutBefore = text.replace("看不见对岸。", "")
        assertEquals(BlockPlace(cutBefore.indexOf("她把灯")), PendingBlocks.locate(cutBefore, anchor))
        // 锚点后面紧挨着的几个字改了：按前文找。
        val cutAfter = text.replace("她把灯举高了一点，", "她吹熄了灯，")
        assertEquals(BlockPlace(cutAfter.indexOf("她吹熄")), PendingBlocks.locate(cutAfter, anchor))
        // 全角半角、空白不同：照样找得到。
        val spaced = text.replace("。", "。 ")
        assertFalse(PendingBlocks.locate(spaced, anchor).lost)
        // 前后都找不到：落在章末，标位置丢了。
        assertEquals(BlockPlace(5, lost = true), PendingBlocks.locate("全换掉了。", anchor))
    }

    @Test
    fun anchorsAtTheEdgesStayAtTheEdges() {
        assertEquals(BlockPlace(0), PendingBlocks.locate("新加的开头。$text", PendingBlocks.anchor(text, 0)).let { place ->
            // 章首的锚点：后文还在，落在后文前面。
            BlockPlace(place.offset - "新加的开头。".length, place.lost)
        })
        val end = PendingBlocks.anchor(text, text.length)
        assertEquals("", end.after)
        val longer = "$text\n第二段。"
        assertEquals(BlockPlace(text.length), PendingBlocks.locate(longer, end))
        // 空章挂的锚点：随正文落在原位置（收到正文范围里）。
        val empty = PendingBlocks.anchor("", 0)
        assertEquals(BlockPlace(0), PendingBlocks.locate("", empty))
        assertEquals(BlockPlace(0), PendingBlocks.locate(text, empty))
    }

    @Test
    fun interruptedWritingBlocksShowAsReadyButNotThisProcessesOnes() {
        val old = block(text, 3, state = BlockState.WRITING, time = 100)
        val live = old.copy(id = "b2", at = 300)
        val failed = old.copy(id = "b3", state = BlockState.FAILED)
        // 上次一个字没写出来就断了的：算没写成，不按写完了显示。
        val empty = old.copy(id = "b4", text = "\n")
        val shown = PendingBlocks.interrupted(listOf(old, live, failed, empty), startedAt = 200)
        assertEquals(listOf(BlockState.READY, BlockState.WRITING, BlockState.FAILED, BlockState.FAILED), shown.map { it.state })
    }

    @Test
    fun blocksRoundTripAndAnOldTimestampedWritingBlockReadsAsReady() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        s.saveText(w.id, c, text, count = false)
        assertTrue(s.blocks(w.id, c).isEmpty())
        val stamp = s.get(w.id)!!.updatedAt
        val b = block(text, 5, state = BlockState.WRITING, time = System.currentTimeMillis() + 60_000)
        s.saveBlocks(w.id, c, listOf(b))
        assertEquals(listOf(b), WorkStore(root).blocks(w.id, c))
        // 待收块也是作品的内容：改作品时间（恢复备份按它比新旧）。
        assertTrue(s.get(w.id)!!.updatedAt > stamp)
        val file = File(root, "works/${w.id}/$c.blocks.json")
        assertEquals(1, JSONObject(file.readText()).getInt("format"))
        // 上次进程死的时候还在写的（开始写在这次启动以前）：按写完了显示，已经写出的字都在。
        s.updateBlocks(w.id, c) { list -> list.map { it.copy(at = 1) } }
        assertEquals(BlockState.READY, WorkStore(root).blocks(w.id, c).single().state)
        assertEquals("writing", JSONObject(file.readText()).getJSONArray("blocks").getJSONObject(0).getString("state"))
        // 都不要了：文件删掉。
        s.saveBlocks(w.id, c, emptyList())
        assertFalse(file.exists())
    }

    @Test
    fun damagedBlocksAreKeptAsideAndNeverSilentlyOverwritten() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        val file = File(root, "works/${w.id}/$c.blocks.json")
        file.writeText("""{"format":1,"blocks":[{"id":"b1","text":"缺了锚点"}]}""")
        assertTrue(s.blocks(w.id, c).isEmpty())
        assertTrue(File(file.parentFile, "$c.blocks.json.damaged").isFile)
        assertTrue(s.backupReport()!!.skipped.any { it.file == "$c.blocks.json" })
        // 不认识的格式版本也一样整份另存。
        file.writeText("""{"format":2,"blocks":[]}""")
        assertTrue(runCatching { PendingBlocks.parse(file.readText()) }.isFailure)
    }

    @Test
    fun acceptingInsertsAtTheRelocatedAnchorKeepsHistoryAndMarksTheTextAsAi() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        s.saveText(w.id, c, text, count = false)
        val at = text.indexOf("远处")
        val b = block(text, at)
        val other = block(text, 0, body = "另一块。", id = "b2")
        s.saveBlocks(w.id, c, listOf(b, other))
        // 块挂上以后作者又在前面写了字：收下时按锚点重新找位置。
        val edited = "序。$text"
        s.saveText(w.id, c, edited, count = false)
        val day = LocalDate.of(2026, 12, 20)
        val before = s.stats().on(day)
        s.acceptBlock(w.id, c, "b1", day)
        val body = s.text(w.id, c)
        assertEquals(edited.substring(0, at + 2) + b.text + edited.substring(at + 2), body)
        assertEquals(listOf("b2"), s.blocks(w.id, c).map { it.id })
        // 收之前的正文存了一个历史版本。
        assertEquals(edited, s.snapshotText(w.id, c, s.history(w.id, c).first().at))
        // 来源标记：插进去的那段是 AI 写的，对上现在的正文。
        val marks = s.marks(w.id, c)!!
        assertEquals(SourceMarks.hash(body), marks.textHash)
        assertFalse(marks.inferred)
        val span = marks.spans.single()
        assertEquals(MarkOrigin.AI, span.origin)
        assertEquals(b.text, body.substring(span.start, span.end))
        assertEquals(0.0, marks.editedShare!!, 0.0)
        // 现在按 AI 写的字不计码字数（和别的采纳入口一样）。
        assertEquals(before, s.stats().on(day))
        // 改稿学习照样记下这段 AI 原稿。
        assertEquals(listOf(b.text), s.learning(w.id).originals[c]!!.map { it.text })
        assertEquals(WordCount.of(body), s.get(w.id)!!.chapter(c)!!.words)
        assertTrue(runCatching { s.acceptBlock(w.id, c, "b1") }.isFailure)
        // 收最后一块：待收块文件删掉，再改正文标记跟着平移。
        s.acceptBlock(w.id, c, "b2")
        assertFalse(File(root, "works/${w.id}/$c.blocks.json").exists())
        assertEquals(2, s.marks(w.id, c)!!.spans.size)
        val typed = "一句开头。" + s.text(w.id, c)
        s.saveText(w.id, c, typed, count = false)
        val moved = s.marks(w.id, c)!!
        assertEquals(SourceMarks.hash(typed), moved.textHash)
        assertTrue(moved.spans.any { typed.substring(it.start, it.end) == b.text })
    }

    /** 定稿锁去掉了（第 7 步之四）：已收尾的章照样能收下待收块，状态不变。 */
    @Test
    fun aWrappedChapterStillTakesABlock() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        s.saveText(w.id, c, text, count = false)
        s.saveBlocks(w.id, c, listOf(block(text, 3)))
        s.setStatus(w.id, c, ChapterStatus.FINAL)
        s.acceptBlock(w.id, c, "b1")
        assertTrue("雾里有一盏灯慢慢近了。" in s.text(w.id, c))
        assertTrue(s.blocks(w.id, c).isEmpty())
        assertEquals(1, s.marks(w.id, c)!!.spans.size)
        assertEquals(ChapterStatus.FINAL, s.get(w.id)!!.chapter(c)!!.status)
    }

    @Test
    fun aCrashBeforeTheTextIsWrittenRollsTheBlocksAndMarksBack() {
        val root = tmp.newFolder()
        val setup = WorkStore(root)
        val w = setup.create("渡灯记")
        val c = w.chapters.single().id
        setup.saveText(w.id, c, text, count = false)
        val b = block(text, 3)
        setup.saveBlocks(w.id, c, listOf(b))
        val blocksBefore = File(root, "works/${w.id}/$c.blocks.json").readBytes()
        // 待收块已经删了、来源标记已经写了，正文还没写：进程死了。
        val dying = WorkStore(root, savePhaseHook = { if (it == "part-marks") throw SimulatedProcessDeath() })
        assertTrue(runCatching { dying.acceptBlock(w.id, c, "b1") }.exceptionOrNull() is SimulatedProcessDeath)
        assertFalse(File(root, "works/${w.id}/$c.blocks.json").exists())
        assertTrue(File(root, "works/${w.id}/$c.marks.json").exists())

        val reopened = WorkStore(root)
        assertFalse(File(root, "works/${w.id}/.pending-save.json").exists())
        assertEquals(text, reopened.text(w.id, c))
        assertTrue(File(root, "works/${w.id}/$c.blocks.json").readBytes().contentEquals(blocksBefore))
        assertFalse(File(root, "works/${w.id}/$c.marks.json").exists())
        assertEquals(listOf(b), reopened.blocks(w.id, c))
        // 再收一次就成了。
        reopened.acceptBlock(w.id, c, "b1")
        assertTrue(b.text in reopened.text(w.id, c))
        assertTrue(reopened.blocks(w.id, c).isEmpty())
    }

    @Test
    fun aCrashAfterTheTextIsWrittenCompletesTheWholeAccept() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        s.saveText(w.id, c, text, count = false)
        val b = block(text, 3)
        s.saveBlocks(w.id, c, listOf(b))
        // 作品信息写不进去：正文已经写好了，停在提交之前。
        val obstacle = File(root, "works/${w.id}/work.json.tmp").apply { assertTrue(mkdir()) }
        assertTrue(runCatching { s.acceptBlock(w.id, c, "b1") }.isFailure)
        assertTrue(obstacle.delete())

        val reopened = WorkStore(root)
        assertFalse(File(root, "works/${w.id}/.pending-save.json").exists())
        val body = reopened.text(w.id, c)
        assertEquals(text.substring(0, 3) + b.text + text.substring(3), body)
        assertEquals(WordCount.of(body), reopened.get(w.id)!!.chapter(c)!!.words)
        assertTrue(reopened.blocks(w.id, c).isEmpty())
        assertEquals(b.text, reopened.marks(w.id, c)!!.spans.single().text)
    }

    @Test
    fun blocksTravelWithTheBackupAndDeletedChaptersTakeThemAlong() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        val second = s.addChapter(w.id, w.volumes.single().id)!!.second.id
        s.saveText(w.id, c, text, count = false)
        val b = block(text, 3)
        s.saveBlocks(w.id, c, listOf(b))
        val backup = String(s.backup()!!)
        val raw = JSONObject(backup).getJSONArray("works").getJSONObject(0)
        assertEquals(0, raw.getJSONObject("blocks").getJSONArray(second).length())
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(backup))
        assertEquals(listOf(b), other.blocks(w.id, c))

        // 本机后来又挂了一块，备份里那一章是空的：恢复以后跟着备份（明确没有）。
        val local = WorkStore(tmp.newFolder())
        assertEquals(1, local.restoreBackup(backup))
        local.saveBlocks(w.id, second, listOf(block("", 0, id = "late")))
        val newer = JSONObject(backup)
        newer.getJSONArray("works").getJSONObject(0).put("updatedAt", local.get(w.id)!!.updatedAt + 10)
        assertEquals(1, local.restoreBackup(newer.toString()))
        assertTrue(local.blocks(w.id, second).isEmpty())
        // 旧备份没有 blocks 这一项：保留本机的。
        local.saveBlocks(w.id, second, listOf(block("", 0, id = "late")))
        val legacy = JSONObject(backup)
        legacy.getJSONArray("works").getJSONObject(0).apply { remove("blocks"); remove("marks"); put("updatedAt", local.get(w.id)!!.updatedAt + 10) }
        assertEquals(1, local.restoreBackup(legacy.toString()))
        assertEquals(listOf("late"), local.blocks(w.id, second).map { it.id })

        s.deleteChapter(w.id, c)
        assertFalse(File(root, "works/${w.id}/$c.blocks.json").exists())
    }
}
