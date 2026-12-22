package com.xycs.lingyuereader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.SpeechConfig
import com.xycs.lingyuereader.ai.SpeechPresets
import com.xycs.lingyuereader.tts.OfflineModel
import com.xycs.lingyuereader.tts.OfflineModels
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.tts.ReadAloudEngine
import com.xycs.lingyuereader.tts.ReadAloudVoices
import com.xycs.lingyuereader.tts.VoiceOption
import com.xycs.lingyuereader.ui.glass.GlassDialog
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 我的 → 听书声音：听书、AI 讲书用什么声音，只在这一页设。
 * 用哪种（系统、离线、AI）、语速、系统语音的声音；离线语音模型的下载、导入、删除、声音、试听；AI 朗读的服务商、密钥、声音、试听。
 * 阅读页的听书面板只留播放控制、语速、定时和到这里的“听书声音 ›”。设置键都是原来的（见 [ReadAloudVoices]）。
 */
@Composable
fun ReadAloudVoiceScreen(vm: AppViewModel) {
    val offline by vm.voices.offline.collectAsStateWithLifecycle()
    val ai by vm.ai.config.collectAsStateWithLifecycle()
    val settings by vm.settings.reader.collectAsStateWithLifecycle()
    val systemVoices by ReadAloud.systemVoices.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val engine = ReadAloudVoices.engine(offline.config, offline.installed, ai)
    // 用系统语音时才列它的声音：要先绑定系统的文字转语音（几百毫秒）。
    LaunchedEffect(engine) { if (engine == ReadAloudEngine.SYSTEM) ReadAloud.loadSystemVoices(context) }
    var confirmDownload by remember { mutableStateOf<OfflineModel?>(null) }
    var removing by remember { mutableStateOf<OfflineModel?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm.voices::importOfflineModel) }

    SubPageScaffold(
        title = "听书声音",
        onBack = { vm.back() },
    ) { padding ->
        val c = LocalGroupedColors.current
        val mono = TextStyle(color = c.label, fontSize = TypeScale.Body, fontFamily = FontFamily.Monospace)
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                VoiceEngineSection(
                    choices = ReadAloudVoices.choices(offline.config, offline.installed, ai),
                    engine = engine,
                    aiLabel = ai.speech.label,
                    hint = when {
                        engine == ReadAloudEngine.SYSTEM && offline.installed.isEmpty() -> "离线语音在手机上用 AI 模型合成，比系统语音自然，不联网；在下面下载一个模型（约 150 MB）。"
                        !ai.enabled -> "要用服务商的 AI 语音，先在“我的 → AI 服务”里打开 AI 服务。"
                        !ai.speech.complete -> "要用服务商的 AI 语音，在下面“AI 朗读”里填好服务商和密钥。"
                        else -> null
                    },
                    onPick = vm.voices::setEngine,
                )
                RateSection(settings.ttsRate, vm.voices::setRate)
                if (engine == ReadAloudEngine.SYSTEM) SystemVoiceSection(systemVoices, settings.ttsVoice.ifEmpty { null }, vm.voices::setSystemVoice)
                OfflineSections(
                    vm,
                    offline,
                    using = engine == ReadAloudEngine.OFFLINE,
                    onDownload = { confirmDownload = it },
                    onRemove = { removing = it },
                    onImport = { picker.launch(arrayOf("*/*")) },
                )
                SpeechSection(ai, vm.ai::saveConfig, mono, vm)
            }
        }
        confirmDownload?.let { m ->
            GlassDialog(
                show = true,
                title = "下载「${m.label}」",
                summary = "要下载 ${m.sizeLabel}，装好后约占 ${m.installedMb} MB。建议连 Wi-Fi。下到一半中断的，下次接着下。",
                onDismissRequest = { confirmDownload = null },
            ) {
                DialogButtons(
                    onDismiss = { confirmDownload = null },
                    onConfirm = {
                        vm.voices.downloadOfflineModel(m)
                        confirmDownload = null
                    },
                    confirmText = "下载",
                )
            }
        }
        removing?.let { m ->
            GlassDialog(show = true, title = "删除模型", summary = "删除「${m.label}」？要用时可以再下载。", onDismissRequest = { removing = null }) {
                DialogButtons(
                    onDismiss = { removing = null },
                    onConfirm = {
                        vm.voices.deleteOfflineModel(m)
                        removing = null
                    },
                    confirmText = "删除",
                    destructive = true,
                )
            }
        }
    }
}

/** 用哪种声音：系统语音、离线语音（装了模型才有）、AI 语音（设好了才有），单选。组下面写选中的那种怎么样。 */
@Composable
internal fun VoiceEngineSection(
    choices: List<Pair<ReadAloudEngine, String>>,
    engine: ReadAloudEngine,
    aiLabel: String,
    hint: String?,
    onPick: (ReadAloudEngine) -> Unit,
) {
    GroupedSection(
        header = "用哪种声音",
        footer = listOfNotNull(
            when (engine) {
                ReadAloudEngine.OFFLINE -> "在手机上合成，不联网、不花钱。每句先合成再读，较慢的手机句与句之间可能停顿。"
                ReadAloudEngine.ONLINE -> "用「$aiLabel」合成语音，按服务商的价格计费；读过的句子缓存在本机，重听、往回跳不再花钱。"
                ReadAloudEngine.SYSTEM -> "使用系统的“文字转语音”引擎。"
            },
            hint,
            "AI 讲书也用这里选的声音。正在听书时换了，从当前这句接着读。",
        ).joinToString(""),
    ) {
        choices.forEach { (e, label) -> row { CheckRow(label, e == engine) { if (e != engine) onPick(e) } } }
    }
}

@Composable
private fun RateSection(saved: Float, onRate: (Float) -> Unit) {
    var rate by remember(saved) { mutableStateOf(saved) }
    GroupedSection(footer = "听书面板里也能调。") {
        row {
            LabeledSliderRow("语速", rate, "%.1f×".format(rate), 0.5f..2f, steps = 14, onValueChangeFinished = { onRate(rate) }) { rate = it }
        }
    }
}

/** 系统语音里选哪个中文声音：[voices] 为空是还在问系统。 */
@Composable
private fun SystemVoiceSection(voices: List<VoiceOption>?, selected: String?, onVoice: (String?) -> Unit) {
    GroupedSection(
        header = "系统语音的声音",
        footer = when {
            voices == null -> "正在读取系统里的中文声音……"
            voices.isEmpty() -> "系统的文字转语音里没有能选的中文声音，用默认的。可以在系统设置里换一个语音引擎。"
            else -> "这里列的是系统里装好的中文声音。"
        },
    ) {
        val options = listOf<Pair<String?, String>>(null to "默认") + voices.orEmpty().map { it.name to it.label }
        options.forEach { (name, label) ->
            val on = name == selected || (name == null && voices.orEmpty().none { it.name == selected })
            row { CheckRow(label, on) { onVoice(name) } }
        }
    }
}

/**
 * 离线语音：在手机上用 sherpa-onnx 合成，不联网、不花钱。模型不打包在安装包里，读者选一个下载（或从文件导入），
 * 之后听书、讲书都能用。点已下载的模型就用它听书。
 */
@Composable
private fun OfflineSections(
    vm: AppViewModel,
    state: com.xycs.lingyuereader.OfflineVoiceState,
    using: Boolean,
    onDownload: (OfflineModel) -> Unit,
    onRemove: (OfflineModel) -> Unit,
    onImport: () -> Unit,
) {
    val config = state.config
    val current = config.current
    val ready = current.id in state.installed
    val task = state.task
    var previewError by remember { mutableStateOf<String?>(null) }
    GroupedSection(
        header = "离线语音模型",
        footer = "模型来自 sherpa-onnx 在 GitHub 上的发布页，下载后核对校验值。点已下载的模型用它听书，长按删除。",
    ) {
        OfflineModels.ALL.forEach { m ->
            val installed = m.id in state.installed
            val running = task != null && task.model == m.id
            row {
                when {
                    running -> TaskRow(m.label, "${task!!.phase.label} ${(task.fraction * 100).toInt()}%", task.fraction, onCancel = vm.voices::cancelOfflineTask)
                    installed -> CheckRow(
                        m.label,
                        using && m.id == current.id,
                        subtitle = "${m.summary} · 已下载，占 ${(state.sizes[m.id] ?: 0) / 1_000_000} MB",
                        onLongClick = { onRemove(m) },
                    ) { vm.voices.setOfflineEnabled(true, m.id) }
                    else -> NavRow(m.label, value = "下载 ${m.sizeLabel}", subtitle = m.summary, enabled = task == null) { onDownload(m) }
                }
            }
        }
        if (task != null && task.model == null) {
            row { TaskRow("从文件导入", "${task.phase.label} ${(task.fraction * 100).toInt()}%", task.fraction, onCancel = vm.voices::cancelOfflineTask) }
        }
        // 出错写在卡片里，不顶掉下面的说明。
        state.error?.let { e -> row { ErrorText(e, Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) } }
    }
    if (ready) {
        GroupedSection(header = "离线语音的声音 · ${current.label}") {
            current.voices.forEach { v ->
                row { CheckRow(v.label, v.name == config.voice(current)) { vm.voices.setOfflineVoice(v.name) } }
            }
            row {
                ActionRow("试听") {
                    previewError = null
                    vm.voices.previewOffline { previewError = "试听失败：$it" }
                }
            }
            previewError?.let { e -> row { ErrorText(e, Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) } }
        }
    }
    GroupedSection(
        footer = "下载不了时，在电脑上从 github.com/k2-fsa/sherpa-onnx/releases 的 tts-models 下载 ${OfflineModels.ALL.joinToString(" 或 ") { it.id + ".tar.bz2" }}，拷到手机上再导入。" +
            "引擎 sherpa-onnx（Apache-2.0），模型 ${OfflineModels.ALL.joinToString("、") { it.license }}；占几百 MB 内存，闲置几分钟后释放。",
    ) {
        row { ActionRow("从文件导入离线模型…", enabled = task == null, onClick = onImport) }
    }
}

/**
 * AI 朗读：听书、讲书用的语音合成服务商（OpenAI 兼容的 /audio/speech）。
 * 选服务商、填密钥、选声音，可以试听；用不用在页面最上面“用哪种声音”里选。
 */
@Composable
private fun SpeechSection(
    config: AiConfig,
    update: (AiConfig) -> Unit,
    mono: TextStyle,
    vm: AppViewModel,
) {
    val c = LocalGroupedColors.current
    val sp = config.speech
    val preset = SpeechPresets.of(sp.preset)
    val editableUrl = sp.preset == SpeechPresets.CUSTOM || sp.preset == SpeechPresets.LOCAL
    var previewError by remember { mutableStateOf<String?>(null) }
    var showKey by remember { mutableStateOf(false) }
    val setSpeech: (SpeechConfig) -> Unit = { update(config.copy(speech = it)) }
    GroupedSection(
        header = "AI 朗读",
        footer = when {
            sp.baseUrl.trim().startsWith("http://") && !sp.lan -> "公网地址只支持 https://（局域网地址可以用 http://）。"
            sp.preset == SpeechPresets.LOCAL -> "局域网里的 Kokoro-FastAPI 等兼容 OpenAI 语音接口的服务，默认端口 8880。密钥可不填。"
            preset.keySite.isNotEmpty() -> "听书、讲书用的语音。密钥在 ${preset.keySite} 申请，按字数计费；读过的句子缓存在本机。"
            else -> "听书、讲书用的语音：任何兼容 OpenAI /audio/speech 接口的服务。"
        },
    ) {
        row { PickerRow("服务商", SpeechPresets.ALL.map { it.id to it.label }, sp.preset) { id -> setSpeech(sp.withPreset(SpeechPresets.of(id))) } }
        row {
            GroupedTextField(
                value = sp.baseUrl,
                onValueChange = { setSpeech(sp.copy(baseUrl = it.trim())) },
                label = "接口地址",
                singleLine = true,
                enabled = editableUrl,
                textStyle = mono.copy(color = if (editableUrl) c.label else c.secondary),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        row { GroupedTextField(value = sp.model, onValueChange = { setSpeech(sp.copy(model = it.trim())) }, label = "模型", singleLine = true, textStyle = mono, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) }
        row {
            GroupedTextField(
                value = sp.apiKey,
                onValueChange = { setSpeech(sp.withKey(it.trim())) },
                label = if (sp.lan) "API 密钥（可不填）" else "API 密钥",
                singleLine = true,
                textStyle = mono,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                trailingIcon = {
                    if (sp.apiKey.isNotEmpty()) {
                        Text(
                            if (showKey) "隐藏" else "显示",
                            color = c.tint,
                            fontSize = TypeScale.Body,
                            modifier = Modifier.padding(end = 4.dp).clip(RoundedCornerShape(Radius.Small)).clickable { showKey = !showKey }.padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (preset.voices.isNotEmpty()) {
            row { PickerRow("声音", preset.voices, sp.voice) { vm.voices.setAiVoice(it) } }
        } else {
            row { GroupedTextField(value = sp.voice, onValueChange = { setSpeech(sp.copy(voice = it.trim())) }, label = "声音", singleLine = true, textStyle = mono, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) }
        }
        if (preset.instructions) {
            row {
                GroupedTextField(
                    value = sp.instructions,
                    onValueChange = { setSpeech(sp.copy(instructions = it)) },
                    label = "朗读风格（可不填），比如：像讲故事一样，语气温和",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
        row {
            ActionRow("试听", enabled = sp.complete) {
                previewError = null
                vm.voices.previewAi { previewError = "试听失败：$it" }
            }
        }
        // 出错单独一行写在卡片里，不顶掉下面的说明。
        previewError?.let { e -> row { ErrorText(e, Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) } }
    }
}

/** 正在下载、解压的一行：名字、进度文字、细进度条，右边“取消”。 */
@Composable
private fun TaskRow(title: String, status: String, fraction: Float, onCancel: () -> Unit) {
    val c = LocalGroupedColors.current
    GroupedRow {
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
            Text(status, color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
            Box(Modifier.fillMaxWidth().height(4.dp).clip(Radius.Full).background(c.separator)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(Radius.Full).background(c.tint))
            }
        }
        Text(
            "取消",
            color = c.tint,
            fontSize = TypeScale.Body,
            modifier = Modifier
                .padding(start = 12.dp)
                .clip(RoundedCornerShape(Radius.Small))
                .clickable(onClickLabel = "取消$title", onClick = onCancel)
                .padding(horizontal = 8.dp, vertical = 6.dp),
        )
    }
}
