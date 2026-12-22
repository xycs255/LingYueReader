package com.xycs.lingyuereader.ui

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.FoundBook
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.SourceSearch
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.web.WebCategory
import com.xycs.lingyuereader.ui.glass.GlassSheet
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 书城：读者导入的书源自己列出的分类和书。顶上换书源、换分类，下面是书，滚到底接着取；点书看简介、开始读。
 * 灵阅不挑、不排、不推荐：书源写了什么就是什么。
 */
@Composable
fun BookstoreScreen(vm: AppViewModel) {
    val model = vm.catalogs.bookstore
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    val opening by vm.online.opening.collectAsStateWithLifecycle()
    val sources = remember(catalogs) { model.sources(catalogs) }
    val source = catalogs.firstOrNull { it.id == state?.sourceId }
    val shelfUrls = remember(shelf) { shelf.flatMapTo(HashSet()) { e -> e.sources.mapNotNull { it.uri } } }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var sorting by rememberSaveable { mutableStateOf(false) }
    var open by remember { mutableStateOf<RemoteItem.Book?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(sources.isEmpty()) { model.enter() }

    SubPageScaffold(
        title = "书城",
        onBack = { vm.back() },
        actions = { if (state != null) BarTextAction("刷新", onClick = model::refresh, enabled = state?.loading == false) },
        snackbar = rememberAppMessages(vm),
        barBottom = {
            val now = state
            if (now != null && source != null) Column(Modifier.padding(bottom = 4.dp)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    DropdownChip(source.name, onClick = { choosing = true }, description = "换书源，现在是${source.name}", modifier = Modifier.weight(1f, fill = false))
                    Box(Modifier.weight(1f))
                    if (now.categories.size > 6) PillButton("全部分类", onClick = { sorting = true })
                }
                val kinds = now.categories.filter { it.url.isNotEmpty() }
                if (kinds.size > 1) key(now.sourceId) {
                    val row = rememberLazyListState(kinds.indexOf(now.at).coerceAtLeast(0))
                    LaunchedEffect(now.at) { kinds.indexOf(now.at).takeIf { it >= 0 }?.let { row.animateScrollToItem(maxOf(0, it - 1)) } }
                    LazyRow(state = row, contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(kinds) { k -> PaperChip(k.title, k == now.at) { model.pick(k) } }
                    }
                }
            }
        },
    ) { padding ->
        val c = LocalGroupedColors.current
        val now = state
        val top = Modifier.padding(top = padding.calculateTopPadding())
        when {
            now == null || source == null -> {
                val none = catalogs.none { it.kind == CatalogKind.WEB }
                EmptyState(
                    LingYueIcons.Store,
                    if (none) "书城里还没有书" else "没有启用带分类的书源",
                    if (none) "导入书源以后，书源自己列出的分类和书会显示在这里。" else "有的书源只能搜索，没有分类；到“书源”里看看。",
                    top, action = if (none) "导入书源" to { vm.open(Screen.SourceImport) } else "去看书源" to { vm.open(Screen.Catalogs) },
                )
            }
            now.books.isEmpty() && now.loading -> LoadingState("正在打开……", top)
            now.books.isEmpty() && now.error != null -> EmptyState(LingYueIcons.Info, "没有取到", now.error, top,
                action = now.verify?.let { page -> "去网站上验证" to { scope.launch { if (vm.catalogs.verify(now.sourceId, page)) model.retry() }; Unit } } ?: ("重试" to model::retry),
            )
            now.books.isEmpty() -> EmptyState(LingYueIcons.Book, "这个分类里没有书", "换个分类，或换个书源看看。", top)
            else -> key(now.sourceId, now.at) {
                val list = rememberLazyListState()
                val atEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 4 } == true } }
                LaunchedEffect(atEnd, now.page) { if (atEnd) model.more() }
                LazyColumn(
                    Modifier.fillMaxSize().overScrollVertical(),
                    state = list,
                    contentPadding = PaddingValues(top = padding.calculateTopPadding() + 4.dp, bottom = padding.calculateBottomPadding() + 32.dp),
                    overscrollEffect = null,
                ) {
                    items(now.books, key = { it.key }) { book ->
                        val file = book.files.first()
                        BookRow(
                            book, vm, source.url,
                            inShelf = file.url in shelfUrls,
                            downloading = false,
                            onOpen = { open = book },
                            onDownload = {},
                            onRead = { vm.online.start(file, book.title) },
                            opening = opening == file.url,
                            meta = listOfNotNull(book.kind, book.latest).joinToString(" · "),
                        )
                    }
                    if (now.more || now.error != null) item(key = "more") {
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            if (now.error != null) PillButton("没取成，再试一次", onClick = model::retry) else Spinner()
                        }
                    }
                }
            }
        }
        FoundBookSheet(vm, open?.let { b -> source?.let { FoundBook(SourceSearch.keyOf(b.title, b.author), listOf(FoundBook.Hit(it.id, it.name, it.url, b))) } }, shelfUrls, emptySet()) { open = null }
        GlassSheet(show = choosing, title = "换书源", onDismissRequest = { choosing = false }) {
            SourceChooser(vm, sources, now?.sourceId) {
                choosing = false
                model.open(it)
            }
        }
        GlassSheet(show = sorting, title = "全部分类", onDismissRequest = { sorting = false }) {
            if (now != null) CategoryGrid(now.categories, now.at) {
                sorting = false
                model.pick(it)
            }
        }
    }
}

/** 挑一个书源；多了可以按名字找、按分组看。 */
@Composable
private fun SourceChooser(vm: AppViewModel, sources: List<Catalog>, now: String?, onPick: (String) -> Unit) {
    var filter by remember { mutableStateOf("") }
    var group by remember { mutableStateOf<String?>(null) }
    val groups = remember(sources) { vm.catalogs.groupsOf(sources) }
    val shown = remember(sources, filter, group) { sources.filter { (group == null || group in it.groups) && it.name.contains(filter.trim(), true) } }
    Column {
        if (sources.size > 8) SearchField(filter, "找书源", busy = false, onChange = { filter = it }) {}
        if (groups.isNotEmpty()) LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { PaperChip("全部", group == null) { group = null } }
            items(groups) { g -> PaperChip(g, group == g) { group = g } }
        }
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
            items(shown, key = { it.id }) { s -> SourceCard { CheckRow(s.name, s.id == now, subtitle = host(s.url)) { onPick(s.id) } } }
        }
    }
}

/** 全部分类，按书源写的小标题分开。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryGrid(all: List<WebCategory>, now: WebCategory?, onPick: (WebCategory) -> Unit) {
    val c = LocalGroupedColors.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp)) {
        var part = ArrayList<WebCategory>()
        val parts = ArrayList<Pair<String?, List<WebCategory>>>().apply {
            add(null to part)
            all.forEach { if (it.url.isEmpty()) { part = ArrayList(); add(it.title to part) } else part.add(it) }
        }
        parts.filter { it.second.isNotEmpty() }.forEach { (title, some) ->
            if (title != null) Text(title, color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(top = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { some.forEach { k -> PaperChip(k.title, k == now) { onPick(k) } } }
        }
    }
}
