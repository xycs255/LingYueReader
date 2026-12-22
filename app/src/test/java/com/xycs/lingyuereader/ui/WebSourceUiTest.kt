package com.xycs.lingyuereader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.webkit.CookieManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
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
import com.xycs.lingyuereader.remote.web.WebAccount
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebLoad
import com.xycs.lingyuereader.remote.web.WebRulesTest
import com.xycs.lingyuereader.data.PageMode
import com.xycs.lingyuereader.testing.ComposeUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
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
import java.io.ByteArrayOutputStream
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
                        "/list" -> ex.requestURI.query.substringAfter("p=").toInt().let { p -> if (p > 2) "" else (1..20).joinToString("") { """<div class="book"><a href="/b?$p-$it">书册 $p-$it</a><span class="by">沈默</span></div>""" } }
                        "/new" -> """<div class="book"><a href="/b?n">旧巷</a><span class="by">顾长风</span></div>"""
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
        val scripted = JSONObject(WebRulesTest.SOURCE).put("bookSourceName", "要解密的书站").put("bookSourceUrl", "https://script.example").put("searchUrl", "@js:java.aesDecode(key)").put("exploreUrl", "")
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", JSONArray().put(good).put(scripted).toString()))

        ui.waitForText("书架还是空的")
        // 首页右上角的书城：还没有书源时带去导入。
        ui.clickDescription("书城")
        ui.waitForText("书城里还没有书")
        ui.click("导入书源")
        // 没看说明之前不能导入。
        ui.waitForText("先看说明，打开上面的开关。")
        shot("import-start")
        ui.click("说明与相关法规")
        ui.waitForText("真实的案子")
        shot("law")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitForGone("真实的案子")
        ui.click("我已看过")
        ui.waitForEnabled("从剪贴板粘贴")
        ui.click("从剪贴板粘贴")
        ui.waitForText("新的 1 个")
        ui.waitForText("用不了的 1 个")
        ui.waitForText("要用解密 · script.example")
        shot("import-found")
        ui.click("添加 1 个")

        ui.waitFor { vm.catalogs.list.value.size == 1 }
        assertEquals("规则另外存着，列表里不带", "", vm.catalogs.list.value.single().rules)
        // 这个书源没有分类；首页的搜索能搜到它的书。
        ui.waitForText("没有启用带分类的书源")
        compose.runOnUiThread { vm.back() }
        ui.clickDescription("搜索")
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

        // 第二章网站不让看：说明原因，可以换源；那家也取不到这一章就不换，书还在。能看了，换过去接着读。
        compose.runOnUiThread { vm.catalogs.save(source("b", "桥头书站")); vm.open(Screen.Reader(book.id, chapterIndex = 1)) }
        ui.waitForText("这一章没取成")
        shot("reading-failed")
        ui.click("换源")
        ui.waitForText("2 个书源有《渡灯》")
        shot("switch")
        ui.click("桥头书站")
        ui.waitForText("没换成：这个书源取不到你读到的这一章", substring = true)
        assertEquals(source, WebClient.catalogOf(vm.shelf.books.value.single().sources.single().uri!!))
        closed = false
        ui.click("桥头书站")
        ui.waitForText("老周在渡口等着")
        ui.waitForGone("这一章没取成")
        assertEquals("b" to 1, vm.shelf.books.value.single().let { WebClient.catalogOf(it.sources.single().uri!!) to it.progress!!.chapterIndex })

        compose.runOnUiThread { vm.open(Screen.Detail(book.id)) }
        ui.waitForText("边看边取 · 共 2 章，取了 2 章")
        shot("detail")
        ui.click("下载整本")
        ui.waitFor { vm.online.books.value.isEmpty() }
        ui.waitForText("从原文件刷新")
        assertEquals(book.id, vm.shelf.books.value.single().id)
        assertTrue(CatalogStore(context).webAgreed)
    }

    /** 首页搜索：同一本合成一条，挑一个书源读；体检说出哪个坏了、坏在哪，停用它，再删掉。 */
    @Test
    fun searchesSeveralSourcesAndFindsTheBrokenOne() {
        first.countDown()
        val ui = ComposeUi(compose)
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        ui.waitForText("书架还是空的")
        compose.runOnUiThread {
            vm.catalogs.save(source("a", "河边书站"))
            vm.catalogs.save(source("b", "桥头书站"))
            vm.catalogs.save(source("c", "旧书站") { getJSONObject("ruleToc").put("chapterList", "class.gone") })
        }
        ui.clickDescription("搜索")
        compose.onNode(hasSetTextAction()).performTextInput("渡灯")
        compose.onNode(hasSetTextAction()).performImeAction()
        ui.waitForText("找到 1 本")
        ui.waitForText("3 个书源", substring = true)
        shot("search")
        ui.clickDescription("搜哪些书源：全部书源")
        ui.waitForText("启用的 3 个")
        shot("search-scope")
        ui.inDialog { click("全部书源") }
        ui.waitForText("找到 1 本")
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
        ui.click("停用它们", scroll = true)
        ui.waitFor { vm.catalogs.list.value.filter { it.skipped }.map { it.id } == listOf("c") }
        ui.click("删除它们", scroll = true)
        ui.inDialog { click("删除") }
        ui.waitFor { vm.catalogs.list.value.map { it.id } == listOf("a", "b") }
    }

    /** 书城：书源自己的分类和书，滚到底接着取，换分类；书源列表里按分组看、单个停用、多选改分组。 */
    @Test
    fun browsesTheBookstoreAndManagesSources() {
        val ui = ComposeUi(compose)
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        ui.waitForText("书架还是空的")
        compose.runOnUiThread {
            vm.catalogs.save(source("a", "河边书站") { put("exploreUrl", "小说::\n公版::/list?p={{page}}\n新到::/new\n完本::/none") })
            vm.catalogs.save(source("b", "桥头书站") { put("exploreUrl", "散文::/new") })
            vm.catalogs.group(setOf("b"), "散文集", true)
        }
        ui.clickDescription("书城")
        ui.waitForText("书册 1-1")
        shot("store")
        compose.onNode(hasScrollToIndexAction() and hasAnyDescendant(hasText("书册 1-1"))).performScrollToIndex(19)
        ui.waitFor { vm.catalogs.bookstore.state.value!!.books.size == 40 }
        ui.click("新到")
        ui.waitForText("旧巷")
        ui.clickDescription("换书源，现在是河边书站")
        ui.inDialog { click("散文集") }
        ui.inDialog { waitForGone("河边书站") }
        shot("store-sources")
        ui.inDialog { click("桥头书站") }
        ui.clickDescription("换书源，现在是桥头书站")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        ui.waitFor { vm.catalogs.bookstore.state.value!!.books.map { it.title } == listOf("旧巷") }

        compose.runOnUiThread { vm.back(); vm.open(Screen.Catalogs) }
        ui.clickDescription("启用桥头书站")
        ui.waitFor { vm.catalogs.list.value.single { it.skipped }.id == "b" }
        shot("sources")
        ui.click("已停用")
        ui.waitForGone("河边书站")
        ui.click("全部 2")
        compose.onNodeWithText("河边书站").performTouchInput { longClick() }
        ui.waitForText("已选 1 个")
        ui.click("全选")
        shot("sources-select")
        ui.click("启用")
        ui.waitFor { vm.catalogs.list.value.none { it.skipped } }
        assertEquals(2, JSONArray(runBlocking { vm.catalogs.export(setOf("a", "b")) }).length())
    }

    /** 书源自带的登录页：说清楚填的给谁；密码不对说原因，对了记住。书源要的验证码盖在眼前的页面上，读者自己填。 */
    @Test
    fun fillsInTheSourcesLoginFormAndACaptcha() {
        val ui = ComposeUi(compose)
        val vm = ViewModelProvider(compose.activity)[AppViewModel::class.java]
        ui.waitForText("书架还是空的")
        compose.runOnUiThread {
            vm.catalogs.save(source("a", "河边书站") {
                put("loginUi", """[{"name":"账号","type":"text"},{"name":"密码","type":"password"},{"name":"注册","type":"button","action":"/reg"}]""")
                put("loginUrl", "function login() { if (result['密码'] != '灯') throw '密码不对'; source.putLoginHeader('{\"X-Token\":\"1\"}') }")
            })
            vm.open(Screen.CatalogLogin("a"))
        }
        ui.waitForText("会交给书源作者写的脚本")
        compose.onNode(hasSetTextAction() and hasText("账号")).performTextInput("林月")
        compose.onNode(hasSetTextAction() and hasText("密码")).performTextInput("船")
        compose.onAllNodesWithText("登录").onLast().performClick()
        ui.waitForText("密码不对")
        shot("login-form")
        compose.onNode(hasSetTextAction() and hasText("密码")).performTextInput("灯")
        compose.runOnUiThread { vm.catalogs.signIn("a", mapOf("账号" to "林月", "密码" to "灯"), null) { vm.back() } }
        ui.waitForText("登录好了")
        val saved = vm.catalogs.list.value.single()
        assertEquals("127.0.0.1", saved.loginSite)
        assertEquals("林月", WebAccount.infoOf(CatalogStore(context).load().single().account)["账号"])
        compose.runOnUiThread { vm.catalogs.logout("a") }
        assertEquals("", CatalogStore(context).load().single().account)

        val image = ByteArrayOutputStream().also { Bitmap.createBitmap(120, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFDDCCAA.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val typed = CoroutineScope(Dispatchers.Default).async { vm.browser.code(image, "河边书站") }
        ui.waitForText("填验证码")
        ui.inDialog { compose.onNode(hasSetTextAction()).performTextInput("a7k2") }
        shot("captcha")
        ui.inDialog { click("填好了") }
        assertEquals("a7k2", runBlocking { typed.await() })
        val page = CoroutineScope(Dispatchers.Default).async { vm.browser.show(WebLoad("https://books.example/check"), "去网站上验证", "河边书站") }
        ui.waitForText("要你亲自看一眼")
        ui.waitForText("books.example")
        shot("verify")
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(null, runBlocking { page.await() })
        ui.waitForGone("要你亲自看一眼")
    }

    private fun source(id: String, name: String, change: JSONObject.() -> Unit = {}): Catalog {
        val site = "http://127.0.0.1:${server.address.port}"
        return Catalog(id, CatalogKind.WEB, name, site, rules = JSONObject(WebRulesTest.SOURCE).put("bookSourceUrl", site).put("exploreUrl", "").apply(change).toString())
    }
}
