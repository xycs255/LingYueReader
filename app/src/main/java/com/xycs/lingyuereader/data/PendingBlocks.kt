package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject

/** 待收块的状态：AI 还在写、写完了等作者收、没写成。 */
enum class BlockState(val json: String) {
    WRITING("writing"), READY("ready"), FAILED("failed");

    companion object {
        fun of(raw: String): BlockState = entries.firstOrNull { it.json == raw } ?: throw IllegalArgumentException("待收块状态无效：$raw")
    }
}

/**
 * 待收块挂在正文的哪里：[before] 是那一处前面的 [PendingBlocks.CONTEXT] 个字，[after] 是后面的，[offset] 是当时的位置。
 * 正文里不放占位符：正文怎么改，都按前后文重新找（[PendingBlocks.locate]）。
 */
data class BlockAnchor(val before: String, val after: String, val offset: Int)

/**
 * 一个待收块（写作模式 v2）：AI 写的一段，挂在正文的某一处，作者收下（[WorkStore.acceptBlock]）才进正文。
 * [pointId] 是写的哪一条要点（[ChapterPoint.id]），[ask] 是作者这次的一句要求，都可空。
 */
data class PendingBlock(
    val id: String,
    val pointId: String? = null,
    val ask: String? = null,
    val anchor: BlockAnchor,
    val text: String,
    val state: BlockState = BlockState.WRITING,
    val at: Long = 0,
)

/** 重新找到的位置：[lost] 为真是前后文都找不到了，落在章末，界面标“位置丢了”。 */
data class BlockPlace(val offset: Int, val lost: Boolean = false)

/**
 * 待收块存在每章的 `<章 id>.blocks.json`：`{"format":1,"blocks":[…]}`，见 [WorkStore.blocks]。
 */
object PendingBlocks {
    const val FORMAT = 1

    /** 锚点前后各记多少字。 */
    const val CONTEXT = 40

    /** 在 [text] 的 [offset] 处挂一个锚点（越界的收到两头）。 */
    fun anchor(text: String, offset: Int): BlockAnchor {
        val at = offset.coerceIn(0, text.length)
        return BlockAnchor(text.substring((at - CONTEXT).coerceAtLeast(0), at), text.substring(at, (at + CONTEXT).coerceAtMost(text.length)), at)
    }

    /**
     * 在现在的正文 [text] 里重新找锚点：
     * 1. 原位置前后文都对得上，就是原位置；
     * 2. 前后文连起来找得到（全半角、引号、空白不计，见 [QuoteMatch]），在两段中间；
     * 3. 只找得到前文：接在前文后面；只找得到后文：在后文前面（几处都找得到时挑离原位置最近的）；
     * 4. 都找不到：落在章末，标位置丢了。
     * 前文是空的（锚点当时在章首）算前文在章首找得到，后文是空的（当时在章末）算在章末找得到。
     */
    fun locate(text: String, anchor: BlockAnchor): BlockPlace {
        val o = anchor.offset
        if (o in 0..text.length && text.startsWith(anchor.after, o) && text.regionMatches(o - anchor.before.length, anchor.before, 0, anchor.before.length)) {
            return BlockPlace(o)
        }
        if (anchor.before.isEmpty() && anchor.after.isEmpty()) return BlockPlace(o.coerceIn(0, text.length))
        // 前后文原样连着找（多处挑最近的）。
        nearest(exact(text, anchor.before + anchor.after), o)?.let { return BlockPlace(it + anchor.before.length) }
        // 全半角、引号、空白不计再找一次。
        if (anchor.before.isNotBlank() && anchor.after.isNotBlank()) {
            QuoteMatch.range(text, anchor.before + anchor.after)?.let { whole ->
                QuoteMatch.range(text.substring(whole.first, whole.last + 1), anchor.before)?.let { head ->
                    return BlockPlace(whole.first + head.last + 1)
                }
            }
        }
        val afterBefore = if (anchor.before.isEmpty()) listOf(0) else exact(text, anchor.before).map { it + anchor.before.length }
            .ifEmpty { listOfNotNull(QuoteMatch.range(text, anchor.before)?.let { it.last + 1 }) }
        nearest(afterBefore, o)?.let { return BlockPlace(it) }
        val beforeAfter = if (anchor.after.isEmpty()) listOf(text.length) else exact(text, anchor.after)
            .ifEmpty { listOfNotNull(QuoteMatch.range(text, anchor.after)?.first) }
        nearest(beforeAfter, o)?.let { return BlockPlace(it) }
        return BlockPlace(text.length, lost = true)
    }

    private fun exact(text: String, needle: String): List<Int> {
        if (needle.isEmpty()) return emptyList()
        val out = ArrayList<Int>()
        var i = text.indexOf(needle)
        while (i >= 0) {
            out += i
            i = text.indexOf(needle, i + 1)
        }
        return out
    }

    private fun nearest(candidates: List<Int>, offset: Int): Int? = candidates.minByOrNull { kotlin.math.abs(it - offset) }

    /** 把块的字插进正文：返回插好的正文和插在哪。块的锚点按插好后的位置算（插在前后文中间）。 */
    fun insert(text: String, block: PendingBlock): Pair<String, Int> {
        val at = locate(text, block.anchor).offset
        return (text.substring(0, at) + block.text + text.substring(at)) to at
    }

    /**
     * 上次写的时候进程死了：还标着“在写”、又是这次启动以前（[startedAt]）开始写的块，按写完了显示（已经写出来的字都在，可以重写）；
     * 一个字没写出来的算没写成。只改显示，不写盘。
     */
    fun interrupted(blocks: List<PendingBlock>, startedAt: Long): List<PendingBlock> = blocks.map {
        if (it.state != BlockState.WRITING || it.at >= startedAt) it
        else it.copy(state = if (it.text.isBlank()) BlockState.FAILED else BlockState.READY)
    }

    fun blockJson(b: PendingBlock): JSONObject = JSONObject().put("id", b.id)
        .put("pointId", b.pointId ?: JSONObject.NULL).put("ask", b.ask ?: JSONObject.NULL)
        .put("anchor", JSONObject().put("before", b.anchor.before).put("after", b.anchor.after).put("offset", b.anchor.offset))
        .put("text", b.text).put("state", b.state.json).put("at", b.at)

    fun toJson(blocks: List<PendingBlock>): JSONObject =
        JSONObject().put("format", FORMAT).put("blocks", JSONArray().apply { blocks.forEach { put(blockJson(it)) } })

    private val ID = Regex("""[A-Za-z0-9-]{1,64}""")

    private fun JSONObject.text(key: String): String {
        val v = opt(key)
        require(v is String) { "待收块 $key 损坏" }
        return v
    }

    private fun JSONObject.optionalText(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = get(key)
        require(v is String) { "待收块 $key 损坏" }
        return v
    }

    private fun JSONObject.number(key: String, max: Long): Long {
        val v = opt(key)
        require(v is Number && v.toString().toLongOrNull()?.let { it in 0..max } == true) { "待收块 $key 损坏" }
        return v.toString().toLong()
    }

    /** 读一个块；哪一项不对就报错（整份另存原件，不悄悄丢掉 AI 写好的字）。 */
    fun blockFromJson(o: JSONObject): PendingBlock {
        val id = o.text("id")
        require(ID.matches(id)) { "待收块 id 损坏" }
        val anchor = o.opt("anchor")
        require(anchor is JSONObject) { "待收块锚点损坏" }
        return PendingBlock(
            id = id,
            pointId = o.optionalText("pointId"),
            ask = o.optionalText("ask"),
            anchor = BlockAnchor(anchor.text("before"), anchor.text("after"), anchor.number("offset", Int.MAX_VALUE.toLong()).toInt()),
            text = o.text("text"),
            state = BlockState.of(o.text("state")),
            at = o.number("at", Long.MAX_VALUE),
        )
    }

    fun fromJsonArray(a: JSONArray): List<PendingBlock> = (0 until a.length()).map { i ->
        val o = a.opt(i)
        require(o is JSONObject) { "待收块第 ${i + 1} 个损坏" }
        blockFromJson(o)
    }.also { list -> require(list.map { it.id }.toSet().size == list.size) { "待收块 id 重复" } }

    /** 读整份文件：格式版本不认识、哪一块读不出都整份报错。 */
    fun parse(raw: String): List<PendingBlock> {
        val o = JSONObject(raw)
        require(o.opt("format")?.toString() == FORMAT.toString()) { "待收块格式版本不受支持" }
        return fromJsonArray(o.getJSONArray("blocks"))
    }
}
