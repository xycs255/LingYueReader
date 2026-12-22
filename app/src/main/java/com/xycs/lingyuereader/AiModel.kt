package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiBook
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiGloss
import com.xycs.lingyuereader.ai.AiHistoryItem
import com.xycs.lingyuereader.ai.AiPricing
import com.xycs.lingyuereader.ai.AiSession
import com.xycs.lingyuereader.ai.AiTask
import com.xycs.lingyuereader.ai.QuickAsk
import com.xycs.lingyuereader.ai.ReadPos
import com.xycs.lingyuereader.ai.UsageBook
import com.xycs.lingyuereader.ai.UsageStore
import com.xycs.lingyuereader.data.MarkColor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** 发给 AI 时说明是哪本书。 */
fun OpenBook.forAi(): AiBook = AiBook(entry.id, entry.title, entry.author, content)

/** AI 助手：设置、用量，和正在读的书（[book]）的对话——前情回顾、问这本书、划选提问（划选在 [WordsModel]）。 */
class AiModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val assistant: AiAssistant,
    private val usageStore: UsageStore,
    private val book: StateFlow<OpenBook?>,
    private val marks: MarksModel,
    private val message: (String?) -> Unit,
) {
    val config: StateFlow<AiConfig> = assistant.config
    val session: StateFlow<AiSession?> = assistant.session
    val gloss: StateFlow<AiGloss?> = assistant.gloss

    fun saveConfig(c: AiConfig) {
        // 不用本机模型了：放掉它占的内存。
        if (!c.onDevice) assistant.client.device?.release()
        assistant.saveConfig(c)
    }

    suspend fun test(c: AiConfig): String = assistant.test(c)

    // ---------- 用量 ----------

    /** AI 用量账本（按天、按作品、按功能；只有数字）。账本在锁里写盘时一起更新，几个请求同时结束也不会显示旧账。 */
    val usage: StateFlow<UsageBook> = usageStore.book

    init {
        scope.launch(io) { usageStore.load() }
        // 每发完一次请求记一笔（在发请求的线程上，写盘很小）；超过每天的提醒线提示一次，不会自动停。
        assistant.client.onUsage = { e ->
            val meter = e.meter
            val book = usageStore.add(meter?.workId.orEmpty(), meter?.feature ?: AiFeature.OTHER, e.usage, e.cost)
            val c = config.value
            val today = LocalDate.now()
            val spent = book.day(today).cost.inCny(c.usdRate)
            // 检查和记下“今天提醒过了”在账本的锁里一起做：几个请求同时越线也只提醒一次。
            if (c.dailyAlert > 0 && spent >= c.dailyAlert && usageStore.markAlerted(today)) {
                message("今天 AI 已经花了约 ¥${AiPricing.amount(spent)}，超过了你设的 ¥${AiPricing.plain(c.dailyAlert)}（不会自动停，用量页能看明细）")
            }
        }
    }

    /** 清除用量记录。 */
    fun clearUsage() {
        scope.launch(io) { usageStore.clear() }
    }

    // ---------- 对话 ----------

    private fun aiBook(): AiBook? = book.value?.forAi()

    /** 这本书的 AI 对话记录，新的在前。 */
    suspend fun history(): List<AiHistoryItem> {
        val id = book.value?.entry?.id ?: return emptyList()
        return withContext(io) { assistant.history(id).list() }
    }

    /** 打开一段旧对话，接着问。 */
    fun resume(id: String) {
        val aiBook = aiBook() ?: return
        scope.launch {
            val ok = withContext(io) { assistant.resume(aiBook, id) }
            if (!ok) message("这段对话打不开了")
        }
    }

    fun removeHistory(id: String) {
        val bookId = book.value?.entry?.id ?: return
        scope.launch(io) { assistant.history(bookId).remove(id) }
    }

    /** 把划选问 AI 的一段回答存成批注：选中的每段划上蓝线，回答记在最后一段上。 */
    fun saveAsNote(answer: String) {
        val task = session.value?.task as? AiTask.Selection ?: return
        val chapter = book.value?.content?.chapters?.getOrNull(task.chapter)
        if (chapter == null || task.pieces.isEmpty() || chapter.title != task.chapterTitle) {
            message("找不到原来选的那段文字，没能存成批注")
            return
        }
        task.pieces.forEachIndexed { i, p ->
            marks.addNote(task.chapter, p.block, p.start, p.end, if (i == task.pieces.lastIndex) "AI：" + answer.trim().take(2000) else "", MarkColor.BLUE)
        }
        message("已存为批注")
    }

    fun startRecap(chapterIndex: Int, block: Int, char: Int = Int.MAX_VALUE) {
        aiBook()?.let { assistant.startRecap(it, ReadPos(chapterIndex, block, char)) }
    }

    fun startAskBook(chapterIndex: Int, block: Int, char: Int = Int.MAX_VALUE) {
        aiBook()?.let { assistant.startAskBook(it, ReadPos(chapterIndex, block, char)) }
    }

    /** 和 AI 讨论一道思考题：只把当前阅读位置之前的正文发给它。 */
    fun discuss(question: String, chapterIndex: Int, block: Int, char: Int) {
        startAskBook(chapterIndex, block, char)
        ask(question)
    }

    fun ask(q: QuickAsk) = assistant.ask(q)

    fun ask(question: String) = assistant.ask(question)

    fun regenerateRecap() = assistant.recap()

    fun retry() = assistant.retry()

    fun close() = assistant.close()
}
