package com.xycs.lingyuereader.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 共用的模型下载器（本机的假服务器）：断点续传、服务器不认 Range、校验不对、空间不够、取消、同时下两次、已经装好。 */
class ModelDownloaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Failure(message: String) : Exception(message)

    private lateinit var server: HttpServer
    private val data = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val ranges = Collections.synchronizedList(mutableListOf<String?>())
    private val requests = AtomicInteger()
    private val stalled = CountDownLatch(1)

    @Before
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/file") { ex ->
                requests.incrementAndGet()
                val range = ex.requestHeaders.getFirst("Range")
                ranges += range
                val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                val body = data.copyOfRange(from, data.size)
                ex.sendResponseHeaders(if (range != null) 206 else 200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            // 不认 Range 的服务器：总是从头给整份。
            createContext("/whole") { ex ->
                requests.incrementAndGet()
                ranges += ex.requestHeaders.getFirst("Range")
                ex.sendResponseHeaders(200, data.size.toLong())
                ex.responseBody.use { it.write(data) }
            }
            // 给一点就卡住的服务器。
            createContext("/stall") { ex ->
                requests.incrementAndGet()
                ex.sendResponseHeaders(200, data.size.toLong())
                ex.responseBody.write(data, 0, 1000)
                ex.responseBody.flush()
                stalled.await(30, TimeUnit.SECONDS)
                runCatching { ex.close() }
            }
            start()
        }
    }

    @After
    fun stopServer() {
        stalled.countDown()
        server.stop(0)
    }

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}/$path"

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val root by lazy { tmp.newFolder("models") }
    private val part by lazy { File(root, "m.bin.part") }
    private val target by lazy { File(root, "m.bin") }

    private fun download(path: String = "file", sha256: String = sha(data), space: Long = Long.MAX_VALUE) = ModelDownload(url(path), data.size.toLong(), sha256, part, spaceNeeded = space, host = "测试服务器")

    private fun downloader(free: Long = 0) = ModelDownloader(fail = ::Failure, freeSpace = { free })

    /** 装 = 改名成正式文件，和本机模型一样。 */
    private val renameIntoPlace: suspend (File) -> Unit = { check(it.renameTo(target)) }

    private suspend fun ModelDownloader.run(d: ModelDownload, install: suspend (File) -> Unit = renameIntoPlace) =
        download(d, installed = { target.isFile }, onProgress = { _, _, _ -> }, install = install)

    @Test
    fun resumesFromThePartFileAndRenamesIntoPlace() = runBlocking {
        part.writeBytes(data.copyOfRange(0, 1000))
        val phases = mutableListOf<ModelPhase>()
        downloader().download(download(), installed = { target.isFile }, onProgress = { p, _, _ -> phases += p }, install = renameIntoPlace)
        assertEquals(listOf<String?>("bytes=1000-"), ranges)
        assertArrayEquals(data, target.readBytes())
        assertFalse("装好删掉 .part", part.exists())
        assertTrue(ModelPhase.DOWNLOAD in phases && ModelPhase.VERIFY in phases)
    }

    @Test
    fun aServerThatIgnoresRangeIsWrittenFromTheStart() = runBlocking {
        part.writeBytes(ByteArray(1000) { 7 })
        downloader().run(download("whole"))
        assertEquals(listOf<String?>("bytes=1000-"), ranges)
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun aPartLongerThanTheFileIsThrownAway() = runBlocking {
        part.writeBytes(ByteArray(data.size + 10))
        downloader().run(download())
        assertEquals("从头下，不带 Range", listOf<String?>(null), ranges)
        assertArrayEquals(data, target.readBytes())
    }

    /** 第一个地址断在半路：换下一个，下了的部分接着用。 */
    @Test
    fun theNextAddressCarriesOnFromWhatWasDownloaded() = runBlocking {
        server.createContext("/cut") { ex ->
            ex.sendResponseHeaders(200, data.size.toLong())
            ex.responseBody.write(data, 0, 5000)
            ex.responseBody.flush()
            ex.close()
        }
        val d = ModelDownload(url("cut"), data.size.toLong(), sha(data), part, spaceNeeded = 0, host = "测试服务器", mirrors = listOf(url("file")))
        downloader().run(d)
        assertTrue("$ranges", ranges.single()!!.removePrefix("bytes=").removeSuffix("-").toInt() in 1..5000)
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun aBadChecksumDropsThePartAndInstallsNothing() = runBlocking {
        var installs = 0
        val error = runCatching { downloader().run(download(sha256 = "0".repeat(64))) { installs++ } }.exceptionOrNull()
        assertTrue(error is Failure && "校验" in error.message!!)
        assertEquals(0, installs)
        assertFalse(part.exists())
        assertFalse(target.exists())
    }

    @Test
    fun notEnoughSpaceFailsBeforeAnyRequest() = runBlocking {
        val error = runCatching { downloader(free = 1000).run(download(space = 5_000_000)) }.exceptionOrNull()
        assertTrue(error is Failure && "空间不够" in error.message!! && "5 MB" in error.message!!)
        assertEquals(0, requests.get())
        assertFalse(part.exists())
    }

    @Test
    fun aFailedInstallKeepsTheVerifiedPartForNextTime() = runBlocking {
        val error = runCatching { downloader().run(download()) { throw Failure("解压失败") } }.exceptionOrNull()
        assertEquals("解压失败", error?.message)
        assertEquals(data.size.toLong(), part.length())
        // 下次不用再联网，核对后直接装。
        downloader().run(download())
        assertEquals(1, requests.get())
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun cancellingAStalledDownloadStopsRightAwayAndKeepsThePart() = runBlocking {
        val job = launch(Dispatchers.IO) { downloader().run(download("stall")) }
        withTimeout(10_000) { while (part.length() < 1000) delay(20) }
        val at = System.nanoTime()
        job.cancelAndJoin()
        // 读超时 60 秒：取消时断开连接，马上就停。下了的部分留着，下次接着下。
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - at) < 5)
        assertEquals(1000L, part.length())
        assertFalse(target.exists())
    }

    @Test
    fun theSameFileDownloadedTwiceAtOnceIsFetchedOnce() = runBlocking {
        val installs = AtomicInteger()
        val d = download()
        val gate = CompletableDeferred<Unit>()
        val both = listOf(
            async(Dispatchers.IO) { gate.await(); downloader().run(d) { installs.incrementAndGet(); renameIntoPlace(it) } },
            async(Dispatchers.IO) { gate.await(); downloader().run(d) { installs.incrementAndGet(); renameIntoPlace(it) } },
        )
        gate.complete(Unit)
        both.awaitAll()
        assertEquals(1, requests.get())
        assertEquals(1, installs.get())
        assertArrayEquals(data, target.readBytes())
    }

    @Test
    fun anInstalledModelIsNotDownloadedAgain() = runBlocking {
        target.writeBytes(data)
        downloader().run(download()) { error("不该再装") }
        assertEquals(0, requests.get())
    }
}
