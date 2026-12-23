package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.ui.graphics.Shape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.xycs.lingyuereader.ai.SuggestKind
import com.xycs.lingyuereader.ui.glass.PaperMenu
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SliderDefaults
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.MiuixTheme

/*
 * 共用组件，纸本的样子（docs/ui.md）：一张纸、一种墨、一点朱红。层次靠纸色深浅（纸 → 浅纸 → 白）和 0.5dp 细线，不用阴影。
 * - 一组选项放在一张 18dp 圆角的浅纸卡片里，行间一道细线，卡片离屏幕边 20dp，组间留白；
 * - 组名是卡片上方的次墨小字（[SectionHeader]），解释是卡片下方的次墨说明；
 * - 一行：左边名字（下面可有说明），右边当前值和小箭头；
 * - 一页只有一个墨色的主按钮（[PrimaryButton]），次要的描边（[OutlineButton]、[PillButton]）；开关、勾选也是墨色；
 * - 强调色（朱，或 Monet / 自选强调色）只留给要你决定的地方：链接、必改、选中、进度；阅读页的面板跟随书页。
 */

// ---------- 尺寸 token ----------

/**
 * 字号：纸本的字号阶梯（docs/ui.md），页面只引用这里，不直接写数字。
 * 每档配一个行高（`…Line`），多行的说明、正文用它；单行的不必写行高。
 * 宋体的几档（[PageTitle]、[Title]、[Prose]）和楷体的 [Note] 配好了字体，用 [pageTitle] 这些 TextStyle 最省事。
 * 读书正文、编辑器正文、生成的封面这些按书页或设置算字号的不在这里。
 */
internal object TypeScale {
    /** 大数字（今天读了多少、今天写了多少）、查词的词头：宋体。 */
    val Display = 40.sp
    val DisplayLine = 48.sp
    /** 页面标题（书架、写作……）：宋体 30/38 半粗。 */
    val PageTitle = 30.sp
    val PageTitleLine = 38.sp
    /** 大封面旁边的书名：宋体 26/34 半粗，比页面标题小一号。 */
    val BookTitle = 26.sp
    val BookTitleLine = 34.sp
    /** 区块标题、二级页标题、书名、卡片里的大字：宋体 20/28 半粗。 */
    val Title = 20.sp
    val TitleLine = 28.sp
    /** 面板标题、步进器的数字。 */
    val Headline = 17.sp
    val HeadlineLine = 24.sp
    /** 列表主文、按钮、输入框：黑体 15/22。 */
    val Body = 15.sp
    val BodyLine = 22.sp
    /** 说明、当前值、组名：黑体 13/20。 */
    val Caption = 13.sp
    val CaptionLine = 20.sp
    /** 标注（行下面的小字、标签、“3 分钟前保存”）：黑体 12/17。 */
    val Footnote = 12.sp
    val FootnoteLine = 17.sp
    /** 底栏、图标下的小字。 */
    val Micro = 11.sp
    val MicroLine = 14.sp

    /** 正文（书里的话、草稿、引文）：宋体 17/30。 */
    val Prose = 17.sp
    val ProseLine = 30.sp
    /** 旁批（AI 说的话、批注、审读意见）：楷体 15/24。 */
    val Note = 15.sp
    val NoteLine = 24.sp

    /** 组名的字距：0.08 字宽，小字疏一点像书眉。 */
    val HeaderTracking = 0.08.em

    val pageTitle = TextStyle(fontFamily = Fonts.Song, fontSize = PageTitle, lineHeight = PageTitleLine, fontWeight = FontWeight.SemiBold, letterSpacing = 0.04.em)
    val bookTitle = TextStyle(fontFamily = Fonts.Song, fontSize = BookTitle, lineHeight = BookTitleLine, fontWeight = FontWeight.SemiBold)
    val title = TextStyle(fontFamily = Fonts.Song, fontSize = Title, lineHeight = TitleLine, fontWeight = FontWeight.SemiBold)
    val display = TextStyle(fontFamily = Fonts.Song, fontSize = Display, lineHeight = DisplayLine, fontWeight = FontWeight.SemiBold)
    val prose = TextStyle(fontFamily = Fonts.Song, fontSize = Prose, lineHeight = ProseLine)
    val note = TextStyle(fontFamily = Fonts.Kai, fontSize = Note, lineHeight = NoteLine)
}

/**
 * 圆角：大卡片 [Large] 18，小块 [Medium] 12，按钮和标签全圆（[Full]）。
 * 细进度条、竖线这类两头圆的也用 [Full]（或 CircleShape）；生成的封面、迷你书页、印章这些画出来的小图另算，各在原处注明。
 */
internal object Radius {
    /** 行首图标块、细小的格子。 */
    val Small = 8.dp
    /** 小块：统计小格、工具格、输入框、引文。 */
    val Medium = 12.dp
    /** 大卡片、分组。 */
    val Large = 18.dp
    /** 浮层面板、侧栏、底部浮块。 */
    val XLarge = 20.dp
    /** 两头全圆：按钮、标签、胶囊、细进度条、圆钮。 */
    val Full: RoundedCornerShape = RoundedCornerShape(50)
}

/** 间距：4 的倍数；页边 20，卡片里 16，区块之间 24（docs/ui.md）。 */
internal object Spacing {
    val Page = 20.dp
    val Card = 16.dp
    val Section = 24.dp
    /** 细线的粗细。 */
    val Hairline = 0.5.dp
}

/** 设置页的配色，取自 miuix 的配色方案；[tint] 是强调色（选中、链接、开关、滑块）。 */
@Immutable
internal data class GroupedColors(
    val background: Color,
    val cell: Color,
    val pressed: Color,
    val separator: Color,
    val label: Color,
    val secondary: Color,
    val tertiary: Color,
    /** 分段控件的底槽、胶囊按钮的底。 */
    val fill: Color,
    /** 分段控件选中的那一格。 */
    val segment: Color,
    val tint: Color,
    /** 强调色底上的字和图标（主按钮、选中的胶囊）。 */
    val onTint: Color,
    /** 标在字上、图上要和强调色分得开的“坏”（错字划线、没同步的点、删掉的字）；和强调色太近时转过色相。按钮和文字用 [danger]。 */
    val destructive: Color,
    /** 提醒、该处理了（卡片底上的小字也读得清，≥ 4.5:1）。 */
    val warning: Color,
    /** 完成、通过（同上）。 */
    val success: Color,
    val switchOn: Color,
    val dark: Boolean,
    /** 墨：唯一的实心主按钮、开着的开关、勾上的勾选框（纸本里强调色只留给“要你决定”的地方）。 */
    val ink: Color = label,
    /** 墨色底上的字（纸色）。 */
    val onInk: Color = background,
    /** 次要按钮、标签的 0.5dp 描边，开关关着的轨道。 */
    val outline: Color = separator,
    /** 朱浅：选中行、待处理的底。 */
    val accentSoft: Color = tint.copy(alpha = 0.12f),
    /** 第三层（白）：卡片里的引文、分段控件选中的那格。 */
    val raised: Color = cell,
    /** 进度条、热力图的底槽。 */
    val track: Color = fill,
    /** 删除的按钮、菜单项、出错的说明：正红。和朱挨得近也不转色相——这些地方有字、有图标、有描边，不靠颜色分。 */
    val danger: Color = destructive,
    /** 卡片的描边：墨水屏上卡片和页面一样白，靠这道黑线分；平时没有。 */
    val cardEdge: Color = Color.Transparent,
) {
    /** 分段控件选中格上的字：墨色，在 [segment] 上不够 4.5:1 时往黑或白里调到够。 */
    val segmentLabel: Color = label.readableOn(listOf(segment))

    /** 分段控件没选中的字：次要色，在底槽 [fill] 上同样调到够 4.5:1。 */
    val segmentIdle: Color = secondary.readableOn(listOf(fill))
}

/**
 * 提醒、成功的基准色：提醒用纸本的赭（建议、提醒），成功是浅色深一些、深色亮一些的绿；实际取值再按卡片底调到够对比度。
 * 深色的两种降了饱和度（以前是 iOS 的 #FF9F0A、#30D158，在暖墨底上太艳，定稿方块、进度条一片荧光绿），
 * 明度照旧够 4.5:1。
 */
private val WarningLight = PaperTokens.Light.ochre
internal val WarningDark = PaperTokens.Dark.ochre
private val SuccessLight = Color(0xFF15803D)
internal val SuccessDark = Color(0xFF5FBF7A)

/** 正红：删除、出错（[GroupedColors.danger]），用的时候再按卡片底调到够对比度。 */
private val DangerLight = Color(0xFFA8171C)
private val DangerDark = Color(0xFFF15B4F)

/**
 * 删除色、提醒色：和强调色太像（朱砂和正红、琥珀和橙）时转开一点色相，提醒色还要和删除色分开，
 * 免得删除键像主操作、几类写作建议分不出来（见 [distinctFrom]）。提醒色再调到在 [cards] 上读得清。
 */
private fun semanticColors(red: Color, orange: Color, tint: Color, cards: List<Color>): Pair<Color, Color> {
    val destructive = red.distinctFrom(listOf(tint), cards)
    return destructive to orange.distinctFrom(listOf(tint, destructive), cards).readableOn(cards)
}

internal fun Colors.grouped(tint: Color, dark: Boolean): GroupedColors {
    val cards = listOf(surfaceContainer, surface)
    val (destructive, warning) = semanticColors(error, if (dark) WarningDark else WarningLight, tint, cards)
    return GroupedColors(
        background = surface,
        cell = surfaceContainer,
        // 按下的底比卡片深一点点，浅纸、墨夜上都看得出。
        pressed = lerp(surfaceContainer, onSurface, if (dark) 0.08f else 0.06f),
        separator = dividerLine,
        label = onSurface,
        secondary = onSurfaceVariantSummary,
        tertiary = onSurfaceVariantActions,
        fill = secondaryContainer,
        // 选中格比底槽亮一档：浅色是白（第三层），深色往字色提一点。不用深色的 secondary——纸本里它是浅米色，
        // 拿来垫字只有 1.1:1；Monet 深色的 secondary 也是浅色。
        segment = if (dark) lerp(secondaryContainer, onSurface, 0.08f) else surfaceContainerHigh,
        tint = tint,
        // miuix 自己配的 onPrimary 保留品牌对比；很浅的自选强调色则在黑白里挑可读字色。
        onTint = if (tint == primary && contrastRatio(onPrimary, tint) >= 3f) onPrimary else contentColorOn(tint),
        destructive = destructive,
        warning = warning,
        success = (if (dark) SuccessDark else SuccessLight).readableOn(cards),
        switchOn = onSurface,
        dark = dark,
        ink = onSurface,
        onInk = surface,
        outline = outline,
        // 配色自带的强调色容器（纸本是朱浅）；页面配了别的强调色时按它调一块淡底。
        accentSoft = if (tint == primary) primaryContainer else lerp(surface, tint, if (dark) 0.18f else 0.10f),
        raised = surfaceContainerHigh,
        track = surfaceContainerHighest,
        danger = (if (dark) DangerDark else DangerLight).readableOn(cards),
    )
}

/** 不在 Compose 里时（比如给面板定底色）用默认纸色方案。[elevated] 保留给浮在页面上的面板，配色相同。 */
@Suppress("UNUSED_PARAMETER")
internal fun groupedColors(dark: Boolean, tint: Color, elevated: Boolean = false): GroupedColors =
    paperAppColors(dark).grouped(tint, dark)

/**
 * 阅读页面板的配色：从书页配色调出来，不用 miuix 的冷灰和纯黑——纸白页上的面板是暖白，墨夜页上是深褐。
 * 面板底比书页稍亮一点（浮在页面上），卡片再亮一点；文字用书页的字色和次要色。
 */
internal fun readerGroupedColors(palette: ReaderPalette, tint: Color): GroupedColors {
    val dark = palette.background.luminance() < 0.5f
    if (palette == Effects.eInkPalette(dark)) return eInkGroupedColors(dark)
    val bg = palette.background
    fun up(c: Color, f: Float) = lerp(c, Color.White, f)
    return if (dark) {
        val sheet = up(bg, 0.05f)
        val cell = up(bg, 0.10f)
        val (destructive, warning) = semanticColors(Color(0xFFF15B4F), WarningDark, tint, listOf(cell, sheet))
        GroupedColors(
            background = sheet,
            cell = cell,
            pressed = up(cell, 0.07f),
            separator = palette.text.copy(alpha = 0.10f),
            label = palette.text,
            // 深底上次要字再提亮一点，小字也够 4.5:1。
            secondary = lerp(palette.secondary, palette.text, 0.3f),
            tertiary = palette.text.copy(alpha = 0.38f),
            fill = up(bg, 0.08f),
            segment = up(bg, 0.20f),
            tint = tint,
            // 书页的强调色有深有浅（朱砂配白字，琥珀、灰蓝配深字），按对比度挑。
            onTint = contentColorOn(tint),
            destructive = destructive,
            warning = warning,
            success = SuccessDark.readableOn(listOf(cell, sheet)),
            switchOn = palette.text,
            dark = true,
            // 描边、关着的开关轨道用不透明的颜色：半透明的叠在书页上，深浅跟着底变。
            outline = lerp(cell, palette.text, 0.3f),
            accentSoft = lerp(sheet, tint, 0.18f),
            raised = up(cell, 0.06f),
            track = lerp(cell, palette.text, 0.16f),
            danger = DangerDark.readableOn(listOf(cell, sheet)),
        )
    } else {
        val sheet = up(bg, 0.45f)
        val cell = up(bg, 0.88f)
        // 纸白、宣黄、竹青的面板底各不相同，提醒色调到在卡片和面板底上都够 4.5:1。
        val (destructive, warning) = semanticColors(Color(0xFFD9412F), WarningLight, tint, listOf(cell, sheet))
        GroupedColors(
            background = sheet,
            cell = cell,
            pressed = lerp(cell, palette.text, 0.06f),
            separator = palette.text.copy(alpha = 0.10f),
            label = palette.text,
            secondary = palette.secondary,
            tertiary = palette.text.copy(alpha = 0.36f),
            fill = lerp(sheet, palette.text, 0.06f),
            segment = cell,
            tint = tint,
            onTint = contentColorOn(tint),
            destructive = destructive,
            warning = warning,
            success = SuccessLight.readableOn(listOf(cell, sheet)),
            switchOn = palette.text,
            dark = false,
            outline = lerp(cell, palette.text, 0.24f),
            accentSoft = lerp(sheet, tint, 0.10f),
            raised = Color.White,
            track = lerp(cell, palette.text, 0.12f),
            danger = DangerLight.readableOn(listOf(cell, sheet)),
        )
    }
}

/**
 * 墨水屏的配色：只有黑、白和两种灰（次要字、进度的底槽）。卡片和页面一样白，靠一道黑线分；选中的是黑底白字。
 * [dark] 是黑底白字的那一套。
 */
internal fun eInkGroupedColors(dark: Boolean): GroupedColors {
    val paper = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color.Black
    val soft = if (dark) Color(0xFFCCCCCC) else Color(0xFF333333)
    val track = if (dark) Color(0xFF555555) else Color(0xFFC4C4C4)
    return GroupedColors(
        background = paper, cell = paper, pressed = track, separator = ink, label = ink, secondary = soft,
        tertiary = if (dark) Color(0xFF999999) else Color(0xFF666666),
        fill = lerp(paper, ink, 0.1f), segment = ink, tint = ink, onTint = paper, destructive = ink, warning = ink, success = ink,
        switchOn = ink, dark = dark, ink = ink, onInk = paper, outline = ink, accentSoft = lerp(paper, ink, 0.12f),
        raised = paper, track = track, danger = ink, cardEdge = ink,
    )
}

/** 阅读页里的面板用 [readerGroupedColors]。 */
@Composable
internal fun ProvideReaderColors(palette: ReaderPalette, tint: Color, content: @Composable () -> Unit) {
    val colors = remember(palette, tint) { readerGroupedColors(palette, tint) }
    ProvideGroupedColorsValue(colors, content)
}

/**
 * 设置页配色。没有默认值：在 [ProvideGroupedColors] / [ProvideReaderColors] 外面读会直接报错——
 * 以前默认给一套浅色，深色模式下读到它也不报错，黑字画在深灰卡片上、强调色固定成蓝色。
 */
internal val LocalGroupedColors = staticCompositionLocalOf<GroupedColors> {
    error("LocalGroupedColors 没有提供：在 ProvideGroupedColors / ProvideReaderColors 里面读（弹层的内容画在最外层宿主里，要在调用处读好再传进去）")
}

/** 外面有没有提供 [LocalGroupedColors]：弹层要把调用处的配色带进宿主时用。 */
private val LocalGroupedColorsProvided = staticCompositionLocalOf { false }

/** 调用处提供的配色；没有提供时为 null（不报错）。 */
@Composable
internal fun currentGroupedColorsOrNull(): GroupedColors? = if (LocalGroupedColorsProvided.current) LocalGroupedColors.current else null

/** 直接提供一套配色（同时记下“已经提供过”）。 */
@Composable
internal fun ProvideGroupedColorsValue(colors: GroupedColors, content: @Composable () -> Unit) {
    val selection = remember(colors) { selectionColors(colors.tint, colors.background) }
    CompositionLocalProvider(
        LocalGroupedColors provides colors, LocalGroupedColorsProvided provides true, LocalTextSelectionColors provides selection, content = content,
    )
}

/**
 * 调用处的配色；外面没有提供时按当前 miuix 主题现算一套。
 * 对话框、面板、菜单的内容画在最外层的弹层宿主里，拿不到调用处的 CompositionLocal，
 * 要在调用处取好（[com.xycs.lingyuereader.ui.glass.GlassDialog] 这样做），再在弹层里用 [ProvideGroupedColorsValue] 提供。
 */
@Composable
internal fun currentGroupedColorsOrTheme(): GroupedColors {
    currentGroupedColorsOrNull()?.let { return it }
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    return remember(scheme, dark) { scheme.grouped(scheme.primary, dark) }
}

/**
 * 提供设置页配色：深浅和当前 miuix 主题一致时直接用主题的配色（含 Monet），
 * 阅读页的面板按书页深浅另传 [dark]，与主题不一致时用纸色方案。
 */
@Composable
internal fun ProvideGroupedColors(
    dark: Boolean = MiuixTheme.colorScheme.surface.luminance() < 0.5f,
    tint: Color = MiuixTheme.colorScheme.primary,
    elevated: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    val themeDark = scheme.surface.luminance() < 0.5f
    val colors = remember(scheme, dark, tint, elevated) {
        if (themeDark == dark) scheme.grouped(tint, dark) else groupedColors(dark, tint, elevated)
    }
    ProvideGroupedColorsValue(colors, content)
}

/** 一组的内容：用 [row] 一行行加。 */
internal class GroupedSectionScope {
    internal val rows = mutableListOf<@Composable () -> Unit>()

    /** [separatorInset] 是苹果式分隔线的缩进，miuix 卡片里不画分隔线，保留参数只为兼容。 */
    @Suppress("UNUSED_PARAMETER")
    fun row(separatorInset: Dp = 0.dp, content: @Composable () -> Unit) {
        rows += content
    }
}

/** 一组：组名（可无）、浅纸圆角卡片（18dp，不画阴影）里的各行、卡片下的说明小字（可无）。卡片离屏幕边 20dp。 */
@Composable
internal fun GroupedSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: GroupedSectionScope.() -> Unit,
) {
    val c = LocalGroupedColors.current
    val scope = GroupedSectionScope().apply(content)
    Column(modifier.fillMaxWidth().padding(bottom = 20.dp)) {
        // 组名用次墨小字，不用强调色：组名是标签，不该比里面的内容还抢眼。
        if (header != null) SectionHeader(header)
        if (scope.rows.isNotEmpty()) {
            Column(
                // 开关带出附属行、加载完多出几行时，卡片平滑长高，不一下跳开。
                Modifier
                    .padding(horizontal = Spacing.Page)
                    .fillMaxWidth()
                    .animateHeightChanges()
                    .cardSurface(c),
            ) {
                scope.rows.forEachIndexed { i, row ->
                    // 行与行之间一道 0.5dp 细线，从文字起头处画起；画在行的顶边上，不占高度。
                    if (i == 0) row() else Box(Modifier.hairlineTop(c.separator, inset = Spacing.Card)) { row() }
                }
            }
        }
        if (footer != null) FooterText(footer, Modifier.padding(start = 36.dp, end = 36.dp, top = 8.dp))
    }
}

/** 卡片的底：浅纸色、18dp 圆角；墨水屏上再描一道黑线（[GroupedColors.cardEdge]）。 */
internal fun Modifier.cardSurface(c: GroupedColors, shape: Shape = RoundedCornerShape(Radius.Large)): Modifier =
    clip(shape).background(c.cell).then(if (c.cardEdge == Color.Transparent) Modifier else Modifier.border(1.dp, c.cardEdge, shape))

/**
 * 组名：卡片上方一行次墨小字（13/18 中等字重，字距 0.08），离屏幕边 36dp（和卡片里的字对齐），下面留 6dp。
 * 读屏当标题念。[trailing] 放在同一行右边（“＋ 新的一章”这类）。
 */
@Composable
internal fun SectionHeader(text: String, modifier: Modifier = Modifier, color: Color = LocalGroupedColors.current.secondary) {
    Text(
        text,
        color = color,
        fontSize = TypeScale.Caption,
        lineHeight = 18.sp, // 组名比说明紧一点：13/18，样稿的书眉
        fontWeight = FontWeight.Medium,
        letterSpacing = TypeScale.HeaderTracking,
        modifier = modifier.fillMaxWidth().padding(start = 36.dp, end = 36.dp, top = 4.dp, bottom = 6.dp).semantics { heading() },
    )
}

/** 在顶边画一道 0.5dp 细线，左边缩进 [inset]；只画不占地方，排版不变。 */
internal fun Modifier.hairlineTop(color: Color, inset: Dp = 0.dp): Modifier = drawWithContent {
    drawContent()
    val w = Spacing.Hairline.toPx()
    drawRect(color, topLeft = Offset(inset.toPx(), 0f), size = Size(size.width - inset.toPx(), w))
}

/** 在底边画一道 0.5dp 细线（顶栏、底栏的分界）。 */
internal fun Modifier.hairlineBottom(color: Color): Modifier = drawWithContent {
    drawContent()
    val w = Spacing.Hairline.toPx()
    drawRect(color, topLeft = Offset(0f, size.height - w), size = Size(size.width, w))
}

/** 0.5dp 的细线（纸本只用细线分层，不用阴影）。 */
@Composable
internal fun Hairline(modifier: Modifier = Modifier, color: Color = LocalGroupedColors.current.separator) {
    Box(modifier.fillMaxWidth().height(Spacing.Hairline).background(color))
}

/** 卡片下的说明最多露几行：再长的折起来，后面一个“展开”（design.md 原则 2：说明不比控件还占地方）。 */
internal const val FOOTER_MAX_LINES = 2

/**
 * 卡片下的灰色说明：最多 [FOOTER_MAX_LINES] 行，放不下时末尾省略，下面一个强调色的“展开”，点了露出全文、变成“收起”。
 * 读屏照旧念全文（省略只是画出来的样子），“展开”另是一个按钮。
 */
@Composable
internal fun FooterText(text: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Text(
            text,
            color = c.secondary,
            fontSize = TypeScale.Caption,
            lineHeight = TypeScale.CaptionLine,
            maxLines = if (expanded) Int.MAX_VALUE else FOOTER_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow },
        )
        if (overflows || expanded) {
            Text(
                if (expanded) "收起" else "展开",
                color = c.tint,
                fontSize = TypeScale.Caption,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .heightIn(min = 32.dp)
                    .clip(RoundedCornerShape(Radius.Small))
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "收起说明" else "展开说明") { expanded = !expanded }
                    .padding(vertical = 6.dp),
            )
        }
    }
}

/** 图标行（miuix 卡片不画分隔线，和 [GroupedSectionScope.row] 一样）。 */
internal fun GroupedSectionScope.iconRow(content: @Composable () -> Unit) = row(content = content)

/** 一行的左右留白：卡片里 16dp（[Spacing.Card]），不垫卡片的一组（[PlainSection]）里 20dp，和页边对齐。 */
internal val LocalRowInset = staticCompositionLocalOf { Spacing.Card }

/**
 * 一组不垫卡片的行：直接排在页面上，左右对齐页边，行间一道细线。首页几页用它，少几块同样的浅纸方块。
 * [title] 是宋体小标题（可无），右边可以放一个操作或说明；[rule] 为真时最后一行下面也画一道线，和后面的内容分开。
 */
@Composable
internal fun PlainSection(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    rule: Boolean = false,
    content: GroupedSectionScope.() -> Unit,
) {
    val c = LocalGroupedColors.current
    val scope = GroupedSectionScope().apply(content)
    Column(modifier.fillMaxWidth()) {
        if (title != null) PageHeading(title, trailing = trailing)
        CompositionLocalProvider(LocalRowInset provides Spacing.Page) {
            Column(Modifier.fillMaxWidth().animateHeightChanges()) {
                scope.rows.forEachIndexed { i, row ->
                    if (i > 0) Hairline(Modifier.padding(horizontal = Spacing.Page))
                    row()
                }
                if (rule && scope.rows.isNotEmpty()) Hairline(Modifier.padding(horizontal = Spacing.Page))
            }
        }
    }
}

/** 页面里一段的宋体小标题（20/28），左边对齐页边，至少 44dp 高；右边可以放一个操作或一句说明。 */
@Composable
internal fun PageHeading(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val c = LocalGroupedColors.current
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = Spacing.Page), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = c.label, style = TypeScale.title, modifier = Modifier.weight(1f).semantics { heading() })
        trailing?.invoke()
    }
}

/** 一行的外壳：至少 56dp 高（列表行 56 起），左右 16dp（见 [LocalRowInset]）。 */
@Composable
internal fun GroupedRow(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val clickable = when {
        onClick != null && onLongClick != null ->
            Modifier.combinedClickable(interactionSource = source, indication = null, enabled = enabled, onLongClick = onLongClick, onClick = onClick)
        onClick != null -> Modifier.clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
        else -> Modifier
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(pressHighlight(pressed))
            .then(clickable)
            .padding(horizontal = LocalRowInset.current, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 行首图标：次墨的细线图形，20dp，不垫色块（纸本里颜色只留给要你决定的地方）。
 * [background] 以前是图标块的分类色，留着参数只为不动调用处。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
internal fun RowIcon(icon: ImageVector, background: Color) {
    val c = LocalGroupedColors.current
    Icon(icon, contentDescription = null, tint = c.secondary, modifier = Modifier.size(20.dp))
    Spacer(Modifier.width(14.dp))
}

@Composable
private fun RowScope.RowTitle(title: String, color: Color, enabled: Boolean, subtitle: String? = null, subtitleMaxLines: Int = Int.MAX_VALUE) {
    val c = LocalGroupedColors.current
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = if (enabled) color else c.tertiary, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
        if (subtitle != null) Text(subtitle, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = subtitleMaxLines, overflow = TextOverflow.Ellipsis)
    }
}

/** 右边灰色的当前值（miuix 的 onSurfaceVariantActions）。 */
@Composable
private fun RowValue(value: String, enabled: Boolean = true) {
    val c = LocalGroupedColors.current
    Text(
        value,
        color = if (enabled) c.secondary else c.tertiary,
        fontSize = TypeScale.Caption,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.End,
        modifier = Modifier.padding(start = 12.dp).widthIn(max = 180.dp),
    )
}

/**
 * 点进去的一行：名字（可有说明）、右边当前值、小箭头。
 * [trailing] 放在当前值和箭头之间（[Tag] 这类）；[subtitleMaxLines] 限制说明的行数（列表里的长摘要）；可以长按。
 */
@Composable
internal fun NavRow(
    title: String,
    value: String? = null,
    icon: ImageVector? = null,
    iconBackground: Color = Color.Unspecified,
    enabled: Boolean = true,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    subtitleMaxLines: Int = Int.MAX_VALUE,
    onClick: () -> Unit,
) {
    val c = LocalGroupedColors.current
    GroupedRow(onClick = onClick, enabled = enabled, onLongClick = onLongClick) {
        if (icon != null) RowIcon(icon, iconBackground)
        RowTitle(title, c.label, enabled, subtitle, subtitleMaxLines)
        if (value != null) RowValue(value, enabled)
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
        Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
    }
}

/**
 * 在本页展开、收起一组次要选项的一行（排版设置的“更多排版规则”）：名字、右边灰色的说明（几项），
 * 小箭头收着朝右、展开朝下，转过去用标准缓动（减少动效时直接换）。读屏念“已展开 / 已收起”。
 * 点进二级页的用 [NavRow]；这里只在本页多露几行。
 */
@Composable
internal fun ExpandRow(title: String, expanded: Boolean, value: String? = null, onToggle: () -> Unit) {
    val c = LocalGroupedColors.current
    val turn by animateFloatAsState(if (expanded) 90f else 0f, if (Effects.noMotion) snap() else Motion.standard(Motion.SHORT), label = "expandArrow")
    GroupedRow(
        Modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" },
        onClick = onToggle,
    ) {
        RowTitle(title, c.label, enabled = true)
        if (value != null) RowValue(value)
        Icon(
            LingYueIcons.ChevronForward,
            contentDescription = null,
            tint = c.tertiary,
            modifier = Modifier.padding(start = 4.dp).size(16.dp).graphicsLayer { rotationZ = turn },
        )
    }
}

/** 带开关的一行（miuix 开关）；整行都能点。 */
@Composable
internal fun ToggleRow(
    title: String,
    checked: Boolean,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    iconBackground: Color = Color.Unspecified,
    subtitle: String? = null,
    onChange: (Boolean) -> Unit,
) {
    val c = LocalGroupedColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = LocalRowInset.current, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) RowIcon(icon, iconBackground)
        RowTitle(title, c.label, enabled, subtitle)
        Spacer(Modifier.width(12.dp))
        LingYueSwitch(checked, enabled)
    }
}

/** 点进去的一行，右边另有一个开关：开关单独点（书源的启停）。可以长按。 */
@Composable
internal fun SwitchNavRow(title: String, subtitle: String?, checked: Boolean, onChange: (Boolean) -> Unit, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    GroupedRow(onClick = onClick, onLongClick = onLongClick) {
        RowTitle(title, c.label, true, subtitle, 1)
        Box(
            Modifier.sizeIn(minWidth = 56.dp, minHeight = 48.dp).semantics { contentDescription = "启用$title" }
                .toggleable(value = checked, interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Switch, onValueChange = onChange),
            contentAlignment = Alignment.CenterEnd,
        ) { LingYueSwitch(checked) }
    }
}

/**
 * 一个动作：强调色文字（删除类用红色）。
 * 不能点时仍是强调色（或红色），淡到 40%——以前变成第三级灰，看着像普通文字，不知道它是个按钮；
 * [disabledHint] 写为什么点不了（“先填上面的说法”），不能点时显示在下面一行。
 */
@Composable
internal fun ActionRow(
    title: String,
    destructive: Boolean = false,
    enabled: Boolean = true,
    centered: Boolean = false,
    disabledHint: String? = null,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val accent = if (destructive) c.danger else c.tint
    GroupedRow(onClick = onClick, enabled = enabled) {
        if (icon != null) Icon(icon, contentDescription = null, tint = if (enabled) accent else accent.copy(alpha = DISABLED_ACTION_ALPHA), modifier = Modifier.padding(end = 10.dp).size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
            Text(
                title,
                color = if (enabled) accent else accent.copy(alpha = DISABLED_ACTION_ALPHA),
                fontSize = TypeScale.Body,
                fontWeight = FontWeight.Medium,
                textAlign = if (centered) TextAlign.Center else null,
            )
            if (!enabled && disabledHint != null) Text(disabledHint, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        }
    }
}

/** 不能点的动作行字的透明度：还看得出是强调色的按钮，又明显点不了。 */
internal const val DISABLED_ACTION_ALPHA = 0.4f

/** 单选列表里的一项：选中的那行垫朱浅、名字变强调色，右边打勾。 */
@Composable
internal fun CheckRow(
    title: String,
    selected: Boolean,
    subtitle: String? = null,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val selectedBack by animateColorAsState(if (selected) c.accentSoft else c.accentSoft.copy(alpha = 0f), Motion.color(), label = "checkBack")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(selectedBack)
            .background(pressHighlight(pressed))
            .semantics { this.selected = selected }
            .combinedClickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.RadioButton,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val titleColor by animateColorAsState(if (selected) c.tint else c.label, Motion.color(), label = "checkTitle")
        RowTitle(title, titleColor, enabled, subtitle)
        // 勾从小弹出来，取消时淡掉。
        AnimatedVisibility(
            visible = selected,
            enter = Effects.enter(scaleIn(Motion.pop(), initialScale = 0.6f) + fadeIn(Motion.standard(Motion.SHORT))),
            exit = Effects.exit(fadeOut(Motion.exit())),
        ) {
            Icon(LingYueIcons.Check, contentDescription = null, tint = c.tint, modifier = Modifier.padding(start = 12.dp).size(20.dp))
        }
    }
}

/**
 * 勾选框一行：左边 miuix 勾选框，右边名字（最多 [titleMaxLines] 行）和一行灰色说明，整行都能点。
 * 勾上的名字淡一点（第三级灰），像清单里做完的事。可以各自勾、不互斥的清单用它（细纲卡的节拍“已写”）；单选用 [CheckRow]。
 * 当选项开关用（对话框里“出 3 个方向的版本”）时 [dimChecked] 传假：勾上不淡。
 */
@Composable
internal fun CheckboxRow(
    title: String,
    checked: Boolean,
    subtitle: String? = null,
    titleMaxLines: Int = Int.MAX_VALUE,
    enabled: Boolean = true,
    dimChecked: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(pressHighlight(pressed))
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, interactionSource = source, indication = null, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 固定勾上、不能取消的（比如收尾里的“定稿”）：勾选框照常用主题色画，不用禁用时的浅色，点了也不变；读屏照旧是“不可用”。
        val fixed = !enabled && checked && !dimChecked
        // 勾选框只是样子：点按和读屏都交给整行。
        Box(Modifier.clearAndSetSemantics {}) {
            LingYueCheckbox(checked, onClick = null, enabled = enabled || fixed)
        }
        Column(Modifier.weight(1f).padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = if ((checked && dimChecked) || (!enabled && !fixed)) c.tertiary else c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium,
                maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        }
    }
}

/**
 * 选一项的一行（miuix 的下拉选择）：右边是当前值和上下小箭头，点开弹出菜单，选中的打勾。
 * 选项不多（两到六个）时用；选项多或需要说明时用 [CheckRow] 列表单独成页。
 */
@Composable
internal fun <T> PickerRow(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    val c = LocalGroupedColors.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        GroupedRow(onClick = { expanded = true }, enabled = enabled) {
            RowTitle(title, c.label, enabled)
            RowValue(options.firstOrNull { it.first == selected }?.second.orEmpty(), enabled)
            Icon(LingYueIcons.ChevronDown, contentDescription = null, tint = c.tertiary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
        }
        OverlayListPopup(
            show = expanded,
            alignment = PopupPositionProvider.Align.End,
            onDismissRequest = { expanded = false },
        ) {
            PaperMenu {
                ListPopupColumn {
                    options.forEach { (value, label) ->
                        LingYueMenuItem(label, selected = value == selected) {
                            expanded = false
                            onSelect(value)
                        }
                    }
                }
            }
        }
    }
}

/** 只显示的一行：名字和值。 */
@Composable
internal fun ValueRow(title: String, value: String, icon: ImageVector? = null, iconBackground: Color = Color.Unspecified) {
    val c = LocalGroupedColors.current
    GroupedRow {
        if (icon != null) RowIcon(icon, iconBackground)
        Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
        Spacer(Modifier.weight(1f).widthIn(min = 16.dp))
        // 值靠右；太长（比如几个来源文件）就在右边折行。
        Text(value, color = c.secondary, fontSize = TypeScale.Caption, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 230.dp))
    }
}

/** 上面一行名字和值，下面整宽的滑块（行距、段距这类数值，miuix 设置页的滑块写法）。 */
@Composable
internal fun LabeledSliderRow(
    title: String,
    value: Float,
    valueText: String,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChangeFinished: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit,
) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(valueText, color = c.secondary, fontSize = TypeScale.Caption)
        }
        LingYueSlider(value, onValueChange, valueRange, title, Modifier.fillMaxWidth(), steps, valueText = valueText, onValueChangeFinished = onValueChangeFinished)
    }
}

/**
 * 开关关着时的轨道和把手：轨道是描边色（比细线深一档的米灰），把手和开着时一样是纸色。
 * 开着是墨色轨道（纸本里强调色只留给要你决定的地方，开关用墨）；墨水屏灰阶下靠把手的位置分。
 */
internal fun switchOffTrack(c: GroupedColors): Color = if (c.cardEdge == Color.Transparent) c.outline else c.track

internal fun switchOffThumb(c: GroupedColors): Color = c.onInk

/** 开关：开着墨色轨道、纸色把手，关着描边色轨道。只画样子，点击由所在的行处理。 */
@Composable
internal fun LingYueSwitch(checked: Boolean, enabled: Boolean = true) {
    val c = LocalGroupedColors.current
    val offTrack = switchOffTrack(c)
    val offThumb = switchOffThumb(c)
    if (Effects.noMotion) {
        // miuix 的开关滑块总要滑过去；关了动画时画一个不动的，大小照 miuix，配色同下。
        Box(
            Modifier
                .size(width = 49.dp, height = 28.dp)
                .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
                .clip(CircleShape)
                .background(if (checked) c.switchOn else offTrack)
                .padding(4.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(c.onInk))
        }
        return
    }
    Switch(
        checked = checked,
        onCheckedChange = null,
        enabled = enabled,
        colors = SwitchDefaults.switchColors(
            checkedThumbColor = c.onInk,
            uncheckedThumbColor = offThumb,
            checkedTrackColor = c.switchOn,
            uncheckedTrackColor = offTrack,
            disabledCheckedTrackColor = c.switchOn.copy(alpha = 0.4f),
            disabledUncheckedTrackColor = offTrack.copy(alpha = 0.5f),
        ),
    )
}

/**
 * 勾选框：20dp 的小方块（6dp 圆角），没勾是 1.5dp 描边色的空框，勾上是墨色实心块里一个纸色的勾。
 * 给了 [onClick] 时自己能点（读屏是勾选框）；放在整行能点的 [CheckboxRow] 里时传空，只画样子。
 */
@Composable
internal fun LingYueCheckbox(checked: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = LocalGroupedColors.current
    val fill by animateColorAsState(if (checked) c.ink else c.ink.copy(alpha = 0f), Motion.color(), label = "checkFill")
    val ring by animateColorAsState(if (checked) c.ink else c.outline, Motion.color(), label = "checkRing")
    val toggle = if (onClick != null) {
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox) { onClick() }
    } else Modifier
    Box(
        modifier
            .then(toggle)
            .size(26.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val w = 1.5.dp.toPx()
            val r = CornerRadius(6.dp.toPx())
            drawRoundRect(fill, cornerRadius = r)
            drawRoundRect(ring, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = r, style = Stroke(w))
        }
        if (checked) Icon(LingYueIcons.Check, contentDescription = null, tint = c.onInk, modifier = Modifier.size(14.dp))
    }
}

/** miuix 滑块（HyperOS 的粗圆角条），强调色取 [LocalGroupedColors]；读屏能读值、能调。 */
@Composable
internal fun LingYueSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    label: String,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    enabled: Boolean = true,
    valueText: String? = null,
    /** 松手之后调用一次：拖动途中只改显示，松手才真正生效的设置用。 */
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val c = LocalGroupedColors.current
    val update by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    Slider(
        value = value.coerceIn(valueRange.start, valueRange.endInclusive),
        onValueChange = onValueChange,
        modifier = modifier.semantics {
            contentDescription = label
            if (valueText != null) stateDescription = valueText
            progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange, steps)
            if (enabled) setProgress { target -> update(target.coerceIn(valueRange.start, valueRange.endInclusive)); finished?.invoke(); true }
        },
        enabled = enabled,
        valueRange = valueRange,
        steps = steps,
        onValueChangeFinished = onValueChangeFinished,
        // 滑块和开关一样用墨色：强调色只留给要你决定的地方。
        colors = SliderDefaults.sliderColors(foregroundColor = c.ink, backgroundColor = c.track),
    )
}

/**
 * 分段控件：浅纸色的全圆底槽，选中的那格是白块（深色是亮一档的深块）、描一道细线，墨色字；两到五个选项。
 * [fontFamily] 给要用书页字体才认得出的格子（排版设置的“中文引号 “””：界面字体里弯引号小得像两点）。
 */
@Composable
internal fun <T> SegmentedControl(
    options: List<Pair<T, String>>,
    selected: T?,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    fontFamily: FontFamily? = null,
    onSelect: (T) -> Unit,
) {
    val c = LocalGroupedColors.current
    val index = options.indexOfFirst { it.first == selected }
    val position by animateFloatAsState(index.coerceAtLeast(0).toFloat(), Motion.settle(), label = "segment")
    BoxWithConstraints(modifier.fillMaxWidth().height(maxOf(48.dp, height))) {
        Box(Modifier.align(Alignment.Center).fillMaxWidth().height(height).clip(Radius.Full).background(c.fill))
        val cell = (maxWidth - 6.dp) / options.size
        if (index >= 0) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .offset { IntOffset((3.dp + cell * position).roundToPx(), 0) }
                    .width(cell)
                    .height(height - 6.dp)
                    .clip(Radius.Full)
                    .background(c.segment)
                    .border(Spacing.Hairline, c.separator, Radius.Full),
            )
        }
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, (value, label) ->
                val source = remember { MutableInteractionSource() }
                val color by animateColorAsState(if (i == index) c.segmentLabel else c.segmentIdle, Motion.color(), label = "segmentText")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .pressScale(source, 0.95f)
                        .selectable(selected = i == index, role = Role.Tab, interactionSource = source, indication = null) { onSelect(value) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = color,
                        fontSize = TypeScale.Caption,
                        fontWeight = if (i == index) FontWeight.Medium else FontWeight.Normal,
                        fontFamily = fontFamily,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** 卡片里单独一行的分段控件。 */
@Composable
internal fun <T> SegmentedRow(options: List<Pair<T, String>>, selected: T?, fontFamily: FontFamily? = null, onSelect: (T) -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        SegmentedControl(options, selected, fontFamily = fontFamily, onSelect = onSelect)
    }
}

/** 行按下时的灰底：按下 [Motion.PRESS] 渐显、松开 [Motion.SHORT] 渐隐，不是一闪。 */
@Composable
internal fun pressHighlight(pressed: Boolean): Color {
    val c = LocalGroupedColors.current
    return animateColorAsState(if (pressed) c.pressed else c.pressed.copy(alpha = 0f), Motion.color(if (pressed) Motion.PRESS else Motion.SHORT), label = "press").value
}

/** 读屏时把一组子元素合成一个节点。 */
internal fun Modifier.groupedSemantics(text: String): Modifier = clearAndSetSemantics { contentDescription = text }

/**
 * 空状态：页面中间偏上一个圆底图标、一句标题、一两句说明，可带一个按钮。
 * 用在书架、生词本、搜索这些“还什么都没有”的地方，不只丢一行灰字在左上角。
 */
@Composable
internal fun EmptyState(
    icon: ImageVector,
    title: String,
    body: String?,
    modifier: Modifier = Modifier,
    action: Pair<String, () -> Unit>? = null,
) {
    val c = currentGroupedColorsOrTheme()
    Column(
        modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 56.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(c.cell), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.secondary, modifier = Modifier.size(24.dp))
        }
        // 空状态的一句话用宋体：像书页上的一行字，不像报错。
        Text(title, color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, fontFamily = Fonts.Song, fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
        if (body != null) {
            Text(
                body,
                color = c.secondary,
                fontSize = TypeScale.Caption,
                lineHeight = TypeScale.CaptionLine,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 6.dp).widthIn(max = 300.dp),
            )
        }
        if (action != null) {
            ProvideGroupedColorsValue(c) {
                PrimaryButton(action.first, action.second, Modifier.padding(top = 16.dp).widthIn(min = 148.dp), fill = false)
            }
        }
    }
}

/**
 * 内容变高变矮时平滑过去（标准缓动 [Motion.MEDIUM]）：开关带出的附属行、加载完多出来的几行、流式输出。
 * 第一次显示时不动——画完第一帧才接上（接上时按当时的大小起算），免得一打开页面整块先长高一遍；减少动效时不加。
 */
@Composable
internal fun Modifier.animateHeightChanges(): Modifier {
    if (Effects.noMotion) return this
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        ready = true
    }
    return if (ready) animateContentSize(Motion.standard(Motion.MEDIUM)) else this
}

/** 一行：左边名字，右边控件。 */
@Composable
internal fun LabeledRow(title: String, control: @Composable () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        control()
    }
}

/** 只显示的一行：名字，下面一行灰色说明（[subtitleMaxLines] 限行），左边可带行首图标；不能点。 */
@Composable
internal fun InfoRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconBackground: Color = Color.Unspecified,
    subtitleMaxLines: Int = Int.MAX_VALUE,
) {
    val c = LocalGroupedColors.current
    GroupedRow {
        if (icon != null) RowIcon(icon, iconBackground)
        RowTitle(title, c.label, true, subtitle, subtitleMaxLines)
    }
}

/** 章号这类步进器的默认上限：五位数，和以前只收五位数字的章号输入框一样。 */
internal const val STEPPER_MAX = 99_999

/**
 * 步进器（－ 数字 ＋）：章号这类小整数。两边是 32dp 的圆底灰钮（能点的范围 48dp），中间的数字点一下就能直接输入（数字键盘）。
 * - [value] 为空是“不填”（只有 [optional] 时才有）：中间是第三级灰色的 [emptyText]，－ 不能点，按 ＋ 从 [start] 开始；
 * - 在最小值上再按 －，回到“不填”；把输入框删空也一样；
 * - 输入超出 [range] 的数收到边上；到了上限 ＋ 变灰；
 * - 不能空的（[optional] 为假）删空后离开输入框，恢复原来的值。
 * [label] 是读屏念的名字（“从第几章起”），两边的钮念成“从第几章起减一”“从第几章起加一”。
 */
@Composable
internal fun NumberStepper(
    value: Int?,
    onValueChange: (Int?) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    range: IntRange = 1..STEPPER_MAX,
    optional: Boolean = true,
    start: Int = range.first,
    emptyText: String = "不填",
) {
    val c = LocalGroupedColors.current
    val focus = LocalFocusManager.current
    val latest by rememberUpdatedState(value)
    // 输入框里的字跟着外面的值走；删空了、还没填完时先留着自己的。
    var text by remember(value) { mutableStateOf(value?.toString().orEmpty()) }
    val atMin = value != null && value <= range.first
    val canMinus = value != null && (!atMin || optional)
    val canPlus = value == null || value < range.last
    Row(modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        StepperButton(LingYueIcons.Remove, if (atMin && optional) "${label}改为$emptyText" else "${label}减一", canMinus) {
            onValueChange(if (value == null || value <= range.first) null else value - 1)
        }
        BasicTextField(
            value = text,
            onValueChange = { raw ->
                val digits = raw.filter(Char::isDigit).take(9)
                if (digits.isEmpty()) {
                    text = ""
                    if (optional && value != null) onValueChange(null)
                } else {
                    val n = digits.toLong().coerceIn(range.first.toLong(), range.last.toLong()).toInt()
                    text = n.toString()
                    if (n != value) onValueChange(n)
                }
            },
            singleLine = true,
            textStyle = TextStyle(color = c.label, fontSize = TypeScale.Headline, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(c.tint),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            modifier = Modifier
                .width(60.dp)
                .onFocusChanged { if (!it.isFocused) text = latest?.toString().orEmpty() }
                .semantics {
                    contentDescription = label
                    stateDescription = value?.toString() ?: emptyText
                },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.Center) {
                    if (text.isEmpty()) Text(emptyText, color = c.tertiary, fontSize = TypeScale.Body, maxLines = 1)
                    inner()
                }
            },
        )
        StepperButton(LingYueIcons.Add, "${label}加一", canPlus) {
            onValueChange(if (value == null) start.coerceIn(range) else value + 1)
        }
    }
}

/** 步进器两边的钮：看着 32dp 的圆底，能点 48dp；按下缩一点，不能点时图形变成第三级灰。 */
@Composable
private fun StepperButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val tint by animateColorAsState(if (enabled) c.label else c.tertiary, Motion.color(), label = "stepper")
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.pressScale(source, 0.9f).size(32.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * 放不下时左右滑的一排：哪一边还有没露出来的，哪一边的边缘就渐隐（[fade] 宽），提示能滑；全放得下时两边都不渐隐。
 * 胶囊少、能换行的用 FlowRow；要一格格对齐、人多时一行排不下的（知情格）才用它。
 */
@Composable
internal fun FadingScrollRow(
    modifier: Modifier = Modifier,
    state: ScrollState = rememberScrollState(),
    fade: Dp = 28.dp,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.horizontalFadingEdges(state, fade).horizontalScroll(state),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = verticalAlignment,
        content = content,
    )
}

/** 横向滚动内容的边缘渐隐：在绘制阶段用 DstIn 把边上一段渐渐抹透明，不改布局；滚到头的那一边不抹。 */
internal fun Modifier.horizontalFadingEdges(state: ScrollState, fade: Dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val w = fade.toPx().coerceAtMost(size.width / 2)
            if (state.canScrollBackward) {
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = w),
                    size = Size(w, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
            if (state.canScrollForward) {
                drawRect(
                    Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - w, endX = size.width),
                    topLeft = Offset(size.width - w, 0f),
                    size = Size(w, size.height),
                    blendMode = BlendMode.DstIn,
                )
            }
        }

// ---------- 输入框 ----------

/**
 * 输入框（替代 miuix 的 TextField）：底槽色的圆角框（[Radius.Medium]），聚焦时描一道 1.5dp 强调色边；字是正文色 15sp。
 * 空着时 [label] 当占位，第三级灰、15sp——以前 miuix 的占位是正文色、比填进去的字还大，看着像已经填好了；
 * 填了字以后 [label] 缩成框里上方的一行 12sp 次要色小字，几格一起时还认得出哪格是哪格（[useLabelAsPlaceholder] 为真时不留，搜索框这种一格的）。
 * 示例写进 [label] 时用“比如：……”开头，别写成像是作者自己的话。
 * 读屏把 [label] 和内容一起念（标签画在输入框的装饰里，跟输入框合成一个节点）。
 */
@Composable
internal fun GroupedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    useLabelAsPlaceholder: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    // 书架的搜索框这类不在设置页配色里的地方也能用：没提供时按主题现算一套。
    val c = currentGroupedColorsOrTheme()
    val source = remember { MutableInteractionSource() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = fieldTextStyle(c, enabled, textStyle),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = source,
        cursorBrush = SolidColor(c.tint),
        decorationBox = { inner ->
            FieldDecoration(value.isEmpty(), label, useLabelAsPlaceholder, singleLine, enabled, source, leadingIcon, trailingIcon, inner)
        },
    )
}

/** 同上，值带选区（要自己挪光标的地方，比如批注框）。 */
@Composable
internal fun GroupedTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "",
    useLabelAsPlaceholder: Boolean = false,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    // 书架的搜索框这类不在设置页配色里的地方也能用：没提供时按主题现算一套。
    val c = currentGroupedColorsOrTheme()
    val source = remember { MutableInteractionSource() }
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        readOnly = readOnly,
        textStyle = fieldTextStyle(c, enabled, textStyle),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = singleLine,
        maxLines = maxLines,
        minLines = minLines,
        visualTransformation = visualTransformation,
        interactionSource = source,
        cursorBrush = SolidColor(c.tint),
        decorationBox = { inner ->
            FieldDecoration(value.text.isEmpty(), label, useLabelAsPlaceholder, singleLine, enabled, source, leadingIcon, trailingIcon, inner)
        },
    )
}

private fun fieldTextStyle(c: GroupedColors, enabled: Boolean, extra: TextStyle?): TextStyle =
    TextStyle(color = if (enabled) c.label else c.secondary, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine).merge(extra)

/** 输入框的框：底槽色圆角底、聚焦时的强调色边、占位或缩小的标签、两头的图标。 */
@Composable
private fun FieldDecoration(
    empty: Boolean,
    label: String,
    useLabelAsPlaceholder: Boolean,
    singleLine: Boolean,
    enabled: Boolean,
    source: MutableInteractionSource,
    leadingIcon: (@Composable () -> Unit)?,
    trailingIcon: (@Composable () -> Unit)?,
    inner: @Composable () -> Unit,
) {
    val c = currentGroupedColorsOrTheme()
    val focused by source.collectIsFocusedAsState()
    // 平时一道 0.5dp 细线（浅纸卡片里的输入框也认得出边），聚焦时换成 1dp 的墨色。
    val border by animateColorAsState(if (focused && enabled) c.ink else c.separator, Motion.color(), label = "fieldBorder")
    val shape = RoundedCornerShape(Radius.Medium)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(c.fill)
            .border(if (focused && enabled) 1.dp else Spacing.Hairline, border, shape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingIcon?.invoke()
        Column(
            Modifier
                .weight(1f)
                .padding(start = if (leadingIcon != null) 0.dp else 14.dp, end = if (trailingIcon != null) 0.dp else 14.dp, top = 10.dp, bottom = 10.dp),
        ) {
            if (label.isNotEmpty() && !empty && !useLabelAsPlaceholder) {
                Text(label, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(contentAlignment = Alignment.CenterStart) {
                if (empty && label.isNotEmpty()) {
                    Text(label, color = c.tertiary, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, maxLines = if (singleLine) 1 else 3, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        }
        trailingIcon?.invoke()
    }
}

// ---------- 按钮、标签 ----------

/**
 * 主按钮（“开始阅读”“写本章”）：一页只有一个。墨色底、纸色字、两头全圆，至少 48dp 高，默认整宽（[fill] 为假时按字宽）。
 * 删除类（[destructive]）用红底。左右和下面的卡片对齐由调用处给边距；次要的动作用描边的 [PillButton]。
 */
@Composable
internal fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    fill: Boolean = true,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val (back, text) = buttonColors(c, filled = true, enabled = enabled, destructive = destructive)
    val background by animateColorAsState(back, Motion.color(), label = "primaryFill")
    val content by animateColorAsState(text, Motion.color(), label = "primaryText")
    Box(
        modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = 48.dp)
            .pressScale(source, 0.97f)
            .clip(Radius.Full)
            .background(background)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = content,
            fontSize = TypeScale.Body,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
        )
    }
}

/**
 * 次要按钮：和 [PrimaryButton] 一样高、两头全圆，透明底、0.5dp 描边、墨色字（“回去改”“先看细纲”“取消”）。
 * 默认整宽（[fill] 为假时按字宽）。删除类（[destructive]）字换成正红，底和描边不变；[icon] 放在字的左边。
 */
@Composable
internal fun OutlineButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fill: Boolean = true,
    destructive: Boolean = false,
    icon: ImageVector? = null,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val content by animateColorAsState(if (!enabled) c.tertiary else if (destructive) c.danger else c.label, Motion.color(), label = "outlineText")
    Box(
        modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .heightIn(min = 48.dp)
            .pressScale(source, 0.97f)
            .clip(Radius.Full)
            .border(Spacing.Hairline, c.outline, Radius.Full)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Text(label, color = content, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 一行字右边的文字按钮（“知道了”“取消导入”）：朱色 15sp 中等字重，没有底和边；能点 48dp 高。 */
@Composable
internal fun TextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = currentGroupedColorsOrTheme()
    Box(
        modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).clip(RoundedCornerShape(Radius.Medium))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) c.tint else c.tertiary, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** 胶囊按钮的样子。 */
internal enum class PillStyle {
    /** 墨色底、纸色字：一排里最主要的那个（“采纳”“接在后面”）。 */
    Filled,
    /** 朱浅底、朱色字：要你处理的（“2 章待整理 ›”“复习 N”）。 */
    Tinted,
    /** 透明底、0.5dp 描边、墨色字：其余的（“复制”“再来一次”“不用了”）。 */
    Plain,
}

/**
 * 胶囊按钮：看着 40dp 高、两头全圆，能点的范围至少 48dp（触控大小），一排并列时用 8dp 间距。
 * 按下缩到 0.95 倍；[destructive] 时字换成红色（实心的是红底）。
 */
@Composable
internal fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.Plain,
    enabled: Boolean = true,
    destructive: Boolean = false,
    /** 撑满给的宽度（对话框底下两键等宽）。 */
    fill: Boolean = false,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val accent = if (destructive) c.danger else c.tint
    val (fillColor, text) = when {
        style == PillStyle.Filled || !enabled -> buttonColors(c, filled = style == PillStyle.Filled, enabled = enabled, destructive = destructive)
        style == PillStyle.Tinted -> (if (destructive) accent.copy(alpha = 0.12f) else c.accentSoft) to accent
        else -> Color.Transparent to (if (destructive) c.danger else c.label)
    }
    val background by animateColorAsState(fillColor, Motion.color(), label = "pillFill")
    val content by animateColorAsState(text, Motion.color(), label = "pillText")
    val outlined = style == PillStyle.Plain && enabled
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .then(if (fill) Modifier.fillMaxWidth() else Modifier)
                .pressScale(source, 0.95f)
                .heightIn(min = 40.dp)
                .clip(CircleShape)
                .background(background)
                .then(if (outlined) Modifier.border(Spacing.Hairline, c.outline, CircleShape) else Modifier)
                .padding(horizontal = 16.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = content, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** 几选一的胶囊（定时关闭）：看着 44dp 高，能点 48dp；选中的垫朱浅、朱色字，墨水屏上黑底白字。读屏是单选。 */
@Composable
internal fun ChoicePill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val solid = c.cardEdge != Color.Transparent
    val back by animateColorAsState(if (!selected) c.accentSoft.copy(alpha = 0f) else if (solid) c.ink else c.accentSoft, Motion.color(), label = "choiceBack")
    val text by animateColorAsState(if (!selected) c.label else if (solid) c.onInk else c.tint, Motion.color(), label = "choiceText")
    Box(
        modifier.heightIn(min = 48.dp).selectable(selected = selected, interactionSource = null, indication = null, role = Role.RadioButton, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(Radius.Full).background(back)
                .then(if (selected) Modifier else Modifier.border(Spacing.Hairline, c.outline, Radius.Full))
                .padding(horizontal = 6.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) { Text(label, color = text, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1) }
    }
}

/**
 * 实心按钮（主按钮、实心胶囊、对话框的确认键）的底色和字色：墨色底配纸色字（纸本只有一种实心按钮）；删除类红底白字——
 * miuix 的删除色配白字不到 4.5:1（浅色 #E94634 只有 3.9:1），把红压深到够为止，不换成黑字；不可用时浅纸底灰字。
 */
internal fun buttonColors(c: GroupedColors, filled: Boolean = true, enabled: Boolean = true, destructive: Boolean = false): Pair<Color, Color> = when {
    !enabled -> c.fill to c.tertiary
    !filled -> c.fill to (if (destructive) c.danger else c.label)
    // 墨水屏没有红：和墨色主按钮一样，靠字说清楚。
    destructive && c.danger == c.ink -> c.ink to c.onInk
    destructive -> c.danger.readableOn(listOf(Color.White)) to Color.White
    else -> c.ink to c.onInk
}

/**
 * 小徽标：状态、类别这类一两个词（“定稿”“错字”“规则”）。[color] 是字色，底是它的淡色；
 * 用语义色（[GroupedColors.warning]、[GroupedColors.success]、强调色、次要色），小字才读得清。
 */
@Composable
internal fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.clip(Radius.Full).background(color.copy(alpha = 0.12f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, color = color, fontSize = TypeScale.Footnote, maxLines = 1)
    }
}

/**
 * 组名一行右边带一个小按钮（规划树标题右边的“排序”）：左边和 [GroupedListHeader] 一样的灰色组名，右边 [HeaderButton]。
 * 按钮能点 48dp，这一行比只有组名时高一点。
 */
@Composable
internal fun GroupedHeaderRow(text: String, modifier: Modifier = Modifier, action: @Composable () -> Unit) {
    val c = LocalGroupedColors.current
    Row(modifier.fillMaxWidth().padding(end = Spacing.Page), verticalAlignment = Alignment.CenterVertically) {
        SectionHeader(text, modifier = Modifier.weight(1f), color = c.secondary)
        action()
    }
}

/**
 * 组名旁的小按钮：看着 28dp 高、两头全圆，灰底次要色字（[active] 时淡强调色底、强调色字），左边可带一个 14dp 图标；能点 48dp。
 * 字短（“排序”“完成”）时读屏念 [description]。
 */
@Composable
internal fun HeaderButton(
    label: String,
    onClick: () -> Unit,
    description: String = label,
    icon: ImageVector? = null,
    active: Boolean = false,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val ink = if (active) c.tint else c.secondary
    Box(
        Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(label = description) { onClick(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .pressScale(source, 0.95f)
                .heightIn(min = 28.dp)
                .clip(Radius.Full)
                .background(if (active) c.accentSoft else Color.Transparent)
                .then(if (active) Modifier else Modifier.border(Spacing.Hairline, c.outline, Radius.Full))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(label, color = ink, fontSize = TypeScale.Footnote, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/** 筛选胶囊（分组、分类）：一排里选中的墨色实心，其余透明底描一道细边。看着 34dp 高，能点 48dp。 */
@Composable
internal fun PaperChip(label: String, selected: Boolean, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (selected) c.ink else c.ink.copy(alpha = 0f), Motion.color(), label = "chipFill")
    val text by animateColorAsState(if (selected) c.onInk else c.label, Motion.color(), label = "chipText")
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .combinedClickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .pressScale(source, 0.95f)
                .heightIn(min = 34.dp)
                .clip(CircleShape)
                .background(fill)
                .then(if (selected) Modifier else Modifier.border(Spacing.Hairline, c.outline, CircleShape))
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, color = text, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

/**
 * 下拉胶囊（筛选条上的“第 3 章 ⌄”“全部人物 ⌄”）：和灰底 [PillButton] 一样看着 36dp 高、能点 48dp，字后面一个朝下的小箭头。
 * 只管样子和点按，点了弹什么由调用处定（弹对话框，或者用 [DropdownChipPicker] 弹菜单）。读屏念 [description]。
 */
@Composable
internal fun DropdownChip(text: String, onClick: () -> Unit, description: String = text, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Box(
        modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick { onClick(); true }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier
                .pressScale(source, 0.95f)
                .heightIn(min = 36.dp)
                .clip(Radius.Full)
                .border(Spacing.Hairline, c.outline, Radius.Full)
                .padding(start = 14.dp, end = 10.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp))
            Spacer(Modifier.width(2.dp))
            Icon(LingYueIcons.ChevronDown, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(16.dp))
        }
    }
}

/** 点了弹出菜单的 [DropdownChip]：选项不多（人物这类）时用，选中的打勾，同 [PickerRow]。 */
@Composable
internal fun <T> DropdownChipPicker(
    options: List<Pair<T, String>>,
    selected: T,
    description: String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        DropdownChip(options.firstOrNull { it.first == selected }?.second.orEmpty(), { expanded = true }, description)
        OverlayListPopup(show = expanded, alignment = PopupPositionProvider.Align.Start, onDismissRequest = { expanded = false }) {
            PaperMenu {
                ListPopupColumn {
                    options.forEach { (value, label) ->
                        LingYueMenuItem(label, selected = value == selected) {
                            expanded = false
                            onSelect(value)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 选择卡：几个方案里挑一个（“先挑一个走向”的 3 张）。底槽色、`Radius.Medium` 圆角的一张卡，左上一个强调色小圆写序号，
 * 右边方案名（15sp 半粗，最多三行），下面几行“看点 ……”（次要色小字，名目用正文色），整张能点、按下有灰底；一张一张竖着排，360dp 宽也不挤。
 * 读屏把序号、方案名和各行连成一句念。
 */
@Composable
internal fun ChoiceCard(index: Int, title: String, details: List<Pair<String, String>>, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(Radius.Medium)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(c.fill)
            .background(pressHighlight(pressed))
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = "第 $index 个：$title" + details.joinToString("") { (k, v) -> "；$k：$v" }
                role = Role.Button
                onClick { onClick(); true }
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(c.tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Text("$index", color = c.tint, fontSize = TypeScale.Footnote, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Column(Modifier.weight(1f).padding(start = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.SemiBold,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            details.forEach { (k, v) ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = c.label)) { append(k) }
                        append("　")
                        append(v)
                    },
                    color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
                )
            }
        }
        Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.padding(start = 6.dp, top = 4.dp).size(16.dp))
    }
}

// ---------- 对话框 ----------

/**
 * 对话框底下的“取消 + 确认”一行，两键等宽。会删东西的（[destructive]）确认键用红色；
 * [confirmEnabled] 为假时确认键变灰（比如还没填名字）。
 */
@Composable
internal fun DialogButtons(
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmText: String,
    dismissText: String = "取消",
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
) {
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // 取消是描边的次要按钮，确认是墨色的主按钮（删除类红底）；阅读页的面板里跟着书页配色。
        OutlineButton(dismissText, onDismiss, Modifier.weight(1f))
        PrimaryButton(confirmText, onConfirm, Modifier.weight(1f), enabled = confirmEnabled, destructive = destructive)
    }
}

/**
 * 对话框里“选一项”：一行一项，名字（下面可有灰色说明），点了就选。样子照 [CheckRow]，给了 [selected] 时当前那项打勾。
 * “新建什么”这类挑一种做法的对话框用它，不用一格格按钮；选项只有两三个、不用说明的用 [SegmentedControl]。
 */
@Composable
internal fun <T> DialogOptionList(
    options: List<Pair<T, String>>,
    onPick: (T) -> Unit,
    modifier: Modifier = Modifier,
    selected: T? = null,
    description: (T) -> String? = { null },
) {
    Column(modifier.fillMaxWidth()) {
        options.forEach { (value, label) ->
            Box(Modifier.clip(RoundedCornerShape(Radius.Medium))) {
                CheckRow(label, selected = value == selected, subtitle = description(value)) { onPick(value) }
            }
        }
    }
}

/**
 * 对话框里一节的小标题（“AI 写”面板的“写这一拍”“写多少”）：次要色 13sp，和下面选项的文字左对齐；只是标签，不能点。
 * 读屏当标题念，可以按标题跳。
 */
@Composable
internal fun DialogSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = LocalGroupedColors.current.secondary,
        fontSize = TypeScale.Caption,
        lineHeight = TypeScale.CaptionLine,
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp).semantics { heading() },
    )
}

// ---------- 加载、空、出错 ----------

/**
 * 在等：一个呼吸的小墨点（强调色，透明度 1 ↔ 0.3，一呼一吸 [Motion.BREATH] 毫秒），不转圈。[size] 是它占的地方（排版不变），
 * 墨点本身 6–8dp。减少动效时（墨水屏 / 省电、系统关了动画）墨点不动：一直变的东西在墨水屏上只会留残影，也费电。
 * 默认 16dp、强调色；阅读页的书页上传书页的次要色。读屏照旧报“进度不确定”。
 */
@Composable
internal fun Spinner(
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
    color: Color = LocalGroupedColors.current.tint,
) {
    val busy = Modifier.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }
    val dot = (size * 0.4f).coerceIn(6.dp, 8.dp).coerceAtMost(size)
    if (Effects.noMotion) {
        Canvas(modifier.then(busy).size(size)) { drawCircle(color, dot.toPx() / 2) }
    } else {
        val breath = rememberInfiniteTransition(label = "inkDot")
        // 透明度在绘制时读：只重画，不重组。
        val alpha = breath.animateFloat(
            1f, 0.3f,
            infiniteRepeatable(tween(Motion.BREATH / 2, easing = Motion.Breath), RepeatMode.Reverse),
            label = "inkDotAlpha",
        )
        Canvas(modifier.then(busy).size(size)) { drawCircle(color, dot.toPx() / 2, alpha = alpha.value) }
    }
}

/** 卡片里（或面板里）的一行“正在加载”：呼吸的小墨点（[Spinner]）、次要色的字。 */
@Composable
internal fun LoadingRow(text: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Spinner()
        Text(text, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
}

/** 整页的“正在加载”：放得下时在中间（在列表里时离顶 72dp），墨点下面一行次要色的字。 */
@Composable
internal fun LoadingState(text: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Column(
        modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Spinner(size = 28.dp)
        Text(text, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, textAlign = TextAlign.Center)
    }
}

/**
 * 下拉菜单里分节的一道细线（作品页“⋯”的作品 / 导出 / 删除）：0.5dp、左右缩进 16dp、上下各留 4dp。
 * 菜单画在弹层宿主里，读不到设置页配色：[color] 在调用处读好传进来（一般是 [GroupedColors.separator]）。
 */
@Composable
internal fun MenuDivider(color: Color) {
    Box(Modifier.widthIn(min = 200.dp).padding(horizontal = 16.dp, vertical = 4.dp).height(0.5.dp).background(color))
}

/** 卡片里的“还没有……”：一行次要色的字，和别的行一样高。整页什么都没有时用 [EmptyState]。 */
@Composable
internal fun EmptyRow(text: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Box(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = LocalRowInset.current, vertical = 14.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
}

/**
 * 出错的说明：删除色、14sp。写成“做什么没成：原因”（如“导入失败：文件读不出来”），不另加“出错了”前缀；
 * 出现时读屏会念出来。
 */
@Composable
internal fun ErrorText(text: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Text(
        text,
        color = c.danger,
        fontSize = TypeScale.Body,
        lineHeight = TypeScale.BodyLine,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

// ---------- 面板、页面骨架 ----------

/** 面板右上角的关闭钮：32dp 的圆底灰叉，能点的范围 48dp（目录面板、编辑器浮层面板）。 */
@Composable
internal fun PanelCloseButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
            Icon(LingYueIcons.Close, contentDescription = null, tint = c.secondary, modifier = Modifier.size(16.dp))
        }
    }
}

/**
 * 编辑器里贴在键盘上方的浮层面板（AI 结果、可能的问题、AI 写的那一段、书灵、写作建议、规则）：顶上 20dp 圆角、卡片底色；
 * 标题一行左边可带强调色小图标，[status] 是标题右边的灰色小字（“生成中……”），最右是圆底关闭钮（[onClose] 为空时不显示）；
 * 内容在中间，[actions] 一排胶囊按钮（[PillButton]）在最下面，放不下左右滑。
 * 高矮变化（流式输出、换一条建议）平滑过去；出现、收起由调用处包 AnimatedVisibility（[Motion.edgeEnter] / [Motion.edgeExit]）。
 * 给了 [header] 时不显示标题字，标题行换成这一排控件（写作工具的分段控件），关闭钮仍在最右；[title] 只留给读屏当面板名。
 */
@Composable
internal fun InlinePanel(
    title: String,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    status: String? = null,
    closeLabel: String = "关闭",
    header: (@Composable RowScope.() -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalGroupedColors.current
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = Radius.XLarge, topEnd = Radius.XLarge))
            .background(c.cell)
            .semantics { paneTitle = title }
            .animateHeightChanges()
            .padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            if (header != null) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = header)
            } else {
                if (icon != null) Icon(icon, contentDescription = null, tint = c.tint, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Text(title, color = c.label, fontSize = TypeScale.Headline, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(
                    status.orEmpty(),
                    color = c.secondary,
                    fontSize = TypeScale.Footnote,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                )
            }
            if (onClose != null) PanelCloseButton(closeLabel, onClose, Modifier.offset(x = 6.dp))
        }
        content()
        if (actions != null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

/** 工具格里的一项：图标、短名字（两到五个字）和点了做什么。 */
internal data class ToolTile(val label: String, val icon: ImageVector, val onClick: () -> Unit)

/**
 * 工具格：一格一个“图标 + 短名字”，等宽铺满整行。一行放得下全部（每格不窄于 [minCell]，随字号放大）就排成一行，
 * 放不下就每行 [columns] 格换行，最后一行不满时空格补齐，格子不会被切掉、右边也不留一大块空。
 * 每格看着 52dp 高、12dp 圆角灰底，能点的范围不小于 48dp；读屏念名字。
 */
@Composable
internal fun ToolTileGrid(
    tiles: List<ToolTile>,
    modifier: Modifier = Modifier,
    columns: Int = 4,
    minCell: Dp = 64.dp,
    gap: Dp = 6.dp,
) {
    val c = LocalGroupedColors.current
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val fitsOneRow = tiles.size > columns &&
            (maxWidth - gap * (tiles.size - 1)) / tiles.size >= minCell * scale
        val perRow = if (fitsOneRow) tiles.size else columns.coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            tiles.chunked(perRow).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { tile ->
                        val source = remember { MutableInteractionSource() }
                        Column(
                            Modifier
                                .weight(1f)
                                .heightIn(min = 52.dp)
                                .pressScale(source, 0.95f)
                                .clip(RoundedCornerShape(Radius.Medium))
                                .background(c.fill)
                                .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = tile.onClick)
                                .semantics { contentDescription = tile.label }
                                // 左右只留 2dp：窄格（编辑器矮屏时五格挤一行）里四个字的名字也放得下。
                                .padding(horizontal = 2.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(tile.icon, contentDescription = null, tint = c.label, modifier = Modifier.size(20.dp))
                            Text(
                                tile.label,
                                color = c.label,
                                fontSize = TypeScale.Footnote,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * 带字的图标按钮：图标下面一行 10sp 小字写着是什么（“AI”“书灵”“工具”），用在编辑器底栏这种只放得下图标的地方。
 * 能点的范围 48dp 宽、至少 52dp 高；[selected] 时图标和字是强调色，否则次要色。
 * [description] 给读屏（不给就念 [label]）；[onLongClick] 长按时给一句说明，读屏也能从操作菜单里找到。
 */
@Composable
internal fun LabeledIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String = label,
    selected: Boolean = false,
    longClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val color by animateColorAsState(if (selected) c.tint else c.secondary, Motion.color(), label = "labeledIcon")
    Column(
        modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(Radius.Medium))
            .background(pressHighlight(pressed))
            .combinedClickable(
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onLongClickLabel = longClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .clearAndSetSemantics {
                contentDescription = description
                if (selected) this.selected = true
            }
            .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
        Text(label, color = color, fontSize = TypeScale.Micro, lineHeight = TypeScale.MicroLine, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
    }
}

/**
 * 文字标签：底栏一排“AI / 查 / 整理 / 更多”这样的一两个字，点了展开下面那一排、再点收起。
 * 看着 36dp 高、10dp 圆角，能点 48dp 高、至少 48dp 宽；选中时淡强调色底、强调色半粗字，否则次要色字、没有底（颜色 [Motion.SHORT] 渐变）。
 * 读屏是“标签”，念 [description]（给了的话，不给念 [label]）和选没选中；[badge] 是右上一个提醒色的小数字。
 */
@Composable
internal fun TextTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    badge: String? = null,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val text by animateColorAsState(if (selected) c.tint else c.secondary, Motion.color(), label = "textTab")
    val back by animateColorAsState(if (selected) c.tint.copy(alpha = 0.12f) else c.tint.copy(alpha = 0f), Motion.color(), label = "textTabBack")
    Box(
        modifier
            .widthIn(min = 48.dp)
            .heightIn(min = 48.dp)
            .pressScale(source, 0.95f)
            .selectable(selected = selected, role = Role.Tab, interactionSource = source, indication = null, onClick = onClick)
            .semantics { if (description != null) contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(Radius.Medium)).background(back).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = text, fontSize = TypeScale.Body, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1)
                // 角标：提醒色的小数字（“查”上的问题数），读屏另在 [description] 里说。
                if (badge != null) Text(badge, color = c.warning, fontSize = TypeScale.Micro, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(start = 2.dp, bottom = 6.dp))
            }
        }
    }
}

/**
 * 一步一步走的小箭头（编辑器顶栏的上一章、下一章）：图形 20dp，占 32dp 宽、48dp 高，挤在章名两边不占地方；
 * 能点的范围 Compose 会自动补到 48dp（小于最小触控尺寸的点击区往外扩）。到头不能点时图形变成第三级灰（[Motion.SHORT] 渐变），
 * 读屏仍念 [description]，并说不能点。
 */
@Composable
internal fun StepIconButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val tint by animateColorAsState(if (enabled) c.label else c.tertiary.copy(alpha = 0.5f), Motion.color(), label = "stepIcon")
    Box(
        modifier
            .size(width = 32.dp, height = 48.dp)
            .clip(RoundedCornerShape(Radius.Medium))
            .background(pressHighlight(source.collectIsPressedAsState().value && enabled))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** 面板顶上的标题栏（HyperOS 底部面板的写法）：左边圆形返回钮，中间标题，右边强调色的主操作（“完成”“划线”）。 */
@Composable
internal fun SheetNavBar(title: String, back: String?, action: Pair<String, () -> Unit>? = null, onBack: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 12.dp)) {
        if (back != null) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack)
                    .semantics { contentDescription = "返回$back"; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) {
                Icon(LingYueIcons.ChevronBackward, contentDescription = null, tint = c.label, modifier = Modifier.size(22.dp))
            }
        }
        Text(title, color = c.label, fontSize = TypeScale.Headline, fontFamily = Fonts.Song, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Center))
        if (action != null) {
            Text(
                action.first,
                color = c.tint,
                fontSize = TypeScale.Body,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(Radius.XLarge))
                    .clickable(role = Role.Button, onClick = action.second)
                    .padding(horizontal = 12.dp, vertical = 11.dp),
            )
        }
    }
}

/**
 * 二级页的骨架：纸色顶栏（左边返回，宋体标题和一行次墨小字，右边 [actions]，文字按钮用 [BarTextAction]）、纸色底、提示条。
 * 自己提供 [ProvideGroupedColors]；[content] 拿到的边距已经让出顶栏和系统栏，列表照
 * `contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp)` 来排。
 * 所有二级页都用它，不在页面里直接写顶栏（以前三套写法，返回钮边距、标题字号各差一点）。
 * - [subtitle]：标题下面一行次墨小字（“《渡灯》 · 128 条”）；
 * - [barBottom]：顶栏下面跟着的一块（搜索页的输入框），一起是纸色底。
 */
@Composable
internal fun SubPageScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    snackbar: AppSnackbar? = null,
    subtitle: String? = null,
    barBottom: (@Composable () -> Unit)? = null,
    containerColor: Color? = null,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
    bottomBar: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    ProvideGroupedColors {
        val c = LocalGroupedColors.current
        PaperScaffold(
            containerColor = containerColor ?: c.background,
            contentWindowInsets = contentWindowInsets,
            topBar = { SubPageTopBar(title, onBack, subtitle = subtitle, actions = actions, bottom = barBottom, background = containerColor ?: c.background) },
            bottomBar = { if (bottomBar != null) PaperBottomBar(content = bottomBar) },
            snackbar = snackbar,
            content = content,
        )
    }
}

/**
 * 钉在页底的操作条：顶上一道细线，纸色不透明底，左右 20 的页边；一页的主按钮（墨色）放这里，旁边可有一个描边的次要按钮。
 * 自己让出系统导航条。
 */
@Composable
internal fun PaperBottomBar(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        modifier
            .fillMaxWidth()
            .background(c.background)
            .hairlineTop(c.separator)
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = Spacing.Page, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/**
 * 二级页的顶栏：左边 48dp 的返回钮，宋体 20 的标题（下面可有一行 12 的次墨小字），右边最多两个图标或一个文字按钮。
 * 纸色不透明底，自己让出状态栏；[bottom] 跟在下面（搜索框这类）。
 */
@Composable
internal fun SubPageTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable () -> Unit)? = null,
    background: Color = LocalGroupedColors.current.background,
) {
    val c = LocalGroupedColors.current
    Column(
        modifier
            .fillMaxWidth()
            .background(background)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            BarIconButton(LingYueIcons.Back, "返回", onBack)
            Column(Modifier.weight(1f).padding(start = 2.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                Text(
                    title,
                    color = c.label,
                    style = TypeScale.title,
                    lineHeight = 26.sp, // 二级页标题：宋体 20/26，比卡片里的区块标题紧一点
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        bottom?.invoke()
    }
}

/**
 * 首页五页的顶栏：宋体 30 的大标题靠左，右边最多两个图标（[BarIconButton]）；[summary] 是标题下面一行 13 的次墨小字
 * （“7 本　在读 3”），[bottom] 跟在下面（导入的进度、搜索框）。不透明底，自己让出状态栏。
 * [ground] 是底色，不给是纸色：书架顶上和“接着读”连成一块时用；底色换了，小字也换个更清楚的颜色（[summaryColor]）。
 */
@Composable
internal fun PageTopBar(
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    actions: @Composable RowScope.() -> Unit = {},
    bottom: (@Composable () -> Unit)? = null,
    ground: Color = Color.Unspecified,
    summaryColor: Color = Color.Unspecified,
) {
    // 首页各页不一定包了设置页配色：没有就按主题补一套，顶栏里的按钮、筛选条都用它。
    val c = currentGroupedColorsOrTheme()
    ProvideGroupedColorsValue(c) {
    Column(
        modifier
            .fillMaxWidth()
            .background(ground.takeOrElse { c.background })
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = Spacing.Page, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = c.label, style = TypeScale.pageTitle, maxLines = 1, modifier = Modifier.weight(1f).semantics { heading() })
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        if (summary != null) {
            Text(summary, color = summaryColor.takeOrElse { c.secondary }, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.Page).padding(bottom = 8.dp))
        }
        bottom?.invoke()
    }
    }
}

/** 顶栏上的图标按钮：48dp 能点，图形 22dp 墨色；读屏念 [description]。 */
@Composable
internal fun BarIconButton(icon: ImageVector, description: String, onClick: () -> Unit, enabled: Boolean = true, tint: Color = LocalGroupedColors.current.label) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(pressHighlight(source.collectIsPressedAsState().value && enabled))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) tint else c.tertiary, modifier = Modifier.size(22.dp))
    }
}

/** 标题栏右边的文字按钮（“保存”“完成”）：强调色半粗，不能点时变灰。 */
@Composable
internal fun BarTextAction(text: String, onClick: () -> Unit, enabled: Boolean = true) {
    val c = LocalGroupedColors.current
    Text(
        text,
        color = if (enabled) c.tint else c.tertiary,
        fontSize = TypeScale.Headline,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .padding(end = 12.dp)
            .clip(RoundedCornerShape(Radius.Medium))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 12.dp),
    )
}

/**
 * 长列表里的一格：同一组的格子连成一张圆角卡片（首格上面圆角、末格下面圆角），和 [GroupedSection] 一个样子，
 * 但能懒加载、每格能单独做增删动画（LazyColumn 的 items + animateItem）。[last] 那格下面留出 [gap]：
 * 卡片之间 12dp，下面紧跟说明小字时 8dp（[GroupedListFooter]）。
 */
@Composable
internal fun GroupedListCell(first: Boolean, last: Boolean, modifier: Modifier = Modifier, gap: Dp = 12.dp, content: @Composable () -> Unit) {
    val c = LocalGroupedColors.current
    val r = Radius.Large
    val shape = RoundedCornerShape(
        topStart = if (first) r else 0.dp,
        topEnd = if (first) r else 0.dp,
        bottomStart = if (last) r else 0.dp,
        bottomEnd = if (last) r else 0.dp,
    )
    Box(modifier.fillMaxWidth().padding(bottom = if (last) gap else 0.dp)) {
        Column(
            Modifier
                .padding(horizontal = Spacing.Page)
                .fillMaxWidth()
                .clip(shape)
                .background(c.cell)
                .then(if (first) Modifier else Modifier.hairlineTop(c.separator, inset = Spacing.Card)),
        ) {
            content()
        }
    }
}

/** 长列表的组名：和 [GroupedSection] 的组名一样，卡片上方的灰色小字。 */
@Composable
internal fun GroupedListHeader(text: String, modifier: Modifier = Modifier) {
    SectionHeader(text, modifier = modifier)
}

/** 长列表卡片下的说明小字（和 [GroupedSection] 的 footer 一样）：末格用 `gap = 8.dp`，下面再留 12dp。 */
@Composable
internal fun GroupedListFooter(text: String, modifier: Modifier = Modifier) {
    FooterText(text, modifier.padding(start = 36.dp, end = 36.dp, bottom = 12.dp))
}

// ---------- 进度与入口卡片 ----------

/**
 * 一个比例：第一次出现就画在 [target]，不从 0 长出来；之后变了用 [Motion.MEDIUM] 标准缓动过去；减少动效、墨水屏时直接到位。
 */
@Composable
internal fun animatedFraction(target: Float): Float {
    val goal = target.coerceIn(0f, 1f)
    val value = remember { Animatable(goal) }
    LaunchedEffect(goal) { value.animateTo(goal, Motion.standard(Motion.MEDIUM)) }
    return value.value
}

/**
 * 进度环：底圈是 [GroupedColors.fill]，进度用 [color]（默认强调色）、圆头，从 12 点顺时针；中间放 [content]（总字数这类）。
 * 进度变了平滑过去（[animatedFraction]），第一次出现不从 0 填。读屏念 [description]，并按进度条报比例。
 */
@Composable
internal fun ProgressRing(
    fraction: Float,
    description: String,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    stroke: Dp = 8.dp,
    color: Color = LocalGroupedColors.current.tint,
    content: @Composable () -> Unit = {},
) {
    val c = LocalGroupedColors.current
    val shown = animatedFraction(fraction)
    Box(
        modifier.size(size).semantics {
            contentDescription = description
            progressBarRangeInfo = ProgressBarRangeInfo(fraction.coerceIn(0f, 1f), 0f..1f)
        },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            val topLeft = Offset(w / 2, w / 2)
            val arc = Size(this.size.width - w, this.size.height - w)
            drawArc(c.track, 0f, 360f, false, topLeft, arc, style = Stroke(w))
            if (shown > 0f) drawArc(color, -90f, 360f * shown, false, topLeft, arc, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

/**
 * 细进度条：[fraction] 那一截用 [color]（默认强调色），底是 [GroupedColors.fill]，两头圆。
 * 底不是纸色的地方（“接着读”）另给 [track]。
 * [animate] 为真时第一次出现填一次（[animatedFraction]）；一屏有很多条的（规划树每章的字数小条）传假，直接画。
 */
@Composable
internal fun FillBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    color: Color = LocalGroupedColors.current.tint,
    height: Dp = 4.dp,
    animate: Boolean = true,
    track: Color = LocalGroupedColors.current.track,
) {
    val shown = if (animate) animatedFraction(fraction) else fraction.coerceIn(0f, 1f)
    Canvas(modifier.height(height)) {
        val r = CornerRadius(this.size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        if (shown > 0f) drawRoundRect(color, size = Size(maxOf(this.size.height, this.size.width * shown), this.size.height), cornerRadius = r)
    }
}

/**
 * 在忙、不知道还要多久（导入、备份、建索引）：3dp 的细线，底是底槽色，朱色的一截从左走到右再重来。
 * 减少动效时那一截停在中间不动。知道进度的用 [FillBar]。读屏报“进度不确定”。
 */
@Composable
internal fun BusyLine(modifier: Modifier = Modifier) {
    val c = currentGroupedColorsOrTheme()
    val sweep = if (Effects.noMotion) null else rememberInfiniteTransition(label = "busyLine").animateFloat(
        0f, 1f, infiniteRepeatable(tween(Motion.BREATH, easing = Motion.Breath)), label = "busyLineAt",
    )
    Canvas(modifier.fillMaxWidth().height(3.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(c.track, cornerRadius = r)
        // 从左边外面进、右边外面出；在绘制时读位置，只重画，不重组。
        val w = size.width * 0.38f
        val x = if (sweep == null) (size.width - w) / 2 else -w + (size.width + w) * sweep.value
        val from = x.coerceAtLeast(0f)
        val to = (x + w).coerceAtMost(size.width)
        if (to > from) drawRoundRect(c.tint, topLeft = Offset(from, 0f), size = Size(to - from, size.height), cornerRadius = r)
    }
}

/**
 * 大入口卡片（作品页的 2×2）：左上一个淡底图标（同 [RowIcon]），右上小箭头；下面名字（15sp 半粗）和要紧的状态（次要色 12sp，最多两行）。
 * 卡片底色、16dp 圆角、至少 84dp 高，整张能点，按下有和行一样的灰底；读屏把名字和状态连成一句念。
 */
@Composable
internal fun EntryCard(
    title: String,
    value: String?,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    /** 一组入口里最常用的那个：墨色底、纸色字（一页只有这一块是实心的）。 */
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val base = LocalGroupedColors.current
    // 墨色那块把配色反过来：底是墨、字是纸色，图标、箭头、说明跟着变浅。
    val c = if (primary && enabled) base.copy(cell = base.ink, label = base.onInk, secondary = base.onInk.copy(alpha = 0.72f), tertiary = base.onInk.copy(alpha = 0.6f)) else base
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Column(
        modifier
            .heightIn(min = 84.dp)
            .clip(RoundedCornerShape(Radius.Large))
            .background(c.cell)
            .background(pressHighlight(pressed))
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = c.label, modifier = Modifier.size(20.dp))
            Spacer(Modifier.weight(1f))
            Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(title, color = if (enabled) c.label else c.tertiary, fontSize = TypeScale.Body, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (value != null) Text(value, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// ---------- 分类色、彩色小卡片 ----------

/**
 * 分类色：设定包十几类文档、细纲卡几项各挂一个颜色时用。都从语义色来——强调色、提醒色、成功色、次要色，
 * 加上写作建议里口吻的紫、AI 腔的青（[suggestPalette]），再加一种蓝；蓝和别的撞了就转色相（[distinctFrom]）。
 * 删除色不在里面：红留给“放不下、出错”。颜色只是帮着认，卡片上同时有图标和文字，墨水屏、色弱下靠它们分。
 */
internal enum class CategoryTone { TINT, BLUE, WARNING, PURPLE, CYAN, SUCCESS, NEUTRAL }

/** 蓝的基准色（总纲、卷纲这类“纲”）：离强调色的朱砂、提醒色的橙都远。 */
private val BlueLight = Color(0xFF2F64A8)
private val BlueDark = Color(0xFF86B3EE)

internal fun categoryColor(tone: CategoryTone, c: GroupedColors): Color =
    (synchronized(categoryPalettes) { categoryPalettes[c] } ?: computeCategoryPalette(c).also { fresh ->
        synchronized(categoryPalettes) { categoryPalettes[c] = fresh }
    }).getValue(tone)

/** 最近用过的几套配色（同 [suggestPalette]：每张卡片都要取一次，转色相要试几十次）。 */
private val categoryPalettes = object : LinkedHashMap<GroupedColors, Map<CategoryTone, Color>>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GroupedColors, Map<CategoryTone, Color>>?) = size > 8
}

private fun computeCategoryPalette(c: GroupedColors): Map<CategoryTone, Color> {
    val cards = listOf(c.cell, c.background)
    val suggest = suggestPalette(c)
    val purple = suggest.getValue(SuggestKind.VOICE)
    val cyan = suggest.getValue(SuggestKind.CLICHE)
    val blue = (if (c.dark) BlueDark else BlueLight).distinctFrom(listOf(c.tint, c.destructive, c.warning, purple, cyan, c.success), cards)
    return CategoryTone.entries.associateWith { t ->
        when (t) {
            CategoryTone.TINT -> c.tint
            CategoryTone.BLUE -> blue
            CategoryTone.WARNING -> c.warning
            CategoryTone.PURPLE -> purple
            CategoryTone.CYAN -> cyan
            CategoryTone.SUCCESS -> c.success
            CategoryTone.NEUTRAL -> c.secondary
        }.readableOn(cards)
    }
}

/** 行首图标（[RowIcon]）的颜色：从分类色来，不写死色值（见 MeScreen 的 RowIconColors）。 */
@Composable
internal fun rowIconTone(tone: CategoryTone): Color = categoryColor(tone, LocalGroupedColors.current)

/** 分类色的淡底：浅色 8%、深色 16%，叠在卡片底上。 */
internal fun categoryFill(color: Color, c: GroupedColors): Color = lerp(c.cell, color, if (c.dark) 0.16f else 0.08f)

/**
 * 按宽度排的格子：每格不窄于 [minTileWidth]，至少 [minColumns] 列、至多 [maxColumns] 列（411dp 宽的手机三列，360dp 两列，宽屏多几列），
 * 格子等宽铺满，同一行一样高；最后一行不满时左对齐、右边留空。[tile] 画第几格。
 * [minColumns] 默认 2：以前默认 3 列压过了最小宽度，360dp 宽的屏上每格只剩 106dp，“称谓与语气”放大一档字号就截断。
 */
@Composable
internal fun AdaptiveTileGrid(
    count: Int,
    modifier: Modifier = Modifier,
    minColumns: Int = 2,
    maxColumns: Int = 6,
    minTileWidth: Dp = 112.dp,
    spacing: Dp = 8.dp,
    tile: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val columns = adaptiveColumns(maxWidth, minTileWidth, spacing, minColumns, maxColumns)
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            (0 until count).chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                    line.forEach { i -> tile(i, Modifier.weight(1f).fillMaxHeight()) }
                    repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** [AdaptiveTileGrid] 在 [width] 宽里排几列：放得下几格不窄于 [minTileWidth] 的就排几列，再夹在 [minColumns]..[maxColumns] 里。 */
internal fun adaptiveColumns(width: Dp, minTileWidth: Dp, spacing: Dp, minColumns: Int = 2, maxColumns: Int = 6): Int =
    ((width + spacing) / (minTileWidth + spacing)).toInt().coerceIn(minColumns, maxColumns)

/**
 * 彩色统计小卡片（设定包的分类格）：左上分类色淡底的图标，右上一个小标记（[badge]，“常用”“按需”），
 * 下面名字（13sp 半粗）和一两行数字（次要色 12sp）。底是分类色的淡色、12dp 圆角、至少 84dp 高；
 * 选中时描一道 1.5dp 的分类色边、名字变分类色。[dimmed] 为真（这类还空着）时底和图标都用灰，字用第三级灰。
 * 整张能点，读屏念 [description]，选中的念“已选中”。
 */
@Composable
internal fun StatTile(
    title: String,
    icon: ImageVector,
    color: Color,
    lines: List<String>,
    description: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
    selected: Boolean = false,
    dimmed: Boolean = false,
    onClick: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(Radius.Medium)
    val tone = if (dimmed) c.tertiary else color
    Column(
        modifier
            .heightIn(min = 84.dp)
            .clip(shape)
            .background(if (dimmed) c.cell else categoryFill(color, c))
            .background(pressHighlight(pressed))
            .then(if (selected) Modifier.border(1.5.dp, color, shape) else Modifier)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                this.selected = selected
                role = Role.Button
            }
            .padding(horizontal = 10.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(Radius.Small)).background(lerp(c.cell, tone, if (c.dark) 0.24f else 0.14f)), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = tone, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.weight(1f))
            if (badge != null) {
                Text(badge, color = if (dimmed) c.tertiary else c.secondary, fontSize = TypeScale.Micro, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            title,
            color = when {
                dimmed -> c.tertiary
                selected -> color
                else -> c.label
            },
            fontSize = TypeScale.Caption,
            lineHeight = TypeScale.CaptionLine,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        lines.forEach { line ->
            Text(line, color = if (dimmed) c.tertiary else c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * 分段条：一根 [height] 高、两头圆的条，按 [segments]（字数，颜色）一段段排开，段间留 2dp 缝（颜色之外还靠缝分段）；
 * [scale] 大于各段之和时，余下的部分是 [GroupedColors.fill] 的底（上限还没用完）。不做填充动画，一次画好。读屏念 [description]。
 */
@Composable
internal fun SegmentBar(segments: List<Pair<Int, Color>>, description: String, modifier: Modifier = Modifier, scale: Int = 0, height: Dp = 10.dp) {
    val c = LocalGroupedColors.current
    val total = maxOf(segments.sumOf { it.first }, scale).coerceAtLeast(1)
    Canvas(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)).semantics { contentDescription = description }) {
        drawRect(c.track)
        val gap = 2.dp.toPx()
        var x = 0f
        segments.filter { it.first > 0 }.forEach { (n, color) ->
            val w = size.width * n / total
            drawRect(color, topLeft = Offset(x, 0f), size = Size(if (w - gap > 1f) w - gap else maxOf(w, 1f), size.height))
            x += w
        }
    }
}

// ---------- 审读严重度、旁批 ----------

/** 审读意见的轻重：必改、建议、可选。 */
internal enum class Severity(val label: String) { MUST("必改"), SUGGEST("建议"), OPTIONAL("可选") }

/**
 * 严重度标签：形状不同，不只靠颜色（色弱、墨水屏下也分得出）。
 * 必改是朱色实心块、白字（24dp 高）；建议是赭色 1dp 实线框；可选是次墨 1dp 虚线框（都 22dp 高）。两头全圆。
 */
@Composable
internal fun SeverityTag(severity: Severity, modifier: Modifier = Modifier, text: String = severity.label) {
    val c = LocalGroupedColors.current
    when (severity) {
        Severity.MUST -> Box(
            modifier.heightIn(min = 24.dp).clip(Radius.Full).background(c.tint).padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = c.onTint, fontSize = TypeScale.Footnote, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Severity.SUGGEST -> Box(
            modifier.heightIn(min = 22.dp).border(1.dp, c.warning, Radius.Full).padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = c.warning, fontSize = TypeScale.Footnote, fontWeight = FontWeight.Medium, maxLines = 1)
        }
        Severity.OPTIONAL -> Box(
            modifier
                .heightIn(min = 22.dp)
                .drawBehind {
                    val w = 1.dp.toPx()
                    drawRoundRect(
                        c.secondary,
                        topLeft = Offset(w / 2, w / 2),
                        size = Size(size.width - w, size.height - w),
                        cornerRadius = CornerRadius(size.height / 2),
                        style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))),
                    )
                }
                .padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text, color = c.secondary, fontSize = TypeScale.Footnote, maxLines = 1)
        }
    }
}

/**
 * 印章：22dp 的朱色小方块（5dp 圆角，像一方小印），里面一个宋体白字（“批”“改”“续”）。旁批、AI 的话前面用。
 */
@Composable
internal fun Seal(char: String, modifier: Modifier = Modifier, color: Color = LocalGroupedColors.current.tint) {
    val c = LocalGroupedColors.current
    Box(
        // 印章照实物的小圆角，不用界面的档。
        modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(color).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(char, color = contentColorOn(color, c.onTint), fontSize = TypeScale.Footnote, fontFamily = Fonts.Song, maxLines = 1)
    }
}

/**
 * AI 旁批：前面一枚小朱印（[seal]，默认“批”），后面楷体 15/24 的话。用在 AI 的意见、审读的改法、批注这类“有人在旁边说一句”的地方。
 * [raised] 为真时垫一层白（卡片里），否则透明；读屏念“批注：……”（[label] 改前缀）。
 */
@Composable
internal fun SideNote(
    text: String,
    modifier: Modifier = Modifier,
    seal: String = "批",
    raised: Boolean = false,
    label: String = "批注",
    color: Color = LocalGroupedColors.current.label,
    maxLines: Int = Int.MAX_VALUE,
) {
    val c = LocalGroupedColors.current
    Row(
        modifier
            .fillMaxWidth()
            .then(if (raised) Modifier.clip(RoundedCornerShape(Radius.Medium)).background(c.raised).padding(horizontal = 14.dp, vertical = 12.dp) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = "$label：$text" },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Seal(seal, Modifier.padding(top = 1.dp))
        Text(text, color = color, style = TypeScale.note, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}
