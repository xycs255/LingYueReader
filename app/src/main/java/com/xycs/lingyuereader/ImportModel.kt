package com.xycs.lingyuereader

import android.app.Application
import android.net.Uri
import com.xycs.lingyuereader.data.BookParser
import com.xycs.lingyuereader.data.Library
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** 把书收进书架：从书架上选文件导入，从别的应用“用灵阅打开”，或分享过来一段文字。 */
class ImportModel(
    private val app: Application,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val clock: AppClock,
    private val library: Library,
    private val registry: TaskRegistry,
    private val shelf: ShelfModel,
    private val jumps: PageJumps,
    private val message: (String?) -> Unit,
) {
    /** 正在导入书（能取消）。 */
    val running: StateFlow<Boolean> = registry.view { list -> list.any { it.kind == TaskKind.IMPORT } }

    /** 一次选了多个文件时，先问是分别导入还是合成一本。 */
    private val _pending = MutableStateFlow<List<Library.Picked>?>(null)
    val pending: StateFlow<List<Library.Picked>?> = _pending.asStateFlow()

    fun pick(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val picked = withContext(io) { library.describe(uris) }
            val (ok, unsupported) = picked.partition { BookParser.isSupported(it.name) }
            val unsupportedMessage = unsupported.takeIf { it.isNotEmpty() }
                ?.let { "暂不支持：${it.joinToString("、") { file -> file.name }}" }
            if (unsupportedMessage != null) message(unsupportedMessage)
            when {
                ok.size == 1 -> importBooks(ok, merge = false, title = null, precedingMessage = unsupportedMessage)
                ok.size > 1 -> _pending.value = ok
            }
        }
    }

    /** 关掉“分别导入还是合成一本”的对话框；不影响正在进行的导入。 */
    fun dismiss() {
        _pending.value = null
    }

    /** 取消正在进行的导入（导入进度上的“取消导入”）。 */
    fun cancel() {
        _pending.value = null
        registry.cancel(TaskKind.IMPORT)
    }

    /** 导入选好的文件，返回这件任务；别的事正忙时不开（提示一声），返回空。 */
    fun importBooks(files: List<Library.Picked>, merge: Boolean, title: String?, precedingMessage: String? = null): Job? {
        _pending.value = null
        if (files.isEmpty()) return null
        registry.blocker(TaskKind.IMPORT)?.let { other ->
            // 备份、恢复、导入词典等正在进行：不能悄悄丢掉选好的文件。
            message("正在${other.kind.label}，完成后请再导入：${files.joinToString("、") { it.name }}")
            return null
        }
        return registry.launch(scope, TaskKind.IMPORT, title ?: files.first().name) {
            val groups = if (merge) listOf(files) else files.map { listOf(it) }
            val failed = mutableListOf<String>()
            var added = 0
            var joined = 0
            var cancelled = false
            try {
                withContext(io) {
                    val context = currentCoroutineContext()
                    groups.forEachIndexed { i, group ->
                        context.ensureActive()
                        progress(i.toFloat() / groups.size)
                        try {
                            val entry = library.add(group, if (merge) title else null) { context.ensureActive() }
                            added++
                            if (library.rules(entry.id).joinLines) joined++
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            failed += group.first().name + "（${error.message ?: "读取失败"}）"
                        }
                    }
                }
            } catch (_: CancellationException) {
                cancelled = true
            } finally {
                try {
                    withContext(NonCancellable) { shelf.load() }
                    val text = buildString {
                        if (cancelled) append("已取消导入")
                        if (added > 0) {
                            if (isNotEmpty()) append("；")
                            append("已加入 $added 本书")
                        }
                        // 自动接的行说一声，不想要的知道去哪里关。
                        if (joined > 0) append(if (added == 1) "，折断的行已接回成段" else "，其中 $joined 本折断的行已接回成段").append("（可在“净化与分章”里关掉）")
                        if (failed.isNotEmpty()) {
                            if (isNotEmpty()) append("；")
                            append("导入失败：${failed.joinToString("、")}")
                        }
                        if (precedingMessage != null) {
                            if (isNotEmpty()) append("；")
                            append(precedingMessage)
                        }
                    }
                    message(text.takeIf { it.isNotEmpty() })
                } catch (error: Exception) {
                    message("刷新书架失败：${error.message ?: "读取失败"}")
                }
            }
        }
    }

    /**
     * 别的应用分享过来的一段文字（不是文件）：够长的存成一本 TXT 打开（标题用分享的主题或第一行），
     * 太短的多半只是一句话，说一声灵阅只能打开文件。
     */
    fun openSharedText(text: String, subject: String?) {
        val body = text.trim()
        if (body.length < 200) {
            message("灵阅只能打开书的文件；这段文字太短，没有存成书")
            return
        }
        val from = jumps.here
        scope.launch {
            val title = (subject?.trim()?.takeIf { it.isNotEmpty() } ?: body.lineSequence().first().trim()).take(30)
                .replace(Regex("""[\\/:*?"<>|]"""), " ").trim().ifEmpty { "分享的文字" }
            val file = withContext(io) {
                val shared = File(app.cacheDir, "shared").apply { mkdirs() }
                // 导入时已复制进书库：一小时前分享的可以清掉。
                val stale = clock.now() - 3_600_000L
                shared.listFiles()?.filter { it.lastModified() < stale }?.forEach { it.deleteRecursively() }
                // 每次放进各自的文件夹：同一标题再分享一次是新的地址，不会被当成上次那本（文件名仍是标题，书名不变）；
                // 内容一样的照旧找回书架上那本。
                File(shared, UUID.randomUUID().toString()).apply { mkdirs() }
                    .let { File(it, "$title.txt") }.apply { writeText(body) }
            }
            openExternal(listOf(Uri.fromFile(file)), from)
        }
    }

    /**
     * 从别的应用“用灵阅打开”或分享过来的文件：导入（或找回已有的那本）并直接打开。
     * 大文件要导入好几秒：这期间离开了发起时的那一页（[from]）、去做别的了，就不把人拽走，说一声放在书架上了。
     */
    fun openExternal(uris: List<Uri>, from: Long = jumps.here) {
        if (uris.isEmpty()) return
        scope.launch {
            val picked = withContext(io) { library.describe(uris) }.filter { BookParser.isSupported(it.name) }
            if (picked.isEmpty()) {
                message("暂不支持这种文件")
                return@launch
            }
            if (picked.size > 1) {
                // 问“合成一本还是分开导入”的对话框在书架页上：在写作、统计等页时先切过去。
                if (jumps.restartFrom(from)) jumps.selectTab(HomeTab.Shelf)
                else message("收到 ${picked.size} 个文件：回到书架，选怎么导入")
                _pending.value = picked
                return@launch
            }
            registry.launch(scope, TaskKind.OPEN_FILE, picked.single().name) {
                // 先找内容相同的；再找同一来源的（原文件之后改过，比如作者追更）：打开书架上那本，提示可刷新，
                // 而不是再导入一份（导入会因为“已在书架上”被拒绝，书就打不开了）。
                var changedSource = false
                val entry = withContext(io) {
                    runCatching {
                        library.findSame(picked.single())
                            ?: library.findBySource(picked.single())?.also { changedSource = true }
                            ?: library.add(picked, null)
                    }
                }
                shelf.load()
                entry.onSuccess {
                    if (!jumps.restartFrom(from, Screen.Reader(it.id))) message("《${it.title}》已在书架上")
                    else if (changedSource) message("原文件有改动，打开的是书架上的版本；要更新可在书籍详情里选“从原文件刷新”")
                }.onFailure { message("打不开 ${picked.single().name}：${it.message ?: "读取失败"}") }
            }
        }
    }
}
