package com.xycs.lingyuereader.ai

import com.xycs.lingyuereader.testing.FakeAiTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URL

/** 重发和超时：吐过字的、断了的、服务商出错的都只发一次（重发会重复收费），只有开头就说不认温度的去掉温度重发。 */
class AiResendTest {
    private val config = AiConfig(enabled = true).withKey("k")
    private val user = listOf(AiMessage("user", "问"))
    private val prose = ProseSampling(temperature = 1.2f)
    private val piece = "data: {\"choices\":[{\"delta\":{\"content\":\"林月推开竹门\"}}]}\n\n"

    /** 照 [reply] 回，记下请求。 */
    private class Scripted(private val code: Int, private val text: String, private val cut: Boolean = false) : AiTransport {
        val requests = mutableListOf<AiRequest>()
        override suspend fun <T> exchange(request: AiRequest, read: suspend (AiResponse) -> T): T {
            requests += request
            return read(object : AiResponse {
                override val code = this@Scripted.code
                override val contentType = "text/event-stream"
                override fun error() = text
                override fun body() = BufferedReader(object : Reader() {
                    private var at = 0
                    override fun read(b: CharArray, off: Int, len: Int): Int {
                        if (at >= text.length) if (cut) throw IOException("对端断开") else return -1
                        val n = minOf(len, text.length - at)
                        text.toCharArray(at, at + n).copyInto(b, off)
                        at += n
                        return n
                    }
                    override fun close() = Unit
                })
            })
        }
    }

    /** 两条路（普通对话、带工具的对话）都失败，各只发了一次；返回流出来的字。 */
    private fun failsOnce(what: String, make: () -> Scripted): List<String> = runBlocking {
        val paths = listOf<suspend (AiClient, (String) -> Unit) -> String>(
            { c, on -> c.stream(config, "", user, prose = prose, onText = on) },
            { c, on -> c.converse(config, "", "问", emptyList(), { "" }, prose = prose, onText = on) },
        )
        paths.map { send ->
            val transport = make()
            val shown = StringBuilder()
            assertTrue(what, runCatching { send(AiClient(transport)) { shown.append(it) } }.exceptionOrNull() is AiException)
            assertEquals("$what：只发一次", 1, transport.requests.size)
            shown.toString()
        }
    }

    @Test
    fun nothingIsResentOnceTextHasArrived() {
        val twice = listOf("林月推开竹门", "林月推开竹门")
        assertEquals(twice, failsOnce("写到一半连接断了") { Scripted(200, piece, cut = true) })
        // 话里说到温度也一样：已经开始回答了。
        assertEquals(twice, failsOnce("写到一半服务商报错") { Scripted(200, piece + "data: {\"error\":{\"message\":\"unsupported temperature\"}}\n\n") })
    }

    @Test
    fun providerErrorsAreLeftToTheReader() {
        for (code in listOf(429, 500, 503)) assertEquals(listOf("", ""), failsOnce("$code") { Scripted(code, """{"error":{"message":"temperature busy"}}""") })
    }

    @Test
    fun timeoutsAreTheSameAsBefore() = runBlocking<Unit> {
        val fake = FakeAiTransport({ "好" })
        val client = AiClient(fake)
        client.stream(config, "", user)
        client.converse(config, "", "问", emptyList(), { "" })
        assertEquals(listOf(90_000, 180_000), fake.requests.map { it.readTimeoutMillis })

        // 真的连接上：连接 15 秒；对话按上面的，向量、语音 60 秒。
        val conns = mutableListOf<Dead>()
        val http = AiClient { url -> Dead(url).also { conns += it } }
        runCatching { http.stream(config, "", user) }
        runCatching { http.embed(config, "bge", listOf("灯")) }
        runCatching { http.speech(SpeechConfig(baseUrl = "https://voice.example/v1", model = "m", voice = "v"), "灯") }
        assertEquals(listOf(15_000 to 90_000, 15_000 to 60_000, 15_000 to 60_000), conns.map { it.connectTimeout to it.readTimeout })
    }

    /** 连上就回 503 的连接，只看超时设了多少。 */
    private class Dead(url: URL) : HttpURLConnection(url) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream() = ByteArrayOutputStream()
        override fun getResponseCode() = 503
        override fun getErrorStream() = ByteArrayInputStream(ByteArray(0))
    }
}
