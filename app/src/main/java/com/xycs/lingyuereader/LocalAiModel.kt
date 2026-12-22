package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.DeviceModel
import com.xycs.lingyuereader.ai.DeviceModelException
import com.xycs.lingyuereader.ai.DeviceModelFiles
import com.xycs.lingyuereader.ai.DeviceModels
import com.xycs.lingyuereader.ai.MediaPipeLlm
import com.xycs.lingyuereader.data.ModelPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 本机模型的状态：装好了哪些（[sizes] 占多大地方）、正在做的下载或导入、出错的原因。 */
data class DeviceModelState(
    val installed: List<String> = emptyList(),
    val sizes: Map<String, Long> = emptyMap(),
    val task: DeviceTask? = null,
    val error: String? = null,
)

/** 正在下载（[model] 是哪个）或导入（[model] 为空）。 */
data class DeviceTask(val model: String?, val phase: ModelPhase, val done: Long = 0, val total: Long = 0) {
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
}

/** 本机（离线）AI 模型：下载、导入、删除，装好后选用。 */
class LocalAiModel(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val files: DeviceModelFiles,
    private val registry: TaskRegistry,
    private val assistant: AiAssistant,
    private val ai: AiModel,
    private val message: (String?) -> Unit,
) {
    init {
        // 本机模型的引擎只有 64 位的手机有（32 位的没带）。
        if (DeviceModels.supported) assistant.client.device = MediaPipeLlm(app, files)
    }

    private val _state = MutableStateFlow(DeviceModelState())
    /** 本机模型：装好了哪些、正在下载或导入哪个。 */
    val state: StateFlow<DeviceModelState> = _state.asStateFlow()

    fun refresh() {
        scope.launch {
            val ids = withContext(io) { files.installedIds() }
            _state.update { it.copy(installed = ids, sizes = ids.associateWith { id -> files.size(id) }) }
        }
    }

    /** 下载本机模型（读者点了才联网）；下好后选用它。 */
    fun download(m: DeviceModel) = runDeviceTask(m.id) {
        files.download(m) { phase, done, total ->
            val now = DeviceTask(m.id, phase, done, total)
            _state.update { s -> s.copy(task = now) }
            progress(now.fraction)
        }
        m.id
    }

    /** 从读者选的 .task 文件导入本机模型。 */
    fun import(uri: Uri) = runDeviceTask(null) {
        val resolver = app.contentResolver
        val size = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull() ?: -1L
        val name = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
        files.import(name, { resolver.openInputStream(uri) ?: throw DeviceModelException("打不开这个文件") }, size) { phase, done, total ->
            val now = DeviceTask(null, phase, done, total)
            _state.update { s -> s.copy(task = now) }
            progress(now.fraction)
        }
    }

    /**
     * 和离线语音模型同一套（[TaskKind.queuesAfterCancel]）：以前这里取消后马上再点下载，新旧两个任务会一起写同一个 .part，
     * 旧任务停下时还会把新任务的进度条清掉。
     */
    private fun runDeviceTask(model: String?, work: suspend TaskRegistry.Handle.() -> String) {
        if (registry.blocker(TaskKind.DEVICE_MODEL) != null) return
        _state.update { it.copy(task = DeviceTask(model, ModelPhase.DOWNLOAD), error = null) }
        registry.launch(scope, TaskKind.DEVICE_MODEL, model?.let(DeviceModels::label).orEmpty()) {
            fun mine(change: (DeviceModelState) -> DeviceModelState) {
                if (current) _state.update(change)
            }
            try {
                val id = work()
                refresh()
                // 刚装好的直接选用；下载期间换成了别家服务商就不动，不然会把那家的模型名改成本机模型的。
                if (ai.config.value.onDevice) ai.saveConfig(ai.config.value.copy(model = id))
                mine { it.copy(task = null) }
                message("「${DeviceModels.label(id)}」已装好")
            } catch (e: CancellationException) {
                mine { it.copy(task = null) }
                throw e
            } catch (e: Exception) {
                mine { it.copy(task = null, error = (e as? DeviceModelException)?.message ?: "出错了：${e.message}") }
            }
        }
    }

    /** 取消下载（下了的部分留着，下次接着下）或导入。 */
    fun cancel() {
        registry.cancel(TaskKind.DEVICE_MODEL)
        _state.update { it.copy(task = null) }
    }

    fun delete(id: String) {
        scope.launch {
            if (ai.config.value.onDevice && ai.config.value.model == id) {
                assistant.client.device?.release()
                ai.saveConfig(ai.config.value.copy(model = ""))
            }
            withContext(io) { files.delete(id) }
            refresh()
        }
    }
}
