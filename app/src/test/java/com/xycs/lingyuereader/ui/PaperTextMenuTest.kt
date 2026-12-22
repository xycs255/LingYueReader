package com.xycs.lingyuereader.ui

import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSeparator
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

/** 选字菜单：哪几项在横条上、哪几项收进“⋯”，一项都不丢；菜单放在选中的字上面还是下面。 */
class PaperTextMenuTest {
    private val clicked = mutableListOf<String>()
    private val session = object : TextContextMenuSession {
        override fun close() = Unit
    }

    private fun item(key: Any, label: String) = TextContextMenuItem(key, label) { clicked += label }

    @Test
    fun commonActionsAreOnTheBarAndTheRestGoesUnderMore() {
        val layout = menuLayout(
            listOf(
                item(TextContextMenuKeys.CutKey, "剪切"), item(TextContextMenuKeys.CopyKey, "复制"),
                item(TextContextMenuKeys.PasteKey, "粘贴"), item(TextContextMenuKeys.SelectAllKey, "全选"),
                item("process-text", "翻译"), TextContextMenuSeparator,
                item(DeskMenuKey("润色", quick = true), "润色"), item(DeskMenuKey("选中改", quick = false), "选中改"),
            ),
            session,
        )
        assertEquals(listOf("剪切", "复制", "全选", "润色"), layout.bar.map { it.label })
        assertEquals(listOf("粘贴", "翻译", "选中改"), layout.more.map { it.label })
        assertEquals(listOf("润色", "选中改"), (layout.bar + layout.more).filter { it.desk }.map { it.label })
        layout.more[1].onClick()
        assertEquals(listOf("翻译"), clicked)
    }

    @Test
    fun withNothingSelectedPasteStaysOnTheBar() {
        val layout = menuLayout(listOf(item(TextContextMenuKeys.PasteKey, "粘贴"), item(TextContextMenuKeys.SelectAllKey, "全选")), session)
        assertEquals(listOf("粘贴", "全选"), layout.bar.map { it.label })
        assertEquals(emptyList<String>(), layout.more.map { it.label })
    }

    @Test
    fun menuSitsAboveTheSelectionOrBelowItAndInsideTheScreen() {
        fun at(selection: Rect?) = AboveSelection(gap = 8, below = 32, edge = 12) { selection }
            .calculatePosition(IntRect(0, 100, 400, 800), IntSize(400, 800), LayoutDirection.Ltr, IntSize(300, 48))
        // 选区是编辑框里的坐标，编辑框在窗口里往下 100。
        assertEquals(IntOffset(50, 100 + 200 - 8 - 48), at(Rect(180f, 200f, 220f, 230f)))
        // 第一行：上面放不下，放到字和把手下面。
        assertEquals(IntOffset(50, 100 + 40 + 32), at(Rect(180f, 10f, 220f, 40f)))
        // 靠边的字：菜单离屏幕边 12。
        assertEquals(12, at(Rect(0f, 200f, 20f, 230f)).x)
        assertEquals(400 - 300 - 12, at(Rect(380f, 200f, 400f, 230f)).x)
        // 选中了整屏：上下都放不下，贴着编辑框的顶边。
        assertEquals(100, at(Rect(0f, 0f, 400f, 700f)).y)
    }
}
