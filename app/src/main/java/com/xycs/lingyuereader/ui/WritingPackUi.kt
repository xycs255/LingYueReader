package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.BibleProposal
import com.xycs.lingyuereader.ai.DocAiKind
import com.xycs.lingyuereader.ai.PackDocAi
import com.xycs.lingyuereader.data.PackBudget
import com.xycs.lingyuereader.data.PackBudgets
import com.xycs.lingyuereader.data.PackDoc
import com.xycs.lingyuereader.data.PackImport
import com.xycs.lingyuereader.data.PackImportItem
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WordCount
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.PaperMenu
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.SnackbarHost
import top.yukonga.miuix.kmp.basic.SnackbarResult
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlin.math.roundToInt

private fun size(words: Int): String = when {
    words == 0 -> "空"
    words >= 10_000 -> "%.1f 万字".format(words / 10_000f)
    else -> "$words 字"
}

private val KIND_OPTIONS = PackKind.entries.map { it to it.label }

/**
 * 设定包：按类型分组的文档。数字小的优先级高，AI 遇到资料冲突时以它为准；
 * “常用”的每次请 AI 都带上，“按需”的只在用到时带（以后按章节自动挑）。
 */
@Composable
fun WorkPackScreen(vm: AppViewModel, workId: String, initialPreview: List<PackImportItem>? = null) {
    val packs by vm.writing.packs.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val here = LocalPageId.current
    LaunchedEffect(workId) { vm.writing.loadPack(workId) }
    val docs = packs[workId]
    val snackbar = rememberAppMessages(vm)
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    // “导入设定包”一行：直接问导入文件还是文件夹，选了就开系统选择器（不再先弹右上角菜单）。
    var importing by remember { mutableStateOf(false) }
    // 导入前的预览。测试里直接给（系统的文件选择器在测试里点不了）。
    var preview by remember { mutableStateOf(initialPreview) }
    var editingItem by remember { mutableStateOf<Int?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var proposals by remember { mutableStateOf<List<BibleProposal>?>(null) }
    var notice by remember { mutableStateOf<Pair<String, String>?>(null) }
    // 分类格：点一类只看这一类（null 是全部）；点空的一类新建这一类（[newKind]）。
    var filter by rememberSaveable(workId) { mutableStateOf<PackKind?>(null) }
    // 分类格下面“其余 N 类”（还空着的类）展开没有。
    var othersOpen by rememberSaveable(workId) { mutableStateOf(false) }
    var newKind by remember { mutableStateOf<PackKind?>(null) }
    val stats = remember(docs) { PackBudgets.stats(docs.orEmpty()) }
    // AI 每次带多少：在后台组装一次（几十万字的设定包切块、挑小节要几百毫秒），设定包一变就重算；算的时候先留着上一次的。
    var budget by remember(workId) { mutableStateOf<PackBudget?>(null) }
    var budgetError by remember(workId) { mutableStateOf<String?>(null) }
    var budgetOpen by remember { mutableStateOf(false) }
    LaunchedEffect(workId, docs) {
        if (docs.isNullOrEmpty()) return@LaunchedEffect
        try {
            budget = vm.writingAi.packBudget(workId)
            budgetError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            budgetError = e.message ?: "读不出设定包"
        }
    }

    fun load(read: suspend () -> List<PackImportItem>) {
        scope.launch {
            try {
                val items = read()
                if (items.isEmpty()) notice = "导入设定包" to "没有找到可以导入的文件（支持 .md、.txt，以及设定包 .zip）。"
                else preview = items
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "导入设定包" to "读取失败：${e.message ?: "文件打不开"}"
            }
        }
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) load { vm.writingFiles.readFiles(uris) } }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { load { vm.writingFiles.readFolder(it) } } }
    val work = vm.writing.works.collectAsStateWithLifecycle().value.firstOrNull { it.id == workId }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> uri?.let { vm.writingFiles.exportPack(workId, it) } }

    SubPageScaffold(
        if (preview != null) "导入设定包" else "设定包",
        onBack = { if (preview != null) preview = null else vm.back() },
        snackbar = snackbar,
        actions = {
            if (preview == null) {
                IconButton(onClick = { creating = true }) { Icon(LingYueIcons.Add, contentDescription = "新建文档") }
                Box(Modifier.padding(end = 12.dp)) {
                    IconButton(onClick = { menu = true }, enabled = !busy) { Icon(LingYueIcons.More, contentDescription = "更多") }
                    OverlayListPopup(show = menu, alignment = PopupPositionProvider.Align.End, onDismissRequest = { menu = false }) {
                        PaperMenu {
                            ListPopupColumn {
                                listOf<Pair<String, () -> Unit>>(
                                    "导入文件" to { pickFiles.launch(arrayOf("*/*")) },
                                    "导入文件夹" to { pickFolder.launch(null) },
                                    "导出设定包" to { export.launch("${work?.title ?: "作品"}-设定包.zip") },
                                ).forEach { (label, action) ->
                                    LingYueMenuItem(label, selected = false) {
                                        menu = false
                                        action()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { padding ->
        // 文档列表 ↔ 导入预览：按层级左右滑（进预览从右边推入，返回从左边回来），和标题一起换；减少动效时直接换。
        AnimatedContent(
            preview,
            contentKey = { it != null },
            transitionSpec = {
                val forward = targetState != null
                Effects.enter(slideInHorizontally(Motion.standard(Motion.MEDIUM)) { if (forward) it else -it / 3 } + fadeIn(Motion.standard(Motion.SHORT)))
                    .togetherWith(Effects.exit(slideOutHorizontally(Motion.standard(Motion.MEDIUM)) { if (forward) -it / 3 else it } + fadeOut(Motion.exit())))
            },
            label = "packPreview",
        ) { shown ->
            LazyColumn(
                Modifier.fillMaxSize().overScrollVertical(),
                contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
                overscrollEffect = null,
            ) {
                item {
                    if (shown != null) {
                        ImportPreview(shown, existing = docs.orEmpty().map { it.title }.toSet(), onEdit = { editingItem = it }) {
                            vm.writing.importPack(workId, shown) { r ->
                                preview = null
                                vm.showMessage(
                                    buildString {
                                        append("已导入")
                                        if (r.added > 0) append("：新加 ${r.added} 份")
                                        if (r.replaced > 0) append("，替换 ${r.replaced} 份（旧版在历史版本里）")
                                        if (r.chapters > 0) append("，正文 ${r.chapters} 章")
                                        if (r.renamed.isNotEmpty()) append("；重名的加了编号：${r.renamed.take(3).joinToString("、")}${if (r.renamed.size > 3) " 等 ${r.renamed.size} 个" else ""}")
                                    },
                                )
                            }
                        }
                        return@item
                    }
                    if (docs == null) LoadingRow("正在读设定包……")
                    if (docs != null && docs.isEmpty()) {
                        EmptyState(
                            LingYueIcons.Notes,
                            "设定包还是空的",
                            "把总纲、细纲、人物档案、写作规范放进来，分好类、定好优先级。也可以把电脑上整理好的一整个文件夹的 .md 导进来，按文件名自动归类。",
                            action = "新建文档" to { creating = true },
                        )
                    }
                    if (!docs.isNullOrEmpty()) {
                        // AI 每次带多少：按写作台写下一个要点组装一次（不发），写法、设定、状态、前情各多少；放不下的标红。点开看明细。
                        GroupedSection(
                            header = "AI 每次带多少",
                            footer = "按你最近写的那一章、写下一个要点算，和写作台发的是同一套挑法和省法；设定包改了会重算。",
                        ) {
                            row { PackBudgetRow(budget, budgetError) { budgetOpen = true } }
                        }
                    }
                    // 设定包还空着时上面的空状态已经有“新建文档”，不再排一屏空格子。
                    if (!docs.isNullOrEmpty()) {
                        GroupedListHeader("文档分类")
                        PackKindGrid(stats, filter, othersOpen, onToggleOthers = { othersOpen = !othersOpen }, onNew = { creating = true }) { s ->
                            when {
                                s.empty -> newKind = s.kind
                                filter == s.kind -> filter = null
                                else -> filter = s.kind
                            }
                        }
                        GroupedListFooter(
                            if (filter == null) "点一类只看这一类；还空着的类在“其余”里，点了新建。" else "再点一次“${filter!!.label}”看全部。",
                            Modifier.padding(top = if (othersOpen) 8.dp else 0.dp),
                        )
                    }
                    GroupedSection(
                        header = "整理与导入",
                        footer = "数字小的优先，资料冲突时以它为准；“常用”的每次都带给 AI，“按需”的用到时才带。",
                    ) {
                        row {
                            // 整理的时候右边转圈；整理完弹出建议。
                            NavRow(
                                "用 AI 整理人物",
                                value = if (extracting) "整理中……" else null,
                                icon = LingYueIcons.Sparkle,
                                iconBackground = RowIconColors.Ai,
                                enabled = !extracting,
                                trailing = if (extracting) ({ Spinner() }) else null,
                            ) {
                                extracting = true
                                scope.launch {
                                    try {
                                        proposals = vm.writingAi.extractCharacters(workId)
                                        if (proposals.isNullOrEmpty()) notice = "整理人物" to "没有整理出人物。"
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        notice = "整理人物" to (e.message ?: "整理失败")
                                    } finally {
                                        extracting = false
                                    }
                                }
                            }
                        }
                        row {
                            NavRow("导入设定包", value = "文件、文件夹、zip", icon = LingYueIcons.Download, iconBackground = RowIconColors.Download, enabled = !busy) { importing = true }
                        }
                    }
                    val tags = missTags(budget)
                    val shownKinds = filter?.let { listOf(it) } ?: PackKind.entries
                    shownKinds.forEach { kind ->
                        val list = docs.orEmpty().filter { it.kind == kind }
                        if (list.isEmpty()) return@forEach
                        GroupedSection(header = if (filter != null) "${kind.label} · ${list.size} 份" else kind.label, footer = if (filter != null) kind.hint else null) {
                            list.forEach { d ->
                                row {
                                    val tag = tags[d.title]
                                    NavRow(
                                        d.title,
                                        subtitle = "优先级 ${d.priority} · ${if (d.always) "常用" else "按需"} · ${size(d.words)} · ${whenLabel(d.updatedAt)}更新" +
                                            hideUntilTag(d, work),
                                        // 放不下、被截短的：红标旁边给一个“精简”，点了直接进文档弹精简（默认压到预算里放得下的字数）。
                                        trailing = tag?.let { t ->
                                            {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Tag(t, LocalGroupedColors.current.destructive)
                                                    PillButton("精简", { vm.open(Screen.PackDoc(workId, d.id, condense = true)) },
                                                        modifier = Modifier.semantics { contentDescription = "精简“${d.title}”" })
                                                }
                                            }
                                        },
                                    ) { vm.open(Screen.PackDoc(workId, d.id)) }
                                }
                            }
                            if (filter != null) row { ActionRow("新建一份${kind.label}") { newKind = kind } }
                        }
                    }
                }
            }
        }
        if (importing) {
            GlassDialog(show = true, title = "导入设定包", summary = "支持 .md、.txt 和设定包 .zip；文件夹里的按文件名自动归类。导入前先给你看一遍。",
                onDismissRequest = { importing = false }) {
                DialogOptionList(
                    listOf(false to "导入文件", true to "导入文件夹"),
                    description = { folder -> if (folder) "整个文件夹里的 .md、.txt" else "一个或几个文件，也可以是 .zip" },
                    onPick = { folder ->
                        importing = false
                        if (folder) pickFolder.launch(null) else pickFiles.launch(arrayOf("*/*"))
                    },
                )
                OutlineButton("取消", onClick = { importing = false }, modifier = Modifier.padding(top = 12.dp))
            }
        }
        if (creating || newKind != null) {
            NewDocDialog(initial = newKind ?: PackKind.CHARACTER, onDismiss = { creating = false; newKind = null }) { kind, title, draft ->
                creating = false
                newKind = null
                vm.writing.addDoc(workId, kind, title) {
                    // 建的工夫离开了这一页：不拽回来，更不能在没人看着的时候让 AI 起草。
                    vm.openFrom(here, Screen.PackDoc(workId, it.id, draft = draft), otherwise = "“${it.title}”建好了，在设定包里" + if (draft != null) "；没有让 AI 起草" else "")
                }
            }
        }
        val shownBudget = budget
        if (budgetOpen && shownBudget != null) {
            PackBudgetDialog(shownBudget, onDismiss = { budgetOpen = false }) {
                budgetOpen = false
                vm.open(Screen.WorkAi(workId))
            }
        }
        val items = preview
        val editIndex = editingItem
        if (items != null && editIndex != null) {
            ImportItemDialog(items[editIndex], onDismiss = { editingItem = null }) { changed ->
                preview = items.toMutableList().also { it[editIndex] = changed }
                editingItem = null
            }
        }
        proposals?.takeIf { it.isNotEmpty() }?.let { list ->
            ProposalsDialog(list, onDismiss = { proposals = null }) { picked ->
                proposals = null
                vm.writingAi.addProposals(workId, picked) { vm.writing.loadPack(workId) }
            }
        }
        notice?.let { (title, msg) ->
            GlassDialog(show = true, title = title, summary = msg, onDismissRequest = { notice = null }) {
                DialogOkButton("好") { notice = null }
            }
        }
    }
}

/** 导入前看一眼：每个文件认成了什么、要不要导；点一行改类型、优先级或改成“正文拆章节”。 */
@Composable
private fun ImportPreview(items: List<PackImportItem>, existing: Set<String>, onEdit: (Int) -> Unit, onImport: () -> Unit) {
    val c = LocalGroupedColors.current
    val count = items.count { it.include && it.text.isNotBlank() }
    // 导入后的标题：和前面导入的文档重名的加编号（导入时也按这个算）。
    val titles = remember(items, existing) { PackImport.docTitles(items, existing) }
    fun excerpt(text: String): String = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
        .take(2).joinToString(" · ").take(140).ifBlank { "原文为空，请核对后再导入" }
    GroupedSection(
        header = "${items.size} 个文件",
        footer = "按文件名自动归类，点一行可以改；同名的替换掉，旧的存进历史版本。“正文”按章名拆开，接在最后一卷后面。",
    ) {
        items.forEachIndexed { i, item ->
            val blank = item.text.isBlank()
            row {
                GroupedRow(onClick = { onEdit(i) }) {
                    LingYueCheckbox(item.include && !blank, enabled = !blank, onClick = { onEdit(i) })
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(
                            item.title,
                            color = if (item.include) c.label else c.tertiary,
                            fontSize = TypeScale.Body,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            buildString {
                                if (item.asChapters) append("正文（拆成章节）") else append("${item.kind.label} · 优先级 ${item.priority} · ${if (item.always) "常用" else "按需"}")
                                append(" · ${size(WordCount.of(item.text))}")
                                if (!item.asChapters && item.include && titles[i] != item.title) append(" · 和前面的重名，导入为「${titles[i]}」")
                                else if (!item.asChapters && item.title in existing) append(" · 替换同名")
                            },
                            color = c.secondary,
                            fontSize = TypeScale.Caption,
                        )
                        Text(
                            "来源：${item.fileName.replace('\\', '/')}",
                            color = c.secondary,
                            fontSize = TypeScale.Footnote,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "原文：${excerpt(item.text)}",
                            color = if (blank || item.garbled) c.warning else c.secondary,
                            fontSize = TypeScale.Footnote,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (blank) Text("空白文件已跳过，不会覆盖现有资料", color = c.warning, fontSize = TypeScale.Footnote)
                        if (item.garbled) Text(
                            "包含无法识别的字符，请核对原文件编码",
                            color = c.warning,
                            fontSize = TypeScale.Footnote,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
                }
            }
        }
    }
    GroupedSection {
        row { ActionRow("导入 $count 个文件", enabled = count > 0, centered = true, onClick = onImport) }
    }
}

/**
 * 一份设定文档带给 AI 的方式：类型（十几种、各有说明，用勾选列表）、优先级（1–9 的滑块）、常用还是按需（分段控件）。
 * 新建、改属性、导入前改一项共用。
 */
@Composable
private fun PackDocFields(
    kind: PackKind,
    priority: Int,
    always: Boolean,
    onKind: (PackKind) -> Unit,
    onPriority: (Int) -> Unit,
    onAlways: (Boolean) -> Unit,
) {
    val c = LocalGroupedColors.current
    Text("类型", fontSize = TypeScale.Caption, color = c.secondary)
    DialogOptionList(KIND_OPTIONS, onPick = onKind, selected = kind, description = { it.hint })
    // 优先级 1–9（数字小的优先）；按类型带进来的 0（工作说明）也留着，不在打开时悄悄改掉。
    val low = minOf(priority, 1)
    LabeledSliderRow(
        "优先级",
        value = priority.toFloat(),
        valueText = "$priority",
        valueRange = low.toFloat()..9f,
        steps = 9 - low - 1,
    ) { onPriority(it.roundToInt()) }
    Text("数字小的优先，资料冲突时以它为准。", fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, color = c.secondary)
    SegmentedControl(listOf(true to "常用", false to "按需"), always, modifier = Modifier.padding(top = 6.dp), onSelect = onAlways)
    Text(if (always) "常用：每次都带给 AI（太长会截断）。" else "按需：用到时才带。", fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, color = c.secondary)
}

/** 改一个待导入文件：导不导、当设定（选类型、优先级、常用）还是当正文。 */
@Composable
private fun ImportItemDialog(item: PackImportItem, onDismiss: () -> Unit, onSave: (PackImportItem) -> Unit) {
    val blank = item.text.isBlank()
    var title by remember { mutableStateOf(item.title) }
    var include by remember { mutableStateOf(item.include) }
    var chapters by remember { mutableStateOf(item.asChapters) }
    var kind by remember { mutableStateOf(item.kind) }
    var priority by remember { mutableStateOf(item.priority) }
    var always by remember { mutableStateOf(item.always) }
    GlassDialog(show = true, title = item.title, onDismissRequest = onDismiss) {
        val c = LocalGroupedColors.current
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupedTextField(value = title, onValueChange = { title = it }, label = "导入后的标题", singleLine = true, modifier = Modifier.fillMaxWidth())
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).background(c.fill).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("来源：${item.fileName.replace('\\', '/')}", color = c.secondary, fontSize = TypeScale.Footnote, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.text.lineSequence().take(6).joinToString("\n").take(500).ifBlank { "原文为空，请核对后再导入" },
                    color = if (item.text.isBlank() || item.garbled) c.warning else c.label,
                    fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 6, overflow = TextOverflow.Ellipsis)
                if (item.garbled) Text("包含无法识别的字符，请核对原文件编码", color = c.warning, fontSize = TypeScale.Footnote)
            }
            if (blank) Text("空白文件不能导入，请在原文件中补充内容后重试。", color = c.warning, fontSize = TypeScale.Caption)
            else SegmentedControl(listOf(true to "导入", false to "不导入"), include) { include = it }
            SegmentedControl(listOf(false to "当设定", true to "当正文"), chapters) { chapters = it }
            if (chapters) {
                Text("当正文：按章名拆成章节，接在最后一卷后面。", fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, color = c.secondary)
            } else {
                PackDocFields(
                    kind,
                    priority,
                    always,
                    onKind = {
                        if (priority == kind.priority) priority = it.priority
                        always = it.always
                        kind = it
                    },
                    onPriority = { priority = it },
                    onAlways = { always = it },
                )
            }
        }
        DialogButtons(
            onDismiss = onDismiss,
            onConfirm = {
                onSave(item.copy(title = title.trim(), include = include && !blank, asChapters = chapters, kind = kind, priority = priority, always = always))
            },
            confirmText = "好",
            confirmEnabled = title.isNotBlank(),
        )
    }
}

/**
 * 新建文档：起个标题、选类型（人物档案、写作规范等会带一份模板）。可以勾“让 AI 起草”、写一句要求：
 * 建好打开就起草（第三个参数是要求，不勾为空），结果先给看，点“用这个”才写入。
 */
@Composable
private fun NewDocDialog(initial: PackKind = PackKind.CHARACTER, onDismiss: () -> Unit, onCreate: (PackKind, String, String?) -> Unit) {
    var kind by remember { mutableStateOf(initial) }
    var title by remember { mutableStateOf("") }
    var withAi by remember { mutableStateOf(false) }
    var request by remember { mutableStateOf("") }
    GlassDialog(show = true, title = "新建文档", onDismissRequest = onDismiss) {
        val c = LocalGroupedColors.current
        GroupedTextField(value = title, onValueChange = { title = it }, label = "标题（不填就叫“${kind.label}”）", singleLine = true, modifier = Modifier.fillMaxWidth())
        CheckboxRow("让 AI 起草", withAi, subtitle = "按类型的格式，参考已有设定和章节摘要写一份初稿", dimChecked = false) { withAi = it }
        if (withAi) {
            GroupedTextField(value = request, onValueChange = { request = it }, label = "要求（可不填），比如：主角的金手指", minLines = 2, maxLines = 4, modifier = Modifier.fillMaxWidth())
        }
        Text("类型", fontSize = TypeScale.Caption, color = c.secondary, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        // 十几种类型各有说明：勾选列表，在框里滚（勾了 AI 起草多一个输入框，列表矮一点）。
        Column(Modifier.heightIn(max = if (withAi) 240.dp else 360.dp).verticalScroll(rememberScrollState())) {
            DialogOptionList(KIND_OPTIONS, onPick = { kind = it }, selected = kind, description = { it.hint })
        }
        DialogButtons(onDismiss = onDismiss, onConfirm = { onCreate(kind, title, if (withAi) request.trim() else null) }, confirmText = if (withAi) "新建并起草" else "新建")
    }
}

/**
 * “对 AI 隐藏到”可选的几项：不隐藏，或目录里的每一章（写到那一章之前的章时不发这份文档，到了那一章起照发）。
 * 设的那一章删掉了（[PackDoc.hideLost]）时也列上这一项，好让作者看见、重设。
 */
internal fun hideUntilOptions(work: Work?, current: String?): List<Pair<String?, String>> {
    val chapters = work?.chapters.orEmpty()
    val list = listOf<Pair<String?, String>>(null to "不隐藏") + chapters.mapIndexed { i, c -> c.id to "第 ${i + 1} 章起才发：${c.title.ifBlank { "无题" }}" }
    return if (current != null && chapters.none { it.id == current }) list + (current to "设的那一章已经删了") else list
}

/** 设定包列表里一份文档的隐藏标记：没设为空；设的那一章删了要提醒重设。 */
internal fun hideUntilTag(doc: PackDoc, work: Work?): String {
    val until = doc.hideUntil ?: return ""
    val at = work?.chapters?.indexOfFirst { it.id == until } ?: -1
    return if (at < 0) " · 对 AI 隐藏的那一章删了，请重设" else " · 第 ${at + 1} 章起才发给 AI"
}

/** 文档属性里“对 AI 隐藏到”下面的说明。 */
internal fun hideUntilNote(doc: PackDoc, work: Work?): String = when {
    doc.hideUntil == null -> "写每一章时都发给 AI。"
    work == null || doc.hideLost(work) -> "设的那一章已经删了：照旧对 AI 隐藏，请重设。"
    else -> "写到这一章之前的章时不发给 AI，到了这一章起照发：后面才揭开的设定，免得 AI 提前写出来。"
}

/** 文档属性：标题、类型、优先级、常用与否、对 AI 隐藏到第几章（[work] 是这部作品，列章用）。 */
@Composable
private fun DocPropsDialog(doc: PackDoc, work: Work?, onDismiss: () -> Unit, onSave: (PackDoc) -> Unit) {
    var title by remember { mutableStateOf(doc.title) }
    var kind by remember { mutableStateOf(doc.kind) }
    var priority by remember { mutableStateOf(doc.priority) }
    var always by remember { mutableStateOf(doc.always) }
    var hideUntil by remember { mutableStateOf(doc.hideUntil) }
    var pickingHide by remember { mutableStateOf(false) }
    val hideOptions = hideUntilOptions(work, hideUntil)
    GlassDialog(show = true, title = "文档属性", onDismissRequest = onDismiss) {
        val c = LocalGroupedColors.current
        Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GroupedTextField(value = title, onValueChange = { title = it }, label = "标题", singleLine = true, modifier = Modifier.fillMaxWidth())
            PackDocFields(kind, priority, always, onKind = { kind = it }, onPriority = { priority = it }, onAlways = { always = it })
            Text("对 AI 隐藏", fontSize = TypeScale.Caption, color = c.secondary, modifier = Modifier.padding(top = 6.dp))
            PillButton(hideOptions.firstOrNull { it.first == hideUntil }?.second ?: "不隐藏", { pickingHide = true })
            Text(hideUntilNote(doc.copy(hideUntil = hideUntil), work), fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, color = c.secondary)
        }
        DialogButtons(
            onDismiss = onDismiss,
            onConfirm = { onSave(doc.copy(title = title, kind = kind, priority = priority, always = always, hideUntil = hideUntil)) },
            confirmText = "保存",
        )
    }
    if (pickingHide) {
        GlassDialog(show = true, title = "对 AI 隐藏到", summary = "写到选的那一章之前，这份文档不发给 AI。", onDismissRequest = { pickingHide = false }) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                DialogOptionList(hideOptions, selected = hideUntil, onPick = { hideUntil = it; pickingHide = false })
            }
        }
    }
}

/**
 * 改一份设定文档：纯文本（Markdown 也行），停笔自动保存，打开、离开和每写十分钟存一个历史版本。
 * 设定的字数不算进码字统计。标题栏的 AI 钮和“⋯”里有 AI 起草（空文档）、按要求改、精简：结果先给看，采纳才写入，
 * 写入前存一版历史版本。[draft] 不为空时打开就按它起草，[condense] 为真时打开就弹精简。
 */
@OptIn(FlowPreview::class)
@Composable
fun PackDocScreen(vm: AppViewModel, workId: String, docId: String, draft: String? = null, condense: Boolean = false) {
    val packs by vm.writing.packs.collectAsStateWithLifecycle()
    LaunchedEffect(workId) { if (packs[workId] == null) vm.writing.loadPack(workId) }
    val doc = packs[workId]?.firstOrNull { it.id == docId }
    val work = vm.writing.works.collectAsStateWithLifecycle().value.firstOrNull { it.id == workId }
    val snackbar = rememberAppMessages(vm)
    val scope = rememberCoroutineScope()
    var state by remember(docId) { mutableStateOf<TextFieldState?>(null) }
    var savedText by remember(docId) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var props by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleted by remember { mutableStateOf(false) }
    // AI 帮手：[asking] 是在填要求的对话框，[aiRun] 是在跑或等作者确认的结果，[aiJob] 用来停。
    var asking by remember { mutableStateOf<DocAiAsk?>(null) }
    var aiRun by remember { mutableStateOf<DocAiRun?>(null) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    // 从新建对话框、首页“精简”进来时要做的事只做一次（转屏、回来都不再做）。
    var started by rememberSaveable(docId) { mutableStateOf(false) }

    LaunchedEffect(workId, docId) {
        val text = vm.writing.openDoc(workId, docId)
        savedText = text
        state = TextFieldState(text)
    }
    val current = state
    if (current != null) {
        LaunchedEffect(current) {
            snapshotFlow { current.text.toString() }.drop(1).debounce(800).collect { text ->
                vm.writing.saveDoc(workId, docId, text, onSaved = { savedText = text })
            }
        }
    }
    val latest by rememberUpdatedState(current)
    val gone by rememberUpdatedState(deleted)
    // 切到后台、离开这一页时马上存，不等换页动画放完。
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        if (!gone) latest?.text?.toString()?.let { vm.writing.saveDoc(workId, docId, it) }
    }
    DisposableEffect(workId, docId) {
        onDispose { if (!gone) latest?.text?.toString()?.let { vm.writing.saveDoc(workId, docId, it, closing = true) } }
    }
    val scheme = MiuixTheme.colorScheme

    val text = current?.text
    val count = remember(text) { text?.let { WordCount.of(it.toString()) } ?: 0 }
    val blank = current != null && doc != null && PackDocAi.isBlank(current.text.toString(), doc.kind)

    fun startAi(ask: DocAiAsk) {
        val field = current ?: return
        aiJob?.cancel()
        val original = field.text.toString()
        aiRun = DocAiRun(ask, original)
        aiJob = scope.launch {
            var streamed = 0
            val onText: (String) -> Unit = { piece ->
                streamed += piece.length
                aiRun = aiRun?.takeIf { it.running && it.ask == ask }?.copy(streamed = streamed) ?: aiRun
            }
            try {
                aiRun = when (ask.kind) {
                    DocAiKind.DRAFT -> DocAiRun(ask, original, streamed, result = vm.writingAi.draftDoc(workId, docId, ask.request, onText))
                    DocAiKind.REVISE -> DocAiRun(ask, original, streamed, result = vm.writingAi.reviseDoc(workId, docId, original, ask.request, ask.part, onText))
                    DocAiKind.CONDENSE -> vm.writingAi.condenseDoc(workId, docId, original, ask.target, onText).let { DocAiRun(ask, original, streamed, it.text, it.missing) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                aiRun = DocAiRun(ask, original, streamed, error = e.message ?: "AI 出错了")
            }
        }
    }

    fun stopAi() {
        aiJob?.cancel()
        aiJob = null
        aiRun = aiRun?.takeIf { it.running }?.copy(error = "已停止，没有写入。") ?: aiRun
    }

    fun discardAi() {
        aiJob?.cancel()
        aiJob = null
        aiRun = null
    }

    /** 采纳：编辑器换成新稿，写盘前把原稿存进历史版本；提示里可以撤回（撤回同样先存一版）。 */
    fun acceptAi() {
        val run = aiRun ?: return
        val field = current ?: return
        val after = run.result ?: return
        val before = field.text.toString()
        field.setTextAndPlaceCursorAtEnd(after)
        aiRun = null
        vm.writing.saveDocFromAi(workId, docId, before, after) { savedText = after }
        scope.launch {
            val undo = snackbar.showSnackbar("已写入；写入前的一版存进了历史版本", actionLabel = "撤回")
            if (undo == SnackbarResult.ActionPerformed && field.text.toString() == after) {
                field.setTextAndPlaceCursorAtEnd(before)
                vm.writing.saveDocFromAi(workId, docId, after, before) { savedText = before }
            }
        }
    }

    /** 精简的对话框：默认字数按“AI 每次带多少”算（省掉了几节的取带上了的字数，否则原长一半）。 */
    fun askCondense() {
        val d = doc ?: return
        scope.launch {
            val budget = try {
                vm.writingAi.packBudget(workId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            asking = DocAiAsk(DocAiKind.CONDENSE, target = PackDocAi.condenseTarget(d.title, count, budget))
        }
    }

    /** 编辑器里选中的那段（没选为空）。 */
    fun selectedRange(): IntRange? = current?.selection?.takeIf { !it.collapsed }?.let { it.min until it.max }

    // 新建对话框里勾了“让 AI 起草”、首页点了“精简”：文档读出来以后做一次。
    LaunchedEffect(current, doc != null) {
        if (started || current == null || doc == null) return@LaunchedEffect
        started = true
        when {
            draft != null -> startAi(DocAiAsk(DocAiKind.DRAFT, draft))
            condense -> askCondense()
        }
    }
    BackHandler(enabled = aiRun != null) { discardAi() }

    // 标题栏和别的二级页一样（SubPageScaffold）：标题是文档名，下面一行类别、优先级、字数和保存状态；改属性在“⋯”里。
    SubPageScaffold(
        title = doc?.title.orEmpty(),
        onBack = { if (aiRun != null) discardAi() else vm.back() },
        subtitle = aiRun?.let { r -> r.ask.kind.label + if (r.running) " · 生成中" else if (r.result != null) " · 等你确认" else " · 没写入" } ?: buildString {
            if (doc != null) append("${doc.kind.label} · 优先级 ${doc.priority} · ${if (doc.always) "常用" else "按需"} · ")
            append("$count 字 · ")
            append(if (text == null) "载入中" else if (text.toString() == savedText) "已保存" else "编辑中")
        },
        actions = {
        if (aiRun == null && current != null) {
            // AI 钮：空文档起草，有内容按要求改；精简在“⋯”里。
            IconButton(onClick = { asking = if (blank) DocAiAsk(DocAiKind.DRAFT) else DocAiAsk(DocAiKind.REVISE, selection = selectedRange()) }) {
                Icon(LingYueIcons.Sparkle, contentDescription = if (blank) "AI 起草" else "AI 改")
            }
        }
        Box(Modifier.padding(end = 8.dp)) {
            IconButton(onClick = { menu = true }, enabled = aiRun == null) { Icon(LingYueIcons.More, contentDescription = "更多") }
            OverlayListPopup(show = menu, alignment = PopupPositionProvider.Align.End, onDismissRequest = { menu = false }) {
                PaperMenu {
                    ListPopupColumn {
                        buildList<Pair<String, () -> Unit>> {
                            if (current != null) {
                                if (blank) {
                                    add("AI 起草" to { asking = DocAiAsk(DocAiKind.DRAFT) })
                                } else {
                                    add("AI 按要求改" to { asking = DocAiAsk(DocAiKind.REVISE, selection = selectedRange()) })
                                    add("AI 精简" to { askCondense() })
                                }
                            }
                            add("属性（类型、优先级）" to { props = true })
                            add("历史版本" to {
                                current?.text?.toString()?.let { vm.writing.saveDoc(workId, docId, it, closing = true) }
                                vm.open(Screen.WorkHistory(workId, "", docId))
                            })
                            add("删除" to { deleting = true })
                        }.forEach { (label, action) ->
                            LingYueMenuItem(label, selected = false) {
                                menu = false
                                action()
                            }
                        }
                    }
                }
            }
        }
        },
        snackbar = snackbar,
        containerColor = scheme.surface,
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        val c = LocalGroupedColors.current
        // 正文照原来的缩进留着（包一层，免得整段重排）。
        run {
            val shownRun = aiRun
            if (shownRun != null) {
                Box(Modifier.fillMaxSize().navigationBarsPadding()) {
                    DocAiPane(
                        shownRun,
                        padding,
                        onStop = { stopAi() },
                        onAccept = { acceptAi() },
                        onRetry = { startAi(shownRun.ask) },
                        onEdit = { asking = shownRun.ask },
                        onDiscard = { discardAi() },
                    )
                }
            } else Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
                if (current != null) {
                    // 空文档：最上面给一个“让 AI 起草”（和标题栏的 AI 钮同一个入口）。
                    if (blank) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = padding.calculateTopPadding() + 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("还是空的，可以先让 AI 起草一份。", color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            PillButton("让 AI 起草", { asking = DocAiAsk(DocAiKind.DRAFT) }, style = PillStyle.Tinted)
                        }
                    }
                    PaperTextMenu(Modifier.fillMaxSize()) {
                        BasicTextField(
                            state = current,
                            modifier = Modifier
                                .fillMaxSize()
                                .semantics { contentDescription = "文档内容" }
                                .padding(start = 20.dp, end = 20.dp, top = if (blank) 12.dp else padding.calculateTopPadding() + 12.dp, bottom = 12.dp),
                            textStyle = TextStyle(color = scheme.onSurface, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine),
                            cursorBrush = SolidColor(scheme.primary),
                            lineLimits = TextFieldLineLimits.MultiLine(),
                            decorator = { inner ->
                                Box {
                                    if (current.text.isEmpty()) Text(doc?.kind?.hint.orEmpty(), color = c.tertiary, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                                    inner()
                                }
                            },
                        )
                    }
                }
            }
            asking?.let { a ->
                DocAiAskDialog(a, words = count, onDismiss = { asking = null }) { go ->
                    asking = null
                    startAi(go)
                }
            }
            if (props && doc != null) {
                DocPropsDialog(doc, work, onDismiss = { props = false }) { changed ->
                    props = false
                    vm.writing.updateDoc(workId, docId) { changed }
                }
            }
            if (deleting && doc != null) {
                GlassDialog(show = true, title = "删除“${doc.title}”", summary = "这份文档会从设定包里删除，删除前的内容会留一份在历史版本文件里。", onDismissRequest = { deleting = false }) {
                    DialogButtons(
                        onDismiss = { deleting = false },
                        onConfirm = {
                            deleting = false
                            deleted = true
                            vm.writing.deleteDoc(workId, docId)
                            vm.back()
                        },
                        confirmText = "删除",
                        destructive = true,
                    )
                }
            }
        }
    }
}
