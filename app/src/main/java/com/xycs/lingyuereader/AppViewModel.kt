package com.xycs.lingyuereader

import android.app.Application
import android.os.Bundle
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiClient
import com.xycs.lingyuereader.ai.AiStore
import com.xycs.lingyuereader.ai.DeviceModelFiles
import com.xycs.lingyuereader.ai.UsageStore
import com.xycs.lingyuereader.ai.WritingTaskRunner
import com.xycs.lingyuereader.data.AutoBackup
import com.xycs.lingyuereader.data.BackupService
import com.xycs.lingyuereader.data.BookEntry
import com.xycs.lingyuereader.data.FontBackup
import com.xycs.lingyuereader.data.FontStore
import com.xycs.lingyuereader.data.Prefs
import com.xycs.lingyuereader.data.ReadingStats
import com.xycs.lingyuereader.data.SearchHit
import com.xycs.lingyuereader.data.SharedLibrary
import com.xycs.lingyuereader.data.Vocabulary
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.globalRulesPart
import com.xycs.lingyuereader.data.statsPart
import com.xycs.lingyuereader.data.vocabularyPart
import com.xycs.lingyuereader.data.voicePart
import com.xycs.lingyuereader.data.writingPart
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.DictionaryBackup
import com.xycs.lingyuereader.reminder.GoalReminder
import com.xycs.lingyuereader.remote.CatalogStore
import com.xycs.lingyuereader.remote.web.WebClient
import com.xycs.lingyuereader.remote.web.WebViewCookies
import com.xycs.lingyuereader.remote.web.WebViews
import com.xycs.lingyuereader.tts.OfflineModelFiles
import com.xycs.lingyuereader.tts.OfflineVoiceStore
import com.xycs.lingyuereader.tts.ReadAloud
import com.xycs.lingyuereader.ui.AppMessages
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 返回栈在 SavedStateHandle 里的键。 */
private const val SAVED_STACK = "stack"

/**
 * 组装：把各块建起来、接上线，界面直接用对应的那一块（`vm.shelf`、`vm.backups`……）；这里只留返回栈、提示条和跨几块的事。
 *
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

    private val library = SharedLibrary.get(app)
    private val writes = WriteQueue(viewModelScope, dispatchers.io, ::showMessage)
    private val vocabularyStore = Vocabulary(File(app.filesDir, "vocabulary.json"), clock)
    private val statsStore = ReadingStats(File(app.filesDir, "stats.json"))
    /** 阅读统计。 */
    val stats = StatsModel(viewModelScope, dispatchers.io, statsStore, ::showMessage)
    private val dictStore = Dictionaries(app)

    private val workStore = WorkStore(File(app.filesDir, "writing"))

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

    private val fontStore = FontStore(File(app.filesDir, "fonts"))
    /** 阅读设置、应用外观、字体。 */
    val settings = SettingsModel(app, viewModelScope, dispatchers.io, prefs, fontStore, library::describe, ::showMessage, convertChanged = { reading.refreshView() })
    private val chinese = ChineseViews(app.assets::open)

    /** 后台在忙的事都登记在这里：在忙什么、能不能再开一件、取消，见 [TaskRegistry]。 */
    private val registry = TaskRegistry()
    val tasks: StateFlow<List<Task>> = registry.tasks
    /** 有耗时的事在做（导入、刷新、备份、恢复、导入词典……，见 [TaskKind.busy]）。 */
    val busy: StateFlow<Boolean> = registry.busy

    /** 一本书的正文变了、被移除了，阅读页、听书、搜索、返回栈跟着变。 */
    private val bookChanges = object : BookChanges {
        override fun contentChanged(id: String) = bookContentChanged(id)

        override fun removing(id: String) {
            reading.removing(id)
        }

        override fun removed(id: String) {
            if (ReadAloud.state.value?.bookId == id) ReadAloud.stop()
            reading.removed(id)
            // 这本书的阅读页、详情、搜索、规则页都从返回栈里拿掉，不再返回到已删的书（一直转圈）。
            navigator.removeIf { it.ofBook == id }
        }
    }

    /** 书架：书、排序、分组。 */
    val shelf = ShelfModel(viewModelScope, dispatchers.io, library, prefs, registry, writes, bookChanges, ::showMessage)

    private val restored = SavedStack.read(saved.get<Bundle>(SAVED_STACK)?.getString(SAVED_STACK))
    private val navigator = Navigator(restored.pages)
    /** 返回栈：每页带着自己的 id，见 [Navigator]。 */
    val pages: StateFlow<List<NavPage>> = navigator.pages
    val stack: StateFlow<List<Screen>> = navigator.stack

    private val _homeTab = MutableStateFlow(restored.tab)
    val homeTab: StateFlow<HomeTab> = _homeTab.asStateFlow()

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
        bookSwitched = ::resetBookAi,
        textReplaced = { words.letGo() },
        textRedrawn = { before, now -> words.textRedrawn(before, now) },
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

    private val logins = WebViewCookies()
    /** 书源要用的网页视图，和要读者亲自办的事（验证码、验证）。 */
    val browser = WebViews(app, dispatchers.main)
    private val web = WebClient(
        File(app.cacheDir, "webbook"), most = { catalogs.threads.value }, cookies = logins, browser = browser,
        loggedIn = { catalogs.list.value.mapNotNullTo(HashSet()) { c -> c.loginSite.takeIf { it.isNotEmpty() } } }, remember = { id, account -> catalogs.remember(id, account) },
        rulesOf = { catalogs.rulesOf(it) },
    )

    /** 网页书源的书边看边取。 */
    val online: OnlineModel = OnlineModel(viewModelScope, dispatchers.io, web, library, registry, shelf, reading, { catalogs }, jumps, ::showMessage)
    /** 换源。 */
    val switching = SwitchSourceModel(
        viewModelScope, dispatchers.io, web, library, app.cacheDir, sources = { catalogs.list.value }, search = web::search,
        moved = { entry -> online.switched(entry.id); shelf.load(); bookContentChanged(entry.id) }, message = ::showMessage,
    )

    /** 书源（OPDS、WebDAV、网页书源）。 */
    val catalogs: CatalogModel = CatalogModel(
        viewModelScope, dispatchers.default, CatalogStore(app), web, registry,
        importBooks = { files, title -> imports.importBooks(files, merge = false, title = title) }, online, logins, clock::now, ::showMessage,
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
    val ai = AiModel(viewModelScope, dispatchers.io, assistant, UsageStore(File(app.filesDir, UsageStore.FILE)), reading.book, marks, ::showMessage)

    private val offlineFiles = OfflineModelFiles(File(app.filesDir, "tts-models"))
    /** 听书和它的声音。 */
    val voices = VoiceModel(
        app, viewModelScope, dispatchers.io, library, registry, settings, ai, assistant,
        OfflineVoiceStore(app), offlineFiles, reading.book, ::showMessage,
    )

    /** 本机 AI 模型。 */
    val localAi = LocalAiModel(app, viewModelScope, dispatchers.io, DeviceModelFiles(File(app.filesDir, "llm")), registry, assistant, ai, ::showMessage)

    // ---------- 词典、生词本、查词 ----------

    /** 词典。 */
    val dictionaries = DictionaryModel(app, viewModelScope, dispatchers.io, dictStore, registry, library::describe, ::showMessage)
    /** 生词本。 */
    val vocabulary = VocabularyModel(viewModelScope, dispatchers.io, clock, vocabularyStore, assistant, ::showMessage)
    /** 在正文里选字、查词。 */
    val words = WordsModel(viewModelScope, dispatchers.io, dictStore, vocabulary, marks, assistant, reading.book, ::showMessage, keys = { dictionaries.keys.value })
        .also { dictionaries.changed = it::refresh }

    // ---------- AI 帮着读 ----------

    /** 读书笔记、速读、伴读、人物表。 */
    val study = StudyModel(viewModelScope, dispatchers.io, clock, library, assistant, reading.book, marks)
        .also { s -> words.isPerson = { s.characterFor(it) != null } }
    /** 讲书。 */
    val talk = TalkModel(app, viewModelScope, dispatchers.io, clock, library, assistant, ai, voices, reading.book)
    /** 整章翻译。 */
    val translation = TranslationModel(
        viewModelScope, dispatchers.io, library, settings, chinese, assistant, reading.book,
        reload = { reading.refreshView() }, ::showMessage,
    )

    // ---------- 追更 ----------

    /** 正有 AI 在读的书：回到书架以后还接着做，这时换掉正文会把它停下。 */
    private val inAiUse = combine(study.summaries, study.characters, study.companion, study.notes, translation.state) { summary, people, companion, notes, translating ->
        listOf(
            summary.bookId.takeIf { summary.running }, people.bookId.takeIf { people.running }, companion.bookId.takeIf { companion.loading },
            notes.bookId.takeIf { notes.loading }, translating.bookId.takeIf { translating.running != null },
        )
    }
    /** 正在读的（返回栈里有它的阅读页）、正在听的、正有 AI 在读的书。 */
    private val inUse = combine(navigator.stack, ReadAloud.state, inAiUse, talk.state) { pages, heard, ai, talking ->
        (pages.filterIsInstance<Screen.Reader>().map { it.bookId } + ai + heard?.bookId + talking.bookId.takeIf { talking.loading }).filterNotNullTo(HashSet<String>()) as Set<String>
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    /** 网页书源的书有没有新章节。 */
    val updates = UpdatesModel(
        viewModelScope, dispatchers.io, library, shelf, registry, prefs, source = { catalogs.webSource(it) }, look = web::look, append = web::append,
        inUse, File(app.cacheDir, "updates"), clock::now, ::bookContentChanged, ::showMessage,
    )

    // ---------- 写作 ----------

    /** 写作的旧 AI：作品 AI 设置、设定包的 AI、文风范例、补摘要、撤回收尾（写作台不走这里）。 */
    val writingAi = WritingAi(workStore, assistant, viewModelScope) { showMessage(it) }
        .also { it.ledgerChanged = writing::loadLedger }
    /** 写作台（写作模式 v2）：要点、待收块、选中改；请求都走 [WritingTaskRunner]。 */
    val desk = WritingDesk(writing, WritingTaskRunner(workStore, assistant, container.clock::now), assistant, viewModelScope, container.clock::now, container.pause) { showMessage(it) }
        .also { d ->
            // 闪退记录里说一句当时写作台在不在写正文（只说在写，不带正文）。
            CrashLog.busy = { if (d.writingIds.value.isNotEmpty()) "写作台在写" else "" }
        }

    /** 写作台的体检、收尾（写作模式 v2）：“AI 收到了什么”记在 [desk] 的记录里；收好以后重读账本、作品 AI 设置、下一章的要点。 */
    val deskWrap = WritingDeskWrap(
        writing, WritingTaskRunner(workStore, assistant, container.clock::now), assistant, viewModelScope, container.clock::now,
        message = { showMessage(it) }, record = desk::record,
    ) { workId, nextId ->
        writing.loadLedger(workId)
        writingAi.loadAssist(workId)
        if (nextId != null) desk.open(workId, nextId)
    }

    /** 开书向导（写作模式 v2）：“AI 收到了什么”记在 [desk] 的记录里。 */
    val newBook = WritingOpenBook(
        writing, WritingTaskRunner(workStore, assistant, container.clock::now), assistant, viewModelScope,
        message = { showMessage(it) }, record = desk::record,
    )

    /** 章纲页（写作模式 v2）：改要点走 [desk]（和写作台同一份），“AI 收到了什么”也记在那里。 */
    val outlinePage = WritingOutlinePage(
        writing, WritingTaskRunner(workStore, assistant, container.clock::now), assistant, desk, viewModelScope,
    ) { showMessage(it) }

    val editorTips = EditorTips(app.getSharedPreferences("writing_editor", android.content.Context.MODE_PRIVATE))

    /** 导出作品、设定包的导入导出、把作品做成书来审稿。 */
    val writingFiles = WritingFiles(
        app, viewModelScope, dispatchers.io, library, registry, writes, writing, shelf, reading, voices, jumps,
        contentChanged = ::bookContentChanged, ::showMessage,
    )

    /** 审稿：读稿、听稿时记待改，当场改一句，之后一处一处过。 */
    val review = ReviewModel(
        viewModelScope, container.appScope, dispatchers.io, container.clock::now, workStore, library, writing, reading, voices, words, writingFiles,
        WritingTaskRunner(workStore, assistant, container.clock::now), assistant, navigator.stack, record = desk::record,
    ) { showMessage(it) }

    /** 从备份恢复时，各块重读自己的那份，打开着的书重新加载。 */
    private val restoreSteps = object : RestoreSteps {
        override fun starting() {
            reading.cancelLoad()
            // 先停下，免得换书架的工夫把旧结果写进恢复来的书里。
            resetBookAi()
        }

        override suspend fun restored() {
            vocabulary.reload()
            stats.reload()
            dictionaries.reload()
            settings.reload()
            shelf.reloadPrefs()
            // 设置里可能换了阅读目标或提醒开关：按恢复后的设置重新排闹钟。
            GoalReminder.schedule(getApplication())
        }

        override suspend fun finish() {
            // 恢复可能换掉了正在听、正在看的书：停下听书，打开着的书在书架重新读好后重新加载。
            ReadAloud.stop()
            val open = reading.close()
            resetBookAi()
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

    /** 备份、恢复。 */
    val backups = BackupModel(app, viewModelScope, dispatchers.io, registry, AutoBackup(app), ::backupService, restoreSteps, ::showMessage)

    // 放在所有字段后面：书架读得快时不等构造完就往下走，这时每一块都得已经建好。
    init {
        viewModelScope.launch {
            shelf.start()
            backups.maybeAuto()
            GoalReminder.schedule(getApplication())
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
        // 打开了有新章节的书：书架上的记号去掉。
        viewModelScope.launch { combine(navigator.stack, shelf.books) { pages, _ -> (pages.last() as? Screen.Reader)?.bookId }.collect { id -> id?.let(shelf::seen) } }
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
        // 边看边取的书听到哪章，也取到哪章：听书时不一定开着阅读页。
        viewModelScope.launch {
            ReadAloud.state.map { s -> s?.let { it.bookId to it.chapterIndex } }.distinctUntilChanged().collect { at -> at?.let { (id, chapter) -> online.at(id, chapter) } }
        }
        if (restored.pages.isNotEmpty()) viewModelScope.launch {
            shelf.loaded.first { it }
            dropDeadPages()
            // 阅读页打开时书架还没读出来，那一次没找到书：现在再来一次。
            (navigator.top.screen as? Screen.Reader)?.let { reading.ensureLoaded(it.bookId) }
        }
    }

    override fun onCleared() {
        getApplication<Application>().unregisterComponentCallbacks(trimMemory)
        voices.release()
        talk.release()
        super.onCleared()
    }

    // ---------- 跨几块的事 ----------

    /**
     * 这本书的正文变了（刷新、改分章规则、从备份恢复）：正在听这本书就停下（按旧章节读、存进度会错位），
     * 按章号缓存的速读、翻译、伴读、讲书状态清掉重读，正打开着就重新加载（不然阅读页一直转圈）。
     */
    private fun bookContentChanged(id: String) {
        updates.forget(id)
        if (ReadAloud.state.value?.bookId == id) ReadAloud.stop()
        study.contentChanged(id)
        translation.contentChanged(id)
        talk.contentChanged(id)
        reading.contentChanged(id)
        // 放在旧正文拿掉以后：重搜不会又搜到它。
        searches.contentChanged(id)
    }

    /** 换了书、移除了书、从备份恢复：上一本的速读、伴读、人物表、笔记、翻译、讲书都停下，状态清掉重读。 */
    private fun resetBookAi() {
        study.reset()
        translation.reset()
        talk.reset()
    }

    /** 备份的各个部件：要多备份一样，在这里登记一个（见 [BackupPart]）。 */
    private fun backupService() =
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
                is Screen.CatalogLogin -> s.catalogId !in sources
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
                is Screen.Review -> writing.work(s.workId) == null || s.chapterId?.let { gone(s.workId, it) } == true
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

    /**
     * 上次闪退问过作者了（复制了或“不用了”）：以后不再弹。在这里（不在对话框里）记：对话框一点就关，
     * 它的协程跟着取消，排在 IO 上还没开始的这次写盘会被一起丢掉，下次打开又问一遍。
     */
    fun markCrashSeen() {
        viewModelScope.launch(dispatchers.io) { CrashLog.markSeen() }
    }

    /** 在页面底部提示一句（排进根部唯一的提示条队列 [messages]）；给空不提示。 */
    fun showMessage(text: String?) {
        if (text != null) messages.post(text)
    }

    // ---------- 导航 ----------

    fun selectTab(tab: HomeTab) {
        _homeTab.value = tab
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

    /** 从书架进搜索，直接搜 [query]。 */
    /** 别处点了书源的“一键导入”：打开导入页，链接填好，等读者点取。 */
    fun offerSource(link: String) {
        catalogs.importing.offer(link)
        if (navigator.top.screen != Screen.SourceImport) open(Screen.SourceImport)
    }

    fun openShelfSearch(query: String) {
        open(Screen.Search(query = query))
    }

    fun back(): Boolean {
        val leavingBook = navigator.top.screen is Screen.Reader
        return navigator.back().also { if (it && leavingBook) reading.clearReturnPoint() }
    }

    /** 等后台做完了再返回上一页，[page] 同 [openFrom]。 */
    fun backFrom(page: Long?, otherwise: String? = null): Boolean = from(page, otherwise) { back() }
}
