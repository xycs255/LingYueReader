package com.xycs.lingyuereader.ai

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** 连服务商的几种超时（毫秒）都在这里。读超时是两次收到数据之间最多等多久，不是整段回答的时限。 */
object AiTimeouts {
    /** 建立连接，各种请求一样。 */
    const val CONNECT = 15_000
    /** 等回答（问答、整理、写作）。 */
    const val CHAT_READ = 90_000
    /** 带工具的对话：带着整个设定包，服务商开始回答前要读一会儿。 */
    const val TOOLS_READ = 180_000
    /** 文本向量。 */
    const val EMBED_READ = 60_000
    /** 合成一句语音。 */
    const val SPEECH_READ = 60_000
}

/**
 * 发一次对话请求（问答、整理、写作的每一轮）要的东西。[feature] 是这次算在哪个功能上（协程里的 [AiMeter]，没有为空），
 * [workId] 是哪部作品（空是阅读）：测试的假通道按它们喂回答，不必去认提示词原文。
 */
class AiRequest(
    val url: URL,
    val headers: Map<String, String>,
    val body: String,
    /** 等回答的上限（毫秒），见 [AiTimeouts]。 */
    val readTimeoutMillis: Int,
    val feature: AiFeature?,
    val workId: String,
)

/** 回包：[code] 是 HTTP 状态码。2xx 时读 [body]（流式的一行行 `data:`，或一整个 JSON），否则读 [error]。 */
interface AiResponse {
    val code: Int
    val contentType: String
    fun body(): BufferedReader
    fun error(): String
}

/**
 * 发对话请求的通道。默认的 [HttpAiTransport] 走 HTTP；测试可以换成按功能直接回答的假通道（见 AppContainer）。
 * 拼请求体、解析回包、重试、记用量都在 [AiClient] 里，通道只管把请求送出去、把回包交回来。
 */
interface AiTransport {
    /**
     * 发出 [request]，回包交给 [read] 读完；返回 [read] 的结果。连不上时抛 [IOException]（[AiClient] 换成给读者看的话），
     * 被重定向时抛 [AiException]（不跟过去，见 [HttpAiTransport]）。协程取消时要马上断开，不能卡在读网络上。
     */
    suspend fun <T> exchange(request: AiRequest, read: suspend (AiResponse) -> T): T
}

/**
 * 走 HTTP 的通道。[connect] 可以换掉：测试连本机的假服务、或模拟卡住的连接。
 * 不自动跟随重定向：系统跟随到别的主机时只去掉 Authorization，x-api-key 之类的密钥头照样带过去，
 * 局域网的 http 地址还可能被引到公网上明文发出。遇到重定向就报错，让读者改填新地址。
 */
class HttpAiTransport(
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : AiTransport {
    fun open(url: URL): HttpURLConnection = connect(url).apply { instanceFollowRedirects = false }

    override suspend fun <T> exchange(request: AiRequest, read: suspend (AiResponse) -> T): T = withContext(Dispatchers.IO) {
        val conn = open(request.url)
        val watcher = disconnectOnCancel(conn)
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = AiTimeouts.CONNECT
            conn.readTimeout = request.readTimeoutMillis
            conn.doOutput = true
            request.headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(request.body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            redirected(conn, code)?.let { throw AiException(it) }
            read(object : AiResponse {
                override val code = code
                override val contentType: String = conn.contentType.orEmpty()
                override fun body(): BufferedReader = conn.inputStream.bufferedReader(Charsets.UTF_8)
                override fun error(): String =
                    runCatching { conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } }.getOrNull().orEmpty()
            })
        } finally {
            watcher.cancel()
            conn.disconnect()
        }
    }

    companion object {
        /** 重定向时的说明（不是重定向返回空）。 */
        fun redirected(conn: HttpURLConnection, code: Int): String? {
            if (code !in 300..399) return null
            val to = runCatching { URL(conn.url, conn.getHeaderField("Location")).host }.getOrNull()
            return "接口地址被重定向到${to?.let { "「$it」" } ?: "别处"}，为了密钥安全不跟过去；请把接口地址改成重定向后的地址"
        }

        /**
         * 读网络时线程卡在 read() 里，协程取消管不到它：另起一个等取消的子协程，读者一关面板就断开连接，
         * 卡住的读马上出错返回，不再等到超时、继续计费。用完要 cancel 返回的 Job。
         */
        fun CoroutineScope.disconnectOnCancel(conn: HttpURLConnection): Job = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                conn.disconnect()
            }
        }
    }
}
