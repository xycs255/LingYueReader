package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.ChangeEntry
import com.xycs.lingyuereader.data.ChangeKind
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.ui.glass.GlassDialog
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

// 章节状态（颜色、小标签、改状态的对话框）和变更登记。原来和细纲卡页同在 WritingPlanUi.kt，细纲卡页删了以后挪到这里。

/**
 * 各状态的颜色：细纲用次要色，草稿用强调色，修订用提醒色（赭），定稿用墨色——都从配色里取，深浅色、自选强调色下都读得清。
 * 小标签的字画在它自己的淡色底上，按卡片底和淡色底一起调到够对比度（强调色很浅时压深一点）。
 */
internal fun statusColor(status: ChapterStatus, c: GroupedColors): Color {
    val base = when (status) {
        ChapterStatus.OUTLINE -> c.secondary
        ChapterStatus.DRAFT -> c.tint
        ChapterStatus.REVISION -> c.warning
        // 定稿是墨色：写完、定下来的字和正文一个颜色，不再用绿。
        ChapterStatus.FINAL -> c.label
    }
    // 字压深（或提亮）了，它的淡色底也跟着变：多调两遍，直到在卡片和淡色底上都够。
    var color = base
    repeat(3) { color = color.readableOn(listOf(c.cell, color.copy(alpha = TAG_FILL_ALPHA).compositeOver(c.cell))) }
    return color
}

/** [Tag] 的淡色底用的透明度（和 Grouped.kt 里一致）。 */
private const val TAG_FILL_ALPHA = 0.14f

/** 状态小标签。 */
@Composable
internal fun StatusLabel(status: ChapterStatus) {
    val c = LocalGroupedColors.current
    Tag(status.label, statusColor(status, c))
}

/**
 * 改章节状态。定稿后正文锁定；从定稿改出去要写原因，并说明改动涉不涉及设定（涉及的话登记里会提醒同步设定包）。
 */
@Composable
internal fun StatusDialog(chapter: WorkChapter, ruleHits: Int? = null, onDismiss: () -> Unit, onConfirm: (ChapterStatus, String, Boolean) -> Unit) {
    // 定稿的章打开这里多半是要解锁：先选好“修订”。
    var status by remember { mutableStateOf(if (chapter.locked) ChapterStatus.REVISION else chapter.status) }
    var reason by remember { mutableStateOf("") }
    var canon by remember { mutableStateOf(false) }
    val unlocking = chapter.locked && status != ChapterStatus.FINAL
    GlassDialog(show = true, title = "“${chapter.title}”的状态", onDismissRequest = onDismiss) {
        // 配色在对话框里面读（对话框把调用处的配色带进来了）。
        val c = LocalGroupedColors.current
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // 四个互斥的短选项：分段控件。
            SegmentedControl(ChapterStatus.entries.map { it to it.label }, status) { status = it }
            Text(
                when {
                    unlocking -> "这一章已定稿。改之前写下为什么要改，会记进变更登记。"
                    status == ChapterStatus.FINAL && !chapter.locked -> "定稿后正文锁定，AI 改稿也不能动它；要改得先解锁并登记原因。定稿时会存一个历史版本。"
                    else -> "细纲：只有细纲卡；草稿：在写；修订：改稿中；定稿：锁定。"
                },
                color = c.secondary,
                fontSize = TypeScale.Caption,
                lineHeight = TypeScale.CaptionLine,
            )
            // 定稿前提醒一句检查规则的结果，不拦着。
            if (status == ChapterStatus.FINAL && !chapter.locked && (ruleHits ?: 0) > 0) {
                Text("按检查规则，这一章还有 $ruleHits 条不合。仍然可以定稿。", color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
            if (unlocking) {
                GroupedTextField(value = reason, onValueChange = { reason = it }, label = "为什么要改（必填）", modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 140.dp))
                // 只改写法 / 涉及设定：一个开关（关着就是只改写法）。
                Box(Modifier.clip(RoundedCornerShape(Radius.Medium))) {
                    ToggleRow(
                        "涉及设定，要同步设定包",
                        checked = canon,
                        subtitle = "改动会动到不变量、细纲、人物档案或察觉表里的事实时打开。登记里会一直提醒，直到你把设定包改好、标为已同步。",
                    ) { canon = it }
                }
            }
        }
        DialogButtons(
            onDismiss = onDismiss,
            onConfirm = { onConfirm(status, reason, canon) },
            confirmText = if (unlocking) "解锁" else "好",
            confirmEnabled = !unlocking || reason.isNotBlank(),
        )
    }
}

/**
 * 变更登记：定稿、解锁修改和设定变更的记录，新的在前。涉及设定的会一直标“待同步”，直到把设定包改好、标为已同步。
 */
@Composable
fun WorkChangesScreen(vm: AppViewModel, workId: String) {
    val all by vm.writing.changes.collectAsStateWithLifecycle()
    LaunchedEffect(workId) { vm.writing.loadChanges(workId) }
    val list = all[workId]
    var open by remember { mutableStateOf<ChangeEntry?>(null) }
    var adding by remember { mutableStateOf(false) }
    val snackbar = rememberAppMessages(vm)

    SubPageScaffold(
        "变更登记",
        onBack = { vm.back() },
        snackbar = snackbar,
        actions = {
            IconButton(onClick = { adding = true }, modifier = Modifier.padding(end = 12.dp)) { Icon(LingYueIcons.Add, contentDescription = "登记设定变更") }
        },
    ) { padding ->
        val c = LocalGroupedColors.current
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                when {
                    list == null -> LoadingState("正在读变更登记……")
                    list.isEmpty() -> EmptyState(
                        LingYueIcons.History,
                        "还没有登记",
                        "定稿、解锁修改会自动登记；改了设定（比如人数、生死、谁知道什么）也可以手动登记一条。",
                        action = "登记设定变更" to { adding = true },
                    )
                    else -> {
                        val pending = list.filter { it.pending }
                        if (pending.isNotEmpty()) {
                            GroupedSection(header = "待同步设定", footer = "改好设定包（或核过账本里“待复核”的条目）后，点开标为已同步。") {
                                pending.forEach { e -> row { ChangeRow(e) { open = e } } }
                            }
                        }
                        GroupedSection(
                            header = "全部",
                            footer = "定稿、解锁修改会自动登记；改了设定（比如人数、生死、谁知道什么）也可以点右上角手动登记一条。",
                        ) {
                            list.forEach { e -> row { ChangeRow(e) { open = e } } }
                        }
                    }
                }
            }
        }
        open?.let { e ->
            GlassDialog(
                show = true,
                title = e.kind.label + if (e.chapterTitle.isNotBlank()) " · ${e.chapterTitle}" else "",
                summary = whenLabel(e.at) + (if (e.canon) if (e.synced) " · 涉及设定，已同步" else " · 涉及设定，待同步" else ""),
                onDismissRequest = { open = null },
            ) {
                if (e.reason.isNotBlank()) Text(e.reason, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                if (e.canon) {
                    // 改定稿后核对挂上来的：要看的是账本里的条目，不是设定包。
                    val cascade = e.kind == ChangeKind.CASCADE
                    DialogButtons(
                        onDismiss = {
                            open = null
                            // 待复核只在“全部记录”的条目上标着（最上面单列一组），直接落在那里；人物、伏笔卡片上看不到。
                            vm.open(if (cascade) Screen.WorkLedger(workId, tab = LedgerVisualTab.RECORDS.name) else Screen.WorkPack(workId))
                        },
                        dismissText = if (cascade) "去看账本" else "去改设定包",
                        onConfirm = { open = null; vm.writing.markSynced(workId, e.id, !e.synced) },
                        confirmText = if (e.synced) "标为未同步" else "标为已同步",
                    )
                } else {
                    DialogOkButton("好") { open = null }
                }
            }
        }
        if (adding) {
            AskDialog("登记设定变更", hint = "改了什么、为什么（比如：老周改为第九章战死）", confirm = "登记", onDismiss = { adding = false }) {
                adding = false
                vm.writing.addCanonChange(workId, it)
            }
        }
    }
}

/**
 * 一条登记：种类和章名，下面时间和原因；涉及设定还没同步的右边挂“待同步”，改定稿后核对挂上来的挂“待复核”
 * （要看的是账本里的条目，和账本里那一条的标签同名同色）。
 */
@Composable
private fun ChangeRow(e: ChangeEntry, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    NavRow(
        e.kind.label + if (e.chapterTitle.isNotBlank()) " · ${e.chapterTitle}" else "",
        subtitle = listOf(whenLabel(e.at), e.reason.take(40)).filter { it.isNotBlank() }.joinToString(" · "),
        subtitleMaxLines = 2,
        trailing = if (e.pending) ({ Tag(if (e.kind == ChangeKind.CASCADE) "待复核" else "待同步", c.warning) }) else null,
        onClick = onClick,
    )
}
