package com.xycs.lingyuereader.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** 统计页热力图上面的月份：标在哪一列、挤的时候留哪个。 */
class StatsHeatmapLabelsTest {
    @Test
    fun `月份标在有 1 号的那一列，第一列总有`() {
        // 2026 年 8 月 10 日是周一；9 月 1 日在第 4 列（从 0 数是 3），12 月 1 日在第 17 列。
        val start = LocalDate.of(2026, 8, 10)
        assertEquals(listOf(0 to 8, 3 to 9, 7 to 10, 11 to 11, 16 to 12), heatMonths(start, LocalDate.of(2026, 12, 23), 20))
    }

    @Test
    fun `第一列里就有 1 号时只标新的那个月`() {
        // 8 月 31 日是周一，这一周里有 9 月 1 日。
        assertEquals(listOf(0 to 9, 4 to 10), heatMonths(LocalDate.of(2026, 8, 31), LocalDate.of(2026, 10, 4), 5))
    }

    @Test
    fun `这一周的 1 号还没到就不标`() {
        // 2026 年 12 月 28 日是周一，元旦在周五。
        val start = LocalDate.of(2026, 12, 14)
        assertEquals(listOf(0 to 12), heatMonths(start, LocalDate.of(2026, 12, 30), 3))
        assertEquals(listOf(0 to 12, 2 to 1), heatMonths(start, LocalDate.of(2027, 1, 1), 3))
    }

    @Test
    fun `两个月份挨得太近时留后一个，最右边的不露到外面`() {
        // 第一列只剩月底几天，下一列就是新的一个月。
        assertEquals(listOf(null, 36f, 100f), labelStarts(listOf(20f, 36f, 100f), listOf(28f, 28f, 28f), right = 350f, gap = 6f))
        assertEquals(listOf(20f, 320f), labelStarts(listOf(20f, 335f), listOf(28f, 30f), right = 350f, gap = 6f))
    }
}
