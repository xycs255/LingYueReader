package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ChapterSyncResult
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal

/**
 * 一章还没写进去的整理结果（存在 sync-pending.json，见 [WorkStore.syncPending]）：AI 整理完、作者还没点写入时进程被杀，
 * 回到整理页、收尾确认页还在，不用再花一次钱。按章、按整理时正文的指纹（[ChapterSyncResult.sourceDigest]）认：
 * 正文改过就对不上，不再恢复。[picked]、[edits]、[aspects]、[payoffs] 是作者在这一章的条目上勾的、改的。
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

/** sync-pending.json 的全部：还没写进去的各章（[pending]），各章上次没要的（[declined]，章 id →）。 */
data class SyncPendingState(
    val pending: List<PendingSync> = emptyList(),
    val declined: Map<String, SyncDeclined> = emptyMap(),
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
        return SyncPendingState(pending, declined)
    }
}

/** 存下这几章的整理结果（同一章换掉原来的，别的章不动）。 */
fun WorkStore.keepSyncPending(workId: String, list: List<PendingSync>): SyncPendingState = updateSyncPending(workId) { st ->
    val ids = list.map { it.result.chapterId }.toSet()
    st.copy(pending = st.pending.filter { it.result.chapterId !in ids } + list)
}

/**
 * 写进去了（或者作者说不要了）：去掉这几章暂存的整理结果；[declined] 是写进去时各章没要的（章 id →），换掉这几章原来记的。
 */
fun WorkStore.forgetSyncPending(workId: String, chapterIds: Collection<String>, declined: Map<String, SyncDeclined>? = null): SyncPendingState =
    updateSyncPending(workId) { st ->
        if (declined == null) st.without(chapterIds)
        else st.without(chapterIds + declined.keys, declinedToo = true).let { it.copy(declined = it.declined + declined.filterValues { d -> d.keys.isNotEmpty() }) }
    }

/**
 * 能恢复的整理结果（[chapterId] 不空时只要这一章）：章还在、正文没改过（指纹对得上）、章号卷号没变、存下以后没再写进去过（已整理的记号比它晚、
 * 哈希一样的不要）。对不上的顺手清掉。另外给这几章上次没要的条目（[SyncPendingState.declinedOf]）。
 */
fun WorkStore.restorableSyncPending(workId: String, chapterId: String? = null): Pair<List<PendingSync>, Set<String>> {
    val work = get(workId) ?: return emptyList<PendingSync>() to emptySet()
    val state = syncPending(workId)
    if (state.pending.isEmpty()) return emptyList<PendingSync>() to emptySet()
    val marks = assist(workId).synced
    val (ok, stale) = state.pending.partition { p ->
        val id = p.result.chapterId
        work.chapter(id) != null && ChapterSyncs.digest(text(workId, id)) == p.result.sourceDigest &&
            marks[id]?.let { it.hash == p.result.hash && it.at >= p.at } != true &&
            // 章号、卷号也得和整理时一样：之间删了前面的章、挪了这一章，条目会按旧章号记进账本。
            (chapterNo(work, id) ?: (work.chapters.indexOfFirst { it.id == id } + 1)) == p.result.number &&
            work.volumeNumber(id).let { v -> p.result.items.all { it.volume == null || it.volume == v } }
    }
    if (stale.isNotEmpty()) runCatching { forgetSyncPending(workId, stale.map { it.result.chapterId }) }
    val wanted = ok.filter { chapterId == null || it.result.chapterId == chapterId }
    return wanted to wanted.flatMap { state.declinedOf(it.result.chapterId, it.result.hash) }.toSet()
}
