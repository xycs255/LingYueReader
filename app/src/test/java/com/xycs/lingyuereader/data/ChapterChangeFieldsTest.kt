package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.WritePrompts
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 细纲卡新加的两栏“本章改变了什么”“伏笔动作”：读写、旧数据、备份、对上账本伏笔、带给 AI 的细纲卡文字。
 * 人名、文字都是造的（《渡灯》）。
 */
class ChapterChangeFieldsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val moves = listOf(
        ForeshadowMove(MoveAction.PLANT, "铜灯底座的记号"),
        ForeshadowMove(MoveAction.ADVANCE, "老周藏起的半本账册"),
        ForeshadowMove(MoveAction.DEFER, "顾长风的来历"),
    )
    private val card = ChapterCard(facts = "林月在旧仓找到铜灯", change = "林月和沈默从互相提防变成暂时合作", moves = moves)

    @Test
    fun movesAreParsedFromTextAndKeepTheirLedgerIds() {
        val parsed = ForeshadowMoves.parse("埋：铜灯底座的记号\n- 推进：老周藏起的半本账册。\n暂缓：顾长风的来历\n\n无")
        assertEquals(moves, parsed)
        assertEquals("埋：铜灯底座的记号\n推进：老周藏起的半本账册\n暂缓：顾长风的来历", ForeshadowMoves.format(parsed))
        // AI 常写在一行里，用“；”隔开；没写动作的算推进；“收”算回收。
        assertEquals(listOf(MoveAction.PLANT, MoveAction.PAYOFF, MoveAction.ADVANCE),
            ForeshadowMoves.parse("埋下：灯油的味道；收：杜娘的旧伤\n沈默的玉佩").map { it.action })
        // 说明没变的沿用原来的账本 id；改了说明的要重新对。
        val linked = listOf(ForeshadowMove(MoveAction.ADVANCE, "老周藏起的半本账册", "p1"))
        assertEquals("p1", ForeshadowMoves.parse("推进：老周藏起的半本账册", linked).single().ledgerId)
        assertEquals("", ForeshadowMoves.parse("回收：老周藏起的半本账册", linked).single().ledgerId)
        // 对上账本里的伏笔：像的挂上 id，不像的留作自由文字。
        val ledger = listOf(
            LedgerEntry(id = "p1", kind = LedgerKind.PROMISE, text = "老周把半本账册藏了起来", from = 3),
            LedgerEntry(id = "p2", kind = LedgerKind.PROMISE, text = "顾长风的真实来历", from = 5),
            LedgerEntry(id = "s1", kind = LedgerKind.STATE, text = "铜灯底座的记号", subject = "林月"),
        )
        val out = ForeshadowMoves.link(moves, ledger)
        assertEquals(listOf("", "p1", "p2"), out.map { it.ledgerId })
    }

    @Test
    fun theCardStoresTheTwoFieldsAndOldCardsStillRead() {
        val dir = tmp.newFolder()
        val s = WorkStore(dir)
        val w = s.create("渡灯")
        val c = w.chapters.single().id
        s.applyLedger(w.id, listOf(LedgerOp.Add(LedgerEntry(id = "p1", kind = LedgerKind.PROMISE, text = "老周把半本账册藏了起来", from = 1))), "测试")
        s.saveCard(w.id, c, card)
        val saved = s.card(w.id, c)
        assertEquals(card.change, saved.change)
        assertEquals(moves.map { it.text }, saved.moves.map { it.text })
        // 存的时候对上了账本里的伏笔。
        assertEquals("p1", saved.moves[1].ledgerId)
        // 按字段改：只改伏笔动作，别的不动。
        s.updateCard(w.id, c) { it.copy(moves = it.moves.take(1)) }
        assertEquals(card.change, s.card(w.id, c).change)
        assertEquals(1, s.card(w.id, c).moves.size)
        // 旧卡片没有这两项：读成空的。
        val file = File(dir, "works/${w.id}/$c.card.json")
        val old = JSONObject(file.readText()).apply { remove("change"); remove("moves") }
        file.writeText(old.toString())
        assertEquals("", s.card(w.id, c).change)
        assertTrue(s.card(w.id, c).moves.isEmpty())
        assertEquals("林月在旧仓找到铜灯", s.card(w.id, c).facts)
    }

    @Test
    fun theTwoFieldsTravelWithTheBackupAndBrokenOnesAreRejected() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯")
        val c = w.chapters.single().id
        s.saveCard(w.id, c, card)
        val backup = String(s.backup()!!)
        val other = WorkStore(tmp.newFolder())
        other.restoreBackup(backup)
        assertEquals(card.change, other.card(w.id, c).change)
        assertEquals(moves, other.card(w.id, c).moves)
        // 旧备份（卡片里没有这两项）照样恢复。
        val old = JSONObject(backup).apply {
            getJSONArray("works").getJSONObject(0).getJSONObject("cards").getJSONObject(c).apply { remove("change"); remove("moves") }
        }
        val third = WorkStore(tmp.newFolder())
        third.restoreBackup(old.toString())
        assertEquals("林月在旧仓找到铜灯", third.card(w.id, c).facts)
        assertTrue(third.card(w.id, c).moves.isEmpty())
        // 坏的：伏笔动作不是数组、本章改变了什么不是字符串，整份拒绝，不悄悄丢。
        listOf("moves" to JSONObject().put("x", 1), "change" to JSONArray().put("x")).forEach { (key, bad) ->
            val broken = JSONObject(backup).apply {
                getJSONArray("works").getJSONObject(0).getJSONObject("cards").getJSONObject(c).put(key, bad)
            }
            try {
                WorkStore(tmp.newFolder()).validateBackup(broken.toString())
                fail("应当拒绝：$key")
            } catch (_: Exception) {
            }
        }
    }

    @Test
    fun theCardTextCarriesTheChangeAndTheMoves() {
        // 细纲卡带给 AI 的文字（整理用）有这两项。写正文的任务卡跟着旧写正文删了（写作模式 v2 第 7 步），v2 的见 WritingContext。
        assertTrue(WritePrompts.card(card, null, null)!!.contains("本章改变了什么：林月和沈默"))
        assertTrue(WritePrompts.card(card, null, null)!!.contains("伏笔动作：埋：铜灯底座的记号；推进"))
    }
}
