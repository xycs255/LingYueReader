package com.xycs.lingyuereader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChapterMatchTest {
    @Test
    fun findsTheSameChapterWhenTheOtherSiteHasMoreOrFewer() {
        val old = listOf("第一章 河灯", "第二章 夜雨", "请假一天", "第三章 渡口", "第四章 天明")
        val new = listOf("写在前面", "第1章：河灯", "第2章 夜　雨", "第3章 渡口（上）", "第4章")
        val match = ChapterMatch(old, new)
        assertEquals(listOf(1, 2, null, 3, 4), old.indices.map(match::exact))
        assertEquals("认不出的跟着前面那章走", 3, match.near(2))
        assertEquals(0, ChapterMatch(old, listOf("甲")).near(4))
    }

    @Test
    fun picksTheNearestWhenEveryVolumeStartsOver() {
        val old = listOf("第一章 起", "第二章 承", "第一章 起", "第二章 承")
        assertEquals(listOf(0, 1, 2, 3), old.indices.map(ChapterMatch(old, old)::exact))
        val shifted = listOf("序") + old
        assertEquals(listOf(1, 2, 3, 4), old.indices.map(ChapterMatch(old, shifted)::exact))
        assertNull(ChapterMatch(listOf("……"), old).exact(0))
    }
}
