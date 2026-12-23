package com.xycs.lingyuereader.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** 下载、装模型的阶段，给进度条用（离线语音模型和本机 AI 模型共用）。 */
enum class ModelPhase(val label: String) { DOWNLOAD("下载中"), VERIFY("校验中"), EXTRACT("解压中"), IMPORT("导入中") }

/**
 * 要下的一个模型文件。
 * [part] 是下到一半的文件（断点续传从它接着下，装好后删掉）；[spaceNeeded] 是下之前至少要有的可用空间（含解压、改名要的）；
 * [host] 是连不上时说给读者听的服务器名。
 */
class ModelDownload(
    val url: String,
    val bytes: Long,
    val sha256: String,
    val part: File,
    val spaceNeeded: Long,
    val host: String,
    /** [url] 连不上、断了、给的不对时依次换的地址；下了的部分接着用。 */
    val mirrors: List<String> = emptyList(),
)

/**
 * 模型下载器：离线语音模型、本机 AI 模型都走它。
 *
 * - 断点续传：`.part` 文件接着下（Range）；服务器回 206 就追加，回 200（不认 Range）就从头写；`.part` 比总长还长的作废重下。
 * - 校验：下完核对 SHA-256，不对删掉 `.part` 报错（下坏了、被篡改）。
 * - 装：校验过的文件交给调用方装（改名成正式文件、或解压到临时目录再改名），装好删 `.part`；装失败 `.part` 留着，下次不用重下。
 * - 取消：读网络会卡在 read() 里，协程取消管不到它，另起一个等取消的子协程，一取消就断开连接；下了的部分留着。
 * - 换地址：一个地址不行就换下一个（[ModelDownload.mirrors]），都不行才报最后那个的错。
 * - 空间：先看可用空间（拿不到可用空间时不拦）。
 * - 同一个 `.part` 同一时间只有一个在下：第二个等第一个完了再看是不是已经装好，装好了不联网。
 *
 * 出错抛 [fail] 造的异常（各自的类型，界面照旧认）。
 */
class ModelDownloader(
    private val http: OkHttpClient = defaultClient,
    private val fail: (String) -> Exception,
    /** [dir] 所在磁盘的可用空间：测试换成假的。 */
    private val freeSpace: (dir: File) -> Long = { it.usableSpace },
) {
    /**
     * 下载 [d] 并交给 [install] 装好。[installed] 为真（已经装好了）时什么也不做、不联网。
     * [onProgress] 在后台线程回调（阶段、已完成、总数）。
     */
    suspend fun download(
        d: ModelDownload,
        installed: () -> Boolean,
        onProgress: (ModelPhase, Long, Long) -> Unit,
        install: suspend (verified: File) -> Unit,
    ) = withContext(Dispatchers.IO) {
        lockOf(d.part).withLock {
            if (installed()) return@withLock
            val dir = d.part.absoluteFile.parentFile ?: throw fail("下载失败：没有地方放")
            dir.mkdirs()
            if (freeSpace(dir) in 1 until d.spaceNeeded) throw fail("手机空间不够：需要约 ${d.spaceNeeded / 1_000_000} MB")
            if (d.part.length() > d.bytes) d.part.delete()
            if (d.part.length() < d.bytes) fetch(d, onProgress)
            onProgress(ModelPhase.VERIFY, 0, d.bytes)
            if (sha256(d.part) != d.sha256) {
                d.part.delete()
                throw fail("下载的文件校验不对（可能下坏了），请重试")
            }
            install(d.part)
            d.part.delete()
        }
    }

    private suspend fun fetch(d: ModelDownload, onProgress: (ModelPhase, Long, Long) -> Unit) {
        val urls = listOf(d.url) + d.mirrors
        urls.forEachIndexed { i, url ->
            try {
                return fetch(d, url, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                if (i == urls.lastIndex) throw e
            }
        }
    }

    private suspend fun fetch(d: ModelDownload, url: String, onProgress: (ModelPhase, Long, Long) -> Unit) {
        val have = d.part.length()
        val req = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        val call = http.newCall(req)
        coroutineScope {
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            try {
                val response = try {
                    call.execute()
                } catch (e: IOException) {
                    coroutineContext.ensureActive()
                    throw fail("下载失败：连不上 ${d.host}（${e.javaClass.simpleName}）。也可以用电脑下好后从文件导入")
                }
                response.use { r ->
                    if (!r.isSuccessful) throw fail("下载失败：服务器返回 ${r.code}")
                    val append = r.code == 206
                    val body = r.body ?: throw fail("下载失败：没有内容")
                    // 长度对不上的不是我们要的文件（公共 Wi-Fi 的登录页之类），别写进下了一半的文件里。
                    val length = body.contentLength()
                    if (length >= 0 && length != d.bytes - (if (append) have else 0L)) throw fail("下载失败：服务器给的不是这个文件")
                    val done = FileOutputStream(d.part, append).use { out ->
                        body.byteStream().use { input ->
                            copy(input, out, if (append) have else 0L, every = PROGRESS_STEP, progress = { onProgress(ModelPhase.DOWNLOAD, it, d.bytes) }) { e ->
                                fail("下载中断（${e.javaClass.simpleName}），再点一次会接着下")
                            }
                        }
                    }
                    if (done < d.bytes) throw fail("下载中断，再点一次会接着下")
                }
            } finally {
                watcher.cancel()
            }
        }
    }

    companion object {
        /** 下模型用的连接：连接 20 秒、读 60 秒超时（取消时另外马上断开）。 */
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        }

        /** 每下这么多报一次进度。 */
        const val PROGRESS_STEP = 256L * 1024

        /** 按 `.part` 的路径各一把锁：同一个文件不能两个协程一起写。 */
        private val locks = ConcurrentHashMap<String, Mutex>()

        private fun lockOf(part: File): Mutex = locks.getOrPut(part.absoluteFile.normalize().path) { Mutex() }

        /**
         * 把 [input] 抄进 [out]，每 [every] 字节报一次进度（从 [start] 算起），抄完再报一次；返回抄到的总量（含 [start]）。
         * 读出错时：是取消（连接被断开）就按取消处理，否则抛 [interrupted] 造的异常。
         */
        suspend fun copy(
            input: InputStream,
            out: OutputStream,
            start: Long,
            every: Long,
            progress: (Long) -> Unit,
            interrupted: (IOException) -> Exception,
        ): Long {
            val buf = ByteArray(64 * 1024)
            var done = start
            var last = start
            while (true) {
                coroutineContext.ensureActive()
                val n = try {
                    input.read(buf)
                } catch (e: IOException) {
                    coroutineContext.ensureActive()
                    throw interrupted(e)
                }
                if (n < 0) break
                out.write(buf, 0, n)
                done += n
                if (done - last >= every) {
                    last = done
                    progress(done)
                }
            }
            progress(done)
            return done
        }

        fun sha256(f: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
