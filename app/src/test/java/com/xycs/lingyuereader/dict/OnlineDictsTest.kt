package com.xycs.lingyuereader.dict

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Collections

/** 三家在线词典：发出去什么、回来的怎么认、不通时怎么说。返回的样子照 2026-12 实测的写。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class OnlineDictsTest {
    private lateinit var server: HttpServer
    private var reply: Pair<Int, String> = 200 to "{}"
    private val sent = Collections.synchronizedList(mutableListOf<String>())
    private val dicts by lazy { OnlineDicts(base = { "http://127.0.0.1:${server.address.port}/${it.id}" }) }

    @Before
    fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                sent += ex.requestURI.toString() + " " + URLDecoder.decode(ex.requestBody.readBytes().decodeToString(), "UTF-8")
                val body = reply.second.toByteArray()
                ex.sendResponseHeaders(reply.first, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            start()
        }
    }

    @After
    fun stop() = server.stop(0)

    private fun ask(source: FollowSource, word: String, code: Int, body: String, key: DictKey = DictKey("7", "abc")) = runBlocking {
        reply = code to body
        dicts.ask(source, word, key)
    }

    private fun trouble(source: FollowSource, code: Int, body: String) = runCatching { ask(source, "踌躇", code, body) }.exceptionOrNull().let {
        assertTrue("$it", it is OnlineDictException)
        it!!.message!!
    }

    @Test
    fun freeDictionaryReadsTheIpaAndDefinitions() {
        val e = ask(
            FollowSource.FREE, "Linger", 200,
            """{"word":"linger","entries":[{"partOfSpeech":"verb","pronunciations":[{"type":"ipa","text":"/ˈlɪŋɡɚ/"}],"senses":[{"definition":"To stay."},{"definition":"To die gradually."}]}]}""",
        )!!
        assertEquals("/ˈlɪŋɡɚ/", e.reading)
        assertEquals(listOf(ZhSense("To stay.", "动"), ZhSense("To die gradually.", "动")), e.senses)
        assertEquals("只发要查的词", "/free/linger ", sent.single())
        assertNull(ask(FollowSource.FREE, "asdf", 200, """{"word":"asdf","entries":[]}"""))
        assertNull(ask(FollowSource.FREE, "asdf", 404, ""))
        assertTrue("过一会儿" in trouble(FollowSource.FREE, 429, ""))
    }

    @Test
    fun jiekouHeziTellsABadKeyFromAMissingWord() {
        val e = ask(FollowSource.APIHZ, "踌躇", 200, """{"code":200,"words":"踌躇","content":"犹豫不决。<br>自得的样子。"}""")!!
        assertEquals(listOf("犹豫不决。", "自得的样子。"), e.senses.map { it.text })
        assertEquals("/apihz id=7&key=abc&words=踌躇", sent.single())
        assertNull(ask(FollowSource.APIHZ, "元婴", 200, """{"code":400,"msg":"没有查询到数据。"}"""))
        assertTrue("密钥不对" in trouble(FollowSource.APIHZ, 200, """{"code":400,"msg":"通讯秘钥错误。"}"""))
        assertTrue("密钥不对" in trouble(FollowSource.APIHZ, 200, """{"code":400,"msg":"开发者账号不存在或已被封禁。"}"""))
    }

    @Test
    fun tianapiExplainsItsErrorCodes() {
        assertEquals("犹豫。", ask(FollowSource.TIANAPI, "踌躇", 200, """{"code":200,"msg":"success","result":{"word":"踌躇","content":"犹豫。"}}""")!!.senses.single().text)
        assertEquals("/tianapi key=abc&word=踌躇", sent.single())
        assertNull(ask(FollowSource.TIANAPI, "元婴", 200, """{"code":250,"msg":"数据返回为空"}"""))
        assertTrue("密钥不对" in trouble(FollowSource.TIANAPI, 200, """{"code":230,"msg":"API密钥无效"}"""))
        assertTrue("用完" in trouble(FollowSource.TIANAPI, 200, """{"code":150}"""))
        assertTrue("看不懂" in trouble(FollowSource.TIANAPI, 200, "<html>"))
        server.stop(0)
        assertTrue("连不上天聚数行" in trouble(FollowSource.TIANAPI, 200, ""))
    }

    @Test
    fun whoCanBeAskedDependsOnTheWordAndTheKeys() {
        val keys = mapOf(FollowSource.APIHZ to DictKey("7", "abc"), FollowSource.TIANAPI to DictKey(key = "abc"))
        fun usable(word: String, off: Set<String> = emptySet(), ai: Boolean = true, k: Map<FollowSource, DictKey> = keys) = FollowSource.usable(word, off, ai, k)
        assertEquals(listOf(FollowSource.FREE, FollowSource.AI), usable("linger"))
        assertEquals(listOf(FollowSource.AI, FollowSource.APIHZ, FollowSource.TIANAPI), usable("元婴"))
        assertEquals(listOf(FollowSource.TIANAPI), usable("元婴", off = setOf("apihz"), ai = false))
        assertEquals("接口盒子还要 ID", listOf(FollowSource.AI), usable("元婴", k = mapOf(FollowSource.APIHZ to DictKey(key = "abc"))))
        assertFalse("密钥不进日志", "abc" in keys.toString())
    }
}
