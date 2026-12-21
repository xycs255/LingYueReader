package com.xycs.lingyuereader.tts

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.PowerManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * AI 语音的播放器：一句句向服务商要音频（服务商给 mp3，离线语音是 WAV），边放边预取后面 [AHEAD] 句，音频按“服务商+声音+文字”缓存在本机
 * （重听、往回跳不再花钱）。每句开始、读完、出错都回调，和系统语音的回调一样用。
 *
 * 缓存文件名是“键.扩展名”，扩展名按合成出的真实格式定（[audioExtension]）。以前离线语音的 WAV 也存成 .mp3：
 * 查缓存时两种扩展名都认，这些旧文件照样命中（播放器按文件内容认格式，不看扩展名），到时候和别的一样按久没用淘汰。
 */
class AiSpeaker(
    private val cacheDir: File,
    /** 合成一句：返回音频字节；[voice] 为空用默认声音。出错时抛出带中文说明的异常。 */
    private val fetch: suspend (text: String, voice: String?) -> ByteArray,
    /** 缓存键里区分服务商、模型、声音、风格。 */
    private val fingerprint: String,
    private val onStart: (id: String) -> Unit,
    private val onDone: (id: String) -> Unit,
    private val onError: (id: String, message: String) -> Unit,
    /**
     * 听书时不让 CPU 睡下（不计引用次数的 PARTIAL_WAKE_LOCK）：锁屏后句子之间还要合成下一句，离线语音在手机上合成，慢时要好几秒，
     * 只靠播放器的唤醒锁，句与句之间就会停住。开始读时拿，每句续一次时限，停下、出错、释放时放；忘了放也会到时自己失效。
     */
    private val wakeLock: PowerManager.WakeLock? = null,
    /** 缓存上限；测试调小。 */
    private val maxCache: Long = MAX_CACHE,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null
    private var player: MediaPlayer? = null

    /** 语速（0.5–2）。 */
    var speed: Float = 1f
        set(value) {
            field = value
            player?.let { p -> runCatching { if (p.isPlaying) p.playbackParams = p.playbackParams.setSpeed(value) } }
        }

    /** 一句：身份、文字、用哪个声音（为空用默认，讲书两人对谈时各用各的）。 */
    data class Item(val id: String, val text: String, val voice: String? = null)

    /** 从头依次读 [items]（句子的身份、文字）；先停掉正在读的。 */
    fun play(items: List<Pair<String, String>>) = playItems(items.map { Item(it.first, it.second) })

    fun playItems(items: List<Item>) {
        stop()
        if (items.isEmpty()) return
        keepAwake()
        job = scope.launch {
            // 预取的句子出错只记在它自己的结果里：后面的句子先失败时不能连带取消整个朗读，轮到它时再报。
            val pending = HashMap<Int, Deferred<Result<File>>>()
            fun prefetch(i: Int) {
                if (i in items.indices && i !in pending) {
                    pending[i] = async(Dispatchers.IO) {
                        try {
                            Result.success(audio(items[i].text, items[i].voice))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Result.failure(e)
                        }
                    }
                }
            }
            for (i in items.indices) {
                keepAwake()
                for (k in i..i + AHEAD) prefetch(k)
                val id = items[i].id
                val file = pending.remove(i)!!.await().getOrElse { e ->
                    onError(id, e.message ?: "语音合成失败")
                    return@launch
                }
                onStart(id)
                val ok = playFile(file)
                if (!ok) {
                    onError(id, "播放音频失败")
                    return@launch
                }
                onDone(id)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        wakeLock?.let { lock -> runCatching { if (lock.isHeld) lock.release() } }
    }

    /** 拿住（或续上）唤醒锁，每次最多 [AWAKE_MS]。 */
    private fun keepAwake() {
        wakeLock?.let { lock -> runCatching { lock.acquire(AWAKE_MS) } }
    }

    fun release() {
        stop()
        scope.cancel()
    }

    /** 取一句的音频：先看缓存，没有就合成后存下。 */
    internal suspend fun audio(text: String, voice: String?): File {
        val key = key(text, voice)
        cached(key)?.let { file ->
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        val bytes = fetch(text, voice)
        val file = File(cacheDir, key + "." + audioExtension(bytes))
        withContext(Dispatchers.IO) {
            cacheDir.mkdirs()
            // 同一句在预取范围里出现两次时会同时合成：各写各的临时文件，改名时后到的为准，不会写坏。
            val tmp = File(cacheDir, file.name + "." + java.util.UUID.randomUUID() + TMP_SUFFIX)
            try {
                tmp.writeBytes(bytes)
                // 改名失败（缓存目录刚被系统清掉之类）：同一句别的预取已经存好了就用它，不然这句报错；临时文件都不留。
                if (!tmp.renameTo(file) && !(file.isFile && file.length() > 0)) throw java.io.IOException("语音缓存存不下，请检查手机存储空间")
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            trim()
        }
        return file
    }

    /** 缓存里这句的音频；新旧扩展名都认（见类说明）。 */
    private fun cached(key: String): File? =
        EXTENSIONS.map { File(cacheDir, "$key.$it") }.firstOrNull { it.isFile && it.length() > 0 }

    /** 放完一句：返回是否正常放完。协程取消时停下并释放。 */
    private suspend fun playFile(file: File): Boolean = suspendCancellableCoroutine { cont ->
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(file.path)
            p.setOnCompletionListener {
                if (player === p) player = null
                p.release()
                if (cont.isActive) cont.resume(true)
            }
            p.setOnErrorListener { _, _, _ ->
                if (player === p) player = null
                p.release()
                if (cont.isActive) cont.resume(false)
                true
            }
            p.prepare()
            p.start()
            if (speed != 1f) runCatching { p.playbackParams = p.playbackParams.setSpeed(speed) }
        } catch (e: Exception) {
            file.delete()
            if (player === p) player = null
            p.release()
            if (cont.isActive) cont.resume(false)
        }
        cont.invokeOnCancellation {
            runCatching { p.stop() }
            p.release()
            if (player === p) player = null
        }
    }

    internal fun key(text: String, voice: String?): String {
        val md = MessageDigest.getInstance("SHA-1")
        md.update(fingerprint.toByteArray())
        md.update(0)
        voice?.let { md.update(it.toByteArray()) }
        md.update(0)
        md.update(text.toByteArray())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * 缓存超过 [maxCache] 时删掉最久没用的音频（.mp3、.wav 都算）。顺带删掉本模块留下的临时文件
     * （“键.扩展名.随机串.tmp”，合成到一半被杀掉之类）：只删放了 [STALE_TMP_MS] 以上的，正在写的别的预取不碰。
     */
    private fun trim() {
        val all = cacheDir.listFiles() ?: return
        val staleBefore = System.currentTimeMillis() - STALE_TMP_MS
        all.filter { TMP_NAME.matches(it.name) && it.lastModified() < staleBefore }.forEach { it.delete() }
        val files = all.filter { f -> f.isFile && EXTENSIONS.any { f.name.endsWith(".$it") } }
        var total = files.sumOf { it.length() }
        if (total <= maxCache) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= maxCache * 3 / 4) break
            total -= f.length()
            f.delete()
        }
    }

    companion object {
        const val AHEAD = 3
        /** 唤醒锁每句续的时限：合成加播放一句用不了这么久，出了岔子也不会一直耗电。 */
        const val AWAKE_MS = 10 * 60 * 1000L
        const val MAX_CACHE = 80L * 1024 * 1024

        /** 缓存用的扩展名：查缓存、清缓存都认这几种。 */
        private val EXTENSIONS = listOf("wav", "mp3")
        private const val TMP_SUFFIX = ".tmp"
        /** 本模块的临时文件名：40 位十六进制的键、扩展名、UUID、.tmp。 */
        private val TMP_NAME = Regex("""[0-9a-f]{40}\.(?:wav|mp3)\.[0-9a-f-]{36}\.tmp""")
        /** 临时文件放了这么久还在，就是没人要的残留（写一句、改名只要一眨眼）。 */
        internal const val STALE_TMP_MS = 10 * 60 * 1000L

        /** 按文件头认格式：RIFF…WAVE 是 WAV（离线语音），别的照服务商的约定当 mp3。 */
        internal fun audioExtension(bytes: ByteArray): String {
            fun at(offset: Int, tag: String) = bytes.size >= offset + tag.length && tag.indices.all { bytes[offset + it] == tag[it].code.toByte() }
            return if (at(0, "RIFF") && at(8, "WAVE")) "wav" else "mp3"
        }
    }
}
