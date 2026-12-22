package com.xycs.lingyuereader.ui

import android.content.Context
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Position
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReaderTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

/** 从头读到下一章：滚过章界，页脚、进度跟着换；重建阅读页还在下一章。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContinuousScrollUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val seed = object : ExternalResource() {
        override fun before() = seedLongBook(context, "SCROLL")
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private fun count(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size

    @Test
    fun readingOnRunsIntoTheNextChapterAndARebuiltReaderStaysThere() {
        compose.waitUntil(10_000) { count("测试书") > 0 }
        compose.onAllNodesWithText("测试书")[0].performClick()
        compose.waitUntil(10_000) { count("第1段") > 0 }
        var sawBoth = false
        for (i in 1..60) {
            compose.onRoot().performTouchInput { swipeUp(durationMillis = 400) }
            compose.waitForIdle()
            sawBoth = sawBoth || (count("本章完") > 0 && count("第二章正文") > 0)
            // 章名、页脚各一处：眼前已经是第二章。
            if (count("第一章 开端") == 0 && count("第二章 进城") > 0 && count("全书完") > 0) break
        }
        assertTrue("两章在同一屏上接着", sawBoth)
        compose.waitUntil(5_000) { count("第一章 开端") == 0 && count("第二章 进城") > 0 }
        compose.activityRule.scenario.recreate()
        compose.waitUntil(10_000) { count("第二章正文") > 0 }
        compose.waitUntil(10_000) { count("第一章 开端") == 0 && count("第二章 进城") > 0 }
    }
}

/** 往上接章：正看着、正滑着的时候上面多出一章，眼前的行一个像素都不动。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScrollAttachAboveUiTest {
    @get:Rule
    val compose = createComposeRule()

    private fun chapter(n: Int, paras: Int) =
        Chapter("第${n}章", List(paras) { Block.Para("第${n}章第${it}段，林月提着灯在渡口等沈默，老周的船还没有回来，江面上起了雾。") })

    private lateinit var scope: CoroutineScope
    private val spots = mutableListOf<ScrollSpot>()

    private fun show(feed: ScrollFeed) = compose.setContent {
        scope = rememberCoroutineScope()
        Box(Modifier.size(400.dp, 800.dp)) {
            ScrollReader(
                feed = feed, styles = ReaderStyles(ReaderSettings(), ReaderTheme.PAPER.palette()), marks = Marks(),
                topInset = 24.dp, bottomInset = 24.dp, onTap = {},
                selector = { SelectionTracker({ _, _, _ -> }, { _, _ -> }, {}, { _, _, _, _ -> }).inChapter(it) },
                onPosition = { spots += it }, registerTurner = {},
            )
        }
    }

    /** 阅读位置隔一小会儿才报：等它报成这样。 */
    private fun waitSpot(expected: (ScrollSpot) -> Boolean) = compose.waitUntil(5_000) { spots.lastOrNull()?.let(expected) == true }

    private fun top(text: String) = compose.onNodeWithText(text, substring = true).fetchSemanticsNode().positionInRoot.y

    @Test
    fun attachingALongChapterAboveDoesNotMoveTheTextBeingReadEvenWhileScrolling() {
        val book = BookContent("渡灯", null, listOf(chapter(1, 700), chapter(2, 90), chapter(3, 3)))
        val gate = CompletableDeferred<Unit>()
        val feed = ScrollFeed(book, Position(1, 21, 0, 10), listOf(ScrollSection(1, book.chapters[1].blocks))) { index ->
            if (index == 0) gate.await()
            book.chapters[index].blocks
        }
        show(feed)
        compose.waitForIdle()
        assertEquals(1, feed.window.first)
        // 每帧滚 3 像素：上面分几次接上七百段，每一帧眼前那段都只挪这 3 像素。
        compose.mainClock.autoAdvance = false
        val line = "第2章第22段"
        val before = top(line)
        gate.complete(Unit)
        repeat(40) { frame ->
            scope.launch { feed.listState.scrollBy(-3f) }
            compose.mainClock.advanceTimeByFrame()
            assertEquals("第 $frame 帧", before + 3f * (frame + 1), top(line), 0.01f)
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals("整章接上了", listOf(0, 0), listOf(feed.window.first, feed.window.hidden))
        assertEquals(before + 120f, top(line), 0.01f)
        // 接着往上就是上一章的末尾，眼前换成上一章。
        compose.runOnIdle { scope.launch { feed.listState.animateScrollBy(-4_000f) } }
        compose.waitForIdle()
        waitSpot { it.chapter == 0 }
        assertEquals(0, feed.eye)
    }

    @Test
    fun aLastChapterShorterThanTheScreenStaysAtTheTopWhenTheOneAboveIsAttached() {
        val book = BookContent("渡灯", null, listOf(chapter(1, 90), chapter(2, 3)))
        val feed = ScrollFeed(book, Position(1, 0, 0, 0), listOf(ScrollSection(1, book.chapters[1].blocks)))
        show(feed)
        compose.waitForIdle()
        assertEquals(0, feed.window.first)
        waitSpot { it == ScrollSpot(1, 0, 0, 1f) }
        assertEquals("章名在顶上", 92, feed.listState.firstVisibleItemIndex)
        // 往上滚一点再滚回来，仍能回到章名在顶上。
        compose.runOnIdle { scope.launch { feed.listState.scrollBy(-300f) } }
        compose.waitForIdle()
        waitSpot { it.chapter == 0 }
        compose.runOnIdle { scope.launch { feed.listState.scrollBy(2_000f) } }
        compose.waitForIdle()
        waitSpot { it.chapter == 1 }
    }

    @Test
    fun aNeighbourThatCannotBeReadIsTriedAgainInsteadOfCrashing() {
        val book = BookContent("渡灯", null, listOf(chapter(1, 90), chapter(2, 90), chapter(3, 90)))
        var failures = 2
        val feed = ScrollFeed(book, Position(1, 21, 0, 10), listOf(ScrollSection(1, book.chapters[1].blocks))) { index ->
            if (index == 2 && failures-- > 0) throw IOException("正文缓存正在换")
            book.chapters[index].blocks
        }
        show(feed)
        compose.waitUntil(5_000) { feed.window.first == 0 && feed.window.last == 2 }
        assertEquals(-1, failures)
    }

    @Test
    fun scrollingToTheListenedParagraphDoesNotLoseItToAnEarlierArrangement() {
        val book = BookContent("渡灯", null, List(5) { chapter(it + 1, 90) })
        val feed = ScrollFeed(book, Position(1, 21, 0, 10), listOf(ScrollSection(1, book.chapters[1].blocks)))
        show(feed)
        compose.waitForIdle()
        compose.runOnIdle { scope.launch { feed.listState.scrollToItem(feed.window.indexOf(ItemAt(2, 5))!!) } }
        compose.waitUntil(5_000) { feed.window.first == 0 && feed.window.last == 3 }
        // 滚进第四章，第一章开始放掉（先藏起前六十项）；这时听书正好回到第一章，排在这一步后面滚过去。
        compose.mainClock.autoAdvance = false
        compose.runOnUiThread { scope.launch { feed.listState.scrollToItem(feed.window.indexOf(ItemAt(3, 5))!!) } }
        repeat(120) { if (feed.window.hidden == 0) compose.mainClock.advanceTimeByFrame() }
        assertEquals(0 to 60, feed.window.first to feed.window.hidden)
        var shown = false
        compose.runOnUiThread { scope.launch { shown = feed.show(0, 80) } }
        compose.mainClock.autoAdvance = true
        compose.waitUntil(5_000) { shown }
        compose.waitForIdle()
        val visible = feed.listState.layoutInfo.visibleItemsInfo.mapNotNull { ItemAt.of(it.key) }
        assertTrue("滚过去的那一段还在，看得见的是 $visible", ItemAt(0, 81) in visible)
        waitSpot { it.chapter == 0 }
    }

    @Test
    fun flingingAcrossDozensOfTinyChaptersReachesBothEnds() {
        // 每章一两段，还有几章空的。
        val book = BookContent("渡灯", null, List(80) { chapter(it + 1, it % 3) })
        val feed = ScrollFeed(book, Position(0, 0, 0, 0), firstSections(book.chapters, 0, 0, onlyLoaded = false)!!)
        show(feed)
        compose.waitForIdle()
        for (i in 1..60) {
            if (feed.atBookEnd) break
            compose.onRoot().performTouchInput { swipeUp(durationMillis = 60) }
            compose.waitForIdle()
        }
        waitSpot { it.chapter == 79 && it.fraction == 1f }
        assertTrue("往下只会往后", spots.zipWithNext().all { (a, b) -> a.chapter <= b.chapter })
        assertTrue("离远的放掉了", feed.window.first > 40)
        for (i in 1..80) {
            if (spots.last().chapter == 0 && !feed.listState.canScrollBackward) break
            compose.onRoot().performTouchInput { swipeDown(durationMillis = 60) }
            compose.waitForIdle()
        }
        waitSpot { it == ScrollSpot(0, 0, 0, it.fraction) }
        assertEquals(0 to 0, feed.window.first to feed.window.hidden)
        assertTrue("离远的放掉了", feed.window.last < 60)
    }
}
