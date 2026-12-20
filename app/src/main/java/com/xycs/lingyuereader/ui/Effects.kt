package com.xycs.lingyuereader.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.graphics.Color
import com.xycs.lingyuereader.AppContainer

/**
 * 墨水屏 / 省电模式的总开关：开着时不做动画、书页纯黑白。
 * 墨水屏刷新慢，动画和半透明只会留下残影；旧手机上也能省些电。
 *
 * 开关的值存在当前应用的 [AppContainer.effects] 里（每个应用一份，测试之间不串）；这里只是读写的入口：
 * [Motion] 的几百处动画参数不在组合里取值，拿不到 CompositionLocal，统一从这里读。
 */
object Effects {
    private val state get() = AppContainer.current.effects

    var reduced: Boolean
        get() = state.reduced
        set(value) { state.reduced = value }

    /**
     * 系统里关掉了动画（无障碍“移除动画”，或开发者选项里动画时长缩放为 0）。
     * 对前庭敏感、看动画头晕的人，非必要的动效都应能关掉（WCAG 2.3.3）；只关动效，配色照旧。
     */
    var systemNoMotion: Boolean
        get() = state.systemNoMotion
        set(value) { state.systemNoMotion = value }

    /** 不做动画：省电模式，或系统关了动画。 */
    val noMotion: Boolean get() = reduced || systemNoMotion

    /** 动画：不做动画时直接出现、直接消失。 */
    fun enter(normal: EnterTransition): EnterTransition = if (noMotion) EnterTransition.None else normal
    fun exit(normal: ExitTransition): ExitTransition = if (noMotion) ExitTransition.None else normal

    /** 墨水屏的书页：白底黑字；选了夜间就黑底白字。 */
    fun eInkPalette(night: Boolean): ReaderPalette =
        if (night) ReaderPalette(Color.Black, Color.White, Color(0xFFBBBBBB), Color.White, Color.Black, true)
        else ReaderPalette(Color.White, Color.Black, Color(0xFF444444), Color.Black, Color.White, false)
}
