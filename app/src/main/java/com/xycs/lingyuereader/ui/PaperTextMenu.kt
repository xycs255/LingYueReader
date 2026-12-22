package com.xycs.lingyuereader.ui

import android.os.Build
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuComponent
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.CompletableDeferred
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import kotlin.math.roundToInt

/** 写作台加进选字菜单的几项的键：“润色”“扩写”“缩写”排在横条上（朱色字），别的收进“⋯”。 */
internal data class DeskMenuKey(val label: String, val quick: Boolean)

/** 选字菜单的一项。 */
internal class MenuEntry(val label: String, val desk: Boolean, val onClick: () -> Unit)

/** 选字菜单分两处：[bar] 是横条上的，[more] 收在“⋯”里。 */
internal class MenuLayout(val bar: List<MenuEntry>, val more: List<MenuEntry>)

/**
 * 横条只放最常用的：剪切、复制、全选，再是写作台的几项；粘贴和其他 App 加进来的（翻译这类）收进“⋯”。
 * 没有选中文字时（长按光标）没有剪切、复制，粘贴就放回横条上。
 */
internal fun menuLayout(components: List<TextContextMenuComponent>, session: TextContextMenuSession): MenuLayout {
    val bar = mutableListOf<MenuEntry>()
    val desk = mutableListOf<MenuEntry>()
    val more = mutableListOf<MenuEntry>()
    val selecting = components.any { it.key == TextContextMenuKeys.CopyKey }
    components.forEach { part ->
        when (part) {
            is TextContextMenuItem -> {
                val key = part.key
                val entry = MenuEntry(part.label, key is DeskMenuKey) { part.onClick(session) }
                when {
                    key is DeskMenuKey -> if (key.quick) desk += entry else more += entry
                    key == TextContextMenuKeys.CutKey || key == TextContextMenuKeys.CopyKey || key == TextContextMenuKeys.SelectAllKey -> bar += entry
                    key == TextContextMenuKeys.PasteKey && !selecting -> bar.add(0, entry)
                    else -> more += entry
                }
            }
            // 系统认出来的网址、电话、地址：照系统菜单，点了交给对应的 App。
            else -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                SmartMenuItem.actionOf(part)?.let { action ->
                    more += MenuEntry(action.title.toString(), false) {
                        runCatching { action.actionIntent.send() }
                        session.close()
                    }
                }
            }
        }
    }
    return MenuLayout(bar + desk, more)
}

/**
 * 编辑框的选字菜单换成纸色的：细描边、纸色底、12dp 圆角的一条，浮在选中的字上面（上面放不下就放到下面）。
 * 系统的那条是黑的，和纸本的页面不是一套。[content] 里的编辑框长按、选字时用它；鼠标右键的菜单不变。
 */
@Composable
internal fun PaperTextMenu(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val provider = remember { PaperMenuProvider() }
    DisposableEffect(provider) { onDispose { provider.close() } }
    var anchor by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides provider) {
        Box(modifier.onGloballyPositioned { anchor = it }, propagateMinConstraints = true) {
            content()
            provider.open?.let { open -> MenuPopup(open, open.data) { anchor } }
        }
    }
}

/** 编辑框要开菜单时叫它：一次开一个，编辑框不要了（协程取消）或点过一项就收起来。 */
private class PaperMenuProvider : TextContextMenuProvider {
    class Open(val data: TextContextMenuDataProvider) : TextContextMenuSession {
        val closed = CompletableDeferred<Unit>()

        override fun close() {
            closed.complete(Unit)
        }
    }

    private val one = MutatorMutex()
    var open by mutableStateOf<Open?>(null)
        private set

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) = one.mutate {
        val mine = Open(dataProvider)
        try {
            open = mine
            mine.closed.await()
        } finally {
            open = null
        }
    }

    fun close() {
        open?.close()
    }
}

@Composable
private fun MenuPopup(session: TextContextMenuSession, provider: TextContextMenuDataProvider, anchor: () -> LayoutCoordinates?) {
    val layout by remember(session, provider) { derivedStateOf { menuLayout(provider.data().components, session) } }
    if (layout.bar.isEmpty() && layout.more.isEmpty()) return
    val density = LocalDensity.current
    val place = remember(provider, density) {
        with(density) {
            // 下面要让开选区的把手（约 28dp）。
            AboveSelection(gap = 8.dp.roundToPx(), below = 32.dp.roundToPx(), edge = 12.dp.roundToPx()) {
                anchor()?.takeIf { it.isAttached }?.let(provider::contentBounds)
            }
        }
    }
    // 不抢焦点：菜单开着时照样能拖把手、能打字。
    Popup(popupPositionProvider = place) { MenuCard(layout) }
}

/** 放在选中的字正上方居中；顶上放不下就放到字下面；左右离屏幕边至少 [edge]。 */
internal class AboveSelection(private val gap: Int, private val below: Int, private val edge: Int, private val selection: () -> Rect?) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val rect = selection()?.translate(anchorBounds.left.toFloat(), anchorBounds.top.toFloat())
            ?: Rect(anchorBounds.left.toFloat(), anchorBounds.top.toFloat(), anchorBounds.right.toFloat(), anchorBounds.top.toFloat())
        val x = (rect.center.x - popupContentSize.width / 2f).roundToInt()
            .coerceIn(edge, (windowSize.width - popupContentSize.width - edge).coerceAtLeast(edge))
        val above = rect.top.roundToInt() - gap - popupContentSize.height
        // 选区顶端滚出编辑框时，菜单贴着编辑框的顶边。
        val top = anchorBounds.top.coerceAtLeast(edge)
        val under = rect.bottom.roundToInt() + below
        val y = when {
            above >= top -> above
            under + popupContentSize.height + edge <= windowSize.height -> under.coerceAtLeast(top)
            else -> top
        }
        return IntOffset(x, y)
    }
}

/** 菜单本身：一横条；点“⋯”换成竖排的一张，列出收起来的几项。 */
@Composable
internal fun MenuCard(layout: MenuLayout) {
    val c = currentGroupedColorsOrTheme()
    val shape = RoundedCornerShape(Radius.Medium)
    var more by remember { mutableStateOf(false) }
    Box(Modifier.clip(shape).background(c.background).border(Spacing.Hairline, c.outline, shape)) {
        if (more || layout.bar.isEmpty()) {
            Column(Modifier.width(IntrinsicSize.Max).widthIn(min = 160.dp).heightIn(max = 288.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                layout.more.forEach { e ->
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = e.onClick).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) { Text(e.label, color = if (e.desk) c.tint else c.label, fontSize = TypeScale.Body, maxLines = 1) }
                }
            }
        } else {
            Row(Modifier.widthIn(max = 560.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                // 字号调大、放不下时横条自己左右滑，“⋯”总露着。
                Row(Modifier.weight(1f, fill = false).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    layout.bar.forEachIndexed { i, e ->
                        if (e.desk && i > 0 && !layout.bar[i - 1].desk) Box(Modifier.padding(horizontal = 2.dp).size(Spacing.Hairline, 18.dp).background(c.outline))
                        Box(
                            Modifier.sizeIn(minWidth = 44.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = e.onClick).padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(e.label, color = if (e.desk) c.tint else c.label, fontSize = TypeScale.Body, fontWeight = if (e.desk) FontWeight.Medium else null, maxLines = 1) }
                    }
                }
                if (layout.more.isNotEmpty()) {
                    Box(
                        Modifier.size(44.dp, 48.dp).clickable(role = Role.Button) { more = true }.semantics { contentDescription = "更多操作" },
                        contentAlignment = Alignment.Center,
                    ) { Icon(LingYueIcons.More, contentDescription = null, tint = c.label, modifier = Modifier.size(18.dp)) }
                }
            }
        }
    }
}
