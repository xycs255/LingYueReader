package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.style.TextOverflow
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookFormat
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.web.WebClient
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 书籍详情：左封面右书名作者进度，下面整宽的“继续阅读”，再下面是简介、信息和操作几组。 */
@Composable
fun DetailScreen(vm: AppViewModel, bookId: String) {
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    val entry = shelf.firstOrNull { it.id == bookId }
    val dialogs = remember { BookDialogState() }
    var switching by rememberSaveable { mutableStateOf(false) }
    val catalogs by vm.catalogs.list.collectAsStateWithLifecycle()
    val sourceName = remember(entry?.sources, catalogs) { entry?.sources?.singleOrNull()?.uri?.let { uri -> catalogs.firstOrNull { it.id == WebClient.catalogOf(uri) }?.name } }

    SubPageScaffold(
        title = "书籍详情",
        onBack = { vm.back() },
    ) { padding ->
        val c = LocalGroupedColors.current
        if (entry == null) return@SubPageScaffold
        // 边看边取的书：取过几章、共几章。
        val fetched by remember(entry.id) { vm.online.fetched(entry) }.collectAsStateWithLifecycle(null)
        val downloading by vm.catalogs.downloading.collectAsStateWithLifecycle()
        val chapters by vm.catalogs.chapters.collectAsStateWithLifecycle()
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 24.dp),
            overscrollEffect = null,
        ) {
            item { Header(entry, vm, fetched) }
            entry.description?.let { text ->
                item {
                    GroupedSection(header = "简介") {
                        row { Text(text, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.padding(16.dp)) }
                    }
                }
            }
            item {
                GroupedSection(header = "信息") {
                    row { ValueRow("累计阅读", durationLabel(entry.readMillis)) }
                    row { ValueRow("添加于", dateLabel(entry.addedAt)) }
                    if (entry.openedAt > 0) row { ValueRow("最近阅读", dateLabel(entry.openedAt)) }
                    row { ValueRow("来源文件", entry.sources.joinToString("\n") { it.name }) }
                }
                // 跳页的用带“›”的行（净化与分章），就地做事、弹对话框的用动作行（刷新、分组、重命名）。
                GroupedSection {
                    if (entry.format in setOf(BookFormat.TXT, BookFormat.MARKDOWN, BookFormat.MIXED)) {
                        row { NavRow("净化与分章") { vm.open(Screen.BookRules(entry.id)) } }
                    }
                    val web = entry.sources.singleOrNull()?.takeIf { fetched != null }
                    if (web != null) {
                        val url = web.uri.orEmpty()
                        if (downloading == url) row { ActionRow("停止下载（已取 ${chapters?.first ?: 0} / ${chapters?.second ?: fetched?.second} 章）") { vm.catalogs.stopDownload() } }
                        else row { ActionRow("下载整本") { vm.catalogs.download(RemoteFile(url, web.name, "整本"), entry.title) } }
                    }
                    if (entry.sources.any { it.uri != null }) {
                        row { ActionRow(if (web != null) "更新目录" else "从原文件刷新") { vm.shelf.refresh(entry, updated = "目录更新了".takeIf { web != null }) } }
                    }
                    if (entry.fromWebSource) row { NavRow("换源", value = sourceName, subtitle = "这家断更、缺章或打不开时，换一家接着读") { switching = true } }
                    row { ActionRow("分组…") { dialogs.grouping = true } }
                    row { ActionRow("重命名") { dialogs.renaming = true } }
                }
                GroupedSection(footer = "删除本机副本与阅读进度、书签批注；原文件不受影响。") {
                    row { ActionRow("移除", destructive = true) { dialogs.removing = true } }
                }
            }
        }
        SwitchSourceSheet(vm, entry, show = switching) { switching = false }
        BookDialogs(entry, vm, dialogs, onRemoved = { vm.back() })
    }
}

@Composable
private fun Header(entry: BookEntry, vm: AppViewModel, fetched: Pair<Int, Int>?) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 20.dp)) {
        // 封面在左、书名作者进度在右：一眼看全，不用把一张大封面摆在正中占掉半屏。
        // 封面左缘和下面的主按钮、卡片对齐（都离屏幕边 12dp），不再多缩进 4dp。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(96.dp)) {
                BookCover(entry.title, entry.author.orEmpty(), cover = entry.cover?.let { vm.shelf.bookFile(entry.id, it) })
            }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(entry.title, color = c.label, fontSize = TypeScale.Title, lineHeight = TypeScale.TitleLine, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                entry.author?.let { Text(it, color = c.secondary, fontSize = TypeScale.Body, modifier = Modifier.padding(top = 4.dp)) }
                Text(
                    // 边看边取的书架上只有目录，字数说不准。
                    fetched?.let { (done, all) -> "边看边取 · 共 $all 章，取了 $done 章" }
                        ?: "${entry.format.label} · ${entry.chapterCount} 章 · 约 ${wordCount(entry.charCount)}",
                    color = c.secondary,
                    fontSize = TypeScale.Caption,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    entry.progress?.let { "${progressLabel(entry)} · ${it.chapterTitle}" } ?: "还没开始读",
                    color = if (entry.progress != null) c.tint else c.secondary,
                    fontSize = TypeScale.Caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // 主按钮和下面的卡片左右对齐（都缩进 12dp）。
        PrimaryButton(
            if (entry.progress == null) "开始阅读" else "继续阅读",
            onClick = { vm.open(Screen.Reader(entry.id)) },
            modifier = Modifier.padding(top = 20.dp),
        )
    }
}

internal fun wordCount(chars: Int): String = when {
    chars >= 10_000 -> "%.1f 万字".format(chars / 10_000f)
    else -> "$chars 字"
}

internal fun durationLabel(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        minutes < 1 -> "不到 1 分钟"
        minutes < 60 -> "$minutes 分钟"
        else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
    }
}

private fun dateLabel(millis: Long): String = SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA).format(Date(millis))
