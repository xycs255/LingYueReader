package com.xycs.lingyuereader

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xycs.lingyuereader.ai.AiConfig
import com.xycs.lingyuereader.ai.AiFeature
import com.xycs.lingyuereader.ai.AiPresets
import com.xycs.lingyuereader.ai.TranslateTarget
import com.xycs.lingyuereader.data.Library
import com.xycs.lingyuereader.testing.FakeAiTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.concurrent.TimeUnit

/** 应用级的共用件：时钟、后台线程、AI 通道都挂在 LingYueApp 上，测试能换。 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@LooperMode(LooperMode.Mode.PAUSED)
class AppContainerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Before
    fun setUp() {
        File(app.filesDir, "books").deleteRecursively()
        app.getSharedPreferences("reader", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        while (!condition() && System.nanoTime() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("等待超时", condition())
    }

    @Test
    fun stampsStrictlyIncreaseEvenWithinOneMillisecondOrWhenTheClockGoesBack() {
        var now = 1_000L
        val clock = AppClock { now }
        val first = clock.stamp()
        val second = clock.stamp() // 同一毫秒
        now = 500L // 系统时间往回调了
        val third = clock.stamp()
        now = 2_000L
        val fourth = clock.stamp()
        assertEquals(1_000L, first)
        assertEquals(1_001L, second)
        assertEquals(1_002L, third)
        assertEquals("时间走到前面了就用真时间", 2_000L, fourth)
        assertEquals("now() 只报时间，不推进", 2_000L, clock.now())
    }

    @Test
    fun theIoDispatcherReportsWorkInFlight() = runBlocking {
        val dispatchers = AppDispatchers()
        assertTrue(dispatchers.idle)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val job = launch(dispatchers.io) {
            started.complete(Unit)
            runBlocking { release.await() }
        }
        withTimeout(5_000) { started.await() }
        assertFalse("还在读写", dispatchers.idle)
        release.complete(Unit)
        withTimeout(5_000) { job.join() }
        waitUntilIdle(dispatchers)
        assertTrue(dispatchers.idle)
    }

    /** 任务做完到计数归零之间隔着一次 finally：在后台线程上等它。 */
    private suspend fun waitUntilIdle(dispatchers: AppDispatchers) = withTimeout(5_000) {
        while (!dispatchers.idle) kotlinx.coroutines.yield()
    }

    @Test
    fun eachApplicationHasItsOwnContainer() {
        val lingYue = app as LingYueApp
        assertSame(lingYue.container, AppContainer.of(app))
        val replaced = AppContainer()
        lingYue.container = replaced
        assertSame(replaced, AppContainer.of(app))
        assertSame("没有 Context 的地方也拿到同一份", replaced, AppContainer.current)
    }

    @Test
    fun aiRequestsGoThroughTheContainersTransportAndAreAnsweredByFeature() {
        val fake = FakeAiTransport.byFeature(
            AiFeature.TRANSLATE to "[[1]] Chapter One: Lin Yue\n[[2]] Lin Yue pushed the bamboo door open.\n[[3]] Shen Mo swept the yard.",
        )
        (app as LingYueApp).container = AppContainer(aiTransport = fake)
        val library = Library(app)
        val source = File(app.cacheDir, "渡灯记.txt").apply { writeText("第一章 林月\n　　林月推开竹门，山风灌了进来。\n　　沈默在院里扫落叶。\n") }
        val entry = library.add(library.describe(listOf(Uri.fromFile(source))), null)
        val vm = AppViewModel(app)
        // 地址不会被连：请求走假通道。
        vm.ai.saveConfig(AiConfig(enabled = true, preset = AiPresets.LOCAL, baseUrl = "http://127.0.0.1:9/v1", model = "chat"))
        waitUntil { vm.shelf.books.value.any { it.id == entry.id } }
        vm.reading.ensureLoaded(entry.id)
        waitUntil { vm.reading.book.value?.entry?.id == entry.id }

        vm.translation.translate(0, TranslateTarget.ENGLISH)
        waitUntil { vm.translation.state.value.running == null && vm.translation.state.value.translations.chapters.containsKey(0) }
        val translated = vm.translation.state.value.translations.chapters.getValue(0).second
        assertTrue("译文：$translated", "Lin Yue pushed the bamboo door open." in translated.values)
        assertEquals("已翻译本章", vm.messages.last.value)
        assertEquals(1, fake.requests.size)
        val request = fake.requests.single()
        assertEquals(AiFeature.TRANSLATE, request.feature)
        assertEquals("阅读里的 AI 不记作品", "", request.workId)
        assertTrue(request.url.toString().endsWith("/v1/chat/completions"))
        // 用量照常记账，算在翻译上（假通道回的是正常的流式回答）。
        waitUntil { vm.ai.usage.value.days.values.flatten().any { it.feature == AiFeature.TRANSLATE.name } }
    }
}
