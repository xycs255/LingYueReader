package com.xycs.lingyuereader

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.PendingBlock
import com.xycs.lingyuereader.data.PendingBlocks
import com.xycs.lingyuereader.data.WorkStore
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * “你改过 x%”不被晚到的旧标记盖回去：收下待收块时读完来源标记还要再排一次写盘队列（算统计），
 * 作者紧接着改字、自动保存先读到新标记先显示，收下那份旧的后到，以前会把显示盖回“你改过 0%”。
 *
 * 这里把写盘队列先堵住，按“收下 → 改字存盘 → 重读标记”的顺序排好再放开，每次都是这个先后，不靠机器快慢。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class WritingDeskMarksOrderTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    /** 处理主线程消息直到 [condition] 成立（最多 15 秒）。 */
    private fun settle(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition() && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("等待超时：$what", condition())
    }

    /** 写盘队列里排一件空事并等它做完：在它之前排进去的都做完了，接着回到主线程的也处理了。 */
    private fun drain(vm: AppViewModel) {
        val done = CountDownLatch(1)
        vm.viewModelScope.launch {
            vm.writing.onDisk { Unit to null }
            done.countDown()
        }
        settle("写盘队列排空") { done.count == 0L }
    }

    @Test
    fun aLateAcceptDoesNotPutTheOldEditedShareBack() {
        val dir = File(app.filesDir, "writing").apply { deleteRecursively() }
        val store = WorkStore(dir)
        val work = store.create("渡灯记")
        val workId = work.id
        val chapterId = work.chapters[0].id
        val text = "林月站在渡口，雨还没停。"
        store.saveText(workId, chapterId, text)
        val body = "沈默撑着伞过来，伞沿滴着水。"
        val block = DeskBlocks.withBody(
            PendingBlock(id = "b1", anchor = PendingBlocks.anchor(text, text.length), text = ""), body,
        ).copy(state = BlockState.READY)
        store.saveBlocks(workId, chapterId, listOf(block))

        val vm = AppViewModel(app)
        val key = WritingDesk.key(workId, chapterId)
        vm.desk.open(workId, chapterId)
        settle("读出待收块") { vm.desk.blocks.value[key]?.singleOrNull()?.id == "b1" }
        val shown = vm.desk.blocks.value.getValue(key).single()
        val at = PendingBlocks.locate(text, shown.anchor).offset
        val landed = text.substring(0, at) + shown.text + text.substring(at)
        val cut = landed.indexOf(body) + 2
        val edited = landed.substring(0, cut) + "改" + landed.substring(cut)

        // 先堵住写盘队列，后面三件事按顺序排在它后面。
        val gate = CountDownLatch(1)
        vm.viewModelScope.launch { vm.writing.onDisk { gate.await(10, TimeUnit.SECONDS); Unit to null } }
        // 1. 收下（写正文、标 AI 的字、读标记；回到主线程后还要再排一次队算统计）。
        vm.desk.accept(workId, chapterId, text, shown)
        // 2. 作者在收下的字里改了一个字，存盘（标记跟着改，记 1 个改过的字）。
        vm.viewModelScope.launch { vm.writing.onDisk { saveText(workId, chapterId, edited); Unit to null } }
        // 3. 存过以后重读标记（编辑页存盘后就是这么做的）。
        vm.desk.refreshMarks(workId, chapterId)
        gate.countDown()

        settle("改字存进盘") { store.text(workId, chapterId) == edited }
        repeat(3) { drain(vm) }

        val onDisk = store.marks(workId, chapterId)!!
        assertEquals(1, onDisk.editedChars)
        val inMemory = vm.desk.marks.value[key]
        assertEquals("显示的是最新的标记，不是收下那一刻读的旧标记", onDisk.editedChars, inMemory?.editedChars)
        assertEquals(onDisk.aiChars, inMemory?.aiChars)
    }
}
