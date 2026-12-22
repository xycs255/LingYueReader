package com.xycs.lingyuereader

import android.app.Application
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import com.xycs.lingyuereader.data.Appearance
import com.xycs.lingyuereader.data.FontStore
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.reminder.GoalReminder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 阅读设置、应用外观、导入的字体。[convertChanged]：换了繁简转换方向，打开着的书要重新打开。 */
class SettingsModel(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val prefs: Prefs,
    private val fontStore: FontStore,
    /** 读者选的文件叫什么（见 [Library.describe]）。 */
    private val describe: (List<Uri>) -> List<Library.Picked>,
    private val message: (String?) -> Unit,
    private val convertChanged: () -> Unit,
) {
    private val _reader = MutableStateFlow(prefs.settings())
    val reader: StateFlow<ReaderSettings> = _reader.asStateFlow()

    private val _appearance = MutableStateFlow(prefs.appearance())
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    private val _fonts = MutableStateFlow(fontStore.list())
    val fonts: StateFlow<List<String>> = _fonts.asStateFlow()
    private val fontFamilies = HashMap<String, FontFamily>()

    fun update(transform: (ReaderSettings) -> ReaderSettings) {
        val before = _reader.value.chineseConvert
        val goalBefore = _reader.value.dailyGoal to _reader.value.goalReminder
        _reader.update(transform)
        prefs.saveSettings(_reader.value)
        if (_reader.value.dailyGoal to _reader.value.goalReminder != goalBefore) GoalReminder.schedule(app)
        if (_reader.value.chineseConvert != before) convertChanged()
    }

    fun updateAppearance(transform: (Appearance) -> Appearance) {
        val next = transform(_appearance.value)
        if (next == _appearance.value) return
        _appearance.value = next
        prefs.saveAppearance(next)
    }

    /** 从备份恢复以后重读；恢复可能换掉了同名的字体。 */
    suspend fun reload() {
        synchronized(fontFamilies) { fontFamilies.clear() }
        _fonts.value = withContext(io) { fontStore.list() }
        _reader.value = prefs.settings()
        _appearance.value = prefs.appearance()
    }

    // ---------- 字体 ----------

    /** 导入字体并直接选用最后一个。 */
    fun importFonts(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val resolver = app.contentResolver
            val results = withContext(io) {
                describe(uris).map { p -> runCatching { fontStore.import(p.name, resolver.openInputStream(p.uri)!!) } }
            }
            _fonts.value = withContext(io) { fontStore.list() }
            results.lastOrNull { it.isSuccess }?.getOrNull()?.let { name -> update { it.copy(font = name) } }
            val failed = results.count { it.isFailure }
            if (failed > 0) message("有 $failed 个文件不是 TTF/OTF 字体，没有导入")
        }
    }

    fun deleteFont(name: String) {
        if (_reader.value.font == name) update { it.copy(font = "") }
        synchronized(fontFamilies) { fontFamilies.remove(name) }
        scope.launch { _fonts.value = withContext(io) { fontStore.delete(name); fontStore.list() } }
    }

    /** 画书摘卡片用的字体：导入的字体，或按设置用衬线/无衬线。 */
    fun cardTypeface(settings: ReaderSettings): Typeface =
        fontStore.file(settings.font)?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() }
            ?: if (settings.serif) Typeface.SERIF else Typeface.SANS_SERIF

    /** 设置里选的导入字体；文件不在了返回空（退回内置字体）。 */
    fun fontFamily(name: String): FontFamily? {
        if (name.isEmpty()) return null
        synchronized(fontFamilies) {
            fontFamilies[name]?.let { return it }
            val file = fontStore.file(name) ?: return null
            return FontFamily(Font(file)).also { fontFamilies[name] = it }
        }
    }
}
