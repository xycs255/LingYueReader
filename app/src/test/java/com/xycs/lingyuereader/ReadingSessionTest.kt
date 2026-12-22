package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookFormat
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.displayText
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 阅读会话：不起界面，换页、写盘都换成记账的假货。 */
class ReadingSessionTest {
    private fun chapter(title: String, vararg paras: String) = Chapter(title, paras.map { Block.Para(it) })
    private val lamp = BookContent(
        "渡灯", null,
        listOf(
            chapter("第一章 柳岸", "沈默撑着船。".repeat(50), "船头挂着一盏灯。"),
            chapter("第二章 渡口", "林月提着灯。".repeat(50), "老周在岸边等。", "杜娘煮了茶。"),
            chapter("第三章 夜航", "顾长风上了船。".repeat(50)),
        ),
    )

    private class Host(content: BookContent) : ReadingHost {
        var book: OpenBook? = OpenBook(BookEntry("b1", "渡灯", null, BookFormat.TXT, emptyList(), 0, 0, 3, 0, null), content)
        val stack = mutableListOf<Screen.Reader>()
        val queued = mutableListOf<ReadingProgress>()
        var flushes = 0
        var chars = 0L
        val times = mutableListOf<Long>()
        override fun openBook(bookId: String) = book?.takeIf { it.entry.id == bookId }
        override fun page(bookId: String) = stack.lastOrNull { it.bookId == bookId }
        override fun show(page: Screen.Reader) { stack[stack.lastIndex] = page }
        override fun progressChanged(bookId: String, progress: ReadingProgress) { book = book!!.let { it.copy(entry = it.entry.copy(progress = progress)) } }
        override fun queueProgress(bookId: String, progress: ReadingProgress) { queued += progress }
        override fun flushProgress(bookId: String): Job { flushes++; return Job().apply { complete() } }
        override fun addReadChars(chars: Long) { this.chars += chars }
        override fun addReadingTime(bookId: String, millis: Long) { times += millis }
    }

    private val host = Host(lamp)
    private var clock = 10_000L
    private val all = ReadingSessions(host, elapsed = { clock }, now = { clock })
    private val session get() = all.of("b1")

    /** 相当于阅读页（重新）画出来：按栈顶那一页定从哪读起。 */
    private fun openPage(content: BookContent = lamp, source: BookContent = content): ReadingPlace {
        session.enter(null)
        return session.place(host.stack.last(), host.book!!.entry, content, source, BookWeights(content))
    }

    private fun at(chapter: Int, block: Int, char: Int = 0, fraction: Float = 0f) = Position(chapter, block + 1, 0, char, fraction)

    @Test fun rebuiltReaderContinuesWhereItWasReadEvenInAnotherChapter() {
        host.stack += Screen.Reader("b1", 0, 1)
        val place = openPage()
        assertEquals(at(0, 1), place.initial)
        place.moveTo(at(0, 1, 3))
        session.settle(place)
        // 接着往下读进了第二章，栈里还是当初跳到第一章的那一页。
        place.moveTo(at(1, 0, 40))
        assertEquals(1, place.chapterIndex)
        session.settle(place)
        // 旋转屏幕、进搜索再返回：从现在读的地方接着读，会话还是同一份。
        val before = session
        assertEquals(at(1, 0, 40), openPage().initial)
        assertTrue(before === session)
        // 切繁简、改净化规则：正文换了一份，位置照旧（章、段、字由打开书时按锚点找回）。
        val converted = lamp.copy(chapters = lamp.chapters.map { it.withBlocks(it.blocks) })
        assertEquals(at(1, 0, 40), openPage(converted, lamp).initial)
        // 再跳一次第一章是新的一页：真的跳过去。
        place.jump(0, 1, highlight = false)
        assertEquals(at(0, 1), openPage().initial)
    }

    @Test fun anotherViewOfTheSameTextGoesOnFromTheVeryPlaceBeingRead() {
        host.stack += Screen.Reader("b1", 0, 1)
        val place = openPage()
        // 刚从跳转的地方翻走，还没停稳、没存过，就切了繁简。
        place.moveTo(at(1, 1, 3, 0.4f))
        val shown = lamp.copy(chapters = lamp.chapters.map { it.withBlocks(it.blocks) })
        fun rebuilt(source: BookContent, before: ReadingPlace) =
            session.place(host.stack.last(), host.book!!.entry, shown, source, BookWeights(shown), before)
        val next = rebuilt(lamp, place)
        assertEquals(at(1, 1, 3, 0.4f), next.initial)
        assertTrue(next.settled)
        // 旧的那份收尾存的，和新的那份是同一处。
        session.pause(place)
        assertEquals(1 to 3, host.book!!.entry.progress!!.let { it.chapterIndex to it.charOffset })
        // 停在接在段落后面的译文里：回到这一段原文的末尾，译文收起来也还在这一段。
        val length = lamp.chapters[1].blocks[1].displayText!!.length
        next.moveTo(at(1, 1, length + 20))
        assertEquals(at(1, 1, length), rebuilt(lamp, next).initial)
        // 原文换了（改了净化规则）：段号对不上，按打开书时重新定位过的进度来。
        next.moveTo(at(2, 0, 9))
        assertEquals(at(1, 1, 3), rebuilt(lamp.copy(), next).initial)
        // 审稿改了这一章的一句：还是这一份，从眼前接着读。
        next.moveTo(at(1, 1, 2))
        val edited = lamp.withChapter(1, lamp.chapters[1].let { it.withBlocks(it.blocks) })
        assertEquals(at(1, 1, 2), rebuilt(edited, next).initial)
        // 从章末翻进来、还没排好的：照旧停在章末。
        host.stack[0] = Screen.Reader("b1", 0, null, fromEnd = true)
        val end = openPage()
        assertTrue(rebuilt(lamp, end).fromEnd)
    }

    @Test fun jumpsRememberTheFirstPlaceUntilReadOn() {
        host.stack += Screen.Reader("b1", 0)
        var place = openPage()
        place.moveTo(at(0, 1, 2))
        session.settle(place)
        place.jump(2, 0, highlight = true)
        assertEquals(ReturnPoint("b1", 0, 1, 0, 2, "第一章 柳岸"), all.returnPoint.value)
        // 刚跳过去又跳：仍回最早读的那里。
        place = openPage()
        session.settle(place)
        place.jumpAt(1, 1, 3)
        assertEquals(0, all.returnPoint.value?.chapterIndex)
        all.jumpBack()
        assertNull(all.returnPoint.value)
        place = openPage()
        assertEquals(at(0, 1, 2), place.initial)
        // 跳过去读了几处再跳：记下现在这里。
        place.jump(1, null, highlight = false)
        place = openPage()
        for (c in 1..3) { place.moveTo(at(1, 0, c)); session.settle(place) }
        place.jump(2, null, highlight = false)
        assertEquals(ReturnPoint("b1", 1, 0, 0, 3, "第二章 渡口"), all.returnPoint.value)
    }

    @Test fun leavingWritesAtOnceAndAnOldPageCannotOverwriteTheNewOne() {
        host.stack += Screen.Reader("b1", 0)
        val old = openPage()
        old.moveTo(at(0, 0, 5))
        session.settle(old)
        assertEquals(1, host.queued.size)
        session.settle(old)
        assertEquals("没动过不重复排", 1, host.queued.size)
        old.jump(1, 0, highlight = false)
        // 换页时旧页面的收尾来得晚：不能把新页的位置盖掉。
        assertNull(session.pause(old))
        val place = openPage()
        session.resume()
        place.moveTo(at(1, 1, 2))
        assertTrue(session.pause(place)!!.isCompleted)
        assertEquals(1 to 2, host.queued.last().let { it.chapterIndex to it.charOffset })
        assertEquals("老周在岸边等。", host.queued.last().anchor.text)
        // 已经回了书架，再晚来的旧页也一样不算；最后那页自己还能补存。
        host.stack.clear()
        assertNull(session.pause(old))
        place.moveTo(at(1, 2))
        assertTrue(session.pause(place) != null)
        assertEquals(3, host.book!!.entry.progress!!.itemIndex)
    }

    @Test fun leavingTheUpperOfTwoReadersOfTheSameBookStillSavesWhereItWasRead() {
        // 渡灯 → 搜索 → 别的书 → 搜索 → 又打开渡灯：栈里有两层渡灯的阅读页。
        val lower = Screen.Reader("b1", 0)
        host.stack += lower
        val below = openPage()
        below.moveTo(at(0, 0, 5))
        session.settle(below)
        host.stack += Screen.Reader("b1", 1, 0)
        val above = openPage()
        session.settle(above)
        // 又往下读，还没停稳就返回：页已经出栈，收尾才到。
        above.moveTo(at(1, 1, 2))
        host.stack.removeAt(1)
        assertTrue("离开时马上写", session.pause(above) != null)
        assertEquals(1 to 2, host.queued.last().let { it.chapterIndex to it.charOffset })
        // 回到下面那一层，从刚读到的地方接着读；存过以后，上面那层再晚来的不算。
        val again = openPage()
        assertEquals(at(1, 1, 2), again.initial)
        again.moveTo(at(1, 2, 1))
        session.settle(again)
        assertNull(session.pause(above))
        assertEquals(3, host.book!!.entry.progress!!.itemIndex)
    }

    @Test fun pageTurnedBackIntoIsNotSavedBeforeItKnowsItsPlace() {
        host.stack += Screen.Reader("b1", 0, null, fromEnd = true)
        val place = openPage()
        assertTrue(place.fromEnd)
        session.settle(place)
        assertNull(session.pause(place))
        assertTrue("还没排好就离开：不把章首当成读到的地方", host.queued.isEmpty())
        assertTrue("返回时仍停在章末", openPage().fromEnd)
        place.moveTo(at(0, 1))
        session.settle(place)
        assertFalse(openPage().fromEnd)
    }

    @Test fun readingTimeCountsOnlyTheForegroundAndSurvivesChapterBoundaries() {
        host.stack += Screen.Reader("b1", 0)
        val place = openPage()
        session.resume()
        clock += 60_000
        place.moveTo(at(1, 0))
        // 在章界来回晃，不到一秒的零头不丢。
        clock += 400
        place.moveTo(at(0, 1))
        clock += 400
        place.moveTo(at(1, 0))
        clock += 9_200
        session.pause(place)
        assertEquals(listOf(60_000L, 10_000L), host.times)
        // 在后台的时间不算；不到一秒不记。
        clock += 100_000
        session.resume()
        clock += 900
        session.pause(place)
        assertEquals(70_000L, host.times.sum())
    }

    @Test fun readingOnCountsCharactersAcrossChaptersButJumpsDoNot() {
        host.stack += Screen.Reader("b1", 0)
        val place = openPage()
        place.moveTo(at(0, 0))
        session.settle(place)
        // 三十秒读完第一章、进了第二章开头：按全书第几个字算，跨章不断。
        clock += 30_000
        place.moveTo(at(1, 0, fraction = 0.1f))
        session.settle(place)
        session.pause(place)
        val first = lamp.chapters[0].charCount
        val read = first + (lamp.chapters[1].charCount * 0.1f).toLong()
        assertEquals(read, host.chars)
        // 往回翻不减，也不算读过。
        clock += 5_000
        place.moveTo(at(0, 0))
        session.settle(place)
        // 一眨眼到了末尾（超过一页）：是跳的。
        place.moveTo(at(2, 0, fraction = 1f))
        session.settle(place)
        session.pause(place)
        assertEquals(read, host.chars)
    }

    @Test fun followsListeningFromWhereItWasWhenTheReaderAppeared() {
        host.stack += Screen.Reader("b1", 2)
        session.enter(listening = 0)
        assertNull("刚进来：不弹回听书那一章", session.hear(0, playing = true, shown = 2))
        assertEquals(1, session.hear(1, playing = true, shown = 2))
        assertNull(session.hear(1, playing = true, shown = 1))
        assertNull("暂停着换的章不跟", session.hear(2, playing = false, shown = 1))
    }

    @Test fun sessionsOfBooksLeftBehindAreDropped() {
        host.stack += Screen.Reader("b1", 0)
        val first = all.of("b1")
        host.stack += Screen.Reader("b2", 0)
        val second = all.of("b2")
        assertTrue("叠在下面的那本还开着", first === all.of("b1"))
        host.stack.removeAt(1)
        all.of("b3")
        assertFalse(second === all.of("b2"))
    }
}
