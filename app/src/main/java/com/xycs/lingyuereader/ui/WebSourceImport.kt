package com.xycs.lingyuereader.ui

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.QrCode
import com.xycs.lingyuereader.SourceImport
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.ui.glass.GlassSheet
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 一份书源文件最多多大（字节）。 */
private const val MAX_FILE = 32 * 1024 * 1024

/** 输入框里最多放多少字：够写好几个链接。 */
private const val MAX_TYPED = 20_000

/**
 * 导入“阅读”格式的书源：贴链接或内容、选文件、扫二维码；用过的链接记着，点一下就更新。
 * 认出来的列在下面，标着新的、有更新、已有；用不了的说明原因。灵阅不附带、不推荐书源，这里没有任何书源地址。
 */
@Composable
fun SourceImportScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val model = vm.catalogs.importing
    val import by model.state.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val links by model.links.collectAsStateWithLifecycle()
    val offered by model.offered.collectAsStateWithLifecycle()
    val agreed by vm.catalogs.webAgreed.collectAsStateWithLifecycle()
    var law by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    val back = { model.clear(); vm.back(); Unit }
    BackHandler(onBack = back)
    LaunchedEffect(offered) {
        offered?.let {
            text = it
            model.clear()
            model.offer(null)
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.read { withContext(Dispatchers.IO) { String(readUri(context, uri), Charsets.UTF_8) } }
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) model.read { withContext(Dispatchers.IO) { QrCode.read(readUri(context, uri)) } ?: throw RemoteException("图里没有认出二维码，拍正一点、近一点再试") }
    }
    var shot by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val path = shot
        if (taken && path != null) model.read {
            withContext(Dispatchers.IO) { File(path).let { f -> try { QrCode.read(f.readBytes()) } finally { f.delete() } } } ?: throw RemoteException("没有认出二维码，拍正一点、近一点再试")
        }
    }
    fun read(given: String) = model.read { given.ifBlank { throw RemoteException("先贴上书源的链接或内容") } }

    SubPageScaffold(
        title = "导入书源",
        onBack = back,
        // 认出来以后只看结果；要换一份从这里回去。
        actions = { if (import != null) BarTextAction("换一份", onClick = model::clear) },
        snackbar = rememberAppMessages(vm),
        bottomBar = import?.takeIf { it.usable.isNotEmpty() }?.let { now ->
            {
                val whole = now.picked.size == now.usable.size
                OutlineButton(if (whole) "全不选" else "全选", { model.pickAll(!whole) }, Modifier.weight(1f))
                PrimaryButton("添加 ${now.picked.size} 个", { model.confirm { vm.back() } }, Modifier.weight(1f), enabled = now.picked.isNotEmpty() && agreed && !busy)
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().imePadding().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            // 头一回先看说明；看过以后这一段收到最下面，不再挡在前面。
            if (!agreed) item(key = "law") {
                GroupedSection(
                    header = "使用前",
                    footer = "灵阅不附带、不推荐任何书源。书源指向哪个网站、有没有权利读那里的书，由添加它的人负责。",
                ) {
                    row { NavRow("说明与相关法规", subtitle = "哪些能用，哪些违法") { law = true } }
                    row { ToggleRow("我已看过", false, subtitle = "只用来读公版、免费授权，或我自己有权读的内容") { vm.catalogs.agreeWeb(it) } }
                }
            }
            if (import == null) item(key = "from") {
                Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GroupedTextField(
                        // 整份内容可能有几兆，不往输入框里放：从剪贴板直接读。
                        text, { text = it.take(MAX_TYPED) }, label = "书源的链接", useLabelAsPlaceholder = true, enabled = agreed, maxLines = 4,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions(onGo = { read(text) }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (text.isNotBlank()) PrimaryButton(if (busy) "正在取" else "取书源", { read(text) }, enabled = agreed && !busy)
                }
            }
            if (import == null) item(key = "ways") {
                GroupedSection(footer = if (agreed) "认“阅读”3.0 格式。剪贴板里是链接、“一键导入”的链接，还是整份内容，都认得出来。" else "先看说明，打开上面的开关。") {
                    row {
                        ActionRow("从剪贴板粘贴", enabled = agreed && !busy) {
                            val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                            val given = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            model.read { given.ifBlank { throw RemoteException("剪贴板是空的") } }
                        }
                    }
                    row { ActionRow("选择文件", enabled = agreed && !busy) { file.launch(arrayOf("*/*")) } }
                    row {
                        ActionRow("拍二维码", enabled = agreed && !busy) {
                            val at = File(context.cacheDir, "scan/qr.jpg").apply { parentFile?.mkdirs() }
                            shot = at.path
                            runCatching { camera.launch(FileProvider.getUriForFile(context, context.packageName + ".files", at)) }.onFailure { vm.showMessage("打不开相机，可以从相册选") }
                        }
                    }
                    row { ActionRow("从相册选二维码", enabled = agreed && !busy) { photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } }
                }
            }
            if (busy) item(key = "busy") { Row(Modifier.fillMaxWidth().padding(20.dp), horizontalArrangement = Arrangement.Center) { Spinner() } }
            val now = import
            if (now == null) {
                if (links.isNotEmpty()) item(key = "links") {
                    GroupedSection(header = "用过的链接", footer = "点一下重新取一遍，有更新的会勾上。长按不再记着它。") {
                        links.forEach { l -> row { NavRow(host(l), subtitle = l, subtitleMaxLines = 1, enabled = agreed && !busy, onLongClick = { model.forget(l) }) { read(l) } } }
                    }
                }
                if (agreed) item(key = "lawEnd") { GroupedSection { row { NavRow("说明与相关法规", subtitle = "哪些能用，哪些违法") { law = true } } } }
            } else {
                val usable = now.usable
                val not = now.items.indices.filter { now.items[it].found.problem != null }
                item(key = "found") {
                    val by = usable.groupingBy { now.items[it].state }.eachCount()
                    SectionHeader(if (usable.isEmpty()) "没有能用的" else SourceImport.State.entries.filter { it in by }.joinToString(" · ") { "${it.label} ${by[it]} 个" })
                }
                items(usable, key = { "u:$it" }) { i ->
                    val item = now.items[i]
                    SourceCard { CheckRow(item.found.name, i in now.picked, subtitle = "${item.state.label} · ${host(item.found.url)}") { model.pick(i) } }
                }
                if (not.isNotEmpty()) item(key = "not") { SectionHeader("用不了的 ${not.size} 个", Modifier.padding(top = 16.dp)) }
                items(not, key = { "n:$it" }) { i -> now.items[i].found.let { f -> SourceCard { InfoRow(f.name, subtitle = "${f.problem} · ${host(f.url)}") } } }
            }
        }
        GlassSheet(show = law, title = "说明与相关法规", onDismissRequest = { law = false }) { WebSourceLaw() }
    }
}

private fun readUri(context: Context, uri: Uri): ByteArray = context.contentResolver.openInputStream(uri)?.use { input ->
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(16 * 1024)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        out.write(buffer, 0, n)
        if (out.size() > MAX_FILE) throw RemoteException("文件太大：最多 ${MAX_FILE / 1024 / 1024} MB")
    }
    out.toByteArray()
} ?: throw RemoteException("打不开这个文件")

/** 一个书源一张小卡片：一份文件里可能有上千个，用不了整组一张的 [GroupedSection]。 */
@Composable
internal fun SourceCard(content: @Composable () -> Unit) {
    val c = LocalGroupedColors.current
    Box(Modifier.padding(horizontal = 20.dp, vertical = 3.dp).clip(RoundedCornerShape(Radius.Medium)).background(c.cell)) { content() }
}

internal fun host(url: String) = url.removePrefix("https://").removePrefix("http://").substringBefore('/')

/** 应用里的法规说明；全文和出处在 docs/book-source-law.md，两处要一起改。 */
@Composable
private fun WebSourceLaw() {
    val c = LocalGroupedColors.current
    Column(
        Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LAW.forEach { (title, body) ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.SemiBold)
                Text(body, color = c.secondary, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
            }
        }
    }
}

private val LAW = listOf(
    "书源是什么" to "书源是一段规则，写着某个网站怎么搜索、目录和正文在网页的哪里。灵阅按它去读那个网站，不提供、不存放、不推荐任何书。首页的搜索和书城里的内容，都来自你自己导入的书源；搜得到、列得出，不等于有权读。",
    "可以读" to "作者去世满五十年、已进入公有领域的作品；作者或网站明确允许免费转载、下载的作品；你自己写的、自己网站上的作品。",
    "不要用来读" to "盗版站上的书，以及你没有付费的章节。要登录的网站只用你自己的账号，不要借用、共用别人的；网站的用户协议不许用程序读的，就不要用。验证码由你自己填，灵阅不识别；遇到付费和加密会停下，不绕过去。书源自己写了登录页的，你填的账号会交给它的脚本，只给信得过的书源填。",
    "著作权法" to "作品放到网上给公众看，是作者的“信息网络传播权”（第十条）。为个人学习、研究或欣赏可以使用已经发表的作品，但不得影响作品的正常使用，也不得不合理地损害著作权人的合法权益（第二十四条）。未经许可不得避开或破坏保护作品的技术措施（第四十九条）。故意侵权、情节严重的，可判一倍以上五倍以下的赔偿；算不清损失的，五百元以上五百万元以下（第五十四条）。",
    "刑法" to "以营利为目的，未经许可复制发行、通过网络向公众传播他人作品，数额较大或情节严重的，构成侵犯著作权罪，最高可判十年（第二百一十七条）。",
    "真实的案子" to "2026 年 1 月，上海一起案件里，一款阅读软件的两名开发者被判两年和一年九个月有期徒刑。检察机关认定的不只是写软件，还有搜集、整理、发布和推荐指向盗版内容的书源，并靠打赏、广告和引流获利。",
    "所以" to "不要分享、出售或推荐指向盗版内容的书源，不要把下载的书再传出去。灵阅不能替你判断某个网站有没有授权，拿不准就不要用。以上是一般说明，不是法律意见。",
)
