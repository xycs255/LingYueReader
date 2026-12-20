package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.NextLine
import com.xycs.lingyuereader.NextProposal
import com.xycs.lingyuereader.OutlineRow
import com.xycs.lingyuereader.OutlineStatus
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.WritingDesk
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

// ---------- 写作模式 v2：章纲页的界面（控制在 WritingOutlinePage.kt） ----------
//
// 目录即章纲：按卷，一章一行。行上：状态点、第几章和章名（点了去写作台）、第一条要点（点了就地展开改）、挂的伏笔、“可能过时”。
// 顶上“接下来 10 章”：AI 给一版，底部面板里逐条勾、改；已有要点的章不勾“替换”不动。

/** 状态点的颜色：未写用淡墨，在写用强调色，已收尾用墨色（和定稿同一个意思：写完、定下来）。都是配色里已有的色。 */
internal fun outlineColor(status: OutlineStatus, c: GroupedColors): Color = when (status) {
    OutlineStatus.UNWRITTEN -> c.tertiary
    OutlineStatus.WRITING -> c.tint
    OutlineStatus.WRAPPED -> c.label
}

@Composable
fun WorkOutlineScreen(vm: AppViewModel, workId: String) {
    val works by vm.writing.works.collectAsStateWithLifecycle()
    val work = works.firstOrNull { it.id == workId }
    val all by vm.outlinePage.rows.collectAsStateWithLifecycle()
    val nexts by vm.outlinePage.next.collectAsStateWithLifecycle()
    val records by vm.desk.records.collectAsStateWithLifecycle()
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    val rows = all[workId]
    val next = nexts[workId]
    var expanded by rememberSaveable(workId) { mutableStateOf<String?>(null) }
    var inspect by remember { mutableStateOf<String?>(null) }
    // 进来读一次；章节增删、改名（作品变了）再读。要点改着的时候不重读（停一下存，存的不改作品）。
    LaunchedEffect(workId, work?.chapters?.map { it.id to it.title }) { vm.outlinePage.load(workId) }

    SubPageScaffold("章纲", onBack = { vm.back() }, snackbar = snackbar, subtitle = work?.title) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().imePadding().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item(key = "head") {
                val planned = rows?.count { it.written.isNotEmpty() }
                GroupedSection(
                    footer = "一章一行：要点、写到哪儿、挂的伏笔。点章名去写作台，点要点就地改（和写作台的要点卡是同一份）。" +
                        "要点存下以后设定改过、前面收过尾的章又改过，标“可能过时”。",
                ) {
                    row {
                        NavRow(
                            "接下来 ${WritingTask.DEFAULT_NEXT} 章",
                            value = if (aiConfig.ready) "AI 给一版，你来勾" else "要先设置 AI 服务",
                            icon = LingYueIcons.Sparkle,
                            iconBackground = LocalGroupedColors.current.tint,
                            enabled = next?.loading != true,
                            subtitle = planned?.let { "${rows.size} 章，$it 章有要点" },
                        ) { vm.outlinePage.proposeNext(workId) }
                    }
                }
            }
            when {
                work == null || rows == null -> item(key = "loading") { LoadingState("正在读章纲……") }
                rows.isEmpty() -> item(key = "empty") { EmptyState(LingYueIcons.ListView, "还没有章", "在作品页加一章，或者让 AI 排接下来 ${WritingTask.DEFAULT_NEXT} 章。") }
                else -> {
                    val volumes = rows.groupBy { it.volumeTitle }
                    volumes.forEach { (title, list) ->
                        item(key = "vol-$title") { GroupedListHeader(title) }
                        items(list, key = { it.chapterId }) { r ->
                            GroupedListCell(r === list.first(), r === list.last()) {
                                OutlineRowCell(
                                    r,
                                    expanded = expanded == r.chapterId,
                                    onToggle = { expanded = if (expanded == r.chapterId) null else r.chapterId },
                                    onOpen = { vm.open(Screen.Editor(workId, r.chapterId)) },
                                    onPoints = { vm.outlinePage.setPoints(workId, r.chapterId, it) },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 面板画在骨架里（弹层的宿主在骨架里）。
        NextSheet(
            next,
            onEdit = { i, t -> vm.outlinePage.editNext(workId, i, t) },
            onApply = { vm.outlinePage.applyNext(workId) },
            onAgain = { vm.outlinePage.proposeNext(workId) },
            onInspect = { inspect = it },
            onClose = { vm.outlinePage.closeNext(workId) },
        )
        DeskContextSheet(record = inspect?.let { records[it] }, onDismiss = { inspect = null })
    }
}

/** 章纲的一行：状态点、章名（点了去写作台）、第一条要点（点了展开改）、伏笔和“可能过时”的小标签。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OutlineRowCell(r: OutlineRow, expanded: Boolean, onToggle: () -> Unit, onOpen: () -> Unit, onPoints: (List<ChapterPoint>) -> Unit) {
    val c = LocalGroupedColors.current
    val first = r.written.firstOrNull()?.text
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) { contentDescription = "第${r.number}章「${r.title}」，${r.status.label}，去写作台" }
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(outlineColor(r.status, c)))
            Text(r.title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp))
            Text(r.status.label, color = c.secondary, fontSize = TypeScale.Footnote, modifier = Modifier.padding(start = 8.dp))
        }
        // 要点：收着只露第一条（还有几条写在后面），点了展开逐条改。
        val more = r.written.size - 1
        Text(
            (first ?: "还没有要点，点这里写") + if (more > 0 && !expanded) "（还有 $more 条）" else "",
            color = if (first == null) c.tertiary else c.label,
            fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onToggle)
                .semantics { contentDescription = "第${r.number}章要点：" + (first ?: "还没有") + if (expanded) "，收起" else "，点开改" }
                .padding(start = 34.dp, end = 16.dp, top = 2.dp, bottom = 4.dp),
        )
        if (r.promises.isNotEmpty() || r.stale != null || !r.saved && first != null) {
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 34.dp, end = 16.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                r.stale?.let { why -> Tag("可能过时", c.warning, Modifier.semantics { contentDescription = "第${r.number}章要点可能过时：$why" }) }
                if (!r.saved && first != null) Tag("按旧细纲推导", c.secondary)
                r.promises.forEach { p ->
                    Tag("${p.label}：${p.text}", if (p.done) c.secondary else categoryColor(CategoryTone.PURPLE, c),
                        Modifier.semantics { contentDescription = "第${r.number}章伏笔：${p.label}「${p.text}」" })
                }
            }
        }
        if (expanded) {
            Column(Modifier.fillMaxWidth().padding(start = 28.dp, end = 12.dp, bottom = 8.dp)) {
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

/** “接下来几章”的底部面板：在问、读回答时丢了的，一章一条（勾、改、已有要点的勾“替换”），下面收下、重来、AI 收到了什么。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NextSheet(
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
