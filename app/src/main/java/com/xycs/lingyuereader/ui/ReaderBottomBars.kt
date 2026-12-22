package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.tts.ReadAloudState
import com.xycs.lingyuereader.ui.glass.readerSurface
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/** 贴着页底的一条：听书控制条、自动滚动控制条、“回到刚才”，同时只出一条（见 [ReaderOverlayState.bottomBar]）。 */
@Composable
internal fun BoxScope.ReaderBottomBars(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    /** 正在听这本书时的听书状态。 */
    listening: ReadAloudState?,
    bookId: String,
    settings: ReaderSettings,
    palette: ReaderPalette,
    /** 自动滚动每分钟几行。 */
    autoLines: Float,
    bottomInset: Dp,
) {
    val returnPoint by vm.reading.returnPoint.collectAsStateWithLifecycle()
    val back = returnPoint?.takeIf { it.bookId == bookId }
    val state = overlays.state
    val review by vm.review.panel.collectAsStateWithLifecycle()
    val bar = state.bottomBar(listening != null, back != null, review = review != null)
    AnimatedVisibility(
        visible = bar == ReaderBottomBar.RETURN,
        // 从页底升上来，轻轻弹一下。
        enter = Effects.enter(slideInVertically(Motion.pop()) { it / 2 } + fadeIn(Motion.standard(Motion.SHORT)) + scaleIn(Motion.pop(), initialScale = 0.9f)),
        exit = Effects.exit(slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + 4.dp),
    ) {
        back?.let { ReturnChip(it.chapterTitle, palette, onReturn = vm.reading::jumpBack, onDismiss = vm.reading::clearReturnPoint) }
    }
    AnimatedVisibility(
        visible = bar == ReaderBottomBar.LISTENING,
        enter = Effects.enter(slideInVertically(Motion.emphasized(Motion.MEDIUM)) { it / 2 } + fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        listening?.let { l ->
            if (l.review) ReviewListenPanel(l, palette, onSettings = { overlays.change { open(ReaderSheet.ReadAloud) } })
            else ReadAloudBar(
                l,
                palette,
                onSettings = { overlays.change { open(ReaderSheet.ReadAloud) } },
                returnChapter = back?.chapterTitle,
                onReturn = vm.reading::jumpBack,
            )
        }
    }
    AnimatedVisibility(
        visible = bar == ReaderBottomBar.AUTO_SCROLL,
        enter = Effects.enter(slideInVertically(Motion.emphasized(Motion.MEDIUM)) { it / 2 } + fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(slideOutVertically(Motion.exit()) { it / 2 } + fadeOut(Motion.exit())),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        AutoScrollBar(
            lines = autoLines,
            paused = state.autoPaused,
            paged = settings.pageMode != PageMode.SCROLL,
            palette = palette,
            onToggle = { overlays.change { toggleAutoPause() } },
            onSpeed = { v -> vm.settings.update { it.copy(autoScrollLines = v) } },
            onStop = { overlays.change { stopAutoScroll() } },
        )
    }
}

/** 跳转后浮在页底的“回到刚才”。 */
@Composable
private fun ReturnChip(title: String, palette: ReaderPalette, onReturn: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier
            .readerSurface(Radius.Full, palette)
            .padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 240.dp)
                .heightIn(min = 48.dp)
                .clip(Radius.Full)
                .clickable(role = Role.Button, onClick = onReturn)
                .padding(start = 12.dp, end = 6.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(LingYueIcons.Back, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
            Text("回到刚才 · $title", color = palette.accent, fontSize = TypeScale.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            LingYueIcons.Close,
            contentDescription = "不用回去",
            tint = palette.secondary,
            modifier = Modifier
                .size(48.dp)
                .clip(Radius.Full)
                .clickable(role = Role.Button, onClick = onDismiss)
                .padding(15.dp),
        )
    }
}
