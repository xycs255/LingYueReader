package com.xycs.lingyuereader.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.CheckItem
import com.xycs.lingyuereader.CheckKind
import com.xycs.lingyuereader.DeskCheck
import com.xycs.lingyuereader.DeskWrap
import com.xycs.lingyuereader.WrapLine
import com.xycs.lingyuereader.WrapSetting
import com.xycs.lingyuereader.data.EditLearning
import com.xycs.lingyuereader.data.LearnKind
import com.xycs.lingyuereader.WritingDeskWrap
import com.xycs.lingyuereader.ai.SuggestKind
import com.xycs.lingyuereader.ai.WritingTask
import com.xycs.lingyuereader.data.ChapterPoints
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.basic.Text

// ---------- 写作台的体检面板、收尾页 ----------

/** 正文上标着的体检项（显示出来的那几条在正文里的位置）：读屏不念，界面测试看标对了没有。 */
internal val CheckMarks = SemanticsPropertyKey<List<IntRange>>("体检标记")

/** 体检项的颜色：套话、AI 腔用 AI 腔的色，本书高频紫，规则提醒色，对照状态用设定的色，读者快检蓝。都是主题里已有的色。 */
internal fun checkColor(kind: CheckKind, c: GroupedColors): Color = when (kind) {
    CheckKind.BANNED, CheckKind.VOICE -> suggestColor(SuggestKind.CLICHE.name, c)
    CheckKind.REPEAT -> categoryColor(CategoryTone.PURPLE, c)
    CheckKind.RULE -> c.warning
    CheckKind.STATE -> suggestColor(SuggestKind.CANON.name, c)
    CheckKind.HOOK, CheckKind.PAYOFF, CheckKind.PACING -> categoryColor(CategoryTone.BLUE, c)
}

/** 体检项在正文上的线形（和写作建议同一套，按类分）。 */
internal fun checkLine(kind: CheckKind): SuggestLine = when (kind) {
    CheckKind.BANNED, CheckKind.VOICE -> suggestLine(SuggestKind.CLICHE.name)
    CheckKind.REPEAT -> SuggestLine.DASHED
    CheckKind.RULE -> ruleMarkLine
    CheckKind.STATE -> suggestLine(SuggestKind.CANON.name)
    CheckKind.HOOK, CheckKind.PAYOFF, CheckKind.PACING -> SuggestLine.DOTTED
}

/** 体检面板里显示的一条：[at] 是它在现在的正文里的位置（没有位置的整章规则、原句找不到的为空）。 */
internal class ShownCheck(val item: CheckItem, val at: IntRange?, val number: Int)

/**
 * 体检面板里要列的几条：本机的 [local]、AI 的两样，去掉“不改”过的（[skips]）；AI 查的原句在正文 [text] 里找不到了
 * （作者已经改了那一句）不再列。返回列的、和改过不再列的条数。
 */
internal fun shownChecks(local: List<CheckItem>, check: DeskCheck?, skips: Set<String>, text: String): Pair<List<ShownCheck>, Int> {
    val ai = check?.state?.items.orEmpty() + check?.reader?.items.orEmpty()
    var gone = 0
    val out = mutableListOf<ShownCheck>()
    (local + ai).filter { it.key !in skips }.forEach { i ->
        val at = i.locate(text)
        if (i.kind.ai && i.range != null && at == null) { gone++; return@forEach }
        out += ShownCheck(i, at, out.size + 1)
    }
    return out to gone
}

/**
 * 体检面板（键盘上方）：本机查的、对照状态、读者快检，一条一行：哪一类、一句话、原句（对照状态的还有违背的那条状态），
 * 下面“定位”（滚过去、标亮）、“AI 改这句”（在正文里原地出差异，和选中改一样一处处收）、“不改”（这一章不再提）。
 * 不拦人：随时收起，写着的照写。
 */
@Composable
internal fun DeskCheckPanel(
    shown: List<ShownCheck>,
    gone: Int,
    check: DeskCheck?,
    localCount: Int,
    stale: Int,
    aiReady: Boolean,
    wrapOpen: Boolean,
    onLocate: (ShownCheck) -> Unit,
    onFix: (ShownCheck) -> Unit,
    onSkip: (ShownCheck) -> Unit,
    onRerun: () -> Unit,
    onInspect: (String) -> Unit,
    onWrap: () -> Unit,
    onClose: () -> Unit,
) {
    val c = LocalGroupedColors.current
    val status = when {
        check?.loading == true -> "本机 $localCount 处 · AI 在查……"
        else -> "${shown.size} 条" + if (gone > 0) " · 改过的 $gone 条不再列" else ""
    }
    InlinePanel(title = "体检", onClose = onClose, status = status, closeLabel = "收起体检") {
        Column(Modifier.fillMaxWidth().heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            if (stale > 0) Text("收尾以后改过这一章：状态里这一章记的 $stale 条可能过时，下次收尾再核。", color = c.warning,
                fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, modifier = Modifier.padding(bottom = 4.dp))
            if (!aiReady) Text("设置了 AI 服务，还能对照状态查矛盾、做读者快检。", color = c.secondary, fontSize = TypeScale.Footnote)
            val local = shown.filter { !it.item.kind.ai }
            if (local.isEmpty()) Text("本机没查出什么：禁用套话、本书高频说法、检查规则、AI 腔句式都过了。", color = c.secondary, fontSize = TypeScale.Footnote,
                lineHeight = TypeScale.FootnoteLine, modifier = Modifier.padding(vertical = 4.dp))
            local.forEach { s -> key(s.item.key) { CheckRow(s, onLocate, onFix, onSkip) } }
            check?.state?.let { run ->
                SectionHeader("对照状态", Modifier.padding(top = 8.dp))
                AiRunHead(run.loading, run.error, run.problems, "AI 在对照状态查……")
                val list = shown.filter { it.item.kind == CheckKind.STATE }
                if (!run.loading && run.error == null && list.isEmpty()) Text("和状态对得上，没查出矛盾（AI 查的，可能有漏的）。", color = c.secondary, fontSize = TypeScale.Footnote)
                list.forEach { s -> key(s.item.key) { CheckRow(s, onLocate, onFix, onSkip) } }
            }
            check?.reader?.let { run ->
                SectionHeader("读者快检", Modifier.padding(top = 8.dp))
                AiRunHead(run.loading, run.error, run.problems, "AI 当读者读一遍……")
                shown.filter { it.item.kind == CheckKind.HOOK || it.item.kind == CheckKind.PAYOFF || it.item.kind == CheckKind.PACING }
                    .forEach { s -> key(s.item.key) { CheckRow(s, onLocate, onFix, onSkip) } }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (wrapOpen) PillButton("回到收尾", onWrap, style = PillStyle.Filled)
            PillButton("重新体检", onRerun, enabled = check?.loading != true)
            check?.state?.let { r -> PillButton("对照状态：AI 收到了什么", { onInspect(r.requestId) }) }
            check?.reader?.let { r -> PillButton("读者快检：AI 收到了什么", { onInspect(r.requestId) }) }
        }
    }
}

@Composable
private fun AiRunHead(loading: Boolean, error: String?, problems: List<String>, waiting: String) {
    val c = LocalGroupedColors.current
    when {
        loading -> LoadingRow(waiting)
        error != null -> ErrorText(error)
    }
    problems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
}

@Composable
private fun CheckRow(s: ShownCheck, onLocate: (ShownCheck) -> Unit, onFix: (ShownCheck) -> Unit, onSkip: (ShownCheck) -> Unit) {
    val c = LocalGroupedColors.current
    val i = s.item
    val n = s.number
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics { contentDescription = "第 $n 条体检：${i.kind.label}，${i.title}" }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tag(i.kind.label, checkColor(i.kind, c))
            Text(i.title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 8.dp))
        }
        if (i.quote.isNotEmpty()) Text("「${i.quote}」" + if (s.at == null && i.range == null) "（正文里没找到这一句）" else "", color = c.secondary,
            fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        if (i.evidence.isNotEmpty()) Text("状态：" + i.evidence, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.at != null) {
                PillButton("定位", { onLocate(s) }, Modifier.semantics { contentDescription = "定位第 $n 条" })
                PillButton("AI 改这句", { onFix(s) }, Modifier.semantics { contentDescription = "AI 改第 $n 条这句" }, style = PillStyle.Tinted)
            }
            PillButton("不改", { onSkip(s) }, Modifier.semantics { contentDescription = "第 $n 条不改" })
        }
    }
}

/** 收尾页上体检那一行的说法：本机几处，AI 的两样查出几条（在查、没设置的照说）。 */
internal fun wrapCheckLine(localCount: Int, check: DeskCheck?): String {
    val ai = when {
        check == null || (check.state == null && check.reader == null) -> ""
        check.loading -> " · AI 在查……"
        else -> " · 对照状态 ${check.state?.items?.size ?: 0} 条 · 读者快检 ${check.reader?.items?.size ?: 0} 句"
    }
    return "体检：本机 $localCount 处$ai"
}

/** 收尾清单里新加的一条前面那几个字（谁·哪方面、新伏笔）；作者只改后面的内容。 */
private fun addPrefix(u: WritingTask.StateUpdate.Add): String = when {
    u.entry.kind == LedgerKind.PROMISE -> "新伏笔"
    u.entry.subject.isNotBlank() -> u.entry.subject + if (u.entry.aspect.isNotBlank()) "·" + u.entry.aspect else ""
    else -> u.entry.kind.label
}

/**
 * 收尾（一屏）：上面一行体检（打开收尾时自动跑了一次，点“看体检”去正文上看），本章摘要（约 150 字，能改），
 * 状态更新清单（一条一行，勾了的写进状态；新加的能改字），新人物和新设定（勾了的写进设定包），学我的改法（开着才有，勾了的记进写法），
 * 下一章要点草稿（能改、能加），“收好”一次写进去。
 * 上次收尾以后改过这一章时说一声“可能过时”；账本在 AI 整理以后被改过、没写成时说清楚，什么都没写，点“重新整理”。
 * 往下拉、点外面只是暂时收起（改的都留着），“不收了”才丢掉。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DeskWrapSheet(
    wrap: DeskWrap?,
    show: Boolean,
    checkLine: String,
    title: String,
    onEdit: ((DeskWrap) -> DeskWrap) -> Unit,
    onSave: () -> Unit,
    onAgain: () -> Unit,
    onInspect: (String) -> Unit,
    onSeeCheck: () -> Unit,
    onHide: () -> Unit,
    onDiscard: () -> Unit,
    canInspect: Boolean,
) {
    GlassSheet(show = wrap != null && show, title = "收尾", onDismissRequest = onHide) {
        val w = wrap ?: return@GlassSheet
        val c = LocalGroupedColors.current
        Column(
            Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, color = c.secondary, fontSize = TypeScale.Caption)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(checkLine, color = c.label, fontSize = TypeScale.Footnote, modifier = Modifier.weight(1f))
                PillButton("看体检", onSeeCheck)
            }
            if (w.stale > 0) Text("上次收尾记的 ${w.stale} 条状态可能过时（收尾以后又改过这一章）：这次收好就算重新核过。", color = c.warning,
                fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine)
            if (w.conflict) ErrorText(WritingDeskWrap.CONFLICT)
            when {
                w.loading -> LoadingRow("AI 在整理本章摘要、状态更新、下一章要点……")
                w.error != null -> ErrorText(w.error)
            }
            w.problems.forEach { Text(it, color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }

            SectionHeader("本章摘要", Modifier.padding(top = 8.dp))
            GroupedTextField(
                value = w.summary, onValueChange = { v -> onEdit { it.copy(summary = v) } }, label = "约 150 字：发生了什么、结果怎样、留下什么",
                minLines = 3, modifier = Modifier.fillMaxWidth(),
            )
            Text("${w.summary.trim().length} 字", color = c.tertiary, fontSize = TypeScale.Caption)

            SectionHeader("状态更新（勾了的写进状态）", Modifier.padding(top = 8.dp))
            if (!w.loading && w.lines.isEmpty()) Text("这一章没有要更新的状态。", color = c.secondary, fontSize = TypeScale.Footnote)
            w.lines.forEachIndexed { i, line -> key(i) { WrapLineRow(i + 1, line) { next -> onEdit { it.copy(lines = it.lines.mapIndexed { j, l -> if (j == i) next else l }) } } } }

            // 新人物、新设定：勾了的“收好”时写进设定包对应的文档（人物进人物档案，别的进设定），已经有了的不列。
            if (w.settings.isNotEmpty()) {
                SectionHeader("新人物、新设定（勾了的写进设定包）", Modifier.padding(top = 8.dp))
                w.settings.forEachIndexed { i, st ->
                    key("set$i") {
                        WrapSettingRow(i + 1, st) { next -> onEdit { it.copy(settings = it.settings.mapIndexed { j, x -> if (j == i) next else x }) } }
                    }
                }
            }

            // 学我的改法：作品开着这个开关、这一章收下过 AI 写的段落才有。勾了的记进写法（黑名单、学到的规则）。
            w.learn?.let { l ->
                SectionHeader("学我的改法（勾了的记进写法）", Modifier.padding(top = 8.dp))
                if (l.loading) LoadingRow("在比这一章 AI 写的和你改后的……")
                l.note?.let { Text(it, color = c.warning, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
                if (!l.loading && l.candidates.isEmpty() && l.note == null) Text("这一章没看出新的改法。", color = c.secondary, fontSize = TypeScale.Footnote)
                l.candidates.forEachIndexed { i, cand ->
                    key("learn$i") {
                        CheckboxRow(
                            title = (if (cand.kind == LearnKind.BAN) "不再用：" else "写法：") + cand.text,
                            checked = cand.key in l.picked,
                            subtitle = listOfNotNull(
                                if (cand.source == EditLearning.FROM_AI) "AI 归纳的" else cand.source,
                                cand.before.takeIf { it.isNotBlank() }?.let { "「$it」→「${cand.after}」" },
                            ).joinToString(" · ").ifEmpty { null },
                            dimChecked = false,
                        ) { v -> onEdit { cur -> cur.copy(learn = cur.learn?.toggle(cand.key, v)) } }
                    }
                }
            }

            val target = w.target
            SectionHeader("下一章要点" + (target?.let { "（${it.title}）" }.orEmpty()), Modifier.padding(top = 8.dp))
            val rows = w.next.size + if (w.next.size < ChapterPoints.MAX) 1 else 0
            for (i in 0 until rows) key("next$i") {
                val p = w.next.getOrNull(i)
                GroupedTextField(
                    value = p.orEmpty(),
                    onValueChange = { v ->
                        val t = v.replace("\n", "")
                        onEdit { cur -> cur.copy(next = if (p != null) cur.next.mapIndexed { j, q -> if (j == i) t else q } else if (t.isNotBlank()) cur.next + t else cur.next) }
                    },
                    label = if (p != null) "第 ${i + 1} 条" else "再加一条……",
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (target != null) {
                CheckboxRow(
                    title = if (target.chapterId == null) "存进新的一章" else "存进「${target.title}」",
                    checked = w.saveNext,
                    subtitle = when {
                        target.chapterId == null -> "这是最后一章：收好时在本卷末新建一章"
                        target.points > 0 -> "那一章已经有 ${target.points} 条要点，勾上会换成这里的"
                        else -> null
                    },
                    dimChecked = false,
                ) { v -> onEdit { it.copy(saveNext = v) } }
            }
            // 按钮换行排，不横着滚：面板本身已经竖着滚了，里面再套一层横滚，读屏、测试滚到按钮都难。
            FlowRow(
                Modifier.fillMaxWidth().padding(top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillButton(if (w.saving) "在收……" else "收好", onSave, style = PillStyle.Filled, enabled = !w.loading && !w.saving)
                PillButton("重新整理", onAgain, enabled = !w.saving)
                if (canInspect) PillButton("AI 收到了什么", { onInspect(w.requestId) })
                PillButton("不收了", onDiscard, enabled = !w.saving)
            }
        }
    }
}

/** 状态更新清单的一行：左边勾（整格能点），右边内容；新加的一条能改字（前面谁·哪方面不改），下面原句。 */
@Composable
private fun WrapLineRow(number: Int, line: WrapLine, onChange: (WrapLine) -> Unit) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(48.dp)
                .toggleable(value = line.chosen, role = Role.Checkbox) { onChange(line.copy(chosen = it)) }
                .semantics { contentDescription = "第 $number 条状态更新：${line.label}" },
            contentAlignment = Alignment.Center,
        ) { LingYueCheckbox(line.chosen, onClick = null) }
        Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val u = line.update
            if (u is WritingTask.StateUpdate.Add) {
                GroupedTextField(value = line.text, onValueChange = { v -> onChange(line.copy(text = v.replace("\n", ""))) }, label = addPrefix(u),
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            } else {
                Text(line.label, color = if (line.chosen) c.label else c.tertiary, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 8.dp))
            }
            if (u.quote.isNotEmpty()) Text("原句：「${u.quote}」", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 新人物、新设定的一行：左边勾，右边那一句（能改）、写进哪儿、原句。 */
@Composable
private fun WrapSettingRow(number: Int, setting: WrapSetting, onChange: (WrapSetting) -> Unit) {
    val c = LocalGroupedColors.current
    val note = setting.note
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(48.dp)
                .toggleable(value = setting.chosen, role = Role.Checkbox) { onChange(setting.copy(chosen = it)) }
                .semantics { contentDescription = "第 $number 条新设定：${note.label}" },
            contentAlignment = Alignment.Center,
        ) { LingYueCheckbox(setting.chosen, onClick = null) }
        Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            GroupedTextField(
                value = setting.text, onValueChange = { v -> onChange(setting.copy(text = v.replace("\n", ""))) },
                label = (if (note.character) "新人物" else "新设定") + note.name.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty(),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            if (setting.where.isNotEmpty()) Text(setting.where, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            if (note.quote.isNotEmpty()) Text("原句：「${note.quote}」", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
