package com.xycs.lingyuereader.ai

import androidx.compose.ui.text.TextRange
import com.xycs.lingyuereader.data.BibleEntry
import com.xycs.lingyuereader.data.BibleKind
import com.xycs.lingyuereader.data.StyleExample
import com.xycs.lingyuereader.data.WorkAssist
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.ui.clampRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

class WritePromptsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun rebuild(pieces: List<TextDiff.Piece>): Pair<String, String> {
        val a = pieces.filter { it.kind != TextDiff.Kind.INSERTED }.joinToString("") { it.text }
        val b = pieces.filter { it.kind != TextDiff.Kind.DELETED }.joinToString("") { it.text }
        return a to b
    }

    @Test
    fun diffMarksDeletionsAndInsertions() {
        val pieces = TextDiff.diff("他走进院子，看见一个人。", "他慢慢走进了院子，看见一个老人。")!!
        assertEquals("他走进院子，看见一个人。" to "他慢慢走进了院子，看见一个老人。", rebuild(pieces))
        val inserted = pieces.filter { it.kind == TextDiff.Kind.INSERTED }.map { it.text }
        assertEquals(listOf("慢慢", "了", "老"), inserted)
        assertTrue(pieces.none { it.kind == TextDiff.Kind.DELETED })
        assertEquals(listOf(TextDiff.Piece(TextDiff.Kind.SAME, "一样")), TextDiff.diff("一样", "一样"))
        assertEquals(listOf(TextDiff.Piece(TextDiff.Kind.DELETED, "删光")), TextDiff.diff("删光", ""))
    }

    @Test
    fun diffAlwaysRebuildsBothSides() {
        val r = Random(7)
        val alphabet = "天地人你我他的了是在风雪门灯，。"
        repeat(300) {
            val a = String(CharArray(r.nextInt(0, 40)) { alphabet[r.nextInt(alphabet.length)] })
            val b = String(CharArray(r.nextInt(0, 40)) { alphabet[r.nextInt(alphabet.length)] })
            assertEquals(a to b, rebuild(TextDiff.diff(a, b)!!))
        }
        // 改得太多就不比了。
        assertNull(TextDiff.diff("甲".repeat(50), "乙".repeat(50), maxEdits = 20))
    }

    @Test
    fun aRuleHitPastTheEndOfTheTextIsClamped() {
        // 刚删掉一大段，检查结果还是删之前的：选区夹在正文里，不越界。
        assertEquals(TextRange(3, 5), clampRange(3..9, 5))
        assertEquals(TextRange(5, 5), clampRange(40..45, 5))
        assertEquals(TextRange(1, 3), clampRange(1..2, 5))
    }

    @Test
    fun aCharacterIsReplacedInHisOwnSection() {
        val doc = "# 人物档案\n\n## 沈默\n游侠\n腰间半块玉佩\n\n## 林月\n药铺掌柜的女儿\n- 老周：药铺伙计"
        // 标题下的一节：整节换掉，后面的人不动。
        assertEquals(
            "# 人物档案\n\n## 沈默\n左手使刀的游侠\n（AI 整理，2026-10-24）\n\n## 林月\n药铺掌柜的女儿\n- 老周：药铺伙计",
            WritePrompts.replaceCharacter(doc, "沈默", "左手使刀的游侠", "2026-10-24"),
        )
        // 列表里的一条：换那一行。
        assertEquals(
            "# 人物档案\n\n## 沈默\n游侠\n腰间半块玉佩\n\n## 林月\n药铺掌柜的女儿\n- 老周：药铺的老伙计（AI 整理，2026-10-24）",
            WritePrompts.replaceCharacter(doc, "老周", "药铺的老伙计", "2026-10-24"),
        )
        // 最后一节换到文末；没有这个人返回空。
        assertTrue(WritePrompts.replaceCharacter("## 林月\n旧说明", "林月", "新说明", "d")!!.endsWith("## 林月\n新说明\n（AI 整理，d）"))
        assertNull(WritePrompts.replaceCharacter(doc, "杜娘", "茶馆老板娘", "d"))
        assertNull(WritePrompts.replaceCharacter("| 人物 | 想要 |\n|---|---|\n| 杜娘 | 安稳 |", "杜娘", "茶馆老板娘", "d"))
    }

    @Test
    fun diffIsMinimalAndCheapOnLongText() {
        // 和逐字的动态规划比：删加的字数一样少。
        val r = Random(11)
        val alphabet = "林月沈默老周杜娘，。"
        repeat(200) {
            val a = String(CharArray(r.nextInt(0, 60)) { alphabet[r.nextInt(alphabet.length)] })
            val b = String(CharArray(r.nextInt(0, 60)) { alphabet[r.nextInt(alphabet.length)] })
            val pieces = TextDiff.diff(a, b)!!
            assertEquals(a to b, rebuild(pieces))
            val edits = pieces.filter { it.kind != TextDiff.Kind.SAME }.sumOf { it.text.length }
            val lcs = Array(a.length + 1) { IntArray(b.length + 1) }
            for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
                lcs[i][j] = if (a[i] == b[j]) lcs[i + 1][j + 1] + 1 else maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
            assertEquals(a.length + b.length - 2 * lcs[0][0], edits)
        }
        // 整章润色：几万字里改了几十处，照样比得出来。
        val chapter = (1..800).joinToString("\n") { "第${it}段，顾长风在雪里走了很久。" }
        val polished = chapter.replace("走了很久", "走了很久很久").replaceFirst("第400段", "第四百段")
        val pieces = TextDiff.diff(chapter, polished)!!
        assertEquals(chapter to polished, rebuild(pieces))
        // 改动太多：很快放弃，不先把内存占满。
        val other = String(CharArray(20_000) { "林月沈默"[it % 4] })
        val started = System.nanoTime()
        assertNull(TextDiff.diff(String(CharArray(20_000) { "杜娘老周"[it % 4] }), other))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 5_000)
    }

    @Test
    fun proposalsMarkExistingCharacters() {
        val list = WritePrompts.parseProposals("""{"entries":[{"name":"林月","text":"药铺掌柜的女儿"},{"name":"沈默","text":"捕快"},{"name":"","text":"x"}]}""", listOf("林月"))
        assertEquals(listOf("林月" to true, "沈默" to false), list.map { it.name to it.existing })
    }

    @Test
    fun characterNamesComeFromHeadingsListsAndTables() {
        val doc = """
            # 人物档案
            ## 〇、核心人物卡（写前速查）
            | 人物 | 想要 | 害怕 |
            | --- | --- | --- |
            | 林月 | 一个家 | 被赶走 |
            ## 沈默
            想要：报仇
            - 老周：药铺伙计
            ## 人物名
        """.trimIndent()
        assertEquals(listOf("沈默", "林月", "老周").sorted(), WritePrompts.characterNames(doc).sorted())
        val appended = WritePrompts.appendCharacters("## 沈默\n游侠", listOf(BibleProposal("林月", "药铺掌柜的女儿", false), BibleProposal("沈默", "左手使刀", true)), "2026-10-24")
        assertEquals("## 沈默\n游侠\n\n## 林月\n药铺掌柜的女儿\n\n## 沈默\n左手使刀\n（AI 整理补充，2026-10-24）", appended)
    }

    @Test
    fun systemPromptCarriesThePackButNotTheOldStyleOrAcceptedExamples() {
        val assist = WorkAssist(style = "第一人称，口语化", accepted = listOf(StyleExample("润色", "风很大。", "风刮得很猛。", 1)))
        val s = WritePrompts.system("长夜", assist, pack = "【人物档案·人物（优先级 3）】\n林月：药铺掌柜的女儿")
        assertTrue("《长夜》" in s)
        // 以前的“对文风的要求”（旧整理时代记下的）不再发给 AI（第 7 步之四），只在“写法”页给作者看、改。
        assertFalse("作者对文风的要求" in s || "第一人称，口语化" in s)
        assertTrue("林月：药铺掌柜的女儿" in s)
        // 采纳过的修改（旧改稿例子，照读照存）不发给 AI。
        assertFalse("改为" in s)
        assertFalse("林月" in WritePrompts.system("长夜", assist))
    }

    @Test
    fun assistIsSavedAndTravelsWithTheBackup() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("长夜")
        assertEquals(WorkAssist(), s.assist(w.id))
        s.updateAssist(w.id) { it.copy(realtime = true, style = "短句", entries = listOf(BibleEntry("e1", BibleKind.OUTLINE, "主线", "复仇"))) }
        assertEquals("短句", s.assist(w.id).style)
        assertTrue(s.assist(w.id).realtime)

        val other = WorkStore(tmp.newFolder())
        other.restoreBackup(String(s.backup()!!))
        val restored = other.assist(w.id)
        assertTrue(restored.realtime)
        // 旧版设定集的条目在备份时已并进设定包（大纲 → 总纲），跟着备份过去。
        val outline = other.pack(w.id).single()
        assertEquals(com.xycs.lingyuereader.data.PackKind.OUTLINE, outline.kind)
        assertEquals("## 主线\n复仇", other.packText(w.id, outline.id))
        // 作品不在了不能写设定。
        assertTrue(runCatching { s.updateAssist("nope") { it } }.isFailure)
    }
}
