package com.xycs.lingyuereader.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text

/**
 * AI 边写边显示的字（编辑器里的 AI 写、写本章的草稿）：
 * - 新来的一截从透明淡到字色（[Motion.SHORT]），前面已经出来的不动，淡完就不再管；不打字机、不闪；
 * - 在写的时候最后一个字后面一根朱红细光标（2dp 宽、1.05 个字高），轻轻呼吸；写完用 [Motion.SHORT] 的七成收走。
 * 只记“上次来到哪”和还在淡入的几截，不给每个字一份状态。字变少了（重写、撤回）从头算；减少动效时直接出现。
 * 淡入画在字上面（[drawStreamFade] 盖一层底色慢慢揭开），不改文字样式，只重画、不重排。
 */
internal class StreamFade(private val scope: CoroutineScope, initial: Int = 0) {
    private val chunks = mutableStateListOf<Pair<Int, Animatable<Float, AnimationVector1D>>>()
    private var seen = initial
    /** 正在跑的淡入：换版本时一起停掉（以前每换一版新建一个，旧的动画还在作用域里跑完）。 */
    private val jobs = mutableListOf<Job>()
    private var version: Any? = null
    /** 末尾光标的亮度：在写时 1，写完收到 0。 */
    val caret = Animatable(0f)
    private var writing = false
    private var caretJob: Job? = null

    /** [length] 是 AI 写的字现在多长；[version] 是看的哪一版（出几个版本时），换了一版整段重新淡入。 */
    fun update(length: Int, version: Any? = null) {
        if (version != this.version) {
            this.version = version
            jobs.forEach { it.cancel() }
            jobs.clear()
            chunks.clear()
            seen = 0
        }
        if (length < seen) chunks.clear()
        if (length <= seen || Effects.noMotion) {
            seen = length
            return
        }
        val chunk = seen to Animatable(0f)
        seen = length
        chunks += chunk
        lateinit var job: Job
        job = scope.launch {
            try {
                chunk.second.animateTo(1f, Motion.standard(Motion.SHORT))
            } finally {
                chunks -= chunk
                jobs -= job
            }
        }
        jobs += job
    }

    /** 不是写出来的变化（换了一稿、改了一段）：记下现在多长，不淡入。 */
    fun skipTo(length: Int) {
        seen = length
    }

    /** 还在不在写：在写时光标亮起来，写完收走。 */
    fun streaming(on: Boolean) {
        if (on == writing) return
        writing = on
        caretJob?.cancel()
        caretJob = scope.launch {
            if (on) caret.animateTo(1f, Motion.standard(Motion.SHORT)) else caret.animateTo(0f, Motion.exit(Motion.SHORT))
        }
    }

    /** 还在淡入的每一截：在 AI 写的字里的 [from, to) 和现在的透明度。 */
    fun forEachFading(length: Int, block: (Int, Int, Float) -> Unit) {
        val list = chunks.toList()
        list.forEachIndexed { i, (from, a) ->
            val to = minOf(list.getOrNull(i + 1)?.first ?: length, length)
            if (from < to) block(from, to, a.value)
        }
    }
}

/** 光标的轻轻呼吸（1 ↔ 0.45，一呼一吸 [Motion.BREATH]）；不在写或关了动画时恒为 1，不起无限动画。 */
@Composable
internal fun streamCaretBreath(streaming: Boolean): State<Float> {
    if (!streaming || Effects.noMotion) return remember { mutableFloatStateOf(1f) }
    val breath = rememberInfiniteTransition(label = "streamCaret")
    return breath.animateFloat(
        1f, 0.45f,
        infiniteRepeatable(tween(Motion.BREATH / 2, easing = Motion.Breath), RepeatMode.Reverse),
        label = "streamCaretAlpha",
    )
}

/**
 * 还在淡入的几截：按排版结果 [layout] 在字上面盖一层底色 [cover]，透明度跟着淡入慢慢降到 0。
 * [at] 是 AI 写的字在显示的文字里从哪开始，[length] 是它有多长，[scroll] 是文字滚了多少。
 * 排版结果比字晚一帧时（刚来了新的一截）对不上的那截先不盖。
 */
internal fun DrawScope.drawStreamFade(fade: StreamFade, layout: TextLayoutResult?, scroll: Float, at: Int, length: Int, cover: Color) {
    if (layout == null) return
    val total = layout.layoutInput.text.length
    clipRect {
        fade.forEachFading(length) { from, to, alpha ->
            val start = at + from
            val end = at + to
            if (alpha >= 1f || start < 0 || start >= end || end > total) return@forEachFading
            val path = layout.getPathForRange(start, end)
            translate(top = -scroll) { drawPath(path, cover.copy(alpha = cover.alpha * (1f - alpha.coerceIn(0f, 1f)))) }
        }
    }
}

/**
 * 最后一个字后面的细光标：2dp 宽、1.05 个字高，底边比基线低 0.15 个字（照着字身，不照行高）。
 * [end] 是光标落在显示的文字里的位置；排版结果还没跟上（[end] 超出）时不画。
 */
internal fun DrawScope.drawStreamCaret(layout: TextLayoutResult?, scroll: Float, end: Int, color: Color, alpha: Float) {
    if (layout == null || alpha <= 0f) return
    if (end < 0 || end > layout.layoutInput.text.length) return
    val line = layout.getLineForOffset(end)
    val x = layout.getHorizontalPosition(end, usePrimaryDirection = true) + 1.dp.toPx()
    val size: TextUnit = layout.layoutInput.style.fontSize
    val em = if (size.isSpecified) size.toPx() else layout.getLineBottom(line) - layout.getLineTop(line)
    val base = layout.getLineBaseline(line) - scroll
    drawRect(
        color.copy(alpha = color.alpha * alpha.coerceIn(0f, 1f)),
        topLeft = Offset(x, base - 0.9f * em),
        size = Size(2.dp.toPx(), 1.05f * em),
    )
}

/**
 * 一段边写边来的字（写本章的草稿）：照 [StreamFade] 新来的一截淡入、在写时末尾一根细光标。[cover] 是字后面的底色，
 * [caretColor] 是光标色（强调色）。第一次出现时已有的字直接显示，不整段淡入。
 */
@Composable
internal fun StreamingText(
    text: String,
    streaming: Boolean,
    color: Color,
    cover: Color,
    caretColor: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val fade = remember { StreamFade(scope, initial = text.length) }
    SideEffect {
        if (streaming) fade.update(text.length) else fade.skipTo(text.length)
        fade.streaming(streaming)
    }
    val breath = streamCaretBreath(streaming)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        color = color,
        fontSize = fontSize,
        lineHeight = lineHeight,
        style = style,
        onTextLayout = { layout = it },
        modifier = modifier.drawWithContent {
            drawContent()
            drawStreamFade(fade, layout, 0f, 0, text.length, cover)
            drawStreamCaret(layout, 0f, text.length, caretColor, fade.caret.value * breath.value)
        },
    )
}
