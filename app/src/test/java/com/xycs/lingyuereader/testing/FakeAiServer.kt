package com.xycs.lingyuereader.testing

import android.content.Context
import android.content.SharedPreferences
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * 本机回环上的假 AI 服务商（OpenAI 兼容的 /v1/chat/completions）：[handler] 看请求决定怎么回。
 * 收到的每个请求按顺序记在 [calls] 里；等待超时时 [TestDump] 会把还开着的假服务收到的请求一并打出来，
 * 不用每个测试自己在断言消息里拼。
 *
 * [concurrent] 为 false 时和 HttpServer 默认一样，一次只处理一个请求（后来的排队）；
 * 回答里要卡住等测试放行的（流式写到一半、审读卡住），要开 true，不然别的请求全堵在后面。
 */
class FakeAiServer(
    concurrent: Boolean = false,
    path: String = "/v1/chat/completions",
    private val handler: (AiCall) -> AiReply,
) : AutoCloseable {
    private val pool: ExecutorService? = if (concurrent) Executors.newCachedThreadPool() else null
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

    /** 收到的请求，按到达顺序。 */
    val calls: MutableList<AiCall> = CopyOnWriteArrayList()

    /** 回答时抛出的异常（HttpServer 会把它吞掉、直接断开连接，这里记下来，超时时能看到）。 */
    val errors: MutableList<Throwable> = CopyOnWriteArrayList()

    val port: Int get() = server.address.port
    val baseUrl: String get() = "http://127.0.0.1:$port/v1"

    init {
        server.createContext(path) { ex ->
            val call = AiCall(ex.requestURI.path, ex.requestMethod, ex.requestHeaders.mapValues { it.value.first() }.mapKeys { it.key.lowercase() },
                ex.requestBody.readBytes().decodeToString())
            // 一到就记下：回答可能卡在测试的闸门上，测试要先看到“请求到了”。
            calls += call
            try {
                handler(call).send(ex, call)
            } catch (e: Throwable) {
                // 记下再抛：抛出去以后 HttpServer 断开连接，和各测试原来手写的服务一样。
                errors += e
                throw e
            }
        }
        pool?.let { server.executor = it }
        server.start()
        live += this
    }

    /**
     * 把应用的 AI 设置指向这个假服务（各测试原来抄的那几行）：本机服务商、OpenAI 协议、[model]。
     * [extra] 补别的键（比如密钥、温度）。
     */
    fun configure(context: Context, model: String = "test-model", extra: SharedPreferences.Editor.() -> Unit = {}) {
        context.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear()
            .putBoolean("enabled", true).putString("preset", "local").putString("protocol", "OPENAI")
            .putString("baseUrl", baseUrl).putString("model", model)
            .also { it.extra() }
            .commit()
    }

    /** 收到的请求，一行一个：路径和用户消息开头（超时现场里用）。 */
    fun describe(): String = buildString {
        append("假 AI（端口 $port）收到 ${calls.size} 个请求")
        calls.forEachIndexed { i, c -> append("\n  ${i + 1}. ${c.method} ${c.path}  用户：${c.headline()}") }
        errors.forEach { append("\n  回答时出错：$it") }
    }

    override fun close() {
        live -= this
        server.stop(0)
        pool?.shutdownNow()
    }

    companion object {
        private val live = CopyOnWriteArraySet<FakeAiServer>()

        /** 还开着的假服务各自收到的请求（没有就是空串）。 */
        fun describeLive(): String = live.joinToString("\n") { it.describe() }
    }
}

/** 假服务收到的一次请求。 */
class AiCall(val path: String, val method: String, val headers: Map<String, String>, val raw: String) {
    val body: JSONObject by lazy { JSONObject(raw) }
    val messages: List<JSONObject> by lazy {
        val array = body.getJSONArray("messages")
        (0 until array.length()).map { array.getJSONObject(it) }
    }

    /** 第一条系统消息（没有为空）。 */
    val system: String get() = messages.firstOrNull { it.getString("role") == "system" }?.getString("content").orEmpty()

    /** 所有系统消息，换行连起来。 */
    val systems: String get() = messages.filter { it.optString("role") == "system" }.joinToString("\n") { it.optString("content") }

    /** 最后一条消息的内容（多数请求就是作者这次的话）。 */
    val user: String get() = messages.last().getString("content")

    /** 最后一条用户消息（后面可能还跟着工具结果之类）。 */
    val lastUser: String get() = messages.last { it.optString("role") == "user" }.getString("content")

    internal fun headline(): String = runCatching { user }.getOrElse { raw }.replace('\n', ' ').take(120)
}

/** 假服务的一次回答。 */
sealed class AiReply {
    internal abstract fun send(ex: com.sun.net.httpserver.HttpExchange, call: AiCall)

    /** 一次性回完的 JSON（OpenAI 兼容）：choices[0].message.content = [content]。 */
    class Chat(val content: String, val finish: String = "stop") : AiReply() {
        override fun send(ex: com.sun.net.httpserver.HttpExchange, call: AiCall) {
            val bytes = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", content)).put("finish_reason", finish)))
                .toString().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
    }

    /** 流式回答（text/event-stream）：[write] 里一段段发；客户端中途断开时的写入错误忽略。 */
    class Stream(val write: (Sse) -> Unit) : AiReply() {
        override fun send(ex: com.sun.net.httpserver.HttpExchange, call: AiCall) {
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            ex.sendResponseHeaders(200, 0)
            runCatching { ex.responseBody.use { write(Sse(it)) } }
        }
    }

    /** 只回状态码、没有正文（比如 503）。 */
    class Status(val code: Int) : AiReply() {
        override fun send(ex: com.sun.net.httpserver.HttpExchange, call: AiCall) {
            ex.sendResponseHeaders(code, -1)
            ex.close()
        }
    }

    /** 原样回：状态码、Content-Type、正文。 */
    class Raw(val code: Int, val type: String, val body: String) : AiReply() {
        override fun send(ex: com.sun.net.httpserver.HttpExchange, call: AiCall) {
            val bytes = body.toByteArray()
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(code, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
    }
}

/** 流式回答的写入口。 */
class Sse(val out: OutputStream) {
    /** 原样写一段并立刻发出去。 */
    fun send(text: String) {
        out.write(text.toByteArray())
        out.flush()
    }

    /** 一个增量：choices[0].delta.content = [content]，可带结束原因。 */
    fun delta(content: String, finish: String? = null) {
        val choice = JSONObject().put("delta", JSONObject().put("content", content))
        if (finish != null) choice.put("finish_reason", finish)
        send("data: ${JSONObject().put("choices", JSONArray().put(choice))}\n\n")
    }

    fun done() = send("data: [DONE]\n\n")
}
