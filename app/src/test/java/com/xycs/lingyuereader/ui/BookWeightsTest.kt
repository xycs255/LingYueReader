package com.xycs.lingyuereader.ui

import com.xycs.lingyuereader.BookWeights
import com.xycs.lingyuereader.Position
import com.xycs.lingyuereader.data.Block
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.Chapter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 位置换算成“读到第几个字”和全书读了几分之几。 */
class BookWeightsTest {
    private fun chapter(chars: Int) = Chapter("章", if (chars == 0) emptyList() else listOf(Block.Para("字".repeat(chars))))

    @Test fun textBooksAreWeighedByCharacters() {
        val w = BookWeights(BookContent(null, null, listOf(chapter(100), chapter(0), chapter(300))))
        assertFalse(w.byChapter)
        assertEquals(400L, w.total)
        assertEquals(0f, w.fractionAt(0, 0f), 0f)
        assertEquals(0.125f, w.fractionAt(0, 0.5f), 1e-6f)
        assertEquals(0.25f, w.fractionAt(1, 1f), 1e-6f)
        assertEquals(1f, w.fractionAt(2, 1f), 1e-6f)
        assertEquals(1f, w.fractionAt(2, 5f), 1e-6f)
        assertEquals(250L, w.charIndexOf(Position(2, 1, 0, 0, fraction = 0.5f)))
        assertEquals(-1L, w.charIndexOf(Position(9, 1, 0, 0)))
    }

    @Test fun picturesOnlyBooksAreWeighedByChapters() {
        val w = BookWeights(BookContent(null, null, List(4) { chapter(0) }))
        assertTrue(w.byChapter)
        assertEquals(0.5f, w.fractionAt(2, 0f), 1e-6f)
        assertEquals(0.625f, w.fractionAt(2, 0.5f), 1e-6f)
    }
}
