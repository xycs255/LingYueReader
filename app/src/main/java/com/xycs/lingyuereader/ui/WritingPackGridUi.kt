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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.ai.ContextPart
import com.xycs.lingyuereader.data.BudgetMiss
import com.xycs.lingyuereader.data.PackBudget
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.PackKindStat
import com.xycs.lingyuereader.ui.glass.GlassDialog
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/**
 * 每类设定文档的图标：十三类各不相同（图标见 docs/icons.md），墨水屏、色弱下靠图标和名字分，不只靠颜色。
 */
internal fun packKindIcon(kind: PackKind): ImageVector = when (kind) {
    PackKind.INSTRUCTION -> LingYueIcons.Info
    PackKind.OUTLINE -> LingYueIcons.Book
    PackKind.INVARIANT -> LingYueIcons.Lock
    PackKind.VOLUME -> LingYueIcons.ListView
    PackKind.CANON -> LingYueIcons.MapFold
    PackKind.CHARACTER -> LingYueIcons.ContactsCircle
    PackKind.AWARENESS -> LingYueIcons.Preview
    PackKind.FORESHADOW -> LingYueIcons.Flag
    PackKind.STYLE -> LingYueIcons.Write
    PackKind.VOICE -> LingYueIcons.Chat
    PackKind.RULES -> LingYueIcons.Check
    PackKind.TECHNIQUE -> LingYueIcons.Bulb
    PackKind.REFERENCE -> LingYueIcons.Folder
}

/**
 * 每类的分类色（[CategoryTone]）：意思相近的几类同一个色系——说明用强调色，纲用蓝，硬事实用提醒色，
 * 人物与语气用紫，知情与伏笔这类表格用青，写法用成功色，杂项资料用次要色。
 */
internal fun packKindTone(kind: PackKind): CategoryTone = when (kind) {
    PackKind.INSTRUCTION -> CategoryTone.TINT
    PackKind.OUTLINE, PackKind.VOLUME -> CategoryTone.BLUE
    PackKind.INVARIANT, PackKind.CANON -> CategoryTone.WARNING
    PackKind.CHARACTER, PackKind.VOICE -> CategoryTone.PURPLE
    PackKind.AWARENESS, PackKind.FORESHADOW -> CategoryTone.CYAN
    PackKind.STYLE, PackKind.RULES, PackKind.TECHNIQUE -> CategoryTone.SUCCESS
    PackKind.REFERENCE -> CategoryTone.NEUTRAL
}

internal fun packKindColor(kind: PackKind?, c: GroupedColors): Color =
    kind?.let { categoryColor(packKindTone(it), c) } ?: c.tertiary

/** 字数给人看：空、几百字、几千字、几万字。 */
internal fun packWords(words: Int): String = when {
    words == 0 -> "空"
    words >= 10_000 -> "%.1f 万字".format(words / 10_000f)
    else -> "$words 字"
}

/**
 * 设定包的分类格：有文档的类一类一张彩色小卡片（[StatTile]），写着几份、多少字，右上“常用 / 按需”；最后一格“新建”。
 * 还空着的类收进下面的“其余 N 类”（[othersOpen] 时展开成同样的格子，空的不挂“常用 / 按需”）：
 * 以前十三格全排出来，空格也挂着小标签，一屏十几个“常用”，看不出哪几类真有东西。
 * 点有文档的一类只看这一类（再点一次看全部），点空的一类新建这一类的文档，点“新建”先选类。
 */
@Composable
internal fun PackKindGrid(
    stats: List<PackKindStat>,
    selected: PackKind?,
    othersOpen: Boolean,
    onToggleOthers: () -> Unit,
    onNew: () -> Unit,
    onPick: (PackKindStat) -> Unit,
) {
    val c = LocalGroupedColors.current
    val filled = stats.filter { !it.empty }
    val empty = stats.filter { it.empty }
    @Composable
    fun KindTile(s: PackKindStat, modifier: Modifier) = StatTile(
        title = s.kind.label,
        icon = packKindIcon(s.kind),
        color = packKindColor(s.kind, c),
        lines = if (s.empty) listOf("空 · 点了新建") else listOf("${s.docs} 份 · ${packWords(s.words)}"),
        badge = packKindBadge(s),
        selected = s.kind == selected,
        dimmed = s.empty,
        description = packKindDescription(s),
        modifier = modifier,
    ) { onPick(s) }
    Column {
        AdaptiveTileGrid(filled.size + 1, Modifier.padding(horizontal = 12.dp)) { i, modifier ->
            if (i < filled.size) KindTile(filled[i], modifier)
            else StatTile(
                title = "新建",
                icon = LingYueIcons.Add,
                color = c.tint,
                lines = listOf("先选一类"),
                description = "新建文档，先选一类",
                modifier = modifier,
                onClick = onNew,
            )
        }
        if (empty.isNotEmpty()) {
            GroupedSection(Modifier.padding(top = 10.dp)) {
                row { ExpandRow("其余 ${empty.size} 类", othersOpen, value = if (othersOpen) null else "还空着") { onToggleOthers() } }
            }
            if (othersOpen) {
                AdaptiveTileGrid(empty.size, Modifier.padding(horizontal = 12.dp)) { i, modifier -> KindTile(empty[i], modifier) }
            }
        }
    }
}

/** “AI 每次带多少”条上一块的颜色：按发出去的那一块分（写法、设定、状态、前情各一色，任务、正文这些用次要色）。 */
internal fun contextPartColor(part: ContextPart, c: GroupedColors): Color = when (part) {
    ContextPart.METHOD -> categoryColor(CategoryTone.SUCCESS, c)
    ContextPart.SETTING -> categoryColor(CategoryTone.WARNING, c)
    ContextPart.STATE -> categoryColor(CategoryTone.CYAN, c)
    ContextPart.PAST -> categoryColor(CategoryTone.BLUE, c)
    ContextPart.POINTS, ContextPart.POINT, ContextPart.ASK -> categoryColor(CategoryTone.TINT, c)
    ContextPart.TASK, ContextPart.TEXT -> c.tertiary
}

/** “资料上限”的说法：自动是按模型的上下文算。 */
internal fun materialLimitLabel(limit: Int?): String = limit?.let { packWords(it) } ?: "自动（按模型）"

/** 省掉的一份文档给人看的一句。 */
internal fun missReason(m: BudgetMiss): String =
    (if (m.whole) "一节都没带上" else "省掉了 ${m.sections} 节") + "（${packWords(m.chars)}）：放不下，按轻重先省了和本章沾边少的。" +
        "要多带，调大“资料上限”，或把这份精简、拆细（一节一个标题）。"

/**
 * 顶上“AI 每次带多少”：按最近写的一章组装一次写作台“写下一个要点”的请求（和写作台真发的同一套，见 [PackBudget]），
 * 写法、设定、状态、前情一共多少字、约多少 token，按块分段的一根条（[SegmentBar]）和图例；放不下省掉了的设定包文档用删除色写一行。
 * 整张能点，点开看明细（[PackBudgetDialog]）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PackBudgetRow(budget: PackBudget?, error: String?, onOpen: () -> Unit) {
    val c = LocalGroupedColors.current
    val source = androidx.compose.runtime.remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    if (budget == null) {
        if (error != null) ErrorText("算不出 AI 每次带多少：$error", Modifier.padding(16.dp)) else LoadingRow("正在算 AI 每次带多少……")
        return
    }
    val sections = budget.sections.filter { it.part.system }
    val misses = budget.misses
    val describe = buildString {
        append("写正文每次带资料 ${packWords(budget.materialChars)}")
        budget.chapterTitle?.let { append("，按「$it」算") }
        if (sections.isNotEmpty()) append("：").append(sections.joinToString("，") { "${it.part.title} ${packWords(it.chars)}" })
        if (budget.record != null) append("。整个请求约 ${budget.inputTokens} token，最多 ${budget.budgetTokens}")
        budget.materialLimit?.let { append("，资料上限 ${packWords(it)}") }
        if (misses.isNotEmpty()) append("。${misses.size} 份设定放不下，省掉了一部分")
        append("。点开看明细")
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(pressHighlight(pressed))
            .clickable(interactionSource = source, indication = null, onClick = onOpen)
            .clearAndSetSemantics {
                contentDescription = describe
                role = Role.Button
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("写正文每次带资料 ${packWords(budget.materialChars)}", color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.SemiBold)
                Text(budget.chapterTitle?.let { "按「$it」写下一个要点算 · 和写作台发的同一套" } ?: "还没有章：写了第一章再算", color = c.secondary,
                    fontSize = TypeScale.Footnote, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.padding(start = 4.dp).size(16.dp))
        }
        if (sections.isNotEmpty()) {
            SegmentBar(sections.map { it.chars to contextPartColor(it.part, c) }, description = "")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                sections.forEach { LegendDot(it.part.title, packWords(it.chars), contextPartColor(it.part, c)) }
            }
        }
        if (budget.record != null) LimitLine("整个请求", "约 ${budget.inputTokens} / 最多 ${budget.budgetTokens} token", budget.inputTokens, budget.budgetTokens)
        budget.materialLimit?.let { LimitLine("资料上限", "${packWords(budget.materialChars)} / ${packWords(it)}", budget.materialChars, it) }
        if (misses.isNotEmpty()) {
            Text("${misses.size} 份设定放不下，省掉了一部分 · 点开看是哪几份", color = c.destructive, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
        }
    }
}

/** 图例里的一项：分类色小圆点、名字、字数。 */
@Composable
private fun LegendDot(label: String, value: String, color: Color) {
    val c = LocalGroupedColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(4.dp))
        Text("$label $value", color = c.secondary, fontSize = TypeScale.Footnote, maxLines = 1)
    }
}

/** 一样东西用了多少、上限多少：名字和 [value] 一行，下面一根细条；到了上限的九成五用提醒色。 */
@Composable
private fun LimitLine(label: String, value: String, used: Int, limit: Int) {
    val c = LocalGroupedColors.current
    val fraction = if (limit <= 0) 0f else used.toFloat() / limit
    val full = fraction >= 0.95f
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row {
            Text(label, color = c.secondary, fontSize = TypeScale.Footnote, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, color = if (full) c.warning else c.secondary, fontSize = TypeScale.Footnote, maxLines = 1)
        }
        FillBar(fraction, Modifier.fillMaxWidth(), color = if (full) c.warning else c.tint, animate = false)
    }
}

/**
 * “AI 每次带多少”的明细：放不下省掉的设定包文档列在最前面（删除色）并说清为什么；然后是发出去的各块各多少字、约多少 token
 * （和写作台那次“AI 收到了什么”是同一套组装），对 AI 隐藏的、不沾边没带的各几样，最后是预算和资料上限是什么。
 * 左键“去调上限”进“写作 AI”（资料上限），右键“好”。
 */
@Composable
internal fun PackBudgetDialog(budget: PackBudget, onDismiss: () -> Unit, onSettings: () -> Unit) {
    GlassDialog(
        show = true,
        title = "AI 每次带多少",
        summary = budget.chapterTitle?.let { "按「$it」写下一个要点算（光标在章末）：和写作台真发的是同一套组装，只是不发出去" }
            ?: "作品还没有章，写了第一章再算",
        onDismissRequest = onDismiss,
    ) {
        val c = LocalGroupedColors.current
        val r = budget.record
        Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // 放不下的最要紧，放在最前面。
            if (budget.misses.isNotEmpty()) {
                Text("放不下、省掉了一部分的 ${budget.misses.size} 份", color = c.destructive, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium)
                budget.misses.forEach { m -> MissLine(m) }
            }
            if (r != null) {
                DialogSectionLabel("发出去的，约 ${r.inputTokens} token", if (budget.misses.isEmpty()) Modifier else Modifier.padding(top = 8.dp))
                r.sections.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 28.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(contextPartColor(s.part, c)))
                        Text(s.part.title, color = c.label, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f).padding(start = 8.dp))
                        Text("${packWords(s.chars)} · 约 ${s.tokens} token", color = c.secondary, fontSize = TypeScale.Caption)
                    }
                }
                val left = listOfNotNull(
                    "对 AI 隐藏的 ${r.hidden.size} 样".takeIf { r.hidden.isNotEmpty() },
                    "和这一章不沾边、没带的 ${r.skipped.size} 样".takeIf { r.skipped.isNotEmpty() },
                    "放不下省掉的 ${r.trimmed.size} 样".takeIf { r.trimmed.isNotEmpty() },
                )
                if (left.isNotEmpty()) {
                    Text(left.joinToString("，") + "。写作台每一次的“AI 收到了什么”里能看是哪几样。", color = c.secondary,
                        fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                }
                DialogSectionLabel("上限", Modifier.padding(top = 8.dp))
                Text(
                    "整个请求最多约 ${r.budget.input} token（按模型的上下文算：四分之一，8000 到 40000；本机模型 3000）。" +
                        "资料上限：${materialLimitLabel(budget.materialLimit)}，管写法、设定、状态、前情这四层，现在 ${packWords(budget.materialChars)}。" +
                        "放不下时按轻重先省沾边少的；本章要点、任务、禁用套话不省。",
                    color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine,
                )
            }
        }
        DialogButtons(onDismiss = onSettings, dismissText = "去调上限", onConfirm = onDismiss, confirmText = "好")
    }
}

@Composable
private fun MissLine(m: BudgetMiss) {
    val c = LocalGroupedColors.current
    Column(Modifier.padding(vertical = 4.dp)) {
        Text(
            (if (m.whole) "整份没带 · " else "省掉一部分 · ") + m.title,
            color = c.destructive, fontSize = TypeScale.Caption, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Text(missReason(m), color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
}

/** 放不下的文档在列表里挂的标签：一节都没带上的“放不下”，省掉一部分的“截短”（都用删除色）。按文档标题对。 */
internal fun missTags(budget: PackBudget?): Map<String, String> = budget?.misses.orEmpty()
    .associate { it.title to if (it.whole) "放不下" else "截短" }

/** 分类格右上的小标记：有文档的类写“常用 / 按需”；空的类不挂（以前一屏十几个空格子都挂着“常用”）。 */
internal fun packKindBadge(s: PackKindStat): String? = s.mode.takeIf { !s.empty }

/** 一类卡片的读屏文字：名字、几份、多少字、常用还是按需；空的说点了新建。 */
internal fun packKindDescription(s: PackKindStat): String =
    if (s.empty) "${s.kind.label}，还没有文档，点了新建" else "${s.kind.label}，${s.docs} 份，${packWords(s.words)}，${s.mode}"
