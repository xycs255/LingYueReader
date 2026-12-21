package com.xycs.lingyuereader.data

import com.xycs.lingyuereader.ai.WritePrompts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 交接卡的本机部分：本机从结尾抽（拿不准的留空）、读 AI 回的 JSON、过期判断、存盘（原子写入、删章清掉、备份恢复带上、旧数据能读），
 * 交接卡请求只发结尾。项目包模式和旧写正文的任务卡删了（写作模式 v2 第 7 步），那几条跟着删了。
 * 人名虚构、文本自造。
 */
class ChapterHandoffTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ending = "沈默把船推离岸边。\n顾长风站在渡口茶馆门口，没有回头。\n林月追出来，喊：“你到底要去哪？”"

    @Test fun localPicksNamesPlacesAndTheUnansweredQuestionAndLeavesTheRestBlank() {
        val card = Handoffs.local("老周早上来过。\n" + ending, names = listOf("林月", "顾长风", "沈默", "老周", "杜娘"),
            places = listOf("渡口茶馆", "北岸"), hook = "林月追问去向")
        // 最后几段里出现的人，按最后出现的先后；早先段落里的老周、没出现的杜娘都不算。
        assertEquals(listOf("林月", "顾长风", "沈默"), card.people.map { it.name })
        assertTrue(card.people.all { it.doing.isEmpty() && it.state.isEmpty() })
        assertEquals("渡口茶馆", card.scene)
        assertEquals(listOf("没答上的问话：“你到底要去哪？”"), card.open)
        assertEquals("", card.mood)
        assertEquals("林月追问去向", card.hook)
        assertEquals(HandoffOrigin.LOCAL, card.origin)
        // 结尾里一个认得的都没有：不瞎填。
        val empty = Handoffs.local("雨一直下。", listOf("林月"), listOf("北岸"))
        assertTrue(empty.isEmpty)
    }

    @Test fun parsesTheAiJsonCapsOpenItemsAndRejectsAnythingElse() {
        val card = Handoffs.parse("""好的：{"scene":"渡口，天快黑了","people":[{"name":"林月","doing":"追到门口","state":"又急又气"},{"name":""}],
            "mood":"憋着火","open":["顾长风去哪","船票是谁买的","杜娘为什么没出来","多出来的一条"],"hook":"林月追问去向"}""")
        assertEquals("渡口，天快黑了", card.scene)
        assertEquals(listOf(HandoffPerson("林月", "追到门口", "又急又气")), card.people)
        assertEquals(Handoffs.MAX_OPEN, card.open.size)
        assertEquals(HandoffOrigin.AI, card.origin)
        assertThrows(Handoffs.ParseError::class.java) { Handoffs.parse("场景是渡口。") }
        assertThrows(Handoffs.ParseError::class.java) { Handoffs.parse("""{"rules":[]}""") }
    }

    @Test fun staleOnlyWhenTheTextReallyChanged() {
        val card = ChapterHandoff(scene = "渡口", origin = HandoffOrigin.AI, hash = Handoffs.hash(ending), textAt = 100)
        var reads = 0
        // 修改时间没变：不读正文。
        assertTrue(Handoffs.fresh(card, 100) { reads++; "改过的" })
        assertEquals(0, reads)
        // 修改时间变了（比如只改了状态）：按指纹比，正文没变就没过期。
        assertTrue(Handoffs.fresh(card, 200) { reads++; "$ending\n" })
        assertFalse(Handoffs.fresh(card, 200) { ending + "\n杜娘关了门。" })
        // 细纲卡写了钩子：以细纲卡为准。
        assertEquals("林月追问去向", Handoffs.withCardHook(card.copy(hook = "AI 写的钩子"), "林月追问去向").hook)
        assertEquals("AI 写的钩子", Handoffs.withCardHook(card.copy(hook = "AI 写的钩子"), "").hook)
    }

    @Test fun editorLinesRoundTrip() {
        assertEquals(HandoffPerson("林月", "守在门口", "左臂带伤；憋着火"), Handoffs.person("林月：守在门口；左臂带伤；憋着火"))
        assertEquals(HandoffPerson("老周"), Handoffs.person("- 老周"))
        assertNull(Handoffs.person("  "))
        assertEquals("林月：守在门口；左臂带伤", HandoffPerson("林月", "守在门口", "左臂带伤").line())
    }

    @Test fun storeWritesAtomicallyClearsWithTheChapterAndCarriesThroughBackups() {
        val dirs = listOf(tmp.newFolder("a"), tmp.newFolder("b"))
        val a = WorkStore(dirs[0])
        val w = a.create("渡口")
        val c1 = w.chapters.single().id
        val c2 = a.addChapter(w.id, w.volumes.single().id)!!.second.id
        a.saveHandoff(w.id, c1, ChapterHandoff(scene = "渡口", origin = HandoffOrigin.AI, hash = "h1"))
        a.saveHandoff(w.id, c2, ChapterHandoff(mood = "憋着火", origin = HandoffOrigin.AUTHOR))
        val file = File(dirs[0], "works/${w.id}/handoffs.json")
        assertTrue(file.isFile)
        assertFalse(File(file.parentFile, "handoffs.json.tmp").exists())
        assertEquals("渡口", WorkStore(dirs[0]).handoff(w.id, c1)?.scene)

        // 备份带上；恢复到另一台。
        val backup = String(a.backup()!!)
        assertTrue(JSONObject(backup).getJSONArray("works").getJSONObject(0).has("handoffs"))
        val b = WorkStore(dirs[1])
        assertEquals(1, b.restoreBackup(backup))
        assertEquals("渡口", b.handoff(w.id, c1)?.scene)
        assertEquals(HandoffOrigin.AUTHOR, b.handoff(w.id, c2)?.origin)

        // 旧备份没有这一项：恢复照常，本机的留着。
        val old = JSONObject(backup).apply {
            getJSONArray("works").getJSONObject(0).apply { remove("handoffs"); put("updatedAt", getLong("updatedAt") + 60_000) }
        }
        b.saveHandoff(w.id, c1, ChapterHandoff(scene = "北岸", origin = HandoffOrigin.AUTHOR))
        assertEquals(1, b.restoreBackup(old.toString()))
        assertEquals("北岸", b.handoff(w.id, c1)?.scene)

        // 删章：这章的交接卡清掉，别的章不动。
        a.deleteChapter(w.id, c1)
        assertNull(a.handoff(w.id, c1))
        assertNotNull(a.handoff(w.id, c2))
    }

    @Test fun oldDataWithoutNewFieldsStillReads() {
        // 早先的交接卡只有几项；早先的收尾勾选项没有 handoff。
        val card = Handoffs.fromJson(JSONObject("""{"scene":"渡口"}"""))
        assertEquals("渡口", card.scene)
        assertEquals(HandoffOrigin.LOCAL, card.origin)
        assertTrue(card.people.isEmpty() && card.open.isEmpty())
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡口")
        val assist = File(root, "works/${w.id}/assist.json")
        assist.writeText("""{"finish":{"sync":false,"summary":true,"review":false,"learn":true}}""")
        val finish = WorkStore(root).assist(w.id).finish
        assertFalse(finish.sync)
        assertTrue(finish.handoff)
        s.updateAssist(w.id) { it.copy(finish = it.finish.copy(handoff = false)) }
        assertFalse(WorkStore(root).assist(w.id).finish.handoff)
    }

    @Test fun handoffRequestOnlySendsTheLastPartAndAsksForJson() {
        val long = "很早以前的事。".repeat(800) + "\n" + ending
        val p = WritePrompts.handoff("第一章 渡口", long, "林月追问去向", listOf("林月"))
        assertFalse(p.contains("很早以前的事。".repeat(500)))
        assertTrue(p.contains("你到底要去哪？"))
        assertTrue(p.contains("林月追问去向"))
        assertTrue(p.contains("只输出 JSON"))
    }
}
