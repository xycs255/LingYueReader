package com.xycs.lingyuereader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.ReviewPanel
import com.xycs.lingyuereader.ai.TextDiff
import com.xycs.lingyuereader.data.ReviewReason
import top.yukonga.miuix.kmp.basic.Text

/*
 * 审稿的几样零件：阅读页、待改页、编辑器的问题面板共用。
 */

/** 页眉、问题面板上的小朱印“改”，和正文页边的一样大。 */
@Composable
internal fun ReviewSealMark(color: Color, modifier: Modifier = Modifier) {
    Box(
        // 印章照实物的小圆角，不用界面的档。
        modifier.size(REVIEW_SEAL).clip(RoundedCornerShape(4.dp)).background(color).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text("改", color = contentColorOn(color), fontSize = TypeScale.Micro, lineHeight = TypeScale.MicroLine, fontFamily = Fonts.Song, maxLines = 1)
    }
}

/** 一个只有字的按钮（“撤销”“换个说法”“停下”）：能点的地方至少 44dp 高。 */
@Composable
internal fun ReviewTextButton(label: String, color: Color, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalGroupedColors.current
    Box(
        modifier
            .heightIn(min = 44.dp)
            .clip(Radius.Full)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) color else c.tertiary, fontSize = TypeScale.Body, maxLines = 1)
    }
}

/** 哪儿不对：五个原因，可以选几个，也可以不选。 */
@Composable
internal fun ReviewReasons(chosen: Set<ReviewReason>, onToggle: (ReviewReason) -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ReviewReason.entries.forEach { r ->
            val on = r in chosen
            Box(
                Modifier
                    .heightIn(min = 44.dp)
                    .clip(Radius.Full)
                    .background(if (on) c.accentSoft else c.fill)
                    .toggleable(on, role = Role.Checkbox) { onToggle(r) }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    r.label,
                    color = if (on) c.tint.readableOn(listOf(c.accentSoft)) else c.label,
                    fontSize = TypeScale.Body,
                    fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 正在改的一句：[value] 是框里的字，换了一句（[key] 变了）从头来。旋转屏幕不丢。 */
@Composable
internal fun rememberLineDraft(key: String, text: String): LineDraft {
    var value by rememberSaveable(key, stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    return LineDraft(value) { value = it }
}

internal class LineDraft(val value: TextFieldValue, val onChange: (TextFieldValue) -> Unit) {
    fun reset(text: String) = onChange(TextFieldValue(text, TextRange(text.length)))
}

/** 就地改的框：白底朱边，里面是这句现在的字，下面小字写着原来是什么。一出来就能打字。 */
@Composable
internal fun ReviewLineEditor(draft: LineDraft, original: String, style: TextStyle, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val shape = RoundedCornerShape(Radius.Medium)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.raised)
            .border(1.5.dp, c.tint, shape)
            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
    ) {
        BasicTextField(
            value = draft.value,
            onValueChange = draft.onChange,
            textStyle = style.copy(color = c.label),
            cursorBrush = SolidColor(c.tint),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "改这句" },
        )
        Spacer(Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(min = Spacing.Hairline, max = Spacing.Hairline).background(c.separator))
        Text("原来：${original.trim()}", color = c.secondary, fontSize = TypeScale.Footnote, lineHeight = TypeScale.FootnoteLine, modifier = Modifier.padding(top = 8.dp))
    }
}

/** 就地改时贴着键盘的一条：取消、还原、AI 改，右边“改好了”。 */
@Composable
internal fun ReviewEditBar(changed: Boolean, onCancel: () -> Unit, onReset: () -> Unit, onAi: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ReviewTextButton("取消", c.secondary, onClick = onCancel)
        ReviewTextButton("还原", c.label, enabled = changed, onClick = onReset)
        ReviewTextButton("AI 改", c.label, onClick = onAi)
        Spacer(Modifier.weight(1f))
        PrimaryButton("改好了", onDone, fill = false)
    }
}

/** 一句改前改后叠着写：删掉的划掉，加上的强调色带底线。改动太多、比不出来时整句划掉再写新的。 */
internal fun reviewDiff(before: String, after: String, struck: Color, accent: Color): AnnotatedString = buildAnnotatedString {
    val pieces = TextDiff.diff(before, after, maxEdits = 400)
        ?: listOf(TextDiff.Piece(TextDiff.Kind.DELETED, before), TextDiff.Piece(TextDiff.Kind.INSERTED, after))
    readable(pieces).forEach { p ->
        when (p.kind) {
            TextDiff.Kind.SAME -> append(p.text)
            TextDiff.Kind.DELETED -> withStyle(SpanStyle(color = struck, textDecoration = TextDecoration.LineThrough)) { append(p.text) }
            TextDiff.Kind.INSERTED -> withStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline)) { append(p.text) }
        }
    }
}

/**
 * 两处改动中间只夹着一两个碰巧一样的字时并成一处，先整段划掉、再整段写上：一个字一个字交错着没法读。
 * 开头、结尾一样的照留。
 */
internal fun readable(pieces: List<TextDiff.Piece>): List<TextDiff.Piece> {
    val out = mutableListOf<TextDiff.Piece>()
    val gone = StringBuilder()
    val added = StringBuilder()
    fun flush() {
        if (gone.isNotEmpty()) out += TextDiff.Piece(TextDiff.Kind.DELETED, gone.toString())
        if (added.isNotEmpty()) out += TextDiff.Piece(TextDiff.Kind.INSERTED, added.toString())
        gone.clear()
        added.clear()
    }
    pieces.forEachIndexed { i, p ->
        when (p.kind) {
            TextDiff.Kind.DELETED -> gone.append(p.text)
            TextDiff.Kind.INSERTED -> added.append(p.text)
            TextDiff.Kind.SAME -> if (p.text.length < KEEP_SAME && i > 0 && i < pieces.lastIndex) {
                gone.append(p.text)
                added.append(p.text)
            } else {
                flush()
                out += p
            }
        }
    }
    flush()
    return out
}

/** 夹在两处改动中间的，至少这么多字一样才单独留着。 */
private const val KEEP_SAME = 4

/** “AI 改”：为什么这么改，收下、我自己改、不要。没点收下，正文一个字不动。 */
@Composable
internal fun ReviewAiCard(panel: ReviewPanel.Ai, onAgain: () -> Unit, onAccept: (String) -> Unit, onMine: () -> Unit, onDrop: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalGroupedColors.current
    val text = panel.text
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("AI 改", color = c.label, fontSize = TypeScale.Body, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (!panel.loading) ReviewTextButton(if (text != null) "换个说法" else "再试一次", c.secondary, onClick = onAgain)
        }
        when {
            panel.loading -> PanelBusy("正在改这一句", Modifier.heightIn(min = 44.dp))
            text == null -> ErrorText(panel.error ?: "没改成")
            panel.reason.isNotBlank() -> Text(panel.reason, color = c.label, style = TypeScale.note)
        }
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (text != null) PrimaryButton("收下", { onAccept(text) }, Modifier.weight(1f))
            OutlineButton("我自己改", onMine, Modifier.weight(1f))
            OutlineButton("不要", onDrop, fill = false)
        }
    }
}
