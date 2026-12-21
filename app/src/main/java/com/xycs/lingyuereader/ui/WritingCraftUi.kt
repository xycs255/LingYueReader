package com.xycs.lingyuereader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.AuthorSample
import com.xycs.lingyuereader.data.StyleSample
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.ui.glass.GlassDialog
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/** 作者样章一段在列表里的样子：前多少字、出自哪一章（章不在了、自己贴的不写）。 */
internal fun samplePreview(sample: AuthorSample, chapterTitle: String?): String {
    val head = sample.text.replace('\n', ' ').let { if (it.length > SAMPLE_PREVIEW) it.take(SAMPLE_PREVIEW) + "……" else it }
    return if (chapterTitle.isNullOrBlank()) head else "出自「$chapterTitle」：$head"
}

/** 样章列表里每段先显示多少字。 */
private const val SAMPLE_PREVIEW = 60

/**
 * 一部作品的“写法”：AI 照这些写——这部书的口味、作者样章（自己挑的一两段，AI 学语感）、别这样写（黑名单、查 AI 腔、学到的），
 * 还有没定样章时自动挑的文风范例。都是写作台“写”“选中改”组装资料时读的（[com.xycs.lingyuereader.ai.WritingContext]）。
 */
@Composable
fun WorkCraftScreen(vm: AppViewModel, workId: String) {
    val assists by vm.writingAi.assists.collectAsStateWithLifecycle()
    LaunchedEffect(workId) { vm.writingAi.loadAssist(workId) }
    val assist = assists[workId] ?: WorkAssist()
    val work = vm.writing.works.collectAsStateWithLifecycle().value.firstOrNull { it.id == workId }
    var flavor by rememberAssistText(vm, workId, { it.flavor }) { a, text -> a.copy(flavor = text) }
    // 旧“整理”时代存下的文风说明：现在不再发给 AI，有值时才露出来，给作者看、改或清掉（字段照旧保存、随备份走）。
    var style by rememberAssistText(vm, workId, { it.style }) { a, text -> a.copy(style = text) }
    val showStyle = remember(workId, assists[workId] != null) { assist.style.isNotBlank() }
    var picking by remember { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    val snackbar = rememberAppMessages(vm)
    SubPageScaffold("写法", onBack = { vm.back() }, snackbar = snackbar) { padding ->
        // 读到这部书的设置前不显示：否则开关按默认值切，切出来的和作者以为的相反。
        if (assists[workId] == null) return@SubPageScaffold
        val c = LocalGroupedColors.current
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                GroupedSection(header = "这部书的口味", footer = "一两句话说清这部书读起来是什么味道。AI 写正文时照这个口味写。") {
                    row {
                        GroupedTextField(
                            value = flavor,
                            onValueChange = { flavor = it },
                            // 示例写成“比如：……”，不像是作者已经填过的一句。
                            label = "比如：$FLAVOR_EXAMPLE",
                            useLabelAsPlaceholder = true,
                            modifier = Modifier.fillMaxWidth().padding(12.dp).heightIn(min = 64.dp, max = 160.dp),
                        )
                    }
                }
                if (showStyle) {
                    GroupedSection(
                        header = "以前记下的文风",
                        footer = "这是以前“整理”用的文风说明，现在 AI 不再读它。想留着照着写口味，可以挪到上面；不要了就清空。",
                    ) {
                        row {
                            GroupedTextField(
                                value = style,
                                onValueChange = { style = it },
                                label = "以前记下的文风",
                                modifier = Modifier.fillMaxWidth().padding(12.dp).heightIn(min = 64.dp, max = 160.dp),
                            )
                        }
                    }
                }
                GroupedSection(
                    header = "作者样章",
                    footer = "挑一两段你自己写的、最满意的，AI 照这几段的语感写，不照抄内容。最多 ${WorkAssist.MAX_SAMPLES} 段，" +
                        "每段 ${WorkAssist.SAMPLE_CHARS} 字以内。定了样章，下面自动挑的文风范例就不再带。",
                ) {
                    if (assist.samples.isEmpty()) row { EmptyRow("还没有样章") }
                    assist.samples.forEach { s ->
                        row {
                            var open by remember(s.id) { mutableStateOf(false) }
                            Column(
                                Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    if (open) s.text else samplePreview(s, s.from?.let { id -> work?.chapter(id)?.title }),
                                    color = c.label,
                                    fontSize = TypeScale.Body,
                                    lineHeight = TypeScale.BodyLine,
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${s.text.length} 字", color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.weight(1f))
                                    PillButton("不用这段", { vm.writingAi.removeSample(workId, s.id) })
                                }
                            }
                        }
                    }
                    if (assist.samples.size < WorkAssist.MAX_SAMPLES) {
                        row { ActionRow("从写过的章里挑一段") { picking = true } }
                        row { ActionRow("自己贴一段") { pasting = true } }
                    }
                }
                GroupedSection(
                    header = "别这样写",
                    footer = "黑名单里的说法正文里出现就标出、AI 不用；查 AI 腔开着时，内置的套话清单也一样。学到的写法是收尾时从你的改稿里学的，AI 照着写。",
                ) {
                    row {
                        NavRow("我的黑名单", value = if (assist.banned.isEmpty()) "空" else "${assist.banned.size} 条") {
                            vm.open(Screen.WorkBanned(workId))
                        }
                    }
                    row {
                        ToggleRow("查 AI 腔", assist.aiCliche) { on ->
                            vm.writingAi.updateAssist(workId) { it.copy(aiCliche = on) }
                        }
                    }
                    row {
                        NavRow("从改稿学到的", value = if (assist.learned.isEmpty()) "空" else "${assist.learned.size} 条") {
                            vm.open(Screen.WorkLearned(workId))
                        }
                    }
                }
                // 没定样章时 AI 用自动挑的文风范例：开关、带多少、看看挑了哪几段。
                StyleSamplesSection(vm, workId, assist)
                StyleSamplesMoreSection(vm, workId, assist, header = null)
            }
        }
        if (picking) SamplePickDialog(vm, workId, onDismiss = { picking = false }) { s ->
            picking = false
            vm.writingAi.addSample(workId, s.text, s.chapterId)?.let { vm.showMessage(it) }
        }
        if (pasting) SamplePasteDialog(onDismiss = { pasting = false }) { text ->
            val problem = vm.writingAi.addSample(workId, text)
            if (problem == null) pasting = false
            problem
        }
    }
}

/** 从写过的章里挑一段当样章：候选按挑文风范例的办法挑（[com.xycs.lingyuereader.WritingAi.sampleCandidates]），点一段就加上。 */
@Composable
private fun SamplePickDialog(vm: AppViewModel, workId: String, onDismiss: () -> Unit, onPick: (StyleSample) -> Unit) {
    var list by remember { mutableStateOf<List<StyleSample>?>(null) }
    LaunchedEffect(workId) {
        list = try {
            vm.writingAi.sampleCandidates(workId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }
    GlassDialog(show = true, title = "挑一段样章", summary = "从写过的章里挑出的几段，点一段就加成样章。", onDismissRequest = onDismiss) {
        val c = LocalGroupedColors.current
        val shown = list
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                shown == null -> Text("正在挑……", color = c.secondary, fontSize = TypeScale.Caption)
                shown.isEmpty() -> Text("还没有能挑的段落：先多写几章，每段要有 200 字以上的叙述、对白或动作场面。也可以自己贴一段。", color = c.secondary, fontSize = TypeScale.Caption)
                else -> shown.forEach { s ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onPick(s) }.padding(vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${s.kind.label} · 出自「${s.chapterTitle}」 · ${s.text.length} 字",
                            color = c.secondary,
                            fontSize = TypeScale.Caption,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(s.text, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        DialogOkButton("取消", primary = false, onClick = onDismiss)
    }
}

/** 自己贴一段样章。[onAdd] 返回加不了的原因（空的、太长、满了），加上了返回空。 */
@Composable
private fun SamplePasteDialog(onDismiss: () -> Unit, onAdd: (String) -> String?) {
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    GlassDialog(show = true, title = "自己贴一段", summary = problem ?: "贴一段你写的、最满意的，${WorkAssist.SAMPLE_CHARS} 字以内。", onDismissRequest = onDismiss) {
        GroupedTextField(
            value = text,
            onValueChange = { text = it; problem = null },
            label = "样章",
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 280.dp),
        )
        DialogButtons(
            onDismiss = onDismiss,
            onConfirm = { problem = onAdd(text) },
            confirmText = "加上",
            confirmEnabled = text.isNotBlank(),
        )
    }
}
