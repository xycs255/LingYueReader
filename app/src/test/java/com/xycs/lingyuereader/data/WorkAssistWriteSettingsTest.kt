package com.xycs.lingyuereader.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 作品 AI 设置精简时新加的两项（写作模式 v2 第 7 步）：“每次写多少”（[WorkAssist.pointLength]）、“学我的改法”（[WorkAssist.learnEdits]），
 * 存盘、备份、旧数据、坏数据；写法页加作者样章的检查（[WorkAssist.sampleProblem]）和候选（[sampleChoices]）。人名虚构（《渡灯》）。
 */
class WorkAssistWriteSettingsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theDefaultsMatchTheOldFixedLengthAndLearningIsOn() {
        val a = WorkAssist()
        assertEquals(400..800, a.pointRange)
        assertTrue(a.learnEdits)
        assertTrue(WorkAssist.POINT_LENGTH in WorkAssist.POINT_LENGTHS)
        // 每一档都在常理范围里，按上限的一半到上限写。
        WorkAssist.POINT_LENGTHS.forEach { n ->
            assertEquals(n / 2..n, a.copy(pointLength = n).pointRange)
        }
        // 坏数据（太小、太大、负数）按默认。
        listOf(0, -5, 100, 10_000).forEach { assertEquals("$it", 400..800, a.copy(pointLength = it).pointRange) }
    }

    @Test
    fun bothSurviveSavingAndBackupAndOldDataReadsAsDefault() {
        val dirs = listOf(tmp.newFolder("a"), tmp.newFolder("b"))
        val a = WorkStore(dirs[0])
        val w = a.create("渡灯")
        val file = File(dirs[0], "works/${w.id}/assist.json")
        // 默认值不写进存盘，和没有这两项的旧文件一样。
        a.updateAssist(w.id) { it.copy(flavor = "冷峻") }
        JSONObject(file.readText()).let { assertFalse(it.has("pointLength")); assertFalse(it.has("learnEdits")) }
        assertEquals(WorkAssist.POINT_LENGTH, WorkStore(dirs[0]).assist(w.id).pointLength)
        assertTrue(WorkStore(dirs[0]).assist(w.id).learnEdits)

        a.updateAssist(w.id) { it.copy(pointLength = 2_000, learnEdits = false) }
        JSONObject(file.readText()).let { assertEquals(2_000, it.getInt("pointLength")); assertFalse(it.getBoolean("learnEdits")) }
        WorkStore(dirs[0]).assist(w.id).let { assertEquals(1_000..2_000, it.pointRange); assertFalse(it.learnEdits) }

        // 备份恢复带上。
        val b = WorkStore(dirs[1])
        assertEquals(1, b.restoreBackup(String(a.backup()!!)))
        b.assist(w.id).let { assertEquals(2_000, it.pointLength); assertFalse(it.learnEdits) }

        // 存盘里是坏数：照读进来（不改盘），写的时候按默认。
        file.writeText(JSONObject(file.readText()).put("pointLength", 99_999).toString())
        assertEquals(400..800, WorkStore(dirs[0]).assist(w.id).pointRange)
    }

    @Test
    fun aSampleIsCheckedBeforeItIsAdded() {
        var a = WorkAssist()
        assertEquals("这段是空的", a.sampleProblem("  \n "))
        assertEquals("一段样章最多 1500 字，这段有 1501 字，删短一点再加", a.sampleProblem("林".repeat(1_501)))
        assertNull(a.sampleProblem("林月推开门。"))
        a = a.addSample(" 林月推开门。 ")
        assertEquals("这段已经是样章了", a.sampleProblem("林月推开门。"))
        a = a.addSample("沈默没有回头。").addSample("老周把船推开。")
        assertEquals("样章最多 3 段，先去掉一段再加", a.sampleProblem("杜娘关上窗。"))
        assertNull(a.removeSample(a.samples[0].id).sampleProblem("杜娘关上窗。"))
    }

    @Test
    fun choicesLeaveOutWhatCannotBeASample() {
        fun s(text: String) = StyleSample("c1", "第一章 渡口", SampleKind.NARRATION, text)
        val picked = listOf(s("雾从河面上漫过来。"), s("   "), s("灯".repeat(WorkAssist.SAMPLE_CHARS + 1)), s("林月推开门。"))
        val own = listOf(AuthorSample("x", "林月推开门。"))
        assertEquals(listOf("雾从河面上漫过来。"), sampleChoices(picked, own).map { it.text })
        assertEquals(listOf("雾从河面上漫过来。", "林月推开门。"), sampleChoices(picked, emptyList()).map { it.text })
    }
}
