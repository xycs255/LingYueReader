package com.xycs.lingyuereader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 定宽折行的旧式 TXT：认得出的接回原来的段落，诗、对话、列表、短句换行的网文一行都不动。 */
class HardWrapsTest {
    private fun joined(lines: List<String>): List<String> {
        val layout = HardWraps.detect(lines.asSequence()) ?: return lines
        return HardWraps.join(lines.asSequence().map { it to ChapterTitles.isTxtChapterTitle(it.trim()) }, layout).map { it.first }.toList()
    }

    private fun assertJoins(paragraphs: List<String>, wrapped: List<String>) {
        assertNotNull("应当认得出定宽折行", HardWraps.detect(wrapped.asSequence()))
        assertEquals(paragraphs.map { it.trim() }.filter { it.isNotEmpty() }, joined(wrapped).map { it.trim() }.filter { it.isNotEmpty() })
    }

    private fun assertUntouched(lines: List<String>) = assertEquals(lines, joined(lines))

    @Test
    fun indentedParagraphsComeBackWhole() {
        val paragraphs = (0 until 30).map { "　　" + paragraph(it, 60 + it * 13 % 140) }
        for (width in listOf(40, 60, 70, 76, 80)) assertJoins(paragraphs, paragraphs.flatMap { wrap(it, width) })
    }

    @Test
    fun paragraphsSeparatedByBlankLinesComeBackWhole() {
        val paragraphs = (0 until 30).map { paragraph(it, 60 + it * 13 % 140) }
        assertJoins(paragraphs, paragraphs.flatMap { wrap(it, 72) + "" })
    }

    /** 没有缩进也没有空行：只接看得准的，段落之间宁可接不全，也不能粘到一起。 */
    @Test
    fun withoutIndentOrBlankLinesParagraphsNeverRunTogether() {
        val paragraphs = (0 until 40).map { paragraph(it, 60 + it * 13 % 140) }
        val wrapped = paragraphs.flatMap { wrap(it, 70) }
        val result = joined(wrapped)
        assertTrue(result.size < wrapped.size)
        assertEquals(paragraphs.joinToString(""), result.joinToString(""))
        result.forEach { line -> assertTrue(line, paragraphs.any { it.contains(line) }) }
    }

    @Test
    fun chapterTitlesSeparatorsAndListsStayOnTheirOwnLine() {
        val body = (0 until 30).map { "　　" + paragraph(it, 130) }
        // 上一行写满了，后面顶格跟着这些：不接。
        val full = wrap("　　" + paragraph(3, 200), 70).first()
        for (next in listOf("第二章 渡口", "＊＊＊＊＊＊", "----------", "1、带上灯", "（二）渡河", "- 灯油")) {
            val lines = body.flatMap { wrap(it, 70) } + listOf(full, next, "　　" + paragraph(5, 20))
            val result = joined(lines)
            assertTrue(next, full in result)
            assertTrue(next, next in result)
        }
    }

    @Test
    fun englishWordsKeepTheirSpace() {
        val text = "The lamp on the ferry went out before the river froze, and nobody remembered who had lit it in the first place. "
        val paragraphs = (0 until 20).map { ("    " + text.repeat(2 + it % 3) + "Line $it.") }
        val wrapped = paragraphs.flatMap { p ->
            val out = mutableListOf<String>()
            var line = "    "
            for (word in p.trim().split(' ')) {
                if (line.isNotBlank() && line.length + 1 + word.length > 72) {
                    out += line
                    line = word
                } else line = if (line.isBlank()) line + word else "$line $word"
            }
            out + line
        }
        assertJoins(paragraphs, wrapped)
    }

    @Test
    fun poemsAreNotTouched() {
        // 七言、长短句，也有每行一样长的长句诗。
        assertUntouched(List(80) { "渡口灯残人未归，" })
        assertUntouched(List(60) { paragraph(it, 21).dropLast(1) + "，" }.flatMapIndexed { i, line -> if (i % 4 == 3) listOf(line, "") else listOf(line) })
        assertUntouched(List(60) { paragraph(it, 24).dropLast(1) + "。" })
        assertUntouched(List(60) { paragraph(it, 24).filter { c -> c !in "，。" }.padEnd(24, '灯').take(24) })
    }

    @Test
    fun webNovelsWithOneSentenceALineAreNotTouched() {
        assertUntouched((0 until 400).map { paragraph(it, 6 + it * 7 % 38) })
        assertUntouched((0 until 400).map { "　　" + paragraph(it, 6 + it * 7 % 38) })
        assertUntouched((0 until 400).flatMap { listOf("　　“" + paragraph(it, 5 + it * 11 % 30) + "”", "") })
        // 正常的长段落，一段一行。
        assertUntouched((0 until 200).map { "　　" + paragraph(it, 20 + it * 37 % 400) })
    }

    /** 折好的书里夹着几句短对话、一首诗：它们不满一行，照旧各是各的。 */
    @Test
    fun dialogueInsideAWrappedBookStaysApart() {
        val paragraphs = (0 until 60).map { i ->
            when (i % 3) {
                0 -> "　　“" + paragraph(i, 9) + "”"
                1 -> "　　" + paragraph(i, 150)
                else -> "　　渡口灯残人未归，"
            }
        }
        assertJoins(paragraphs, paragraphs.flatMap { wrap(it, 70) })
    }

    @Test
    fun aHandfulOfEqualLinesIsNotEnough() {
        assertNull(HardWraps.detect((0 until 3).flatMap { wrap("　　" + paragraph(it, 150), 70) }.asSequence()))
        assertNull(HardWraps.detect(emptySequence()))
    }

    /** 分章、净化照旧：先净化再接行，章名不变，接不接只差换行。 */
    @Test
    fun chaptersKeepTheirTitlesAndText() {
        val text = buildString {
            for (chapter in 1..6) {
                append("第${chapter}章 渡口\n")
                repeat(8) { wrap("　　" + paragraph(chapter * 10 + it, 150), 70).forEach { line -> append(line).append('\n') } }
            }
        }
        val plain = BookParser.parse(listOf(BookParser.SourceBytes("渡灯.txt", text.toByteArray()))).chapters
        val joined = BookParser.parse(listOf(BookParser.SourceBytes("渡灯.txt", text.toByteArray())), TextRules(joinLines = true)).chapters
        assertEquals(plain.map { it.title }, joined.map { it.title })
        assertEquals(List(6) { 8 }, joined.map { it.blocks.size })
        assertTrue(plain.all { it.blocks.size > 8 })
        assertEquals(plain.map { c -> c.blocks.joinToString("") { it.plainText } }, joined.map { c -> c.blocks.joinToString("") { it.plainText } })
    }

    @Test
    fun theSwitchIsOnlyWrittenWhenOn() {
        assertEquals(setOf("toc", "replace"), TextRules().toJson().keys().asSequence().toSet())
        assertTrue(TextRules.fromJson(TextRules(joinLines = true).toJson()).joinLines)
        assertTrue(!TextRules(joinLines = true).isEmpty)
    }

    /** 分段靠空格的书里，写满的末行后面紧跟顶格的节号、小标题：上一句说完了、下面又短又没有句读，不是折下来的。 */
    @Test
    fun shortUnpunctuatedLinesAfterAFinishedSentenceStayApart() {
        val layout = HardWraps.Layout(70, HardWraps.Paragraphs.INDENTED)
        val full = "　　" + "灯".repeat(32) + "。"
        for (next in listOf("9", "夜雨", "二〇二六年十月")) {
            assertEquals(listOf(full, next), HardWraps.join(sequenceOf(full to false, next to false), layout).map { it.first }.toList())
        }
        // 真折下来的还接：一句话的尾巴带着句读；上一行话没说完的，短也接。
        assertEquals(listOf(full + "他走了。"), HardWraps.join(sequenceOf(full to false, "他走了。" to false), layout).map { it.first }.toList())
        val open = "　　" + "灯".repeat(33)
        assertEquals(listOf(open + "灭了"), HardWraps.join(sequenceOf(open to false, "灭了" to false), layout).map { it.first }.toList())
    }

    companion object {
        private const val WORDS = "渡口的灯灭了又亮林月提着灯走过石桥沈默在后面跟着老周把船撑到对岸杜娘说河水今年来得早顾长风没有回头雪落在他的肩上夜里起了雾谁也看不清路"

        /** 编一段 [length] 个字的话，每隔一阵有标点，句号结尾；[seed] 不同内容就不同。 */
        fun paragraph(seed: Int, length: Int): String = buildString {
            for (i in 0 until length - 1) {
                append(if (i % 13 == 7 + seed % 5) '，' else if (i % 47 == 40) '。' else WORDS[(seed * 31 + i * (3 + seed % 4)) % WORDS.length])
            }
            append('。')
        }

        /** 像旧编辑器那样每 [width] 列折一行，句读不落在行首（往前带一个字下去）。 */
        fun wrap(text: String, width: Int): List<String> {
            val out = mutableListOf<String>()
            var rest = text
            while (rest.length * 2 > width) {
                var cut = width / 2
                while (cut < rest.length && rest[cut] in "，。”") cut--
                out += rest.take(cut)
                rest = rest.drop(cut)
            }
            return out + rest
        }
    }
}
