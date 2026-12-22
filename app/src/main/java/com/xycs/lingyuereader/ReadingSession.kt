package com.xycs.lingyuereader

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.Chapter
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.TextAnchor
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.ui.HEADER_ITEMS
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/*
 * 阅读会话：一本书从打开到离开的一份。读到哪、从哪跳走与“回到刚才”、停稳后存进度、离开马上写、
 * 阅读时长和字数、跟着听书换章都在这里定；写盘、换页这些事交给 [ReadingHost]（由 [ReadingModel] 接上），所以不起界面也能测。
 *
 * [ReadingSessions] 管全应用只有一份的事（“回到刚才”、哪一页说了算），[ReadingSession] 是一本书的，
 * [ReadingPlace] 是这本书里一次打开或跳转之后读到的地方。都只在主线程上用。
 */

/** 跳转前读到的地方：从目录、书签、搜索、进度条跳走后，可以一键回来。[block] 为负表示章名处。 */
data class ReturnPoint(
    val bookId: String,
    val chapterIndex: Int,
    val block: Int,
    val offset: Int,
    val char: Int,
    val chapterTitle: String,
)

/** 当前阅读位置。正文的字符坐标不含排版缩进；像素偏移只用于读取旧版进度。 */
data class Position(
    val chapter: Int,
    val item: Int,
    val offset: Int,
    val char: Int,
    val fraction: Float = 0f,
    val label: String = "",
) {
    val block: Int get() = item - HEADER_ITEMS
}

/** 会话要应用做的几件事。 */
internal interface ReadingHost {
    /** 打开着的这本书；没打开、打开着的是别的书时为空。 */
    fun openBook(bookId: String): OpenBook?

    /** 返回栈里这本书最上面的阅读页。 */
    fun page(bookId: String): Screen.Reader?

    /** 换成这一页（不叠加返回栈）。 */
    fun show(page: Screen.Reader)

    /** 读到的地方变了：书架和打开着的书跟着更新，不碰磁盘。 */
    fun progressChanged(bookId: String, progress: ReadingProgress)

    /** 排进书架的写盘队列，过一小会儿合并着写。 */
    fun queueProgress(bookId: String, progress: ReadingProgress)

    /** 排着的马上写。返回的 Job 只给测试等写完用。 */
    fun flushProgress(bookId: String): Job

    /** 顺着读过的字数，攒够一批才来一次。 */
    fun addReadChars(chars: Long)

    fun addReadingTime(bookId: String, millis: Long)
}

/** 开着的几本书（搜索结果可以把别的书叠在上面打开）各自的会话，和全应用只有一份的“回到刚才”。 */
internal class ReadingSessions(
    private val host: ReadingHost,
    /** 不受改系统时间影响的时钟，算读得多快。 */
    val elapsed: () -> Long = SystemClock::elapsedRealtime,
    /** 算读了多久。 */
    val now: () -> Long = System::currentTimeMillis,
) {
    val returnPoint = MutableStateFlow<ReturnPoint?>(null)

    /** 上次跳转后位置又变了几次（停下来存进度算一次）。 */
    private var movesSinceJump = 0

    private val open = HashMap<String, ReadingSession>()

    /** 每本书最近一次存进度的是哪一页：都离开了以后，先前那一页迟来的存盘不能盖掉后来的。 */
    private val lastSavedPage = HashMap<String, Long>()
    private var pendingChars = 0L

    /** 这本书的会话。打开另一本时，返回栈里已经没有的书的会话就收掉。 */
    fun of(bookId: String): ReadingSession = open[bookId] ?: run {
        open.keys.retainAll { host.page(it) != null }
        ReadingSession(bookId, this, host).also { open[bookId] = it }
    }

    fun landedOn(page: Screen.Reader): Boolean = open[page.bookId]?.landedOn(page.seq) == true

    /** 要跳走了，记下 [from]。刚跳过去还没读几页又跳（比如在目录里来回找），仍回到最早读的那里。 */
    fun markJump(from: ReturnPoint) {
        val current = returnPoint.value
        if (current == null || current.bookId != from.bookId || movesSinceJump > 2) returnPoint.value = from
        movesSinceJump = 0
    }

    /** 回到跳转前的位置。 */
    fun jumpBack() {
        val p = returnPoint.value ?: return
        returnPoint.value = null
        host.show(Screen.Reader(p.bookId, p.chapterIndex, p.block, offset = p.offset, char = p.char, highlight = true))
    }

    fun moved() {
        movesSinceJump++
    }

    /**
     * [seq] 这一页现在还能不能存进度：栈里还有这本书的阅读页时只认最上面那一页（换章、跳走后旧页不算）；
     * 都离开了时，比已经存过的那一页还早的不算。
     * 同一本书叠着两层阅读页（中间隔着搜索和别的书）时，上面那层先出栈、收尾后到：它比栈里剩的那页新，
     * 又是最近存的，仍然算；下面那层存过以后就不算了。
     */
    fun claim(bookId: String, seq: Long): Boolean {
        val page = host.page(bookId)
        if (page != null && page.seq != seq && (seq < page.seq || lastSavedPage[bookId] != seq)) return false
        if (page == null && seq < (lastSavedPage[bookId] ?: Long.MIN_VALUE)) return false
        lastSavedPage[bookId] = seq
        return true
    }

    /** 顺着往下读过的字数。先攒着，离开阅读页（[flushChars]）或攒够了再写文件。 */
    fun addChars(chars: Long) {
        if (chars <= 0) return
        pendingChars += chars
        if (pendingChars >= CHARS_BATCH) flushChars()
    }

    fun flushChars() {
        val chars = pendingChars
        pendingChars = 0
        if (chars > 0) host.addReadChars(chars)
    }
}

/** 攒够这么多字写一次统计。 */
private const val CHARS_BATCH = 5_000L

/** 不到这么久不算阅读时长。 */
private const val MIN_READING_MS = 1_000L

/** 一本书从打开到离开的一份，换章、跳转、旋转屏幕、切繁简都是同一份。 */
internal class ReadingSession(val bookId: String, private val all: ReadingSessions, private val host: ReadingHost) {
    /**
     * 已经到达、存过进度的阅读页（记 seq：同样的跳转再来一次是新的一页）。不只记最近一页：从书架搜索的结果打开别的书、
     * 再一路返回原来那本时，下面那一页也还算到达过，从进度读起，不会又跳回它当初的跳转目标。
     */
    private val landed = HashSet<Long>()

    /** 这一段从什么时候开始读的；不在前台时为空。 */
    private var readingSince: Long? = null

    /** 上次停稳时读到全书第几个字（还没停稳过为 -1）、那时几点。 */
    private var countedAt = -1L
    private var countedTime = 0L

    /** 听书上次读到第几章。 */
    private var heardChapter: Int? = null

    fun landedOn(seq: Long): Boolean = seq in landed

    /**
     * 打开阅读页、跳转、重新加载正文（切繁简、改净化规则、补译文）之后从哪读起，见 [startOf]。
     * 已经在 [page] 那里读过、存过进度，就接着存下的进度读，不再回到当初跳转的地方。
     * [before] 是正文换掉之前那一份：还是这一页、原文也还是同一份（切繁简、开关译文、审稿改了一句），就从眼前的位置接着读，刚翻过去还没存的也算。
     */
    fun place(
        page: Screen.Reader, entry: BookEntry, content: BookContent, source: BookContent, weights: BookWeights,
        before: ReadingPlace? = null, beforeLeaving: () -> Unit = {},
    ): ReadingPlace {
        val here = before?.takeIf { it.page == page.seq && it.source.edition === source.edition && it.settled }?.pos?.let { inSource(it, source) }
        val landed = here != null || landedOn(page.seq)
        return ReadingPlace(
            this, page.seq, content, source,
            initial = here ?: startOf(page, entry, source, landed),
            // 往回翻进上一章时停在章末；只在刚翻过来、还没存过进度时算数。之后在这一章里往回翻了几页再重建
            // （旋转屏幕、进搜索再返回、切繁简），按存下的进度恢复，不再跳到章末。
            fromEnd = page.fromEnd && !landed,
            weights = weights,
            beforeLeaving = beforeLeaving,
        )
    }

    /** 阅读页出现在屏幕上（打开、旋转后重建、从搜索返回）；[listening] 是听书这时读到第几章。之前的字数、听书的章号重新起算。 */
    fun enter(listening: Int?) {
        countedAt = -1
        heardChapter = listening
    }

    /** 回到前台：开始计时长。 */
    fun resume() {
        readingSince = all.now()
    }

    /** 切到后台、离开、跳到别处：马上写进度，记下这一段时长。 */
    fun pause(place: ReadingPlace): Job? {
        val p = place.pos
        val job = if (place.settled) flush(p.chapter, p.item, p.offset, p.char, place.page) else null
        val since = readingSince
        readingSince = null
        all.flushChars()
        if (since != null) addTime(all.now() - since)
        return job
    }

    /** 读过了章界：时长记一笔再接着计，读上几小时不切走也不攒在最后一次记。 */
    fun crossedChapter() {
        val since = readingSince ?: return
        val now = all.now()
        if (now - since < MIN_READING_MS) return
        addTime(now - since)
        readingSince = now
    }

    private fun addTime(millis: Long) {
        if (millis >= MIN_READING_MS) host.addReadingTime(bookId, millis)
    }

    /** 停稳了（位置有一小会儿没变）：存进度，顺着读下去的字数计入统计。 */
    fun settle(place: ReadingPlace) {
        if (!place.settled) return
        val p = place.pos
        save(p.chapter, p.item, p.offset, p.char, place.page)
        // 跳章、拖进度条这类一下子跳很远的不算（每秒最多算 30 字，外加一页的余量）。
        val time = all.elapsed()
        val at = place.weights.charIndexOf(p)
        if (countedAt >= 0 && at > countedAt) {
            val read = at - countedAt
            if (!place.weights.byChapter && read <= (time - countedTime) / 1000 * 30 + 600) all.addChars(read)
        }
        countedAt = at
        countedTime = time
    }

    /** 听书读到第 [chapter] 章了；阅读页正显示第 [shown] 章。要跟过去时返回跟到哪一章，见 [followListening]。 */
    fun hear(chapter: Int?, playing: Boolean, shown: Int): Int? =
        followListening(heardChapter, chapter, playing, shown).also { heardChapter = chapter }

    fun show(page: Screen.Reader) = host.show(page)

    fun markJump(from: ReturnPoint) = all.markJump(from)

    /**
     * 翻页、滚动停下时存进度：只记进内存（书架、打开的书）并交给书架的写盘队列，不碰磁盘；
     * 队列合并着写（Library.queueProgress），翻得再快也只隔一小会儿写一次。旧页面不能覆盖随后打开的另一本书。
     */
    fun save(chapterIndex: Int, itemIndex: Int, itemOffset: Int, charOffset: Int, page: Long? = null) {
        val progress = record(chapterIndex, itemIndex, itemOffset, charOffset, page, force = false) ?: return
        host.queueProgress(bookId, progress)
    }

    /** 离开时马上开始写盘，不让主线程等。写不进去时进度留在书架的队列里稍后重试。 */
    fun flush(chapterIndex: Int, itemIndex: Int, itemOffset: Int, charOffset: Int, page: Long): Job? {
        val progress = record(chapterIndex, itemIndex, itemOffset, charOffset, page, force = true) ?: return null
        // 先在主线程排进队列：和之前排的、之后排的进度保持先后。
        host.queueProgress(bookId, progress)
        return host.flushProgress(bookId)
    }

    private fun record(chapterIndex: Int, itemIndex: Int, itemOffset: Int, charOffset: Int, page: Long?, force: Boolean): ReadingProgress? {
        val book = host.openBook(bookId) ?: return null
        if (page != null && !all.claim(bookId, page)) return null
        val chapter = book.sourceContent.chapters.getOrNull(chapterIndex) ?: return null
        // 还带着像素偏移的是没换算过的极旧进度（滚动模式排好版、报过位置后就是字位置了）：不取锚点，
        // 原样留在旧字段，免得按段首取的锚点把它挪到段首（见 ProgressFile.storable）。
        val anchor = if (itemOffset > 0) TextAnchor() else TextAnchors.capture(chapter, itemIndex - 1, charOffset)
        val progress = ReadingProgress(chapterIndex, chapter.title, itemIndex, itemOffset, charOffset, anchor)
        // 跳转的目标已经到了、存过进度：之后重建阅读页就从进度读起。
        (page ?: host.page(bookId)?.seq)?.let { landed += it }
        if (book.entry.progress == progress) return progress.takeIf { force }
        all.moved()
        host.progressChanged(bookId, progress)
        return progress
    }
}

/**
 * 打开阅读页时从哪读起：刚跳过去（目录、书签、换章）时用跳转的目标；已经在那里读过、存过进度
 * （[landed]）之后再重建阅读页（返回、旋转屏幕、换繁简），就用存下的进度，不再回到跳转的地方。
 *
 * 存下的进度在打开书时已在后台按章名、锚点重新定位过（[ReadingModel.ensureLoaded]），之后存的都是阅读页报的位置，
 * 章、段、字都对得上这份正文：这里只认章序，不再读正文找锚点（界面线程上读正文要读盘）。
 * 段、字只在本章已在内存时收一下范围，不在时交给各阅读模式排版时再收。
 */
internal fun startOf(screen: Screen.Reader, entry: BookEntry, sourceContent: BookContent, landed: Boolean): Position {
    if (!landed || entry.progress == null) screen.chapterIndex?.let { index ->
        val c = index.coerceIn(sourceContent.chapters.indices)
        return Position(c, screen.blockIndex?.let { it + HEADER_ITEMS } ?: 0, screen.offset, screen.char)
    }
    val p = entry.progress ?: return Position(0, 0, 0, 0)
    val index = p.chapterIndex.coerceIn(sourceContent.chapters.indices)
    if (index != p.chapterIndex) return Position(index, 0, 0, 0)
    val chapter = sourceContent.chapters[index]
    var block = (p.itemIndex - HEADER_ITEMS).coerceAtLeast(-1)
    var char = p.charOffset.coerceAtLeast(0)
    if (chapter.isLoaded) {
        block = block.coerceAtMost(chapter.blocks.lastIndex)
        char = char.coerceAtMost(chapter.blocks.getOrNull(block)?.displayText?.length ?: 0)
    }
    // 新进度用文字恢复；只有旧进度才依赖当时的像素偏移。
    return Position(index, block + HEADER_ITEMS, if (p.anchor.text.isEmpty()) p.itemOffset else 0, char)
}

/** [pos] 落在接在段落后面的译文里时，收回到这一段原文的末尾：译文可能就要收起来。有文字的段落按字恢复，不用旧排版的像素偏移（同 [startOf]）。 */
private fun inSource(pos: Position, source: BookContent): Position {
    val text = source.chapters.getOrNull(pos.chapter)?.takeIf { it.isLoaded }?.blocks?.getOrNull(pos.block)?.displayText ?: return pos
    return pos.copy(offset = 0, char = pos.char.coerceIn(0, text.length))
}

/**
 * 各章在全书里占多少：把位置换算成“读到第几个字”、全书读了几分之几。
 * 漫画、PDF 没有文字（字数都是 0）：按章算进度，每章一份，不然全书进度永远是 0%。
 */
internal class BookWeights(private val content: BookContent) {
    val byChapter = content.chapters.all { it.charCount == 0 }
    private val starts = content.chapters.runningFold(0L) { acc, c -> acc + weightOf(c) }

    /** 全书多重（字数，或章数）。 */
    val total: Long get() = starts.last()

    fun weightOf(c: Chapter): Int = if (byChapter) 1 else c.charCount

    fun charIndexOf(p: Position): Long {
        val c = content.chapters.getOrNull(p.chapter) ?: return -1
        return starts[p.chapter] + (p.fraction.coerceIn(0f, 1f) * weightOf(c)).toLong()
    }

    /** 读到第 [chapter] 章的 [within]（0..1）时，全书读了几分之几。 */
    fun fractionAt(chapter: Int, within: Float): Float =
        ((starts[chapter] + within.coerceIn(0f, 1f) * weightOf(content.chapters[chapter])) / total.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/**
 * 读到哪了：一次打开（或跳转）阅读页期间的位置，和从这里跳走的几种办法。跳转会换一个新的。
 *
 * [pos] 滚动时一秒变好几次：只在真要用的小块界面里读，别在阅读页最上层读，不然每次都重组整页。
 */
@Stable
internal class ReadingPlace(
    private val session: ReadingSession,
    /** 是返回栈里的哪一页（[Screen.Reader.seq]）。 */
    val page: Long,
    val content: BookContent,
    /** 没做繁简转换、不带译文的原文；[content] 只是它换个样子显示。 */
    val source: BookContent,
    /** 从哪开始读。 */
    val initial: Position,
    /** 往回翻进上一章，停在章末。 */
    val fromEnd: Boolean,
    val weights: BookWeights,
    /** 跳走之前：菜单收起。 */
    private val beforeLeaving: () -> Unit = {},
) {
    var pos by mutableStateOf(initial)
        private set

    /** 眼前是第几章。单独记：位置变了、章没变时，只看章的界面不重组。 */
    var chapterIndex by mutableIntStateOf(initial.chapter)
        private set
    val chapter: Chapter get() = content.chapters[chapterIndex]

    /** 位置算不算数：从章末开始的，排好版、报过位置之前还不知道读到哪（[initial] 写的是章首），不能存。 */
    val settled: Boolean get() = !fromEnd || pos !== initial

    /** 全书读到哪：纸书靠手里两边的厚度知道，屏幕上只能看（Mangen 等 2019）。 */
    val bookFraction: Float get() = pos.let { weights.fractionAt(it.chapter, it.fraction) }

    /** 阅读区报来的位置；可以读进别的章（滚动模式几章连着）。 */
    fun moveTo(position: Position) {
        val crossed = position.chapter != chapterIndex
        pos = position
        chapterIndex = position.chapter
        if (crossed) session.crossedChapter()
    }

    /** 去第 [index] 章（的第 [block] 段）；章号不对时不动。 */
    fun goTo(index: Int, block: Int? = null, highlight: Boolean = false) {
        if (index in content.chapters.indices) {
            session.show(Screen.Reader(session.bookId, index, block, highlight = highlight))
            beforeLeaving()
        }
    }

    /** 从目录、进度条、AI 的出处跳走：先记下现在读到哪里，跳过去后可以一键回来。 */
    fun jump(index: Int, block: Int?, highlight: Boolean) {
        if (index in content.chapters.indices) {
            markJump()
            goTo(index, block, highlight)
        }
    }

    /** 跳到书签、批注：精确到字。 */
    fun jumpAt(index: Int, block: Int, char: Int) {
        if (index in content.chapters.indices) {
            markJump()
            session.show(Screen.Reader(session.bookId, index, block, char = char, highlight = true))
            beforeLeaving()
        }
    }

    /** 听书读进了第 [index] 章，跟过去；不算跳走，菜单开着也不动它。 */
    fun follow(index: Int, block: Int?) = session.show(Screen.Reader(session.bookId, index, block))

    /** 接着翻进相邻的章，不算跳走。 */
    fun turnInto(index: Int, fromEnd: Boolean) = session.show(Screen.Reader(session.bookId, index, null, fromEnd))

    private fun markJump() =
        session.markJump(ReturnPoint(session.bookId, pos.chapter, pos.block, pos.offset, pos.char, content.chapters[pos.chapter].title))
}

/**
 * 听书换了章，阅读页要不要跟过去、跟到哪一章：只在听书的章号真的变了（[before] → [now]）、
 * 正在读（[playing]），且不是阅读页正在看的那章（[shown]）时跟；否则为空。
 */
internal fun followListening(before: Int?, now: Int?, playing: Boolean, shown: Int): Int? =
    now?.takeIf { it != before && playing && it != shown }
