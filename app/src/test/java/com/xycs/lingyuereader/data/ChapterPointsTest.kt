package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 写作模式 v2 的本章要点：存在细纲卡里，旧卡照读、不写盘时按旧细纲推导；还有细纲卡的备份缺口。 */
class ChapterPointsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun cardFile(root: File, workId: String, chapterId: String) = File(root, "works/$workId/$chapterId.card.json")

    @Test
    fun beatsBecomeOnePointEachAndWrittenBeatsAreDone() {
        val card = ChapterCard(facts = "林月到渡口", beats = "1. 林月到渡口（800字）\n2. 船不见了\n3. 沈默出现", beatsDone = listOf(2))
        val points = ChapterPoints.derive(card)
        assertEquals(listOf("林月到渡口", "船不见了", "沈默出现"), points.map { it.text })
        assertEquals(listOf(false, true, false), points.map { it.done })
        // 同一张卡每次推导出同一组 id，界面能稳稳地认。
        assertEquals(points.map { it.id }, ChapterPoints.derive(card).map { it.id })
        assertEquals(3, points.map { it.id }.toSet().size)
    }

    @Test
    fun withoutBeatsFactsChangeAndHookAreThePointsAndTheRestStaysOnTheCard() {
        val card = ChapterCard(facts = "林月在渡口等船", boundary = "不能提前见到老周", pov = "林月", countdown = "三天", hook = "门外有人",
            threads = "玉佩", change = "林月知道了船是沈默弄走的")
        assertEquals(listOf("林月在渡口等船", "林月知道了船是沈默弄走的", "门外有人"), ChapterPoints.derive(card).map { it.text })
        // 只写了一项的只有一条；什么都没写的是空的。
        assertEquals(listOf("门外有人"), ChapterPoints.derive(ChapterCard(hook = "门外有人")).map { it.text })
        assertTrue(ChapterPoints.derive(ChapterCard()).isEmpty())
        assertTrue(ChapterPoints.derive(null).isEmpty())
    }

    @Test
    fun storedPointsWinEvenWhenEmpty() {
        val stored = listOf(ChapterPoint("p1", "沈默把船藏进芦苇", done = true))
        assertEquals(stored, ChapterPoints.derive(ChapterCard(facts = "别的", points = stored)))
        assertTrue(ChapterPoints.derive(ChapterCard(facts = "别的", points = emptyList())).isEmpty())
    }

    @Test
    fun outlineFollowingAndMissingCardsMaterializeThePlannedCard() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        s.renameChapter(w.id, c, "第十章 河桥")
        s.addPackDoc(w.id, PackKind.VOLUME, "第一卷细纲", "# 第一卷\n### 第十章 河桥\n事实：林月在桥边等沈默。")
        val planned = s.plannedCard(w.id, c).card
        assertEquals("林月在桥边等沈默。", planned.facts)
        // 没有卡文件：按卷纲细纲提取出来的推导。
        assertEquals(listOf("林月在桥边等沈默。"), ChapterPoints.derive(null, planned).map { it.text })
        // 卡跟着细纲（auto 不是 0）：同样按提取的；作者自己写过的按卡上的。
        assertEquals(listOf("林月在桥边等沈默。"), ChapterPoints.derive(ChapterCard(facts = "旧的提取", auto = 7), planned).map { it.text })
        assertEquals(listOf("作者自己写的"), ChapterPoints.derive(ChapterCard(facts = "作者自己写的"), planned).map { it.text })
        // 卡上只有摘要（六项空着）：也按提取的。
        assertEquals(listOf("林月在桥边等沈默。"), ChapterPoints.derive(ChapterCard(summary = "写完了"), planned).map { it.text })
    }

    @Test
    fun oldCardsReadWithoutPointsAndAreNotRewrittenWithPoints() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        // 旧版写的卡：没有 points。
        val old = JSONObject().put("facts", "林月到渡口").put("hook", "门外有人").put("updatedAt", 5)
        cardFile(root, w.id, c).writeText(old.toString())
        val card = s.card(w.id, c)
        assertNull(card.points)
        assertEquals("林月到渡口", card.facts)
        // 改别的字段也不把推导出来的要点写进去。
        s.updateCard(w.id, c) { it.copy(summary = "写完了") }
        assertFalse(JSONObject(cardFile(root, w.id, c).readText()).has("points"))
        assertNull(s.card(w.id, c).points)
    }

    @Test
    fun pointsRoundTripAndTravelWithTheBackup() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        val points = listOf(ChapterPoints.point("林月到渡口"), ChapterPoints.point("沈默出现").copy(done = true))
        s.updateCard(w.id, c) { it.copy(points = points) }
        assertEquals(points, s.card(w.id, c).points)
        assertEquals(points, WorkStore(root).card(w.id, c).points)

        val backup = String(s.backup()!!)
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(backup))
        assertEquals(points, other.card(w.id, c).points)
    }

    @Test
    fun moreThanTwelvePointsAreRefusedAndNothingIsTruncated() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        val many = (1..13).map { ChapterPoints.point("第 $it 条") }
        assertTrue(runCatching { s.updateCard(w.id, c) { it.copy(points = many) } }.isFailure)
        assertTrue(runCatching { s.saveCard(w.id, c, ChapterCard(points = many)) }.isFailure)
        assertNull(s.card(w.id, c).points)
        s.updateCard(w.id, c) { it.copy(points = many.take(12)) }
        assertEquals(12, s.card(w.id, c).points!!.size)
        // 推导出来的不截：旧卡 30 拍照列 30 条。
        val beats = (1..30).joinToString("\n") { "第 $it 拍的事" }
        assertEquals(30, ChapterPoints.derive(ChapterCard(beats = beats)).size)
    }

    @Test
    fun damagedPointsQuarantineTheWholeCardInsteadOfDroppingThem() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val c = w.chapters.single().id
        val bad = JSONObject().put("facts", "林月到渡口").put("points", JSONArray().put(JSONObject().put("id", 3).put("text", "坏的")))
        cardFile(root, w.id, c).writeText(bad.toString())
        assertEquals(ChapterCard(), s.card(w.id, c))
        assertTrue(File(root, "works/${w.id}/$c.card.json.damaged").isFile)
        // 备份里也不放这张坏卡，并告诉作者。
        val report = s.backupReport()!!
        assertTrue(report.skipped.any { it.file == "$c.card.json" })
        // 坏的要点放进备份：整份拒绝恢复，不悄悄丢。
        val good = WorkStore(tmp.newFolder())
        val gw = good.create("渡灯记")
        val raw = JSONObject(String(good.backup()!!))
        raw.getJSONArray("works").getJSONObject(0).getJSONObject("cards")
            .put(gw.chapters.single().id, JSONObject().put("points", JSONArray().put("不是要点")))
        assertTrue(runCatching { WorkStore(tmp.newFolder()).restoreBackup(raw.toString()) }.isFailure)
    }

    @Test
    fun cardsWithOnlyChangeMovesAiMarksOrStaleSummaryAreBackedUp() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val volume = w.volumes.single().id
        val ids = listOf(w.chapters.single().id) + (1..5).map { s.addChapter(w.id, volume)!!.second.id }
        val cards = listOf(
            ChapterCard(change = "林月知道了真相"),
            ChapterCard(moves = listOf(ForeshadowMove(MoveAction.PLANT, "玉佩"))),
            ChapterCard(aiOutline = true),
            ChapterCard(aiBeats = true),
            ChapterCard(summaryStale = true),
            ChapterCard(points = listOf(ChapterPoints.point("沈默出现"))),
        )
        ids.zip(cards).forEach { (id, card) -> s.saveCard(w.id, id, card) }
        val backup = JSONObject(String(s.backup()!!)).getJSONArray("works").getJSONObject(0).getJSONObject("cards")
        assertEquals(ids.toSet(), backup.keys().asSequence().toSet())

        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(String(s.backup()!!)))
        ids.zip(cards).forEach { (id, card) -> assertEquals(card, other.card(w.id, id).copy(updatedAt = 0)) }
    }
}
