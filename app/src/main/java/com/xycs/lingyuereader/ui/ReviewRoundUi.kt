package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.ReviewItem
import com.xycs.lingyuereader.ReviewPanel
import com.xycs.lingyuereader.ReviewRound
import com.xycs.lingyuereader.data.ReviewMarks
import top.yukonga.miuix.kmp.basic.Text

/** 待改的一处一处过：一次只看一处，改掉、让 AI 改、不改了，或者先放着。[chapterId] 为空时过整部作品的。 */
@Composable
internal fun ReviewRoundScreen(vm: AppViewModel, workId: String, chapterId: String?) {
    val current by vm.review.round.collectAsStateWithLifecycle()
    val panel by vm.review.panel.collectAsStateWithLifecycle()
    val marks by vm.review.marks.collectAsStateWithLifecycle()
    LaunchedEffect(workId, chapterId) { vm.review.startRound(workId, chapterId) }
    DisposableEffect(Unit) { onDispose { vm.voices.hush() } }
    // 离开时这一趟先收了，页面还在滑走：留着刚才的样子。
    var shown by remember { mutableStateOf<ReviewRound?>(null) }
    current?.takeIf { it.workId == workId && it.chapterId == chapterId }?.let { shown = it }
    val round = shown
    val item = round?.item
    val snackbar = rememberAppMessages(vm)
    ReviewUndoTip(vm, snackbar)
    BackHandler(enabled = panel != null) { vm.review.close() }

    val total = round?.ids?.size ?: 0
    val editing = panel as? ReviewPanel.Edit
    val byAi = panel as? ReviewPanel.Ai
    val draft = editing?.let { rememberLineDraft("${it.line.chapterId}:${it.line.range.first}:${it.line.text}", it.line.text) }
    SubPageScaffold(
        title = "待改",
        subtitle = item?.chapterTitle,
        onBack = { vm.back() },
        snackbar = snackbar,
        actions = {
            if (round != null && item != null) Text(
                "${round.index + 1} / $total", color = LocalGroupedColors.current.label, fontSize = TypeScale.Body,
                modifier = Modifier.padding(end = 12.dp).clearAndSetSemantics { contentDescription = "第 ${round.index + 1} 处，共 $total 处" },
            )
        },
        bottomBar = if (item == null) null else ({
            Column(Modifier.weight(1f).imePadding()) {
                when {
                    byAi != null -> ReviewAiCard(
                        byAi,
                        onAgain = { vm.review.askAi(byAi.line, null, byAi.seen) },
                        onAccept = { vm.review.apply(byAi.line, it, byAi = true) },
                        onMine = { vm.review.editInstead(byAi) },
                        onDrop = vm.review::close,
                    )
                    editing != null && draft != null -> ReviewEditBar(
                        changed = draft.value.text != editing.line.text,
                        onCancel = vm.review::close,
                        onReset = { draft.reset(editing.line.text) },
                        onAi = { vm.review.askAi(editing.line, null) },
                        onDone = { vm.review.apply(editing.line, draft.value.text, byAi = false) },
                    )
                    else -> RoundActions(vm, workId, item)
                }
            }
        }),
    ) { padding ->
        val c = LocalGroupedColors.current
        when {
            round == null -> Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { Spinner() }
            item == null -> {
                val left = marks[workId].orEmpty().count { it.open && it.id in round.ids }
                val (title, body) = when {
                    total == 0 -> "没有待改的" to "读稿时划住一句点“待改”，听稿时按“记一处”，都会到这里来。"
                    left == 0 -> "过完了" to "这 $total 处都处理了。"
                    else -> "过完了" to "还有 $left 处先放着，下次接着改。"
                }
                EmptyState(LingYueIcons.Check, title, body, Modifier.padding(padding), action = "回去" to { vm.back() })
            }
            else -> Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(top = 20.dp, bottom = 24.dp),
            ) {
                RoundProgress(round.index, total, Modifier.padding(horizontal = Spacing.Page))
                key(item.mark.id, item.range) {
                    InContext(item, Modifier.padding(start = 24.dp, end = 24.dp, top = 28.dp)) { style, around ->
                        when {
                            editing != null && draft != null -> {
                                val dim = style.copy(color = c.secondary)
                                if (around.before.isNotBlank()) Text(INDENT + around.before, style = dim)
                                ReviewLineEditor(draft, editing.line.text, style)
                                if (around.after.isNotBlank()) Text(around.after, style = dim)
                                true
                            }
                            byAi?.text != null -> {
                                Text(
                                    buildAnnotatedString {
                                        append(INDENT + around.before)
                                        append(reviewDiff(byAi.line.text, byAi.text, c.secondary, c.tint))
                                        append(around.after)
                                    },
                                    style = style.copy(color = c.label),
                                    // 浅纸底往两边各伸出 8dp，字还和上下两段对齐。
                                    modifier = Modifier.drawBehind {
                                        val side = 8.dp.toPx()
                                        drawRoundRect(c.cell, Offset(-side, -side / 2), Size(size.width + 2 * side, size.height + side), CornerRadius(12.dp.toPx()))
                                    }.fillMaxWidth(),
                                )
                                true
                            }
                            else -> false
                        }
                    }
                }
                if (panel == null) NotedHow(vm, item, Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 24.dp))
            }
        }
    }
}

/** 过到第几处：过了的墨色，眼前的朱色，没过的底槽色；太多了一格一格看不清，改成一整条。 */
@Composable
private fun RoundProgress(index: Int, total: Int, modifier: Modifier) {
    val c = LocalGroupedColors.current
    val line = Modifier.height(4.dp).clip(Radius.Full)
    Row(
        modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = "共 $total 处，过了 $index 处" },
        horizontalArrangement = Arrangement.spacedBy(if (total <= MAX_SEGMENTS / 2) 6.dp else 3.dp),
    ) {
        if (total <= MAX_SEGMENTS) {
            repeat(total) { i -> Box(Modifier.weight(1f).then(line).background(if (i < index) c.ink else if (i == index) c.tint else c.track)) }
        } else {
            if (index > 0) Box(Modifier.weight(index.toFloat()).then(line).background(c.ink))
            Box(Modifier.weight(1f).heightIn(min = 4.dp).then(line).background(c.tint))
            if (index < total - 1) Box(Modifier.weight((total - 1 - index).toFloat()).then(line).background(c.track))
        }
    }
}

private const val MAX_SEGMENTS = 20

/** 待改的一句放在它那一段里，前后各带一段；别的字都是次墨，眼睛只落在这一句上。[instead] 画了别的（正在改）返回真。 */
@Composable
private fun InContext(item: ReviewItem, modifier: Modifier, instead: @Composable (TextStyle, ReviewAround) -> Boolean) {
    val c = LocalGroupedColors.current
    val around = remember(item) { ReviewAround.of(item.text, item.range) }
    val dim = TypeScale.prose.copy(color = c.secondary)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        around.previous?.let { Text(INDENT + it, style = dim) }
        if (!instead(TypeScale.prose, around)) {
            Text(
                buildAnnotatedString {
                    append(INDENT + around.before)
                    withStyle(SpanStyle(color = c.label, background = c.accentSoft, textDecoration = TextDecoration.Underline)) { append(around.sentence) }
                    append(around.after)
                },
                style = dim,
            )
        }
        around.next?.let { Text(INDENT + it, style = dim) }
    }
}

/** 一句话和它前后的字：[before]、[after] 是同一段里的，[previous]、[next] 是上一段、下一段。去掉了加粗的记号和段首空格。 */
internal data class ReviewAround(val previous: String?, val before: String, val sentence: String, val after: String, val next: String?) {
    companion object {
        fun of(text: String, range: IntRange): ReviewAround {
            val from = text.lastIndexOf('\n', range.first - 1) + 1
            val to = text.indexOf('\n', range.last + 1).let { if (it < 0) text.length else it }
            return ReviewAround(
                previous = text.take(from).lines().lastOrNull { it.isNotBlank() }?.let { clean(it).trim() },
                before = clean(text.substring(from, range.first)).trimStart(),
                sentence = clean(text.substring(range)),
                after = clean(text.substring(range.last + 1, to)).trimEnd(),
                next = text.drop(to).lines().firstOrNull { it.isNotBlank() }?.let { clean(it).trim() },
            )
        }

        private fun clean(s: String) = s.replace("**", "")
    }
}

/** 什么时候怎么记的、当时说哪儿不对；能再听一遍；听的时候按晚了一句，挪到前一句。 */
@Composable
private fun NotedHow(vm: AppViewModel, item: ReviewItem, modifier: Modifier) {
    val c = LocalGroupedColors.current
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Large)).background(c.cell).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
        if (item.mark.why.isNotBlank()) Text(item.mark.why, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.padding(top = 8.dp, end = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                remember(item) { ReviewMarks.whenNoted(item.mark, System.currentTimeMillis()) },
                color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.weight(1f),
            )
            ReviewTextButton("再听这句", c.tint) { vm.voices.say(item.text.substring(item.range)) }
            if (item.mark.heard) ReviewTextButton("是前一句", c.tint) { vm.review.moveToPrevious(item) }
        }
    }
}

@Composable
private fun RoundActions(vm: AppViewModel, workId: String, item: ReviewItem) {
    val c = LocalGroupedColors.current
    val id = item.mark.id
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("改这句", { vm.review.fix(workId, id, byAi = false) }, Modifier.weight(1f).heightIn(min = 52.dp))
        OutlineButton("AI 改", { vm.review.fix(workId, id, byAi = true) }, Modifier.weight(1f).heightIn(min = 52.dp))
    }
    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReviewTextButton("这样就好，不改", c.secondary, Modifier.weight(1f).heightIn(min = 48.dp)) { vm.review.drop(workId, id) }
        ReviewTextButton("先放着", c.secondary, Modifier.weight(1f).heightIn(min = 48.dp)) { vm.review.step() }
    }
}
