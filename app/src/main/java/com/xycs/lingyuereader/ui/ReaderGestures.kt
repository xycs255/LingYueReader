package com.xycs.lingyuereader.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.magnifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.ReviewPanel
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.ui.glass.readerSurface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text

/** 正文区登记的动作：翻一页（点按两侧、音量键、定时翻页共用），滚动模式还有正在滚的正文。 */
internal class Turner {
    var turn: ((Boolean) -> Unit)? = null

    /** 滚动模式正在滚的正文（自动滚动、听书跟随、选字拖到边缘用）；翻页、竖排时为空。 */
    var feed: ScrollFeed? = null
}

/** 拖到离上下边缘这么近时开始自动滚动。 */
private val EDGE_ZONE = 56.dp

/** 拖把手时手指在把手上，对应的字在手指上方约这么高。 */
private val HANDLE_LIFT = 30.dp

/** 手指在阅读区里的几样状态：点在多高、捏到多大、长按蓄力环。 */
@Stable
internal class ReaderTouch {
    /** 点击区域要知道点在多高：按下时在最外层记下（各处传进来的只有横向位置）。 */
    var y = 0.5f

    /** 双指捏合调字号：捏的时候只显示字号，松手再重新排版。 */
    var pinchSize by mutableStateOf<Float?>(null)

    val ring = PressRing()
}

/** 点一下正文：做什么由浮层的规则定（见 [ReaderOverlayState.tap]），[x] 是横向位置 0..1。 */
internal fun tapReader(vm: AppViewModel, overlays: ReaderOverlays, turner: Turner, touch: ReaderTouch, settings: ReaderSettings, x: Float) {
    val action = tapActionAt(settings.tapZones, x, touch.y)
    when (val tap = overlays.state.tap(vm.words.selection.value != null, settings.tapToTurn, action, review = vm.review.panel.value != null)) {
        ReaderTap.ClearSelection -> vm.words.clearSelection()
        // 就地改、AI 改时点别处不收，免得改了一半的字没了；“记下了”已经存好，点别处就收。
        ReaderTap.CloseReview -> if (vm.review.panel.value is ReviewPanel.Noted) vm.review.close()
        is ReaderTap.TurnPage -> turner.turn?.invoke(tap.forward)
        is ReaderTap.Overlays -> overlays.change { tap.state }
        ReaderTap.Nothing -> {}
    }
}

/**
 * 长按正文选出按住的词，松手就查；不松手拖动是自由划选（可跨段落，拖到上下边缘自动滚动），
 * 松手后可拖两端把手微调。
 */
@Composable
internal fun rememberSelectionTracker(vm: AppViewModel, overlays: ReaderOverlays, touch: ReaderTouch, place: ReadingPlace, turner: Turner): SelectionTracker {
    val density = LocalDensity.current
    val edgePx = with(density) { EDGE_ZONE.toPx() }
    val liftPx = with(density) { HANDLE_LIFT.toPx() }
    val selectHaptic = LocalHapticFeedback.current
    val ringScope = rememberCoroutineScope()
    // 换章、跳转重建正文时换一个；滚动模式滚进下一章不换，正拖着的不断。
    val tracker = remember(vm, place) {
        SelectionTracker(
            onPress = { chapter, block, char ->
                // 长按选中一个词：轻震一下，蓄力环迸开，告诉手指已经抓住了。
                selectHaptic.performHapticFeedback(HapticFeedbackType.LongPress)
                touch.ring.burst(ringScope)
                // 开始选字就收起菜单，免得挡住操作条。
                overlays.closeMenu()
                vm.words.pressText(chapter, block, char)
            },
            onDrag = vm.words::dragText,
            onRelease = vm.words::releaseText,
            onHandle = vm.words::moveSelectionHandle,
        )
    }
    // 划选、拖把手时选区每变一格轻震一下（系统和 Compose 都这样），手指能感觉到走了几个字。
    val textSelection by vm.words.selection.collectAsStateWithLifecycle()
    val selectionEnds = textSelection?.let { it.start to it.end }
    var lastEnds by remember { mutableStateOf(selectionEnds) }
    LaunchedEffect(selectionEnds) {
        if (selectionEnds != null && lastEnds != null && selectionEnds != lastEnds && tracker.mode != null && tracker.moved) {
            selectHaptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        lastEnds = selectionEnds
    }
    // 拖到上下边缘：滚动模式下一直滚，滚的同时按手指位置更新选区。
    LaunchedEffect(tracker, tracker.edge) {
        val dir = tracker.edge
        while (dir != 0 && tracker.mode != null && !tracker.pastChapter(dir)) {
            val feed = turner.feed ?: break
            feed.listState.scrollBy(dir * edgePx * 0.2f)
            tracker.retrack(edgePx, liftPx)
            delay(16)
        }
    }
    return tracker
}

/** 阅读区最外层的手势：跟踪选字、长按蓄力环、放大镜、双指调字号。都抢在列表滚动、翻页之前看。 */
@Composable
internal fun Modifier.readerGestures(vm: AppViewModel, overlays: ReaderOverlays, touch: ReaderTouch, tracker: SelectionTracker, settings: ReaderSettings): Modifier {
    val density = LocalDensity.current
    val viewConfig = LocalViewConfiguration.current
    val haptic = LocalHapticFeedback.current
    val ringScope = rememberCoroutineScope()
    val currentSettings by rememberUpdatedState(settings)
    return this
        .onGloballyPositioned {
            tracker.root = it
            tracker.dp = density.density
            tracker.touchSlop = viewConfig.touchSlop
            tracker.lensHalfWidth = with(density) { 58.dp.toPx() }
        }
        .trackSelection(tracker, touch)
        .pressRing(overlays, tracker, touch, ringScope)
        .selectionMagnifier(tracker)
        .pinchFontSize(vm, touch, haptic) { currentSettings.fontSize }
}

/** 选字开始后，手指的移动和松手都在这里统一处理（抢在列表滚动、翻页之前）。 */
private fun Modifier.trackSelection(tracker: SelectionTracker, touch: ReaderTouch): Modifier = pointerInput(tracker) {
    val edgePx = EDGE_ZONE.toPx()
    val liftPx = HANDLE_LIFT.toPx()
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type == PointerEventType.Press) {
                event.changes.firstOrNull()?.let { touch.y = it.position.y / size.height.coerceAtLeast(1) }
            }
            // 手指在哪：放大镜跟着它。
            event.changes.firstOrNull()?.let { tracker.finger = if (it.pressed) it.position else Offset.Unspecified }
            if (tracker.mode == null) continue
            val change = event.changes.firstOrNull() ?: continue
            change.consume()
            if (change.pressed) tracker.track(change.position, edgePx, liftPx, change.uptimeMillis) else tracker.finish(change.uptimeMillis)
        }
    }
}

/** 长按蓄力环：按住超过 0.15 秒，手指周围出现一圈慢慢画满，满了就选中；移动或松手就消失。 */
private fun Modifier.pressRing(overlays: ReaderOverlays, tracker: SelectionTracker, touch: ReaderTouch, scope: CoroutineScope): Modifier = pointerInput(tracker) {
    val slop = viewConfiguration.touchSlop
    val timeout = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (Effects.noMotion || !overlays.state.pressRing || !tracker.overText(down.position)) return@awaitEachGesture
        touch.ring.start(down.position, scope, timeout)
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            val c = e.changes.firstOrNull() ?: break
            if (e.changes.size > 1 || !c.pressed || (c.position - down.position).getDistance() > slop) break
        }
        touch.ring.cancel(scope)
    }
}

/** 选字时的放大镜。Robolectric 里的系统放大镜显示后一收起就崩（没有真正的 Surface），测试环境不挂。 */
private fun Modifier.selectionMagnifier(tracker: SelectionTracker): Modifier = if (android.os.Build.FINGERPRINT == "robolectric") {
    this
} else {
    magnifier(
        sourceCenter = { tracker.lens },
        // 放大镜在正在选的那一行上方；太靠上时放到下方。
        magnifierCenter = {
            val src = tracker.lens
            if (!src.isSpecified) Offset.Unspecified
            else {
                val lift = 60.dp.toPx()
                if (src.y - lift < 48.dp.toPx()) src + Offset(0f, lift) else src - Offset(0f, lift)
            }
        },
        zoom = 1.35f,
        size = DpSize(116.dp, 44.dp),
        // 放大镜是胶囊形：圆角取高度的一半。
        cornerRadius = 22.dp,
    )
}

/** 双指捏合调字号：捏的时候只记下大小（见 [PinchBubble]），松手才改设置、重新排版。 */
private fun Modifier.pinchFontSize(vm: AppViewModel, touch: ReaderTouch, haptic: HapticFeedback, fontSize: () -> Float): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var startDistance = 0f
        var startSize = 0f
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            if (pressed.isEmpty()) break
            if (pressed.size < 2) continue
            val d = (pressed[0].position - pressed[1].position).getDistance()
            if (startDistance <= 0f) {
                startDistance = d.coerceAtLeast(1f)
                startSize = fontSize()
                vm.words.clearSelection()
            }
            val next = (startSize * d / startDistance).coerceIn(14f, 30f)
            // 每跨过一个整数字号轻轻震一下。
            if (kotlin.math.round(next) != kotlin.math.round(touch.pinchSize ?: startSize)) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            touch.pinchSize = next
            // 两指在捏：不让下面的列表滚动、翻页、选字。
            event.changes.forEach { it.consume() }
        }
        touch.pinchSize?.let { size -> vm.settings.update { it.copy(fontSize = kotlin.math.round(size)) } }
        touch.pinchSize = null
    }
}

/** 捏合时的字号气泡：弹出来，里面的“永”字跟着变大变小。 */
@Composable
internal fun BoxScope.PinchBubble(touch: ReaderTouch, fontSize: Float, styles: ReaderStyles, palette: ReaderPalette) {
    val pinchSize = touch.pinchSize
    var bubbleSize by remember { mutableFloatStateOf(fontSize) }
    pinchSize?.let { bubbleSize = it }
    AnimatedVisibility(
        visible = pinchSize != null,
        enter = Effects.enter(scaleIn(Motion.pop(), initialScale = 0.7f) + fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(scaleOut(Motion.exit(), targetScale = 0.85f) + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.Center),
    ) {
        Row(
            Modifier
                .readerSurface(Radius.Full, palette)
                .padding(horizontal = 22.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("永", color = palette.text, fontSize = kotlin.math.round(bubbleSize).sp, fontFamily = styles.fontFamily)
            Text("字号 ${kotlin.math.round(bubbleSize).toInt()}", color = palette.secondary, fontSize = TypeScale.Body, modifier = Modifier.padding(start = 12.dp))
        }
    }
}

/** 长按蓄力环的状态：在哪、画了多少、是否正在迸开。 */
internal class PressRing {
    var at by mutableStateOf(Offset.Unspecified)
    val progress = Animatable(0f)
    val burst = Animatable(0f)
    private var job: kotlinx.coroutines.Job? = null

    fun start(position: Offset, scope: kotlinx.coroutines.CoroutineScope, longPressMillis: Long) {
        job?.cancel()
        job = scope.launch {
            burst.snapTo(0f)
            progress.snapTo(0f)
            // 快速点按不出现，按住了才开始画。
            delay(150)
            at = position
            // 线性是有意的：这圈是“还要按多久”的进度，和系统长按时长一一对应，画满的那一刻正好选中。
            // 换成缓动曲线会先快后慢，看着快满了却迟迟不选中，所以不用 Motion 的缓动；时长取自系统，不是写死的数。
            progress.animateTo(1f, tween((longPressMillis - 150).toInt().coerceAtLeast(100), easing = LinearEasing))
        }
    }

    fun cancel(scope: kotlinx.coroutines.CoroutineScope) {
        if (burst.isRunning) return
        job?.cancel()
        scope.launch {
            at = Offset.Unspecified
            progress.snapTo(0f)
        }
    }

    /** 长按生效：环迸开淡出。 */
    fun burst(scope: kotlinx.coroutines.CoroutineScope) {
        if (!at.isSpecified) return
        job?.cancel()
        job = scope.launch {
            progress.snapTo(1f)
            burst.snapTo(0f)
            burst.animateTo(1f, tween(Motion.MEDIUM, easing = Motion.Standard))
            at = Offset.Unspecified
            burst.snapTo(0f)
            progress.snapTo(0f)
        }
    }
}

@Composable
internal fun PressRingOverlay(ring: PressRing, color: Color) {
    Canvas(Modifier.fillMaxSize()) {
        val c = ring.at
        if (!c.isSpecified) return@Canvas
        val r = 12.5.dp.toPx()
        val b = ring.burst.value
        if (b > 0f) {
            drawCircle(color.copy(alpha = 0.36f * (1f - b)), radius = r * (1f + 0.3f * b), center = c, style = Stroke(2.dp.toPx()))
            return@Canvas
        }
        val p = ring.progress.value
        if (p <= 0f) return@Canvas
        val stroke = 2.dp.toPx()
        drawCircle(color.copy(alpha = 0.22f), radius = r, center = c, style = Stroke(stroke))
        drawArc(
            color.copy(alpha = 0.75f),
            startAngle = -90f,
            sweepAngle = 360f * p,
            useCenter = false,
            topLeft = c - Offset(r, r),
            size = Size(r * 2, r * 2),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}
