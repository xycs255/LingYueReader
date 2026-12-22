package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.WriteRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** 跑完一次任务：发出去的（[record]，“看 AI 收到了什么”）、AI 的原话、读出来的结果。 */
data class TaskOutcome<T>(val record: ContextRecord, val answer: String, val result: TaskResult<T>)

/**
 * 写作模式 v2 的 AI 任务怎么发：读原料、按任务组装（[WritingTask.build]）、发出去、读回答，
 * 每一次都记进作品的 AI 记录（ailog.json，带“看 AI 收到了什么”的摘要，见 [ContextRecord.summary]）。
 * 发请求还是走 [AiAssistant]（连接、重试、记用量都在 [AiClient]），这里只管拼和读。
 * 写作台（[com.xycs.lingyuereader.WritingDesk]）的要点、待收块、选中改都走它；旧的写正文路径照旧。
 */
class WritingTaskRunner(
    private val store: WorkStore,
    private val ai: AiAssistant,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _last = MutableStateFlow<ContextRecord?>(null)

    /** 最近一次组装好的请求（发没发出去、成没成都有）：“看 AI 收到了什么”看这一份的原文。 */
    val last: StateFlow<ContextRecord?> = _last.asStateFlow()

    /** 只组装不发：看这次会发什么。[text] 是这一章现在的正文（空着读存盘的）。 */
    suspend fun <T> prepare(task: WritingTask<T>, workId: String, chapterId: String, text: String? = null): ContextRecord =
        withContext(Dispatchers.IO) {
            val config = ai.currentConfig
            task.build(WritingContext.gather(store, workId, chapterId, text, config.onDevice), config)
        }

    /**
     * 跑一次 [task]：组装、发出、读回答。[onText] 是流式出来的字（写正文的接进待收块）。
     * [onRecord] 在组装好、发出去之前调一次（写作台写着的时候就能看“AI 收到了什么”）。
     * 发不出去（连不上、服务商报错、超过模型上限）抛 [AiException]；回答读不懂不抛，在 [TaskOutcome.result] 里。
     */
    suspend fun <T> run(
        task: WritingTask<T>, workId: String, chapterId: String, text: String? = null,
        onRecord: (ContextRecord) -> Unit = {}, onText: (String) -> Unit = {},
    ): TaskOutcome<T> {
        val config = ai.currentConfig
        val (record, sampling) = withContext(Dispatchers.IO) {
            val src = WritingContext.gather(store, workId, chapterId, text, config.onDevice)
            task.build(src, config) to if (task.prose) ProseSampling(src.assist.temperature, src.assist.thinking) else task.kind.sampling
        }
        _last.value = record
        onRecord(record)
        // 自定义服务商不知道模型多大、本机模型另有截断，不拦（同 WritingAi.checkFits）。
        if (!config.onDevice && config.preset != AiPresets.CUSTOM && record.inputTokens + task.output > config.contextTokens) {
            throw AiException("资料太多，超过模型上限：这次要发约 ${record.inputTokens} token，${config.providerLabel} 按 ${config.contextTokens} token 算。没有发送")
        }
        val meter = AiMeter(task.feature, workId)
        var end: AiEnd? = null
        val answer = try {
            withContext(meter) { ai.ask(record.system, record.user, task.whole, sampling, onEnd = { end = it }, onText = onText) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log(record, "出错：" + (e.message ?: e.javaClass.simpleName), meter)
            throw e
        }
        log(record, answer, meter, end)
        // 没写完就停了：读出来的照给，先说一声没写完。
        val result = task.parse(answer, record).let { r -> end?.let { r.copy(problems = listOf(it.problem) + r.problems) } ?: r }
        return TaskOutcome(record, answer, result)
    }

    /** 记进 AI 记录；记不下（作品删了、写盘失败）不耽误这次的结果。 */
    private suspend fun log(record: ContextRecord, text: String, meter: AiMeter, end: AiEnd? = null) = withContext(Dispatchers.IO) {
        runCatching {
            val usage = meter.usage.takeIf { !it.isEmpty }
            store.addAiLog(record.workId, WriteRecord(
                id = java.util.UUID.randomUUID().toString(), at = now(), chapterId = record.chapterId, chapterTitle = record.chapterTitle,
                kind = record.task, ask = record.ask, text = text, usage = usage, cost = usage?.let { meter.cost }, context = record.summary(), end = end,
            ))
        }
    }
}
