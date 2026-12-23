package com.xycs.lingyuereader.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.TaskKind
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.produceState
import com.xycs.lingyuereader.PackState
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.dict.DictPacks
import com.xycs.lingyuereader.dict.DictSettings
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 词典：中文词典（下载的、导入的）排在一起，一行一本，开关启用，没装的给“下载”；自带的字典和英文释义；
 * 手机里的词典查不到时接着问谁。右上角“编辑”进入编辑状态，每行出现删除和上下移动（像苹果列表的编辑模式）。
 */
@Composable
fun DictionariesScreen(vm: AppViewModel) {
    val settings by vm.dictionaries.settings.collectAsStateWithLifecycle()
    val packs by vm.dictionaries.packs.collectAsStateWithLifecycle()
    val keys by vm.dictionaries.keys.collectAsStateWithLifecycle()
    val ai by vm.ai.config.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    var removing by remember { mutableStateOf<DictRow?>(null) }
    var editing by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    // 一次多选：.mdx 和同名的 .mdd、.css 一起选。
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.dictionaries.import(it) }
    val rows = remember(settings, packs) { dictRows(settings, packs) }

    LaunchedEffect(Unit) { vm.dictionaries.reload() }
    if (rows.isEmpty()) editing = false

    SubPageScaffold(
        title = "词典",
        onBack = { vm.back() },
        actions = {
            if (rows.isNotEmpty()) BarTextAction(if (editing) "完成" else "编辑", { editing = !editing })
            IconButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.padding(end = 12.dp)) {
                Icon(LingYueIcons.Add, contentDescription = "导入词典")
            }
        },
        snackbar = snackbar,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            overscrollEffect = null,
        ) {
            item {
                PlainSection(title = "中文词典", trailing = { SectionNote("装好后不联网") }, rule = true) {
                    if (tasks.any { it.kind == TaskKind.DICTIONARIES }) row {
                        Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("正在导入并建立索引……", color = LocalGroupedColors.current.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                            BusyLine()
                        }
                    }
                    rows.forEachIndexed { i, d ->
                        row {
                            if (editing) {
                                EditingDictRow(
                                    title = d.title,
                                    detail = d.detail,
                                    canMoveUp = i > 0,
                                    canMoveDown = i < rows.lastIndex,
                                    onMove = { up -> vm.dictionaries.move(d.id, up) },
                                    onDelete = { removing = d },
                                )
                            } else {
                                ToggleRow(d.title, d.enabled, subtitle = d.detail) { vm.dictionaries.setEnabled(d.id, it) }
                            }
                        }
                    }
                    DictPacks.ALL.filter { it.id !in packs.installed || packs.outdated(it) }.forEach { p ->
                        row {
                            PackDownloadRow(
                                p, packs, { vm.dictionaries.download(p) }, vm.dictionaries::cancelDownload,
                                Modifier.padding(horizontal = Spacing.Page), update = packs.outdated(p),
                            )
                        }
                    }
                    row { NavRow("导入词典", subtitle = "MDict（.mdx），带的 .mdd 和 .css 一起选上", enabled = !busy) { picker.launch(arrayOf("*/*")) } }
                }
                PlainSection(rule = true) { row { NavRow("查汉典", subtitle = "输入一个字、词或成语，看它的全部栏目") { vm.open(Screen.Zdic("")) } } }
                Note(if (rows.size > 1) "小卡片显示最上面那本有的。点“编辑”换先后、删除。" else "长按正文里的词就能查。小卡片显示最上面那本有的。")

                PlainSection(title = "自带的", rule = true) {
                    row { ToggleRow("字典", settings.chars, subtitle = "每个字的读音、部首、笔画、繁简", onChange = vm.dictionaries::setChars) }
                    row { ToggleRow("英文释义", settings.english, subtitle = "放在完整释义里；中文词典没有的，小卡片也显示它", onChange = vm.dictionaries::setEnglish) }
                }
                Spacer(Modifier.height(Spacing.Section))

                PlainSection(title = "没有中文释义时", rule = true) {
                    row { ToggleRow("自动接着查", settings.follow.auto, subtitle = "关着就等你点。先问汉典，没有、没问成再问后一家", onChange = vm.dictionaries::setAutoFollow) }
                    row { ToggleRow("汉典", FollowSource.ZDIC.id !in settings.follow.off, subtitle = "只查中文词，简体，不用注册") { vm.dictionaries.setFollowSource(FollowSource.ZDIC, it) } }
                    row { ToggleRow("Free Dictionary", FollowSource.FREE.id !in settings.follow.off, subtitle = "只查英文词，不用注册") { vm.dictionaries.setFollowSource(FollowSource.FREE, it) } }
                    row {
                        if (ai.ready) {
                            ToggleRow("AI 释义", FollowSource.AI.id !in settings.follow.off, subtitle = "用你设好的${ai.providerLabel.pad()}，会发送词、原句和书名") { vm.dictionaries.setFollowSource(FollowSource.AI, it) }
                        } else {
                            NavRow("AI 释义", value = "去设置", subtitle = "用你自己的 AI 服务，会发送词、原句和书名") { vm.open(Screen.Ai) }
                        }
                    }
                    FollowSource.entries.filter { it.keyed }.forEach { s ->
                        row {
                            val open = { vm.open(Screen.DictSource(s.id)) }
                            if (keys[s]?.complete(s) == true) {
                                SwitchNavRow(s.label, "只查中文词。点这里改密钥", s.id !in settings.follow.off, { vm.dictionaries.setFollowSource(s, it) }, onClick = open)
                            } else {
                                NavRow(s.label, value = "去设置", subtitle = "可选。要自己注册，填${if (s.needsId) " ID 和" else ""} Key", onClick = open)
                            }
                        }
                    }
                }
                Note("汉典、Free Dictionary、接口盒子、天聚数行只收到要查的词，不带原句和书名。")

                PlainSection(rule = true) {
                    row { NavRow("词典来源和授权", subtitle = "两本中文词典是谁编的、能怎么用") { credits = true } }
                }
                Note(
                    "两本中文词典从灵阅的开源仓库下载，下好后核对校验值。下不动的话，在电脑上打开 github.com/xycs255/LingYueReader 的 dict-packs，" +
                        "把 .zip 拷到手机，再点上面的“导入词典”选它。",
                )
            }
        }
        // 弹窗要放在 Scaffold 里面才显示得出来。
        removing?.let { d ->
            GlassDialog(
                show = true, title = "删除词典",
                summary = if (d.pack) "删除「${d.title}」？要用时可以再下载。" else "删除《${d.title}》及其索引？",
                onDismissRequest = { removing = null },
            ) {
                DialogButtons(
                    onDismiss = { removing = null },
                    onConfirm = {
                        vm.dictionaries.remove(d.id)
                        removing = null
                    },
                    confirmText = "删除",
                    destructive = true,
                )
            }
        }
        GlassSheet(show = credits, title = "词典来源和授权", onDismissRequest = { credits = false }) { DictCredits(vm) }
    }
}

/** 列表里的一本：下载的或导入的。 */
internal data class DictRow(val id: String, val title: String, val detail: String, val enabled: Boolean, val pack: Boolean)

/** 装着的中文词典，按查词的先后。 */
internal fun dictRows(s: DictSettings, packs: PackState): List<DictRow> = s.ordered(DictPacks.ALL.map { it.id }.filter { it in packs.installed }).mapNotNull { id ->
    DictPacks.of(id)?.let { p ->
        return@mapNotNull DictRow(id, p.title, "${p.script} · ${p.summary} · 占 ${(packs.sizes[id] ?: 0) / 1_000_000} MB", id !in s.packsOff, pack = true)
    }
    s.dicts.firstOrNull { it.id == id }?.let { d -> DictRow(id, d.title, "${d.entries} 个词条" + if (d.mdds.isNotEmpty()) " · 含资源" else "", d.enabled, pack = false) }
}

/** 标题右边的小字。 */
@Composable
private fun SectionNote(text: String) {
    Text(text, color = LocalGroupedColors.current.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
}

/** 一组下面的说明，和下一组隔开。 */
@Composable
private fun Note(text: String) = FooterText(text, Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 10.dp, bottom = Spacing.Section))

/** 两本下载词典的出处和授权；装好的显示包里带的全文（教育部要求完整保留它的《使用說明》）。 */
@Composable
private fun DictCredits(vm: AppViewModel) {
    val c = LocalGroupedColors.current
    val notes by produceState<List<Pair<String, String>>>(emptyList()) { value = vm.dictionaries.notes() }
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(start = Spacing.Page, end = Spacing.Page, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        (notes + listOf(
            "汉典" to "zdic.net。查一个词取一个词条页，整理成灵阅的样子显示；除了你收进生词本的，不保存。它声明自有内容按 CC0 1.0 放弃著作权，其中取自第三方的归各自的权利人。",
            "英文释义" to "CC-CEDICT，CC BY-SA 4.0，随安装包带着。",
            "字典" to "Unihan 数据库，Unicode 许可，随安装包带着。",
        )).forEach { (title, body) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.SemiBold)
                Text(body, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
        }
    }
}

/** 编辑状态下的一行：左边红色删除，右边上移、下移；名字和说明的字号、行高同 [NavRow]。 */
@Composable
private fun EditingDictRow(
    title: String,
    detail: String,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (up: Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .clickable(onClick = onDelete)
                .semantics { contentDescription = "删除" },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(c.danger), contentAlignment = Alignment.Center) {
                Box(Modifier.size(width = 10.dp, height = 2.dp).background(Color.White))
            }
        }
        Column(Modifier.weight(1f).padding(start = 4.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
            Text(detail, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
        }
        listOf(true to canMoveUp, false to canMoveDown).forEach { (up, enabled) ->
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = enabled) { onMove(up) }
                    .semantics { contentDescription = if (up) "上移" else "下移" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    LingYueIcons.ChevronDown,
                    contentDescription = null,
                    tint = if (enabled) c.tint else c.tertiary,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = if (up) 180f else 0f },
                )
            }
        }
    }
}
