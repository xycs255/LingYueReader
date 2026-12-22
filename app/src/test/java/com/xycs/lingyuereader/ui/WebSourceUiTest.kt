package com.xycs.lingyuereader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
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
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.web.WebRulesTest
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

/** 导入“阅读”书源：先看说明，粘贴，挑一个添加；进去搜书，下载整本进书架。 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
class WebSourceUiTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var server: HttpServer

    private val seed = object : ExternalResource() {
        override fun before() {
            server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/") { ex ->
                    val body = when (ex.requestURI.path) {
                        "/search" -> """<div class="book"><a href="/b">渡灯</a><span class="by">林月</span><p class="intro">一条河，一盏灯，两代摆渡人。</p></div>"""
                        "/b" -> """<a id="toc" href="/toc">目录</a>"""
                        "/toc" -> """<ul class="chapters"><li><a href="/c/1">第一章 河灯</a></li><li><a href="/c/2">第二章 夜雨</a></li></ul>"""
                        "/c/1", "/c/2" -> """<div id="body"><p>沈默提着灯，沿着河走。</p></div>"""
                        else -> ""
                    }
                    val bytes = body.toByteArray()
                    ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
                    ex.sendResponseHeaders(if (bytes.isEmpty()) 404 else 200, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                    ex.responseBody.use { it.write(bytes) }
                }
                start()
            }
            File(context.filesDir, "books").deleteRecursively()
            context.getSharedPreferences(CatalogStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
        }

        override fun after() = server.stop(0)
    }
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(seed).around(compose)

    private fun shot(name: String) {
        val file = File("build/web-source/$name.png").apply { parentFile!!.mkdirs() }
        file.outputStream().use { compose.onAllNodes(isRoot()).onLast().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun importsASourceThenDownloadsABookFromIt() {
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
        ui.click("下载整本")
        ui.waitFor { vm.shelf.books.value.size == 1 }
        val book = vm.shelf.books.value.single()
        assertEquals("渡灯", book.title)
        assertEquals(2, book.chapterCount)
        ui.waitForText("已在书架", substring = false)
        assertTrue(CatalogStore(context).webAgreed)
    }
}
