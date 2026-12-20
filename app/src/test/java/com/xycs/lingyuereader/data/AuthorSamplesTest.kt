package com.xycs.lingyuereader.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** 写作模式 v2 的作者样章（[WorkAssist.samples]）：最多 3 段、每段最多 1500 字，旧数据照读，随备份走。 */
class AuthorSamplesTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun samplesRoundTripAndOldAssistReadsEmpty() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        val chapter = w.chapters.single().id
        assertTrue(s.assist(w.id).samples.isEmpty())
        // 旧版写的 assist.json：没有 samples 这一项。
        val file = File(root, "works/${w.id}/assist.json")
        s.updateAssist(w.id) { it.copy(flavor = "灯下的江湖") }
        assertFalse(JSONObject(file.readText()).has("samples"))
        assertTrue(WorkStore(root).assist(w.id).samples.isEmpty())

        val next = s.updateAssist(w.id) { it.addSample("林月把灯举高了一点。", chapter).addSample("  沈默没说话。  ") }
        assertEquals(listOf("林月把灯举高了一点。", "沈默没说话。"), next.samples.map { it.text })
        assertEquals(listOf(chapter, null), next.samples.map { it.from })
        assertEquals(next.samples, WorkStore(root).assist(w.id).samples)
        // 改别的设置不动样章。
        s.updateAssist(w.id) { it.copy(flavor = "改了口味") }
        assertEquals(next.samples, s.assist(w.id).samples)
        val removed = s.updateAssist(w.id) { it.removeSample(next.samples.first().id) }
        assertEquals(listOf("沈默没说话。"), removed.samples.map { it.text })
    }

    @Test
    fun limitsAreEnforcedOnSaveWithoutTruncating() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val three = WorkAssist().addSample("一").addSample("二").addSample("三")
        assertEquals(3, three.samples.size)
        assertTrue(runCatching { three.addSample("四") }.isFailure)
        assertTrue(runCatching { WorkAssist().addSample("字".repeat(WorkAssist.SAMPLE_CHARS + 1)) }.isFailure)
        assertTrue(runCatching { WorkAssist().addSample("   ") }.isFailure)
        assertEquals(WorkAssist.SAMPLE_CHARS, WorkAssist().addSample("字".repeat(WorkAssist.SAMPLE_CHARS)).samples.single().text.length)
        val four = three.samples + AuthorSample("x", "四")
        assertTrue(runCatching { s.updateAssist(w.id) { it.copy(samples = four) } }.isFailure)
        assertTrue(s.assist(w.id).samples.isEmpty())
    }

    @Test
    fun damagedSamplesQuarantineTheSettingsFile() {
        val root = tmp.newFolder()
        val s = WorkStore(root)
        val w = s.create("渡灯记")
        s.updateAssist(w.id) { it.copy(flavor = "灯下的江湖") }
        val file = File(root, "works/${w.id}/assist.json")
        file.writeText(JSONObject(file.readText()).put("samples", JSONArray().put(JSONObject().put("id", "a"))).toString())
        assertEquals(WorkAssist(), s.assist(w.id))
        assertTrue(File(file.parentFile, "assist.json.damaged").isFile)
    }

    @Test
    fun samplesTravelWithTheBackup() {
        val s = WorkStore(tmp.newFolder())
        val w = s.create("渡灯记")
        val saved = s.updateAssist(w.id) { it.addSample("林月把灯举高了一点。", w.chapters.single().id) }
        val backup = String(s.backup()!!)
        val other = WorkStore(tmp.newFolder())
        assertEquals(1, other.restoreBackup(backup))
        assertEquals(saved.samples, other.assist(w.id).samples)

        val bad = JSONObject(backup)
        bad.getJSONArray("works").getJSONObject(0).getJSONObject("assist").put("samples", "不是数组")
        assertTrue(runCatching { WorkStore(tmp.newFolder()).restoreBackup(bad.toString()) }.isFailure)
    }
}
