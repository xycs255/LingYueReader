package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 这本书是从网页书源来的（边看边取的，或下载成整本的），可以换源。 */
internal val BookEntry.fromWebSource: Boolean get() = sources.singleOrNull()?.uri?.startsWith("${WebClient.SCHEME}://") == true

/** 换源：列出有同一本书的书源，点一个就换过去，进度和批注留着。书籍详情和阅读页共用。 */
@Composable
internal fun SwitchSourceSheet(
    vm: AppViewModel, entry: BookEntry, show: Boolean,
    /** 阅读页里跟着书页的底色和配色。 */
    background: Color = MiuixTheme.colorScheme.background, colors: @Composable (@Composable () -> Unit) -> Unit = { it() },
    onDismiss: () -> Unit,
) {
    val model = vm.switching
    val state by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(show, entry.id) { if (show) model.find(entry) }
    val close = { model.clear(); onDismiss() }
    GlassSheet(show = show, title = "换源", background = background, onDismissRequest = close) { colors {
        val now = state?.takeIf { it.bookId == entry.id } ?: return@colors
        val c = LocalGroupedColors.current
        val current = entry.sources.singleOrNull()?.uri
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
            item(key = "status") {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 24.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            now.moving != null -> "正在取新目录和你读到的这一章"
                            now.running -> "找了 ${now.done} / ${now.total} 个书源"
                            else -> "${now.shown.size} 个书源有《${entry.title}》"
                        },
                        color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f),
                    )
                    when {
                        now.moving != null -> Spinner()
                        now.running -> PillButton("停止", onClick = model::stop)
                        else -> PillButton("重新找", onClick = { model.find(entry, again = true) })
                    }
                }
            }
            items(now.shown, key = { it.url }) { f ->
                val here = f.url == current
                SourceCard {
                    CheckRow(
                        f.source, here || f.url == now.moving,
                        subtitle = listOfNotNull(if (here) "正在用" else null, f.book.author.takeIf { !f.sameAuthor }?.let { "作者写的是 $it" }, f.book.latest?.let { "最新：$it" }).joinToString(" · ").ifEmpty { f.book.author },
                    ) { if (!here) model.move(entry, f, onDismiss) }
                }
            }
            if (now.hidden > 0 && now.moving == null) item(key = "others") {
                GroupedSection(Modifier.padding(top = 12.dp)) { row { NavRow("另有 ${now.hidden} 个同名、作者不同的") { model.anyAuthor(true) } } }
            }
            if (!now.running && now.shown.isEmpty() && now.hidden == 0) item(key = "none") {
                EmptyState(LingYueIcons.Store, "别的书源里没有找到", if (now.total == 0) "没有启用能搜索的书源。" else "可以再导入几个书源试试。", action = "去看书源" to { close(); vm.open(Screen.Catalogs) })
            }
            item(key = "foot") { FooterText("换过去以后，进度、书签和批注都留着；读过的章节用原来的正文，从正读着的这一章起用新书源的。", Modifier.padding(start = 36.dp, end = 36.dp, top = 12.dp)) }
        }
    } }
}
