package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import com.xycs.lingyuereader.data.QuoteMatch
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.xycs.lingyuereader.ai.DraftParagraphDiff
import com.xycs.lingyuereader.ai.TextDiff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text

internal enum class DraftVersionView { CURRENT, COUNTERPART, DIFFERENCE }

private sealed interface DraftDiffUiState {
    data object Loading : DraftDiffUiState
    data object Unaligned : DraftDiffUiState
    data class Aligned(val pieces: List<DraftParagraphDiff.Piece>) : DraftDiffUiState
}

/**
 * The comparison runs off the UI thread; an unalignable rewrite shows two complete texts.
 * [onReject] 不为空时，当前稿每段下面有“这段不行”（参数是这段在草稿里是第几行），[rejectEnabled] 为假时按不了（在写、在审读）。
 */
@Composable
internal fun DraftRevisionBody(view: DraftVersionView, current: String, counterpart: String?, counterpartLabel: String,
                               onReject: ((Int) -> Unit)? = null, rejectEnabled: Boolean = true,
                               /** 对比里删掉、加上的段落上面的小字；设定文档的 AI 改用“原稿中”“新稿中”。 */
                               removedLabel: String = "对照稿中", addedLabel: String = "当前稿中", currentLabel: String = "当前稿",
                               /** 段首空两格：正文要，设定文档（Markdown 的标题、表格）不要。 */
                               indent: Boolean = true,
                               /** 本稿审读“定位原句”：当前稿里标出这一句，并滚到它那里；找不到就不标。 */
                               highlight: String? = null,
                               /** 每点一次“定位原句”加一：同一句再点也再滚一次。 */
                               highlightSeq: Int = 0) {
    val c = LocalGroupedColors.current
    val comparison = counterpart?.takeIf { it.isNotBlank() }
    val diff = produceState<DraftDiffUiState>(DraftDiffUiState.Loading, view, current, comparison) {
        if (view == DraftVersionView.DIFFERENCE && comparison != null) {
            val pieces = withContext(Dispatchers.Default) { DraftParagraphDiff.diff(comparison, current) }
            value = if (pieces == null) DraftDiffUiState.Unaligned else DraftDiffUiState.Aligned(pieces)
        }
    }.value

    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            when (view) {
                DraftVersionView.CURRENT -> if (onReject == null) DraftVersionText(current, indent, highlight, highlightSeq) else DraftRejectableText(current, rejectEnabled, onReject, highlight, highlightSeq)
                DraftVersionView.COUNTERPART -> DraftVersionText(comparison ?: current, indent)
                DraftVersionView.DIFFERENCE -> if (comparison == null) DraftVersionText(current, indent)
                else if (diff == DraftDiffUiState.Loading) {
                    Text("正在对齐段落……", color = c.secondary, fontSize = TypeScale.Caption)
                } else if (diff == DraftDiffUiState.Unaligned) {
                    Text("段落无法可靠对齐，以下展示两份完整稿件。", color = c.secondary, fontSize = TypeScale.Caption)
                    Text(counterpartLabel, color = c.secondary, fontSize = TypeScale.Footnote, modifier = Modifier.padding(top = 12.dp))
                    DraftVersionText(comparison, indent)
                    Text(currentLabel, color = c.secondary, fontSize = TypeScale.Footnote, modifier = Modifier.padding(top = 16.dp))
                    DraftVersionText(current, indent)
                } else (diff as DraftDiffUiState.Aligned).pieces.forEach { piece ->
                    val changed = piece.kind != TextDiff.Kind.SAME
                    if (changed) Text(if (piece.kind == TextDiff.Kind.DELETED) removedLabel else addedLabel,
                        color = if (piece.kind == TextDiff.Kind.DELETED) c.destructive else c.success,
                        fontSize = TypeScale.Footnote, modifier = Modifier.padding(top = 8.dp, bottom = 3.dp))
                    Text(piece.paragraphs.joinToString("\n"),
                        color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine,
                        modifier = Modifier.fillMaxWidth()
                            .background(if (!changed) c.cell else if (piece.kind == TextDiff.Kind.DELETED)
                                c.destructive.copy(alpha = 0.10f) else c.success.copy(alpha = 0.10f), RoundedCornerShape(Radius.Small))
                            .padding(if (changed) 8.dp else 0.dp))
                }
            }
        }
    }
}

@Composable
private fun DraftVersionText(text: String, indent: Boolean = true, highlight: String? = null, highlightSeq: Int = 0) {
    val c = LocalGroupedColors.current
    val style = androidx.compose.ui.text.TextStyle(textIndent = if (indent) TextIndent(firstLine = 2.em) else TextIndent.None)
    // 要定位的原句在这一段里：底色标出来，并把这一段滚进屏幕。
    val found = highlight?.let { q -> QuoteMatch.locate(text, q) }?.let { q -> text.indexOf(q).takeIf { it >= 0 }?.let { it until it + q.length } }
    if (found == null) {
        Text(text, color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, style = style, modifier = Modifier.fillMaxWidth())
        return
    }
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(highlight, found, highlightSeq) { requester.bringIntoView() }
    Text(buildAnnotatedString {
        append(text.substring(0, found.first))
        withStyle(SpanStyle(background = c.warning.copy(alpha = 0.25f))) { append(text.substring(found.first, found.last + 1)) }
        append(text.substring(found.last + 1))
    }, color = c.label, fontSize = TypeScale.Headline, lineHeight = TypeScale.HeadlineLine, style = style,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(requester))
}

/**
 * 当前稿逐段排，每段右下一个“这段不行”：点了选原因，AI 只重写这一段。
 * 按钮不进选区（长按全选复制稿子时不混进一串“这段不行”）；读屏念出是第几段、段首几个字，几十个按钮分得清。
 */
@Composable
private fun DraftRejectableText(text: String, enabled: Boolean, onReject: (Int) -> Unit, highlight: String? = null, highlightSeq: Int = 0) {
    var n = 0
    text.split('\n').forEachIndexed { i, line ->
        if (line.isBlank()) return@forEachIndexed
        n++
        val trimmed = line.trim()
        DraftVersionText(trimmed, highlight = highlight, highlightSeq = highlightSeq)
        val label = "这段不行：第 $n 段「${trimmed.take(DRAFT_REJECT_HEAD)}${if (trimmed.length > DRAFT_REJECT_HEAD) "…" else ""}」"
        DisableSelection {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.End) {
                PillButton("这段不行", onClick = { onReject(i) }, enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = label })
            }
        }
    }
}

/** 读屏念“这段不行”时带上段首几个字。 */
private const val DRAFT_REJECT_HEAD = 8
