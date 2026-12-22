package com.xycs.lingyuereader.tts

import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.SpeechConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** 听书用哪种声音、能选哪些：和开始听书时选引擎的规则一样，设置键照旧。 */
class ReadAloudVoicesTest {
    private val kokoro = OfflineModels.KOKORO
    private val speech = SpeechConfig(enabled = true).let { it.withKey("sk-test") }
    private val aiOn = AiConfig(enabled = true, speech = speech)

    @Test
    fun offlineWinsOnlyWhenItsModelIsInstalledThenAiThenSystem() {
        val offlineOn = OfflineVoiceConfig(enabled = true, model = kokoro.id)
        assertEquals(ReadAloudEngine.OFFLINE, ReadAloudVoices.engine(offlineOn, setOf(kokoro.id), aiOn))
        // 开着离线语音、模型没装（删了）：退到 AI，再退到系统。
        assertEquals(ReadAloudEngine.ONLINE, ReadAloudVoices.engine(offlineOn, emptySet(), aiOn))
        assertEquals(ReadAloudEngine.SYSTEM, ReadAloudVoices.engine(offlineOn, emptySet(), AiConfig()))
        // AI 朗读开着但 AI 服务关着、或没填密钥：系统语音。
        assertEquals(ReadAloudEngine.SYSTEM, ReadAloudVoices.engine(OfflineVoiceConfig(), emptySet(), aiOn.copy(enabled = false)))
        assertEquals(ReadAloudEngine.SYSTEM, ReadAloudVoices.engine(OfflineVoiceConfig(), emptySet(), aiOn.copy(speech = SpeechConfig(enabled = true))))
    }

    @Test
    fun choicesListOnlyWhatCanBeUsed() {
        assertEquals(listOf(ReadAloudEngine.SYSTEM), ReadAloudVoices.choices(OfflineVoiceConfig(), emptySet(), AiConfig()).map { it.first })
        val all = ReadAloudVoices.choices(OfflineVoiceConfig(model = kokoro.id), setOf(kokoro.id), aiOn.copy(speech = speech.copy(enabled = false)))
        assertEquals(
            listOf("系统语音", "离线语音 · ${kokoro.label}", "AI 语音 · ${speech.label}"),
            all.map { it.second },
        )
    }

    @Test
    fun theTalkSheetNamesTheVoiceTalkReallyUses() {
        // 以前只看 AI 朗读填没填全：关着 AI 朗读、开着离线语音时也写“AI 语音”。
        val offlineOn = OfflineVoiceConfig(enabled = true, model = kokoro.id)
        assertEquals("离线语音 · ${kokoro.label}", ReadAloudVoices.talkLabel(offlineOn, setOf(kokoro.id), aiOn))
        assertEquals("AI 语音 · ${speech.label}", ReadAloudVoices.talkLabel(OfflineVoiceConfig(), emptySet(), aiOn))
        assertEquals(true, ReadAloudVoices.talkLabel(OfflineVoiceConfig(), emptySet(), aiOn.copy(speech = speech.copy(enabled = false))).startsWith("系统语音"))
    }
}
