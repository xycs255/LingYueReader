package com.xycs.lingyuereader.remote.web

import com.xycs.lingyuereader.remote.RemoteException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CancellationException

/** 书源里的脚本：能算东西、能取网页，出不了自己的圈子。 */
class WebScriptTest {
    private val base = "https://books.example/b/1"
    private val asked = mutableListOf<WebRequest>()
    private var cancelled = false
    private val script = WebScript(
        WebSource(JSONObject(WebRulesTest.SOURCE).put("jsLib", "function twice(s) { return s + s }")),
        fetch = { r -> asked += r; WebAnswer(r.url, """{"id":7,"text":"河灯"}""", 200, mapOf("X-Token" to "t")) },
        cancelled = { cancelled },
    )
    private val html = WebBody("""<div class="a" data-id="7"><p>渡灯</p><p>夜航</p></div>""", base)
    private fun text(rule: String, node: Any = html) = script.rules.text(node, rule, base)

    @Test
    fun scriptsJoinRulesOnBothSides() {
        assertEquals("[渡灯]", text("tag.p.0@text@js:'[' + result + ']'"))
        assertEquals("渡灯渡灯", text("tag.p.0@text<js>twice(result)</js>"))
        assertEquals("乙", text("<js>'<p>甲</p><p>乙</p>'</js>tag.p.1@text"))
        assertEquals("id=7", text("id={{java.getString('class.a@data-id')}}"))
        assertEquals("8", text("""{{$.id}}@js:Number(result) + 1""", WebBody("""{"id":7}""", base)))
        // 只有替换的那一段，换的是上一步的结果。
        assertEquals("灯", text("tag.p.0@text<js>result</js>##渡"))
        // 开头就是脚本时拿到的是网页原文。
        assertEquals("true", text("@js:result.indexOf('<div') === 0 && src !== null"))
        assertEquals("$base 渡灯", text("@js:function first() { return java.getString('tag.p.0@text') } baseUrl + ' ' + first()"))
    }

    @Test
    fun scriptsCanBuildLists() {
        val list = script.rules.list(WebBody("""{"data":[{"n":"甲"},{"n":"乙"}]}""", base), "<js>JSON.parse(result).data.map(x => ({name: x.n, url: '/b/' + x.n}))</js>", base)
        assertEquals(listOf("甲", "乙"), list.map { text("$.name", it) })
        assertEquals(listOf("甲!", "乙!"), list.map { text("@js:result.name + '!'", it) })
        val elements = script.rules.list(html, "@js:java.getElements('tag.p')", base)
        assertEquals(listOf("渡灯", "夜航"), elements.map { text("text", it) })
        assertEquals("渡灯夜航", text("@js:var s = ''; var es = java.getElements('tag.p'); for (var i = 0; i < es.size(); i++) s += es.get(i).text(); s"))
    }

    @Test
    fun variablesLastThroughOneSessionAndStayWithTheirItem() {
        assertEquals("渡灯", text("""@put:{"id":"class.a@data-id"}tag.p.0@text"""))
        assertEquals("7", text("@get:{id}"))
        assertEquals("/c/7", text("/c/{{java.get('id')}}"))
        val (_, set) = script.own { text("@js:java.put('id', '9')") }
        assertEquals(mapOf("id" to "9"), set)
        assertEquals("7", script.variables["id"])
    }

    @Test
    fun scriptsFetchPagesWithoutLoginState() {
        assertEquals("河灯", text("@js:JSON.parse(java.ajax('/api/1')).text"))
        assertEquals("https://books.example/api/1", asked.last().url)
        assertEquals("200 t", text("""@js:var r = java.post('/api', 'a=1', {'Cookie': 'x=1', 'Referer': 'https://books.example'}); r.code() + ' ' + r.header('x-token')"""))
        assertEquals("a=1", asked.last().post)
        assertEquals(mapOf("Referer" to "https://books.example"), asked.last().headers)
        assertEquals("", text("@js:cookie.getCookie(baseUrl)"))
        text("""@js:java.ajax('/s?searchKey=x,{"method":"POST","body":"k=1"}')""")
        assertEquals("https://books.example/s?searchKey=x" to "k=1", asked.last().url to asked.last().post)
    }

    @Test
    fun helpersMatchTheirNames() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", text("@js:java.md5Encode('abc')"))
        assertEquals("河灯", text("@js:java.base64Decode(java.base64Encode('河灯'))"))
        assertEquals("%B6%C9", text("@js:java.encodeURI('渡', 'gbk')"))
        val url = WebUrls.build("/s?k={{java.md5Encode(key)}}&p={{page + 1}}", "https://books.example", script, key = "abc", page = 2).url
        assertEquals("https://books.example/s?k=900150983cd24fb0d6963f7d28e17f72&p=3", url)
        assertEquals("https://books.example/x/2", WebUrls.build("@js:'/x/' + page", "https://books.example", script, page = 2).url)
    }

    @Test
    fun nothingOutsideTheBoxIsVisible() {
        listOf(
            "typeof Packages + typeof JavaAdapter + typeof importClass" to "undefinedundefinedundefined",
        ).forEach { (code, want) -> assertEquals(want, script.run(code.replace("Packages", "this['Pack' + 'ages']").replace("importClass", "this['import' + 'Class']"), "", base)) }
        listOf(
            "java.getElement('tag.p').get(0).getClass().forName('java.lang.Runtime')",
            "java.getElement('tag.p').getClass().getClassLoader()",
            "var c = 'getCl' + 'ass'; java.getElement('tag.p').get(0)[c]().getName()",
            "java['ajax'].constructor('return this')().Packages.java.io.File('/')",
        ).forEach { code -> assertThrows(code, RemoteException::class.java) { script.run(code, html, base) } }
    }

    @Test
    fun runawayAndCancelledScriptsStop() {
        cancelled = true
        // try / catch 接不住掐断。
        assertThrows(CancellationException::class.java) { script.run("while (true) { try { while (true) {} } catch (e) {} }", "", base) }
        cancelled = false
        val e = assertThrows(RemoteException::class.java) { script.run("function f() { return f() + 1 } f()", "", base) }
        assertTrue(e.message, e.message!!.startsWith("书源的脚本"))
        assertTrue(assertThrows(RemoteException::class.java) { script.run("nope()", "", base) }.message!!.contains("第 1 行"))
        val late = WebScript(WebSource(JSONObject(WebRulesTest.SOURCE)), limitMs = 50)
        assertTrue(assertThrows(RemoteException::class.java) { late.run("while (true) {}", "", base) }.message!!.contains("太久"))
    }
}
