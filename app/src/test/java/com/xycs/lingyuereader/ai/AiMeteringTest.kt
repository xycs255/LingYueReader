package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.testing.AiReply
import com.xycs.lingyuereader.testing.FakeAiServer
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** 朗读、向量检索也计入用量：只记量、不估钱（没有核对过的价格，更不能按聊天模型的价算）；没成的不记。 */
class AiMeteringTest {
    private var embeddingUsage: JSONObject? = JSONObject().put("prompt_tokens", 7).put("total_tokens", 7)
    private var code = 200
    private val server = FakeAiServer(path = "/v1") { call ->
        when {
            code != 200 -> AiReply.Raw(code, "application/json", """{"error":{"message":"busy"}}""")
            call.path.endsWith("/embeddings") -> {
                val n = call.body.getJSONArray("input").length()
                val data = JSONArray().apply { repeat(n) { put(JSONObject().put("index", it).put("embedding", JSONArray(listOf(1.0, 0.0)))) } }
                AiReply.Raw(200, "application/json", JSONObject().put("data", data).apply { embeddingUsage?.let { put("usage", it) } }.toString())
            }
            else -> AiReply.Raw(200, "audio/mpeg", "x".repeat(200))
        }
    }
    private val events = CopyOnWriteArrayList<AiUsageEvent>()
    private val client = AiClient().apply { onUsage = { events += it } }

    /** 聊天模型填了单价：向量、朗读不能拿它算钱。 */
    private val config = AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = server.baseUrl, model = "chat")
        .let { it.copy(prices = mapOf(AiPricing.priceKey(it) to AiPrice(1_000.0, 1_000.0, 1_000.0))) }
    private val speech = SpeechConfig(preset = SpeechPresets.LOCAL, baseUrl = server.baseUrl, model = "kokoro", voice = "zf_xiaoxiao")

    @After
    fun stop() = server.close()

    @Test
    fun embeddingsAreCountedButNotPriced() = runBlocking<Unit> {
        client.embed(config, "bge", listOf("林月推开竹门。", "沈默没有回头。"))
        val reported = events.single()
        assertEquals("服务商给了用量就用它的", AiUsage(input = 7, requests = 1), reported.usage)
        assertEquals(AiCost(unpriced = 1), reported.cost)
        assertEquals("单独一类，不混进问答", AiFeature.EMBED, reported.meter?.feature)

        // 没给用量：按发出去的字估，标明是估的。
        embeddingUsage = null
        client.embed(config, "bge", listOf("林月推开竹门。"))
        assertEquals(AiUsage(input = AiUsage.estimateTokens("林月推开竹门。"), requests = 1, estimatedRequests = 1), events.last().usage)
        assertEquals(AiCost(unpriced = 1), events.last().cost)
    }

    @Test
    fun speechIsCountedByTheTextSentButNotPriced() = runBlocking<Unit> {
        val outer = AiMeter(AiFeature.ASK)
        withContext(outer) { client.speech(speech, "船头挂着一盏灯。") }
        val event = events.single()
        assertEquals(AiUsage(input = AiUsage.estimateTokens("船头挂着一盏灯。"), requests = 1, estimatedRequests = 1), event.usage)
        assertEquals(AiCost(unpriced = 1), event.cost)
        assertEquals(AiFeature.SPEECH, event.meter?.feature)
        assertTrue("外面那次的花费不受影响", outer.usage.isEmpty)
    }

    @Test
    fun failedSpeechAndEmbeddingsAreNotCounted() = runBlocking<Unit> {
        code = 503
        assertTrue(runCatching { client.speech(speech, "灯") }.isFailure)
        assertTrue(runCatching { client.embed(config, "bge", listOf("灯")) }.isFailure)
        assertEquals(emptyList<AiUsageEvent>(), events.toList())
    }
}
