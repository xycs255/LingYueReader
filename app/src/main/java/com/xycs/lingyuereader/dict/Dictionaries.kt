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

data class DictSettings(val builtinEnabled: Boolean = true, val dicts: List<DictInfo> = emptyList())

/** 一次查词的全部结果。 */
data class LookupResult(
    val word: String,
    /** 内置字典：词里每个字。 */
    val chars: List<CharEntry>,
    /** 内置词典：整词的释义。 */
    val words: List<WordEntry>,
    /** 以这个词开头的相关词语。 */
    val related: List<String>,
    /** 各本导入词典查到的（按词典顺序，没查到的不列）。 */
    val imported: List<Pair<DictInfo, List<MdictEntry>>>,
)

/**
 * 词典：内置的 Unihan 字典与 CC-CEDICT 词典，加上用户导入的 MDict 词典。
 * 导入的词典存放在 files/dicts/<id>/，每份 .mdx/.mdd 旁边有一份我们自己的排序索引。
 */
class Dictionaries(private val context: Context) {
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

    /** 注音用的拼音标注器（用内置词库，不受“内置词典”开关影响）。第一次调用要读字表，放在后台线程。 */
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

    fun setBuiltinEnabled(enabled: Boolean) = edit { it.copy(builtinEnabled = enabled) }

    fun setEnabled(id: String, enabled: Boolean) =
        edit { s -> s.copy(dicts = s.dicts.map { if (it.id == id) it.copy(enabled = enabled) else it }) }

    /** 调整查词结果里的先后。 */
    fun move(id: String, up: Boolean) = edit { s ->
        val list = s.dicts.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = if (up) i - 1 else i + 1
        if (i >= 0 && j in list.indices) list[i] = list[j].also { list[j] = list[i] }
        s.copy(dicts = list)
    }

    /** 先从清单上去掉再删文件：删到一半被杀，不会留下一本列着却读不出的词典。 */
    fun remove(id: String) {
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
                return encode(DictSettings(packed.builtinEnabled, restored.distinctBy { it.id } + settings().dicts.filter { it.id !in ids }))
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

    /** 选词用：内置词库或任一本启用的导入词典里有这个词。 */
    fun isWord(word: String): Boolean {
        val s = settings()
        if (s.builtinEnabled && runCatching { builtinCedict().contains(word) }.getOrDefault(false)) return true
        return s.dicts.any { it.enabled && runCatching { open(it)?.contains(word) }.getOrNull() == true }
    }

    fun lookup(word: String): LookupResult {
        val s = settings()
        // 划选了一长段时不逐字列字典。
        val chars = if (s.builtinEnabled && word.codePointCount(0, word.length) <= 8) {
            word.codePoints().toArray().map { String(Character.toChars(it)) }.distinct()
                .filter { WordFinder.isHan(it[0]) }.mapNotNull { builtinUnihan()[it] }
        } else {
            emptyList()
        }
        val words = if (s.builtinEnabled) builtinCedict().lookup(word) else emptyList()
        val related = if (s.builtinEnabled && word.length <= 4) builtinCedict().withPrefix(word, 12) else emptyList()
        // 一本导入的词典读坏了只跳过它，不能连内置词典和别的词典的结果一起丢掉。
        val imported = s.dicts.filter { it.enabled }.mapNotNull { d ->
            runCatching { open(d)?.lookup(word) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { d to it }
        }
        return LookupResult(word, chars, words, related, imported)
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

        internal fun decode(json: String): DictSettings {
            val o = JSONObject(json)
            val arr = o.optJSONArray("dicts") ?: JSONArray()
            return DictSettings(
                builtinEnabled = o.optBoolean("builtin", true),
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

        internal fun encode(s: DictSettings): ByteArray = JSONObject().put("builtin", s.builtinEnabled).put("dicts", JSONArray().apply {
            s.dicts.forEach { d ->
                put(JSONObject().put("id", d.id).put("title", d.title).put("mdx", d.mdx)
                    .put("mdds", JSONArray(d.mdds)).put("loose", JSONArray(d.loose))
                    .put("entries", d.entries).put("enabled", d.enabled))
            }
        }).toString().toByteArray()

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
