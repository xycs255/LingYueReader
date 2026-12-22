package com.xycs.lingyuereader.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 各家模型的事实（上下文、输出上限、能不能关思考、流里带不带用量、参考价……）收进一张表前后，一个数都不能变：
 * 这里把每家、每个模型该是什么样写死，都从真正用到的地方问（请求体、请求头、估价、设置）。
 */
class AiModelsTest {
    private val user = listOf(AiMessage("user", "问"))
    private fun of(preset: String, model: String? = null, url: String? = null) =
        AiConfig(enabled = true).withPreset(AiPresets.of(preset)).withKey("k").let { c -> c.copy(model = model ?: c.model, baseUrl = url ?: c.baseUrl) }

    private fun body(c: AiConfig) = JSONObject(AiWire.body(c, "", user))

    @Test
    fun contextBudgets() {
        assertEquals(
            mapOf("deepseek" to 128_000, "qwen" to 128_000, "kimi" to 128_000, "glm" to 128_000, "claude" to 200_000, "local" to 32_000, "device" to 64_000, "custom" to 64_000),
            AiPresets.ALL.associate { it.id to it.context },
        )
    }

    @Test
    fun onlyVerifiedHostsAreAskedForStreamUsage() {
        // 换到“自定义”时地址留着原来那家的，按主机认，下面单独看。
        val asked = AiPresets.ALL.filter { it.id != AiPresets.CUSTOM && AiWire.streamUsage(of(it.id)) }.map { it.id }
        assertEquals(listOf("deepseek", "qwen"), asked)
        for (host in listOf("api.openai.com", "api.deepseek.com", "dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com"))
            assertEquals(host, true, AiWire.streamUsage(of("custom", "m", "https://$host/v1")))
        for (host in listOf("other.example", "api.moonshot.cn", "API.OPENAI.COM"))
            assertEquals(host, false, AiWire.streamUsage(of("custom", "m", "https://$host/v1")))
    }

    @Test
    fun onlyOfficialV4CanTurnThinkingOff() {
        val can = mapOf("deepseek-v4-pro" to true, "deepseek-flash" to true, "deepseek-v4-flash" to true, " DeepSeek-V4-Pro " to true,
            "deepseek-v4-flash-0901" to false, "deepseek-chat" to false, "deepseek-reasoner" to false, "deepseek-other" to false)
        for ((model, yes) in can) {
            assertEquals(model, yes, AiWire.switchableThinking(of("deepseek", model)))
            assertEquals("自建地址上的 $model", false, AiWire.switchableThinking(of("custom", model, "https://other.example/v1")))
        }
        assertEquals("主机名不分大小写", true, AiWire.switchableThinking(of("custom", "deepseek-flash", "https://API.DeepSeek.com/v1")))
    }

    @Test
    fun retiredDeepSeekNames() {
        val names = listOf("deepseek-chat", "deepseek-reasoner", "deepseek-v4-flash", "deepseek-flash", "deepseek-v4-pro", "deepseek-v4-flash-0901")
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner", "deepseek-v4-flash"), names.filter(AiPresets::retiredDeepSeekModel))
        assertEquals(listOf("deepseek-chat", "deepseek-reasoner"), names.filter(AiPresets::stoppedDeepSeekModel))
    }

    @Test
    fun claudeRequestOptions() {
        val fallback = setOf("claude-opus-5-5", "claude-opus-5", "claude-fable-5-1", "claude-sonnet-5-5")
        val low = fallback + setOf("claude-fable-5", "claude-sonnet-5", "claude-haiku-5-5", "claude-mythos-5", "claude-opus-5-5-20260901")
        for (model in low + setOf("claude-opus-4-8", "claude-sonnet-4-6", "claude-haiku-4-5", "Claude-Opus-5-5")) {
            val c = of("claude", model)
            val b = body(c)
            assertEquals(model, 8000, b.getInt("max_tokens"))
            assertEquals(model, if (model in low) "low" else null, b.optJSONObject("output_config")?.getString("effort"))
            assertEquals(model, model in fallback, b.has("fallbacks"))
            assertEquals(model, model in fallback, "anthropic-beta" in AiWire.headers(c))
            assertEquals("转发的接口不加 $model", false, body(c.copy(baseUrl = "https://other.example")).has("fallbacks"))
        }
    }

    @Test
    fun openAiCompatibleRequestsCarryNoOutputLimit() {
        for (id in listOf("deepseek", "qwen", "kimi", "glm", "local")) assertEquals(id, false, body(of(id)).has("max_tokens"))
    }

    @Test
    fun referencePrices() {
        fun price(c: AiConfig) = AiPricing.reference(c)?.price
        val flash = AiPrice(2.0, 0.04, 8.0)
        val deepSeek = mapOf("deepseek-flash" to flash, "deepseek-v4-flash" to flash, "deepseek-v4-flash-0901" to flash, "DeepSeek-V4-Pro" to AiPrice(9.0, 0.30, 27.0),
            "deepseek-chat" to null, "deepseek-reasoner" to null, "deepseek-flash-0901" to null)
        for ((model, p) in deepSeek) {
            assertEquals(model, p, price(of("deepseek", model)))
            assertEquals("走转发也按 DeepSeek 的价 $model", p, price(of("deepseek", model, "https://other.example/v1")))
            assertEquals("自定义里填官方地址 $model", p, price(of("custom", model, "https://api.deepseek.com")))
            assertEquals("别家的 $model", null, price(of("custom", model, "https://other.example/v1")))
        }
        val claude = mapOf(
            "claude-fable-5-1" to Triple(10.0, 0.25, 50.0), "claude-fable-5" to Triple(10.0, 1.0, 50.0), "claude-opus-5-5" to Triple(4.0, 0.20, 20.0),
            "claude-opus-5" to Triple(5.0, 0.50, 25.0), "claude-opus-4-8" to Triple(5.0, 0.50, 25.0), "claude-opus-4-7" to Triple(5.0, 0.50, 25.0), "claude-opus-4-6" to Triple(5.0, 0.50, 25.0),
            "claude-sonnet-5-5" to Triple(2.0, 0.20, 10.0), "claude-sonnet-5" to Triple(2.0, 0.20, 10.0), "claude-sonnet-4-6" to Triple(3.0, 0.30, 15.0),
            "claude-haiku-5-5" to Triple(0.10, 0.01, 0.50), "claude-haiku-4-5" to Triple(1.0, 0.10, 5.0), "claude-mythos-5" to null, "claude-opus-5-5-20260901" to null,
        )
        for ((model, t) in claude)
            assertEquals(model, t?.let { AiPrice(it.first, it.second, it.third, usd = true, cacheWrite = it.first * 1.25) }, price(of("claude", model)))
        for (id in listOf("qwen", "kimi", "glm", "local", "device")) assertEquals(id, null, price(of(id)))
        val r = AiPricing.reference(of("deepseek", "deepseek-flash"))!!
        assertEquals(listOf("DeepSeek 官网价格页", "2026-10-25", "按高峰时段价估，闲时减半"), listOf(r.source, r.date, r.note))
        val k = AiPricing.reference(of("claude", "claude-opus-5-5"))!!
        assertEquals(listOf("Anthropic 官方价格", "2026-10-06", ""), listOf(k.source, k.date, k.note))
    }
}
