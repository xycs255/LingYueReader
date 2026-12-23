package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogPresets
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.PaperMenu
import com.xycs.lingyuereader.ui.glass.GlassSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 书源列表上的筛选：全部、启用、停用、读不了的，或一个分组。 */
private sealed interface Shown {
    data object All : Shown
    data object On : Shown
    data object Off : Shown
    data object Broken : Shown
    data class Group(val name: String) : Shown

    fun has(c: Catalog) = when (this) { All -> true; On -> !c.skipped; Off -> c.skipped; Broken -> c.health?.broken == true; is Group -> name in c.groups }
}

/**
 * 书源：导入的网页书源一行一个，右边开关启停，点了看设置，长按多选（启停、分组、排序、体检、导出、删除一起做）；
 * OPDS、WebDAV 在最下面。只连读者自己添加的地址。
 */
@Composable
fun CatalogsScreen(vm: AppViewModel) {
    val all by vm.catalogs.list.collectAsStateWithLifecycle()
    val web = remember(all) { all.filter { it.kind == CatalogKind.WEB } }
    val other = remember(all) { all.filter { it.kind != CatalogKind.WEB } }
    var query by rememberSaveable { mutableStateOf("") }
    var shown by remember { mutableStateOf<Shown>(Shown.All) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selecting by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val groups = remember(web) { vm.catalogs.groupsOf(web) }
    // 筛选的那一组没有了（改名、删光）：回到全部。
    val now = shown.takeIf { s -> s == Shown.All || web.any(s::has) } ?: Shown.All
    val visible = remember(web, query, now) {
        val w = query.trim()
        web.filter { c -> now.has(c) && (w.isEmpty() || c.name.contains(w, true) || c.url.contains(w, true) || c.groups.any { it.contains(w, true) }) }
    }
    fun done() { selecting = false; picked = emptySet() }
    BackHandler(selecting) { done() }

    SubPageScaffold(
        title = if (selecting) "已选 ${picked.size} 个" else "书源",
        onBack = { if (selecting) done() else vm.back() },
        actions = {
            if (selecting) {
                val whole = visible.all { it.id in picked }
                BarTextAction(if (whole) "全不选" else "全选", onClick = { picked = if (whole) emptySet() else visible.mapTo(HashSet()) { it.id } })
            } else Box {
                BarIconButton(LingYueIcons.Add, "添加书源", { adding = true })
                OverlayListPopup(show = adding, alignment = PopupPositionProvider.Align.End, onDismissRequest = { adding = false }) {
                    PaperMenu {
                        ListPopupColumn {
                            LingYueMenuItem("导入书源", selected = false) { adding = false; vm.open(Screen.SourceImport) }
                            LingYueMenuItem("添加 OPDS 或 WebDAV", selected = false) { adding = false; vm.open(Screen.CatalogEdit(null)) }
                        }
                    }
                }
            }
        },
        snackbar = rememberAppMessages(vm),
        bottomBar = if (selecting) ({ BatchBar(vm, web.filter { it.id in picked }, groups, ::done) }) else null,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            if (web.isEmpty()) item(key = "none") {
                EmptyState(
                    LingYueIcons.Store, "还没有书源", "灵阅认“阅读”3.0 格式的书源：贴一个链接、选文件或扫二维码导入，就能在首页搜书、在书城里看。",
                    action = "导入书源" to { vm.open(Screen.SourceImport) },
                )
            } else {
                if (!selecting) item(key = "check") {
                    val broken = web.count { it.health?.broken == true }
                    GroupedSection { row { NavRow("书源体检", value = if (broken > 0) "$broken 个读不了" else null, subtitle = "看看哪些坏了，坏在哪一步") { vm.open(Screen.SourceCheck) } } }
                }
                item(key = "filter") {
                    Column {
                        if (web.size > 8 || query.isNotEmpty()) SearchField(query, "找书源：名字、网址或分组", busy = false, onChange = { query = it }) {}
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item { PaperChip("全部 ${web.size}", now == Shown.All) { shown = Shown.All } }
                            if (web.any { it.skipped }) {
                                item { PaperChip("已启用", now == Shown.On) { shown = Shown.On } }
                                item { PaperChip("已停用", now == Shown.Off) { shown = Shown.Off } }
                            }
                            if (web.any { it.health?.broken == true }) item { PaperChip("读不了", now == Shown.Broken) { shown = Shown.Broken } }
                            items(groups) { g -> Shown.Group(g).let { s -> PaperChip(g, now == s) { shown = s } } }
                        }
                    }
                }
                items(visible, key = { it.id }) { s ->
                    SourceCard {
                        if (selecting) CheckRow(s.name, s.id in picked, subtitle = s.line()) { picked = if (s.id in picked) picked - s.id else picked + s.id }
                        else SwitchNavRow(s.name, s.line(), !s.skipped, onChange = { vm.catalogs.skip(setOf(s.id), !it) }, onLongClick = { selecting = true; picked = setOf(s.id) }) { vm.open(Screen.CatalogEdit(s.id)) }
                    }
                }
                if (visible.isEmpty()) item(key = "nomatch") { EmptyState(LingYueIcons.Search, "没有这样的书源", null) }
                else if (!selecting) item(key = "hint") { FooterText("点书源看设置，长按可以多选。", Modifier.padding(start = 36.dp, end = 36.dp, top = 8.dp, bottom = 20.dp)) }
            }
            if (!selecting) item(key = "rest") {
                if (web.isNotEmpty()) {
                    WebSourceFollow(vm)
                    WebSourcePace(vm)
                }
                if (other.isNotEmpty()) GroupedSection(header = "OPDS 与 WebDAV", footer = "点书源浏览，点“编辑”改地址和账号。来自书源的书，在书籍详情里可以检查更新。") {
                    other.forEach { cat -> iconRow { CatalogRow(cat, onEdit = { vm.open(Screen.CatalogEdit(cat.id)) }) { vm.open(Screen.CatalogBrowse(cat.id)) } } }
                }
                if (other.none { it.url.trim() == CatalogPresets.GUTENBERG.url }) {
                    GroupedSection(header = "公版书", footer = "古登堡计划：七万多本版权已过期的书，以英文为主，可以直接下载 EPUB。") {
                        iconRow {
                            NavRow("添加古登堡计划", icon = LingYueIcons.Add, iconBackground = RowIconColors.Add) {
                                vm.catalogs.save(CatalogPresets.GUTENBERG.copy(id = java.util.UUID.randomUUID().toString()))
                            }
                        }
                    }
                }
                GroupedSection(footer = "灵阅只连你添加的地址；账号密码只存在这台手机上，不进备份。不提供、也不推荐任何书的来源。") {}
            }
        }
    }
}

/** 一行小字：网址、分组、哪里不行。 */
private fun Catalog.line(): String = listOfNotNull(
    "读不了".takeIf { health?.broken == true } ?: "有一处不行".takeIf { !health?.trouble.isNullOrEmpty() },
    host(url), groups.joinToString("、").ifEmpty { null }, "已登录".takeIf { loginSite.isNotEmpty() },
).joinToString(" · ")

/** 多选以后底下那一排。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatchBar(vm: AppViewModel, some: List<Catalog>, groups: List<String>, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ids = some.mapTo(HashSet()) { it.id }
    var more by remember { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val ok = runCatching {
                val text = vm.catalogs.export(ids)
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }
            }.isSuccess
            vm.showMessage(if (ok) "已导出 ${ids.size} 个书源" else "没有存成，换个位置试试")
            onDone()
        }
    }
    val any = some.isNotEmpty()
    PillButton("启用", onClick = { vm.catalogs.skip(ids, false); onDone() }, enabled = any)
    PillButton("停用", onClick = { vm.catalogs.skip(ids, true); onDone() }, enabled = any)
    PillButton("分组", onClick = { grouping = true }, enabled = any)
    Box {
        PillButton("更多", onClick = { more = true }, enabled = any)
        OverlayListPopup(show = more, alignment = PopupPositionProvider.Align.End, onDismissRequest = { more = false }) {
            PaperMenu {
                ListPopupColumn {
                    LingYueMenuItem("移到最前", selected = false) { more = false; vm.catalogs.move(ids, top = true); onDone() }
                    LingYueMenuItem("移到最后", selected = false) { more = false; vm.catalogs.move(ids, top = false); onDone() }
                    LingYueMenuItem("体检", selected = false) { more = false; vm.catalogs.checking.start(some); onDone(); vm.open(Screen.SourceCheck) }
                    LingYueMenuItem("导出", selected = false) { more = false; export.launch("书源.json") }
                    LingYueMenuItem("删除", selected = false) { more = false; deleting = true }
                }
            }
        }
    }
    GlassDialog(show = grouping, title = "分组", summary = "点一个分组，把选中的 ${some.size} 个放进去或拿出来。", onDismissRequest = { grouping = false }) {
        var name by remember { mutableStateOf("") }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groups.forEach { g -> some.all { g in it.groups }.let { on -> PaperChip(g, on) { vm.catalogs.group(ids, g, !on) } } }
            }
            GroupedTextField(name, { name = it }, label = "新分组的名字", singleLine = true, modifier = Modifier.fillMaxWidth())
            DialogButtons(onDismiss = { grouping = false }, onConfirm = {
                vm.catalogs.group(ids, name, true)
                grouping = false
                onDone()
            }, confirmText = if (name.isBlank()) "好" else "放进新分组", dismissText = "关闭")
        }
    }
    GlassDialog(show = deleting, title = "删除书源", summary = "删除选中的 ${some.size} 个？书架上的书还在，但靠它们边看边取的书取不到没读过的章节了。", onDismissRequest = { deleting = false }) {
        DialogButtons(onDismiss = { deleting = false }, onConfirm = { deleting = false; vm.catalogs.remove(ids); onDone() }, confirmText = "删除", destructive = true)
    }
}
