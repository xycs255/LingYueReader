package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Missed
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.ui.glass.readerSurface
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text

/** 边看边取的书翻到了还没取来的一章：正在取，或没取成的原因和“重试”。取来了就收起，正文已经换上。 */
@Composable
internal fun OnlineChapterNotice(vm: AppViewModel, place: ReadingPlace, bookId: String, palette: ReaderPalette, modifier: Modifier, onSwitch: () -> Unit) {
    val chapter = place.chapter
    var waiting by remember(chapter) { mutableStateOf(false) }
    LaunchedEffect(chapter) {
        // 多半一眨眼就来了：等一会儿还没来再说，免得闪一下。
        delay(300)
        waiting = chapter.pending
        chapter.arrive()
        waiting = false
    }
    val failed by vm.online.failed.collectAsStateWithLifecycle()
    val reason = failed[bookId to place.chapterIndex]
    // 收起时还是刚才那句，不在淡出的工夫变样。
    var shown by remember { mutableStateOf<Missed?>(null) }
    if (waiting) shown = reason
    AnimatedVisibility(
        visible = waiting,
        enter = Effects.enter(fadeIn(Motion.standard(Motion.SHORT))),
        exit = Effects.exit(fadeOut(Motion.exit(Motion.SHORT))),
        modifier = modifier,
    ) {
        val missed = shown
        if (missed == null) {
            Row(
                Modifier.readerSurface(Radius.Full, palette).padding(horizontal = 20.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Spinner(color = palette.accent)
                Text("正在取这一章", color = palette.text, fontSize = TypeScale.Body)
            }
        } else {
            Column(
                Modifier.padding(horizontal = 32.dp).widthIn(max = 320.dp).readerSurface(RoundedCornerShape(Radius.Large), palette)
                    .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("这一章没取成", color = palette.text, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
                Text(missed.why, color = palette.secondary, fontSize = TypeScale.Caption, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = 4.dp)) {
                    val verify = missed.page?.let { "去验证" to { vm.online.verify(bookId, place.chapterIndex, it) } }
                    listOfNotNull(verify, "重试" to { vm.online.at(bookId, place.chapterIndex) }, "换源" to onSwitch).forEach { (label, act) ->
                        Row(
                            Modifier.clip(Radius.Full).clickable(role = Role.Button, onClick = act).heightIn(min = 48.dp).padding(horizontal = if (verify == null) 24.dp else 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { Text(label, color = palette.accent, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium) }
                    }
                }
            }
        }
    }
}
