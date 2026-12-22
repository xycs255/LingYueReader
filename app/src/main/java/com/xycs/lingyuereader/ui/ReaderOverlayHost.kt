package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.ReviewBook
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.tts.ReadAloudState

/**
 * 阅读页的浮层都从这里画，从下到上：页底的条、菜单、选字操作条、远眺提醒、大图、面板。
 * 开着哪些、返回键先关谁、谁开着时别的让不让，规则都在 [ReaderOverlayState]。
 */
@Composable
internal fun BoxScope.ReaderOverlayHost(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    place: ReadingPlace,
    entry: BookEntry,
    aloud: ReadAloudState?,
    settings: ReaderSettings,
    palette: ReaderPalette,
    styles: ReaderStyles,
    tracker: SelectionTracker,
    selected: Highlight?,
    images: BookImages,
    autoLines: Float,
    insets: ReaderInsets,
    nightCause: NightCause?,
    /** 打开着的是自己的作品：选字操作条换成审稿的，有“记下了”、就地改、AI 改这一层。 */
    reviewBook: ReviewBook?,
) {
    val listening = aloud?.takeIf { it.bookId == entry.id }
    val lookup by vm.words.lookup.collectAsStateWithLifecycle()
    val aiSession by vm.ai.session.collectAsStateWithLifecycle()
    val reviewPanel by vm.review.panel.collectAsStateWithLifecycle()
    // 离开阅读页，开着的那一层跟着收（没存的改动不留到下一本书上）。
    DisposableEffect(vm) { onDispose { if (vm.review.panel.value?.place != null) vm.review.close() } }
    val dismiss: (ReaderLayer) -> Unit = { layer ->
        when (layer) {
            ReaderLayer.LOOKUP -> vm.words.closeLookup()
            ReaderLayer.AI -> vm.ai.close()
            ReaderLayer.REVIEW -> vm.review.close()
            else -> overlays.change { close(layer) }
        }
    }
    LaunchedEffect(aloud == null) { if (aloud == null) overlays.change { listeningEnded() } }
    val selecting = vm.words.selection.collectAsStateWithLifecycle().value != null
    LaunchedEffect(selecting) { if (!selecting) overlays.change { selectionEnded() } }
    // 面板自己也接返回键（miuix 的面板、侧栏的窗口，设置面板里还要先退回上一页），比这里后登记、先轮到，关的是同一层；
    // 这里接住没有自己处理的（大图）。菜单开着时不拦，直接离开这本书。
    val onTop = overlays.state.backCloses(lookup = lookup != null, ai = aiSession != null, review = reviewPanel != null)
    BackHandler(enabled = onTop != null) { onTop?.let(dismiss) }

    ReaderBottomBars(vm, overlays, listening, entry.id, settings, palette, autoLines, insets.bottom)
    ReaderMenu(vm, overlays, place, entry, listening, settings, palette)
    // 操作条盖在页底的条和菜单之上。
    SelectionActions(vm, overlays, place, entry, tracker, selected, palette, insets, reviewing = reviewBook != null)
    if (reviewBook != null) ReviewLayer(vm, place, tracker, palette, styles, insets)
    BreakReminder(enabled = settings.breakReminder, paused = listening != null, palette = palette)
    overlays.state.zoomed?.let { src -> ZoomedImage(src, images) { dismiss(ReaderLayer.ZOOMED) } }
    ReaderPanels(vm, overlays, place, entry, aloud, settings, palette, styles, nightCause, dismiss)
}
