package com.xycs.lingyuereader.data

/**
 * 开、关“接回折断的行”以后，批注、书签、进度换到新位置。
 *
 * 段落一合并，段号全变了；按原文找时“离旧段号最近的”会偏到很远的地方，同一句话出现几次就可能认错。
 * 不过接行只动换行和空白，字一个没多、一个没少：按“全书第几个字”（不算空白）来换就分毫不差。
 * 两边的字数对不上（同时还改了净化规则）时 [between] 返回空，照旧按原文找（[Marks.resolve]、[ReadingPositions]）。
 */
internal class JoinedText private constructor(private val old: Index, private val new: Index) {
    /** 每章开头是全书第几个字。 */
    private class Index(val content: BookContent) {
        val starts = LongArray(content.chapters.size + 1).also { starts ->
            content.chapters.forEachIndexed { i, chapter -> starts[i + 1] = starts[i] + chapter.blocks.sumOf { b -> letters(b.displayText.orEmpty()) } }
        }
        val total get() = starts.last()

        /** 这一段第 [char] 个字符（或它后面第一个不是空白的）是全书第几个字；位置不对时为空。 */
        fun ordinal(chapter: Int, block: Int, char: Int): Long? {
            val blocks = content.chapters.getOrNull(chapter)?.blocks ?: return null
            val text = blocks.getOrNull(block)?.displayText ?: return null
            if (char !in 0..text.length) return null
            var at = starts[chapter]
            for (i in 0 until block) at += letters(blocks[i].displayText.orEmpty())
            return at + letters(text.substring(0, char))
        }

        fun locate(ordinal: Long): ReadingPositions.Found? {
            if (ordinal !in 0 until total) return null
            var chapter = starts.binarySearch(ordinal).let { if (it >= 0) it else -it - 2 }
            // 没有字的章和下一章同一个起点：取真有这个字的那一章。
            while (starts[chapter + 1] <= ordinal) chapter++
            var left = ordinal - starts[chapter]
            content.chapters[chapter].blocks.forEachIndexed { block, b ->
                val text = b.displayText.orEmpty()
                for (i in text.indices) {
                    if (text[i].isWhitespace()) continue
                    if (left-- == 0L) return ReadingPositions.Found(chapter, block, i)
                }
            }
            return null
        }

        fun text(chapter: Int, block: Int): String = content.chapters[chapter].blocks[block].displayText.orEmpty()
    }

    /** 全书第 [ordinal] 个字在新书里的位置；字不一样（碰巧总数相同）时为空。 */
    private fun move(chapter: Int, block: Int, char: Int): ReadingPositions.Found? {
        val ordinal = old.ordinal(chapter, block, char) ?: return null
        val found = new.locate(ordinal) ?: return null
        val before = compact(old.text(chapter, block).substring(char)).take(CHECK)
        val after = compact(new.text(found.chapter, found.block).substring(found.char)).take(CHECK)
        val common = minOf(before.length, after.length)
        return found.takeIf { before.take(common) == after.take(common) }
    }

    /**
     * 停在章名上的（书签、刚翻开这一章的进度）：章名在原处就不动；没有章名的书按字数分节，接行以后各节的起点会挪，
     * 这时停到原来那一节的头一个字上。
     */
    private fun moveHead(chapter: Int): ReadingPositions.Found? {
        val block = old.content.chapters.getOrNull(chapter)?.blocks?.indexOfFirst { b -> b.displayText.orEmpty().any { !it.isWhitespace() } } ?: return null
        if (block < 0) return null
        val to = move(chapter, block, 0) ?: return null
        val first = new.content.chapters[to.chapter].blocks.indexOfFirst { b -> b.displayText.orEmpty().any { !it.isWhitespace() } }
        val atHead = to.block == first && new.text(to.chapter, to.block).take(to.char).isBlank()
        return if (atHead) ReadingPositions.Found(to.chapter, -1, 0) else to
    }

    /** 拆回去以后跨了两行的划线没有一处放得下：原样留着，按原文找不到就标为失联，重新接上又能找回。 */
    fun marks(marks: Marks): Marks {
        val current = marks.resolve(old.content)
        val notes = marks.notes.zip(current.notes) { stored, note ->
            if (note.lost || note.end <= note.start) return@zip stored
            val from = move(note.chapterIndex, note.blockIndex, note.start) ?: return@zip stored
            val last = move(note.chapterIndex, note.blockIndex, note.start + note.quote.indexOfLast { !it.isWhitespace() }) ?: return@zip stored
            if (last.chapter != from.chapter || last.block != from.block || last.char < from.char) return@zip stored
            val quote = new.text(from.chapter, from.block).substring(from.char, last.char + 1)
            if (compact(quote) != compact(note.quote)) return@zip stored
            note.copy(chapterIndex = from.chapter, chapterTitle = new.content.chapters[from.chapter].title, blockIndex = from.block,
                start = from.char, end = last.char + 1, quote = quote)
        }
        val bookmarks = marks.bookmarks.zip(current.bookmarks) { stored, b ->
            if (b.lost) return@zip stored
            val to = (if (b.itemIndex < 1) moveHead(b.chapterIndex) else move(b.chapterIndex, b.itemIndex - 1, b.charOffset)) ?: return@zip stored
            val chapter = new.content.chapters[to.chapter]
            b.copy(chapterIndex = to.chapter, chapterTitle = chapter.title, itemIndex = to.block + 1, charOffset = to.char,
                anchor = if (b.anchor.text.isEmpty()) b.anchor else TextAnchors.capture(chapter, to.block, to.char))
        }
        return Marks(bookmarks, notes)
    }

    /** 换不了时为空。 */
    fun progress(progress: ReadingProgress): ReadingProgress? {
        val found = ReadingPositions.locate(old.content, progress) ?: return null
        val to = (if (found.block < 0) moveHead(found.chapter) else move(found.chapter, found.block, found.char)) ?: return null
        val chapter = new.content.chapters[to.chapter]
        return ReadingProgress(to.chapter, chapter.title, to.block + 1, 0, to.char, TextAnchors.capture(chapter, to.block, to.char))
    }

    companion object {
        /** 换过去以后往后核对几个字。 */
        private const val CHECK = 12

        fun between(old: BookContent, new: BookContent): JoinedText? =
            JoinedText(Index(old), Index(new)).takeIf { it.old.total == it.new.total }

        private fun letters(text: String): Long = text.count { !it.isWhitespace() }.toLong()

        private fun compact(text: String): String = text.filterNot { it.isWhitespace() }
    }
}
