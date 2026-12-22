package com.xycs.lingyuereader.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/** 下载、导入模型的任务槽：一次一件；取消后马上开的新任务等旧的停下；旧任务收尾时不算“当前”。 */
class ModelTaskSlotTest {
    @Test
    fun aNewTaskWaitsForTheCancelledOneAndTheOldOneKnowsItIsStale() = runBlocking {
        val slot = ModelTaskSlot(this)
        val log = Collections.synchronizedList(mutableListOf<String>())
        val oldRunning = CompletableDeferred<Unit>()
        val oldStopping = CompletableDeferred<Unit>()
        val letOldFinish = CompletableDeferred<Unit>()
        var oldWasCurrentAtTheEnd = true
        assertTrue(slot.launch { current ->
            try {
                oldRunning.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    // 旧任务还在收拾（写文件）。
                    oldStopping.complete(Unit)
                    letOldFinish.await()
                    oldWasCurrentAtTheEnd = current()
                    log += "旧的停了"
                }
            }
        })
        assertFalse("有一件在做时不再开", slot.launch { log += "不该开" })
        oldRunning.await()
        slot.cancel()
        oldStopping.await()
        var newWasCurrent = false
        assertTrue("取消后马上能开新的", slot.launch { current ->
            newWasCurrent = current()
            log += "新的开始"
        })
        letOldFinish.complete(Unit)
        while (slot.busy) kotlinx.coroutines.yield()
        assertEquals(listOf("旧的停了", "新的开始"), log.toList())
        assertFalse(oldWasCurrentAtTheEnd)
        assertTrue(newWasCurrent)
    }
}
