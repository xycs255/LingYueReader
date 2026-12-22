package com.xycs.lingyuereader.ui

import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.web.LoginField
import com.xycs.lingyuereader.remote.web.PagesOnly
import com.xycs.lingyuereader.remote.web.WebAccount
import com.xycs.lingyuereader.remote.web.WebAnswer
import com.xycs.lingyuereader.remote.web.WebLoad
import com.xycs.lingyuereader.remote.web.WebViews
import com.xycs.lingyuereader.remote.web.eval
import com.xycs.lingyuereader.remote.web.setUp
import com.xycs.lingyuereader.remote.web.start
import com.xycs.lingyuereader.ui.glass.GlassDialog
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text

/** 登录一个网页书源：书源自己写了登录页的填它的（[LoginForm]），其余在网站自己的网页上登录。 */
@Composable
fun WebLoginScreen(vm: AppViewModel, catalogId: String) {
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val catalog = catalogs.firstOrNull { it.id == catalogId }
    val form by produceState<List<LoginField>?>(null, catalogId) { value = vm.catalogs.loginForm(catalogId) }
    var onPage by remember { mutableStateOf(false) }
    val fields = form
    when {
        catalog == null -> SubPageScaffold(title = "登录", onBack = { vm.back() }) { EmptyState(LingYueIcons.Folder, "书源已删除", null, Modifier.padding(it)) }
        fields == null -> SubPageScaffold(title = "登录", onBack = { vm.back() }) { LoadingState("正在打开……", Modifier.padding(it)) }
        fields.isEmpty() || onPage -> {
            val start = remember(catalogId) { vm.catalogs.loginPage(catalog) }
            fun leave() {
                vm.catalogs.loginAbandoned()
                if (onPage) onPage = false else vm.back()
            }
            WebPage(vm, WebLoad(start), "登录", null, onLeave = ::leave) { _, _ -> if (vm.catalogs.loggedIn(catalogId)) vm.back() }
        }
        else -> LoginForm(vm, catalog, fields) { onPage = true }
    }
}

/** 书源自己写的登录页：要填哪几项、有哪些按钮都照它的。填的东西交给它的脚本，所以说清楚。 */
@Composable
private fun LoginForm(vm: AppViewModel, catalog: Catalog, fields: List<LoginField>, onPage: () -> Unit) {
    // 填的东西不跟着界面状态一起存：里面有密码。
    val filled = remember(catalog.id) { mutableStateMapOf<String, String>().apply { putAll(WebAccount.infoOf(catalog.account)) } }
    val busy by vm.catalogs.signingIn.collectAsStateWithLifecycle()
    fun go(button: LoginField?) = vm.catalogs.signIn(catalog.id, fields.filter { it.action == null }.associate { it.name to filled[it.name].orEmpty() }, button) { vm.back() }
    SubPageScaffold(
        title = "登录",
        subtitle = catalog.name,
        onBack = { vm.back() },
        actions = { if (busy) Spinner(Modifier.padding(end = 20.dp)) else BarTextAction("登录", onClick = { go(null) }) },
        snackbar = rememberAppMessages(vm),
    ) { padding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp).imePadding()) {
            val inputs = fields.filter { it.action == null }
            if (inputs.isNotEmpty()) GroupedSection(
                // 不超过两行：再长会折起来，这句得一眼看到。
                footer = "填的账号和密码会交给书源作者写的脚本，只给信得过的书源填。只存在这台手机上，不进备份。",
            ) {
                inputs.forEach { f ->
                    row {
                        GroupedTextField(
                            value = filled[f.name].orEmpty(), onValueChange = { filled[f.name] = it }, label = f.name, singleLine = true,
                            visualTransformation = if (f.secret) PasswordVisualTransformation() else VisualTransformation.None,
                            keyboardOptions = KeyboardOptions(keyboardType = if (f.secret) KeyboardType.Password else KeyboardType.Text, autoCorrectEnabled = false),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            val buttons = fields.filter { it.action != null }
            if (buttons.isNotEmpty()) GroupedSection(header = "书源给的按钮") { buttons.forEach { b -> row { ActionRow(b.name, enabled = !busy) { go(b) } } } }
            GroupedSection(footer = "不想把密码交给书源，就在网站自己的网页上登录；有的书源只认上面那种。") { row { NavRow("在网站的网页上登录", onClick = onPage) } }
        }
    }
}

/**
 * 给读者看一个网页：密码、验证码都由读者填给网站，灵阅不读，点“完成”时只要网站留下的状态（书源要网页内容的，给它眼前这一页）。
 * 标题下面一直写着眼前是哪个网站，跳到别处看得出来。
 */
@Composable
private fun WebPage(vm: AppViewModel, page: WebLoad, title: String, note: String?, onLeave: () -> Unit, onDone: suspend (url: String, read: suspend () -> String) -> Unit) {
    var at by remember(page) { mutableStateOf(page.url) }
    var canGoBack by remember(page) { mutableStateOf(false) }
    var view by remember(page) { mutableStateOf<WebView?>(null) }
    val scope = rememberCoroutineScope()
    BackHandler { if (canGoBack) view?.goBack() else onLeave() }
    SubPageScaffold(
        title = title,
        subtitle = if (at.startsWith("http://", true)) "${host(at)} · 没有加密，密码会明文传输" else host(at),
        onBack = onLeave,
        actions = {
            BarTextAction("完成", onClick = {
                // 网页自己的脚本卡住时不陪着等。
                scope.launch { onDone(at) { if (page.allowed(at)) withTimeoutOrNull(5_000) { view?.eval(WebViews.WHOLE) }.orEmpty() else "" } }
            })
        },
        snackbar = rememberAppMessages(vm),
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding().navigationBarsPadding()) {
            if (note != null) FooterText(note, Modifier.padding(PaddingValues(start = 20.dp, end = 20.dp, bottom = 10.dp)))
            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        setUp(page.headers, vm.browser.agent)
                        webViewClient = LoginWebClient(
                            page.allowed,
                            moved = { url, back -> at = url; canGoBack = back },
                            crashed = {
                                vm.showMessage("网页打不开了，请再试一次")
                                onLeave()
                            },
                        )
                        start(page)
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
}

/** 给读者看的网页：地址变了、能不能后退告诉界面。 */
internal class LoginWebClient(allowed: (String) -> Boolean, private val moved: (url: String, canGoBack: Boolean) -> Unit, private val crashed: () -> Unit) : PagesOnly(allowed) {
    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) = moved(url, view.canGoBack())

    /** 网页的进程没了（多半是内存不够）：不接住的话灵阅会一起退出。 */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        crashed()
        return true
    }
}

/** 书源要读者亲自办的事，盖在所有页面上面：看一个网页，或填一张验证码。 */
@Composable
internal fun WebAsks(vm: AppViewModel) {
    val ask by vm.browser.ask.collectAsStateWithLifecycle()
    when (val now = ask) {
        null -> Unit
        is WebViews.Ask.Page -> WebPage(vm, now.load, now.title, "“${now.source}”要你亲自看一眼：登录或验证都由你来做，办好了点右上角“完成”。", onLeave = now::cancel) { url, read -> now.finish(WebAnswer(url, read(), 200, emptyMap())) }
        // 对话框要画在一层 Scaffold 里：这里在所有页面外面，自己垫一层透明的。
        is WebViews.Ask.Code -> Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0)) { CodeDialog(now) }
    }
}

@Composable
private fun CodeDialog(ask: WebViews.Ask.Code) {
    var text by remember(ask) { mutableStateOf("") }
    val image = remember(ask) { runCatching { android.graphics.BitmapFactory.decodeByteArray(ask.image, 0, ask.image.size)?.asImageBitmap() }.getOrNull() }
    GlassDialog(show = true, title = "填验证码", summary = "“${ask.source}”要的。看不清就取消，再来一次会换一张。", onDismissRequest = ask::cancel) {
        Column(Modifier.fillMaxWidth()) {
            if (image != null) Image(image, contentDescription = "验证码", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp, max = 160.dp).padding(bottom = 12.dp))
            else Text("验证码的图没有读出来", color = LocalGroupedColors.current.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(bottom = 12.dp))
            GroupedTextField(value = text, onValueChange = { text = it }, label = "图里的字", singleLine = true, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
            DialogButtons(onDismiss = ask::cancel, onConfirm = { ask.finish(text) }, confirmText = "填好了", confirmEnabled = text.isNotBlank())
        }
    }
}
