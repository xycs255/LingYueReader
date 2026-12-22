package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.data.TapAction
import com.xycs.lingyuereader.data.TapZones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 阅读页浮层的规则。一部分一条条写明；另一部分把合到一处之前散在阅读页里的判断原样抄在这里，
 * 所有开关的组合都比一遍，保证搬家前后一样。
 */
class ReaderOverlaysTest {
    private val none = ReaderOverlayState()
    private val menu = none.copy(menu = true)
    private val sheets = listOf(
        ReaderSheet.Catalog, ReaderSheet.Settings(), ReaderSheet.Settings(more = true), ReaderSheet.Paragraph(0, 3, 1..4),
        ReaderSheet.MultiNote, ReaderSheet.Card(QuoteCardContent("渡口的灯亮了一夜。", "渡灯", null, "第一章")), ReaderSheet.ReadAloud,
    )

    private val both = listOf(false, true)

    /** 所有开关的组合。 */
    private val everyState = both.flatMap { m ->
        listOf(null, ReaderSheet.Catalog).flatMap { s ->
            listOf(null, AiTool.NOTES).flatMap { t ->
                listOf(null, "n1").flatMap { f ->
                    listOf(null, "img/1.png").flatMap { z ->
                        both.flatMap { a -> both.map { p -> ReaderOverlayState(m, s, t, f, z, a, p) } }
                    }
                }
            }
        }
    }

    @Test fun openingAPanelClosesTheMenuAndReplacesTheOldPanel() {
        for (sheet in sheets) {
            val open = menu.open(sheet)
            assertEquals(sheet, open.sheet)
            assertFalse("打开 $sheet 时菜单收起", open.menu)
            assertFalse("关掉以后菜单不回来", open.close(ReaderLayer.SHEET).menu)
        }
        assertEquals(ReaderSheet.MultiNote, none.open(ReaderSheet.Catalog).open(ReaderSheet.MultiNote).sheet)
        // 开面板不打断自动滚动，只是停一停。
        val auto = none.startAutoScroll().open(ReaderSheet.Settings())
        assertTrue(auto.autoScroll)
        assertFalse(auto.autoRuns(selecting = false))
        assertTrue(auto.close(ReaderLayer.SHEET).autoRuns(selecting = false))
    }

    @Test fun startingAutoScrollClosesTheMenuAndAlwaysStartsRunning() {
        val started = menu.copy(autoPaused = true).startAutoScroll()
        assertEquals(none.copy(autoScroll = true), started)
        // 停下时“已暂停”留着：控制条收起的那一下还照原样显示，不闪一下“暂停”。
        assertEquals(none.copy(autoPaused = true), started.toggleAutoPause().stopAutoScroll())
    }

    @Test fun listeningPanelClosesWhenListeningEnds() {
        assertNull(none.open(ReaderSheet.ReadAloud).listeningEnded().sheet)
        val catalog = none.open(ReaderSheet.Catalog)
        assertSame("别的面板不受影响", catalog, catalog.listeningEnded())
    }

    @Test fun noteOnASelectionClosesWhenTheSelectionIsGone() {
        assertNull(none.open(ReaderSheet.MultiNote).selectionEnded().sheet)
        val settings = none.open(ReaderSheet.Settings(more = true))
        assertSame("设置面板不受影响：切繁简时它开着", settings, settings.selectionEnded())
    }

    @Test fun backClosesTheTopLayerOnly() {
        val all = ReaderOverlayState(menu = true, sheet = ReaderSheet.Catalog, aiTool = AiTool.NOTES, footnote = "n1", zoomed = "a.png", autoScroll = true)
        var state = all
        var lookup = true
        var ai = true
        var review = true
        val order = generateSequence {
            state.backCloses(lookup, ai, review)?.also { layer ->
                when (layer) {
                    ReaderLayer.LOOKUP -> lookup = false
                    ReaderLayer.AI -> ai = false
                    ReaderLayer.REVIEW -> review = false
                    else -> state = state.close(layer)
                }
            }
        }.toList()
        assertEquals(ReaderLayer.entries.toList(), order)
        // 剩下菜单和自动滚动：都不拦返回键，直接离开这本书。
        assertEquals(ReaderOverlayState(menu = true, autoScroll = true), state)
        assertNull(state.backCloses(lookup = false, ai = false))
        // 查词、AI 对话、审稿归应用管，这里关不了。
        assertSame(all, all.close(ReaderLayer.REVIEW))
        assertSame(all, all.close(ReaderLayer.LOOKUP))
        assertSame(all, all.close(ReaderLayer.AI))
    }

    @Test fun tapDoesOneThingAtATime() {
        // 有划选：只取消划选，菜单、翻页都不动。
        assertEquals(ReaderTap.ClearSelection, menu.tap(selecting = true, tapToTurn = true, action = TapAction.NEXT))
        // 自动滚动着：暂停、再点继续；菜单开着时先收菜单。
        val auto = none.startAutoScroll()
        assertEquals(ReaderTap.Overlays(auto.copy(autoPaused = true)), auto.tap(false, true, TapAction.NEXT))
        assertEquals(ReaderTap.Overlays(auto), auto.copy(menu = true).tap(false, true, TapAction.NEXT))
        assertEquals(ReaderTap.Overlays(none), menu.tap(false, true, TapAction.NEXT))
        assertEquals(ReaderTap.TurnPage(true), none.tap(false, true, TapAction.NEXT))
        assertEquals(ReaderTap.TurnPage(false), none.tap(false, true, TapAction.PREV))
        assertEquals(ReaderTap.Overlays(menu), none.tap(false, true, TapAction.MENU))
        assertEquals(ReaderTap.Nothing, none.tap(false, true, TapAction.NONE))
        // 没开点按翻页：点哪里都是叫出菜单。
        assertEquals(ReaderTap.Overlays(menu), none.tap(false, false, TapAction.NEXT))
    }

    @Test fun whileReviewingALineNothingElseMoves() {
        val auto = none.startAutoScroll()
        for (s in listOf(none, menu, auto)) {
            assertEquals(ReaderTap.CloseReview, s.tap(false, true, TapAction.NEXT, review = true))
            assertNull(s.bottomBar(listening = true, canReturn = true, review = true))
            assertFalse(s.volumeKeysTurn(lookup = false, ai = false, playing = false, review = true))
            assertFalse(s.autoRuns(selecting = false, review = true))
        }
        assertEquals("还划着字：先取消划选", ReaderTap.ClearSelection, none.tap(true, true, TapAction.NEXT, review = true))
    }

    @Test fun theMenuCanAlwaysBeCalledUp() {
        assertEquals(TapAction.PREV, tapActionAt(TapZones.DEFAULT, 0.1f, 0.5f))
        assertEquals(TapAction.MENU, tapActionAt(TapZones.DEFAULT, 0.5f, 0.5f))
        // 自己设的九宫格里没有菜单：中间那格还是菜单，其余照设的来。
        val zones = List(9) { TapAction.NEXT }
        assertEquals(TapAction.MENU, tapActionAt(zones, 0.5f, 0.5f))
        assertEquals(TapAction.NEXT, tapActionAt(zones, 0.5f, 0.1f))
        // 别处有菜单时，中间照设的来。
        assertEquals(TapAction.NEXT, tapActionAt(zones.toMutableList().also { it[0] = TapAction.MENU }, 0.5f, 0.5f))
    }

    /** 期望值是合并前散在阅读页里的原式，照抄过来的。 */
    @Test fun everyCombinationMatchesTheOldConditions() {
        for (s in everyState) for (selecting in both) for (lookup in both) for (ai in both) for (listening in both) {
            val at = "$s selecting=$selecting lookup=$lookup ai=$ai listening=$listening"
            assertEquals(at, s.autoScroll && !s.autoPaused && !s.menu && s.sheet == null && !selecting && s.footnote == null, s.autoRuns(selecting))
            assertEquals(at, s.sheet == null && !lookup && !ai && s.footnote == null && s.aiTool == null && !listening, s.volumeKeysTurn(lookup, ai, playing = listening))
            assertEquals(at, !(s.menu || s.sheet != null), s.pressRing)
            for (back in both) {
                val shown = buildList {
                    if (back && !s.menu && !listening && !s.autoScroll) add(ReaderBottomBar.RETURN)
                    if (listening && !s.menu) add(ReaderBottomBar.LISTENING)
                    if (s.autoScroll && !listening && !s.menu) add(ReaderBottomBar.AUTO_SCROLL)
                }
                assertEquals(at, shown, listOfNotNull(s.bottomBar(listening, canReturn = back)))
            }
        }
    }

    @Test fun everyTapMatchesTheOldOrder() {
        for (s in everyState) for (selecting in both) for (tapToTurn in both) for (action in TapAction.entries) {
            val old = when {
                selecting -> ReaderTap.ClearSelection
                s.autoScroll && !s.menu -> ReaderTap.Overlays(s.copy(autoPaused = !s.autoPaused))
                s.menu -> ReaderTap.Overlays(s.copy(menu = false))
                !tapToTurn -> ReaderTap.Overlays(s.copy(menu = true))
                action == TapAction.PREV -> ReaderTap.TurnPage(false)
                action == TapAction.NEXT -> ReaderTap.TurnPage(true)
                action == TapAction.MENU -> ReaderTap.Overlays(s.copy(menu = true))
                else -> ReaderTap.Nothing
            }
            assertEquals("$s $selecting $tapToTurn $action", old, s.tap(selecting, tapToTurn, action))
        }
    }
}
