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
 * 写作台收下待收块时，来源标记和正文、和显示对得上，不靠写盘的先后碰运气：
 * - “你改过 x%”不被晚到的旧标记盖回去：收下待收块时读完来源标记还要再排一次写盘队列（算统计），
 *   作者紧接着改字、自动保存先读到新标记先显示，收下那份旧的后到，以前会把显示盖回“你改过 0%”。
 *   这里把写盘队列先堵住，按“收下 → 改字存盘 → 重读标记”的顺序排好再放开，每次都是这个先后，不靠机器快慢。
 * - 盘上的待收块还是写到一半的样子（流式写时中间那次写盘晚到，盖掉了写完的那次）时收下：标的是编辑器插进去的整块。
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

    /**
     * 写作台界面测试偶发“你改过”算错（AI 12 字、改过 0 字）的现场：流式写一块时，前一半到了就从 IO 线程发起一次写盘，
     * 写完了在主线程再写一次；前一次绕回主线程才排进写盘队列，有时排在写完的那次后面，盘上的块又成了写到一半、还标着在写的样子。
     * 作者这时点进块里：编辑器插进去的是内存里的整块，收下却按盘上那半块插正文、标 AI 的字，
     * 接着自动保存把后一半当作者自己写的补进来，改的字落在后一半里就不算改过。
     *
     * 这里直接排出这个先后：内存里是写完的整块，盘上写回写到一半的样子，再收下、自动保存收下后的正文和改了一个字的正文。
     */
    @Test
    fun acceptingMarksTheWholeBlockTheEditorInsertedEvenIfTheDiskStillHasTheHalfWrittenOne() {
        val dir = File(app.filesDir, "writing").apply { deleteRecursively() }
        val store = WorkStore(dir)
        val work = store.create("渡灯记")
        val workId = work.id
        val chapterId = work.chapters[0].id
        val text = "林月站在渡口，雨还没停。\n老周的船拴在柳树下，船上没有人。"
        store.saveText(workId, chapterId, text)
        val body = "沈默撑着伞过来，伞沿滴着水。他说老周昨夜就没回来。"
        // 光标在章末点“写”：块自成一段（前面带一个换行）。
        val written = DeskBlocks.withBody(DeskBlocks.create(text, text.length, null, null, 1L), body).copy(state = BlockState.READY)
        store.saveBlocks(workId, chapterId, listOf(written))

        val vm = AppViewModel(app)
        val key = WritingDesk.key(workId, chapterId)
        vm.desk.open(workId, chapterId)
        settle("读出写完的待收块") { vm.desk.blocks.value[key]?.singleOrNull()?.let { DeskBlocks.body(it) == body } == true }
        val shown = vm.desk.blocks.value.getValue(key).single()
        // 中间那次写盘晚到：盘上又成了前一半、还标着在写。
        val half = body.substring(0, body.length / 2)
        store.saveBlocks(workId, chapterId, listOf(DeskBlocks.withBody(written, half).copy(state = BlockState.WRITING)))

        val at = PendingBlocks.locate(text, shown.anchor).offset
        val landed = text.substring(0, at) + shown.text + text.substring(at)
        val cut = landed.indexOf("昨夜") + 2
        val edited = landed.substring(0, cut) + "改" + landed.substring(cut)
        // 编辑器把整块插进编辑框、交给写作台收下；停笔后自动保存收下后的正文，接着在“昨夜”后面打了一个字，再自动保存，
        // 存过以后重读标记（编辑页存盘后就是这么做的）。
        vm.desk.accept(workId, chapterId, text, shown)
        vm.writing.save(workId, chapterId, landed)
        vm.writing.save(workId, chapterId, edited)
        vm.desk.refreshMarks(workId, chapterId)

        settle("改字存进盘") { store.text(workId, chapterId) == edited }
        repeat(3) { drain(vm) }

        assertTrue("块收下了", store.blocks(workId, chapterId).isEmpty())
        val marks = store.marks(workId, chapterId)!!
        assertEquals("整块 AI 写的字都标着（收下的是编辑器插进去的整块，不是盘上那半块）", body.length, marks.aiChars)
        assertEquals(1, marks.editedChars)
        assertEquals(marks.editedChars, vm.desk.marks.value[key]?.editedChars)
    }
}
