package com.xycs.lingyuereader

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ChineseConvert
import com.xycs.lingyuereader.data.FontStore
import com.xycs.lingyuereader.data.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SettingsModelTest {
    private val bench = ModelBench()
    private var reopened = 0
    private val settings = SettingsModel(
        bench.app, bench.scope, bench.io, bench.prefs, FontStore(File(bench.app.filesDir, "bench-fonts").apply { deleteRecursively() }),
        bench.library::describe, bench.message, convertChanged = { reopened++ },
    )

    @Test
    fun onlyAScriptChangeReopensTheBook() {
        settings.update { it.copy(fontSize = it.fontSize + 1) }
        assertEquals(0, reopened)
        settings.update { it.copy(chineseConvert = ChineseConvert.TO_TRADITIONAL) }
        settings.update { it.copy(chineseConvert = ChineseConvert.TO_TRADITIONAL) }
        assertEquals(1, reopened)
        assertEquals(settings.reader.value, Prefs(bench.app).settings())
    }

    @Test
    fun settingsPutBackByARestoreAreReadAgain() {
        val before = settings.reader.value.fontSize
        bench.prefs.saveSettings(settings.reader.value.copy(fontSize = before + 3))
        assertEquals(before, settings.reader.value.fontSize)
        runBlocking { settings.reload() }
        assertEquals(before + 3, settings.reader.value.fontSize)
    }

    @Test
    fun anImportedFontIsUsedAtOnceAndLetGoWhenDeleted() {
        val font = File("src/test/resources/testfonts").listFiles()!!.first { it.extension in setOf("ttf", "otf") }
        settings.importFonts(listOf(Uri.fromFile(font), bench.file("假的.ttf", "不是字体")))
        val name = settings.fonts.value.single()
        assertEquals(name, settings.reader.value.font)
        assertEquals(listOf("有 1 个文件不是 TTF/OTF 字体，没有导入"), bench.said)
        settings.deleteFont(name)
        assertEquals("", settings.reader.value.font)
        assertEquals(emptyList<String>(), settings.fonts.value)
    }
}
