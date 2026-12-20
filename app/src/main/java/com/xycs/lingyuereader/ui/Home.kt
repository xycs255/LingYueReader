package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.HomeTab
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost

/** 各页底部要给盖在上面的导航栏让出的高度。纸本的首页底栏不盖内容（五页排在它上面），所以一直是 0；留着给以后浮在内容上的栏用。 */
val LocalTabBarInset = compositionLocalOf { 0.dp }

private val HomeTab.icon
    get() = when (this) {
        HomeTab.Shelf -> LingYueIcons.Notes
        HomeTab.Write -> LingYueIcons.Write
        HomeTab.Vocabulary -> LingYueIcons.Translate
        HomeTab.Stats -> LingYueIcons.Months
        HomeTab.Me -> LingYueIcons.ContactsCircle
    }

/** 底栏本身的高（不算系统导航条）：图标、字、选中的小朱点。 */
private val TabBarHeight = 58.dp

/** 导航栏占的高度：栏高加系统导航条。 */
@Composable
private fun tabBarInset(): Dp =
    TabBarHeight + WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding()

/** 首页：书架、写作、生词本、统计、我的五页，底部是贴底的纸色导航栏。 */
@Composable
fun HomeScreen(vm: AppViewModel) {
    val tab by vm.homeTab.collectAsStateWithLifecycle()
    // 不在书架页时，返回键先回书架。
    BackHandler(enabled = tab != HomeTab.Shelf) { vm.selectTab(HomeTab.Shelf) }

    val pager = rememberPagerState(initialPage = tab.ordinal) { HomeTab.entries.size }
    LaunchedEffect(tab) {
        // 换页直接到：五页是平级的，不从中间几页滑过去（一屏只让一处动：底栏的小朱点）。
        if (pager.currentPage != tab.ordinal) pager.scrollToPage(tab.ordinal)
    }

    // 外层 Scaffold：各页里弹出的对话框、菜单都挂到最外层 Scaffold 上，画在导航栏之上，不会被它挡住按钮。
    Scaffold(
        bottomBar = {
            ProvideGroupedColors {
                PaperTabBar(
                    items = HomeTab.entries.map { it.label to it.icon },
                    selectedIndex = tab.ordinal,
                    onSelect = { vm.selectTab(HomeTab.entries[it]) },
                )
            }
        },
        // 各页自己处理状态栏等边距；导航栏让出的高度由 LocalTabBarInset 告诉各页。
        contentWindowInsets = WindowInsets(0),
        // 各页弹出的菜单、对话框画在这里，拿不到各页里提供的配色：宿主这里按主题补一套设置页配色。
        popupHost = { ProvideGroupedColors { MiuixPopupHost() } },
    ) { _ ->
        // 纸本底栏不透明，后面没有要透出来的内容：五页直接排在底栏上面，不再垫到它底下（滚到底、点最下一行都不会被它挡住）。
        // 各页读 LocalTabBarInset 让出的高度因此是 0。
        CompositionLocalProvider(LocalTabBarInset provides 0.dp) {
            HorizontalPager(
                state = pager,
                // 左右滑动留给书架分组标签和统计图；换页只靠导航栏。
                userScrollEnabled = false,
                modifier = Modifier.fillMaxSize().padding(bottom = tabBarInset()),
            ) { page ->
                // 提示条只画在当前这一页上（预先排好的相邻页不画）。
                SnackbarSlot(active = page == pager.currentPage) {
                    when (HomeTab.entries[page]) {
                        HomeTab.Shelf -> ShelfScreen(vm)
                        HomeTab.Write -> WritingHomeScreen(vm)
                        HomeTab.Vocabulary -> VocabularyScreen(vm)
                        HomeTab.Stats -> StatsScreen(vm)
                        HomeTab.Me -> MeScreen(vm)
                    }
                }
            }
            // 上次闪退了、还没问过：问一次要不要复制错误信息（对话框要挂在这个 Scaffold 的弹层上）。
            CrashPrompt(vm)
        }
    }
}

/**
 * 底部导航：五个标签平分一行，顶上一道 0.5dp 细线，纸色不透明底。
 * 每个标签是 24dp 细线图标和 11sp 的字；选中的墨色、粗一点，没选中的次墨；选中的下面一个 4dp 的小朱点，
 * 换标签时朱点用标准缓动 [Motion.SHORT] 滑过去（减少动效时直接到），字色 [Motion.color] 渐变。读屏是一组标签页。
 */
@Composable
internal fun PaperTabBar(items: List<Pair<String, ImageVector>>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val c = LocalGroupedColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(c.background)
            .hairlineTop(c.separator)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(TabBarHeight).padding(horizontal = 8.dp)) {
            val cell = maxWidth / items.size
            val density = LocalDensity.current
            val cellPx = with(density) { cell.toPx() }
            // 按住底栏左右拖：小朱点跟着手指走，松手停在哪格就换到哪页（以前液态玻璃底栏的手势，换成纸本照旧能用）。
            var dragX by remember { mutableStateOf<Float?>(null) }
            val currentSelect by rememberUpdatedState(onSelect)
            val drag = Modifier.pointerInput(items.size, cellPx) {
                detectHorizontalDragGestures(
                    onDragStart = { dragX = it.x },
                    onDragEnd = {
                        dragX?.let { x -> currentSelect((x / cellPx).toInt().coerceIn(0, items.size - 1)) }
                        dragX = null
                    },
                    onDragCancel = { dragX = null },
                ) { change, amount ->
                    change.consume()
                    dragX = ((dragX ?: change.position.x) + amount).coerceIn(0f, cellPx * items.size - 1f)
                }
            }
            Row(Modifier.fillMaxSize().then(drag).selectableGroup()) {
                items.forEachIndexed { i, (label, icon) ->
                    val selected = i == selectedIndex
                    val color by animateColorAsState(if (selected) c.label else c.secondary, Motion.color(), label = "tabColor")
                    val source = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .pressScale(source, 0.95f)
                            .selectable(selected = selected, interactionSource = source, indication = null, role = Role.Tab) { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
                        Spacer(Modifier.height(3.dp))
                        Text(
                            label,
                            color = color,
                            fontSize = TypeScale.Micro,
                            lineHeight = TypeScale.MicroLine,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                        )
                        // 给小朱点留的地方（朱点画在上面一层，换标签时滑过去）。
                        Spacer(Modifier.height(7.dp))
                    }
                }
            }
            // 选中标签下面的小朱点：跟着选中的那一格走。
            val target = dragX?.let { with(density) { it.toDp() } - 2.dp } ?: (cell * selectedIndex + cell / 2 - 2.dp)
            val dotX by animateDpAsState(
                target,
                // 拖着时贴着手指，不追；松手、点选时才用标准缓动滑过去。
                if (Effects.noMotion || dragX != null) snap() else Motion.standard(Motion.SHORT),
                label = "tabDot",
            )
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset(x = dotX, y = (-6).dp)
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(c.tint),
            )
        }
    }
}
