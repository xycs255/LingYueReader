package com.xycs.lingyuereader.data

import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * 中文文本先识别 BOM 和常见的无 BOM UTF-16，再严格尝试 UTF-8、GB18030（兼容 GBK）定编码。
 *
 * 编码定下后对个别坏字节宽容：网上流传的 TXT 常有截断的末字节、旧 DOS 文件末尾的 Ctrl-Z、夹杂的控制字符，
 * 这些书原本能读，不能因为一两个字节整本打不开。坏字节显示为 U+FFFD，控制字符去掉。
 * 只有坏得多（超过百分之一）或根本没有正文时才报错，这时多半不是文本文件或编码猜错了。
 *
 * 全程流式：定编码是把来源从头扫几遍、不留解码结果，读的时候一段一段解。
 * 几十 MB 的 TXT 不必同时在内存里放着原始字节、整本文字和去掉控制字符的又一份。
 */
object TextDecoder {
    private val gb18030 = Charset.forName("GB18030")

    /** 能从头反复读的来源：文件，或已在内存里的字节。 */
    class Source private constructor(val size: Long, private val start: () -> InputStream) {
        constructor(file: File) : this(file.length(), { file.inputStream() })
        constructor(bytes: ByteArray) : this(bytes.size.toLong(), { bytes.inputStream() })

        /** 小来源（EPUB 里一章一个文件）不必每遍都开整块缓冲。 */
        val buffer: Int = size.coerceIn(1024L, 64L * 1024).toInt()

        fun open(): InputStream = start()
    }

    /** 定下的编码：[offset] 是要跳过的 BOM，[error] 是坏得太多时的说法。 */
    private class Encoding(val charset: Charset, val offset: Int, val error: String)

    fun decode(bytes: ByteArray): String = decode(Source(bytes))

    /** 整份解成一个字符串。要整本文字一起处理（跨行的净化正则、Markdown）时用；能按行来的用 [readLines]。 */
    fun decode(source: Source): String = read(source) { reader ->
        // 一个字至少占一个字节，中文多是两三个：按三分之一起步，少倒腾几次。
        val out = StringBuilder((source.size / 3).coerceIn(16, Int.MAX_VALUE / 4L).toInt())
        val buffer = CharArray(source.buffer)
        while (true) {
            val count = reader.read(buffer, 0, buffer.size)
            if (count < 0) break
            out.append(buffer, 0, count)
        }
        out.toString()
    }

    fun <T> readLines(file: File, block: (Sequence<String>) -> T): T = readLines(Source(file), block)

    /**
     * 逐行交给 [block]，结果和 [decode] 之后按行拆开一样。坏得太多要读完才知道：[block] 做完了才会抛出。
     * [block] 没读完就返回时，剩下的不再检查。
     */
    fun <T> readLines(source: Source, block: (Sequence<String>) -> T): T = read(source) { reader ->
        BufferedReader(reader, source.buffer).let { lines -> block(generateSequence { lines.readLine() }) }
    }

    private fun <T> read(source: Source, block: (Reader) -> T): T {
        val encoding = detect(source)
        return reader(source, encoding.charset, encoding.offset, CodingErrorAction.REPLACE).use { block(CleanReader(it, encoding.error, source.buffer)) }
    }

    private fun detect(source: Source): Encoding {
        val head = source.open().use { input -> ByteArray(3).let { it.copyOf(fill(input, it)) } }
        val known = when {
            head.startsWith(0xEF, 0xBB, 0xBF) -> Charsets.UTF_8 to 3
            head.startsWith(0xFF, 0xFE) -> Charsets.UTF_16LE to 2
            head.startsWith(0xFE, 0xFF) -> Charsets.UTF_16BE to 2
            else -> bomlessUtf16(source)?.let { it to 0 }
        }
        if (known != null) return Encoding(known.first, known.second, "${known.first.name()} 文本编码损坏")

        // 先严格试 UTF-8、再试 GB18030 定编码。都有坏字节时：UTF-8 只坏了零星几处就按 UTF-8
        // （GB18030 几乎什么字节都能拼出字来，拿它的坏字数比不可靠），否则取坏得少的那种。
        val charset = when {
            decodes(source, Charsets.UTF_8) -> Charsets.UTF_8
            decodes(source, gb18030) -> big5Instead(source) ?: gb18030
            else -> {
                val (utf8Bad, utf8Length) = damage(source, Charsets.UTF_8)
                if (utf8Bad * 100 <= utf8Length) Charsets.UTF_8
                else gb18030.takeIf { damage(source, it).first < utf8Bad } ?: Charsets.UTF_8
            }
        }
        return Encoding(charset, 0, "文本编码无法识别或文件已损坏")
    }

    /** 读满 [buffer] 或读到头，返回读了多少。 */
    private fun fill(input: InputStream, buffer: ByteArray): Int {
        var size = 0
        while (size < buffer.size) {
            val count = input.read(buffer, size, buffer.size - size)
            if (count < 0) break
            size += count
        }
        return size
    }

    private fun reader(source: Source, charset: Charset, offset: Int, action: CodingErrorAction): InputStreamReader {
        val input = source.open().buffered(source.buffer)
        repeat(offset) { input.read() }
        return InputStreamReader(input, charset.newDecoder().onMalformedInput(action).onUnmappableCharacter(action))
    }

    /** 整份严格解码一遍，只看能不能通过，不保留结果。 */
    private fun decodes(source: Source, charset: Charset): Boolean = try {
        reader(source, charset, 0, CodingErrorAction.REPORT).use { reader ->
            val buffer = CharArray(source.buffer)
            while (reader.read(buffer) >= 0) { /* 只看解不解得通 */ }
        }
        true
    } catch (_: CharacterCodingException) {
        false
    }

    /** 宽容解码一遍，返回坏字数和总字数。 */
    private fun damage(source: Source, charset: Charset): Pair<Long, Long> =
        reader(source, charset, 0, CodingErrorAction.REPLACE).use { reader ->
            val buffer = CharArray(source.buffer)
            var bad = 0L
            var length = 0L
            while (true) {
                val count = reader.read(buffer)
                if (count < 0) break
                length += count
                for (i in 0 until count) if (buffer[i] == '\uFFFD') bad++
            }
            bad to length
        }

    /** 判断 Big5 时看开头多少字节。 */
    private const val SAMPLE_BYTES = 64 * 1024

    private val big5: Charset? = listOf("Big5-HKSCS", "Big5").firstNotNullOfOrNull { runCatching { Charset.forName(it) }.getOrNull() }

    /**
     * 繁体书常用 Big5 编码，而 Big5 的字节在 GB18030 里几乎总能“解码成功”，只是成了一堆生僻字和符号。
     * 两种都解得通时，比一比开头一段哪种解出的常用字多（繁简常用字都算）。按 Big5 读明显更像正常中文时返回它。
     */
    private fun big5Instead(source: Source): Charset? {
        val charset = big5 ?: return null
        val sample = source.open().use { input -> ByteArray(minOf(SAMPLE_BYTES.toLong(), source.size).toInt()).let { it.copyOf(fill(input, it)) } }
        val b5 = reader(Source(sample), charset, 0, CodingErrorAction.REPLACE).use { it.readText() }
        // GB18030 取同样多的字来比。
        val gb = reader(source, gb18030, 0, CodingErrorAction.REPLACE).use { reader ->
            val buffer = CharArray(b5.length)
            var size = 0
            while (size < buffer.size) {
                val count = reader.read(buffer, size, buffer.size - size)
                if (count < 0) break
                size += count
            }
            String(buffer, 0, size)
        }
        val b5Score = commonScore(b5)
        return charset.takeIf { b5Score > commonScore(gb) * 2 && b5Score >= 20 }
    }

    /** 常用字（简体和繁体写法都在内）出现的次数。 */
    private fun commonScore(text: String): Int = text.count { it in COMMON }

    private val COMMON: Set<Char> = (
        "的一是不了在人有我他这個个们們中来來上大为為和国國地到以说說时時要就出会會可也你对對生能而子那得于於着著下自之年过過发發后後作里裡用道行所然家种種事成方多经經么麼去法学學如都同现現当當没沒动動面起看定天分还還进進好小部其些主样樣理心她本前开開但因只从從想实實日" +
            "者意无無力它与與长長把机機十民第公此已工使情明性知全三又关關点點正业業外将將两兩高间間由问問很最重并並物手应應战戰向头頭文体體政美相见見被利什二等产產或新己制身果加西月话話合回特代内內信表化老给給世位次度门門任常先海通教儿兒原东東声聲提立及比员員解水名真论論处處走义義各入几幾口认認条條平系气氣题題活更别別打女变變四神总總何电電数數安少报報才结結反受目太量再感建务務做接必场場件计計管期市直德资資命山金指许許统統区區保至队隊形社便空决決治展马馬科司五基眼书書非则則听聽白却界达達光放强強即像难難且权權思王象完设設式色路记記南品住告类類求据據程北边邊死张張该該交规規万萬取拉格望觉覺术術领領共确確传傳师師观觀清今切院让讓识識候带帶导導争爭运運笑飞飛风風步改收根干造言联聯持组組每济濟车車亲親极極林服快办辦议議往元英士证證近失转轉夫令准始怎呢存未远遠叫台单單影具罗羅字爱愛击擊流备備兵连連调調深商算质質团團集百需价價花党黨华華城石级級整府离離况況" +
            "，。“”「」？！"
        ).toSet()

    /**
     * 边读边去掉控制字符（换行、回车、制表、换页除外），读到头时查坏了多少。末尾的 NUL、Ctrl-Z 填充不算损坏；
     * 其余控制字符和 U+FFFD 超过全文百分之一，或去掉后没剩下可读的字，就当作不是文本、报 [error]。
     */
    private class CleanReader(private val input: Reader, private val error: String, size: Int) : Reader() {
        private val chunk = CharArray(size)
        private var at = 0
        private var end = 0
        private var bad = 0L
        private var length = 0L

        /** 还不知道是不是末尾填充的 NUL、Ctrl-Z：后面又有字才算进去。 */
        private var padding = 0L
        private var readable = false
        private var finished = false

        override fun read(buffer: CharArray, offset: Int, count: Int): Int {
            if (count == 0) return 0
            var written = 0
            while (written < count) {
                if (at == end) {
                    // 已经有字可以交了就先交，不为凑满再去读。
                    if (written > 0) break
                    if (finished) return -1
                    end = input.read(chunk, 0, chunk.size)
                    at = 0
                    if (end < 0) {
                        end = 0
                        finished = true
                        verify()
                        return -1
                    }
                }
                val c = chunk[at++]
                if (c == '\u0000' || c == '\u001A') {
                    padding++
                    continue
                }
                bad += padding
                length += padding + 1
                padding = 0
                if ((c < ' ' && c != '\n' && c != '\r' && c != '\t' && c != '\u000C') || c in '\u007F'..'\u009F') {
                    bad++
                    continue
                }
                if (c == '\uFFFD') bad++ else if (!readable && !c.isWhitespace()) readable = true
                buffer[offset + written++] = c
            }
            return written
        }

        private fun verify() {
            require(bad * 100 <= length) { if (bad == 0L) error else "$error（$bad 处损坏）" }
            require(bad == 0L || readable) { error }
        }

        override fun close() = input.close()
    }

    /** 按双字节边界寻找换行与空格；普通中文 UTF-16 的汉字字节本身很少是零。 */
    private fun bomlessUtf16(source: Source): Charset? {
        if (source.size < 8 || source.size % 2 != 0L) return null
        var zeros = 0L
        var little = 0L
        var big = 0L
        source.open().use { input ->
            // 缓冲是偶数长、每次读满：一对字节不会被拆到两次里。
            val buffer = ByteArray(source.buffer and 1.inv())
            while (true) {
                val count = fill(input, buffer)
                for (i in 0 until count - 1 step 2) {
                    val first = buffer[i].toInt() and 0xFF
                    val second = buffer[i + 1].toInt() and 0xFF
                    if (first == 0) zeros++
                    if (second == 0) zeros++
                    if ((second == 0 && first.isAsciiSpacing()) || (first == 0 && second == 0x30)) little++
                    if ((first == 0 && second.isAsciiSpacing()) || (first == 0x30 && second == 0)) big++
                }
                if (count < buffer.size) break
            }
        }
        return when {
            zeros < 2 -> null
            little >= 2 && little >= big * 2 + 1 -> Charsets.UTF_16LE
            big >= 2 && big >= little * 2 + 1 -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun ByteArray.startsWith(vararg prefix: Int): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }

    private fun Int.isAsciiSpacing(): Boolean = this == 9 || this == 10 || this == 13 || this == 32
}
