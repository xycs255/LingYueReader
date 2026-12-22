package com.xycs.lingyuereader.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.data.RegexTooSlowException
import com.xycs.lingyuereader.data.ReplaceRule
import com.xycs.lingyuereader.data.TextRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import org.json.JSONObject
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 常用的净化规则，点一下填进表单。 */
internal val REPLACE_TEMPLATES = listOf(
    "网址" to ReplaceRule("""(https?://|www\.)[\w./?=&%#-]+""", "", regex = true),
    "整行“本章未完…”" to ReplaceRule("""^.*本章未完.*$""", "", regex = true),
    "整行求票求收藏" to ReplaceRule("""^.*(求月票|求推荐票|求收藏|求订阅).*$""", "", regex = true),
    "多余空格" to ReplaceRule("""[ \t]{2,}""", " ", regex = true),
)

/** 分章正则、查找的文字用等宽字体。 */
@Composable
internal fun ruleTextStyle(): TextStyle =
    TextStyle(color = LocalGroupedColors.current.label, fontSize = TypeScale.Body, fontFamily = FontFamily.Monospace)

/** 一组净化规则：每条匹配 [source] 里几处，能开关、删除。这本书自己的和对所有书生效的都用它。 */
@Composable
internal fun RuleList(header: String?, empty: String, rules: List<ReplaceRule>, source: String, onChange: (List<ReplaceRule>) -> Unit) {
    GroupedSection(header = header) {
        if (rules.isEmpty()) {
            row { EmptyRow(empty) }
        }
        rules.forEachIndexed { i, r ->
            row {
                val preview = rememberPreview(r, source)
                RuleRow(
                    rule = r,
                    matches = preview?.fold({ "匹配 ${it.first} 处" }, { (it as? RegexTooSlowException)?.let(::slowLabel) ?: "正则太慢" }) ?: "统计中……",
                    samples = preview?.getOrNull()?.second.orEmpty(),
                    onToggle = { on -> onChange(rules.toMutableList().also { it[i] = r.copy(enabled = on) }) },
                    onDelete = { onChange(rules.filterIndexed { j, _ -> j != i }) },
                )
            }
        }
    }
}

/** 添加一条净化规则：[draft] 是正在填的，边填边统计它在 [source] 里匹配几处。[allowed] 是作者点过“仍然试一下”的正则。 */
@Composable
internal fun AddRule(
    draft: ReplaceRule,
    source: String,
    allowed: Set<String>,
    onDraft: (ReplaceRule) -> Unit,
    onAllow: (String) -> Unit,
    onAdd: (ReplaceRule) -> Unit,
) {
    val mono = ruleTextStyle()
    val (pattern, replacement, regex) = draft
    val error = if (regex && pattern.isNotEmpty()) TextRules.error(pattern) else null
    // 写法像会灾难性回溯的正则先不统计（统计也要整本跑一遍），作者点“仍然试一下”再统计。
    val draftRisk = if (regex && pattern.isNotEmpty() && error == null) TextRules.risky(pattern) else null
    val draftHeld = draftRisk != null && pattern !in allowed
    val draftPreview = rememberPreview(draft, source, run = !draftHeld)
    val draftSlow = draftPreview?.isFailure == true
    GroupedSection(
        header = "添加规则",
        footer = when {
            error != null -> "正则有误：$error"
            draftHeld -> "这个正则$draftRisk。先没统计，请改写；确定没问题可以仍然试一下。"
            draftSlow && (draftPreview?.exceptionOrNull() as? RegexTooSlowException)?.let(::slowNote) != null ->
                slowNote(draftPreview?.exceptionOrNull() as RegexTooSlowException)
            draftSlow -> "正则太慢，在这本书上跑不完。请改写，避免 (\\w+\\s?)+ 这类套在一起的重复。"
            pattern.isNotEmpty() -> (draftPreview?.getOrNull()?.let { "将匹配 ${it.first} 处" } ?: "统计中……") +
                draftPreview?.getOrNull()?.second.orEmpty().joinToString("") { "\n$it" }
            else -> null
        },
    ) {
        row {
            val templates = listOf(ReplaceRule("", "") to "不用模板") + REPLACE_TEMPLATES.map { (label, t) -> t to label }
            PickerRow("常用", templates, templates.firstOrNull { it.first == draft }?.first ?: ReplaceRule("", "")) { t ->
                onDraft(t)
            }
        }
        row { GroupedTextField(value = pattern, onValueChange = { onDraft(draft.copy(pattern = it)) }, label = "查找", singleLine = true, textStyle = mono, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) }
        row { GroupedTextField(value = replacement, onValueChange = { onDraft(draft.copy(replacement = it)) }, label = "替换为（留空即删除）", singleLine = true, textStyle = mono.copy(fontFamily = FontFamily.Default), modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) }
        row { ToggleRow("按正则匹配", regex) { onDraft(draft.copy(regex = it)) } }
        if (draftHeld) row { ActionRow("仍然试一下") { onAllow(pattern) } }
        row {
            // 正则要等统计完、确认不慢才能添加。
            ActionRow("添加", enabled = pattern.isNotEmpty() && error == null && !draftSlow && (!regex || draftPreview != null)) {
                onAdd(draft)
            }
        }
    }
}

/**
 * 对所有书生效的规则，盖在“净化与分章”上编辑（不另开一页：下面那页没保存的改动还在）。
 * [source] 是从哪本书进来的，匹配几处按它算。
 */
@Composable
internal fun GlobalRulesEditor(
    initial: List<ReplaceRule>,
    source: String,
    busy: Boolean,
    onClose: () -> Unit,
    onSave: (List<ReplaceRule>) -> Unit,
) {
    var rules by rememberSaveable(stateSaver = RulesSaver) { mutableStateOf(initial) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(EMPTY_RULE) }
    var allowed by rememberSaveable { mutableStateOf(listOf<String>()) }
    BackHandler(onBack = onClose)
    SubPageScaffold(title = "对所有书生效的规则", onBack = onClose) { padding ->
        val c = LocalGroupedColors.current
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                RuleList("净化规则", "还没有规则。加在这里的，每本 TXT、Markdown 书都会用。", rules, source) { rules = it }
                AddRule(draft, source, allowed.toSet(), { draft = it }, { allowed = allowed + it }) {
                    rules = rules + it
                    draft = EMPTY_RULE
                }
                PrimaryButton("保存", onClick = { onSave(rules) }, modifier = Modifier.padding(horizontal = 12.dp), enabled = !busy)
                Text(
                    "匹配几处按这本书算。先做每本书自己的规则，再做这里的；各书下次打开时重新整理。",
                    color = c.secondary,
                    fontSize = TypeScale.Caption,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                )
            }
        }
    }
}

internal val EMPTY_RULE = ReplaceRule("")

/** 一条净化规则：查找 → 替换、匹配几处和示例；右边删除和开关。 */
@Composable
private fun RuleRow(rule: ReplaceRule, matches: String, samples: List<String>, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text((if (rule.regex) "正则 " else "") + rule.pattern, color = c.label, fontSize = TypeScale.Body, fontFamily = FontFamily.Monospace)
            Text(
                (if (rule.replacement.isEmpty()) "→ 删除" else "→ ${rule.replacement}") + " · $matches",
                color = c.secondary,
                fontSize = TypeScale.Caption,
                modifier = Modifier.padding(top = 2.dp),
            )
            samples.forEach { Text(it, color = c.secondary, fontSize = TypeScale.Footnote, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        IconButton(onClick = onDelete) {
            Icon(LingYueIcons.Delete, contentDescription = "删除这条", tint = c.destructive)
        }
        Box(Modifier.toggleable(value = rule.enabled, role = Role.Switch, onValueChange = onToggle).padding(4.dp)) {
            LingYueSwitch(rule.enabled)
        }
    }
}

/**
 * 在后台统计规则匹配几处（整本书的文字可能有十几兆，不能在主线程上算）；停手 300 毫秒再算。
 * 统计中（或 [run] 为假、先不统计）为 null；正则太慢、被放弃时是失败（[RegexTooSlowException]）。改了规则就不再等上一次的结果。
 */
@Composable
private fun rememberPreview(rule: ReplaceRule, source: String, run: Boolean = true): Result<Pair<Int, List<String>>>? {
    val state = produceState<Result<Pair<Int, List<String>>>?>(null, rule, source, run) {
        value = null
        if (rule.pattern.isEmpty() || !run) return@produceState
        delay(300)
        value = try {
            Result.success(runInterruptible(Dispatchers.Default) { TextRules.preview(rule, source) })
        } catch (slow: RegexTooSlowException) {
            Result.failure(slow)
        }
    }
    return state.value
}

/** 净化规则列表旋转屏幕时存成 JSON，和 rules.json 同一个格式。 */
internal val RulesSaver = Saver<List<ReplaceRule>, String>(
    save = { TextRules(it).toJson().toString() },
    restore = { TextRules.fromJson(JSONObject(it)).replace },
)

/** 正在填的那一条旋转屏幕后还在。 */
internal val DraftSaver = Saver<ReplaceRule, String>(
    save = { TextRules(listOf(it)).toJson().toString() },
    restore = { TextRules.fromJson(JSONObject(it)).replace.firstOrNull() ?: EMPTY_RULE },
)

/** 规则行上的短说明：停用了的、后台卡满了的、只是太慢的。 */
private fun slowLabel(e: RegexTooSlowException): String = when {
    e.busy -> "暂时不能统计"
    e.disabled -> "太慢，已停用"
    else -> "正则太慢"
}

/** 停用、卡满这两种的完整说明；只是太慢的为 null（各处自己说）。 */
internal fun slowNote(e: RegexTooSlowException): String? = when {
    e.busy -> "后台已有 ${TextRules.MAX_STUCK} 条太慢的正则停不下来，暂时不能再试别的正则，重启应用后恢复。"
    e.disabled -> "这条规则太慢，已停用（它在后台还没停下，不再重跑）。请改写它，避免 (\\w+\\s?)+ 这类套在一起的重复。"
    else -> null
}
