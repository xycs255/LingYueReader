package com.xycs.lingyuereader.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纸本色板：字色在纸、浅纸上都够 4.5:1（浅色、墨夜各一套），实心块上的字也够；赭和朱并排分得开。纯函数，不用起界面。 */
class PaperTokensTest {
    private fun assertReadable(what: String, fg: Color, bg: Color) {
        val ratio = contrastRatio(fg, bg)
        assertTrue("$what 只有 %.2f:1".format(ratio), ratio >= 4.5f)
    }

    @Test
    fun textColorsAreReadableOnPaperAndCard() {
        for ((name, t) in listOf("浅色" to PaperTokens.Light, "墨夜" to PaperTokens.Dark)) {
            val texts = listOf("墨" to t.ink, "次墨" to t.inkSoft, "朱" to t.accent, "赭" to t.ochre)
            val grounds = listOf("纸" to t.paper, "浅纸" to t.card, "白" to t.raised)
            for ((tn, fg) in texts) for ((gn, bg) in grounds) assertReadable("$name $tn 在$gn 上", fg, bg)
            // 朱浅的选中行、待处理卡片上，朱字和墨字都读得清。
            assertReadable("$name 朱 在朱浅上", t.accent, t.accentSoft)
            assertReadable("$name 墨 在朱浅上", t.ink, t.accentSoft)
        }
    }

    /** 大封面背后那块底兑了封面的颜色，字和“取消导入”的朱字照样读得清；图片封面的底是浅纸。 */
    @Test
    fun textStaysReadableOnTheGroundBehindALargeCover() {
        val titles = listOf("渡灯", "夜航", "旧巷", "长夜", "听雪") + (1..40).map { "渡灯第${it}卷" }
        for ((name, t, dark) in listOf(Triple("浅色", PaperTokens.Light, false), Triple("墨夜", PaperTokens.Dark, true))) {
            val c = groupedColors(dark, t.accent)
            assertEquals(c.cell, coverGround(null, c))
            for (ground in titles.map { coverGround(coverTint(it), c) }.distinct()) {
                assertReadable("$name 墨 在封面底色上", c.label, ground)
                assertReadable("$name 朱 在封面底色上", c.tint, ground)
            }
        }
    }

    @Test
    fun filledBlocksCarryReadableText() {
        // 墨色主按钮上的纸色字、必改实心朱上的字（浅色白字，墨夜纸色字）。
        for ((name, t) in listOf("浅色" to PaperTokens.Light, "墨夜" to PaperTokens.Dark)) {
            assertReadable("$name 主按钮", t.paper, t.ink)
        }
        assertReadable("浅色 必改", Color.White, PaperTokens.Light.accent)
        assertReadable("墨夜 必改", PaperTokens.Dark.paper, PaperTokens.Dark.accent)
    }

    @Test
    fun ochreAndAccentAreTwoColours() {
        // 建议（赭）和必改（朱）除了形状，颜色上也一眼分得开。
        for (t in listOf(PaperTokens.Light, PaperTokens.Dark)) {
            assertTrue(colorDifference(t.ochre, t.accent) >= SEMANTIC_MIN_DELTA)
        }
    }

    @Test
    fun layersGoPaperCardRaisedAndAppColorsFollowTheTokens() {
        // 浅色：纸 → 浅纸 → 白，一层比一层亮在上面；层级不超过三层，没有投影。
        val light = PaperTokens.Light
        assertEquals(Color(0xFFFBF8F2), light.paper)
        assertEquals(Color(0xFFF3EDE2), light.card)
        assertEquals(Color(0xFF25201A), light.ink)
        assertEquals(Color(0xFFA43E2A), light.accent)
        val scheme = paperAppColors(false)
        assertEquals(light.paper, scheme.surface)
        assertEquals(light.card, scheme.surfaceContainer)
        assertEquals(light.accent, scheme.primary)
        assertEquals(light.ink, scheme.onSurface)
        val dark = paperAppColors(true)
        assertEquals(PaperTokens.Dark.paper, dark.surface)
        assertEquals(PaperTokens.Dark.ink, dark.onSurface)
    }

    @Test
    fun severitiesHaveThreeLabels() {
        assertEquals(listOf("必改", "建议", "可选"), Severity.entries.map { it.label })
    }
}
