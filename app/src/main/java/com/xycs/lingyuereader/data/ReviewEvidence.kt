package com.xycs.lingyuereader.data

import java.security.MessageDigest

/** The exact, local material snapshot against which a review's source quotation is checked. */
data class ReviewSource(
    val ref: String,
    val label: String,
    val text: String,
    /** Task fields are separate passages so a quotation cannot span unrelated brief fields. */
    val passages: List<String> = listOf(text),
    val supportsFact: Boolean = true,
    /** Only explicit writing instructions may justify an automatic CRAFT revision. */
    val craftPassages: List<String> = emptyList(),
) {
    val supportsCraft: Boolean get() = craftPassages.isNotEmpty()
}

class ReviewEvidence(val sources: List<ReviewSource>) {
    val taskRef: String? get() = sources.firstOrNull { it.ref.startsWith("T_") }?.ref

    /** A source match locates the quotation; it does not prove the model's interpretation of it. */
    fun locates(ref: String, quote: String, kind: String = "FACT"): Boolean {
        val fragment = normalize(quote)
        if (fragment.count { it.isLetterOrDigit() } < MIN_QUOTE_CHARS) return false
        val source = sources.firstOrNull { it.ref == ref } ?: return false
        val passages = when (kind) {
            "FACT" -> source.passages.takeIf { source.supportsFact }
            "CRAFT" -> source.craftPassages
            else -> null
        } ?: return false
        return passages.any { fragment in normalize(it) }
    }

    companion object {
        const val MIN_QUOTE_CHARS = 6
        private val FACT_PACK_KINDS = setOf(PackKind.OUTLINE, PackKind.INVARIANT, PackKind.VOLUME,
            PackKind.CANON, PackKind.CHARACTER, PackKind.AWARENESS, PackKind.FORESHADOW)
        private val CRAFT_PACK_KINDS = setOf(PackKind.INSTRUCTION, PackKind.STYLE, PackKind.VOICE,
            PackKind.RULES)

        fun ref(prefix: String, id: String, text: String): String {
            val input = "$prefix\u0000$id\u0000$text".toByteArray(Charsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-256").digest(input)
            return prefix + "_" + digest.take(8).joinToString("") { "%02x".format(it) }
        }

        fun task(task: ChapterWritingTask): ReviewSource {
            // The brief also contains inferred handoff labels, plans, warnings and selected background.
            // Those are useful context but cannot by themselves prove a FACT complaint.
            // 本章要改变的、伏笔动作也是细纲卡写定的（事实关核它们落没落地）；写了才算进来，没写时编号和以前一样。
            val passages = listOf(task.instruction, task.card.facts, task.card.boundary,
                task.card.pov, task.card.countdown, task.card.hook, task.card.threads, task.previous,
                task.card.change, ForeshadowMoves.format(task.card.moves))
                .map { it.trim() }.filter { it.isNotBlank() }
            val text = passages.joinToString("\n")
            return ReviewSource(ref("T", task.fingerprint, passages.joinToString("\u0000")),
                "本次明确要求、目标章细纲卡及已定前章摘录", text, passages,
                craftPassages = listOf(task.instruction.trim()).filter { it.isNotBlank() })
        }

        /**
         * 未定稿的上一章结尾（[ChapterWritingTask.previousDraft]）：审读时能看到、能拿来看衔接，但不是已定前文——
         * 既不能当 FACT 依据，也不能当写法依据。没带时为空。
         */
        fun tentative(task: ChapterWritingTask): ReviewSource? = task.previousDraft.trim().takeIf { it.isNotEmpty() }?.let { text ->
            ReviewSource(ref("D", task.fingerprint, text), "未定稿的上一章结尾（只看衔接，不作事实依据）", text, supportsFact = false)
        }

        /**
         * 普通作品事实关给的上一章结尾（[chapter] 还没定稿）：普通作品不分定稿与否都当前文，能当 FACT 依据；
         * 项目包作品只认定稿，用不到它（未定稿的结尾见 [tentative]）。
         */
        fun ending(chapter: WorkChapter, text: String): ReviewSource =
            ReviewSource(ref("E", chapter.id, text), "上一章《${chapter.title}》结尾（未定稿）", text)

        fun pack(doc: PackDoc, text: String): ReviewSource =
            ReviewSource(ref("P", doc.id, text), "《${doc.title}》", text,
                supportsFact = doc.kind in FACT_PACK_KINDS,
                craftPassages = if (doc.kind in CRAFT_PACK_KINDS) listOf(text) else emptyList())

        /** 账本一条的来源编号：按条目和它的内容、原句算，条目一改编号就变。 */
        fun ledgerRef(e: LedgerEntry): String = ref("L", e.id, e.text + "\u0000" + e.quote)

        /**
         * 故事账本的一条：内容和原句各算一段。[supportsFact] 为假（只有作者知道的、待复核的、这一章不算写定的，见
         * [StoryLedger.established]）时能看不能当事实依据。
         */
        fun ledger(e: LedgerEntry, supportsFact: Boolean = true): ReviewSource =
            ReviewSource(ledgerRef(e), "故事账本" + (e.from?.let { "·第${it}章" } ?: e.volume?.let { "·第${it}卷" }).orEmpty(),
                listOf(e.text, e.quote).filter { it.isNotBlank() }.joinToString("\n"),
                listOf(e.text, e.quote).map { it.trim() }.filter { it.isNotBlank() },
                supportsFact = supportsFact && !e.secret && !e.recheck)

        fun chapter(chapter: WorkChapter, text: String): ReviewSource =
            ReviewSource(ref("C", chapter.id, text), "已定正文《${chapter.title}》", text)

        private fun normalize(text: String): String = text.filterNot { it.isWhitespace() }
    }
}

/** Use the same stage filter and FINAL-only boundary as the review's pack lookup tools. */
fun WorkStore.reviewEvidence(workId: String, chapterId: String, task: ChapterWritingTask): ReviewEvidence {
    val work = get(workId)
    val before = work?.chapters?.indexOfFirst { it.id == chapterId } ?: -1
    val chapters = if (before >= 0) work!!.chapters.take(before).filter { it.status == ChapterStatus.FINAL } else emptyList()
    val docs = packSources(workId).forPhase(WritingPhase.REVIEW)
        .filter { (doc, text) -> text.isNotBlank() && doc.kind !in setOf(PackKind.REFERENCE, PackKind.TECHNIQUE) }
    // 账本：和审读看到的快照同一个口径（[StoryLedger.established]；项目包只认定稿章整理进来的，普通作品和写的时候一样
    // 没定稿的前几章也算），其余条目能看不能当事实依据。
    val entries = ledger(workId)
    val established = work?.let { w -> StoryLedger.established(entries, w, chapterId, confirmedOnly = task.project).map { it.id }.toSet() }.orEmpty()
    return ReviewEvidence(listOf(ReviewEvidence.task(task)) + listOfNotNull(ReviewEvidence.tentative(task)) +
        docs.map { (doc, text) -> ReviewEvidence.pack(doc, text) } +
        chapters.map { ReviewEvidence.chapter(it, text(workId, it.id)) } +
        entries.map { e -> ReviewEvidence.ledger(e, e.id in established) })
}
