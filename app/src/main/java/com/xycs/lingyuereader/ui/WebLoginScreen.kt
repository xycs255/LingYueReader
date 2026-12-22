package com.xycs.lingyuereader.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel

/**
 * 在网站自己的网页上登录：密码、验证码都由读者填给网站，灵阅不读网页里的东西，只在点“完成”后用它留下的登录状态。
 * 标题下面一直写着眼前是哪个网站，跳到别处看得出来。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebLoginScreen(vm: AppViewModel, catalogId: String) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val catalog = catalogs.firstOrNull { it.id == catalogId }
    val start = remember(catalogId) { catalog?.let(vm.catalogs::loginPage).orEmpty() }
    var at by remember { mutableStateOf(start) }
    var canGoBack by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<WebView?>(null) }
    fun leave() {
        vm.catalogs.loginAbandoned()
        vm.back()
    }
    BackHandler { if (canGoBack) view?.goBack() else leave() }
    SubPageScaffold(
        title = "登录",
        subtitle = if (at.startsWith("http://", true)) "${host(at)} · 没有加密，密码会明文传输" else host(at),
        onBack = ::leave,
        actions = { BarTextAction("完成", onClick = { if (vm.catalogs.loggedIn(catalogId)) vm.back() }, enabled = catalog != null) },
        snackbar = rememberAppMessages(vm),
    ) { padding ->
        if (start.isEmpty()) {
            EmptyState(LingYueIcons.Folder, "书源已删除", null, Modifier.padding(padding))
            return@SubPageScaffold
        }
        AndroidView(
            modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding().navigationBarsPadding(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    webViewClient = LoginWebClient(
                        moved = { url, back -> at = url; canGoBack = back },
                        crashed = {
                            vm.showMessage("网页打不开了，请再试一次")
                            leave()
                        },
                    )
                    loadUrl(start)
                    view = this
                }
            },
            onRelease = {
                view = null
                it.stopLoading()
                it.destroy()
            },
        )
    }
}

/** 登录页只在网页之间走：要打开别的应用的链接一律不理。 */
internal class LoginWebClient(private val moved: (url: String, canGoBack: Boolean) -> Unit, private val crashed: () -> Unit) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        request.url.scheme?.lowercase() !in setOf("http", "https")

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = moved(url, view.canGoBack())

    /** 网页的进程没了（多半是内存不够）：不接住的话灵阅会一起退出。 */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        crashed()
        return true
    }
}
