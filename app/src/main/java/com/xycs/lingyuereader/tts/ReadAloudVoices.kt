package com.xycs.lingyuereader.tts

import com.xycs.lingyuereader.ai.AiConfig

/**
 * 听书用哪种声音、能选哪些。设置键照旧，没有单独的“引擎”键：离线语音开着（`offline_voice` 的 enabled）且选的模型装好了是离线；
 * 否则 AI 服务开着、AI 朗读开着（`speech.enabled`）且填全了是 AI；否则系统语音。
 */
object ReadAloudVoices {
    fun engine(offline: OfflineVoiceConfig, installed: Set<String>, ai: AiConfig): ReadAloudEngine = when {
        offline.enabled && offline.current.id in installed -> ReadAloudEngine.OFFLINE
        ai.speechReady -> ReadAloudEngine.ONLINE
        else -> ReadAloudEngine.SYSTEM
    }

    /** 能选的：系统语音总在；离线语音要选的模型装好了；AI 语音要 AI 服务开着、AI 朗读填全了。 */
    fun choices(offline: OfflineVoiceConfig, installed: Set<String>, ai: AiConfig): List<Pair<ReadAloudEngine, String>> = buildList {
        add(ReadAloudEngine.SYSTEM to "系统语音")
        offline.current.takeIf { it.id in installed }?.let { add(ReadAloudEngine.OFFLINE to "离线语音 · ${it.label}") }
        if (ai.enabled && ai.speech.complete) add(ReadAloudEngine.ONLINE to "AI 语音 · ${ai.speech.label}")
    }

    /** “我的”页、听书面板上“听书声音”右边的灰字。 */
    fun summary(engine: ReadAloudEngine, offline: OfflineVoiceConfig, ai: AiConfig): String = when (engine) {
        ReadAloudEngine.SYSTEM -> "系统语音"
        ReadAloudEngine.OFFLINE -> offline.current.label
        ReadAloudEngine.ONLINE -> ai.speech.label
    }

    /** 讲书面板上写的“用什么声音读”：和讲书真正用的一样。 */
    fun talkLabel(offline: OfflineVoiceConfig, installed: Set<String>, ai: AiConfig): String = when (engine(offline, installed, ai)) {
        ReadAloudEngine.OFFLINE -> "离线语音 · ${offline.current.label}"
        ReadAloudEngine.ONLINE -> "AI 语音 · ${ai.speech.label}"
        ReadAloudEngine.SYSTEM -> "系统语音（在“我的 → 听书声音”里可以换）"
    }
}
