package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.Follow
import com.xycs.lingyuereader.PackState
import com.xycs.lingyuereader.ai.AiTurn
import com.xycs.lingyuereader.dict.DictPack
import com.xycs.lingyuereader.dict.DictPacks
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.dict.ZhEntry
import com.xycs.lingyuereader.dict.ZhSense
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/** 释义上面的一行小字：左边哪本词典，右边在线离线、简体繁体。 */
@Composable
internal fun SourceLabel(source: String, note: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(source, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.weight(1f).alignByBaseline())
        if (note.isNotEmpty()) Text(note, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, textAlign = TextAlign.End, modifier = Modifier.alignByBaseline())
    }
}

/** 几条释义：朱色编号，词性和通行范围写成前面的小字，书证另起一行。[brief] 是小卡片上的：每条最多三行，只有一条时才带书证。 */
@Composable
internal fun SenseList(senses: List<ZhSense>, brief: Boolean = false, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (brief) 6.dp else 8.dp)) {
        senses.forEachIndexed { i, s ->
            Row {
                Text(s.no ?: "${i + 1}", color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.BodyLine, modifier = Modifier.width(20.dp).alignByBaseline())
                Column(Modifier.weight(1f).alignByBaseline(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val lead = listOf(s.pos, s.where).filter { it.isNotEmpty() }.joinToString(" · ")
                    Text(
                        buildAnnotatedString {
                            if (lead.isNotEmpty()) withStyle(SpanStyle(color = c.secondary, fontSize = TypeScale.Caption)) { append("$lead  ") }
                            append(s.text)
                        },
                        color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine,
                        maxLines = if (brief) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                    )
                    if (s.quote.isNotEmpty() && (!brief || senses.size == 1)) Text(
                        s.quote, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                        maxLines = if (brief) 2 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 一本下载的词典查到的几条（多音字一个读音一条，一个简体词可能对着几个繁体词头）。[shown] 是上面大字旁边已经写着的读音。 */
@Composable
internal fun PackEntries(pack: DictPack, entries: List<ZhEntry>, shown: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val heads = entries.map { it.head }.distinct().size > 1
    fun plain(reading: String) = reading.lowercase().filterNot { it.isWhitespace() || it in "'’-" }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SourceLabel("${pack.title} · ${pack.script}", "")
        entries.forEach { e ->
            // 只有一条、读音又和上面大字旁边的一样时不再写。
            val reading = e.reading.takeIf { it.isNotEmpty() && (entries.size > 1 || plain(it) != plain(shown)) }
            val title = listOfNotNull(e.head.takeIf { heads }, reading, e.also.ifEmpty { null })
            if (title.isNotEmpty()) Text(title.joinToString("  "), color = c.tint, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
            SenseList(e.senses)
            listOf("近义" to e.similar, "反义" to e.opposite).forEach { (label, words) ->
                if (words.isNotBlank()) Row(Modifier.padding(start = 20.dp)) {
                    Text(label, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.BodyLine, modifier = Modifier.padding(end = 10.dp).alignByBaseline())
                    Text(words, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.weight(1f).alignByBaseline())
                }
            }
        }
    }
}

/** 多半是选偏了：微调选区，或者直接点原句里挨着的词。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NearbyWords(word: String, nearby: List<Pair<String, IntRange>>, onAdjust: (Int, Int) -> Unit, onPick: (IntRange) -> Unit, more: @Composable () -> Unit = {}) {
    val c = LocalGroupedColors.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("没有“$word”这个词。可能多选或少选了字：", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
        SelectionAdjust(onAdjust, framed = false)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            nearby.forEachIndexed { i, (w, range) -> PillButton(w, { onPick(range) }, style = if (i == 0) PillStyle.Tinted else PillStyle.Plain) }
        }
        more()
    }
}

/** [FollowBlock] 里已经有“让 AI 解释”或 AI 的回答、出错重试：别处不再放“AI 释义”。 */
internal fun followsAi(follow: Follow?, sources: List<FollowSource>): Boolean =
    if (follow == null) sources.firstOrNull() == FollowSource.AI else follow.source == FollowSource.AI

/**
 * 手机里的词典都没有这个词时的一块：先问要不要接着问（[sources] 第一家），问着、问到了、没问成各一个样子。
 * [auto] 是“查不到就自动问”；[full] 在完整释义里，问来的义项都列出来。
 */
@Composable
internal fun FollowBlock(
    follow: Follow?,
    sources: List<FollowSource>,
    auto: Boolean,
    ai: AiGlossState,
    onAsk: () -> Unit,
    onAuto: (Boolean) -> Unit,
    full: Boolean = false,
) {
    val c = LocalGroupedColors.current
    val turn = ai.turn
    val first = sources.firstOrNull()
    when {
        // 自己点了“AI 释义”的，和接着问到 AI 一样显示。
        follow == null && turn != null || follow?.source == FollowSource.AI && follow.error == null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                turn == null || turn.loading && turn.answer.isEmpty() && turn.error == null -> Asking("AI")
                turn.error != null && turn.answer.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Missing("词典里没有这个词。")
                    // 自己点的重试还是问 AI：它可能没排在“接着查”里。
                    Trouble(turn.error, if (follow == null) ai.request else onAsk)
                }
                else -> AiGlossBlock(ai, turn)
            }
            // 先点了 AI 的，汉典这些照样能问。
            if (follow == null && first != null && first != FollowSource.AI && turn?.loading == false) AskRow(first, ai = false, onAsk)
        }
        follow == null && first == null -> Missing("词典里没有这个词。")
        follow == null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Missing("词典里没有这个词。")
            AskRow(first!!, FollowSource.AI in sources, onAsk)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = auto, role = Role.Switch, onValueChange = onAuto),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("以后没有中文释义就自动问", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                    if (FollowSource.AI in sources) Text("问 AI 时会带上原句和书名", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                }
                LingYueSwitch(auto)
            }
        }
        else -> OnlineAnswer(follow, full, missing = true, onAsk)
    }
}

/** 一家在线词典的回答：问着、问到了、没问成、它也没有。[missing] 是手机里的词典没有这个词。 */
@Composable
internal fun OnlineAnswer(follow: Follow, full: Boolean, missing: Boolean, onRetry: () -> Unit) {
    when {
        follow.loading -> Asking(follow.source.label, missing)
        follow.entry != null -> Column(verticalArrangement = Arrangement.spacedBy(if (full) 8.dp else 6.dp)) {
            SourceLabel(follow.source.label, if (follow.source == FollowSource.FREE) "在线 · 英文释义" else "在线")
            if (full) SenseList(follow.entry.senses) else SenseList(follow.entry.brief(), brief = true)
        }
        follow.error != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (missing) Missing("词典里没有这个词。")
            Trouble(follow.error, onRetry)
        }
        else -> Missing(if (missing) "词典里没有这个词，${follow.source.label.pad()}也没有。" else "${follow.source.label}没有这个词。")
    }
}

@Composable
private fun Missing(text: String) {
    Text(text, color = LocalGroupedColors.current.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
}

/** “让 AI 解释”：描边的一整行，右边写清楚会发出去什么。[ai] 是这一家没有时会接着问 AI。 */
@Composable
internal fun AskRow(source: FollowSource, ai: Boolean, onAsk: () -> Unit) {
    val c = LocalGroupedColors.current
    val shape = RoundedCornerShape(Radius.Medium)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(shape).border(1.dp, c.outline, shape)
            .clickable(role = Role.Button, onClick = onAsk).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(if (source == FollowSource.AI) LingYueIcons.Sparkle else LingYueIcons.Search, contentDescription = null, tint = c.tint, modifier = Modifier.size(20.dp))
        Text(if (source == FollowSource.AI) "让 AI 解释" else "问${source.label.pad()}", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
        Text(
            if (source == FollowSource.AI) "会发送词、原句和书名" else if (ai) "先只发这个词，没有再问 AI" else "只发送这个词",
            color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
        )
    }
}

/** 正在问：两道灰条占着位置，答案来了不跳。 */
@Composable
private fun Asking(name: String, missing: Boolean = true) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(if (missing) "词典里没有，正在问${name.pad()}……" else "正在问${name.pad()}……", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
        listOf(0.78f, 0.46f).forEach { Box(Modifier.fillMaxWidth(it).height(12.dp).clip(Radius.Full).background(c.track)) }
    }
}

/** 没问成：原因和“重试”。 */
@Composable
private fun Trouble(message: String, onRetry: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).background(c.fill).padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, color = c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
        PillButton("重试", onRetry, Modifier.padding(start = 8.dp))
    }
}

/** AI 的回答：标明是谁答的、按什么答的。 */
@Composable
internal fun AiGlossBlock(ai: AiGlossState, turn: AiTurn) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SourceLabel("AI 释义", "${ai.provider} · 按原句解释")
        AiGlossText(turn, ai.request)
    }
}

/** 英文名字和汉字之间空一格。 */
internal fun String.pad(): String = if (first().code < 128) " $this" else this

// ---------- 下载中文词典 ----------

/** 一本能下载的词典：名字、简体繁体、大小，右边“下载”；下着的是进度和“取消”。[inset] 是左右留白。 */
@Composable
internal fun PackDownloadRow(pack: DictPack, state: PackState, onDownload: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier, update: Boolean = false) {
    val c = LocalGroupedColors.current
    val task = state.task?.takeIf { it.pack == pack.id }
    Row(modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (update) "${pack.title}有新版" else pack.title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium)
            Text(
                if (task != null) task.status else "${pack.sizeLabel} · ${pack.script} · ${pack.summary}",
                color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
            )
            if (task != null) FillBar(task.fraction, Modifier.fillMaxWidth().padding(top = 6.dp))
            state.error?.takeIf { it.pack == pack.id && task == null }?.let { ErrorText(it.message) }
        }
        when {
            task != null -> TextAction("取消", onCancel)
            // 一次下一本：另一本在下时这个先等着。
            else -> PillButton(if (update) "更新" else "下载", onDownload, style = PillStyle.Tinted, enabled = state.task == null)
        }
    }
}

/** 一本中文词典都没装：在查词卡片上直接选一本下载。 */
@Composable
internal fun PackOffer(state: PackState, onDownload: (DictPack) -> Unit, onCancel: () -> Unit, onDismiss: () -> Unit) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).background(c.fill).padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 4.dp)) {
        Text("装一本中文词典，长按就有中文释义", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium)
        DictPacks.ALL.forEachIndexed { i, p ->
            if (i > 0) Hairline()
            PackDownloadRow(p, state, { onDownload(p) }, onCancel)
        }
        Hairline()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("下好后不联网也能查，在“词典”里能删", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.weight(1f))
            TextAction("以后不提", onDismiss)
        }
    }
}
