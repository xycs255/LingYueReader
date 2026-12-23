package com.xycs.lingyuereader.dict

import com.xycs.lingyuereader.data.ModelDownload
import com.xycs.lingyuereader.data.ModelDownloader
import com.xycs.lingyuereader.data.ModelPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.BufferedOutputStream
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

/** 一本能下载的中文词典（数据包在仓库的 dict-packs/，做法见 tools/build_dict_packs.py）。 */
data class DictPack(
    val id: String,
    val title: String,
    /** 简体还是繁体，显示在名字后面。 */
    val script: String,
    val summary: String,
    val version: String,
    val fileName: String,
    val bytes: Long,
    val sha256: String,
    /** 装好后占多大（正文加索引），看空间够不够用。 */
    val unpacked: Long,
    val license: String,
    /** 出处和授权，一两句；完整的在包里的 note.txt。 */
    val credit: String,
) {
    val sizeLabel: String get() = if (bytes < 10_000_000) "%.1f MB".format(bytes / 1e6) else "${bytes / 1_000_000} MB"
}

object DictPacks {
    val WIKTIONARY = DictPack(
        id = "wikt", title = "维基词典", script = "简体", summary = "七万多词，现代词多",
        version = "20261218", fileName = "wikt-20261218.zip", bytes = 2_653_170,
        sha256 = "50d5dd168e25c85c4bcffcdd780fb38503514ef00900ac8cde01f4233985ea71", unpacked = 10_000_000,
        license = "CC BY-SA 4.0",
        credit = "中文维基词典的编者们撰写，CC BY-SA 4.0。数据取自 kaikki.org（2026-12-18），灵阅转成简体，只留词头、拼音、词性和释义。",
    )
    val MOE = DictPack(
        id = "moe", title = "教育部国语辞典", script = "繁体原文", summary = "十六万条，带书证，古语多",
        version = "2015_20260929", fileName = "moe-2015_20260929.zip", bytes = 19_401_744,
        sha256 = "bfc94140d836aed5a928e4618af7e7817d3f3fccddda4336a8667b0bb36bd1e9", unpacked = 55_000_000,
        license = "CC BY-ND 3.0 台湾",
        credit = "中華民國教育部（Ministry of Education, R.O.C.）。《重編國語辭典修訂本》（版本編號：2015_20260929）網址：http://dict.revised.moe.edu.tw/，CC BY-ND 3.0 台灣。授权不许改动，所以是繁体原文。",
    )
    val ALL = listOf(WIKTIONARY, MOE)

    fun of(id: String): DictPack? = ALL.firstOrNull { it.id == id }

    /** 数据包所在的提交：按提交号取，仓库以后怎么变，这一版 App 要的文件都还在。 */
    private const val COMMIT = "228a3366c636a07ad7d1a4c7dec348db85d4220e"

    /** 依次试的地址：前三个是同一家公共分发网络的不同入口，国内通常比直接连 GitHub 快；最后是 GitHub 自己。 */
    fun urls(pack: DictPack): List<String> =
        listOf("cdn", "fastly", "gcore").map { "https://$it.jsdelivr.net/gh/xycs255/LingYueReader@$COMMIT/dict-packs/${pack.fileName}" } +
            "https://raw.githubusercontent.com/xycs255/LingYueReader/$COMMIT/dict-packs/${pack.fileName}"
}

class DictPackException(message: String) : Exception(message)

/**
 * 下载来的中文词典，一本一个目录：files/dict-packs/<id>/ 里有 body.txt（正文）、index.tsv（装的时候建的索引）、
 * note.txt（出处和授权）、version（最后写，有它才算装好）。
 */
class DictPackFiles(
    private val root: File,
    http: OkHttpClient = client,
    /** 下载地址：测试时换成本机的假服务器。 */
    private val urlsOf: (DictPack) -> List<String> = DictPacks::urls,
    freeSpace: (File) -> Long = { it.usableSpace },
    private val all: List<DictPack> = DictPacks.ALL,
) {
    private val downloader = ModelDownloader(http, ::DictPackException, freeSpace)
    private val opened = HashMap<String, PackDictionary>()

    private fun dir(id: String) = File(root, id)
    private fun old(id: String) = File(root, "$id.old")
    private fun part(pack: DictPack) = File(root, pack.fileName + ".part")

    /** 换新版换到一半被杀：新的已经就位就删旧的，没就位就把旧的挪回来。 */
    init {
        all.forEach { p ->
            if (old(p.id).isDirectory && !dir(p.id).exists()) old(p.id).renameTo(dir(p.id))
            old(p.id).deleteRecursively()
        }
        // 装到、导入到、删到一半被杀留下的，界面上看不见、删不掉：每次启动只在这里清一回（装着的时候又建了一个实例，不能清它的）。
        if (CLEANED.add(root.absolutePath)) {
            root.listFiles().orEmpty().filter { it.name.endsWith(".new") || it.name.endsWith(".import") }.forEach { it.deleteRecursively() }
            all.forEach { p -> if (version(p.id) == null) dir(p.id).deleteRecursively() }
        }
    }

    /** 装着的是哪一版；没装是空。 */
    fun version(id: String): String? = File(dir(id), VERSION).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    fun size(id: String): Long = dir(id).listFiles().orEmpty().sumOf { it.length() }

    /** 包里的《使用說明》、授权全文。 */
    fun note(id: String): String? = runCatching { File(dir(id), NOTE).readText() }.getOrNull()

    /** 下载并装好；已经是这一版的不再下。下到一半中断的，下次接着下。 */
    suspend fun download(pack: DictPack, onProgress: (ModelPhase, Long, Long) -> Unit) = withContext(Dispatchers.IO) {
        val urls = urlsOf(pack)
        downloader.download(
            ModelDownload(
                urls.first(), pack.bytes, pack.sha256, part(pack), spaceNeeded = pack.bytes + pack.unpacked + 20_000_000,
                host = "下载服务器", mirrors = urls.drop(1),
            ),
            installed = { version(pack.id) == pack.version },
            onProgress = onProgress,
        ) { verified ->
            onProgress(ModelPhase.EXTRACT, 0, 0)
            install(pack, verified)
        }
    }

    /** 从读者选的文件装：要正好是 [DictPacks] 里某一本的那个文件。 */
    suspend fun import(input: InputStream): DictPack = withContext(Dispatchers.IO) {
        root.mkdirs()
        val tmp = File.createTempFile("pack", ".import", root)
        try {
            // 选错了几个 GB 的文件，不必抄完才说不对。
            val limit = all.maxOf { it.bytes }
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw DictPackException(NOT_A_PACK)
                    out.write(buf, 0, n)
                }
            }
            val sha = ModelDownloader.sha256(tmp)
            val pack = all.firstOrNull { it.sha256 == sha } ?: throw DictPackException(NOT_A_PACK)
            install(pack, tmp)
            // 下了一半的用不着了。
            part(pack).delete()
            pack
        } finally {
            tmp.delete()
        }
    }

    /** 一次装一本：下载完和从文件导入可能碰到一起，共用同一个备料目录。先装好的那次算数。 */
    private suspend fun install(pack: DictPack, zip: File) = INSTALLING.withLock {
        if (version(pack.id) == pack.version) return@withLock
        val fresh = File(root, "${pack.id}.new").apply { deleteRecursively(); mkdirs() }
        try {
            ZipFile(zip).use { z ->
                for (name in listOf(BODY, NOTE)) {
                    val entry = z.getEntry(name) ?: throw DictPackException("词典文件里缺 $name")
                    z.getInputStream(entry).use { input -> File(fresh, name).outputStream().use { input.copyTo(it) } }
                }
            }
            coroutineContext.ensureActive()
            buildIndex(File(fresh, BODY), File(fresh, INDEX))
            File(fresh, VERSION).writeText(pack.version)
            coroutineContext.ensureActive()
            synchronized(opened) {
                close(pack.id)
                old(pack.id).deleteRecursively()
                if (dir(pack.id).exists() && !dir(pack.id).renameTo(old(pack.id))) throw DictPackException("换不掉旧的词典文件")
                if (!fresh.renameTo(dir(pack.id))) {
                    old(pack.id).renameTo(dir(pack.id))
                    throw DictPackException("保存词典失败")
                }
                old(pack.id).deleteRecursively()
            }
        } finally {
            fresh.deleteRecursively()
        }
    }

    fun delete(id: String) = synchronized(opened) {
        close(id)
        // 先去掉版本标记：删到一半被杀，也不会被当成装好的。
        File(dir(id), VERSION).delete()
        dir(id).deleteRecursively()
        all.filter { it.id == id }.forEach { part(it).delete() }
    }

    private fun close(id: String) {
        opened.remove(id)?.close()
    }

    /** 打开装好的一本；没装或读不出是空。 */
    fun open(id: String): PackDictionary? = synchronized(opened) {
        opened[id] ?: version(id)?.let { runCatching { PackDictionary(File(dir(id), BODY), File(dir(id), INDEX)) }.getOrNull() }?.also { opened[id] = it }
    }

    companion object {
        private val INSTALLING = Mutex()
        private val CLEANED: MutableSet<String> = ConcurrentHashMap.newKeySet()
        private const val BODY = "body.txt"
        private const val INDEX = "index.tsv"
        private const val NOTE = "note.txt"
        private const val VERSION = "version"
        private const val NOT_A_PACK = "这不是灵阅的词典文件，或者没下完整"

        /** 有好几个地址可以换，一个连不上就早点换下一个。 */
        private val client: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
        }

        /** 每条正文按词头和别的写法各记一行“词、位置、长度”，排好序写进 [index]。 */
        internal fun buildIndex(body: File, index: File) {
            class Line(val key: String, val at: Int, val length: Int)
            val bytes = body.readBytes()
            val lines = ArrayList<Line>(bytes.size / 180)
            var start = 0
            while (start < bytes.size) {
                var end = start
                while (end < bytes.size && bytes[end] != '\n'.code.toByte()) end++
                var tab = start
                while (tab < end && bytes[tab] != '\t'.code.toByte()) tab++
                var second = tab + 1
                while (second < end && bytes[second] != '\t'.code.toByte()) second++
                if (tab < end) {
                    val head = String(bytes, tab + 1, second - tab - 1, Charsets.UTF_8)
                    // 词头里有造不出的字（写成图片名）的没法拿来查。
                    if (head.isNotEmpty() && '&' !in head) lines += Line(head, start, end - start)
                    if (tab > start) String(bytes, start, tab - start, Charsets.UTF_8).split(' ').forEach { if (it.isNotEmpty() && it != head) lines += Line(it, start, end - start) }
                }
                start = end + 1
            }
            lines.sortWith(compareBy<Line> { it.key }.thenBy { it.at })
            BufferedOutputStream(FileOutputStream(index)).use { out ->
                lines.forEach { out.write("${it.key}\t${it.at}\t${it.length}\n".toByteArray()) }
            }
        }
    }
}

/** 装好的一本：索引映射在内存里二分，正文按位置读。 */
class PackDictionary(body: File, index: File) : AutoCloseable {
    private val lines = SortedLines(index)
    private val file = RandomAccessFile(body, "r")

    val size: Int get() = lines.size

    fun contains(word: String): Boolean = lines.contains(word)

    /** 查到的每一条，拆成列（列的意思见 tools/build_dict_packs.py）；第 0 列是别的写法，第 1 列是词头。 */
    fun lookup(word: String): List<List<String>> = lines.matches(word).map { (_, at, length) ->
        val bytes = ByteArray(length.toInt())
        synchronized(file) {
            file.seek(at.toLong())
            file.readFully(bytes)
        }
        String(bytes, Charsets.UTF_8).split('\t').map(::unescape)
    }

    override fun close() = file.close()

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                out.append(if (s[i + 1] == 'n') '\n' else s[i + 1])
                i += 2
            } else {
                out.append(s[i++])
            }
        }
        return out.toString()
    }
}
