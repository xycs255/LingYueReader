package com.xycs.lingyuereader.tts

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.Utterance
import com.xycs.lingyuereader.testing.FakeAudioFocus
import com.xycs.lingyuereader.testing.FakeSpeechEngines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** 听稿：记一处记的是哪句、撤销、改了一句接着读，耳机和通知上的按钮。用假引擎、假的钟。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ReadAloudReviewTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val book = BookContent(
        null, null,
        listOf(Chapter("第一章 渡灯", listOf(Block.Para("林月推开门。沈默抬起头。老周笑了。"))), Chapter("第二章", listOf(Block.Para("顾长风来了。")))),
    )
    private lateinit var engines: FakeSpeechEngines
    private var now = 100_000L
    private var chimes = 0
    private val notes = object : ListeningNotes {
        val kept = mutableListOf<Pair<Int, String>>()
        override fun note(chapterIndex: Int, sentence: Utterance) { kept += chapterIndex to sentence.text }
        override fun undo() { kept.removeAt(kept.lastIndex) }
    }

    @Before
    fun setUp() {
        ReadAloud.resetForTest()
        engines = FakeSpeechEngines()
        ReadAloud.engines = engines
        ReadAloud.focus = FakeAudioFocus()
        ReadAloud.splitOn = Dispatchers.Unconfined
        ReadAloud.clock = { now }
        ReadAloud.chime = { chimes++ }
    }

    @After
    fun tearDown() = ReadAloud.resetForTest()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun state() = ReadAloud.state.value!!
    private fun start(review: Boolean = true) = ReadAloud.start(context, "b", "渡灯", book, 0, 0, 0, 1f, notes = notes.takeIf { review })

    /** 读到第 [i] 句，读了 [heard] 毫秒。 */
    private fun hear(i: Int, heard: Long) {
        if (i > 0) engines.system.done(i - 1)
        engines.system.started(i)
        idle()
        now += heard
    }

    @Test
    fun aPressKeepsTheSentenceBeingRead() {
        start()
        hear(0, 5_000)
        hear(1, 2_000)
        ReadAloud.note()
        assertEquals(listOf(0 to "沈默抬起头。"), notes.kept)
        assertEquals("沈默抬起头。", state().lastNoted)
        assertTrue("朗读不停", state().playing)
        // 同一句连着按：响一声，不重复记。
        ReadAloud.note()
        assertEquals(1, state().noted)
        assertEquals(2, chimes)
        ReadAloud.undoNote()
        assertEquals(0 to null, state().noted to state().lastNoted)
        assertTrue(notes.kept.isEmpty())
    }

    @Test
    fun aPressRightAfterASentenceStartsMeansTheOneBefore() {
        start()
        hear(0, 300)
        ReadAloud.note()
        hear(1, 300)
        hear(2, 300)
        ReadAloud.note()
        assertEquals("第一句前面没有句子，就是它", listOf("林月推开门。", "沈默抬起头。"), notes.kept.map { it.second })
    }

    @Test
    fun ordinaryListeningKeepsNothing() {
        start(review = false)
        hear(0, 5_000)
        ReadAloud.note()
        assertEquals(0, chimes)
        assertFalse(state().review)
    }

    @Test
    fun aRewrittenSentenceIsReadOnFromWhereItWas() {
        start()
        hear(0, 5_000)
        hear(1, 2_000)
        val next = book.copy(chapters = listOf(Chapter("第一章 渡灯", listOf(Block.Para("林月推开门。沈默慢慢抬起头。老周笑了。"))), book.chapters[1]))
        ReadAloud.chapterReplaced("b", next, 0, null)
        idle()
        assertEquals("沈默慢慢抬起头。", state().current!!.text)
        assertEquals("前面的还能退回去听", 1, state().sentence)
        // 别的章变了不打断。
        val batches = engines.system.batches.size
        ReadAloud.chapterReplaced("b", book, 1, null)
        idle()
        assertEquals(batches, engines.system.batches.size)
    }

    @Test
    fun theNotificationAndTheKeysNoteWhileReviewing() {
        start()
        hear(0, 5_000)
        val controller = Robolectric.buildService(ReadAloudService::class.java).create()
        val service = controller.get()
        try {
            service.onStartCommand(Intent(context, ReadAloudService::class.java).setAction(ReadAloudService.ACTION_NOTE), 0, 1)
            assertEquals(1, state().noted)
            idle()
            val shown = shadowOf(service).lastForegroundNotification
            assertEquals("第一章 渡灯", shown.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(listOf("上一句", "暂停", "记一处"), shown.actions.map { it.title.toString() })

            // 耳机按两下：蓝牙耳机发“下一曲”；线控耳机自己数。
            hear(1, 5_000)
            val session = service.sessionCallback
            fun key(code: Int) = session.onMediaButtonEvent(Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, code)))
            assertTrue(key(KeyEvent.KEYCODE_MEDIA_NEXT))
            assertEquals(2, state().noted)
            assertEquals("没有跳到下一句", 1, state().sentence)
            hear(2, 5_000)
            repeat(2) { key(KeyEvent.KEYCODE_HEADSETHOOK) }
            assertEquals("等一等看有没有第三下", 2, state().noted)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertEquals(3, state().noted)
            repeat(3) { key(KeyEvent.KEYCODE_HEADSETHOOK) }
            idle()
            assertEquals("按三下是上一句", 1, state().sentence)
            key(KeyEvent.KEYCODE_HEADSETHOOK)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            assertFalse("按一下是暂停", state().playing)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun pressesAreCountedUntilThereIsAPause() = runTest {
        val got = mutableListOf<Int>()
        val presses = ButtonPresses(this, gap = 100) { got += it }
        presses.press()
        advanceTimeBy(101)
        presses.press()
        advanceTimeBy(50)
        presses.press()
        advanceTimeBy(101)
        assertEquals(listOf(1, 2), got)
        repeat(4) { presses.press() }
        assertEquals("按满三下马上算数", listOf(1, 2, 3), got)
        advanceTimeBy(101)
        assertEquals(listOf(1, 2, 3, 1), got)
    }
}
