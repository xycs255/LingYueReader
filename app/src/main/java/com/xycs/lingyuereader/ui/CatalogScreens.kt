package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogPresets
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import com.xycs.lingyuereader.remote.sameCatalogOrigin
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import com.xycs.lingyuereader.ui.glass.GlassSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

private fun CatalogKind.icon() = when (this) {
    CatalogKind.OPDS -> LingYueIcons.Book
    CatalogKind.WEBDAV -> LingYueIcons.Folder
    CatalogKind.WEB -> LingYueIcons.ListView
}

/** 行首图标色：书目蓝、文件夹绿、网页书源灰，都从分类色来（以前 OPDS 写死 iOS 橙）。 */
@Composable
private fun CatalogKind.color() = when (this) {
    CatalogKind.OPDS -> RowIconColors.Catalog
    CatalogKind.WEBDAV -> RowIconColors.Folder
    CatalogKind.WEB -> RowIconColors.Link
}

/**
 * 书源列表：每个书源一行，点进去浏览；右上角“+”添加。只连读者自己添加的地址。
 */
@Composable
fun CatalogsScreen(vm: AppViewModel) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    SubPageScaffold(
        title = "书源",
        onBack = { vm.back() },
        actions = {
            IconButton(onClick = { vm.open(Screen.CatalogEdit(null)) }, modifier = Modifier.padding(end = 12.dp)) {
                Icon(LingYueIcons.Add, contentDescription = "添加书源")
            }
        },
    ) { padding ->
        val c = LocalGroupedColors.current
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                if (catalogs.isEmpty()) {
                    EmptyState(
                        LingYueIcons.Folder,
                        "还没有书源",
                        "添加 OPDS 书目（Calibre-web、Komga、Kavita 等书库）、WebDAV 文件夹（NAS、Nextcloud、坚果云等），或导入“阅读”格式的书源，在灵阅里浏览、下载书。",
                        action = "添加书源" to { vm.open(Screen.CatalogEdit(null)) },
                    )
                } else {
                    // 网页书源多了才用得上：一起搜、看哪些坏了、下载多快。
                    if (catalogs.any { it.kind == CatalogKind.WEB }) WebSourceTools(vm, catalogs)
                    GroupedSection(
                        footer = "点书源浏览，点“编辑”改地址和账号。来自书源的书，在书籍详情里可以检查更新。",
                    ) {
                        catalogs.forEach { cat ->
                            iconRow {
                                CatalogRow(cat, onEdit = { vm.open(Screen.CatalogEdit(cat.id)) }) { vm.open(Screen.CatalogBrowse(cat.id)) }
                            }
                        }
                    }
                }
                if (catalogs.any { it.kind == CatalogKind.WEB }) WebSourcePace(vm)
                if (catalogs.none { it.url.trim() == CatalogPresets.GUTENBERG.url }) {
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

/** 一个书源：图标、名字、地址（照 [NavRow]）；箭头前一个“编辑”。 */
@Composable
private fun CatalogRow(cat: Catalog, onEdit: () -> Unit, onOpen: () -> Unit) {
    val c = LocalGroupedColors.current
    NavRow(
        cat.name,
        icon = cat.kind.icon(),
        iconBackground = cat.kind.color(),
        subtitle = (when { cat.health?.broken == true -> "读不了"; cat.health?.trouble?.isNotEmpty() == true -> "有一处不行"; else -> cat.kind.short }) + " · ${cat.url.trim().removePrefix("https://").removePrefix("http://")}",
        subtitleMaxLines = 1,
        trailing = {
            Text(
                "编辑",
                color = c.tint,
                fontSize = TypeScale.Body,
                modifier = Modifier.clip(RoundedCornerShape(Radius.Medium)).clickable(role = Role.Button, onClick = onEdit).padding(horizontal = 8.dp, vertical = 12.dp),
            )
        },
        onClick = onOpen,
    )
}

/** 添加或编辑书源：类型、名称、地址、账号；可以先测试连接再保存。 */
@Composable
fun CatalogEditScreen(vm: AppViewModel, catalogId: String?) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val existing = remember(catalogId) { catalogs.firstOrNull { it.id == catalogId } }
    val saved = catalogs.firstOrNull { it.id == catalogId }
    // 没保存的输入旋转屏幕后还在。
    var kind by rememberSaveable { mutableStateOf(existing?.kind ?: CatalogKind.OPDS) }
    var name by rememberSaveable { mutableStateOf(existing?.name.orEmpty()) }
    var url by rememberSaveable { mutableStateOf(existing?.url.orEmpty()) }
    var username by rememberSaveable { mutableStateOf(existing?.username.orEmpty()) }
    var password by rememberSaveable { mutableStateOf(existing?.password.orEmpty()) }
    var showPassword by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf<Job?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val newId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    // 登录状态、体检结果这些照存着的来：登录页回来以后已经变了，不能用一进来时的。
    val draft = (saved ?: existing ?: Catalog(id = newId, kind = kind, name = "", url = "")).copy(
        kind = kind,
        name = name.trim().ifEmpty { url.trim().removePrefix("https://").removePrefix("http://").substringBefore('/') },
        url = url.trim(),
        username = username.trim(),
        password = password,
    )
    val importing = kind == CatalogKind.WEB && existing == null
    val webImport by vm.catalogs.webImport.collectAsStateWithLifecycle()
    val webAgreed by vm.catalogs.webAgreed.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    val valid = Regex("^https?://[^/\\s]+.*", RegexOption.IGNORE_CASE).matches(draft.url)

    SubPageScaffold(
        title = if (existing == null) "添加书源" else "编辑书源",
        onBack = { vm.back() },
        actions = {
            if (importing) BarTextAction("添加", onClick = { if (vm.catalogs.addWeb()) vm.back() }, enabled = webAgreed && webImport?.picked?.isNotEmpty() == true)
            else BarTextAction("保存", onClick = {
                vm.catalogs.save(draft)
                vm.back()
            }, enabled = valid)
        },
        snackbar = snackbar,
    ) { padding ->
        val c = LocalGroupedColors.current
        val kindRow = @Composable { SegmentedRow(CatalogKind.entries.map { it to it.short }, kind) { kind = it; result = null } }
        if (importing) {
            WebSourceImport(vm, padding, kindRow)
            return@SubPageScaffold
        }
        val mono = androidx.compose.ui.text.TextStyle(color = c.label, fontSize = TypeScale.Body, fontFamily = FontFamily.Monospace)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        ) {
            if (kind == CatalogKind.WEB) {
                // 已经添加的网页书源：只改名字；规则要换就再导入一次，同一个网站的会换成新的。
                GroupedSection(header = "阅读书源", footer = "要换规则，重新导入同一个书源就行。") {
                    row { GroupedTextField(value = name, onValueChange = { name = it }, label = "名称", singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) }
                    row { InfoRow("网站", subtitle = draft.url) }
                }
                if (saved != null) GroupedSection(
                    header = "账号",
                    footer = "只给信得过的书源登录：规则是别人写的，会用你的账号去读这个网站。有的网站不许用程序读，账号可能被限制。\n" +
                        "在网站自己的网页上登录，灵阅不经手密码，只记住登录状态：留在这台手机上，不进备份，只发给这家网站。",
                ) {
                    if (saved.loginSite.isEmpty()) row { ActionRow("登录网站") { vm.open(Screen.CatalogLogin(saved.id)) } }
                    else {
                        row { InfoRow("已登录", subtitle = saved.loginSite) }
                        row { ActionRow("重新登录") { vm.open(Screen.CatalogLogin(saved.id)) } }
                        row { ActionRow("退出登录", destructive = true) { vm.catalogs.logout(saved.id) } }
                    }
                }
            } else GroupedSection(header = "类型") { row { kindRow() } }
            if (kind != CatalogKind.WEB) GroupedSection(
                header = "地址",
                footer = if (draft.insecure) "这是 http:// 地址，用户名和密码会明文传输，只建议在自己家的局域网里用。" else CatalogPresets.hint(kind),
            ) {
                row {
                    GroupedTextField(value = name, onValueChange = { name = it }, label = "名称（可不填）", singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
                }
                row {
                    GroupedTextField(
                        value = url,
                        onValueChange = { url = it; result = null },
                        label = if (kind == CatalogKind.OPDS) "OPDS 地址" else "WebDAV 地址",
                        singleLine = true,
                        textStyle = mono,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (kind != CatalogKind.WEB) GroupedSection(header = "账号", footer = "不需要登录的书目留空。密码只存在这台手机上，不进备份。") {
                row {
                    GroupedTextField(value = username, onValueChange = { username = it; result = null }, label = "用户名", singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
                }
                row {
                    GroupedTextField(
                        value = password,
                        onValueChange = { password = it; result = null },
                        label = "密码",
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                        trailingIcon = {
                            if (password.isNotEmpty()) {
                                Text(
                                    if (showPassword) "隐藏" else "显示",
                                    color = c.tint,
                                    fontSize = TypeScale.Body,
                                    modifier = Modifier.padding(end = 4.dp).clip(RoundedCornerShape(Radius.Small)).clickable { showPassword = !showPassword }.padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (kind == CatalogKind.WEB && saved != null) SourceCheckSection(vm, saved)
            else GroupedSection(footer = result) {
                row {
                    // 地址还不对时照样是强调色的按钮（淡一些），下面说为什么点不了；保存键同理，见下面的说明。
                    ActionRow(
                        if (testing != null) "正在连接……" else "测试连接",
                        enabled = valid && testing == null,
                        disabledHint = if (!valid) "先填好以 http:// 或 https:// 开头的地址" else null,
                    ) {
                        result = null
                        testing = scope.launch {
                            result = try {
                                vm.catalogs.test(draft)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                "连接失败：${e.message ?: e.javaClass.simpleName}"
                            } finally {
                                testing = null
                            }
                        }
                    }
                }
            }
            if (existing != null) {
                GroupedSection {
                    row { ActionRow("删除书源", destructive = true) { confirmDelete = true } }
                }
            }
        }
        if (confirmDelete && existing != null) {
            GlassDialog(show = true, title = "删除书源", summary = "删除“${existing.name}”？已经下载到书架的书不受影响。", onDismissRequest = { confirmDelete = false }) {
                DialogButtons(
                    onDismiss = { confirmDelete = false },
                    onConfirm = {
                        confirmDelete = false
                        vm.catalogs.remove(existing.id)
                        vm.back()
                    },
                    confirmText = "删除",
                    destructive = true,
                )
            }
        }
    }
}

/**
 * 浏览书源的一页。OPDS：分类和书，能搜索的书目顶上有搜索框，滚到底加载下一页；
 * WebDAV：子文件夹和书，顶上的框筛选当前文件夹。点书看简介和可下载的格式。
 */
@Composable
fun CatalogBrowseScreen(vm: AppViewModel, screen: Screen.CatalogBrowse) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val catalog = catalogs.firstOrNull { it.id == screen.catalogId }
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    val downloading by vm.catalogs.downloading.collectAsStateWithLifecycle()
    val chapters by vm.catalogs.chapters.collectAsStateWithLifecycle()
    val online by vm.online.books.collectAsStateWithLifecycle()
    val opening by vm.online.opening.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    val url = screen.url.ifEmpty { catalog?.url?.trim().orEmpty() }
    var page by remember(url) { mutableStateOf(catalog?.let { vm.catalogs.cachedPage(it.id, url) }) }
    var error by remember(url) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<RemotePage?>(null) }
    var searching by remember { mutableStateOf(false) }
    // 翻页失败的原因：底部不再转圈，改成“点此重试”。
    var moreError by remember { mutableStateOf<String?>(null) }
    var moreRetry by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf<RemoteItem.Book?>(null) }
    val scope = rememberCoroutineScope()

    // 进页面时先用缓存；点“刷新”（reload 加一）时不用缓存，重新从书源取。
    LaunchedEffect(url, reload) {
        if (catalog == null || (page != null && reload == 0)) return@LaunchedEffect
        error = null
        refreshing = true
        val failed = try {
            page = vm.catalogs.page(catalog, url, fresh = reload > 0)
            moreError = null
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: "打不开"
        } finally {
            refreshing = false
        }
        // 已经显示着内容时刷新失败：留着原来的内容，提示一下。
        if (failed != null) {
            if (page != null) snackbar.showSnackbar("刷新失败：$failed") else error = failed
        }
    }

    SubPageScaffold(
        title = screen.title.ifEmpty { page?.title ?: catalog?.name ?: "书源" },
        onBack = { vm.back() },
        actions = { if (catalog != null) BarTextAction("刷新", onClick = { reload += 1 }, enabled = !refreshing) },
        snackbar = snackbar,
    ) { padding ->
        val c = LocalGroupedColors.current
        val current = page
        when {
            catalog == null -> EmptyState(LingYueIcons.Folder, "书源已删除", null, Modifier.padding(padding))
            current == null && error != null -> EmptyState(
                LingYueIcons.Info,
                "打不开这个${when (catalog.kind) { CatalogKind.OPDS -> "书目"; CatalogKind.WEBDAV -> "文件夹"; CatalogKind.WEB -> "书源" }}",
                error,
                Modifier.padding(top = padding.calculateTopPadding()),
                action = "重试" to { reload++ },
            )
            current == null -> LoadingState("正在打开……", Modifier.padding(top = padding.calculateTopPadding()))
            else -> {
                val dav = catalog.kind == CatalogKind.WEBDAV
                val canSearch = dav || current.searchTemplate != null || current.searchDescription != null
                val shown = results ?: current
                val items = if (dav && query.isNotBlank()) shown.items.filter { it.title.contains(query.trim(), ignoreCase = true) } else shown.items
                val listState = rememberLazyListState()
                // 滚到底加载 OPDS 的下一页。
                val atEnd by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= listState.layoutInfo.totalItemsCount - 3 } == true } }
                // 同一组参数只取一次。不另记“正在取”：这一段离开组合再回来时（比如换页动画），
                // 旧的那次被取消，“正在取”却留着，新的一次就不再取，底部一直转圈。
                LaunchedEffect(atEnd, shown.next, moreRetry) {
                    if (!atEnd || shown.next == null || moreError != null || results != null) return@LaunchedEffect
                    try {
                        val more = vm.catalogs.more(catalog, url, current)
                        // 这期间点了刷新：不拿旧的一页接在新内容上。
                        if (page === current) page = more
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        moreError = e.message ?: "打不开"
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize().overScrollVertical(),
                    state = listState,
                    contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
                    overscrollEffect = null,
                ) {
                    if (canSearch) {
                        item {
                            SearchField(
                                query = query,
                                hint = if (dav) "筛选这个文件夹" else if (catalog.kind == CatalogKind.WEB) "搜书名或作者" else "搜索书目",
                                busy = searching,
                                onChange = {
                                    query = it
                                    if (it.isBlank()) results = null
                                },
                                onSubmit = {
                                    if (!dav && query.isNotBlank()) {
                                        searching = true
                                        scope.launch {
                                            try {
                                                results = vm.catalogs.search(catalog, current, query)
                                            } catch (e: CancellationException) {
                                                throw e
                                            } catch (e: Exception) {
                                                snackbar.showSnackbar("搜索失败：${e.message}")
                                            } finally {
                                                searching = false
                                            }
                                        }
                                    }
                                },
                            )
                        }
                    }
                    if (items.isEmpty()) {
                        item {
                            EmptyState(
                                if (dav) LingYueIcons.Folder else LingYueIcons.Book,
                                when {
                                    results != null -> "没有搜到“${query.trim()}”"
                                    dav && query.isNotBlank() -> "这个文件夹里没有“${query.trim()}”"
                                    dav -> "这个文件夹里没有灵阅能读的书"
                                    catalog.kind == CatalogKind.WEB && canSearch -> "搜书名或作者"
                                    else -> "这里还没有内容"
                                },
                                if (catalog.kind == CatalogKind.WEB && canSearch && results == null) "这个书源没有分类，在上面搜。"
                                else if (dav && query.isBlank()) "灵阅能读 TXT、EPUB、MOBI / AZW3、FB2、PDF、CBZ 和 Markdown。" else null,
                            )
                        }
                    }
                    // 书源返回的条目可能重复（同一个链接出现两次、翻页时目录有变动）：重复的 key 会让列表崩溃，只留第一条。
                    items(items.distinctBy { it.key }, key = { it.key }) { item ->
                        // 筛选、搜索、翻页加载时其余条目滑到新位置，新的淡入、去掉的淡出。
                        val motion = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())
                        when (item) {
                            is RemoteItem.Folder -> FolderRow(item, dav, motion) {
                                vm.open(Screen.CatalogBrowse(catalog.id, item.url, item.title))
                            }
                            is RemoteItem.Book -> {
                                val file = item.files.first()
                                BookRow(
                                    item,
                                    vm,
                                    catalog.url,
                                    inShelf = item.files.any { f -> shelf.any { e -> e.sources.any { it.uri == f.url } } },
                                    downloading = item.files.any { it.url == downloading },
                                    onOpen = { detail = item },
                                    onDownload = { vm.catalogs.download(file, item.title.takeIf { !dav }) },
                                    // 网页书源的书不用先下载：点了就读。
                                    onRead = { vm.online.start(file, item.title) }.takeIf { catalog.kind == CatalogKind.WEB },
                                    opening = opening == file.url,
                                    modifier = motion,
                                )
                            }
                        }
                    }
                    if (shown.next != null && results == null) {
                        item {
                            if (moreError != null) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            moreError = null
                                            moreRetry++
                                        }
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("加载失败，点此重试", color = c.tint, fontSize = TypeScale.Body)
                                }
                            } else {
                                Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { Spinner(size = 20.dp) }
                            }
                        }
                    }
                }
            }
        }
        // 书的详情：封面、作者、简介、各个格式的下载按钮。
        var last by remember { mutableStateOf<RemoteItem.Book?>(null) }
        detail?.let { last = it }
        GlassSheet(show = detail != null, title = null, onDismissRequest = { detail = null }) {
            last?.let { book ->
                BookDetail(
                    book,
                    vm,
                    catalog?.url.orEmpty(),
                    shelfUrls = shelf.flatMap { e -> e.sources.mapNotNull { it.uri } }.toSet(),
                    downloading = downloading,
                    chapters = chapters,
                    web = WebActions(
                        online = book.files.first().url in online,
                        opening = opening == book.files.first().url,
                        onRead = { vm.online.start(book.files.first(), book.title) },
                        onStop = vm.catalogs::stopDownload,
                    ).takeIf { catalog?.kind == CatalogKind.WEB },
                    onDownload = { f -> vm.catalogs.download(f, book.title.takeIf { catalog?.kind != CatalogKind.WEBDAV }) },
                )
            }
        }
    }
}

@Composable
internal fun SearchField(query: String, hint: String, busy: Boolean, onChange: (String) -> Unit, onSubmit: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).background(c.cell).padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LingYueIcons.Search, contentDescription = null, tint = c.secondary, modifier = Modifier.size(18.dp))
        GroupedTextField(
            value = query,
            onValueChange = onChange,
            label = hint,
            useLabelAsPlaceholder = true,
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            modifier = Modifier.weight(1f),
        )
        if (busy) Spinner()
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun FolderRow(item: RemoteItem.Folder, dav: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        modifier
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Medium))
            .background(c.cell)
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (dav) LingYueIcons.Folder else LingYueIcons.ListView, contentDescription = null, tint = c.tint, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(item.title, color = c.label, fontSize = TypeScale.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
            item.subtitle?.let { Text(it, color = c.secondary, fontSize = TypeScale.Caption, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(16.dp))
    }
}

/** 一本书：封面、书名、作者、简介或大小；右边下载钮。 */
@Composable
internal fun BookRow(
    item: RemoteItem.Book,
    vm: AppViewModel,
    catalogUrl: String,
    inShelf: Boolean,
    downloading: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    /** 网页书源的书：直接读。别的书源的书为空，只能下载。 */
    onRead: (() -> Unit)?,
    /** 正在取它的目录。 */
    opening: Boolean,
    modifier: Modifier = Modifier,
    /** 第三行小字。 */
    meta: String = details(item),
) {
    val c = LocalGroupedColors.current
    Row(
        modifier
            .padding(horizontal = 12.dp, vertical = 2.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Medium))
            .background(c.cell)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item, vm, catalogUrl, Modifier.width(48.dp))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(item.title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            item.author?.let { Text(it, color = c.secondary, fontSize = TypeScale.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (meta.isNotEmpty()) Text(meta, color = c.tertiary, fontSize = TypeScale.Footnote, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        when {
            onRead == null -> DownloadPill(inShelf, downloading, onClick = onDownload)
            opening -> Box(Modifier.widthIn(min = 72.dp).heightIn(min = 48.dp), contentAlignment = Alignment.Center) { Spinner(size = 18.dp) }
            else -> PillButton(if (inShelf) "接着读" else "开始读", onClick = onRead, style = PillStyle.Tinted)
        }
    }
}

/** 格式、大小、修改时间。 */
private fun details(item: RemoteItem.Book): String = listOfNotNull(
    item.files.joinToString(" / ") { it.label },
    item.size?.let(::sizeLabel),
    item.modified?.let { java.text.SimpleDateFormat("yyyy-M-d", java.util.Locale.CHINA).format(java.util.Date(it)) },
).joinToString(" · ")

private fun sizeLabel(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024f / 1024f)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

private enum class DownloadStage { READY, BUSY, SHELVED }

/**
 * 下载箭头落成等待环、再变成勾；状态靠图形变化读懂，读屏仍能获得完整说明。
 * 外形同 [PillButton] 的淡色胶囊：看着 36dp 高、两头全圆，能点的范围 48dp，按下缩到 0.95 倍；已入书架时换成灰底。
 */
@Composable
internal fun DownloadPill(inShelf: Boolean, downloading: Boolean, label: String = "下载", onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val stage = when {
        inShelf -> DownloadStage.SHELVED
        downloading -> DownloadStage.BUSY
        else -> DownloadStage.READY
    }
    val source = remember { MutableInteractionSource() }
    val background by animateColorAsState(
        if (stage == DownloadStage.SHELVED) c.fill else c.tint.copy(alpha = 0.12f),
        Motion.color(), label = "downloadBackground",
    )
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = source, indication = null, enabled = stage == DownloadStage.READY, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                contentDescription = when (stage) {
                    DownloadStage.READY -> label
                    DownloadStage.BUSY -> "正在下载"
                    DownloadStage.SHELVED -> "已在书架"
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .pressScale(source, 0.95f)
                .widthIn(min = 96.dp)
                .heightIn(min = 36.dp)
                .clip(CircleShape)
                .background(background),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(stage, transitionSpec = {
                if (Effects.noMotion) (EnterTransition.None togetherWith ExitTransition.None).using(null)
                else (fadeIn(Motion.standard(Motion.SHORT)) + slideInVertically(
                    animationSpec = Motion.standard(Motion.SHORT), initialOffsetY = { -it / 3 },
                )) togetherWith fadeOut(Motion.exit(Motion.SHORT))
            }, label = "downloadStage") { shown ->
                val tint = if (shown == DownloadStage.SHELVED) c.secondary else c.tint
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    when (shown) {
                        DownloadStage.READY -> Icon(LingYueIcons.Download, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                        // 减少动效时不放转圈，用不动的钟表图标。
                        DownloadStage.BUSY -> if (Effects.noMotion) {
                            Icon(LingYueIcons.Timer, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                        } else Spinner(size = 18.dp, color = tint)
                        DownloadStage.SHELVED -> Icon(LingYueIcons.Check, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    }
                    Text(
                        when (shown) {
                            DownloadStage.READY -> label
                            DownloadStage.BUSY -> "下载中"
                            DownloadStage.SHELVED -> "已入书架"
                        },
                        color = tint, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/** 封面：有缩略图地址就取，没有或取不到用生成的书皮。 */
@Composable
private fun Cover(item: RemoteItem.Book, vm: AppViewModel, catalogUrl: String, modifier: Modifier) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, item.cover, catalogUrl) {
        value = item.cover?.takeIf { sameCatalogOrigin(catalogUrl, it) }?.let { vm.catalogs.cover(it) }
    }
    Box(modifier) {
        val bitmap = image
        if (bitmap != null) {
            Image(
                bitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // 书的封面图照实物书的圆角，比界面的圆角档小。
                modifier = Modifier.fillMaxWidth().height((48 / 0.7f).dp).clip(RoundedCornerShape(4.dp)),
            )
        } else {
            BookCover(item.title, item.author.orEmpty(), compact = true)
        }
    }
}

/** 网页书源的一本书能做什么：[online] 在书架上边看边取；[opening] 正在取目录。 */
internal class WebActions(val online: Boolean, val opening: Boolean, val onRead: () -> Unit, val onStop: () -> Unit)

/** 网页书源的书：主要的是直接读，整本下载是另一件事，两样可以一起。 */
@Composable
private fun WebBookActions(web: WebActions, inShelf: Boolean, downloading: Boolean, chapters: Pair<Int, Int>?, onDownload: () -> Unit) {
    val c = LocalGroupedColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(contentAlignment = Alignment.CenterStart) {
            PrimaryButton(if (web.opening) "正在取目录" else if (inShelf) "接着读" else "开始读", onClick = web.onRead, enabled = !web.opening)
            if (web.opening) Spinner(Modifier.padding(start = 16.dp))
        }
        when {
            downloading -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("停止下载", onClick = web.onStop, style = PillStyle.Tinted)
                Spinner()
                Text(chapters?.let { (done, all) -> "已取 $done / $all 章" } ?: "正在取目录", color = c.secondary, fontSize = TypeScale.Caption)
            }
            !inShelf || web.online -> PillButton("下载整本", onClick = onDownload, style = PillStyle.Tinted)
        }
        Text(
            if (inShelf && !web.online) "整本已在书架，没有网也能读。"
            else "开始读：读到哪章取哪章，后面几章先备好，读过的没有网也能再读。\n下载整本：几章一起取，取的时候请留在灵阅里；停下后再点会接着取。",
            color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
        )
    }
}

/** 书的详情面板：封面、书名、作者、简介，每个格式一个下载按钮。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookDetail(
    book: RemoteItem.Book,
    vm: AppViewModel,
    catalogUrl: String,
    shelfUrls: Set<String>,
    downloading: String?,
    chapters: Pair<Int, Int>?,
    web: WebActions?,
    /** 几个书源都有这本时，挑用哪个；放在按钮上面。 */
    sources: (@Composable () -> Unit)? = null,
    onDownload: (RemoteFile) -> Unit,
) {
    val c = LocalGroupedColors.current
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Cover(book, vm, catalogUrl, Modifier.width(76.dp))
            Column(Modifier.padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(book.title, color = c.label, fontSize = TypeScale.Headline, fontWeight = FontWeight.SemiBold, lineHeight = TypeScale.HeadlineLine)
                book.author?.let { Text(it, color = c.secondary, fontSize = TypeScale.Caption) }
                val meta = details(book)
                if (meta.isNotEmpty()) Text(meta, color = c.tertiary, fontSize = TypeScale.Footnote)
            }
        }
        if (book.cover != null && !sameCatalogOrigin(catalogUrl, book.cover)) {
            Text("这本书的封面来自其他网站，已默认隐藏。", color = c.secondary, fontSize = TypeScale.Footnote)
        }
        book.summary?.let { Text(it, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine) }
        // 第一个格式用主按钮，其余格式一排淡色胶囊；下载中、已在书架的不能点。
        val label = { f: RemoteFile ->
            when {
                f.url in shelfUrls -> "${f.label} 已在书架"
                f.url == downloading -> "正在下载 ${f.label}"
                else -> "下载 ${f.label}"
            }
        }
        val first = book.files.first()
        sources?.invoke()
        if (web != null) {
            WebBookActions(web, inShelf = first.url in shelfUrls, downloading = first.url == downloading, chapters) { onDownload(first) }
            return@Column
        }
        Box(contentAlignment = Alignment.CenterStart) {
            PrimaryButton(label(first), onClick = { onDownload(first) }, enabled = first.url !in shelfUrls && first.url != downloading)
            if (first.url == downloading) Spinner(Modifier.padding(start = 16.dp))
        }
        if (book.files.size > 1) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                book.files.drop(1).forEach { f ->
                    PillButton(label(f), onClick = { onDownload(f) }, style = PillStyle.Tinted, enabled = f.url !in shelfUrls && f.url != downloading)
                }
            }
        }
    }
}
