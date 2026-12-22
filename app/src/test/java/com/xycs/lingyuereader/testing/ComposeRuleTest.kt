package com.xycs.lingyuereader.testing

import android.os.Looper
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 界面测试要用 `junit4.v2` 里的规则：LaunchedEffect 里 `withContext(io)` 之后回到主线程接着跑，和真机一样。
 *
 * 旧规则（`junit4` 里同名的那几个）不切回来，直接在 IO 线程上接着跑、写状态。主线程这时正好在重组的话，改动会丢：
 * 这次重组看的是改动之前的快照；而 Recomposer 收到改动通知时，这个状态还没有在组合里读过，通知就被略过。
 * 净化与分章页（`rulesRead && source != null`，先读规则、后读原文）因此偶尔一直停在“正在读取规则和原文……”。
 * 新测试别再用旧规则，由 [TestSourceRatchetTest] 看着。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ComposeRuleTest {
    @get:Rule
    val compose = createComposeRule()

    private val ui = ComposeUi(compose)

    private val start = CountDownLatch(1)
    private val aboutToWrite = CountDownLatch(1)
    private val composing = CountDownLatch(1)
    private val written = CountDownLatch(1)

    /** 分两步读，第二步读到的 [source] 在第一步读完之前不会被组合读到。两处等待让“写”正好落在重组中间（只有不在主线程上写时才会等）。 */
    @Composable
    private fun TwoStepPage() {
        var ready by remember { mutableStateOf(false) }
        var source by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { start.await() }
            ready = true
            val text = withContext(Dispatchers.IO) { "原文" }
            aboutToWrite.countDown()
            if (!Looper.getMainLooper().isCurrentThread) composing.await(5, TimeUnit.SECONDS)
            source = text
            Snapshot.sendApplyNotifications()
            written.countDown()
        }
        if (ready && aboutToWrite.count == 0L && written.count > 0) {
            composing.countDown()
            written.await(5, TimeUnit.SECONDS)
        }
        BasicText(if (ready && source != null) "读好了" else "正在读取")
    }

    @Test
    fun aStateWrittenAfterBackgroundWorkIsNeverLost() {
        compose.setContent { TwoStepPage() }
        ui.waitForText("正在读取")
        start.countDown()
        // 旧规则下，这时 IO 线程已经跑到写之前；新规则要等主线程往下走，这里等不到，照常继续。
        aboutToWrite.await(200, TimeUnit.MILLISECONDS)
        ui.waitForText("读好了")
    }
}
