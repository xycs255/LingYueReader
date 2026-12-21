package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/**
 * 旧“整理进设定包”一章的整理结果：[hash] 是整理时正文的哈希（[ChapterSyncs.hash]）；[dropped] 是正文里找不到原句丢掉的，
 * [known] 是设定包里已有、没再列的；[parts] 是分了几段整理。旧整理已经删了，这里只为读回 sync-pending.json 里存着的
 * （见 [PendingSync]），格式一个字段不动。
 */
data class ChapterSyncResult(
    val chapterId: String,
    val title: String,
    val number: Int,
    val hash: Int,
    val items: List<SyncItem> = emptyList(),
    val dropped: Int = 0,
    val known: Int = 0,
    val error: String? = null,
    val parts: Int = 1,
    /** 整理时正文的 SHA-256（[ChapterSyncs.digest]）。 */
    val sourceDigest: String = "",
    /** 那次没带工具整理。 */
    val noTools: Boolean = false,
    /** 顺带写的本章摘要。 */
    val summary: String = "",
)

/**
 * 一章还没写进去的整理结果（存在 sync-pending.json，见 [WorkStore.syncPending]）：旧“整理”批量整理完、作者还没点写入的。
 * 旧整理删掉以后不再产生新的，存着的照读照存（只在本机，不进备份），打开作品时说一次（[syncPendingNotice]）。
 * [picked]、[edits]、[aspects]、[payoffs] 是作者当时在这一章的条目上勾的、改的。
 */
data class PendingSync(
    val result: ChapterSyncResult,
    val picked: Set<String> = emptySet(),
    val edits: Map<String, String> = emptyMap(),
    val aspects: Map<String, String> = emptyMap(),
    val payoffs: Map<String, Int?> = emptyMap(),
    val at: Long = 0,
)

/** 上次整理这一章时作者没要的条目（[SyncItem.key]）和那时正文的哈希（[SyncMark.hash]）：正文没改又整理一次时，这几条默认不勾。 */
data class SyncDeclined(val hash: Int, val keys: Set<String>)

/**
 * sync-pending.json 的全部：还没写进去的各章（[pending]），各章上次没要的（[declined]，章 id →）。
 * [noticed] 为真：旧整理删掉以后已经跟作者说过这里还有没写进去的（[syncPendingNotice]），不再说。
 */
data class SyncPendingState(
    val pending: List<PendingSync> = emptyList(),
    val declined: Map<String, SyncDeclined> = emptyMap(),
    val noticed: Boolean = false,
) {
    val isEmpty: Boolean get() = pending.isEmpty() && declined.isEmpty()

    /** 这一章正文的指纹是 [digest] 时存着的整理结果；正文改过（对不上）是空的。 */
    fun of(chapterId: String, digest: String): PendingSync? = pending.firstOrNull { it.result.chapterId == chapterId && it.result.sourceDigest == digest }

    /** 这一章正文哈希是 [hash] 时上次没要的条目；正文改过是空的。 */
    fun declinedOf(chapterId: String, hash: Int): Set<String> = declined[chapterId]?.takeIf { it.hash == hash }?.keys.orEmpty()

    /** 去掉这几章的（删章、写进去了、不要这次的结果了）。[declinedToo] 为真时连上次没要的一起去掉。 */
    fun without(chapterIds: Collection<String>, declinedToo: Boolean = false): SyncPendingState = copy(
        pending = pending.filter { it.result.chapterId !in chapterIds },
        declined = if (declinedToo) declined - chapterIds.toSet() else declined,
    )
}

/** 整理结果怎么存成 JSON、怎么读回来。只是暂存：读不出就当没有（另存坏文件），大不了再整理一次。 */
object SyncPendings {
    /** 文件格式版本。 */
    const val FORMAT = 1

    private fun JSONObject.str(key: String) = optString(key, "")

    private fun entry(e: LedgerEntry?) = e?.toJson()

    private fun entryOf(o: JSONObject, key: String): LedgerEntry? =
        o.optJSONObject(key)?.let { requireNotNull(LedgerEntry.fromJson(it)) { "整理结果里的账本条目无效" } }

    fun itemJson(i: SyncItem): JSONObject = JSONObject().apply {
        put("group", i.group.name).put("title", i.title).put("quote", i.quote).put("kind", i.kind.name)
        if (i.doc.isNotEmpty()) put("doc", i.doc)
        if (i.section.isNotEmpty()) put("section", i.section)
        if (i.name.isNotEmpty()) put("name", i.name)
        if (i.fields.isNotEmpty()) put("fields", JSONArray().apply { i.fields.forEach { (k, v) -> put(JSONArray().put(k).put(v)) } })
        if (i.text.isNotEmpty()) put("text", i.text)
        if (i.packSays.isNotEmpty()) put("packSays", i.packSays)
        if (i.textSays.isNotEmpty()) put("textSays", i.textSays)
        if (i.fixText) put("fixText", true)
        put("chapterId", i.chapterId).put("chapter", i.chapter)
        i.volume?.let { put("volume", it) }
        i.docId?.let { put("docId", it) }
        if (i.docTitle.isNotEmpty()) put("docTitle", i.docTitle)
        put("place", i.place.name)
        if (i.anchor.isNotEmpty()) put("anchor", i.anchor)
        i.plannedSectionExists?.let { put("plannedSectionExists", it) }
        listOf("entry" to i.entry, "closes" to i.closes, "maybeSame" to i.maybeSame, "reveals" to i.reveals, "advances" to i.advances,
            "holdMismatch" to i.holdMismatch, "retracts" to i.retracts, "corrects" to i.corrects).forEach { (k, e) -> entry(e)?.let { put(k, it) } }
    }

    fun itemOf(o: JSONObject): SyncItem = SyncItem(
        group = SyncGroup.valueOf(o.getString("group")),
        title = o.getString("title"),
        quote = o.str("quote"),
        kind = PackKind.valueOf(o.getString("kind")),
        doc = o.str("doc"),
        section = o.str("section"),
        name = o.str("name"),
        fields = o.optJSONArray("fields")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getString(0) to p.getString(1) } } }.orEmpty(),
        text = o.str("text"),
        packSays = o.str("packSays"),
        textSays = o.str("textSays"),
        fixText = o.optBoolean("fixText"),
        chapterId = o.getString("chapterId"),
        chapter = o.getInt("chapter"),
        volume = if (o.has("volume")) o.getInt("volume") else null,
        docId = if (o.has("docId")) o.getString("docId") else null,
        docTitle = o.str("docTitle"),
        place = SyncPlace.valueOf(o.getString("place")),
        anchor = o.str("anchor"),
        entry = entryOf(o, "entry"),
        closes = entryOf(o, "closes"),
        plannedSectionExists = if (o.has("plannedSectionExists")) o.getBoolean("plannedSectionExists") else null,
        maybeSame = entryOf(o, "maybeSame"),
        reveals = entryOf(o, "reveals"),
        advances = entryOf(o, "advances"),
        holdMismatch = entryOf(o, "holdMismatch"),
        retracts = entryOf(o, "retracts"),
        corrects = entryOf(o, "corrects"),
    )

    private fun resultJson(r: ChapterSyncResult): JSONObject = JSONObject().apply {
        put("chapterId", r.chapterId).put("title", r.title).put("number", r.number).put("hash", r.hash).put("sourceDigest", r.sourceDigest)
        put("items", JSONArray().apply { r.items.forEach { put(itemJson(it)) } })
        if (r.dropped > 0) put("dropped", r.dropped)
        if (r.known > 0) put("known", r.known)
        if (r.parts > 1) put("parts", r.parts)
        if (r.noTools) put("noTools", true)
        if (r.summary.isNotEmpty()) put("summary", r.summary)
    }

    private fun resultOf(o: JSONObject): ChapterSyncResult {
        val items = o.getJSONArray("items")
        return ChapterSyncResult(
            chapterId = o.getString("chapterId").also { require(it.isNotEmpty()) { "整理结果无效" } },
            title = o.str("title"),
            number = o.getInt("number"),
            hash = o.getInt("hash"),
            items = (0 until items.length()).map { itemOf(items.getJSONObject(it)) },
            dropped = o.optInt("dropped"),
            known = o.optInt("known"),
            parts = o.optInt("parts", 1),
            sourceDigest = o.getString("sourceDigest"),
            noTools = o.optBoolean("noTools"),
            summary = o.str("summary"),
        )
    }

    private fun strings(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getString(it) }

    private fun stringMap(o: JSONObject?) = o?.keys()?.asSequence()?.associateWith { o.getString(it) }.orEmpty()

    fun toJson(state: SyncPendingState): JSONObject = JSONObject().put("format", FORMAT)
        .put("pending", JSONArray().apply {
            state.pending.forEach { p ->
                put(JSONObject().put("at", p.at).put("result", resultJson(p.result)).put("picked", JSONArray(p.picked.sorted()))
                    .put("edits", JSONObject(p.edits)).put("aspects", JSONObject(p.aspects))
                    .put("payoffs", JSONObject().apply { p.payoffs.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) } }))
            }
        })
        .put("declined", JSONObject().apply {
            state.declined.forEach { (id, d) -> put(id, JSONObject().put("hash", d.hash).put("keys", JSONArray(d.keys.sorted()))) }
        })
        .apply { if (state.noticed) put("noticed", true) }

    /** 读回来；读不出整份报错（由调用方另存原文件、当作没有）。 */
    fun parse(raw: String): SyncPendingState {
        val o = JSONObject(raw)
        if (o.has("format")) {
            require(runCatching { BigDecimal(o.get("format").toString()).intValueExact() == FORMAT }.getOrDefault(false)) { "整理结果的格式版本不受支持" }
        }
        val pending = o.optJSONArray("pending")?.let { a ->
            (0 until a.length()).map { i ->
                val p = a.getJSONObject(i)
                val payoffs = p.optJSONObject("payoffs")
                PendingSync(
                    result = resultOf(p.getJSONObject("result")),
                    picked = strings(p.optJSONArray("picked")).toSet(),
                    edits = stringMap(p.optJSONObject("edits")),
                    aspects = stringMap(p.optJSONObject("aspects")),
                    payoffs = payoffs?.keys()?.asSequence()?.associateWith { k -> if (payoffs.isNull(k)) null else payoffs.getInt(k) }.orEmpty(),
                    at = p.optLong("at"),
                )
            }
        }.orEmpty()
        val declined = o.optJSONObject("declined")?.let { d ->
            d.keys().asSequence().associateWith { id -> d.getJSONObject(id).let { SyncDeclined(it.getInt("hash"), strings(it.optJSONArray("keys")).toSet()) } }
        }.orEmpty()
        return SyncPendingState(pending, declined, noticed = o.optBoolean("noticed"))
    }
}

/**
 * 旧“整理”删掉以后的迁移：sync-pending.json 里还有没写进去的整理结果、还没跟作者说过的，返回这些章（还在的）的章名，
 * 并记下说过了（[SyncPendingState.noticed]），下次打开不再说。存着的结果一条不动、文件不删（只在本机，不进备份）；
 * 要把这些章的人物、设定、账本补上，在写作台对这几章再收一次尾。没有、说过了、读不出都是空的。
 */
fun WorkStore.syncPendingNotice(workId: String): List<String> {
    val state = syncPending(workId)
    if (state.noticed || state.pending.isEmpty()) return emptyList()
    val work = get(workId) ?: return emptyList()
    val titles = state.pending.mapNotNull { p -> work.chapter(p.result.chapterId)?.let { c -> c.title.ifBlank { "第${p.result.number}章" } } }.distinct()
    updateSyncPending(workId) { it.copy(noticed = true) }
    return titles
}

/** 打开作品时那一句：[titles] 是 [syncPendingNotice] 给的章名，空的不说。 */
fun syncPendingMessage(titles: List<String>): String? {
    if (titles.isEmpty()) return null
    val shown = titles.take(3).joinToString("、") { "《$it》" } + if (titles.size > 3) "等 ${titles.size} 章" else ""
    return "旧的“整理”已经去掉：${shown}当时整理的结果还没写进设定包，存着没删。要补上，在写作台对这几章再收一次尾"
}
