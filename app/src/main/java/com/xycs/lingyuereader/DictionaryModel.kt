package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.dict.DictSettings
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.PinyinAnnotator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 词典：导入、开关、次序，词条里的图片和样式，注音用的字表。查词在 [WordsModel]。 */
class DictionaryModel(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val dictionaries: Dictionaries,
    private val registry: TaskRegistry,
    /** 读者选的文件叫什么（见 [Library.describe]）。 */
    private val describe: (List<Uri>) -> List<Library.Picked>,
    private val message: (String?) -> Unit,
) {
    private val _settings = MutableStateFlow(DictSettings())
    val settings: StateFlow<DictSettings> = _settings.asStateFlow()

    fun reload() {
        scope.launch { _settings.value = withContext(io) { dictionaries.settings() } }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        registry.launch(scope, TaskKind.DICTIONARIES) {
            val result = withContext(io) {
                runCatching {
                    val resolver = app.contentResolver
                    dictionaries.import(describe(uris)) { p -> resolver.openInputStream(p.uri)!! }
                }
            }
            reload()
            message(result.fold(
                { r ->
                    buildString {
                        if (r.added.isNotEmpty()) append("已导入：${r.added.joinToString("、")}")
                        if (r.failed.isNotEmpty()) {
                            if (isNotEmpty()) append("；")
                            append("导入失败：${r.failed.joinToString("、")}")
                        }
                    }
                },
                { "导入失败：${it.message}" },
            ))
        }
    }

    /** 改词典的开关、次序、删词典：写不进去（磁盘满、上次恢复还没撤销完）时说一声，不让它把应用带崩。 */
    private fun change(change: () -> Unit) {
        scope.launch(io) {
            runCatching(change).onFailure { message("词典没有改成：${it.message ?: "写入出错"}") }
            reload()
        }
    }

    fun setBuiltinEnabled(enabled: Boolean) {
        change { dictionaries.setBuiltinEnabled(enabled) }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        change { dictionaries.setEnabled(id, enabled) }
    }

    fun move(id: String, up: Boolean) {
        change { dictionaries.move(id, up) }
    }

    fun remove(id: String) {
        change { dictionaries.remove(id) }
    }

    // ---------- 词条用到的 ----------

    fun resource(dictId: String, path: String): ByteArray? = dictionaries.resource(dictId, path)

    private var annotator: PinyinAnnotator? = null

    /** 注音用的拼音标注器；第一次要读字表，较慢。 */
    suspend fun pinyinAnnotator(): PinyinAnnotator? = annotator ?: withContext(io) {
        runCatching { dictionaries.pinyinAnnotator() }.getOrNull()
    }?.also { annotator = it }

    fun styles(dictId: String): List<String> = dictionaries.looseStyles(dictId)
}
