package com.xycs.lingyuereader.ui.glass

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.xycs.lingyuereader.ui.AppSnackbar
import com.xycs.lingyuereader.ui.AppSnackbarHost
import com.xycs.lingyuereader.ui.Effects
import com.xycs.lingyuereader.ui.LocalAppSnackbar
import com.xycs.lingyuereader.ui.SnackbarClaimed
import com.xycs.lingyuereader.ui.Fonts
import com.xycs.lingyuereader.ui.ProvideGroupedColorsValue
import com.xycs.lingyuereader.ui.Radius
import com.xycs.lingyuereader.ui.ReaderPalette
import com.xycs.lingyuereader.ui.Spacing
import com.xycs.lingyuereader.ui.TypeScale
import com.xycs.lingyuereader.ui.contrastRatio
import com.xycs.lingyuereader.ui.currentGroupedColorsOrNull
import com.xycs.lingyuereader.ui.currentGroupedColorsOrTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.layout.DialogDefaults
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.utils.MiuixPopupUtils.Companion.MiuixPopupHost
import top.yukonga.miuix.kmp.utils.PressFeedbackType

/*
 * 浮层和页面骨架，纸本的样子（docs/ui.md）：不透明的纸色底、0.5dp 细线描边，不模糊、不折射、不投影。
 * 以前这里是液态玻璃（取样背后的内容做模糊和折射），改版后去掉了；对话框、底部面板还叫 GlassDialog、GlassSheet，
 * 只是为了不动三十来处调用。
 */

/** 浮层的细线色：页面配色里的分隔线；在纸底上太淡（自选的深色面板）时往字色提一点。 */
private fun edgeOn(background: Color, line: Color, ink: Color): Color =
    if (contrastRatio(line, background) >= 1.15f) line else lerp(line, ink, 0.25f)

/**
 * 页面骨架：miuix 的 Scaffold，纸色底；本页弹出的对话框、面板、菜单挂在这里的弹层宿主上。
 * 顶栏用 [com.xycs.lingyuereader.ui.PageTopBar] / [com.xycs.lingyuereader.ui.SubPageTopBar]，自己是不透明的纸色。
 * 提示条：每一页都画根部那一个队列（[AppSnackbarHost]），放在底栏上面；[snackbar] 只给单独摆的页面（测试）指定宿主用。
 */
@Composable
fun PaperScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbar: AppSnackbar? = null,
    containerColor: Color = MiuixTheme.colorScheme.surface,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
    content: @Composable (PaddingValues) -> Unit,
) {
    val host = snackbar ?: LocalAppSnackbar.current
    Scaffold(
        modifier = modifier,
        topBar = topBar,
        bottomBar = bottomBar,
        snackbarHost = { AppSnackbarHost(host) },
        containerColor = containerColor,
        contentWindowInsets = contentWindowInsets,
        popupHost = { MiuixPopupHost() },
        content = { padding -> SnackbarClaimed { content(padding) } },
    )
}

/** 下拉菜单：底由 miuix 的弹出列表画（浅纸色、圆角，不带阴影），这里只包一层，留着统一的入口。 */
@Composable
fun PaperMenu(content: @Composable () -> Unit) {
    Box { content() }
}

/**
 * 阅读页里浮着的控件（菜单栏、控制条、选字操作条）：书页配色的不透明底（[ReaderPalette.bar]）、一道细线描边，不投影。
 * 墨水屏上描 1dp 的字色边、底用书页色，灰阶下也分得出。
 */
fun Modifier.readerSurface(shape: CornerBasedShape, palette: ReaderPalette): Modifier = if (Effects.reduced) {
    border(1.dp, palette.text, shape).background(palette.background, shape).clip(shape)
} else this
    .background(palette.bar, shape)
    .border(Spacing.Hairline, palette.text.copy(alpha = 0.14f), shape)
    .clip(shape)

/**
 * 对话框：手机上贴着屏幕底部弹出，纸色底、细线描边。
 * 内容画在最外层的弹层宿主里，拿不到这里的 CompositionLocal：调用处的设置页配色（没有就按主题现算）先取下来，在对话框里重新提供。
 * 减少动效时换成直接出现、直接消失的 [StillDialog]。压暗用配色里的 windowDimming（浅色 24% 的墨）。
 */
@Composable
fun GlassDialog(
    show: Boolean,
    title: String? = null,
    summary: String? = null,
    onDismissRequest: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val grouped = currentGroupedColorsOrTheme()
    val inner: @Composable () -> Unit = { ProvideGroupedColorsValue(grouped, content) }
    if (Effects.noMotion) {
        StillDialog(show, title, summary, onDismissRequest, grouped.background, grouped.separator, grouped.label, grouped.secondary, inner)
        return
    }
    // 对话框的圆角比卡片大一档：贴底弹出的一整块，和底部面板是一类。
    val shape = RoundedCornerShape(DIALOG_RADIUS)
    OverlayDialog(
        show = show,
        modifier = Modifier.testTag(DIALOG_TEST_TAG).border(Spacing.Hairline, edgeOn(grouped.background, grouped.separator, grouped.label), shape),
        backgroundColor = grouped.background,
        cornerRadius = DIALOG_RADIUS,
        onDismissRequest = onDismissRequest,
    ) {
        DialogHeading(title, summary, grouped.label, grouped.secondary)
        inner()
    }
}

/** 对话框的标题（宋体 20/28 半粗）和说明（次墨 15/22），居中；自己排，不用 miuix 的黑体标题。 */
@Composable
private fun DialogHeading(title: String?, summary: String?, titleColor: Color, summaryColor: Color) {
    if (title != null) {
        Text(
            title,
            color = titleColor,
            style = TypeScale.title,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).semantics { heading() },
        )
    }
    if (summary != null) {
        Text(
            summary,
            color = summaryColor,
            fontSize = TypeScale.Body,
            lineHeight = TypeScale.BodyLine,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        )
    }
}

/** 对话框、底部面板的圆角。 */
private val DIALOG_RADIUS = 24.dp

/** 对话框、底部面板那一块的测试标签：界面测试只在对话框里找字（ComposeUi.inDialog），只加语义，不影响显示。 */
const val DIALOG_TEST_TAG = "glass-dialog"

/**
 * 不动的对话框：减少动效时用。miuix 的对话框没有关动画的开关（进出场写死在 OverlayDialog 里，只认 show），
 * 换成系统对话框窗口、关掉窗口动画：直接出现、直接消失，点外面或按返回就关。纸色底、细线描边，
 * 边距照 miuix 的对话框，标题和说明同 [DialogHeading]。
 */
@Composable
private fun StillDialog(
    show: Boolean,
    title: String?,
    summary: String?,
    onDismissRequest: (() -> Unit)?,
    background: Color,
    line: Color,
    titleColor: Color,
    summaryColor: Color,
    content: @Composable () -> Unit,
) {
    if (!show) return
    val dismiss = { onDismissRequest?.invoke(); Unit }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setWindowAnimations(0)
            window?.setDimAmount(0f)
        }
        val outside = DialogDefaults.outsideMargin
        val inside = DialogDefaults.insideMargin
        val shape = RoundedCornerShape(DIALOG_RADIUS)
        Box(
            Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.windowDimming)
                .clickable(interactionSource = null, indication = null, onClick = dismiss)
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))
                .padding(horizontal = outside.width, vertical = outside.height),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .testTag(DIALOG_TEST_TAG)
                    .widthIn(max = DialogDefaults.MaxWidth)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(background)
                    .border(Spacing.Hairline, line, shape)
                    .clickable(interactionSource = null, indication = null) {}
                    .padding(horizontal = inside.width, vertical = inside.height),
            ) {
                DialogHeading(title, summary, titleColor, summaryColor)
                content()
            }
        }
    }
}

/**
 * 底部面板：不透明的 [background]（阅读页传书页配色）、顶上一道细线描边，标题用宋体。
 * 进出场是 miuix 写死的（改不了时长和缓动）；墨水屏 / 省电时换成直接出现、直接消失的 [StillSheet]。
 */
@Composable
fun GlassSheet(
    show: Boolean,
    title: String? = null,
    background: Color = MiuixTheme.colorScheme.background,
    onDismissRequest: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val radius = DIALOG_RADIUS
    // 阅读面板的底色可以独立于应用主题；内置标题和拖动条也须按书页深浅配色。
    val mode = if (background.luminance() < 0.5f) ColorSchemeMode.Dark else ColorSchemeMode.Light
    val controller = remember(mode) { ThemeController(colorSchemeMode = mode) }
    val preferredTitle = if (mode == ColorSchemeMode.Dark) Color(0xFFD8CEBC) else Color(0xFF25201A)
    val titleColor = if (contrastRatio(preferredTitle, background) >= 4.5f) preferredTitle
        else listOf(Color.Black, Color.White).maxBy { contrastRatio(it, background) }
    val line = edgeOn(background, titleColor.copy(alpha = 0.14f).compositeOn(background), titleColor)
    // 面板也画在最外层的宿主里：调用处提供了设置页配色就带进去；没提供时不补（阅读页的面板在内容里自己提供书页配色）。
    val grouped = currentGroupedColorsOrNull()
    val body: @Composable () -> Unit = if (grouped == null) content else ({ ProvideGroupedColorsValue(grouped, content) })
    val sheetTitle: @Composable () -> Unit = {
        if (title != null) {
            Text(
                title,
                color = titleColor,
                fontSize = TypeScale.Headline,
                fontFamily = Fonts.Song,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
            )
        }
    }
    MiuixTheme(controller = controller) {
        if (Effects.reduced) {
            // 墨水屏 / 省电：miuix 的面板没有关动画的开关，换成一个直接出现、直接消失的面板。
            StillSheet(show, background, line, radius, onDismissRequest) {
                sheetTitle()
                body()
            }
            return@MiuixTheme
        }
        val shape = RoundedCornerShape(topStart = radius, topEnd = radius)
        OverlayBottomSheet(
            show = show,
            title = null,
            modifier = Modifier.testTag(DIALOG_TEST_TAG).border(Spacing.Hairline, line, shape),
            backgroundColor = background,
            cornerRadius = radius,
            dragHandleColor = lerp(background, titleColor, 0.28f),
            // 面板左右只留 4dp：面板里自己排的内容（各留 12–16dp）离屏幕边 16–20dp。
            insideMargin = DpSize(4.dp, 0.dp),
            onDismissRequest = onDismissRequest,
        ) {
            sheetTitle()
            // miuix 在拖动条下面给（这里没用的）内置标题留了 18dp，往上收回来，标题栏紧贴拖动条。
            Box(Modifier.pullUp(18.dp)) { body() }
        }
    }
}

/** 半透明色叠在 [background] 上的实际颜色。 */
private fun Color.compositeOn(background: Color): Color = lerp(background, copy(alpha = 1f), alpha)

/** 往上挪 [by]，并且不占那段高度。 */
private fun Modifier.pullUp(by: Dp): Modifier = layout { measurable, constraints ->
    val pull = by.roundToPx()
    val placeable = measurable.measure(constraints)
    layout(placeable.width, (placeable.height - pull).coerceAtLeast(0)) { placeable.place(0, -pull) }
}

/** 不动的底部面板：没有滑入滑出，点面板外面或按返回就关。 */
@Composable
private fun StillSheet(
    show: Boolean,
    background: Color,
    line: Color,
    radius: Dp,
    onDismissRequest: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    if (!show) return
    val dismiss = { onDismissRequest?.invoke(); Unit }
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // 对话框窗口自带的淡入淡出也关掉。
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            window?.setWindowAnimations(0)
            window?.setDimAmount(0f)
        }
        val shape = RoundedCornerShape(topStart = radius, topEnd = radius)
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(MiuixTheme.colorScheme.windowDimming)
                .clickable(interactionSource = null, indication = null, onClick = dismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .testTag(DIALOG_TEST_TAG)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .heightIn(max = maxHeight * 0.92f)
                    .clip(shape)
                    .background(background)
                    .border(Spacing.Hairline, line, shape)
                    .clickable(interactionSource = null, indication = null) {}
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(start = 4.dp, end = 4.dp, top = 16.dp, bottom = 16.dp),
            ) { content() }
        }
    }
}

/** 卡片：浅纸色、18dp 圆角，不投影；参数同 miuix 的 Card。 */
@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = Radius.Large,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        cornerRadius = cornerRadius,
        insideMargin = insideMargin,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
        content = content,
    )
}

/** 可点的卡片，参数同 miuix 的 Card。 */
@Composable
fun PaperCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = Radius.Large,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    pressFeedbackType: PressFeedbackType = PressFeedbackType.None,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier,
        cornerRadius = cornerRadius,
        insideMargin = insideMargin,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceContainer),
        pressFeedbackType = pressFeedbackType,
        onClick = onClick,
        onLongPress = onLongPress,
        content = content,
    )
}
