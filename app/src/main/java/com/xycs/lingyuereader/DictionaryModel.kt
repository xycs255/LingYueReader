package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.ModelPhase
import com.xycs.lingyuereader.dict.DictKey
import com.xycs.lingyuereader.dict.DictKeyStore
import com.xycs.lingyuereader.dict.DictPack
import com.xycs.lingyuereader.dict.DictPackException
import com.xycs.lingyuereader.dict.DictPacks
import com.xycs.lingyuereader.dict.DictSettings
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.dict.OnlineDictException
import com.xycs.lingyuereader.dict.OnlineDicts
import com.xycs.lingyuereader.dict.PinyinAnnotator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 下载的中文词典：装着哪些（id → 版本）、各占多大、正在下哪本、出错的原因。 */
data class PackState(
    val installed: Map<String, String> = emptyMap(),
    val sizes: Map<String, Long> = emptyMap(),
    val task: PackTask? = null,
    val error: PackError? = null,
) {
    /** 装着、但仓库里换了新版。 */
    fun outdated(pack: DictPack): Boolean = installed[pack.id]?.let { it != pack.version } == true
}

data class PackTask(val pack: String, val phase: ModelPhase, val done: Long = 0, val total: Long = 0) {
    val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    val status: String get() = if (phase == ModelPhase.DOWNLOAD) "下载中 ${(fraction * 100).toInt()}%" else "正在装……"
}

data class PackError(val pack: String, val message: String)

/** 词典：下载中文词典、导入、开关、次序，词条里的图片和样式，注音用的字表。查词在 [WordsModel]。 */
class DictionaryModel(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val dictionaries: Dictionaries,
    private val registry: TaskRegistry,
    /** 读者选的文件叫什么（见 [Library.describe]）。 */
    private val describe: (List<Uri>) -> List<Library.Picked>,
    private val message: (String?) -> Unit,
    private val keyStore: DictKeyStore = DictKeyStore(app),
    private val online: OnlineDicts = OnlineDicts(),
) {
    /** 装好、删掉、开关了一本以后：正开着的查词面板再查一遍；由 [AppViewModel] 接上。 */
    var changed: () -> Unit = {}

    private val _packs = MutableStateFlow(PackState())
    val packs: StateFlow<PackState> = _packs.asStateFlow()

    private val _settings = MutableStateFlow(DictSettings())
    val settings: StateFlow<DictSettings> = _settings.asStateFlow()

    fun reload() {
        scope.launch { reread() }
    }

    private suspend fun reread() {
        val packs = dictionaries.packs
        val (settings, installed, sizes) = withContext(io) {
            val installed = dictionaries.installedPacks().associateWith { packs.version(it).orEmpty() }
            Triple(dictionaries.settings(), installed, installed.keys.associateWith(packs::size))
        }
        _settings.value = settings
        _packs.update { it.copy(installed = installed, sizes = sizes) }
    }

    // ---------- 下载的中文词典 ----------

    /** 下载一本（读者点了才联网），装好就能查。 */
    fun download(pack: DictPack) {
        if (registry.blocker(TaskKind.DICT_PACK) != null) return
        _packs.update { it.copy(task = PackTask(pack.id, ModelPhase.DOWNLOAD), error = null) }
        registry.launch(scope, TaskKind.DICT_PACK, pack.title) {
            fun mine(change: (PackState) -> PackState) {
                if (current) _packs.update(change)
            }
            try {
                dictionaries.packs.download(pack) { phase, done, total ->
                    val now = PackTask(pack.id, phase, done, total)
                    mine { it.copy(task = now) }
                    progress(now.fraction)
                }
                withContext(io) { turnOn(pack) }
                reread()
                mine { it.copy(task = null) }
                message("「${pack.title}」装好了，长按就能查")
                changed()
            } catch (e: CancellationException) {
                mine { it.copy(task = null) }
                throw e
            } catch (e: Exception) {
                mine { it.copy(task = null, error = PackError(pack.id, (e as? DictPackException)?.message ?: "没有装成：${e.message ?: "写入出错"}")) }
            }
        }
    }

    /** 以前关掉、删掉过又重新装的：装了就是要用。 */
    private fun turnOn(pack: DictPack) {
        if (pack.id in dictionaries.settings().packsOff) dictionaries.setEnabled(pack.id, true)
    }

    /** 取消下载：下了的部分留着，下次接着下。 */
    fun cancelDownload() {
        registry.cancel(TaskKind.DICT_PACK)
        _packs.update { it.copy(task = null) }
    }

    /** 出处和授权全文（教育部的《使用說明》要完整保留）。没装的给一两句的。 */
    suspend fun notes(): List<Pair<String, String>> = withContext(io) {
        DictPacks.ALL.map { it.title to (dictionaries.packs.note(it.id) ?: it.credit) }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        registry.launch(scope, TaskKind.DICTIONARIES) {
            val result = withContext(io) {
                runCatching {
                    val resolver = app.contentResolver
                    // 在电脑上下好的数据包（.zip）也从这里选。
                    val (zips, dicts) = describe(uris).partition { it.name.endsWith(".zip", ignoreCase = true) }
                    val added = mutableListOf<String>()
                    val failed = mutableListOf<String>()
                    for (zip in zips) try {
                        val pack = resolver.openInputStream(zip.uri)!!.use { dictionaries.packs.import(it) }
                        // 下不动才改用文件的：装好了就不用再下。
                        if (_packs.value.task?.pack == pack.id) withContext(Dispatchers.Main) { cancelDownload() }
                        turnOn(pack)
                        added += pack.title
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed += "${zip.name}（${e.message ?: "无法读取"}）"
                    }
                    val r = if (dicts.isEmpty()) Dictionaries.ImportResult(emptyList(), emptyList()) else dictionaries.import(dicts) { p -> resolver.openInputStream(p.uri)!! }
                    Dictionaries.ImportResult(added + r.added, failed + r.failed)
                }.onFailure { if (it is CancellationException) throw it }
            }
            reread()
            changed()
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
            reread()
            changed()
        }
    }

    fun setChars(enabled: Boolean) {
        change { dictionaries.setChars(enabled) }
    }

    fun setEnglish(enabled: Boolean) {
        change { dictionaries.setEnglish(enabled) }
    }

    fun dismissOffer() {
        change { dictionaries.dismissOffer() }
    }

    // ---------- 查不到时接着查 ----------

    fun setAutoFollow(auto: Boolean) {
        change { dictionaries.setFollow(dictionaries.settings().follow.copy(auto = auto)) }
    }

    fun setFollowSource(source: FollowSource, on: Boolean) {
        change { dictionaries.settings().follow.let { dictionaries.setFollow(it.copy(off = if (on) it.off - source.id else it.off + source.id)) } }
    }

    private val _keys = MutableStateFlow(keyStore.load())
    val keys: StateFlow<Map<FollowSource, DictKey>> = _keys.asStateFlow()

    fun saveKey(source: FollowSource, key: DictKey) {
        keyStore.save(source, key)
        _keys.value = keyStore.load()
    }

    /** 拿一个常见词试查：通了返回空，不通返回原因。 */
    suspend fun tryKey(source: FollowSource, key: DictKey): String? = try {
        if (online.ask(source, SAMPLE, key) != null) null else "连上了，但没查到“$SAMPLE”，过一会儿再试"
    } catch (e: OnlineDictException) {
        e.message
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

    companion object {
        /** 试查用的词。 */
        const val SAMPLE = "踌躇"
    }
}
