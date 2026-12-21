package com.xycs.lingyuereader.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.DeskDirections
import com.xycs.lingyuereader.DeskFrame
import com.xycs.lingyuereader.DeskPoints
import com.xycs.lingyuereader.DeskRevision
import com.xycs.lingyuereader.WritingDesk
import com.xycs.lingyuereader.ai.ContextRecord
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.ForeshadowMoves
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.roundToInt

// ---------- 写作台的几块界面：要点卡、“写”、待收块下面的按钮、选中改的面板、“AI 收到了什么” ----------

/** 要点卡的测试标签（截图、测试找它的位置）。 */
internal const val POINTS_CARD_TAG = "desk-points"

/**
 * 正文上方的“本章要点”卡：点标题折起、展开。展开时每条一行，直接改（改了马上显示、停一下存进细纲卡）；
 * 最后一行空着，打字就加一条。空的时候那一行写“先写两三句：这章发生什么、停在哪儿”。
 * 下面“给我 3 个走向”：作者要了才问，三条里点一条，按它填要点。再下面一行“视角与伏笔”（[DeskFrameSection]），[frame] 为空时不显示。
 */
@Composable
internal fun DeskPointsCard(
    points: DeskPoints?,
    expanded: Boolean,
    onToggle: () -> Unit,
    onChange: (List<ChapterPoint>) -> Unit,
    directions: DeskDirections?,
    onDirections: () -> Unit,
    onPick: (Int) -> Unit,
    onCloseDirections: () -> Unit,
    onInspect: (String) -> Unit,
    modifier: Modifier = Modifier,
    frame: DeskFrame? = null,
    onFrame: (DeskFrame) -> Unit = {},
) {
    val c = LocalGroupedColors.current
    val list = points?.points.orEmpty()
    val filled = list.filter { it.text.isNotBlank() }
    val done = filled.count { it.done }
    val status = when {
        points == null -> "载入中"
        filled.isEmpty() -> "还没写"
        !points.saved -> "${filled.size} 条 · 按细纲推导，改了才存"
        done > 0 -> "${filled.size} 条 · 写过 $done 条"
        else -> "${filled.size} 条"
    }
    Column(
        modifier
            .testTag(POINTS_CARD_TAG)
            .fillMaxWidth()
            .background(c.background)
            .hairlineBottom(c.separator)
            .animateHeightChanges()
            .padding(start = 20.dp, end = 12.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(role = Role.Button, onClick = onToggle)
                .clearAndSetSemantics {
                    contentDescription = "本章要点，$status"
                    stateDescription = if (expanded) "已展开" else "已收起"
                    role = Role.Button
                    onClick(label = if (expanded) "收起本章要点" else "展开本章要点") { onToggle(); true }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("本章要点", color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(status, color = c.secondary, fontSize = TypeScale.Footnote, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
            Icon(LingYueIcons.ChevronDown, contentDescription = null, tint = c.tertiary,
                modifier = Modifier.size(18.dp).rotate(if (expanded) 180f else 0f))
        }
        if (!expanded || points == null) return@Column
        Column(Modifier.padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val rows = list.size + if (list.size < ChapterPoints.MAX) 1 else 0
            for (i in 0 until rows) key(i) {
                val p = list.getOrNull(i)
                PointRow(
                    number = i + 1,
                    text = p?.text.orEmpty(),
                    done = p?.done == true,
                    hint = if (p != null) "" else if (list.isEmpty()) WritingDesk.NO_POINTS else "再加一条……",
                    onText = { v ->
                        val t = v.replace("\n", "")
                        if (p != null) onChange(list.mapIndexed { j, q -> if (j == i) q.copy(text = t) else q })
                        else if (t.isNotBlank()) onChange(list + ChapterPoints.point(t).copy(text = t))
                    },
                    onRemove = if (p != null) ({ onChange(list.filterIndexed { j, _ -> j != i }) }) else null,
                )
            }
            DirectionsArea(directions, onDirections, onPick, onCloseDirections, onInspect)
            if (frame != null) DeskFrameSection(frame, onFrame)
        }
    }
}

/**
 * 要点下面折起的一行“视角与伏笔”：点开是视角人物、伏笔动作、事实边界三个编辑框（细纲卡上原有的三项，写的时候 AI 照读）。
 * 改了马上显示、停一下存（和要点一样）。折着时这一行后面写着填了哪几样。
 */
@Composable
internal fun DeskFrameSection(frame: DeskFrame, onChange: (DeskFrame) -> Unit) {
    val c = LocalGroupedColors.current
    var open by remember { mutableStateOf(false) }
    val moves = ForeshadowMoves.parse(frame.moves).size
    val filled = listOfNotNull(
        frame.pov.trim().takeIf { it.isNotEmpty() }?.let { "视角：$it" },
        "伏笔 $moves 条".takeIf { moves > 0 },
        "有事实边界".takeIf { frame.boundary.isNotBlank() },
    ).joinToString(" · ").ifEmpty { "没填" }
    Column(Modifier.padding(top = 6.dp).animateHeightChanges()) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp)
                .clickable(role = Role.Button) { open = !open }
                .clearAndSetSemantics {
                    contentDescription = "视角与伏笔，$filled"
                    stateDescription = if (open) "已展开" else "已收起"
                    role = Role.Button
                    onClick(label = if (open) "收起视角与伏笔" else "展开视角与伏笔") { open = !open; true }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("视角与伏笔", color = c.secondary, fontSize = TypeScale.Footnote, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(filled, color = c.tertiary, fontSize = TypeScale.Footnote, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
            Icon(LingYueIcons.ChevronDown, contentDescription = null, tint = c.tertiary,
                modifier = Modifier.size(16.dp).rotate(if (open) 180f else 0f))
        }
        if (!open) return@Column
        FrameField("视角人物", frame.pov, "这一章跟着谁的眼睛走", singleLine = true) { onChange(frame.copy(pov = it.replace("\n", ""))) }
        FrameField("伏笔动作", frame.moves, "一行一条：埋 / 推进 / 回收 / 暂缓：哪条伏笔") { onChange(frame.copy(moves = it)) }
        FrameField("事实边界", frame.boundary, "后面的章节不能和哪些点冲突") { onChange(frame.copy(boundary = it)) }
    }
}

/** “视角与伏笔”里的一项：左边小字项名，右边编辑框（空着时浅色提示）；读屏念项名。 */
@Composable
private fun FrameField(label: String, value: String, hint: String, singleLine: Boolean = false, onChange: (String) -> Unit) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 4.dp)) {
        Text(label, color = c.secondary, fontSize = TypeScale.Footnote, maxLines = 1,
            modifier = Modifier.width(64.dp).padding(top = 2.dp))
        Box(Modifier.weight(1f).padding(end = 8.dp)) {
            if (value.isEmpty()) Text(hint, color = c.tertiary, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                textStyle = TextStyle(color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine),
                cursorBrush = SolidColor(c.tint),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
            )
        }
    }
}

@Composable
internal fun PointRow(number: Int, text: String, done: Boolean, hint: String, onText: (String) -> Unit, onRemove: (() -> Unit)?) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.CenterStart) {
            if (onRemove != null) Text(if (done) "✓" else "$number", color = if (done) c.tint else c.secondary, fontSize = TypeScale.Footnote, maxLines = 1)
        }
        Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
            if (text.isEmpty()) Text(hint, color = c.tertiary, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
            BasicTextField(
                value = text,
                onValueChange = onText,
                textStyle = TextStyle(color = if (done) c.secondary else c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine),
                cursorBrush = SolidColor(c.tint),
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = if (onRemove != null) "第 $number 条要点" + (if (done) "（写过了）" else "") else "加一条要点"
                },
            )
        }
        if (onRemove != null) {
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onRemove)
                    .semantics { contentDescription = "删掉第 $number 条要点" },
                contentAlignment = Alignment.Center,
            ) { Icon(LingYueIcons.Close, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(14.dp)) }
        }
    }
}

@Composable
private fun DirectionsArea(
    directions: DeskDirections?,
    onDirections: () -> Unit,
    onPick: (Int) -> Unit,
    onClose: () -> Unit,
    onInspect: (String) -> Unit,
) {
    val c = LocalGroupedColors.current
    when {
        directions == null -> Row(Modifier.padding(top = 2.dp)) {
            PillButton("给我 3 个走向", onDirections)
        }
        directions.loading -> LoadingRow("AI 在想三个不同的走向……")
        else -> Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            directions.error?.let { ErrorText(it) }
            directions.result?.options?.forEachIndexed { i, d ->
                ChoiceCard(i + 1, d.title.ifBlank { "走向 ${i + 1}" }, listOf("发生什么" to d.what, "停在哪儿" to d.end), onClick = { onPick(i) })
            }
            if (directions.result != null) {
                Text("点一个，按它填进要点（接在已有的后面），再改两句。", color = c.secondary, fontSize = TypeScale.Footnote)
            }
            directions.problems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Footnote) }
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (directions.error != null) PillButton("再问一次", onDirections)
                PillButton("不用了", onClose)
                PillButton("AI 收到了什么", { onInspect(directions.requestId) })
            }
        }
    }
}

/**
 * 底栏的主按钮“写”：点一下写下一个要点，长按写完本章剩下的要点（读屏也有这两个动作）。墨色实心圆。
 * [writing] 为真时（有块在写）中间一个呼吸的小点，照样能点：编辑器不锁，可以接着写下一条。
 */
@Composable
internal fun DeskWriteButton(enabled: Boolean, writing: Boolean, onWrite: () -> Unit, onWriteRest: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val (fill, ink) = buttonColors(c, filled = true, enabled = enabled)
    Box(
        modifier
            .size(48.dp)
            .combinedClickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onWrite, onLongClick = onWriteRest)
            .clearAndSetSemantics {
                contentDescription = "写下一个要点"
                if (writing) stateDescription = "AI 在写"
                role = Role.Button
                onClick(label = "写下一个要点") { onWrite(); true }
                onLongClick(label = "写完本章剩下的要点") { onWriteRest(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(42.dp).pressScale(source, 0.95f).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
            Text("写", color = ink, fontSize = TypeScale.Headline, fontWeight = FontWeight.SemiBold, style = TypeScale.prose.copy(fontSize = TypeScale.Headline))
            if (writing) {
                val breath = streamCaretBreath(true)
                Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 7.dp).size(6.dp).clip(CircleShape)
                    .background(c.tint.copy(alpha = 0.4f + 0.6f * breath.value)))
            }
        }
    }
}

/**
 * 每个待收块下面那一行的按钮：收下 / 重写 / 不要 / AI 收到了什么（在写的块：停下 / AI 收到了什么）。
 * 位置按显示文字的排版算（[DeskPlan.action] 那一行），跟着正文滚动（滚动只在摆放时读，不重组）。
 */
@Composable
internal fun DeskBlockBars(
    plan: DeskPlan,
    layout: TextLayoutResult?,
    text: LayoutCoordinates?,
    viewport: LayoutCoordinates?,
    scroll: ScrollState,
    writing: Set<String>,
    onAccept: (DeskShownBlock) -> Unit,
    onRewrite: (DeskShownBlock) -> Unit,
    onDrop: (DeskShownBlock) -> Unit,
    onInspect: (DeskShownBlock) -> Unit,
) {
    if (layout == null || text?.isAttached != true || viewport?.isAttached != true) return
    if (layout.layoutInput.text.length != plan.displayLength) return
    val origin = viewport.localPositionOf(text, Offset.Zero)
    val density = LocalDensity.current
    val rowHeight = with(density) { 40.dp.toPx() }
    for (b in plan.blocks) key(b.block.id) {
        val line = layout.getLineForOffset(b.action.coerceAtMost(plan.displayLength - 1).coerceAtLeast(0))
        val top = layout.getLineTop(line)
        val bottom = layout.getLineBottom(line)
        val y = origin.y + top + ((bottom - top) - rowHeight) / 2f
        val busy = b.block.id in writing || b.block.state == BlockState.WRITING
        Row(
            Modifier
                .offset { IntOffset((origin.x - with(density) { 10.dp.toPx() }).roundToInt(), (y - scroll.value).roundToInt()) }
                .heightIn(min = 40.dp)
                .semantics { paneTitle = "第 ${b.number} 块待收" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val c = LocalGroupedColors.current
            if (b.lost) Tag("位置丢了", c.warning, Modifier.padding(end = 4.dp))
            when {
                busy -> {
                    Text("正在写", color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(horizontal = 10.dp))
                    BlockChip("停下", "停下第 ${b.number} 块") { onDrop(b) }
                }
                b.placeholder || b.block.state == BlockState.FAILED -> {
                    Text("没写成", color = c.warning, fontSize = TypeScale.Caption, modifier = Modifier.padding(horizontal = 10.dp))
                    BlockChip("重写", "重写第 ${b.number} 块") { onRewrite(b) }
                    BlockChip("不要", "不要第 ${b.number} 块") { onDrop(b) }
                }
                else -> {
                    BlockChip("收下", "收下第 ${b.number} 块", strong = true) { onAccept(b) }
                    BlockChip("重写", "重写第 ${b.number} 块") { onRewrite(b) }
                    BlockChip("不要", "不要第 ${b.number} 块") { onDrop(b) }
                }
            }
            BlockChip("AI 收到了什么", "第 ${b.number} 块：AI 收到了什么", quiet = true) { onInspect(b) }
        }
    }
}

/** 待收块、选中改里的小按钮：看着 32dp 高的胶囊，能点的范围 40dp。[strong] 朱字半粗（收下），[quiet] 次墨小字。 */
@Composable
private fun BlockChip(label: String, description: String, strong: Boolean = false, quiet: Boolean = false, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(
        Modifier
            .heightIn(min = 40.dp)
            .clip(Radius.Full)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.clip(Radius.Full).background(if (strong) c.accentSoft else c.background.copy(alpha = 0.9f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                label,
                color = when {
                    strong -> c.tint
                    quiet -> c.secondary
                    else -> c.label
                },
                fontSize = if (quiet) TypeScale.Footnote else TypeScale.Caption,
                fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
    }
}

/** 重写一块：可以加一句要求（不填就换个写法）。 */
@Composable
internal fun DeskRewriteDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var ask by remember { mutableStateOf("") }
    GlassDialog(show = true, title = "重写这一块", onDismissRequest = onDismiss) {
        GroupedTextField(value = ask, onValueChange = { ask = it }, label = "这次要怎么写（可不填）", singleLine = true, modifier = Modifier.fillMaxWidth())
        DialogButtons(onDismiss = onDismiss, onConfirm = { onConfirm(ask.trim()) }, confirmText = "重写")
    }
}

/**
 * 选中改的面板（键盘上方）：先挑怎么改（润色 / 扩写 / 缩写 / 按要求改），AI 改好以后正文里原地显示差异
 * （删的划线、加的朱字），这里一处一行：收这处、不要；或者整段收下、都不要。
 */
@Composable
internal fun DeskRevisePanel(
    revision: DeskRevision?,
    selected: Int,
    onRun: (WritingTask.EditMode, String) -> Unit,
    onTake: (Int) -> Unit,
    onDrop: (Int) -> Unit,
    onTakeAll: () -> Unit,
    onDropAll: () -> Unit,
    onInspect: (String) -> Unit,
    onClose: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val status = when {
        revision == null -> "选了 $selected 字"
        revision.loading -> "AI 在${revision.mode.label}……"
        revision.error != null -> "没改成"
        else -> "${revision.hunks.size} 处改动，在正文里看"
    }
    InlinePanel(title = "选中改", onClose = onClose, status = status, closeLabel = "收起选中改") {
        when {
            revision == null -> {
                var ask by remember { mutableStateOf("") }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(WritingTask.EditMode.POLISH, WritingTask.EditMode.EXPAND, WritingTask.EditMode.CONDENSE).forEach { m ->
                        PillButton(m.label, { onRun(m, ask.trim()) })
                    }
                }
                GroupedTextField(value = ask, onValueChange = { ask = it }, label = "按要求改：写一句要怎么改", singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                Row(Modifier.padding(top = 2.dp, bottom = 4.dp)) {
                    PillButton(WritingTask.EditMode.CUSTOM.label, { onRun(WritingTask.EditMode.CUSTOM, ask.trim()) }, enabled = ask.isNotBlank(), style = PillStyle.Filled)
                }
            }
            revision.loading -> LoadingRow("AI 在${revision.mode.label}选中的文字……")
            revision.error != null -> Column {
                ErrorText(revision.error)
                Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("AI 收到了什么", { onInspect(revision.requestId) })
                }
            }
            else -> Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                revision.problems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Footnote) }
                revision.hunks.forEachIndexed { i, h ->
                    val deleted = revision.region.substring(h.start.coerceIn(0, revision.region.length), h.end.coerceIn(0, revision.region.length))
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            buildAnnotatedString {
                                if (deleted.isNotEmpty()) withStyle(SpanStyle(color = c.secondary, textDecoration = TextDecoration.LineThrough)) { append(deleted.trim().take(40)) }
                                if (deleted.isNotEmpty() && h.added.isNotEmpty()) append(" → ")
                                if (h.added.isNotEmpty()) withStyle(SpanStyle(color = c.tint)) { append(h.added.trim().take(60)) }
                            },
                            fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "第 ${i + 1} 处：删「$deleted」，加「${h.added}」" },
                        )
                        BlockChip("收这处", "收下第 ${i + 1} 处", strong = true) { onTake(i) }
                        BlockChip("不要", "不要第 ${i + 1} 处") { onDrop(i) }
                    }
                }
            }
        }
        if (revision != null && !revision.loading && revision.error == null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillButton("整段收下", onTakeAll, style = PillStyle.Filled)
                PillButton("都不要", onDropAll)
                PillButton("AI 收到了什么", { onInspect(revision.requestId) })
            }
        }
    }
}

/**
 * “AI 收到了什么”：这次请求发出去的各块（字数、估的 token，点一块展开看原文：前情里上一章的交接卡、本章要点里的事实边界都在这里），
 * 没发的（对 AI 隐藏的、和这次不沾边的）和为什么、放不下省掉的。写着的时候也能看（组装好就有）。
 */
@Composable
internal fun DeskContextSheet(record: ContextRecord?, onDismiss: () -> Unit) {
    GlassSheet(show = record != null, title = "AI 收到了什么", onDismissRequest = onDismiss) {
        val r = record ?: return@GlassSheet
        val c = LocalGroupedColors.current
        Column(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("${r.task} · 约 ${r.inputTokens} token（这次最多 ${r.budget.input}）", color = c.secondary, fontSize = TypeScale.Caption)
            SectionHeader("发出去的（点一块看原文）", Modifier.padding(top = 8.dp))
            var shown by remember(r) { mutableStateOf<Int?>(null) }
            r.sections.forEachIndexed { i, s ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 32.dp).clickable(role = Role.Button) { shown = if (shown == i) null else i },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(s.part.title, color = c.label, fontSize = TypeScale.Body, modifier = Modifier.weight(1f))
                    Text("${s.chars} 字 · 约 ${s.tokens} token", color = c.secondary, fontSize = TypeScale.Footnote)
                }
                if (shown == i) Text(s.text, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
            LeftOutList("没发：对 AI 隐藏的", r.hidden.map { it.what to it.why })
            LeftOutList("没带：和这次不沾边的", r.skipped.map { it.what to it.why })
            LeftOutList("放不下，省掉的", r.trimmed.map { it.what to "省了 ${it.chars} 字" })
            Row(Modifier.padding(top = 12.dp)) { PillButton("关闭", onDismiss) }
        }
    }
}

@Composable
private fun LeftOutList(title: String, items: List<Pair<String, String>>) {
    if (items.isEmpty()) return
    val c = LocalGroupedColors.current
    SectionHeader(title, Modifier.padding(top = 10.dp))
    items.forEach { (what, why) ->
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.label)) { append(what) }
                withStyle(SpanStyle(color = c.secondary)) { append("：$why") }
            },
            fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
        )
    }
}

/** “你改过 x%”：AI 写的字里作者改过多少（来源标记算的）；[inferred] 是按改稿学习推断的，注“推断”。没有 AI 写的字为空。 */
internal fun editedShareLabel(share: Double?, inferred: Boolean): String? {
    share ?: return null
    val percent = (share * 100).roundToInt().coerceIn(0, 100)
    return "你改过 $percent%" + if (inferred) "（推断）" else ""
}
