package com.xycs.lingyuereader.tts

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.xycs.lingyuereader.AppContainer
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.Sentences
import com.xycs.lingyuereader.data.Utterance
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** 定时关闭：到点停，或读完本章停。 */
sealed interface SleepTimer {
    data object Off : SleepTimer

    /** [endsAt] 是 [ReadAloud.clock] 上的截止时刻（含深睡的开机时长，不是墙上时间）；到点判断、倒计时显示都按它算。 */
    data class At(val endsAt: Long, val minutes: Int) : SleepTimer
    data object EndOfChapter : SleepTimer
}

/** 听书的音频焦点：真的走 [AudioManager]，测试换成假的。 */
internal interface AudioFocus {
    /** 要焦点；之后焦点变了在主线程上回调 [onChange]。返回 AudioManager.AUDIOFOCUS_REQUEST_* 之一。 */
    fun request(context: Context, onChange: (Int) -> Unit): Int

    fun abandon(context: Context)
}

/**
 * 系统的音频焦点。没设“可以晚点给”（setAcceptsDelayedFocusGain），所以要焦点只会是给了或没给，不会是 DELAYED。
 * 朗读是人声，被“压低音量”时也停下（setWillPauseWhenDucked），不然听不清。
 */
internal object SystemAudioFocus : AudioFocus {
    private var focusRequest: AudioFocusRequest? = null
    private var onChange: ((Int) -> Unit)? = null

    override fun request(context: Context, onChange: (Int) -> Unit): Int {
        this.onChange = onChange
        val am = context.getSystemService(AudioManager::class.java) ?: return AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> this.onChange?.invoke(change) }, Handler(Looper.getMainLooper()))
            .build()
            .also { focusRequest = it }
        return am.requestAudioFocus(request)
    }

    override fun abandon(context: Context) {
        val request = focusRequest ?: return
        context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(request)
    }
}

/** 听书用哪种声音：系统的文字转语音、手机上的离线语音、服务商的 AI 语音。 */
enum class ReadAloudEngine { SYSTEM, OFFLINE, ONLINE }

/** 可选的语音。[label] 是给人看的说明，[name] 是引擎里的名字。 */
data class VoiceOption(val name: String, val label: String)

/**
 * 用 AI 语音朗读：服务商名（或离线模型名）、可选的声音、选用的声音，以及合成一句的函数。
 * [fingerprint] 区分服务商、模型、声音，缓存音频用。[offline] 为真时是手机上的离线语音，不联网、不计费。
 */
class AiVoice(
    val label: String,
    val voices: List<VoiceOption>,
    val voice: String,
    val fingerprint: (voice: String) -> String,
    val fetch: suspend (voice: String, text: String) -> ByteArray,
    val offline: Boolean = false,
) {
    fun withVoice(name: String): AiVoice = AiVoice(label, voices, name, fingerprint, fetch, offline)

    /** 缓存目录：离线语音是 WAV、个头大，和花钱买来的服务商音频分开放，免得把它们挤掉。 */
    val cacheName: String get() = if (offline) "tts-offline" else "tts-ai"
}

data class ReadAloudState(
    val bookId: String,
    val bookTitle: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    /**
     * 正在读的一句。刚开始、本章还在后台分句时是听书起点处的一个空句（只有段、字，没有文字），
     * 存进度、阅读页跟随都按它；本章没有能读的字时为空。
     */
    val current: Utterance?,
    val playing: Boolean,
    val rate: Float,
    val timer: SleepTimer,
    /** 语音引擎不可用（未安装或不支持中文）时的说明。 */
    val error: String? = null,
    /** 本章第几句（从 0 起）、共几句，用来显示进度。 */
    val sentence: Int = 0,
    val sentences: Int = 0,
    /** 引擎里可选的中文语音；为空时只能用默认。 */
    val voices: List<VoiceOption> = emptyList(),
    /** 选用的语音名；为空用引擎默认。 */
    val voice: String? = null,
    /** 用 AI 语音读时是服务商名（如“硅基流动 CosyVoice”）或离线模型名；用系统语音时为空。 */
    val aiLabel: String? = null,
    /** 用的是手机上的离线语音。 */
    val offline: Boolean = false,
    /** 在听稿（听的是自己作品的预览）：能“记一处”。 */
    val review: Boolean = false,
    /** 这次听稿记了几处；[lastNoted] 是刚记的那句（撤销了为空）。 */
    val noted: Int = 0,
    val lastNoted: String? = null,
)

/** 听稿时“记一处”记到哪（见 [ReadAloud.note]）。界面关了听稿还在继续，所以不能引用 ViewModel。都在主线程上调用，自己去后台写。 */
interface ListeningNotes {
    fun note(chapterIndex: Int, sentence: Utterance)

    /** 撤销刚记的那一处。 */
    fun undo()
}

/**
 * 听书：按句朗读，一章读完接着读下一章。整个应用只有一个实例，由前台服务保活，锁屏或离开阅读页也能继续。
 * 用哪种声音由 [SpeechEngine] 定（系统、离线、AI），这里只管排句子、进度、跳句、定时、音频焦点和存进度。
 */
object ReadAloud {

    private val _state = MutableStateFlow<ReadAloudState?>(null)
    val state: StateFlow<ReadAloudState?> = _state.asStateFlow()

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    /** 建引擎的地方：测试换成假的（[resetForTest] 换回来）。 */
    internal var engines: SpeechEngines = SpeechEngines.Default

    /**
     * 分句在哪个线程上跑。为空用应用的后台线程（[AppContainer] 的 io：界面测试会等它跑完）；单元测试可以换成当场跑的。
     * 长章分句要几十毫秒，以前在主线程上（开始听书、读进下一章时）做。
     */
    internal var splitOn: CoroutineDispatcher? = null

    /** 分句：测试换成能看出在哪个线程上跑的。 */
    internal var splitter: (List<Block>, Int, Int) -> List<Utterance> = { blocks, block, char -> Sentences.split(blocks, block, char) }

    /** 系统语音：跨会话留着（绑定一次要几百毫秒），只在测试复位时放掉。 */
    private var system: SpeechEngine? = null

    /** 正在用的引擎。 */
    private var engine: SpeechEngine? = null

    /** 测试用：正在用的引擎。 */
    internal val currentEngine: SpeechEngine? get() = engine

    private val listener = object : SpeechListener {
        override fun onStart(id: String) {
            onUtteranceStart(id)
        }

        override fun onDone(id: String) {
            onUtteranceDone(id)
        }

        override fun onError(id: String, message: String?) {
            onUtteranceError(id, message)
        }
    }

    /** 听稿时记到哪；平时听书为空。 */
    private var notes: ListeningNotes? = null

    /** 刚记过的那一句（第几章、哪一句）：连着按不重复数。 */
    private var lastNoted: Pair<Int, Utterance>? = null

    /** 正在读的这句是什么时候开始读的（[clock]）。 */
    private var sentenceSince = 0L

    /** 记上了轻响的那一声，朗读不停。测试换成假的（[resetForTest] 换回来）。 */
    internal var chime: () -> Unit = NoteChime::play

    private var content: BookContent? = null
    private var queue: List<Utterance> = emptyList()
    private var index = 0
    /** 本章正在后台分句：分好之前不读、不跳句；分好了在读就接着读。 */
    private var loading = false
    @Volatile
    private var loadGeneration = 0L
    private val loader = CoroutineScope(SupervisorJob())
    private var pendingStart: (() -> Unit)? = null

    private val _systemVoices = MutableStateFlow<List<VoiceOption>?>(null)

    /** 系统语音里能选的中文声音；还没问过系统时为空（见 [loadSystemVoices]）。 */
    val systemVoices: StateFlow<List<VoiceOption>?> = _systemVoices.asStateFlow()

    /**
     * 把听到哪存成阅读进度：由打开听书的界面给出（按原文取锚点、写书架）。在这里存而不是在界面里存，
     * 是因为界面关了（从最近任务划掉、去看别的书）听书还在继续。每 5 秒最多存一次，暂停、停止时马上存。
     */
    private var persist: ((chapterIndex: Int, block: Int, char: Int) -> ReadingProgress?)? = null
    private val diskSaver = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    /** 测试换成当场做完的（[resetForTest] 换回来）。 */
    internal var saver = diskSaver
    private var lastSavedAt = 0L
    private val _saved = MutableSharedFlow<Pair<String, ReadingProgress>>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /**
     * 刚存下的听书进度（书、进度）：界面据此更新书架上的进度，不再另写一次。
     * 只发给正在听的：不重放旧的一次。以前是 StateFlow，新建的 ViewModel（旋转屏幕、下一个测试）一订阅就收到上次存的那个，
     * 把之后读过的进度、打开时间又盖回去。进度已经写进书架，新的 ViewModel 读书架就有。
     */
    val saved: SharedFlow<Pair<String, ReadingProgress>> = _saved.asSharedFlow()

    /**
     * 音频焦点：别的应用开始放音乐、来电时暂停；只是临时被占（导航播报、来电）的，结束后接着读。
     * 要不到焦点（正在通话之类）就不开始读，提示条上说一句（见 [FOCUS_DENIED]）。测试换成假的（[resetForTest] 换回来）。
     */
    internal var focus: AudioFocus = SystemAudioFocus
    private var pausedByFocus = false

    /** 要不到音频焦点时提示条上的话。 */
    internal const val FOCUS_DENIED = "别的应用正占着声音（比如正在通话），没法开始读；稍后再点播放"

    /** 要音频焦点：给了返回真。不接受“晚点给”（见 [SystemAudioFocus]），没给就是没给。 */
    private fun requestFocus(): Boolean {
        val context = appContext ?: return true
        return focus.request(context) { change -> onFocusChange(change) } == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonFocus() {
        appContext?.let { focus.abandon(it) }
        pausedByFocus = false
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> if (_state.value?.playing == true) {
                pause()
                pausedByFocus = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (_state.value?.playing == true) {
                pause()
                pausedByFocus = true
            }
            AudioManager.AUDIOFOCUS_GAIN -> if (pausedByFocus) {
                pausedByFocus = false
                resume()
            }
        }
    }

    /** 每次重新排队或中断朗读都换代；旧引擎即使继续回调，也不能改变新位置。 */
    private var utteranceGeneration = 0L

    /** 从某本书的某个位置开始读；已在读的话先停下。[ai] 为空用系统语音，[voice] 是系统语音选的声音。 */
    fun start(
        context: Context,
        bookId: String,
        bookTitle: String,
        content: BookContent,
        chapterIndex: Int,
        block: Int,
        char: Int,
        rate: Float,
        voice: String? = null,
        ai: AiVoice? = null,
        saveProgress: ((chapterIndex: Int, block: Int, char: Int) -> ReadingProgress?)? = null,
        startPaused: Boolean = false,
        /** 听稿：“记一处”交给它；平时听书为空。 */
        notes: ListeningNotes? = null,
    ) {
        invalidateUtterances()
        pendingStart = null
        engine?.stop()
        // 换书前把上一本听到的地方存下。
        persistNow(force = true)
        persist = saveProgress
        // 同一本接着听（换了地方、换了声音重新开始），记了几处接着数。
        val before = _state.value?.takeIf { it.bookId == bookId && it.review }
        this.notes = notes
        appContext = context.applicationContext
        this.content = content
        val next = useEngine(context, ai)
        next.setRate(rate)
        val previous = _state.value
        val previousTimer = previous?.takeIf { it.bookId == bookId }?.timer ?: SleepTimer.Off
        // 定时关闭只对同一本书接着算；换了书，旧的定时也要真的取消，不能只是界面上不显示。
        if (previousTimer !is SleepTimer.At) main.removeCallbacks(sleepRunnable)
        // 要不到音频焦点就不读：停在起点，提示条上说为什么，等人再点播放。
        val playing = !startPaused && requestFocus()
        _state.value = ReadAloudState(
            bookId, bookTitle, chapterIndex, content.chapters[chapterIndex].title, null, playing, rate, previousTimer,
            error = if (!startPaused && !playing) FOCUS_DENIED else null,
            voices = voicesFor(next, previous),
            voice = if (next.label != null) next.voice else voice,
            aiLabel = next.label,
            offline = next.offline,
            review = notes != null,
            noted = before?.noted ?: 0,
        )
        loadChapter(chapterIndex, block, char)
        // 还在后台分句：先把系统语音准备上，分好句就能马上读。
        if (playing && loading) ensureEngine {}
        ContextCompat.startForegroundService(context, Intent(context, ReadAloudService::class.java))
    }

    /** 换成 [ai] 对应的引擎（为空是系统语音）；换下来的 AI、离线引擎放掉。 */
    private fun useEngine(context: Context, ai: AiVoice?): SpeechEngine {
        val old = engine
        val next = if (ai == null) system ?: engines.system(context, listener).also { system = it } else engines.voice(context, ai, listener)
        if (old != null && old !== system && old !== next) old.release()
        engine = next
        return next
    }

    /** 状态里列的声音：AI、离线语音列它的；系统语音沿用上次列出的，没有就等引擎准备好再列。 */
    private fun voicesFor(next: SpeechEngine, previous: ReadAloudState?): List<VoiceOption> = when {
        next.label != null -> next.voices
        previous != null && previous.aiLabel == null && previous.voices.isNotEmpty() -> previous.voices
        // 从 AI 或离线语音切回来、或停过一次：系统引擎早已就绪，不会再回调初始化，这里重新列一遍声音。
        next.ready -> next.voices
        else -> emptyList()
    }

    /**
     * 正在听的时候换声音来源（听书声音页、听书面板里换了系统 / 离线 / AI）：从当前这句接着读，进度、定时照旧。
     * [systemVoice] 是换成系统语音时用的声音。
     */
    fun switchEngine(ai: AiVoice?, systemVoice: String?) {
        val s = _state.value ?: return
        val context = appContext ?: return
        invalidateUtterances()
        pendingStart = null
        engine?.stop()
        val next = useEngine(context, ai)
        next.setRate(s.rate)
        _state.value = s.copy(
            voices = voicesFor(next, s.takeIf { it.aiLabel == null }),
            voice = if (next.label != null) next.voice else systemVoice,
            aiLabel = next.label,
            offline = next.offline,
            error = null,
        )
        if (s.playing) play()
    }

    /** 准备好引擎就从当前这句读起。 */
    private fun play() {
        ensureEngine {
            val current = _state.value ?: return@ensureEngine
            engine?.setRate(current.rate)
            engine?.setVoice(current.voice)
            speakFrom(index)
        }
    }

    fun pause() {
        invalidateUtterances()
        pendingStart = null
        _state.update { it?.copy(playing = false) }
        engine?.stop()
        persistNow(force = true)
    }

    /** 存下听到的位置（见 [persist]）。 */
    private fun persistNow(force: Boolean) {
        val s = _state.value ?: return
        val u = s.current ?: return
        val save = persist ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        if (!force && now - lastSavedAt < 5_000) return
        lastSavedAt = now
        saver.launch {
            val progress = runCatching { save(s.chapterIndex, u.block, u.start) }.getOrNull() ?: return@launch
            _saved.emit(s.bookId to progress)
        }
    }

    /**
     * 等已经排上的存进度都写完（[stop]、暂停时存的那一次也在内）：调用方接着要读、要改这本书的进度。
     * 在主线程上调用时，也等界面收到这几次（[saved]）：写得太快、这里一步没停的话，旧的位置会在换好以后才送到，把新的盖回去。
     */
    suspend fun flushSaves() {
        saver.launch { }.join()
        yield()
    }

    fun resume() {
        val s = _state.value ?: return
        pausedByFocus = false
        if (!requestFocus()) {
            pause()
            _state.update { it?.copy(error = FOCUS_DENIED) }
            return
        }
        invalidateUtterances()
        _state.value = s.copy(playing = true, error = null)
        play()
    }

    fun toggle() {
        if (_state.value?.playing == true) pause() else resume()
    }

    fun stop() {
        persistNow(force = true)
        persist = null
        notes = null
        lastNoted = null
        abandonFocus()
        invalidateUtterances()
        pendingStart = null
        main.removeCallbacks(sleepRunnable)
        loadGeneration++
        loading = false
        val e = engine
        engine = null
        e?.stop()
        if (e != null && e !== system) e.release()
        _state.value = null
        content = null
        queue = emptyList()
        appContext?.let { it.stopService(Intent(it, ReadAloudService::class.java)) }
    }

    /** 调语速：AI、离线语音马上变；系统语音从当前这句重新读起才会生效。 */
    fun setRate(rate: Float) {
        val s = _state.value ?: return
        _state.value = s.copy(rate = rate)
        val e = engine ?: return
        e.setRate(rate)
        if (e.liveRate) return
        if (s.playing) {
            invalidateUtterances()
            e.stop()
            speakFrom(index)
        }
    }

    /** 换语音：从当前这句重新读起。 */
    fun setVoice(name: String?) {
        val s = _state.value ?: return
        _state.value = s.copy(voice = name)
        val e = engine ?: return
        invalidateUtterances()
        e.setVoice(name)
        if (s.playing) {
            e.stop()
            speakFrom(index)
        }
    }

    /**
     * 听稿时记一处：正在读的这句。句子刚开头（[NOTE_GRACE_MS] 之内）就按的，多半是说刚读完的那句，算上一句的。
     * 记上了轻响一声，朗读不停；同一句连着按不重复记。不在听稿、本章还没分好句时不动。
     */
    fun note() {
        val s = _state.value ?: return
        val to = notes ?: return
        if (loading) return
        val i = if (s.playing && index > 0 && clock() - sentenceSince < NOTE_GRACE_MS) index - 1 else index
        val sentence = queue.getOrNull(i)?.takeIf { it.text.isNotBlank() } ?: return
        chime()
        val at = s.chapterIndex to sentence
        if (s.lastNoted != null && lastNoted == at) return
        lastNoted = at
        to.note(s.chapterIndex, sentence)
        _state.value = s.copy(noted = s.noted + 1, lastNoted = sentence.text)
    }

    /** 撤销刚记的那一处。 */
    fun undoNote() {
        val s = _state.value ?: return
        if (s.lastNoted == null) return
        lastNoted = null
        notes?.undo()
        _state.value = s.copy(noted = (s.noted - 1).coerceAtLeast(0), lastNoted = null)
    }

    /** 句子开头这么久以内按“记一处”，算上一句的。 */
    internal const val NOTE_GRACE_MS = 1_200L

    /** 等一章从网上取来时，隔多久看一眼。 */
    private const val PENDING_CHECK_MS = 300L

    /**
     * 审稿改了一句：正在听的这本换成 [next]（只有第 [chapterIndex] 章变了）。正读着这一章就重新分句，从眼下这一句接着读。
     */
    fun chapterReplaced(bookId: String, next: BookContent, chapterIndex: Int, persist: ((Int, Int, Int) -> ReadingProgress?)?) {
        val s = _state.value?.takeIf { it.bookId == bookId } ?: return
        content = next
        this.persist = persist ?: this.persist
        if (s.chapterIndex != chapterIndex) return
        val at = s.current
        invalidateUtterances()
        engine?.stop()
        lastNoted = null
        val blocks = next.chapters.getOrNull(chapterIndex)?.blocks.orEmpty()
        val block = (at?.block ?: 0).coerceIn(0, blocks.lastIndex.coerceAtLeast(0))
        // 整章重新分句，停在眼下这一句：前面的还能按“上一句”回去听。
        loadChapter(chapterIndex, block, at?.start ?: 0, whole = true)
    }

    /** 上一句、下一句（下一句读到章末就接下一章）。本章还在分句时不动。 */
    fun previousSentence() = jump(index - 1)

    fun nextSentence() = jump(index + 1)

    private fun jump(to: Int) {
        val s = _state.value ?: return
        if (loading) return
        invalidateUtterances()
        if (to >= queue.size) {
            engine?.stop()
            nextChapter()
            return
        }
        index = to.coerceAtLeast(0)
        _state.value = s.copy(current = queue.getOrNull(index), sentence = index)
        if (s.playing) speakFrom(index)
    }

    /**
     * 定时关闭用的钟（毫秒）：含深睡的开机时长。截止时刻、倒计时都按它算；测试换成假的（[resetForTest] 换回来）。
     * 不用 Handler 的 postDelayed 直接等到点：它按不含深睡的开机时长走，锁屏深睡后会比显示的晚停。
     */
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    fun setTimer(minutes: Int?) {
        main.removeCallbacks(sleepRunnable)
        val timer = when (minutes) {
            null -> SleepTimer.Off
            0 -> SleepTimer.EndOfChapter
            else -> SleepTimer.At(clock() + minutes * 60_000L, minutes)
        }
        _state.update { it?.copy(timer = timer) }
        checkSleep()
    }

    /** 定时还剩几分钟（向上取整，至少 1）：界面显示用，和到点判断按同一个钟。 */
    fun minutesLeft(timer: SleepTimer.At): Long {
        val left = (timer.endsAt - clock()).coerceAtLeast(0)
        return (left / 60_000 + if (left % 60_000 > 0) 1 else 0).coerceAtLeast(1)
    }

    /** 到点就停；没到隔一会儿（最多 [SLEEP_CHECK_MS]）再看：深睡醒来已过截止时刻的，下一次检查就停。 */
    private fun checkSleep() {
        val timer = _state.value?.timer as? SleepTimer.At ?: return
        val left = timer.endsAt - clock()
        if (left <= 0) stop() else main.postDelayed(sleepRunnable, left.coerceAtMost(SLEEP_CHECK_MS))
    }

    private val sleepRunnable = Runnable { checkSleep() }

    /** 定时关闭隔多久看一次钟。 */
    internal const val SLEEP_CHECK_MS = 30_000L

    /** 系统语音里能选哪些声音（听书声音页要列）：没准备过就准备一次，好了写进 [systemVoices]。 */
    fun loadSystemVoices(context: Context) {
        val e = system ?: engines.system(context.applicationContext, listener).also { system = it }
        if (e.ready) {
            _systemVoices.value = e.voices
            return
        }
        e.prepare { result -> _systemVoices.value = (result as? SpeechReady.Ok)?.voices.orEmpty() }
    }

    /**
     * 在后台把一章分成句子，分好回到主线程换上。开始时先把位置放成起点处的一个空句（见 [ReadAloudState.current]）。
     * 分好前又换了章、停了、换了书，这次的结果不要。
     */
    private fun loadChapter(chapterIndex: Int, block: Int, char: Int, whole: Boolean = false) {
        val chapter = content?.chapters?.getOrNull(chapterIndex) ?: return
        val generation = ++loadGeneration
        loading = true
        queue = emptyList()
        index = 0
        _state.update {
            it?.copy(chapterIndex = chapterIndex, chapterTitle = chapter.title, current = Utterance(block.coerceAtLeast(0), char.coerceAtLeast(0), char.coerceAtLeast(0), ""), sentence = 0, sentences = 0)
        }
        val split = splitter
        val on = splitOn ?: appContext?.let { AppContainer.of(it).dispatchers.io } ?: Dispatchers.Default
        loader.launch(on) {
            // 边看边取的书听到了还没取来的一章：等它来，不念那句说明，也不跳过去。
            while (chapter.pending && generation == loadGeneration) delay(PENDING_CHECK_MS)
            val sentences = runCatching { if (whole) split(chapter.blocks, 0, 0) else split(chapter.blocks, block, char) }.getOrDefault(emptyList())
            val at = if (!whole) 0 else sentences.indexOfFirst { it.block > block || it.block == block && it.end > char }.let { if (it < 0) sentences.lastIndex.coerceAtLeast(0) else it }
            onMain { if (generation == loadGeneration) loaded(sentences, at) }
        }
    }

    private fun loaded(sentences: List<Utterance>, at: Int) {
        loading = false
        queue = sentences
        index = at
        sentenceSince = clock()
        _state.update { it?.copy(current = queue.getOrNull(at), sentence = at, sentences = queue.size) }
        if (_state.value?.playing == true) play()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    /** 把本章从第 [from] 句起全部交给引擎。 */
    private fun speakFrom(from: Int) {
        invalidateUtterances()
        if (loading) return
        val e = engine ?: return
        if (!e.ready) return
        val s = _state.value ?: return
        if (!s.playing) return
        if (from >= queue.size) {
            nextChapter()
            return
        }
        e.speak((from until queue.size).map { SpeechItem(activeUtteranceId(it), queue[it].text) })
    }

    private fun nextChapter() {
        val s = _state.value ?: return
        val book = content ?: return
        if (s.timer == SleepTimer.EndOfChapter || s.chapterIndex >= book.chapters.lastIndex) {
            stop()
            return
        }
        loadChapter(s.chapterIndex + 1, 0, 0)
    }

    /** 语音引擎回调（在引擎的线程上）：切回主线程处理。也供测试直接调用。 */
    internal fun onUtteranceStart(id: String) = main.post {
        val (generation, chapter, i) = parseId(id) ?: return@post
        val s = _state.value ?: return@post
        if (generation != utteranceGeneration || chapter != s.chapterIndex || !s.playing || i !in queue.indices || i < index) return@post
        index = i
        sentenceSince = clock()
        _state.value = s.copy(current = queue.getOrNull(i), sentence = i, sentences = queue.size)
        persistNow(force = false)
    }

    internal fun onUtteranceDone(id: String) = main.post {
        val (generation, chapter, i) = parseId(id) ?: return@post
        val s = _state.value ?: return@post
        if (generation != utteranceGeneration || chapter != s.chapterIndex || !s.playing || i != index || i !in queue.indices) return@post
        if (i == queue.lastIndex) nextChapter() else index = i + 1
    }

    /** 朗读失败时停在出错的句子，避免把失败回调当成“读完”而跳到下一章。 */
    internal fun onUtteranceError(id: String, message: String? = null) = main.post {
        val (generation, chapter, i) = parseId(id) ?: return@post
        val s = _state.value ?: return@post
        if (generation != utteranceGeneration || chapter != s.chapterIndex || !s.playing || i != index || i !in queue.indices) return@post
        invalidateUtterances()
        engine?.stop()
        _state.value = s.copy(
            current = queue[i], sentence = i, playing = false,
            error = message ?: "语音引擎朗读失败，请切换语音或检查系统语音设置后继续",
        )
    }

    /** 测试之间清掉进程级的状态。 */
    internal fun resetForTest() {
        persist = null
        notes = null
        lastNoted = null
        sentenceSince = 0
        chime = NoteChime::play
        invalidateUtterances()
        engine?.let { if (it !== system) it.release() }
        engine = null
        main.removeCallbacksAndMessages(null)
        system?.release()
        system = null
        _systemVoices.value = null
        pendingStart = null
        loadGeneration++
        loading = false
        content = null
        queue = emptyList()
        index = 0
        engines = SpeechEngines.Default
        focus = SystemAudioFocus
        saver = diskSaver
        pausedByFocus = false
        clock = SystemClock::elapsedRealtime
        splitOn = null
        splitter = { blocks, block, char -> Sentences.split(blocks, block, char) }
        _state.value = null
    }

    private data class UtteranceId(val generation: Long, val chapter: Int, val sentence: Int)

    private fun invalidateUtterances() {
        utteranceGeneration++
    }

    /** 同一章节重复朗读也有不同的身份，供回调判断是否属于当前队列。 */
    internal fun activeUtteranceId(sentence: Int): String =
        "$utteranceGeneration:${_state.value?.chapterIndex}:$sentence"

    private fun parseId(id: String): UtteranceId? {
        val parts = id.split(':')
        if (parts.size != 3) return null
        val generation = parts[0].toLongOrNull() ?: return null
        val chapter = parts[1].toIntOrNull() ?: return null
        val sentence = parts[2].toIntOrNull() ?: return null
        return UtteranceId(generation, chapter, sentence)
    }

    /** 引擎准备好就做 [then]；没准备好先准备（系统语音），好了再做。只认现在用的引擎：换下来的系统语音晚到的回调不算。 */
    private fun ensureEngine(then: () -> Unit) {
        val e = engine ?: return
        if (e.ready) {
            pendingStart = null
            then()
            return
        }
        pendingStart = then
        e.prepare { result -> engineReady(e, result) }
    }

    private fun engineReady(e: SpeechEngine, result: SpeechReady) {
        if (e === system && result is SpeechReady.Ok) _systemVoices.value = result.voices
        if (e !== engine) return
        when (result) {
            is SpeechReady.Failed -> {
                pendingStart = null
                _state.update { it?.copy(playing = false, error = result.message) }
            }
            is SpeechReady.Ok -> {
                result.warning?.let { w -> _state.update { it?.copy(error = w) } }
                _state.update { it?.copy(voices = result.voices) }
                val start = pendingStart
                pendingStart = null
                if (_state.value?.playing == true) start?.invoke()
            }
        }
    }
}
