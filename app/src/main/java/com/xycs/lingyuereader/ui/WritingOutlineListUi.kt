package com.xycs.lingyuereader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.OutlineRow
import com.xycs.lingyuereader.OutlineStatus
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.CheckRule
import com.xycs.lingyuereader.data.Volume
import com.xycs.lingyuereader.data.Digests
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.wrapped
import com.xycs.lingyuereader.ui.glass.PaperMenu
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.math.roundToInt

// ---------- 写作模式 v2 第 7 步：作品页的章纲（占了原来规划树的位置） ----------
//
// 目录即章纲：按卷，一章一行——状态点（未写 / 在写 / 已收尾）、章名、右边状态和字数（检查规则里有篇幅时带一根小条）、第一条要点（点了就地展开改）、
// 下面一排小标签：“收尾后改过”“可能过时”和挂的伏笔（点了去账本）。不垫卡片，左右对齐页边，行间一道细线。目录管理都在这里：卷行的“⋯”（改名、卷摘要、删除本卷），章的长按菜单（改名、交接卡、移到别卷、
// 上移、下移、撤回这一章的收尾、删除），长按再拖动调顺序（松手有“撤销”），标题右边“排序”逐章上移下移，每卷末“新的一章”。
// 拖动的那一套（[TreeDragController]、[treeDropAt]、[TreeDragGhost]）是从规划树留下来的。

/**
 * 作品页章纲上的各种操作。导航和改动照旧走 [com.xycs.lingyuereader.WritingModel]、[com.xycs.lingyuereader.WritingOutlinePage]。
 */
internal data class OutlineActions(
    val onOpenOutline: () -> Unit,
    val onToggleVolume: (String) -> Unit,
    val onOpenVolumeMenu: (Volume) -> Unit,
    val onDismissVolumeMenu: () -> Unit,
    val onRenameVolume: (Volume) -> Unit,
    val onDeleteVolume: (Volume) -> Unit,
    val onOpenChapter: (WorkChapter) -> Unit,
    val onOpenChapterMenu: (WorkChapter) -> Unit,
    val onDismissChapterMenu: () -> Unit,
    val onRenameChapter: (WorkChapter) -> Unit,
    val onMoveChapter: (WorkChapter, Int) -> Unit,
    val onDeleteChapter: (WorkChapter) -> Unit,
    val onAddChapter: (Volume) -> Unit,
    val onToggleReorder: () -> Unit,
    /** 长按菜单里的“移到别卷”：选一卷，移到那一卷末尾。只有一卷时菜单里没有这一项。 */
    val onMoveToVolume: (WorkChapter) -> Unit = {},
    /** 点章行上的伏笔标签：去故事账本的“伏笔”，筛到这一章。 */
    val onOpenLedger: (WorkChapter) -> Unit = {},
    /** 拖动松手：把这一章移到某卷的第几个（从 0 数，按去掉这一章后的那一卷算）。 */
    val onDropChapter: (WorkChapter, String, Int) -> Unit = { _, _, _ -> },
    /** 卷菜单里的“卷摘要”：看、改。 */
    val onVolumeDigest: (Volume) -> Unit = {},
    /** 有收尾记录、能撤回的章（id）：章菜单里多一项“撤回这一章的收尾”。 */
    val revertable: Set<String> = emptySet(),
    val onRevertSync: (WorkChapter) -> Unit = {},
    /** 章菜单里的“交接卡”：看、改这一章结尾交给下一章的那张卡。 */
    val onHandoff: (WorkChapter) -> Unit = {},
    /** 点要点：就地展开、收起（展开着的那一章见 [writingOutlineItems] 的 expandedId）。 */
    val onToggleExpand: (String) -> Unit = {},
    /** 改一章的要点（和写作台的要点卡是同一份）。 */
    val onPoints: (String, List<ChapterPoint>) -> Unit = { _, _ -> },
)

/** Save only stable IDs, using a Bundle-compatible list so folds survive configuration changes. */
private val treeIdsSaver = Saver<MutableState<Set<String>>, ArrayList<String>>(
    save = { ArrayList(it.value) },
    restore = { mutableStateOf(it.toSet()) },
)

@Composable
internal fun rememberWritingTreeIds(workId: String, kind: String): MutableState<Set<String>> =
    rememberSaveable(workId, kind, saver = treeIdsSaver) { mutableStateOf(emptySet()) }

// ---------- 拖动调顺序 ----------

/** 列表里一行的上下边（列表自己的坐标，像素），算落点用。[key] 是懒列表的 key。 */
internal data class TreeSlot(val key: Any, val top: Float, val bottom: Float)

/**
 * 拖到这里松手的结果：移到 [volumeId] 卷的第 [index] 个（从 0 数，按去掉被拖的那章算）。
 * 落点指示线画在 [anchor] 那一行的上边（[before]）或下边；[same] 是拖回了原位，松手什么都不改，也不画线。
 */
internal data class TreeDrop(val volumeId: String, val index: Int, val anchor: Any, val before: Boolean, val same: Boolean = false)

private fun volumeKey(id: String) = "volume:$id"
private fun addKey(id: String) = "add:$id"

/**
 * 手指在 [y] 时的落点。[slots] 是现在排在列表里的行（按顺序）；只看卷、章、“新的一章”三种行，
 * 在最上一行上面算第一行的上半，在最下一行下面算最后一行的下半。
 * - 章：上半落在它前面，下半落在它后面；
 * - “新的一章”：落到这一卷末尾；
 * - 收起的卷：落到这一卷末尾；展开的卷：下半落到卷首，上半落到上一卷末尾（第一卷落到卷首）。
 */
internal fun treeDropAt(work: Work, draggedId: String, collapsed: Set<String>, slots: List<TreeSlot>, y: Float): TreeDrop? {
    val home = work.volumeOf(draggedId) ?: return null
    val homeIndex = home.chapters.indexOfFirst { it.id == draggedId }
    val volumes = work.volumes.associateBy { it.id }
    fun without(v: Volume) = v.chapters.filterNot { it.id == draggedId }
    fun drop(v: Volume, index: Int, anchor: Any, before: Boolean) =
        TreeDrop(v.id, index, anchor, before, same = v.id == home.id && index == homeIndex)

    val rows = slots.filter { s ->
        val k = s.key as? String ?: return@filter false
        k.startsWith("volume:") || k.startsWith("add:") || work.chapter(k) != null
    }
    if (rows.isEmpty()) return null
    val slot = rows.firstOrNull { y < it.bottom } ?: rows.last()
    val upper = y < (slot.top + slot.bottom) / 2
    val key = slot.key as String
    return when {
        key.startsWith("add:") -> volumes[key.removePrefix("add:")]?.let { v -> drop(v, without(v).size, key, before = true) }
        key.startsWith("volume:") -> {
            val v = volumes[key.removePrefix("volume:")] ?: return null
            val i = work.volumes.indexOf(v)
            when {
                v.id in collapsed -> drop(v, without(v).size, key, before = false)
                upper && i > 0 -> work.volumes[i - 1].let { prev -> drop(prev, without(prev).size, key, before = true) }
                else -> drop(v, 0, key, before = false)
            }
        }
        key == draggedId -> drop(home, homeIndex, key, before = true)
        else -> {
            val v = work.volumeOf(key) ?: return null
            val i = without(v).indexOfFirst { it.id == key }
            if (upper) drop(v, i, key, before = true) else drop(v, i + 1, key, before = false)
        }
    }
}

/**
 * 章纲的拖动：长按一章、再挪开一小段（[DRAG_START]）才算拖；拖着时原位那一行变淡，一张半透明、带阴影的“浮起”的卡片跟着手指
 * （[TreeDragGhost]），落点处画一条强调色的线，拖到列表上下边缘自动滚。只长按不挪就松手，还是弹原来的长按菜单。
 * [list] 是作品页的列表；[topInset]、[bottomInset] 是被标题栏、底边盖住的那一截（像素），自动滚动从露出来的边缘算。
 */
@Stable
internal class TreeDragController(val list: LazyListState) {
    var listCoordinates: LayoutCoordinates? = null
    var topInset = 0f
    var bottomInset = 0f
    /** 正在拖的章；只按住、还没挪开时为空。 */
    var dragging by mutableStateOf<WorkChapter?>(null)
    /** 手指在列表里的 y（像素）。 */
    var pointerY by mutableFloatStateOf(0f)
    /** 手指按在那一行里的 y：浮起的卡片照这个偏移跟手。 */
    var grab by mutableFloatStateOf(0f)
    var drop by mutableStateOf<TreeDrop?>(null)
    /** 由作品页设：拿当前的作品和折叠状态算落点。 */
    var resolve: (WorkChapter, Float) -> TreeDrop? = { _, _ -> null }

    fun slots(): List<TreeSlot> {
        val info = list.layoutInfo
        return info.visibleItemsInfo.map { TreeSlot(it.key, (it.offset - info.viewportStartOffset).toFloat(), (it.offset - info.viewportStartOffset + it.size).toFloat()) }
    }

    fun update(y: Float) {
        pointerY = y
        dragging?.let { drop = resolve(it, y) }
    }

    fun end() {
        dragging = null
        drop = null
    }

    /** 手指在边缘时这一帧滚多少（负的往上）；不在边缘是 0。 */
    fun edgeStep(edge: Float, maxStep: Float): Float {
        val height = listCoordinates?.size?.height?.toFloat() ?: return 0f
        val top = topInset + edge
        val bottom = height - bottomInset - edge
        return when {
            pointerY < top -> -maxStep * ((top - pointerY) / edge).coerceIn(0.2f, 1f)
            pointerY > bottom -> maxStep * ((pointerY - bottom) / edge).coerceIn(0.2f, 1f)
            else -> 0f
        }
    }

    companion object {
        /** 长按后至少挪这么远（dp）才算拖动，防误触。 */
        const val DRAG_START = 12
        /** 离列表上下边缘这么近（dp）时自动滚。 */
        const val EDGE = 56
    }
}

/**
 * 拖着时贴着列表边缘自动滚：手指离露出来的上下边缘不到 [TreeDragController.EDGE] 时每帧滚一点，越近越快，滚完重算落点。
 * 不在边缘时不要帧，界面照常空闲。减少动效时照样滚（这是操作本身，不是动画）。
 */
@Composable
internal fun TreeDragAutoScroll(drag: TreeDragController) {
    val density = LocalDensity.current
    LaunchedEffect(drag, density) {
        val edge = with(density) { TreeDragController.EDGE.dp.toPx() }
        val maxStep = with(density) { 14.dp.toPx() }
        // 手指在边缘时每挪一下重新开始滚；滚到头了（列表滚不动）就停，不空转要帧。
        snapshotFlow { drag.pointerY.takeIf { drag.dragging != null && drag.edgeStep(edge, maxStep) != 0f } }
            .distinctUntilChanged()
            .collectLatest { y ->
                if (y == null) return@collectLatest
                while (drag.dragging != null) {
                    withFrameNanos { }
                    val step = drag.edgeStep(edge, maxStep)
                    if (step == 0f || drag.list.scrollBy(step) == 0f) break
                    drag.update(drag.pointerY)
                }
            }
    }
}

/** 拖着的那一章“浮起来”：半透明、带阴影的一行跟着手指；墨水屏、减少动效时也一样直接跟手，没有放大的动画。 */
@Composable
internal fun TreeDragGhost(drag: TreeDragController, modifier: Modifier = Modifier) {
    val chapter = drag.dragging ?: return
    val c = LocalGroupedColors.current
    Box(
        modifier
            .offset { IntOffset(0, (drag.pointerY - drag.grab).roundToInt()) }
            .padding(horizontal = 12.dp)
            .fillMaxWidth()
            .alpha(0.88f)
            .clip(RoundedCornerShape(Radius.Medium))
            .background(c.cell)
            // 拖着的那张卡不投影，描一道墨色细线浮出来。
            .border(1.dp, c.outline, RoundedCornerShape(Radius.Medium))
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(chapter.title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(drag.drop?.let { if (it.same) "在原位松手不改" else "松手移到这里" } ?: "拖到想放的位置", color = c.secondary, fontSize = TypeScale.Footnote)
            }
        }
    }
}


/** 落点指示线：强调色、2dp，画在这一行的上边或下边。 */
private fun Modifier.dropIndicator(drop: TreeDrop?, color: Color): Modifier = if (drop == null) this else drawWithContent {
    drawContent()
    val w = 2.dp.toPx()
    val y = if (drop.before) w / 2 else size.height - w / 2
    val edge = Spacing.Page.toPx()
    drawLine(color, Offset(edge, y), Offset(size.width - edge, y), w)
    drawCircle(color, 3.dp.toPx(), Offset(edge, y))
}

/** 还没读出章纲行（刚加的章、正在读）时这一章先这样显示：没正文是未写，已收尾的是已收尾，其余在写，没有要点。 */
internal fun placeholderRow(work: Work, chapter: WorkChapter): OutlineRow = OutlineRow(
    chapter.id, chapter.title, work.volumeOf(chapter.id)?.title.orEmpty(), work.chapters.indexOfFirst { it.id == chapter.id } + 1,
    points = emptyList(), saved = false,
    status = when {
        chapter.words == 0 -> OutlineStatus.UNWRITTEN
        chapter.wrapped -> OutlineStatus.WRAPPED
        else -> OutlineStatus.WRITING
    },
)

/** 一章的状态全文，读屏和排序时用：未写、在写、已收尾；收好以后又改过正文的写“已收尾 · 收尾后改过”。平时行上只写短的，后半句在下面的小标签里。 */
internal fun outlineStatusLabel(row: OutlineRow): String = row.status.label + if (row.editedAfterWrap) " · 收尾后改过" else ""

/** 状态点那一列：点的大小，和章名、要点的左边离页边多远。 */
private val StatusDot = 9.dp
internal val OutlineTextStart = Spacing.Page + StatusDot + 12.dp

/** 章纲列表里的一行：不垫卡片，里面的行左右对齐页边；[rule] 为真时上面一道细线，和上一行分开。 */
@Composable
private fun OutlineCell(rule: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalRowInset provides Spacing.Page) {
        Column(modifier.fillMaxWidth()) {
            if (rule) Hairline(Modifier.padding(horizontal = Spacing.Page))
            content()
        }
    }
}

/**
 * 作品页的章纲（目录即章纲）：“总纲”一行，然后按卷——卷行、各章、“新的一章”，最后一行操作提示。标题和右边的“排序”、“接下来 10 章”在它上面（见 [OutlineHead]）。
 * 章行都是懒列表里单独的一项，几百章也不一下子全画出来。[rows] 是章纲行（按章 id 找；还没读出来的章先按 [placeholderRow] 显示）。
 * [hasOutline] 是设定包里有没有总纲那份文档（还没读出来为空）。
 * [drag] 不为空、又不在调整模式时，长按章再拖动可以直接调顺序（见 [TreeDragController]）。
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun LazyListScope.writingOutlineItems(
    work: Work,
    rows: Map<String, OutlineRow>,
    collapsedVolumeIds: Set<String>,
    reorderMode: Boolean,
    volumeMenuId: String?,
    chapterMenuId: String?,
    expandedId: String?,
    actions: OutlineActions,
    length: CheckRule.Length? = null,
    drag: TreeDragController? = null,
    /** 分层前情（卷行上写“有卷摘要”“你改过的”）。 */
    digests: Digests? = null,
    hasOutline: Boolean? = null,
) {
    val chapters = work.chapters
    val positions = chapters.withIndex().associate { it.value.id to it.index }
    val dragOn = drag != null && !reorderMode
    item(key = "tree:outline", contentType = "tree-outline") {
        OutlineCell(rule = false, modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) {
            NavRow("总纲", value = hasOutline?.let { if (it) "总纲文档" else "还没有，点开就建" }, icon = LingYueIcons.Book, onClick = actions.onOpenOutline)
        }
    }
    work.volumes.forEach { volume ->
        val expanded = volume.id !in collapsedVolumeIds
        item(key = volumeKey(volume.id), contentType = "volume") {
            OutlineCell(rule = true, modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) {
                OutlineVolumeRow(
                    volume = volume,
                    wrapped = volume.chapters.count { it.wrapped },
                    expanded = expanded,
                    menuOpen = volumeMenuId == volume.id,
                    canDelete = work.volumes.size > 1,
                    digest = digests?.volumes?.get(volume.id)?.let { if (it.edited) TAG_EDITED else "有卷摘要" }.orEmpty(),
                    actions = actions,
                    indicator = drag?.drop?.takeIf { it.anchor == volumeKey(volume.id) && !it.same },
                )
            }
        }
        if (expanded) {
            items(volume.chapters, key = { it.id }, contentType = { "chapter" }) { chapter ->
                // 卷名和它的第一章挨着，不画线。
                OutlineCell(rule = chapter.id != volume.chapters.first().id, modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) {
                    OutlineChapterRow(
                        chapter = chapter,
                        row = rows[chapter.id] ?: placeholderRow(work, chapter),
                        reorderMode = reorderMode,
                        canMoveUp = (positions[chapter.id] ?: 0) > 0,
                        canMoveDown = (positions[chapter.id] ?: chapters.lastIndex) < chapters.lastIndex,
                        menuOpen = chapterMenuId == chapter.id,
                        canMoveVolume = work.volumes.size > 1,
                        expanded = expandedId == chapter.id,
                        length = length,
                        actions = actions,
                        drag = if (dragOn) drag else null,
                    )
                }
            }
            item(key = addKey(volume.id), contentType = "add") {
                OutlineCell(rule = volume.chapters.isNotEmpty(), modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit())) {
                    OutlineAddRow(indicator = drag?.drop?.takeIf { it.anchor == addKey(volume.id) && !it.same }) { actions.onAddChapter(volume) }
                }
            }
        }
    }
    item(key = "tree:hint", contentType = "tree-hint") {
        val c = LocalGroupedColors.current
        OutlineCell(rule = true, modifier = Modifier) {
            Text(
                if (reorderMode) "用每章右侧的箭头上移、下移，调好了点标题右边的“完成”。"
                else "点章名去写，点要点就地改（和写作台的要点卡是同一份）。长按一章弹出菜单，长按后拖动调顺序。",
                color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
                modifier = Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 12.dp, bottom = 12.dp),
            )
        }
    }
}

/** 卷行：宋体的卷名，下面章数、已收尾几章、字数、卷摘要的状况；点了折叠、展开，右边“⋯”是卷菜单（改名、卷摘要、删除本卷）。 */
@Composable
private fun OutlineVolumeRow(
    volume: Volume,
    wrapped: Int,
    expanded: Boolean,
    menuOpen: Boolean,
    canDelete: Boolean,
    actions: OutlineActions,
    indicator: TreeDrop?,
    /** 卷摘要的状况（“有卷摘要”“你改过的”，没有为空串）。 */
    digest: String,
) {
    val c = LocalGroupedColors.current
    Box(Modifier.dropIndicator(indicator, c.tint)) {
        GroupedRow(Modifier.semantics { stateDescription = if (expanded) "已展开" else "已收起" }, onClick = { actions.onToggleVolume(volume.id) }) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(volume.title, color = c.label, style = TypeScale.title, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${volume.chapters.size} 章 · 已收尾 $wrapped · ${treeWords(volume.chapters.sumOf { it.words })}" + digest.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty(),
                    color = c.secondary,
                    fontSize = TypeScale.Footnote,
                    lineHeight = TypeScale.FootnoteLine,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(if (expanded) LingYueIcons.ChevronDown else LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(16.dp))
            // 48dp 的按钮里图形只有 22dp：往外挪出那圈空，图形的右边正好对齐页边。
            Box(Modifier.offset(x = 13.dp)) {
                BarIconButton(LingYueIcons.More, "${volume.title}卷操作", { actions.onOpenVolumeMenu(volume) }, tint = c.secondary)
            }
        }
        OverlayListPopup(show = menuOpen, alignment = PopupPositionProvider.Align.End, onDismissRequest = actions.onDismissVolumeMenu) {
            PaperMenu {
                ListPopupColumn {
                    TreeMenuAction("改名", c.label) { actions.onDismissVolumeMenu(); actions.onRenameVolume(volume) }
                    TreeMenuAction("卷摘要", c.label) { actions.onDismissVolumeMenu(); actions.onVolumeDigest(volume) }
                    if (canDelete) TreeMenuAction("删除本卷", c.danger) { actions.onDismissVolumeMenu(); actions.onDeleteVolume(volume) }
                }
            }
        }
    }
}

/** 状态点：未写是空心圈，在写、已收尾是实心（颜色见 [outlineColor]）；不只靠颜色分。 */
@Composable
private fun OutlineDot(status: OutlineStatus) {
    val c = LocalGroupedColors.current
    Box(
        Modifier.size(StatusDot).then(
            if (status == OutlineStatus.UNWRITTEN) Modifier.border(1.5.dp, c.secondary, CircleShape) else Modifier.background(outlineColor(status, c), CircleShape),
        ),
    )
}

/**
 * 章行：上面一行状态点、章名，右边短的状态和字数（点了去写，长按弹菜单、再拖动调顺序）；下面第一条要点（点了就地展开逐条改）
 * 和一排小标签（[OutlinePointsBlock]）。调整模式下右边一对上下箭头，状态和字数挪到章名下面，要点收着不展开。
 */
@Composable
private fun OutlineChapterRow(
    chapter: WorkChapter,
    row: OutlineRow,
    reorderMode: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    menuOpen: Boolean,
    canMoveVolume: Boolean,
    expanded: Boolean,
    length: CheckRule.Length?,
    actions: OutlineActions,
    drag: TreeDragController?,
) {
    val c = LocalGroupedColors.current
    val dragged = drag?.dragging?.id == chapter.id
    val indicator = drag?.drop?.takeIf { it.anchor == chapter.id && !it.same }
    Box(Modifier.dropIndicator(indicator, c.tint)) {
        // 拖着的这一章原位变淡，浮起的那张卡片跟着手指（[TreeDragGhost]）。
        Column(Modifier.fillMaxWidth().graphicsLayer { alpha = if (dragged) 0.35f else 1f }) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (reorderMode) 56.dp else 44.dp)
                    .clickable(role = Role.Button) { actions.onOpenChapter(chapter) }
                    .chapterGestures(chapter, drag, actions)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "第${row.number}章「${chapter.title}」，${outlineStatusLabel(row)}，${treeWords(chapter.words)}，去写"
                        onLongClick("菜单") { actions.onOpenChapterMenu(chapter); true }
                    }
                    // 箭头的圆底离按钮边 10dp：少留一点，圆底对齐页边。
                    .padding(start = Spacing.Page, end = if (reorderMode) 10.dp else Spacing.Page, top = if (reorderMode) 4.dp else 14.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlineDot(row.status)
                Column(Modifier.weight(1f).padding(start = OutlineTextStart - Spacing.Page - StatusDot, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(chapter.title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (reorderMode) OutlineStatusText("${outlineStatusLabel(row)} · ${treeWords(chapter.words)}", if (row.editedAfterWrap) c.warning else c.secondary)
                }
                if (reorderMode) {
                    // 调整模式：每行右侧一对紧凑的上下箭头，看着小、能点 48dp；读屏念“上移第一章 雪夜”。
                    MoveArrow(up = true, enabled = canMoveUp, label = "上移${chapter.title}") { actions.onMoveChapter(chapter, -1) }
                    MoveArrow(up = false, enabled = canMoveDown, label = "下移${chapter.title}") { actions.onMoveChapter(chapter, 1) }
                } else {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        OutlineStatusText("${row.status.label} · ${treeWords(chapter.words)}", c.secondary)
                        lengthFraction(chapter.words, length)?.let { (fraction, over) ->
                            FillBar(fraction, Modifier.width(36.dp), color = if (over) c.warning else c.tint, height = 3.dp, animate = false)
                        }
                    }
                }
            }
            if (!reorderMode) OutlinePointsBlock(row, expanded, onToggle = { actions.onToggleExpand(chapter.id) }, onPoints = { actions.onPoints(chapter.id, it) },
                onPromise = { actions.onOpenLedger(chapter) })
        }
        ChapterMenuPopup(menuOpen, chapter, actions, actions.onDismissChapterMenu, canMoveVolume = canMoveVolume)
    }
}

@Composable
private fun OutlineStatusText(text: String, color: Color) =
    Text(text, color = color, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)

@Composable
private fun OutlineAddRow(indicator: TreeDrop?, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(Modifier.dropIndicator(indicator, c.tint)) {
        GroupedRow(onClick = onClick) {
            // 加号的中心和上面一列状态点对齐。
            Box(Modifier.width(StatusDot), contentAlignment = Alignment.Center) {
                Icon(LingYueIcons.Add, contentDescription = null, tint = c.tint, modifier = Modifier.requiredSize(16.dp))
            }
            Text("新的一章", color = c.tint, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.weight(1f).padding(start = OutlineTextStart - Spacing.Page - StatusDot))
        }
    }
}

/**
 * 一章的长按菜单：章纲和作品页的竖条图共用一份。弹层贴着调用处的父布局（章纲上是那一行，图上是那一条）。
 * 每项先关菜单（[onDismiss]）再做事。[canMoveVolume] 为假（只有一卷）时没有“移到别卷”。
 */
@Composable
internal fun ChapterMenuPopup(show: Boolean, chapter: WorkChapter, actions: OutlineActions, onDismiss: () -> Unit, canMoveVolume: Boolean = true) {
    val c = LocalGroupedColors.current
    OverlayListPopup(show = show, alignment = PopupPositionProvider.Align.End, onDismissRequest = onDismiss) {
        PaperMenu {
            ListPopupColumn {
                TreeMenuAction("改名", c.label) { onDismiss(); actions.onRenameChapter(chapter) }
                TreeMenuAction("交接卡", c.label) { onDismiss(); actions.onHandoff(chapter) }
                if (canMoveVolume) TreeMenuAction("移到别卷", c.label) { onDismiss(); actions.onMoveToVolume(chapter) }
                TreeMenuAction("上移", c.label) { onDismiss(); actions.onMoveChapter(chapter, -1) }
                TreeMenuAction("下移", c.label) { onDismiss(); actions.onMoveChapter(chapter, 1) }
                if (chapter.id in actions.revertable) TreeMenuAction("撤回这一章的收尾", c.label) { onDismiss(); actions.onRevertSync(chapter) }
                TreeMenuAction("删除", c.danger) { onDismiss(); actions.onDeleteChapter(chapter) }
            }
        }
    }
}

/**
 * 章节点的手势：点一下照旧（行自己的点击）；长按到时有触感，再挪开 [TreeDragController.DRAG_START] 才算拖动，
 * 没挪就松手弹出长按菜单。拖着时这一行在列表里钉住（滚出屏幕也不被回收，手势不断）；
 * 长按以后的事件在最先一轮就消费掉，点击和列表滚动都不会再接手。[drag] 为空（调整模式、没接拖动）时长按只弹菜单。
 */
@Composable
private fun Modifier.chapterGestures(chapter: WorkChapter, drag: TreeDragController?, actions: OutlineActions): Modifier {
    val haptics = LocalHapticFeedback.current
    val pinnable = LocalPinnableContainer.current
    val current by rememberUpdatedState(chapter)
    val menu by rememberUpdatedState(actions.onOpenChapterMenu)
    val dropTo by rememberUpdatedState(actions.onDropChapter)
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return this
        .onGloballyPositioned { coordinates = it }
        .pointerInput(drag) {
            val start = TreeDragController.DRAG_START.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // 等长按：先抬手是点一下，先挪开是滚动列表，都交还给原来的处理。
                val interrupted = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    var stop = false
                    while (!stop) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        stop = change == null || !change.pressed || change.isConsumed ||
                            (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                    }
                    true
                }
                if (interrupted != null) return@awaitEachGesture
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                fun inList(local: Offset): Float? {
                    val list = drag?.listCoordinates ?: return null
                    val row = coordinates ?: return null
                    if (!list.isAttached || !row.isAttached) return null
                    return list.localPositionOf(row, local).y
                }
                var moved = false
                var drop: TreeDrop? = null
                var handle: PinnableContainer.PinnedHandle? = null
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        // 长按以后的事件都在最先一轮消费：行的点击、列表的滚动都不再接手。
                        event.changes.forEach { it.consume() }
                        if (!change.pressed) break
                        if (drag == null) continue
                        val y = inList(change.position) ?: continue
                        if (!moved && abs(change.position.y - down.position.y) > start) {
                            moved = true
                            handle = pinnable?.pin()
                            drag.grab = down.position.y
                            drag.dragging = current
                        }
                        if (moved) drag.update(y)
                    }
                    drop = drag?.drop
                } finally {
                    if (moved) drag?.end()
                    handle?.release()
                }
                if (!moved) menu(current)
                else if (drop != null && !drop.same) dropTo(current, drop.volumeId, drop.index)
            }
        }
}

/**
 * 章纲标题右边的“排序”：进调整模式（拖不动的时候——读屏、手不方便——逐章上移、下移）；调整中换成朱色的“完成”，再点一下收起。
 * 读屏念“调整章节顺序”“完成调整”。
 */
@Composable
internal fun TreeReorderButton(active: Boolean, onToggle: () -> Unit) {
    val c = LocalGroupedColors.current
    val description = if (active) "完成调整" else "调整章节顺序"
    val color = if (active) c.tint else c.label
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onToggle)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick(label = description) { onToggle(); true }
            }
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(if (active) LingYueIcons.Check else LingYueIcons.Sort, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(if (active) "完成" else "排序", color = color, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, fontWeight = FontWeight.Medium)
    }
}

/** 字数小条：本章字数占目标篇幅（检查规则的上限，没有上限按下限）多少；超出上限是 true。没写篇幅规则时为空，不画。 */
internal fun lengthFraction(words: Int, length: CheckRule.Length?): Pair<Float, Boolean>? {
    if (length == null) return null
    val goal = length.max ?: length.min ?: return null
    if (goal <= 0) return null
    val over = length.max != null && words > length.max
    return (words.toFloat() / goal).coerceIn(0f, 1f) to over
}

/** 调整模式里的上移 / 下移：28dp 的圆底小箭头，能点的范围 48dp；到头了变灰、不能点。 */
@Composable
private fun MoveArrow(up: Boolean, enabled: Boolean, label: String, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
            Icon(
                LingYueIcons.ChevronDown,
                contentDescription = null,
                tint = if (enabled) c.tint else c.tertiary,
                modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = if (up) 180f else 0f },
            )
        }
    }
}

@Composable
private fun TreeMenuAction(label: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.widthIn(min = 200.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.Medium))
            .clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = color, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.weight(1f))
    }
}

/** 章行、卷行上的字数：还没写的是“空”。 */
internal fun treeWords(n: Int): String = if (n == 0) "空" else wordsText(n)
