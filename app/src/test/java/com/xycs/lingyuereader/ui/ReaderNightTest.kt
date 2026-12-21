package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 书页什么时候换墨夜：白天黑夜由应用的深浅色说了算，环境光只是自己打开后的附加。纯函数，不用起界面。 */
class ReaderNightTest {
    private fun shown(
        settings: ReaderSettings = ReaderSettings(),
        appDark: Boolean = false,
        systemDark: Boolean = false,
        light: LightLevel? = null,
    ) = settings.shownTheme(appDark, systemDark, light)

    @Test
    fun lightAppUsesTheChosenPaper() {
        ReaderTheme.entries.forEach { t -> assertEquals(ShownTheme(t), shown(ReaderSettings(theme = t))) }
    }

    @Test
    fun darkAppSwitchesToNightWithACause() {
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE), shown(appDark = true))
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE), shown(ReaderSettings(theme = ReaderTheme.PARCHMENT), appDark = true))
        // 关了“深色时书页用墨夜”：照选的纸。
        assertEquals(ShownTheme(ReaderTheme.PAPER), shown(ReaderSettings(autoNight = false), appDark = true))
    }

    /** 选的纸本来就是深色：墨夜、灰蓝、深底的自定义，不换成墨夜，也不说“换了”。 */
    @Test
    fun darkPapersAreKept() {
        listOf(ReaderTheme.NIGHT, ReaderTheme.SLATE).forEach { t ->
            assertEquals(ShownTheme(t), shown(ReaderSettings(theme = t), appDark = true, systemDark = true, light = LightLevel.DARK))
        }
        val darkCustom = ReaderSettings(theme = ReaderTheme.CUSTOM, customBackground = 0xFF1E2A35.toInt(), customText = 0xFFD6D2C8.toInt())
        assertEquals(ShownTheme(ReaderTheme.CUSTOM), shown(darkCustom, appDark = true, light = LightLevel.DARK))
        val lightCustom = ReaderSettings(theme = ReaderTheme.CUSTOM)
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE), shown(lightCustom, appDark = true))
    }

    /** 以前有光线传感器时“深色时用墨夜”整个失效：应用深色、屋里正常亮，书页照样是纸白。现在应用深色就是墨夜。 */
    @Test
    fun ambientLightNoLongerSilencesTheDarkMode() {
        val withSensor = ReaderSettings(ambientLight = true)
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE), shown(withSensor, appDark = true, light = LightLevel.NORMAL))
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE), shown(withSensor, appDark = true, light = LightLevel.DIM))
        assertEquals(ShownTheme(ReaderTheme.PAPER), shown(withSensor, light = LightLevel.DIM))
        // 很暗：应用是浅色也换墨夜，原因是屋里暗。
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_ROOM), shown(withSensor, light = LightLevel.DARK))
    }

    /** 老版本升级上来、还只认系统深色的：看系统，不看应用。 */
    @Test
    fun legacySystemOnlyLooksAtTheSystem() {
        val legacy = ReaderSettings(autoNightSystemOnly = true)
        assertEquals(ShownTheme(ReaderTheme.PAPER), shown(legacy, appDark = true, systemDark = false))
        assertEquals(ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE), shown(legacy, appDark = false, systemDark = true))
        // 跟着应用的（新的认法）不看系统。
        assertEquals(ShownTheme(ReaderTheme.PAPER), shown(appDark = false, systemDark = true))
    }

    @Test
    fun noteExplainsWhyThePaperChanged() {
        assertNull(nightNote(null))
        assertTrue(nightNote(NightCause.DARK_MODE)!!.contains("应用是深色"))
        assertTrue(nightNote(NightCause.DARK_ROOM)!!.contains("周围很暗"))
        listOf(NightCause.DARK_MODE, NightCause.DARK_ROOM).forEach { assertTrue(nightNote(it)!!.contains("墨夜")) }
    }

    /** 主题设置“深浅色”组下面：老用户还只认系统深色时写明，动过开关就不再写。 */
    @Test
    fun themeFooterNamesTheLegacyBehaviourOnlyWhenItApplies() {
        val legacyHint = "按手机系统的深浅色换"
        assertFalse(nightFooter(ReaderSettings()).contains(legacyHint))
        assertTrue(nightFooter(ReaderSettings(autoNightSystemOnly = true)).contains(legacyHint))
        assertFalse(nightFooter(ReaderSettings(autoNight = false, autoNightSystemOnly = true)).contains(legacyHint))
        assertTrue(nightFooter(ReaderSettings()).contains("墨夜"))
    }
}
