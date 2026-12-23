package com.xycs.lingyuereader.testing

/** 照汉典词条页 2026-12 的结构编的几页，释义是自己写的；没有的词回 404。 */
object ZdicFixture {
    private val TITLES = mapOf(
        "jbjs" to "基本解释", "xxjs" to "详细解释", "gyjs" to "國語辭典", "cy" to "成语", "kxzd" to "康熙字典", "swjz" to "说文解字",
        "yyfy" to "音韵方言", "zyzx" to "字源字形", "xgzc" to "相关组词", "tync" to "同音词", "wiki" to "百科", "new" to "新栏目",
    )

    private fun page(body: String, variant: String = "") = """<html><body><main id="main-content"><article class="char-card"><span class="meta-pinyin">pīn yīn <button>播放</button></span>$variant</article>$body</main></body></html>"""
    private fun section(id: String, body: String, title: String = TITLES[id] ?: id) = """<section class="dict-section" id="$id"><h2>$title</h2><div class="dict-section__body">$body</div></section>"""
    private fun basic(py: String, vararg items: String) = """<div class="jbjs-reading"><header class="jbjs-reading__head"><span class="jbjs-reading__py">$py</span></header><ol>${items.joinToString("") { "<li class=\"jbjs-item\">$it</li>" }}</ol></div>"""
    private fun def(text: String, eg: String = "") = """<span class="jbjs-item__def">$text</span>""" + if (eg.isEmpty()) "" else """<span class="jbjs-item__eg-label">例如</span><span class="jbjs-item__eg">$eg</span>"""

    val WORD = page(
        section(
            "xxjs",
            """<div class="xxjs-reading-head"><span class="xxjs-reading__py">chóu chú</span></div><ol>
            <li class="xxjs-item"><div class="xxjs-item__def"><span class="xxjs-pos-badge">动</span> 拿不定主意,来回地想 </div>
            <div class="xxjs-citation"><ul><li class="xxjs-citation__item"><span>灯下踌躇</span> <span class="xxjs-citation__dash">——</span> <cite>《渡灯》</cite></li></ul></div><div class="xxjs-english">hesitate</div></li>
            <li class="xxjs-item"><div class="xxjs-item__def"><span class="xxjs-pos-badge">形</span> 得意的样子 <span class="encs">[content]</span></div><div class="xxjs-also"><span class="xxjs-also__text">踌躇满志</span></div></li></ol>""", title = "词语解释",
        ) + section("gyjs", """<div class="gy-sense"><p class="gy-sense__def">不该取到这里。</p></div>"""),
        variant = """<span class="word-headword-variant"><a href="/hans/%E8%BA%8A%E8%BA%87">躊躇</a></span>""",
    )
    val CHAR = page(
        section("jbjs", basic("háng", def("行列。", "字里～间。"), def("行业。")) + basic("xíng", def("走。"))) +
            section("xxjs", """<li class="xxjs-item"><div class="xxjs-item__def">不该取到这里。</div></li>"""),
    )
    val IDIOM = page(section("cy", """<div class="idiom-entry__line"><span class="idiom-entry__label">解释</span><span class="idiom-entry__text">做了多余的事。</span></div><div class="idiom-entry__line"><span class="idiom-entry__label">出处</span><span class="idiom-entry__text"> 《渡灯》 </span></div>"""))
    val GUOYU = page(section("gyjs", """<span class="gy-reading__py">dù</span><section class="gy-pos"><span class="gy-pos__badge">动</span><div class="gy-sense"><span class="gy-sense__num">1.</span><p class="gy-sense__def">過河。</p><ul><li class="gy-sense__cit-item">夜半渡江。</li></ul></div></section>"""))
    private fun card(meta: String) = """<article class="char-card">$meta</article>"""
    private fun phon(label: String, value: String) = """<div class="phon-defs__row"><dt class="phon-defs__label">$label</dt><dd class="phon-defs__value">$value</dd></div>"""

    /** 单字的整页：栏目齐，内容是编的。 */
    val FULL = """<html><body><main id="main-content">""" + card(
        """<div class="meta-row"><span class="meta-badge">拼音</span><span class="meta-pinyin">dù<button>播放</button></span></div>
        <div class="meta-row"><span class="meta-badge">注音</span><span class="meta-zhuyin">ㄉㄨˋ</span></div>
        <div class="meta-row"><span class="meta-badge">部首</span><a class="meta-radical" href="/zd/bs/?bs=x">氵</a><span class="meta-badge">部外</span><span class="meta-value">9</span></div>
        <div class="meta-row"><span class="meta-badge">笔顺</span><span class="meta-value">44154</span></div>
        <div class="char-card__variants"><span class="meta-badge">异体</span><a class="variant-link" href="/hans/%E5%BA%A6" title="度"><img src="https://img.zdic.net/a.svg" alt="度"></a></div>""",
    ) + section("jbjs", basic("dù", def("由此岸到彼岸。", "～船。"))) + section(
        "xxjs",
        """<div class="xxjs-reading"><section class="xxjs-pos-section"><span class="xxjs-pos-badge">动</span><ol>
        <li class="xxjs-item"><div class="xxjs-item__def">过河 <span class="encs">[cross a river]</span></div>
        <div class="xxjs-citation"><span class="xxjs-block-label">书证</span><ul><li class="xxjs-citation__item"><span class="xxjs-citation__text">夜半渡江</span><span class="xxjs-citation__dash">——</span><cite class="xxjs-citation__source">《旧巷》</cite> <span class="xxjs-citation__note">注:“江,水也。”</span></li></ul></div>
        <div class="xxjs-also"><span class="xxjs-block-label">例如</span><span class="xxjs-also__text">渡夫(摆渡的人)</span></div></li></ol><ol><li class="xxjs-item xxjs-item--nonum"><div class="xxjs-item__def">交给。</div></li></ol></section>
        <div class="xxjs-cizu"><p class="xxjs-cizu__label">常用词组</p><div><a class="xxjs-cizu__word" href="/hans/%E6%B8%A1%E5%8F%A3">渡口</a><button>展开</button></div></div></div>""",
    ) + section("gyjs", """<div class="gy-sense"><span class="gy-sense__num">1.</span><p class="gy-sense__def">通過。</p><div class="gy-sense__cit"><ul><li class="gy-sense__cit-item">老周<span class="jbjs-book">〈夜航〉</span>：<span class="jbjs-quote">「渡 過難關。」</span></li></ul></div></div>""") +
        section("kxzd", """<div class="dict-ancient"><p class="dict-ancient__ref">【水部】</p><img src="https://img.zdic.net/k.svg" alt="渡"><p>【旧韻】徒故切。<span><img src="https://img.zdic.net/x.svg"><span>㡯</span></span>濟也。</p></div>""") +
        section("swjz", """<div class="dict-ancient"><h3 class="dict-sub-title">说文解字注</h3><p><span class="ywyy">濟也。</span><span class="swdz">今俗作度。</span></p></div>""") +
        section("yyfy", """<h3 class="dict-sub-title">方言读音</h3><dl>${phon("广东话", "dou6")}${phon("中古音", "定母 暮韻")}</dl><div class="fylink"><a href="/hans/%E6%B8%A1/yueyu"><span>粤语</span></a></div>""") +
        section(
            "zyzx",
            """<h3 class="dict-sub-title">字源演变</h3><div class="glyph-evolution"><span>楷书</span></div><h3 class="dict-sub-title">各书体字形实例</h3><div class="glyph-instances"><details><summary><span class="phon-group__name">隶书</span><span class="phon-group__count">3</span></summary><a href="/hans/%E6%B8%A1/lishu">更多</a></details></div>
            <div class="char-card__info-extra"><span class="meta-badge">五笔</span><span class="meta-value">iyac</span></div>""",
        ) + """<section class="dict-section" id="zuci"><h2>「渡」的组词</h2><div class="zc-subtabs"><button class="zc-subtab">渡开头</button></div><div class="zc-panel"><div class="zc-grid"><a class="zc" href="/hans/%E6%B8%A1%E8%88%B9">渡船</a></div></div><p class="zc-morelink"><a href="/hans/%E6%B8%A1/zuci">更多组词 →</a></p></section>""" +
        section("xgzc", """<h3 class="xgzc-title">「口」组词</h3><div class="xgzc-links"><a href="/hans/%E5%8F%A3/zuci">更多组词</a></div>""") +
        section("tync", """<ul><li class="tync-card"><a href="/hans/%E9%95%80"><span class="tync-word">镀</span><span class="tync-pinyin">dù</span><span class="tync-gloss">薄薄盖一层。</span></a></li></ul>""") +
        section("wiki", """<p class="gate-placeholder">内容登录会员可见</p><h4 class="wikt-lang">维基词典</h4>""") +
        section("new", """<div><b>以后新加的</b>一栏<p>也照样<a href="/hans/%E7%81%AF">看</a>得到。</p></div><script>x</script><ins>广告</ins>""") + "</main></body></html>"

    val YUEYU = """<html><body><main class="content"><p class="subtitle"><a href="/hans/x">← 返回</a></p><h1>渡<span>粵語</span></h1><p class="phon-intro">说明。</p>
        <table class="dict-table"><thead><tr><th>方言片</th><th>方言点</th><th>声母</th><th>备注</th></tr></thead><tbody><tr><td>广府片</td><td>河口</td><td>t</td><td></td></tr></tbody></table></main></body></html>"""

    /** “全部组词”：先画出来的、写在 JSON 里的，词里带方括号的。 */
    val ZUCI = """<html><body><main><h1>渡<span>组词</span></h1><section class="zuci-section" id="zuci-pos"><h2>含「渡」的词语</h2>
        <button class="zuci-subtab">渡在开头</button><button class="zuci-subtab">渡在结尾</button>
        <div class="zuci-panel"><div class="zc-grid" id="zc-grid-head"><a class="zc-card" href="/hans/%E6%B8%A1%E8%88%B9">渡船</a></div><script type="application/json" id="zc-json-head">[["渡口","渡口","dù kǒu",3.4],["渡河","渡河","dù hé",3.1]]</script><p class="zc-note" id="zc-note-head">共 5 个词语，当前展示前 1 个</p></div>
        <div class="zuci-panel"><div class="zc-grid" id="zc-grid-tail"><a class="zc-card" href="/hans/%E6%91%86%EF%BC%BB%E6%B8%A1%EF%BC%BD">摆［渡］</a></div><p class="zc-note" id="zc-note-tail">共 1 个词语，当前展示前 1 个</p></div></section></main></body></html>"""

    /** 按请求的路径给页，没有的是空（回 404）。 */
    fun at(path: String): String = when (path.trimEnd('/')) {
        "/踌躇", "/研究" -> WORD
        "/渡" -> FULL
        "/渡/yueyu" -> YUEYU
        else -> ""
    }

    val NOTHING = page(section("kxzd", "只有古字书"))
}
