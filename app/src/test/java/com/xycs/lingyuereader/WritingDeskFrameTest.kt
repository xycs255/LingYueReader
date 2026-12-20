package com.xycs.lingyuereader

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.data.ChapterCard
import com.xycs.lingyuereader.data.ChapterPoint
import com.xycs.lingyuereader.data.MoveAction
import com.xycs.lingyuereader.data.PackKind
import com.xycs.lingyuereader.data.WorkStore
import com.xycs.lingyuereader.data.plannedCard
import com.xycs.lingyuereader.data.withOutline
import com.xycs.lingyuereader.testing.Timeouts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 写作台要点卡下面的“视角与伏笔”（细纲卡页删了以后，视角人物、伏笔动作、事实边界在这里改）：
 * 只存改了的那几项，别的字段用盘上的；卡还跟着细纲走时，改视角或边界会把从细纲提取的几项一起存下，不丢。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class WritingDeskFrameTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private val points = listOf(ChapterPoint("p1", "林月到渡口，老周的船上没人"))

    /** 盘上只存了要点和摘要，其余按细纲提取：实际用的那张多了事实、视角、边界、钩子。 */
    private val latest = ChapterCard(points = points, summary = "林月到渡口。")
    private val planned = latest.withOutline(ChapterCard(facts = "林月到渡口，船上没人", pov = "林月", boundary = "不揭开老周的去向", hook = "对岸的灯灭了"))

    @Test
    fun changingThePovKeepsTheOutlineFieldsAndEverythingElse() {
        val saved = DeskFrame.apply(latest, planned, DeskFrame.of(planned).copy(pov = "沈默"))
        assertEquals("沈默", saved.pov)
        // 从细纲提取的几项一起存下，不因为只改了视角就没了。
        assertEquals("林月到渡口，船上没人", saved.facts)
        assertEquals("不揭开老周的去向", saved.boundary)
        assertEquals("对岸的灯灭了", saved.hook)
        // 要点、摘要照旧。
        assertEquals(points, saved.points)
        assertEquals("林月到渡口。", saved.summary)
        assertFalse(saved.aiOutline)
    }

    @Test
    fun movesAloneDoNotFreezeTheOutline() {
        val saved = DeskFrame.apply(latest, planned, DeskFrame.of(planned).copy(moves = "埋：铜灯底座的记号\n老周藏起的半本账册"))
        assertEquals(listOf(MoveAction.PLANT, MoveAction.ADVANCE), saved.moves.map { it.action })
        assertEquals(listOf("铜灯底座的记号", "老周藏起的半本账册"), saved.moves.map { it.text })
        // 视角、边界没动：盘上还是空的，照旧跟着细纲走。
        assertTrue(saved.outlineEmpty)
        assertEquals(points, saved.points)
    }

    @Test
    fun nothingChangedWritesNothing() {
        assertSame(latest, DeskFrame.apply(latest, planned, DeskFrame.of(planned)))
        // 伏笔动作只是排版不同（多了空行、句号），读出来一样，也不算改。
        val withMoves = latest.copy(moves = DeskFrame.apply(latest, planned, DeskFrame(moves = "埋：铜灯底座的记号")).moves)
        assertSame(withMoves, DeskFrame.apply(withMoves, withMoves, DeskFrame(pov = "", moves = "\n埋：铜灯底座的记号。\n", boundary = "")))
    }

    /** 处理主线程消息直到 [condition] 成立。 */
    private fun settle(what: String, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Timeouts.UI)
        while (!condition() && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("等待超时：$what", condition())
    }

    @Test
    fun theDeskShowsWhatTheCardUsesAndSavesWhatWasEdited() {
        val dir = File(app.filesDir, "writing").apply { deleteRecursively() }
        val store = WorkStore(dir)
        val work = store.create("渡灯")
        val workId = work.id
        val chapterId = work.chapters[0].id
        store.renameChapter(workId, chapterId, "第1章 空船")
        store.addPackDoc(workId, PackKind.VOLUME, "第一卷细纲", "## 细纲\n\n- **第1章 空船**：林月到渡口，船上没人；视角：林月；钩子：对岸的灯灭了。\n")
        store.saveCard(workId, chapterId, ChapterCard(points = points))
        val extracted = store.plannedCard(workId, chapterId).card
        assertTrue("细纲里提取出了事实", extracted.facts.isNotBlank())

        val vm = AppViewModel(app)
        val key = WritingDesk.key(workId, chapterId)
        vm.desk.open(workId, chapterId)
        settle("读出视角与伏笔") { vm.desk.frames.value[key] != null }
        // 显示的是实际用的那张（含从细纲提取的视角）。
        assertEquals(DeskFrame.of(extracted), vm.desk.frames.value.getValue(key))

        vm.desk.setFrame(workId, chapterId, DeskFrame.of(extracted).copy(moves = "埋：铜灯底座的记号", boundary = "不揭开老周的去向"))
        settle("存进细纲卡") { store.card(workId, chapterId).boundary == "不揭开老周的去向" }
        val card = store.card(workId, chapterId)
        assertEquals(listOf("铜灯底座的记号"), card.moves.map { it.text })
        assertEquals(extracted.pov, card.pov)
        assertEquals(extracted.facts, card.facts)
        assertEquals(points, card.points)
    }
}
