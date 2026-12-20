package com.xycs.lingyuereader.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.random.Random

/** 写作模式 v2 的来源标记：保存时平移、切分，外面改过时重新定位，旧作品从改稿学习推断，随备份走。 */
class SourceMarksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun ai(text: String, piece: String, at: Long = 1): MarkSpan {
        val start = text.indexOf(piece)
        return MarkSpan(start, start + piece.length, MarkOrigin.AI, at, piece)
    }

    @Test
    fun editsOutsideMarksOnlyShiftThem() {
        val old = "林月提着灯。雾里有一盏灯慢慢近了。沈默没说话。"
        val spans = listOf(ai(old, "雾里有一盏灯慢慢近了。"))
        val new = "那年冬天，" + old + "老周咳了一声。"
        val moved = SourceMarks.rebase(old, new, spans).single()
        assertEquals("雾里有一盏灯慢慢近了。", new.substring(moved.start, moved.end))
        assertEquals(MarkOrigin.AI, moved.origin)
    }

    @Test
    fun editsInsideASpanSplitItAndMarkTheNewTextEdited() {
        val old = "林月提着灯。雾里有一盏灯慢慢近了。沈默没说话。"
        val spans = listOf(ai(old, "雾里有一盏灯慢慢近了。"))
        val new = old.replace("一盏灯", "两盏昏黄的灯")
        val out = SourceMarks.rebase(old, new, spans)
        assertEquals(listOf(MarkOrigin.AI, MarkOrigin.EDITED, MarkOrigin.AI), out.map { it.origin })
        assertEquals("雾里有两盏昏黄的灯慢慢近了。", out.joinToString("") { new.substring(it.start, it.end) })
        // 只删字：这一段变短，没有改过的字。
        val cut = old.replace("慢慢", "")
        val shorter = SourceMarks.rebase(old, cut, spans)
        assertEquals(listOf("雾里有一盏灯近了。"), shorter.map { cut.substring(it.start, it.end) })
        assertEquals(listOf(MarkOrigin.AI), shorter.map { it.origin })
        // 紧挨着标记写的字（不在中间）不算 AI 的。
        val typed = old.replace("。沈默", "。他想。沈默")
        val outside = SourceMarks.rebase(old, typed, spans)
        assertEquals(listOf("雾里有一盏灯慢慢近了。"), outside.map { typed.substring(it.start, it.end) })
    }

    @Test
    fun editedShareIsOneMinusAiOverAiPlusEdited() {
        val marks = ChapterMarks("0".repeat(64), listOf(MarkSpan(0, 30, MarkOrigin.AI), MarkSpan(30, 40, MarkOrigin.EDITED)))
        assertEquals(0.25, marks.editedShare!!, 1e-9)
        assertNull(ChapterMarks("0".repeat(64), emptyList()).editedShare)
    }

    @Test
    fun twoSeparateEditsInOneSaveDoNotSwallowTheSpanBetweenThem() {
        val old = "林月提着灯。雾里有一盏灯慢慢近了。沈默没说话。"
        val spans = listOf(ai(old, "雾里有一盏灯慢慢近了。"))
        // 两次保存之间前后各写了一句：中间那段 AI 写的照旧是 AI 的。
        val new = "那年冬天，" + old.replace("沈默没说话。", "沈默没说话，老周咳了一声。")
        val out = SourceMarks.rebase(old, new, spans)
        assertEquals(listOf("雾里有一盏灯慢慢近了。" to MarkOrigin.AI), out.map { new.substring(it.start, it.end) to it.origin })
    }

    /**
     * 随机改一串（插、删、换）：标记不越界、不重叠、排好序，每段的字就是正文里那一段；总长守恒——改动区（前后对齐后中间那块）以外的标记字数
     * 原样留下，多出来的不超过改动区里新写的字数，AI 原样的字只少不多；改动区碰不到标记时，总长、每段的字都不变。
     */
    @Test
    fun randomEditSequencesKeepSpansInBoundsDisjointAndConserved() {
        val random = Random(20261220)
        val alphabet = "林月沈默老周杜娘顾长风灯渡口雾船。，"
        fun piece(n: Int) = (1..n).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
        repeat(300) { round ->
            var text = piece(random.nextInt(0, 80))
            var spans = SourceMarks.normalize((0 until random.nextInt(0, 4)).mapNotNull {
                if (text.isEmpty()) return@mapNotNull null
                val a = random.nextInt(text.length)
                val b = random.nextInt(a, text.length + 1)
                MarkSpan(a, b, if (random.nextBoolean()) MarkOrigin.AI else MarkOrigin.EDITED, round.toLong())
            }, text)
            repeat(20) {
                val a = if (text.isEmpty()) 0 else random.nextInt(text.length + 1)
                val b = random.nextInt(a, text.length + 1)
                val insert = if (random.nextInt(3) == 0) "" else piece(random.nextInt(0, 12))
                val next = text.substring(0, a) + insert + text.substring(b)
                val limit = minOf(text.length, next.length)
                var p = 0
                while (p < limit && text[p] == next[p]) p++
                var s = 0
                while (s < limit - p && text[text.length - 1 - s] == next[next.length - 1 - s]) s++
                val oldEnd = text.length - s
                val newEnd = next.length - s
                val outside = spans.sumOf { sp -> maxOf(0, minOf(sp.end, p) - sp.start) + maxOf(0, sp.end - maxOf(sp.start, oldEnd)) }
                val total = spans.sumOf { it.length }
                val aiBefore = spans.filter { it.origin == MarkOrigin.AI }.sumOf { it.length }
                val clear = spans.none { sp -> if (oldEnd > p) sp.start < oldEnd && sp.end > p else sp.start < p && p < sp.end }
                val texts = spans.map { it.text }

                spans = SourceMarks.rebase(text, next, spans)
                text = next
                var last = 0
                spans.forEach { sp ->
                    assertTrue("越界 $sp / ${text.length}", sp.start >= 0 && sp.end <= text.length)
                    assertTrue("空的或倒过来 $sp", sp.end > sp.start)
                    assertTrue("重叠 $sp", sp.start >= last)
                    assertEquals(text.substring(sp.start, sp.end), sp.text)
                    last = sp.end
                }
                val after = spans.sumOf { it.length }
                assertTrue("round $round：$after < $outside", after >= outside)
                assertTrue("round $round：$after > ${total + newEnd - p}", after <= total + (newEnd - p))
                assertTrue("round $round：AI 字变多了", spans.filter { it.origin == MarkOrigin.AI }.sumOf { it.length } <= aiBefore)
                if (clear) {
                    assertEquals("round $round", total, after)
                    // 相邻同来源的会并成一段，所以比连起来的字。
                    assertEquals(texts.joinToString(""), spans.joinToString("") { it.text })
                }
            }
        }
    }

    @Test
    fun insertSplitsASpanAndAddsTheNewPiece() {
        val text = "林月提着灯。雾里有一盏灯。"
        val spans = listOf(MarkSpan(0, text.length, MarkOrigin.EDITED, 1, text))
        val block = "沈默来了。"
        val at = text.indexOf("雾")
        val next = text.substring(0, at) + block + text.substring(at)
        val out = SourceMarks.insert(spans, next, at, block.length, MarkOrigin.AI, 2)
        assertEquals(listOf(MarkOrigin.EDITED, MarkOrigin.AI, MarkOrigin.EDITED), out.map { it.origin })
        assertEquals(listOf("林月提着灯。", "沈默来了。", "雾里有一盏灯。"), out.map { it.text })
    }

    @Test
    fun marksChangedElsewhereAreRelocatedAndLostPiecesDropped() {
        val text = "林月提着灯。雾里有一盏灯慢慢近了。沈默没说话。"
        val marks = ChapterMarks(SourceMarks.hash(text), listOf(ai(text, "雾里有一盏灯慢慢近了。"), ai(text, "沈默没说话。")))
        assertEquals(marks, SourceMarks.sync(marks, text))
        // 旧版 App 在前面加了字、改掉了最后一句：第一段重新找到，第二段丢掉。
        val outside = "那年冬天。" + text.replace("沈默没说话。", "沈默笑了。")
        val synced = SourceMarks.sync(marks, outside)
        assertEquals(SourceMarks.hash(outside), synced.textHash)
        assertEquals(listOf("雾里有一盏灯慢慢近了。"), synced.spans.map { outside.substring(it.start, it.end) })
    }

    @Test
    fun marksAreInferredFromLearnedAiOriginalsWhenNoFileExists() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        val aiText = "雾里有一盏灯慢慢近了。\n船头站着一个人。\n他没有说话。"
        s.recordAiText(w.id, c, aiText)
        val body = "林月提着灯走到渡口。\n雾里有一盏灯慢慢近了。\n船头站着一个披蓑衣的人。\n他没有说话。"
        s.saveText(w.id, c, body, count = false)
        val marks = s.marks(w.id, c)!!
        assertTrue(marks.inferred)
        assertEquals(SourceMarks.hash(body), marks.textHash)
        assertEquals(
            listOf("雾里有一盏灯慢慢近了。" to MarkOrigin.AI, "船头站着一个披蓑衣的人。" to MarkOrigin.EDITED, "他没有说话。" to MarkOrigin.AI),
            marks.spans.map { body.substring(it.start, it.end) to it.origin },
        )
        // 推断的不写盘。
        assertFalse(File(root, "works/${w.id}/$c.marks.json").exists())
        // 没有原稿的章：没有标记。
        val other = s.addChapter(w.id, w.volumes.single().id)!!.second.id
        assertNull(s.marks(w.id, other))
    }

    @Test
    fun marksRoundTripTravelWithTheBackupAndDamagedFilesAreKeptAside() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        s.saveText(w.id, c, "林月提着灯。", count = false)
        s.saveBlocks(w.id, c, listOf(PendingBlock("b1", anchor = PendingBlocks.anchor("林月提着灯。", 6), text = "雾里有一盏灯。", state = BlockState.READY)))
        s.acceptBlock(w.id, c, "b1")
        val marks = s.marks(w.id, c)!!
        val file = File(root, "works/${w.id}/$c.marks.json")
        assertEquals(marks, SourceMarks.parse(file.readText()))
        assertEquals(1, JSONObject(file.readText()).getInt("format"))

        val backup = String(s.backup()!!)
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(backup))
        assertEquals(marks, other.marks(w.id, c))
        val bad = JSONObject(backup)
        bad.getJSONArray("works").getJSONObject(0).getJSONObject("marks").getJSONObject(c).getJSONArray("spans").getJSONObject(0).put("end", -1)
        assertTrue(runCatching { WorkStore(tmp.newFolder()).restoreBackup(bad.toString()) }.isFailure)

        // 坏文件：另存一份，读的时候当没有（按改稿学习推断），保存正文不覆盖它。
        file.writeText("""{"format":1,"textHash":"x","spans":[]}""")
        assertTrue(s.marks(w.id, c)!!.inferred)
        assertTrue(File(file.parentFile, "$c.marks.json.damaged").isFile)
        s.saveText(w.id, c, s.text(w.id, c) + "又一句。", count = false)
        assertEquals("""{"format":1,"textHash":"x","spans":[]}""", file.readText())
        assertTrue(s.backupReport()!!.skipped.any { it.file == "$c.marks.json" })
    }
}
