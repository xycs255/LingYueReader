package com.xycs.lingyuereader.data

import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 书的内容：解析来源副本、解出插图和封面、写缓存（`cache.bin`、`img/`），以后只读缓存。
 * 这些都能从来源副本重建，不进备份。只碰书目录里的这几样，不写书架索引。
 */
internal class BookContentStore(
    private val root: File,
    /** 对所有书生效的净化规则（[GlobalRules]）。 */
    private val globalRules: () -> List<ReplaceRule>,
) {
    /**
     * 读出一本书。优先用缓存（只读目录，章节按需加载）；缓存不在或过期时重新解析并写缓存。
     * 重新解析过就调 [rebuilt]（那时不拿着锁）：书架上记的章数、字数可能要跟着改。
     */
    fun content(entry: BookEntry, rebuilt: () -> Unit = {}): BookContent {
        val dir = File(root, entry.id)
        cached(entry)?.let { return it }
        var built = false
        // 同一本书只许一处重建（全书架搜索和打开书可能同时触发）：两处一起写缓存、清插图目录会把对方的弄坏。
        val content = synchronized(buildLocks.getOrPut(dir.path) { Any() }) {
            cached(entry) ?: build(dir, entry.sources).also { built = true }
        }
        if (built) rebuilt()
        return content
    }

    /** 还有效的缓存；没有或过期时为空，不重新整理。 */
    fun cached(entry: BookEntry): BookContent? {
        val dir = File(root, entry.id)
        return BookCache.read(File(dir, CACHE), fingerprint(dir, entry.sources, globalFor(rulesIn(dir), entry.sources)))
    }

    private val buildLocks = ConcurrentHashMap<String, Any>()

    /**
     * 交换书目录（刷新、改规则、恢复及其回滚）时持有这些书的重建锁：不然 [content] 正在重建的旧内容缓存
     * 会写进刚换上的新目录，而指纹按新目录的文件算，被当成有效缓存。
     * [content] 一次只拿一把、拿着时不等别的锁，交换又都在书架的锁内进行，所以按任意顺序拿多把也不会死锁。
     */
    fun withBuildLocks(ids: List<String>, block: () -> Unit) {
        if (ids.isEmpty()) return block()
        val dir = File(root, ids.first())
        synchronized(buildLocks.getOrPut(dir.path) { Any() }) { withBuildLocks(ids.drop(1), block) }
    }

    /**
     * 解析来源文件，把 EPUB 里用到的插图和封面解到书籍目录，写缓存，再从缓存读回（释放解析时占用的内存）。
     */
    fun build(dir: File, sources: List<SourceRef>): BookContent {
        val rules = rulesIn(dir)
        // 只读一次：解析到一半规则又改了，指纹仍是解析时用的那份，下次打开就会再整理。
        val global = globalFor(rules, sources)
        val parsed = parse(dir, sources, rules, global)
        val withImages = extractImages(dir, sources, parsed.content)
        val fingerprint = fingerprint(dir, sources, global) + if (parsed.complete) "" else "|incomplete"
        val cacheFile = File(dir, CACHE)
        BookCache.write(cacheFile, withImages, fingerprint)
        return BookCache.read(cacheFile, fingerprint) ?: withImages
    }

    /** [complete] 为假：有全局规则这次没能跑（正则通道占满了），缓存只用这一回，下次打开再整理。 */
    private class Parsed(val content: BookContent, val complete: Boolean)

    /** 这本书用得上的全局规则：关掉了、没有 TXT 和 Markdown 来源的书没有。 */
    private fun globalFor(rules: TextRules, sources: List<SourceRef>): List<ReplaceRule> =
        if (!usesGlobalRules(rules, sources)) emptyList() else globalRules().filter { it.enabled && it.pattern.isNotEmpty() }

    fun usesGlobalRules(rules: TextRules, sources: List<SourceRef>): Boolean =
        !rules.skipGlobal && sources.any { BookParser.formatOf(it.name).let { f -> f == BookFormat.TXT || f == BookFormat.MARKDOWN } }

    /**
     * 解析：先做这本书自己的净化规则，再做全局的。全局规则不是为这一本写的，不能害得它打不开：
     * 哪条在这本书上太慢就跳过哪条，把整本都删空了就都不用。这本书自己的规则太慢照旧抛出。
     */
    private fun parse(dir: File, sources: List<SourceRef>, rules: TextRules, global: List<ReplaceRule>): Parsed {
        val files = load(dir, sources)
        var extra = global
        var complete = true
        while (extra.isNotEmpty()) {
            try {
                val content = BookParser.parse(files, rules.copy(replace = rules.replace + extra))
                if (content.chapters.isNotEmpty()) return Parsed(content, complete)
                break
            } catch (slow: RegexTooSlowException) {
                val rest = extra.filterNot { it.regex && it.pattern == slow.pattern }
                if (rest.size == extra.size) throw slow
                if (slow.busy) complete = false
                extra = rest
            }
        }
        return Parsed(BookParser.parse(files, rules), complete)
    }

    /** 来源副本的大小和修改时间、文本规则（自己的和用上的全局规则），加上缓存版本；任一变化都会让缓存作废。 */
    private fun fingerprint(dir: File, sources: List<SourceRef>, global: List<ReplaceRule>): String =
        "v${BookCache.VERSION}|" + sources.joinToString("|") { s ->
            val f = File(dir, s.file)
            "${s.file}:${f.length()}:${f.lastModified()}"
        } + rulesIn(dir).let { if (it.isEmpty) "" else "|rules:" + it.toJson().toString().hashCode() } +
            if (global.isEmpty()) "" else "|global:" + TextRules(global).toJson().toString().hashCode()

    fun rulesIn(dir: File): TextRules {
        val f = File(dir, RULES)
        if (!f.isFile) return TextRules()
        return runCatching { TextRules.fromJson(JSONObject(f.readText())) }.getOrDefault(TextRules())
    }

    fun rules(id: String): TextRules = rulesIn(File(root, id))

    /** 来源文件解码后的全文（规则页预览用）。 */
    fun sourceTexts(entry: BookEntry): List<String> {
        val dir = File(root, entry.id)
        return entry.sources.map {
            val file = File(dir, it.file)
            require(file.length() <= 128L * 1024 * 1024) { "${it.name} 文件过大，无法预览文本规则" }
            TextDecoder.decode(TextDecoder.Source(file))
        }
    }

    /** TXT 来源里有没有每行定宽折断的；有就是折在多宽（汉字算 2），没有或读不出时为空。 */
    fun wrappedAt(dir: File, sources: List<SourceRef>): Int? = sources.firstNotNullOfOrNull { s ->
        if (BookParser.formatOf(s.name) != BookFormat.TXT) null
        else runCatching { TextDecoder.readLines(File(dir, s.file), HardWraps::detect)?.width }.getOrNull()
    }

    /** 按 [rules] 试解析，不写缓存（规则页预览分章用）。 */
    fun previewWith(entry: BookEntry, rules: TextRules): BookContent =
        parse(File(root, entry.id), entry.sources, rules, globalFor(rules, entry.sources)).content

    /**
     * 把书内路径（“来源序号|路径”）的图片解出到 img/ 目录，块里的路径改成文件名；找不到或不支持的图片去掉。
     * 漫画和 PDF 的页不解出（太大），改成“zip:来源文件:包内路径”“pdf:来源文件:页号:高宽比”，阅读时从原文件里取；
     * 只有它们的封面另存一张小图。
     */
    private fun extractImages(dir: File, sources: List<SourceRef>, content: BookContent): BookContent {
        val imgDir = File(dir, "img")
        imgDir.deleteRecursively()
        val refs = buildSet {
            content.cover?.let(::add)
            content.chapters.forEach { c -> c.blocks.forEach { if (it is Block.Image) add(it.src) } }
        }
        if (refs.isEmpty()) return content
        imgDir.mkdirs()
        var count = 0
        fun newFile(ext: String) = "img/${count++}.$ext"

        /** 漫画、PDF 的页：不解出，记成从原文件读取的形式。 */
        fun lazyRef(source: SourceRef, path: String): String? = when {
            path.startsWith("@zip/") -> "zip:${source.file}:${path.removePrefix("@zip/")}"
            path.startsWith("@pdf/") -> path.removePrefix("@pdf/").split('/').takeIf { it.size == 2 }?.let { "pdf:${source.file}:${it[0]}:${it[1]}" }
            else -> null
        }

        // 每份来源只读一次、解一次（插图多的 MOBI、FB2 每张图都重读整本书要读好几 GB）。
        val resourceReaders = HashMap<String, (String) -> ByteArray?>()
        fun resourcesOf(source: SourceRef, file: File) = resourceReaders.getOrPut(source.file) { BookParser.resources(BookParser.SourceBytes(source.name, file, onShelf = true)) }

        /** 写出一张图；失败（包括返回 false）时删掉写了一半的文件，不留在书籍目录里。 */
        fun writeImage(ext: String, write: (File) -> Boolean): String? {
            val name = newFile(ext)
            val target = File(dir, name)
            val ok = try {
                write(target)
            } catch (error: Throwable) {
                target.delete()
                throw error
            }
            if (!ok) target.delete()
            return name.takeIf { ok }
        }

        /** 解出一张图到 img/，返回文件名。 */
        fun extract(source: SourceRef, path: String): String? = runCatching {
            val file = File(dir, source.file)
            when {
                path.startsWith("@res/") -> {
                    val data = resourcesOf(source, file)(path.removePrefix("@res/")) ?: return@runCatching null
                    val ext = PageBooks.imageExtension(data) ?: return@runCatching null
                    writeImage(ext) { it.writeBytes(data); true }
                }
                path.startsWith("@pdf/") -> {
                    val page = path.removePrefix("@pdf/").substringBefore('/').toInt()
                    writeImage("jpg") { PdfPages.saveJpeg(file, page, 360, it) }
                }
                else -> {
                    val inner = path.removePrefix("@zip/")
                    val ext = inner.substringAfterLast('.', "").lowercase()
                    if (ext !in IMAGE_EXTENSIONS) return@runCatching null
                    PageBooks.openZip(file).use { zip ->
                        val entry = zip.getEntry(inner) ?: return@runCatching null
                        // 先看包里声明的大小；声明可能是假的（zip 炸弹），解的时候再边解边数，超过上限就放弃这张图。
                        if (entry.size > MAX_EXTRACTED_IMAGE_BYTES) return@runCatching null
                        writeImage(ext) { target ->
                            zip.getInputStream(entry).use { input ->
                                target.outputStream().use { output ->
                                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                    var total = 0L
                                    while (true) {
                                        val count = input.read(buffer)
                                        if (count < 0) break
                                        total += count
                                        if (total > MAX_EXTRACTED_IMAGE_BYTES) return@use false
                                        output.write(buffer, 0, count)
                                    }
                                    true
                                }
                            }
                        }
                    }
                }
            }
        }.getOrNull()

        val resolved = HashMap<String, String?>()
        fun pageSrc(ref: String): String? = resolved.getOrPut(ref) {
            val source = ref.substringBefore('|').toIntOrNull()?.let(sources::getOrNull) ?: return@getOrPut null
            val path = ref.substringAfter('|')
            lazyRef(source, path) ?: extract(source, path)
        }
        val chapters = content.chapters.map { c ->
            if (c.blocks.none { it is Block.Image }) c
            else c.withBlocks(c.blocks.mapNotNull { b -> if (b is Block.Image) pageSrc(b.src)?.let { b.copy(src = it) } else b })
        }
        // 封面要能当普通图片文件读：漫画、PDF 的封面另存一张。
        val cover = content.cover?.let { ref ->
            val source = ref.substringBefore('|').toIntOrNull()?.let(sources::getOrNull) ?: return@let null
            val path = ref.substringAfter('|')
            if (lazyRef(source, path) != null) extract(source, path) else pageSrc(ref)
        }
        return content.copy(chapters = chapters, cover = cover)
    }

    /** 书籍目录里的来源副本。新导入的大小在复制时（[BookSources.copy]）已按导入上限查过，这里按书架上的书对待。 */
    private fun load(dir: File, sources: List<SourceRef>) =
        sources.map { BookParser.SourceBytes(it.name, File(dir, it.file), onShelf = true) }

    companion object {
        const val CACHE = "cache.bin"
        const val RULES = "rules.json"

        /** 解出的单张插图、封面的上限（漫画包里的超大条目不能把存储写满）。 */
        const val MAX_EXTRACTED_IMAGE_BYTES = 32L * 1024 * 1024
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")
    }
}
