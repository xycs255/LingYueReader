package com.xycs.lingyuereader.testing

import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiRequest
import com.xycs.lingyuereader.ai.AiResponse
import com.xycs.lingyuereader.ai.AiTransport
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.StringReader
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 不联网的假 AI 通道：装进 AppContainer（见 [com.xycs.lingyuereader.AppContainer]），按请求算在哪个功能上（[AiRequest.feature]）回答，
 * 不必去认提示词原文。回答按 OpenAI 兼容的流式格式交回去，[com.xycs.lingyuereader.ai.AiClient] 照常解析、记用量。
 * 收到的请求按顺序记在 [requests] 里。要连真的 HTTP（看请求体、模拟服务商报错）的，还用 [FakeAiServer]。
 */
class FakeAiTransport(private val answer: (AiRequest) -> String) : AiTransport {
    val requests: MutableList<AiRequest> = CopyOnWriteArrayList()

    override suspend fun <T> exchange(request: AiRequest, read: suspend (AiResponse) -> T): T {
        requests += request
        val text = answer(request)
        val chunk = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject().put("content", text))))
        val stop = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", JSONObject()).put("finish_reason", "stop")))
        val stream = "data: $chunk\n\ndata: $stop\n\ndata: [DONE]\n\n"
        return read(object : AiResponse {
            override val code = 200
            override val contentType = "text/event-stream"
            override fun body() = BufferedReader(StringReader(stream))
            override fun error() = ""
        })
    }

    companion object {
        /** 按功能给回答；问到没准备的功能直接失败，说清是哪个。 */
        fun byFeature(vararg answers: Pair<AiFeature, String>): FakeAiTransport {
            val table = answers.toMap()
            return FakeAiTransport { r -> table[r.feature] ?: error("假 AI 通道没有给「${r.feature?.label ?: "未计量"}」准备回答") }
        }
    }
}
