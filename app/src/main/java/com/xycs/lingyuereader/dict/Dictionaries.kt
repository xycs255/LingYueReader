package com.xycs.lingyuereader.dict

import android.content.Context
import com.xycs.lingyuereader.data.DurableFiles
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.data.StagedSwaps
import com.xycs.lingyuereader.data.SwapCatalog
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** 一本导入的词典。 */
data class DictInfo(
    val id: String,
    val title: String,
    val mdx: String,
    val mdds: List<String>,
    /** 随词典一起导入的 .css/.js 等文件。 */
    val loose: List<String>,
    val entries: Long,
    val enabled: Boolean,
)

/** 手机里的词典查不到时怎么接着问。[auto] 是不用点就问；[off] 是关掉的几家（[FollowSource.id]）。 */
data class FollowSettings(val auto: Boolean = false, val off: Set<String> = emptySet())

data class DictSettings(
    /** 字典（Unihan）：每个字的读音、部首、笔画。 */
    val chars: Boolean = true,
    /** 英文释义（CC-CEDICT）。关掉只是不显示，长按选词、注音照样用它。 */
    val english: Boolean = true,
    val dicts: List<DictInfo> = emptyList(),
    /** 下载的中文词典里关掉的（[DictPack.id]）。 */
    val packsOff: Set<String> = emptySet(),
    /** 查词结果的先后：下载的和导入的一起排。没列出来的见 [ordered]。 */
    val order: List<String> = emptyList(),
    val follow: FollowSettings = FollowSettings(),
    /** 一本中文词典都没装时，查词卡片上提不提。 */
    val offer: Boolean = true,
) {
    /** [packs] 是装好的下载词典。没排过的：下载的接在排好的下载词典后面（都没排过就在最前），导入的接在最后。 */
    fun ordered(packs: List<String>): List<String> {
        val known = packs + dicts.map { it.id }
        val listed = order.filter { it in known }.distinct()
        val fresh = packs.filter { it !in listed }
        val at = listed.indexOfLast { it in packs } + 1
        return listed.take(at) + fresh + listed.drop(at) + dicts.map { it.id }.filter { it !in listed }
    }
}

/** 一次查词的全部结果。 */
data class LookupResult(
    val word: String,
    /** 内置字典：词里每个字。 */
    val chars: List<CharEntry>,
    /** 英文释义（CC-CEDICT）：整词的。 */
    val words: List<WordEntry>,
    /** 以这个词开头的相关词语。 */
    val related: List<String>,
    /** 各本中文词典（下载的、导入的）查到的，按读者排的先后，没查到的不列。 */
    val found: List<Found> = emptyList(),
    /** 整词的拼音：英文释义关着也给，词典里没有的按字拼。 */
    val pinyin: String? = null,
) {
    /** 导入的词典查到的。 */
    val imported: List<Pair<DictInfo, List<MdictEntry>>> get() = found.filterIsInstance<Found.Imported>().map { it.dict to it.entries }

    /** 查的是单字时，字典里的这个字。 */
    val single: CharEntry? get() = chars.singleOrNull()?.takeIf { word.codePointCount(0, word.length) == 1 }

    /** 手机里的词典都没有这个词（词里单个的字查得到不算）。 */
    val missing: Boolean get() = found.isEmpty() && words.isEmpty() && single == null

    companion object {
        fun empty(word: String) = LookupResult(word, emptyList(), emptyList(), emptyList())
    }
}

/**
 * 词典：自带的 Unihan 字典与 CC-CEDICT 英文释义，读者选了下载的中文词典（[packs]），加上读者导入的 MDict 词典。
 * 导入的词典存放在 files/dicts/<id>/，每份 .mdx/.mdd 旁边有一份我们自己的排序索引。
 */
class Dictionaries(
    private val context: Context,
    /** 下载的中文词典。 */
    val packs: DictPackFiles = DictPackFiles(File(context.filesDir, "dict-packs")),
) {
    private val root = File(context.filesDir, "dicts").apply { mkdirs() }
    private val settingsFile = File(root, "dicts.json")
    private val opened = HashMap<String, MdictDictionary>()

    /** dicts.json 就是这组目录的索引。没有时当空的。 */
    internal val swaps = StagedSwaps(root, object : SwapCatalog {
        override fun snapshot(): ByteArray = if (settingsFile.isFile) settingsFile.readBytes() else encode(DictSettings())

        override fun ids(snapshot: ByteArray): Set<String> =
            runCatching { decode(snapshot.toString(Charsets.UTF_8)).dicts.map { it.id }.toSet() }.getOrDefault(emptySet())

        override fun isCurrent(snapshot: ByteArray): Boolean = snapshot().contentEquals(snapshot)

        override fun restore(snapshot: ByteArray) = write(snapshot)
    }, DictionaryBackup.ID, "词典")

    /** 恢复备份里的词典到一半被杀：打开时整组提交或退回。 */
    init {
        synchronized(LOCK) {
            swaps.recover()
            swaps.retired().forEach { it.deleteRecursively() }
        }
    }

    // ---------- 内置 ----------

    private var cedict: Cedict? = null
    private var unihan: Unihan? = null

    /**
     * 内置词库从安装包里复制出来一次；应用更新后重新复制（数据可能变了）。
     * 仓库里存的是 .tsv.gz，打包时 Android Gradle 插件会把 .gz 资源解压、去掉扩展名，所以这里读 .tsv。
     */
    @Synchronized
    private fun builtinCedict(): Cedict {
        cedict?.let { return it }
        val dir = File(root, "builtin").apply { mkdirs() }
        val target = File(dir, "cedict.tsv")
        val marker = File(dir, "cedict.version")
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
        if (!target.isFile || marker.readTextOrNull() != stamp) {
            extract(context.assets.open("dict/cedict.tsv"), target)
            marker.writeText(stamp)
        }
        return Cedict(target).also { cedict = it }
    }

    @Synchronized
    private fun builtinUnihan(): Unihan =
        unihan ?: context.assets.open("dict/unihan.tsv").use { Unihan(it) }.also { unihan = it }

    /** 注音用的拼音标注器（用自带的词库，不受开关影响）。第一次调用要读字表，放在后台线程。 */
    fun pinyinAnnotator(): PinyinAnnotator = PinyinAnnotator.of(builtinCedict(), builtinUnihan())

    // ---------- 设置与列表 ----------

    /**
     * 读过的设置：长按选词时每个字都要问一遍“是不是词”，不能每次都重读、重解 dicts.json。
     * 按文件的修改时间和大小认：别处（另一个界面）改了文件也能读到新的。
     */
    private var cached: Pair<Pair<Long, Long>, DictSettings>? = null

    @Synchronized
    fun settings(): DictSettings {
        val stamp = settingsFile.lastModified() to settingsFile.length()
        cached?.takeIf { it.first == stamp }?.let { return it.second }
        return readSettings().also { cached = stamp to it }
    }

    private fun readSettings(): DictSettings {
        if (!settingsFile.isFile) return DictSettings()
        return runCatching { decode(settingsFile.readText()) }.getOrElse {
            // 读坏了先另存一份，免得接下来的保存把词典清单冲掉。
            DurableFiles.keepDamaged(settingsFile)
            DictSettings()
        }
    }

    private fun write(bytes: ByteArray) {
        check(DurableFiles.write(settingsFile, bytes)) { "无法保存词典清单" }
        cached = null
    }

    /** 改清单都走这里：先把上次没收完的恢复了结，再在最新的清单上改。 */
    private fun edit(transform: (DictSettings) -> DictSettings) = synchronized(LOCK) {
        synchronized(this) {
            swaps.requireNoneUnfinished()
            swaps.clearCommitted()
            write(encode(transform(settings())))
        }
    }

    fun setChars(enabled: Boolean) = edit { it.copy(chars = enabled) }

    fun setEnglish(enabled: Boolean) = edit { it.copy(english = enabled) }

    fun setFollow(follow: FollowSettings) = edit { it.copy(follow = follow) }

    /** 查词卡片上“以后不提”下载中文词典。 */
    fun dismissOffer() = edit { it.copy(offer = false) }

    /** 装好的下载词典。 */
    fun installedPacks(): List<String> = DictPacks.ALL.map { it.id }.filter { packs.version(it) != null }

    fun setEnabled(id: String, enabled: Boolean) = edit { s ->
        if (DictPacks.of(id) != null) {
            s.copy(packsOff = if (enabled) s.packsOff - id else s.packsOff + id)
        } else {
            s.copy(dicts = s.dicts.map { if (it.id == id) it.copy(enabled = enabled) else it })
        }
    }

    /** 调整查词结果里的先后。 */
    fun move(id: String, up: Boolean) = edit { s ->
        val list = s.ordered(installedPacks()).toMutableList()
        val i = list.indexOf(id)
        val j = if (up) i - 1 else i + 1
        if (i >= 0 && j in list.indices) list[i] = list[j].also { list[j] = list[i] }
        s.copy(order = list)
    }

    /** 先从清单上去掉再删文件：删到一半被杀，不会留下一本列着却读不出的词典。 */
    fun remove(id: String) {
        if (DictPacks.of(id) != null) {
            packs.delete(id)
            return
        }
        edit { s -> s.copy(dicts = s.dicts.filterNot { it.id == id }) }
        synchronized(this) { opened.remove(id) }
        File(root, id).deleteRecursively()
    }

    // ---------- 备份与恢复（见 [DictionaryBackup]） ----------

    internal fun file(d: DictInfo, name: String): File = File(File(root, d.id), name)

    /** 本机已有的同一本：同一次导入的，或另外导入过、书名和正文文件都对得上的；各文件大小也都一样。 */
    internal fun sameAs(d: DictInfo, dir: File): DictInfo? = settings().dicts.firstOrNull { local ->
        (local.id == d.id || local.title == d.title) && local.mdx == d.mdx && local.mdds == d.mdds && local.loose == d.loose &&
            (listOf(d.mdx) + d.mdds + d.loose).all { name -> file(local, name).isFile && file(local, name).length() == File(dir, name).length() }
    }

    /**
     * 装上备份里的词典：[packed] 是清单，[dirOf] 是备好（索引也建好了）的目录，会被挪走。整组成败。
     * 先后、开关照备份的；本机有、备份里没有的留着，排在后面。
     */
    internal fun install(packed: DictSettings, dirOf: (DictInfo) -> File) = synchronized(LOCK) {
        synchronized(this) {
            val here = packed.dicts.associateWith { sameAs(it, dirOf(it)) }
            val restored = here.map { (d, local) -> local?.copy(enabled = d.enabled) ?: d }
            val fresh = here.filterValues { it == null }.keys
            fun merged(): ByteArray {
                val ids = restored.map { it.id }.toSet()
                // 本机已有同一本时用本机的，先后里也换成本机那本的编号。
                val local = here.entries.mapNotNull { (d, l) -> l?.let { d.id to it.id } }.toMap()
                val mine = settings()
                val extra = mine.dicts.filter { it.id !in ids }
                val listed = packed.order.map { local[it] ?: it }
                // 备份里排过先后的照备份的；没列出来的，本机排过就照本机的接在后面，最后是新来的。都没排过就还是默认的（下载的在最前）。
                val rest = if (mine.order.isNotEmpty()) mine.ordered(installedPacks()) else extra.map { it.id }
                return encode(packed.copy(dicts = restored.distinctBy { it.id } + extra, order = if (listed.isEmpty() && mine.order.isEmpty()) emptyList() else (listed + rest + restored.map { it.id }).distinct()))
            }
            if (fresh.isEmpty()) {
                swaps.requireNoneUnfinished()
                swaps.clearCommitted()
                write(merged())
                return@synchronized
            }
            val staging = swaps.newStage()
            try {
                val next = File(staging, "next").apply { mkdirs() }
                swaps.swap(staging, fresh.associate { d ->
                    val target = File(next, d.id)
                    check(dirOf(d).renameTo(target) || dirOf(d).copyRecursively(target)) { "无法复制词典：${d.title}" }
                    d.id to target
                }) { write(merged()) }
            } finally {
                cached = null
                opened.clear()
                swaps.discardUnstarted(staging)
            }
        }
    }

    data class ImportResult(val added: List<String>, val failed: List<String>)

    /**
     * 导入词典文件：每个 .mdx 成为一本词典，同名的 .mdd（含 xxx.1.mdd 这类分卷）和 .css/.js 跟着它；
     * 只选了一个 .mdx 时，同批的样式文件都归它。
     */
    fun import(files: List<Library.Picked>, read: (Library.Picked) -> java.io.InputStream): ImportResult {
        fun base(name: String) = name.substringBefore('.').lowercase()
        val mdxs = files.filter { it.name.endsWith(".mdx", ignoreCase = true) }
        val added = mutableListOf<String>()
        val failed = mutableListOf<String>()
        if (mdxs.isEmpty()) return ImportResult(added, files.map { "${it.name}（需要 .mdx 文件）" })
        for (mdx in mdxs) {
            val id = UUID.randomUUID().toString()
            val dir = File(root, id).apply { mkdirs() }
            try {
                val companions = files.filter { f ->
                    f !== mdx && !f.name.endsWith(".mdx", true) && (mdxs.size == 1 || base(f.name) == base(mdx.name))
                }
                fun copy(p: Library.Picked): File {
                    val safe = p.name.replace(Regex("""[\\/:*?"<>|]"""), "_")
                    return File(dir, safe).also { out -> read(p).use { input -> out.outputStream().use { input.copyTo(it) } } }
                }
                val mdxFile = copy(mdx)
                val file = index(dir, mdxFile.name, emptyList())
                val mdds = companions.filter { it.name.endsWith(".mdd", true) }.map { p ->
                    copy(p).name.also { indexResources(dir, it) }
                }
                val loose = companions.filterNot { it.name.endsWith(".mdd", true) }.map { copy(it).name }
                val info = DictInfo(id, file.title, mdxFile.name, mdds, loose, file.entryCount, true)
                edit { it.copy(dicts = it.dicts + info) }
                added += file.title
            } catch (e: Throwable) {
                dir.deleteRecursively()
                failed += "${mdx.name}（${e.message ?: "无法读取"}）"
            }
        }
        return ImportResult(added, failed)
    }

    @Synchronized
    private fun open(info: DictInfo): MdictDictionary? = opened[info.id] ?: runCatching {
        val dir = File(root, info.id)
        MdictDictionary.open(
            File(dir, info.mdx),
            File(dir, info.mdx + ".idx"),
            info.mdds.map { File(dir, it) to File(dir, "$it.idx") },
            info.loose.map { File(dir, it) },
        )
    }.getOrNull()?.also { opened[info.id] = it }

    // ---------- 查询 ----------

    /** 选词用：自带的词库、任一本开着的中文词典里有这个词。 */
    fun isWord(word: String): Boolean {
        val s = settings()
        if (runCatching { builtinCedict().contains(word) }.getOrDefault(false)) return true
        if (DictPacks.ALL.any { it.id !in s.packsOff && runCatching { packs.open(it.id)?.contains(word) }.getOrNull() == true }) return true
        return s.dicts.any { it.enabled && runCatching { open(it)?.contains(word) }.getOrNull() == true }
    }

    fun lookup(word: String): LookupResult {
        val s = settings()
        // 划选了一长段时不逐字列字典。
        val chars = if (s.chars && word.codePointCount(0, word.length) <= 8) {
            word.codePoints().toArray().map { String(Character.toChars(it)) }.distinct()
                .filter { WordFinder.isHan(it[0]) }.mapNotNull { builtinUnihan()[it] }
        } else {
            emptyList()
        }
        val english = builtinCedict().lookup(word)
        val related = if (word.length <= 4) builtinCedict().withPrefix(word, 12) else emptyList()
        val installed = installedPacks()
        // 一本读坏了只跳过它，不能连别的词典的结果一起丢掉。
        val found = s.ordered(installed).mapNotNull { id -> runCatching { if (id in installed) pack(id, word, s) else imported(id, word, s) }.getOrNull() }
        return LookupResult(word, chars, if (s.english) english else emptyList(), related, found, english.firstOrNull()?.pinyin ?: spelled(word))
    }

    /** 词典里没有的短词，按每个字最常用的读音拼出来。 */
    private fun spelled(word: String): String? {
        val hans = word.codePoints().toArray().map { String(Character.toChars(it)) }
        if (hans.size !in 2..4 || !hans.all { WordFinder.isHan(it[0]) }) return null
        val readings = hans.map { builtinUnihan()[it]?.readings?.firstOrNull() ?: return null }
        return readings.joinToString(" ")
    }

    private fun pack(id: String, word: String, s: DictSettings): Found? {
        val pack = DictPacks.of(id)?.takeIf { id !in s.packsOff } ?: return null
        val rows = packs.open(id)?.lookup(word).orEmpty().sortedBy { ZhEntries.order(id, it) }
        // “「過」的異體字。”这种指路的条目排在正条后面。
        return rows.map { ZhEntries.parse(id, it) }.sortedBy { it.pointer }.takeIf { it.isNotEmpty() }?.let { Found.Pack(pack, it) }
    }

    private fun imported(id: String, word: String, s: DictSettings): Found? {
        val d = s.dicts.firstOrNull { it.id == id && it.enabled } ?: return null
        return open(d)?.lookup(word)?.takeIf { it.isNotEmpty() }?.let { Found.Imported(d, it) }
    }

    /** 释义 HTML 里引用的图片、样式。 */
    fun resource(dictId: String, path: String): ByteArray? =
        settings().dicts.firstOrNull { it.id == dictId }?.let(::open)?.resource(path)

    fun looseStyles(dictId: String): List<String> =
        settings().dicts.firstOrNull { it.id == dictId }?.loose?.filter { it.endsWith(".css", true) }.orEmpty()

    private fun File.readTextOrNull(): String? = if (isFile) readText() else null

    companion object {
        /** 界面重建时会有第二个实例，恢复备份可能还在前一个上进行。次序：先它，再本实例的锁。 */
        private val LOCK = Any()

        private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }

        /** 旧版本存的里面没有的几项按 [missing] 的来：恢复旧备份时保持本机现在的。 */
        internal fun decode(json: String, missing: DictSettings = DictSettings()): DictSettings {
            val o = JSONObject(json)
            val arr = o.optJSONArray("dicts") ?: JSONArray()
            val follow = o.optJSONObject("follow") ?: JSONObject()
            // 以前字典和英文释义是一个开关。
            val builtin = o.optBoolean("builtin", true)
            return DictSettings(
                chars = o.optBoolean("chars", builtin),
                english = o.optBoolean("english", builtin),
                packsOff = if (o.has("packsOff")) o.optJSONArray("packsOff").strings().toSet() else missing.packsOff,
                order = o.optJSONArray("order").strings(),
                follow = if (o.has("follow")) FollowSettings(follow.optBoolean("auto"), follow.optJSONArray("off").strings().toSet()) else missing.follow,
                offer = o.optBoolean("offer", missing.offer),
                dicts = (0 until arr.length()).map { i ->
                    val d = arr.getJSONObject(i)
                    DictInfo(
                        id = d.getString("id"),
                        title = d.getString("title"),
                        mdx = d.getString("mdx"),
                        mdds = d.optJSONArray("mdds").strings(),
                        loose = d.optJSONArray("loose").strings(),
                        entries = d.optLong("entries"),
                        enabled = d.optBoolean("enabled", true),
                    )
                },
            )
        }

        internal fun encode(s: DictSettings): ByteArray = JSONObject()
            // “builtin”留给旧版本读。
            .put("builtin", s.chars || s.english).put("chars", s.chars).put("english", s.english)
            .put("packsOff", JSONArray(s.packsOff.toList())).put("order", JSONArray(s.order)).put("offer", s.offer)
            .put("follow", JSONObject().put("auto", s.follow.auto).put("off", JSONArray(s.follow.off.toList())))
            .put("dicts", JSONArray(s.dicts.map { d ->
                JSONObject().put("id", d.id).put("title", d.title).put("mdx", d.mdx)
                    .put("mdds", JSONArray(d.mdds)).put("loose", JSONArray(d.loose))
                    .put("entries", d.entries).put("enabled", d.enabled)
            }))
            .toString().toByteArray()

        /** 给目录里的词典建好我们自己的索引；读不出时抛出。 */
        internal fun index(dir: File, mdx: String, mdds: List<String>): MdictFile {
            val file = MdictFile(File(dir, mdx))
            MdictDictionary.buildIndex(file, File(dir, "$mdx.idx"), isResource = false)
            mdds.forEach { indexResources(dir, it) }
            return file
        }

        private fun indexResources(dir: File, mdd: String) =
            MdictDictionary.buildIndex(MdictFile(File(dir, mdd), isMdd = true), File(dir, "$mdd.idx"), isResource = true)
    }
}
