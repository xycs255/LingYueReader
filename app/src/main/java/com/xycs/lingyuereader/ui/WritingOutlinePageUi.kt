package com.xycs.lingyuereader.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.data.HandoffEdit
import com.xycs.lingyuereader.NextLine
import com.xycs.lingyuereader.NextProposal
import com.xycs.lingyuereader.OutlineRow
import com.xycs.lingyuereader.OutlineStatus
import com.xycs.lingyuereader.OutlinePlan
import com.xycs.lingyuereader.SummaryProgress
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.ChapterHandoff
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.Handoffs
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.WritingDesk
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Text

// ---------- 写作模式 v2：章纲的界面（控制在 WritingOutlinePage.kt） ----------
//
// 第 7 步起章纲画在作品页上、占了原来规划树的位置：卷行、章行、拖动和菜单在 WritingOutlineListUi.kt，这里是章行下面的要点块、
// 上面那一组（“接下来 10 章”、补摘要）、“接下来几章”的底部面板和交接卡面板。

/** 状态点的颜色：未写用淡墨，在写用强调色，已收尾用墨色（和定稿同一个意思：写完、定下来）。都是配色里已有的色。 */
internal fun outlineColor(status: OutlineStatus, c: GroupedColors): Color = when (status) {
    OutlineStatus.UNWRITTEN -> c.tertiary
    OutlineStatus.WRITING -> c.tint
    OutlineStatus.WRAPPED -> c.label
}

/**
 * 章纲标题下面那几行：“接下来 10 章”（AI 给一版，你来勾）；有正文、没摘要的章时多一行“补摘要”（导入的长书一下子几十章，
 * 复用 [com.xycs.lingyuereader.WritingAi.summarizeAll]：一章一次请求，写一章存一章，能停，再点接着补）。正在补时那一行原地换成进度和“停止”，
 * 排序时别的都收起来，进度还留着。
 */
@Composable
internal fun OutlineHead(
    rows: List<OutlineRow>?,
    aiReady: Boolean,
    nextLoading: Boolean,
    summary: SummaryProgress?,
    reorderMode: Boolean,
    onNext: () -> Unit,
    onSummaries: () -> Unit,
    onStop: () -> Unit,
) {
    val planned = rows?.count { it.written.isNotEmpty() }
    val missing = rows?.let { OutlinePlan.needSummary(it).size } ?: 0
    PlainSection(rule = true) {
        if (!reorderMode) row {
            NavRow(
                "接下来 ${WritingTask.DEFAULT_NEXT} 章",
                value = if (!aiReady) "要先设置 AI 服务" else if (planned == null) "AI 给一版，你来勾" else "${rows.size} 章，$planned 章有要点",
                icon = LingYueIcons.Sparkle,
                enabled = !nextLoading,
            ) { onNext() }
        }
        if (summary != null) row { SummarizingRow(summary, onStop) }
        else if (missing > 0 && !reorderMode) row {
            NavRow("补摘要", value = "$missing 章没摘要", icon = LingYueIcons.ListView, subtitle = "写后面的章时当前情，中途能停") { onSummaries() }
        }
    }
}

/** 正在补摘要：第几章、章名，右边正红的“停止”。写好一章存一章，停下以后再点“补摘要”接着补。 */
@Composable
private fun SummarizingRow(summary: SummaryProgress, onStop: () -> Unit) {
    val c = LocalGroupedColors.current
    GroupedRow {
        Spinner(Modifier.padding(end = 14.dp), size = 20.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("正在补章节摘要 ${summary.done + 1}/${summary.total}", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium)
            Text(summary.title, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // 字的右边对齐页边：文字按钮自己两边各留了 14dp。
        TextAction("停止", onStop, Modifier.offset(x = 14.dp), destructive = true)
    }
}

/**
 * 章行下面那一块：第一条要点（点了展开逐条改），下面一排小标签：“收尾后改过”“可能过时”“按旧细纲推导”和挂的伏笔（点了去账本）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OutlinePointsBlock(r: OutlineRow, expanded: Boolean, onToggle: () -> Unit, onPoints: (List<ChapterPoint>) -> Unit, onPromise: () -> Unit) {
    val c = LocalGroupedColors.current
    val first = r.written.firstOrNull()?.text
    Column(Modifier.fillMaxWidth()) {
        // 要点：收着只露第一条（还有几条写在后面），点了展开逐条改。
        val more = r.written.size - 1
        val tagged = r.editedAfterWrap || r.stale != null || !r.saved && first != null || r.promises.isNotEmpty()
        Text(
            (first ?: "还没有要点，点这里写") + if (more > 0 && !expanded) "（还有 $more 条）" else "",
            color = c.secondary,
            fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle)
                .semantics { contentDescription = "第${r.number}章要点：" + (first ?: "还没有") + if (expanded) "，收起" else "，点开改" }
                .padding(start = OutlineTextStart, end = Spacing.Page, bottom = if (tagged) 8.dp else 14.dp),
        )
        if (tagged) {
            FlowRow(
                Modifier.fillMaxWidth().padding(start = OutlineTextStart, end = Spacing.Page, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (r.editedAfterWrap) OutlineTag("收尾后改过", c.warning)
                r.stale?.let { why -> OutlineTag("可能过时", c.warning, Modifier.semantics { contentDescription = "第${r.number}章要点可能过时：$why" }) }
                if (!r.saved && first != null) OutlineTag("按旧细纲推导", c.secondary)
                r.promises.forEach { p ->
                    OutlineTag("${p.label}：${p.text}", if (p.done) c.secondary else c.label,
                        Modifier.clip(Radius.Full).clickable(role = Role.Button, onClick = onPromise)
                            .semantics { contentDescription = "第${r.number}章伏笔：${p.label}「${p.text}」，去故事账本看" })
                }
            }
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = OutlineTextStart, end = 12.dp, bottom = 8.dp)) {
                r.stale?.let { Text(it + "：看一眼还对不对，改了就不再标。", color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
                val list = r.points
                val count = list.size + if (list.size < ChapterPoints.MAX) 1 else 0
                for (i in 0 until count) key(i) {
                    val p = list.getOrNull(i)
                    PointRow(
                        number = i + 1,
                        text = p?.text.orEmpty(),
                        done = p?.done == true,
                        hint = if (p != null) "" else if (list.isEmpty()) WritingDesk.NO_POINTS else "再加一条……",
                        onText = { v ->
                            val t = v.replace("\n", "")
                            if (p != null) onPoints(list.mapIndexed { j, q -> if (j == i) q.copy(text = t) else q })
                            else if (t.isNotBlank()) onPoints(list + ChapterPoints.point(t).copy(text = t))
                        },
                        onRemove = if (p != null) ({ onPoints(list.filterIndexed { j, _ -> j != i }) }) else null,
                    )
                }
            }
        }
    }
}

/** 章行下面的小标签：描边的胶囊，24dp 高；字色按意思（赭是提醒，墨是能点的伏笔，次墨是说明）。 */
@Composable
private fun OutlineTag(text: String, color: Color, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Box(modifier.heightIn(min = 24.dp).border(Spacing.Hairline, c.outline, Radius.Full).padding(horizontal = 10.dp, vertical = 3.dp), contentAlignment = Alignment.Center) {
        Text(text, color = color, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** “接下来几章”的底部面板：在问、读回答时丢了的，一章一条（勾、改、已有要点的勾“替换”），下面收下、重来、AI 收到了什么。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NextSheet(
    next: NextProposal?,
    onEdit: (Int, (NextLine) -> NextLine) -> Unit,
    onApply: () -> Unit,
    onAgain: () -> Unit,
    onInspect: (String) -> Unit,
    onClose: () -> Unit,
) {
    GlassSheet(show = next != null, title = "接下来 ${WritingTask.DEFAULT_NEXT} 章", onDismissRequest = onClose) {
        val p = next ?: return@GlassSheet
        val c = LocalGroupedColors.current
        Column(
            Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("从第 ${p.first} 章起。勾了的收下：目录里有的章填进要点，没有的在最后一卷末新建；已经有要点的章，勾了“替换”才换。",
                color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
            when {
                p.loading -> LoadingRow("AI 在排接下来几章……")
                p.error != null -> ErrorText(p.error)
            }
            p.problems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
            p.lines.forEachIndexed { i, line -> key(i) { NextLineRow(line) { t -> onEdit(i, t) } } }
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val n = p.lines.count { it.writes }
                PillButton(if (p.saving) "在收……" else if (n > 0) "收下 $n 章" else "收下", onApply, style = PillStyle.Filled,
                    enabled = !p.loading && !p.saving && p.lines.isNotEmpty())
                PillButton("重来", onAgain, enabled = !p.loading && !p.saving)
                PillButton("AI 收到了什么", { onInspect(p.requestId) })
                PillButton("不要了", onClose)
            }
        }
    }
}

/** “接下来几章”的一条：左边勾，右边第几章（落到哪一章）、要点（能改）；那一章已有要点时写出来，下面勾“替换”。 */
@Composable
private fun NextLineRow(line: NextLine, onChange: ((NextLine) -> NextLine) -> Unit) {
    val c = LocalGroupedColors.current
    val n = line.number
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(48.dp)
                .toggleable(value = line.chosen, role = Role.Checkbox) { v -> onChange { it.copy(chosen = v) } }
                .semantics { contentDescription = "第${n}章：收下" },
            contentAlignment = Alignment.Center,
        ) { LingYueCheckbox(line.chosen, onClick = null) }
        Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("第${n}章 · " + if (line.targetId == null) "新的一章" else "「${line.targetTitle}」", color = c.secondary, fontSize = TypeScale.Caption)
            GroupedTextField(value = line.text, onValueChange = { v -> onChange { it.copy(text = v.replace("\n", "")) } }, label = "这一章发生什么",
                modifier = Modifier.fillMaxWidth())
            if (line.existing.isNotEmpty()) {
                Text("已有要点：" + line.existing.joinToString("；"), color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
                Row(
                    Modifier.heightIn(min = 40.dp)
                        .toggleable(value = line.replace, role = Role.Checkbox) { v -> onChange { it.copy(replace = v) } }
                        .semantics(mergeDescendants = true) { contentDescription = "第${n}章：替换已有要点" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LingYueCheckbox(line.replace, onClick = null)
                    Text("替换", color = if (line.replace) c.label else c.secondary, fontSize = TypeScale.Footnote)
                }
            }
        }
    }
}

/**
 * 一章的交接卡面板（章纲长按菜单里的“交接卡”）：这一章结尾的场景、在场人物（一行一人，“名字：在做什么；什么状态”）、情绪基调、
 * 没了结的（一行一条，最多 [Handoffs.MAX_OPEN] 条）、章末钩子。存下记成“你改过的”，不会被自动整理盖掉；
 * 存过的还能“换回自动抽的”（删掉存着的那份，以后本机从结尾抽）。[edit] 为空时不显示。
 */
@Composable
internal fun HandoffSheet(edit: HandoffEdit?, onSave: (ChapterHandoff) -> Unit, onReset: () -> Unit, onClose: () -> Unit) {
    GlassSheet(show = edit != null, title = edit?.let { "交接卡 · ${it.title}" } ?: "交接卡", onDismissRequest = onClose) {
        val e = edit ?: return@GlassSheet
        val c = LocalGroupedColors.current
        val card = e.card
        var scene by remember(e) { mutableStateOf(card.scene) }
        var people by remember(e) { mutableStateOf(card.people.joinToString("\n") { it.line() }) }
        var mood by remember(e) { mutableStateOf(card.mood) }
        var open by remember(e) { mutableStateOf(card.open.joinToString("\n")) }
        var hook by remember(e) { mutableStateOf(card.hook) }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                when {
                    e.outdated -> "这是你改过的那份；这一章正文之后又改过，看一眼还对不对。"
                    e.stored -> "${card.origin.label}那份。写作台写下一章时把它带给 AI，开头先接住这里。"
                    else -> "还没存过：这是本机从这一章结尾抽的，写下一章时带给 AI 的就是它；改了存下就是你的。"
                },
                color = if (e.outdated) c.warning else c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
            )
            GroupedTextField(value = scene, onValueChange = { scene = it }, label = "场景", modifier = Modifier.fillMaxWidth())
            GroupedTextField(value = people, onValueChange = { people = it }, label = "在场人物（一行一人：名字：在做什么；什么状态）",
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp))
            GroupedTextField(value = mood, onValueChange = { mood = it }, label = "情绪基调", modifier = Modifier.fillMaxWidth())
            GroupedTextField(value = open, onValueChange = { open = it }, label = "没了结的（一行一条，最多 ${Handoffs.MAX_OPEN} 条）",
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp))
            GroupedTextField(value = hook, onValueChange = { hook = it }, label = "章末钩子", modifier = Modifier.fillMaxWidth())
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillButton("存下", {
                    onSave(card.copy(
                        scene = scene, mood = mood, hook = hook,
                        people = people.lines().mapNotNull(Handoffs::person),
                        open = open.lines().map { it.trim() }.filter { it.isNotEmpty() },
                    ))
                }, style = PillStyle.Filled)
                if (e.stored) PillButton("换回自动抽的", onReset)
                PillButton("不改了", onClose)
            }
        }
    }
}
