package com.xycs.lingyuereader.ai

/** 一家服务商的事实。[id] 是预设的名字（[AiPreset.id]）。 */
class ProviderFacts(
    val id: String,
    /** 应用默认使用的上下文规划预算（token）：可低于服务商公布的模型容量，以控制设定包发送量。 */
    val context: Int = AiModels.DEFAULT_CONTEXT,
    /** 官方接口的主机。 */
    val hosts: Set<String> = emptySet(),
    /** 流式时认 `stream_options: {include_usage: true}`：不认的可能回 400，只收核对过的。 */
    val streamUsage: Boolean = false,
)

/** 旧模型名还能不能用。 */
enum class Retired {
    /** 改了名，旧名暂时转到新模型。 */
    RENAMED,
    /** 已经停止服务。 */
    STOPPED,
}

/** 一个模型的事实。[name] 是小写的模型名。 */
class ModelFacts(
    val name: String,
    /** 能用 `thinking` 参数开关思考（只在官方接口上，见 [AiWire.switchableThinking]）。 */
    val switchableThinking: Boolean = false,
    /** 拒答时能让服务端自动换模型重答（只在官方接口上）。 */
    val refusalFallback: Boolean = false,
    val retired: Retired? = null,
    /** 内置参考价。 */
    val price: ReferencePrice? = null,
    /** 参考价也用在名字以 [name] 开头的（带日期的版本）。 */
    val priceByPrefix: Boolean = false,
)

/**
 * 各家服务商、各个模型的事实都在这一张表里：上下文、输出上限、能不能关思考、流里带不带用量、旧名、参考价。
 * 加模型、改价只改这里。请求里怎么用在 [AiWire]，怎么估钱在 [AiPricing]，选服务商在 [AiPresets]。
 * 查不到出处的不收：没列的模型什么参数都不多写、不估钱。手机上跑的模型另有一张（[DeviceModels]，连下载地址一起）。
 */
object AiModels {
    /** 没列的服务商（自定义）按多大的上下文算。 */
    const val DEFAULT_CONTEXT = 64_000

    /** Anthropic 接口必须写输出上限；别家不写，照服务商默认。 */
    const val MAX_OUTPUT = 8000

    private val PROVIDERS = listOf(
        // 1M 是服务商公布的模型容量；应用暂用 128K 估算写作设定包预算。
        ProviderFacts("deepseek", 128_000, setOf("api.deepseek.com"), streamUsage = true),
        // 百炼的兼容接口，后一个是国际站。
        ProviderFacts("qwen", 128_000, setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com"), streamUsage = true),
        ProviderFacts("kimi", 128_000),
        ProviderFacts("glm", 128_000),
        ProviderFacts("claude", 200_000, setOf("api.anthropic.com")),
        ProviderFacts("local", 32_000),
        // 没有预设，读者在“自定义”里填的。
        ProviderFacts("openai", hosts = setOf("api.openai.com"), streamUsage = true),
    )

    /**
     * 参考价：api-docs.deepseek.com 价格页（2026-10-25 查），人民币/百万 token；分高峰、闲时两档（闲时减半），这里按高峰价估。
     * 页上只列了 deepseek-flash（旧名 deepseek-v4-flash 也按它计）和 deepseek-v4-pro；没写 deepseek-chat，所以 deepseek-chat 不估。
     */
    private val FLASH_PRICE = deepSeekPrice(input = 2.0, cached = 0.04, output = 8.0)

    val DEEPSEEK = listOf(
        ModelFacts("deepseek-v4-pro", switchableThinking = true, price = deepSeekPrice(input = 9.0, cached = 0.30, output = 27.0)),
        ModelFacts("deepseek-flash", switchableThinking = true, price = FLASH_PRICE),
        ModelFacts("deepseek-v4-flash", switchableThinking = true, retired = Retired.RENAMED, price = FLASH_PRICE, priceByPrefix = true),
        ModelFacts("deepseek-chat", retired = Retired.STOPPED),
        ModelFacts("deepseek-reasoner", retired = Retired.STOPPED),
    )

    /**
     * 参考价：Anthropic 官方价格（2026-10-06 的价格表），美元/百万 token；缓存命中按价格表写的（Opus 5.5、Sonnet 5.5 为 $0.20，
     * Fable 5.1 为 $0.25，其余按输入价的一成），写入缓存（5 分钟）按输入价的 1.25 倍。
     */
    val CLAUDE = listOf(
        ModelFacts("claude-fable-5-1", refusalFallback = true, price = claudePrice(10.0, 0.25, 50.0)),
        ModelFacts("claude-fable-5", price = claudePrice(10.0, 1.0, 50.0)),
        ModelFacts("claude-opus-5-5", refusalFallback = true, price = claudePrice(4.0, 0.20, 20.0)),
        ModelFacts("claude-opus-5", refusalFallback = true, price = claudePrice(5.0, 0.50, 25.0)),
        ModelFacts("claude-opus-4-8", price = claudePrice(5.0, 0.50, 25.0)),
        ModelFacts("claude-opus-4-7", price = claudePrice(5.0, 0.50, 25.0)),
        ModelFacts("claude-opus-4-6", price = claudePrice(5.0, 0.50, 25.0)),
        ModelFacts("claude-sonnet-5-5", refusalFallback = true, price = claudePrice(2.0, 0.20, 10.0)),
        ModelFacts("claude-sonnet-5", price = claudePrice(2.0, 0.20, 10.0)),
        ModelFacts("claude-sonnet-4-6", price = claudePrice(3.0, 0.30, 15.0)),
        ModelFacts("claude-haiku-5-5", price = claudePrice(0.10, 0.01, 0.50)),
        ModelFacts("claude-haiku-4-5", price = claudePrice(1.0, 0.10, 5.0)),
    )

    /** Claude 5 一代（包括表里没列的）支持调思考力度。 */
    private val EFFORT = Regex("^claude-(opus|sonnet|haiku|fable|mythos)-5")

    fun context(provider: String): Int = PROVIDERS.firstOrNull { it.id == provider }?.context ?: DEFAULT_CONTEXT

    /** 流式时能不能要用量：按接口的主机认。 */
    fun streamUsage(host: String): Boolean = PROVIDERS.any { it.streamUsage && host in it.hosts }

    fun supportsEffort(model: String): Boolean = EFFORT.containsMatchIn(model.trim())

    /** DeepSeek 的模型，不分大小写；没列的为空。 */
    fun deepSeek(model: String): ModelFacts? = model.trim().lowercase().let { m -> DEEPSEEK.firstOrNull { it.name == m } }

    /** Claude 的模型，名字一字不差才算；没列的为空。 */
    fun claude(model: String): ModelFacts? = model.trim().let { m -> CLAUDE.firstOrNull { it.name == m } }

    /** [list] 里 [model] 的参考价，不分大小写；没有出处的为空。 */
    fun price(list: List<ModelFacts>, model: String): ReferencePrice? = model.trim().lowercase().let { m ->
        list.firstOrNull { it.name == m || (it.priceByPrefix && m.startsWith(it.name)) }?.price
    }

    private fun deepSeekPrice(input: Double, cached: Double, output: Double) =
        ReferencePrice(AiPrice(input, cached, output), "DeepSeek 官网价格页", "2026-10-25", "按高峰时段价估，闲时减半")

    private fun claudePrice(input: Double, cached: Double, output: Double) =
        ReferencePrice(AiPrice(input, cached, output, usd = true, cacheWrite = input * 1.25), "Anthropic 官方价格", "2026-10-06")
}
