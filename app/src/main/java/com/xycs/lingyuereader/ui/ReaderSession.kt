package com.xycs.lingyuereader.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.xycs.lingyuereader.BookWeights
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.ReadingSession
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.tts.ReadAloudState
import kotlinx.coroutines.delay

// 把阅读会话（[ReadingSession]，规则都在那里）接到阅读页的生命周期上：什么时候进出、停稳、换了听书的章。

@Composable
internal fun rememberReadingPlace(
    session: ReadingSession,
    screen: Screen.Reader,
    entry: BookEntry,
    content: BookContent,
    sourceContent: BookContent,
    beforeLeaving: () -> Unit,
): ReadingPlace {
    val weights = remember(content) { BookWeights(content) }
    val last = remember { arrayOfNulls<ReadingPlace>(1) }
    return remember(session, screen, content) { session.place(screen, entry, content, sourceContent, weights, last[0], beforeLeaving).also { last[0] = it } }
}

/** 存进度、记阅读时长和字数。单独成一块：位置一直在变，只重组这里。 */
@Composable
internal fun RunSession(session: ReadingSession, place: ReadingPlace, listening: ReadAloudState?, onListeningMoved: suspend (chapter: Int, block: Int?) -> Unit) {
    // 正文换了一份（切繁简、开关译文）也重新起算：各章字数可能变了，不能把差出来的算成读过的。
    DisposableEffect(session, place.content) {
        session.enter(listening?.chapterIndex)
        onDispose {}
    }
    // 只计阅读页在前台的时间：切到后台或离开阅读页时把这段时长记下。
    LifecycleResumeEffect(session, place) {
        session.resume()
        onPauseOrDispose { session.pause(place) }
    }
    // 停下 300 毫秒再存进度，免得滚动时频繁写文件。
    LaunchedEffect(place, place.pos) {
        delay(300)
        session.settle(place)
    }
    // 听书读进下一章时，阅读页跟着换章。只跟“正在读、并且章号真的变了”的那一下：
    // 刚进来时（比如听书暂停着，从搜索结果跳到别的章）不把读者弹回听书所在的章。
    LaunchedEffect(listening?.chapterIndex) {
        session.hear(listening?.chapterIndex, listening?.playing == true, place.chapterIndex)?.let { onListeningMoved(it, listening?.current?.block) }
    }
}
