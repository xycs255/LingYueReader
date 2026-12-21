package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReaderTheme

/** 书页没用自己选的配色、换成了墨夜的原因。 */
enum class NightCause {
    /** 应用是深色，开着“深色时书页用墨夜”（我的 → 主题设置）。 */
    DARK_MODE,
    /** 开着“跟随环境光”，周围很暗。 */
    DARK_ROOM,
}

/** 书页这会儿显示的配色，和不是自己选的那个时的原因。 */
data class ShownTheme(val theme: ReaderTheme, val cause: NightCause? = null)

/**
 * 书页这会儿用哪种配色。白天黑夜只有一处说了算——应用的深浅色（我的 → 主题设置）：
 * - 阅读页“外观”里选的配色是平时（应用浅色时）用的纸；选的本来就是深色（墨夜、灰蓝、深底的自定义）就一直用它，不换；
 * - 应用是深色、开着“深色时书页用墨夜”（[ReaderSettings.autoNight]）就换墨夜；
 *   老版本升级上来、还没动过这个开关、手动选了浅色或深色的（[ReaderSettings.autoNightSystemOnly]）照旧看手机系统的深浅色；
 * - 自己打开了“跟随环境光”的，周围很暗时也换墨夜（[light] 为 [LightLevel.DARK]）。这只是附加，
 *   以前有光线传感器时“深色时用墨夜”整个不起作用（应用选了深色，书页照样是亮的纸白），现在两条都算。
 */
fun readerShownTheme(
    chosen: ReaderTheme,
    chosenIsDark: Boolean,
    autoNight: Boolean,
    systemOnly: Boolean,
    appDark: Boolean,
    systemDark: Boolean,
    light: LightLevel?,
): ShownTheme = when {
    chosen == ReaderTheme.NIGHT || chosenIsDark -> ShownTheme(chosen)
    light == LightLevel.DARK -> ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_ROOM)
    autoNight && (if (systemOnly) systemDark else appDark) -> ShownTheme(ReaderTheme.NIGHT, NightCause.DARK_MODE)
    else -> ShownTheme(chosen)
}

/** 按这套阅读设置算：选的纸本来是不是深色。 */
fun ReaderSettings.shownTheme(appDark: Boolean, systemDark: Boolean, light: LightLevel?): ShownTheme =
    readerShownTheme(theme, paletteOf(theme).isDark, autoNight, autoNightSystemOnly, appDark, systemDark, light)

/** 外观面板“背景”组下面的一句：书页为什么没用上面选的配色。没换时为 null。 */
fun nightNote(cause: NightCause?): String? = when (cause) {
    NightCause.DARK_MODE -> "应用是深色，书页用墨夜；应用换回浅色时用上面选的。"
    NightCause.DARK_ROOM -> "周围很暗，书页暂用墨夜；亮起来就换回上面选的。"
    null -> null
}
