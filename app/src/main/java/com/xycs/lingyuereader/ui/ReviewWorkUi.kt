package com.xycs.lingyuereader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import top.yukonga.miuix.kmp.basic.Icon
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

/** 作品页的审稿：上次读到哪、接着读、接着听；待改有几处写在标题右边，点了整部作品一处一处过。 */
@Composable
internal fun ReviewSection(review: ReviewOverview, enabled: Boolean, onRead: () -> Unit, onListen: () -> Unit, onTodo: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Column(modifier.fillMaxWidth()) {
        PageHeading("审稿") {
            if (review.todo > 0) Text(
                "待改 ${review.todo} 处 ›", color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(role = Role.Button, onClick = onTodo).heightIn(min = 44.dp).padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
            )
        }
        Text(
            review.lastRead ?: "像读者一样从头读，不对的地方划一下记住", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = Spacing.Page),
        )
        Row(Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton(if (review.lastRead == null) "开始读" else "接着读", onRead, Modifier.weight(1f), enabled = enabled)
            OutlineButton(if (review.lastRead == null) "开始听" else "接着听", onListen, Modifier.weight(1f), enabled = enabled)
        }
    }
}

/** 有待改的章，一章一行：点了那几处一处一处过。章很多时先列几章，点“还有”（[onAll]）再全列出来。 */
internal fun GroupedSectionScope.reviewTodoRows(review: ReviewOverview, all: Boolean, onAll: () -> Unit, onOpen: (WorkChapter) -> Unit) {
    val shown = if (all || review.chapters.size <= FEW + 1) review.chapters else review.chapters.take(FEW)
    shown.forEach { (chapter, count) ->
        row {
            val c = LocalGroupedColors.current
            GroupedRow(onClick = { onOpen(chapter) }) {
                Text(chapter.title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("$count 处", color = c.tint, fontSize = TypeScale.Caption, modifier = Modifier.padding(start = 12.dp))
                Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
            }
        }
    }
    if (shown.size < review.chapters.size) row { ExpandRow("还有 ${review.chapters.size - shown.size} 章", expanded = false, onToggle = onAll) }
}

private const val FEW = 5
