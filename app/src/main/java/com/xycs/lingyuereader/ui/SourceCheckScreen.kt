package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** “书源”页顶上：有网页书源时，一起搜和体检。 */
@Composable
internal fun WebSourceTools(vm: AppViewModel, catalogs: List<Catalog>) {
    val web = catalogs.filter { it.kind == CatalogKind.WEB }
    val broken = web.count { it.health?.broken == true }
    GroupedSection {
        iconRow {
            NavRow("一起搜", icon = LingYueIcons.Search, iconBackground = RowIconColors.Catalog, subtitle = "在导入的书源里一起找一本书") { vm.open(Screen.SourceSearch) }
        }
        iconRow {
            NavRow("书源体检", value = if (broken > 0) "$broken 个读不了" else null, icon = LingYueIcons.Check, iconBackground = RowIconColors.Folder, subtitle = "看看哪些坏了，坏在哪一步") { vm.open(Screen.SourceCheck) }
        }
    }
}

/** “书源”页底下：下载整本时一个网站同时取几章。 */
@Composable
internal fun WebSourcePace(vm: AppViewModel) {
    val threads by vm.catalogs.threads.collectAsStateWithLifecycle()
    GroupedSection(
        header = "下载整本时同时取",
        footer = "回应慢的网站，选 32 章会快些；越快也越容易被网站拦。网站说太多时会自动放慢。",
    ) {
        row { SegmentedRow(listOf(WebClient.MOST to "${WebClient.MOST} 章", WebClient.MOST_FAST to "${WebClient.MOST_FAST} 章"), threads) { vm.catalogs.setThreads(it) } }
    }
}

private fun Catalog.Health?.words(): String = when {
    this == null -> "还没检查"
    broken -> trouble.ifEmpty { "读不了" }
    trouble.isNotEmpty() -> "能读，但$trouble"
    else -> "都好"
}

/** 书源体检：照读者用它的样子试一遍搜索、分类、目录、正文，坏的写明坏在哪一步，可以一起删掉或不参加一起搜。 */
@Composable
fun SourceCheckScreen(vm: AppViewModel) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val checks by vm.catalogs.checking.checks.collectAsStateWithLifecycle()
    val running by vm.catalogs.checking.running.collectAsStateWithLifecycle()
    val web = catalogs.filter { it.kind == CatalogKind.WEB }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }

    SubPageScaffold(
        title = "书源体检",
        onBack = { vm.back() },
        actions = {
            if (running) BarTextAction("停止", onClick = vm.catalogs.checking::stop)
            else BarTextAction("全部检查", onClick = { vm.catalogs.checking.start(web) }, enabled = web.isNotEmpty())
        },
        snackbar = rememberAppMessages(vm),
    ) { padding ->
        // 坏的在前，再是有一处不行的，没查的，好的。查的时候不动，免得一行行跳。
        val order = remember(running, web.map { it.id }) {
            web.sortedBy { s -> s.health.let { if (it == null) 2 else if (it.broken) 0 else if (it.trouble.isNotEmpty()) 1 else 3 } }.map { it.id }
        }
        val broken = web.filter { it.health?.broken == true }
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            if (web.isEmpty()) item { EmptyState(LingYueIcons.Check, "没有网页书源", "导入“阅读”格式的书源后，在这里看它们还能不能用。") }
            else item(key = "head") {
                SectionHeader(
                    if (running) "查了 ${web.count { checks[it.id]?.done == true }} 个，还在查"
                    else if (web.all { it.health == null }) "点右上角“全部检查”，会去各个网站试着搜一本书、读一章"
                    else "能读的 ${web.count { it.health?.broken == false }} 个，读不了的 ${broken.size} 个",
                )
            }
            items(order.mapNotNull { id -> web.firstOrNull { it.id == id } }, key = { it.id }) { s ->
                val check = checks[s.id]
                SourceCard {
                    NavRow(
                        s.name,
                        subtitle = when {
                            check != null && !check.done -> check.steps.lastOrNull()?.let { "正在查：${it.name}查完了" } ?: "正在查……"
                            check != null -> check.health.words()
                            else -> s.health.words()
                        },
                        subtitleMaxLines = 2,
                    ) { openId = s.id }
                }
            }
            if (!running && broken.isNotEmpty()) item(key = "broken") {
                GroupedSection(Modifier.padding(top = 20.dp), header = "读不了的 ${broken.size} 个", footer = "网站可能只是一时打不开，过些时候再查一次，还是不行再删。") {
                    if (broken.any { !it.skipped }) row { ActionRow("一起搜时不搜它们") { vm.catalogs.skip(broken.mapTo(HashSet()) { it.id }, true) } }
                    row { ActionRow("删除它们", destructive = true) { confirm = true } }
                }
            }
        }
        val open = web.firstOrNull { it.id == openId }
        var last by remember { mutableStateOf<Catalog?>(null) }
        open?.let { last = it }
        GlassSheet(show = open != null, title = last?.name, onDismissRequest = { openId = null }) {
            last?.let { s -> Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp)) { SourceCheckSection(vm, s) } }
        }
        GlassDialog(
            show = confirm, title = "删除读不了的书源",
            summary = "删除这 ${broken.size} 个：${broken.take(5).joinToString("、") { it.name }}${if (broken.size > 5) "……" else ""}？书架上的书还在，但靠它们边看边取的书取不到没读过的章节了。",
            onDismissRequest = { confirm = false },
        ) {
            DialogButtons(onDismiss = { confirm = false }, onConfirm = {
                confirm = false
                broken.forEach { vm.catalogs.remove(it.id) }
            }, confirmText = "删除", destructive = true)
        }
    }
}

/** 一个书源的体检：每一步的结果，能单独查一次、复制出去问人。“编辑书源”页和体检页都用。 */
@Composable
internal fun SourceCheckSection(vm: AppViewModel, source: Catalog) {
    val context = LocalContext.current
    val checks by vm.catalogs.checking.checks.collectAsStateWithLifecycle()
    val running by vm.catalogs.checking.running.collectAsStateWithLifecycle()
    val check = checks[source.id]
    GroupedSection(header = "体检", footer = "去这个网站搜一本书、取目录、读一章，看哪一步不行。不存下任何内容。") {
        if (check != null) check.steps.forEach { step -> row { InfoRow((if (step.ok) "✓ " else "✗ ") + step.name, subtitle = step.note) } }
        else if (source.health != null) row { InfoRow(if (source.health.broken) "上次查：读不了" else "上次查：能读", subtitle = source.health.trouble.ifEmpty { null }) }
        row {
            ActionRow(if (check?.done == false) "正在查……" else if (check == null && source.health == null) "查一查" else "再查一次", enabled = !running) { vm.catalogs.checking.start(listOf(source)) }
        }
        if (check?.done == true) row { ActionRow("复制结果") { copyText(context, check.text(source)); vm.showMessage("已复制") } }
    }
}
