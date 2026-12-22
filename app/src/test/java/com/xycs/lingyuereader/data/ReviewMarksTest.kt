package com.xycs.lingyuereader.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class ReviewMarksTest {
    @get:Rule val tmp = TemporaryFolder()

    private val text = "雪是半夜落下来的。\n　　林月没答。灯还亮着。\n　　“船还开吗？”杜娘在岸上喊。\n　　林月没答。河心有一团黑影。"

    private fun String.at(quote: String, nth: Int = 0): IntRange {
        var i = -1
        repeat(nth + 1) { i = indexOf(quote, i + 1) }
        return i until i + quote.length
    }

    private fun mark(quote: String, nth: Int = 0, id: String = "m$quote$nth", body: String = text, chapter: String = "c") =
        ReviewMarks.of(id, chapter, body, body.at(quote, nth), heard = false, now = 1)

    @Test
    fun `正文前面改过还找得到，两处一样按前后文认`() {
        val second = mark("林月没答。", nth = 1)
        val edited = "开头加了一段，很长很长的一段。\n" + text.replace("灯还亮着", "灯灭了")
        assertEquals(edited.at("林月没答。", 1), ReviewMarks.locate(edited, second))
        assertEquals(edited.at("林月没答。", 0), ReviewMarks.locate(edited, mark("林月没答。")))
    }

    @Test
    fun `那句改掉了就找不到，不乱指别处`() {
        assertNull(ReviewMarks.locate(text.replace("河心有一团黑影", "河心什么也没有"), mark("河心有一团黑影。")))
        assertNull(ReviewText(text).find(" 　"))
    }

    @Test
    fun `阅读页上看不到的加粗记号不影响定位`() {
        val body = "他**很**冷。\n风停了。"
        assertEquals("他**很**冷。", body.substring(ReviewText(body).find("他很冷。")!!))
    }

    @Test
    fun `同一句不重复记`() {
        val a = mark("灯还亮着。", id = "a")
        val (all, first) = ReviewMarks.add(emptyList(), a, text)
        assertEquals(a, first)
        val (again, kept) = ReviewMarks.add(all, a.copy(id = "b"), text)
        assertEquals(all, again)
        assertEquals("a", kept.id)
        // 改过的那处不算：又觉得不对，还能再记。
        assertEquals(2, ReviewMarks.add(listOf(a.copy(state = ReviewState.EDITED)), a.copy(id = "b"), text).first.size)
    }

    @Test
    fun `换一句、删一句、整段删掉`() {
        val (out, at) = ReviewMarks.replace(text, text.at("灯还亮着。"), "灯灭了。\n")
        assertEquals("灯灭了。", out.substring(at!!))
        assertEquals(text.replace("灯还亮着", "灯灭了"), out)
        val (without, gone) = ReviewMarks.replace(text, text.at("灯还亮着。"), "")
        assertNull(gone)
        assertEquals(text.replace("灯还亮着。", ""), without)
        assertEquals(text.replace("雪是半夜落下来的。\n", ""), ReviewMarks.replace(text, text.at("雪是半夜落下来的。"), " ").first)
    }

    @Test
    fun `前一句跨段也找得到`() {
        fun previous(quote: String, nth: Int = 0) = ReviewMarks.previousSentence(text, text.at(quote, nth))?.let { text.substring(it) }
        assertEquals("林月没答。", previous("灯还亮着。"))
        assertEquals("雪是半夜落下来的。", previous("林月没答。"))
        assertEquals("“船还开吗？”", previous("杜娘在岸上喊。"))
        assertNull(previous("雪是半夜落下来的。"))
    }

    @Test
    fun `按书里的顺序排，找不到原句的排在那一章最后`() {
        val c2 = "风停了。"
        val lost = mark("灯还亮着。", id = "lost").copy(quote = "早就删了的一句")
        val all = listOf(mark("风停了。", id = "z", body = c2, chapter = "d"), lost, mark("河心有一团黑影。", id = "y"), mark("灯还亮着。", id = "x"), mark("灯还亮着。", id = "done").copy(state = ReviewState.EDITED))
        assertEquals(listOf("x", "y", "lost", "z"), ReviewMarks.inOrder(all, listOf("c", "d")) { if (it == "c") text else c2 }.map { it.first.id })
    }

    @Test
    fun `什么时候记的说人话`() {
        val zone = ZoneId.of("Asia/Shanghai")
        fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        fun say(at: String, heard: Boolean = false) = ReviewMarks.whenNoted(ReviewMark("a", "c", "q", createdAt = ms(at), heard = heard), ms("2026-03-10T09:00:00"), zone)
        assertEquals("昨晚读的时候记的", say("2026-03-09T22:30:00"))
        assertEquals("昨晚读的时候记的", say("2026-03-10T01:30:00"))
        assertEquals("今早听的时候记的", say("2026-03-10T07:40:00", heard = true))
        assertEquals("昨天读的时候记的", say("2026-03-09T10:00:00"))
        assertEquals("3 月 2 日读的时候记的", say("2026-03-02T22:00:00"))
    }

    @Test
    fun `存盘读回一样，不认得的原因跳过`() {
        val m = mark("灯还亮着。").copy(reasons = setOf(ReviewReason.REPEAT, ReviewReason.AWKWARD), note = "换个动作", heard = true, state = ReviewState.EDITED, original = "灯亮着。")
        assertEquals("拗口、重复、换个动作", m.why)
        val json = ReviewMarks.toJson(listOf(m))
        assertEquals(listOf(m), ReviewMarks.fromJson(json))
        val newer = JSONObject(json.toString().replace("AWKWARD", "SOMETHING_NEW"))
        assertEquals(setOf(ReviewReason.REPEAT), ReviewMarks.fromJson(newer).single().reasons)
    }

    @Test
    fun `改过的太多只丢改过的`() {
        val edited = (0..ReviewMarks.KEEP_EDITED).map { mark("灯还亮着。", id = "e$it").copy(state = ReviewState.EDITED, createdAt = it + 10L) }
        val kept = ReviewMarks.tidy(listOf(mark("灯还亮着。", id = "open")) + edited + mark("灯还亮着。", id = "gone", chapter = "没了"), setOf("c"))
        assertEquals(ReviewMarks.KEEP_EDITED + 1, kept.size)
        assertTrue(kept.any { it.id == "open" } && kept.none { it.id == "e0" || it.id == "gone" })
    }

    @Test
    fun `跟着作品存、备份恢复带上，删章去掉`() {
        val store = WorkStore(File(tmp.root, "a"))
        val work = store.create("渡灯", "")
        val (_, c1) = store.addChapter(work.id, work.volumes.first().id)!!
        val (_, c2) = store.addChapter(work.id, work.volumes.first().id)!!
        store.saveText(work.id, c1.id, text)
        store.saveText(work.id, c2.id, "风停了。")
        store.updateReviews(work.id) { listOf(mark("灯还亮着。", id = "a", chapter = c1.id), mark("风停了。", id = "b", body = "风停了。", chapter = c2.id)) }
        val backup = store.backup()!!.decodeToString()

        val other = WorkStore(File(tmp.root, "b"))
        other.restoreBackup(backup)
        assertEquals(listOf("a", "b"), other.reviews(work.id).map { it.id })

        store.deleteChapter(work.id, c1.id)
        assertEquals(listOf("b"), store.reviews(work.id).map { it.id })
        // 读不出：当作空的，坏文件留着。
        File(tmp.root, "a/works/${work.id}/review-marks.json").writeText("{")
        assertEquals(emptyList<ReviewMark>(), store.reviews(work.id))
    }

    @Test
    fun `只换一章和整本重新生成读出来一样`() {
        val store = WorkStore(File(tmp.root, "w"))
        val work = store.create("渡灯", "")
        val (_, c) = store.addChapter(work.id, work.volumes.first().id)!!
        listOf(text + "\n***\n　　他**很**冷，<b>不是标签</b> & 风。\n# 小标题\n末尾", "").forEach { body ->
            store.saveText(work.id, c.id, body)
            val now = store.get(work.id)!!
            val file = File(tmp.root, "out.epub").also { f -> f.outputStream().use { WorkExport.epub(now, { store.text(work.id, it.id) }, it, placeholders = true) } }
            val chapter = EpubParser.parse(file, "x").chapters.last()
            assertEquals(chapter.blocks, WorkExport.previewBlocks(now.chapter(c.id)!!.title, body))
        }
    }
}
