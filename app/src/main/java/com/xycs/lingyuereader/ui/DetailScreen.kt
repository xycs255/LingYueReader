package com.xycs.lingyuereader.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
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
    val missed by vm.updates.failed.collectAsStateWithLifecycle()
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
                GroupedSection { row { InfoGrid(entry) } }
                // 改设置的是带“›”的行（净化与分章、分组、重命名），马上动手做事的用动作行（下载、刷新）。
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
                        row { ActionRow(if (web != null) "更新目录" else "从原文件刷新") {
                            vm.updates.forget(entry.id)
                            vm.shelf.refresh(entry, updated = "目录更新了".takeIf { web != null })
                        } }
                    }
                    if (entry.fromWebSource) row {
                        ToggleRow("检查新章节", entry.follow, subtitle = missed[entry.id]?.takeIf { entry.follow }?.let { "上次没查成：$it" } ?: "完结的、不追了的可以关掉") { vm.shelf.setFollow(entry.id, it) }
                    }
                    if (entry.fromWebSource) row { NavRow("换源", value = sourceName, subtitle = "这家断更、缺章或打不开时，换一家接着读") { switching = true } }
                    row { NavRow("分组", value = entry.groups.joinToString("、").ifEmpty { "没有分组" }) { dialogs.grouping = true } }
                    row { NavRow("重命名") { dialogs.renaming = true } }
                }
                GroupedSection(footer = "删除本机副本与阅读进度、书签批注；原文件不受影响。") {
                    row { ActionRow("移除", destructive = true, icon = LingYueIcons.Delete) { dialogs.removing = true } }
                }
            }
        }
        SwitchSourceSheet(vm, entry, show = switching) { switching = false }
        BookDialogs(entry, vm, dialogs, onRemoved = { vm.back() })
    }
}

/** 累计阅读、来源文件、最近阅读、添加于：两列，小标签在上、内容在下。来源文件不止一个、名字太长时单独占一整行。 */
@Composable
private fun InfoGrid(entry: BookEntry) {
    val files = entry.sources.joinToString("\n") { it.name }
    val wide = entry.sources.size > 1 || files.length > 14
    val cells = listOfNotNull(
        "累计阅读" to durationLabel(entry.readMillis),
        ("来源文件" to files).takeIf { !wide },
        ("最近阅读" to dateLabel(entry.openedAt)).takeIf { entry.openedAt > 0 },
        "添加于" to dateLabel(entry.addedAt),
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.Card, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        cells.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                pair.forEach { (label, value) -> InfoCell(label, value, Modifier.weight(1f)) }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (wide) InfoCell("来源文件", files, Modifier.fillMaxWidth())
    }
}

@Composable
private fun InfoCell(label: String, value: String, modifier: Modifier) {
    val c = LocalGroupedColors.current
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(label, color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
        Text(value, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
    }
}

@Composable
private fun Header(entry: BookEntry, vm: AppViewModel, fetched: Pair<Int, Int>?) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = Spacing.Page, top = 8.dp, bottom = 20.dp)) {
        // 封面在左、书名作者进度在右：一眼看全，不用把一张大封面摆在正中占掉半屏。
        // 封面左缘和下面的主按钮、卡片对齐（都离屏幕边 20dp）。
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(96.dp)) {
                BookCover(entry.title, entry.author.orEmpty(), cover = entry.cover?.let { vm.shelf.bookFile(entry.id, it) })
            }
            Column(Modifier.weight(1f).padding(start = 16.dp)) {
                Text(entry.title, color = c.label, style = TypeScale.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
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
        // 主按钮和下面的卡片左右对齐（都离屏幕边 20dp）。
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

/** 今年的不写年份，一格放得下。 */
internal fun dateLabel(millis: Long, now: Long = System.currentTimeMillis()): String {
    val year = SimpleDateFormat("yyyy年", Locale.CHINA)
    val thisYear = year.format(Date(millis)) == year.format(Date(now))
    return SimpleDateFormat(if (thisYear) "M月d日 HH:mm" else "yyyy年M月d日 HH:mm", Locale.CHINA).format(Date(millis))
}
