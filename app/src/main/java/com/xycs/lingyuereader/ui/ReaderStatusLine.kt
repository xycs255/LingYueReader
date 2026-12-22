package com.xycs.lingyuereader.ui

import android.content.Context
import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReadingStats
import kotlin.math.abs
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text

/** 页脚：本章第几页、还剩多久，全书进度线。位置一直在变，只有这一小块跟着重组。 */
@Composable
internal fun BoxScope.ReaderFooter(vm: AppViewModel, overlays: ReaderOverlays, place: ReadingPlace, settings: ReaderSettings, palette: ReaderPalette, reviewing: Boolean = false) {
    val pos = place.pos
    val chapter = place.chapter
    val readingStats by vm.stats.days.collectAsStateWithLifecycle()
    val speed = remember(readingStats) { ReadingStats.charsPerMinute(readingStats) }
    val chapterLeft = remember(pos.fraction, chapter, speed) {
        val minutes = (1f - pos.fraction.coerceIn(0f, 1f)) * chapter.charCount / speed
        when {
            chapter.charCount == 0 -> null // 漫画、PDF 没有文字，估不出时间
            minutes < 1f -> "本章不到 1 分钟"
            else -> "本章余 ${kotlin.math.ceil(minutes).toInt()} 分钟"
        }
    }
    // 菜单的底栏盖在页脚上时，页脚淡掉，不在底栏下面露出半行字。
    val footerAlpha by animateFloatAsState(if (overlays.state.menu) 0f else 1f, Motion.standard(Motion.SHORT), label = "footer")
    StatusLine(
        // 审稿时章名在页眉上，页脚左边写在审哪部稿。
        if (reviewing) "《${vm.reading.book.collectAsStateWithLifecycle().value?.entry?.title.orEmpty()}》审稿" else chapter.title,
        // 左边已经写了章名，右边只写本章第几页和还剩多久（不再写“第几章 / 共几章”，免得和页码挤成“1/3 · 1/3 页”）。
        // 翻页模式的“N/M 页”前面加“第”；滚动模式的百分比原样写。
        if (reviewing) "${(place.bookFraction * 100).toInt()}%" else listOfNotNull(pos.label.ifEmpty { null }?.let { if (it.endsWith("页")) "第 $it" else it }, chapterLeft).joinToString(" · "),
        palette,
        Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = footerAlpha },
        place.bookFraction,
        // 系统状态栏藏起来时，页脚补上时间和电量。
        clock = settings.fullscreen,
        backdrop = settings.pageMode == PageMode.SCROLL,
        textSize = if (reviewing) TypeScale.Footnote else TypeScale.Micro,
    )
}

@Composable
private fun StatusLine(
    title: String,
    label: String,
    palette: ReaderPalette,
    modifier: Modifier,
    bookFraction: Float = 0f,
    clock: Boolean = false,
    /** 滚动模式正文会滚到页脚底下，要垫一层底色；翻页模式书页本来就停在页脚上面，不垫，免得盖住两侧的书口。 */
    backdrop: Boolean = true,
    textSize: TextUnit = TypeScale.Micro,
) {
    // 读到下一处时，全书进度线顺滑地走过去，而不是一格格跳：滚动时一小步一小步来，匀速跟上、不拖尾；跳章这种大步才缓动过去。
    val shown = remember { Animatable(bookFraction) }
    LaunchedEffect(bookFraction) {
        val step = abs(bookFraction - shown.value)
        when {
            Effects.noMotion || step < 0.0005f -> shown.snapTo(bookFraction)
            step < 0.02f -> shown.animateTo(bookFraction, tween(Motion.SHORT, easing = LinearEasing))
            else -> shown.animateTo(bookFraction, Motion.standard(Motion.MEDIUM))
        }
    }
    // 页脚：一根全书进度细线，下面一行小字——左边章名，右边页码和本章还剩多久。
    Column(
        modifier
            .fillMaxWidth()
            .background(if (backdrop) palette.background.copy(alpha = 0.92f) else Color.Transparent)
            .semantics { contentDescription = "全书已读 ${(bookFraction * 100).toInt()}%" }
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 28.dp, end = 28.dp, top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier.fillMaxWidth().height(1.dp).drawBehind {
                drawRect(palette.text.copy(alpha = 0.12f))
                drawRect(palette.accent, size = Size(size.width * shown.value, size.height))
            },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, color = palette.secondary, fontSize = textSize, letterSpacing = 0.04.em, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(label, color = palette.secondary, fontSize = textSize, letterSpacing = 0.04.em)
            if (clock) {
                Text(rememberClock(), color = palette.secondary, fontSize = TypeScale.Micro)
                rememberBattery()?.let { Text("$it%", color = palette.secondary, fontSize = TypeScale.Micro) }
            }
        }
    }
}

/** 当前时间“HH:mm”，在每分钟开始时更新。 */
@Composable
private fun rememberClock(): String {
    val format = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
    val time by produceState(format.format(java.util.Date())) {
        while (true) {
            val now = System.currentTimeMillis()
            value = format.format(java.util.Date(now))
            delay(60_000 - now % 60_000)
        }
    }
    return time
}

/** 电量百分比；系统广播是粘性的，注册时立即拿到当前值，之后随变化更新。 */
@Composable
private fun rememberBattery(): Int? {
    val context = LocalContext.current
    var level by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(context) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                val l = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1)
                if (l >= 0 && scale > 0) level = l * 100 / scale
            }
        }
        val sticky = androidx.core.content.ContextCompat.registerReceiver(
            context,
            receiver,
            android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        sticky?.let { receiver.onReceive(context, it) }
        onDispose { context.unregisterReceiver(receiver) }
    }
    return level
}
