package com.xycs.lingyuereader.testing

/** 照汉典词条页 2026-12 的结构编的几页，释义是自己写的；没有的词回 404。 */
object ZdicFixture {
    private fun page(body: String) = """<html><body><main id="main-content"><article class="char-card"><span class="meta-pinyin">pīn yīn <button>播放</button></span></article>$body</main></body></html>"""
    private fun section(id: String, body: String) = """<section class="dict-section" id="$id"><h2>标题</h2><div class="dict-section__body">$body</div></section>"""
    private fun basic(py: String, vararg items: String) = """<div class="jbjs-reading"><header><span class="jbjs-reading__py">$py</span></header><ol>${items.joinToString("") { "<li class=\"jbjs-item\">$it</li>" }}</ol></div>"""
    private fun def(text: String, eg: String = "") = """<span class="jbjs-item__def">$text</span>""" + if (eg.isEmpty()) "" else """<span class="jbjs-item__eg-label">例如</span><span class="jbjs-item__eg">$eg</span>"""

    val WORD = page(
        section(
            "xxjs",
            """<div class="xxjs-reading-head"><span class="xxjs-reading__py">chóu chú</span></div><ol>
            <li class="xxjs-item"><div class="xxjs-item__def"><span class="xxjs-pos-badge">动</span> 拿不定主意,来回地想 </div>
            <div class="xxjs-citation"><ul><li class="xxjs-citation__item"><span>灯下踌躇</span> <span class="xxjs-citation__dash">——</span> <cite>《渡灯》</cite></li></ul></div><div class="xxjs-english">hesitate</div></li>
            <li class="xxjs-item"><div class="xxjs-item__def"><span class="xxjs-pos-badge">形</span> 得意的样子 <span class="encs">[content]</span></div><div class="xxjs-also"><span class="xxjs-also__text">踌躇满志</span></div></li></ol>""",
        ) + section("gyjs", """<div class="gy-sense"><p class="gy-sense__def">不该取到这里。</p></div>"""),
    )
    val CHAR = page(
        section("jbjs", basic("háng", def("行列。", "字里～间。"), def("行业。")) + basic("xíng", def("走。"))) +
            section("xxjs", """<li class="xxjs-item"><div class="xxjs-item__def">不该取到这里。</div></li>"""),
    )
    val IDIOM = page(section("cy", """<div class="idiom-entry__line"><span class="idiom-entry__label">解释</span><span class="idiom-entry__text">做了多余的事。</span></div><div class="idiom-entry__line"><span class="idiom-entry__label">出处</span><span class="idiom-entry__text"> 《渡灯》 </span></div>"""))
    val GUOYU = page(section("gyjs", """<span class="gy-reading__py">dù</span><section class="gy-pos"><span class="gy-pos__badge">动</span><div class="gy-sense"><span class="gy-sense__num">1.</span><p class="gy-sense__def">過河。</p><ul><li class="gy-sense__cit-item">夜半渡江。</li></ul></div></section>"""))
    val NOTHING = page(section("kxzd", "只有古字书"))
}
