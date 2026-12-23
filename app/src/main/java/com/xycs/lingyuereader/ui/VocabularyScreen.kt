package com.xycs.lingyuereader.ui

import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import com.xycs.lingyuereader.data.DictGloss
import com.xycs.lingyuereader.ui.glass.PaperCard
import com.xycs.lingyuereader.ui.glass.PaperScaffold
import androidx.compose.ui.graphics.Color
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.data.VocabWord
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.SnackbarResult
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 生词本：查词时收进来的词，分“学习中”和“已掌握”，可以翻卡片复习、导出。 */
@Composable
fun VocabularyScreen(vm: AppViewModel) {
    val words by vm.vocabulary.words.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    // AI 例句边生成边变：只在卡片里读，不让每个流式片段都把整页（和下面按全部生词算的东西）重算一遍。
    val vocabAi = vm.vocabulary.examples.collectAsStateWithLifecycle()
    val filling by vm.vocabulary.filling.collectAsStateWithLifecycle()
    val snackbar = rememberAppMessages(vm)
    var mastered by rememberSaveable { mutableStateOf(false) }
    var reviewing by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 上一个“已删除，撤销”提示：再删一个词时先收起它，免得提示排成长队。
    var undoing by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(Unit) { vm.vocabulary.reload() }
    val learning = remember(words) { words.filterNot { it.mastered } }
    // 到期的词：按遗忘曲线排到今天或更早的。
    val now = remember(words) { System.currentTimeMillis() }
    val due = remember(learning, now) { learning.filter { it.isDue(now) }.sortedWith(compareBy({ it.due }, { it.addedAt })) }
    val shown = remember(words, mastered) { words.filter { it.mastered == mastered } }
    val anyBlank = remember(words) { words.any { DictGloss.clean(it.gloss).isBlank() } }

    // 点“开始”那一刻到期的词是这一轮；答的时候外面的到期词会变，这一轮不变。
    val round = remember(reviewing) { ReviewRound(if (reviewing) due else emptyList()) }

    // 和书架、统计、我的一样用宋体大标题；复习时换成带返回的二级页顶栏。
    PaperScaffold(
        topBar = {
            val barActions: @Composable RowScope.() -> Unit = {
                    // 开了 AI 助手、有词还没释义时：一键补上中文释义。
                    if (!reviewing && aiConfig.ready && anyBlank) {
                        if (filling) {
                            Spinner(Modifier.padding(horizontal = 14.dp), size = 20.dp, color = MiuixTheme.colorScheme.primary)
                        } else {
                            BarIconButton(LingYueIcons.Sparkle, "AI 补释义", vm.vocabulary::fillGlosses)
                        }
                    }
                    if (!reviewing && words.isNotEmpty()) {
                        BarIconButton(LingYueIcons.Share, "导出生词本", {
                            val list = words
                            scope.launch { shareVocabulary(context) { vm.vocabulary.markdown(list) }?.let { snackbar.showSnackbar(it) } }
                        })
                    }
            }
            if (reviewing) {
                ReviewColors {
                    SubPageTopBar("复习生词", onBack = { reviewing = false }, actions = {
                        if (!round.done) {
                            Text("${round.index + 1} / ${round.deck.size}", color = LocalGroupedColors.current.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(end = 14.dp))
                        }
                        barActions()
                    })
                }
            } else {
                PageTopBar("生词本", actions = barActions)
            }
        },
        snackbar = snackbar,
    ) { padding ->
        if (reviewing) {
            ReviewColors {
                Review(
                    round,
                    Modifier.background(LocalGroupedColors.current.background).padding(padding).padding(bottom = LocalTabBarInset.current),
                    onAnswer = { w, known -> vm.vocabulary.review(w.word, known) },
                    onDone = { reviewing = false },
                )
            }
            return@PaperScaffold
        }
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + LocalTabBarInset.current + 24.dp),
            overscrollEffect = null,
        ) {
            item {
                ProvideGroupedColors {
                    val c = LocalGroupedColors.current
                    Column(Modifier.padding(top = 2.dp)) {
                        // 分段控件铺满一行，左右和下面的词卡一样缩进 12dp。
                        SegmentedControl(
                            listOf(false to "学习中 ${learning.size}", true to "已掌握 ${words.size - learning.size}"),
                            mastered,
                            Modifier.padding(horizontal = 12.dp),
                        ) { mastered = it }
                        if (due.isNotEmpty()) {
                            // 复习是分段控件下面单独的一张朱浅卡片：左边宋体大数字，右边“开始 ›”，整张能点。
                            ReviewBanner(due.size, Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 6.dp)) { reviewing = true }
                        } else if (learning.isNotEmpty()) {
                            val next = learning.minOf { it.due }
                            Text(
                                "下次复习：${dueLabel(next, now)}",
                                color = c.secondary,
                                fontSize = TypeScale.Caption,
                                modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 2.dp, bottom = 10.dp),
                            )
                        }
                    }
                }
            }
            if (shown.isEmpty()) {
                item {
                    when {
                        words.isEmpty() -> EmptyState(LingYueIcons.Star, "还没有生词", "读书时长按一个词，在查词面板里点星号，就收进来了。")
                        mastered -> EmptyState(LingYueIcons.Check, "还没有掌握的词", "复习时点“记得”，记牢的词会挪到这里。")
                        else -> EmptyState(LingYueIcons.Check, "都掌握了", "学习中的词都记住了。")
                    }
                }
            }
            items(shown, key = { it.word }) { w ->
                // 只有正在生成例句的这张卡跟着流式片段重组。
                val ai by remember(w.word) { derivedStateOf { vocabAi.value[w.word] } }
                WordCard(
                    w,
                    // 标为掌握、删除、切换标签时，其余的词滑到新位置。
                    modifier = Modifier.animateItem(Motion.listItem(), Motion.listItem(), Motion.listItemExit()),
                    onToggleMastered = { vm.vocabulary.setMastered(w.word, !w.mastered) },
                    onRemove = {
                        // 删除不再确认，但给几秒撤销：原样放回原来的位置。
                        val index = words.indexOfFirst { it.word == w.word }
                        vm.vocabulary.remove(w.word)
                        undoing?.cancel()
                        undoing = scope.launch {
                            if (snackbar.showSnackbar("已删除“${w.word}”", actionLabel = "撤销") == SnackbarResult.ActionPerformed) {
                                vm.vocabulary.restore(w, index)
                            }
                        }
                    },
                    ai = ai,
                    onAi = { vm.vocabulary.example(w.word) }.takeIf { aiConfig.ready },
                )
            }
        }
    }
}

/** 今天要复习的词：朱浅底的卡片，左边朱色小方块里是个数，整张是一个按钮。 */
@Composable
private fun ReviewBanner(count: Int, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.Large))
            .background(c.accentSoft)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.Card + 2.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 要复习几个：朱色小方块里宋体白字，一眼看到数。
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(Radius.Medium)).background(c.tint), contentAlignment = Alignment.Center) {
            Text("$count", color = c.onTint, style = TypeScale.title, maxLines = 1)
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text("今天要复习 $count 个词", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium)
            Text("翻卡片过一遍", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
        }
        Text("开始 ›", color = c.tint, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
    }
}

private val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)

/**
 * 一个生词：卡片里左右留 16dp。第一行词、读音，右边两个小图标（标为掌握 / 删除）；
 * 下面释义、书里的原句（左边一道竖线，像引文），最后一行灰色小字写出处和下次复习。
 */
@Composable
private fun WordCard(
    w: VocabWord,
    modifier: Modifier = Modifier,
    onToggleMastered: () -> Unit,
    onRemove: () -> Unit,
    /** 正在生成的 AI 例句。 */
    ai: com.xycs.lingyuereader.ai.AiTurn? = null,
    /** 开了 AI 助手时：生成例句和用法。 */
    onAi: (() -> Unit)? = null,
) {
    val scheme = MiuixTheme.colorScheme
    PaperCard(modifier.padding(horizontal = 12.dp, vertical = 6.dp), insideMargin = PaddingValues(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(w.word, style = TypeScale.title)
            if (w.reading.isNotBlank()) {
                Text(w.reading, color = scheme.onSurfaceVariantSummary, fontSize = TypeScale.Caption, modifier = Modifier.padding(start = 10.dp))
            }
            Spacer(Modifier.weight(1f))
            if (onAi != null && ai == null) CardAction(LingYueIcons.Sparkle, if (w.example.isBlank()) "AI 例句" else "重新生成例句", onAi)
            CardAction(if (w.mastered) LingYueIcons.Timer else LingYueIcons.Check, if (w.mastered) "重新学习" else "已掌握", onToggleMastered)
            CardAction(LingYueIcons.Delete, "删除", onRemove)
        }
        Column(Modifier.padding(end = 8.dp)) {
            val gloss = DictGloss.clean(w.gloss)
            if (gloss.isNotBlank()) Text(gloss, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.padding(top = 4.dp))
            if (gloss.isNotBlank() && w.source.isNotBlank()) {
                Text("释义：${w.source}", color = scheme.onSurfaceVariantSummary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, modifier = Modifier.padding(top = 4.dp))
            }
            if (w.context.isNotBlank()) {
                Row(Modifier.padding(top = 10.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
                    Box(Modifier.width(2.dp).fillMaxHeight().clip(Radius.Full).background(scheme.primary.copy(alpha = 0.4f)))
                    // 书里的原句用楷体，和释义（黑体）分得开，像夹在书里的摘抄。
                    Text(
                        highlighted("“${w.context}”", w.word),
                        style = TypeScale.note,
                        color = scheme.onSurfaceVariantSummary,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
            }
            // AI 例句：生成中边出边显示，存下的直接显示。
            val example = ai?.answer?.takeIf { it.isNotBlank() } ?: w.example.takeIf { it.isNotBlank() }
            if (example != null || ai != null) {
                Column(
                    Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(Radius.Medium)).background(scheme.primary.copy(alpha = 0.07f)).padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("AI 例句", color = scheme.primary, fontSize = TypeScale.Footnote, fontWeight = FontWeight.Medium)
                    when {
                        ai?.error != null -> Text(ai.error, color = LocalGroupedColors.current.danger, fontSize = TypeScale.Caption)
                        // AI 写的字一律楷体。
                        example != null -> Text(example.trim(), style = TypeScale.note, modifier = Modifier.padding(top = 2.dp))
                        else -> Text("正在生成……", color = scheme.onSurfaceVariantSummary, fontSize = TypeScale.Caption)
                    }
                }
            }
            Text(
                listOfNotNull(
                    shortTitle(w.bookTitle).takeIf { it.isNotBlank() }?.let { "《$it》" },
                    dateFormat.format(Date(w.addedAt)),
                    if (w.mastered) null else "下次复习 " + dueLabel(w.due, System.currentTimeMillis()),
                ).joinToString(" · "),
                fontSize = TypeScale.Footnote,
                color = scheme.onSurfaceVariantActions,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

/** 卡片右上角的小图标按钮：图标 20dp，能点的范围 40dp。 */
@Composable
private fun CardAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(Radius.XLarge))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
    }
}

/** 书名太长时（“《渡灯》（校对版全本）作者：…”）只留书名号里的那段。 */
private fun shortTitle(title: String): String =
    Regex("《([^》]+)》").find(title)?.groupValues?.get(1)?.trim() ?: title.trim()

private fun highlighted(text: String, word: String) = buildAnnotatedString {
    append(text)
    var i = text.indexOf(word)
    while (i >= 0 && word.isNotEmpty()) {
        addStyle(SpanStyle(fontWeight = FontWeight.Bold), i, i + word.length)
        i = text.indexOf(word, i + word.length)
    }
}

/** 下次复习的日子：今天、明天、后天，或几月几日。 */
internal fun dueLabel(due: Long, now: Long): String {
    val days = ((VocabularyDays.startOfDay(due) - VocabularyDays.startOfDay(now)) / VocabularyDays.DAY).toInt()
    return when {
        days <= 0 -> "今天"
        days == 1 -> "明天"
        days == 2 -> "后天"
        else -> SimpleDateFormat("M月d日", Locale.CHINA).format(Date(due))
    }
}

private typealias VocabularyDays = com.xycs.lingyuereader.data.Vocabulary.Companion

/** 复习的配色：墨水屏上只用黑白，卡片靠一道黑线分出来；平时照旧。 */
@Composable
private fun ReviewColors(content: @Composable () -> Unit) {
    if (!Effects.reduced) return ProvideGroupedColors(content = content)
    val dark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    ProvideGroupedColorsValue(remember(dark) { eInkGroupedColors(dark) }, content)
}

/** 一轮复习：定下的顺序、翻到第几张、答过的结果。 */
private class ReviewRound(words: List<VocabWord>) {
    // 复习开始时定下这一轮的顺序（最早到期的在前）。
    val deck = words.toMutableStateList()
    // 复习中每答一个，外面到期的词就会变；这一轮有几个词以开始时为准。
    val total = words.size
    private val requeued = mutableSetOf<String>()
    // 最后一次还答“不熟”的词。
    private val forgotten = mutableSetOf<String>()
    var index by mutableIntStateOf(0)
        private set
    var revealed by mutableStateOf(false)
    val done: Boolean get() = index >= deck.size
    val missed: Int get() = forgotten.size

    /** 还不熟的这一轮最后再出现一次。 */
    fun answer(w: VocabWord, known: Boolean) {
        if (known) forgotten -= w.word else {
            forgotten += w.word
            if (requeued.add(w.word)) deck.add(w)
        }
        revealed = false
        index++
    }
}

/**
 * 翻卡片复习到期的词：先看词和原句，想一想，点一下整张卡看释义，再答“记得”或“还不熟”。
 * 记得的按遗忘曲线排到以后；还不熟的这一轮最后再出现一次。最上面一条细线是这一轮的进度，第几张写在标题栏右边。
 */
@Composable
private fun Review(round: ReviewRound, modifier: Modifier, onAnswer: (VocabWord, Boolean) -> Unit, onDone: () -> Unit) {
    val c = LocalGroupedColors.current
    if (round.done) {
        ReviewDone(round, modifier, onDone)
        return
    }
    Column(modifier.fillMaxSize().padding(start = Spacing.Page, end = Spacing.Page, top = 8.dp, bottom = Spacing.Page), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        val w = round.deck[round.index]
        val haptic = LocalHapticFeedback.current
        FillBar((round.index + 1f) / round.deck.size, Modifier.fillMaxWidth(), height = 3.dp)
        // 换下一个词：旧卡往左滑走，新卡从右边进来。
        AnimatedContent(
            targetState = round.index,
            transitionSpec = {
                (slideInHorizontally(Motion.emphasized()) { it / 2 } + fadeIn(Motion.standard())) togetherWith
                    (slideOutHorizontally(Motion.exit(Motion.MEDIUM)) { -it / 2 } + fadeOut(Motion.exit()))
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "card",
        ) { i ->
            val card = round.deck.getOrNull(i) ?: return@AnimatedContent
            FlipCard(card, round.revealed && i == round.index, c) { round.revealed = !round.revealed }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            fun answer(known: Boolean) {
                haptic.performHapticFeedback(if (known) HapticFeedbackType.Confirm else HapticFeedbackType.Reject)
                onAnswer(w, known)
                round.answer(w, known)
            }
            OutlineButton("还不熟", { answer(false) }, Modifier.weight(1f))
            PrimaryButton("记得", { answer(true) }, Modifier.weight(1f))
        }
    }
}

/** 复习完了：这一轮几个词的大数字、记得几个、还不熟几个，一个墨色按钮回生词本。 */
@Composable
private fun ReviewDone(round: ReviewRound, modifier: Modifier, onDone: () -> Unit) {
    val c = LocalGroupedColors.current
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 32.dp, end = 32.dp, top = 24.dp, bottom = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text("${round.total}", color = c.label, style = TypeScale.display)
        Text("复习完了", color = c.label, style = TypeScale.title)
        Text("记得 ${round.total - round.missed} 个，还不熟 ${round.missed} 个。", color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
        Text("记得的会隔几天再出现，越熟隔得越久。", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, textAlign = TextAlign.Center)
        PrimaryButton("返回生词本", onDone, Modifier.padding(top = 16.dp), fill = false)
    }
}

/** 复习卡：正面是词、原句和出自哪本书，点一下整张翻到背面看读音和释义，再点翻回来。 */
@Composable
private fun FlipCard(w: VocabWord, revealed: Boolean, c: GroupedColors, onFlip: () -> Unit) {
    val angle by animateFloatAsState(if (revealed) 180f else 0f, Motion.emphasized(), label = "flip")
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                rotationY = angle
                cameraDistance = 14f * density
            }
            .cardSurface(c)
            .clickable(onClickLabel = if (revealed) "翻回正面" else "看释义", onClick = onFlip)
            .semantics { contentDescription = if (revealed) "复习卡背面" else "复习卡正面" },
    ) {
        // 转过一半换成背面，背面再转回来免得字是反的。
        val back = angle > 90f
        val tall = maxHeight
        // 字号调大、释义很长时卡片里自己滚，不切字。
        Column(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { if (back) rotationY = 180f }
                .verticalScroll(rememberScrollState())
                .heightIn(min = tall)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            Text(w.word, color = c.label, style = TypeScale.display, textAlign = TextAlign.Center)
            if (back) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (w.reading.isNotBlank()) Text(w.reading, color = c.tint, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, textAlign = TextAlign.Center)
                    Text(w.gloss.ifBlank { "（没有记下释义）" }, color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, textAlign = TextAlign.Center)
                }
            }
            // 背面有 AI 例句就看例句，没有就还是原句。
            val sentence = if (back && w.example.isNotBlank()) w.example.trim() else w.context.trim()
            if (sentence.isNotEmpty()) {
                Box(Modifier.size(28.dp, 1.dp).background(c.outline))
                Text(
                    highlighted(sentence, w.word),
                    color = c.secondary,
                    style = TypeScale.prose.copy(lineBreak = LineBreak.Heading),
                    textAlign = TextAlign.Center,
                )
                if (w.bookTitle.isNotBlank() && sentence == w.context.trim()) {
                    Text("《${shortTitle(w.bookTitle)}》", color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!back) Text("点一下看释义", color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(top = 24.dp))
        }
    }
}

/**
 * 生词本写成 cache/exports 下的 Markdown 文件，再用 FileProvider 分享：整份放进 EXTRA_TEXT，
 * 生词一多就超过跨进程传递的大小上限（约 1MB）而闪退。出错时返回提示，不抛出。
 */
private suspend fun shareVocabulary(context: Context, markdown: () -> String): String? = try {
    val file = withContext(Dispatchers.IO) {
        File(File(context.cacheDir, "exports").apply { mkdirs() }, "生词本.md").apply { writeText(markdown()) }
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "生词本")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "导出生词本").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    null
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    "导出失败：${error.message ?: error.javaClass.simpleName}"
}
