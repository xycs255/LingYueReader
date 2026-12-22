package com.xycs.lingyuereader.data

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.SpeechConfig
import com.xycs.lingyuereader.ai.SpeechPresets
import com.xycs.lingyuereader.dict.Dictionaries
import com.xycs.lingyuereader.dict.DictionaryBackup
import com.xycs.lingyuereader.tts.OfflineModels
import com.xycs.lingyuereader.tts.OfflineVoiceConfig
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 备份的每个部件都能从一台“手机”到另一台；坏的、过大的只少它自己，别的照常。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [29])
class BackupServiceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files: File = context.filesDir
    private val fontFile = File("src/test/resources/testfonts/TestBlocks.ttf")
    private lateinit var phone: Phone

    /** 一台手机上的全部数据；[wipe] 之后就是一台新手机。 */
    private inner class Phone(fontLimit: Long = FontBackup.MAX_FONT_BYTES, dictLimit: Long = DictionaryBackup.MAX_DICT_BYTES) {
        val library = Library(context)
        val vocabulary = Vocabulary(File(files, "vocabulary.json"))
        val stats = ReadingStats(File(files, "stats.json"))
        val works = WorkStore(File(files, "writing"))
        val dictionaries = Dictionaries(context)
        val fonts = FontStore(File(files, "fonts"))
        val prefs = Prefs(context)
        var offline = OfflineVoiceConfig()
        var ai = AiConfig()
        var installed = setOf<String>()
        val service = BackupService(
            library.backupRoom, library.archive,
            listOf(
                vocabularyPart(vocabulary), statsPart(stats),
                writingPart(works::backupReport, works::validateBackup, works::restoreBackupReport),
                globalRulesPart(library.globalRules),
                voicePart({ offline }, { offline = it }, { installed }, { ai }, { ai = it }),
                DictionaryBackup(dictionaries, dictLimit), FontBackup(fonts, fontLimit),
            ),
            settings = prefs::exportJson, applySettings = prefs::importJson, now = { 1L },
        )

        fun backup(large: Boolean = true, freeSpace: Long = Long.MAX_VALUE): Pair<ByteArray, BackupReport> {
            val out = ByteArrayOutputStream()
            val report = service.backup(out, large, freeSpace)
            return out.toByteArray() to report
        }

        fun restore(archive: ByteArray) = service.restore(archive.inputStream())
    }

    private fun wipe() {
        listOf("books", "dicts", "fonts", "writing").forEach { File(files, it).deleteRecursively() }
        listOf("vocabulary.json", "stats.json", "text-rules.json").forEach { File(files, it).delete() }
        context.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Before
    fun setUp() {
        wipe()
        phone = Phone()
    }

    private fun Phone.book(name: String, text: String): BookEntry {
        val source = File(context.cacheDir, name).apply { writeText(text) }
        return library.add(library.describe(listOf(Uri.fromFile(source))), null)
    }

    private fun Phone.dictionary(vararg names: String) {
        val picked = names.map { name ->
            val file = File(context.cacheDir, name).also { f ->
                val fixture = File("src/test/resources/mdict/$name")
                if (fixture.isFile) fixture.copyTo(f, overwrite = true) else f.writeText(".def{color:red}")
            }
            Library.Picked(Uri.fromFile(file), name)
        }
        assertEquals(1, dictionaries.import(picked) { File(it.uri.path!!).inputStream() }.added.size)
    }

    private fun Phone.fill(): BookEntry {
        val entry = book("渡灯.txt", "第一章 渡口\n　　林月点了灯。\n")
        val chapter = library.content(entry).chapters[0]
        library.saveMarks(entry.id, Marks(listOf(Bookmark("b", 0, chapter.title, 1, 0, "记号", 1L))))
        library.saveProgress(entry.id, ReadingProgress(0, chapter.title, 1, 0, 2, TextAnchors.capture(chapter, 0, 2)))
        vocabulary.merge("""[{"word":"渡"}]""")
        stats.merge("""{"days":{"2026-10-23":{"ms":120000}}}""")
        works.create("沈默的稿子")
        prefs.importJson(JSONObject().put("dailyGoal", JSONObject().put("i", 45)).put("ttsRate", JSONObject().put("f", 1.5)))
        dictionary("v2_zlib_utf8.mdx", "v2_zlib_utf8.mdd", "style.css")
        dictionaries.setBuiltinEnabled(false)
        library.saveGlobalRules(listOf(ReplaceRule("本站广告")))
        fonts.import("楷体 新.ttf", fontFile.inputStream())
        offline = OfflineVoiceConfig(enabled = true, model = OfflineModels.MELO.id, voices = mapOf(OfflineModels.KOKORO.id to "5"))
        ai = AiConfig(enabled = true, keys = mapOf("deepseek" to "sk-main-secret"), speech = SpeechConfig(
            enabled = true, preset = "openai", baseUrl = "https://api.openai.com/v1", model = "gpt-4o-mini-tts", voice = "nova",
            instructions = "慢一点", keys = mapOf("openai" to "sk-voice-secret"),
        ))
        return entry
    }

    private fun entries(archive: ByteArray): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) out[(zip.nextEntry ?: break).name] = zip.readBytes()
        }
        return out
    }

    private fun zip(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test
    fun everyPartTravelsToANewPhone() {
        val entry = phone.fill()
        val (archive, report) = phone.backup()
        assertEquals(1, report.books)
        assertEquals("", report.note())
        wipe()
        val other = Phone()

        val restored = other.restore(archive)

        assertEquals(1, restored.books)
        assertEquals(emptyList<String>(), restored.failed)
        assertEquals(entry.title, other.library.list().single().title)
        assertEquals(2, other.library.list().single().progress?.charOffset)
        assertEquals(1, other.library.marks(entry.id).bookmarks.size)
        assertEquals(listOf("渡"), other.vocabulary.list().map { it.word })
        assertEquals(1, other.stats.days().size)
        assertEquals(listOf("沈默的稿子"), other.works.list().map { it.title })
        assertEquals(listOf(ReplaceRule("本站广告")), other.library.globalRules.read())
        assertEquals(45, other.prefs.settings().dailyGoal)
        assertEquals(1.5f, other.prefs.settings().ttsRate, 0f)
        assertFalse(other.dictionaries.settings().builtinEnabled)
        val dict = other.dictionaries.settings().dicts.single()
        assertEquals(listOf("style.css"), dict.loose)
        assertTrue(other.dictionaries.lookup("银行").imported.single().second.single().html.contains("金融机构"))
        assertTrue(other.dictionaries.resource(dict.id, "bank.png")!!.isNotEmpty())
        assertEquals(listOf("楷体 新.ttf"), other.fonts.list())
        assertArrayEquals(fontFile.readBytes(), other.fonts.file("楷体 新.ttf")!!.readBytes())
        assertEquals(phone.offline, other.offline)
        assertEquals("nova", other.ai.speech.voice)
        assertEquals("慢一点", other.ai.speech.instructions)
        // 收拾干净：没有剩下的暂存目录。
        listOf("books", "fonts", "dicts").forEach { dir -> assertEquals(dir, emptyList<String>(), File(files, dir).list()!!.filter { it.startsWith(".") }) }
    }

    /** 旧版本按名字认条目：老条目的名字、先后都不变，新的只加在后面或它不认识的名字里。 */
    @Test
    fun oldEntriesKeepTheirNamesAndPlaces() {
        val entry = phone.fill()
        val names = entries(phone.backup().first).keys.toList()
        val known = Regex("""lingyue-backup\.json|books/index\.json|data/(vocabulary|stats|writing)\.json|books/.*""")
        assertEquals(
            listOf("lingyue-backup.json", "books/index.json", "data/vocabulary.json", "data/stats.json", "data/writing.json",
                "books/${entry.id}/s0.txt", "books/${entry.id}/marks.json", "books/${entry.id}/progress.json"),
            names.filter { known.matches(it) },
        )
        assertEquals(setOf("data/voice.json", "data/text-rules.json", "dicts/dicts.json"), names.filterNot { known.matches(it) || it.count { c -> c == '/' } > 1 || it.startsWith("fonts/") }.toSet())
        val manifest = JSONObject(String(entries(phone.backup().first).getValue("lingyue-backup.json")))
        assertEquals(setOf("format", "createdAt", "settings"), manifest.keys().asSequence().toSet())
        assertEquals(1, manifest.getInt("format"))
    }

    /** 以前各版的备份：没有字体、词典、听书声音，更早的连附加数据都没有。照样恢复，本机有的不动。 */
    @Test
    fun oldBackupsRestoreAndLeaveNewerPartsAlone() {
        val entry = phone.fill()
        val new = entries(phone.backup().first)
        val v1 = new.filterKeys { it == "lingyue-backup.json" || it == "books/index.json" || it.endsWith("/s0.txt") }
        val v2 = new.filterKeys { !it.startsWith("fonts/") && !it.startsWith("dicts/") && it != "data/voice.json" && it != "data/text-rules.json" }
        for (old in listOf(v1, v2)) {
            phone.library.remove(entry.id)
            val voice = phone.offline
            val report = phone.restore(zip(old))
            assertEquals(1, report.books)
            assertEquals(emptyList<String>(), report.failed)
            assertEquals(entry.id, phone.library.list().single().id)
            assertEquals(1, phone.dictionaries.settings().dicts.size)
            assertEquals(1, phone.fonts.list().size)
            assertEquals(voice, phone.offline)
            assertEquals("nova", phone.ai.speech.voice)
        }
    }

    @Test
    fun secretsStayOnThePhone() {
        phone.fill()
        // 自己填的外网地址里可能写着密钥。
        phone.ai = phone.ai.copy(speech = phone.ai.speech.copy(preset = SpeechPresets.CUSTOM, baseUrl = "https://proxy.example.com/k-path-secret/v1"))
        val (archive, _) = phone.backup()
        entries(archive).forEach { (name, bytes) ->
            listOf("sk-main-secret", "sk-voice-secret", "k-path-secret").forEach { assertFalse(name, String(bytes, Charsets.ISO_8859_1).contains(it)) }
        }

        wipe()
        val fresh = Phone()
        val report = fresh.restore(archive)
        assertTrue(fresh.ai.speech.enabled)
        assertEquals("", fresh.ai.speech.baseUrl)
        // 总开关不因为恢复备份自己打开；要补什么说清楚。
        assertFalse(fresh.ai.enabled)
        assertTrue(report.message(), report.message().contains("AI 朗读的地址和密钥不在备份里，要重新填"))
        assertTrue(report.message(), report.message().contains("离线语音的模型不在备份里，要重新下载"))
    }

    @Test
    fun restoringVoiceKeepsLocalKeysAndAddress() {
        phone.fill()
        val (archive, _) = phone.backup()
        phone.ai = phone.ai.copy(speech = phone.ai.speech.copy(voice = "coral", enabled = false))
        phone.installed = setOf(OfflineModels.MELO.id)
        val report = phone.restore(archive)
        assertEquals("nova", phone.ai.speech.voice)
        assertEquals("sk-voice-secret", phone.ai.speech.apiKey)
        assertEquals("sk-main-secret", phone.ai.apiKey.ifEmpty { phone.ai.keys.values.first() })
        assertEquals(emptyList<String>(), report.notes)
        // 局域网里的地址照带，写着账号或参数的不带。
        fun address(url: String) = VoiceBackup.encode(OfflineVoiceConfig(), AiConfig(speech = SpeechConfig(preset = SpeechPresets.LOCAL, baseUrl = url)))
            .getJSONObject("speech").optString("baseUrl")
        assertEquals("http://192.168.1.9:8880/v1", address("http://192.168.1.9:8880/v1"))
        assertEquals("", address("http://me:pw@192.168.1.9:8880/v1"))
        assertEquals("", address("http://192.168.1.9:8880/v1?key=1"))
    }

    @Test
    fun oversizedFontsAndDictionariesAreLeftOutAndNamed() {
        phone.fill()
        phone.fonts.import("大字体.ttf", (fontFile.readBytes() + ByteArray(5000)).inputStream())
        phone.dictionary("v1_plain_utf16.mdx")
        val (archive, report) = Phone(fontLimit = 4000, dictLimit = 100_000).backup()
        assertTrue(report.note(), report.note().contains("字体 大字体.ttf 没有放进备份（超过"))
        assertTrue(report.note(), report.note().contains("词典《测试词典》没有放进备份（超过"))
        val names = entries(archive).keys
        assertTrue("fonts/楷体 新.ttf" in names)
        assertFalse("fonts/大字体.ttf" in names)
        assertTrue(names.any { it.endsWith("/v2_zlib_utf8.mdx") })
        assertFalse(names.any { it.endsWith("/v1_plain_utf16.mdx") })
        assertTrue(names.any { it.endsWith("/s0.txt") })

        // 恢复这头也守上限：别处来的大文件跳过，书和别的字体照常。
        val whole = phone.backup().first
        wipe()
        val small = Phone(fontLimit = 4000, dictLimit = 100_000)
        val restored = small.restore(whole)
        assertEquals(1, restored.books)
        assertEquals(listOf("楷体 新.ttf"), small.fonts.list())
        assertEquals(listOf("v2_zlib_utf8.mdx"), small.dictionaries.settings().dicts.map { it.mdx })
        assertTrue(restored.message(), restored.message().contains("字体 大字体.ttf（超过大小上限）") && restored.message().contains("词典《测试词典》（超过大小上限）"))
    }

    @Test
    fun automaticBackupsAndAFullDiskLeaveLargeFilesOut() {
        phone.fill()
        val (auto, autoReport) = phone.backup(large = false)
        assertEquals("", autoReport.note())
        assertTrue(entries(auto).keys.none { it.startsWith("fonts/") || it.startsWith("dicts/") && it != "dicts/dicts.json" })
        // 自动备份恢复到同一台手机：没带的词典和字体还在。
        val report = phone.restore(auto)
        assertEquals(emptyList<String>(), report.failed)
        assertEquals(1, phone.dictionaries.settings().dicts.size)
        assertEquals(1, phone.fonts.list().size)

        val (tight, tightReport) = phone.backup(freeSpace = 256L * 1024 * 1024 + 20_000)
        assertTrue(tightReport.note(), tightReport.note().contains("存储空间不够，词典没有放进备份"))
        assertTrue(entries(tight).keys.any { it.endsWith("/s0.txt") })
    }

    @Test
    fun pathsOutsideTheUnpackFolderAreNeverWritten() {
        val entry = phone.fill()
        val good = entries(phone.backup().first)
        val font = fontFile.readBytes()
        val evil = listOf(
            "fonts/../../evil.ttf", "fonts/..", "fonts/a/b.ttf", "fonts/..\\evil.ttf", "fonts/.hidden.ttf", "/fonts/x.ttf",
            "dicts/../evil.mdx", "dicts/builtin/cedict.tsv", "dicts/${"0".repeat(8)}-0000-0000-0000-${"0".repeat(12)}/../../x", "books/${entry.id}/../../evil",
            "data/../evil.json",
        ).associateWith { font }
        wipe()
        val other = Phone()
        val before = files.walkTopDown().map { it.path }.toSet()
        val report = other.restore(zip(good + evil))
        assertEquals(1, report.books)
        assertEquals(listOf("楷体 新.ttf"), other.fonts.list())
        val added = files.walkTopDown().map { it.path }.toSet() - before
        assertTrue(added.toString(), added.none { "evil" in it || "hidden" in it })
        assertNull(File(files, "dicts/builtin/cedict.tsv").takeIf { it.isFile })
        assertTrue(files.parentFile!!.walkTopDown().none { it.name.startsWith("evil") })
    }

    @Test
    fun aDamagedDictionaryOrFontOnlyLosesItself() {
        phone.fill()
        val packed = entries(phone.backup().first)
        val broken = packed.mapValues { (name, bytes) ->
            when {
                name.endsWith(".mdx") -> bytes.copyOf(bytes.size / 2)
                name == "data/voice.json" -> "{".toByteArray()
                else -> bytes
            }
        } + ("fonts/假的.ttf" to "这不是字体，只是改了名字".toByteArray())
        val report = phone.restore(zip(broken))
        assertEquals(1, report.books)
        assertTrue(report.failed.toString(), report.failed.any { it.startsWith("词典《测试词典》") })
        assertTrue(report.failed.toString(), report.failed.any { it.startsWith("听书声音") })
        assertTrue(report.failed.toString(), report.failed.any { it.contains("假的.ttf") })
        // 本机原来那本还在、还能查；好的字体照常。
        assertEquals(1, phone.dictionaries.lookup("银行").imported.size)
        assertEquals(listOf("楷体 新.ttf"), phone.fonts.list())
    }

    /** 书换不上时别的一样都不动：词典、字体、设置都是原样。 */
    @Test
    fun nothingChangesWhenTheBooksCannotBeRestored() {
        phone.fill()
        val broken = entries(phone.backup().first).filterKeys { !it.endsWith("/s0.txt") }
        wipe()
        val other = Phone()
        assertTrue(runCatching { other.restore(zip(broken)) }.isFailure)
        assertEquals(0, other.library.list().size)
        assertEquals(0, other.dictionaries.settings().dicts.size)
        assertEquals(0, other.fonts.list().size)
        assertEquals(0, other.vocabulary.list().size)
        assertEquals(OfflineVoiceConfig(), other.offline)
    }

    /** 清理临时目录不能把正在解包的备份删掉；上次被杀留下的才清。 */
    @Test
    fun cleaningUpSkipsTheBackupBeingUnpacked() {
        val stale = File(files, "books/.unpack-stale").apply { mkdirs() }
        phone.library.backupRoom.unpack { dir ->
            File(dir, "x").writeText("1")
            phone.library.cleanUpLeftovers()
            assertTrue(File(dir, "x").isFile)
            assertFalse(stale.exists())
        }
        assertTrue(File(files, "books").list()!!.none { it.startsWith(".unpack-") })
    }

    /** 换字体、换词典到一半被杀：每一步重开都是整组旧的或整组新的。 */
    @Test
    fun fontAndDictionarySwapsRecoverFromDeathAtEveryStep() {
        phone.fill()
        val archive = phone.backup().first
        // 本机的是另一份：同名字体内容不同，词典是另一本。
        wipe()
        phone = Phone()
        phone.fonts.import("楷体 新.ttf", (fontFile.readBytes() + 1).inputStream())
        phone.fonts.import("老字体.ttf", fontFile.inputStream())
        phone.dictionary("v1_plain_utf16.mdx")
        data class Look(val fonts: Map<String, Long>, val dicts: List<String>)
        fun look(): Look {
            val fonts = FontStore(File(files, "fonts"))
            val dicts = Dictionaries(context)
            // 列着的每一本都要真的查得到。
            assertEquals(dicts.settings().dicts.size, dicts.lookup("银行").imported.size)
            return Look(fonts.list().associateWith { fonts.file(it)!!.length() }, dicts.settings().dicts.map { it.mdx })
        }
        val before = look()
        val snapshots = File(context.cacheDir, "part-steps").apply { deleteRecursively() }
        val steps = mutableListOf<Pair<String, String>>()
        fun watch(name: String): (String) -> Unit = { step ->
            listOf("fonts", "dicts").forEach { File(files, it).copyRecursively(File(snapshots, "${steps.size}/$it")) }
            steps += name to step
        }
        phone.fonts.swaps.onStep = watch("fonts")
        phone.dictionaries.swaps.onStep = watch("dicts")
        assertEquals(emptyList<String>(), phone.restore(archive).failed)
        val after = look()
        assertEquals(listOf("v2_zlib_utf8.mdx", "v1_plain_utf16.mdx"), after.dicts)
        assertEquals(setOf("楷体 新.ttf", "老字体.ttf"), after.fonts.keys)
        val committed = steps.mapIndexedNotNull { i, (name, step) -> if (step == StagedSwaps.COMMITTED) name to i else null }.toMap()
        assertEquals(setOf("fonts", "dicts"), committed.keys)
        steps.indices.forEach { i ->
            listOf("fonts", "dicts").forEach { File(files, it).deleteRecursively(); File(snapshots, "$i/$it").copyRecursively(File(files, it)) }
            val now = look()
            assertEquals("${steps[i]}", if (i < committed.getValue("fonts")) before.fonts else after.fonts, now.fonts)
            assertEquals("${steps[i]}", if (i < committed.getValue("dicts")) before.dicts else after.dicts, now.dicts)
            assertTrue(File(files, "fonts").list()!!.none { it.startsWith(".") })
        }
    }

    @Test
    fun aFailedFontOrDictionarySwapPutsTheOldOnesBack() {
        phone.fill()
        val archive = phone.backup().first
        phone.dictionaries.settings().dicts.forEach { phone.dictionaries.remove(it.id) }
        phone.fonts.import("楷体 新.ttf", (fontFile.readBytes() + 1).inputStream())
        phone.fonts.swaps.onStep = { if (it == "indexed") throw IOException("磁盘满了") }
        phone.dictionaries.swaps.onStep = { if (it == "indexed") throw IOException("磁盘满了") }
        val report = phone.restore(archive)
        assertEquals(1, report.books)
        assertEquals(2, report.failed.size)
        assertEquals(fontFile.length() + 1, phone.fonts.file("楷体 新.ttf")!!.length())
        assertEquals(0, phone.dictionaries.settings().dicts.size)
        phone.fonts.swaps.onStep = {}
        phone.dictionaries.swaps.onStep = {}
        assertEquals(emptyList<String>(), phone.restore(archive).failed)
        assertEquals(fontFile.length(), phone.fonts.file("楷体 新.ttf")!!.length())
        assertEquals(1, phone.dictionaries.settings().dicts.size)
    }

    /** 恢复同一份备份两次、或本机已另外导入过同一本词典：不出现两本。 */
    @Test
    fun restoringTwiceDoesNotDuplicateDictionaries() {
        phone.fill()
        val archive = phone.backup().first
        phone.restore(archive)
        assertEquals(1, phone.dictionaries.settings().dicts.size)
        phone.dictionaries.settings().dicts.forEach { phone.dictionaries.remove(it.id) }
        phone.dictionary("v2_zlib_utf8.mdx", "v2_zlib_utf8.mdd", "style.css")
        val local = phone.dictionaries.settings().dicts.single().id
        phone.restore(archive)
        assertEquals(listOf(local), phone.dictionaries.settings().dicts.map { it.id })
    }

    /** 打包到一半，后面那本的规则被清掉、AI 数据被删掉（它们可有可无）：备份照样做完，不整份失败。 */
    @Test
    fun filesRemovedWhilePackingDoNotFailTheBackup() {
        phone.book("甲.txt", "第一章 渡口\n　　林月点了灯。\n")
        val second = phone.book("乙.txt", "第一章 渡口\n　　沈默来了。\n")
        phone.library.saveRules(second, TextRules(listOf(ReplaceRule("广告"))))
        val rules = phone.library.bookFile(second.id, "rules.json")
        assertTrue(rules.isFile)
        val out = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                super.write(b, off, len)
                rules.delete()
            }
        }
        assertEquals(2, phone.service.backup(out, large = false).books)
        assertEquals(setOf("books/${second.id}/s0.txt"), entries(out.toByteArray()).keys.filter { second.id in it }.toSet())
    }

    /** 刷新正把旧书挪开、新书还没就位的那一瞬间开始自动备份：等它换完再看，不当作“来源文件缺失”。 */
    @Test
    fun backingUpWhileABookIsBeingSwappedWaitsForIt() {
        val book = phone.book("渡灯.txt", "第一章 渡口\n　　林月点了灯。\n")
        phone.library.saveMarks(book.id, Marks(listOf(Bookmark("b", 0, "第一章 渡口", 1, 0, "记号", 1L))))
        File(context.cacheDir, "渡灯.txt").writeText("第一章 渡口\n　　顾长风回来了。\n")
        var archive: Result<ByteArray>? = null
        val backup = Thread { archive = runCatching { phone.backup(large = false).first } }
        phone.library.swaps.onStep = { step ->
            if (step.startsWith("moved-old")) {
                backup.start()
                backup.join(500)
            }
        }
        assertEquals(1, phone.library.refresh(book).changed)
        backup.join()
        val packed = entries(archive!!.getOrThrow())
        assertTrue("顾长风" in packed.getValue("books/${book.id}/s0.txt").decodeToString())
        assertTrue("books/${book.id}/marks.json" in packed)
    }

    /** 打包途中把后面那本整本删了：只少那一本，说明白；这份备份照样恢复得了。来源文件自己丢了的仍算失败。 */
    @Test
    fun aBookRemovedWhilePackingIsLeftOutAndNamed() {
        val kept = phone.book("甲.txt", "第一章 渡口\n　　林月点了灯。\n")
        val removed = phone.book("乙.txt", "第一章 渡口\n　　沈默来了。\n")
        val out = object : ByteArrayOutputStream() {
            var hit = false
            override fun write(b: ByteArray, off: Int, len: Int) {
                super.write(b, off, len)
                if (!hit) { hit = true; phone.library.remove(removed.id) }
            }
        }
        val report = phone.service.backup(out, large = false)
        assertEquals(1, report.books)
        assertEquals("；《乙》在备份途中被删掉，没有放进备份", report.note())
        val restored = phone.service.restore(out.toByteArray().inputStream())
        assertEquals(1, restored.books)
        assertEquals(listOf("乙"), restored.skippedTitles)
        assertEquals(listOf(kept.id), phone.library.list().map { it.id })

        val source = phone.library.bookFile(kept.id, "s0.txt")
        val broken = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) {
                super.write(b, off, len)
                source.delete()
            }
        }
        assertTrue(runCatching { phone.service.backup(broken, large = false) }.isFailure)
    }
}
