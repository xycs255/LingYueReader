package com.xycs.lingyuereader

import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Bookmark
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Note
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.data.displayText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/** 打开着的书（[current]）的书签和批注。 */
class MarksModel(
    private val clock: AppClock,
    private val library: Library,
    private val writes: WriteQueue,
    private val current: () -> OpenBook?,
    private val message: (String?) -> Unit,
) {
    private val _all = MutableStateFlow(Marks())
    /** 当前打开的书的书签与批注。 */
    val all: StateFlow<Marks> = _all.asStateFlow()

    /** 书签批注文件读坏了的书：不再往里写，免得盖掉原文件。 */
    private var corruptBookId: String? = null

    /** 打开了一本书：换成它的书签批注 [marks]；[corruptBookId] 不为空是这本的文件读坏了。 */
    fun opened(marks: Marks, corruptBookId: String?) {
        this.corruptBookId = corruptBookId
        _all.value = marks
    }

    /** 打开着的书改了一句（审稿）：书签、批注按原文重新认位置，只是显示，存盘的照旧带着锚点。 */
    fun follow(source: BookContent) = _all.update { it.resolve(source) }

    private fun updateMarks(transform: (Marks) -> Marks): Boolean {
        val book = current() ?: return false
        if (corruptBookId == book.entry.id) {
            message("书签批注文件损坏，原文件已保留；请从备份恢复后再编辑")
            return false
        }
        _all.update(transform)
        val snapshot = _all.value
        writes.later("保存书签批注") { library.saveMarks(book.entry.id, snapshot) }
        return true
    }

    /** 在某块的某个位置加或删书签（同一块已有书签时删除）。 */
    fun toggleBookmark(chapterIndex: Int, blockIndex: Int, charOffset: Int) {
        val book = current() ?: return
        val chapter = book.sourceContent.chapters.getOrNull(chapterIndex) ?: return
        val itemIndex = blockIndex + 1
        val existing = _all.value.bookmarks.filter { it.chapterIndex == chapterIndex && it.itemIndex == itemIndex }
        if (existing.isNotEmpty()) {
            if (updateMarks { m -> m.copy(bookmarks = m.bookmarks - existing.toSet()) }) message("已删除书签")
            return
        }
        val excerpt = chapter.blocks.getOrNull(blockIndex)?.displayText?.trim()?.take(40) ?: chapter.title
        val bookmark = Bookmark(
            UUID.randomUUID().toString(), chapterIndex, chapter.title, itemIndex, charOffset, excerpt, clock.stamp(),
            anchor = TextAnchors.capture(chapter, blockIndex, charOffset),
        )
        if (updateMarks { m -> m.copy(bookmarks = m.bookmarks + bookmark) }) message("已加书签")
    }

    fun deleteBookmark(id: String) { updateMarks { m -> m.copy(bookmarks = m.bookmarks.filterNot { it.id == id }) } }

    fun addNote(chapterIndex: Int, blockIndex: Int, start: Int, end: Int, text: String, color: MarkColor) {
        val book = current() ?: return
        val chapter = book.sourceContent.chapters.getOrNull(chapterIndex) ?: return
        val shown = chapter.blocks.getOrNull(blockIndex)?.displayText ?: return
        val s = start.coerceIn(0, shown.length)
        val e = end.coerceIn(s, shown.length)
        val (from, to) = if (s == e) 0 to shown.length else s to e
        val note = Note(UUID.randomUUID().toString(), chapterIndex, chapter.title, blockIndex, from, to, shown.substring(from, to), text.trim(), color, clock.stamp())
        updateMarks { m -> m.copy(notes = m.notes + note) }
    }

    fun deleteNote(id: String) { updateMarks { m -> m.copy(notes = m.notes.filterNot { it.id == id }) } }

    /** 书签批注整理成 Markdown；没打开书时为空。 */
    fun markdown(): String? {
        val book = current() ?: return null
        return _all.value.toMarkdown(book.entry.title, book.content)
    }
}
