package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.FoundBook
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 在自己导入的几个网页书源里一起搜：搜到一个显示一个，同一本合成一条，点开挑用哪个书源读。 */
@Composable
fun SourceSearchScreen(vm: AppViewModel) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val state by vm.catalogs.searching.state.collectAsStateWithLifecycle()
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    val downloading by vm.catalogs.downloading.collectAsStateWithLifecycle()
    val chapters by vm.catalogs.chapters.collectAsStateWithLifecycle()
    val online by vm.online.books.collectAsStateWithLifecycle()
    val opening by vm.online.opening.collectAsStateWithLifecycle()
    val sources = remember(catalogs) { vm.catalogs.searchable(catalogs) }
    val using = sources.filterNot { it.skipped }
    var query by rememberSaveable { mutableStateOf(state?.query.orEmpty()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    // 面板跟着状态走：打开着时又有书源搜到同一本，也列出来。
    var openKey by remember { mutableStateOf<String?>(null) }
    var chosen by remember(openKey) { mutableStateOf<String?>(null) }
    val shelfUrls = remember(shelf) { shelf.flatMapTo(HashSet()) { e -> e.sources.mapNotNull { it.uri } } }
    val broken = remember(sources) { sources.filter { it.health?.broken == true }.mapTo(HashSet()) { it.id } }
    /** 用哪个书源的：已经在书架上的，没有就头一个（体检说读不了的往后放）。 */
    fun FoundBook.usual() = hits.firstOrNull { it.book.files.first().url in shelfUrls } ?: hits.firstOrNull { it.catalogId !in broken } ?: hits.first()

    SubPageScaffold(title = "一起搜", onBack = { vm.back() }, snackbar = rememberAppMessages(vm)) { padding ->
        val c = LocalGroupedColors.current
        val now = state
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item(key = "field") {
                SearchField(query, "搜书名或作者", busy = now?.running == true, onChange = { query = it }) { vm.catalogs.searching.start(query, using) }
            }
            item(key = "status") {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            now == null -> "在 ${using.size} 个书源里一起搜"
                            now.running -> "搜了 ${now.done} / ${now.total} 个书源"
                            now.stopped -> "停下了，搜了 ${now.done} / ${now.total} 个书源"
                            else -> "搜完了 ${now.total} 个书源，找到 ${now.books.size} 本"
                        },
                        color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f),
                    )
                    if (now?.running == true) PillButton("停止", onClick = vm.catalogs.searching::stop)
                    else PillButton("挑书源", onClick = { picking = true })
                }
            }
            if (using.isEmpty()) item(key = "none") {
                EmptyState(LingYueIcons.Search, if (sources.isEmpty()) "没有能搜索的书源" else "一个书源都没选", if (sources.isEmpty()) "先在“书源”里导入“阅读”格式的书源。" else "点上面的“挑书源”，选几个。")
            } else if (now != null && now.books.isEmpty() && !now.running) item(key = "empty") {
                EmptyState(LingYueIcons.Book, "没有搜到“${now.query}”", null)
            }
            items(now?.books.orEmpty(), key = { "book:" + it.key }) { found ->
                val hit = found.usual()
                val file = hit.book.files.first()
                BookRow(
                    hit.book, vm, hit.site,
                    inShelf = file.url in shelfUrls,
                    downloading = file.url == downloading,
                    onOpen = { openKey = found.key },
                    onDownload = {},
                    onRead = { vm.online.start(file, hit.book.title) },
                    opening = opening == file.url,
                    modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()),
                    meta = if (found.hits.size == 1) hit.source else "${hit.source} 等 ${found.hits.size} 个书源",
                )
            }
            if (now != null && !now.running && now.failed.isNotEmpty()) item(key = "failed") {
                GroupedSection(Modifier.padding(top = 20.dp), header = "没搜成的 ${now.failed.size} 个", footer = "哪里坏了，可以在“书源体检”里看。") {
                    now.failed.forEach { (name, why) -> row { InfoRow(name, subtitle = why) } }
                }
            }
        }
        val open = now?.books?.firstOrNull { it.key == openKey }
        var last by remember { mutableStateOf<FoundBook?>(null) }
        open?.let { last = it }
        GlassSheet(show = open != null, title = null, onDismissRequest = { openKey = null }) {
            last?.let { found ->
                val hit = found.hits.firstOrNull { it.catalogId == chosen } ?: found.usual()
                val file = hit.book.files.first()
                BookDetail(
                    hit.book, vm, hit.site, shelfUrls, downloading, chapters,
                    web = WebActions(
                        online = file.url in online,
                        opening = opening == file.url,
                        onRead = { vm.online.start(file, hit.book.title) },
                        onStop = vm.catalogs::stopDownload,
                    ),
                    sources = { SourcePicker(found, hit) { chosen = it } },
                    onDownload = { vm.catalogs.download(it, hit.book.title) },
                )
            }
        }
        GlassSheet(show = picking, title = "搜哪些书源", onDismissRequest = { picking = false }) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 24.dp)) {
                GroupedSection(footer = if (sources.any { it.health?.broken == true }) "体检说读不了的，可以先不搜。" else null) {
                    sources.forEach { s ->
                        row { CheckRow(s.name, !s.skipped, subtitle = if (s.health?.broken == true) "读不了 · ${host(s.url)}" else host(s.url)) { vm.catalogs.skip(setOf(s.id), !s.skipped) } }
                    }
                }
            }
        }
    }
}

/** 哪几个书源有这本书；挑一个，下面的“开始读”“下载整本”就用它。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcePicker(found: FoundBook, now: FoundBook.Hit, onPick: (String) -> Unit) {
    val c = LocalGroupedColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(if (found.hits.size == 1) "来自 ${now.source}" else "${found.hits.size} 个书源有这本，用哪个：", color = c.secondary, fontSize = TypeScale.Caption)
        if (found.hits.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            found.hits.forEach { h -> PillButton(h.source, onClick = { onPick(h.catalogId) }, style = if (h === now) PillStyle.Filled else PillStyle.Plain) }
        }
    }
}
