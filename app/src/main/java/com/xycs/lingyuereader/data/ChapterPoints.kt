package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 本章要点的一条（写作模式 v2 的章纲）：作者写的一句意图；[done] 是这一条已经写进正文了。 */
data class ChapterPoint(val id: String, val text: String, val done: Boolean = false)

/**
 * 本章要点：存在细纲卡的 [ChapterCard.points] 里。旧卡、没有卡的章 [ChapterCard.points] 是空的（null），
 * 这时按旧细纲推导一份来显示（[derive]），**不写盘**；作者在写作台改了要点、收尾预填下一章要点时才写进卡。
 * 旧字段（六项、节拍、伏笔动作……）一律不动，照读照写。
 */
object ChapterPoints {
    /** 存进卡里的要点最多这么多条（界面建议 2–6 条）。推导出来的不截：旧节拍多的照列，界面提示精简。 */
    const val MAX = 12

    /**
     * 这一章的要点：卡上存过要点（哪怕是空的列表）就用存的；没存过（null）按旧细纲推导：
     * 1. 先物化细纲：没有卡文件（[card] 为空）、卡是从卷纲细纲自动提取的（[ChapterCard.auto] 不是 0），或卡上六项都空着，
     *    用 [planned]（[WorkStore.plannedCard] 算出来的这一章实际用的卡）；
     * 2. 有节拍：每拍一条，已经写过的拍（[ChapterCard.beatsDone]）标已写；
     * 3. 没有节拍：本章事实、本章改变了什么、章末钩子各一条（空的不要）。界线、视角、倒计时、推进的线不进要点，
     *    它们还在卡里，上下文组装照用。
     * 推导出来的 id 按内容算（同一张卡每次推导出同一组 id），作者一改就照这组 id 存下来。
     */
    fun derive(card: ChapterCard?, planned: ChapterCard? = null): List<ChapterPoint> {
        card?.points?.let { return it }
        val base = when {
            card == null || card.auto != 0 || card.outlineEmpty -> planned ?: card ?: ChapterCard()
            else -> card
        }
        val beats = Beats.parse(base.beats)
        if (beats.isNotEmpty()) {
            val done = base.beatsDone.toSet()
            return beats.map { b -> ChapterPoint(stableId("beat", b.index, b.text), b.text, b.index in done) }
        }
        return listOf("facts" to base.facts, "change" to base.change, "hook" to base.hook)
            .map { (field, text) -> field to text.trim() }
            .filter { it.second.isNotEmpty() }
            .mapIndexed { i, (field, text) -> ChapterPoint(stableId(field, i + 1, text), text) }
    }

    private fun stableId(field: String, index: Int, text: String): String =
        UUID.nameUUIDFromBytes("point|$field|$index|$text".toByteArray(Charsets.UTF_8)).toString()

    /** 新的一条要点（id 是随机的 UUID）。 */
    fun point(text: String): ChapterPoint = ChapterPoint(UUID.randomUUID().toString(), text.trim())

    /** 要写进卡里的要点：最多 [MAX] 条，id 不能空、不能重复。不合格就报错，不悄悄截掉作者写的。 */
    fun check(points: List<ChapterPoint>) {
        require(points.size <= MAX) { "本章要点最多 $MAX 条" }
        require(points.all { it.id.isNotBlank() }) { "要点的 id 不能为空" }
        require(points.map { it.id }.toSet().size == points.size) { "要点的 id 重复了" }
    }

    fun toJson(points: List<ChapterPoint>): JSONArray = JSONArray().apply {
        points.forEach { p -> put(JSONObject().put("id", p.id).put("text", p.text).put("done", p.done)) }
    }

    /**
     * 读卡里的要点：每条要有文字的 id、文字的内容，已写标记是布尔值（没有算没写）。哪一条不对就整份报错：
     * 由读卡的地方另存原件，不悄悄丢掉几条。条数不在这里限制（以后的版本放宽了上限也读得出）。
     */
    fun fromJson(a: JSONArray): List<ChapterPoint> = (0 until a.length()).map { i ->
        val o = a.opt(i)
        require(o is JSONObject) { "本章要点第 ${i + 1} 条损坏" }
        val id = o.opt("id")
        val text = o.opt("text")
        require(id is String && id.isNotBlank() && text is String) { "本章要点第 ${i + 1} 条损坏" }
        val done = if (!o.has("done") || o.isNull("done")) false else o.get("done").let {
            require(it is Boolean) { "本章要点第 ${i + 1} 条的已写标记损坏" }
            it
        }
        ChapterPoint(id, text, done)
    }
}
