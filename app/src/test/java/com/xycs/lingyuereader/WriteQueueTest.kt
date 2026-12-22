package com.xycs.lingyuereader

import com.xycs.lingyuereader.testing.Held
import com.xycs.lingyuereader.testing.Inline
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/** 写盘排队：按先后写；写不进去只提示一次。 */
class WriteQueueTest {
    private val said = mutableListOf<String?>()

    @Test
    fun writesRunOneAfterAnotherInTheOrderTheyWereAsked() {
        val io = Held()
        val writes = WriteQueue(CoroutineScope(Inline), io) { said += it }
        val done = mutableListOf<Int>()
        repeat(5) { i -> writes.later("保存批注") { done += i } }
        assertEquals("同一时刻只派出一件", 1, io.count)
        assertEquals(emptyList<Int>(), done)
        io.runAll()
        assertEquals(listOf(0, 1, 2, 3, 4), done)
    }

    @Test
    fun theSameFailureIsReportedOnceUntilAWriteSucceedsAgain() {
        val writes = WriteQueue(CoroutineScope(Inline), Inline) { said += it }
        val full = { throw IOException("磁盘满") }
        writes.later("保存阅读进度", full)
        writes.later("保存阅读进度", full)
        assertEquals(listOf("保存阅读进度失败：磁盘满"), said)
        // 别的事失败另说。
        writes.later("保存批注") { throw IllegalStateException() }
        assertEquals(listOf("保存阅读进度失败：磁盘满", "保存批注失败：写入出错"), said)
        // 写成过一次以后又失败：再说一次。
        writes.later("保存阅读进度") {}
        writes.later("保存阅读进度", full)
        assertEquals(3, said.size)
        assertEquals("保存阅读进度失败：磁盘满", said.last())
    }
}
