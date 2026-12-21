package com.xycs.lingyuereader.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 作品 AI 设置里的“每次写多少”（[com.xycs.lingyuereader.data.WorkAssist.pointLength]）接到写作台的“写下一个要点”“写完剩下的”：
 * 任务说明里的字数、估的输出、太长的判断都跟着它；没设时和以前写死的 400–800 字一样。不起界面。作品《渡灯记》见 [DuDengBook]。
 */
class PointLengthTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theDefaultIsTheOldFixedLength() {
        assertEquals(400..800, WritingTask.POINT_LENGTH)
        val book = DuDengBook(tmp.newFolder("writing"))
        val src = book.source(2)
        val task = WritingTask.WritePoint(src.points[0])
        val record = task.build(src, book.config)
        assertTrue(record.user, "约 400–800 字" in book.sent(record))
        assertEquals(800 * 2 + 500, task.output)
    }

    @Test
    fun bothWritingTasksFollowTheWorksSetting() {
        val book = DuDengBook(tmp.newFolder("writing"))
        book.store.updateAssist(book.workId) { it.copy(pointLength = 2_000) }
        val src = book.source(2)

        val one = WritingTask.WritePoint(src.points[0])
        assertTrue("约 1000–2000 字" in book.sent(one.build(src, book.config)))
        assertEquals(2_000 * 2 + 500, one.output)
        // 写长了的判断也按它：三千多字不算长，四千多字算。
        assertTrue(one.parse("林".repeat(3_500), one.build(src, book.config)).problems.none { "写长了" in it })
        assertTrue(one.parse("林".repeat(4_100), one.build(src, book.config)).problems.any { "写长了" in it })

        val rest = WritingTask.WriteRest()
        val record = rest.build(src, book.config)
        assertTrue(record.user, "每块约 1000–2000 字" in book.sent(record))
        assertEquals(src.points.count { !it.done } * (2_000 * 2 + 300), rest.output)

        // 调用方给了篇幅就用给的。
        val fixed = WritingTask.WritePoint(src.points[0], length = 300..600)
        assertTrue("约 300–600 字" in book.sent(fixed.build(src, book.config)))
        assertEquals(600 * 2 + 500, fixed.output)
    }
}
