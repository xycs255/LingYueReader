package com.xycs.lingyuereader.data

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlin.random.Random

/** TXT 流式解码、分章，和以前整份读进内存的做法（[WholeFileDecoder]，原样留在这里对照）逐字一样。 */
class TextStreamingTest {
    @get:Rule val tmp = TemporaryFolder()

    private val novel = buildString {
        append("《渡灯》\r\n作者的话：灯要自己点。\r\n\r\n")
        repeat(60) { i ->
            append("第${i + 1}章 渡口的第${i + 1}夜\r\n")
            repeat(12) { k -> append("　　林月说：“沈默，你听见了吗？”老周在船头点了第${k}盏灯，雨下了一整夜，广告请访问某某网。\n\n") }
            append("【番外】杜娘\r　　顾长风没有回来。\r")
        }
    }
    private val traditional = "第一章 渡口\n　　這個時候，林月說：「沈默，你還沒有來。」老周點了燈，船頭的風從河面上過來，她對著燈看了很長時間。\n".repeat(300)

    private fun samples(): Map<String, ByteArray> {
        val gb = Charset.forName("GB18030")
        val out = LinkedHashMap<String, ByteArray>()
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        out["utf8"] = novel.toByteArray()
        out["utf8 bom"] = bom + novel.toByteArray()
        out["gbk"] = novel.toByteArray(gb)
        out["big5"] = traditional.toByteArray(Charset.forName("Big5"))
        out["big5 as utf8"] = traditional.toByteArray()
        out["big5 as gbk"] = traditional.toByteArray(gb)
        out["utf16le bom"] = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + novel.toByteArray(Charsets.UTF_16LE)
        out["utf16be bom"] = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + novel.toByteArray(Charsets.UTF_16BE)
        out["utf16le"] = novel.toByteArray(Charsets.UTF_16LE)
        out["utf16be"] = novel.toByteArray(Charsets.UTF_16BE)
        // 换行只在 64 KB 之后才有：以前逐行读的那条路只看开头，认不出来。
        out["utf16 late break"] = ("林月点了灯".repeat(8000) + "\n第一章 起\n沈默来了 \n").toByteArray(Charsets.UTF_16LE)
        out["emoji"] = "第一章 起\n灯🏮亮了𠮷\n".repeat(9000).toByteArray()
        out["emoji gb"] = "第一章 起\n灯🏮亮了𠮷\n".repeat(9000).toByteArray(gb)
        out["empty"] = ByteArray(0)
        out["blank"] = " \n\n".toByteArray()
        out["one byte"] = byteArrayOf(0xB5.toByte())
        out["zeros"] = ByteArray(100)
        out["binary"] = Random(1).nextBytes(70_000)
        val base = listOf("utf8", "utf8 bom", "gbk", "big5", "utf16le", "utf16be bom").associateWith { out.getValue(it) }
        val random = Random(7)
        base.forEach { (name, bytes) ->
            out["$name cut"] = bytes.copyOf(bytes.size - 1)
            out["$name padded"] = bytes + ByteArray(2000) + byteArrayOf(0x1A, 0x1A)
            out["$name nul before last break"] = bytes + "\u0000\u0000\n".toByteArray()
            for (percent in listOf(0.01, 0.2, 0.9, 1.1, 3.0, 20.0)) {
                out["$name $percent% broken"] = bytes.copyOf().also { b ->
                    repeat((b.size * percent / 100).toInt().coerceAtLeast(1)) { b[random.nextInt(b.size)] = random.nextInt(256).toByte() }
                }
                out["$name $percent% control"] = bytes.copyOf().also { b ->
                    repeat((b.size * percent / 100).toInt().coerceAtLeast(1)) { b[random.nextInt(b.size)] = random.nextInt(32).toByte() }
                }
            }
        }
        return out
    }

    private fun <T> outcome(block: () -> T): String = runCatching(block).fold({ "$it" }, { "失败：${it.message}" })

    private fun look(chapters: List<Chapter>) = chapters.joinToString("\n\n") { c -> "${c.title}|${c.number}|${c.part}|${c.charCount}\n" + c.blocks.joinToString("\n") }

    @Test
    fun decodingMatchesTheWholeFileVersion() {
        samples().forEach { (name, bytes) ->
            val expected = outcome { WholeFileDecoder.decode(bytes) }
            assertTrue(name, expected == outcome { TextDecoder.decode(bytes) })
            val file = tmp.newFile().apply { writeBytes(bytes) }
            assertTrue("$name 文件", expected == outcome { TextDecoder.decode(TextDecoder.Source(file)) })
            // 逐行读只差文末那个空行。
            val lines = outcome { TextDecoder.readLines(file) { it.toList() } }
            assertTrue("$name 逐行", outcome { WholeFileDecoder.decode(bytes).lines().let { if (it.last().isEmpty()) it.dropLast(1) else it } } == lines)
            file.delete()
        }
    }

    @Test
    fun chaptersMatchTheWholeFileVersion() {
        val rules = listOf(
            TextRules(),
            TextRules(listOf(ReplaceRule("广告请访问某某网"), ReplaceRule("老周", "周老"), ReplaceRule("灯", enabled = false))),
            // 替换出换行、跨行的正则：得拿整本来做。
            TextRules(listOf(ReplaceRule("广告", "\n广告\n"))),
            TextRules(listOf(ReplaceRule("""[。，]?广告.*$""", regex = true), ReplaceRule("\n\n　　", "")) ),
            TextRules(toc = """^【.+】"""),
            TextRules(listOf(ReplaceRule("第")), toc = """^\d+章"""),
            TextRules(toc = "(写错"),
        )
        samples().forEach { (name, bytes) ->
            val file = tmp.newFile().apply { writeBytes(bytes) }
            rules.forEachIndexed { i, r ->
                val old = outcome { r.clean(WholeFileDecoder.decode(bytes)).let { text -> look(TxtParser.parse(text, r.titleMatcher(text))) } }
                val new = outcome { look(BookParser.parse(listOf(BookParser.SourceBytes("渡灯.txt", file)), r).chapters) }
                assertTrue("$name 规则 $i", old == new)
            }
            file.delete()
        }
    }
}

/** 流式之前的实现：整份字节、整本文字都在内存里。只用来对照，不改。 */
private object WholeFileDecoder {
    private val gb18030 = Charset.forName("GB18030")

    fun decode(bytes: ByteArray): String {
        val known = when {
            bytes.startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            bytes.startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            bytes.startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> bomlessUtf16(bytes)?.let { it to 0 }
        }
        if (known != null) {
            val (charset, offset) = known
            return validate(lenientDecode(bytes, charset, offset), "${charset.name()} 文本编码损坏")
        }

        // 先严格试 UTF-8、再试 GB18030 定编码。都有坏字节时：UTF-8 只坏了零星几处就按 UTF-8
        // （GB18030 几乎什么字节都能拼出字来，拿它的坏字数比不可靠），否则取坏得少的那种。
        val text = try {
            strictDecode(bytes, Charsets.UTF_8)
        } catch (_: CharacterCodingException) {
            try {
                strictDecode(bytes, gb18030).let { gb -> big5Instead(bytes, gb) ?: gb }
            } catch (_: CharacterCodingException) {
                val utf8 = lenientDecode(bytes, Charsets.UTF_8)
                val utf8Bad = utf8.count { it == '\uFFFD' }
                if (utf8Bad * 100 <= utf8.length) utf8
                else lenientDecode(bytes, gb18030).takeIf { gb -> gb.count { it == '\uFFFD' } < utf8Bad } ?: utf8
            }
        }
        return validate(text, "文本编码无法识别或文件已损坏")
    }

    private val big5: Charset? = listOf("Big5-HKSCS", "Big5").firstNotNullOfOrNull { runCatching { Charset.forName(it) }.getOrNull() }

    /**
     * 繁体书常用 Big5 编码，而 Big5 的字节在 GB18030 里几乎总能“解码成功”，只是成了一堆生僻字和符号。
     * 两种都解得通时，比一比哪种解出的常用字多（繁简常用字都算）。按 Big5 读明显更像正常中文时返回它。
     */
    private fun big5Instead(bytes: ByteArray, gb: String): String? {
        val charset = big5 ?: return null
        val sample = bytes.copyOf(minOf(bytes.size, 64 * 1024))
        val b5 = runCatching { lenientDecode(sample, charset) }.getOrNull() ?: return null
        val gbScore = commonScore(gb.take(b5.length))
        val b5Score = commonScore(b5)
        if (b5Score <= gbScore * 2 || b5Score < 20) return null
        return runCatching { strictDecode(bytes, charset) }.getOrNull() ?: lenientDecode(bytes, charset)
    }

    /** 常用字（简体和繁体写法都在内）出现的次数。 */
    private fun commonScore(text: String): Int = text.count { it in COMMON }

    private val COMMON: Set<Char> = (
        "的一是不了在人有我他这個个们們中来來上大为為和国國地到以说說时時要就出会會可也你对對生能而子那得于於着著下自之年过過发發后後作里裡用道行所然家种種事成方多经經么麼去法学學如都同现現当當没沒动動面起看定天分还還进進好小部其些主样樣理心她本前开開但因只从從想实實日" +
            "者意无無力它与與长長把机機十民第公此已工使情明性知全三又关關点點正业業外将將两兩高间間由问問很最重并並物手应應战戰向头頭文体體政美相见見被利什二等产產或新己制身果加西月话話合回特代内內信表化老给給世位次度门門任常先海通教儿兒原东東声聲提立及比员員解水名真论論处處走义義各入几幾口认認条條平系气氣题題活更别別打女变變四神总總何电電数數安少报報才结結反受目太量再感建务務做接必场場件计計管期市直德资資命山金指许許统統区區保至队隊形社便空决決治展马馬科司五基眼书書非则則听聽白却界达達光放强強即像难難且权權思王象完设設式色路记記南品住告类類求据據程北边邊死张張该該交规規万萬取拉格望觉覺术術领領共确確传傳师師观觀清今切院让讓识識候带帶导導争爭运運笑飞飛风風步改收根干造言联聯持组組每济濟车車亲親极極林服快办辦议議往元英士证證近失转轉夫令准始怎呢存未远遠叫台单單影具罗羅字爱愛击擊流备備兵连連调調深商算质質团團集百需价價花党黨华華城石级級整府离離况況" +
            "，。“”「」？！"
        ).toSet()

    private fun strictDecode(bytes: ByteArray, charset: Charset, offset: Int = 0): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            .toString()

    private fun lenientDecode(bytes: ByteArray, charset: Charset, offset: Int = 0): String =
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            .toString()

    /**
     * 去掉控制字符（换行、回车、制表、换页除外）。末尾的 NUL、Ctrl-Z 填充不算损坏；
     * 其余控制字符和 U+FFFD 超过全文百分之一，或去掉后没剩下可读的字，就当作不是文本、报 [error]。
     */
    private fun validate(text: String, error: String): String {
        val body = text.trimEnd('\u0000', '\u001A')
        var bad = 0
        val cleaned = StringBuilder(body.length)
        for (c in body) {
            if ((c < ' ' && c != '\n' && c != '\r' && c != '\t' && c != '\u000C') || c in '\u007F'..'\u009F') {
                bad++
                continue
            }
            if (c == '\uFFFD') bad++
            cleaned.append(c)
        }
        require(bad * 100 <= body.length) { if (bad == 0) error else "$error（$bad 处损坏）" }
        require(bad == 0 || cleaned.any { !it.isWhitespace() && it != '\uFFFD' }) { error }
        return cleaned.toString()
    }

    /** 按双字节边界寻找换行与空格；普通中文 UTF-16 的汉字字节本身很少是零。 */
    private fun bomlessUtf16(bytes: ByteArray): Charset? {
        if (bytes.size < 8 || bytes.size % 2 != 0 || bytes.count { it == 0.toByte() } < 2) return null
        var little = 0
        var big = 0
        for (i in bytes.indices step 2) {
            val first = bytes[i].toInt() and 0xFF
            val second = bytes[i + 1].toInt() and 0xFF
            if ((second == 0 && first.isAsciiSpacing()) || (first == 0 && second == 0x30)) little++
            if ((first == 0 && second.isAsciiSpacing()) || (first == 0x30 && second == 0)) big++
        }
        return when {
            little >= 2 && little >= big * 2 + 1 -> Charsets.UTF_16LE
            big >= 2 && big >= little * 2 + 1 -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }

    private fun Int.isAsciiSpacing(): Boolean = this == 9 || this == 10 || this == 13 || this == 32
}
