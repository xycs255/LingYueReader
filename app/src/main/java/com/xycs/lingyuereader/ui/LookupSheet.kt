package com.xycs.lingyuereader.ui

import androidx.compose.ui.semantics.heading
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateListOf
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.luminance
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Lookup
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.dict.ZDIC_WORD
import com.xycs.lingyuereader.dict.CharEntry
import com.xycs.lingyuereader.dict.DictInfo
import com.xycs.lingyuereader.dict.MdictEntry
import com.xycs.lingyuereader.dict.WordEntry
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.Icon
import androidx.compose.foundation.layout.offset
import com.xycs.lingyuereader.Follow
import com.xycs.lingyuereader.dict.DictPacks
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.dict.Found
import com.xycs.lingyuereader.dict.LookupResult
import com.xycs.lingyuereader.dict.ZhSense
import com.xycs.lingyuereader.dict.brief
import com.xycs.lingyuereader.dict.reading
import java.io.ByteArrayInputStream
import java.net.URLEncoder

/**
 * 查词面板：先是小卡片，展开是完整释义——词头大字和读音，右边“管理词典”；一排操作（生词本、复制、划线）；
 * 一行微调选区；中文释义（下载的、导入的词典按先后排）、英文释义、字典、相关词语；最后一行再查别处。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LookupSheet(
    lookup: Lookup,
    palette: ReaderPalette,
    vm: AppViewModel,
    full: Boolean,
    onFull: () -> Unit,
    onAnnotate: () -> Unit,
    onManage: () -> Unit,
    tint: Color = palette.accent,
) {
    val context = LocalContext.current
    val vocab by vm.vocabulary.words.collectAsStateWithLifecycle()
    val aiReady by vm.ai.config.collectAsStateWithLifecycle()
    val aiGloss by vm.ai.gloss.collectAsStateWithLifecycle()
    // 开了 AI 助手才有“AI 释义”；只显示当前这个词的。
    val gloss = aiGloss?.takeIf { it.word == lookup.word }?.turn
    val ai = AiGlossState(aiReady.ready, gloss, aiReady.providerLabel, vm.words::askGloss)
    // 人物表里有这个名字：顶上显示人物卡（本机数据，不联网）。
    val characters by vm.study.characters.collectAsStateWithLifecycle()
    val person = remember(lookup.word, characters) { vm.study.characterFor(lookup.word) }
    ProvideReaderColors(palette, tint) {
        val c = LocalGroupedColors.current
        // 先是一张小卡片：词、读音、头几条释义、原句；“完整释义”再展开成整页（各本词典、微调选区、相关词语）。
        // 展开时面板高度顺着长上去，新内容淡入，不一下子跳高。
        AnimatedContent(
            targetState = full,
            transitionSpec = {
                (fadeIn(Motion.standard(Motion.MEDIUM, delay = Motion.SHORT / 2)) togetherWith fadeOut(Motion.exit()))
                    .using(SizeTransform(clip = true) { _, _ -> Motion.standard(Motion.MEDIUM) })
            },
            label = "lookupExpand",
        ) { expanded ->
        if (!expanded) {
            CompactLookup(lookup, vocab.any { it.word == lookup.word }, vm, ai, person, onAnnotate, onFull)
        } else Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            LookupHead(lookup, vm, onManage)
            Row(Modifier.padding(horizontal = Spacing.Page).padding(top = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val inVocab = vocab.any { it.word == lookup.word }
                WordAction(if (inVocab) "已在生词本" else "收入生词本", Modifier.weight(1f), strong = true) {
                    if (inVocab) vm.vocabulary.remove(lookup.word) else vm.words.addToVocabulary()
                }
                WordAction("复制", Modifier.weight(1f)) { copyText(context, lookup.word) }
                if (lookup.range != null) WordAction("划线·批注", Modifier.weight(1f), onClick = onAnnotate)
            }
            if (lookup.range != null) SelectionAdjust(vm.words::adjustSelection)
            Spacer(Modifier.height(20.dp))

            if (person != null) {
                GroupedSection(header = "人物") { row { CharacterCard(person) } }
            }
            val result = lookup.result
            if (result == null) {
                Box(Modifier.padding(horizontal = Spacing.Page)) { LoadingRow("正在查……") }
            } else {
                FullResult(lookup, result, ai, vm, onManage)
            }
            LookupSection("再查别处", "") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // 词典里没有、上面那块里已经能问 AI 时不重复。
                    val settings by vm.dictionaries.settings.collectAsStateWithLifecycle()
                    val keys by vm.dictionaries.keys.collectAsStateWithLifecycle()
                    val follow by vm.words.follow.collectAsStateWithLifecycle()
                    val unknown = remember(result) { result != null && result.brief() == null }
                    val offered = unknown && followsAi(follow?.takeIf { it.word == lookup.word }, FollowSource.usable(lookup.word, settings.follow.off, ai.enabled, keys))
                    if (ai.enabled && ai.turn == null && !offered) PillButton("AI 释义", ai.request, style = PillStyle.Tinted)
                    if (ZDIC_WORD.matches(lookup.word)) PillButton("汉典", { vm.open(Screen.Zdic(lookup.word)) })
                    PillButton("百度汉语", { openUrl(context, "https://hanyu.baidu.com/s?wd=" + encode(lookup.word) + "&ptype=zici") })
                    PillButton("其他 App", { sendToApps(context, lookup.word) })
                }
            }
        }
        }
    }
}

/** 完整释义里查到的各块。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FullResult(lookup: Lookup, result: LookupResult, ai: AiGlossState, vm: AppViewModel, onManage: () -> Unit) {
    val c = LocalGroupedColors.current
    val follow by vm.words.follow.collectAsStateWithLifecycle()
    val settings by vm.dictionaries.settings.collectAsStateWithLifecycle()
    val keys by vm.dictionaries.keys.collectAsStateWithLifecycle()
    val asked = follow?.takeIf { it.word == lookup.word }
    // 词典里没有时 AI 的回答在下面那块里。
    val unknown = remember(result) { result.brief() == null }
    if (ai.turn != null && !(unknown && asked.byAi)) LookupSection("AI 释义", "${ai.provider} · 按原句解释") { AiGlossText(ai.turn, ai.request) }
    val sources = remember(lookup.word, settings, ai.enabled, keys) { FollowSource.usable(lookup.word, settings.follow.off, ai.enabled, keys) }
    // 字典里只有读音、没有释义的单字也算没有，和小卡片一样。
    if (unknown) {
        LookupSection("中文释义", "") {
            FollowBlock(
                asked, sources, settings.follow.auto, ai,
                onAsk = vm.words::followUp, onAuto = vm.dictionaries::setAutoFollow, full = true,
            )
        }
    }
    // 手机里有的，也能看看汉典怎么说：就在这一块的末尾。
    val online = asked?.takeIf { !unknown && it.source != FollowSource.AI }
    val zdic = !unknown && online == null && FollowSource.ZDIC in sources
    if (result.found.isNotEmpty() || online != null || zdic) {
        // 和标题旁边写的一致（见 [LookupHead]）。
        val shown = result.reading(asked?.entry)
        LookupSection("中文释义", if (result.found.isNotEmpty()) "离线" else "") {
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                result.found.forEach { f ->
                    when (f) {
                        is Found.Pack -> PackEntries(f.pack, f.entries, shown)
                        is Found.Imported -> ImportedSection(f.dict, f.entries, vm)
                    }
                }
                val packs = result.found.filterIsInstance<Found.Pack>().map { it.pack }
                if (packs.isNotEmpty()) Column {
                    Text(
                        packs.joinToString("") { p -> if (p == DictPacks.MOE) "中華民國教育部《重編國語辭典修訂本》，${p.license}，按授权原样显示，不改成简体。" else "${p.title}：${p.license}。" },
                        color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
                    )
                    TextAction("授权说明在“管理词典”里", onManage, Modifier.offset(x = (-14).dp))
                }
                if (online != null) Column {
                    OnlineAnswer(online, full = true, missing = false) { vm.words.ask(online.source) }
                    if (online.zdic) TextAction("汉典全部栏目", { vm.open(Screen.Zdic(lookup.word)) }, Modifier.offset(x = (-14).dp))
                }
                if (zdic) AskRow(FollowSource.ZDIC, ai = false) { vm.words.ask(FollowSource.ZDIC) }
            }
        }
    }
    val english: @Composable () -> Unit = {
        if (result.words.isNotEmpty()) LookupSection("英文释义", "离线 · CC-CEDICT") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { result.words.forEach { WordCell(it) } }
        }
    }
    val chars: @Composable () -> Unit = {
        if (result.chars.isNotEmpty()) LookupSection("字典", "离线 · Unihan") {
            Column {
                result.chars.forEachIndexed { i, ch ->
                    if (i > 0) Hairline()
                    CharCell(ch)
                }
            }
        }
    }
    // 查单字时先看字典（读音、部首）。
    if (result.single != null) {
        chars()
        english()
    } else {
        english()
        chars()
    }
    if (result.related.isNotEmpty()) LookupSection("相关词语", "") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { result.related.forEach { w -> PillButton(w, { vm.words.lookupWord(w) }) } }
    }
}

/** 汉典答了，有整页可看。 */
private val Follow.zdic: Boolean get() = source == FollowSource.ZDIC && entry != null

/** 这一问（没接着问就是自己点的）答话的是 AI。 */
private val Follow?.byAi: Boolean get() = this == null || source == FollowSource.AI

/** 完整释义里的一块：宋体标题，右边小字写出处；没有底，左右对齐页边。 */
@Composable
private fun LookupSection(title: String, source: String, content: @Composable () -> Unit) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth().padding(bottom = Spacing.Section)) {
        PageHeading(title) { Text(source, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine) }
        Box(Modifier.padding(horizontal = Spacing.Page)) { content() }
    }
}

/** 查词小卡片：照样稿，词和读音大字，右上角划线、收入生词本；下面是排最前的那本词典的头几条、原句；最底下“AI 释义”和“完整释义”。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompactLookup(lookup: Lookup, inVocab: Boolean, vm: AppViewModel, ai: AiGlossState, person: com.xycs.lingyuereader.ai.BookCharacter?, onAnnotate: () -> Unit, onExpand: () -> Unit) {
    val c = LocalGroupedColors.current
    val context = LocalContext.current
    val result = lookup.result
    val settings by vm.dictionaries.settings.collectAsStateWithLifecycle()
    val packs by vm.dictionaries.packs.collectAsStateWithLifecycle()
    val keys by vm.dictionaries.keys.collectAsStateWithLifecycle()
    val asked by vm.words.follow.collectAsStateWithLifecycle()
    val follow = asked?.takeIf { it.word == lookup.word }
    val sources = remember(lookup.word, settings, ai.enabled, keys) { FollowSource.usable(lookup.word, settings.follow.off, ai.enabled, keys) }
    val brief = remember(result) { result?.brief() }
    // 正显示着“接着问”那一块（选偏了、是书里人物的先不显示它）。
    val asking = result != null && brief == null && !(follow == null && (person != null || lookup.nearby.isNotEmpty()))
    val reading = remember(result, follow?.entry) { result?.reading(follow?.entry).orEmpty() }
    Column(Modifier.padding(start = Spacing.Page, end = Spacing.Page, top = 6.dp, bottom = 12.dp)) {
        // 屏幕矮、字号大放不下时上面滚动，“完整释义”那一行总在。
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                FlowRow(Modifier.weight(1f)) {
                    Text(lookup.word, color = c.label, style = TypeScale.display, modifier = Modifier.padding(end = 12.dp))
                    if (reading.isNotEmpty()) Text(reading, color = c.tint, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, modifier = Modifier.align(Alignment.Bottom).padding(bottom = 6.dp))
                }
                if (lookup.range != null) RoundIcon(LingYueIcons.Highlight, "划线·批注", active = false, onClick = onAnnotate)
                RoundIcon(if (inVocab) LingYueIcons.StarFill else LingYueIcons.Star, if (inVocab) "已在生词本" else "收入生词本", active = true) {
                    if (inVocab) vm.vocabulary.remove(lookup.word) else vm.words.addToVocabulary()
                }
            }
            if (person != null) CharacterCard(person)
            when {
                result == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spinner()
                    Text("正在查……", color = c.secondary, fontSize = TypeScale.Body)
                }
                brief != null -> {
                    val online = follow?.takeIf { it.source != FollowSource.AI }
                    // 汉典答了中文的，就不占地方放英文的了；完整释义里都有。
                    if (!(brief.english && online?.entry != null)) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SourceLabel(brief.source, listOf("离线", brief.note).filter { it.isNotEmpty() }.joinToString(" · "))
                        SenseList(brief.senses, brief = true)
                    }
                    if (online != null) OnlineAnswer(online, full = false, missing = false) { vm.words.ask(online.source) }
                }
                // 书里的人物：人物卡就是要看的。
                person != null && follow == null -> {}
                lookup.nearby.isNotEmpty() && follow == null -> NearbyWords(lookup.word, lookup.nearby, vm.words::adjustSelection, vm.words::lookupNearby) {
                    // 没选偏、就是查这个：先问 AI 的话底下有“AI 释义”。
                    sources.firstOrNull()?.takeIf { it != FollowSource.AI }?.let { AskRow(it, FollowSource.AI in sources, vm.words::followUp) }
                }
                else -> FollowBlock(
                    follow, sources, settings.follow.auto, ai,
                    onAsk = vm.words::followUp, onAuto = vm.dictionaries::setAutoFollow,
                )
            }
            // 自己点的“AI 释义”；词典里没有、接着问来的在上面那块里。
            if (ai.turn != null && !(asking && follow.byAi)) AiGlossBlock(ai, ai.turn)
            if (lookup.context.isNotBlank()) {
                Text("原句：${lookup.context.trim()}", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            // 下着的时候一直显示进度，装好自己收起来。
            if (result != null && packs.installed.isEmpty() && settings.dicts.isEmpty() && settings.offer) {
                PackOffer(packs, vm.dictionaries::download, vm.dictionaries::cancelDownload, vm.dictionaries::dismissOffer)
            }
        }
        Hairline()
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 字号调大放不下时左右滑，“完整释义”总在最右边。
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 手机里查到了的，也能就地看看汉典的；只有英文释义时它排前面。
                if (brief != null && follow == null && FollowSource.ZDIC in sources) {
                    PillButton("汉典", { vm.words.ask(FollowSource.ZDIC) }, style = if (brief.english) PillStyle.Tinted else PillStyle.Plain)
                }
                if (follow?.zdic == true) PillButton("汉典全部栏目", { vm.open(Screen.Zdic(lookup.word)) })
                if (ai.enabled && ai.turn == null && (result != null || person != null) && !(asking && followsAi(follow, sources))) PillButton("AI 释义", ai.request, style = PillStyle.Tinted)
                if (result != null && brief == null) PillButton("百度汉语", { openUrl(context, "https://hanyu.baidu.com/s?wd=" + encode(lookup.word) + "&ptype=zici") })
            }
            Row(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.Medium)).clickable(role = Role.Button, onClick = onExpand).padding(start = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("完整释义", color = c.tint, fontSize = TypeScale.Body)
                Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tint, modifier = Modifier.padding(start = 4.dp).size(14.dp))
            }
        }
    }
}

/** 查词里的 AI 释义：开没开、当前这个词的回答、点了去请求。 */
internal class AiGlossState(val enabled: Boolean, val turn: com.xycs.lingyuereader.ai.AiTurn?, val provider: String, val request: () -> Unit)

/** AI 释义的正文：边到边显示，等待时转圈，出错时给“重试”。 */
@Composable
internal fun AiGlossText(turn: com.xycs.lingyuereader.ai.AiTurn, retry: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (turn.answer.isNotEmpty()) Text(turn.answer.trim(), color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine)
        when {
            turn.error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                ErrorText(turn.error, Modifier.weight(1f))
                Text("重试", color = c.tint, fontSize = TypeScale.Body, modifier = Modifier.clip(RoundedCornerShape(Radius.Small)).clickable(role = Role.Button, onClick = retry).padding(horizontal = 10.dp, vertical = 8.dp))
            }
            turn.loading && turn.answer.isEmpty() -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Spinner()
                Text("正在问 AI……", color = c.secondary, fontSize = TypeScale.Caption)
            }
            turn.end != null -> AnswerEnd(turn.end)
        }
    }
}

/** 卡片右上角的圆钮：44dp，[active] 时铺一层淡强调色。 */
@Composable
private fun RoundIcon(icon: ImageVector, description: String, active: Boolean, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(
        Modifier
            .padding(start = 6.dp)
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) c.tint.copy(alpha = 0.1f) else c.fill)
            .clickable(onClickLabel = description, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) c.tint else c.label, modifier = Modifier.size(20.dp))
    }
}

/** 完整释义的词头：左边大字和读音，右边“管理词典”。 */
@Composable
private fun LookupHead(lookup: Lookup, vm: AppViewModel, onManage: () -> Unit) {
    val c = LocalGroupedColors.current
    val result = lookup.result
    val follow by vm.words.follow.collectAsStateWithLifecycle()
    val reading = result?.reading(follow?.takeIf { it.word == lookup.word }?.entry).orEmpty()
    Row(Modifier.fillMaxWidth().padding(start = Spacing.Page, end = 6.dp, top = 4.dp)) {
        Column(Modifier.weight(1f)) {
            Text(lookup.word, color = c.label, style = TypeScale.display)
            if (reading.isNotEmpty()) Text(reading, color = c.tint, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine)
        }
        TextAction("管理词典", onManage)
    }
}

/** 词头下面一排里的一个：44dp 高的胶囊，等宽；[strong] 时是朱浅底的（收入生词本）。 */
@Composable
private fun WordAction(label: String, modifier: Modifier, strong: Boolean = false, onClick: () -> Unit) {
    PillButton(label, onClick, modifier, style = if (strong) PillStyle.Tinted else PillStyle.Plain, fill = true)
}

/** 微调选区：两道细线之间一行，“选区开头 ‹ ›　选区结尾 ‹ ›”；箭头各能点 48dp。字号调大放不下时分两行。[framed] 为假时不画线、不留页边（小卡片里）。 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun SelectionAdjust(onAdjust: (Int, Int) -> Unit, framed: Boolean = true) {
    val c = LocalGroupedColors.current
    Column(if (framed) Modifier.padding(horizontal = Spacing.Page) else Modifier) {
        if (framed) Hairline()
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            @Composable
            fun end(label: String, back: String, forward: String, move: (Int) -> Unit) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(end = 4.dp))
                    AdjustButton(LingYueIcons.ChevronBackward, back) { move(-1) }
                    AdjustButton(LingYueIcons.ChevronForward, forward) { move(1) }
                }
            }
            end(if (framed) "选区开头" else "开头", "选区向前多一个字", "选区开头少一个字") { onAdjust(it, 0) }
            end(if (framed) "选区结尾" else "结尾", "选区结尾少一个字", "选区向后多一个字") { onAdjust(0, it) }
        }
        if (framed) Hairline()
    }
}

/** 微调选区的一个箭头：没有底，能按到的 48dp。 */
@Composable
private fun AdjustButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = description, role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = c.label, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun WordCell(entry: WordEntry) {
    val c = LocalGroupedColors.current
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(entry.pinyin, color = c.tint, fontSize = TypeScale.Headline)
            if (entry.traditional != entry.simplified) {
                Text("繁 ${entry.traditional}", color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(start = 10.dp))
            }
        }
        SenseList(entry.definitions.map { ZhSense(it) }, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun CharCell(ch: CharEntry) {
    val c = LocalGroupedColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(ch.char, color = c.label, fontFamily = FontFamily.Serif, fontSize = TypeScale.Display, modifier = Modifier.padding(end = 14.dp))
        Column(Modifier.weight(1f)) {
            Text(ch.readings.joinToString("  "), color = c.tint, fontSize = TypeScale.Headline)
            val shape = listOfNotNull(
                ch.radical.takeIf { it.isNotEmpty() }?.let { "部首 $it" },
                ch.totalStrokes?.let { "共 $it 画" },
                ch.traditional.takeIf { it.isNotEmpty() }?.let { "繁体 $it" },
                ch.simplified.takeIf { it.isNotEmpty() }?.let { "简体 $it" },
            )
            if (shape.isNotEmpty()) Text(shape.joinToString(" · "), color = c.secondary, fontSize = TypeScale.Caption, modifier = Modifier.padding(top = 2.dp))
            if (ch.definition.isNotEmpty()) Text(ch.definition, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun ImportedSection(dict: DictInfo, entries: List<MdictEntry>, vm: AppViewModel) {
    val c = LocalGroupedColors.current
    val styles = vm.dictionaries.styles(dict.id).joinToString("") { """<link rel="stylesheet" href="$it">""" }
    val text = c.label.hex()
    val accent = c.tint.hex()
    val raw = entries.joinToString("""<hr style="border:none;border-top:1px solid $text;opacity:.15">""") { localResourceUrls(it.html) }
    // 图片先在后台从词典里取出来直接嵌进网页（data: 地址），不靠 WebView 再去请求——
    // 不同 WebView 对拦截自定义地址的处理不一，嵌进去最稳；找不到的记下来。
    val inlined by produceState<Pair<String, List<String>>?>(null, raw, dict.id) {
        value = withContext(Dispatchers.IO) { inlineImages(raw) { path -> vm.dictionaries.resource(dict.id, path) } }
    }
    val loaded = inlined
    if (loaded == null) {
        Column {
            SourceLabel(dict.title, "")
            LoadingRow("正在载入释义……")
        }
        return
    }
    val (body, notFound) = loaded
    val html = """<!doctype html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,initial-scale=1">$styles
        <style>body{margin:0;color:$text;background:transparent;font-size:15px;line-height:1.6;word-wrap:break-word}
        a{color:$accent}img{max-width:100%;height:auto}</style></head><body>$body</body></html>"""
    // 释义里引用、却在词典里找不到的文件（多半是图片）：列出来，好知道是没导入 .mdd 还是词典本身缺。
    val missing = remember(html) { mutableStateListOf<String>().apply { addAll(notFound) } }
    // 释义区最高占屏幕六成，长的在里面滚。整页撑开的话，几千像素高的网页画在面板里会闪，
    // 面板的高度也会跟着释义一变再变。
    val maxHeight = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height * 0.6f).toDp() }
    val footer = if (missing.isEmpty()) null else buildString {
        append("有 ${missing.size} 个文件没找到：")
        append(missing.take(3).joinToString("、") { it.substringAfterLast('/') })
        if (missing.size > 3) append(" 等")
        append("。")
        if (dict.mdds.isEmpty()) {
            append("这本词典导入时没有带 .mdd，图片、读音一般都在 .mdd 里——到“管理词典”删掉它，重新导入时把同名的 .mdd 一起选上。")
        } else {
            append("词典的 .mdd 里也没有这些文件。")
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SourceLabel(dict.title, "")
        DictWebView(dict.id, html, vm, Modifier.fillMaxWidth().heightIn(min = 40.dp, max = maxHeight)) { path ->
            if (path !in missing) missing += path
        }
        if (footer != null) FooterText(footer)
    }
}

/**
 * 显示导入词典的 HTML 释义。图片、样式从词典的 .mdd 和同目录文件里取，其他网络请求一律拦下；
 * 点 entry:// 链接在面板里接着查，点普通网址交给浏览器。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DictWebView(dictId: String, html: String, vm: AppViewModel, modifier: Modifier, onMissing: (String) -> Unit = {}) {
    val base = "https://$HOST/$dictId/"
    val missing by rememberUpdatedState(onMissing)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(0)
                // 释义比框高、能在里面滚时，手指按下就让外面的面板别抢这次拖动。
                setOnTouchListener { v, e ->
                    if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN && (v.canScrollVertically(1) || v.canScrollVertically(-1))) {
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    false
                }
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.javaScriptEnabled = false
                webViewClient = DictWebClient(
                    dictId = dictId,
                    resource = { path -> vm.dictionaries.resource(dictId, path) },
                    onEntry = vm.words::lookupWord,
                    onLink = { url -> openUrl(context, url) },
                    // 拦截在后台线程里调，回到主线程再记。
                    onMissing = { path -> post { missing(path) } },
                )
            }
        },
        // 只在释义变了时才重新载入。每次重组都载入的话：长释义让面板变高 → 面板重组 → 页面重载变矮 → 又变高……
        // 整个查词面板就一直闪。
        update = { view ->
            if (view.tag != html) {
                view.tag = html
                view.loadDataWithBaseURL(base, html, "text/html", "utf-8", null)
            }
        },
    )
}

private const val HOST = "dict.lingyue.local"

/**
 * 把释义里的图片换成 data: 地址：按 src 从词典（.mdd 和同目录文件）里取出来，base64 嵌进去。
 * 网上的图片（http/https）先按路径在词典里找，找不到就不管（释义页不联网）。
 * 返回改好的 HTML 和没找到的文件。嵌入总量超过 [limit] 字节后剩下的留给拦截器按需去取。
 */
internal fun inlineImages(html: String, limit: Int = 6_000_000, resource: (String) -> ByteArray?): Pair<String, List<String>> {
    val missing = linkedSetOf<String>()
    var total = 0
    val out = Regex("""(<img\b[^>]*?\bsrc\s*=\s*)(["']?)([^"'\s>]+)\2""", RegexOption.IGNORE_CASE).replace(html) { m ->
        val src = m.groupValues[3]
        if (src.startsWith("data:", true) || total > limit) return@replace m.value
        val uri = Uri.parse(src)
        val path = when (uri.scheme?.lowercase()) {
            null -> src
            "http", "https" -> uri.path.orEmpty()
            else -> uri.host.orEmpty() + uri.path.orEmpty()
        }.let { Uri.decode(it) }.trim('/')
        val bytes = path.takeIf { it.isNotEmpty() }?.let { runCatching { resource(it) }.getOrNull() }
        if (bytes == null) {
            if (path.isNotEmpty()) missing += path
            return@replace m.value
        }
        total += bytes.size
        val data = "data:${mimeOf(path)};base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        m.groupValues[1] + "\"" + data + "\""
    }
    return out to missing.toList()
}

/**
 * 把释义里 file:// 开头的图片、样式地址改成相对地址（file://5357.gif → 5357.gif）。
 * 网页本身在 https 地址下，WebView 不许它加载 file:// 资源，请求在渲染进程里就被挡掉，
 * 根本到不了拦截器；改成相对地址后落到词典自己的地址下，由拦截器从 .mdd 里取。
 */
internal fun localResourceUrls(html: String): String =
    html.replace(Regex("""((?:src|href)\s*=\s*["']?)file:/*""", RegexOption.IGNORE_CASE), "$1")
        .replace(Regex("""(url\(\s*["']?)file:/*""", RegexOption.IGNORE_CASE), "$1")

/**
 * 词典释义页的 WebView 客户端：图片、样式从词典的 .mdd 和同目录文件里取，其他请求一律拦下（释义页不联网）；
 * 点 entry:// 链接在面板里接着查，点普通网址交给浏览器。
 */
internal class DictWebClient(
    private val dictId: String,
    private val resource: (String) -> ByteArray?,
    private val onEntry: (String) -> Unit,
    private val onLink: (String) -> Unit,
    /** 释义引用的文件在词典里找不到（路径）。 */
    private val onMissing: (String) -> Unit = {},
) : WebViewClient() {

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse? = intercept(request)

    internal fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        // 释义页本身（loadDataWithBaseURL 给的内容）要放行：较新的 WebView 也会把它交到这里，
        // 拦成 404 就只剩一张“网页无法使用”。它不经过网络。
        if (request.isForMainFrame || url.scheme == "data") return null
        // 词典里写的地址五花八门：相对路径（落到我们的地址下）、file://5357.gif、file:///img/5357.gif、
        // 甚至原网站的网址。一律按路径到词典里找，找到就给，找不到就 404——释义页不联网。
        val path = resourcePath(url)
        val bytes = path.trim('/').takeIf { it.isNotEmpty() }?.let { runCatching { resource(it) }.getOrNull() }
        if (bytes != null) return WebResourceResponse(mimeOf(path), null, ByteArrayInputStream(bytes))
        if (path.isNotEmpty() && !path.endsWith("favicon.ico")) onMissing(path.trim('/'))
        return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    /**
     * 请求对应词典里的哪个文件。MDict 常写成 file://5357.gif（两道斜杠），
     * 按网址规则“5357.gif”会被当成主机名、路径为空，所以非 http 的地址把主机名也算进路径。
     */
    internal fun resourcePath(url: Uri): String {
        val path = url.path.orEmpty()
        return when {
            url.host == HOST -> path.removePrefix("/$dictId/")
            url.scheme == "http" || url.scheme == "https" -> path
            else -> url.host.orEmpty() + path
        }.trim('/')
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val url = request.url.toString()
        when {
            url.startsWith("entry://") || url.startsWith("bword://") ->
                onEntry(Uri.decode(url.substringAfter("://")).trim('/').substringBefore('#'))
            url.startsWith("http://") || url.startsWith("https://") ->
                if (request.url.host != HOST) onLink(url)
        }
        return true
    }
}

private fun mimeOf(path: String): String = when (path.substringAfterLast('.').lowercase()) {
    "css" -> "text/css"
    "js" -> "application/javascript"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "svg" -> "image/svg+xml"
    "ttf" -> "font/ttf"
    "woff" -> "font/woff"
    "woff2" -> "font/woff2"
    else -> "application/octet-stream"
}

private fun Color.hex(): String = "#%06X".format(toArgb() and 0xFFFFFF)

internal fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")

internal fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: ActivityNotFoundException) {
    }
}

/** 交给手机上的其他词典、翻译应用（它们一般会出现在系统“处理文字”的列表里）。 */
private fun sendToApps(context: Context, word: String) {
    val process = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        .putExtra(Intent.EXTRA_PROCESS_TEXT, word)
        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, word)
    val chooser = Intent.createChooser(process, "用其他应用查“$word”")
        .putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(send))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
    }
}

internal fun copyText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("灵阅", text))
}
