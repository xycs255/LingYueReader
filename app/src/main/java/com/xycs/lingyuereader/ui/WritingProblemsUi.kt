package com.xycs.lingyuereader.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.ai.SuggestKind
import com.xycs.lingyuereader.data.AiCliche
import com.xycs.lingyuereader.data.HoldIssue
import com.xycs.lingyuereader.data.Monotony
import com.xycs.lingyuereader.data.RepeatPhrase
import com.xycs.lingyuereader.data.RepeatReport
import com.xycs.lingyuereader.data.RepeatScan
import com.xycs.lingyuereader.data.ReviewMark
import com.xycs.lingyuereader.data.ReviewMarks
import com.xycs.lingyuereader.data.RuleHit
import com.xycs.lingyuereader.data.RuleReport
import top.yukonga.miuix.kmp.basic.Text

// ---------- 编辑器里的“问题”面板 ----------

/** 问题面板顶上的筛选：全部，和问题的几个来源。 */
internal enum class ProblemFilter(val label: String) {
    ALL("全部"),
    /** 审稿时自己记下、还没改的。 */
    REVIEW("待改"),
    /** 设定包里检查规则的命中（本机算）。 */
    RULE("规则"),
    /** 内置 AI 腔清单和我的黑名单的命中（本机算），一处算一条。 */
    CLICHE("AI 腔"),
    /** 本机对账查出来的事实问题：数值与持有前后对不上、一件东西同时在两个人手里（[com.xycs.lingyuereader.data.Holdings]）。 */
    FACT("事实"),
    /** 本书高频说法、句式单调（本机算，最近十章的叙述）：只是提醒，单开一组。 */
    REPEAT("本书高频"),
}

/**
 * 问题面板里的一条。各个来源各自原有的数据，不另算一遍：规则、AI 腔来自本机检查的结果，本书高频、事实也是本机算的。
 * 以前的“建议”（写作建议、去 AI 腔的改法、AI 腔审读）删了（写作模式 v2 第 7 步）：要 AI 看稿用写作台的体检。
 */
internal sealed interface Problem {
    val filter: ProblemFilter
    /** 列表里认这一条用的（正文一改位置就变，不拿位置认）。 */
    val key: Any
    /** 排序用：在正文里的位置；整章的（字数不够这类）排最前，找不到原句的排最后。 */
    val order: Int

    /** 审稿时记下的一处待改。 */
    data class Review(val mark: ReviewMark, val range: IntRange) : Problem {
        override val filter get() = ProblemFilter.REVIEW
        override val key: Any get() = "review" to mark.id
        override val order get() = range.first
    }

    /** 一条检查规则：可能有几处，也可能没有位置（字数、对白占比这类整章的）。 */
    data class Rule(val hit: RuleHit) : Problem {
        override val filter get() = ProblemFilter.RULE
        override val key: Any get() = "rule" to hit.key
        override val order get() = hit.ranges.firstOrNull()?.first ?: -1
    }

    /** 一处 AI 腔（内置清单或我的黑名单）：[nth] 是这条规则的第几处。 */
    data class Cliche(val hit: RuleHit, val range: IntRange, val nth: Int) : Problem {
        override val filter get() = ProblemFilter.CLICHE
        override val key: Any get() = Triple("cliche", hit.key, nth)
        override val order get() = range.first
    }

    /** 本书高频的一个说法：最近几章叙述里反复出现的。 */
    data class Repeat(val phrase: RepeatPhrase) : Problem {
        override val filter get() = ProblemFilter.REPEAT
        override val key: Any get() = phrase.key
        override val order get() = phrase.here.firstOrNull()?.first ?: Int.MAX_VALUE
    }

    /** 当前这一章的一处句式单调（句长太齐、段首重复、他她开头太多）。整章的排最前。 */
    data class Mono(val mono: Monotony) : Problem {
        override val filter get() = ProblemFilter.REPEAT
        override val key: Any get() = mono.key + mono.ranges.firstOrNull()?.first
        override val order get() = mono.ranges.firstOrNull()?.first ?: -1
    }

    /** 数值与持有对账的一处：两条账本记录对不上。[at] 是这一章那一条原句的位置（不在这一章、找不到为空）。 */
    data class Hold(val issue: HoldIssue, val at: Int?) : Problem {
        override val filter get() = ProblemFilter.FACT
        override val key: Any get() = issue.key
        override val order get() = at ?: Int.MAX_VALUE
    }
}

/**
 * 本章所有的问题，按在正文里的先后排（同一处按待改、规则、AI 腔、事实、本书高频）。
 * [report] 是本机检查（检查规则加 AI 腔、黑名单）的结果。
 */
internal fun collectProblems(text: String, report: RuleReport?, repeats: RepeatReport? = null, holds: List<HoldIssue> = emptyList(), reviews: List<Pair<ReviewMark, IntRange>> = emptyList()): List<Problem> {
    val out = mutableListOf<Problem>()
    reviews.forEach { (mark, range) -> out += Problem.Review(mark, range) }
    report?.hits.orEmpty().forEach { h ->
        if (AiCliche.isVoice(h)) h.ranges.forEachIndexed { i, r -> out += Problem.Cliche(h, r, i) }
        else out += Problem.Rule(h)
    }
    repeats?.phrases.orEmpty().forEach { out += Problem.Repeat(it) }
    repeats?.monotony.orEmpty().forEach { out += Problem.Mono(it) }
    holds.forEach { h ->
        val at = listOf(h.second, h.first).firstNotNullOfOrNull { e -> e.quote.takeIf { it.isNotBlank() }?.let { q -> text.indexOf(q).takeIf { it >= 0 } } }
        out += Problem.Hold(h, at)
    }
    // 列表按键认条目，键重复 LazyColumn 直接闪退：上面几个来源各自已经去了重，这里再兜一次（旧盘上的、以后新加的来源）。
    return out.distinctBy { it.key }.sortedWith(compareBy({ it.order }, { it.filter.ordinal }))
}

/** 每类几条（[ProblemFilter.ALL] 是合计）。 */
internal fun problemCounts(problems: List<Problem>): Map<ProblemFilter, Int> =
    ProblemFilter.entries.associateWith { f -> if (f == ProblemFilter.ALL) problems.size else problems.count { it.filter == f } }

/** 问题面板里各类能做的事：都是现有的操作，面板只是汇总的入口。 */
internal class ProblemActions(
    /** 规则、AI 腔：选中正文里的这一处（规则有几处时依次选下一处）。 */
    val jump: (RuleHit, IntRange?) -> Unit,
    /** AI 腔：这处原文加进我的黑名单。 */
    val ban: (String) -> Unit,
    /** 本书高频、句式单调：选中正文里的这一处、以后不再提（记进改稿学习的“不再提”）。 */
    val jumpRange: (IntRange) -> Unit = {},
    val dismissRepeat: (String) -> Unit = {},
    /** 事实：选中原句。 */
    val jumpQuote: (String) -> Unit = {},
    /** 事实（对账）：去账本看那两条。 */
    val openLedger: () -> Unit = {},
    /** 待改：选中那一句自己改，或（[byAi]）让 AI 改。 */
    val fixReview: (mark: ReviewMark, byAi: Boolean) -> Unit = { _, _ -> },
    /** 待改：这样就好，不改了。 */
    val dropReview: (ReviewMark) -> Unit = {},
)

/**
 * 编辑器里的“问题”面板：审稿时自己记的待改、本章本机查出来的问题都列在这里——检查规则、AI 腔、本书高频、对账查出来的事实问题。
 * 顶上按来源筛选（带条数，没有的类不显示），每条带类别标签、原文和说明，以及这一类原有的操作。
 * 正文里的标记和光标落上去时的规则条照旧，这里是汇总。
 */
@Composable
internal fun ProblemsPanel(
    problems: List<Problem>,
    filter: ProblemFilter,
    onFilter: (ProblemFilter) -> Unit,
    text: String,
    report: RuleReport?,
    hasRules: Boolean,
    actions: ProblemActions,
    onClose: () -> Unit,
    onOpenRules: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val counts = problemCounts(problems)
    // 没有的类不显示；正在看的那类改完了（0 条）也留着，免得筛选一下跳走。
    val shown = ProblemFilter.entries.filter { it == ProblemFilter.ALL || it == filter || (counts[it] ?: 0) > 0 }
    val list = if (filter == ProblemFilter.ALL) problems else problems.filter { it.filter == filter }
    // 底下一排：规则下“管理规则”。
    InlinePanel(
        "问题",
        onClose = onClose,
        closeLabel = "收起",
        actions = if (filter != ProblemFilter.RULE) null else {
            { PillButton("管理规则", onOpenRules) }
        },
    ) {
        if (shown.size > 2 || filter != ProblemFilter.ALL) {
            SegmentedControl(
                shown.map { f -> f to "${f.label} ${counts[f] ?: 0}" },
                filter,
                modifier = Modifier.padding(bottom = 2.dp),
                onSelect = onFilter,
            )
        }
        // 各筛选下的一行说明：规则下是本章统计。
        if (filter == ProblemFilter.RULE && report != null) {
            Text(statsLine(report.stats), color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(vertical = 2.dp))
        }
        if (filter == ProblemFilter.REPEAT) {
            Text(
                "最近 ${RepeatScan.WINDOW} 章的叙述里反复出现的说法和本章的句式，本机算；对白不查，人名地名不算。只是提醒，觉得没问题就点“不再提”。",
                color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        if (filter == ProblemFilter.FACT) {
            Text(
                "故事账本里“数值与持有”本机对账：同一项上一次的期末要等于这一次的期初，一件东西同一时间只在一个人手里。改正文或改账本都行。",
                color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(vertical = 2.dp),
            )
        }
        AnimatedContent(list.isEmpty(), transitionSpec = { Motion.fadeThrough() using null }, label = "problemsEmpty") { empty ->
            if (empty) {
                val note = when {
                    filter == ProblemFilter.RULE && !hasRules ->
                        "还没有检查规则。在设定包里写一份“检查规则”，比如篇幅、口头禅每章至多几次、禁用词，灵阅就能逐章检查。"
                    filter == ProblemFilter.RULE && report == null -> null
                    problems.isEmpty() -> "没有问题。"
                    else -> "这一类都处理了。"
                }
                if (note == null && filter == ProblemFilter.RULE) PanelBusy("正在检查……", Modifier.padding(vertical = 8.dp))
                else if (note != null) {
                    Text(note, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(vertical = 8.dp))
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
                    items(list, key = { it.key }) { p ->
                        ProblemRow(p, text, actions, Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()))
                    }
                }
            }
        }
    }
}

/** 问题面板的一条：类别标签和原文（或改法）一行，下面灰色的说明，再下面这一类的几个操作。 */
@Composable
private fun ProblemRow(p: Problem, text: String, actions: ProblemActions, modifier: Modifier = Modifier) {
    if (p is Problem.Review) return ReviewProblemRow(p, text, actions, modifier)
    val c = LocalGroupedColors.current
    fun quote(r: IntRange?): String? = r?.takeIf { it.first >= 0 && it.last < text.length }?.let { text.substring(it.first, it.last + 1) }
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            when (p) {
                is Problem.Rule -> Tag("规则", c.warning)
                is Problem.Review -> Unit
                is Problem.Cliche -> Tag(if (AiCliche.isBanned(p.hit)) AiCliche.BANNED_DOC else "AI 腔", suggestColor(SuggestKind.CLICHE.name, c))
                is Problem.Repeat -> Tag(ProblemFilter.REPEAT.label, categoryColor(CategoryTone.PURPLE, c))
                is Problem.Mono -> Tag(p.mono.kind.label, categoryColor(CategoryTone.PURPLE, c))
                is Problem.Hold -> Tag(ProblemFilter.FACT.label, suggestColor(SuggestKind.CANON.name, c))
            }
            val head: AnnotatedString = when (p) {
                is Problem.Review -> AnnotatedString("")
                is Problem.Rule -> AnnotatedString(p.hit.message)
                is Problem.Cliche -> AnnotatedString(quote(p.range)?.let { "「$it」" } ?: p.hit.message)
                is Problem.Repeat -> AnnotatedString("「${p.phrase.phrase}」近 ${RepeatScan.WINDOW} 章 ${p.phrase.total} 次")
                is Problem.Mono -> AnnotatedString(p.mono.message)
                is Problem.Hold -> AnnotatedString(p.issue.title)
            }
            Text(head, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
        }
        val detail = when (p) {
            is Problem.Review -> null
            // 规则的说明里已经带着原文（“「没抬头」1 处，不用”）时不再重复。
            is Problem.Rule -> p.hit.ranges.firstOrNull()?.let(::quote)?.takeIf { "「$it」" !in p.hit.message }
                ?.let { "「$it」" + if (p.hit.ranges.size > 1) " 等 ${p.hit.ranges.size} 处" else "" }
            is Problem.Cliche -> p.hit.message.takeIf { quote(p.range) != null }
            is Problem.Repeat -> "分布在：" + p.phrase.spread.joinToString("、") { (t, n) -> "$t $n 次" }
            is Problem.Mono -> null
            // 两处原句都给：哪一章怎么写的。
            is Problem.Hold -> listOf(p.issue.first, p.issue.second).joinToString("\n") { e ->
                (e.from?.let { "第 $it 章" } ?: "开头") + "：" + (e.quote.takeIf { it.isNotBlank() }?.let { "「$it」" } ?: "（没有原句）")
            }
        }
        if (detail != null) {
            Text(detail, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (p) {
                is Problem.Review -> Unit
                is Problem.Rule -> if (p.hit.ranges.isNotEmpty()) PillButton("跳到位置", { actions.jump(p.hit, null) })
                is Problem.Cliche -> {
                    PillButton("跳到位置", { actions.jump(p.hit, p.range) })
                    // 内置清单的命中才能加黑名单（黑名单里的已经在了）；原文 2–20 字。
                    val phrase = quote(p.range)?.takeIf { p.hit.rule.source.doc == AiCliche.DOC }?.let(AiCliche::bannable)
                    if (phrase != null) PillButton("以后都不要", { actions.ban(phrase) })
                }
                is Problem.Repeat -> {
                    val here = p.phrase.here
                    if (here.isNotEmpty()) PillButton("跳到位置", { actions.jumpRange(here.first()) })
                    PillButton("加进黑名单", { actions.ban(p.phrase.phrase) }, style = PillStyle.Tinted)
                    PillButton("不再提", { actions.dismissRepeat(p.phrase.key) })
                }
                is Problem.Mono -> {
                    p.mono.ranges.firstOrNull()?.let { r -> PillButton("跳到位置", { actions.jumpRange(r) }) }
                    PillButton("不再提", { actions.dismissRepeat(p.mono.key) })
                }
                is Problem.Hold -> {
                    val q = listOf(p.issue.second, p.issue.first).map { it.quote }.firstOrNull { it.isNotBlank() && p.at != null && it in text }
                    if (q != null) PillButton("跳到原文", { actions.jumpQuote(q) })
                    PillButton("去账本", { actions.openLedger() })
                }
            }
        }
    }
}

/** 一处待改：那一句（宋体），哪儿不对、什么时候怎么记的，去改 / AI 改 / 不改。 */
@Composable
private fun ReviewProblemRow(p: Problem.Review, text: String, actions: ProblemActions, modifier: Modifier) {
    val c = LocalGroupedColors.current
    // 刚打了字、位置还没重算时用记下的原句。
    val line = p.mark.quote.takeIf { p.range.last >= text.length } ?: text.substring(p.range)
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(line.replace("**", "").trim(), color = c.label, fontFamily = Fonts.Song, fontSize = TypeScale.Prose, lineHeight = TypeScale.HeadlineLine, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(
            listOf(p.mark.why, remember(p.mark) { ReviewMarks.whenNoted(p.mark, System.currentTimeMillis()) }).filter { it.isNotBlank() }.joinToString(" · "),
            color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(top = 2.dp),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("去改", { actions.fixReview(p.mark, false) }, style = PillStyle.Tinted)
            PillButton("AI 改", { actions.fixReview(p.mark, true) })
            PillButton("不改", { actions.dropReview(p.mark) })
        }
    }
}
