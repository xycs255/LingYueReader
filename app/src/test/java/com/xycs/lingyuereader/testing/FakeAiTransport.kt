package com.xycs.lingyuereader.testing

import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiRequest
import com.xycs.lingyuereader.ai.AiResponse
import com.xycs.lingyuereader.ai.AiTransport
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.Reader
import java.io.StringReader
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 不联网的假 AI 通道：装进 AppContainer（见 [com.xycs.lingyuereader.AppContainer]），按请求算在哪个功能上（[AiRequest.feature]）回答，
 * 不必去认提示词原文。回答按 OpenAI 兼容的流式格式交回去，[com.xycs.lingyuereader.ai.AiClient] 照常解析、记用量。
 * 收到的请求按顺序记在 [requests] 里。要连真的 HTTP（看请求体、模拟服务商报错）的，还用 [FakeAiServer]。
 */
class FakeAiTransport(
    private val answer: (AiRequest) -> String,
    /** 回答拆成几段流回去（默认一段）。 */
    private val split: (AiRequest, String) -> List<String> = { _, text -> listOf(text) },
    /** 第 i 段（从 0 数）流出去之前调一下：测“写到一半”时在这里等测试放行。 */
    private val beforePiece: (AiRequest, Int) -> Unit = { _, _ -> },
    /** 最后一块的 finish_reason：默认 stop；"length" 是到了输出上限被截断。 */
    private val finish: (AiRequest) -> String = { "stop" },
) : AiTransport {
    val requests: MutableList<AiRequest> = CopyOnWriteArrayList()

    override suspend fun <T> exchange(request: AiRequest, read: suspend (AiResponse) -> T): T {
        requests += request
        val text = answer(request)
        val pieces = split(request, text).map { piece ->
            val chunk = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", piece))))
            "data: $chunk\n\n"
        }
        val stop = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject()).put("finish_reason", finish(request))))
        val tail = "data: $stop\n\ndata: [DONE]\n\n"
        return read(object : AiResponse {
            override val code = 200
            override val contentType = "text/event-stream"
            override fun body() = BufferedReader(PiecesReader(pieces + tail) { i -> if (i < pieces.size) beforePiece(request, i) })
            override fun error() = ""
        })
    }

    /** 一段一段读出 [parts]；读到第 i 段之前先调 [before]（可能在里面等）。 */
    private class PiecesReader(private val parts: List<String>, private val before: (Int) -> Unit) : Reader() {
        private var index = -1
        private var current: StringReader? = null

        override fun read(buffer: CharArray, offset: Int, length: Int): Int {
            while (true) {
                val n = current?.read(buffer, offset, length) ?: -1
                if (n > 0) return n
                if (index + 1 >= parts.size) return -1
                index++
                before(index)
                current = StringReader(parts[index])
            }
        }

        override fun close() = Unit
    }

    companion object {
        /** 按功能给回答；问到没准备的功能直接失败，说清是哪个。 */
        fun byFeature(vararg answers: Pair<AiFeature, String>): FakeAiTransport {
            val table = answers.toMap()
            return FakeAiTransport(answer = { r -> table[r.feature] ?: error("假 AI 通道没有给「${r.feature?.label ?: "未计量"}」准备回答") })
        }
    }
}
