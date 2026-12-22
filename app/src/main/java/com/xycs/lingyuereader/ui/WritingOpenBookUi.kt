package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.SlotState
import com.xycs.lingyuereader.OpenBookState
import com.xycs.lingyuereader.OpenBookStep
import com.xycs.lingyuereader.PlanLine
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.SettingSlot
import com.xycs.lingyuereader.ai.SettingPart
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.ui.glass.GlassDialog
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

// ---------- 写作模式 v2：开书向导的界面（控制在 WritingOpenBook.kt） ----------
//
// 一屏一步：顶栏写第几步，右上角“跳过”；底下一条“上一步 / 下一步（建好）”。顶栏返回、系统返回都是不开了：
// 作品建了就去作品页（收下的设定留着），还没建就回首页。

/** 设定一节现在的样子，写在那一节的小标签上。 */
private fun draftLabel(state: SlotState): String = when (state) {
    SlotState.WAITING -> "还没起草"
    SlotState.WRITING -> "在写"
    SlotState.READY -> "等你定"
    SlotState.ACCEPTED -> "已收下"
    SlotState.DROPPED -> "不要了"
    SlotState.FAILED -> "没写成"
}

private fun draftColor(state: SlotState, c: GroupedColors): Color = when (state) {
    SlotState.ACCEPTED -> c.label
    SlotState.READY, SlotState.WRITING -> c.tint
    SlotState.FAILED -> c.warning
    SlotState.WAITING, SlotState.DROPPED -> c.secondary
}

@Composable
fun OpenBookScreen(vm: AppViewModel) {
    val here = LocalPageId.current
    val live by vm.newBook.state.collectAsStateWithLifecycle()
    val records by vm.desk.records.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    // 关掉向导以后这一页还在退场：照最后的样子画，不闪回第一步。
    var last by remember { mutableStateOf<OpenBookState?>(null) }
    LaunchedEffect(Unit) { vm.newBook.start() }
    live?.let { last = it }
    val s = live ?: last ?: OpenBookState()
    var inspect by remember { mutableStateOf<String?>(null) }
    var redo by remember { mutableStateOf<SettingPart?>(null) }
    val ready = aiConfig.ready
    val book = vm.newBook

    // 不开了：在问的停下；作品建了去作品页，没建回上一页。
    fun leave() {
        val id = book.finish()
        if (id != null) vm.replaceFrom(here, Screen.Work(id)) else vm.backFrom(here)
    }
    BackHandler(enabled = live != null) { leave() }

    SubPageScaffold(
        "开书",
        onBack = { leave() },
        snackbar = snackbar,
        subtitle = "第 ${s.step.ordinal + 1} 步，共 ${OpenBookStep.entries.size} 步：${s.step.title}",
        actions = {
            BarTextAction("跳过", onClick = {
                when (s.step) {
                    OpenBookStep.BRIEF -> book.submitBrief(skip = true)
                    OpenBookStep.SETTING -> book.toVolume()
                    OpenBookStep.VOLUME -> leave()
                }
            }, enabled = live != null && !s.building)
        },
        bottomBar = {
            if (s.step != OpenBookStep.BRIEF) OutlineButton("上一步", { book.backStep() }, Modifier.weight(1f), enabled = !s.building)
            when (s.step) {
                OpenBookStep.BRIEF -> PrimaryButton("下一步", { book.submitBrief() }, Modifier.weight(1f))
                OpenBookStep.SETTING -> PrimaryButton("下一步", { book.toVolume() }, Modifier.weight(1f))
                OpenBookStep.VOLUME -> PrimaryButton(
                    if (s.building) "在建……" else "建好",
                    { book.build { id -> vm.replaceFrom(here, Screen.Work(id)) } },
                    Modifier.weight(1f),
                    enabled = !s.building && !s.planning,
                )
            }
        },
    ) { padding ->
        // 列表停在底下操作条的上沿（不钻到操作条底下）：滚到最后一节，它的按钮也露在外面。
        LazyColumn(
            Modifier.fillMaxSize().padding(bottom = padding.calculateBottomPadding()).imePadding().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = 32.dp),
            overscrollEffect = null,
        ) {
            when (s.step) {
                OpenBookStep.BRIEF -> item(key = "brief") {
                    BriefStep(s, onBrief = { t, a, g, p -> book.brief(t, a, g, p) }) {
                        vm.writing.create(s.title, s.author) { w ->
                            // 已经离开的那个向导早就关了，再关会关掉后来新开的。
                            if (vm.replaceFrom(here, Screen.Work(w.id), otherwise = "《${w.title}》建好了，在写作页")) book.finish()
                        }
                    }
                }
                OpenBookStep.SETTING -> {
                    item(key = "settingHead") {
                        SettingHead(s, ready, onDraft = { book.draft() }, onInspect = { inspect = it })
                    }
                    s.slots.forEach { slot ->
                        item(key = "slot-" + slot.part.name) {
                            SlotCard(
                                slot,
                                ready = ready,
                                onEdit = { book.editSlot(slot.part, it) },
                                onAccept = { book.accept(slot.part) },
                                onRedo = { redo = slot.part },
                                onDrop = { book.drop(slot.part) },
                                onRestore = { book.restore(slot.part) },
                                onInspect = { inspect = it },
                            )
                        }
                    }
                }
                OpenBookStep.VOLUME -> {
                    item(key = "volumeHead") {
                        VolumeHead(s, ready, onCount = { book.setCount(it) }, onPlan = { book.plan() }, onInspect = { inspect = it })
                    }
                    itemsIndexed(s.lines, key = { _, l -> l.id }) { i, line ->
                        PlanLineRow(
                            i + 1, line, s.lines.size,
                            enabled = !s.planning,
                            onEdit = { book.editLine(line.id, it) },
                            onMove = { book.moveLine(line.id, it) },
                            onDelete = { book.deleteLine(line.id) },
                        )
                    }
                    item(key = "volumeTail") {
                        Column(Modifier.padding(top = 8.dp)) {
                            GroupedSection(
                                footer = "点“建好”建出第一卷：一行一章，这一行存成那一章的第一条要点（写作台上、作品页的章纲上都能改）。" +
                                    "空的行不算；一行都没有就只留下作品。",
                            ) {
                                if (s.lines.size < WritingTask.MAX_CHAPTERS) row { ActionRow("加一章", enabled = !s.planning) { book.addLine() } }
                            }
                        }
                    }
                }
            }
        }

        // 弹层画在骨架里（弹层的宿主在骨架里）。重写一节：可以说一句想怎么改。
        redo?.let { part ->
            var ask by remember(part) { mutableStateOf("") }
            GlassDialog(show = true, title = "重写「${part.label}」", onDismissRequest = { redo = null }) {
                GroupedTextField(value = ask, onValueChange = { ask = it }, label = "想怎么改（可不填）", minLines = 2, modifier = Modifier.fillMaxWidth())
                DialogButtons(onDismiss = { redo = null }, onConfirm = {
                    redo = null
                    book.draft(listOf(part), ask.trim())
                }, confirmText = "重写")
            }
        }
        DeskContextSheet(record = inspect?.let { records[it] }, onDismiss = { inspect = null })
    }
}

/** 第一步：书名、笔名、类型、一句卖点；下面“直接建一部空白作品”（不走向导）。作品建了以后（回到这一步看）只读。 */
@Composable
private fun BriefStep(s: OpenBookState, onBrief: (String, String, String, String) -> Unit, onBlank: () -> Unit) {
    val made = s.workId != null
    val field = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
    GroupedSection(
        header = "书名和卖点",
        footer = if (made) "作品已经建了；书名、笔名、简介以后在作品信息里改，类型在写作 AI 的口味里改。"
        else "都可以不填。类型记成这部作品的口味，卖点记成简介；下一步 AI 起草设定、排第一卷章纲都照着它们。",
    ) {
        row { GroupedTextField(s.title, { onBrief(it.replace("\n", ""), s.author, s.genre, s.pitch) }, field, label = "书名", singleLine = true, enabled = !made) }
        row { GroupedTextField(s.author, { onBrief(s.title, it.replace("\n", ""), s.genre, s.pitch) }, field, label = "笔名（可不填）", singleLine = true, enabled = !made) }
        row { GroupedTextField(s.genre, { onBrief(s.title, s.author, it.replace("\n", ""), s.pitch) }, field, label = "类型（比如：古代悬疑、都市异能）", singleLine = true, enabled = !made) }
        row { GroupedTextField(s.pitch, { onBrief(s.title, s.author, s.genre, it) }, field, label = "一句卖点：谁、要什么、难在哪儿", minLines = 2, enabled = !made) }
    }
    if (!made) {
        GroupedSection(footer = "不要向导：只建作品（一卷一章），记下书名和笔名，自己写。") {
            row { ActionRow("直接建一部空白作品") { onBlank() } }
        }
    }
}

/** 第二步的头：在起草、读回答时丢了的、没设置 AI 服务时的说明，起草没写的几节。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingHead(s: OpenBookState, ready: Boolean, onDraft: () -> Unit, onInspect: (String) -> Unit) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = Spacing.Page, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "AI 起草总纲、主角、主要人物、世界四节，一节一节定：收下的马上存进设定包，不要的不存。都能自己改了再收。",
            color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
        )
        if (!ready) Text("没设置 AI 服务：可以自己写几节再收下，或者跳过这一步。", color = c.warning, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        if (s.drafting) LoadingRow("AI 在起草设定……")
        s.draftProblems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
        val todo = s.slots.any { it.state == SlotState.WAITING || it.state == SlotState.FAILED }
        if (ready && (todo || s.draftRequestId.isNotEmpty())) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (todo && !s.drafting) PillButton("起草没写的几节", onDraft, style = PillStyle.Tinted)
                if (s.draftRequestId.isNotEmpty()) PillButton("AI 收到了什么", { onInspect(s.draftRequestId) })
            }
        }
    }
}

/** 设定的一节：标签写现在的样子；写着的照流显示，写好了能改；下面收下、重写、不要（不要了的能拿回来）。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SlotCard(
    slot: SettingSlot,
    ready: Boolean,
    onEdit: (String) -> Unit,
    onAccept: () -> Unit,
    onRedo: () -> Unit,
    onDrop: () -> Unit,
    onRestore: () -> Unit,
    onInspect: (String) -> Unit,
) {
    val c = LocalGroupedColors.current
    val name = slot.part.label
    GroupedSection(header = name, footer = "收下存成设定包里的《${slot.part.title}》（${slot.part.kind.label}）。".takeIf { slot.state != SlotState.DROPPED }) {
        row {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).semantics { contentDescription = "设定「$name」：${draftLabel(slot.state)}" },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Tag(draftLabel(slot.state), draftColor(slot.state, c))
                    if (slot.state == SlotState.WRITING) Spinner()
                }
                when (slot.state) {
                    SlotState.WRITING -> Text(slot.text.ifEmpty { "……" }, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                    SlotState.DROPPED -> Text("这一节不要了，不存。", color = c.secondary, fontSize = TypeScale.Footnote)
                    else -> GroupedTextField(
                        slot.text, onEdit, Modifier.fillMaxWidth(),
                        label = if (ready) "等 AI 起草，或者自己写" else "自己写几句",
                        minLines = 3,
                    )
                }
                slot.error?.takeIf { slot.state == SlotState.FAILED }?.let { ErrorText(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (slot.state) {
                        SlotState.DROPPED -> PillButton("拿回来", onRestore, Modifier.semantics { contentDescription = "拿回「$name」" })
                        SlotState.WRITING -> PillButton("不要", onDrop, Modifier.semantics { contentDescription = "不要「$name」" })
                        else -> {
                            if (slot.state != SlotState.ACCEPTED) {
                                PillButton("收下", onAccept, Modifier.semantics { contentDescription = "收下「$name」" }, style = PillStyle.Filled,
                                    enabled = slot.text.isNotBlank())
                            }
                            if (ready) PillButton("重写", onRedo, Modifier.semantics { contentDescription = "重写「$name」" })
                            PillButton("不要", onDrop, Modifier.semantics { contentDescription = "不要「$name」" }, destructive = slot.state == SlotState.ACCEPTED)
                        }
                    }
                    if (slot.requestId.isNotEmpty() && slot.state != SlotState.DROPPED) {
                        PillButton("AI 收到了什么", { onInspect(slot.requestId) }, Modifier.semantics { contentDescription = "「$name」：AI 收到了什么" })
                    }
                }
            }
        }
    }
}

/** 第三步的头：几章（加减）、AI 排（重排）、在排、读回答时丢了的。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VolumeHead(s: OpenBookState, ready: Boolean, onCount: (Int) -> Unit, onPlan: () -> Unit, onInspect: (String) -> Unit) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = Spacing.Page, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("AI 按卖点和收下的设定排第一卷：一章一行要点。删、改、挪都行，自己加也行。", color = c.secondary,
            fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        if (!ready) Text("没设置 AI 服务：可以自己一行一行加，或者跳过（作品已经建了）。", color = c.warning, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        if (ready) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("排 ${s.count} 章", color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                PillButton("少一章", { onCount(s.count - 1) }, enabled = !s.planning && s.count > 1)
                PillButton("多一章", { onCount(s.count + 1) }, enabled = !s.planning && s.count < WritingTask.MAX_CHAPTERS)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(if (s.lines.isEmpty()) "AI 排章纲" else "重排", onPlan, style = PillStyle.Tinted, enabled = !s.planning)
                if (s.planRequestId.isNotEmpty()) PillButton("AI 收到了什么", { onInspect(s.planRequestId) })
            }
        }
        if (s.planning) LoadingRow("AI 在排第一卷……")
        s.planError?.let { ErrorText(it) }
        s.planProblems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
    }
}

/** 章纲的一行：第几章、要点（能改），右边上移、下移、删。 */
@Composable
private fun PlanLineRow(number: Int, line: PlanLine, total: Int, enabled: Boolean, onEdit: (String) -> Unit, onMove: (Int) -> Unit, onDelete: () -> Unit) {
    val c = LocalGroupedColors.current
    GroupedListCell(first = number == 1, last = number == total) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("第${number}章", color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(end = 8.dp))
            GroupedTextField(line.text, onEdit, Modifier.weight(1f), label = "这一章发生什么", enabled = enabled)
            IconButton(onClick = { onMove(-1) }, enabled = enabled && number > 1) {
                Icon(LingYueIcons.ChevronDown, contentDescription = "第${number}章上移", modifier = Modifier.rotate(180f))
            }
            IconButton(onClick = { onMove(1) }, enabled = enabled && number < total) {
                Icon(LingYueIcons.ChevronDown, contentDescription = "第${number}章下移")
            }
            IconButton(onClick = onDelete, enabled = enabled) {
                Icon(LingYueIcons.Delete, contentDescription = "删掉第${number}章")
            }
        }
    }
}
