package com.xycs.lingyuereader

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 任务登记表：谁挡谁、忙不忙、做完出错取消都注销、取消后新的等旧的停下。 */
class TaskRegistryTest {
    private val registry = TaskRegistry()
    private val kinds get() = registry.tasks.value.map { it.kind }

    /** 在 [scope] 里开一件，一直做到 [gate] 放行。 */
    private fun CoroutineScope.hold(kind: TaskKind, key: String = "", gate: CompletableDeferred<Unit>): Job? =
        registry.launch(this, kind, key = key) { gate.await() }

    /** 现在正做着 [running]，能不能再开 [next]。 */
    private fun allowed(running: TaskKind, next: TaskKind, key: String = "一", nextKey: String = "二"): Boolean = runBlocking {
        val registry = TaskRegistry()
        val gate = CompletableDeferred<Unit>()
        assertNotNull(registry.launch(this, running, key = key) { gate.await() })
        (registry.launch(this, next, key = nextKey) {} != null).also { gate.complete(Unit) }
    }

    @Test
    fun onlyImportsDownloadsAndTheOneAtATimeKindsAreHeldBack() {
        val busy = TaskKind.entries.filter { it.busy }.toSet()
        assertEquals(
            "这些算“忙”，和搬进来以前一样",
            setOf(
                TaskKind.IMPORT, TaskKind.REFRESH, TaskKind.BOOK_RULES, TaskKind.GLOBAL_RULES, TaskKind.OPEN_FILE, TaskKind.DICTIONARIES,
                TaskKind.BACKUP, TaskKind.RESTORE, TaskKind.EXPORT_WORK, TaskKind.EXPORT_PACK, TaskKind.PREVIEW,
            ),
            busy,
        )
        for (running in TaskKind.entries) for (next in TaskKind.entries) {
            val expected = when (next) {
                TaskKind.IMPORT -> running !in busy
                TaskKind.DOWNLOAD -> running !in busy && running != TaskKind.DOWNLOAD
                TaskKind.AUTO_BACKUP, TaskKind.OPEN_WEB, TaskKind.NEW_CHAPTERS, TaskKind.VOICE_MODEL, TaskKind.DEVICE_MODEL, TaskKind.DICT_PACK -> running != next
                // 不同作品的预览可以同时。
                else -> true
            }
            assertEquals("正在${running.label}时再${next.label}", expected, allowed(running, next))
        }
        assertFalse("同一部作品的预览一次一件", allowed(TaskKind.PREVIEW, TaskKind.PREVIEW, "渡灯", "渡灯"))
    }

    @Test
    fun staysBusyUntilTheLastOneIsDone() = runBlocking {
        val a = CompletableDeferred<Unit>()
        val b = CompletableDeferred<Unit>()
        val quiet = CompletableDeferred<Unit>()
        val importing = registry.view { list -> list.any { it.kind == TaskKind.IMPORT } }
        val auto = hold(TaskKind.AUTO_BACKUP, gate = quiet)!!
        assertFalse("自动备份悄悄做，不算忙", registry.busy.value)
        val import = hold(TaskKind.IMPORT, gate = a)!!
        assertTrue("登记完马上就是忙，不隔一拍", registry.busy.value && importing.value)
        val refresh = hold(TaskKind.REFRESH, gate = b)!!
        assertEquals(TaskKind.AUTO_BACKUP, registry.tasks.value.first().kind)
        assertEquals(TaskKind.IMPORT, registry.blocker(TaskKind.IMPORT)?.kind)
        a.complete(Unit); import.join()
        assertTrue(registry.busy.value)
        assertFalse(importing.value)
        b.complete(Unit); refresh.join()
        assertFalse(registry.busy.value)
        assertEquals(listOf(TaskKind.AUTO_BACKUP), kinds)
        quiet.complete(Unit); auto.join()
        assertTrue(registry.tasks.value.isEmpty())
    }

    @Test
    fun failedAndCancelledTasksAreTakenOffTheList() = runBlocking {
        val failures = mutableListOf<Throwable>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + CoroutineExceptionHandler { _, e -> failures += e })
        registry.launch(scope, TaskKind.REFRESH) { error("读取失败") }!!.join()
        assertEquals("读取失败", failures.single().message)
        assertFalse(registry.busy.value)

        val running = registry.launch(scope, TaskKind.IMPORT) { awaitCancellation() }!!
        assertTrue(registry.busy.value)
        registry.cancel(TaskKind.IMPORT)
        running.join()
        assertFalse(registry.busy.value)

        // 界面、应用收掉时整个范围一起取消；范围已经没了再开的一件也不留在表里。
        registry.launch(scope, TaskKind.BACKUP) { awaitCancellation() }
        scope.cancel()
        assertTrue(registry.tasks.value.isEmpty())
        registry.launch(scope, TaskKind.RESTORE) { awaitCancellation() }
        assertTrue(registry.tasks.value.isEmpty())
        assertFalse(registry.busy.value)
    }

    @Test
    fun cancelledBeforeItEverStartedIsTakenOffToo() = runBlocking {
        var ran = false
        val job = registry.launch(this, TaskKind.IMPORT) { ran = true }!!
        registry.cancel(TaskKind.IMPORT)
        job.join()
        assertFalse("还没轮到它就取消了", ran)
        assertTrue(registry.tasks.value.isEmpty())
    }

    @Test
    fun cleaningUpAfterACancelStillCountsAsBusy() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val job = registry.launch(this, TaskKind.IMPORT) {
            try {
                started.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) { gate.await() }
            }
        }!!
        started.await()
        registry.cancel(TaskKind.IMPORT)
        assertTrue(registry.tasks.value.single().stopping)
        assertTrue(registry.busy.value)
        assertNull("还在收尾，不能又开一件导入", registry.launch(this, TaskKind.IMPORT) {})
        gate.complete(Unit); job.join()
        assertFalse(registry.busy.value)
    }

    @Test
    fun whatCannotBeCancelledKeepsGoing(): Unit = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val job = hold(TaskKind.RESTORE, gate = gate)!!
        registry.cancel(TaskKind.RESTORE)
        assertFalse(job.isCancelled)
        assertFalse(registry.tasks.value.single().stopping)
        gate.complete(Unit)
    }

    /** 下载、导入模型：取消后马上开的新任务等旧的停下；旧任务收尾时不算“当前”。 */
    @Test
    fun aNewTaskWaitsForTheCancelledOneAndTheOldOneKnowsItIsStale() = runBlocking {
        val log = mutableListOf<String>()
        val oldRunning = CompletableDeferred<Unit>()
        val oldStopping = CompletableDeferred<Unit>()
        val letOldFinish = CompletableDeferred<Unit>()
        var oldWasCurrentAtTheEnd = true
        assertNotNull(registry.launch(this, TaskKind.VOICE_MODEL) {
            try {
                oldRunning.complete(Unit)
                awaitCancellation()
            } finally {
                withContext(NonCancellable) {
                    // 旧任务还在收拾（写文件）。
                    oldStopping.complete(Unit)
                    letOldFinish.await()
                    oldWasCurrentAtTheEnd = current
                    log += "旧的停了"
                }
            }
        })
        assertNull("有一件在做时不再开", registry.launch(this, TaskKind.VOICE_MODEL) { log += "不该开" })
        oldRunning.await()
        registry.cancel(TaskKind.VOICE_MODEL)
        oldStopping.await()
        var newWasCurrent = false
        val next = registry.launch(this, TaskKind.VOICE_MODEL) {
            newWasCurrent = current
            log += "新的开始"
        }
        assertNotNull("取消后马上能开新的", next)
        // 新的那件排着队也算在做，第三件不再开。
        assertNull(registry.launch(this, TaskKind.VOICE_MODEL) { log += "不该开" })
        repeat(3) { yield() }
        assertTrue("旧的没停，新的不动", log.isEmpty())
        letOldFinish.complete(Unit)
        next!!.join()
        assertEquals(listOf("旧的停了", "新的开始"), log.toList())
        assertFalse(oldWasCurrentAtTheEnd)
        assertTrue(newWasCurrent)
        assertTrue(registry.tasks.value.isEmpty())
    }

    @Test
    fun reportsProgressNameAndKey() = runBlocking {
        val half = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val url = registry.view { list -> list.firstOrNull { it.kind == TaskKind.DOWNLOAD }?.key }
        var late: TaskRegistry.Handle? = null
        val job = registry.launch(this, TaskKind.DOWNLOAD, "渡灯", "https://example.com/a.epub") {
            late = this
            progress(0.5f)
            half.complete(Unit)
            gate.await()
        }!!
        assertNull(registry.tasks.value.single().progress)
        assertEquals("https://example.com/a.epub", url.value)
        half.await()
        assertEquals(0.5f, registry.tasks.value.single().progress)
        assertEquals("渡灯", registry.tasks.value.single().name)
        gate.complete(Unit); job.join()
        late!!.progress(0.9f)
        assertTrue("做完以后再报进度不会又冒出来", registry.tasks.value.isEmpty())
        assertNull(url.value)
    }
}
