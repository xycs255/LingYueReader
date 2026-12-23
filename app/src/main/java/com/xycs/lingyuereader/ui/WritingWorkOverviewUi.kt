package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.data.ChapterStatus
import com.xycs.lingyuereader.data.StoryDigest
import com.xycs.lingyuereader.data.Work
import com.xycs.lingyuereader.data.WorkChapter
import com.xycs.lingyuereader.data.wrapped
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/** The work page keeps one obvious route for each daily writing task. */
internal data class WritingWorkOverviewActions(
    val openChapter: (WorkChapter) -> Unit,
    val newChapter: () -> Unit,
    val openPack: () -> Unit,
    val openLedger: () -> Unit,
    val openAi: () -> Unit,
    /** 审稿：从上次读到的地方接着读。 */
    val review: () -> Unit,
    val openChanges: () -> Unit,
    val openRules: () -> Unit,
    /** 长按竖条：弹出和章纲长按一样的章节菜单。 */
    val openChapterMenu: (WorkChapter) -> Unit = {},
    /** 点书名、笔名那一块：改作品信息（书名、笔名、简介）。 */
    val editInfo: () -> Unit = {},
    /** “更多功能”里的故事至今、线索与节奏体检；体检有冷了的线时“继续写”下面也有一枚胶囊打开它。 */
    val openStory: () -> Unit = {},
    val openPulse: () -> Unit = {},
    /** 听稿：从上次的地方接着听。 */
    val listen: () -> Unit = {},
    /** 待改的一处一处过；给了章只过那一章的。 */
    val openTodo: (WorkChapter?) -> Unit = {},
)

/** 少于这么多章时作品页不画全书的竖条图：几章的时候“已收尾几章”和各状态几章写在书名旁边就够了，几根竖条加一整行图例反而显得空。 */
internal const val CHAPTER_MAP_MIN = 10

/**
 * 作品页上半页：书封区（封面、书名、笔名、字数、收尾几章、简介，点书名那一块改作品信息）、墨色的“继续写”、要处理的事（胶囊，能点）、
 * 三个入口（设定包、故事账本、写作 AI）、全书的竖条图（[CHAPTER_MAP_MIN] 章以上才有）、审稿和有待改的章；
 * 不常用的收在“更多功能”里（在本页展开）：故事至今、线索与节奏体检、变更登记、检查规则。
 * [chapterMenu] 是竖条长按弹出的菜单（和章纲同一份，见 [ChapterMenuPopup]）。
 * [unsyncedIds] 是有正文、还没收尾（或收尾以后又改过）的章，竖条上面标一个小点。
 * [story] 是故事至今（还没有为空），[pulse] 是体检的一句结果（还没算完为空），[pulseWarn] 为真时有冷了、原地踏步的（[pulseAlerts] 条）。
 * [promises] 是账本和伏笔表合起来的伏笔数（还没算完为空），故事账本下面优先写“N 条该回收”。
 */
@Composable
internal fun WritingWorkOverview(
    work: Work,
    packCount: Int?,
    ledgerCount: Int?,
    pendingChanges: Int,
    ruleCount: Int?,
    busy: Boolean,
    actions: WritingWorkOverviewActions,
    unsyncedIds: Set<String> = emptySet(),
    promises: PromiseCounts? = null,
    aiProvider: String? = null,
    todayWords: Int = 0,
    dailyGoal: Int = 0,
    mapMenuId: String? = null,
    chapterMenu: @Composable (WorkChapter) -> Unit = {},
    story: StoryDigest? = null,
    pulse: String? = null,
    pulseWarn: Boolean = false,
    /** 冷了、原地踏步的有几条：大于 0 时“继续写”下面一枚“N 条线索冷了 ›”。 */
    pulseAlerts: Int = 0,
    review: ReviewOverview = ReviewOverview(),
    /** 书封区量出来有多高（像素）：它滚过去以后顶栏换成纸色。 */
    onHeadHeight: (Int) -> Unit = {},
) {
    val c = LocalGroupedColors.current
    val chapters = work.chapters
    // 和 WritingAi.packBudget 同一个“最近写的一章”：同一毫秒存的按书里靠后的那章算。
    val lastChapter = chapters.withIndex().maxWithOrNull(compareBy({ it.value.updatedAt }, { it.index }))?.value
    var moreExpanded by rememberSaveable(work.id) { mutableStateOf(false) }
    var allTodo by rememberSaveable(work.id) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        WorkHead(work, todayWords, dailyGoal, onInfo = actions.editInfo, modifier = Modifier.onSizeChanged { onHeadHeight(it.height) })
        ContinueButton(lastChapter) { if (lastChapter == null) actions.newChapter() else actions.openChapter(lastChapter) }
        ToHandle(pendingChanges, pulseAlerts, onChanges = actions.openChanges, onPulse = actions.openPulse)
        // 三个入口下面直接写要紧的状态，不用点进去才知道。
        Row(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = Spacing.Page, top = 10.dp).height(IntrinsicSize.Min)) {
            WorkEntry("设定包", packCount?.let { if (it == 0) "还没有文档" else "$it 份文档" }, LingYueIcons.Notes, Modifier.weight(1f), first = true, onClick = actions.openPack)
            EntryDivider()
            WorkEntry("故事账本", ledgerValue(ledgerCount, promises), LingYueIcons.ListView, Modifier.weight(1f), hot = (promises?.due ?: 0) > 0, onClick = actions.openLedger)
            EntryDivider()
            WorkEntry("写作 AI", aiProvider ?: "未设置", LingYueIcons.Sparkle, Modifier.weight(1f), onClick = actions.openAi)
        }

        if (chapters.size >= CHAPTER_MAP_MIN) {
            PageHeading("全书", Modifier.padding(top = 10.dp)) {
                Text("高低是每章字数，点一条打开", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
            ChapterMap(
                work = work,
                unsyncedIds = unsyncedIds,
                menuChapterId = mapMenuId,
                onOpen = actions.openChapter,
                onLongPress = actions.openChapterMenu,
                modifier = Modifier.padding(horizontal = Spacing.Page),
                menu = chapterMenu,
            )
            ChapterMapLegend(Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 12.dp))
        }

        ReviewSection(review, enabled = !busy, onRead = actions.review, onListen = actions.listen, onTodo = { actions.openTodo(null) }, modifier = Modifier.padding(top = 14.dp))

        // 不常用的在本页展开（不跳页，用 ExpandRow）。伏笔在故事账本的“伏笔”里。
        // 故事至今、线索体检是回头看全书用的，也收在这里（以前接在目录下面，长篇要翻过几百章才找得到）；体检有冷了的线时上面另有胶囊。
        Hairline(Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 14.dp))
        PlainSection(rule = true) {
            reviewTodoRows(review, all = allTodo, onAll = { allTodo = true }, onOpen = { actions.openTodo(it) })
            row { ExpandRow("更多功能", moreExpanded, value = if (moreExpanded) null else "故事至今、体检等 4 项") { moreExpanded = !moreExpanded } }
            if (moreExpanded) {
                row { TreeStoryRow(story, actions.openStory) }
                row { TreePulseRow(pulse, pulseWarn, actions.openPulse) }
                row {
                    NavRow("变更登记", value = pendingChanges.takeIf { it > 0 }?.let { "$it 条待同步设定" }, icon = LingYueIcons.History) { actions.openChanges() }
                }
                row { NavRow("检查规则", value = ruleCount?.let { if (it == 0) "未设" else "$it 条" }, icon = LingYueIcons.Check) { actions.openRules() } }
            }
        }
    }
}

/** 伏笔有几条（[total]）、没回收的几条（[open]）、其中计划回收的章已经写到了的几条（[due]）。 */
internal data class PromiseCounts(val total: Int, val open: Int, val due: Int)

/**
 * 伏笔数：账本和设定包伏笔表合起来算（[mergeWritingForeshadows]，伏笔表里没导入账本的也算），口径同原来的伏笔页：
 * 没标已回收的算没收，其中计划回收的章不晚于写到的章（[latest]，有字的章里最大的章号）算该回收。
 */
internal fun promiseCounts(merged: List<WritingForeshadow>, latest: Int): PromiseCounts {
    val open = merged.map { it.display }.filter { !it.done }
    return PromiseCounts(merged.size, open.size, open.count { it.payoff != null && it.payoff <= latest })
}

/**
 * “故事账本”下面的一句：有该回收的伏笔先说（以前单独的“伏笔”入口上的提醒），再说没收的有几条；
 * 账本空、伏笔表也没有伏笔时才说“还没有记录”；伏笔数还没算出来时退回总条数。
 */
internal fun ledgerValue(ledgerCount: Int?, promises: PromiseCounts?): String? = when {
    promises != null && promises.due > 0 -> "${promises.due} 条该回收"
    promises != null && promises.open > 0 -> "${promises.open} 条伏笔没收"
    promises != null && promises.total > 0 -> "伏笔都收了"
    ledgerCount == 0 -> "还没有记录"
    ledgerCount != null -> "$ledgerCount 条"
    else -> null
}

/** 字数：“12.3 万字”，不到一万是“8,650 字”。 */
internal fun wordsText(words: Int): String = if (words >= 10_000) "%.1f 万字".format(words / 10_000f) else "%,d 字".format(words)

/**
 * 书名旁边说写到哪一步的一两行。有竖条图（[mapped]）时各状态几章图上看得出，只写“已收尾 34 / 共 37 章”；
 * 没有图时把没收尾的各状态也写上：只有一种接在后面，几种另起一行。
 */
internal fun workProgressLines(chapters: List<WorkChapter>, mapped: Boolean): List<String> {
    val done = "已收尾 ${chapters.count { it.wrapped }} / 共 ${chapters.size} 章"
    if (mapped) return listOf(done)
    val rest = listOf(ChapterStatus.REVISION, ChapterStatus.DRAFT, ChapterStatus.OUTLINE)
        .mapNotNull { s -> chapters.count { it.status == s }.takeIf { it > 0 }?.let { "${s.label} $it" } }
    return when (rest.size) {
        0 -> listOf(done)
        1 -> listOf("$done · ${rest[0]}")
        else -> listOf(done, rest.joinToString(" · "))
    }
}

/** 书名长过这么多字用小一号的字：封面右边一行放得下七八个大字，再长就换成一行十一二个的。 */
private const val LONG_TITLE = 7

/**
 * 作品页顶上的书封区：底色从屏幕顶上铺下来，兑一点封面的颜色。左边一本摊着的书，右边书名、笔名和“改信息”（整块能点，改作品信息）、
 * 几卷几章多少字、收尾了几章、今天写了多少；下面是简介（长的收成两行，能展开）。
 */
@Composable
private fun WorkHead(work: Work, todayWords: Int, dailyGoal: Int, onInfo: () -> Unit, modifier: Modifier = Modifier) {
    val base = LocalGroupedColors.current
    val ground = coverGround(coverTint(work.title), base)
    // 底色比纸深一点：说明用墨色，“写够了”的绿照这个底再调到够对比度。
    val c = remember(base, ground) { base.copy(secondary = base.label, tint = base.tint.readableOn(listOf(ground)), success = base.success.readableOn(listOf(ground))) }
    val chapters = work.chapters
    val finalized = chapters.count { it.wrapped }
    ProvideGroupedColorsValue(c) {
        Column(
            modifier
                .fillMaxWidth()
                // 往上多铺一截：顶栏下面、下拉时露出来的都是这个底色。
                .drawBehind { drawRect(ground, Offset(0f, -size.height), Size(size.width, size.height * 2)) }
                .padding(top = 4.dp, bottom = 20.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                BookOnDesk(96.dp) { BookCover(work.title, work.author) }
                Column(Modifier.weight(1f)) {
                    val source = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(Radius.Small))
                            .background(pressHighlight(source.collectIsPressedAsState().value))
                            .clickable(interactionSource = source, indication = null, role = Role.Button, onClickLabel = "改作品信息", onClick = onInfo)
                            .padding(bottom = 4.dp),
                    ) {
                        Text(
                            work.title, color = c.label, style = if (work.title.length > LONG_TITLE) TypeScale.title else TypeScale.pageTitle,
                            maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
                        )
                        Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (work.author.isNotBlank()) {
                                HeadLine(work.author, Modifier.weight(1f, fill = false).padding(end = 12.dp), maxLines = 1)
                            }
                            HeadLine("改信息")
                            Icon(LingYueIcons.Write, contentDescription = null, tint = c.label, modifier = Modifier.padding(start = 6.dp).size(14.dp))
                        }
                    }
                    HeadLine("${work.volumes.size} 卷 · ${chapters.size} 章 · ${wordsText(work.words)}")
                    workProgressLines(chapters, mapped = chapters.size >= CHAPTER_MAP_MIN).forEachIndexed { i, line ->
                        HeadLine(
                            line,
                            if (i > 0) Modifier else Modifier.semantics {
                                contentDescription = "共 ${wordsText(work.words)}，$line"
                                progressBarRangeInfo = ProgressBarRangeInfo(if (chapters.isEmpty()) 0f else finalized.toFloat() / chapters.size, 0f..1f)
                            },
                        )
                    }
                    if (dailyGoal > 0) {
                        val today = "今天写了 ${exactWords(todayWords)} · 目标 ${"%,d".format(dailyGoal)}"
                        HeadLine(today, color = if (todayWords >= dailyGoal) c.success else c.label)
                    }
                }
            }
            if (work.synopsis.isNotBlank()) FooterText(work.synopsis, Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 16.dp))
        }
    }
}

@Composable
private fun HeadLine(text: String, modifier: Modifier = Modifier, color: Color = LocalGroupedColors.current.label, maxLines: Int = 2) {
    Text(text, color = color, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = maxLines, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** 作品页唯一的墨色主按钮：接着写最近写的那一章，下面写着章名；还没有章时是“新的一章”。 */
@Composable
private fun ContinueButton(chapter: WorkChapter?, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier
            .padding(start = Spacing.Page, end = Spacing.Page, top = 16.dp)
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .pressScale(source, 0.98f)
            .clip(RoundedCornerShape(Radius.Large))
            .background(c.ink)
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(LingYueIcons.Write, contentDescription = null, tint = c.onInk, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(if (chapter == null) "新的一章" else "继续写", color = c.onInk, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium)
            Text(
                chapter?.title ?: "还没有章", color = c.onInk.copy(alpha = 0.86f), fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.onInk, modifier = Modifier.size(18.dp))
    }
}

/** 等着处理的事，一件一枚朱浅的胶囊：待同步设定打开变更登记，线索冷了打开体检表。都没有时不占地方。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToHandle(pendingChanges: Int, pulseAlerts: Int, onChanges: () -> Unit, onPulse: () -> Unit) {
    if (pendingChanges <= 0 && pulseAlerts <= 0) return
    FlowRow(Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pendingChanges > 0) HandlePill("$pendingChanges 条待同步设定 ›", onChanges)
        if (pulseAlerts > 0) HandlePill("$pulseAlerts 条线索冷了 ›", onPulse)
    }
}

/** 比 [PillButton] 小一号的胶囊：紧挨着主按钮，不和它抢；看着 30dp 高，能点 44dp。 */
@Composable
private fun HandlePill(label: String, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.heightIn(min = 44.dp).clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, fontWeight = FontWeight.Medium, maxLines = 1,
            modifier = Modifier.pressScale(source, 0.95f).clip(Radius.Full).background(c.accentSoft).padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

/** 三个入口之间的竖细线。 */
@Composable
private fun EntryDivider() = Box(Modifier.width(Spacing.Hairline).fillMaxHeight().background(LocalGroupedColors.current.separator))

/** 一排三个的入口：图标、名字、要紧的状态（[hot] 为真时用朱色，是等着处理的）；读屏把名字和状态连成一句念。 */
@Composable
private fun WorkEntry(
    title: String, value: String?, icon: ImageVector, modifier: Modifier = Modifier, first: Boolean = false, hot: Boolean = false, onClick: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val source = remember { MutableInteractionSource() }
    Column(
        modifier
            .fillMaxHeight()
            .background(pressHighlight(source.collectIsPressedAsState().value))
            .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            // 第一个贴着页边，后两个离竖线一截。
            .padding(start = if (first) 0.dp else 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = c.label, modifier = Modifier.size(22.dp))
        Text(
            title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp),
        )
        if (value != null) {
            Text(value, color = if (hot) c.tint else c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
