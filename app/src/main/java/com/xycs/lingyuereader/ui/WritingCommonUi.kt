package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.data.ChapterBriefs
import com.xycs.lingyuereader.data.Foreshadow
import com.xycs.lingyuereader.data.LedgerEntry
import com.xycs.lingyuereader.data.LedgerKind
import com.xycs.lingyuereader.data.LedgerOp
import com.xycs.lingyuereader.data.LedgerOrigin
import com.xycs.lingyuereader.data.LedgerSnapshot
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text

/** 只看的一项（不能点）：名字、下面灰色说明，右边可挂小标签（[Tag]、转圈）；字号照 [NavRow]。 */
@Composable
internal fun TwoLine(title: String, subtitle: String?, maxLines: Int = 3, trailing: (@Composable () -> Unit)? = null) {
    val c = LocalGroupedColors.current
    GroupedRow {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Medium)
            if (!subtitle.isNullOrBlank()) Text(subtitle, color = c.secondary, fontSize = TypeScale.Caption, lineHeight = TypeScale.CaptionLine, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
    }
}


/** 账本那一组的一行：内容、类别和时间、右边的小标签（该收、过期）。 */
internal data class LedgerRow(val title: String, val subtitle: String, val tag: String? = null)

/** 账本快照拆成一行行：时间、人物状态、该收的伏笔、发生的事、知情、开着的伏笔、还不知道的事。 */
internal fun ledgerRows(s: LedgerSnapshot): List<LedgerRow> {
    fun at(e: LedgerEntry) = e.whenLabel.let { if (it.isEmpty()) "" else " · $it" }
    fun who(e: LedgerEntry) = if (e.subject.isBlank()) "" else e.subject + (if (e.aspect.isNotBlank()) "·" + e.aspect else "") + "："
    val out = mutableListOf<LedgerRow>()
    s.time.forEach { out += LedgerRow(it.text, "时间" + at(it)) }
    s.states.forEach { out += LedgerRow(who(it) + it.text, "人物状态" + at(it)) }
    s.due.forEach { out += LedgerRow(it.text, "该收的伏笔" + at(it), "该收") }
    s.overdue.forEach { out += LedgerRow(it.text, "该收的伏笔" + at(it), "过了计划") }
    s.events.forEach { out += LedgerRow(it.text, "发生的事" + at(it)) }
    s.known.forEach { out += LedgerRow(who(it) + it.text, "知情" + at(it) + (if (it.via.isNotBlank()) " · 消息来自" + it.via else "")) }
    (s.open - s.due.toSet() - s.overdue.toSet()).forEach { out += LedgerRow(it.text, "开着的伏笔" + at(it)) }
    s.notYet.forEach { out += LedgerRow(who(it) + it.text, "还不知道" + at(it)) }
    return out
}



/** 伏笔统一视图：账本是当前状态，旧表保留为来源；没有导入的旧表条目仍可操作。 */
internal data class WritingForeshadow(
    val display: Foreshadow,
    val ledger: LedgerEntry? = null,
    val legacy: List<Foreshadow> = emptyList(),
) {
    fun close(chapter: Int?): LedgerOp = ledger?.let { LedgerOp.Close(it.id, chapter) }
        ?: LedgerOp.Add(
            LedgerEntry(
                kind = LedgerKind.PROMISE,
                text = display.what.trim().removeSuffix("（只有作者知道）"),
                from = display.planted,
                payoff = display.payoff,
                done = true,
                closed = chapter,
                secret = display.what.trim().endsWith("（只有作者知道）"),
                quote = display.what,
                origin = LedgerOrigin.IMPORT,
            ),
        )
}

/** 和本章资料采用同一匹配方式：已有账本记录时，不再展示旧表里的第二份状态。 */
internal fun mergeWritingForeshadows(legacy: List<Foreshadow>, ledger: List<LedgerEntry>): List<WritingForeshadow> {
    fun same(a: String, b: String) = ChapterBriefs.same(a.removeSuffix("（只有作者知道）"), b.removeSuffix("（只有作者知道）"))
    val promises = ledger.filter { it.kind == LedgerKind.PROMISE }
    val result = promises.map { e ->
        WritingForeshadow(
            display = Foreshadow(e.text, e.from, e.payoff, e.done, closed = e.closed),
            ledger = e,
            legacy = legacy.filter { same(it.what, e.text) },
        )
    }.toMutableList()
    legacy.forEach { f ->
        if (result.none { same(it.display.what, f.what) }) {
            result += WritingForeshadow(f, legacy = legacy.filter { same(it.what, f.what) })
        }
    }
    return result
}

/** 编辑器底部的一条提示（比如“计划这一章回收的伏笔”），和写作建议那一行一样放在键盘上方。 */
@Composable
internal fun EditorNote(text: String, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Row(
        Modifier.fillMaxWidth().background(c.background).clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(LingYueIcons.Star, contentDescription = null, tint = c.warning, modifier = Modifier.size(16.dp))
        Text(text, color = c.label, fontSize = TypeScale.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 6.dp))
        Icon(LingYueIcons.ChevronForward, contentDescription = null, tint = c.tertiary, modifier = Modifier.size(16.dp))
    }
}
