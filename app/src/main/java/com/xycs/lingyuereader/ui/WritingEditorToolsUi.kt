package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import com.xycs.lingyuereader.data.ChapterStatus

/**
 * 编辑器底栏的四个标签。[description] 是读屏念的（“标点”念“快捷标点”，“更多”和右上角“⋯”分开叫“更多工具”），
 * 为空时念 [label]。第一个标签以前是“AI”（旧的 AI 写、灵感、改稿和标点）：旧的 AI 写作删了（写作模式 v2 第 7 步），
 * 只剩快捷标点，点开直接是一排标点。
 */
internal enum class EditorToolGroup(val label: String, val description: String? = null) {
    PUNCTUATION("标点", "快捷标点"), CHECK("查"), ORGANIZE("整理"), MORE("更多", "更多工具")
}

internal enum class EditorRecommendationKind {
    UNLOCK, CONFIGURE_AI,
    /** 写作台的“写”：按下一个要点写一段，先放在待收块里。 */
    WRITE,
    /** 写作台的选中改：选中的那段挑怎么改，结果在正文里原地出差异。 */
    REVISE_SELECTION,
    FINISH_CHAPTER,
}

internal data class EditorRecommendation(
    val kind: EditorRecommendationKind,
    val label: String,
    val reason: String,
    val enabled: Boolean = true,
)

/** 推荐是到现有流程的入口（写作台的写、选中改，收尾），不会自行改稿或写进账本。 */
internal fun editorRecommendation(
    text: CharSequence,
    selection: TextRange,
    status: ChapterStatus?,
    aiReady: Boolean,
    /** 看着像写完了（本章要点都写过了，或字数到了目标篇幅的下限）：为什么这么看，见 [finishHint]；不像为空。 */
    finished: String? = null,
): EditorRecommendation {
    if (status == ChapterStatus.FINAL) return EditorRecommendation(EditorRecommendationKind.UNLOCK, "解锁修改", "定稿正文已锁定")
    if (!aiReady) return EditorRecommendation(EditorRecommendationKind.CONFIGURE_AI, "设置 AI 服务", "连接后才会发送请求")
    val start = selection.min.coerceIn(0, text.length)
    val end = selection.max.coerceIn(start, text.length)
    if (start < end && text.subSequence(start, end).isNotBlank()) {
        return EditorRecommendation(EditorRecommendationKind.REVISE_SELECTION, "选中改", "已选 ${end - start} 字")
    }
    // 空章：写作台按要点写一段（和写作台的“写”一样），写的先放在待收块里。
    if (text.isBlank()) return EditorRecommendation(EditorRecommendationKind.WRITE, "写", "按要点写一段，先放在待收块里")
    // 看着写完了：一点进收尾页（定稿、整理入账、写摘要一起做）。
    if (finished != null) return EditorRecommendation(EditorRecommendationKind.FINISH_CHAPTER, "这章写完了", finished)
    return EditorRecommendation(EditorRecommendationKind.WRITE, "写", "按下一个要点写一段")
}

/**
 * 这一章看着写完了没有（推荐“这章写完了”用）：本章要点有几条且都写过了，或字数到了目标篇幅的下限
 * （检查规则里写的“字数”；按汉字算的按汉字数）。都不满足为空。正文空的、已定稿的由 [editorRecommendation] 先挡掉。
 */
internal fun finishHint(pointCount: Int, pointsLeft: Boolean, words: Int, minWords: Int?): String? = when {
    pointCount > 0 && !pointsLeft -> "本章 $pointCount 条要点都写完了"
    minWords != null && minWords > 0 && words >= minWords -> "已写 $words 字，到了目标篇幅"
    else -> null
}


// ---------- 底栏四个标签 ----------

/**
 * 编辑器里能点到的每一样（盘点里的每一项）。[label] 是新位置上显示的名字，[legacy] 是旧菜单、旧工具条里的叫法，
 * 用来核对旧入口都有了去处（删掉的旧 AI 写作、灵感、写作范本、本章资料不在这里）。
 */
internal enum class EditorEntry(val label: String, val legacy: List<String> = listOf(label)) {
    PROBLEMS("问题"),
    /** 写作台的体检（写作模式 v2）：本机检查、对照状态、读者快检，一条条定位、让 AI 改、不改。 */
    CHECKUP("体检"),
    LEDGER("故事账本"),
    FINISH("这章写完了"),
    /** 写作台的收尾（写作模式 v2）：摘要、状态更新清单、下一章要点，“收好”一次写进去。旧的“这章写完了”先留着（第 7 步删）。 */
    WRAP("收尾"),
    FORMAT("自动排版"),
    HISTORY("历史版本"),
    STATUS("章节状态", listOf("章节状态", "解锁修改")),
    RENAME("改章名"),
    PREVIEW("预览本章"),
    LISTEN("听本章"),
    NEW_CHAPTER("写下一章"),
    SYNC("整理进设定包", listOf("整理进设定包", "整理本章进设定包", "整理入账")),
    PACK("设定包"),
    /** 这部书的写作 AI 设置（作品级：模型、温度、每次写多少……）；全局的服务商、密钥在“我的 → AI 服务”。 */
    WORK_AI("写作 AI 设置"),
    PREV_CHAPTER("上一章"),
    NEXT_CHAPTER("下一章"),
}

/**
 * 一个标签展开后的那排大图标。[locked]：定稿章没有“这章写完了”，“章节状态”叫“解锁修改”（名字见 [entryLabel]）；
 * [lastChapter]：最后一章才有“写下一章”。一排三到五个，360dp 宽的屏上也排得下一行。“标点”没有大图标，展开是一排标点。
 */
internal fun editorTabEntries(group: EditorToolGroup, locked: Boolean, lastChapter: Boolean): List<EditorEntry> = when (group) {
    EditorToolGroup.PUNCTUATION -> emptyList()
    EditorToolGroup.CHECK -> listOf(EditorEntry.CHECKUP, EditorEntry.PROBLEMS, EditorEntry.LEDGER)
    EditorToolGroup.ORGANIZE -> listOfNotNull(EditorEntry.WRAP, EditorEntry.FINISH.takeIf { !locked }, EditorEntry.FORMAT, EditorEntry.HISTORY)
    EditorToolGroup.MORE -> listOfNotNull(EditorEntry.STATUS, EditorEntry.RENAME, EditorEntry.PREVIEW, EditorEntry.LISTEN, EditorEntry.NEW_CHAPTER.takeIf { lastChapter })
}

/**
 * 右上“⋯”里只留不常用的几样；
 * “写作 AI 设置”进的是这部书的设置，不用先退回作品页。
 */
internal val EDITOR_OVERFLOW = listOf(EditorEntry.SYNC, EditorEntry.PACK, EditorEntry.WORK_AI)

/** 顶栏章名左右的箭头。 */
internal val EDITOR_TOP_BAR = listOf(EditorEntry.PREV_CHAPTER, EditorEntry.NEXT_CHAPTER)

internal fun entryLabel(entry: EditorEntry, locked: Boolean): String =
    if (entry == EditorEntry.STATUS && locked) "解锁修改" else entry.label

/** 推荐“这章写完了”的另一种情况：字数到了目标篇幅下限的九成、还差一点（到了下限由 [finishHint] 说）。 */
internal fun nearFinishHint(words: Int, minWords: Int?): String? =
    if (minWords != null && minWords > 0 && words < minWords && words * 10 >= minWords * 9) "已写 $words 字，接近目标 $minWords 字" else null

/** 光标在哪：选中了字、空章、空行、段末、章末（后面只剩空白）、段中间。 */
internal enum class CaretSpot { SELECTION, EMPTY_CHAPTER, BLANK_LINE, PARAGRAPH_END, CHAPTER_END, MID_PARAGRAPH }

/** [from, to) 里是不是只有空白。只往后看到第一个不是空白的字，长章也不整段复制。 */
private fun CharSequence.blankIn(from: Int, to: Int): Boolean {
    for (i in from until to) if (!this[i].isWhitespace()) return false
    return true
}

internal fun caretSpot(text: CharSequence, selection: TextRange): CaretSpot {
    val start = selection.min.coerceIn(0, text.length)
    val end = selection.max.coerceIn(start, text.length)
    if (start < end && !text.blankIn(start, end)) return CaretSpot.SELECTION
    if (text.blankIn(0, text.length)) return CaretSpot.EMPTY_CHAPTER
    if (text.blankIn(end, text.length)) return CaretSpot.CHAPTER_END
    var lineStart = end
    while (lineStart > 0 && text[lineStart - 1] != '\n') lineStart--
    var lineEnd = end
    while (lineEnd < text.length && text[lineEnd] != '\n') lineEnd++
    if (text.blankIn(lineStart, lineEnd)) return CaretSpot.BLANK_LINE
    if (text.blankIn(end, lineEnd)) return CaretSpot.PARAGRAPH_END
    return CaretSpot.MID_PARAGRAPH
}

/**
 * ✦ 按光标所在的位置给 1–2 个推荐，第一个就是底栏 ✦ 上显示、一点就做的那个。只看正文和光标，不发请求、不算重的东西。
 * 旧的 AI 写、润色、扩写、缩写、去 AI 腔、写第 N 拍删了（写作模式 v2 第 7 步），剩下的都走写作台：
 * - 定稿、还没设置 AI：只有一项状态（同 [editorRecommendation]）。
 * - 选中了文字：选中改。
 * - 章末：看着写完了（[finished]：要点都写过、字数到了或接近目标）时这章写完了，再是写。
 * - 别处：写（按下一个要点写一段）。
 */
internal fun sparkActions(
    text: CharSequence,
    selection: TextRange,
    status: ChapterStatus?,
    aiReady: Boolean,
    finished: String? = null,
): List<EditorRecommendation> {
    val base = editorRecommendation(text, selection, status, aiReady, finished)
    if (base.kind == EditorRecommendationKind.UNLOCK || base.kind == EditorRecommendationKind.CONFIGURE_AI) return listOf(base)
    val write = EditorRecommendation(EditorRecommendationKind.WRITE, "写", "按下一个要点写一段")
    return when (caretSpot(text, selection)) {
        CaretSpot.SELECTION, CaretSpot.EMPTY_CHAPTER -> listOf(base)
        CaretSpot.CHAPTER_END -> listOfNotNull(finished?.let { EditorRecommendation(EditorRecommendationKind.FINISH_CHAPTER, "这章写完了", it) }, write)
        else -> listOf(write)
    }
}

/** 底栏上方展开的那一排：某个标签的大图标，或 ✦ 的几项推荐。 */
internal sealed interface EditorRow {
    data class Tab(val group: EditorToolGroup) : EditorRow
    data object Spark : EditorRow
}

/** 编辑器大图标、推荐用的图标：每样一个，同一排里分得开。 */
internal fun entryIcon(entry: EditorEntry): ImageVector = when (entry) {
    EditorEntry.PROBLEMS -> LingYueIcons.Highlight
    EditorEntry.CHECKUP -> LingYueIcons.Check
    EditorEntry.LEDGER -> LingYueIcons.Book
    EditorEntry.FINISH -> LingYueIcons.Check
    EditorEntry.WRAP -> LingYueIcons.Threads
    EditorEntry.FORMAT -> LingYueIcons.Format
    EditorEntry.HISTORY -> LingYueIcons.History
    EditorEntry.STATUS -> LingYueIcons.Flag
    EditorEntry.RENAME -> LingYueIcons.Rename
    EditorEntry.PREVIEW -> LingYueIcons.Preview
    EditorEntry.LISTEN -> LingYueIcons.VolumeUp
    EditorEntry.NEW_CHAPTER -> LingYueIcons.Add
    EditorEntry.SYNC -> LingYueIcons.Download
    EditorEntry.PACK -> LingYueIcons.Folder
    EditorEntry.WORK_AI -> LingYueIcons.Tune
    EditorEntry.PREV_CHAPTER -> LingYueIcons.ChevronBackward
    EditorEntry.NEXT_CHAPTER -> LingYueIcons.ChevronForward
}

internal fun sparkIcon(kind: EditorRecommendationKind): ImageVector = when (kind) {
    EditorRecommendationKind.REVISE_SELECTION -> LingYueIcons.Polish
    EditorRecommendationKind.WRITE -> LingYueIcons.Write
    EditorRecommendationKind.FINISH_CHAPTER -> LingYueIcons.Check
    EditorRecommendationKind.UNLOCK -> LingYueIcons.Flag
    EditorRecommendationKind.CONFIGURE_AI -> LingYueIcons.Sparkle
}

/**
 * 编辑器底栏：左边四个文字标签（[TextTab]），右边 ✦ 推荐（第一项一点就做；还有别的时右边一个“+N”展开）。
 * 点标签，标签上面展开一排（[content]，一般是 [ToolTileGrid] 的大图标），从底边升起；再点同一个收起。
 * [compact]（矮屏、键盘弹出）时展开的那排不另起一行，和一个“收起”的标签合在底栏这一行里，正文多留几行。
 */
@Composable
internal fun EditorBottomBar(
    row: EditorRow?,
    compact: Boolean,
    spark: List<EditorRecommendation>,
    /** 正文还没读出来时 ✦ 显示“载入中”、不能点。 */
    ready: Boolean,
    /** 本章的问题数：大于 0 时挂在“查”上。 */
    problems: Int = 0,
    onRow: (EditorRow?) -> Unit,
    onSpark: (EditorRecommendation) -> Unit,
    /** 最右边的主按钮“写”（写作台，[DeskWriteButton]）；矮屏合成一行时也留着。 */
    write: (@Composable () -> Unit)? = null,
    content: @Composable (EditorRow) -> Unit,
) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().background(c.background)) {
        AnimatedContent(
            row.takeIf { !compact },
            transitionSpec = {
                // 换一个标签只换里面的图标（淡入淡出），开、收才升起、落下。
                val swap = initialState != null && targetState != null
                (if (swap) Effects.enter(fadeIn(Motion.standard(Motion.SHORT))) togetherWith Effects.exit(fadeOut(Motion.exit()))
                else Motion.edgeEnter() togetherWith Motion.edgeExit()) using (
                    if (Effects.noMotion) null else SizeTransform(clip = true) { _, _ -> if (swap) snap() else Motion.standard(Motion.MEDIUM) }
                )
            },
            contentAlignment = Alignment.BottomCenter,
            label = "editorRow",
        ) { r ->
            if (r == null) Spacer(Modifier.fillMaxWidth())
            else Box(
                Modifier.fillMaxWidth().semantics { paneTitle = rowTitle(r) }.padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 2.dp),
            ) { content(r) }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.separator))
        AnimatedContent(
            row.takeIf { compact },
            transitionSpec = { Effects.enter(fadeIn(Motion.standard(Motion.SHORT))) togetherWith Effects.exit(fadeOut(Motion.exit())) },
            label = "editorBar",
        ) { merged ->
            Row(
                // 矮屏时这一行压到 52dp（大图标本身的高），正文多露一点。
                Modifier.fillMaxWidth().heightIn(min = if (compact) 52.dp else 56.dp).padding(horizontal = 4.dp, vertical = if (compact) 0.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (merged != null) {
                    TextTab(rowLabel(merged), selected = true, onClick = { onRow(null) }, description = "收起${rowTitle(merged)}")
                    Box(Modifier.weight(1f).padding(start = 2.dp, end = 4.dp)) { content(merged) }
                } else {
                    val first = spark.first()
                    val more = ready && first.enabled && spark.size > 1
                    // 系统字号调大时四个标签跟着变宽：最多占到给 ✦（和“+N”）留下 [SPARK_MIN_WIDTH] 以后的宽，
                    // 再宽就在这一段里左右滑，✦ 不被挤得只剩一个字。平常字号下标签放得下，和原来一样。
                    val reserve = SPARK_MIN_WIDTH + 4.dp + (if (more) 44.dp else 0.dp) + (if (write != null) 48.dp else 0.dp)
                    Row(
                        Modifier
                            .layout { measurable, constraints ->
                                val max = (constraints.maxWidth - reserve.roundToPx()).coerceIn(0, constraints.maxWidth)
                                val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = max))
                                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                            }
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EditorToolGroup.entries.forEach { g ->
                            val tab = EditorRow.Tab(g)
                            val count = problems.takeIf { g == EditorToolGroup.CHECK && it > 0 }
                            TextTab(
                                g.label,
                                selected = row == tab,
                                onClick = { onRow(if (row == tab) null else tab) },
                                description = if (count != null) "查，$count 处问题" else g.description,
                                badge = count?.let { if (it > 99) "99+" else "$it" },
                            )
                        }
                    }
                    SparkChip(first, enabled = ready && first.enabled, loading = !ready, modifier = Modifier.weight(1f).padding(start = 4.dp)) { onSpark(first) }
                    if (more) {
                        val open = row == EditorRow.Spark
                        MoreSparkButton(spark.size - 1, open) { onRow(if (open) null else EditorRow.Spark) }
                    }
                }
                write?.invoke()
            }
        }
    }
}

/** 屏宽不到这么多（dp）时 ✦ 只显示标题、不显示理由：360dp 的屏上底栏右边只剩 140dp 左右。 */
internal const val SPARK_REASON_MIN_SCREEN = 400

internal fun sparkShowsReason(screenWidthDp: Int): Boolean = screenWidthDp >= SPARK_REASON_MIN_SCREEN

/** ✦ 至少留这么宽（字号放大时标签先让）。 */
private val SPARK_MIN_WIDTH = 88.dp

/**
 * 底栏展开的那一排大图标。平常是 [ToolTileGrid]（放不下一行就每行四格）；矮屏时和标签挤在一行里，
 * 不能折成两行（一折底栏就高出一截，矮屏多留的几行正文又没了）：放得下就等宽排满，字号放大放不下时每格保底宽、左右滑。
 */
@Composable
internal fun EditorTiles(tiles: List<ToolTile>, compact: Boolean) {
    if (!compact) {
        ToolTileGrid(tiles, minCell = 52.dp)
        return
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val gap = 6.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val need = 52.dp * scale * tiles.size + gap * (tiles.size - 1).coerceAtLeast(0)
        if (need <= maxWidth) ToolTileGrid(tiles, columns = tiles.size, minCell = 52.dp, gap = gap)
        else Row(Modifier.horizontalScroll(rememberScrollState())) {
            ToolTileGrid(tiles, Modifier.width(need), columns = tiles.size, minCell = 52.dp, gap = gap)
        }
    }
}

private fun rowLabel(r: EditorRow): String = when (r) {
    is EditorRow.Tab -> r.group.label
    EditorRow.Spark -> "✦"
}

private fun rowTitle(r: EditorRow): String = when (r) {
    is EditorRow.Tab -> "“${r.group.label}”"
    EditorRow.Spark -> "推荐"
}

/**
 * ✦ 推荐：淡强调色底、强调色字（“✦ 名字”，下面一行灰色理由，窄屏不写理由），不铺整条实心色；还没设置写作 AI 时是一枚描边的次要按钮、不带理由。
 * 不能点时灰底，只显示状态。
 */
@Composable
private fun SparkChip(rec: EditorRecommendation, enabled: Boolean, loading: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val label = if (loading) "载入中" else rec.label
    val setup = enabled && rec.kind == EditorRecommendationKind.CONFIGURE_AI
    // 窄屏（360dp）只露标题：理由挤在 140dp 宽里只剩“老周拒绝夜里开…”半句，读屏照旧念理由。
    val reason = sparkShowsReason(LocalConfiguration.current.screenWidthDp)
    val shape = RoundedCornerShape(Radius.Medium)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .then(
                when {
                    setup -> Modifier.border(1.dp, c.tertiary.copy(alpha = 0.45f), shape)
                    enabled -> Modifier.background(c.tint.copy(alpha = 0.12f))
                    else -> Modifier.background(c.fill)
                },
            )
            .background(pressHighlight(pressed && enabled))
            .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
            .semantics {
                contentDescription = if (enabled) "智能推荐：$label，${rec.reason}" else "当前状态：$label，${rec.reason}"
                role = Role.Button
                if (!enabled) disabled()
            }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (setup) {
            Text(label, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("✦ $label", color = if (enabled) c.tint else c.label, fontSize = TypeScale.Caption, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!loading && reason) Text(rec.reason, color = c.secondary, fontSize = TypeScale.Micro, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** ✦ 右边的“+N”：还有 N 项推荐，点了在上面展开全部（再点收起）。 */
@Composable
private fun MoreSparkButton(more: Int, open: Boolean, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .widthIn(min = 44.dp)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(Radius.Medium))
            .background(pressHighlight(source.collectIsPressedAsState().value))
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = if (open) "收起推荐" else "还有 $more 项推荐" },
        contentAlignment = Alignment.Center,
    ) {
        Text(if (open) "收起" else "+$more", color = c.tint, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/** “标点”那排的一排小钮（快捷标点）：放不下左右滑。 */
@Composable
internal fun EditorChipRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** [EditorChipRow] 里的一个：看着 40dp 高的灰底圆角块，能点 48dp。 */
@Composable
internal fun EditorChip(text: String, description: String? = null, fontSize: Int = 14, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier
            .padding(horizontal = 3.dp)
            .widthIn(min = 48.dp)
            .heightIn(min = 48.dp)
            .pressScale(source, 0.95f)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 40.dp).widthIn(min = 44.dp).clip(RoundedCornerShape(Radius.Medium)).background(c.fill).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center,
        ) { Text(text, color = c.label, fontSize = fontSize.sp, maxLines = 1) }
    }
}

/** 正文下沿浮着的一次性提示（卡片底色、细边），右边“知道了”。 */
@Composable
internal fun EditorTip(text: String, onDismiss: () -> Unit) {
    val c = LocalGroupedColors.current
    val shape = RoundedCornerShape(Radius.Medium)
    Row(
        Modifier
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(c.cell)
            .border(1.dp, c.separator, shape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = c.label, fontSize = TypeScale.Body, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
        TextButton(text = "知道了", onClick = onDismiss)
    }
}
