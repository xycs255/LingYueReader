package com.xycs.lingyuereader.data

/** 各种格式解析后统一成“章 → 块”，阅读页只认这一种结构。 */
sealed interface Block {
    /** [prose] 为真时首行缩进两格，用于小说正文；笔记、文档类段落不缩进。 */
    data class Para(val text: String, val prose: Boolean = true) : Block
    data class Heading(val level: Int, val text: String) : Block
    data class Quote(val text: String) : Block
    data class ListItem(val marker: String, val text: String, val indent: Int = 0) : Block
    data class Table(val rows: List<List<String>>) : Block
    data object Rule : Block
    data object SceneBreak : Block

    /** 插图。[src] 解析时是书内路径，导入后改为书籍目录里解出的图片文件名。 */
    data class Image(val src: String, val alt: String = "") : Block

    val plainText: String
        get() = when (this) {
            // 不含对照显示的 AI 译文：统计字数、搜索、发给 AI 的原文都只按原文。
            is Para -> InlineText.stripNotes(InlineText.stripTranslation(text))
            is Heading -> InlineText.stripNotes(InlineText.stripTranslation(text))
            is Quote -> InlineText.stripNotes(InlineText.stripTranslation(text))
            is ListItem -> InlineText.stripNotes(InlineText.stripTranslation(text))
            is Table -> rows.joinToString("\n") { it.joinToString("  ") }
            is Image -> ""
            Rule, SceneBreak -> ""
        }
}

/**
 * 一章。正文块可以直接给出，也可以按需从缓存读取（[loader]）：大部头只在读到某章时才加载那一章，
 * 读过的章节用软引用保留，内存紧张时可被回收，再用到时重新读取。
 */
class Chapter private constructor(
    val title: String,
    /** 标题里的“第X章”序号，合并多份分卷文稿时用来排序去重；认不出时为空。 */
    val number: Int?,
    /** 同号章节的先后：无=0，上=1，中=2，下=3。 */
    val part: Int,
    private val strong: List<Block>?,
    private val loader: (() -> List<Block>)?,
    private val knownCharCount: Int?,
    /** 边看边取的书：正文取来了没有；别的书为空。 */
    private val arrived: (() -> Boolean)?,
) {
    constructor(title: String, blocks: List<Block>, number: Int? = null, part: Int = 0) :
        this(title, number, part, blocks, null, null, null)

    constructor(title: String, number: Int?, part: Int, charCount: Int, arrived: (() -> Boolean)? = null, loader: () -> List<Block>) :
        this(title, number, part, null, loader, charCount, arrived)

    @Volatile
    private var here = arrived == null

    /** 正文还没从网上取来：这时 [blocks] 只有一句说明，取来以后再读就是正文。 */
    val pending: Boolean get() = !here && !arrived!!().also { if (it) here = true }

    /** 正文没来时有人读过（多半正显示着那句说明）：取来以后要换上。 */
    @Volatile
    internal var readTooEarly = false
        private set

    @Volatile
    private var soft: java.lang.ref.SoftReference<List<Block>>? = null

    val blocks: List<Block>
        get() {
            strong?.let { return it }
            soft?.get()?.let { return it }
            // 说明不留在内存里：下次再读，正文也许就来了。
            if (pending) return loader!!.invoke().also { readTooEarly = true }
            synchronized(this) {
                soft?.get()?.let { return it }
                val loaded = loader!!.invoke()
                soft = java.lang.ref.SoftReference(loaded)
                return loaded
            }
        }

    /** 是否已在内存中（测试用）。 */
    internal val isLoaded: Boolean get() = strong != null || soft?.get() != null

    val charCount: Int by lazy { knownCharCount ?: blocks.sumOf { it.plainText.length } }

    fun withBlocks(blocks: List<Block>): Chapter = Chapter(title, blocks, number, part)

    /** 换个标题、对正文做一次变换（如繁简转换），仍然按需加载；字数不变。 */
    fun mapped(newTitle: String, transform: (List<Block>) -> List<Block>): Chapter {
        val known = knownCharCount ?: return Chapter(newTitle, transform(blocks), number, part)
        return Chapter(newTitle, number, part, known, arrived) { transform(blocks) }
    }
}

data class BookContent(
    val title: String?,
    val author: String?,
    val chapters: List<Chapter>,
    val description: String? = null,
    /** 封面图：解析时是书内路径，导入后改为书籍目录里的文件名。 */
    val cover: String? = null,
    /** EPUB 注释：键（“文件路径#锚点”）→ 注释文字。正文里的角标用 [InlineText.footnote] 标记。 */
    val notes: Map<String, String> = emptyMap(),
) {
    val charCount: Int get() = chapters.sumOf { it.charCount }

    /** 哪一次读出来的：重新读的、整理过的（[copy]）是另一份，段号可能都变了；审稿只换掉一章的（[withChapter]）还是同一份。 */
    var edition: Any = Any()
        private set

    /** 只换掉第 [index] 章，别的章原样；还算同一份（[edition]），读到的地方仍然算数。 */
    fun withChapter(index: Int, chapter: Chapter): BookContent =
        copy(chapters = chapters.toMutableList().also { it[index] = chapter }).also { it.edition = edition }
}

enum class BookFormat(val label: String) {
    TXT("TXT"), EPUB("EPUB"), MARKDOWN("MD"), MOBI("MOBI"), AZW3("AZW3"), FB2("FB2"), PDF("PDF"), CBZ("CBZ"), MIXED("合集");

    /** 只有图片、没有文字的书（漫画、PDF）：不能选字、查词、听书。 */
    val imageOnly: Boolean get() = this == PDF || this == CBZ
}

data class SourceRef(
    /** 原文件名，用来识别格式和排序。 */
    val name: String,
    /** 来源地址（如云盘文件），“刷新”时从这里重读。 */
    val uri: String?,
    /** 应用私有目录里的副本文件名。 */
    val file: String,
)

data class ReadingProgress(
    val chapterIndex: Int,
    /** 记下章名：文稿刷新后章序可能变了，按章名找回原处。 */
    val chapterTitle: String,
    /** 阅读列表的项序号：0 是章名，正文第 n 块是 n + 1。 */
    val itemIndex: Int,
    /** 滚动模式下该项已滚出屏幕的像素。 */
    val itemOffset: Int,
    /** 翻页模式下当前页从该块的第几个字开始。 */
    val charOffset: Int = 0,
    /** 排版无关的原文锚点；旧版进度没有此字段时仍可按原位置回退。 */
    val anchor: TextAnchor = TextAnchor(),
)

/** [text] 是当前位置附近的原文，[offset] 是当前位置在这段原文中的下标。 */
data class TextAnchor(val text: String = "", val offset: Int = 0)

data class BookEntry(
    val id: String,
    val title: String,
    val author: String?,
    val format: BookFormat,
    val sources: List<SourceRef>,
    val addedAt: Long,
    val openedAt: Long,
    val chapterCount: Int,
    val charCount: Int,
    val progress: ReadingProgress?,
    val description: String? = null,
    /** 封面图在书籍目录里的文件名。 */
    val cover: String? = null,
    /** 累计阅读时长。 */
    val readMillis: Long = 0,
    /** 所在的书架分组（可多个）。 */
    val groups: List<String> = emptyList(),
    /** 检查出来、读者还没打开看过的新章节有几章（见 [com.xycs.lingyuereader.UpdatesModel]）。 */
    val fresh: Int = 0,
    /** 网页书源的书：检查新章节时带不带上它。 */
    val follow: Boolean = true,
)

data class SearchHit(
    val chapterIndex: Int,
    val blockIndex: Int,
    /** 命中在阅读正文中的 UTF-16 字符位置；表格等不可按字定位的块退回块首。 */
    val charOffset: Int,
    val chapterTitle: String,
    val before: String,
    val match: String,
    val after: String,
)
