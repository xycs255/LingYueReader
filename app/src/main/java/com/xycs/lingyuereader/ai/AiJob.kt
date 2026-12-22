package com.xycs.lingyuereader.ai

/**
 * AI 做的每一种活，一行一种：用量记在哪个功能上（[feature]）、要不要先思考（[think]）。这两件事只在这里声明，发请求的地方只说自己是哪种活。
 *
 * 官方 DeepSeek V4 默认开着思考，思考的 token 按输出价计费、也算进输出上限。查词、改写检索词、摘要、翻译、从原文里摘人物这类小活
 * 用不着先想，关掉（[sampling]，只在认得开关的模型上写，见 [AiWire.switchableThinking]，别的请求体一个字不变）；
 * 问答、体检审读、开书排章这类要推理的照服务商默认。
 * 写正文的几种（[WRITE]、[REWRITE]、[EDIT]）想不想、温度多少由作品设置定（[WritingTask.prose]），不看这里的 [think]。
 */
enum class AiJob(val feature: AiFeature, val think: Boolean) {
    // ---------- 阅读 ----------
    /** 划选问 AI、问这本书，前情提要后面接着问的也算。 */
    ANSWER(AiFeature.ASK, think = true),
    /** 查词面板里的 AI 释义。 */
    GLOSS(AiFeature.ASK, think = false),
    /** 问这本书之前把问题改写成检索词。 */
    KEYWORDS(AiFeature.ASK, think = false),
    /** 前情提要。 */
    RECAP(AiFeature.ASK, think = false),
    /** 读书笔记、伴读、讲书稿。 */
    STUDY(AiFeature.READING, think = true),
    /** 章节速读：每章几十字的摘要。 */
    CHAPTER_GIST(AiFeature.READING, think = false),
    /** 人物表。 */
    CHARACTERS(AiFeature.READING, think = false),
    /** 生词本的例句、补释义。 */
    VOCABULARY(AiFeature.READING, think = false),
    TRANSLATE(AiFeature.TRANSLATE, think = false),

    // ---------- 写作 ----------
    /** 写要点（写下一个、写完剩下的）。 */
    WRITE(AiFeature.INLINE, think = true),
    /** 重写待收块。 */
    REWRITE(AiFeature.DRAFT, think = true),
    /** 选中改。 */
    EDIT(AiFeature.EDIT, think = true),
    /** 给我 3 个走向、排章纲。 */
    PLAN(AiFeature.PLAN, think = true),
    /** 章节摘要。 */
    CHAPTER_SUMMARY(AiFeature.PLAN, think = false),
    /** 体检：对照状态、读者快检。 */
    CHECK(AiFeature.REVIEW, think = true),
    /** 收尾：摘要和状态更新、从改稿学、整理前情。都是从写好的正文里摘，结果作者逐条确认。 */
    WRAP_UP(AiFeature.SYNC, think = false),
    /** 从正文里整理人物。 */
    PEOPLE(AiFeature.PACK, think = false),
    /** 从写作规范里整理检查规则。 */
    RULES(AiFeature.PACK, think = true),
    /** 开书时起草设定。 */
    OPEN_BOOK(AiFeature.SETTING, think = true),
    /** 设定文档的起草、按要求改、精简：要完整的一份文档，思考会吃掉输出上限。 */
    SETTING_DOC(AiFeature.SETTING, think = false),
    ;

    /** 随请求带的采样：要思考的什么都不写（空），不要的只写关思考，不带温度。 */
    val sampling: ProseSampling? get() = if (think) null else ProseSampling(temperature = null, thinking = false)
}
