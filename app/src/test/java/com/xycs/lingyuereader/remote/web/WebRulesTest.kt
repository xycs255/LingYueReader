package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** “阅读”书源的取值规则、地址模板和书源文件。 */
class WebRulesTest {
    private val base = "https://books.example/list/1.html"
    private val html = WebRules.parse(
        """<html><body><div id="top"><a href="/">首页</a></div>
        <ul class="list hot"><li><a href="/b/1" title="渡灯">渡灯</a><span>作者：林月</span></li>
        <li><a href="/b/2">夜航</a><span>作者：沈默</span></li><li><a href="b/3">旧巷</a><span>作者：老周</span></li></ul>
        <div class="text">第一段<br>第二段<p>第三段</p><script>x()</script></div></body></html>""", base,
    )
    private val json = WebRules.parse("""{"data":{"books":[{"id":7,"name":"渡灯","tags":["灯","河"]},{"id":8,"name":"夜航","tags":[]}],"next":null}}""", base)

    private val rules = WebRules(WebScript(WebSource(JSONObject(SOURCE))))
    private fun text(rule: String, node: Any = html) = rules.text(node, rule, base)

    @Test
    fun defaultRulesPickByClassTagIdAndIndex() {
        assertEquals("渡灯", text("class.list@tag.li.0@tag.a@text"))
        assertEquals("旧巷", text("class.list@tag.li.-1@tag.a@text"))
        assertEquals("夜航\n旧巷", text("class.list hot@tag.li!0@tag.a@text"))
        assertEquals("渡灯\n旧巷", text("class.list@tag.li.0:2@tag.a@text"))
        assertEquals("夜航\n旧巷", text("class.list@tag.li[1:-1]@tag.a@text"))
        assertEquals("夜航", text("class.list@tag.li[!0,2]@tag.a@text"))
        assertEquals("首页", text("id.top@tag.a@text"))
        assertEquals("渡灯", text(".list li a[title]@title"))
        assertEquals("第一段\n第二段", text("class.text@textNodes"))
        assertFalse(text("class.text@html").contains("x()"))
    }

    @Test
    fun cssXPathCombinatorsAndReplacement() {
        assertEquals("渡灯\n夜航\n旧巷", text("@css:.list li > a@text"))
        assertEquals("渡灯\n夜航\n旧巷", text("//ul/li/a/text()"))
        assertEquals("/b/1", text("//ul/li[1]/a/@href"))
        assertEquals("渡灯", text("class.none@text||class.list@tag.a.0@text"))
        assertEquals("渡灯\n首页", text("class.list@tag.a.0@text&&id.top@tag.a@text"))
        assertEquals("林月", text("class.list@tag.span.0@text##作者："))
        assertEquals("[林月]", text("class.list@tag.span.0@text##作者：(.+)##[$1]"))
        assertEquals("林月", text("class.list@text##作者：(\\S{2})##$1###"))
        val items = rules.list(html, "class.list@tag.li%%id.top@tag.a")
        assertEquals(listOf("渡灯", "首页"), items.take(2).map { text("tag.a@text", it).ifEmpty { text("text", it) } })
        assertEquals("旧巷", text("tag.a@text", rules.list(html, "-class.list@tag.li").first()))
        // XPath 从条目里相对地取，不跑到整页去。
        assertEquals("夜航", text("./a/text()", rules.list(html, "//ul/li")[1]))
    }

    @Test
    fun jsonPathAndTemplates() {
        val books = rules.list(json, "$.data.books[*]")
        assertEquals(2, books.size)
        assertEquals(2, rules.list(json, "$.data.books").size)
        assertEquals("渡灯", text("$.name", books[0]))
        assertEquals("渡灯", text("name", books[0]))
        assertEquals("灯\n河", text("$.tags", books[0]))
        assertEquals("渡灯\n夜航", text("$..name", json))
        assertEquals("夜航", text("$.data.books[-1].name", json))
        assertEquals("", text("$.data.next", json))
        assertEquals("https://books.example/api/7?from=$base", rules.url(books[0], "/api/{{$.id}}?from={{baseUrl}}", base))
        assertEquals("/api/8", text("/api/{$.id}", books[1]))
    }

    @Test
    fun addressesResolveAndRejectOtherSchemes() {
        assertEquals("https://books.example/list/b/3", rules.url(html, "class.list@tag.a.2@href", base))
        assertEquals("", WebRules.absolute(base, "javascript:void(0)"))
        assertEquals("", WebRules.absolute(base, "file:///data/data"))
    }

    @Test
    fun rulesNeedingMoreThanLingYueGivesAreRefused() {
        listOf("tag.a@href@js:java.aesBase64DecodeToString(result, k, t, iv)", "{{Packages.java.io.File('/')}}", ":<a href=\"(.*?)\">")
            .forEach { assertNotNull(it, WebRules.unsupported(it)) }
        listOf("<js>java.webView(null, baseUrl, '')</js>", "class.a@text", "{{$.id}}/{{baseUrl}}", "@css:a:nth-child(2)@href", "", "<js>result</js>", "tag.a@href@js:result", "{{java.get('a')}}", "@get:{id}").forEach { assertNull(it, WebRules.unsupported(it)) }
    }

    @Test
    fun addressTemplatesFillKeyPageAndOptions() {
        fun build(t: String, page: Int = 1) = WebUrls.build(t, "https://books.example", key = "渡 灯", page = page)
        assertEquals("https://books.example/s?q=%E6%B8%A1+%E7%81%AF&p=3", build("/s?q={{key}}&p={{page}}", 3).url)
        assertEquals("https://books.example/l/40", build("/l/{{(page-1)*20}}", 3).url)
        assertEquals("https://books.example/l", build("/l<,/{{page}}>").url)
        assertEquals("https://books.example/l/2", build("/l<,/{{page}}>", 2).url)
        val gbk = build("""/s,{"method":"POST","body":"k={{key}}","charset":"gbk","headers":{"Referer":"https://books.example","Cookie":"a=b"}}""")
        assertEquals("k=%B6%C9+%B5%C6", gbk.post)
        assertEquals("gbk", gbk.charset)
        assertEquals(mapOf("Referer" to "https://books.example"), gbk.headers)
        assertEquals("""{"k":"渡 灯"}""", build("""/s,{"method":"POST","body":"{\"k\":\"{{key}}\"}"}""").post)
        assertNotNull(WebUrls.unsupported("/s?k={{java.aesDecode(key)}}"))
        assertEquals(listOf(true to "", true to "f()", false to ""), listOf("""{"webView":true}""", """{"webJs":"f()"}""", """{"webView":"false"}""").map { build("/s,$it").let { r -> r.view to r.js } })
        assertTrue(WebUrls.hasPages("/l<,/2>"))
        assertFalse(WebUrls.hasPages("/s?q={{key}}"))
    }

    @Test
    fun sourceFilesSayWhatCannotBeUsed() {
        fun source(change: JSONObject.() -> Unit = {}) = JSONObject(SOURCE).apply(change)
        fun problem(change: JSONObject.() -> Unit) = WebSource.read(source(change).toString()).single().problem
        assertNull(problem {})
        assertEquals("要用解密", problem { getJSONObject("ruleContent").put("content", "@js:java.aesDecode(result)") })
        assertNull(problem { getJSONObject("ruleContent").put("webJs", "1") })
        assertTrue(problem { put("bookSourceType", 1) }!!.startsWith("不是文字书源"))
        assertTrue(problem { remove("ruleToc") }!!.startsWith("没有写目录"))
        // 封面、作者的规则用不了不要紧，当作没有。
        assertNull(problem { getJSONObject("ruleSearch").put("coverUrl", "@js:java.aesDecode(x)") })
        // 规则对象存成字符串的导出也认。
        assertNull(problem { put("ruleToc", getJSONObject("ruleToc").toString()) })

        // 认书源看它写的地址：连备注都一样的是同一个，只留一个。
        assertEquals(1, WebSource.read("[${source()}, ${source { put("bookSourceName", "改了名") }}, {}]").size)
        assertEquals(2, WebSource.read("[${source()}, ${source { put("bookSourceUrl", "https://books.example#另一个") }}, {}]").size)
        assertThrows(RemoteException::class.java) { WebSource.read("https://example.com/all.json") }
        assertThrows(RemoteException::class.java) { WebSource.read("legado://import/bookSource?src=x") }
        assertThrows(RemoteException::class.java) { WebSource.read("随便一段字") }
        // 别人的登录状态不带。
        assertEquals(setOf("Referer"), WebSource(source { put("header", """{"Cookie":"a=1","Authorization":"x","Referer":"https://a"}""") }).headers(rules).keys)
        assertEquals(500L, WebSource(source { put("concurrentRate", "2/1000") }).pause)
    }

    @Test
    fun robotsLongestRuleWins() {
        val r = Robots("User-agent: *\nDisallow: /private\nDisallow: /*.php$\nAllow: /private/free # 注\n\nUser-agent: other\nDisallow: /")
        fun ok(path: String) = r.allows("https://a.example$path".toHttpUrl())
        assertTrue(ok("/b/1"))
        assertFalse(ok("/private/1"))
        assertTrue(ok("/private/free/1"))
        assertFalse(ok("/x.php"))
        assertTrue(ok("/x.php?a=1"))
        assertTrue(Robots("").allows("https://a.example/".toHttpUrl()))
        assertFalse(Robots("User-agent: LingYueReader\nDisallow: /").allows("https://a.example/x".toHttpUrl()))
    }

    @Test
    fun proseKeepsOneParagraphPerLine() {
        assertEquals(listOf("第一段", "第二段 & 完", "第三段"), WebClient.plain("<div>　　第一段<br/>&nbsp;&nbsp;第二段 &amp; 完<p>第三段</p><script>if(a<b){}</script></div>"))
        assertEquals(listOf("甲", "乙"), WebClient.plain("甲\n\n　　乙"))
    }

    companion object {
        /** 测试用的书源，网站地址用时再换。 */
        const val SOURCE = """{"bookSourceName":"测试书站","bookSourceUrl":"https://books.example","bookSourceType":0,
            "searchUrl":"/search?q={{key}}","exploreUrl":"公版::/list/{{page}}",
            "ruleSearch":{"bookList":"class.book","name":"tag.a@text","bookUrl":"tag.a@href","author":"class.by@text","intro":"class.intro@text"},
            "ruleBookInfo":{"tocUrl":"id.toc@href","author":"class.by@text"},
            "ruleToc":{"chapterList":"class.chapters@tag.li","chapterName":"tag.a@text","chapterUrl":"tag.a@href","nextTocUrl":"id.more@href","isVip":"class.vip@text"},
            "ruleContent":{"content":"id.body@html","nextContentUrl":"id.next@href","replaceRegex":"##本站提示.*"}}"""
    }
}
