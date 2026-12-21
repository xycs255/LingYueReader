package com.xycs.lingyuereader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 进度在重新分章、改净化规则、删章之后怎么找回来。纯计算，不起界面。 */
class ReadingPositionsTest {
    private val text = """
        第一章 渡口
        　　林月在渡口等了很久，河面上起了一层薄雾。
        　　老周撑着船过来，船头挂着一盏旧灯。
        第二节 夜雨
        　　沈默把灯笼挂在船头，雨一直下，广告词杜娘说今晚不走了。
        　　顾长风在岸上喊了一声，没人回答。
        第二章 灯
        　　灯芯烧短了，林月又添了一截。
        第三章 归
        　　天亮的时候，船靠了岸。
    """.trimIndent()

    private fun parse(rules: TextRules = TextRules(), source: String = text) =
        BookParser.parse(listOf(BookParser.SourceBytes("渡灯.txt", source.toByteArray())), rules)

    private data class At(val chapter: Int, val block: Int, val char: Int)

    private fun find(content: BookContent, marker: String): At {
        content.chapters.forEachIndexed { ci, chapter ->
            chapter.blocks.forEachIndexed { bi, block ->
                val at = block.displayText?.indexOf(marker) ?: -1
                if (at >= 0) return At(ci, bi, at)
            }
        }
        error("找不到 $marker")
    }

    /** 读到 [marker] 那里时存下的进度。 */
    private fun progressAt(content: BookContent, marker: String): ReadingProgress {
        val at = find(content, marker)
        val chapter = content.chapters[at.chapter]
        return ReadingProgress(at.chapter, chapter.title, at.block + 1, 0, at.char, TextAnchors.capture(chapter, at.block, at.char))
    }

    private fun assertLandsOn(content: BookContent, marker: String, progress: ReadingProgress?) {
        val expected = find(content, marker)
        assertNotNull("没找回 $marker", progress)
        assertEquals(expected, At(progress!!.chapterIndex, progress.itemIndex - 1, progress.charOffset))
        assertEquals(content.chapters[expected.chapter].title, progress.chapterTitle)
        assertTrue("锚点应换成新正文里的", progress.anchor.text.isNotEmpty())
    }

    @Test
    fun unchangedTextStaysOnChapterParagraphAndChar() {
        val book = parse()
        val saved = progressAt(book, "雨一直下")
        assertEquals(saved, TextAnchors.rebaseProgress(book, saved))
    }

    @Test
    fun reSplittingChaptersFollowsTheParagraphIntoTheNewChapter() {
        // 只按“第X章”分：第二节在第一章里。
        val merged = parse(TextRules(toc = "^第.+章"))
        val saved = progressAt(merged, "雨一直下")
        assertEquals("第一章 渡口", saved.chapterTitle)
        // 改成章、节都分：第一章还在，那一段分进了新出来的“第二节”，后面的章序都往后挪了一位。
        val split = parse(TextRules(toc = "^第.+[章节]"))
        assertEquals(listOf("第一章 渡口", "第二节 夜雨", "第二章 灯", "第三章 归"), split.chapters.map { it.title })
        assertLandsOn(split, "雨一直下", TextAnchors.rebaseProgress(split, saved))
        // 读到后面一章的，章名对得上，章序变了。
        val later = progressAt(merged, "灯芯烧短")
        assertLandsOn(split, "灯芯烧短", TextAnchors.rebaseProgress(split, later))
        // 再分回去：从新出来的章合回第一章。
        val back = progressAt(split, "没人回答")
        assertLandsOn(merged, "没人回答", TextAnchors.rebaseProgress(merged, back))
    }

    @Test
    fun aPurificationRuleThatEatsWordsNextToThePositionStillFindsIt() {
        val before = parse()
        val saved = progressAt(before, "杜娘说")
        // 新加一条净化规则，把位置前面的“广告词”删掉：整段锚点对不上了，位置后面那一截还在。
        val after = parse(TextRules(listOf(ReplaceRule("广告词"))))
        assertTrue(find(after, "杜娘说").char < saved.charOffset)
        assertLandsOn(after, "杜娘说", TextAnchors.rebaseProgress(after, saved))
        // 删的是位置后面的字：靠前面那一截。
        val tail = progressAt(before, "广告词")
        val cut = parse(TextRules(listOf(ReplaceRule("广告词杜娘说今晚不走了。"))))
        val found = TextAnchors.rebaseProgress(cut, tail)
        assertNotNull(found)
        assertEquals(find(cut, "雨一直下，").let { it.copy(char = it.char + "雨一直下，".length) },
            At(found!!.chapterIndex, found.itemIndex - 1, found.charOffset))
    }

    @Test
    fun aDeletedChapterFallsBackToTheChapterNowInItsPlace() {
        val book = parse(TextRules(toc = "^第.+章"))
        val saved = progressAt(book, "灯芯烧短")
        val withoutIt = parse(TextRules(toc = "^第.+章"), text.lines().filterNot { "第二章 灯" in it || "灯芯烧短" in it }.joinToString("\n"))
        assertEquals(listOf("第一章 渡口", "第三章 归"), withoutIt.chapters.map { it.title })
        // 原文没了，找不到：不猜。
        assertNull(TextAnchors.rebaseProgress(withoutIt, saved))
        // 退路：停在原章序那一章（被删那章的下一章）开头。
        val fallback = ReadingPositions.fallback(withoutIt, saved)!!
        assertEquals(1, fallback.chapterIndex)
        assertEquals("第三章 归", fallback.chapterTitle)
        assertEquals(0, fallback.itemIndex)
        assertEquals(0, fallback.charOffset)
        // 删的是最后一章：停在现在的最后一章。
        val last = progressAt(book, "船靠了岸")
        val noEnding = parse(TextRules(toc = "^第.+章"), text.substringBefore("第三章 归"))
        assertEquals(1, ReadingPositions.fallback(noEnding, last)!!.chapterIndex)
    }

    @Test
    fun aChapterWhoseParagraphWasRemovedKeepsTheChapterAndParagraph() {
        val book = parse(TextRules(toc = "^第.+章"))
        val saved = progressAt(book, "没人回答")
        // 那一段整个被净化掉了：章还在，停在原段号（超出的收到章末）。
        val cleaned = parse(TextRules(listOf(ReplaceRule("顾长风在岸上喊了一声，没人回答。")), toc = "^第.+章"))
        assertNull(TextAnchors.rebaseProgress(cleaned, saved))
        val fallback = ReadingPositions.fallback(cleaned, saved)!!
        assertEquals(saved.chapterIndex, fallback.chapterIndex)
        assertEquals(cleaned.chapters[fallback.chapterIndex].blocks.lastIndex + 1, fallback.itemIndex)
    }

    @Test
    fun sameTitledChaptersPickTheOneNearestTheOldIndex() {
        // 分卷：两卷各有“第一章”。读的是下卷那个，前面又插了一章：按章序找最近的同名章，不跳回上卷。
        val volumes = BookContent(null, null, listOf(
            Chapter("第一章", listOf(Block.Para("上卷开头，林月出门。"))),
            Chapter("第一章", listOf(Block.Para("下卷开头，沈默回城。"))),
        ))
        val saved = progressAt(volumes, "沈默回城")
        val inserted = BookContent(null, null, listOf(Chapter("楔子", listOf(Block.Para("新加的楔子。")))) + volumes.chapters)
        assertLandsOn(inserted, "沈默回城", TextAnchors.rebaseProgress(inserted, saved))
        // 锚点没了（下卷改过）：也落在下卷的第一章，不是上卷。
        val rewritten = BookContent(null, null, listOf(volumes.chapters[0], Chapter("第一章", listOf(Block.Para("全改了。")))))
        assertEquals(1, ReadingPositions.fallback(rewritten, saved)!!.chapterIndex)
    }

    @Test
    fun shortPiecesAreNotUsedToGuess() {
        assertTrue(ReadingPositions.pieces(TextAnchor("他说好", 1)).isEmpty())
        val pieces = ReadingPositions.pieces(TextAnchor("林月在渡口等了很久，河面上起了一层薄雾。", 5))
        // 位置后面一截 12 个字；前面只有 5 个字，太短不用。
        assertEquals(listOf(TextAnchor("等了很久，河面上起了一层", 0)), pieces)
    }
}
