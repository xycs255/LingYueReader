package com.xycs.lingyuereader.dict

import com.xycs.lingyuereader.testing.ZdicFixture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 汉典整页：每一栏都理得出来，按钮、广告、要登录的不要，不认得的栏目不丢字。 */
class ZdicReaderTest {
    private val page = ZdicReader.page("渡", ZdicFixture.FULL)
    private fun blocks(id: String) = page.sections.first { it.id == id }.blocks

    @Test
    fun theHeadHasReadingsFactsAndVariants() {
        assertEquals("dù" to "ㄉㄨˋ", page.reading to page.zhuyin)
        assertEquals(listOf("部首" to "氵", "部外" to "9", "笔顺" to "点点横折点"), page.facts)
        assertEquals(listOf("度"), page.variants)
        assertEquals("由此岸到彼岸。", page.entry!!.senses.single().text)
    }

    @Test
    fun everySectionIsRead() {
        assertEquals(listOf("jbjs", "xxjs", "gyjs", "kxzd", "swjz", "yyfy", "zyzx", "zuci", "xgzc", "tync", "new"), page.sections.map { it.id })
        assertEquals("词头上写着的读音不重复", listOf(ZdicBlock.Sense("1", "由此岸到彼岸。", quotes = listOf(ZdicQuote("～船。")))), blocks("jbjs"))
        assertEquals(
            listOf(
                ZdicBlock.Part("动"),
                ZdicBlock.Sense("1", "过河", english = "cross a river", quotes = listOf(ZdicQuote("夜半渡江", "《旧巷》注：“江，水也。”", cited = true), ZdicQuote("渡夫(摆渡的人)"))),
                ZdicBlock.Sense("", "交给。"),
                ZdicBlock.Words("常用词组", listOf("渡口")),
            ),
            blocks("xxjs"),
        )
        assertEquals(listOf(ZdicBlock.Sense("1", "通過。", quotes = listOf(ZdicQuote("「渡過難關。」", "老周〈夜航〉", cited = true)))), blocks("gyjs"))
        assertEquals(listOf(ZdicBlock.Para(listOf("【水部】" to false)), ZdicBlock.Para(listOf("【旧韻】徒故切。㡯濟也。" to false))), blocks("kxzd"))
        assertEquals("注和正文分得开", ZdicBlock.Para(listOf("濟也。" to false, "今俗作度。" to true)), blocks("swjz").last())
        assertEquals(
            listOf(ZdicBlock.Title("方言读音"), ZdicBlock.Row("广东话", "dou6"), ZdicBlock.Row("中古音", "定母 暮韻"), ZdicBlock.Links(listOf(ZdicLink("粤语", "yueyu")))),
            blocks("yyfy"),
        )
        assertEquals(listOf(ZdicBlock.Glyphs(listOf(ZdicLink("隶书 3", "lishu"))), ZdicBlock.Row("五笔", "iyac")), blocks("zyzx"))
        assertEquals("组词", page.sections.first { it.id == "zuci" }.title)
        assertEquals(listOf(ZdicBlock.Words("渡开头", listOf("渡船")), ZdicBlock.Links(listOf(ZdicLink("更多组词", "zuci")))), blocks("zuci"))
        assertEquals("别的字的“更多组词”记着是哪个字", ZdicBlock.Links(listOf(ZdicLink("更多组词", "zuci", "口"))), blocks("xgzc").last())
        assertEquals(listOf(ZdicBlock.Card("镀", "dù", "薄薄盖一层。")), blocks("tync"))
        assertEquals(listOf("以后新加的一栏", "也照样看得到。"), blocks("new").map { (it as ZdicBlock.Para).runs.joinToString("") { r -> r.first } })
    }

    @Test
    fun subPagesAndWhatCanBeAsked() {
        val p = ZdicReader.part("渡", ZdicFixture.YUEYU).sections.single()
        assertEquals("粵語", p.title)
        assertEquals(ZdicBlock.Record("河口", listOf("" to "广府片", "声母" to "t")), p.blocks.last())
        assertEquals(
            listOf(
                ZdicBlock.Title("渡在开头"), ZdicBlock.Words("", listOf("渡船", "渡口", "渡河")), ZdicBlock.Para(listOf("共 5 个词语，汉典列出前 3 个" to false)),
                ZdicBlock.Title("渡在结尾"), ZdicBlock.Words("", listOf("摆［渡］")), ZdicBlock.Para(listOf("共 1 个词语" to false)),
            ),
            ZdicReader.part("渡", ZdicFixture.ZUCI).sections.single().blocks,
        )
        listOf("渡", "渡口", "不管三七二十一，先走再说").forEach { assertTrue(it, ZDIC_WORD.matches(it)) }
        listOf("", "abc", "../渡", "渡/x", "，").forEach { assertFalse(it, ZDIC_WORD.matches(it)) }
    }
}
