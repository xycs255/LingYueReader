package com.xycs.lingyuereader.tts

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.Sentences
import com.xycs.lingyuereader.testing.FakeAudioFocus
import com.xycs.lingyuereader.testing.FakeSpeechEngine
import com.xycs.lingyuereader.testing.FakeSpeechEngines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.Executors

/**
 * 听书只认 [SpeechEngine]：用假引擎一步步报“开始、读完、出错”，看分句、跳句、暂停继续、定时、换引擎、出错，
 * 以及分句在后台线程上做。音频焦点用假的（[FakeAudioFocus]），定时关闭的钟按需换成假的。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ReadAloudEngineTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val book = BookContent(
        null, null,
        listOf(
            Chapter("第一章 渡灯", listOf(Block.Para("林月推开门。沈默抬起头。老周笑了。"), Block.Para("杜娘点灯。"))),
            Chapter("第二章", listOf(Block.Para("顾长风来了。"))),
        ),
    )
    private lateinit var engines: FakeSpeechEngines
    private val system: FakeSpeechEngine get() = engines.system
    private lateinit var focus: FakeAudioFocus

    @Before
    fun setUp() {
        ReadAloud.resetForTest()
        engines = FakeSpeechEngines()
        ReadAloud.engines = engines
        focus = FakeAudioFocus()
        ReadAloud.focus = focus
        ReadAloud.splitOn = Dispatchers.Unconfined
    }

    @After
    fun tearDown() = ReadAloud.resetForTest()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun start(block: Int = 0, char: Int = 0, ai: AiVoice? = null, startPaused: Boolean = false) =
        ReadAloud.start(context, "渡灯", "渡灯", book, 0, block, char, 1f, ai = ai, startPaused = startPaused)

    private fun state() = ReadAloud.state.value!!

    private fun voice(label: String = "离线 · 测试", offline: Boolean = true) =
        AiVoice(label, listOf(VoiceOption("0", "女声"), VoiceOption("1", "男声")), "0", fingerprint = { it }, fetch = { _, _ -> ByteArray(0) }, offline = offline)

    @Test
    fun splitsFromTheReadingPositionAndHandsTheRestOfTheChapterToTheEngine() {
        // 从第二句中间开始：退回到这句开头，后面的段落接着排上。
        start(block = 0, char = 8)
        assertEquals(listOf("沈默抬起头。", "老周笑了。", "杜娘点灯。"), system.lastTexts)
        assertEquals(3, state().sentences)
        assertEquals("沈默抬起头。", state().current!!.text)
        // 每句的身份都不一样，回调靠它认是哪一句。
        assertEquals(3, system.batches.last().map { it.id }.toSet().size)
    }

    @Test
    fun engineCallbacksMoveThroughSentencesAndChaptersThenStop() {
        start()
        system.started(0)
        idle()
        assertEquals("林月推开门。", state().current!!.text)
        system.done(0)
        system.started(1)
        idle()
        assertEquals(1, state().sentence)
        system.done(1)
        system.done(2)
        system.done(3)
        idle()
        // 本章读完接下一章。
        assertEquals(1, state().chapterIndex)
        assertEquals(listOf("顾长风来了。"), system.lastTexts)
        system.done(0)
        idle()
        // 全书读完停下。
        assertNull(ReadAloud.state.value)
    }

    @Test
    fun skippingSentencesRestartsTheQueueAndOldCallbacksAreIgnored() {
        start()
        val before = system.batches.last()
        ReadAloud.nextSentence()
        assertEquals(listOf("沈默抬起头。", "老周笑了。", "杜娘点灯。"), system.lastTexts)
        // 跳句前那一批的回调晚到：不能把位置拉回去，也不能推着往下走。
        system.listener.onStart(before[0].id)
        system.listener.onDone(before[1].id)
        idle()
        assertEquals(1, state().sentence)
        ReadAloud.previousSentence()
        assertEquals(0, state().sentence)
        assertEquals("林月推开门。", system.lastTexts.first())
        repeat(4) { ReadAloud.nextSentence() }
        // 章末再“下一句”进下一章。
        assertEquals(1, state().chapterIndex)
        assertEquals(listOf("顾长风来了。"), system.lastTexts)
    }

    @Test
    fun pauseStopsTheEngineAndResumeRereadsTheCurrentSentence() {
        start()
        system.started(0)
        system.done(0)
        system.started(1)
        idle()
        val stopsBefore = system.stops
        ReadAloud.pause()
        assertFalse(state().playing)
        assertTrue(system.stops > stopsBefore)
        val paused = system.batches.size
        // 暂停后引擎晚到的回调不算。
        system.done(1)
        idle()
        assertEquals(1, state().sentence)
        ReadAloud.resume()
        assertTrue(state().playing)
        assertEquals(paused + 1, system.batches.size)
        assertEquals(listOf("沈默抬起头。", "老周笑了。", "杜娘点灯。"), system.lastTexts)
    }

    @Test
    fun rateChangesRestartTheSentenceOnlyWhenTheEngineCannotChangeSpeedLive() {
        start()
        ReadAloud.nextSentence()
        val batches = system.batches.size
        ReadAloud.setRate(1.5f)
        assertEquals(1.5f, system.lastRate)
        assertEquals("系统语音改语速要从这句重读", batches + 1, system.batches.size)
        assertEquals("沈默抬起头。", system.lastTexts.first())

        start(ai = voice())
        val ai = engines.voices.single()
        val aiBatches = ai.batches.size
        ReadAloud.setRate(0.8f)
        assertEquals(0.8f, ai.lastRate)
        assertEquals("AI、离线语音直接改播放速度", aiBatches, ai.batches.size)
    }

    @Test
    fun endOfChapterTimerStopsInsteadOfStartingTheNextChapter() {
        start()
        ReadAloud.setTimer(0)
        (0..3).forEach { system.done(it) }
        idle()
        assertNull(ReadAloud.state.value)
        assertTrue(system.lastTexts.none { it == "顾长风来了。" })
    }

    @Test
    fun minutesTimerStopsListeningWhenItRunsOut() {
        start()
        ReadAloud.setTimer(15)
        assertEquals(15, (state().timer as SleepTimer.At).minutes)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(14))
        assertTrue(ReadAloud.state.value != null)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(2))
        assertNull(ReadAloud.state.value)
    }

    @Test
    fun theSleepTimerRunsOnTheClockThatCountsDeepSleepAndTheCountdownUsesTheSameDeadline() {
        var now = 5_000_000L
        ReadAloud.clock = { now }
        val looper = shadowOf(Looper.getMainLooper())
        /** 醒着过了 [ms]：钟和主线程的消息队列一起走。 */
        fun awake(ms: Long) {
            now += ms
            looper.idleFor(Duration.ofMillis(ms))
        }
        start()
        ReadAloud.setTimer(15)
        val timer = state().timer as SleepTimer.At
        assertEquals(now + 15 * 60_000L, timer.endsAt)
        assertEquals(15, ReadAloud.minutesLeft(timer))
        awake(30_000)
        assertEquals("还剩 14 分半：向上取整", 15, ReadAloud.minutesLeft(timer))
        awake(9 * 60_000L + 30_000)
        assertEquals(5, ReadAloud.minutesLeft(timer))
        assertNotNull(ReadAloud.state.value)
        // 锁屏深睡 20 分钟：含深睡的钟走了，主线程的消息队列（按不含深睡的开机时长）没走。
        now += 20 * 60_000L
        assertEquals("过了截止时刻，显示也不倒数到负数", 1, ReadAloud.minutesLeft(timer))
        assertNotNull("深睡时没有检查", ReadAloud.state.value)
        // 醒来后的下一次检查就停，不再等满原来的 5 分钟。
        looper.idleFor(Duration.ofMillis(ReadAloud.SLEEP_CHECK_MS))
        assertNull(ReadAloud.state.value)
    }

    @Test
    fun cancellingTheSleepTimerStopsTheChecks() {
        var now = 0L
        ReadAloud.clock = { now }
        start()
        ReadAloud.setTimer(15)
        ReadAloud.setTimer(null)
        now += 60 * 60_000L
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(60))
        assertEquals(SleepTimer.Off, state().timer)
        assertTrue(state().playing)
    }

    @Test
    fun deniedAudioFocusDoesNotStartReadingAndSaysWhy() {
        focus.result = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        start()
        assertFalse(state().playing)
        assertEquals(ReadAloud.FOCUS_DENIED, state().error)
        assertTrue("拿不到焦点不读", system.batches.isEmpty())
        // 句子照样分好，位置停在起点，等人再点播放。
        assertEquals(4, state().sentences)
        assertEquals("林月推开门。", state().current!!.text)

        // 再点播放还是要不到：仍不读，提示还在。
        ReadAloud.resume()
        assertFalse(state().playing)
        assertEquals(ReadAloud.FOCUS_DENIED, state().error)
        assertTrue(system.batches.isEmpty())

        // 焦点空出来了：再点播放就读，提示清掉。
        focus.result = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        ReadAloud.resume()
        assertTrue(state().playing)
        assertNull(state().error)
        assertEquals(listOf("林月推开门。", "沈默抬起头。", "老周笑了。", "杜娘点灯。"), system.lastTexts)
    }

    @Test
    fun focusIsAskedOnlyWhenReadingStartsAndGivenBackOnStop() {
        start(startPaused = true)
        assertEquals("先停着的不要焦点", 0, focus.requests)
        assertNull(state().error)
        ReadAloud.resume()
        assertEquals(1, focus.requests)
        assertTrue(state().playing)
        ReadAloud.stop()
        assertEquals(1, focus.abandons)
    }

    @Test
    fun aTransientFocusLossPausesAndResumesButAPermanentLossWaitsForTheReader() {
        start()
        system.started(0)
        system.done(0)
        system.started(1)
        idle()
        focus.change(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertFalse(state().playing)
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue("临时被占的，焦点回来接着读", state().playing)
        assertEquals("沈默抬起头。", system.lastTexts.first())

        focus.change(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(state().playing)
        val batches = system.batches.size
        focus.change(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse("别的应用拿走了焦点：等人点播放，不自己接着读", state().playing)
        assertEquals(batches, system.batches.size)
    }

    @Test
    fun anEngineErrorStopsOnThatSentenceWithItsReason() {
        start(ai = voice("硅基流动 CosyVoice", offline = false))
        val ai = engines.voices.single()
        ai.started(0)
        ai.done(0)
        ai.started(1)
        ai.failed(1, "语音合成：账户余额不足")
        idle()
        assertFalse(state().playing)
        assertEquals(1, state().sentence)
        assertEquals("语音合成：账户余额不足", state().error)
        // 继续：清掉说明，从出错的那句重读。
        ReadAloud.resume()
        assertNull(state().error)
        assertEquals("沈默抬起头。", ai.lastTexts.first())
        // 引擎没给说明时用默认的。
        ai.started(0)
        ai.failed(0, null)
        idle()
        assertTrue(state().error!!.contains("朗读失败"))
    }

    @Test
    fun theSystemEngineIsPreparedFirstAndAFailedPrepareSaysWhy() {
        system.ready = false
        start()
        assertTrue("没准备好不读", system.batches.isEmpty())
        system.finishPrepare(SpeechReady.Ok(listOf(VoiceOption("zh-1", "语音 1 · 普通话")), warning = "语音引擎缺少中文语音包，朗读可能不正常"))
        assertEquals(listOf("林月推开门。", "沈默抬起头。", "老周笑了。", "杜娘点灯。"), system.lastTexts)
        assertEquals(listOf("zh-1"), state().voices.map { it.name })
        assertEquals("语音引擎缺少中文语音包，朗读可能不正常", state().error)

        ReadAloud.stop()
        system.ready = false
        start()
        system.finishPrepare(SpeechReady.Failed("没有可用的语音引擎"))
        assertFalse(state().playing)
        assertEquals("没有可用的语音引擎", state().error)
    }

    @Test
    fun switchingEnginesKeepsThePositionAndReleasesOnlyTheVoiceEngines() {
        start()
        system.started(0)
        system.done(0)
        system.started(1)
        idle()
        ReadAloud.switchEngine(voice(), systemVoice = null)
        val offline = engines.voices.single()
        assertEquals("离线 · 测试", state().aiLabel)
        assertTrue(state().offline)
        assertEquals(listOf("0", "1"), state().voices.map { it.name })
        // 从当前这句接着读，句子编号不变。
        assertEquals(1, state().sentence)
        assertEquals(listOf("沈默抬起头。", "老周笑了。", "杜娘点灯。"), offline.lastTexts)

        ReadAloud.switchEngine(null, systemVoice = "zh-2")
        assertTrue("换下来的离线引擎放掉", offline.released)
        assertNull(state().aiLabel)
        assertEquals("zh-2", system.voice)
        assertEquals("沈默抬起头。", system.lastTexts.first())
        ReadAloud.stop()
        assertFalse("系统语音跨会话留着", system.released)
        assertEquals(1, engines.systemCreated)
    }

    @Test
    fun aStaleSystemPrepareCannotStartAPausedVoiceSession() {
        system.ready = false
        start()
        start(ai = voice(), startPaused = true)
        system.finishPrepare(SpeechReady.Ok(emptyList()))
        idle()
        assertFalse(state().playing)
        assertTrue(system.batches.isEmpty())
        assertTrue(engines.voices.single().batches.isEmpty())
        assertEquals(listOf("0", "1"), state().voices.map { it.name })
    }

    @Test
    fun chaptersAreSplitOnABackgroundThreadNotOnTheMainThread() {
        val pool = Executors.newSingleThreadExecutor()
        try {
            ReadAloud.splitOn = pool.asCoroutineDispatcher()
            var splitThread: Thread? = null
            ReadAloud.splitter = { blocks, block, char ->
                splitThread = Thread.currentThread()
                Sentences.split(blocks, block, char)
            }
            start(block = 0, char = 8)
            // 还在分句：位置先放在听书起点，不读、不跳句。
            assertEquals(0, state().current!!.block)
            assertEquals(8, state().current!!.start)
            assertEquals(0, state().sentences)
            ReadAloud.nextSentence()
            assertEquals(0, state().chapterIndex)
            pool.submit { }.get()
            idle()
            assertNotEquals(Looper.getMainLooper().thread, splitThread)
            assertEquals(listOf("沈默抬起头。", "老周笑了。", "杜娘点灯。"), system.lastTexts)
            assertEquals(3, state().sentences)
            // 读进下一章也是在后台分。
            (0..2).forEach { system.done(it) }
            idle()
            pool.submit { }.get()
            idle()
            assertEquals(1, state().chapterIndex)
            assertEquals(listOf("顾长风来了。"), system.lastTexts)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun aSplitThatFinishesAfterStopIsDropped() {
        val pool = Executors.newSingleThreadExecutor()
        try {
            ReadAloud.splitOn = pool.asCoroutineDispatcher()
            start()
            ReadAloud.stop()
            pool.submit { }.get()
            idle()
            assertNull(ReadAloud.state.value)
            assertTrue(system.batches.isEmpty())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun talkPlayerUsesTheSameEnginesAndStopsTheQueueOnAnError() {
        val player = TalkPlayer(context, ai = null, engines = engines)
        system.ready = false
        player.load(listOf(0 to "林月：渡灯亮了。", 1 to "沈默：灯下有人。", 0 to "林月：是老周。"))
        player.play()
        system.finishPrepare(SpeechReady.Ok(emptyList()))
        // 系统语音：搭档的音调高一点。
        assertEquals(listOf(1f, 1.25f, 1f), system.batches.last().map { it.pitch })
        system.started(1)
        idle()
        assertEquals(1, player.state.value.line)
        val stops = system.stops
        system.failed(1, null)
        idle()
        assertFalse(player.state.value.playing)
        assertEquals("语音引擎朗读失败", player.state.value.error)
        assertTrue("出错时引擎也停下，后面的句子不再接着读", system.stops > stops)
        player.release()
        assertTrue(system.released)
    }
}
