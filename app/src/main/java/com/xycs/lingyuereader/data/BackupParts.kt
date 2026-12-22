package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.SpeechPresets
import com.xycs.lingyuereader.tts.OfflineModels
import com.xycs.lingyuereader.tts.OfflineVoiceConfig
import org.json.JSONObject
import java.io.File

/** 一份 JSON 就装得下的部件，放在包里的 `data/<file>`：生词本、阅读统计、写作、听书声音。 */
internal class JsonPart(
    private val file: String,
    override val label: String,
    /** 要打包的内容和没放进去的说明；没有数据时内容为空，读不出或解析不过（恢复时会被拒）时抛出。 */
    private val read: () -> Pair<ByteArray?, List<String>>,
    private val validate: (String) -> Unit,
    /** 和本机的合并、写盘；要么全成、要么抛出并保持原样。 */
    private val apply: (String, RestoreReport) -> Unit,
) : BackupPart {
    override fun pack(large: Boolean): PackedPart {
        val (bytes, leftOut) = try {
            read()
        } catch (_: Exception) {
            // 坏了的不打进包，书和其余数据照常备份。
            null to listOf("${label}读不出，没有放进备份（原文件已保留）")
        }
        return PackedPart(head = listOfNotNull(bytes?.let { PackedFile("data/$file", it) }), leftOut = leftOut)
    }

    override fun restoring(dir: File): PartRestore = object : PartRestore {
        private val packed = File(dir, "data/$file")
        private var tooLarge = false

        override fun limit(name: String): Long? = if (name == "data/$file") BackupService.MAX_JSON_BYTES else null

        override fun oversized(name: String) {
            tooLarge = true
        }

        override fun check() {
            require(!tooLarge) { "超过大小上限" }
            if (packed.isFile) validate(packed.readText())
        }

        override fun install(report: RestoreReport) {
            if (packed.isFile) apply(packed.readText(), report)
        }
    }
}

private fun checked(bytes: ByteArray?, validate: (String) -> Unit): Pair<ByteArray?, List<String>> {
    bytes?.let { validate(it.toString(Charsets.UTF_8)) }
    return bytes to emptyList()
}

internal fun vocabularyPart(vocabulary: Vocabulary) =
    JsonPart("vocabulary.json", "生词本", { checked(vocabulary.raw(), vocabulary::validateBackup) }, vocabulary::validateBackup) { json, _ -> vocabulary.merge(json) }

/** 对所有书生效的净化规则；每本书自己的跟着书走。 */
internal fun globalRulesPart(rules: GlobalRules) =
    JsonPart(GlobalRules.FILE, "净化规则", { checked(rules.raw(), rules::validateBackup) }, rules::validateBackup) { json, _ -> rules.merge(json) }

internal fun statsPart(stats: ReadingStats) =
    JsonPart("stats.json", "阅读统计", { checked(stats.raw(), stats::validateBackup) }, stats::validateBackup) { json, _ -> stats.merge(json) }

/** 写作：读不出的文件单独跳过，不拖垮整份备份；跳过的每一项都说清是哪部作品的哪个文件。[restore] 先整份校验、再动本机的作品。 */
internal fun writingPart(read: () -> WritingBackup?, validate: (String) -> Unit, restore: (String) -> WritingRestore) = JsonPart(
    "writing.json", "写作",
    read = { read()?.let { r -> r.bytes to r.skipped.map { it.label } } ?: (null to emptyList()) },
    validate = validate,
) { json, report ->
    val restored = restore(json)
    // 本机较新或读不出的作品整部没有恢复：说出来，不然作者以为写作也恢复了。
    restored.skipped.take(5).forEach { report.failed += "写作 ${it.label}" }
    if (restored.skipped.size > 5) report.failed += "写作另有 ${restored.skipped.size - 5} 部没有恢复"
}

/**
 * 听书声音：离线语音开没开、用哪个模型、各选哪个声音；AI 朗读选的服务商、模型、声音和朗读风格。
 * 语速、系统语音选的声音在设置里，早就跟着备份走。
 *
 * 密钥不进备份。接口地址只在它是预设的、或在局域网里时才带：自己填的外网地址里可能写着密钥。
 * 下载的语音模型也不带。这几样恢复后要读者自己补，写进结果的话里。
 */
internal fun voicePart(
    offline: () -> OfflineVoiceConfig,
    saveOffline: (OfflineVoiceConfig) -> Unit,
    installedModels: () -> Set<String>,
    ai: () -> AiConfig,
    saveAi: (AiConfig) -> Unit,
) = JsonPart(
    "voice.json", "听书声音",
    read = { VoiceBackup.encode(offline(), ai()).toString().toByteArray() to emptyList() },
    validate = { VoiceBackup.offline(it); VoiceBackup.speech(it, AiConfig()) },
) { json, report ->
    val voice = VoiceBackup.offline(json)
    val config = VoiceBackup.speech(json, ai())
    saveOffline(voice)
    saveAi(config)
    if (voice.enabled && voice.current.id !in installedModels()) report.notes += "离线语音的模型不在备份里，要重新下载"
    if (config.speech.enabled && !config.speech.complete) {
        report.notes += if (config.speech.baseUrl.isBlank()) "AI 朗读的地址和密钥不在备份里，要重新填" else "AI 朗读的密钥不在备份里，要重新填"
    }
}

/** 听书声音在备份里的写法（`data/voice.json`）。 */
internal object VoiceBackup {
    private const val MAX_TEXT = 4_000

    fun encode(offline: OfflineVoiceConfig, ai: AiConfig): JSONObject {
        val speech = ai.speech
        return JSONObject().put("v", 1)
            .put("offline", JSONObject().put("enabled", offline.enabled).put("model", offline.model).put("voices", JSONObject(offline.voices)))
            .put("speech", JSONObject().put("enabled", speech.enabled).put("preset", speech.preset).put("model", speech.model)
                .put("voice", speech.voice).put("instructions", speech.instructions).apply {
                    if (safeAddress(speech.preset, speech.baseUrl)) put("baseUrl", speech.baseUrl)
                })
    }

    private fun safeAddress(preset: String, address: String): Boolean {
        val url = address.trim()
        if (url.isEmpty()) return false
        if (url == SpeechPresets.of(preset).baseUrl) return true
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
        return com.xycs.lingyuereader.ai.isLanHost(uri.host) && uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null
    }

    fun offline(json: String): OfflineVoiceConfig {
        val o = JSONObject(json).optJSONObject("offline") ?: return OfflineVoiceConfig()
        val voices = o.optJSONObject("voices") ?: JSONObject()
        return OfflineVoiceConfig(
            enabled = o.optBoolean("enabled", false),
            // 这一版不认识的模型按默认的来，不留一个选不中的。
            model = OfflineModels.of(o.optString("model"))?.id ?: OfflineModels.KOKORO.id,
            voices = voices.keys().asSequence().filter { OfflineModels.of(it) != null }.associateWith { voices.getString(it) },
        )
    }

    /** 换成备份里选的服务商、模型、声音；密钥和 AI 服务的总开关留本机的，AI 不会因为恢复备份自己打开。 */
    fun speech(json: String, local: AiConfig): AiConfig {
        val o = JSONObject(json).optJSONObject("speech") ?: return local
        val preset = SpeechPresets.ALL.firstOrNull { it.id == o.optString("preset") } ?: return local
        fun text(key: String, default: String) = o.optString(key, default).also { require(it.length <= MAX_TEXT) { "听书声音的设置过长" } }
        val packed = text("baseUrl", "")
        return local.copy(speech = local.speech.copy(
            enabled = o.optBoolean("enabled", false),
            preset = preset.id,
            baseUrl = when {
                packed.isNotBlank() -> packed
                local.speech.preset == preset.id -> local.speech.baseUrl
                else -> preset.baseUrl
            },
            model = text("model", preset.model),
            voice = text("voice", preset.voices.firstOrNull()?.first.orEmpty()),
            instructions = text("instructions", ""),
        ))
    }
}

/** 恢复大文件时一类部件（字体、词典）的总量：解过的都算上，超出的不再解。每个条目只问一次。 */
internal class LargeFileQuota(private val dir: File, private val single: Long, private val total: Long) {
    private var used = 0L
    private var last: File? = null

    fun next(name: String): Long {
        used += last?.length() ?: 0L
        last = File(dir, name)
        return minOf(single, total - used).coerceAtLeast(0L)
    }
}
