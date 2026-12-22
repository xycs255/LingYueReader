package com.xycs.lingyuereader.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.remote.RemoteException
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 一份书源文件最多多大（字节）。 */
private const val MAX_FILE = 8 * 1024 * 1024

/**
 * 导入“阅读”格式的网页书源：粘贴或选文件，认出来的列在下面，挑要用的添加；用不了的说明原因。
 * [kindRow] 是最上面的类型分段。灵阅不附带、不推荐书源，所以这里没有任何书源地址，也不能从链接批量订阅。
 */
@Composable
internal fun WebSourceImport(vm: AppViewModel, padding: PaddingValues, kindRow: @Composable () -> Unit) {
    val context = LocalContext.current
    val import by vm.catalogs.webImport.collectAsStateWithLifecycle()
    val agreed by vm.catalogs.webAgreed.collectAsStateWithLifecycle()
    var law by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.catalogs.readWeb {
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_FILE) throw RemoteException("文件太大：书源文件最多 8 MB")
                }
                out.toByteArray()
            } ?: throw RemoteException("打不开这个文件")
            String(bytes, Charsets.UTF_8)
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().overScrollVertical(),
        contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
        overscrollEffect = null,
    ) {
        item { GroupedSection(header = "类型") { row { kindRow() } } }
        item {
            GroupedSection(
                header = "使用前",
                footer = "灵阅不附带、不推荐任何书源。书源指向哪个网站、有没有权利读那里的书，由添加它的人负责。",
            ) {
                row { NavRow("说明与相关法规", subtitle = "哪些能用，哪些违法") { law = true } }
                row {
                    ToggleRow("我已看过", agreed, subtitle = "只用来读公版、免费授权，或我自己有权读的内容") { vm.catalogs.agreeWeb(it) }
                }
            }
        }
        item {
            GroupedSection(
                header = "导入",
                footer = "认“阅读”3.0 格式的 JSON。书源里的脚本关在灵阅里运行，碰不到你的文件和别的应用；要登录的网站，添加后在书源的“编辑”里登录；要网页视图或解密的用不了。",
            ) {
                row {
                    ActionRow("从剪贴板粘贴", enabled = agreed, disabledHint = if (!agreed) "先看说明，打开上面的开关" else null) {
                        val clip = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip
                        val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        vm.catalogs.readWeb { text.ifBlank { throw RemoteException("剪贴板是空的") } }
                    }
                }
                row { ActionRow("选择文件", enabled = agreed) { picker.launch(arrayOf("*/*")) } }
            }
        }
        import?.let { now ->
            val (usable, not) = now.found.indices.partition { now.found[it].problem == null }
            if (usable.isNotEmpty()) item { SectionHeader("能用的 ${usable.size} 个，已选 ${now.picked.size} 个") }
            items(usable.size) { i ->
                val f = now.found[usable[i]]
                SourceCard { CheckRow(f.name, usable[i] in now.picked, subtitle = host(f.url)) { vm.catalogs.pickWeb(usable[i]) } }
            }
            if (not.isNotEmpty()) item { SectionHeader("用不了的 ${not.size} 个") }
            items(not.size) { i ->
                val f = now.found[not[i]]
                SourceCard { InfoRow(f.name, subtitle = "${f.problem} · ${host(f.url)}") }
            }
        }
    }
    GlassSheet(show = law, title = "说明与相关法规", onDismissRequest = { law = false }) { WebSourceLaw() }
}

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
    "书源是什么" to "书源是一段规则，写着某个网站怎么搜索、目录和正文在网页的哪里。灵阅按它去读那个网站，不提供、不存放、不推荐任何书。“一起搜”只搜你自己导入的书源，搜得到不等于有权读。",
    "可以读" to "作者去世满五十年、已进入公有领域的作品；作者或网站明确允许免费转载、下载的作品；你自己写的、自己网站上的作品。",
    "不要用来读" to "盗版站上的书，以及你没有付费的章节。要登录的网站，用你自己的账号在它的网页上登录，不要借用、共用别人的账号；网站的用户协议不许用程序读的，就不要用。遇到付费、验证码和加密，灵阅会停下，不绕过去。",
    "著作权法" to "作品放到网上给公众看，是作者的“信息网络传播权”（第十条）。为个人学习、研究或欣赏可以使用已经发表的作品，但不得影响作品的正常使用，也不得不合理地损害著作权人的合法权益（第二十四条）。未经许可不得避开或破坏保护作品的技术措施（第四十九条）。故意侵权、情节严重的，可判一倍以上五倍以下的赔偿；算不清损失的，五百元以上五百万元以下（第五十四条）。",
    "刑法" to "以营利为目的，未经许可复制发行、通过网络向公众传播他人作品，数额较大或情节严重的，构成侵犯著作权罪，最高可判十年（第二百一十七条）。",
    "真实的案子" to "2026 年 1 月，上海一起案件里，一款阅读软件的两名开发者被判两年和一年九个月有期徒刑。检察机关认定的不只是写软件，还有搜集、整理、发布和推荐指向盗版内容的书源，并靠打赏、广告和引流获利。",
    "所以" to "不要分享、出售或推荐指向盗版内容的书源，不要把下载的书再传出去。灵阅不能替你判断某个网站有没有授权，拿不准就不要用。以上是一般说明，不是法律意见。",
)
