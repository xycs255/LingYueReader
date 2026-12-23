package com.xycs.lingyuereader

/** 首页底部导航的五个标签。 */
enum class HomeTab(val label: String) { Shelf("书架"), Write("写作"), Vocabulary("生词本"), Stats("统计"), Me("我的") }

private val pageSeq = java.util.concurrent.atomic.AtomicLong()

sealed interface Screen {
    /** 首页：书架、生词本、统计、我的，由底部导航切换。 */
    data object Shelf : Screen
    /** [chapterIndex] 为空时从上次读到的位置开始。 */
    data class Reader(
        val bookId: String,
        val chapterIndex: Int? = null,
        val blockIndex: Int? = null,
        /** 翻页模式下从上一章翻回来时，停在该章最后一页。 */
        val fromEnd: Boolean = false,
        /** 回到跳转前的位置时用：滚动模式的像素偏移、翻页模式的块内字。 */
        val offset: Int = 0,
        val char: Int = 0,
        /** 跳到的那一段亮一下，告诉读者落在哪（书签、批注、搜索结果、回到刚才）。 */
        val highlight: Boolean = false,
        /** 每次跳转都不同：再跳一次同样的目标（比如在目录里点本章，回到章首）也算新的一页，会真的跳过去。 */
        val seq: Long = pageSeq.incrementAndGet(),
    ) : Screen
    /**
     * 搜索正文：从阅读页进来带着正在读的书（[bookId]），能在“本书 / 书架”间切换；从书架进来为空，只搜书架。
     * [query] 是一进来就搜的词（书架上点“在正文里搜索”、进程被杀掉后回到这一页），[wide] 为真时先看“书架”那一边。
     */
    data class Search(
        val bookId: String? = null,
        val query: String = "",
        val wide: Boolean = false,
        /** 每次进来都是新的一页：从结果打开别的书、在那本书里又进搜索，两页各有各的词和结果。 */
        val seq: Long = pageSeq.incrementAndGet(),
    ) : Screen
    data class Detail(val bookId: String) : Screen
    data object Dictionaries : Screen
    /** 一家在线词典的密钥（[source] 是 [com.xycs.lingyuereader.dict.FollowSource.id]）。 */
    data class DictSource(val source: String) : Screen
    /** 汉典的一个词条；[word] 为空时是查词的入口，[part] 是词条下面的子页（韵书、方言、全部组词）。 */
    data class Zdic(val word: String, val part: String = "") : Screen
    /** AI 服务（全局）：服务商、模型、密钥。这部书怎么写在 [WorkAi]。 */
    data object Ai : Screen
    /** 听书声音：用哪种声音（系统、离线、AI）、语速、各自的声音，离线模型、AI 朗读服务商都在这一页设。 */
    data object ReadAloudVoice : Screen
    /** 书源：导入的网页书源，OPDS 书目、WebDAV 文件夹。 */
    data object Catalogs : Screen
    /** 添加 OPDS、WebDAV（[catalogId] 为空），或编辑一个书源。 */
    data class CatalogEdit(val catalogId: String?) : Screen
    /** 首页的搜索：书架上的书，和自己导入的网页书源里的。 */
    data object SourceSearch : Screen
    /** 书城：网页书源自己列出的分类和书。 */
    data object Bookstore : Screen
    /** 导入网页书源。 */
    data object SourceImport : Screen
    /** 网页书源体检。 */
    data object SourceCheck : Screen
    /** 在网站自己的网页上登录（网页书源）。 */
    data class CatalogLogin(val catalogId: String) : Screen
    /** 浏览一个书源的某一页（[url] 为空时是书源的首页）。 */
    data class CatalogBrowse(val catalogId: String, val url: String = "", val title: String = "") : Screen
    /** 主题设置（界面的深浅色、配色、玻璃效果等）。 */
    data object Theme : Screen
    data class BookRules(val bookId: String) : Screen
    /** 一部作品：卷章目录、作品信息、导出与预览。 */
    data class Work(val workId: String) : Screen
    /** 写一章。[check] 为真时打开就展开规则检查（从全书检查点进来）。 */
    data class Editor(val workId: String, val chapterId: String, val check: Boolean = false) : Screen
    /** 审稿听完、读完以后，待改的一处一处过：[chapterId] 为空时过整部作品的。 */
    data class Review(val workId: String, val chapterId: String? = null) : Screen
    /** 一章（或设定包里一份文档，[docId] 不为空时）的历史版本。 */
    data class WorkHistory(val workId: String, val chapterId: String, val docId: String? = null) : Screen
    /** 一部作品的“写作 AI”设置：服务商、先思考、温度、每次写多少、资料上限、学我的改法，和写法、AI 记录、AI 用量的入口。 */
    data class WorkAi(val workId: String) : Screen
    /** 一部作品的“写法”：口味、作者样章、黑名单、查 AI 腔、学到的、自动挑的文风范例。 */
    data class WorkCraft(val workId: String) : Screen
    /** 一部作品的设定包：总纲、细纲、人物档案、规范等分类文档。 */
    data class WorkPack(val workId: String) : Screen
    /**
     * 一部作品的故事账本；从编辑器进来时带着 [chapterId]，直接翻到这一章。[promises] 为真时打开“伏笔”标签
     * （原来单独的“伏笔”页并进了这里：该回收了、还没回收、已回收、来源文档）。
     * [tab] 是指定打开哪个标签（LedgerVisualTab 的名字）。都只管头一次打开：之后翻到哪个标签、只看谁由这一页自己存着，返回时照旧。
     */
    data class WorkLedger(
        val workId: String,
        val chapterId: String? = null,
        val promises: Boolean = false,
        val tab: String? = null,
    ) : Screen
    /**
     * 设定包里的一份文档。[draft] 不为空时打开就让 AI 按这句要求起草（新建对话框里勾了“让 AI 起草”）；
     * [condense] 为真时打开就弹“精简”（设定包首页放不下的文档旁边的“精简”）。
     */
    data class PackDoc(val workId: String, val docId: String, val draft: String? = null, val condense: Boolean = false) : Screen
    /** 一部作品的变更登记。 */
    data class WorkChanges(val workId: String) : Screen

    data class WorkRules(val workId: String) : Screen

    data class WorkAiLog(val workId: String) : Screen

    /** AI 用量：今天、本月、按功能、按作品；[workId] 不为空时先只看这部作品。 */
    data class AiUsage(val workId: String?) : Screen

    /** 作品的文风范例：看看挑了哪几段，换一段、不用这段。 */
    data class WorkStyleSamples(val workId: String) : Screen

    /** 一部作品的排版设置：各条规则、引号风格、输入时自动排版。 */
    data class WorkFormatSettings(val workId: String) : Screen

    /** 一部作品的“我的黑名单”：不想再看到的说法，能看、能删、能手动加。 */
    data class WorkBanned(val workId: String) : Screen

    /** 一部作品“从改稿学到的”写法规则：能看、能删、能手动加。 */
    data class WorkLearned(val workId: String) : Screen

    /** 全书排版：先看各章要改几处，再按章排。 */
    data class WorkFormat(val workId: String) : Screen

    /** 开书向导（写作模式 v2）：书名和卖点 → 设定 → 第一卷章纲，一屏一步，状态在 [AppViewModel.newBook]。 */
    data object NewBook : Screen

    /** 闪退记录：最近几次闪退、接住的意外，能看能复制。 */
    data object CrashLog : Screen
}

/**
 * 认作同一页的标准：同一种页面按类型认作同一页，参数变了（阅读页跳章）不重放换页动画、页面里记着的东西也留着。
 * 编辑器的每一章、书源的每个文件夹、汉典的每个词是各自的一页：书源文件夹认作同一页时，上一个文件夹里的搜索词、搜索结果、
 * 滚动位置会带进下一个文件夹。
 */
val Screen.pageKey: Any
    get() = when (this) {
        is Screen.Editor -> this::class to chapterId
        is Screen.CatalogBrowse -> this::class to (catalogId to url)
        is Screen.Zdic -> this::class to (word to part)
        else -> this::class
    }

/** 这一页是哪本书的（书没了这一页就没有意义）；不是某本书的页为空。 */
val Screen.ofBook: String?
    get() = when (this) {
        is Screen.Reader -> bookId
        is Screen.Detail -> bookId
        is Screen.Search -> bookId
        is Screen.BookRules -> bookId
        else -> null
    }

/** 这一页是哪部作品的；不是某部作品的页为空。 */
val Screen.ofWork: String?
    get() = when (this) {
        is Screen.Work -> workId
        is Screen.Editor -> workId
        is Screen.Review -> workId
        is Screen.WorkHistory -> workId
        is Screen.WorkAi -> workId
        is Screen.WorkCraft -> workId
        is Screen.WorkPack -> workId
        is Screen.WorkLedger -> workId
        is Screen.PackDoc -> workId
        is Screen.WorkChanges -> workId
        is Screen.WorkRules -> workId
        is Screen.WorkAiLog -> workId
        is Screen.AiUsage -> workId
        is Screen.WorkStyleSamples -> workId
        is Screen.WorkFormatSettings -> workId
        is Screen.WorkBanned -> workId
        is Screen.WorkLearned -> workId
        is Screen.WorkFormat -> workId
        else -> null
    }
