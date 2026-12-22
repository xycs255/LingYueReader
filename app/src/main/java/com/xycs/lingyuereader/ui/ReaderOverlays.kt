package com.xycs.lingyuereader.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xycs.lingyuereader.data.TapAction
import com.xycs.lingyuereader.data.TapZones

/*
 * 阅读页的浮层：同一时刻开着什么、谁和谁互斥、点一下正文和按一下返回键各轮到谁，都在这里定；画在 ReaderOverlayHost 里画。
 *
 * 规则（都是纯函数，见 [ReaderOverlayState]，单元测试 ReaderOverlaysTest 一条条对着）：
 *  1. 面板（[ReaderSheet]）同时只开一个，开新的就换掉旧的；一开面板菜单就收起，关掉以后菜单不再回来。
 *  2. AI 工具、注释、大图各开各的，不碰菜单。从菜单里点 AI 的哪一项，菜单在点的那一下就收起。
 *  3. 跳走（换章、目录、书签、进度条）、开始听书、开始自动滚动、长按选字时菜单收起。
 *  4. 点一下正文，按先后只做一件事：有划选先取消划选；自动滚动着（菜单没开）是暂停 / 继续；菜单开着就收起；
 *     没开“点按翻页”就叫出菜单；其余看点在九宫格的哪一格。
 *  5. 返回键先关盖在最上面的一层：查词 → AI 面板 → AI 工具 → 注释 → 面板 → 审稿的那一层 → 大图。
 *     菜单、划选、自动滚动、页底的条都不拦返回键：直接离开这本书。
 *  6. 页底的条同时只出一条，菜单开着时一条都不出：听书的控制条最先，其次自动滚动的，最后“回到刚才”。
 *  7. 自动滚动在菜单、面板、注释开着和有划选时停住，关掉接着走。
 *  8. 音量键只在纯读书时翻页：开着任何面板，或者正在听书，音量键调音量。菜单开着时照样翻。
 *  9. 审稿的那一层（记下了、就地改、AI 改）开着时页底的条都不出；点一下正文收起“记下了”，在改的不动，免得丢字。
 * 10. 长按蓄力环在菜单、面板开着时不出现。
 */

/** 阅读页自己的面板，同时只开一个。 */
internal sealed interface ReaderSheet {
    data object Catalog : ReaderSheet
    /** 阅读设置；[more] 为真时从“更多设置”那页开始（底栏的“更多”），否则从“外观”开始。 */
    data class Settings(val more: Boolean = false) : ReaderSheet
    /** 第 [chapter] 章的第 [block] 段。滚动模式几章同在屏幕上，不一定是眼前那章。 */
    data class Paragraph(val chapter: Int, val block: Int, val selection: IntRange? = null) : ReaderSheet
    /** 跨段落划线。 */
    data object MultiNote : ReaderSheet
    data class Card(val content: QuoteCardContent) : ReaderSheet
    data object ReadAloud : ReaderSheet
    /** 换源：网页书源的书才有。 */
    data object SwitchSource : ReaderSheet
}

/** 会盖住书页、接返回键的浮层，从上到下。 */
internal enum class ReaderLayer { LOOKUP, AI, AI_TOOL, FOOTNOTE, SHEET, REVIEW, ZOOMED }

/** 贴着页底的一条。 */
internal enum class ReaderBottomBar { LISTENING, AUTO_SCROLL, RETURN }

/** 点一下正文的结果。 */
internal sealed interface ReaderTap {
    data object ClearSelection : ReaderTap
    data object CloseReview : ReaderTap
    data class TurnPage(val forward: Boolean) : ReaderTap
    /** 浮层变成 [state]（菜单叫出来 / 收起、自动滚动暂停 / 继续）。 */
    data class Overlays(val state: ReaderOverlayState) : ReaderTap
    data object Nothing : ReaderTap
}

/** 阅读页自己管的浮层。查词、AI 对话、划选、听书归应用管（它们离开阅读页还要接着用），由调用处把开没开着传进来。 */
internal data class ReaderOverlayState(
    val menu: Boolean = false,
    val sheet: ReaderSheet? = null,
    /** AI 工具面板（对话记录、人物表、读书笔记）。 */
    val aiTool: AiTool? = null,
    /** 点开的注释（键）。 */
    val footnote: String? = null,
    /** 长按插图（漫画、PDF 的页）打开的大图。 */
    val zoomed: String? = null,
    /** 自动滚动：开着时点正文是暂停 / 继续。 */
    val autoScroll: Boolean = false,
    val autoPaused: Boolean = false,
    /** 从哪一章的章末点开的“AI 伴读”；从菜单里开的为空，按眼前那一章。 */
    val companionOf: Int? = null,
) {
    fun open(sheet: ReaderSheet) = copy(sheet = sheet, menu = false)

    fun closeMenu() = copy(menu = false)

    fun startAutoScroll() = copy(autoScroll = true, autoPaused = false, menu = false)

    fun openTool(tool: AiTool, companionOf: Int? = null) = copy(aiTool = tool, companionOf = companionOf)

    fun stopAutoScroll() = copy(autoScroll = false)

    fun toggleAutoPause() = copy(autoPaused = !autoPaused)

    /** 听书停了（包括定时到点）：听书面板没有内容可显示，跟着关掉，不留一个看不见的“开着”。 */
    fun listeningEnded() = if (sheet == ReaderSheet.ReadAloud) copy(sheet = null) else this

    /** 划选没了：给它写批注的面板没有对着的字，跟着关掉。 */
    fun selectionEnded() = if (sheet == ReaderSheet.MultiNote) copy(sheet = null) else this

    /** 关掉一层；查词、AI 对话、审稿归应用管，不在这里关。 */
    fun close(layer: ReaderLayer) = when (layer) {
        ReaderLayer.LOOKUP, ReaderLayer.AI, ReaderLayer.REVIEW -> this
        ReaderLayer.AI_TOOL -> copy(aiTool = null)
        ReaderLayer.FOOTNOTE -> copy(footnote = null)
        ReaderLayer.SHEET -> copy(sheet = null)
        ReaderLayer.ZOOMED -> copy(zoomed = null)
    }

    /** 返回键关哪一层；为空时阅读页不拦，交给导航（离开这本书）。 */
    fun backCloses(lookup: Boolean, ai: Boolean, review: Boolean = false): ReaderLayer? = when {
        lookup -> ReaderLayer.LOOKUP
        ai -> ReaderLayer.AI
        aiTool != null -> ReaderLayer.AI_TOOL
        footnote != null -> ReaderLayer.FOOTNOTE
        sheet != null -> ReaderLayer.SHEET
        review -> ReaderLayer.REVIEW
        zoomed != null -> ReaderLayer.ZOOMED
        else -> null
    }

    /** 点一下正文；[action] 是点在的那一格做什么（见 [tapActionAt]）。 */
    fun tap(selecting: Boolean, tapToTurn: Boolean, action: TapAction, review: Boolean = false): ReaderTap = when {
        // 有划选时，点一下只是取消划选。
        selecting -> ReaderTap.ClearSelection
        review -> ReaderTap.CloseReview
        autoScroll && !menu -> ReaderTap.Overlays(toggleAutoPause())
        menu -> ReaderTap.Overlays(closeMenu())
        !tapToTurn -> ReaderTap.Overlays(copy(menu = true))
        else -> when (action) {
            TapAction.PREV -> ReaderTap.TurnPage(forward = false)
            TapAction.NEXT -> ReaderTap.TurnPage(forward = true)
            TapAction.MENU -> ReaderTap.Overlays(copy(menu = true))
            TapAction.NONE -> ReaderTap.Nothing
        }
    }

    /** 自动滚动这会儿该不该走。 */
    fun autoRuns(selecting: Boolean, review: Boolean = false): Boolean =
        !review && autoScroll && !autoPaused && !menu && sheet == null && !selecting && footnote == null

    /** 音量键这会儿翻不翻页（设置里开没开另算）。 */
    fun volumeKeysTurn(lookup: Boolean, ai: Boolean, playing: Boolean, review: Boolean = false): Boolean =
        !review && sheet == null && !lookup && !ai && footnote == null && aiTool == null && !playing

    /** 长按正文时画不画蓄力环。 */
    val pressRing: Boolean get() = !menu && sheet == null

    /** 页底出哪一条；[canReturn] 是跳转过、可以“回到刚才”。 */
    fun bottomBar(listening: Boolean, canReturn: Boolean, review: Boolean = false): ReaderBottomBar? = when {
        menu || review -> null
        listening -> ReaderBottomBar.LISTENING
        autoScroll -> ReaderBottomBar.AUTO_SCROLL
        canReturn -> ReaderBottomBar.RETURN
        else -> null
    }
}

/** 点在正文 [x]、[y]（0..1）处做什么：哪一格都不是菜单时，中间那格仍打开菜单，免得菜单再也叫不出来。 */
internal fun tapActionAt(zones: List<TapAction>, x: Float, y: Float): TapAction {
    val i = TapZones.indexOf(x, y)
    return if (i == 4 && TapAction.MENU !in zones) TapAction.MENU else zones[i]
}

/** 阅读页上浮层的唯一一份状态。不跟着换章重建：换章时开着的面板、自动滚动都留着。 */
@Stable
internal class ReaderOverlays {
    var state by mutableStateOf(ReaderOverlayState())
        private set

    /** 改浮层只走这里：`overlays.change { open(ReaderSheet.Catalog) }`。 */
    fun change(next: ReaderOverlayState.() -> ReaderOverlayState) {
        state = state.next()
    }

    fun closeMenu() = change { closeMenu() }

    fun closeSheet() = change { close(ReaderLayer.SHEET) }
}
