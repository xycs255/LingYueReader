package com.xycs.lingyuereader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.data.AiPack
import com.xycs.lingyuereader.data.BriefItem
import com.xycs.lingyuereader.data.ChapterBrief
import com.xycs.lingyuereader.ui.glass.GlassDialog
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 写作这几页共用的骨架：二级页骨架（标题栏带返回），内容是一列分组。
 * 配色由骨架提供：[content]、[overlay] 里读 [LocalGroupedColors]，不能在外面先读好（外面读到的会报错）。
 */
@Composable
private fun WritingPage(vm: AppViewModel, title: String, content: LazyListScope.() -> Unit, overlay: @Composable () -> Unit = {}) {
    val snackbar = rememberAppMessages(vm)
    SubPageScaffold(title, onBack = { vm.back() }, snackbar = snackbar) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
            content = content,
        )
        overlay()
    }
}

/**
 * 本章资料：写这一章时带给 AI 的设定——常用文档、前情、故事账本到这一章为止的快照、出场人物的人物卡、
 * 到这一章为止知道的事、还不该知道的事、伏笔、提到这一章的细纲和设定。只是看，按章自动挑，不用手动选。
 */
@Composable
fun ChapterBriefScreen(vm: AppViewModel, workId: String, chapterId: String) {
    var brief by remember { mutableStateOf<ChapterBrief?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<BriefItem?>(null) }
    var pack by remember { mutableStateOf<AiPack?>(null) }
    val aiConfig by vm.aiConfig.collectAsStateWithLifecycle()
    LaunchedEffect(workId, chapterId, aiConfig) {
        brief = vm.writing.brief(workId, chapterId)
        pack = runCatching { vm.writingAi.aiPack(workId) }.getOrNull()
        loaded = true
    }
    WritingPage(vm, "本章资料", content = {
        item {
            // 配色要在 WritingPage 提供的配色里面读，不能在外面先读好。
            val c = LocalGroupedColors.current
            val b = brief
            val p = pack
            if (!loaded) {
                LoadingState("正在挑这一章的资料……")
                return@item
            }
            // 联网的服务商：设定包照作者的工作说明整份给，AI 自己查；这里列出它拿到了什么，下面是随这一章带的提示。
            if (p != null && (p.instructions.isNotEmpty() || p.knowledge.isNotEmpty() || p.onDemand.isNotEmpty())) {
                GroupedSection(
                    header = "AI 拿到的设定包",
                    footer = "照设定包里的工作说明办：工作说明和知识库（最多约 ${p.budget / 10_000} 万字）放在每次请求的最前面，放不下的 AI 按需查。",
                ) {
                    p.instructions.forEach { d -> row { TwoLine(d.title, "工作说明 · 放在最前面") } }
                    p.knowledge.forEach { d -> row { TwoLine(d.title, "知识库 · 整份 · ${d.kind.label}") } }
                    p.onDemand.forEach { d ->
                        val overflow = d in p.overflow
                        row {
                            TwoLine(
                                d.title,
                                (if (overflow) "知识库放不下，改为按需查" else "按需查阅") + " · ${d.kind.label}",
                                trailing = if (overflow) ({ Tag("放不下", c.warning) }) else null,
                            )
                        }
                    }
                }
            }
            if (b == null || b.isEmpty) {
                GroupedSection(footer = "设定包里放了文档，这里就会按章挑出要带给 AI 的部分。") {
                    row { EmptyRow("还没有可带的资料。") }
                }
            }
            if (b != null && !b.isEmpty) {
                val total = b.render()?.length ?: 0
                GroupedSection(
                    header = if (p != null) "随这一章带的提示" else null,
                    footer = if (p != null) {
                        "设定包里写这一章的原文、出场人物、前情、故事账本、伏笔、还不该知道的事，随每次请求带上，AI 不用自己去找。"
                    } else {
                        "本机模型上下文小、不能自己查，按章挑着带，约 $total 字。人物按名字、称呼在正文和细纲卡里认；" +
                            "察觉表按“第几章”“第几卷”分已知道和还不该知道；前几章没写摘要的用它们的细纲当前情。" +
                            "短的常用文档整份带，长的切成小块，单独写到这一章的、写到出场人物的、和细纲用词相近的先带，隔了一卷以上的后文不带。"
                    },
                ) {
                    row {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("第 ${b.chapter} 章 · 第 ${b.volume} 卷", color = c.label, fontSize = TypeScale.Headline)
                            Text(if (b.present.isEmpty()) "正文和细纲卡里还没认出人物" else "出场：" + b.present.joinToString("、"), color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                        }
                    }
                }
                // 联网的服务商：设定包整份给了，按块挑的那些不再带，只列前情。故事账本放在前情之后，和发给 AI 的顺序一样。
                @Composable
                fun groups(list: List<BriefItem>) = list.filter { p == null || it.group == "前情" }.groupBy { it.group }.forEach { (group, items) ->
                    GroupedSection(header = group) {
                        items.forEach { item -> row { NavRow(item.title, subtitle = item.reason + " · ${item.text.length} 字", subtitleMaxLines = 1) { open = item } } }
                    }
                }
                groups(b.items.take(b.ledgerAt))
                b.ledger?.let { s ->
                    val rows = ledgerRows(s)
                    GroupedSection(
                        header = "故事账本 · 到第 ${s.chapter} 章为止",
                        footer = "账本里到这一章的进展放在前情后面带给 AI（约 ${b.ledgerText?.length ?: 0} 字，远的先省）；和察觉表、伏笔表重复的以账本为准。",
                    ) {
                        rows.take(LEDGER_ROWS).forEach { r -> row { TwoLine(r.title, r.subtitle, trailing = r.tag?.let { t -> { Tag(t, c.warning) } }) } }
                        if (rows.size > LEDGER_ROWS) row { EmptyRow("还有 ${rows.size - LEDGER_ROWS} 条没列出") }
                        row { NavRow("打开故事账本") { vm.open(Screen.WorkLedger(workId, chapterId)) } }
                    }
                }
                groups(b.items.drop(b.ledgerAt))
                if (b.due.isNotEmpty() || b.open.isNotEmpty()) {
                    GroupedSection(header = "伏笔") {
                        b.due.forEach { f -> row { TwoLine(f.what, "计划这一章回收" + ChapterBrief.foreshadowWhen(f), trailing = { Tag("该回收", c.warning) }) } }
                        (b.open - b.due.toSet()).forEach { f -> row { TwoLine(f.what, "还没回收" + ChapterBrief.foreshadowWhen(f)) } }
                    }
                }
                if (b.notYet.isNotEmpty()) {
                    GroupedSection(header = "还不该知道的", footer = "察觉表里时间在这一章之后的条目：提醒 AI 别让人物提前知道或说破。") {
                        b.notYet.forEach { n -> row { TwoLine(n, null) } }
                    }
                }
            }
        }
    }) {
        val c = LocalGroupedColors.current
        open?.let { item ->
            GlassDialog(show = true, title = item.title, summary = item.reason, onDismissRequest = { open = null }) {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text(item.text, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
                }
                DialogOkButton("好") { open = null }
            }
        }
    }
}

/** 本章资料页里账本那一组最多列几行。 */
private const val LEDGER_ROWS = 40
