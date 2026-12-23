package com.xycs.lingyuereader.ui

import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.lerp
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.xycs.lingyuereader.ui.glass.GlassDialog
import com.xycs.lingyuereader.ui.glass.PaperMenu
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import com.xycs.lingyuereader.data.ShelfPrefs
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.EnterExitState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.graphics.TransformOrigin
import com.xycs.lingyuereader.data.PageTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.UpdatesModel
import com.xycs.lingyuereader.NavPage
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.pageKey
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookParser
import com.xycs.lingyuereader.data.Library
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import com.xycs.lingyuereader.data.ShelfSort

/**
 * 换页面的动画（docs/motion.md“页面”一节）：
 * - 从书架打开书：阅读页从封面的位置放大出来，书架略微后退淡出；返回时缩回那本书的封面；
 * - 层级滑动：进下一层从右边推入，上一层往左退四分之一并变暗；返回反过来，离开的一页在上面；
 * - 淡入淡出：新页面略放大淡入；
 * - 无 / 省电：直接切换。
 */
private fun AnimatedContentTransitionScope<NavPage>.screenTransform(style: PageTransition, forward: Boolean): ContentTransform {
    if (Effects.noMotion || style == PageTransition.NONE) return EnterTransition.None togetherWith ExitTransition.None
    val target = targetState.screen
    val initial = initialState.screen
    val origin = TransformOrigin(OpenFrom.pivotX, OpenFrom.pivotY)
    if (target is Screen.Reader && initial == Screen.Shelf && OpenFrom.bookId == target.bookId) {
        return (scaleIn(Motion.emphasized(), initialScale = OpenFrom.widthFraction, transformOrigin = origin) + fadeIn(Motion.standard(Motion.SHORT))) togetherWith
            (scaleOut(Motion.emphasized(), targetScale = 1.06f, transformOrigin = origin) + fadeOut(Motion.standard(Motion.LONG)))
    }
    if (initial is Screen.Reader && target == Screen.Shelf && OpenFrom.bookId == initial.bookId) {
        // 缩回去的阅读页在上面。缩小本身由 [CoverShrink] 跟着封面现在的位置做（读过的书可能已排到最前），这里只管最后淡出。
        return ((scaleIn(Motion.emphasized(), initialScale = 1.06f) + fadeIn(Motion.standard())) togetherWith
            fadeOut(Motion.standard(Motion.SHORT, delay = Motion.LONG - Motion.SHORT))).apply { targetContentZIndex = -1f }
    }
    return when (style) {
        PageTransition.FADE -> (fadeIn(Motion.standard()) + scaleIn(Motion.standard(), initialScale = 0.97f)) togetherWith fadeOut(Motion.exit())
        else -> if (forward) {
            slideInHorizontally(Motion.emphasized()) { it } togetherWith
                (slideOutHorizontally(Motion.emphasized()) { -it / 4 } + fadeOut(Motion.standard(Motion.LONG), targetAlpha = 0.35f))
        } else {
            (slideInHorizontally(Motion.emphasized()) { -it / 4 } + fadeIn(Motion.standard(Motion.LONG), initialAlpha = 0.35f)) togetherWith
                slideOutHorizontally(Motion.emphasized()) { it }
        }.apply { if (!forward) targetContentZIndex = -1f }
    }
}

@Composable
fun App(vm: AppViewModel = viewModel()) {
    val pages by vm.pages.collectAsStateWithLifecycle()
    val top = pages.last()
    BackHandler(enabled = pages.size > 1) { vm.back() }

    val settings by vm.settings.reader.collectAsStateWithLifecycle()
    LaunchedEffect(settings.eInk) { Effects.reduced = settings.eInk }
    val appearance by vm.settings.appearance.collectAsStateWithLifecycle()
    // 左右滑动的方向：进到下一层从右边进来，返回从左边进来。
    val depth = remember { object { var last = 1; var forward = true } }
    if (pages.size != depth.last) {
        depth.forward = pages.size > depth.last
        depth.last = pages.size
    }

    // 提示条只有一个队列（vm.messages），由正在显示的那一页画在它的骨架上（见 AppMessages）。
    // 换了一页（首页换了标签也算）告诉它：在上一页画出来过的提示收起，不带过来。
    // 用 SideEffect 不用 LaunchedEffect：要赶在新页面这一帧画提示条之前（提示条在列表里，量尺寸时才组合）。
    val homeTab by vm.homeTab.collectAsStateWithLifecycle()
    val messagePage = top.screen.let { if (it == Screen.Shelf) it to homeTab else it.pageKey }
    SideEffect { vm.messages.pageChanged(messagePage) }
    val states = rememberPageStates(pages)
    ProvideAppMessages(vm.messages) { AnimatedContent(
        targetState = top,
        // 编辑器换章（上一章、下一章、写下一章）也滑一页：按章节先后定左右，不整页硬换。
        transitionSpec = { screenTransform(appearance.transition, editorStepForward(vm, initialState.screen, targetState.screen) ?: depth.forward) },
        // 认作同一页的（阅读页跳章）id 不变，不重放动画，见 [Navigator]。
        contentKey = { it.id },
        label = "screen",
    ) { page -> states.Show(page, active = page.id == top.id) {
        val screen = page.screen
        // 切页动画里离场的那一页不再画提示条：同一句不出现两遍，也不跟着旧页面滑走。
        SnackbarSlot(active = transition.targetState == EnterExitState.Visible) { when (screen) {
            Screen.Shelf -> HomeScreen(vm)
            is Screen.Reader -> {
                // 返回书架时缩回这本书的封面：封面的位置在书架排好后才知道，所以每帧现读。
                val toCover = top.screen == Screen.Shelf && OpenFrom.bookId == screen.bookId &&
                    appearance.transition != PageTransition.NONE && !Effects.noMotion
                val shrink by transition.animateFloat({ Motion.emphasized() }, label = "cover") { state ->
                    if (state == EnterExitState.PostExit && toCover) OpenFrom.widthFraction else 1f
                }
                Box(
                    Modifier.graphicsLayer {
                        if (shrink < 1f) {
                            scaleX = shrink
                            scaleY = shrink
                            transformOrigin = TransformOrigin(OpenFrom.pivotX, OpenFrom.pivotY)
                        }
                    },
                ) { ReaderScreen(vm, screen) }
            }
            is Screen.Search -> SearchScreen(vm, screen)
            is Screen.Detail -> DetailScreen(vm, screen.bookId)
            Screen.Dictionaries -> DictionariesScreen(vm)
            is Screen.DictSource -> DictSourceScreen(vm, screen.source)
            is Screen.Zdic -> ZdicScreen(vm, screen)
            Screen.Ai -> AiScreen(vm)
            Screen.ReadAloudVoice -> ReadAloudVoiceScreen(vm)
            Screen.Catalogs -> CatalogsScreen(vm)
            Screen.SourceSearch -> BookSearchScreen(vm)
            Screen.Bookstore -> BookstoreScreen(vm)
            Screen.SourceImport -> SourceImportScreen(vm)
            Screen.SourceCheck -> SourceCheckScreen(vm)
            is Screen.CatalogEdit -> CatalogEditScreen(vm, screen.catalogId)
            is Screen.CatalogLogin -> WebLoginScreen(vm, screen.catalogId)
            is Screen.CatalogBrowse -> CatalogBrowseScreen(vm, screen)
            Screen.Theme -> ThemeScreen(vm)
            is Screen.BookRules -> BookRulesScreen(vm, screen.bookId)
            is Screen.Work -> WorkScreen(vm, screen.workId)
            is Screen.Editor -> EditorScreen(vm, screen.workId, screen.chapterId, screen.check)
            is Screen.Review -> ReviewRoundScreen(vm, screen.workId, screen.chapterId)
            is Screen.WorkHistory -> WorkHistoryScreen(vm, screen.workId, screen.chapterId, screen.docId)
            is Screen.WorkAi -> WorkAiScreen(vm, screen.workId)
            is Screen.WorkCraft -> WorkCraftScreen(vm, screen.workId)
            is Screen.WorkPack -> WorkPackScreen(vm, screen.workId)
            is Screen.WorkLedger -> WorkLedgerScreen(vm, screen)
            is Screen.PackDoc -> PackDocScreen(vm, screen.workId, screen.docId, screen.draft, screen.condense)
            is Screen.WorkChanges -> WorkChangesScreen(vm, screen.workId)
            is Screen.WorkRules -> WorkRulesScreen(vm, screen.workId)
            is Screen.WorkAiLog -> WorkAiLogScreen(vm, screen.workId)
            is Screen.WorkStyleSamples -> WorkStyleSamplesScreen(vm, screen.workId)
            is Screen.AiUsage -> AiUsageScreen(vm, screen.workId)
            is Screen.WorkFormatSettings -> WorkFormatSettingsScreen(vm, screen.workId)
            is Screen.WorkBanned -> WorkBannedScreen(vm, screen.workId)
            is Screen.WorkLearned -> WorkLearnedScreen(vm, screen.workId)
            is Screen.WorkFormat -> WorkFormatScreen(vm, screen.workId)
            Screen.NewBook -> OpenBookScreen(vm)
            Screen.CrashLog -> CrashLogScreen(vm)
        } }
    } } }
    WebAsks(vm)
    // 闪退记录：记下现在在哪个界面（只记名字，不带书名、章名）。
    SideEffect { com.xycs.lingyuereader.CrashLog.screen = top.screen.toString().substringBefore('(') }
}

@Composable
internal fun ShelfScreen(vm: AppViewModel) = ProvideGroupedColors {
    val c = LocalGroupedColors.current
    val all by vm.shelf.books.collectAsStateWithLifecycle()
    val shelf by vm.shelf.visible.collectAsStateWithLifecycle()
    val shelfPrefs by vm.shelf.prefs.collectAsStateWithLifecycle()
    val groups by vm.shelf.groups.collectAsStateWithLifecycle()
    val loaded by vm.shelf.loaded.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val importing by vm.imports.running.collectAsStateWithLifecycle()
    val pending by vm.imports.pending.collectAsStateWithLifecycle()
    val checking by vm.updates.checking.collectAsStateWithLifecycle()
    // 打开书架、从别的应用回来时：读者开了自动检查的话，看看有没有新章节。
    LifecycleResumeEffect(loaded) {
        vm.updates.auto()
        onPauseOrDispose {}
    }
    val hero = featuredBook(all)
    val snackbar = rememberAppMessages(vm)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.imports.pick(it) }
    // 各家文件管理器给 .md/.epub 报的类型不一，干脆不按类型过滤，选完再按扩展名判断。
    val pickFiles = { picker.launch(arrayOf("*/*")) }
    // 书架上的、书源里的一起搜。
    val search = {
        vm.catalogs.searching.clear()
        vm.open(Screen.SourceSearch)
    }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    // 书前面有几项不是书：“接着读”（可无）、分组标签一行。
    val headers = if (hero != null) 2 else 1
    // 返回时还在原处；刚读的那本排到上面看不见了就回到顶上（见 [OpenFrom.movedAbove]）。
    val covered = with(LocalDensity.current) { 60.dp.roundToPx() }
    remember(listState, gridState) {
        // 吸顶的分组标签还盖着一截：最上面那一行滚过去 [covered] 以后封面大半在标签后面，也算看不见。
        val first = if (shelfPrefs.list) listState.firstVisibleItemIndex + (if (listState.firstVisibleItemScrollOffset > covered) 1 else 0)
        else gridState.firstVisibleItemIndex + (if (gridState.firstVisibleItemScrollOffset > covered) 1 else 0)
        OpenFrom.movedAbove(shelf.map { it.id }, headers, first).also { above ->
            if (above) {
                listState.requestScrollToItem(0)
                gridState.requestScrollToItem(0)
            }
        }
    }

    // 顶栏和“接着读”是同一块底色；“接着读”滚上去看不见了，顶栏回到纸色，和下面的分组标签连成一片。
    val ground = coverGround(hero?.let(::generatedCoverTint), c)
    val heroShown by remember(hero != null, shelfPrefs.list) {
        derivedStateOf { hero != null && (if (shelfPrefs.list) listState.firstVisibleItemIndex else gridState.firstVisibleItemIndex) == 0 }
    }
    // 书架刚读出来、换深浅色时直接是该有的颜色，不从纸色渐变过来。
    val (heroGround, barGround, barText) = key(loaded, c.dark) {
        val a by animateColorAsState(ground, Motion.color(), label = "heroGround")
        val b by animateColorAsState(if (heroShown) ground else c.background, Motion.color(), label = "barGround")
        val t by animateColorAsState(if (heroShown) c.label else c.secondary, Motion.color(), label = "barText")
        Triple(a, b, t)
    }

    PaperScaffold(
        topBar = {
            PageTopBar(
                title = "书架",
                ground = barGround,
                // 标题下一行小字：书架上几本、在读几本、几本有新章节。
                summary = if (all.isEmpty()) null else "${all.size} 本　在读 ${all.count { it.progress != null }}" + all.count { it.fresh > 0 }.let { if (it == 0) "" else "　$it 本有新章节" },
                summaryColor = barText,
                actions = {
                    BarIconButton(LingYueIcons.Search, "搜索", search)
                    BarIconButton(LingYueIcons.Store, "书城", { vm.open(Screen.Bookstore) })
                    // “+”：从手机里选文件导入，或到书源（OPDS、WebDAV）里下载。
                    Box {
                        var addMenu by remember { mutableStateOf(false) }
                        BarIconButton(LingYueIcons.Add, "添加书", { addMenu = true }, enabled = !busy)
                        OverlayListPopup(show = addMenu, alignment = PopupPositionProvider.Align.End, onDismissRequest = { addMenu = false }) {
                            PaperMenu {
                                ListPopupColumn {
                                    LingYueMenuItem("导入手机里的文件", selected = false) {
                                        addMenu = false
                                        pickFiles()
                                    }
                                    LingYueMenuItem("书源", selected = false) {
                                        addMenu = false
                                        vm.open(Screen.Catalogs)
                                    }
                                }
                            }
                        }
                    }
                },
                bottom = checking?.takeIf { !it.quiet && !busy }?.let { now -> ({ CheckingRow(now, vm.updates::stop) }) } ?: if (!busy) null else ({
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = Spacing.Page, end = if (importing) 6.dp else Spacing.Page, bottom = if (importing) 0.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BusyLine(Modifier.weight(1f))
                        if (importing) TextAction("取消导入", vm.imports::cancel)
                    }
                }),
            )
        },
        snackbar = snackbar,
    ) { padding ->
        val top = padding.calculateTopPadding()
        // 列表从顶栏下面开始，不垫到顶栏后面：吸顶的分组标签要停在顶栏的下边。
        val listModifier = Modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical()
        val bottom = padding.calculateBottomPadding() + LocalTabBarInset.current + 20.dp
        // 列表 ↔ 网格、空状态 ↔ 有书时原地淡出淡入（fadeThrough），不一下子换掉；减少动效时直接换。
        // 同一种样子里（筛选、排序、删书）不换内容，由各项自己的 animateItem 挪位置。
        val view = when {
            !loaded -> ShelfView.LOADING
            all.isEmpty() -> ShelfView.EMPTY
            shelfPrefs.list -> ShelfView.LIST
            else -> ShelfView.GRID
        }
        val tabs: @Composable () -> Unit = {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(c.background)
                    // 吸顶时盖在书上面：点标签之间的空白，不点到底下的书。
                    .pointerInput(Unit) {}
                    .padding(start = Spacing.Page - TabInset, end = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GroupTabs(vm, groups, shelfPrefs.group, hasUngrouped = all.any { it.groups.isEmpty() }, Modifier.weight(1f))
                // 书架上有网页书源的书才有。
                if (all.any { it.fromWebSource }) BarIconButton(LingYueIcons.Refresh, "检查新章节", vm.updates::check, enabled = checking?.quiet != false, tint = c.secondary)
                SortMenu(vm, shelfPrefs)
            }
        }
        // 书架上才一两本：书的下面说说还能从哪里添书。
        val fewBooks = all.size <= FEW_BOOKS
        val addMore: @Composable (Modifier) -> Unit = { m -> AddMoreBooks(m, importEnabled = !busy, onImport = pickFiles, onStore = { vm.open(Screen.Bookstore) }, onSearch = search) }
        AnimatedContent(
            view,
            modifier = Modifier.padding(top = top).drawBehind {
                // “接着读”后面再垫一块同样的底：往下拉过头时露出来的、换成列表淡出淡入时透出来的都是它，不闪一道纸色。
                val end = if (shelfPrefs.list) listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == HERO_KEY }?.let { it.offset + it.size }
                else gridState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == HERO_KEY }?.let { it.offset.y + it.size.height }
                if (hero != null && end != null) drawRect(heroGround, size = Size(size.width, end.toFloat().coerceAtLeast(0f)))
            },
            // 刚打开、书架还没读出来时什么都不画：读出来直接显示，不在启动时多等一下淡入。
            transitionSpec = { if (initialState == ShelfView.LOADING) EnterTransition.None togetherWith ExitTransition.None else Motion.fadeThrough() },
            label = "shelfView",
        ) { shown ->
            when (shown) {
                ShelfView.LOADING -> Unit
                ShelfView.EMPTY -> EmptyShelf(Modifier.padding(bottom = bottom), pickFiles)
                ShelfView.LIST -> LazyColumn(
                    state = listState,
                    modifier = listModifier,
                    contentPadding = PaddingValues(bottom = bottom),
                    overscrollEffect = null,
                ) {
                    if (hero != null) item(key = HERO_KEY) { ContinueReading(hero, vm, heroGround, Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) }
                    stickyHeader(key = TABS_KEY) { tabs() }
                    if (shelf.isEmpty()) item(key = "empty-group") { EmptyGroup(Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) }
                    itemsIndexed(shelf, key = { _, it -> it.id }) { i, entry ->
                        ShelfRow(entry, vm, rule = i < shelf.lastIndex || fewBooks, Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()))
                    }
                    if (fewBooks) item(key = "add-more") { addMore(Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) }
                }
                // 手机竖屏一行三本（360dp 宽的也是），平板、横屏按宽度多放几本。
                ShelfView.GRID -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(96.dp),
                    state = gridState,
                    modifier = listModifier,
                    contentPadding = PaddingValues(start = Spacing.Page, end = Spacing.Page, bottom = bottom),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    overscrollEffect = null,
                ) {
                    if (hero != null) item(key = HERO_KEY, span = { GridItemSpan(maxLineSpan) }) {
                        ContinueReading(hero, vm, heroGround, Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()).bleed(Spacing.Page))
                    }
                    stickyHeader(key = TABS_KEY) { Box(Modifier.bleed(Spacing.Page).padding(bottom = 6.dp)) { tabs() } }
                    if (shelf.isEmpty()) item(key = "empty-group", span = { GridItemSpan(maxLineSpan) }) { EmptyGroup(Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) }
                    items(shelf, key = { it.id }) { entry ->
                        // 排序、分组筛选、删书时各本书挪到新位置，而不是一下子跳过去。
                        ShelfItem(entry, vm, Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()))
                    }
                    if (fewBooks) item(key = "add-more", span = { GridItemSpan(maxLineSpan) }) {
                        addMore(Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()).bleed(Spacing.Page))
                    }
                }
            }
        }
    }

    pending?.let { files -> ImportDialog(files, vm) }
}

/** 顶栏下面：正在检查新章节，查到第几本；能停下。 */
@Composable
private fun CheckingRow(now: UpdatesModel.Checking, onStop: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("检查新章节 ${now.done}/${now.all}", color = c.label, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        FillBar(now.done / now.all.toFloat(), Modifier.weight(1f).padding(start = 12.dp), height = 3.dp, track = c.track)
        TextAction("停下", onStop)
    }
}

/** 封面右下角的一小条朱色书签：检查出来、还没打开看过的新章节。放下面，不盖住封面上的书名。 */
@Composable
private fun FreshMark(entry: BookEntry, modifier: Modifier) {
    if (entry.fresh <= 0) return
    val c = LocalGroupedColors.current
    // 特殊：贴在封面底边的小书签，只有上面两个角是圆的，和封面的小圆角相称。
    Box(modifier.padding(end = 8.dp).clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)).background(c.tint).padding(horizontal = 6.dp, vertical = 2.dp)) {
        Text("新 ${entry.fresh} 章", color = c.onTint, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

private const val HERO_KEY = "continue-reading"
private const val TABS_KEY = "group-tabs"

/** 书架上不多于几本时，下面写“再添几本”。 */
private const val FEW_BOOKS = 2

/** 书架这一页正显示哪种样子：换样子时原地淡出淡入。 */
private enum class ShelfView { LOADING, EMPTY, LIST, GRID }

/** 网格两边留了页边，要顶到屏幕边的一行（“接着读”的底色、分组标签）往两边各伸出 [side]。 */
private fun Modifier.bleed(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx()
    val wide = constraints.maxWidth + extra * 2
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/** 分组标签的字左右各留多少：两个字的标签也有 52dp 宽好点。 */
private val TabInset = 11.dp

/**
 * 书架的分组标签：全部、各分组、未分组，选中的墨色字、下面一道朱线，其余次墨。长按分组可改名或删除。没有分组时空着。
 * 能点的范围 48dp 高；读屏是一组标签页，念选没选中。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupTabs(vm: AppViewModel, groups: List<String>, selected: String?, hasUngrouped: Boolean, modifier: Modifier = Modifier) {
    var editing by remember { mutableStateOf<String?>(null) }
    if (groups.isEmpty()) Spacer(modifier) else FadingScrollRow(modifier.selectableGroup()) {
        val c = LocalGroupedColors.current
        val haptic = LocalHapticFeedback.current
        @Composable
        fun Tab(label: String, value: String?, onLongClick: (() -> Unit)? = null) {
            val on = selected == value
            val source = remember { MutableInteractionSource() }
            val text by animateColorAsState(if (on) c.label else c.secondary, Motion.color(), label = "groupTab")
            val line by animateColorAsState(if (on) c.tint else c.tint.copy(alpha = 0f), Motion.color(), label = "groupLine")
            Box(
                Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .combinedClickable(
                        interactionSource = source,
                        indication = null,
                        role = Role.Tab,
                        onLongClickLabel = if (onLongClick != null) "改名或删除" else null,
                        onLongClick = onLongClick?.let { { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() } },
                    ) { vm.shelf.selectGroup(value) }
                    .semantics { this.selected = on }
                    .pressScale(source, 0.95f)
                    .padding(horizontal = TabInset),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = text,
                    fontSize = TypeScale.Body,
                    lineHeight = TypeScale.BodyLine,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    modifier = Modifier.drawBehind {
                        val h = 2.dp.toPx()
                        drawRect(line, Offset(0f, size.height + 3.dp.toPx()), Size(size.width, h))
                    },
                )
            }
        }
        Tab("全部", null)
        groups.forEach { g -> key(g) { Tab(g, g) { editing = g } } }
        if (hasUngrouped) Tab("未分组", ShelfPrefs.UNGROUPED)
    }
    editing?.let { g ->
        var name by remember(g) { mutableStateOf(g) }
        GlassDialog(show = true, title = "分组“$g”", summary = "改名，或删除这个分组（书不会被删除）。", onDismissRequest = { editing = null }) {
            GroupedTextField(value = name, onValueChange = { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlineButton("删除分组", {
                    vm.shelf.renameGroup(g, null)
                    editing = null
                }, Modifier.weight(1f), destructive = true)
                PrimaryButton("改名", {
                    vm.shelf.renameGroup(g, name)
                    editing = null
                }, Modifier.weight(1f), enabled = name.isNotBlank() && name.trim() != g)
            }
        }
    }
}

/** 分组标签右边的排序按钮。只放排序和显示方式；其他功能在底部的“我的”里。 */
@Composable
private fun SortMenu(vm: AppViewModel, prefs: ShelfPrefs) {
    var show by remember { mutableStateOf(false) }
    val options = ShelfSort.entries.map { "按${it.label}" } + (if (prefs.list) "网格显示" else "列表显示")
    Box {
        BarIconButton(LingYueIcons.Sort, "排序与显示", { show = true }, tint = LocalGroupedColors.current.secondary)
        OverlayListPopup(show = show, alignment = PopupPositionProvider.Align.End, onDismissRequest = { show = false }) {
            PaperMenu {
                ListPopupColumn {
                    options.forEachIndexed { index, label ->
                        LingYueMenuItem(label, selected = index == prefs.sort.ordinal) {
                            show = false
                            if (index < ShelfSort.entries.size) {
                                vm.shelf.updatePrefs { it.copy(sort = ShelfSort.entries[index]) }
                            } else {
                                vm.shelf.updatePrefs { it.copy(list = !it.list) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyShelf(modifier: Modifier, onImport: () -> Unit) {
    EmptyState(
        LingYueIcons.Book,
        "书架还是空的",
        "支持 TXT、EPUB、Markdown、MOBI / AZW3、FB2，以及 PDF 和漫画 CBZ。一次选多个文件，可以合成一本书；也可以在“我的 → 书源”里从 OPDS 书库、WebDAV 文件夹下载。",
        modifier,
        action = "导入书籍" to onImport,
    )
}

/** 选的分组是空的：写在标签下面，“接着读”还在上面。 */
@Composable
private fun EmptyGroup(modifier: Modifier) = EmptyState(LingYueIcons.Book, "这个分组里还没有书", "长按书，选“分组…”把它加进来。", modifier)

/** 书架上才一两本时，书的下面列出三条添书的路。 */
@Composable
private fun AddMoreBooks(modifier: Modifier, importEnabled: Boolean, onImport: () -> Unit, onStore: () -> Unit, onSearch: () -> Unit) {
    PlainSection(modifier.padding(top = 12.dp), title = "再添几本") {
        row { NavRow("导入手机里的文件", icon = LingYueIcons.Folder, subtitle = "TXT、EPUB、PDF 等，一次能选多个", enabled = importEnabled, onClick = onImport) }
        row { NavRow("去书城看看", icon = LingYueIcons.Store, subtitle = "书源里的书，在线读或下载", onClick = onStore) }
        row { NavRow("搜一本书", icon = LingYueIcons.Search, subtitle = "书架上的、书源里的一起搜", onClick = onSearch) }
    }
}

internal fun progressLabel(entry: BookEntry): String {
    val progress = entry.progress ?: return "未读 · ${entry.chapterCount.coerceAtLeast(0)} 章"
    if (entry.chapterCount <= 0) return "继续阅读"
    val chapter = progress.chapterIndex.coerceIn(0, entry.chapterCount - 1) + 1
    return "读到第 $chapter/${entry.chapterCount} 章"
}

/** 接在进度后面：有几章新的。 */
internal fun freshLabel(entry: BookEntry): String = if (entry.fresh > 0) " · 新 ${entry.fresh} 章" else ""

/** 读到全书的几分之几（按章算）；没读过、不知道有几章的没有。 */
internal fun chapterFraction(entry: BookEntry): Float? {
    val progress = entry.progress ?: return null
    if (entry.chapterCount <= 0) return null
    return (progress.chapterIndex.coerceIn(0, entry.chapterCount - 1) + 1f) / entry.chapterCount
}

/** “接着读”写哪本：整个书架里最近读过的，不管现在选的哪个分组——换分组时上面这一大块不跟着换。 */
internal fun featuredBook(books: List<BookEntry>): BookEntry? = books.filter { it.progress != null }.maxByOrNull { it.openedAt }

/** “接着读”的大封面多宽。 */
private val HeroCover = 118.dp

/**
 * 接着读最近在读的那本：大封面像摊在桌上，右边书名、读到哪一章、进度，和标题栏连成一块兑了封面颜色的底（[ground]）。
 * 整块都能点开；长按和网格里的封面一样出操作菜单。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueReading(entry: BookEntry, vm: AppViewModel, ground: Color, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val dialogs = remember { BookDialogState() }
    var menu by remember { mutableStateOf(false) }
    val open = rememberOpenFromCover(entry.id, "featured", generatedCoverTint(entry)) { vm.open(Screen.Reader(entry.id)) }
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    Row(
        modifier
            .fillMaxWidth()
            .background(ground)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onLongClickLabel = "操作",
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menu = true
                },
                onClick = open.click,
            )
            .padding(start = Spacing.Page, end = Spacing.Page, top = 10.dp, bottom = 22.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Box {
            BookOnDesk(HeroCover, Modifier.pressScale(source)) {
                BookCover(entry.title, entry.author.orEmpty(), modifier = open.track, cover = entry.cover?.let { vm.shelf.bookFile(entry.id, it) })
            }
            BookMenu(entry, vm, menu, dialogs) { menu = false }
        }
        // 上面书名、章名，下面进度和按钮：和封面（连下面露出的纸边）一样高，字多、字大时跟着长高。
        Column(
            Modifier.weight(1f, fill = false).widthIn(max = 420.dp).fillMaxWidth().heightIn(min = HeroCover / COVER_RATIO + 5.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("接着读", color = c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                HeroTitle(entry.title, Modifier.padding(top = 2.dp))
                entry.progress?.chapterTitle?.takeIf { it.isNotBlank() }?.let { chapter ->
                    Text(chapter, color = c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.padding(top = 10.dp)) {
                chapterFraction(entry)?.let { read ->
                    FillBar(read, Modifier.fillMaxWidth(), height = 3.dp, track = lerp(ground, c.ink, 0.16f))
                    Text(progressLabel(entry) + freshLabel(entry), color = c.label, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, modifier = Modifier.padding(top = 7.dp, bottom = 10.dp))
                }
                // 整块都能点；这颗墨色胶囊只是告诉你点了会怎样，是书架页唯一的实心按钮。
                Box(Modifier.heightIn(min = 44.dp).clip(Radius.Full).background(c.ink).padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                    Text("继续阅读", color = c.onInk, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
    BookDialogs(entry, vm, dialogs)
}

/** “接着读”的书名：一行放得下就写大的，放不下换小一号、最多两行。 */
@Composable
private fun HeroTitle(title: String, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val large = remember(title, constraints.maxWidth, measurer) {
            !measurer.measure(title, TypeScale.bookTitle, maxLines = 1, constraints = Constraints(maxWidth = constraints.maxWidth)).hasVisualOverflow
        }
        Text(title, color = LocalGroupedColors.current.label, style = if (large) TypeScale.bookTitle else TypeScale.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** 封面、书架卡片按下时下沉（miuix Sink）；墨水屏 / 省电、系统关了动画时不动，免得留残影。 */
internal fun shelfPressFeedback(): PressFeedbackType = if (Effects.noMotion) PressFeedbackType.None else PressFeedbackType.Sink

/** 封面在窗口里的位置，点开时交给 [OpenFrom]，阅读页从这里放大出来。 */
private class OpenFromCover(val track: Modifier, val click: () -> Unit)
private var activeCoverSource: String? = null

@Composable
private fun rememberOpenFromCover(bookId: String, source: String, tint: Color?, open: () -> Unit): OpenFromCover {
    // 用根视图的大小（和 boundsInWindow 同一坐标系）。
    val view = LocalView.current
    val bounds = remember { object { var rect = androidx.compose.ui.geometry.Rect.Zero } }
    val current by rememberUpdatedState(open)
    return remember(bookId, source, tint) {
        OpenFromCover(
            track = Modifier.onGloballyPositioned {
                bounds.rect = it.boundsInWindow()
                // 正从这本书退回书架：封面一排好就更新位置，阅读页缩到这里。
                if (OpenFrom.bookId == bookId && activeCoverSource == source) {
                    OpenFrom.set(bookId, bounds.rect, view.width.toFloat(), view.height.toFloat())
                }
            },
            click = {
                activeCoverSource = source
                OpenFrom.opened = bookId
                OpenFrom.set(bookId, bounds.rect, view.width.toFloat(), view.height.toFloat())
                OpenFrom.coverTint = tint
                current()
            },
        )
    }
}

/** 网格里的一本书：封面立在一道横线上，下面书名、进度和一个小小的“更多”。点封面、书名阅读，长按或点“更多”管理。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfItem(entry: BookEntry, vm: AppViewModel, modifier: Modifier = Modifier) {
    val dialogs = remember { BookDialogState() }
    var menu by remember { mutableStateOf(false) }
    val open = rememberOpenFromCover(entry.id, "grid", generatedCoverTint(entry)) { vm.open(Screen.Reader(entry.id)) }
    val haptic = LocalHapticFeedback.current
    val c = LocalGroupedColors.current
    val manage = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menu = true
    }
    Column(modifier.padding(bottom = 16.dp)) {
        Box {
            BookCover(
                entry.title,
                entry.author.orEmpty(),
                modifier = open.track,
                cover = entry.cover?.let { vm.shelf.bookFile(entry.id, it) },
                onClick = open.click,
                onLongPress = manage,
            )
            FreshMark(entry, Modifier.align(Alignment.BottomEnd))
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(c.outline))
        // 书名占满整格宽（最多两行），“⋯”挪到下面进度那一行的右边：以前和书名同排，长书名被挤成“长安的荔 / 枝”这样的断行。
        Text(
            entry.title,
            color = c.label,
            fontSize = TypeScale.Body,
            lineHeight = TypeScale.BodyLine,
            fontFamily = Fonts.Song,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .combinedClickable(interactionSource = null, indication = null, onLongClick = manage, onClick = open.click)
                .padding(top = 6.dp),
        )
        Box(Modifier.fillMaxWidth().height(with(LocalDensity.current) { TypeScale.CaptionLine.toDp() })) {
            // 上千章的书、字号调大时这一格放不下：去掉“读到”，留住全书几章。
            val progress = shelfProgress(entry)
            var tight by remember(progress) { mutableStateOf(false) }
            Text(
                if (tight) progress.removePrefix("读到 ") else progress,
                onTextLayout = { if (it.hasVisualOverflow) tight = true },
                fontSize = TypeScale.Footnote,
                lineHeight = TypeScale.FootnoteLine,
                color = if (entry.progress != null) c.tint else c.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.CenterStart).padding(end = 20.dp),
            )
            // 看着是 18dp 的小“⋯”，能点的范围是整整 48dp（测试里量过），不用对准那几个点；
            // 比这一行高的部分伸到上下的留白里，不把格子撑高。
            Box(Modifier.align(Alignment.CenterEnd).offset(x = 15.dp).requiredSize(48.dp)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clip(Radius.Full)
                        .clickable(role = Role.Button) { menu = true }
                        .semantics { contentDescription = "操作" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(LingYueIcons.More, contentDescription = null, tint = c.secondary, modifier = Modifier.size(18.dp))
                }
                BookMenu(entry, vm, menu, dialogs) { menu = false }
            }
        }
    }
    BookDialogs(entry, vm, dialogs)
}

/** 书架格子里那行小字：读过的写读到第几章，没读过写“未读”。 */
internal fun shelfProgress(entry: BookEntry): String {
    val progress = entry.progress ?: return "未读"
    if (entry.chapterCount <= 0) return "在读"
    return "读到 ${progress.chapterIndex.coerceIn(0, entry.chapterCount - 1) + 1}/${entry.chapterCount} 章"
}

/** 列表里的一本书：小封面、书名、作者、进度；不垫卡片，[rule] 为真时下面一道细线。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShelfRow(entry: BookEntry, vm: AppViewModel, rule: Boolean, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val dialogs = remember { BookDialogState() }
    var menu by remember { mutableStateOf(false) }
    val open = rememberOpenFromCover(entry.id, "list", generatedCoverTint(entry)) { vm.open(Screen.Reader(entry.id)) }
    val haptic = LocalHapticFeedback.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(pressHighlight(pressed))
                .combinedClickable(
                    interactionSource = source,
                    indication = null,
                    onLongClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu = true
                    },
                    onClick = open.click,
                )
                // “⋯”的图形对齐右边的页边，能点的范围伸进页边里。
                .padding(start = Spacing.Page, end = 8.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(52.dp)) {
                BookCover(entry.title, "", modifier = open.track, cover = entry.cover?.let { vm.shelf.bookFile(entry.id, it) }, compact = true)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(entry.title, color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, fontFamily = Fonts.Song, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(entry.author?.takeIf { it.isNotBlank() }, entry.format.label).joinToString(" · "),
                    fontSize = TypeScale.Caption,
                    lineHeight = TypeScale.CaptionLine,
                    color = c.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    progressLabel(entry) + freshLabel(entry),
                    fontSize = TypeScale.Footnote,
                    lineHeight = TypeScale.FootnoteLine,
                    color = if (entry.progress != null) c.tint else c.secondary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            Box {
                // 能点的范围 48dp（miuix 的图标按钮默认只有 40dp），图形大小不变。
                IconButton(onClick = { menu = true }, modifier = Modifier.size(48.dp)) {
                    Icon(LingYueIcons.More, contentDescription = "操作", tint = c.secondary)
                }
                BookMenu(entry, vm, menu, dialogs) { menu = false }
            }
        }
        if (rule) Hairline(Modifier.padding(horizontal = Spacing.Page))
    }
    BookDialogs(entry, vm, dialogs)
}

/** 书的操作菜单与对话框，书架和详情页共用。 */
internal class BookDialogState {
    var renaming by mutableStateOf(false)
    var removing by mutableStateOf(false)
    var grouping by mutableStateOf(false)
}

@Composable
private fun BookMenu(entry: BookEntry, vm: AppViewModel, show: Boolean, dialogs: BookDialogState, onDismiss: () -> Unit) {
    // 只留三样：详情 / 分组… / 移除。从原文件刷新、重命名、净化与分章在详情页里。
    val actions = listOf<Pair<String, () -> Unit>>(
        "详情" to { vm.open(Screen.Detail(entry.id)) },
        "分组…" to { dialogs.grouping = true },
        "移除" to { dialogs.removing = true },
    )
    OverlayListPopup(show = show, onDismissRequest = onDismiss) {
        PaperMenu {
            ListPopupColumn {
                actions.forEach { (label, action) ->
                    LingYueMenuItem(label, selected = false) {
                        onDismiss()
                        action()
                    }
                }
            }
        }
    }
}

@Composable
internal fun BookDialogs(entry: BookEntry, vm: AppViewModel, dialogs: BookDialogState, onRemoved: () -> Unit = {}) {
    if (dialogs.grouping) {
        val all by vm.shelf.groups.collectAsStateWithLifecycle()
        var chosen by remember { mutableStateOf(entry.groups.toSet()) }
        var extra by remember { mutableStateOf(listOf<String>()) }
        var newName by remember { mutableStateOf("") }
        GlassDialog(show = true, title = "《${entry.title}》的分组", onDismissRequest = { dialogs.grouping = false }) {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                (all + extra).distinct().forEach { g ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).clickable { chosen = if (g in chosen) chosen - g else chosen + g }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LingYueCheckbox(g in chosen, onClick = { chosen = if (g in chosen) chosen - g else chosen + g })
                        Text(g, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                GroupedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = "新建分组",
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                PillButton(
                    "添加",
                    enabled = newName.isNotBlank(),
                    onClick = {
                        val g = newName.trim()
                        extra = extra + g
                        chosen = chosen + g
                        newName = ""
                    },
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            DialogButtons(
                onDismiss = { dialogs.grouping = false },
                onConfirm = {
                    vm.shelf.setGroups(entry, (all + extra).filter { it in chosen })
                    dialogs.grouping = false
                },
                confirmText = "确定",
            )
        }
    }
    if (dialogs.renaming) {
        var title by remember { mutableStateOf(entry.title) }
        GlassDialog(show = true, title = "重命名", onDismissRequest = { dialogs.renaming = false }) {
            GroupedTextField(value = title, onValueChange = { title = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DialogButtons(
                onDismiss = { dialogs.renaming = false },
                onConfirm = {
                    vm.shelf.rename(entry, title)
                    dialogs.renaming = false
                },
                confirmText = "确定",
            )
        }
    }
    if (dialogs.removing) {
        GlassDialog(
            show = true,
            title = "移除《${entry.title}》",
            summary = "会删除本机副本、阅读进度和书签批注，原文件不受影响。",
            onDismissRequest = { dialogs.removing = false },
        ) {
            DialogButtons(
                onDismiss = { dialogs.removing = false },
                onConfirm = {
                    vm.shelf.remove(entry)
                    dialogs.removing = false
                    onRemoved()
                },
                confirmText = "移除",
                destructive = true,
            )
        }
    }
}

@Composable
private fun ImportDialog(files: List<Library.Picked>, vm: AppViewModel) {
    var merge by remember { mutableStateOf(true) }
    var title by remember { mutableStateOf(suggestTitle(files.map { it.name })) }
    val sorted = remember(files) { files.map { it.name }.sortedWith(BookParser.NaturalOrder) }

    GlassDialog(
        show = true,
        title = "导入 ${files.size} 个文件",
        summary = sorted.take(5).joinToString("\n") + if (sorted.size > 5) "\n……" else "",
        onDismissRequest = vm.imports::dismiss,
    ) {
        ImportModeChoices(files.size, merge) { merge = it }
        if (merge) {
            Text(
                "按章号排序 · 同章以后面的文件为准",
                fontSize = TypeScale.Caption,
                lineHeight = TypeScale.CaptionLine,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 10.dp),
            )
            GroupedTextField(
                value = title,
                onValueChange = { title = it },
                label = "书名",
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            )
        }
        DialogButtons(
            onDismiss = vm.imports::dismiss,
            onConfirm = {
                vm.imports.importBooks(files, merge, title)
            },
            confirmText = "导入",
        )
    }
}

/** 纸页移动直接展示导入后的书架结果；重选当前卡片也会重播一次。 */
@Composable
internal fun ImportModeChoices(fileCount: Int, merge: Boolean, onSelect: (Boolean) -> Unit) {
    var replay by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ImportModeChoice(
            combine = true, selected = merge, replay = replay,
            label = "合成 1 本",
            description = "合成一本书：按章号排序，同一章以后面的文件为准",
            modifier = Modifier.weight(1f),
        ) { replay++; onSelect(true) }
        ImportModeChoice(
            combine = false, selected = !merge, replay = replay,
            label = "分别导入",
            description = "分别导入 $fileCount 本书：每个文件成为一本书",
            modifier = Modifier.weight(1f),
        ) { replay++; onSelect(false) }
    }
}

@Composable
private fun ImportModeChoice(
    combine: Boolean,
    selected: Boolean,
    replay: Int,
    label: String,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = MiuixTheme.colorScheme.primary
    val surface = MiuixTheme.colorScheme.secondaryContainer
    val fill by animateColorAsState(if (selected) lerp(surface, accent, 0.08f) else surface,
        Motion.color(), label = "importModeFill")
    val outline by animateColorAsState(if (selected) accent else MiuixTheme.colorScheme.onSurface.copy(alpha = 0.12f),
        Motion.color(), label = "importModeOutline")
    val shape = RoundedCornerShape(Radius.Large)
    Column(
        modifier
            .heightIn(min = 112.dp)
            .clip(shape)
            .background(fill)
            .border(if (selected) 2.dp else 1.dp, outline, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ImportPaperPreview(combine, selected, replay)
        Text(label, color = if (selected) accent else MiuixTheme.colorScheme.onSurface,
            fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun ImportPaperPreview(combine: Boolean, selected: Boolean, replay: Int) {
    val progress = remember { Animatable(1f) }
    LaunchedEffect(selected, replay, Effects.noMotion) {
        if (selected && !Effects.noMotion) {
            progress.snapTo(0f)
            progress.animateTo(1f, Motion.standard(Motion.MEDIUM))
        } else progress.snapTo(1f)
    }
    val paper = Color(0xFFF7F0E3)
    val ink = Color(0xFF9A8066)
    Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
        repeat(3) { i ->
            val spread = (i - 1) * 31f
            val stacked = (i - 1) * 3f
            val from = if (combine) spread else stacked
            val to = if (combine) stacked else spread
            val x = from + (to - from) * progress.value
            Box(
                Modifier.offset(x = x.dp, y = (i - 1).dp)
                    .width(29.dp).height(43.dp)
                    // 实物封面图的圆角，同生成的封面。
                    .clip(RoundedCornerShape(3.dp))
                    .background(paper)
                    .border(0.5.dp, ink.copy(alpha = 0.28f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 5.dp, vertical = 10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(alpha = 0.55f)))
                    Box(Modifier.width(13.dp).height(1.dp).background(ink.copy(alpha = 0.4f)))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(ink.copy(alpha = 0.4f)))
                }
            }
        }
        if (combine) {
            Box(Modifier.offset(x = (-16).dp).width(3.dp).height(45.dp)
                .graphicsLayer { alpha = progress.value }
                .background(ink.copy(alpha = 0.65f)))
        }
    }
}

/** 取文件名的公共前缀作书名，如“已定正文_第1-5章”“已定正文_第6-10章”→“已定正文”。 */
internal fun suggestTitle(names: List<String>): String {
    val titles = names.map(BookParser::titleOf)
    val prefix = titles.reduce { a, b -> a.commonPrefixWith(b) }
        .trimEnd { it.isDigit() || it in " _-—·.、（(第" }
    return prefix.ifEmpty { titles.first() }
}
