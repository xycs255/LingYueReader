package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.ModelPhase
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.tts.AiSpeaker
import com.xycs.lingyuereader.tts.AiVoice
import com.xycs.lingyuereader.tts.ListeningNotes
import com.xycs.lingyuereader.tts.OfflineEngine
import com.xycs.lingyuereader.tts.OfflineModel
import com.xycs.lingyuereader.tts.OfflineModelFiles
import com.xycs.lingyuereader.tts.OfflineModels
import com.xycs.lingyuereader.tts.OfflineVoiceConfig
import com.xycs.lingyuereader.tts.OfflineVoiceException
import com.xycs.lingyuereader.tts.OfflineVoiceStore
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.tts.ReadAloudEngine
import com.xycs.lingyuereader.tts.SpeechEngine
import com.xycs.lingyuereader.tts.SpeechItem
import com.xycs.lingyuereader.tts.SpeechListener
import com.xycs.lingyuereader.tts.SpeechReady
import com.xycs.lingyuereader.tts.VoiceOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 离线语音：设置、装好的模型、正在下载或导入的进度、出错说明。 */
data class OfflineVoiceState(
    val config: OfflineVoiceConfig = OfflineVoiceConfig(),
    val installed: Set<String> = emptySet(),
    /** 正在装的模型、阶段、已完成和总量。 */
    val task: OfflineTask? = null,
    val error: String? = null,
    /** 装好的模型各占多少空间（字节）。 */
    val sizes: Map<String, Long> = emptyMap(),
)

data class OfflineTask(val model: String?, val phase: ModelPhase, val done: Long = 0, val total: Long = 0) {
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** 听书：从打开着的书（[book]）开始听，用哪种声音（系统、离线模型、AI 朗读），离线模型的下载、导入、删除。 */
class VoiceModel(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val library: Library,
    private val registry: TaskRegistry,
    private val settings: SettingsModel,
    private val ai: AiModel,
    private val assistant: AiAssistant,
    private val store: OfflineVoiceStore,
    private val files: OfflineModelFiles,
    private val book: StateFlow<OpenBook?>,
    private val message: (String?) -> Unit,
) {
    /** 打开着的是自己作品的预览（听稿）时，“记一处”记到哪；由 [ReviewModel] 接上。 */
    var notes: (OpenBook) -> ListeningNotes? = { null }

    /** 审稿改了一句，正在听的这本跟着换（见 [ReadAloud.chapterReplaced]）。 */
    fun chapterReplaced(open: OpenBook, chapterIndex: Int) =
        ReadAloud.chapterReplaced(open.entry.id, open.content, chapterIndex, listeningSaver(open.entry.id, open.sourceContent))

    /** 从当前阅读位置开始听书：开了离线语音就用手机上的模型，设了 AI 朗读就用服务商的语音，否则系统语音。 */
    fun start(chapterIndex: Int, block: Int, char: Int, startPaused: Boolean = false) {
        val open = book.value ?: return
        ReadAloud.start(
            app, open.entry.id, open.entry.title, open.content,
            chapterIndex, block.coerceAtLeast(0), char, settings.reader.value.ttsRate,
            settings.reader.value.ttsVoice.ifEmpty { null },
            ai = offlineVoice() ?: aiVoice(),
            saveProgress = listeningSaver(open.entry.id, open.sourceContent),
            startPaused = startPaused,
            notes = notes(open),
        )
    }

    /** 听书存进度的方法：按原文取锚点，写进书架（在 ReadAloud 的后台线程里调用）。 */
    private fun listeningSaver(id: String, source: BookContent): (Int, Int, Int) -> ReadingProgress? {
        val lib = library
        return { chapterIndex, block, char ->
            source.chapters.getOrNull(chapterIndex)?.takeIf { it.blocks.getOrNull(block) != null }?.let { chapter ->
                ReadingProgress(chapterIndex, chapter.title, block + 1, 0, char, TextAnchors.capture(chapter, block, char)).also { lib.saveProgress(id, it) }
            }
        }
    }

    /** AI 朗读用的语音：AI 助手和 AI 朗读都开着、填全了才有。 */
    private fun aiVoice(): AiVoice? {
        val c = ai.config.value
        if (!c.speechReady) return null
        val sp = c.speech
        // 听书是全应用的单例，比 ViewModel 活得久：只带上合成要用的客户端，不要引用整个 ViewModel。
        val client = assistant.client
        return AiVoice(
            sp.label,
            sp.voices.map { VoiceOption(it.first, it.second) },
            sp.voice,
            fingerprint = { v -> sp.fingerprint(v) },
            // 按开始听书时的设置合成，和缓存键用的是同一份：中途改了设置，换引擎或重新开始听书后才生效。
            fetch = { v, text -> client.speech(sp, text, v) },
        )
    }

    /** 听书面板、听书声音页上的“声音”：按正在用的引擎记进各自的设置（系统、离线、AI），并让正在听的换过去。 */
    fun setVoice(name: String?) {
        val s = ReadAloud.state.value
        when {
            s?.offline == true -> if (name != null) setOfflineVoice(name)
            s?.aiLabel != null -> if (name != null) setAiVoice(name)
            else -> setSystemVoice(name)
        }
    }

    /** 系统语音选的声音（为空用引擎默认）：正在用系统语音听的，从当前这句换过去。 */
    fun setSystemVoice(name: String?) {
        settings.update { it.copy(ttsVoice = name.orEmpty()) }
        ReadAloud.state.value?.takeIf { it.aiLabel == null }?.let { ReadAloud.setVoice(name) }
    }

    /** 当前离线模型选的声音：正在用这个模型听的，从当前这句换过去。 */
    fun setOfflineVoice(name: String) {
        val c = _offline.value.config
        saveOfflineConfig(c.withVoice(name))
        ReadAloud.state.value?.takeIf { it.offline && it.aiLabel == c.current.label }?.let { ReadAloud.setVoice(name) }
    }

    /** AI 朗读选的声音：正在用 AI 语音听的，从当前这句换过去。 */
    fun setAiVoice(name: String) {
        ai.saveConfig(ai.config.value.let { it.copy(speech = it.speech.copy(voice = name)) })
        ReadAloud.state.value?.takeIf { it.aiLabel != null && !it.offline }?.let { ReadAloud.setVoice(name) }
    }

    /** 换听书用的声音（系统、离线、AI）：记进设置；正在听的从当前这句换过去，进度、定时照旧。 */
    fun setEngine(engine: ReadAloudEngine) {
        setOfflineEnabled(engine == ReadAloudEngine.OFFLINE)
        if (engine != ReadAloudEngine.OFFLINE) ai.saveConfig(ai.config.value.let { it.copy(speech = it.speech.copy(enabled = engine == ReadAloudEngine.ONLINE)) })
        if (ReadAloud.state.value == null) return
        ReadAloud.switchEngine(offlineVoice() ?: aiVoice(), settings.reader.value.ttsVoice.ifEmpty { null })
    }

    /** 设置页的“试听”：用当前的 AI 朗读设置读一句。 */
    private var preview: AiSpeaker? = null

    fun previewAi(onError: (String) -> Unit) {
        val sp = ai.config.value.speech
        val voice = AiVoice(sp.label, emptyList(), sp.voice, fingerprint = { v -> sp.fingerprint(v) }, fetch = { v, text -> assistant.speech(text, v, sp) })
        playPreview(voice, "你好，我是灵阅的 AI 朗读。晋太元中，武陵人捕鱼为业，缘溪行，忘路之远近。", onError)
    }

    /** 设置页的“试听”：用 [voice] 读一句，和听书走同一个播放器、同一份缓存。 */
    private fun playPreview(voice: AiVoice, text: String, onError: (String) -> Unit) {
        preview?.release()
        preview = AiSpeaker(
            File(app.cacheDir, voice.cacheName),
            fetch = { t, _ -> voice.fetch(voice.voice, t) },
            fingerprint = voice.fingerprint(voice.voice),
            onStart = {},
            onDone = {},
            onError = { _, message -> onError(message) },
        ).also { it.play(listOf("preview" to text)) }
    }

    fun setRate(rate: Float) {
        settings.update { it.copy(ttsRate = rate) }
        ReadAloud.setRate(rate)
    }

    private var sayer: SpeechEngine? = null

    /** 待改页的“再听这句”：用听书的声音和语速读一句；正听着书的先停下。 */
    fun say(text: String) {
        if (ReadAloud.state.value?.playing == true) ReadAloud.toggle()
        hush()
        val failed = { m: String? -> scope.launch { message(m ?: "这句没读出来") } }
        val listener = object : SpeechListener {
            override fun onStart(id: String) = Unit
            override fun onDone(id: String) = Unit
            override fun onError(id: String, message: String?) { failed(message) }
        }
        val voice = offlineVoice() ?: aiVoice()
        val engine = if (voice != null) ReadAloud.engines.voice(app, voice, listener) else ReadAloud.engines.system(app, listener)
        sayer = engine
        engine.setRate(settings.reader.value.ttsRate)
        engine.prepare { ready ->
            if (sayer !== engine) return@prepare
            if (ready is SpeechReady.Failed) {
                failed(ready.message)
                return@prepare
            }
            if (voice == null) engine.setVoice(settings.reader.value.ttsVoice.ifEmpty { null })
            engine.speak(listOf(SpeechItem("say", text)))
        }
    }

    /** 离开待改页：别接着念。 */
    fun hush() {
        sayer?.release()
        sayer = null
    }

    /** 不用了：放掉试听的播放器。 */
    fun release() {
        hush()
        preview?.release()
    }

    // ---------- 离线语音 ----------

    private val _offline = MutableStateFlow(OfflineVoiceState(config = store.load()))
    val offline: StateFlow<OfflineVoiceState> = _offline.asStateFlow()

    init {
        scope.launch { refreshOfflineModels() }
    }

    private suspend fun refreshOfflineModels() {
        val (ids, sizes) = withContext(io) {
            val ids = files.installedIds()
            ids to OfflineModels.ALL.filter { it.id in ids }.associate { it.id to files.sizeOnDisk(it) }
        }
        _offline.update { it.copy(installed = ids, sizes = sizes) }
    }

    fun saveOfflineConfig(c: OfflineVoiceConfig) {
        store.save(c)
        _offline.update { it.copy(config = c) }
    }

    /** 开关离线语音；开时关掉 AI 朗读（两样只能用一样，免得开关和实际用的对不上）。可以顺便换模型。 */
    fun setOfflineEnabled(on: Boolean, model: String = _offline.value.config.model) {
        saveOfflineConfig(_offline.value.config.copy(enabled = on, model = model))
        if (on && ai.config.value.speech.enabled) ai.saveConfig(ai.config.value.let { it.copy(speech = it.speech.copy(enabled = false)) })
    }

    /** 听书用的离线语音：开着、选的模型装好了才有。 */
    fun offlineVoice(): AiVoice? {
        val c = _offline.value.config
        if (!c.enabled) return null
        return installedOfflineVoice(c)
    }

    /** 选中的离线模型（装好了的话）对应的声音，不管开没开。 */
    private fun installedOfflineVoice(c: OfflineVoiceConfig): AiVoice? {
        val m = c.current
        if (m.id !in _offline.value.installed) return null
        val dir = files.dir(m)
        return AiVoice(
            m.label,
            m.voices,
            c.voice(m),
            fingerprint = { v -> "offline|${m.id}|$v" },
            fetch = { v, text -> OfflineEngine.synthesize(dir, m, v.toIntOrNull() ?: 0, text) },
            offline = true,
        )
    }

    /** 下载模型（读者点了才联网）；装好后选用它。 */
    fun downloadOfflineModel(m: OfflineModel) = runOfflineTask(m.id) {
        files.download(m) { phase, done, total ->
            val now = OfflineTask(m.id, phase, done, total)
            _offline.update { s -> s.copy(task = now) }
            progress(now.fraction)
        }
        m
    }

    /** 从读者选的 .tar.bz2 文件导入模型。 */
    fun importOfflineModel(uri: Uri) = runOfflineTask(null) {
        val resolver = app.contentResolver
        val size = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        files.import({ resolver.openInputStream(uri) ?: throw OfflineVoiceException("打不开这个文件") }, size) { phase, done, total ->
            val now = OfflineTask(null, phase, done, total)
            _offline.update { s -> s.copy(task = now) }
            progress(now.fraction)
        }
    }

    private fun runOfflineTask(model: String?, work: suspend TaskRegistry.Handle.() -> OfflineModel) {
        if (registry.blocker(TaskKind.VOICE_MODEL) != null) return
        _offline.update { it.copy(task = OfflineTask(model, ModelPhase.DOWNLOAD), error = null) }
        // 刚取消的任务可能还没停下（正在写文件）：新任务先等它停（见 [TaskKind.queuesAfterCancel]）；旧任务停下时不能把新任务的进度条清掉。
        registry.launch(scope, TaskKind.VOICE_MODEL, OfflineModels.ALL.firstOrNull { it.id == model }?.label.orEmpty()) {
            fun mine(change: (OfflineVoiceState) -> OfflineVoiceState) {
                if (current) _offline.update(change)
            }
            try {
                val m = work()
                refreshOfflineModels()
                // 刚装好的模型直接选上、开启。
                setOfflineEnabled(true, m.id)
                mine { it.copy(task = null) }
                message("「${m.label}」已装好")
            } catch (e: CancellationException) {
                mine { it.copy(task = null) }
                throw e
            } catch (e: Exception) {
                mine { it.copy(task = null, error = (e as? OfflineVoiceException)?.message ?: "出错了：${e.message}") }
            }
        }
    }

    /** 取消下载（下了的部分留着，下次接着下）或导入。 */
    fun cancelOfflineTask() {
        registry.cancel(TaskKind.VOICE_MODEL)
        _offline.update { it.copy(task = null) }
    }

    fun deleteOfflineModel(m: OfflineModel) {
        scope.launch {
            if (ReadAloud.state.value?.offline == true && _offline.value.config.model == m.id) ReadAloud.stop()
            OfflineEngine.release()
            withContext(io) { files.delete(m) }
            refreshOfflineModels()
            // 删的是正在用的模型：换成还装着的另一个；一个都不剩就关掉离线语音。
            val c = _offline.value.config
            if (c.model == m.id) {
                val other = OfflineModels.ALL.firstOrNull { it.id in _offline.value.installed }
                saveOfflineConfig(if (other != null) c.copy(model = other.id) else c.copy(enabled = false))
            }
        }
    }

    /** 离线语音设置页的“试听”。 */
    fun previewOffline(onError: (String) -> Unit) {
        val voice = installedOfflineVoice(_offline.value.config) ?: return
        playPreview(voice, "你好，我是灵阅的离线语音，不联网也能为你读书。晋太元中，武陵人捕鱼为业。", onError)
    }
}
