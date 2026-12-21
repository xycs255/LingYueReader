package com.xycs.lingyuereader.tts

import android.content.Context
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 讲书播放的状态：放到第几句、在不在放、出错。 */
data class TalkPlayback(val line: Int = 0, val playing: Boolean = false, val error: String? = null)

/**
 * 讲书的播放器：一句句读讲书稿，和听书共用 [SpeechEngine]。设了离线语音或 AI 朗读就用它们（两人对谈时各用一个声音），
 * 否则用系统的文字转语音（搭档的音调高一点，听得出是两个人）。
 */
class TalkPlayer(
    private val context: Context,
    /** AI 或离线语音：合成用的设置和主讲、搭档的声音；为空用系统语音。 */
    private val ai: Ai?,
    /** 建引擎的地方：测试换成假的。 */
    private val engines: SpeechEngines = SpeechEngines.Default,
) {
    class Ai(val voice: AiVoice, val speakers: List<String>)

    private val _state = MutableStateFlow(TalkPlayback())
    val state: StateFlow<TalkPlayback> = _state.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private var lines: List<Pair<Int, String>> = emptyList()
    private var generation = 0
    private var engine: SpeechEngine? = null

    private val listener = object : SpeechListener {
        override fun onStart(id: String) = started(id)

        override fun onDone(id: String) = done(id)

        override fun onError(id: String, message: String?) = failed(id, message ?: "语音引擎朗读失败")
    }

    /** 讲书的播放器没有唤醒锁（和以前一样）：讲书面板开着、屏幕亮着时才放。 */
    private fun engine(): SpeechEngine = engine ?: (
        if (ai != null) AiSpeechEngine(context.cacheDir, ai.voice, listener, perItemVoices = true) else engines.system(context, listener)
        ).also { engine = it }

    /** 换一篇稿子（不自动播放）。 */
    fun load(lines: List<Pair<Int, String>>) {
        pause()
        this.lines = lines
        _state.value = TalkPlayback()
    }

    fun toggle() = if (_state.value.playing) pause() else play(_state.value.line)

    /** 从第 [from] 句读起。 */
    fun play(from: Int = _state.value.line) {
        if (lines.isEmpty()) return
        generation++
        val start = from.coerceIn(0, lines.lastIndex)
        _state.value = TalkPlayback(start, playing = true)
        speakFrom(start)
    }

    fun pause() {
        generation++
        engine?.stop()
        _state.value = _state.value.copy(playing = false)
    }

    fun release() {
        pause()
        engine?.release()
        engine = null
    }

    private fun speakFrom(from: Int) {
        val e = engine()
        if (!e.ready) {
            e.prepare { result ->
                when (result) {
                    is SpeechReady.Failed -> _state.value = _state.value.copy(playing = false, error = "没有可用的语音引擎")
                    is SpeechReady.Ok -> if (_state.value.playing) speakFrom(_state.value.line)
                }
            }
            return
        }
        e.speak(
            (from..lines.lastIndex).map { i ->
                val (speaker, text) = lines[i]
                if (ai != null) {
                    SpeechItem(id(i), text, voice = ai.speakers.getOrNull(speaker) ?: ai.speakers.firstOrNull())
                } else {
                    // 搭档的音调高一点，听得出是两个人。
                    SpeechItem(id(i), text, pitch = if (speaker == 1) 1.25f else 1f)
                }
            },
        )
    }

    private fun id(i: Int) = "$generation:$i"

    private fun parse(id: String): Int? = id.split(':').takeIf { it.size == 2 && it[0].toIntOrNull() == generation }?.get(1)?.toIntOrNull()

    private fun started(id: String) {
        main.post { parse(id)?.let { _state.value = _state.value.copy(line = it) } }
    }

    private fun done(id: String) {
        main.post {
            val i = parse(id) ?: return@post
            if (i >= lines.lastIndex) _state.value = TalkPlayback(0, playing = false)
        }
    }

    /** 一句没读成：停在这句并说明。系统语音也要停下，不然队列里后面的句子还会接着读，界面上却已经停了。 */
    private fun failed(id: String, message: String) {
        main.post {
            val i = parse(id) ?: return@post
            generation++
            engine?.stop()
            _state.value = TalkPlayback(i, playing = false, error = message)
        }
    }
}
