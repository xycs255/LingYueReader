package com.xycs.lingyuereader.ai

import android.content.Context
import android.os.Build
import com.xycs.lingyuereader.data.ModelDownload
import com.xycs.lingyuereader.data.ModelDownloader
import com.xycs.lingyuereader.data.ModelPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 本机（离线）模型：在手机上跑的小模型，写作 AI 和阅读 AI 都能用，不联网（下载模型时除外）。
 * 只收许可证允许随意使用的模型（Qwen2.5 是 Apache-2.0）；模型文件是 MediaPipe 的 .task 格式。
 * [maxTokens] 是模型能处理的上下文（输入加输出）。
 */
data class DeviceModel(
    val id: String,
    val label: String,
    val fileName: String,
    val url: String,
    val bytes: Long,
    val sha256: String,
    val maxTokens: Int,
    val note: String,
)

object DeviceModels {
    val ALL = listOf(
        DeviceModel(
            "qwen2.5-1.5b",
            "Qwen2.5 1.5B",
            "Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task",
            "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv4096.task",
            1_598_556_720,
            "82968d0a6c3872cf016fdbcfc591571605f4c7fd2b0f64d2533df502cc6596b3",
            4096,
            "约 1.6 GB。能润色、续写、概括、挑错，写整章也行但不如联网的大模型。建议 8 GB 内存以上的手机。",
        ),
        DeviceModel(
            "qwen2.5-0.5b",
            "Qwen2.5 0.5B",
            "Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task",
            546_660_344,
            "e608953f169aeb1bd7b9155fec2559825e08453fc209b84eda3a781ed0452fd2",
            1280,
            "约 550 MB，快但上下文很短：只适合挑错别字、概括一小段这类短活。",
        ),
    )

    /** 读者自己导入的模型：id 以这个开头，后面是文件名。 */
    const val FILE = "file:"

    fun of(id: String): DeviceModel? = ALL.firstOrNull { it.id == id }

    /** 导入的模型不知道上下文多长：按 4096 算（大多数 .task 是这么转的）。 */
    fun maxTokens(id: String): Int = of(id)?.maxTokens ?: 4096

    fun label(id: String): String = of(id)?.label ?: id.removePrefix(FILE).substringBeforeLast('.')

    /** 本机模型要 64 位的手机（ARM）：32 位的手机跑不动，也没带引擎。 */
    val supported: Boolean get() = Build.SUPPORTED_64_BIT_ABIS.contains("arm64-v8a")
}

class DeviceModelException(message: String) : Exception(message)

/**
 * 本机模型的文件：放在 [root] 下，一个模型一个文件。下载走共用的 [ModelDownloader]（断点续传、核对 SHA-256、下好改名）；
 * 也可以从读者选的 .task 文件导入。只在读者点了下载时联网。
 */
class DeviceModelFiles(
    private val root: File,
    http: OkHttpClient = ModelDownloader.defaultClient,
    /** 下载地址：测试时换成本机的假服务器。 */
    private val urlOf: (DeviceModel) -> String = { it.url },
    /** 可用空间：测试换成假的。 */
    private val freeSpace: (File) -> Long = { it.usableSpace },
) {
    private val downloader = ModelDownloader(http, ::DeviceModelException, freeSpace)

    fun file(id: String): File = File(root, of(id))

    private fun of(id: String): String = DeviceModels.of(id)?.fileName ?: id.removePrefix(DeviceModels.FILE)

    fun installed(id: String): Boolean = file(id).isFile && (DeviceModels.of(id)?.let { file(id).length() == it.bytes } ?: true)

    /** 装好的模型：目录里的预设模型和导入的 .task。 */
    fun installedIds(): List<String> {
        val presets = DeviceModels.ALL.filter { installed(it.id) }.map { it.id }
        val imported = root.listFiles()?.filter { f -> f.isFile && f.name.endsWith(".task", ignoreCase = true) && DeviceModels.ALL.none { it.fileName.equals(f.name, ignoreCase = true) } }
            ?.map { DeviceModels.FILE + it.name }.orEmpty()
        return presets + imported.sorted()
    }

    fun size(id: String): Long = file(id).length()

    fun delete(id: String) {
        file(id).delete()
        DeviceModels.of(id)?.let { part(it).delete() }
    }

    private fun part(m: DeviceModel) = File(root, m.fileName + ".part")

    /** 下载并装好（下好的 .part 核对后改名成模型文件）。下到一半中断的，下次接着下；已经装好的不再下。 */
    suspend fun download(m: DeviceModel, onProgress: (ModelPhase, Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        root.mkdirs()
        downloader.download(
            ModelDownload(urlOf(m), m.bytes, m.sha256, part(m), spaceNeeded = m.bytes + 100_000_000, host = "Hugging Face"),
            installed = { installed(m.id) },
            onProgress = onProgress,
        ) { verified -> if (!verified.renameTo(file(m.id))) throw DeviceModelException("保存模型失败") }
    }

    /** 从读者选的文件导入（要是 .task）：先抄到临时文件，抄完再改名。返回模型的 id。 */
    suspend fun import(name: String, open: () -> InputStream, size: Long, onProgress: (ModelPhase, Long, Long) -> Unit): String = withContext(Dispatchers.IO) {
        val clean = name.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (!clean.endsWith(".task", ignoreCase = true)) throw DeviceModelException("要选 .task 格式的模型文件（MediaPipe 的格式）")
        root.mkdirs()
        if (size > 0 && freeSpace(root) in 1 until size + 50_000_000) throw DeviceModelException("手机空间不够")
        val preset = DeviceModels.ALL.firstOrNull { it.fileName == clean }
        val target = File(root, clean)
        val tmp = File(root, "$clean.import")
        try {
            open().use { input ->
                FileOutputStream(tmp).use { out ->
                    ModelDownloader.copy(input, out, 0, every = 1_000_000, progress = { onProgress(ModelPhase.IMPORT, it, size) }) { e ->
                        DeviceModelException("读取中断（${e.javaClass.simpleName}），再点一次会接着来")
                    }
                }
            }
            if (!tmp.renameTo(target)) throw DeviceModelException("保存模型失败")
        } finally {
            tmp.delete()
        }
        preset?.id ?: (DeviceModels.FILE + clean)
    }
}

/** 在手机上跑模型。测试时换成假的。 */
interface DeviceLlm {
    /** 生成回答：[onText] 收到一段就回调一段；返回全文。上下文放不下时，系统提示和请求的前半截会被截短。 */
    suspend fun generate(modelId: String, system: String, messages: List<AiMessage>, onText: (String) -> Unit): String

    /** 放掉模型占的内存（换了服务商、离开 AI 功能时）。 */
    fun release()
}

/** 把系统提示和对话拼成一段：上下文放不下时，先截系统提示（资料），再截请求的前面（正文前半截），要求留着。 */
internal object DevicePrompt {
    /** 一个汉字大约算几个 token（Qwen 的分词，中文大约 0.7 个字一个 token，按 1 个字 1 个 token 估，宁多勿少）。 */
    fun fit(system: String, messages: List<AiMessage>, maxTokens: Int, count: (String) -> Int = { it.length }): String {
        val reserve = maxOf(256, maxTokens / 3)
        val budget = maxTokens - reserve
        val turns = messages.joinToString("\n\n") { m -> (if (m.role == "assistant") "（之前的回答）" else "") + m.content }
        var sys = system
        var body = turns
        fun total() = count(sys) + count(body) + 8
        if (total() > budget) {
            val room = maxOf(0, budget - count(body) - 8)
            sys = if (room < 50) "" else sys.take(room) + "……（资料太长，后面省略）"
        }
        if (total() > budget) {
            val room = maxOf(100, budget - count(sys) - 8)
            body = "……（前面省略）" + body.takeLast(room)
        }
        return if (sys.isBlank()) body else sys + "\n\n" + body
    }
}

/** MediaPipe 的 LLM 推理（Apache-2.0）。一次只跑一个请求；模型第一次用时载入，换模型时换掉。 */
class MediaPipeLlm(private val context: Context, private val files: DeviceModelFiles) : DeviceLlm {
    private val lock = Mutex()
    /** 关引擎的协程：[release] 多在主线程调用，不能在那里等正在跑的生成。 */
    private val closer = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var engine: com.google.mediapipe.tasks.genai.llminference.LlmInference? = null
    private var loaded: String? = null

    /** 只在持有 [lock] 时调用。 */
    private fun engine(modelId: String): com.google.mediapipe.tasks.genai.llminference.LlmInference {
        if (loaded == modelId) engine?.let { return it }
        close()
        val file = files.file(modelId)
        if (!files.installed(modelId)) throw AiException("本机模型还没下载：到“我的 → AI 服务 → 本机模型”里下载")
        val options = com.google.mediapipe.tasks.genai.llminference.LlmInference.LlmInferenceOptions.builder()
            .setModelPath(file.absolutePath)
            .setMaxTokens(DeviceModels.maxTokens(modelId))
            .setMaxTopK(40)
            .build()
        return try {
            com.google.mediapipe.tasks.genai.llminference.LlmInference.createFromOptions(context, options).also {
                engine = it
                loaded = modelId
            }
        } catch (e: Throwable) {
            throw AiException("本机模型载入失败（手机内存可能不够）：${e.message ?: e.javaClass.simpleName}")
        }
    }

    override suspend fun generate(modelId: String, system: String, messages: List<AiMessage>, onText: (String) -> Unit): String = lock.withLock {
        withContext(Dispatchers.Default) {
            if (!DeviceModels.supported) throw AiException("本机模型要 64 位的手机")
            val llm = engine(modelId)
            val prompt = DevicePrompt.fit(system, messages, DeviceModels.maxTokens(modelId)) { runCatching { llm.sizeInTokens(it) }.getOrDefault(it.length) }
            val session = com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession.createFromOptions(
                llm,
                com.google.mediapipe.tasks.genai.llminference.LlmInferenceSession.LlmInferenceSessionOptions.builder().setTopK(40).setTemperature(0.8f).build(),
            )
            try {
                session.addQueryChunk(prompt)
                val out = StringBuilder()
                suspendCancellableCoroutine { cont ->
                    val future = session.generateResponseAsync { partial, done ->
                        if (!partial.isNullOrEmpty()) {
                            out.append(partial)
                            onText(partial)
                        }
                        if (done && cont.isActive) cont.resume(out.toString())
                    }
                    future.addListener({
                        val error = runCatching { future.get() }.exceptionOrNull()
                        if (error != null && cont.isActive) cont.resumeWithException(AiException("本机模型出错：${error.cause?.message ?: error.message}"))
                    }, Runnable::run)
                    cont.invokeOnCancellation { runCatching { session.cancelGenerateResponseAsync() } }
                }
            } finally {
                runCatching { session.close() }
            }
        }
    }

    /** 不马上关：正在生成时等这次会话结束，拿到同一把锁再关，免得把正在用的引擎关掉。 */
    override fun release() {
        closer.launch { lock.withLock { close() } }
    }

    /** 只在持有 [lock] 时调用。 */
    private fun close() {
        runCatching { engine?.close() }
        engine = null
        loaded = null
    }
}
