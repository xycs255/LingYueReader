package com.xycs.lingyuereader.ui

import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.xycs.lingyuereader.DeskBlocks
import com.xycs.lingyuereader.DeskRevision
import com.xycs.lingyuereader.data.BlockState
import com.xycs.lingyuereader.data.PendingBlock
import com.xycs.lingyuereader.data.PendingBlocks

// ---------- 写作台：待收块、选中改的差异怎么显示在正文里 ----------
//
// 待收块不在正文里（正文没有占位符），只在显示时插进去（编辑框的 OutputTransformation）：块的字、下面一行留给
// “收下 / 重写 / 不要”的空行。选中改的差异也是：删的字是正文里原有的，划线；加的字插在删的后面，朱色。
// 编辑框里的光标、选区、检查标记都还按正文算，画到屏幕上时用 [DeskPlan.display] 换成显示的位置。

/** 显示出来的一个待收块：[number] 从 1 数；位置都是显示文字里的（[at] 是正文里的锚点）。 */
internal class DeskShownBlock(
    val block: PendingBlock,
    val number: Int,
    /** 挂在正文的哪里。 */
    val at: Int,
    /** 前后文都找不到了，落在章末。 */
    val lost: Boolean,
    /** 这一块在显示文字里从哪开始（前面的换行也算在里面）。 */
    val start: Int,
    /** AI 写的字从哪到哪（不含）：浅朱底、左边一道朱线画在这几行。 */
    val bodyStart: Int,
    val bodyEnd: Int,
    /** 下面那一行空行（按钮放在那儿）的位置。 */
    val action: Int,
    /** 还没有字（在写、没写成），显示的是提示。 */
    val placeholder: Boolean,
)

/** 显示出来的一处选中改的改动：删的（划线）、加的（朱字），显示文字里的位置；[index] 是第几处。 */
internal class DeskShownHunk(val index: Int, val delStart: Int, val delEnd: Int, val addStart: Int, val addEnd: Int)

/** 正文 [text] 显示时插进去的东西、和正文位置到显示位置的换算。 */
internal class DeskPlan private constructor(
    val text: String,
    val inserts: List<Insert>,
    val blocks: List<DeskShownBlock>,
    val hunks: List<DeskShownHunk>,
) {
    /** 在正文 [at] 处插 [text]；同一处的按 [order] 排（选中改加的字在前，待收块按挂上去的先后）。 */
    class Insert(val at: Int, val text: String, val order: Int)

    val displayLength: Int = text.length + inserts.sumOf { it.text.length }
    val empty: Boolean get() = inserts.isEmpty() && hunks.isEmpty()

    /**
     * 正文的 [real] 在显示文字里的位置。[end] 为真时当作一段的终点：正好插在这里的东西算在后面
     * （标记的结尾不把后面插的块包进去）；否则算在前面（标记的开头、光标从插进去的东西后面算起）。
     */
    fun display(real: Int, end: Boolean = false): Int {
        var d = real
        for (i in inserts) {
            if (i.at < real || (!end && i.at == real)) d += i.text.length else break
        }
        return d
    }

    /** 显示位置 [display] 落在哪一块 AI 写的字上（点进去就是要改字）。 */
    fun blockAt(display: Int): DeskShownBlock? = blocks.firstOrNull { !it.placeholder && display in it.bodyStart..it.bodyEnd }

    companion object {
        /** 块下面留给按钮的那一行：一个全角空格，单独一段（和正文一样高，按钮摆在这一行上）。 */
        const val ACTION = "\u3000"
        const val WRITING_HINT = "……"
        const val FAILED_HINT = "（没写成）"

        fun of(text: String, blocks: List<PendingBlock>, revision: DeskRevision?): DeskPlan {
            if (blocks.isEmpty() && (revision == null || revision.loading || revision.hunks.isEmpty())) return DeskPlan(text, emptyList(), emptyList(), emptyList())
            class Pending(val insert: Insert, val block: Int = -1, val hunk: Int = -1)
            val pending = mutableListOf<Pending>()
            val region = revision?.takeIf { !it.loading && it.hunks.isNotEmpty() }?.locate(text)
            val strikes = mutableListOf<Pair<Int, IntRange>>()
            if (revision != null && region != null) {
                revision.hunks.forEachIndexed { i, h ->
                    val s = (region + h.start).coerceIn(0, text.length)
                    val e = (region + h.end).coerceIn(s, text.length)
                    strikes += i to (s until e)
                    pending += Pending(Insert(e, h.added, 0), hunk = i)
                }
            }
            val segments = blocks.mapIndexed { i, b ->
                val place = PendingBlocks.locate(text, b.anchor)
                val shape = DeskBlocks.shape(b)
                val inner = DeskBlocks.body(b)
                val placeholder = inner.isBlank()
                val body = shape.lead + if (!placeholder) inner else if (b.state == BlockState.WRITING) WRITING_HINT else FAILED_HINT
                pending += Pending(Insert(place.offset, body + "\n" + ACTION + shape.trail, 1 + i), block = i)
                Triple(place, shape, body)
            }
            val sorted = pending.sortedWith(compareBy({ it.insert.at }, { it.insert.order }))
            val shown = arrayOfNulls<DeskShownBlock>(blocks.size)
            val adds = HashMap<Int, IntRange>()
            var shift = 0
            for (p in sorted) {
                val start = p.insert.at + shift
                if (p.block >= 0) {
                    val (place, shape, body) = segments[p.block]
                    val b = blocks[p.block]
                    shown[p.block] = DeskShownBlock(
                        block = b, number = p.block + 1, at = place.offset, lost = place.lost, start = start,
                        bodyStart = start + shape.lead.length, bodyEnd = start + body.length, action = start + body.length + 1,
                        placeholder = DeskBlocks.body(b).isBlank(),
                    )
                } else adds[p.hunk] = start until start + p.insert.text.length
                shift += p.insert.text.length
            }
            val plan = DeskPlan(text, sorted.map { it.insert }, shown.filterNotNull(), emptyList())
            val hunks = strikes.map { (i, r) ->
                val add = adds.getValue(i)
                DeskShownHunk(i, plan.display(r.first), plan.display(r.last + 1, end = true), add.first, add.last + 1)
            }
            return DeskPlan(text, plan.inserts, plan.blocks, hunks)
        }
    }
}

/**
 * 记着上一次算的 [DeskPlan]：正文、待收块、选中改都没变就不重算（编辑框显示、画底、摆按钮每一帧都要它）。
 * 编辑框的显示变换和组合都会来要，按各自看到的正文给。
 */
internal class DeskCache {
    private var text: String? = null
    private var blocks: List<PendingBlock>? = null
    private var revision: DeskRevision? = null
    private var plan: DeskPlan? = null

    @Synchronized
    fun plan(text: String, blocks: List<PendingBlock>, revision: DeskRevision?): DeskPlan {
        val last = plan
        if (last != null && text == this.text && blocks == this.blocks && revision == this.revision) return last
        return DeskPlan.of(text, blocks, revision).also {
            this.text = text
            this.blocks = blocks
            this.revision = revision
            plan = it
        }
    }

    /** 编辑框最近一次显示用的那一份（画底、画标记时用：和排版对得上才画）。 */
    @Volatile var shown: DeskPlan? = null
}

/** 显示待收块、选中改差异要用的几种颜色（从主题取）。 */
internal class DeskLook(val hint: Color, val deleted: Color, val added: Color)

/** 在编辑框的 OutputTransformation 里：按 [plan] 插进待收块、选中改加的字，标上样式。[plan] 必须是按这一刻的正文算的。 */
internal fun TextFieldBuffer.applyDesk(plan: DeskPlan, look: DeskLook) {
    var shift = 0
    for (i in plan.inserts) {
        if (i.text.isEmpty()) continue
        replace(i.at + shift, i.at + shift, i.text)
        shift += i.text.length
    }
    for (b in plan.blocks) {
        if (b.placeholder && b.bodyEnd > b.bodyStart) addStyle(SpanStyle(color = look.hint), b.bodyStart, b.bodyEnd)
    }
    for (h in plan.hunks) {
        if (h.delEnd > h.delStart) addStyle(SpanStyle(color = look.deleted, textDecoration = TextDecoration.LineThrough), h.delStart, h.delEnd)
        if (h.addEnd > h.addStart) addStyle(SpanStyle(color = look.added, textDecoration = TextDecoration.Underline), h.addStart, h.addEnd)
    }
}

/**
 * 画待收块的底：AI 写的那几行铺一层浅朱，左边一道 2dp 的朱线（画在正文左边的留白里）。[layout] 是显示文字的排版，
 * 和 [plan] 对不上（正文刚变、还没重排）就这一帧不画。[scroll] 是正文滚了多少。
 */
internal fun DrawScope.drawDeskBlocks(plan: DeskPlan, layout: TextLayoutResult?, scroll: Float, soft: Color, line: Color) {
    if (layout == null || plan.blocks.isEmpty() || layout.layoutInput.text.length != plan.displayLength) return
    val gutter = 12.dp.toPx()
    val stroke = 2.dp.toPx()
    clipRect(left = -gutter - stroke, top = 0f, right = size.width + gutter, bottom = size.height) {
        for (b in plan.blocks) {
            if (b.bodyEnd <= b.bodyStart) continue
            val first = layout.getLineForOffset(b.bodyStart)
            val last = layout.getLineForOffset((b.bodyEnd - 1).coerceAtLeast(b.bodyStart))
            val top = layout.getLineTop(first) - scroll
            val bottom = layout.getLineBottom(last) - scroll
            if (bottom < 0f || top > size.height) continue
            drawRect(soft, Offset(-gutter, top), Size(size.width + gutter * 1.5f, bottom - top))
            drawRect(line, Offset(-gutter - stroke, top), Size(stroke, bottom - top))
        }
    }
}
