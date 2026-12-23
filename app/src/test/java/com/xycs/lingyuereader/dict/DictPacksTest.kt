package com.xycs.lingyuereader.dict

import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.data.ModelDownloader
import com.xycs.lingyuereader.testing.PackFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** 下载的中文词典：装、查、换新版、删，和仓库里真的那两个数据包。 */
class DictPacksTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val root by lazy { File(tmp.root, "dict-packs") }

    private fun zip(lines: List<String>): ByteArray {
        val f = tmp.newFile()
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("note.txt")); z.write("出处".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("body.txt")); z.write(lines.joinToString("") { it + "\n" }.toByteArray()); z.closeEntry()
        }
        return f.readBytes()
    }

    private fun pack(data: ByteArray, version: String = "1") = DictPacks.WIKTIONARY.copy(
        bytes = data.size.toLong(), version = version, unpacked = 1000,
        sha256 = ModelDownloader.sha256(tmp.newFile().apply { writeBytes(data) }),
    )

    /** App 里写的大小、校验值和仓库里的文件对得上，装得好、查得到（发出去的 App 就按这两行去下）。 */
    @Test
    fun thePacksInTheRepositoryAreTheOnesTheAppAsksFor() = runBlocking {
        val files = DictPackFiles(root)
        DictPacks.ALL.forEach { p ->
            val f = File("../dict-packs/${p.fileName}")
            assertEquals(p.fileName, p.bytes, f.length())
            assertTrue("有的下载源不给 20 MB 以上的", f.length() < 20_000_000)
            assertEquals(p, f.inputStream().use { files.import(it) })
            assertEquals(p.version, files.version(p.id))
            assertTrue("占的地方不比写的多", files.size(p.id) <= p.unpacked)
        }
        assertTrue("《使用說明》完整带着", "使用說明" in files.note("moe")!! && "版本編號：2015_20260929" in files.note("moe")!!)
        val moe = files.open("moe")!!.lookup("颔首").map { ZhEntries.parse("moe", it) }.single()
        assertEquals("頷首", moe.head)
        assertEquals("點頭以示准許。", moe.senses.single().text)
        assertTrue(files.open("moe")!!.contains("躊躇") && files.open("moe")!!.contains("踌躇"))
        val wikt = files.open("wikt")!!.lookup("踌躇").map { ZhEntries.parse("wikt", it) }.single()
        assertEquals("徘徊", wikt.senses.first().text)
        // 大陆写“着”、台湾写“著”的查得到；维基的指路模板没有漏进来，同形古字不冒充常用字。
        assertTrue(listOf("着急", "着落", "着凉").all { files.open("moe")!!.contains(it) })
        listOf("双", "听", "国", "运").forEach { assertTrue(it, !files.open("wikt")!!.contains(it)) }
        assertEquals("cái", ZhEntries.parse("wikt", files.open("wikt")!!.lookup("才").single()).reading)
        assertTrue(java.util.zip.ZipFile(File("../dict-packs/${DictPacks.WIKTIONARY.fileName}")).use { z -> z.getInputStream(z.getEntry("body.txt")).bufferedReader().readText() }.let { t -> "NOTITLE" !in t && "{{" !in t })
        // 每一行索引都指得到自己那条：抽着看一遍排序对不对。
        listOf("行", "上头", "斥候", "一", "龜", "龟").forEach { w -> assertTrue(w, files.open("moe")!!.contains(w) || files.open("wikt")!!.contains(w)) }
        assertTrue(DictPacks.ALL.all { p -> DictPacks.urls(p).size == 4 && DictPacks.urls(p).all { it.startsWith("https://") && it.endsWith(p.fileName) } })
    }

    @Test
    fun theFirstAddressIsDownSoTheNextOneIsAsked() = runBlocking {
        val data = zip(PackFixture.WIKTIONARY)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                asked += ex.requestURI.path
                when (ex.requestURI.path) {
                    "/down" -> ex.sendResponseHeaders(503, -1)
                    // 公共 Wi-Fi 的登录页：200，但不是要的文件。
                    "/portal" -> "<html>请登录</html>".toByteArray().let { ex.sendResponseHeaders(200, it.size.toLong()); ex.responseBody.write(it) }
                    else -> { ex.sendResponseHeaders(200, data.size.toLong()); ex.responseBody.write(data) }
                }
                ex.close()
            }
            start()
        }
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val p = pack(data)
            val files = DictPackFiles(root, urlsOf = { listOf("$base/down", "$base/portal", "$base/good") }, freeSpace = { 0 }, all = listOf(p))
            files.download(p) { _, _, _ -> }
            assertEquals(listOf("/down", "/portal", "/good"), asked)
            assertEquals("1", files.version("wikt"))
            assertEquals("chóuchú", ZhEntries.parse("wikt", files.open("wikt")!!.lookup("躊躇").single()).reading)
            // 装好了不再下。
            files.download(p) { _, _, _ -> }
            assertEquals(3, asked.size)

            val bad = DictPackFiles(File(tmp.root, "bad"), urlsOf = { listOf("$base/down", "$base/down") }, freeSpace = { 0 }, all = listOf(p))
            val error = runCatching { bad.download(p) { _, _, _ -> } }.exceptionOrNull()
            assertTrue("$error", error is DictPackException && "503" in error.message!!)
            assertNull(bad.version("wikt"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aNewVersionReplacesTheOldOneAndDeletingLeavesNothing() = runBlocking {
        val old = zip(PackFixture.WIKTIONARY)
        val new = zip(listOf("\t渡灯\t\tdù dēng\t名\u001f\u001f河上的灯"))
        val v1 = pack(old, "1")
        val v2 = pack(new, "2")
        DictPackFiles(root, all = listOf(v1)).import(old.inputStream())
        val files = DictPackFiles(root, all = listOf(v2))
        assertEquals("1", files.version("wikt"))
        assertNotNull(files.open("wikt")!!.lookup("踌躇").single())
        files.import(new.inputStream())
        assertEquals("2", files.version("wikt"))
        assertTrue(files.open("wikt")!!.lookup("踌躇").isEmpty())
        assertEquals(1, files.open("wikt")!!.lookup("渡灯").size)

        val wrong = runCatching { files.import("不是词典".byteInputStream()) }.exceptionOrNull()
        assertTrue(wrong is DictPackException)
        assertEquals("选错文件不动已经装好的", "2", files.version("wikt"))

        files.delete("wikt")
        assertNull(files.version("wikt"))
        assertNull(files.open("wikt"))
        assertEquals(emptyList<String>(), root.list()!!.toList())
    }

    /** 换新版换到一半被杀：新的没就位，旧的挪回来还能用。 */
    @Test
    fun beingKilledWhileReplacingKeepsTheOldVersion() {
        PackFixture.install(root, DictPacks.WIKTIONARY, PackFixture.WIKTIONARY, version = "旧")
        assertTrue(File(root, "wikt").renameTo(File(root, "wikt.old")))
        File(root, "wikt.new").mkdirs()
        val files = DictPackFiles(root)
        assertEquals("旧", files.version("wikt"))
        assertEquals(1, files.open("wikt")!!.lookup("灯花").size)
    }

    /** 装到、导入到一半被杀留下的：下次启动清掉，不占着看不见的地方；下了一半的留着接着下。 */
    @Test
    fun leftoversOfAKilledInstallAreClearedOnTheNextStart() {
        PackFixture.install(root, DictPacks.WIKTIONARY, PackFixture.WIKTIONARY)
        File(root, "moe").mkdirs()
        File(root, "moe.new").mkdirs()
        File(root, "pack1.import").writeText("x")
        File(root, DictPacks.MOE.fileName + ".part").writeText("x")
        DictPackFiles(root)
        assertEquals(setOf("wikt", DictPacks.MOE.fileName + ".part"), root.list()!!.toSet())
    }

    /** 下不动时从文件导入、下载又正好下完：两次装的是同一本，不能互相拆台。 */
    @Test
    fun installingTheSamePackTwiceAtOnceLeavesItWhole() = runBlocking {
        val lines = (1..3000).map { "\t词$it\t\t\t名\u001f\u001f释义$it" }
        val data = zip(lines)
        val files = DictPackFiles(root, all = listOf(pack(data)))
        List(4) { async(Dispatchers.IO) { files.import(data.inputStream()) } }.awaitAll()
        assertEquals(3000, files.open("wikt")!!.size)
        assertEquals(1, files.open("wikt")!!.lookup("词3000").size)
        assertEquals(listOf("wikt"), root.list()!!.toList())
    }
}
