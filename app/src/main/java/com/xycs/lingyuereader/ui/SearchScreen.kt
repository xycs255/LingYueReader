package com.xycs.lingyuereader.ui

import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.BookHits
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.SearchResult
import com.xycs.lingyuereader.SearchScope
import com.xycs.lingyuereader.data.SearchHit
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 搜索正文。从阅读页进来先搜本书，输入框下面能切到书架（带着同一个词直接搜，两边的结果都留着）；从书架进来只搜书架，不显示切换。
 * 搜索本身在 [com.xycs.lingyuereader.BookSearch]。
 */
@Composable
fun SearchScreen(vm: AppViewModel, page: Screen.Search) {
    // 记住这一份：返回时这一页还在滑走，栈里已经没有它了，不能又去建一份空的。
    val search = remember(page) { vm.searches.on(page) }
    val state by search.state.collectAsStateWithLifecycle()
    // 书架还没读出来、词还没开始搜时（进程被杀掉后回到这一页）先显示带进来的词。
    var query by remember(page) { mutableStateOf(state.shown.query.ifEmpty { page.query }) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // 两个范围各记各的滚动位置，切回来还在原处。
    val lists = mapOf(SearchScope.Book to rememberLazyListState(), SearchScope.Shelf to rememberLazyListState())

    // 还没有词才弹键盘；带着词进来（书架上点“在正文里搜索”）、从打开的书返回时先看结果。
    LaunchedEffect(page) { if (query.isEmpty()) focus.requestFocus() }

    SubPageScaffold(
        title = "搜索",
        onBack = { vm.back() },
        barBottom = {
            Column(Modifier.padding(horizontal = Spacing.Page).padding(top = 8.dp, bottom = if (page.bookId == null) 8.dp else 4.dp)) {
                GroupedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "人名、地名、原话…",
                    useLabelAsPlaceholder = true,
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            LingYueIcons.Search,
                            contentDescription = null,
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp),
                        )
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        search.submit(query)
                        keyboard?.hide()
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                if (page.bookId != null) {
                    SegmentedControl(SearchScope.entries.map { it to it.label }, state.scope, Modifier.padding(top = 4.dp)) { scope ->
                        search.select(scope, query)
                        if (query.isNotBlank()) keyboard?.hide()
                    }
                }
            }
        },
    ) { padding ->
        AnimatedContent(state.scope, transitionSpec = { Motion.fadeThrough() }, label = "searchScope") { scope ->
            SearchResultList(
                scope,
                state.of(scope),
                PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
                lists.getValue(scope),
            ) { book, hit -> vm.openHit(page, book.entry, hit) }
        }
    }
}

/** 一个范围的结果：进度（或总数、没找到、出错）一行，下面是各处命中；书架按书分组，搜着时一本本接在后面。 */
@Composable
internal fun SearchResultList(
    scope: SearchScope,
    result: SearchResult,
    contentPadding: PaddingValues,
    listState: LazyListState = rememberLazyListState(),
    onOpen: (BookHits, SearchHit) -> Unit,
) {
    LazyColumn(
        Modifier.fillMaxSize().overScrollVertical(),
        state = listState,
        contentPadding = contentPadding,
        overscrollEffect = null,
    ) {
        when {
            result.query.isEmpty() -> item {
                when (scope) {
                    SearchScope.Book -> EmptyState(LingYueIcons.Search, "在这本书里找", "人名、地名、记得的一句话都行。")
                    SearchScope.Shelf -> EmptyState(LingYueIcons.Search, "在所有书里找", "书架上每本书的正文都会搜一遍。")
                }
            }
            result.error != null -> item { EmptyState(LingYueIcons.Search, "搜索失败", result.error) }
            !result.running && result.found == 0 -> item { EmptyState(LingYueIcons.Search, "没有找到“${result.query}”", "换个说法，或者少打几个字试试。") }
            else -> item(key = "status") {
                // 搜索进度不写在组名里（组名只是标签）：搜着时是卡片里一行转圈的“正在搜索”，搜完换成结果的总数。
                AnimatedContent(result.running, transitionSpec = { Motion.fadeThrough() }, label = "searchStatus") { running ->
                    if (running) {
                        ProvideGroupedColors {
                            GroupedSection(Modifier.padding(top = 8.dp)) { row { LoadingRow(runningText(scope, result)) } }
                        }
                    } else {
                        Text(
                            foundText(scope, result),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = TypeScale.Caption,
                            lineHeight = TypeScale.CaptionLine,
                            modifier = Modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 12.dp),
                        )
                    }
                }
            }
        }
        result.books.forEach { book ->
            // 一本书搜完整组接在后面：书名和各处命中淡入，已有的不动。只搜本书时不用再写书名。
            if (scope == SearchScope.Shelf) item(key = "book-" + book.entry.id) {
                Row(
                    Modifier
                        .animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())
                        .fillMaxWidth()
                        .padding(start = 36.dp, end = 36.dp, top = 12.dp, bottom = 8.dp)
                        .semantics(mergeDescendants = true) { heading() },
                ) {
                    Text(book.entry.title, style = TypeScale.title, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).alignByBaseline())
                    Text(
                        if (book.more) "只列前 ${book.hits.size} 处" else "${book.hits.size} 处",
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = TypeScale.Caption,
                        lineHeight = TypeScale.CaptionLine,
                        modifier = Modifier.padding(start = 12.dp).alignByBaseline(),
                    )
                }
            }
            // 同一段（表格这类按块定位的）可能有几处命中落在同一位置，键带上序号。
            // 一本书的命中连成一张卡片，照旧一行行懒加载。
            itemsIndexed(book.hits, key = { i, _ -> "hit-${book.entry.id}-$i" }) { i, hit ->
                ProvideGroupedColors {
                    GroupedListCell(
                        first = i == 0,
                        last = i == book.hits.lastIndex,
                        modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()),
                    ) { HitRow(hit) { onOpen(book, hit) } }
                }
            }
        }
    }
}

private fun runningText(scope: SearchScope, result: SearchResult): String = when (scope) {
    SearchScope.Book -> "正在搜索“${result.query}”…"
    SearchScope.Shelf -> "正在搜索 ${result.done}/${result.total} 本…"
}

private fun foundText(scope: SearchScope, result: SearchResult): String = when (scope) {
    SearchScope.Book -> if (result.books.any { it.more }) "${result.found} 处以上，只列前 ${result.found} 处" else "共 ${result.found} 处"
    // 哪本没列全，写在那本的书名后面。
    SearchScope.Shelf -> "在 ${result.books.size} 本书里找到 ${result.found} 处"
}

/** 一处命中：上面章名（次墨小字），下面是前后文（宋体），搜的词加粗、用强调色。 */
@Composable
private fun HitRow(hit: SearchHit, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (pressed) c.pressed else Color.Transparent)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.Card, vertical = 14.dp),
    ) {
        Text(hit.chapterTitle, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        Text(
            buildAnnotatedString {
                if (hit.before.length >= 18) append("…")
                append(hit.before)
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = c.tint)) {
                    append(hit.match)
                }
                append(hit.after)
                append("…")
            },
            color = c.label,
            fontFamily = Fonts.Song,
            fontSize = TypeScale.Body,
            lineHeight = 26.sp, // 书里的原话比列表文字（22）松一点，样稿 15/26
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
