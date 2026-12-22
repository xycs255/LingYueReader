package com.xycs.lingyuereader

import android.app.Application
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AiPrompts
import com.xycs.lingyuereader.ai.AiTalk
import com.xycs.lingyuereader.ai.AnswerLength
import com.xycs.lingyuereader.ai.ReadPos
import com.xycs.lingyuereader.ai.Talk
import com.xycs.lingyuereader.ai.TalkScope
import com.xycs.lingyuereader.ai.TalkStyle
import com.xycs.lingyuereader.ai.chapterExcerpt
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.tts.AiVoice
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.tts.TalkPlayer
import com.xycs.lingyuereader.tts.VoiceOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 讲书：讲哪部分、什么形式、稿子（没生成时为空）、生成中、出错。 */
data class TalkState(
    val bookId: String? = null,
    val key: String = "",
    val talk: Talk? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** AI 讲书：把打开着的书（[opened]）的一章或读过的部分写成稿子，念出来。 */
class TalkModel(
    private val app: Application,
    private val coroutines: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: AppClock,
    private val library: Library,
    private val assistant: AiAssistant,
    private val ai: AiModel,
    private val voices: VoiceModel,
    private val opened: StateFlow<OpenBook?>,
) {
    private val _state = MutableStateFlow(TalkState())
    val state: StateFlow<TalkState> = _state.asStateFlow()
    private val _player = MutableStateFlow<TalkPlayer?>(null)
    val player: StateFlow<TalkPlayer?> = _player.asStateFlow()
    private var job: Job? = null

    /**
     * 打开讲书稿：存过的直接用，没有（或要重新生成）就让 AI 写。
     * [cachedOnly]：面板打开、换范围或形式时只看存过的，没有就等读者点“生成”，不自动发请求花钱。
     */
    fun open(chapterIndex: Int, block: Int, scope: TalkScope, style: TalkStyle, regenerate: Boolean = false, char: Int = Int.MAX_VALUE, cachedOnly: Boolean = false) {
        val book = opened.value ?: return
        val chapter = book.content.chapters.getOrNull(chapterIndex) ?: return
        val aiBook = book.forAi()
        // A saved “read so far” script must never be replayed at an earlier position.
        val key = AiTalk.key(scope, style, chapterIndex, chapter.title) +
            if (scope == TalkScope.READ) "-$block-$char" else ""
        if (!regenerate && _state.value.key == key && _state.value.bookId == book.entry.id && (_state.value.talk != null || _state.value.loading)) return
        job?.cancel()
        stop()
        // 只看存过的时不显示“正在写”：读者没点生成。
        _state.value = TalkState(book.entry.id, key, loading = !cachedOnly)
        job = coroutines.launch {
            // 停下以后迟到的结果、错误不写回来（同 [StudyModel]）。
            fun mine(change: (TalkState) -> TalkState) { if (isActive) _state.update(change) }
            val file = library.bookFile(book.entry.id, AiTalk.FILE)
            try {
                val cached = if (regenerate) null else withContext(io) { AiTalk.read(file)[key] }
                if (cached == null && cachedOnly) return@launch
                var saveError: String? = null
                val talk = cached ?: run {
                    val text = withContext(io) {
                        if (scope == TalkScope.CHAPTER) chapterExcerpt(chapter, AiTalk.LIMIT)
                        else AiPrompts.recentText(book.content, ReadPos(chapterIndex, block, char), AiTalk.LIMIT)
                    }
                    if (text.isBlank()) throw AiException("还没读到正文")
                    val answer = assistant.complete(aiBook, AiTalk.prompt(style, scope, chapter.title, text), AnswerLength.LONG)
                    val parsed = AiTalk.parse(answer, style)?.copy(at = clock.now()) ?: throw AiException("AI 没有按格式写稿，请重试")
                    // 存不下也先给读者听（已经花了钱），只说一声下次要重新生成。
                    withContext(NonCancellable + io) { runCatching { AiTalk.write(file, AiTalk.load(file) + (key to parsed)) } }.onFailure { e ->
                        saveError = "讲书稿没能保存（${e.message ?: e.javaClass.simpleName}），下次打开要重新生成"
                    }
                    parsed
                }
                mine { it.copy(talk = talk, loading = false, error = saveError) }
                _player.value = TalkPlayer(app, talkVoices(style)).also { p -> p.load(talk.lines.map { it.speaker to it.text }) }
            } catch (e: CancellationException) {
                mine { it.copy(loading = false) }
                throw e
            } catch (e: Exception) {
                mine { it.copy(loading = false, error = (e as? AiException)?.message ?: "生成失败：${e.message}") }
            }
        }
    }

    /** 讲书用的声音：开了离线语音就用它，AI 朗读设好了就用服务商的（对谈时搭档换一个，尽量男女搭配），否则系统语音。 */
    private fun talkVoices(style: TalkStyle): TalkPlayer.Ai? {
        voices.offlineVoice()?.let { v ->
            return TalkPlayer.Ai(v, listOf(v.voice, partnerVoice(style, v.voice, v.voices.map { it.name to it.label })))
        }
        val c = ai.config.value
        // 听书声音里选了“系统语音”（关了 AI 朗读）时，讲书也不用付费的 AI 语音。
        if (!c.speechReady) return null
        val sp = c.speech
        val voice = AiVoice(sp.label, sp.voices.map { VoiceOption(it.first, it.second) }, sp.voice, fingerprint = { v -> sp.fingerprint(v) }, fetch = { v, text -> assistant.speech(text, v, sp) })
        return TalkPlayer.Ai(voice, listOf(sp.voice, partnerVoice(style, sp.voice, sp.voices)))
    }

    /** 对谈时搭档的声音：和主讲异性的第一个，没有就换一个，只有一个声音就同一个。 */
    private fun partnerVoice(style: TalkStyle, main: String, voices: List<Pair<String, String>>): String {
        if (style != TalkStyle.DUO) return main
        val female = "女" in voices.firstOrNull { it.first == main }?.second.orEmpty()
        val others = voices.filter { it.first != main }
        return (others.firstOrNull { if (female) "男" in it.second else "女" in it.second } ?: others.firstOrNull())?.first ?: main
    }

    /** 讲书开始播放：先停下听书，免得两个声音一起响。 */
    fun play(from: Int? = null) {
        val player = _player.value ?: return
        ReadAloud.state.value?.takeIf { it.playing }?.let { ReadAloud.pause() }
        if (from != null) player.play(from) else player.toggle()
    }

    fun stop() {
        _player.value?.release()
        _player.value = null
    }

    /** 不用了：放掉播放器。 */
    fun release() {
        _player.value?.release()
    }

    /** 这本书的正文变了：停下，稿子重读。 */
    fun contentChanged(id: String) {
        if (_state.value.bookId == id) reset()
    }

    /** 换了书，或书架整个换过了（从备份恢复）：写稿、播放都停下，稿子重读。 */
    fun reset() {
        job?.cancel()
        stop()
        _state.value = TalkState()
    }
}
