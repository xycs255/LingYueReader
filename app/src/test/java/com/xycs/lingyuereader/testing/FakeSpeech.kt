package com.xycs.lingyuereader.testing

import android.content.Context
import android.media.AudioManager
import com.xycs.lingyuereader.tts.AiVoice
import com.xycs.lingyuereader.tts.AudioFocus
import com.xycs.lingyuereader.tts.SpeechEngine
import com.xycs.lingyuereader.tts.SpeechEngines
import com.xycs.lingyuereader.tts.SpeechItem
import com.xycs.lingyuereader.tts.SpeechListener
import com.xycs.lingyuereader.tts.SpeechReady
import com.xycs.lingyuereader.tts.VoiceOption

/**
 * 假朗读引擎：记下让它读了什么、停了几次，由测试一步步报“开始、读完、出错”。
 * [ready] 为假时像系统语音那样要先准备，测试调 [finishPrepare] 才算好。
 */
class FakeSpeechEngine(
    override val label: String? = null,
    override val offline: Boolean = false,
    override val liveRate: Boolean = false,
    override var voices: List<VoiceOption> = emptyList(),
    override var ready: Boolean = true,
) : SpeechEngine {
    lateinit var listener: SpeechListener

    /** 每次 [speak] 交来的一批句子。 */
    val batches = mutableListOf<List<SpeechItem>>()
    var stops = 0
    var released = false
    /** 最近设的语速、声音。 */
    var lastRate = 1f
    var chosenVoice: String? = null
    override val voice: String? get() = chosenVoice
    private val waiting = mutableListOf<(SpeechReady) -> Unit>()

    /** 最近一批里的文字。 */
    val lastTexts: List<String> get() = batches.lastOrNull().orEmpty().map { it.text }

    override fun prepare(onReady: (SpeechReady) -> Unit) {
        waiting += onReady
    }

    /** 准备完了：在主线程上调（ReadAloud 要求回调在主线程）。 */
    fun finishPrepare(result: SpeechReady) {
        ready = result is SpeechReady.Ok
        val callbacks = waiting.toList()
        waiting.clear()
        callbacks.forEach { it(result) }
    }

    override fun speak(items: List<SpeechItem>) {
        check(!released) { "放掉的引擎又被叫去读" }
        batches += items
    }

    override fun stop() {
        stops++
    }

    override fun setRate(rate: Float) {
        lastRate = rate
    }

    override fun setVoice(name: String?) {
        chosenVoice = name
    }

    override fun release() {
        released = true
    }

    /** 最近一批里的第 [i] 句开始读、读完、出错。 */
    fun started(i: Int) = listener.onStart(batches.last()[i].id)

    fun done(i: Int) = listener.onDone(batches.last()[i].id)

    fun failed(i: Int, message: String?) = listener.onError(batches.last()[i].id, message)
}

/** 假的建引擎处：系统语音一直是同一个 [system]；每次要 AI、离线语音都新建一个，记在 [voices] 里。 */
class FakeSpeechEngines(val system: FakeSpeechEngine = FakeSpeechEngine()) : SpeechEngines {
    val voices = mutableListOf<FakeSpeechEngine>()
    var systemCreated = 0

    override fun system(context: Context, listener: SpeechListener): SpeechEngine {
        systemCreated++
        return system.also { it.listener = listener }
    }

    override fun voice(context: Context, voice: AiVoice, listener: SpeechListener): SpeechEngine =
        FakeSpeechEngine(label = voice.label, offline = voice.offline, liveRate = true, voices = voice.voices).also {
            it.chosenVoice = voice.voice
            it.listener = listener
            voices += it
        }
}

/** 假的音频焦点：要焦点时回 [result]，记下要了几次、放了几次；[change] 模拟系统通知焦点变了（在主线程上调）。 */
class FakeAudioFocus(var result: Int = AudioManager.AUDIOFOCUS_REQUEST_GRANTED) : AudioFocus {
    var requests = 0
    var abandons = 0
    private var onChange: ((Int) -> Unit)? = null

    override fun request(context: Context, onChange: (Int) -> Unit): Int {
        requests++
        this.onChange = onChange
        return result
    }

    override fun abandon(context: Context) {
        abandons++
    }

    fun change(focusChange: Int) = checkNotNull(onChange) { "还没要过焦点" }(focusChange)
}
