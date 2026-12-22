package com.xycs.lingyuereader.tts

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale

/**
 * 要读的一句：[id] 是身份，开始、读完、出错时原样带回。
 * [voice] 只有 AI、离线语音认（讲书对谈时各用各的声音，为空用引擎当前的声音）；
 * [pitch] 只有系统语音认（讲书时搭档的音调高一点），为空不动音调（用系统设置里的默认音调）。
 */
data class SpeechItem(val id: String, val text: String, val voice: String? = null, val pitch: Float? = null)

/** 引擎的回调。可能在任何线程上调用，接的人自己切回主线程。 */
interface SpeechListener {
    fun onStart(id: String)

    fun onDone(id: String)

    /** 这一句没读成。[message] 为空时由接的人给说明。 */
    fun onError(id: String, message: String?)
}

/** [SpeechEngine.prepare] 的结果。 */
sealed interface SpeechReady {
    /** 能读了：[voices] 是可选的声音；[warning] 是能读、但可能读不对的说明（引擎缺中文语音包）。 */
    data class Ok(val voices: List<VoiceOption>, val warning: String? = null) : SpeechReady

    /** 用不了（没装、没启用系统的文字转语音）。 */
    data class Failed(val message: String) : SpeechReady
}

/**
 * 听书、讲书共用的朗读引擎：系统的文字转语音、手机上的离线语音、服务商的 AI 语音都实现它，
 * [ReadAloud] 和 [TalkPlayer] 只认这个接口。
 *
 * 没有“暂停后从句子中间接着读”：暂停就是 [stop]，继续时调用方从当前这句重新 [speak]（三种引擎都是这样，和以前一样）。
 * 除 [SpeechListener] 的回调外，所有方法都在主线程上调用。
 */
interface SpeechEngine {
    /** 给人看的名字：AI 服务商名或离线模型名；系统语音为空。 */
    val label: String?

    /** 在手机上合成，不联网、不花钱。 */
    val offline: Boolean

    /** 改语速马上生效，不用从这句重读（AI、离线语音直接改播放速度）。 */
    val liveRate: Boolean

    /** 准备好了，能直接 [speak]。 */
    val ready: Boolean

    /** 可选的声音；系统语音要准备好以后才知道。 */
    val voices: List<VoiceOption>

    /** 现在用的声音名；为空用引擎默认。 */
    val voice: String?

    /** 准备引擎（系统语音要绑定系统服务，几百毫秒）；好了在主线程上回调。准备中再调用，回调排在一起，好了一起调。 */
    fun prepare(onReady: (SpeechReady) -> Unit)

    /** 停下正在读的，从头依次读 [items]。没准备好时什么也不做。 */
    fun speak(items: List<SpeechItem>)

    fun stop()

    /** 语速（0.5–2）：之后读的句子用它；[liveRate] 为真时正在读的这句也马上变。 */
    fun setRate(rate: Float)

    /** 换声音：之后读的句子用它。 */
    fun setVoice(name: String?)

    /** 放掉引擎；之后不能再用。 */
    fun release()
}

/** 建引擎的地方。测试换成假的。 */
interface SpeechEngines {
    /** 系统的文字转语音。 */
    fun system(context: Context, listener: SpeechListener): SpeechEngine

    /** AI 语音或离线语音（看 [AiVoice.offline]）。 */
    fun voice(context: Context, voice: AiVoice, listener: SpeechListener): SpeechEngine

    companion object Default : SpeechEngines {
        override fun system(context: Context, listener: SpeechListener): SpeechEngine = SystemSpeechEngine(context.applicationContext, listener)

        override fun voice(context: Context, voice: AiVoice, listener: SpeechListener): SpeechEngine =
            AiSpeechEngine(context.cacheDir, voice, listener, wakeLock = wakeLock(context))

        /** AI、离线语音听书用的唤醒锁（见 [AiSpeaker] 的 wakeLock）。系统语音在引擎自己的进程里合成，不用它。 */
        private fun wakeLock(context: Context): PowerManager.WakeLock? = runCatching {
            context.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LingYue:ReadAloud")
                ?.apply { setReferenceCounted(false) }
        }.getOrNull()
    }
}

/**
 * 系统的文字转语音：一次把所有句子排进引擎的队列（QUEUE_ADD），引擎逐句回调。
 * 初始化是异步的；放掉以后旧引擎晚到的初始化回调一律不算（按代号认）。
 */
class SystemSpeechEngine(private val context: Context, private val listener: SpeechListener) : SpeechEngine {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var generation = 0L
    private val waiting = mutableListOf<(SpeechReady) -> Unit>()
    private var rate = 1f
    private var voiceName: String? = null
    /** 最近一次设给引擎的音调；为空是没设过（用系统默认）。 */
    private var pitch: Float? = null

    override val label: String? get() = null
    override val offline: Boolean get() = false
    override val liveRate: Boolean get() = false

    override var ready: Boolean = false
        private set

    override val voices: List<VoiceOption> get() = tts?.takeIf { ready }?.let(::chineseVoices).orEmpty()

    override val voice: String? get() = voiceName

    override fun prepare(onReady: (SpeechReady) -> Unit) {
        if (ready) {
            main.post { onReady(SpeechReady.Ok(voices)) }
            return
        }
        waiting += onReady
        if (tts != null) return
        val gen = ++generation
        tts = TextToSpeech(context) { status -> main.post { initialized(gen, status) } }
    }

    private fun initialized(gen: Long, status: Int) {
        if (gen != generation) return
        val callbacks = waiting.toList()
        waiting.clear()
        if (status != TextToSpeech.SUCCESS) {
            tts = null
            ready = false
            generation++
            val failed = SpeechReady.Failed("没有可用的语音引擎，请在系统设置里安装或启用“文字转语音”")
            callbacks.forEach { it(failed) }
            return
        }
        val engine = tts ?: return
        val lang = engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = listener.onStart(utteranceId)

            override fun onDone(utteranceId: String) = listener.onDone(utteranceId)

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = listener.onError(utteranceId, null)

            override fun onError(utteranceId: String, errorCode: Int) = listener.onError(utteranceId, null)
        })
        ready = true
        val warning = if (lang == TextToSpeech.LANG_MISSING_DATA || lang == TextToSpeech.LANG_NOT_SUPPORTED) "语音引擎缺少中文语音包，朗读可能不正常" else null
        val ok = SpeechReady.Ok(chineseVoices(engine), warning)
        callbacks.forEach { it(ok) }
    }

    override fun speak(items: List<SpeechItem>) {
        if (!ready) return
        val engine = tts ?: return
        engine.stop()
        for (item in items) {
            val p = item.pitch
            if (p != null && p != pitch) {
                pitch = p
                engine.setPitch(p)
            }
            engine.speak(item.text, TextToSpeech.QUEUE_ADD, Bundle(), item.id)
        }
    }

    override fun stop() {
        tts?.stop()
    }

    override fun setRate(rate: Float) {
        this.rate = rate
        tts?.setSpeechRate(rate)
    }

    override fun setVoice(name: String?) {
        voiceName = name
        val engine = tts ?: return
        val voice = name?.let { n -> runCatching { engine.voices?.firstOrNull { it.name == n } }.getOrNull() }
        if (voice != null) engine.voice = voice else engine.setLanguage(Locale.SIMPLIFIED_CHINESE)
    }

    override fun release() {
        tts?.shutdown()
        tts = null
        ready = false
        generation++
        waiting.clear()
    }

    /** 引擎里的中文语音，按“本机、女声/男声”排序并起个看得懂的名字。 */
    private fun chineseVoices(engine: TextToSpeech): List<VoiceOption> {
        val all = runCatching { engine.voices?.toList() }.getOrNull().orEmpty()
            .filter { it.locale.language == "zh" || it.locale.language == "cmn" || it.locale.language == "yue" }
            .filterNot { it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.locale.toLanguageTag() }, { it.name }))
        return all.mapIndexed { i, v ->
            val region = when {
                v.locale.language == "yue" || v.locale.country == "HK" -> "粤语"
                v.locale.country == "TW" -> "台湾"
                else -> "普通话"
            }
            val gender = when {
                v.name.contains("female", true) -> "女声"
                v.name.contains("male", true) -> "男声"
                else -> null
            }
            val parts = listOfNotNull("语音 ${i + 1}", region, gender, if (v.isNetworkConnectionRequired) "在线" else "本机")
            VoiceOption(v.name, parts.joinToString(" · "))
        }
    }
}

/**
 * AI 语音、离线语音：一句句合成音频再放（[AiSpeaker]：预取、缓存、唤醒锁）。随时能读；语速直接改播放速度。
 *
 * 缓存键和以前一样分两种：听书按“含声音的指纹”、每句不带声音；讲书（[perItemVoices]）按“不含声音的指纹”、每句带自己的声音。
 */
class AiSpeechEngine(
    cacheRoot: File,
    source: AiVoice,
    private val listener: SpeechListener,
    private val wakeLock: PowerManager.WakeLock? = null,
    private val perItemVoices: Boolean = false,
) : SpeechEngine {
    private val cacheDir = File(cacheRoot, source.cacheName)

    /** 合成用的设置（含选用的声音）。 */
    internal var source: AiVoice = source
        private set

    private var speaker: AiSpeaker? = null
    private var rate = 1f
    private var released = false

    override val label: String get() = source.label
    override val offline: Boolean get() = source.offline
    override val liveRate: Boolean get() = true
    override val ready: Boolean get() = !released
    override val voices: List<VoiceOption> get() = source.voices
    override val voice: String get() = source.voice

    override fun prepare(onReady: (SpeechReady) -> Unit) = onReady(SpeechReady.Ok(voices))

    private fun speaker(): AiSpeaker = speaker ?: run {
        val s = source
        AiSpeaker(
            cacheDir,
            fetch = if (perItemVoices) { text, v -> s.fetch(v ?: s.voice, text) } else { text, _ -> s.fetch(s.voice, text) },
            fingerprint = s.fingerprint(if (perItemVoices) "" else s.voice),
            onStart = listener::onStart,
            onDone = listener::onDone,
            onError = { id, message -> listener.onError(id, message) },
            wakeLock = wakeLock,
        ).also {
            it.speed = rate
            speaker = it
        }
    }

    override fun speak(items: List<SpeechItem>) {
        if (released) return
        speaker().playItems(items.map { AiSpeaker.Item(it.id, it.text, if (perItemVoices) it.voice else null) })
    }

    override fun stop() {
        speaker?.stop()
    }

    override fun setRate(rate: Float) {
        this.rate = rate
        speaker?.speed = rate
    }

    /** 换声音：缓存键跟着换，播放器重建（已经缓存的句子还在）。 */
    override fun setVoice(name: String?) {
        if (name == null || name == source.voice) return
        source = source.withVoice(name)
        speaker?.release()
        speaker = null
    }

    override fun release() {
        released = true
        speaker?.release()
        speaker = null
    }
}
