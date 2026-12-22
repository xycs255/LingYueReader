package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import top.yukonga.miuix.kmp.basic.Text

/** 作品页上的审稿：上次读到哪、哪几章还有几处待改（按书里的顺序）。 */
internal data class ReviewOverview(val lastRead: String? = null, val chapters: List<Pair<WorkChapter, Int>> = emptyList()) {
    val todo: Int get() = chapters.sumOf { it.second }

    companion object {
        fun of(work: Work, marks: List<ReviewMark>, lastRead: String?): ReviewOverview {
            val counts = marks.filter { it.open }.groupingBy { it.chapterId }.eachCount()
            return ReviewOverview(lastRead, work.chapters.mapNotNull { ch -> counts[ch.id]?.let { ch to it } })
        }
    }
}

/** “上次读到第三十七章 62%”；没读过说一句审稿是做什么的。[fraction] 对不上位置时只写到哪章。 */
internal fun lastReadLine(chapterTitle: String, fraction: Float?): String {
    val (number, name) = splitChapterTitle(chapterTitle)
    return "上次读到" + (number ?: name) + (fraction?.let { " ${(it.coerceIn(0f, 1f) * 100).toInt()}%" } ?: "")
}

/** 一部作品的审稿概况：待改读进来，上次读到哪跟着书架上那本的进度走。 */
@Composable
internal fun rememberReviewOverview(vm: AppViewModel, work: Work?): ReviewOverview {
    val marks by vm.review.marks.collectAsStateWithLifecycle()
    val books by vm.shelf.books.collectAsStateWithLifecycle()
    val progress = work?.previewBookId?.let { id -> books.firstOrNull { it.id == id }?.progress }
    var lastRead by remember(work?.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(work?.id) { work?.let { vm.review.load(it.id) } }
    LaunchedEffect(work?.id, progress) {
        lastRead = if (work == null || progress == null) null else lastReadLine(progress.chapterTitle, vm.review.readFraction(work.id, progress))
    }
    return remember(work, marks, lastRead) { work?.let { ReviewOverview.of(it, marks[it.id].orEmpty(), lastRead) } ?: ReviewOverview() }
}

/** 审稿的大卡片：接着读、接着听；待改有几处，点了整部作品一处一处过。 */
@Composable
internal fun ReviewCard(review: ReviewOverview, enabled: Boolean, onRead: () -> Unit, onListen: () -> Unit, onTodo: () -> Unit) {
    val c = LocalGroupedColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(Radius.Large))
            .background(c.cell)
            .padding(start = Spacing.Card, end = Spacing.Card, top = 6.dp, bottom = Spacing.Card),
    ) {
        Row(Modifier.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("审稿", color = c.label, style = TypeScale.title, modifier = Modifier.weight(1f))
            if (review.todo > 0) Text(
                "待改 ${review.todo} 处", color = c.tint, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(Radius.Full).clickable(role = Role.Button, onClick = onTodo).heightIn(min = 44.dp).padding(horizontal = 6.dp, vertical = 12.dp),
            )
        }
        Text(
            review.lastRead ?: "像读者一样从头读，不对的地方划一下记住", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (review.lastRead == null) "开始读" else "接着读", onRead, Modifier.weight(1f), PillStyle.Tinted, enabled = enabled, fill = true)
            PillButton(if (review.lastRead == null) "开始听" else "接着听", onListen, Modifier.weight(1f), PillStyle.Tinted, enabled = enabled, fill = true)
        }
    }
}

/** 有待改的章：点一章，那几处一处一处过。章很多时先列几章，点“还有”再展开。 */
@Composable
internal fun ReviewTodoChapters(workId: String, review: ReviewOverview, onOpen: (WorkChapter) -> Unit) {
    if (review.chapters.isEmpty()) return
    val c = LocalGroupedColors.current
    var all by rememberSaveable(workId) { mutableStateOf(false) }
    val shown = if (all || review.chapters.size <= FEW + 1) review.chapters else review.chapters.take(FEW)
    GroupedSection(header = "有待改的章") {
        shown.forEach { (chapter, count) ->
            row {
                GroupedRow(onClick = { onOpen(chapter) }) {
                    Text(chapter.title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("$count 处", color = c.tint, fontSize = TypeScale.Caption, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
        if (shown.size < review.chapters.size) row { ExpandRow("还有 ${review.chapters.size - shown.size} 章", expanded = false) { all = true } }
    }
}

private const val FEW = 5
