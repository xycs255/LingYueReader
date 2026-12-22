package com.xycs.lingyuereader.tts

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** AI、离线语音的音频缓存（[AiSpeaker]）：按真实格式起扩展名、旧的 .mp3 名照样命中、改名失败不留临时文件、清缓存认新旧扩展名和残留的临时文件。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class AiSpeakerCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val wav = Wav.encode(FloatArray(16), 16_000)
    private val mp3 = "ID3".toByteArray() + ByteArray(29)
    private val text = "林月推开门。"

    private fun speaker(dir: File, bytes: ByteArray, calls: AtomicInteger = AtomicInteger(), maxCache: Long = AiSpeaker.MAX_CACHE) = AiSpeaker(
        dir,
        fetch = { _, _ ->
            calls.incrementAndGet()
            bytes
        },
        fingerprint = "渡灯|测试",
        onStart = {},
        onDone = {},
        onError = { _, _ -> },
        maxCache = maxCache,
    )

    private fun tempName(key: String, ext: String) = "$key.$ext.${UUID.randomUUID()}.tmp"

    @Test
    fun offlineWavIsCachedAsWavAndServiceAudioAsMp3() {
        val calls = AtomicInteger()
        val offline = speaker(folder.newFolder("tts-offline"), wav, calls)
        val file = runBlocking { offline.audio(text, null) }
        assertEquals("wav", file.extension)
        assertArrayEquals(wav, file.readBytes())
        // 再要同一句：命中缓存，不再合成。
        assertEquals(file, runBlocking { offline.audio(text, null) })
        assertEquals(1, calls.get())

        val online = speaker(folder.newFolder("tts-ai"), mp3)
        assertEquals("mp3", runBlocking { online.audio(text, null) }.extension)
    }

    @Test
    fun aWavCachedUnderTheOldMp3NameStillHits() {
        val dir = folder.newFolder("tts-offline")
        val calls = AtomicInteger()
        val s = speaker(dir, wav, calls)
        val old = File(dir, s.key(text, null) + ".mp3").apply { writeBytes(wav) }
        assertEquals(old, runBlocking { s.audio(text, null) })
        assertEquals("旧缓存照样用，不重新合成", 0, calls.get())
    }

    @Test
    fun aFailedRenameReportsAndLeavesNoTempFile() {
        val dir = folder.newFolder("tts-offline")
        val s = speaker(dir, wav)
        // 目标位置被一个非空目录占着：临时文件改不过去。
        File(dir, s.key(text, null) + ".wav").apply { mkdirs() }.resolve("占位").writeText("沈默")
        val error = runCatching { runBlocking { s.audio(text, null) } }.exceptionOrNull()
        assertTrue("改名失败要报出来：$error", error is IOException)
        assertTrue("临时文件不能留下", dir.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun trimCountsBothExtensionsAndClearsOnlyStaleTempFilesOfThisCache() {
        val dir = folder.newFolder("tts-offline")
        val now = System.currentTimeMillis()
        fun file(name: String, size: Int, age: Long) = File(dir, name).apply {
            writeBytes(ByteArray(size))
            setLastModified(now - age)
        }
        val hour = 60 * 60 * 1000L
        val staleWav = file(tempName("a".repeat(40), "wav"), 10, AiSpeaker.STALE_TMP_MS + hour)
        val staleMp3 = file(tempName("b".repeat(40), "mp3"), 10, AiSpeaker.STALE_TMP_MS + hour)
        // 刚写的临时文件：可能是别的预取正在写，不能删。
        val fresh = file(tempName("c".repeat(40), "wav"), 10, 0)
        // 不是本模块起的名字：不认，不删。
        val notOurs = file("老周的笔记.tmp", 10, 3 * hour)
        val notOursEither = file("d".repeat(40) + ".tmp", 10, 3 * hour)
        val oldest = file("e".repeat(40) + ".wav", 400, 3 * hour)
        val older = file("f".repeat(40) + ".mp3", 400, 2 * hour)
        val recent = file("0".repeat(40) + ".wav", 400, hour)

        val s = speaker(dir, wav, maxCache = 1_000)
        val made = runBlocking { s.audio(text, null) }

        assertFalse(staleWav.exists())
        assertFalse(staleMp3.exists())
        assertTrue(fresh.exists())
        assertTrue(notOurs.exists())
        assertTrue(notOursEither.exists())
        // 400×3 + 新的一句超过上限 1000：从最久没用的删起（.wav、.mp3 一起排），删到 750 以下为止。
        assertFalse(oldest.exists())
        assertFalse(older.exists())
        assertTrue(recent.exists())
        assertTrue(made.exists())
    }
}
