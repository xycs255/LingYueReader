package com.xycs.lingyuereader.testing

import android.os.Looper
import org.robolectric.Shadows.shadowOf

/**
 * 不起界面的测试（直接调 ViewModel、写作流程）轮询等待：每 [pollMillis] 毫秒看一次 [condition]，
 * [pumpMain] 时每次先处理主线程消息（PAUSED 模式下主线程的协程靠这个往下走）。
 * 超时前最后再处理一次、再看一次；仍不成立就打出现场（线程、假 AI 请求），以“等不到：[what]”失败。
 */
fun waitUntil(what: () -> String, timeout: Long = Timeouts.UI, pollMillis: Long = 20, pumpMain: Boolean = false, condition: () -> Boolean) {
    val deadline = System.nanoTime() + timeout * 1_000_000
    while (!condition()) {
        if (System.nanoTime() >= deadline) {
            if (pumpMain) shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            val message = "等不到：${what()}"
            throw TestDump.attach(AssertionError(message), message, null)
        }
        if (pumpMain) shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(pollMillis)
    }
}

fun waitUntil(what: String, timeout: Long = Timeouts.UI, pollMillis: Long = 20, pumpMain: Boolean = false, condition: () -> Boolean) =
    waitUntil({ what }, timeout, pollMillis, pumpMain, condition)
