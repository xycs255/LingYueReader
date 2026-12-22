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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.FoundBook
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.SourceScope
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 首页的搜索：边打字边找书架上的书，按下搜索就到导入的书源里一起搜。搜到一个显示一个，同一本合成一条，点开挑用哪个书源读。
 * 搜哪些书源（全部、一个分组、一个）和“只要书名、作者里有的”记着，下次还是这样。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookSearchScreen(vm: AppViewModel) {
    val model = vm.catalogs.searching
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val history by model.history.collectAsStateWithLifecycle()
    val within by model.within.collectAsStateWithLifecycle()
    val precise by model.precise.collectAsStateWithLifecycle()
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    val opening by vm.online.opening.collectAsStateWithLifecycle()
    // 记着的分组、书源没有了，就回到全部。
    val scope = within.takeIf { it == SourceScope.All || it.of(catalogs).isNotEmpty() } ?: SourceScope.All
    val using = remember(catalogs, scope) { scope.of(catalogs) }
    var query by rememberSaveable { mutableStateOf(state?.query.orEmpty()) }
    var picking by rememberSaveable { mutableStateOf(false) }
    var openKey by remember { mutableStateOf<String?>(null) }
    val shelfUrls = remember(shelf) { shelf.flatMapTo(HashSet()) { e -> e.sources.mapNotNull { it.uri } } }
    val broken = remember(catalogs) { catalogs.filter { it.health?.broken == true }.mapTo(HashSet()) { it.id } }
    val mine = remember(shelf, query) { vm.shelf.matching(shelf, query) }
    val shown = remember(state, precise) { state?.shown(precise).orEmpty() }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    val list = rememberLazyListState()
    // 换了词就从头看起：列表默认守着原来那一项，新冒出来的“书架上”会被顶栏盖住。
    fun type(word: String) {
        query = word
        list.requestScrollToItem(0)
    }
    fun go(word: String) {
        type(word)
        keyboard?.hide()
        if (using.isEmpty()) { if (word.isNotBlank()) vm.openShelfSearch(word) } else model.start(word, using)
    }

    SubPageScaffold(
        title = "搜索",
        onBack = { vm.back() },
        snackbar = rememberAppMessages(vm),
        barBottom = {
            Column(Modifier.padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 4.dp)) {
                GroupedTextField(
                    value = query,
                    onValueChange = {
                        type(it)
                        if (it.isEmpty()) model.clear()
                    },
                    label = "书名或作者",
                    useLabelAsPlaceholder = true,
                    singleLine = true,
                    leadingIcon = { Icon(LingYueIcons.Search, contentDescription = null, tint = LocalGroupedColors.current.secondary, modifier = Modifier.padding(start = 12.dp, end = 4.dp)) },
                    trailingIcon = { if (query.isNotEmpty()) BarIconButton(LingYueIcons.Close, "清空", { type(""); model.clear() }, tint = LocalGroupedColors.current.secondary) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { go(query) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (catalogs.any { it.kind == CatalogKind.WEB && it.canSearch }) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownChip(scope.label(catalogs), onClick = { picking = true }, description = "搜哪些书源：${scope.label(catalogs)}")
                    PaperChip("精准", precise) { model.precise(!precise) }
                }
            }
        },
    ) { padding ->
        val c = LocalGroupedColors.current
        val now = state
        val atEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 4 } == true } }
        // 滚到底了，还有下一页的书源接着取。
        LaunchedEffect(atEnd, now?.running, now?.page) { if (atEnd && now != null && now.books.isNotEmpty()) model.more() }
        LazyColumn(
            Modifier.fillMaxSize().imePadding().overScrollVertical(),
            state = list,
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            if (query.isBlank()) {
                if (history.isNotEmpty()) item(key = "history") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("搜过的", color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f))
                            PillButton("清空", onClick = { model.forget() })
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { history.forEach { w -> PaperChip(w, false, onLongClick = { model.forget(w) }) { go(w) } } }
                    }
                }
            } else {
                if (mine.isNotEmpty()) item(key = "mine") {
                    GroupedSection(header = "书架上") {
                        mine.take(5).forEach { e -> row { NavRow(e.title, subtitle = e.author) { vm.open(Screen.Reader(e.id)) } } }
                    }
                }
                if (shelf.isNotEmpty()) item(key = "text") {
                    GroupedSection { row { NavRow("在书架上各本书的正文里找“${query.trim()}”") { vm.openShelfSearch(query) } } }
                }
            }
            if (using.isEmpty()) item(key = "none") {
                val none = catalogs.none { it.kind == CatalogKind.WEB }
                EmptyState(
                    LingYueIcons.Store,
                    if (none) "导入书源，就能在这里搜网上的书" else "没有启用能搜索的书源",
                    if (none) "灵阅认“阅读”3.0 格式的书源：贴一个链接、选文件或扫二维码都行。" else "到“书源”里启用几个。",
                    action = if (none) "导入书源" to { vm.open(Screen.SourceImport) } else "去看书源" to { vm.open(Screen.Catalogs) },
                )
            } else if (now != null && query.isNotBlank()) {
                item(key = "status") {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                now.running && now.page > 1 -> "正在取第 ${now.page} 页"
                                now.running -> "搜了 ${now.done} / ${now.total} 个书源，找到 ${shown.size} 本"
                                now.stopped -> "停下了，找到 ${shown.size} 本"
                                else -> "找到 ${shown.size} 本" + if (precise && shown.size < now.books.size) "，另有 ${now.books.size - shown.size} 本不太像的没列" else ""
                            },
                            color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f),
                        )
                        if (now.running) PillButton("停止", onClick = model::stop)
                    }
                }
                if (shown.isEmpty() && !now.running) item(key = "empty") { EmptyState(LingYueIcons.Book, "没有搜到“${now.query}”", if (now.books.isEmpty()) "换个说法，或少打几个字试试。" else "关掉“精准”，看看不太像的。") }
                items(shown, key = { "book:" + it.key }) { found ->
                    val hit = found.usual(shelfUrls, broken)
                    val file = hit.book.files.first()
                    BookRow(
                        hit.book, vm, hit.site,
                        inShelf = file.url in shelfUrls,
                        downloading = false,
                        onOpen = { openKey = found.key },
                        onDownload = {},
                        onRead = { vm.online.start(file, hit.book.title) },
                        opening = opening == file.url,
                        modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()),
                        meta = listOfNotNull(if (found.hits.size == 1) hit.source else "${found.hits.size} 个书源", hit.book.latest).joinToString(" · "),
                    )
                }
                if (now.running && now.page > 1) item(key = "more") { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Spinner() } }
                if (!now.running && now.failed.isNotEmpty()) item(key = "failed") { FailedSources(vm, now.failed.distinctBy { it.first }, catalogs) }
            }
        }
        val open = now?.books?.firstOrNull { it.key == openKey }
        FoundBookSheet(vm, open, shelfUrls, broken) { openKey = null }
        GlassSheet(show = picking, title = "搜哪些书源", onDismissRequest = { picking = false }) {
            ScopePicker(vm, catalogs, scope) {
                model.within(it)
                picking = false
                if (now != null && query.isNotBlank()) model.start(query, it.of(catalogs))
            }
        }
    }
}

private fun SourceScope.label(catalogs: List<Catalog>): String = when (this) {
    SourceScope.All -> "全部书源"
    is SourceScope.Group -> name
    is SourceScope.One -> catalogs.firstOrNull { it.id == id }?.name ?: "全部书源"
}

/** 用哪个书源的：已经在书架上的，没有就头一个（体检说读不了的往后放）。 */
private fun FoundBook.usual(shelf: Set<String>, broken: Set<String>): FoundBook.Hit =
    hits.firstOrNull { it.book.files.first().url in shelf } ?: hits.firstOrNull { it.catalogId !in broken } ?: hits.first()

/** 没搜成的书源：写明原因，点了去看是怎么回事。先收着。 */
@Composable
private fun FailedSources(vm: AppViewModel, failed: List<Pair<String, String>>, catalogs: List<Catalog>) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val names = remember(catalogs) { catalogs.associate { it.id to it.name } }
    GroupedSection(Modifier.padding(top = 20.dp)) {
        row { ExpandRow("没搜成的书源", expanded, "${failed.size} 个") { expanded = !expanded } }
        if (expanded) failed.take(100).forEach { (id, why) -> names[id]?.let { row { NavRow(it, subtitle = why) { vm.open(Screen.CatalogEdit(id)) } } } }
    }
}

/** 全部、按分组，或只搜一个。 */
@Composable
private fun ScopePicker(vm: AppViewModel, catalogs: List<Catalog>, now: SourceScope, onPick: (SourceScope) -> Unit) {
    var filter by remember { mutableStateOf("") }
    val can = remember(catalogs) { catalogs.filter { it.kind == CatalogKind.WEB && it.canSearch } }
    val groups = remember(can) { vm.catalogs.groupsOf(can.filterNot { it.skipped }) }
    val some = remember(can, filter) { can.filter { it.name.contains(filter.trim(), true) } }
    LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
        item {
            GroupedSection {
                row { CheckRow("全部书源", now == SourceScope.All, subtitle = "启用的 ${SourceScope.All.of(catalogs).size} 个") { onPick(SourceScope.All) } }
                groups.forEach { g -> SourceScope.Group(g).let { s -> row { CheckRow(g, now == s, subtitle = "${s.of(catalogs).size} 个") { onPick(s) } } } }
            }
        }
        item {
            SectionHeader("只搜一个")
            SearchField(filter, "找书源", busy = false, onChange = { filter = it }) {}
        }
        items(some, key = { it.id }) { s -> SourceCard { CheckRow(s.name, (now as? SourceScope.One)?.id == s.id, subtitle = host(s.url)) { onPick(SourceScope.One(s.id)) } } }
    }
}

/** 一本书的详情；几个书源都有时挑用哪个。[found] 为空时收起。面板开着时又有书源搜到同一本，也列出来。 */
@Composable
internal fun FoundBookSheet(vm: AppViewModel, found: FoundBook?, shelfUrls: Set<String>, broken: Set<String>, onDismiss: () -> Unit) {
    val downloading by vm.catalogs.downloading.collectAsStateWithLifecycle()
    val chapters by vm.catalogs.chapters.collectAsStateWithLifecycle()
    val online by vm.online.books.collectAsStateWithLifecycle()
    val opening by vm.online.opening.collectAsStateWithLifecycle()
    var last by remember { mutableStateOf<FoundBook?>(null) }
    found?.let { last = it }
    var chosen by remember(last?.key) { mutableStateOf<String?>(null) }
    GlassSheet(show = found != null, title = null, onDismissRequest = onDismiss) {
        last?.let { f ->
            val hit = f.hits.firstOrNull { it.catalogId == chosen } ?: f.usual(shelfUrls, broken)
            val file = hit.book.files.first()
            BookDetail(
                hit.book, vm, hit.site, shelfUrls, downloading, chapters,
                web = WebActions(online = file.url in online, opening = opening == file.url, onRead = { vm.online.start(file, hit.book.title) }, onStop = vm.catalogs::stopDownload),
                sources = { SourcePicker(f, hit) { chosen = it } },
                onDownload = { vm.catalogs.download(it, hit.book.title) },
            )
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
