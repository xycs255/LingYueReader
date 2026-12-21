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

// 章节状态的颜色（作品页色块带用）和变更登记。改状态的对话框跟着定稿锁一起删了（写作模式 v2 第 7 步）：状态由收尾记成“已收尾”。

/**
 * 各状态的颜色：细纲用次要色，草稿用强调色，修订用提醒色（赭），已收尾用墨色——都从配色里取，深浅色、自选强调色下都读得清。
 * 小标签的字画在它自己的淡色底上，按卡片底和淡色底一起调到够对比度（强调色很浅时压深一点）。
 */
internal fun statusColor(status: ChapterStatus, c: GroupedColors): Color {
    val base = when (status) {
        ChapterStatus.OUTLINE -> c.secondary
        ChapterStatus.DRAFT -> c.tint
        ChapterStatus.REVISION -> c.warning
        // 已收尾（以前叫定稿）是墨色：写完、定下来的字和正文一个颜色。
        ChapterStatus.FINAL -> c.label
    }
    // 字压深（或提亮）了，它的淡色底也跟着变：多调两遍，直到在卡片和淡色底上都够。
    var color = base
    repeat(3) { color = color.readableOn(listOf(c.cell, color.copy(alpha = TAG_FILL_ALPHA).compositeOver(c.cell))) }
    return color
}

/** [Tag] 的淡色底用的透明度（和 Grouped.kt 里一致）。 */
private const val TAG_FILL_ALPHA = 0.14f

/**
 * 变更登记：收尾（以前的定稿）、改回修订（以前的解锁修改）和设定变更的记录，新的在前。涉及设定的会一直标“待同步”，直到把设定包改好、标为已同步。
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
                        "收尾、改回修订会自动登记；改了设定（比如人数、生死、谁知道什么）也可以手动登记一条。",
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
                            footer = "收尾、改回修订会自动登记；改了设定（比如人数、生死、谁知道什么）也可以点右上角手动登记一条。",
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
