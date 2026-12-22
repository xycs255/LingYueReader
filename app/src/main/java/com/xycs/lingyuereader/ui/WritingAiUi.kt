package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.BibleProposal
import com.xycs.lingyuereader.ai.TextDiff
import com.xycs.lingyuereader.ai.SuggestKind
import com.xycs.lingyuereader.data.WorkAssist
import androidx.compose.ui.graphics.vector.ImageVector
import com.xycs.lingyuereader.ui.glass.GlassDialog
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.utils.overScrollVertical

// ---------- 编辑器、设置共用的几样 ----------

/** 对比：删掉的红色划线，加上的绿底。 */
internal fun diffText(pieces: List<TextDiff.Piece>, removed: Color, added: Color): AnnotatedString = buildAnnotatedString {
    pieces.forEach { p ->
        when (p.kind) {
            TextDiff.Kind.SAME -> append(p.text)
            TextDiff.Kind.DELETED -> withStyle(SpanStyle(color = removed, textDecoration = TextDecoration.LineThrough)) { append(p.text) }
            TextDiff.Kind.INSERTED -> withStyle(SpanStyle(background = added.copy(alpha = 0.22f), color = added)) { append(p.text) }
        }
    }
}

/** 面板里的一行“正在……”：行内呼吸的小墨点加次要色的字（减少动效时墨点不动）。 */
@Composable
internal fun PanelBusy(text: String, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Spinner()
        Text(text, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
    }
}

/** 口吻类建议的基准色：紫，离红（删除）、橙（提醒）都远；和强调色撞了再转开。 */
private val VoiceLight = Color(0xFF7B4FA6)
private val VoiceDark = Color(0xFFB89BE0)

/** AI 腔的基准色：青，离红、橙、紫都远；和强调色、另外几类撞了再转开。 */
private val ClicheLight = Color(0xFF00796B)
private val ClicheDark = Color(0xFF5CC8BA)

/**
 * 各类建议的颜色，从语义色和强调色来，四类分得开：错字用删除色、设定用提醒色、规范用强调色、口吻用紫。
 * 删除色、提醒色在配色里已经和强调色转开了（[distinctFrom]），口吻再和这三种转开，两两色差都 ≥ [SEMANTIC_MIN_DELTA]。
 * 都调到卡片底和页面底上读得清（≥ 4.5:1），深色、Monet、自选强调色下也一样。颜色之外还有 [suggestShape]、[suggestLine] 和文字标签。
 */
internal fun suggestColor(kind: String, c: GroupedColors): Color = suggestPalette(c).getValue(SuggestKind.of(kind))

/**
 * 一套配色下五类建议的颜色，按配色记住（只跟主题有关）：每打一个字，正文标记、问题面板的每一行都要取一次，
 * 现算一次口吻、AI 腔要试几十个色相、每个都算色差和对比度，自选青色、紫色强调色时一次上百微秒。
 */
internal fun suggestPalette(c: GroupedColors): Map<SuggestKind, Color> =
    synchronized(suggestPalettes) { suggestPalettes[c] } ?: computeSuggestPalette(c).also { fresh ->
        synchronized(suggestPalettes) { suggestPalettes[c] = fresh }
    }

/** 最近用过的几套配色（浅色、深色、阅读面板、换强调色时的前后两套）。 */
private val suggestPalettes = object : LinkedHashMap<GroupedColors, Map<SuggestKind, Color>>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<GroupedColors, Map<SuggestKind, Color>>?) = size > 8
}

private fun computeSuggestPalette(c: GroupedColors): Map<SuggestKind, Color> {
    val cards = listOf(c.cell, c.background)
    val voice = voiceColor(c, cards)
    return SuggestKind.entries.associateWith { k ->
        when (k) {
            SuggestKind.TYPO -> c.destructive
            SuggestKind.CANON -> c.warning
            SuggestKind.STYLE -> c.tint
            SuggestKind.VOICE -> voice
            SuggestKind.CLICHE -> (if (c.dark) ClicheDark else ClicheLight).distinctFrom(listOf(c.tint, c.destructive, c.warning, voice), cards)
        }.readableOn(cards)
    }
}

private fun voiceColor(c: GroupedColors, cards: List<Color>): Color =
    (if (c.dark) VoiceDark else VoiceLight).distinctFrom(listOf(c.tint, c.destructive, c.warning), cards)

/** 各类建议的形状：标签上颜色之外再带一个形状，色弱、灰阶的墨水屏上也分得出是哪类。 */
internal fun suggestShape(kind: String): String = when (SuggestKind.of(kind)) {
    SuggestKind.TYPO -> "●"
    SuggestKind.CANON -> "▲"
    SuggestKind.STYLE -> "■"
    SuggestKind.VOICE -> "◆"
    SuggestKind.CLICHE -> "★"
}

/** 正文里一类建议的划线线形：颜色之外再分线形，色弱、灰阶的墨水屏上也分得出（静止的线，减少动效时也一样）。 */
internal enum class SuggestLine(val label: String) {
    WAVY("波浪线"),
    DOUBLE("双线"),
    DASHED("虚线"),
    DOTTED("点线"),
    DASH_DOT("点划线"),
    /** 不是写作建议：本机按检查规则、AI 腔、黑名单标出来的（[ruleMarkLine]）。 */
    SOLID("实线"),
}

/** 各类建议在正文里的划线：错字波浪线、设定双线、规范虚线、口吻点线、AI 腔点划线（和标签上的 ●▲■◆★ 一一对应）。 */
internal fun suggestLine(kind: String): SuggestLine = when (SuggestKind.of(kind)) {
    SuggestKind.TYPO -> SuggestLine.WAVY
    SuggestKind.CANON -> SuggestLine.DOUBLE
    SuggestKind.STYLE -> SuggestLine.DASHED
    SuggestKind.VOICE -> SuggestLine.DOTTED
    SuggestKind.CLICHE -> SuggestLine.DASH_DOT
}

/** 在 [y]（基线下方）从 [fromX] 到 [toX] 按 [line] 画一道划线；线宽、间距按 dp 算，各密度下看起来一样。 */
internal fun DrawScope.drawSuggestLine(line: SuggestLine, color: Color, fromX: Float, toX: Float, y: Float) {
    if (toX <= fromX) return
    val stroke = 1.5.dp.toPx()
    when (line) {
        SuggestLine.WAVY -> {
            // 半个波长 3dp、上下各 1.5dp：一眼看得出是波浪，不像粗线。
            val half = 3.dp.toPx()
            val amp = 1.5.dp.toPx()
            val path = Path().apply {
                moveTo(fromX, y)
                var x = fromX
                var up = true
                while (x < toX) {
                    val next = minOf(x + half, toX)
                    quadraticTo((x + next) / 2f, if (up) y - amp * 2f else y + amp * 2f, next, y)
                    x = next
                    up = !up
                }
            }
            drawPath(path, color, style = Stroke(width = 1.2.dp.toPx()))
        }
        SuggestLine.DOUBLE -> {
            val w = 1.dp.toPx()
            drawLine(color, Offset(fromX, y - 1.5.dp.toPx()), Offset(toX, y - 1.5.dp.toPx()), strokeWidth = w)
            drawLine(color, Offset(fromX, y + 1.5.dp.toPx()), Offset(toX, y + 1.5.dp.toPx()), strokeWidth = w)
        }
        SuggestLine.DASHED -> drawLine(
            color, Offset(fromX, y), Offset(toX, y), strokeWidth = stroke,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 3.dp.toPx())),
        )
        // 圆头、长度近乎为零的“段”就是一颗颗圆点。
        SuggestLine.DOTTED -> drawLine(
            color, Offset(fromX + stroke, y), Offset(toX, y), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 4.dp.toPx())),
        )
        // 一长划一圆点：长划和虚线一样长，点是圆头、近乎为零长的一段。
        SuggestLine.DASH_DOT -> drawLine(
            color, Offset(fromX, y), Offset(toX, y), strokeWidth = stroke, cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 3.dp.toPx(), 0.01f, 3.dp.toPx())),
        )
        SuggestLine.SOLID -> drawLine(color, Offset(fromX, y), Offset(toX, y), strokeWidth = stroke)
    }
}

/** 作品 AI 设置“写正文时先思考”的说明。 */
internal const val THINKING_NOTE = "关着：更快、更省，‘写正文的温度’才起作用。开着：AI 先想再写，贵、慢，适合复杂场面。目前只对官方 DeepSeek V4 起作用。"

/**
 * 光标落在一处不合检查规则的地方：说是哪条规则（本机检查，不花钱）。[tag] 是来源：作者的“规则”，
 * 或者“AI 腔”（内置清单）、“我的黑名单”。AI 腔那几处带 [onBan]：“以后都不要”，把这处原文加进黑名单。
 */
@Composable
internal fun RuleNote(text: String, tag: String = "规则", onBan: (() -> Unit)? = null, onOpen: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        Modifier.fillMaxWidth().background(c.background).clickable { onOpen() }.padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tag(tag, if (tag == "规则") c.warning else suggestColor(SuggestKind.CLICHE.name, c))
        Text(text, color = c.label, fontSize = TypeScale.Caption, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
        if (onBan != null) PillButton("以后都不要", onBan, modifier = Modifier.padding(start = 8.dp))
        else Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(16.dp))
    }
}

/** 输入一句话的对话框（设定包里给文档起名、让 AI 起草这类）。 */
@Composable
internal fun AskDialog(title: String, hint: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    GlassDialog(show = true, title = title, onDismissRequest = onDismiss) {
        GroupedTextField(value = text, onValueChange = { text = it }, label = hint, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 160.dp))
        DialogButtons(onDismiss = onDismiss, onConfirm = { onConfirm(text.trim()) }, confirmText = confirm, confirmEnabled = text.isNotBlank())
    }
}

// ---------- 作品的 AI 设置 ----------

/** “这部书的口味”的占位提示。 */
internal const val FLAVOR_EXAMPLE = "轻松带吐槽的穿越历史爽文，主角爱用历史知识算计人，叙述者偶尔玩梗。"

/** “每次写多少”给人看的说法：上限的一半到上限（[WorkAssist.pointRange]）。 */
internal fun pointLengthLabel(max: Int): String = WorkAssist(pointLength = max).pointRange.let { "${it.first}–${it.last} 字" }

/** “资料上限”给人看的说法：0 是按模型的上下文自动算。 */
internal fun knowledgeLimitLabel(limit: Int): String = if (limit == 0) "自动（按模型）" else "${limit / 10_000} 万字"

/** “学我的改法”的说明。 */
internal const val LEARN_EDITS_NOTE = "开着：记下 AI 写的段和你改后的样子，收尾时能从改稿里学，学到的写正文时带上。关了就不记、不学、不带（已经学到的留着）。"

/**
 * 作品 AI 设置里边打边存的一段文字：停一下再写盘；粘贴后立即返回、切后台、离开这页时不等防抖，立即补存。
 * 只存这一项（[read] 读、[write] 写），不覆盖同时改的其他选项。
 */
@Composable
internal fun rememberAssistText(vm: AppViewModel, workId: String, read: (WorkAssist) -> String, write: (WorkAssist, String) -> WorkAssist): MutableState<String> {
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    val loaded = assists[workId]
    val field = remember(workId, loaded != null) { mutableStateOf(loaded?.let(read).orEmpty()) }
    LaunchedEffect(field.value) {
        val saved = vm.writingAi.assists.value[workId] ?: return@LaunchedEffect
        if (field.value == read(saved)) return@LaunchedEffect
        delay(600)
        vm.writingAi.updateAssist(workId) { write(it, field.value) }
    }
    val latest by rememberUpdatedState(field)
    fun saveNow() {
        val saved = vm.writingAi.assists.value[workId] ?: return
        val text = latest.value
        if (text != read(saved)) vm.writingAi.updateAssist(workId) { write(it, text) }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { saveNow() }
    DisposableEffect(workId) {
        onDispose { saveNow() }
    }
    return field
}

/**
 * 一部作品的“写作 AI”设置：服务商与模型、写正文时先思考、温度、每次写多少、资料上限、学我的改法，
 * 下面是“写法”（口味、作者样章、黑名单、学到的、文风范例，[WorkCraftScreen]）、AI 记录和 AI 用量的入口。
 * 以前的其余设置（写作建议、文风要求、本章资料上限、定稿时问要不要整理……）删了，存着的值照读照存、随备份走。
 */
@Composable
fun WorkAiScreen(vm: AppViewModel, workId: String) {
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    val ai by vm.ai.config.collectAsStateWithLifecycle()
    LaunchedEffect(workId) { vm.writingAi.loadAssist(workId) }
    val assist = assists[workId] ?: WorkAssist()
    var temperatureOpen by remember { mutableStateOf(false) }

    SubPageScaffold(
        title = "写作 AI",
        onBack = { vm.back() },
    ) { padding ->
        // 读到这部书的设置前不显示开关：否则点到的是默认值，切出来的和作者以为的相反。
        if (assists[workId] == null) return@SubPageScaffold
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                GroupedSection(footer = "写作台“写”和“选中改”、体检、收尾都用这里的服务商；结果先放进待收块，你点“收下”才进正文。") {
                    row {
                        if (ai.ready) ValueRow("服务商", "${ai.providerLabel} · ${ai.model}", icon = LingYueIcons.Sparkle, iconBackground = RowIconColors.Ai)
                        else NavRow("设置 AI 服务", value = if (!ai.enabled) "未开启" else "未填密钥", icon = LingYueIcons.Sparkle, iconBackground = RowIconColors.Ai) { vm.open(Screen.Ai) }
                    }
                }
                GroupedSection(
                    header = "写正文",
                    footer = "温度越高越不套路，也越容易跑偏；只影响写正文和改正文，体检、收尾不受影响。每次写多少是写作台“写”一次写的字数。",
                ) {
                    row {
                        ToggleRow("写正文时先思考", assist.thinking, subtitle = THINKING_NOTE) { on ->
                            vm.writingAi.updateAssist(workId) { it.copy(thinking = on) }
                        }
                    }
                    row { NavRow("写正文的温度", value = temperatureLabel(assist.temperature)) { temperatureOpen = true } }
                    row {
                        PickerRow(
                            "每次写多少",
                            (WorkAssist.POINT_LENGTHS + assist.pointRange.last).distinct().sorted().map { it to pointLengthLabel(it) },
                            assist.pointRange.last,
                        ) { v -> vm.writingAi.updateAssist(workId) { it.copy(pointLength = v) } }
                    }
                }
                GroupedSection(
                    header = "资料",
                    footer = "每次带给 AI 的写法、设定、状态、前情最多多少字；自动是按模型的上下文算，放不下的按轻重截短。",
                ) {
                    row {
                        PickerRow(
                            "资料上限",
                            (WorkAssist.KNOWLEDGE_LIMITS + assist.knowledgeLimit).distinct().sorted().map { it to knowledgeLimitLabel(it) },
                            assist.knowledgeLimit,
                        ) { v -> vm.writingAi.updateAssist(workId) { it.copy(knowledgeLimit = v) } }
                    }
                    row {
                        ToggleRow("学我的改法", assist.learnEdits, subtitle = LEARN_EDITS_NOTE) { on ->
                            vm.writingAi.updateAssist(workId) { it.copy(learnEdits = on) }
                        }
                    }
                }
                GroupedSection(footer = "口味、作者样章、黑名单、学到的写法都在“写法”里：AI 照这些写。") {
                    row { NavRow("写法") { vm.open(Screen.WorkCraft(workId)) } }
                }
                GroupedSection(footer = "写作台写的、体检、收尾这些 AI 请求都记在“AI 记录”里（最近 ${com.xycs.lingyuereader.data.WriteRecord.KEEP} 条），可以回头看、复制。") {
                    row { NavRow("AI 记录") { vm.open(Screen.WorkAiLog(workId)) } }
                    row {
                        val usage by vm.ai.usage.collectAsStateWithLifecycle()
                        val today = com.xycs.lingyuereader.ai.UsageBook.total(usage.days[java.time.LocalDate.now()].orEmpty().filter { it.work == workId })
                        NavRow(
                            "AI 用量",
                            value = if (today.usage.isEmpty) "今天还没用" else "今天 " + (com.xycs.lingyuereader.ai.AiPricing.money(today.cost)?.let { "约 $it" } ?: "${today.usage.requests} 次"),
                        ) { vm.open(Screen.AiUsage(workId)) }
                    }
                }
            }
        }
        if (temperatureOpen) {
            GlassDialog(show = true, title = "写正文的温度", summary = "越高越不套路，也越容易跑偏；只用在写正文、改正文上。拿不准就用标准 1.0", onDismissRequest = { temperatureOpen = false }) {
                DialogOptionList(
                    WorkAssist.TEMPERATURES.map { it to temperatureLabel(it) },
                    selected = assist.temperature,
                    description = { t -> if (t == 1.1f) "最高到这里：再高 AI 会写成读不通的乱码" else null },
                    onPick = { t ->
                        temperatureOpen = false
                        vm.writingAi.updateAssist(workId) { it.copy(temperature = t) }
                    },
                )
                TextButton(text = "取消", onClick = { temperatureOpen = false }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
    }
}

/** 写正文的温度给人看的说法：空是服务商默认，几档常用的带一句；别的（备份里来的）只写数。 */
internal fun temperatureLabel(t: Float?): String = when (t) {
    null -> "服务商默认"
    0.7f -> "稳一点 0.7"
    0.9f -> "略稳 0.9"
    1.0f -> "标准 1.0"
    1.1f -> "放开些 1.1"
    else -> t.toString()
}

/** AI 整理出的人物：勾选要加的（默认全选），已有的标“更新”。 */
@Composable
internal fun ProposalsDialog(list: List<BibleProposal>, onDismiss: () -> Unit, onAdd: (List<BibleProposal>) -> Unit) {
    var chosen by remember { mutableStateOf(list.map { it.name }.toSet()) }
    val c = LocalGroupedColors.current
    GlassDialog(show = true, title = "整理出 ${list.size} 个人物", summary = "勾选要加进设定包人物档案的；已有的人物，人物档案里他那一节会换成新的说明（原来的文字先存一个历史版本）。", onDismissRequest = onDismiss) {
        Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
            list.forEach { p ->
                val toggle = { chosen = if (p.name in chosen) chosen - p.name else chosen + p.name }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).clickable { toggle() }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    LingYueCheckbox(p.name in chosen, onClick = { toggle() })
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(p.name + if (p.existing) "（更新）" else "", color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
                        Text(p.text, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                    }
                }
            }
        }
        DialogButtons(onDismiss = onDismiss, onConfirm = { onAdd(list.filter { it.name in chosen }) }, confirmText = "加入人物档案")
    }
}

/**
 * 我的黑名单：作者不想再看到的说法。编辑器里点到 AI 腔点“以后都不要”加进来，这里也能手动加、删。
 * 最近加的排在最上面；本机全文禁用（对白里也查），AI 写正文时一个都不用。
 */
@Composable
fun WorkBannedScreen(vm: AppViewModel, workId: String) {
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    LaunchedEffect(workId) { vm.writingAi.loadAssist(workId) }
    val banned = assists[workId]?.banned.orEmpty()
    PhraseListScreen(
        vm,
        title = "我的黑名单",
        items = banned,
        addTitle = "加进黑名单",
        addLabel = "不想再看到的说法",
        addConfirm = "加入黑名单",
        duplicateHint = "这个说法已经在黑名单里了",
        footer = "正文里出现就标出来，AI 一个都不用；最多记 ${WorkAssist.KEEP_BANNED} 条，编辑器里点 AI 腔的“以后都不要”也能加。",
        empty = Triple(LingYueIcons.Warning, "黑名单还是空的", "不想在正文里再看到的说法，点右上角“+”加进来，以后会标出来。"),
        deleteDescription = { "从黑名单删去「$it」" },
        onAdd = { phrase -> vm.writingAi.updateAssist(workId) { it.ban(phrase) } },
        onDelete = { b -> vm.writingAi.updateAssist(workId) { it.unban(b) } },
    )
}

/**
 * 从改稿学到的：“这章写完了”时从作者的改稿里学到、作者勾过的写法规则。这里能看、能删、能手动加（照“我的黑名单”）。
 * 最近加的排在最上面；AI 写正文、改稿时带最近的 [WorkAssist.PROMPT_LEARNED] 条。
 */
@Composable
fun WorkLearnedScreen(vm: AppViewModel, workId: String) {
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    LaunchedEffect(workId) { vm.writingAi.loadAssist(workId) }
    val learned = assists[workId]?.learned.orEmpty()
    PhraseListScreen(
        vm,
        title = "从改稿学到的",
        items = learned,
        addTitle = "加一条写法",
        addLabel = "一条写法规则",
        addConfirm = "加进去",
        duplicateHint = "这一条已经有了",
        footer = "AI 写正文、改稿时照着写，带最近 ${WorkAssist.PROMPT_LEARNED} 条、最多记 ${WorkAssist.KEEP_LEARNED} 条；收尾时学到的你勾了也记在这里。",
        empty = Triple(LingYueIcons.Bulb, "还没有学到的写法", "比如“对白后面不要再解释人物的心思”，点右上角“+”加进来以后 AI 照着写。"),
        deleteDescription = { "删去「$it」" },
        onAdd = { rule -> vm.writingAi.updateAssist(workId) { it.learn(rule) } },
        onDelete = { r -> vm.writingAi.updateAssist(workId) { it.unlearn(r) } },
    )
}

/**
 * 黑名单、学到的写法共用的一页：列表在上（最近加的在最上面，一行一条、右边红色删除），右上“+”弹对话框加一条。
 * 作者来这页多半是看已有的：以前“加一条”的输入框压在最上面，列表要往下翻。空着时整页一个空状态。
 * 对话框里空着或已经有了时确认键不能点，下面一行说为什么。
 */
@Composable
private fun PhraseListScreen(
    vm: AppViewModel,
    title: String,
    items: List<String>,
    addTitle: String,
    addLabel: String,
    addConfirm: String,
    duplicateHint: String,
    footer: String,
    empty: Triple<ImageVector, String, String>,
    deleteDescription: (String) -> String,
    onAdd: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    SubPageScaffold(
        title,
        onBack = { vm.back() },
        actions = {
            IconButton(onClick = { adding = true }, modifier = Modifier.padding(end = 12.dp)) { Icon(LingYueIcons.Add, contentDescription = addTitle) }
        },
    ) { padding ->
        val c = LocalGroupedColors.current
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item(key = "list") {
                // 一条都没有时整块用空状态，不在卡片里只放一行“还没有”。
                if (items.isEmpty()) {
                    EmptyState(empty.first, empty.second, empty.third, action = addConfirm to { adding = true })
                    FooterText(footer, Modifier.padding(horizontal = 28.dp))
                } else {
                    GroupedSection(header = "${items.size} 条", footer = footer) {
                        items.asReversed().forEach { b ->
                            row {
                                GroupedRow {
                                    Text(b, color = c.label, fontSize = TypeScale.Body, modifier = Modifier.weight(1f))
                                    IconButton(onClick = { onDelete(b) }) {
                                        Icon(LingYueIcons.Delete, contentDescription = deleteDescription(b), tint = c.destructive)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (adding) {
            var input by remember { mutableStateOf("") }
            val phrase = input.trim()
            val canAdd = phrase.isNotEmpty() && phrase !in items
            GlassDialog(show = true, title = addTitle, onDismissRequest = { adding = false }) {
                GroupedTextField(
                    value = input,
                    // 一条不跨段：换行去掉。
                    onValueChange = { input = it.replace("\n", "") },
                    label = addLabel,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (phrase.isNotEmpty() && !canAdd) {
                    Text(duplicateHint, color = c.secondary, fontSize = TypeScale.Footnote, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                }
                DialogButtons(
                    onDismiss = { adding = false },
                    onConfirm = {
                        adding = false
                        onAdd(phrase)
                    },
                    confirmText = addConfirm,
                    confirmEnabled = canAdd,
                )
            }
        }
    }
}
