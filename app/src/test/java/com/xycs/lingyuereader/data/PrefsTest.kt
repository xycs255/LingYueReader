package com.xycs.lingyuereader.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PrefsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs(context)

    @Before
    fun clearPreferences() {
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun wrongTypeInBackupDoesNotChangeAnySettings() {
        prefs.saveSettings(ReaderSettings(fontSize = 23f, lineHeight = 1.9f))
        val malformed = JSONObject()
            .put("lineHeight", JSONObject().put("f", 2.5))
            .put("fontSize", JSONObject().put("s", "bad"))

        val error = runCatching { prefs.importJson(malformed) }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertTrue(error?.message.orEmpty().contains("fontSize"))
        assertEquals(23f, prefs.settings().fontSize, 0f)
        assertEquals(1.9f, prefs.settings().lineHeight, 0f)
    }

    @Test
    fun validBackupImportsKnownKeysAndSkipsUnknownFutureKeys() {
        prefs.importJson(
            JSONObject()
                .put("fontSize", JSONObject().put("f", 21.5))
                .put("shelf.list", JSONObject().put("b", true))
                .put("ui.mode", JSONObject().put("s", "DARK"))
                .put("future.setting", JSONObject().put("s", "skip me")),
        )

        assertEquals(21.5f, prefs.settings().fontSize, 0f)
        assertTrue(prefs.shelf().list)
        assertEquals(ThemeMode.DARK, prefs.appearance().mode)
        assertFalse(context.getSharedPreferences("reader", Context.MODE_PRIVATE).contains("future.setting"))
    }

    @Test
    fun exportedCurrentSettingsRoundTripThroughValidatedImport() {
        val settings = ReaderSettings(
            fontSize = 22f, lineHeight = 1.4f, paragraphSpacing = 0.2f, serif = false,
            theme = ReaderTheme.NIGHT, keepScreenOn = false, tapToTurn = false,
            pageMode = PageMode.SLIDE, volumeKeys = false, brightness = 0.5f,
            fullscreen = true, autoNight = false, ttsRate = 1.4f, ambientLight = false,
            eveningWarmth = false, breakReminder = false, indent = false, justify = false,
            chineseConvert = ChineseConvert.TO_TRADITIONAL, font = "my.ttf", autoScrollLines = 23f,
            ttsVoice = "zh", eInk = true, dailyGoal = 25, goalReminder = false,
            pinyin = true, twoPage = false, margin = 32f, letterSpacing = 0.1f,
            customBackground = 0xFF123456.toInt(), customText = 0xFF654321.toInt(),
            tapZones = TapZones.ONE_HAND, orientation = ReadingOrientation.LANDSCAPE, pageEdges = false, boldText = true,
        )
        val appearance = Appearance(
            mode = ThemeMode.DARK, monet = true, accent = 0xFF123456.toInt(),
            paletteStyle = PaletteStyle.VIBRANT, blur = false, liquidGlass = false,
            floatingBar = false, transition = PageTransition.FADE, scale = 0.9f,
        )
        val shelf = ShelfPrefs(sort = ShelfSort.TITLE, list = true, groups = listOf("在读"), group = "在读")
        prefs.saveSettings(settings)
        prefs.saveAppearance(appearance)
        prefs.saveShelf(shelf)
        val backup = prefs.exportJson()
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()

        prefs.importJson(backup)

        assertEquals(settings, prefs.settings())
        assertEquals(appearance, prefs.appearance())
        assertEquals(shelf, prefs.shelf())
    }

    /** 还什么都没存过的新安装：“深色模式时用夜间背景”直接认应用的深色。 */
    @Test
    fun freshInstallFollowsTheAppDarkMode() {
        val fresh = Prefs(context).settings()
        assertTrue(fresh.autoNight)
        assertFalse(fresh.autoNightSystemOnly)
        // 迁移只做一次：之后再建 Prefs 也不会把新安装当成老用户。
        Prefs(context).saveAppearance(Appearance(mode = ThemeMode.DARK))
        assertFalse(Prefs(context).settings().autoNightSystemOnly)
    }

    /** 升级上来的老用户（已经存过设置、还没有设置版本）：照旧只认系统深色，开关的值不动。 */
    @Test
    fun upgradeKeepsTheOldSystemOnlyBehaviour() {
        val sp = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        sp.edit().putString("ui.mode", ThemeMode.DARK.name).putFloat("fontSize", 21f).commit()
        val upgraded = Prefs(context).settings()
        assertTrue(upgraded.autoNight)
        assertTrue(upgraded.autoNightSystemOnly)
        assertEquals(21f, upgraded.fontSize, 0f)

        // 自己关掉过的照旧是关的；关着时认哪个都不换墨夜，迁移 2 把只认系统深色改回跟着应用（键还在）。
        sp.edit().clear().putBoolean("autoNight", false).commit()
        val off = Prefs(context).settings()
        assertFalse(off.autoNight)
        assertFalse(off.autoNightSystemOnly)
        assertTrue(sp.contains("autoNightSystemOnly"))
    }

    /** 老用户自己动过一次开关就改成新的认法，以后再打开也不会被迁移改回去。 */
    @Test
    fun touchingTheSwitchOnceMovesToTheNewBehaviour() {
        val sp = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        // 手动选了深色的老用户（跟随系统的两种认法一样，迁移时就改回来了）。
        sp.edit().putString("theme", ReaderTheme.PAPER.name).putString("ui.mode", ThemeMode.DARK.name).commit()
        val p = Prefs(context)
        assertTrue(p.settings().autoNightSystemOnly)
        p.saveSettings(p.settings().copy(autoNight = true, autoNightSystemOnly = false))
        assertFalse(Prefs(context).settings().autoNightSystemOnly)
        assertFalse(Prefs(context).settings().autoNightSystemOnly)
    }

    /** 备份里带着这一项，恢复到新手机上行为一样；老备份没有这一项也能导入。 */
    @Test
    fun backupCarriesTheNightSetting() {
        val sp = context.getSharedPreferences("reader", Context.MODE_PRIVATE)
        sp.edit().putString("theme", ReaderTheme.PAPER.name).putString("ui.mode", ThemeMode.LIGHT.name).commit()
        val p = Prefs(context)
        val exported = p.exportJson()
        assertTrue(exported.getJSONObject("autoNightSystemOnly").getBoolean("b"))
        sp.edit().clear().commit()
        val restored = Prefs(context)
        restored.importJson(exported)
        assertTrue(restored.settings().autoNightSystemOnly)
        restored.importJson(JSONObject().put("autoNightSystemOnly", JSONObject().put("b", false)))
        assertFalse(restored.settings().autoNightSystemOnly)
        restored.importJson(JSONObject().put("fontSize", JSONObject().put("f", 20.0)))
        assertFalse(restored.settings().autoNightSystemOnly)
    }

    /** 新安装以后恢复旧版本的备份（没有设置版本，带着“深色模式时用夜间背景”）：和升级上来的老用户一样，照旧只认系统深色。 */
    @Test
    fun restoringAnOldBackupKeepsTheOldSystemOnlyBehaviour() {
        val fresh = Prefs(context)
        assertFalse(fresh.settings().autoNightSystemOnly)
        val old = JSONObject()
            .put("autoNight", JSONObject().put("b", true))
            .put("fontSize", JSONObject().put("f", 21.0))
            .put("ui.mode", JSONObject().put("s", ThemeMode.DARK.name))
        fresh.importJson(old)
        assertTrue(fresh.settings().autoNight)
        assertTrue(fresh.settings().autoNightSystemOnly)
        // 新版本导出的备份（记着设置版本）：照备份里的，不补。
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        val again = Prefs(context)
        val exported = again.exportJson()
        assertTrue(exported.has("prefs.version"))
        again.importJson(exported.put("autoNight", JSONObject().put("b", true)))
        assertFalse(again.settings().autoNightSystemOnly)
    }

    // ---------- 设置版本 2：改了默认值，老用户不动 ----------

    private val sp get() = context.getSharedPreferences("reader", Context.MODE_PRIVATE)

    /** 新安装：远眺提醒、跟随环境光默认关，其余照旧；不往盘上写整套设置。 */
    @Test
    fun freshInstallGetsTheNewQuietDefaults() {
        val fresh = Prefs(context).settings()
        assertFalse(fresh.breakReminder)
        assertFalse(fresh.ambientLight)
        assertEquals(ReaderSettings(), fresh)
        assertTrue(fresh.eveningWarmth)
        assertTrue(fresh.autoNight)
        assertEquals(PageMode.SCROLL, fresh.pageMode)
        assertEquals(setOf("prefs.version"), sp.all.keys)
        assertEquals(2, sp.getInt("prefs.version", 0))
    }

    /** 升级上来、从没动过阅读设置的老用户（只存过界面外观、书架）：改了默认的两项钉成原来的“开”，读出来和以前一样。 */
    @Test
    fun upgradedUserWhoNeverTouchedReaderSettingsKeepsTheOldDefaults() {
        sp.edit().putString("ui.mode", ThemeMode.LIGHT.name).putBoolean("shelf.list", true).commit()
        val s = Prefs(context).settings()
        assertTrue(s.breakReminder)
        assertTrue(s.ambientLight)
        assertTrue(sp.getBoolean("breakReminder", false))
        assertTrue(sp.getBoolean("ambientLight", false))
        // 其余的键还是没存，照常读默认。
        assertFalse(sp.contains("fontSize"))
    }

    /** 装过设置版本 1、什么都没改过的（文件里只有版本号）也算老用户。 */
    @Test
    fun versionOneInstallWithNothingElseSavedIsAnUpgrade() {
        sp.edit().putInt("prefs.version", 1).commit()
        val s = Prefs(context).settings()
        assertTrue(s.breakReminder)
        assertTrue(s.ambientLight)
        // 版本 1 已经做过的那步不再做：没给它记“只认系统深色”。
        assertFalse(s.autoNightSystemOnly)
    }

    /** 老用户自己存过的值一律不动，开着的、关了的都一样；所有键原样留着。 */
    @Test
    fun savedValuesAreNeverChangedByTheMigration() {
        val before = ReaderSettings(fontSize = 22f, breakReminder = false, ambientLight = true, eveningWarmth = false, keepScreenOn = false)
        Prefs(context).saveSettings(before)
        sp.edit().remove("prefs.version").commit()
        val all = sp.all.toMap()
        assertEquals(before, Prefs(context).settings())
        assertEquals(all - "prefs.version", sp.all.toMap() - "prefs.version")
    }

    /** 迁移只做一次：新安装之后自己打开远眺提醒、老用户自己关掉，再启动多少次都不被改回去。 */
    @Test
    fun migrationIsIdempotent() {
        val p = Prefs(context)
        p.saveSettings(p.settings().copy(breakReminder = true))
        repeat(3) { assertTrue(Prefs(context).settings().breakReminder) }
        assertFalse(Prefs(context).settings().ambientLight)

        sp.edit().clear().putString("theme", ReaderTheme.PAPER.name).commit()
        val old = Prefs(context)
        assertTrue(old.settings().ambientLight)
        old.saveSettings(old.settings().copy(ambientLight = false))
        repeat(3) { assertFalse(Prefs(context).settings().ambientLight) }
    }

    /** 只认系统深色的老用户：跟随系统时两种认法一样，改回跟着应用；手动选了深色、开关开着的照旧。键都还在。 */
    @Test
    fun systemOnlyIsRetiredOnlyWhereItMeansTheSame() {
        fun upgradeWith(mode: ThemeMode?, autoNight: Boolean?): ReaderSettings {
            sp.edit().clear().putFloat("fontSize", 20f).also { e ->
                mode?.let { e.putString("ui.mode", it.name) }
                autoNight?.let { e.putBoolean("autoNight", it) }
            }.commit()
            return Prefs(context).settings().also { assertTrue(sp.contains("autoNightSystemOnly")) }
        }
        assertFalse(upgradeWith(null, null).autoNightSystemOnly)
        assertFalse(upgradeWith(ThemeMode.SYSTEM, true).autoNightSystemOnly)
        assertFalse(upgradeWith(ThemeMode.DARK, false).autoNightSystemOnly)
        assertTrue(upgradeWith(ThemeMode.DARK, true).autoNightSystemOnly)
        assertTrue(upgradeWith(ThemeMode.LIGHT, null).autoNightSystemOnly)
        // 版本 1 时已经迁过、记着只认系统深色、应用跟随系统的：版本 2 也改回来。
        sp.edit().clear().putInt("prefs.version", 1).putBoolean("autoNightSystemOnly", true).commit()
        assertFalse(Prefs(context).settings().autoNightSystemOnly)
    }

    /** 恢复旧备份（版本 2 以前）：备份里没有、本机也没存过的两项按那时的默认补“开”；本机存过的、备份里有的照它们的。 */
    @Test
    fun oldBackupBringsTheOldDefaultsWithoutOverridingSavedValues() {
        val fresh = Prefs(context)
        fresh.importJson(JSONObject().put("ui.mode", JSONObject().put("s", ThemeMode.SYSTEM.name)))
        assertTrue(fresh.settings().breakReminder)
        assertTrue(fresh.settings().ambientLight)

        sp.edit().clear().commit()
        val saved = Prefs(context)
        saved.saveSettings(saved.settings().copy(breakReminder = false))
        saved.importJson(JSONObject().put("ambientLight", JSONObject().put("b", false)))
        assertFalse(saved.settings().breakReminder)
        assertFalse(saved.settings().ambientLight)

        // 新版本的备份：缺的就是缺的，不补。
        sp.edit().clear().commit()
        val again = Prefs(context)
        val exported = again.exportJson()
        sp.edit().clear().commit()
        Prefs(context).importJson(exported)
        assertFalse(Prefs(context).settings().breakReminder)
        assertFalse(Prefs(context).settings().ambientLight)
    }

    /** 旧备份恢复时也按同样的规矩收拾“只认系统深色”：跟随系统的改回跟着应用。 */
    @Test
    fun oldBackupWithSystemOnlyAndFollowSystemIsRetired() {
        val p = Prefs(context)
        p.importJson(
            JSONObject()
                .put("prefs.version", JSONObject().put("i", 1))
                .put("autoNight", JSONObject().put("b", true))
                .put("autoNightSystemOnly", JSONObject().put("b", true))
                .put("ui.mode", JSONObject().put("s", ThemeMode.SYSTEM.name)),
        )
        assertFalse(p.settings().autoNightSystemOnly)
        assertTrue(p.settings().autoNight)
    }
}
