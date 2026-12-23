package com.xycs.lingyuereader.ui

import android.content.Context
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.dict.OnlineDictException
import com.xycs.lingyuereader.dict.ZDIC_WORD
import com.xycs.lingyuereader.dict.ZdicBlock
import com.xycs.lingyuereader.dict.ZdicLink
import com.xycs.lingyuereader.dict.ZdicPage
import com.xycs.lingyuereader.dict.ZdicSection
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical
import java.util.Locale

/** 汉典取一页取到哪了。 */
private sealed interface ZdicState {
    data object Loading : ZdicState
    data class Got(val page: ZdicPage) : ZdicState
    data object None : ZdicState
    data class Failed(val message: String) : ZdicState
}

/**
 * 汉典：一个词的整张词条页，栏目和它的网页一样，用灵阅自己的样子排。词都能点进去接着查，返回就是上一个词。
 * [Screen.Zdic.word] 为空时是查词的入口；[Screen.Zdic.part] 是词条下面的子页（韵书、方言、全部组词）。
 */
@Composable
fun ZdicScreen(vm: AppViewModel, screen: Screen.Zdic) {
    if (screen.word.isEmpty()) return ZdicSearch(vm)
    val word = screen.word
    val context = LocalContext.current
    var tries by remember { mutableIntStateOf(0) }
    // 刚看过的直接有：从别的词退回来时停在原来的位置。
    var state by remember { mutableStateOf(vm.words.zdic.cachedZdic(word, screen.part)?.let { ZdicState.Got(it) } ?: ZdicState.Loading as ZdicState) }
    LaunchedEffect(tries) {
        if (state is ZdicState.Got) return@LaunchedEffect
        state = ZdicState.Loading
        state = try {
            vm.words.zdic.zdic(word, screen.part)?.let { ZdicState.Got(it) } ?: ZdicState.None
        } catch (e: OnlineDictException) {
            ZdicState.Failed(e.message.orEmpty())
        }
    }
    val web = "https://zdic.net/hans/" + encode(word) + if (screen.part.isEmpty()) "" else "/${screen.part}"
    SubPageScaffold(
        title = "汉典",
        onBack = { vm.back() },
        actions = {
            BarIconButton(LingYueIcons.Search, "查别的词", { vm.open(Screen.Zdic("")) })
            BarIconButton(LingYueIcons.External, "打开汉典网页", { openUrl(context, web) })
        },
        snackbar = rememberAppMessages(vm),
    ) { padding ->
        when (val s = state) {
            ZdicState.Loading -> LoadingState("正在取汉典的“$word”……", Modifier.padding(padding))
            ZdicState.None -> Box(Modifier.padding(padding)) { EmptyState(LingYueIcons.Search, "汉典没有收“$word”", "换个词，或者拆开一个字一个字地查。", action = "查别的词" to { vm.open(Screen.Zdic("")) }) }
            is ZdicState.Failed -> Box(Modifier.padding(padding)) { EmptyState(LingYueIcons.Warning, "没取到", s.message, action = "重试" to { tries++ }) }
            is ZdicState.Got -> ZdicBody(vm, s.page, screen.part, padding)
        }
    }
}

/** 查词的入口：一格输入框，直接查汉典。 */
@Composable
private fun ZdicSearch(vm: AppViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun go() {
        val word = query.filterNot { it.isWhitespace() }
        when {
            word.isEmpty() -> return
            word.length > MAX_WORD || !ZDIC_WORD.matches(word) -> vm.showMessage("汉典只查汉字、词语和成语")
            else -> {
                keyboard?.hide()
                vm.open(Screen.Zdic(word))
            }
        }
    }
    SubPageScaffold(
        title = "汉典",
        onBack = { vm.back() },
        snackbar = rememberAppMessages(vm),
        barBottom = {
            Box(Modifier.padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 4.dp)) {
                GroupedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = "汉字、词语或成语",
                    useLabelAsPlaceholder = true,
                    singleLine = true,
                    leadingIcon = { Icon(LingYueIcons.Search, contentDescription = null, tint = LocalGroupedColors.current.secondary, modifier = Modifier.padding(start = 12.dp, end = 4.dp)) },
                    trailingIcon = { if (query.isNotEmpty()) BarIconButton(LingYueIcons.Close, "清空", { query = "" }, tint = LocalGroupedColors.current.secondary) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { go() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).imePadding()) {
            EmptyState(LingYueIcons.Book, "查汉典", "基本解释、详细解释、国语辞典、康熙字典、说文解字、音韵方言、组词都在。只发送你查的词。", action = if (query.isBlank()) null else "查" to ::go)
        }
    }
}

/** 列表里的一项：[section] 是它属于第几栏（词头是 -1）。 */
private class ZdicRow(val section: Int, val key: String, val content: @Composable () -> Unit)

@Composable
private fun ZdicBody(vm: AppViewModel, page: ZdicPage, part: String, padding: PaddingValues) {
    val c = LocalGroupedColors.current
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val tabRow = rememberScrollState()
    val speak = rememberSpeaker { vm.showMessage(it) }
    var cites by rememberSaveable { mutableStateOf(true) }
    var tabsHeight by remember { mutableIntStateOf(0) }
    val rows = remember(page, cites) {
        buildList {
            page.sections.forEachIndexed { i, s ->
                add(ZdicRow(i, "h$i") {
                    ZdicHeading(s, page.word, cites) {
                        // 上面的书证一收，后面的跟着往上跑：把点的这个标题钉在原处。
                        list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == "h$i" }?.let { list.requestScrollToItem(it.index, -it.offset) }
                        cites = !cites
                    }
                })
                s.blocks.forEachIndexed { j, b -> add(ZdicRow(i, "$i-$j") { ZdicBlockView(vm, page.word, b, cites) }) }
                add(ZdicRow(i, "e$i") { Spacer(Modifier.height(Spacing.Section)) })
            }
        }
    }
    val starts = remember(rows) { page.sections.indices.map { i -> rows.indexOfFirst { it.section == i } + LEAD } }
    // 最后几栏不够一屏的，滚到底也到不了顶上：点了哪栏算哪栏，自己滚到底的算最后一栏。
    var picked by remember(page) { mutableIntStateOf(-1) }
    val dragged by list.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged) picked = -1 }
    // 栏目条底下露出来的头一项在哪一栏。
    val current by remember(starts) {
        derivedStateOf {
            if (!list.canScrollForward && list.canScrollBackward) return@derivedStateOf if (picked >= 0) picked else starts.lastIndex
            val info = list.layoutInfo
            val top = info.visibleItemsInfo.firstOrNull { it.index >= LEAD && it.offset + it.size > tabsHeight + 1 }?.index ?: 0
            starts.indexOfLast { it <= top }.coerceAtLeast(0)
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).overScrollVertical(),
        state = list,
        contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 32.dp),
        overscrollEffect = null,
    ) {
        item(key = "head") { if (part.isEmpty()) ZdicHead(vm, page, speak) else ZdicPartHead(page.word) }
        stickyHeader(key = "tabs") {
            // 只有一栏的不用切。
            if (page.sections.size > 1) Column(Modifier.fillMaxWidth().background(c.background).onSizeChanged { tabsHeight = it.height }) {
                FadingScrollRow(Modifier.fillMaxWidth().padding(horizontal = 8.dp), state = tabRow) {
                    page.sections.forEachIndexed { i, s ->
                        TextTab(s.title, i == current, { picked = i; scope.launch { list.animateScrollToItem(starts[i], -tabsHeight) } })
                    }
                }
                Hairline()
            }
        }
        rows.forEach { r -> item(key = r.key) { r.content() } }
        item(key = "from") {
            FooterText(
                if (page.sections.isEmpty()) "汉典收了这个字词，但没有写释义。" else "内容来自汉典 zdic.net，其中取自别的书的归各自的权利人。字形图、真人发音只能在它的网页上看和听。",
                Modifier.padding(horizontal = Spacing.Page),
            )
        }
    }
    // 滚到哪栏，栏目条也跟到哪。
    LaunchedEffect(current) {
        val n = page.sections.size
        if (n > 1) tabRow.animateScrollTo((tabRow.maxValue * current / (n - 1).toFloat()).toInt())
    }
}

/** 词头：大字、读音、注音，部首笔画这些，别的写法；底下收入生词本、复制、朗读。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZdicHead(vm: AppViewModel, page: ZdicPage, speak: (String) -> Unit) {
    val c = LocalGroupedColors.current
    val context = LocalContext.current
    val vocab by vm.vocabulary.words.collectAsStateWithLifecycle()
    val inVocab = vocab.any { it.word == page.word }
    Column(Modifier.padding(horizontal = Spacing.Page).padding(top = 4.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(page.word, color = c.label, style = TypeScale.display)
            Column(Modifier.align(Alignment.Bottom).padding(bottom = 4.dp)) {
                if (page.reading.isNotEmpty()) Text(page.reading, color = c.tint, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine)
                if (page.zhuyin.isNotEmpty()) Text(page.zhuyin, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
        }
        if (page.facts.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            page.facts.forEach { (label, value) ->
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = c.secondary)) { append("$label ") }
                        append(value)
                    },
                    color = c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                )
            }
        }
        // 生僻的异体字手机字体里多半没有，画出来是个方框：不摆，说一声。
        val (shown, missing) = remember(page) { Paint().let { p -> page.variants.partition { v -> v.codePoints().allMatch { p.hasGlyph(String(Character.toChars(it))) } } } }
        if (page.variants.isNotEmpty()) Column {
            val label = if (page.word.codePointCount(0, page.word.length) == 1) "异体" else "繁体"
            if (shown.isNotEmpty()) WordRow(label, shown) { vm.open(Screen.Zdic(it)) }
            if (missing.isNotEmpty()) Text(
                if (shown.isEmpty()) "$label ${missing.size} 个，手机字体里没有，到汉典的网页上看" else "另有 ${missing.size} 个手机字体里没有，到汉典的网页上看",
                color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(if (inVocab) "已在生词本" else "收入生词本", { if (inVocab) vm.vocabulary.remove(page.word) else vm.words.addZdic(page) }, style = PillStyle.Tinted)
            PillButton("复制", { copyText(context, page.word) })
            // 几个读音的单字，手机的语音不知道该念哪个。
            if (page.word.length > 1 || !page.reading.contains("  ")) {
                PillButton("朗读", { speak(page.word) })
            }
        }
    }
}

@Composable
private fun ZdicPartHead(word: String) {
    Text(word, color = LocalGroupedColors.current.label, style = TypeScale.display, modifier = Modifier.padding(horizontal = Spacing.Page, vertical = 4.dp))
}

/** 一栏的标题；有书证的，右边能收起来。 */
@Composable
private fun ZdicHeading(section: ZdicSection, word: String, cites: Boolean, onCites: () -> Unit) {
    val cited = remember(section) { section.blocks.any { b -> b is ZdicBlock.Sense && b.quotes.any { it.cited } } }
    PageHeading(section.title.ifEmpty { word }) { if (cited) TextAction(if (cites) "收起书证" else "显示书证", onCites, Modifier.offset(x = 14.dp)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZdicBlockView(vm: AppViewModel, word: String, b: ZdicBlock, cites: Boolean) {
    val c = LocalGroupedColors.current
    val context = LocalContext.current
    val open = { l: ZdicLink -> vm.open(Screen.Zdic(l.word.ifEmpty { word }, l.part)) }
    Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.Page)) {
        when (b) {
            is ZdicBlock.Title -> Text(b.text, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
            is ZdicBlock.Reading -> Row(Modifier.padding(top = 8.dp, bottom = 6.dp)) {
                Text(b.pinyin, color = c.tint, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, modifier = Modifier.alignByBaseline())
                Text(b.zhuyin, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(start = 10.dp).alignByBaseline())
            }
            is ZdicBlock.Part -> Tag(b.text, c.tint, Modifier.padding(top = 8.dp, bottom = 6.dp))
            is ZdicBlock.Sense -> ZdicSense(b, cites)
            is ZdicBlock.Row -> Row(Modifier.padding(vertical = 4.dp)) {
                Text(b.label, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.BodyLine, modifier = Modifier.width(72.dp).alignByBaseline())
                Text(b.text, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, modifier = Modifier.weight(1f).alignByBaseline())
            }
            is ZdicBlock.Para -> Text(
                buildAnnotatedString {
                    b.runs.forEach { (text, note) -> if (note) withStyle(SpanStyle(color = c.secondary, fontSize = TypeScale.Caption)) { append(text) } else append(text) }
                },
                color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.NoteLine, modifier = Modifier.padding(vertical = 4.dp),
            )
            is ZdicBlock.Words -> WordRow(b.label, b.words) { vm.open(Screen.Zdic(it)) }
            is ZdicBlock.Card -> Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { vm.open(Screen.Zdic(b.word)) }.heightIn(min = 48.dp).padding(vertical = 8.dp)) {
                Row {
                    Text(b.word, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium, modifier = Modifier.alignByBaseline())
                    Text(b.pinyin, color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, modifier = Modifier.padding(start = 10.dp).alignByBaseline())
                }
                if (b.gloss.isNotEmpty()) Text(b.gloss, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
            }
            is ZdicBlock.Record -> Column(Modifier.padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(b.title, color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine, fontWeight = FontWeight.Medium)
                Text(
                    buildAnnotatedString {
                        b.cells.forEachIndexed { i, (k, v) ->
                            if (i > 0) append("　")
                            if (k.isNotEmpty()) withStyle(SpanStyle(color = c.secondary)) { append("$k ") }
                            append(v)
                        }
                    },
                    color = c.label, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                )
            }
            is ZdicBlock.Links -> FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { b.links.forEach { l -> PillButton(l.label, { open(l) }) } }
            is ZdicBlock.Glyphs -> Column(Modifier.padding(bottom = 8.dp)) {
                Text("这些是字形图，到汉典的网页上看：", color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    b.links.forEach { l -> PillButton(l.label, { openUrl(context, "https://zdic.net/hans/${encode(l.word.ifEmpty { word })}/${l.part}") }) }
                }
            }
        }
    }
}

/** 一条义项：朱色编号，词性、英文是小字；例子和书证另起行，书证后面写出处。 */
@Composable
private fun ZdicSense(s: ZdicBlock.Sense, cites: Boolean) {
    val c = LocalGroupedColors.current
    Row(Modifier.padding(vertical = 5.dp)) {
        Text(s.no, color = c.tint, fontSize = TypeScale.Caption, lineHeight = TypeScale.BodyLine, modifier = Modifier.width(24.dp).alignByBaseline())
        Column(Modifier.weight(1f).alignByBaseline(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                buildAnnotatedString {
                    if (s.part.isNotEmpty()) withStyle(SpanStyle(color = c.secondary, fontSize = TypeScale.Caption)) { append("${s.part}  ") }
                    append(s.text)
                    if (s.english.isNotEmpty()) withStyle(SpanStyle(color = c.secondary, fontSize = TypeScale.Caption)) { append("  ${s.english}") }
                },
                color = c.label, fontSize = TypeScale.Body, lineHeight = TypeScale.BodyLine,
            )
            s.quotes.filter { cites || !it.cited }.forEach { q ->
                Text(
                    buildAnnotatedString {
                        append(if (q.cited || q.text.startsWith("如")) q.text else "例如：${q.text}")
                        if (q.source.isNotEmpty()) withStyle(SpanStyle(color = c.tertiary)) { append("　${q.source}") }
                    },
                    color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine,
                )
            }
        }
    }
}

/** 一组能点的词：多的先放 [FEW] 个，点“还有 N 个”全展开。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordRow(label: String, words: List<String>, onOpen: (String) -> Unit) {
    val c = LocalGroupedColors.current
    var all by rememberSaveable(words.size) { mutableStateOf(words.size <= FEW + 4) }
    Column(Modifier.padding(vertical = 2.dp)) {
        if (label.isNotEmpty()) Text(label, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (if (all) words else words.take(FEW)).forEach { w -> PaperChip(w, selected = false) { onOpen(w) } }
            if (!all) TextAction("还有 ${words.size - FEW} 个", { all = true })
        }
    }
}

/** 用手机自带的语音念一个词；头一次按时才启动，离开这一页就关掉。 */
@Composable
private fun rememberSpeaker(onTrouble: (String) -> Unit): (String) -> Unit {
    val context = LocalContext.current.applicationContext
    val speaker = remember { WordSpeaker(context, onTrouble) }
    DisposableEffect(speaker) { onDispose { speaker.close() } }
    return speaker::say
}

private class WordSpeaker(private val context: Context, private val onTrouble: (String) -> Unit) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private var pending = ""
    private val main = Handler(Looper.getMainLooper())

    fun say(word: String) {
        pending = word
        if (ready) return speak()
        if (tts != null) return
        // 一个引擎都没有时，它在构造的当口就回来了，[tts] 还没赋上值：排到后面再处理。
        tts = TextToSpeech(context) { status -> main.post { started(status) } }
    }

    private fun started(status: Int) {
        // 关掉以后才回来的不算。
        val engine = tts ?: return
        if (status == TextToSpeech.SUCCESS && engine.setLanguage(Locale.SIMPLIFIED_CHINESE) >= TextToSpeech.LANG_AVAILABLE) {
            ready = true
            speak()
        } else {
            close()
            onTrouble("手机里没有能读中文的语音，到系统设置里装一个")
        }
    }

    private fun speak() {
        tts?.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "zdic")
    }

    fun close() {
        tts?.shutdown()
        tts = null
        ready = false
    }
}

/** 正文前面的两项：词头、栏目条。 */
private const val LEAD = 2
private const val FEW = 24
private const val MAX_WORD = 40
