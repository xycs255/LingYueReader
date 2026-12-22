package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.heading
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import com.xycs.lingyuereader.ui.glass.readerSurface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.tts.ReadAloudState
import com.xycs.lingyuereader.tts.SleepTimer
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text

/** 听书时浮在底部的控制条：播放/暂停、设置、停止；暂停后跳转可从这里回到原位。 */
@Composable
internal fun ReadAloudBar(
    state: ReadAloudState,
    palette: ReaderPalette,
    returnChapter: String? = null,
    onReturn: (() -> Unit)? = null,
    onSettings: () -> Unit,
) {
    // 出错用阅读面板配色里的删除色（随书页深浅调过），不用强调色——强调色在这里是“播放”的意思。
    val danger = remember(palette) { readerGroupedColors(palette, palette.accent).danger }
    Row(
        Modifier
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, bottom = 36.dp)
            .fillMaxWidth()
            .readerSurface(RoundedCornerShape(Radius.XLarge), palette)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = ReadAloud::toggle) {
            Icon(
                if (state.playing) LingYueIcons.Pause else LingYueIcons.Play,
                contentDescription = if (state.playing) "暂停听书" else "继续听书",
                tint = palette.accent,
            )
        }
        Column(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(Radius.Medium))
                .clickable(role = Role.Button, onClick = onSettings)
                .semantics { contentDescription = "打开听书设置" }
                .padding(horizontal = 6.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                state.error ?: if (state.playing) "正在听书" else "已暂停",
                color = if (state.error != null) danger else palette.text,
                fontSize = TypeScale.Caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(state.chapterTitle, progressLabel(state), timerLabel(state.timer)).joinToString(" · "),
                color = palette.secondary,
                fontSize = TypeScale.Micro,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 暂停听书后从目录/搜索跳转，复用这个图标位；设置仍可从中央详情打开。
        if (!state.playing && returnChapter != null && onReturn != null) {
            IconButton(onClick = onReturn, modifier = Modifier.size(48.dp)) {
                Icon(LingYueIcons.Back, contentDescription = "回到刚才 · $returnChapter", tint = palette.accent)
            }
        } else {
            IconButton(onClick = onSettings) {
                Icon(LingYueIcons.Timer, contentDescription = "语速与定时", tint = palette.text)
            }
        }
        IconButton(onClick = ReadAloud::stop) {
            Icon(LingYueIcons.Close, contentDescription = "停止听书", tint = palette.text)
        }
    }
}

/** “本章 35%”：按本章第几句估算。 */
internal fun progressLabel(state: ReadAloudState): String? =
    if (state.sentences <= 0) null else "本章 ${(state.sentence + 1) * 100 / state.sentences}%"

private fun timerLabel(timer: SleepTimer): String? = when (timer) {
    SleepTimer.Off -> null
    SleepTimer.EndOfChapter -> "本章读完停止"
    is SleepTimer.At -> "约 ${ReadAloud.minutesLeft(timer)} 分钟后停止"
}

/**
 * 听书面板：顶上是第几句和上一句 / 播放（墨色）/ 下一句，下面是语速滑块、定时关闭（两行胶囊），
 * 最后一行“听书声音 ›”去“我的 → 听书声音”（用哪种声音、选声音、离线模型、AI 朗读都在那一页设）。
 */
@Composable
internal fun ReadAloudSheet(
    state: ReadAloudState,
    palette: ReaderPalette,
    onRate: (Float) -> Unit,
    onTimer: (Int?) -> Unit = ReadAloud::setTimer,
    tint: Color = palette.accent,
    /** 去听书声音页；为空不显示。 */
    onVoiceSettings: (() -> Unit)? = null,
) {
    ProvideReaderColors(palette, tint) {
        val c = LocalGroupedColors.current
        var rate by remember(state.bookId) { mutableStateOf(state.rate) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text("听书", color = c.label, style = TypeScale.title, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).semantics { heading() })
            Text(
                if (state.sentences > 0) "${state.chapterTitle} · 第 ${state.sentence + 1} / ${state.sentences} 句" else state.chapterTitle,
                color = c.secondary,
                fontSize = TypeScale.Caption,
                lineHeight = TypeScale.CaptionLine,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp).padding(top = 2.dp),
                textAlign = TextAlign.Center,
            )
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = ReadAloud::previousSentence) {
                    Icon(LingYueIcons.ChevronBackward, contentDescription = "上一句", tint = c.label, modifier = Modifier.size(30.dp))
                }
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(c.ink)
                        .clickable(role = Role.Button, onClick = ReadAloud::toggle)
                        .semantics { contentDescription = if (state.playing) "暂停听书" else "继续听书" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (state.playing) LingYueIcons.Pause else LingYueIcons.Play, contentDescription = null, tint = c.onInk, modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = ReadAloud::nextSentence) {
                    Icon(LingYueIcons.ChevronForward, contentDescription = "下一句", tint = c.label, modifier = Modifier.size(30.dp))
                }
            }
            GroupedSection {
                row {
                    LabeledSliderRow(
                        "语速",
                        rate,
                        "%.1f×".format(rate),
                        0.5f..2f,
                        steps = 14,
                        onValueChangeFinished = { onRate(rate) },
                    ) { rate = it }
                }
            }
            state.error?.let { ErrorText(it, Modifier.padding(horizontal = 28.dp, vertical = 4.dp)) }
            if (state.review) GroupedSection(
                header = "听稿时，耳机这样按",
                footer = "记上了会轻响一声，朗读不停。句子刚开头就按，算上一句的。平时听书，按两下仍是下一句。有的耳机不把“按两下”传给手机，那就用锁屏或页底的“记一处”。",
            ) {
                listOf("按一下" to "暂停、继续", "按两下" to "记一处", "按三下" to "上一句再听一遍").forEach { (press, does) -> row { ValueRow(press, does) } }
            }
            val selected = when (val t = state.timer) {
                SleepTimer.Off -> null
                SleepTimer.EndOfChapter -> 0
                is SleepTimer.At -> t.minutes
            }
            TimerPicker(selected, timerLabel(state.timer), onTimer)
            onVoiceSettings?.let { open ->
                GroupedSection(footer = "锁屏后接着读，通知栏、耳机都能暂停、换句。") {
                    row { NavRow("听书声音", value = voiceSummary(state), onClick = open) }
                }
            }
        }
    }
}

/** 定时关闭：几个胶囊排成两行，选中的垫朱浅（墨水屏黑底白字）；定了时，标题右边写还剩多久。 */
@Composable
private fun TimerPicker(selected: Int?, remaining: String?, onTimer: (Int?) -> Unit) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, bottom = 6.dp)) {
        Text("定时关闭", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.weight(1f).semantics { heading() })
        if (remaining != null) Text(remaining, color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
    Column(Modifier.padding(start = Spacing.Page, end = Spacing.Page, bottom = 20.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf<Pair<Int?, String>>(null to "不定时", 15 to "15 分钟", 30 to "30 分钟", 60 to "60 分钟", 0 to "本章结束").chunked(3).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                line.forEach { (minutes, label) -> ChoicePill(label, minutes == selected, Modifier.weight(1f)) { onTimer(minutes) } }
                repeat(3 - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 听书面板上“听书声音”右边的灰字：正在用的离线模型、AI 服务商，或“系统语音”。 */
internal fun voiceSummary(state: ReadAloudState): String = state.aiLabel ?: "系统语音"
