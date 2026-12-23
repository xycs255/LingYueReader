package com.xycs.lingyuereader.ui

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xycs.lingyuereader.AppViewModel
import com.xycs.lingyuereader.Lookup
import com.xycs.lingyuereader.ReadingPlace
import com.xycs.lingyuereader.Screen
import com.xycs.lingyuereader.ai.AiSession
import com.xycs.lingyuereader.ai.AiTask
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReadingStats
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.tts.ReadAloudState
import com.xycs.lingyuereader.ui.glass.GlassSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 盖在书页上的面板：目录、阅读设置、听书、批注、书摘卡片、注释、AI、查词。开没开都看 [ReaderOverlays]（查词、AI 看应用那边），
 * 点外面、下拉、返回键都走 [dismiss]。
 */
@Composable
internal fun ReaderPanels(
    vm: AppViewModel,
    overlays: ReaderOverlays,
    place: ReadingPlace,
    entry: BookEntry,
    aloud: ReadAloudState?,
    settings: ReaderSettings,
    palette: ReaderPalette,
    styles: ReaderStyles,
    /** 书页没用自己选的配色、换成墨夜的原因（外观面板里写一句）；墨水屏下不写。 */
    nightCause: NightCause?,
    dismiss: (ReaderLayer) -> Unit,
) {
    val context = LocalContext.current
    val sheet = overlays.state.sheet
    val footnote = overlays.state.footnote
    val marks by vm.marks.all.collectAsStateWithLifecycle()
    val aiConfig by vm.ai.config.collectAsStateWithLifecycle()
    val aiSession by vm.ai.session.collectAsStateWithLifecycle()
    val summaryState by vm.study.summaries.collectAsStateWithLifecycle()
    LaunchedEffect(entry.id) { vm.study.loadSummaries() }
    val readingStats by vm.stats.days.collectAsStateWithLifecycle()
    val speed = remember(readingStats) { ReadingStats.charsPerMinute(readingStats) }
    var catalogDescending by rememberSaveable(entry.id) { mutableStateOf(false) }

    // 面板的强调色：没在“主题设置”里挑过强调色、也没开 Monet 时，跟着书页走（纸白朱砂、墨夜琥珀）；挑过就用挑的。
    val appearance by vm.settings.appearance.collectAsStateWithLifecycle()
    val appTint = if (appearance.accent != 0 || appearance.monet) MiuixTheme.colorScheme.primary else palette.accent
    ReaderSidebar(
        show = sheet == ReaderSheet.Catalog,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.SHEET) },
    ) {
        CatalogSheet(
            chapters = place.content.chapters,
            current = place.chapterIndex,
            marks = marks,
            palette = palette,
            onPickChapter = {
                overlays.closeSheet()
                place.jump(it, null, false)
            },
            onPickPosition = { ch, block, char ->
                overlays.closeSheet()
                place.jumpAt(ch, block, char)
            },
            onDeleteBookmark = vm.marks::deleteBookmark,
            onDeleteNote = vm.marks::deleteNote,
            onExportNotes = { vm.marks.markdown()?.let { shareText(context, "《${entry.title}》批注", it) } },
            tint = appTint,
            bookTitle = entry.title,
            author = entry.author,
            bookFraction = place.bookFraction,
            chapterFraction = place.pos.fraction,
            charsPerMinute = speed.toFloat(),
            onClose = { overlays.closeSheet() },
            summaries = summaryState.summaries.takeIf { summaryState.bookId == entry.id }.orEmpty(),
            summary = if (aiConfig.ready && !entry.format.imageOnly) SummaryControls(
                running = summaryState.running,
                progress = summaryState.progress,
                error = summaryState.error,
                estimate = { r -> vm.study.summaryTargets(r, place.chapterIndex).let { it.size to vm.study.summarySize(it) } },
                onStart = { r -> vm.study.buildSummaries(vm.study.summaryTargets(r, place.chapterIndex)) },
                onCancel = vm.study::cancelSummaries,
            ) else null,
            sidebar = true,
            sortDescending = catalogDescending,
            onSortToggle = { catalogDescending = !catalogDescending },
        )
    }
    // 面板画在最外层的 Scaffold 里，拿不到这里提供的 CompositionLocal，光线读数要直接传进去。
    val ambient = LocalAmbientLight.current
    // 阅读设置是苹果式的分组面板：底色用分组灰（深色书页用深灰），标题和返回在面板里面。
    // 收起动画期间还按原来那一页显示。
    var lastSettings by remember { mutableStateOf(ReaderSheet.Settings()) }
    (sheet as? ReaderSheet.Settings)?.let { lastSettings = it }
    GlassSheet(
        show = sheet is ReaderSheet.Settings,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.SHEET) },
    ) {
        val fonts by vm.settings.fonts.collectAsStateWithLifecycle()
        key(lastSettings.more) {
            SettingsSheet(
                settings, palette, vm.settings::update, fonts, vm.settings::importFonts, vm.settings::deleteFont, ambient,
                tint = appTint,
                startWithMore = lastSettings.more,
                onDone = { overlays.closeSheet() },
                nightCause = nightCause,
                onOpenTheme = {
                    overlays.closeSheet()
                    vm.open(Screen.Theme)
                },
            )
        }
    }
    GlassSheet(
        show = sheet == ReaderSheet.ReadAloud && aloud != null,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.SHEET) },
    ) {
        aloud?.let { a ->
            ReadAloudSheet(
                a, palette, onRate = vm.voices::setRate, tint = appTint,
                onVoiceSettings = {
                    overlays.closeSheet()
                    vm.open(Screen.ReadAloudVoice)
                },
            )
        }
    }
    val paragraph = sheet as? ReaderSheet.Paragraph
    val paragraphText = paragraph?.let { place.content.chapters.getOrNull(it.chapter)?.blocks?.getOrNull(it.block)?.displayText }
    GlassSheet(
        show = paragraph != null && paragraphText != null,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.SHEET) },
    ) {
        // 换一段从头写；同一段的文字换了样子（切繁简、译文到了），写着的批注、选好的范围留着。
        if (paragraph != null && paragraphText != null) key(paragraph) {
            ParagraphSheet(
                text = paragraphText,
                notes = marks.notesIn(paragraph.chapter, paragraph.block),
                palette = palette,
                onCopy = {
                    copyText(context, it)
                    overlays.closeSheet()
                },
                onBookmark = {
                    vm.marks.toggleBookmark(paragraph.chapter, paragraph.block, 0)
                    overlays.closeSheet()
                },
                onSave = { start, end, note, color ->
                    vm.marks.addNote(paragraph.chapter, paragraph.block, start, end, note, color)
                    overlays.closeSheet()
                },
                onDeleteNote = vm.marks::deleteNote,
                initialSelection = paragraph.selection,
                tint = appTint,
            )
        }
    }
    GlassSheet(
        show = sheet == ReaderSheet.MultiNote,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.SHEET) },
    ) {
        MultiNoteSheet(vm.words.selectionText().orEmpty(), palette, appTint) { color, note ->
            vm.words.annotateSelection(color, note)
            overlays.closeSheet()
        }
    }
    SwitchSourceSheet(
        vm, entry, show = sheet == ReaderSheet.SwitchSource, background = readerGroupedColors(palette, appTint).background,
        colors = { content -> ProvideReaderColors(palette, appTint, content) },
    ) { dismiss(ReaderLayer.SHEET) }
    // 书摘卡片：收起动画期间还显示原来的内容。
    var lastCard by remember { mutableStateOf<QuoteCardContent?>(null) }
    (sheet as? ReaderSheet.Card)?.let { lastCard = it.content }
    GlassSheet(
        show = sheet is ReaderSheet.Card,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.SHEET) },
    ) {
        lastCard?.let { c ->
            val typeface = remember(settings.font, settings.serif) { vm.settings.cardTypeface(settings) }
            QuoteCardSheet(c, typeface, palette, appTint, onMessage = vm::showMessage)
        }
    }
    // 注释面板：收起动画期间还显示原来的内容。
    var lastFootnote by remember { mutableStateOf<String?>(null) }
    footnote?.let { lastFootnote = it }
    GlassSheet(
        show = footnote != null,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.FOOTNOTE) },
    ) {
        FootnoteSheet(lastFootnote?.let { place.content.notes[it] } ?: "这本书里找不到这条注释。", palette, styles.fontFamily, appTint) { dismiss(ReaderLayer.FOOTNOTE) }
    }
    // AI 面板：收起动画期间还显示原来的内容。
    var lastAi by remember { mutableStateOf<AiSession?>(null) }
    aiSession?.let { lastAi = it }
    GlassSheet(
        show = aiSession != null,
        title = null,
        background = readerGroupedColors(palette, appTint).background,
        onDismissRequest = { dismiss(ReaderLayer.AI) },
    ) {
        lastAi?.let { s ->
            AiSheet(
                s,
                aiConfig,
                palette,
                appTint,
                AiActions(
                    ask = vm.ai::ask,
                    askKind = vm.ai::ask,
                    retry = vm.ai::retry,
                    regenerate = vm.ai::regenerateRecap,
                    saveNote = vm.ai::saveAsNote.takeIf { (s.task as? AiTask.Selection)?.pieces?.isNotEmpty() == true },
                    jump = { ch, block ->
                        vm.ai.close()
                        place.jump(ch, block, true)
                    },
                ),
            )
        }
    }
    AiTools(vm, overlays, place, palette, appTint)
    LookupOverlay(vm, palette, appTint, onDismiss = { dismiss(ReaderLayer.LOOKUP) }) { l ->
        vm.words.closeLookup()
        overlays.change { open(ReaderSheet.Paragraph(l.chapterIndex, l.block, l.range)) }
    }
}

/** AI 工具按读到的位置取材：位置一直在变，单独成一块，不带着别的面板重组。 */
@Composable
private fun AiTools(vm: AppViewModel, overlays: ReaderOverlays, place: ReadingPlace, palette: ReaderPalette, tint: Color) {
    val pos = place.pos
    // 屏幕下半截露出别的章的章末、从那里点开的伴读：按那一章，算读到了它的末尾。
    val companion = overlays.state.companionOf?.takeIf { it != place.chapterIndex }?.let { it to place.content.chapters[it].blocks.lastIndex }
    val (chapter, block) = companion ?: (place.chapterIndex to pos.block)
    AiToolSheets(
        overlays.state.aiTool, vm, palette, tint, chapter, block.coerceAtLeast(0), if (companion != null) 0 else pos.char,
        onClose = { overlays.change { close(ReaderLayer.AI_TOOL) } },
    )
}

@Composable
private fun LookupOverlay(vm: AppViewModel, palette: ReaderPalette, tint: Color, onDismiss: () -> Unit, onAnnotate: (Lookup) -> Unit) {
    val lookup by vm.words.lookup.collectAsStateWithLifecycle()
    val full by vm.words.lookupFull.collectAsStateWithLifecycle()
    // 面板收起的动画期间还要显示内容，记住最后一次查的词。
    var last by remember { mutableStateOf<Lookup?>(null) }
    lookup?.let { last = it }
    GlassSheet(
        show = lookup != null,
        title = null,
        background = readerGroupedColors(palette, tint).background,
        onDismissRequest = onDismiss,
    ) {
        last?.let { l ->
            LookupSheet(
                lookup = l,
                palette = palette,
                vm = vm,
                full = full,
                onFull = vm.words::expandLookup,
                onAnnotate = { onAnnotate(l) },
                onManage = {
                    vm.words.closeLookup()
                    vm.open(Screen.Dictionaries)
                },
                tint = tint,
            )
        }
    }
}

private fun shareText(context: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(send, "导出批注").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
