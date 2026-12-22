package com.xycs.lingyuereader.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.TaskKind
import com.xycs.lingyuereader.data.ReplaceRule
import com.xycs.lingyuereader.data.TextRules
import com.xycs.lingyuereader.data.BookFormat
import com.xycs.lingyuereader.data.BookParser
import com.xycs.lingyuereader.data.RegexTooSlowException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import androidx.compose.runtime.saveable.rememberSaveable
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.utils.overScrollVertical

/**
 * 一本 TXT/Markdown 书的净化与分章规则。改动实时预览：分成几章、每条规则匹配几处；
 * 保存后按新规则重新解析。对所有书生效的规则也从这里进（[GlobalRulesEditor]）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookRulesScreen(vm: AppViewModel, bookId: String) {
    val shelf by vm.shelf.books.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val here = LocalPageId.current
    val entry = shelf.firstOrNull { it.id == bookId }
    // 没保存的改动旋转屏幕后还在：规则从磁盘读过一次就不再读，免得盖掉。全文太大，不存，重新读。
    var rulesRead by rememberSaveable { mutableStateOf(false) }
    var toc by rememberSaveable { mutableStateOf("") }
    var rules by rememberSaveable(stateSaver = RulesSaver) { mutableStateOf(listOf<ReplaceRule>()) }
    var joinLines by rememberSaveable { mutableStateOf(false) }
    // 折在多宽（汉字算 2）：0 是还在看，-1 是没有定宽折行。
    var wrappedAt by remember { mutableStateOf(0) }
    var source by remember { mutableStateOf<String?>(null) }
    var chapters by remember { mutableStateOf<List<String>?>(null) }
    // 试分章时正则太慢、被放弃了（或上一个太慢的正则还在跑）：这时不让保存。
    var tooSlow by remember { mutableStateOf<String?>(null) }
    // 写法像会灾难性回溯、作者点了“仍然试一下”的正则。
    var allowed by remember { mutableStateOf(setOf<String>()) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(EMPTY_RULE) }
    var skipGlobal by rememberSaveable { mutableStateOf(false) }
    var global by remember { mutableStateOf(listOf<ReplaceRule>()) }
    var editingGlobal by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(entry?.id) {
        val e = entry ?: return@LaunchedEffect
        if (!rulesRead) {
            val r = vm.rules.of(e.id)
            toc = r.toc
            rules = r.replace
            joinLines = r.joinLines
            skipGlobal = r.skipGlobal
            rulesRead = true
        }
        global = vm.rules.global()
        source = vm.rules.sourceText(e)
        wrappedAt = vm.rules.wrappedAt(e) ?: -1
    }
    val loaded = rulesRead && source != null
    val current = TextRules(rules, toc.trim(), joinLines, skipGlobal)
    // 分章正则的写法像会灾难性回溯（如 (\w+\s?)+）：先不试分章，免得丢下一条停不下来的线程；作者点“仍然试一下”再试。
    val tocRisk = current.toc.takeIf { it.isNotBlank() && TextRules.error(it) == null }?.let(TextRules::risky)
    val tocHeld = tocRisk != null && current.toc !in allowed
    // 停手半秒再试分章：整本重新解析，不能每敲一个字就跑一遍。
    LaunchedEffect(current, global, loaded, tocHeld) {
        val e = entry ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        chapters = null
        tooSlow = null
        if (tocHeld) return@LaunchedEffect
        delay(500)
        chapters = try {
            vm.rules.previewChapters(e, current)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (slow: RegexTooSlowException) {
            tooSlow = slowNote(slow) ?: "正则太慢，在这本书上跑不完，请改写分章或净化规则。"
            null
        } catch (failed: Exception) {
            null
        }
    }
    val tocError = toc.takeIf { it.isNotBlank() }?.let(TextRules::error)

    val listState = rememberLazyListState()
    if (editingGlobal && loaded) {
        GlobalRulesEditor(global, source.orEmpty(), busy, onClose = { editingGlobal = false }) { edited ->
            vm.rules.saveGlobal(edited) {
                global = edited
                editingGlobal = false
            }
        }
        return
    }
    SubPageScaffold(
        title = "净化与分章",
        onBack = { vm.back() },
    ) { padding ->
        val c = LocalGroupedColors.current
        if (entry == null || !loaded) {
            LoadingState("正在读取规则和原文……", Modifier.padding(top = padding.calculateTopPadding()))
            return@SubPageScaffold
        }
        val mono = ruleTextStyle()
        LazyColumn(
            Modifier.fillMaxSize().overScrollVertical(),
            state = listState,
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            overscrollEffect = null,
        ) {
            item {
                GroupedSection(header = "分章格式", footer = "留空时自动识别“第X章”“序章”“番外”等。分不对时选一个格式，或自己写正则（匹配到的整行当作章名）。") {
                    row { CheckRow("自动识别", toc.isBlank()) { toc = "" } }
                    TextRules.TOC_PRESETS.forEach { p -> row { CheckRow(p.label, toc == p.pattern) { toc = p.pattern } } }
                    row {
                        GroupedTextField(
                            value = toc,
                            onValueChange = { toc = it },
                            label = "分章正则",
                            singleLine = true,
                            textStyle = mono,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                if (tocError != null) {
                    Text("正则有误：$tocError", color = c.destructive, fontSize = TypeScale.Caption, modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 20.dp))
                }
                val list = chapters
                // 组名就叫“预览”；试分的结果写在卡片第一行，不拿状态当组名。
                GroupedSection(header = "预览") {
                    row {
                        if (tocHeld) {
                            Text(
                                "分章正则$tocRisk。先没试分章，请改写；确定没问题可以仍然试一下。",
                                color = c.destructive,
                                fontSize = TypeScale.Body,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        } else if (list == null && tooSlow == null) {
                            LoadingRow("正在试分章……")
                        } else {
                            val count = list?.size ?: 0
                            Text(
                                tooSlow ?: when {
                                    count <= 1 -> "按这个规则只分出 $count 章，可能没匹配到章名。"
                                    else -> "将分为 $count 章"
                                },
                                color = if (tooSlow != null || count <= 1) c.destructive else c.secondary,
                                fontSize = TypeScale.Caption,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        }
                    }
                    if (tocHeld) row { ActionRow("仍然试一下") { allowed = allowed + current.toc } }
                    if (list != null && list.size > 1) {
                        val shown = list.take(12) + if (list.size > 12) listOf("……", list.last()) else emptyList()
                        shown.forEach { title -> row { Text(title, color = if (title == "……") c.secondary else c.label, fontSize = TypeScale.Body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) } }
                    }
                }
                if (entry.sources.any { BookParser.formatOf(it.name) == BookFormat.TXT }) {
                    GroupedSection(
                        header = "段落",
                        footer = when {
                            wrappedAt > 0 -> "这本书每行约 ${wrappedAt / 2} 个字就折断，一段拆成了好几行。打开后接回一段，批注和进度跟着换。"
                            wrappedAt < 0 -> "这本书没有每行定宽折断，打开也不会变。"
                            else -> null
                        },
                    ) {
                        row { ToggleRow("接回折断的行", joinLines) { joinLines = it } }
                    }
                }
                RuleList("净化规则", "还没有规则。在下面添加：查找的文字会被替换，替换为留空就是删除。", rules, source.orEmpty()) { rules = it }
                AddRule(draft, source.orEmpty(), allowed, { draft = it }, { allowed = allowed + it }) {
                    rules = rules + it
                    draft = EMPTY_RULE
                }
                GroupedSection(
                    header = "所有书",
                    footer = "先做这本书自己的规则，再做对所有书生效的。",
                ) {
                    row { NavRow("对所有书生效的规则", value = "${global.size} 条") { editingGlobal = true } }
                    row { ToggleRow("用在这本书上", !skipGlobal) { skipGlobal = !it } }
                }
                val canSave = !busy && tocError == null && tooSlow == null && !tocHeld
                // 主按钮和上面的卡片左右对齐（都缩进 12dp）。
                PrimaryButton(
                    if (tasks.any { it.kind == TaskKind.BOOK_RULES }) "正在重新整理……" else "保存并重新分章",
                    onClick = { vm.rules.save(entry, current, here) },
                    modifier = Modifier.padding(horizontal = 12.dp),
                    enabled = canSave,
                )
                Text(
                    "规则只影响灵阅里的显示，不会改动原文件。",
                    color = c.secondary,
                    fontSize = TypeScale.Caption,
                    modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                )
            }
        }
    }
}
