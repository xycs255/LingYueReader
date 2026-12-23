package com.xycs.lingyuereader

import com.xycs.lingyuereader.ai.AiAssistant
import com.xycs.lingyuereader.ai.AiPrompts
import com.xycs.lingyuereader.ai.NoteRange
import com.xycs.lingyuereader.data.BookContent
import com.xycs.lingyuereader.data.MarkColor
import com.xycs.lingyuereader.data.ReviewMarks
import com.xycs.lingyuereader.data.Vocabulary
import com.xycs.lingyuereader.data.displayText
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.DictKey
import com.xycs.lingyuereader.dict.FollowSource
import com.xycs.lingyuereader.dict.LookupResult
import com.xycs.lingyuereader.dict.OnlineDictException
import com.xycs.lingyuereader.dict.OnlineDicts
import com.xycs.lingyuereader.dict.OnlineEntry
import com.xycs.lingyuereader.dict.ZdicPage
import com.xycs.lingyuereader.dict.WordFinder
import com.xycs.lingyuereader.dict.brief
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 阅读页里正在查的词：在哪一块的哪一段（[range] 为空表示从相关词语、链接跳来的，不在正文里）。 */
data class Lookup(
    val chapterIndex: Int,
    val block: Int,
    val range: IntRange?,
    val word: String,
    val result: LookupResult? = null,
    /** 词在书里的原句（从正文选的才有），收进生词本时用。 */
    val context: String = "",
    /** 词典里没有、多半是多选或少选了字时，原句里挨着的词（和它在这一段里的位置）。 */
    val nearby: List<Pair<String, IntRange>> = emptyList(),
)

/** 手机里的词典没有，接着问到哪了。问 AI 的回答在 [AiAssistant.gloss] 里，这里只记问的是它。 */
data class Follow(
    val word: String,
    val source: FollowSource,
    val loading: Boolean = false,
    val entry: OnlineEntry? = null,
    val error: String? = null,
    /** 能问的都问过了，都没有。 */
    val none: Boolean = false,
)

/** 正文里的一个字：第几块里的第几个字（不含段首缩进）。 */
data class TextPos(val block: Int, val char: Int) : Comparable<TextPos> {
    override fun compareTo(other: TextPos): Int = compareValuesBy(this, other, { it.block }, { it.char })
}

/**
 * 正文里划选的文字，可以跨段落：从 [start] 到 [end]（含）。[anchorStart]..[anchorEnd] 是长按选出的词，
 * 拖动时选区总包含它；[dragging] 为真表示手指还没松开。
 */
data class TextSelection(
    val chapterIndex: Int,
    val start: TextPos,
    val end: TextPos,
    val anchorStart: TextPos,
    val anchorEnd: TextPos,
    val dragging: Boolean,
    /** 长按处是不是一个能查的词（标点、空白不是）。 */
    val anchorIsWord: Boolean,
) {
    val singleBlock: Boolean get() = start.block == end.block
}

/**
 * 划选按词伸缩的规则，参照 Android 系统 TextView（AOSP Editor）和 Compose 的 CharacterWithWordAccelerate：
 * - 长按后不松手拖动，按整词伸缩；
 * - 拖把手时，往外拉、且原来停在词的边界上，就对齐到新词的边界；往回收按单字走，方便微调；换了一行时对齐到词。
 * [wordOf] 给出某个字所在的词（这一块里的范围），还没切好词时为空，按单字处理。
 */
internal object SelectionSnap {
    fun drag(sel: TextSelection, p: TextPos, wordOf: (TextPos) -> IntRange?): TextSelection {
        val w = wordOf(p)
        val lo = if (w != null) TextPos(p.block, w.first) else p
        val hi = if (w != null) TextPos(p.block, w.last) else p
        return sel.copy(start = minOf(sel.anchorStart, lo), end = maxOf(sel.anchorEnd, hi))
    }

    /** 终点把手拖到 [p]（选区的最后一个字）后，终点落在哪。 */
    fun end(sel: TextSelection, p: TextPos, lineChanged: Boolean, wordOf: (TextPos) -> IntRange?): TextPos {
        val w = wordOf(p) ?: return p
        val atBoundary = wordOf(sel.end)?.let { sel.end.char == it.last } ?: true
        return if (lineChanged || (p > sel.end && atBoundary)) TextPos(p.block, w.last) else p
    }

    /** 起点把手拖到 [p]（选区的第一个字）后，起点落在哪。 */
    fun start(sel: TextSelection, p: TextPos, lineChanged: Boolean, wordOf: (TextPos) -> IntRange?): TextPos {
        val w = wordOf(p) ?: return p
        val atBoundary = wordOf(sel.start)?.let { sel.start.char == it.first } ?: true
        return if (lineChanged || (p < sel.start && atBoundary)) TextPos(p.block, w.first) else p
    }
}

/** 在打开着的书（[book]）的正文里选字、查词，把选中的收进生词本、划线、拿去问 AI。 */
class WordsModel(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val dictionaries: Dictionaries,
    private val vocabulary: VocabularyModel,
    private val marks: MarksModel,
    private val assistant: AiAssistant,
    private val book: StateFlow<OpenBook?>,
    private val message: (String?) -> Unit,
    private val online: OnlineDicts = OnlineDicts(),
    /** 读者填的在线词典密钥。 */
    private val keys: () -> Map<FollowSource, DictKey> = { emptyMap() },
) {
    /** 汉典的整页从这里取；小卡片问过的不用再取一次。 */
    val zdic: OnlineDicts get() = online

    private val _follow = MutableStateFlow<Follow?>(null)
    val follow: StateFlow<Follow?> = _follow.asStateFlow()
    private var followJob: Job? = null

    /** 是不是这本书的人物：是的话面板上有人物卡，不用再去问；由 [AppViewModel] 接上。 */
    var isPerson: (String) -> Boolean = { false }

    private val _lookup = MutableStateFlow<Lookup?>(null)
    val lookup: StateFlow<Lookup?> = _lookup.asStateFlow()

    private val _lookupFull = MutableStateFlow(false)

    /** 查词面板展开成完整释义了没有。记在这里：去看汉典的整页再回来，还是原来的样子。 */
    val lookupFull: StateFlow<Boolean> = _lookupFull.asStateFlow()

    fun expandLookup() {
        _lookupFull.value = true
    }
    private val _selection = MutableStateFlow<TextSelection?>(null)
    val selection: StateFlow<TextSelection?> = _selection.asStateFlow()
    private var pressJob: Job? = null

    /** 审稿时长按不拖就划住整句（不是查那个词）；由 [ReviewModel] 接上。 */
    var wholeSentence: () -> Boolean = { false }

    /** 各段切好的词（书、章、块 → 词的范围），划选按词伸缩时用；在后台切，没切好时按单字。 */
    private val segmented = HashMap<Triple<String, Int, Int>, List<IntRange>>()
    private val segmenting = HashSet<Triple<String, Int, Int>>()

    private fun wordsOf(chapterIndex: Int, block: Int): List<IntRange>? {
        val id = book.value?.entry?.id ?: return null
        val key = Triple(id, chapterIndex, block)
        segmented[key]?.let { return it }
        val text = blockText(chapterIndex, block)?.takeIf { it.isNotEmpty() } ?: return null
        if (segmenting.add(key)) {
            scope.launch {
                val words = withContext(io) { runCatching { WordFinder.words(text, dictionaries::isWord) }.getOrNull() }
                segmenting.remove(key)
                if (words != null) {
                    if (segmented.size > 300) segmented.clear()
                    segmented[key] = words
                }
            }
        }
        return null
    }

    /** 某个字所在的词；还没切好时为空。 */
    private fun wordAt(chapterIndex: Int, p: TextPos): IntRange? {
        val words = wordsOf(chapterIndex, p.block) ?: return null
        var lo = 0
        var hi = words.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val w = words[mid]
            when {
                p.char < w.first -> hi = mid - 1
                p.char > w.last -> lo = mid + 1
                else -> return w
            }
        }
        return null
    }

    // ---------- 划选 ----------

    private fun blockText(chapterIndex: Int, block: Int): String? =
        book.value?.content?.chapters?.getOrNull(chapterIndex)?.blocks?.getOrNull(block)?.displayText

    /** 长按正文某个字：先选出它所在的词；松手前接着拖就扩大选区（可以拖到别的段落）。 */
    fun pressText(chapterIndex: Int, block: Int, offset: Int) {
        _lookup.value = null
        // 当前章已在内存里，先同步选中按住的字，免得找词期间的拖动落空。
        val text = blockText(chapterIndex, block)?.takeIf { it.isNotEmpty() } ?: return
        val at = TextPos(block, offset.coerceIn(0, text.lastIndex))
        val pressed = TextSelection(chapterIndex, at, at, at, at, dragging = true, anchorIsWord = false)
        _selection.value = pressed
        // 前后几段也在后台切好词。
        for (b in (block - 2)..(block + 4)) if (b >= 0 && b != block) wordsOf(chapterIndex, b)
        val key = book.value?.entry?.id?.let { Triple(it, chapterIndex, block) }
        pressJob = scope.launch {
            // 顺手把按住的这段整段切好词，接着拖动时按词伸缩。
            val (word, words) = withContext(io) {
                runCatching { WordFinder.wordAt(text, at.char, dictionaries::isWord) }.getOrNull() to
                    runCatching { WordFinder.words(text, dictionaries::isWord) }.getOrNull()
            }
            if (key != null && words != null) segmented[key] = words
            word ?: return@launch
            _selection.update { sel ->
                if (sel == null || sel.anchorStart != pressed.anchorStart || !sel.dragging) return@update sel
                val ws = TextPos(block, word.first)
                val we = TextPos(block, word.last)
                sel.copy(start = minOf(sel.start, ws), end = maxOf(sel.end, we), anchorStart = ws, anchorEnd = we, anchorIsWord = true)
            }
        }
    }

    /** 竖排时长按某个字：直接查它所在的词。 */
    fun lookupAt(chapterIndex: Int, block: Int, char: Int) {
        val text = blockText(chapterIndex, block)?.takeIf { it.isNotEmpty() } ?: return
        val at = char.coerceIn(0, text.lastIndex)
        scope.launch {
            val word = withContext(io) {
                runCatching { WordFinder.wordAt(text, at, dictionaries::isWord) }.getOrNull()
            } ?: return@launch
            lookupRange(chapterIndex, block, word)
        }
    }

    /** 把位置限制在这一块的文字里；空块（插图、分隔线）返回空。 */
    private fun clampPos(chapterIndex: Int, block: Int, char: Int): TextPos? {
        val len = blockText(chapterIndex, block)?.length ?: return null
        if (len == 0) return null
        return TextPos(block, char.coerceIn(0, len - 1))
    }

    /** 长按后拖到某个字：选区从长按的词伸到这个字所在的词。 */
    fun dragText(block: Int, offset: Int) {
        val sel = _selection.value ?: return
        val p = clampPos(sel.chapterIndex, block, offset) ?: return
        _selection.value = SelectionSnap.drag(sel, p) { wordAt(sel.chapterIndex, it) }
    }

    /** 松手：没拖动就直接查长按的词，拖过了就留着选区（显示把手和操作条）。 */
    fun releaseText() {
        val job = pressJob
        scope.launch {
            job?.join()
            val sel = _selection.value ?: return@launch
            if (!sel.dragging) return@launch
            if (sel.start == sel.anchorStart && sel.end == sel.anchorEnd && wholeSentence()) {
                // 按住的词还记在锚点里：操作条“⋯”里的“查词”查的是它。
                val text = blockText(sel.chapterIndex, sel.start.block).orEmpty()
                val sentence = ReviewMarks.sentences(text).firstOrNull { sel.start.char in it } ?: sel.start.char..sel.end.char
                _selection.value = sel.copy(start = TextPos(sel.start.block, sentence.first), end = TextPos(sel.start.block, maxOf(sentence.last, sel.end.char)), dragging = false)
            } else if (sel.start == sel.anchorStart && sel.end == sel.anchorEnd) {
                _selection.value = null
                if (sel.anchorIsWord) lookupRange(sel.chapterIndex, sel.start.block, sel.start.char..sel.end.char)
            } else {
                _selection.value = sel.copy(dragging = false)
            }
        }
    }

    /** 拖动选区的起点或终点把手到某块的光标位置 [cursor]（字与字之间）。 */
    fun moveSelectionHandle(start: Boolean, block: Int, cursor: Int, lineChanged: Boolean = false) {
        val sel = _selection.value ?: return
        val wordOf = { p: TextPos -> wordAt(sel.chapterIndex, p) }
        val next = if (start) {
            val p = clampPos(sel.chapterIndex, block, cursor) ?: return
            sel.copy(start = minOf(SelectionSnap.start(sel, p, lineChanged, wordOf), sel.end))
        } else {
            val p = clampPos(sel.chapterIndex, block, cursor - 1) ?: return
            sel.copy(end = maxOf(SelectionSnap.end(sel, p, lineChanged, wordOf), sel.start))
        }
        _selection.value = next.copy(anchorStart = next.start, anchorEnd = next.end)
    }

    /** 选区在各块里的文字（块号 → 范围），跨段时每段一份。 */
    private fun selectionPieces(sel: TextSelection): List<Pair<Int, IntRange>> = (sel.start.block..sel.end.block).mapNotNull { b ->
        val len = blockText(sel.chapterIndex, b)?.length ?: return@mapNotNull null
        if (len == 0) return@mapNotNull null
        val s = if (b == sel.start.block) sel.start.char else 0
        val e = if (b == sel.end.block) sel.end.char else len - 1
        if (s > e) null else b to (s.coerceIn(0, len - 1)..e.coerceIn(0, len - 1))
    }

    fun selectionText(): String? = _selection.value?.let { sel ->
        selectionPieces(sel).mapNotNull { (b, r) -> blockText(sel.chapterIndex, b)?.substring(r.first, r.last + 1) }.joinToString("\n")
    }

    fun clearSelection() {
        _selection.value = null
    }

    /** 查划选的文字（只在一段之内时）。 */
    fun lookupSelection() {
        val sel = _selection.value ?: return
        if (!sel.singleBlock) return
        _selection.value = null
        lookupRange(sel.chapterIndex, sel.start.block, sel.start.char..sel.end.char)
    }

    /** 审稿的操作条上“查词”：划住整句时查长按的那个词，自己拖过的查划着的。 */
    fun lookupPressed() {
        val sel = _selection.value ?: return
        if (!sel.anchorIsWord || sel.anchorStart.block != sel.anchorEnd.block) return lookupSelection()
        _selection.value = null
        lookupRange(sel.chapterIndex, sel.anchorStart.block, sel.anchorStart.char..sel.anchorEnd.char)
    }

    /** 跨段划线：每段一条划线，批注文字记在最后一段上。 */
    fun annotateSelection(color: MarkColor, note: String) {
        val sel = _selection.value ?: return
        val pieces = selectionPieces(sel)
        pieces.forEachIndexed { i, (b, r) ->
            marks.addNote(sel.chapterIndex, b, r.first, r.last + 1, if (i == pieces.lastIndex) note else "", color)
        }
        _selection.value = null
        message("已划线 ${pieces.size} 段")
    }

    private fun lookupRange(chapterIndex: Int, block: Int, range: IntRange) {
        val text = blockText(chapterIndex, block) ?: return
        if (range.last >= text.length) return
        showLookup(
            Lookup(chapterIndex, block, range, text.substring(range.first, range.last + 1).trim(), context = Vocabulary.contextOf(text, range)),
        )
    }

    /** 手动调整选词范围：左右各伸缩一个字。 */
    fun adjustSelection(startDelta: Int, endDelta: Int) {
        val current = _lookup.value ?: return
        val range = current.range ?: return
        val book = book.value ?: return
        val text = book.content.chapters.getOrNull(current.chapterIndex)?.blocks?.getOrNull(current.block)?.displayText ?: return
        val start = (range.first + startDelta).coerceIn(0, text.lastIndex)
        val end = (range.last + endDelta).coerceIn(start, text.lastIndex)
        if (start == range.first && end == range.last) return
        showLookup(current.copy(range = start..end, word = text.substring(start, end + 1), result = null, nearby = emptyList()))
    }

    /** 查词卡片上“可能多选或少选了字”下面的词：改查它。 */
    fun lookupNearby(range: IntRange) {
        val l = _lookup.value ?: return
        lookupRange(l.chapterIndex, l.block, range)
    }

    /** 划选后问 AI：把选中的文字和所在段落带进面板，选区收起。 */
    fun askAi() {
        val sel = _selection.value ?: return
        val text = selectionText()?.takeIf { it.isNotBlank() } ?: return
        val book = book.value?.forAi() ?: return
        val chapter = book.content.chapters.getOrNull(sel.chapterIndex)
        // 上下文：选区所在的段落；太长时取选区前后各一截。
        val paragraphs = (sel.start.block..sel.end.block).mapNotNull { blockText(sel.chapterIndex, it) }.joinToString("\n")
        val context = if (paragraphs.length <= AiPrompts.CONTEXT_CHARS) {
            paragraphs
        } else {
            val half = AiPrompts.CONTEXT_CHARS / 2
            val at = sel.start.char.coerceIn(0, paragraphs.length)
            val from = (at - half).coerceAtLeast(0)
            paragraphs.substring(from, (from + AiPrompts.CONTEXT_CHARS).coerceAtMost(paragraphs.length))
        }
        val pieces = selectionPieces(sel).map { (b, r) -> NoteRange(b, r.first, r.last + 1) }
        _selection.value = null
        assistant.startSelection(book, text, context, chapter?.title.orEmpty(), sel.chapterIndex, pieces)
    }

    // ---------- 查词 ----------

    /** 查另一个词（相关词语、词典里的链接）：不再对应正文里的选区。 */
    fun lookupWord(word: String) {
        val current = _lookup.value ?: return
        if (word.isBlank()) return
        showLookup(current.copy(word = word, range = null, result = null, nearby = emptyList()))
    }

    private fun showLookup(l: Lookup) {
        assistant.clearGloss(keep = l.word)
        if (_follow.value?.word != l.word) stopFollow()
        // 微调选区时词会变，展开了就一直展开；重新打开、换一段再查才回到小卡片。
        val before = _lookup.value
        if (before == null || before.chapterIndex != l.chapterIndex || before.block != l.block) _lookupFull.value = false
        _lookup.value = l
        search(l)
    }

    /** 刚装好一本词典：正开着的词再查一遍。 */
    fun refresh() {
        search(_lookup.value ?: return)
    }

    private fun search(l: Lookup) {
        scope.launch {
            val (result, nearby) = withContext(io) {
                val r = runCatching { dictionaries.lookup(l.word) }.getOrNull() ?: LookupResult.empty(l.word)
                r to if (r.missing) nearby(l) else emptyList()
            }
            val brief = result.brief()
            val auto = (brief == null || brief.english) && nearby.isEmpty() && withContext(io) { runCatching { dictionaries.settings().follow.auto }.getOrDefault(false) }
            // 查的工夫换了词、微调了选区：这份结果不要了。
            val now = _lookup.value
            if (now?.word != l.word || now.range != l.range) return@launch
            _lookup.value = now.copy(result = result, nearby = nearby)
            if (auto && _follow.value == null && !isPerson(l.word)) {
                // 只有英文释义的，去汉典找中文的；它没有就看英文，不再问别家。
                if (brief == null) followUp() else ask(FollowSource.ZDIC)
            }
        }
    }

    /** 词典里没有的词：原句里和选区挨着、词典里有的词，多半是想查其中一个。 */
    private fun nearby(l: Lookup): List<Pair<String, IntRange>> {
        val range = l.range ?: return emptyList()
        val text = blockText(l.chapterIndex, l.block) ?: return emptyList()
        return runCatching { WordFinder.words(text, dictionaries::isWord) }.getOrDefault(emptyList())
            .filter { it.last > it.first && it.first <= range.last && it.last >= range.first && WordFinder.isHan(text[it.first]) }
            .map { text.substring(it.first, it.last + 1) to it }
            .filter { it.first != l.word }.distinctBy { it.first }.take(4)
    }

    // ---------- 手机里的词典没有，接着问 ----------

    /** 一家一家问下去，前一家没有、没问成才问下一家。AI 答了就停。 */
    fun followUp() {
        val word = _lookup.value?.word ?: return
        followJob?.cancel()
        followJob = scope.launch {
            val off = withContext(io) { runCatching { dictionaries.settings().follow.off }.getOrDefault(emptySet()) }
            val sources = FollowSource.usable(word, off, assistant.config.value.ready, keys())
            var trouble: Follow? = null
            for (s in sources) {
                if (s == FollowSource.AI) {
                    _follow.value = Follow(word, s)
                    askGloss()
                    if (s == sources.last()) return@launch
                    val g = assistant.gloss.first { it?.word != word || !it.turn.loading }
                    val error = g?.takeIf { it.word == word && it.turn.answer.isBlank() }?.turn?.error ?: return@launch
                    trouble = Follow(word, s, error = error)
                    assistant.clearGloss()
                    continue
                }
                val answer = question(word, s)
                if (answer.entry != null) {
                    _follow.value = answer
                    return@launch
                }
                if (answer.error != null) trouble = answer
            }
            _follow.value = trouble ?: sources.lastOrNull()?.let { Follow(word, it, none = true) }
        }
    }

    /** 只问 [source] 这一家：手机里查到了、还想看看它怎么说。关了它、不是它收的词就不问。 */
    fun ask(source: FollowSource) {
        val word = _lookup.value?.word ?: return
        followJob?.cancel()
        followJob = scope.launch {
            val off = withContext(io) { runCatching { dictionaries.settings().follow.off }.getOrDefault(emptySet()) }
            if (source !in FollowSource.usable(word, off, assistant.config.value.ready, keys())) return@launch
            val answer = question(word, source)
            _follow.value = if (answer.entry == null && answer.error == null) answer.copy(none = true) else answer
        }
    }

    private suspend fun question(word: String, source: FollowSource): Follow {
        _follow.value = Follow(word, source, loading = true)
        return try {
            Follow(word, source, entry = online.ask(source, word, keys()[source] ?: DictKey()))
        } catch (e: OnlineDictException) {
            Follow(word, source, error = e.message)
        }
    }

    private fun stopFollow() {
        followJob?.cancel()
        _follow.value = null
    }

    /** 把查词面板里的词收进生词本。 */
    fun addToVocabulary() {
        val l = _lookup.value ?: return
        val brief = l.result?.brief()
        if (brief != null && !brief.onlyThere && !brief.english) {
            vocabulary.add(l, book.value?.entry)
            return
        }
        // 有英文释义的，只有词典问来的中文才替它；AI 的回答长，不替。
        val ai = brief?.english != true
        val asked = asked(l.word, ai)
        val kept = vocabulary.add(l, book.value?.entry, asked)
        // 还在问的：先收下，答了再补；换了词、关了面板就算了。
        if (asked == null && asking(l.word, ai)) scope.launch {
            combine(_lookup, _follow, assistant.gloss) { now, _, _ -> now?.word }.first { it != l.word || asked(l.word, ai) != null || !asking(l.word, ai) }
            asked(l.word, ai)?.let { vocabulary.fill(kept, it) }
        }
    }

    /** 在汉典的整页上收进生词本：释义用它的；正查着这个词的带上原句。 */
    fun addZdic(page: ZdicPage) {
        val here = _lookup.value?.takeIf { it.word == page.word }
        val l = here ?: Lookup(0, 0, null, page.word)
        // 汉典没写释义的（只有康熙、音韵这些），用手机里查到的；都没有也能收，以后再补。
        vocabulary.add(if (page.entry != null) l.copy(result = null) else l, here?.let { book.value?.entry }, page.entry?.asked())
    }

    private fun OnlineEntry.asked() = AskedGloss(brief().joinToString("；") { it.text.trimEnd('。') }, reading, source.label)

    /** 接着问来的、AI 答完的释义；[ai] 为假时不要 AI 的。 */
    private fun asked(word: String, ai: Boolean): AskedGloss? {
        _follow.value?.takeIf { it.word == word }?.entry?.let { e -> return e.asked() }
        val turn = assistant.gloss.value?.takeIf { ai && it.word == word }?.turn?.takeIf { !it.loading && it.error == null } ?: return null
        return turn.answer.trim().takeIf { it.isNotEmpty() }?.let { AskedGloss(it, "", "AI") }
    }

    private fun asking(word: String, ai: Boolean): Boolean =
        _follow.value?.word == word && followJob?.isActive == true || ai && assistant.gloss.value?.let { it.word == word && it.turn.loading } == true

    /** 查词面板里的“AI 释义”。 */
    fun askGloss() {
        val l = _lookup.value ?: return
        assistant.gloss(book.value?.forAi(), l.word, l.context)
    }

    /** 选区、正在查的词按章号、段号记：换了书或原文变了就放掉，不能落到新的同一段上。 */
    fun letGo() {
        pressJob?.cancel()
        clearSelection()
        closeLookup()
    }

    /**
     * 正文只是换了个样子显示（切繁简、译文增删，见 [ReadingModel.refreshView]）：原文字位不变，选区、正在查的词留着，
     * 正写着的批注、正看着的释义不丢。落在译文里的，译文没变也留着；变了就收回到这一段原文的末尾，整个都在译文里的放掉。
     */
    fun textRedrawn(before: OpenBook, now: OpenBook) {
        fun text(content: BookContent, chapter: Int, block: Int) =
            content.chapters.getOrNull(chapter)?.blocks?.getOrNull(block)?.displayText.orEmpty()

        fun settled(chapter: Int, p: TextPos): TextPos {
            val length = text(before.sourceContent, chapter, p.block).length
            if (p.char < length) return p
            val sameTranslation = text(before.content, chapter, p.block).drop(length) == text(now.content, chapter, p.block).drop(length)
            return if (sameTranslation) p else TextPos(p.block, (length - 1).coerceAtLeast(0))
        }
        _selection.update { sel ->
            sel ?: return@update null
            fun at(p: TextPos) = settled(sel.chapterIndex, p)
            if (sel.singleBlock && at(sel.start) != sel.start) return@update null
            // 正拖着的：手指底下的字重新排过，跟踪断了，算松了手，选到哪留到哪。
            sel.copy(start = at(sel.start), end = at(sel.end), anchorStart = at(sel.anchorStart), anchorEnd = at(sel.anchorEnd), dragging = false)
        }
        _lookup.update { l ->
            val last = l?.range?.last ?: return@update l
            if (settled(l.chapterIndex, TextPos(l.block, last)).char == last) l else l.copy(range = null)
        }
    }

    fun closeLookup() {
        stopFollow()
        assistant.clearGloss()
        _lookup.value = null
    }
}
