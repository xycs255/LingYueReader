package com.xycs.lingyuereader.remote.web

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.xycs.lingyuereader.remote.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener

/**
 * 用系统的网页视图做 [WebBrowser]。看不见的那种一次开一个网页，拿到结果就关；要读者动手的一件件来（[ask]），
 * 由界面显示（见 [com.xycs.lingyuereader.ui.WebAsks]）。
 */
class WebViews(private val context: Context, private val main: CoroutineDispatcher) : WebBrowser {
    /** 等着读者办的一件事；[source] 是哪个书源要的。 */
    sealed interface Ask {
        val source: String
        fun cancel()

        class Page(val load: WebLoad, val title: String, override val source: String, internal val done: CompletableDeferred<WebAnswer?>) : Ask {
            fun finish(answer: WebAnswer) { done.complete(answer) }
            override fun cancel() { done.complete(null) }
        }

        class Code(val image: ByteArray, override val source: String, internal val done: CompletableDeferred<String?>) : Ask {
            fun finish(text: String) { done.complete(text) }
            override fun cancel() { done.complete(null) }
        }
    }

    private val _ask = MutableStateFlow<Ask?>(null)
    val ask: StateFlow<Ask?> = _ask.asStateFlow()
    private val turn = Mutex()
    private val slots = Semaphore(AT_ONCE)

    override val agent: String by lazy { runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("Mozilla/5.0 (Linux; Android)") + " LingYueReader" }

    override suspend fun show(page: WebLoad, title: String, source: String): WebAnswer? = CompletableDeferred<WebAnswer?>().let { wait(Ask.Page(page, title, source, it), it) }

    override suspend fun code(image: ByteArray, source: String): String? = CompletableDeferred<String?>().let { wait(Ask.Code(image, source, it), it) }

    private suspend fun <T> wait(ask: Ask, done: CompletableDeferred<T?>): T? = turn.withLock {
        _ask.value = ask
        try { done.await() } finally { _ask.value = null }
    }

    override suspend fun load(page: WebLoad): WebAnswer = slots.withPermit {
        withContext(main) { withTimeoutOrNull(LIMIT_MS) { open(page) } ?: throw RemoteException("网页等太久没有打开") }
    }

    private suspend fun open(page: WebLoad): WebAnswer = coroutineScope {
        val done = CompletableDeferred<WebAnswer>()
        val loaded = CompletableDeferred<Unit>()
        var code = 200
        val view = try { WebView(context) } catch (_: Exception) { throw RemoteException("这台手机没有系统网页组件，打不开网页视图") }
        try {
            view.setUp(page.headers, agent)
            view.settings.blockNetworkImage = true
            // 有的网页按窗口大小决定显示什么：没有放进界面，也给它一个手机的大小。
            view.layout(0, 0, WIDTH, HEIGHT)
            view.webViewClient = object : PagesOnly(page.allowed) {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val url = request.url.toString()
                    if (page.resource?.containsMatchIn(url) == true) done.complete(WebAnswer(url, url, 200, emptyMap()))
                    return null
                }

                override fun jump(url: String): Boolean = (page.jump?.containsMatchIn(url) == true).also { if (it) done.complete(WebAnswer(url, url, 200, emptyMap())) }

                override fun refused(url: String) { done.completeExceptionally(RemoteException("网页跳到了在别的书源里登录着的网站，已经停下")) }

                override fun onPageFinished(view: WebView, url: String) { loaded.complete(Unit) }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) code = response.statusCode
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) done.completeExceptionally(RemoteException("网页打不开：${error.description}"))
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    done.completeExceptionally(RemoteException("网页打不开了，请再试一次"))
                    return true
                }
            }
            view.start(page)
            val reading = launch {
                loaded.await()
                while (true) {
                    // 网页打开以后，内容常常还要再等一下才拼好；没等到就过会儿再看。
                    delay(SETTLE_MS)
                    val at = view.url ?: page.url
                    if (!page.allowed(at)) throw RemoteException("网页跳到了在别的书源里登录着的网站，已经停下")
                    val got = view.eval(page.js.ifEmpty { WHOLE })
                    if (page.resource == null && page.jump == null && (got.isNotBlank() || code !in 200..299)) {
                        done.complete(WebAnswer(at, got, code, emptyMap()))
                        break
                    }
                }
            }
            done.await().also { reading.cancel() }
        } finally {
            view.stopLoading()
            view.destroy()
        }
    }

    companion object {
        private const val AT_ONCE = 3
        private const val LIMIT_MS = 45_000L
        private const val SETTLE_MS = 700L
        private const val WIDTH = 1080
        private const val HEIGHT = 1920
        internal const val WHOLE = "document.documentElement.outerHTML"
    }
}

/** 只在网页之间走：要打开别的应用的链接一律不理；不许去的网站（[allowed]）停下。 */
internal open class PagesOnly(private val allowed: (String) -> Boolean) : WebViewClient() {
    open fun jump(url: String): Boolean = false
    open fun refused(url: String) = Unit

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        if (request.isForMainFrame && jump(url)) return true
        if (request.url.scheme?.lowercase() !in setOf("http", "https")) return true
        return (request.isForMainFrame && !allowed(url)).also { if (it) refused(url) }
    }
}

/** 网页能用的只有网络：手机上的文件、别的应用给的内容都碰不到。 */
@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.setUp(headers: Map<String, String>, agent: String) {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    settings.userAgentString = headers.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value ?: agent
    isSaveEnabled = false
    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_AUTO
}

internal fun WebView.start(page: WebLoad) {
    val headers = page.headers.filterKeys { !it.equals("User-Agent", true) }
    when {
        page.html != null -> loadDataWithBaseURL(page.url, page.html, "text/html", "utf-8", page.url)
        page.post != null -> postUrl(page.url, page.post)
        else -> loadUrl(page.url, headers)
    }
}

/** 在网页里跑一段脚本，拿回结果；没有结果时为空串。 */
internal suspend fun WebView.eval(js: String): String {
    val got = CompletableDeferred<String?>()
    evaluateJavascript(js) { got.complete(it) }
    // 回来的是 JSON：字符串带着引号和转义。
    val raw = got.await()?.takeIf { it != "null" } ?: return ""
    return runCatching { JSONTokener(raw).nextValue() }.getOrNull()?.toString() ?: raw
}

/** 界面上写着眼前是哪个网站用的。 */
internal fun hostOf(url: String): String = Uri.parse(url).host ?: url
