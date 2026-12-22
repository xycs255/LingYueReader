package com.xycs.lingyuereader

import androidx.core.net.toUri
import androidx.core.content.edit
import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.ChineseConvert
import com.xycs.lingyuereader.data.ChineseConverter
import com.xycs.lingyuereader.data.DurableFiles
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.BookParser
import com.xycs.lingyuereader.data.Bookmark
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.Marks
import com.xycs.lingyuereader.data.Note
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.dict.DictSettings
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.LookupResult
import com.xycs.lingyuereader.dict.WordFinder
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.AutoBackup
import com.xycs.lingyuereader.data.BackupService
import com.xycs.lingyuereader.data.FontBackup
import com.xycs.lingyuereader.data.statsPart
import com.xycs.lingyuereader.data.vocabularyPart
import com.xycs.lingyuereader.data.globalRulesPart
import com.xycs.lingyuereader.data.ReplaceRule
import com.xycs.lingyuereader.data.voicePart
import com.xycs.lingyuereader.data.writingPart
import com.xycs.lingyuereader.dict.DictionaryBackup
import com.xycs.lingyuereader.data.SafFolder
import com.xycs.lingyuereader.data.FontStore
import com.xycs.lingyuereader.data.TextRules
import com.xycs.lingyuereader.data.DayStats
import com.xycs.lingyuereader.data.ReadingStats
import com.xycs.lingyuereader.data.DictGloss
import com.xycs.lingyuereader.data.VocabWord
import com.xycs.lingyuereader.data.Vocabulary
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ReaderSettings
import com.xycs.lingyuereader.data.ReadingProgress
import com.xycs.lingyuereader.data.WorkExport
import com.xycs.lingyuereader.data.movedBy
import com.xycs.lingyuereader.data.previewChapterMoves
import com.xycs.lingyuereader.data.TextAnchors
import com.xycs.lingyuereader.data.ReadingPositions
import com.xycs.lingyuereader.data.SearchHit
import com.xycs.lingyuereader.data.ShelfPrefs
import com.xycs.lingyuereader.data.ShelfSort
import com.xycs.lingyuereader.tts.OfflineEngine
import com.xycs.lingyuereader.tts.OfflineModel
import com.xycs.lingyuereader.tts.OfflineModelFiles
import com.xycs.lingyuereader.tts.OfflineModels
import com.xycs.lingyuereader.data.ModelPhase
import com.xycs.lingyuereader.tts.OfflineVoiceConfig
import com.xycs.lingyuereader.tts.OfflineVoiceException
import com.xycs.lingyuereader.tts.OfflineVoiceStore
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.tts.AiVoice
import com.xycs.lingyuereader.tts.ReadAloudEngine
import com.xycs.lingyuereader.tts.VoiceOption
import com.xycs.lingyuereader.remote.Catalog
import com.xycs.lingyuereader.remote.CatalogKind
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.RemoteClient
import com.xycs.lingyuereader.remote.RemoteFile
import com.xycs.lingyuereader.remote.RemoteItem
import com.xycs.lingyuereader.remote.RemotePage
import androidx.compose.ui.graphics.asImageBitmap
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiBook
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiGloss
import com.xycs.lingyuereader.ai.AiTalk
import com.xycs.lingyuereader.ai.Talk
import com.xycs.lingyuereader.ai.TalkScope
import com.xycs.lingyuereader.ai.TalkStyle
import com.xycs.lingyuereader.tts.TalkPlayer
import com.xycs.lingyuereader.ai.AiSummaries
import com.xycs.lingyuereader.ai.AiCompanion
import com.xycs.lingyuereader.ai.ChapterCompanion
import com.xycs.lingyuereader.ai.chapterExcerpt
import com.xycs.lingyuereader.ai.SummaryRange
import com.xycs.lingyuereader.ai.AiTranslate
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.ai.Translations
import com.xycs.lingyuereader.ai.AiStudy
import com.xycs.lingyuereader.ai.AiTurn
import com.xycs.lingyuereader.ai.AiCharacters
import com.xycs.lingyuereader.ai.AiException
import com.xycs.lingyuereader.ai.AnswerLength
import com.xycs.lingyuereader.ai.BookCharacter
import com.xycs.lingyuereader.ai.CharacterTable
import com.xycs.lingyuereader.ai.AiHistoryItem
import com.xycs.lingyuereader.ai.AiTask
import com.xycs.lingyuereader.ai.NoteRange
import com.xycs.lingyuereader.ai.AiPrompts
import com.xycs.lingyuereader.ai.AiSession
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ui.AppMessages
import com.xycs.lingyuereader.ai.AiStore
import com.xycs.lingyuereader.ai.DeviceModelFiles
import com.xycs.lingyuereader.ai.UsageStore
import com.xycs.lingyuereader.ai.QuickAsk
import com.xycs.lingyuereader.ai.ReadPos
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 预览的作品在书架上的分组。 */
const val WORKS_GROUP = "我的作品"

/** 返回栈在 SavedStateHandle 里的键。 */
private const val SAVED_STACK = "stack"

/** 预览书目录里记着进度、书签按哪份章序记的（换算没做完时才有），见 [AppViewModel.previewWork]。 */
private const val PREVIEW_ORDER = "preview-order.json"


/**
 * [saved] 由系统替应用存着：进程在后台被杀掉、再从最近任务回来时，返回栈和首页标签在里面（见 [SavedStack]）；
 * 从最近任务里划掉再打开是全新的启动，里面是空的。
 */
class AppViewModel(app: Application, private val saved: SavedStateHandle = SavedStateHandle()) : AndroidViewModel(app) {

    /** 时钟、后台线程、AI 通道、应用级协程（见 [AppContainer]）。 */
    private val container = AppContainer.of(app)
    private val clock = container.clock
    private val dispatchers = container.dispatchers

    /** 全应用唯一的提示条队列：哪一页都收得到，不会留到别的页面才显示（见 [AppMessages]）。 */
    val messages = AppMessages(viewModelScope)

    private val library = com.xycs.lingyuereader.data.SharedLibrary.get(app)
    private val writes = WriteQueue(viewModelScope, dispatchers.io, ::showMessage)
    private val vocabularyStore = Vocabulary(java.io.File(app.filesDir, "vocabulary.json"), clock)
    private val statsStore = ReadingStats(java.io.File(app.filesDir, "stats.json"))
    /** 阅读统计。 */
    val stats = StatsModel(viewModelScope, dispatchers.io, statsStore, ::showMessage)
    private val dictStore = Dictionaries(app)

    private val workStore = com.xycs.lingyuereader.data.WorkStore(java.io.File(app.filesDir, "writing"))

    /** 退到后台、系统内存紧张时放掉记着的整份设定包（百万字的设定包常驻几十 MB），回来用到再读。 */
    private val trimMemory = object : android.content.ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) workStore.trimMemory()
        }
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
        @Deprecated("ComponentCallbacks 要求实现；新系统上走 onTrimMemory")
        override fun onLowMemory() = workStore.trimMemory()
    }.also { app.registerComponentCallbacks(it) }

    /** 写作：作品、正文、码字统计。 */
    val writing = WritingModel(workStore, viewModelScope) { showMessage(it) }

    private val prefs = Prefs(app)
    private val autoBackups = AutoBackup(app)
    private val _autoBackup = MutableStateFlow(autoBackups.state())
    val autoBackup: StateFlow<AutoBackup.State> = _autoBackup.asStateFlow()


    private val fontStore = FontStore(java.io.File(app.filesDir, "fonts"))
    /** 阅读设置、应用外观、字体。 */
    val settings = SettingsModel(app, viewModelScope, dispatchers.io, prefs, fontStore, library::describe, ::showMessage, convertChanged = { reading.reopen() })
    private val chinese = ChineseViews(app.assets::open)

    /** 后台在忙的事都登记在这里：在忙什么、能不能再开一件、取消，见 [TaskRegistry]。 */
    private val registry = TaskRegistry()
    val tasks: StateFlow<List<Task>> = registry.tasks
    /** 有耗时的事在做（导入、刷新、备份、恢复、导入词典……，见 [TaskKind.busy]）。 */
    val busy: StateFlow<Boolean> = registry.busy
    private fun task(kind: TaskKind, name: String = "", key: String = "", work: suspend TaskRegistry.Handle.() -> Unit): Job? =
        registry.launch(viewModelScope, kind, name, key, work)

    /** 一本书的正文变了、被移除了，阅读页、听书、搜索、返回栈跟着变。 */
    private val bookChanges = object : BookChanges {
        override fun contentChanged(id: String) = bookContentChanged(id)

        override fun removing(id: String) {
            if (reading.loadingId == id) reading.cancelLoad()
        }

        override fun removed(id: String) {
            if (ReadAloud.state.value?.bookId == id) ReadAloud.stop()
            reading.removed(id)
            // 这本书的阅读页、详情、搜索、规则页都从返回栈里拿掉，不再返回到已删的书（一直转圈）。
            navigator.removeIf { it.ofBook == id }
        }
    }

    /** 书架：书、排序、分组、统计以外的改动。 */
    val shelf = ShelfModel(viewModelScope, dispatchers.io, library, prefs, registry, writes, bookChanges, ::showMessage)

    private val restored = SavedStack.read(saved.get<Bundle>(SAVED_STACK)?.getString(SAVED_STACK))
    private val navigator = Navigator(restored.pages)
    /** 返回栈：每页带着自己的 id，见 [Navigator]。 */
    val pages: StateFlow<List<NavPage>> = navigator.pages
    val stack: StateFlow<List<Screen>> = navigator.stack

    private val _homeTab = MutableStateFlow(restored.tab)
    val homeTab: StateFlow<HomeTab> = _homeTab.asStateFlow()

    fun selectTab(tab: HomeTab) {
        _homeTab.value = tab
    }


    /** 返回栈里的搜索页。正打开着的那本直接用内存里的；别的（从结果打开过另一本书，再回来搜原来那本）从书架读。 */
    val searches = SearchPages(viewModelScope, dispatchers.default, shelf, navigator.stack) { entry ->
        reading.book.value?.takeIf { it.entry.id == entry.id }?.content ?: chinese.convert(library.content(entry), settings.reader.value.chineseConvert)
    }

    /** 打开着的书的书签、批注。 */
    val marks = MarksModel(clock, library, writes, current = { reading.book.value }, ::showMessage)

    /** 打开着的书、读到哪、存进度。 */
    val reading: ReadingModel = ReadingModel(
        viewModelScope, container.appScope, dispatchers.io, clock, library, shelf, stats, settings, chinese, marks, writes, navigator,
        show = ::replaceTop, back = { back() },
        bookSwitched = {
            study.stop()
            translation.cancel()
        },
        ::showMessage,
    )

    private val jumps = object : PageJumps {
        override val here: Long get() = navigator.here
        override val top: Screen get() = navigator.top.screen
        override fun isHere(page: Long?) = navigator.isHere(page)
        override fun openFrom(page: Long?, screen: Screen, otherwise: String?) = this@AppViewModel.openFrom(page, screen, otherwise)
        override fun backFrom(page: Long?, otherwise: String?) = this@AppViewModel.backFrom(page, otherwise)
        override fun restartFrom(page: Long?, screen: Screen?) = navigator.restartFrom(page, screen)
        override fun selectTab(tab: HomeTab) = this@AppViewModel.selectTab(tab)
    }

    /** 导入书、从别的应用打开。 */
    val imports = ImportModel(app, viewModelScope, dispatchers.io, clock, library, registry, shelf, jumps, ::showMessage)

    /** 书源（OPDS、WebDAV）。 */
    val catalogs = CatalogModel(
        viewModelScope, dispatchers.default, CatalogStore(app), registry,
        importBooks = { files, title -> imports.importBooks(files, merge = false, title = title) }, ::showMessage,
    ).also { library.remote = it::open }

    /** 净化与分章规则。 */
    val rules = RulesModel(
        viewModelScope, dispatchers, library, registry, shelf, jumps,
        live = {
            setOfNotNull(
                reading.book.value?.entry?.id, reading.loadingId, ReadAloud.state.value?.bookId,
                study.summaries.value.bookId, translation.state.value.bookId, study.companion.value.bookId, talk.state.value.bookId,
            )
        },
        contentChanged = ::bookContentChanged, ::showMessage,
    )

    // ---------- AI、听书 ----------

    private val assistant = AiAssistant(viewModelScope, AiStore(app), AiClient(container.aiTransport), bookFile = { id, name -> library.bookFile(id, name) })

    /** AI 助手：设置、用量、和书的对话。 */
    val ai = AiModel(viewModelScope, dispatchers.io, assistant, UsageStore(java.io.File(app.filesDir, UsageStore.FILE)), reading.book, marks, ::showMessage)

    private val offlineFiles = OfflineModelFiles(java.io.File(app.filesDir, "tts-models"))
    /** 听书和它的声音。 */
    val voices = VoiceModel(
        app, viewModelScope, dispatchers.io, library, registry, settings, ai, assistant,
        OfflineVoiceStore(app), offlineFiles, reading.book, ::showMessage,
    )

    /** 本机 AI 模型。 */
    val localAi = LocalAiModel(app, viewModelScope, dispatchers.io, DeviceModelFiles(java.io.File(app.filesDir, "llm")), registry, assistant, ai, ::showMessage)

    // ---------- 词典、生词本、查词 ----------

    val dictionaries = DictionaryModel(app, viewModelScope, dispatchers.io, dictStore, registry, library::describe, ::showMessage)
    val vocabulary = VocabularyModel(viewModelScope, dispatchers.io, clock, vocabularyStore, assistant, ::showMessage)
    /** 在正文里选字、查词。 */
    val words = WordsModel(viewModelScope, dispatchers.io, dictStore, vocabulary, marks, assistant, reading.book, ::showMessage)

    // ---------- AI 帮着读 ----------

    /** 读书笔记、速读、伴读、人物表。 */
    val study = StudyModel(viewModelScope, dispatchers.io, clock, library, assistant, reading.book, marks)
    /** 讲书。 */
    val talk = TalkModel(app, viewModelScope, dispatchers.io, clock, library, assistant, ai, voices, reading.book)
    /** 整章翻译。 */
    val translation = TranslationModel(
        viewModelScope, dispatchers.io, library, settings, chinese, assistant, reading.book,
        reload = { if (reading.book.value != null) reading.reopen() }, ::showMessage,
    )

    /** 从书架进搜索，直接搜 [query]。 */
    fun openShelfSearch(query: String) {
        open(Screen.Search(query = query))
    }

    /** 返回栈里的一页存成什么（见 [SavedStack]）；只在内存里的内容恢复不了，退到合理的上一层。 */
    private fun toSave(screen: Screen): Screen? = when (screen) {
        // 开书向导填的、AI 起草的都只在内存里：第一步过了作品就建好了、收下的设定也存了，回到作品页接着写；没过就回首页。
        Screen.NewBook -> newBook.state.value?.workId?.let(Screen::Work)
        is Screen.Search -> searches.toSave(screen)
        else -> screen
    }

    /**
     * 返回栈里指着已经没有了的东西的页都拿掉：书、作品、章、文档、书源在应用不在时删掉了，或从备份恢复换掉了。
     * 书架、作品要先读出来。
     */
    private suspend fun dropDeadPages() {
        val books = shelf.books.value.mapTo(HashSet()) { it.id }
        val sources = catalogs.list.value.mapTo(HashSet()) { it.id }
        navigator.removeIf { s ->
            when (s) {
                is Screen.CatalogBrowse -> s.catalogId !in sources
                is Screen.CatalogEdit -> s.catalogId != null && s.catalogId !in sources
                else -> s.ofBook?.let { it !in books } ?: false
            }
        }
        if (navigator.stack.value.none { it.ofWork != null }) return
        writing.loaded.first { it }
        fun gone(workId: String, chapterId: String) = writing.work(workId)?.chapter(chapterId) == null
        navigator.removeIf { s ->
            when (s) {
                is Screen.Editor -> gone(s.workId, s.chapterId)
                is Screen.WorkHistory -> writing.work(s.workId) == null || (s.docId == null && gone(s.workId, s.chapterId))
                else -> s.ofWork?.let { writing.work(it) == null } ?: false
            }
        }
        navigator.stack.value.forEach { s ->
            val (workId, docId) = when (s) {
                is Screen.PackDoc -> s.workId to s.docId
                is Screen.WorkHistory -> s.workId to (s.docId ?: return@forEach)
                else -> return@forEach
            }
            if (!writing.hasDoc(workId, docId)) navigator.removeIf { it == s }
        }
    }

    init {
        viewModelScope.launch {
            shelf.start()
            maybeAutoBackup()
            com.xycs.lingyuereader.reminder.GoalReminder.schedule(getApplication())
        }
        dictionaries.reload()
        vocabulary.reload()
        stats.reload()
        writing.reload()
        // 翻页时合并写的进度在后台写盘：写不进去提示一次，写好了再失败才再提示（进度留在书架的队列里，稍后重试）。
        viewModelScope.launch {
            library.progressWrites.collect { error -> reading.reportProgressWrite(error) }
        }
        viewModelScope.launch { navigator.stack.collect { searches.follow(it) } }
        saved.setSavedStateProvider(SAVED_STACK) {
            Bundle().apply { putString(SAVED_STACK, SavedStack.write(navigator.pages.value, _homeTab.value, ::toSave)) }
        }
        // 听书存下的进度（由 ReadAloud 写盘，界面关了也照存）：这里只更新内存里的书架，打开书时从那里读起。
        viewModelScope.launch {
            ReadAloud.saved.collect { saved ->
                val (id, progress) = saved
                shelf.change(id) { it.copy(progress = progress, openedAt = clock.stamp()) }
                reading.heard(id, progress)
            }
        }
    }

    /**
     * 这本书的正文变了（刷新、改分章规则、从备份恢复）：正在听这本书就停下（按旧章节读、存进度会错位），
     * 按章号缓存的速读、翻译、伴读、讲书状态清掉重读，正打开着就重新加载（不然阅读页一直转圈）。
     */
    private fun bookContentChanged(id: String) {
        if (ReadAloud.state.value?.bookId == id) ReadAloud.stop()
        study.contentChanged(id)
        translation.contentChanged(id)
        talk.contentChanged(id)
        reading.contentChanged(id)
        // 放在旧正文拿掉以后：重搜不会又搜到它。
        searches.contentChanged(id)
    }

    // ---------- AI ----------

    /** 写作的旧 AI：作品 AI 设置、设定包的 AI、文风范例、补摘要、撤回收尾（写作台不走这里）。 */
    val writingAi = WritingAi(workStore, assistant, viewModelScope) { showMessage(it) }
        .also { it.ledgerChanged = writing::loadLedger }
    /** 写作台（写作模式 v2）：要点、待收块、选中改；请求都走 [com.xycs.lingyuereader.ai.WritingTaskRunner]。 */
    val desk = WritingDesk(writing, com.xycs.lingyuereader.ai.WritingTaskRunner(workStore, assistant, container.clock::now), assistant, viewModelScope, container.clock::now, container.pause) { showMessage(it) }
        .also { d ->
            // 闪退记录里说一句当时写作台在不在写正文（只说在写，不带正文）。
            CrashLog.busy = { if (d.writingIds.value.isNotEmpty()) "写作台在写" else "" }
        }

    /** 写作台的体检、收尾（写作模式 v2）：“AI 收到了什么”记在 [desk] 的记录里；收好以后重读账本、作品 AI 设置、下一章的要点。 */
    val deskWrap = WritingDeskWrap(
        writing, com.xycs.lingyuereader.ai.WritingTaskRunner(workStore, assistant, container.clock::now), assistant, viewModelScope, container.clock::now,
        message = { showMessage(it) }, record = desk::record,
    ) { workId, nextId ->
        writing.loadLedger(workId)
        writingAi.loadAssist(workId)
        if (nextId != null) desk.open(workId, nextId)
    }

    /** 开书向导（写作模式 v2）：“AI 收到了什么”记在 [desk] 的记录里。 */
    val newBook = WritingOpenBook(
        writing, com.xycs.lingyuereader.ai.WritingTaskRunner(workStore, assistant, container.clock::now), assistant, viewModelScope,
        message = { showMessage(it) }, record = desk::record,
    )

    /** 章纲页（写作模式 v2）：改要点走 [desk]（和写作台同一份），“AI 收到了什么”也记在那里。 */
    val outlinePage = WritingOutlinePage(
        writing, com.xycs.lingyuereader.ai.WritingTaskRunner(workStore, assistant, container.clock::now), assistant, desk, viewModelScope,
    ) { showMessage(it) }
    /** 编辑器的一次性提示（不分作品，整个应用记一次）。 */
    private val editorTips = app.getSharedPreferences("writing_editor", android.content.Context.MODE_PRIVATE)

    /** “菜单挪到底部了”还没提示过。 */
    fun editorTabsTipPending(): Boolean = !editorTips.getBoolean("tabs_tip", false)

    /** 提示过了：以后打开哪部作品的编辑器都不再提示。 */
    fun editorTabsTipShown() {
        editorTips.edit { putBoolean("tabs_tip", true) }
    }
    override fun onCleared() {
        getApplication<Application>().unregisterComponentCallbacks(trimMemory)
        voices.release()
        talk.release()
        super.onCleared()
    }

    fun backup(uri: Uri) {
        task(TaskKind.BACKUP) {
            var copyingToDestination = false
            val result = withContext(dispatchers.io) {
                runCatching {
                    val app = getApplication<Application>()
                    val staged = File.createTempFile("manual-backup-", ".zip", app.cacheDir)
                    try {
                        // 先完成 ZIP；来源文件读到一半失败时，不会碰已选的目标文件。
                        val report = staged.outputStream().use { backups.backup(it, large = true, freeSpace = app.cacheDir.usableSpace) }
                        val output = app.contentResolver.openOutputStream(uri)
                            ?: throw IllegalArgumentException("无法写入备份文件")
                        output.use { dest ->
                            copyingToDestination = true
                            staged.inputStream().use { it.copyTo(dest) }
                        }
                        report
                    } finally {
                        staged.delete()
                    }
                }
            }
            showMessage(result.fold(
                { "已备份 ${it.books} 本书" + it.note() },
                { "备份失败：${it.message}${if (copyingToDestination) "；目标文件可能不完整，请删除后重试" else ""}" },
            ))
        }
    }

    /** 选好了自动备份的文件夹：记住授权，马上备份一次。 */
    fun setBackupFolder(uri: Uri) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val label = withContext(dispatchers.io) {
                runCatching { SafFolder.remember(app, uri) }
            }.getOrElse {
                showMessage("这个文件夹用不了：${it.message}")
                return@launch
            }
            _autoBackup.value.folder?.takeIf { it != uri.toString() }?.let { SafFolder.forget(app, it.toUri()) }
            autoBackups.setFolder(uri.toString(), label)
            _autoBackup.value = autoBackups.state()
            runAutoBackup(announce = true)
        }
    }

    fun disableAutoBackup() {
        _autoBackup.value.folder?.let { SafFolder.forget(getApplication(), it.toUri()) }
        autoBackups.setFolder(null, "")
        _autoBackup.value = autoBackups.state()
    }

    fun backupNow() = runAutoBackup(announce = true)

    /** 打开应用、退到后台时调用：离上次满一天就悄悄备份一次。 */
    fun maybeAutoBackup() {
        if (autoBackups.due()) runAutoBackup(announce = false)
    }

    private fun runAutoBackup(announce: Boolean) {
        // 正在自动备份就不再开一次。
        task(TaskKind.AUTO_BACKUP) {
            var note = ""
            val result = withContext(dispatchers.io) {
                // 每天一份、留好几份：导入的字体和词典不带，免得同步文件夹里堆出好几 GB；手动备份才带。
                autoBackups.run { out -> note = backups.backup(out, large = false).note() }
            }
            _autoBackup.value = autoBackups.state()
            // 悄悄做的自动备份少了某项数据时也要说：不然坏文件一直没人发现，好的旧备份被轮换删掉。
            if (announce || (result.isSuccess && note.isNotEmpty())) {
                showMessage(result.fold({ "已备份到「${_autoBackup.value.label}」：$it$note" }, { "备份失败：${it.message}" }))
            }
        }
    }

    /** 备份的各个部件：要多备份一样，在这里登记一个（见 [BackupPart]）。 */
    private val backups by lazy {
        BackupService(
            library.backupRoom, library.archive,
            listOf(
                vocabularyPart(vocabularyStore),
                statsPart(statsStore),
                writingPart(writing::backupReport, workStore::validateBackup) { json ->
                    // Stop old candidate writers before replacing the bytes they were working from.
                    writingAi.forget()
                    writing.restoreBackupReport(json).also { writingAi.forget() }
                },
                globalRulesPart(library.globalRules),
                voicePart({ voices.offline.value.config }, voices::saveOfflineConfig, offlineFiles::installedIds, { ai.config.value }, ai::saveConfig),
                DictionaryBackup(dictStore),
                FontBackup(fontStore),
            ),
            settings = prefs::exportJson, applySettings = prefs::importJson, now = clock::now,
        )
    }

    fun restore(uri: Uri) {
        task(TaskKind.RESTORE) {
            reading.cancelLoad()
            var restoredBooks: Int? = null
            try {
                // 正在听书：先停下、把听到的位置存好再换书架。不然停下时存的那一次会落在恢复后面，把恢复来的进度盖掉。
                if (ReadAloud.state.value != null) {
                    ReadAloud.stop()
                    ReadAloud.flushSaves()
                }
                val report = withContext(dispatchers.io) {
                    val input = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalArgumentException("无法读取备份文件")
                    // 附加数据有问题不影响恢复书：各部件自己成败，没成的最后一起说。
                    input.use { stream -> backups.restore(stream) { restoredBooks = it.books } }
                }
                vocabulary.reload()
                stats.reload()
                dictionaries.reload()
                settings.reload()
                shelf.reloadPrefs()
                // 设置里可能换了阅读目标或提醒开关：按恢复后的设置重新排闹钟。
                com.xycs.lingyuereader.reminder.GoalReminder.schedule(getApplication())
                showMessage(report.message())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val detail = error.message ?: "请检查备份文件"
                showMessage(if (restoredBooks == null) "恢复失败：$detail"
                else "已恢复 $restoredBooks 本书，但附加数据恢复失败：$detail")
            } finally {
                // 恢复可能换掉了正在听、正在看的书：停下听书，打开着的书在书架重新读好后重新加载。
                ReadAloud.stop()
                val open = reading.close()
                study.reset()
                translation.reset()
                try {
                    shelf.load()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    showMessage("刷新书架失败：${error.message ?: "读取失败"}")
                }
                open?.let { id -> if (shelf.books.value.any { it.id == id }) reading.ensureLoaded(id) }
                // 恢复期间可能已经去了别的页：指着备份里没有的作品、文档的收起来。
                dropDeadPages()
            }
        }
    }

    /**
     * 上次闪退问过作者了（复制了或“不用了”）：以后不再弹。在这里（不在对话框里）记：对话框一点就关，
     * 它的协程跟着取消，排在 IO 上还没开始的这次写盘会被一起丢掉，下次打开又问一遍。
     */
    fun markCrashSeen() {
        viewModelScope.launch(dispatchers.io) { com.xycs.lingyuereader.CrashLog.markSeen() }
    }

    /** 在页面底部提示一句（排进根部唯一的提示条队列 [messages]）；给空不提示。 */
    fun showMessage(text: String?) {
        if (text != null) messages.post(text)
    }

    /** 把作品导出到读者选的文件。 */
    fun exportWork(workId: String, format: ExportFormat, uri: Uri) {
        task(TaskKind.EXPORT_WORK) {
            try {
                withContext(dispatchers.io) {
                    val app = getApplication<Application>()
                    stagedWritingExport(app.cacheDir, { app.contentResolver.openOutputStream(uri, "wt") }) {
                        writing.export(workId, format, it)
                    }
                }
                showMessage("已导出 ${format.label}")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage("导出失败：${error.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 写作：设定包的导入导出 ----------

    /** 读者选的文件：文件名和打开方法，交给设定包导入去认。 */
    suspend fun readImportFiles(uris: List<Uri>): List<com.xycs.lingyuereader.data.PackImportItem> {
        val app = getApplication<Application>()
        val files = withContext(dispatchers.io) { library.describe(uris).map { p -> p.name to { requireNotNull(app.contentResolver.openInputStream(p.uri)) { "无法打开 ${p.name}" } } } }
        return writing.parseImport(files)
    }

    /** 读者选的文件夹：往下几层里的 .md、.txt、.zip。 */
    suspend fun readImportFolder(tree: Uri): List<com.xycs.lingyuereader.data.PackImportItem> {
        val app = getApplication<Application>()
        val files = withContext(dispatchers.io) {
            com.xycs.lingyuereader.data.SafTree.files(app, tree).map { (name, uri) -> name to { requireNotNull(app.contentResolver.openInputStream(uri)) { "无法打开 $name" } } }
        }
        return writing.parseImport(files)
    }

    fun exportPack(workId: String, uri: Uri) {
        task(TaskKind.EXPORT_PACK) {
            try {
                withContext(dispatchers.io) {
                    val app = getApplication<Application>()
                    stagedWritingExport(app.cacheDir, { app.contentResolver.openOutputStream(uri, "wt") }) {
                        writing.exportPack(workId, it)
                    }
                }
                showMessage("已导出设定包")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage("导出失败：${error.message ?: "写入出错"}")
            }
        }
    }

    // ---------- 写作：当书预览、听稿 ----------

    /**
     * 把作品生成 EPUB 放进书架（分组“我的作品”），用阅读页打开到 [chapterId] 那一章（为空时从上次读到的地方）；
     * [listen] 为真时打开后从那一章开头听。第一次放进书架，之后刷新同一本书，阅读进度、书签照旧。
     * 生成期间离开了发起的那一页（[page]），做好了只说一声在书架上，不打开、也不出声。
     */
    fun previewWork(workId: String, chapterId: String?, listen: Boolean = false, page: Long? = null) {
        // 同一部作品的预览一次只跑一个：连点两下时两次会读到同一份旧顺序、各换算一遍，进度、书签被挪两次。
        // 写作页忙的时候没有遮罩，按钮也照样能点，由登记表挡掉第二下（[TaskKind.PREVIEW]）。
        val from = page ?: navigator.here
        task(TaskKind.PREVIEW, key = workId) {
            try {
                writing.flush()
                val (work, file) = writing.writePreview(workId)
                val uri = Uri.fromFile(file).toString()
                // 正在听这本预览书（暂停着也算）：先停下，等它把听到的位置存完，再读进度、换算。
                // 不然停下时按旧章序存的那一次会落在换算后面，把换好的进度盖回旧下标。
                work.previewBookId?.let { id ->
                    if (ReadAloud.state.value?.bookId == id) {
                        ReadAloud.stop()
                        ReadAloud.flushSaves()
                    }
                }
                val (entry, before) = withContext(dispatchers.io) {
                    val list = library.list()
                    val existing = list.firstOrNull { it.id == work.previewBookId } ?: list.firstOrNull { e -> e.sources.any { it.uri == uri } }
                    // 书架上那本是上次生成的预览：先记下进度、书签是按哪份章序记的（上次没换算完的话是那时的顺序），
                    // 刷新后按 id 换到同一章。换算完以前这份记录一直留在书目录里，中途失败了下次还能补算。
                    val before = existing?.let { e -> previewOrders(e)?.also { savePreviewOrders(e.id, it) } }
                    val entry = if (existing != null) {
                        library.refresh(existing)
                        if (existing.title != work.title) library.rename(existing.id, work.title)
                        existing
                    } else {
                        library.add(listOf(Library.Picked(Uri.fromFile(file), "${work.title}.epub")), work.title).also { e ->
                            library.setGroups(e.id, listOf(WORKS_GROUP))
                        }
                    }
                    if (entry.id != work.previewBookId) writing.setPreviewBook(workId, entry.id)
                    entry to before
                }
                // 换到的是刷新后书里实际的章序（从书文件里读）：刷新没成功、书还是旧的，就和原来一样，不会照新顺序乱挪。
                if (before != null) followPreviewMoves(entry, before)
                shelf.load()
                bookContentChanged(entry.id)
                val index = chapterId?.let { id -> work.chapters.indexOfFirst { it.id == id } }?.takeIf { it >= 0 }
                val there = openFrom(from, Screen.Reader(entry.id, chapterIndex = index), otherwise = "《${work.title}》的预览做好了，在书架的“$WORKS_GROUP”里")
                if (there && listen) {
                    val reader = navigator.here
                    val book = kotlinx.coroutines.withTimeoutOrNull(30_000) { reading.book.first { it?.entry?.id == entry.id } }
                    // 等正文的工夫已经离开阅读页了：不再出声。
                    if (book != null && navigator.isHere(reader)) voices.start(index ?: book.entry.progress?.chapterIndex ?: 0, 0, 0)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showMessage("预览失败：${error.message ?: "生成出错"}")
            }
        }
    }

    /** 进度、书签各是按哪份章序记的。 */
    private data class PreviewOrders(val progress: List<String>, val marks: List<String>)

    /**
     * 预览书的进度、书签是按哪份章序（各章 id）记的：上次换算没做完留下的记录优先，没有就是书里现在的章序。
     * 都没有（旧版生成的预览书里没记章 id）时返回空，只能照旧按章名找。
     */
    private fun previewOrders(entry: BookEntry): PreviewOrders? {
        val now by lazy { previewChapterIds(entry) }
        val saved = runCatching {
            val f = library.bookFile(entry.id, PREVIEW_ORDER).takeIf { it.isFile } ?: return@runCatching null
            val json = org.json.JSONObject(f.readText())
            fun ids(key: String) = json.optJSONArray(key)?.let { a -> List(a.length()) { a.getString(it) } }
            ids("progress") to ids("marks")
        }.getOrNull()
        val progress = saved?.first ?: now ?: return null
        val marks = saved?.second ?: now ?: return null
        return PreviewOrders(progress, marks)
    }

    /** 记下（或改写）进度、书签各按哪份章序；[orders] 为空时删掉记录（都换算完了）。 */
    private fun savePreviewOrders(id: String, orders: PreviewOrders?) {
        val f = library.bookFile(id, PREVIEW_ORDER)
        if (orders == null) {
            f.delete()
            return
        }
        if (!f.parentFile!!.isDirectory) return
        val json = org.json.JSONObject()
            .put("progress", org.json.JSONArray(orders.progress))
            .put("marks", org.json.JSONArray(orders.marks))
        check(DurableFiles.write(f, json.toString().toByteArray())) { "无法记下预览书的章序" }
    }

    /** 书架上那本预览书里记的各章 id（见 [WorkExport.previewChapterIds]），和书里读出的章数对不上时不用。 */
    private fun previewChapterIds(entry: BookEntry): List<String>? {
        val file = entry.sources.singleOrNull()?.let { library.bookFile(entry.id, it.file) } ?: return null
        val ids = WorkExport.previewChapterIds(file) ?: return null
        return ids.takeIf { runCatching { library.content(entry).chapters.size }.getOrNull() == it.size }
    }

    /**
     * 挪过章再预览：把预览书的阅读进度、书签、批注从记下的章顺序 [before] 换到刷新后书里的顺序（见 [previewChapterMoves]）。
     * 在写盘队列上做，排在阅读页还没写完的进度、书签后面，读到的是最新的，也不会被它们盖回旧下标。
     * 进度、书签各换完一样就把记录改掉一样：中途写盘失败（比如磁盘满），下次预览从没换完的那一样接着补，换过的不会再换一遍。
     */
    private suspend fun followPreviewMoves(entry: BookEntry, before: PreviewOrders) {
        withContext(writes.disk) {
            // 章数和书里读出的对不上（previewChapterIds 返回空）就没法按 id 换，记录也作废，照旧按章名找。
            val after = previewChapterIds(entry)
            val titles = after?.let { runCatching { library.content(entry).chapters.map { it.title } }.getOrNull() }
            if (after == null || titles == null || titles.size != after.size) {
                savePreviewOrders(entry.id, null)
                return@withContext
            }
            fun moves(from: List<String>) = previewChapterMoves(from, after).filter { (a, b) -> a != b }
            val progressMoves = moves(before.progress)
            // 在书架的进度队列里改：排着还没写的进度先算进来，改完马上写，之后别处存的也排在它后面。
            if (progressMoves.isNotEmpty()) library.updateProgress(entry.id) { it.movedBy(progressMoves, titles) }
            if (before.marks != after) savePreviewOrders(entry.id, PreviewOrders(after, before.marks))
            val marksMoves = moves(before.marks)
            // 书签文件读坏了不动它（打开书时会提示；从备份恢复的书签按备份里那本书的章序，不用再换），进度照样换。
            if (marksMoves.isNotEmpty()) runCatching { library.marks(entry.id) }.getOrNull()?.let { marks ->
                val moved = marks.movedBy(marksMoves, titles)
                if (moved != marks) library.saveMarks(entry.id, moved)
            }
            savePreviewOrders(entry.id, null)
        }
    }

    fun open(screen: Screen) {
        if (screen is Screen.Reader && screen.bookId != reading.returnPoint.value?.bookId) reading.clearReturnPoint()
        navigator.open(screen)
    }

    /**
     * 等后台做完了再打开 [screen]：发起时的那一页（[page]，界面上用 [com.xycs.lingyuereader.ui.LocalPageId]）还在最上面才打开，
     * 已经离开了就不动，有 [otherwise] 就提示这一句，返回假。[page] 为空时照直打开。
     */
    fun openFrom(page: Long?, screen: Screen, otherwise: String? = null): Boolean = from(page, otherwise) { open(screen) }

    private inline fun from(page: Long?, otherwise: String?, go: () -> Unit): Boolean {
        val here = navigator.isHere(page)
        if (here) go() else otherwise?.let(::showMessage)
        return here
    }

    /**
     * 换掉最上面一页，不叠加返回栈（阅读页内换章、编辑器换章）。换阅读页的只认阅读页还在最上面：
     * 正在退场的阅读页跟着听书换章这类，不能把刚打开的那一页换掉。
     */
    fun replaceTop(screen: Screen) {
        if (screen is Screen.Reader && navigator.top.screen !is Screen.Reader) return
        navigator.replaceTop(screen)
    }

    /** 等后台做完了再换掉这一页，[page] 同 [openFrom]。 */
    fun replaceFrom(page: Long?, screen: Screen, otherwise: String? = null): Boolean = from(page, otherwise) { replaceTop(screen) }

    /**
     * 点了 [page] 这页搜索里的一处。正在读的这本（不管在“本书”还是“书架”里点的）就地跳过去，能“回到刚才”；
     * 别的书叠在搜索页上面打开，返回先回到结果，再返回是原来读的那本；那本读到一半的，也能“回到刚才”读到的地方。
     */
    fun openHit(page: Screen.Search, entry: BookEntry, hit: SearchHit) {
        when {
            // 点开的那本书在详情页里被移除了，回到结果又点它。
            shelf.books.value.none { it.id == entry.id } -> showMessage("《${entry.title}》已不在书架上")
            entry.id == page.bookId -> jumpFromSearch(entry.id, hit.chapterIndex, hit.blockIndex, hit.charOffset)
            else -> {
                val before = reading.pointOf(entry.id)
                open(Screen.Reader(entry.id, hit.chapterIndex, hit.blockIndex, char = hit.charOffset, highlight = true))
                // 落到命中处就会存成新的进度，原来读到的地方得先记下。放在打开之后：换书时会清掉上一本的。
                before?.let(reading::markJump)
            }
        }
    }

    /** 从搜索结果跳到正在读的这本的正文：替换掉搜索页和原阅读页，返回时直接回书架。 */
    private fun jumpFromSearch(bookId: String, chapterIndex: Int, blockIndex: Int, charOffset: Int = 0) {
        // 搜索前读到的地方就是存下的进度。
        reading.pointOf(bookId)?.let(reading::markJump)
        navigator.landInReader(Screen.Reader(bookId, chapterIndex, blockIndex, char = charOffset, highlight = true))
    }

    fun back(): Boolean {
        val leavingBook = navigator.top.screen is Screen.Reader
        return navigator.back().also { if (it && leavingBook) reading.clearReturnPoint() }
    }

    /** 等后台做完了再返回上一页，[page] 同 [openFrom]。 */
    fun backFrom(page: Long?, otherwise: String? = null): Boolean = from(page, otherwise) { back() }

    // 放在类的最后：书架读得快时不等构造完就往下走，前面的字段（书源、向导……）那时可能还没有。
    init {
        if (restored.pages.isNotEmpty()) viewModelScope.launch {
            shelf.loaded.first { it }
            dropDeadPages()
            // 阅读页打开时书架还没读出来，那一次没找到书：现在再来一次。
            (navigator.top.screen as? Screen.Reader)?.let { reading.ensureLoaded(it.bookId) }
        }
    }
}
