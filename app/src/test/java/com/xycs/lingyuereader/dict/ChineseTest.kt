package com.xycs.lingyuereader.dict

import com.xycs.lingyuereader.testing.PackFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 中文词典的词条怎么拆、小卡片挑哪一份。 */
class ChineseTest {
    private fun moe(word: String) = PackFixture.MOE.map { it.split('\t') }.filter { it[1] == word || it[0] == word }
        .sortedBy { ZhEntries.order("moe", it) }.map { c -> ZhEntries.parse("moe", c.map { it.replace("\\n", "\n") }) }

    private fun result(word: String, found: List<Found> = emptyList(), words: List<WordEntry> = emptyList(), chars: List<CharEntry> = emptyList(), pinyin: String? = null) =
        LookupResult(word, chars, words, emptyList(), found, pinyin)

    @Test
    fun quotationsGoOnTheirOwnLineAndNothingIsLost() {
        val e = moe("躊躇").single()
        assertEquals(listOf("猶豫不決。", "自得的樣子。"), e.senses.map { it.text })
        assertEquals("唐．白居易〈長恨歌〉：「天旋地轉迴龍馭，到此躊躇不能去。」", e.senses[0].quote)
        assertEquals("躑躅、踟躕", e.similar)
        // 引号里的句号不算一句的末尾；“如：「……」、「……」”不断开。
        val s = ZhEntries.moeSenses("[名]\n1.說話。如：「他說：『好。』就走了。」、「不行。」\n[動]\n2.做。")
        assertEquals(listOf("名", "動"), s.map { it.pos })
        assertEquals("如：「他說：『好。』就走了。」、「不行。」", s[0].quote)
        assertEquals("沒有句號的整句照排", ZhEntries.moeSenses("沒有句號的整句照排").single().text)
    }

    @Test
    fun severalReadingsComeInTheDictionarysOwnOrder() {
        val e = moe("行")
        assertEquals(listOf("xíng", "xìng"), e.map { it.reading })
        assertEquals(listOf("動", "動"), e[0].senses.map { it.pos })
        // 小卡片：每个读音说头一个义项。
        val b = result("行", listOf(Found.Pack(DictPacks.MOE, e))).brief()!!
        assertEquals(listOf("xíng" to "走、走路。", "xìng" to "行為舉止。"), b.senses.map { it.where to it.text })
        assertEquals("xíng", b.reading)
    }

    /** 编号照词典自己的：换了词性从 1 重新编，没编号的不添；小数不是编号。 */
    @Test
    fun numbersStayAsTheDictionaryPrintedThem() {
        val s = ZhEntries.moeSenses("[名]\n1.國名。\n2.量詞。\n[動]\n1.黏著。\n3.5，3，2.5，逐次遞減。")
        assertEquals(listOf("1", "2", "1", ""), s.map { it.no })
        assertEquals("3.5，3，2.5，逐次遞減。", s.last().text)
    }

    /** “地名。位於……”：真正的解释在第二句，不能当成书证。 */
    @Test
    fun aKindFollowedByTheRealExplanationStaysTogether() {
        val s = ZhEntries.moeSenses("1.地名。位於江邊的一個渡口。唐．某某〈夜航〉詩：「燈花落。」\n2.植物名。如：「燈心草」。")
        assertEquals("地名。位於江邊的一個渡口。", s[0].text)
        assertEquals("唐．某某〈夜航〉詩：「燈花落。」", s[0].quote)
        // 别的类别也一样；第二句是“通「……」”“參見……”的不算解释。
        assertEquals("佛教用語。指反覆不停。", ZhEntries.moeSenses("佛教用語。指反覆不停。")[0].text)
        assertEquals("死亡。", ZhEntries.moeSenses("死亡。通「殂」。")[0].text)
        assertEquals("植物名。" to "如：「燈心草」。", s[1].text to s[1].quote)
    }

    /** 一个简体字对着几个繁体字：读音一样也分得开；“……的異體字”排不到正条前面。 */
    @Test
    fun severalTraditionalWordsAreTold() {
        fun entry(head: String, text: String) = ZhEntry(head, "", "hòu", listOf(ZhSense(text)))
        val found = Found.Pack(DictPacks.MOE, listOf(entry("后", "君王。"), entry("後", "時間較晚的。")))
        assertEquals(listOf("后" to "君王。", "後" to "時間較晚的。"), result("后", listOf(found)).brief()!!.senses.map { it.where to it.text })
        assertTrue(entry("过", "「過」的異體字。").pointer)
        // “浮”又音 fóu，只写“(一)之又音。”：小卡片还是列正条的几个义项。
        val main = ZhEntry("浮", "", "fú", listOf(ZhSense("漂在水上。"), ZhSense("超過。")))
        val also = Found.Pack(DictPacks.MOE, listOf(main, entry("浮", "(一)之又音。")))
        assertEquals(listOf("漂在水上。", "超過。"), result("浮", listOf(also)).brief()!!.senses.map { it.text })
        assertEquals("又音 pá", ZhEntries.parse("moe", "\t扒\t\t\t\t\t\t1\t\t又音\t\tbā\tpá\t\t\t剝開。".split('\t')).also)
    }

    /** “語本……形容……”：完整释义原样，小卡片上只留真正解释的那句。 */
    @Test
    fun theCardSkipsTheSourceThatComesFirst() {
        val e = moe("多如牛毛").single()
        assertTrue(e.senses.single().text.startsWith("語本《北史"))
        val b = result("多如牛毛", listOf(Found.Pack(DictPacks.MOE, listOf(e)))).brief()!!
        assertEquals("形容非常多。", b.senses.single().text)
        assertEquals("教育部国语辞典" to "繁体原文", b.source to b.note)
    }

    @Test
    fun charactersKeptAsPicturesShowAsASquare() {
        val c = "\t&8ff0._104_0.gif;子\t\t\t\t\t\t0\t\t\t\tzǐ\t\t\t\t同「&3ae4_.png;」。".split('\t')
        val e = ZhEntries.parse("moe", c)
        assertEquals("□子", e.head)
        assertEquals("同「□」。", e.senses.single().text)
    }

    @Test
    fun theCardShowsTheTopDictionaryThatHasTheWordThenEnglish() {
        val pack = Found.Pack(DictPacks.WIKTIONARY, PackFixture.WIKTIONARY.take(1).map { ZhEntries.parse("wikt", it.split('\t')) })
        val mine = Found.Imported(DictInfo("x", "我的词典", "a.mdx", emptyList(), emptyList(), 1, true), listOf(MdictEntry("踌躇", "<p>拼音：chóu chú</p><p>① 犹豫不决。</p>")))
        val pictures = mine.copy(entries = listOf(MdictEntry("踌躇", "<img src='1.png'>")))
        val english = listOf(WordEntry("踌躇", "躊躇", "chóu chú", listOf("to hesitate")))
        assertEquals("维基词典", result("踌躇", listOf(pack, mine), english).brief()!!.source)
        assertEquals(3, result("踌躇", listOf(pack)).brief()!!.senses.size)
        val b = result("踌躇", listOf(mine, pack)).brief()!!
        assertEquals("我的词典" to "chóu chú", b.source to b.reading)
        assertTrue("犹豫不决" in b.senses.single().text)
        assertEquals("摘不出话来的让给下一本", "维基词典", result("踌躇", listOf(pictures, pack)).brief()!!.source)
        assertTrue(result("踌躇", listOf(pictures)).brief()!!.onlyThere)
        assertEquals("有英文释义时先给英文的", "CC-CEDICT", result("踌躇", listOf(pictures), english).brief()!!.source)
        assertEquals("英文释义", result("踌躇", words = english).brief()!!.note)

        val ch = CharEntry("元", listOf("yuán"), "儿", 2, 4, "", "", "first")
        assertEquals("first", result("元", chars = listOf(ch)).brief()!!.senses.single().text)
        val two = result("元婴", chars = listOf(ch, ch.copy(char = "婴")))
        assertTrue("查得到单个的字，不等于有这个词", two.missing)
        assertNull(two.brief())
    }
}
