package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.ReplaceRule
import com.xycs.lingyuereader.data.TextRules
import com.xycs.lingyuereader.tts.ReadAloud
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** 净化与分章规则：一本书自己的，和对所有书生效的。 */
class RulesModel(
    private val scope: CoroutineScope,
    private val dispatchers: AppDispatchers,
    private val library: Library,
    private val registry: TaskRegistry,
    private val shelf: ShelfModel,
    private val jumps: PageJumps,
    /** 正打开着、正在听、手上还留着 AI 结果的那几本：改了全局规则现在就要重新加载。 */
    private val live: () -> Set<String>,
    private val contentChanged: (String) -> Unit,
    private val message: (String?) -> Unit,
) {
    suspend fun of(id: String): TextRules = withContext(dispatchers.io) { library.rules(id) }

    /** 对所有书生效的净化规则。 */
    suspend fun global(): List<ReplaceRule> = withContext(dispatchers.io) { library.globalRules.read() }

    /** 保存对所有书生效的规则；各书下次打开时才重新整理，正打开着、正在听的那几本现在就重新加载。 */
    fun saveGlobal(rules: List<ReplaceRule>, onSaved: () -> Unit) {
        registry.launch(scope, TaskKind.GLOBAL_RULES) {
            val open = live()
            val books = shelf.books.value
            val result = withContext(dispatchers.io) {
                runCatching { if (library.saveGlobalRules(rules)) books.filter { it.id in open && library.usesGlobalRules(it) } else emptyList() }
            }
            result.onSuccess { changed ->
                changed.forEach { contentChanged(it.id) }
                onSaved()
            }
            message(result.fold({ "已保存，各书下次打开时重新整理" }, { "保存失败：${it.message}" }))
        }
    }

    /** 这本书每行定宽折断时折在多宽（汉字算 2），不是这种排法为空。 */
    suspend fun wrappedAt(entry: BookEntry): Int? = withContext(dispatchers.io) { library.wrappedAt(entry) }

    /** 来源文件全文（净化规则预览用）。 */
    suspend fun sourceText(entry: BookEntry): String = withContext(dispatchers.io) { library.sourceTexts(entry).joinToString("\n") }

    /** 按 [rules] 试分章，返回章名列表。正则太慢时抛 RegexTooSlowException；取消时不再等正则跑完。 */
    suspend fun previewChapters(entry: BookEntry, rules: TextRules): List<String> =
        runInterruptible(dispatchers.default) { library.previewWith(entry, rules).chapters.map { it.title } }

    /** [page] 是从哪一页保存的（见 [PageJumps]）：存好了返回；整理期间已经离开那一页的，只提示。 */
    fun save(entry: BookEntry, rules: TextRules, page: Long? = null) {
        val from = page ?: jumps.here
        registry.launch(scope, TaskKind.BOOK_RULES, entry.title) {
            // 正听着这本：先停下、把听到的位置存好再换。不然停下时按旧段号存的那一次会落在换好的进度后面，把它盖回去。
            if (ReadAloud.state.value?.bookId == entry.id) {
                ReadAloud.stop()
                ReadAloud.flushSaves()
            }
            val result = withContext(dispatchers.io) { runCatching { library.saveRules(entry, rules) } }
            shelf.load()
            if (result.isSuccess) contentChanged(entry.id)
            message(result.fold({ "已按新规则重新整理：${it.chapters.size} 章" }, { "保存失败：${it.message}" }))
            // 整理期间读者可能已经离开规则页（比如打开了这本书）：只在这一页还在最上面时才返回。
            if (result.isSuccess && jumps.top == Screen.BookRules(entry.id)) jumps.backFrom(from)
        }
    }
}
