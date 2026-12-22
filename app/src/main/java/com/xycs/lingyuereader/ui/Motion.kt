package com.xycs.lingyuereader.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 灵阅的动效规范“墨落纸”（说明见 docs/motion.md）。所有动画从这里取时长和缓动，
 * 墨水屏 / 省电模式、系统关了动画时一律直接跳到终态（颜色例外，见 [color]）。
 *
 * 四条原则：
 * - 不弹：没有回弹、没有过冲，停下就是停下；
 * - 走得近：位移 8–24dp，透明度跟着走；整页只在打开书、进下一层时移动；
 * - 去得快：离场用进场时长的七成（[out]）、离场缓动；
 * - 一次一样：一屏只让一处动。
 */
object Motion {
    /** 按压反馈：按下那一下。 */
    const val PRESS = 100
    /** 开关、颜色、小字、小元素出现。 */
    const val SHORT = 180
    /** 卡片、弹层、列表项。 */
    const val MEDIUM = 280
    /** 打开书、进下一层。 */
    const val LONG = 420
    /** 换到墨夜时的扩散。 */
    const val REVEAL = 560
    /**
     * 点按 / 音量键翻一页、滚一屏。Klein 与 Bederson（CHI 2005）比较了瞬间跳转和不同时长的滚动动画：
     * 阅读任务里 300 毫秒的动画最好，出错率最多降低 54%——眼睛能跟住文字移到了哪里。
     */
    const val TURN = 300
    /**
     * 仿真翻页点按 / 按键翻一页：纸要卷起来、翻过去、落下，300 毫秒只够“啪”一下。
     * 用长一些的时长和先慢后快再慢的曲线（[Curl]），看得出纸是被掀起来的。
     */
    const val CURL_TURN = 440
    /** 在等的小墨点、AI 写字时的光标：一呼一吸多久。 */
    const val BREATH = 1400
    /** 系统关了动画时颜色仍留的淡变，免得一闪刺眼。 */
    const val COLOR_REDUCED = 100
    /** 弹层、侧栏后面的书页压暗到多少（墨色）。 */
    const val SCRIM = 0.24f

    /** 书页配色随环境光、日落变暖渐变（读者亲手换配色用 [MEDIUM]）。 */
    const val PALETTE = 3000
    /** 远眺提醒的远景淡入、淡出。 */
    const val REST_FADE_IN = 1500
    const val REST_FADE_OUT = 1200
    /** 滚动模式翻一屏后，原来底边那道短线先停 [MARKER_HOLD] 再用 [MARKER_FADE] 褪掉。 */
    const val MARKER_HOLD = 500
    const val MARKER_FADE = 1400
    /** 跳转落点那一段的淡强调色：停 [LANDING_HOLD] 再用 [LANDING_FADE] 褪掉。 */
    const val LANDING_HOLD = 700
    const val LANDING_FADE = 1600

    /** 标准：起步快、收尾柔，屏幕内的移动都用它。 */
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** 强调：进场时一下冲出来再慢慢停稳（整页、打开书、弹层）。 */
    val Emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    /** 离场：慢慢起步、加速离开。 */
    val Exit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** 仿真翻页：纸先被慢慢掀起，中间翻得快，落下时再放慢。 */
    val Curl = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)
    /** 呼吸：慢进慢出（ease-in-out），只给原地变深变浅的透明度，不用于位移。 */
    val Breath = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)

    private val reduced get() = Effects.noMotion

    /** 离场时长：进场的七成。已经决定关掉了，就别再等它。 */
    fun out(entrance: Int): Int = entrance * 7 / 10

    fun <T> standard(duration: Int = MEDIUM, delay: Int = 0): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(duration, delay, Standard)

    fun <T> emphasized(duration: Int = LONG): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(duration, easing = Emphasized)

    /** 离场：[entrance] 是对应进场的时长，实际用它的七成（[out]）。 */
    fun <T> exit(entrance: Int = SHORT): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(out(entrance), easing = Exit)

    /**
     * 颜色变化（底色、字色、描边）：[SHORT] 标准缓动。系统关了动画时也不硬切，留 [COLOR_REDUCED] 的淡变免得闪眼；
     * 墨水屏 / 省电时直接换（墨水屏上渐变只会留残影）。
     */
    fun <T> color(duration: Int = SHORT): FiniteAnimationSpec<T> = when {
        Effects.reduced -> snap()
        Effects.systemNoMotion -> tween(COLOR_REDUCED, easing = Standard)
        else -> tween(duration, easing = Standard)
    }

    /** 按下、松开：按下 [PRESS] 收进去，松开 [SHORT] 回来，都用标准缓动，不回弹。 */
    fun <T> press(down: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(if (down) PRESS else SHORT, easing = Standard)

    /** 跟手的东西松手后归位：不回弹。 */
    fun <T> settle(): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)

    /** 冒出来的小东西（气泡、角标、选中圈）：[SHORT] 标准缓动出来，不弹。 */
    fun <T> pop(): FiniteAnimationSpec<T> = standard(SHORT)

    /** 列表项淡入、换位：[MEDIUM] 标准缓动；省电时不动。 */
    fun <T> listItem(): FiniteAnimationSpec<T>? = if (reduced) null else tween(MEDIUM, easing = Standard)

    /** 列表项删掉时淡出：[MEDIUM] 的七成、离场缓动；省电时直接消失。 */
    fun <T> listItemExit(): FiniteAnimationSpec<T>? = if (reduced) null else tween(out(MEDIUM), easing = Exit)

    /**
     * 浮层从它贴着的底边升起（一半高度）并淡入：编辑器键盘上方的面板、页底的条。
     * 和阅读页的听书条、自动滚动条一样：强调缓动 [MEDIUM] 升起、[SHORT] 淡入；减少动效时直接出现。
     */
    fun edgeEnter(): EnterTransition =
        Effects.enter(slideInVertically(emphasized(MEDIUM)) { it / 2 } + fadeIn(standard(SHORT)))

    /** [edgeEnter] 的反向：用离场缓动、进场七成的时长落回底边并淡出；减少动效时直接消失。 */
    fun edgeExit(): ExitTransition =
        Effects.exit(slideOutVertically(exit(MEDIUM)) { it / 2 } + fadeOut(exit()))

    /**
     * 原地换内容（标签页、上一条 / 下一条）：旧的用 [SHORT] 的七成淡出，新的稍后淡入，高矮用标准缓动过去；
     * 给 AnimatedContent 的 transitionSpec 用。减少动效时直接换，高度也不渐变。
     */
    fun fadeThrough(): ContentTransform =
        if (reduced) ContentTransform(EnterTransition.None, ExitTransition.None, sizeTransform = null)
        else ContentTransform(
            fadeIn(standard(MEDIUM, delay = SHORT / 2)),
            fadeOut(exit(SHORT)),
            sizeTransform = SizeTransform(clip = false) { _, _ -> standard(MEDIUM) },
        )
}

/** 按下时 [Motion.PRESS] 收到 [pressed] 倍，松手 [Motion.SHORT] 回来；不回弹。 */
@Composable
fun Modifier.pressScale(source: InteractionSource, pressed: Float = 0.97f): Modifier {
    val down by source.collectIsPressedAsState()
    val pressing = down && !Effects.noMotion
    val scale by animateFloatAsState(if (pressing) pressed else 1f, Motion.press(pressing), label = "press")
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/** 打开书时封面在屏幕上的位置：阅读页从这里放大出来，返回时缩回这里。 */
object OpenFrom {
    var bookId: String? = null
    /** 封面中心，按窗口宽高的比例。 */
    var centerX = 0.5f
    var centerY = 0.5f
    /** 封面宽度占窗口的比例，决定从多小放大。 */
    var widthFraction = 0.3f
    /** 点开时那张封面的底色（生成的封面才有）：阅读页放大时先是这个颜色，再褪成纸色。由 [takeCoverTint] 取走，只用一次。 */
    var coverTint: Color? = null

    /** 刚从书架上点开的那本，书架再露面时由 [movedAbove] 取走，只用一次。 */
    var opened: String? = null

    /**
     * 从阅读页退回书架：刚读的那本排到前面去了、在书架停着的地方（第 [firstVisible] 项）上面，看不见——
     * 为真时书架回到顶上，好让阅读页缩回它的封面；还看得见的就停在原处。[ids] 是书架现在的次序，前面有 [headers] 项不是书。
     */
    fun movedAbove(ids: List<String>, headers: Int, firstVisible: Int): Boolean {
        val i = ids.indexOf(opened ?: return false).also { opened = null }
        return i >= 0 && i + headers < firstVisible
    }

    fun set(bookId: String, bounds: Rect, windowWidth: Float, windowHeight: Float) {
        if (windowWidth <= 0f || windowHeight <= 0f) return
        this.bookId = bookId
        centerX = (bounds.center.x / windowWidth).coerceIn(0f, 1f)
        centerY = (bounds.center.y / windowHeight).coerceIn(0f, 1f)
        widthFraction = (bounds.width / windowWidth).coerceIn(0.1f, 0.9f)
    }

    /** 阅读页第一次出现时取走封面色：是从这本书的封面点开的才有，取了就清掉（从别处回到阅读页不再铺）。 */
    fun takeCoverTint(bookId: String): Color? = coverTint.takeIf { this.bookId == bookId }.also { coverTint = null }

    /**
     * 缩放的支点：整页按 [widthFraction] 缩小后，中心正好落在封面中心。
     * 绕支点 p 缩到 s 倍，页面中心移到 p + s(0.5 − p)；令它等于封面中心 c，得 p = (c − 0.5s) / (1 − s)。
     */
    val pivotX: Float get() = ((centerX - 0.5f * widthFraction) / (1f - widthFraction)).coerceIn(0f, 1f)
    val pivotY: Float get() = ((centerY - 0.5f * widthFraction) / (1f - widthFraction)).coerceIn(0f, 1f)
}

