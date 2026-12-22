package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.ReviewMarks
import com.xycs.lingyuereader.data.ReviewReason
import com.xycs.lingyuereader.data.ReviewState
import com.xycs.lingyuereader.data.Utterance
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.testing.FakeAiTransport
import com.xycs.lingyuereader.testing.waitUntil
import com.xycs.lingyuereader.tts.ReadAloud
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File

/** 审稿整条走一遍（不起界面）：划一句记下、当场改、撤销、AI 改、一处一处过，都写回作品正文。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class ReviewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var store: WorkStore
    private lateinit var vm: AppViewModel
    private lateinit var workId: String
    private lateinit var first: String
    private lateinit var second: String
    private val fake = FakeAiTransport(answer = { "理由：原句太平\n改后：灯一下子灭了。" })

    @Before
    fun setUp() {
        ReadAloud.resetForTest()
        File(app.filesDir, "books").deleteRecursively()
        File(app.filesDir, "writing").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
            .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
            .putString("baseUrl", "http://127.0.0.1:9/v1").putString("model", "test-model").commit()
        (app as LingYueApp).container = AppContainer(aiTransport = fake)
        store = WorkStore(File(app.filesDir, "writing"))
        val work = store.create("渡灯")
        workId = work.id
        first = work.chapters.single().id
        store.renameChapter(workId, first, "第一章 夜渡")
        second = store.addChapter(workId, work.volumes.single().id, "第二章 天亮")!!.second.id
        store.saveText(workId, first, "林月推开门。灯灭了。她没有回头。\n沈默在渡口等。", count = false)
        store.saveText(workId, second, "天终于亮了。老周笑了。", count = false)
        vm = AppViewModel(app)
        until("书架和作品读出来") { vm.shelf.loaded.value && vm.writing.loaded.value }
    }

    @After
    fun tearDown() {
        vm.viewModelScope.cancel()
        ReadAloud.resetForTest()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun until(what: String, condition: () -> Boolean) = waitUntil(what, pumpMain = true, condition = condition)
    private fun marks() = store.reviews(workId)
    private fun text(id: String = first) = store.text(workId, id)

    private fun openReview() {
        vm.writingFiles.preview(workId, first)
        until("打开审稿") { vm.stack.value.last() is Screen.Reader }
        vm.reading.ensureLoaded((vm.stack.value.last() as Screen.Reader).bookId)
        until("认出是自己的作品") { vm.review.book.value != null }
    }

    /** 在阅读页划住第一章里的 [line]。 */
    private fun select(line: String): TextSelection {
        val blocks = vm.reading.book.value!!.sourceContent.chapters[0].blocks
        val block = blocks.indexOfFirst { line in it.displayText.orEmpty() }
        val at = blocks[block].displayText!!.indexOf(line)
        val (from, to) = TextPos(block, at) to TextPos(block, at + line.length - 1)
        return TextSelection(0, from, to, from, to, dragging = false, anchorIsWord = true)
    }

    private fun noteLamp(): ReviewMark {
        vm.review.note(select("灯灭了。"))
        until("记下") { vm.review.panel.value is ReviewPanel.Noted && marks().isNotEmpty() }
        return marks().single()
    }

    @Test
    fun aMarkedSentenceKeepsItsReasonsAndCanBeTakenBack() {
        openReview()
        val mark = noteLamp()
        assertEquals("灯灭了。", mark.quote)
        assertFalse(mark.heard)
        vm.review.toggleReason(workId, mark.id, ReviewReason.AWKWARD)
        vm.review.toggleReason(workId, mark.id, ReviewReason.REPEAT)
        vm.review.toggleReason(workId, mark.id, ReviewReason.REPEAT)
        vm.review.setNote(workId, mark.id, " 太平了 ")
        until("原因和备注存好") { marks().single().let { it.note == "太平了" && it.reasons == setOf(ReviewReason.AWKWARD) } }
        // 再划同一句：还是那一处。
        vm.review.close()
        vm.review.note(select("灯灭了。"))
        until("又开着") { (vm.review.panel.value as? ReviewPanel.Noted)?.markId == mark.id }
        assertEquals(1, marks().size)
        vm.review.drop(workId, mark.id)
        until("撤掉") { marks().isEmpty() }
        assertNull(vm.review.panel.value)
    }

    @Test
    fun anEditGoesIntoTheWorkAndThePageAndCanBeUndone() {
        openReview()
        val mark = noteLamp()
        vm.review.fix(workId, mark.id, byAi = false)
        until("就地改") { vm.review.panel.value is ReviewPanel.Edit }
        val line = (vm.review.panel.value as ReviewPanel.Edit).line
        assertEquals("灯灭了。", line.text)
        vm.review.apply(line, "灯忽然灭了。", byAi = false)
        until("写回正文") { "灯忽然灭了。" in text() && vm.review.undo.value != null }
        until("阅读页换上") { vm.reading.book.value!!.sourceContent.chapters[0].blocks.any { "灯忽然灭了。" in it.displayText.orEmpty() } }
        assertEquals(ReviewState.EDITED to "灯灭了。", marks().single().let { it.state to it.original })
        assertEquals("只动了这一句", "林月推开门。灯忽然灭了。她没有回头。\n沈默在渡口等。", text())

        // 提示还在时又记了一处：撤销改的那句，不带走新记的。
        val step = vm.review.undo.value!!
        vm.review.close()
        vm.review.note(select("她没有回头。"))
        until("又记一处") { marks().count { it.open } == 1 }
        vm.review.undo(step)
        until("撤回来") { "灯灭了。" in text() && marks().count { it.open } == 2 }
        until("页上也撤回来") { vm.reading.book.value!!.sourceContent.chapters[0].blocks.any { "灯灭了。" in it.displayText.orEmpty() } }
    }

    @Test
    fun undoDoesNotThrowAwayWhatWasWrittenSince() {
        openReview()
        vm.review.edit(select("灯灭了。"))
        until("就地改") { vm.review.panel.value is ReviewPanel.Edit }
        vm.review.apply((vm.review.panel.value as ReviewPanel.Edit).line, "灯忽然灭了。", byAi = false)
        until("改好") { vm.review.undo.value != null }
        val step = vm.review.undo.value!!
        store.saveText(workId, first, text() + "\n雨停了。", count = false)
        vm.review.undo(step)
        until("说撤不了") { vm.messages.last.value.orEmpty().contains("撤不了") }
        assertTrue("灯忽然灭了。" in text() && "雨停了。" in text())
    }

    @Test
    fun aSentenceChangedElsewhereIsLeftAlone() {
        openReview()
        vm.review.edit(select("灯灭了。"))
        until("就地改") { vm.review.panel.value is ReviewPanel.Edit }
        val now = text().replace("灯灭了。", "灯早灭了，谁也没说话。")
        store.saveText(workId, first, now, count = false)
        vm.review.apply((vm.review.panel.value as ReviewPanel.Edit).line, "灯忽然灭了。", byAi = false)
        until("说一声") { vm.messages.last.value.orEmpty().contains("没有动它") }
        assertEquals(now, text())
    }

    @Test
    fun theAiVersionWaitsUntilItIsTaken() {
        openReview()
        val mark = noteLamp()
        vm.review.setNote(workId, mark.id, "写得急一点")
        vm.review.fix(workId, mark.id, byAi = true)
        until("AI 改好") { (vm.review.panel.value as? ReviewPanel.Ai)?.loading == false }
        val ai = vm.review.panel.value as ReviewPanel.Ai
        assertEquals("灯一下子灭了。" to "原句太平", ai.text to ai.reason)
        assertTrue("备注交给了 AI", "写得急一点" in fake.requests.single().body)
        assertTrue("还没收下，正文不动", "灯灭了。" in text())
        vm.review.apply(ai.line, ai.text!!, byAi = true)
        until("收下") { "灯一下子灭了。" in text() }
    }

    @Test
    fun theRoundGoesThroughEachMarkInOrder() {
        val a = store.text(workId, first)
        val b = store.text(workId, second)
        fun mark(id: String, chapter: String, text: String, line: String) =
            ReviewMarks.of(id, chapter, text, text.indexOf(line).let { it until it + line.length }, heard = true, now = 0)
        store.updateReviews(workId) { listOf(mark("3", second, b, "老周笑了。"), mark("2", first, a, "沈默在渡口等。"), mark("1", first, a, "灯灭了。"), ReviewMark("没了", first, "早就删掉的一句。")) }
        vm.open(Screen.Review(workId))
        vm.review.startRound(workId, null)
        until("从第一处开始") { vm.review.round.value?.item != null }
        assertEquals("按书里的顺序，对不上的不列", listOf("1", "2", "3"), vm.review.round.value!!.ids)

        // 听的时候按晚了：挪到前一句。
        vm.review.moveToPrevious(vm.review.round.value!!.item!!)
        until("挪到前一句") { vm.review.round.value?.item?.mark?.quote == "林月推开门。" }
        // 改了这一处，自动到下一处；先放着的还留着。
        vm.review.fix(workId, "1", byAi = false)
        until("改") { vm.review.panel.value is ReviewPanel.Edit }
        vm.review.apply((vm.review.panel.value as ReviewPanel.Edit).line, "林月推门进来。", byAi = false)
        until("到第二处") { vm.review.round.value?.item?.mark?.id == "2" }
        vm.review.step()
        until("到第三处") { vm.review.round.value?.item?.mark?.id == "3" }
        vm.review.drop(workId, "3")
        until("过完了") { vm.review.round.value?.let { it.item == null && it.index == 3 } == true }
        assertEquals(listOf("2"), marks().filter { it.open }.map { it.id })
        vm.back()
        until("离开就收了") { vm.review.round.value == null }
    }

    @Test
    fun aNoteWhileListeningIsKeptWithoutThePage() {
        openReview()
        val open = vm.reading.book.value!!
        val block = open.sourceContent.chapters[0].blocks.indexOfFirst { "沈默" in it.displayText.orEmpty() }
        val notes = HeardNotes(store, vm.viewModelScope, kotlinx.coroutines.Dispatchers.IO, { 7L }, workId, store.previewFile(workId), open.sourceContent)
        notes.note(0, Utterance(block, 0, 7, "沈默在渡口等。"))
        until("记下、读进来") { vm.review.marks.value[workId]?.singleOrNull()?.quote == "沈默在渡口等。" }
        assertTrue(marks().single().heard)
        notes.undo()
        until("撤掉") { vm.review.marks.value[workId]?.isEmpty() == true }
    }
}
