package com.xycs.lingyuereader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sun.net.httpserver.HttpServer
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.web.WebRulesTest
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.testing.ComposeUi
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 导入“阅读”书源：先看说明，粘贴，挑一个添加；进去搜书，不下载直接读，读到没取成的一章重试，再下载整本。 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WebSourceUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer
    /** 第一章先扣着；第二章先不让看。 */
    private val first = CountDownLatch(1)
    @Volatile private var closed = true

    private val seed = object : ExternalResource() {
        override fun before() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                executor = Executors.newCachedThreadPool()
                createContext("/") { ex ->
                    val body = when (ex.requestURI.path) {
                        "/search" -> """<div class="book"><a href="/b">渡灯</a><span class="by">林月</span><p class="intro">一条河，一盏灯，两代摆渡人。</p></div>"""
                        "/b" -> """<a id="toc" href="/toc">目录</a>"""
                        "/toc" -> """<ul class="chapters"><li><a href="/c/1">第一章 河灯</a></li><li><a href="/c/2">第二章 夜雨</a></li></ul>"""
                        "/c/1" -> """<div id="body"><p>沈默提着灯，沿着河走。</p></div>""".also { first.await(30, TimeUnit.SECONDS) }
                        "/c/2" -> """<div id="body"><p>老周在渡口等着，雨下了一夜。</p></div>"""
                        else -> ""
                    }
                    val bytes = body.toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                    val code = if (closed && ex.requestURI.path == "/c/2") 403 else if (bytes.isEmpty()) 404 else 200
                    ex.sendResponseHeaders(code, if (code != 200) -1 else bytes.size.toLong())
                    ex.responseBody.use { if (code == 200) it.write(bytes) }
                }
                start()
            }
            File(context.filesDir, "books").deleteRecursively()
            context.getSharedPreferences(CatalogStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        }

        override fun after() {
            first.countDown()
            server.stop(0)
            (server.executor as ExecutorService).shutdownNow()
        }
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private fun shot(name: String) {
        val file = File("build/web-source/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { compose.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun importsASourceThenReadsABookWithoutDownloading() {
        val ui = ComposeUi(compose)
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val site = "http://127.0.0.1:${server.address.port}"
        val good = JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", site).put("exploreUrl", "")
        val scripted = JSONObject(WebRulesTest.SOURCE).put("bookSourceName", "要网页视图的书站").put("bookSourceUrl", "https://script.example").put("searchUrl", "@js:java.webView(key)").put("exploreUrl", "")
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", JSONArray().put(good).put(scripted).toString()))

        ui.waitForText("书架还是空的")
        compose.runOnUiThread { vm.open(Screen.CatalogEdit(null)) }
        ui.click("阅读书源")
        // 没看说明之前不能导入。
        ui.waitForText("先看说明，打开上面的开关")
        shot("import-start")
        ui.click("说明与相关法规")
        ui.waitForText("真实的案子")
        shot("law")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForGone("真实的案子")
        ui.click("我已看过")
        ui.waitForEnabled("从剪贴板粘贴")
        ui.click("从剪贴板粘贴")
        ui.waitForText("能用的 1 个，已选 1 个")
        ui.waitForText("要打开网页视图或填验证码 · script.example")
        shot("import-found")
        ui.click("添加")

        ui.waitFor { vm.catalogs.list.value.size == 1 }
        compose.runOnUiThread { vm.open(Screen.CatalogBrowse(vm.catalogs.list.value.single().id)) }
        ui.waitForText("这个书源没有分类，在上面搜。")
        compose.onNode(hasSetTextAction()).performTextInput("渡灯")
        compose.onNode(hasSetTextAction()).performImeAction()
        ui.waitForText("林月")
        ui.click("林月")
        ui.waitForText("下载整本")
        shot("book")

        // 不下载，直接读：取了目录就打开，第一章还在路上时说一声，来了就换上。
        ui.inDialog { click("开始读") }
        ui.waitForText("正在取这一章")
        val book = vm.shelf.books.value.single()
        assertEquals("渡灯" to 2, book.title to book.chapterCount)
        shot("reading-wait")
        first.countDown()
        ui.waitForText("沈默提着灯")
        ui.waitForGone("正在取这一章")
        shot("reading")

        // 翻页模式也一样：换成翻页，后面那章没来时照样能读这一章。
        compose.runOnUiThread { vm.settings.update { it.copy(pageMode = PageMode.SLIDE) } }
        ui.waitForText("沈默提着灯")

        // 在网站自己的网页上登录；没登录上就点“完成”不算数，登录上了记住是哪家，能退出。
        val source = vm.catalogs.list.value.single().id
        compose.runOnUiThread { vm.open(Screen.CatalogEdit(source)) }
        ui.click("登录网站", scroll = true)
        ui.waitForText("没有加密，密码会明文传输", substring = true)
        ui.click("完成")
        ui.waitFor { vm.stack.value.last() is Screen.CatalogLogin && vm.catalogs.list.value.single().loginSite.isEmpty() }
        compose.runOnUiThread { CookieManager.getInstance().setCookie(site, "sid=1") }
        ui.click("完成")
        ui.waitForText("已登录")
        shot("login")
        assertEquals("127.0.0.1", vm.catalogs.list.value.single().loginSite)
        ui.click("保存")
        assertEquals("改名字不丢登录", "127.0.0.1", vm.catalogs.list.value.single().loginSite)
        compose.runOnUiThread { vm.open(Screen.CatalogEdit(source)) }
        ui.click("退出登录", scroll = true)
        ui.waitForText("登录网站")
        assertTrue(CookieManager.getInstance().getCookie(site).isNullOrEmpty())

        // 第二章网站不让看：说明原因；能看了，重试就来。
        compose.runOnUiThread { vm.open(Screen.Reader(book.id, chapterIndex = 1)) }
        ui.waitForText("这一章没取成")
        ui.waitForText("不绕过")
        shot("reading-failed")
        closed = false
        ui.click("重试")
        ui.waitForText("老周在渡口等着")
        ui.waitForGone("这一章没取成")

        compose.runOnUiThread { vm.open(Screen.Detail(book.id)) }
        ui.waitForText("边看边取 · 共 2 章，取了 2 章")
        shot("detail")
        ui.click("下载整本")
        ui.waitFor { vm.online.books.value.isEmpty() }
        ui.waitForText("从原文件刷新")
        assertEquals(book.id, vm.shelf.books.value.single().id)
        assertTrue(CatalogStore(context).webAgreed)
    }

    /** 几个书源一起搜：同一本合成一条，挑一个书源读；体检说出哪个坏了、坏在哪，不参加一起搜，再一起删掉。 */
    @Test
    fun searchesSeveralSourcesAndFindsTheBrokenOne() {
        first.countDown()
        val ui = ComposeUi(compose)
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        val site = "http://127.0.0.1:${server.address.port}"
        fun source(id: String, name: String, change: JSONObject.() -> Unit = {}) =
            Catalog(id, CatalogKind.WEB, name, site, rules = JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", site).put("exploreUrl", "").apply(change).toString())
        ui.waitForText("书架还是空的")
        compose.runOnUiThread {
            vm.catalogs.save(source("a", "河边书站"))
            vm.catalogs.save(source("b", "桥头书站"))
            vm.catalogs.save(source("c", "旧书站") { getJSONObject("ruleToc").put("chapterList", "class.gone") })
            vm.open(Screen.Catalogs)
        }
        ui.waitForText("书源体检")
        shot("sources")
        ui.click("一起搜")
        ui.waitForText("在 3 个书源里一起搜")
        compose.onNode(hasSetTextAction()).performTextInput("渡灯")
        compose.onNode(hasSetTextAction()).performImeAction()
        ui.waitForText("搜完了 3 个书源，找到 1 本")
        ui.waitForText("等 3 个书源", substring = true)
        shot("search")
        ui.click("林月")
        ui.waitForText("3 个书源有这本，用哪个：")
        ui.inDialog { click("桥头书站") }
        shot("search-book")
        ui.inDialog { click("开始读") }
        ui.waitForText("沈默提着灯")
        assertTrue(vm.shelf.books.value.single().sources.single().uri!!.startsWith("webbook://b/"))

        closed = false
        compose.runOnUiThread { vm.back(); vm.open(Screen.SourceCheck) }
        ui.click("全部检查")
        ui.waitForText("读不了的 1 个")
        ui.waitForText("能读的 2 个，读不了的 1 个")
        shot("check")
        ui.click("旧书站")
        ui.waitForText("✗ 目录")
        shot("check-one")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForGone("✗ 目录")
        ui.click("一起搜时不搜它们", scroll = true)
        ui.waitFor { vm.catalogs.searchable(vm.catalogs.list.value).filter { it.skipped }.map { it.id } == listOf("c") }
        ui.click("删除它们", scroll = true)
        ui.inDialog { click("删除") }
        ui.waitFor { vm.catalogs.list.value.map { it.id } == listOf("a", "b") }
    }
}
