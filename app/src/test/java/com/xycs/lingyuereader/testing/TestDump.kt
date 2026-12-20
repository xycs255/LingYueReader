package com.xycs.lingyuereader.testing

import android.os.Looper
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.printToString
import org.robolectric.Shadows.shadowOf

/**
 * 等待超时时的现场：界面树（所有窗口）、主线程消息队列、带本应用代码的后台线程、假 AI 收到的请求。
 * 打到标准输出（测试报告 XML 的 system-out 里能看到），也挂在原来的超时异常上（CI 日志的完整堆栈里能看到）。
 */
object TestDump {
    /** 界面树太大（几十章的规划树）时截断，免得一次失败刷掉整屏日志。 */
    private const val TREE_LIMIT = 40_000

    fun scene(compose: ComposeTestRule?): String = buildString {
        if (compose != null) {
            appendLine("---- 界面树（所有窗口） ----")
            val tree = runCatching { compose.onAllNodes(isRoot()).printToString(maxDepth = Int.MAX_VALUE) }.getOrElse { "（取不到界面树：$it）" }
            appendLine(if (tree.length > TREE_LIMIT) tree.take(TREE_LIMIT) + "\n……（截断，共 ${tree.length} 字）" else tree)
        }
        appendLine("---- 主线程 ----")
        appendLine(runCatching {
            val main = shadowOf(Looper.getMainLooper())
            "消息队列${if (main.isIdle) "空闲" else "还有待处理的消息"}；下一条排在 ${main.nextScheduledTaskTime}"
        }.getOrElse { "（取不到主线程状态：$it）" })
        appendLine("---- 后台线程（栈里有本应用代码的） ----")
        val me = Thread.currentThread()
        Thread.getAllStackTraces()
            .filter { (t, stack) -> t != me && t.isAlive && stack.any { it.className.startsWith("com.xycs.lingyuereader") } }
            .forEach { (t, stack) ->
                appendLine("线程 ${t.name}（${t.state}）")
                stack.take(25).forEach { appendLine("    at $it") }
            }
        val ai = FakeAiServer.describeLive()
        if (ai.isNotEmpty()) {
            appendLine("---- 假 AI ----")
            appendLine(ai)
        }
    }

    /**
     * 打出现场、挂到 [error] 上，返回 [error] 本身，好让调用处原样再抛。
     * 挂成 cause（Gradle 的完整堆栈只打 Caused by，不打 Suppressed）；已有 cause 的才挂成 suppressed。
     */
    fun attach(error: Throwable, what: String, compose: ComposeTestRule?): Throwable {
        val scene = scene(compose)
        println("==== 等待超时：$what ====\n$scene==== 现场结束 ====")
        val note = WaitScene("等待超时：$what\n$scene")
        if (error.cause != null || runCatching { error.initCause(note) }.isFailure) error.addSuppressed(note)
        return error
    }
}

/** 挂在超时异常上的现场（只用来带消息，不要堆栈）。 */
class WaitScene(message: String) : Throwable(message, null, false, false)
