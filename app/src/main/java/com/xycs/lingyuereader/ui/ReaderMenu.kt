package com.xycs.lingyuereader.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookFormat
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.tts.ReadAloudState
import com.xycs.lingyuereader.ui.glass.PaperMenu
import com.xycs.lingyuereader.ui.glass.readerSurface
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup

/** 点正文中间叫出来的菜单：顶上一条（返回、书名、书签、AI、搜索、更多），底下一块（全书进度条、目录、听书、外观、更多）。 */
@Composable
internal fun BoxScope.ReaderMenu(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    place: ReadingPlace,
    entry: BookEntry,
    listening: ReadAloudState?,
    settings: ReaderSettings,
    palette: ReaderPalette,
) {
    val visible = overlays.state.menu
    // 问通知权限的结果要有人接，挂在菜单外面：点了“听书”菜单就收起，菜单里的东西随后就没了。
    val startListening = rememberStartListening(vm, overlays, place)
    AnimatedVisibility(
        visible = visible,
        enter = Effects.enter(slideInVertically(Motion.emphasized(Motion.MEDIUM)) { -it } + fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(slideOutVertically(Motion.exit(Motion.MEDIUM)) { -it } + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.TopCenter),
    ) {
        MenuTopBar(vm, overlays, place, entry, settings, palette)
    }
    AnimatedVisibility(
        visible = visible,
        enter = Effects.enter(slideInVertically(Motion.emphasized(Motion.MEDIUM)) { it } + fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(slideOutVertically(Motion.exit(Motion.MEDIUM)) { it } + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        MenuControls(overlays, place, entry, listening, settings, palette, startListening)
    }
}

/** 从正在读的地方开始听书。 */
@Composable
private fun rememberStartListening(vm: AppViewModel, overlays: ReaderOverlays, place: ReadingPlace): () -> Unit {
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return {
        // 通知栏的控制按钮需要通知权限；不给也能听，只是看不到通知。
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        val pos = place.pos
        vm.voices.start(place.chapterIndex, pos.block.coerceAtLeast(0), pos.char)
        overlays.closeMenu()
    }
}

/** 位置在读着读着变：只在菜单开着时读，关着时不跟着重组。 */
@Composable
private fun MenuTopBar(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    place: ReadingPlace,
    entry: BookEntry,
    settings: ReaderSettings,
    palette: ReaderPalette,
) {
    val marks by vm.marks.all.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    val pos = place.pos
    val bookmarked = marks.bookmarks.any { it.chapterIndex == place.chapterIndex && it.itemIndex == pos.item.coerceAtLeast(HEADER_ITEMS) }
    Row(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .readerSurface(Radius.Full, palette)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { vm.back() }) {
            Icon(LingYueIcons.Back, contentDescription = "返回书架", tint = palette.text)
        }
        Column(Modifier.weight(1f).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(entry.title, color = palette.text, fontSize = TypeScale.Body, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(
                listOfNotNull(entry.author?.takeIf { it.isNotBlank() }, "已读 ${(place.bookFraction * 100).toInt()}%").joinToString(" · "),
                color = palette.secondary,
                fontSize = TypeScale.Micro,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { vm.marks.toggleBookmark(place.chapterIndex, pos.block.coerceAtLeast(0), pos.char) }) {
            Icon(
                if (bookmarked) LingYueIcons.FavoritesFill else LingYueIcons.Favorites,
                contentDescription = if (bookmarked) "删除书签" else "加书签",
                tint = if (bookmarked) palette.accent else palette.text,
            )
        }
        // AI 工具都收在这个星星按钮里：开了 AI 助手、书里有文字时才有。
        if (aiConfig.ready && !entry.format.imageOnly) {
            Box {
                var aiMenu by remember { mutableStateOf(false) }
                IconButton(onClick = { aiMenu = true }) {
                    Icon(LingYueIcons.Sparkle, contentDescription = "AI", tint = palette.text)
                }
                OverlayListPopup(show = aiMenu, alignment = PopupPositionProvider.Align.End, onDismissRequest = { aiMenu = false }) {
                    PaperMenu {
                        ListPopupColumn {
                            val block = pos.block.coerceAtLeast(0)
                            AiMenuItems(
                                onPick = { item ->
                                    aiMenu = false
                                    overlays.closeMenu()
                                    when (item) {
                                        AiMenuItem.RECAP -> vm.ai.startRecap(place.chapterIndex, block, pos.char)
                                        AiMenuItem.ASK_BOOK -> vm.ai.startAskBook(place.chapterIndex, block, pos.char)
                                        AiMenuItem.HISTORY -> overlays.change { openTool(AiTool.HISTORY) }
                                        AiMenuItem.CHARACTERS -> overlays.change { openTool(AiTool.CHARACTERS) }
                                        AiMenuItem.NOTES -> overlays.change { openTool(AiTool.NOTES) }
                                        AiMenuItem.COMPANION -> overlays.change { openTool(AiTool.COMPANION) }
                                        AiMenuItem.TALK -> overlays.change { openTool(AiTool.TALK) }
                                        AiMenuItem.TRANSLATE -> overlays.change { openTool(AiTool.TRANSLATE) }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        IconButton(onClick = { vm.open(Screen.Search(entry.id)) }) {
            Icon(LingYueIcons.Search, contentDescription = "书内搜索", tint = palette.text)
        }
        // 不常用的收进“⋯”：自动滚动 / 自动翻页、净化与分章（乱码、分章不对时用，TXT 和 Markdown 才有）、书籍详情。
        Box {
            var more by remember { mutableStateOf(false) }
            IconButton(onClick = { more = true }) {
                Icon(LingYueIcons.More, contentDescription = "更多", tint = palette.text)
            }
            OverlayListPopup(show = more, alignment = PopupPositionProvider.Align.End, onDismissRequest = { more = false }) {
                PaperMenu {
                    ListPopupColumn {
                        LingYueMenuItem(if (settings.pageMode == PageMode.SCROLL) "自动滚动" else "自动翻页", selected = overlays.state.autoScroll) {
                            more = false
                            overlays.change { startAutoScroll() }
                        }
                        if (entry.format in setOf(BookFormat.TXT, BookFormat.MARKDOWN, BookFormat.MIXED)) {
                            LingYueMenuItem("净化与分章", selected = false) {
                                more = false
                                vm.open(Screen.BookRules(entry.id))
                            }
                        }
                        if (entry.fromWebSource) {
                            LingYueMenuItem("换源", selected = false) {
                                more = false
                                overlays.change { open(ReaderSheet.SwitchSource) }
                            }
                        }
                        LingYueMenuItem("书籍详情", selected = false) {
                            more = false
                            vm.open(Screen.Detail(entry.id))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MenuControls(
    overlays: ReaderOverlays,
    place: ReadingPlace,
    entry: BookEntry,
    listening: ReadAloudState?,
    settings: ReaderSettings,
    palette: ReaderPalette,
    startListening: () -> Unit,
) {
    val pos = place.pos
    Column(
        Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
            .readerSurface(RoundedCornerShape(Radius.XLarge), palette)
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
    ) {
        BookProgress(
            place.content,
            pos.chapter,
            pos.fraction,
            pageLabel = pos.label.takeIf { settings.pageMode != PageMode.SCROLL },
            bookFraction = place.bookFraction,
            palette = palette,
            onPrev = { place.goTo(place.chapterIndex - 1) },
            onNext = { place.goTo(place.chapterIndex + 1) },
        ) { ch, block -> place.jump(ch, block, false) }
        Box(Modifier.padding(horizontal = 4.dp, vertical = 4.dp).fillMaxWidth().height(0.5.dp).background(palette.text.copy(alpha = 0.1f)))
        Row(Modifier.fillMaxWidth()) {
            BarButton("目录", LingYueIcons.ListView, palette, Modifier.weight(1f)) { overlays.change { open(ReaderSheet.Catalog) } }
            BarButton(
                if (listening != null) "听书中" else "听书",
                LingYueIcons.VolumeUp,
                palette,
                Modifier.weight(1f),
                active = listening != null,
                // 漫画、PDF 没有文字可读。
                enabled = !entry.format.imageOnly,
            ) {
                if (listening != null) {
                    overlays.change { open(ReaderSheet.ReadAloud) }
                } else {
                    startListening()
                }
            }
            BarButton("外观", null, palette, Modifier.weight(1f), active = overlays.state.sheet == ReaderSheet.Settings(false)) { overlays.change { open(ReaderSheet.Settings(false)) } }
            // 字体、翻页方式在“外观”里；“更多”直接进其余的设置（排版细调、繁简、点按、护眼、屏幕）。
            BarButton("更多", LingYueIcons.Tune, palette, Modifier.weight(1f), active = overlays.state.sheet == ReaderSheet.Settings(true)) { overlays.change { open(ReaderSheet.Settings(true)) } }
        }
    }
}

@Composable
private fun BarButton(
    label: String,
    icon: ImageVector?,
    palette: ReaderPalette,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val target = when {
        !enabled -> palette.text.copy(alpha = 0.3f)
        active -> palette.accent
        else -> palette.text
    }
    val color by animateColorAsState(target, Motion.color(), label = "barButton")
    val fill by animateColorAsState(palette.accent.copy(alpha = if (active) 0.1f else 0f), Motion.color(), label = "barButtonFill")
    val source = remember { MutableInteractionSource() }
    // 一格：上面图标（“外观”是衬线的 Aa），下面小字；开着的那项底下铺一层淡强调色。
    Column(
        modifier
            .height(60.dp)
            .pressScale(source, 0.94f)
            .clip(RoundedCornerShape(Radius.Large))
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, interactionSource = source, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        } else {
            // “Aa”在这里当图标用，字号按图标大小定。
            Text("Aa", color = color, fontSize = 19.sp, lineHeight = 22.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
        }
        Text(label, color = color, fontSize = TypeScale.Footnote)
    }
}
