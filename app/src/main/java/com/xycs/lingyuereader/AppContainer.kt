package com.xycs.lingyuereader

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xycs.lingyuereader.ai.AiTransport
import com.xycs.lingyuereader.ai.HttpAiTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext

/**
 * 生产注入口：时钟、后台线程、发 AI 请求的通道、停一下再存、动效开关，都从这里拿，不各自写死。挂在 [LingYueApp] 上，
 * 一个应用进程一份；测试里每个用例都是新的 Application，也就是新的一份，不用手动复位。
 * 测试要换（假时钟、假 AI 通道、不真等的“停一下”）时，在打开界面、建 [AppViewModel] 之前把 [LingYueApp.container] 换掉。
 */
class AppContainer(
    val clock: AppClock = AppClock(),
    val dispatchers: AppDispatchers = AppDispatchers(),
    val aiTransport: AiTransport = HttpAiTransport(),
    /** 后台“停一下再存”的那一停（写作台的要点、视角与伏笔）：测试里换成手动放行，不真等。 */
    val pause: suspend (millis: Long) -> Unit = { delay(it) },
) {
    /**
     * 应用级的协程：页面关了、ViewModel 清掉也要写完的持久写（退出阅读页时存进度这类）。
     * 一项失败不影响别的（[SupervisorJob]）。
     */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatchers.io + CoroutineName("app"))

    /** 墨水屏 / 省电、系统关了动画：见 [com.xycs.lingyuereader.ui.Effects]。 */
    val effects = EffectsState()

    companion object {
        /** 没有 [LingYueApp] 时（纯 JVM 的单元测试）用的一份。 */
        private val detached by lazy { AppContainer() }

        @Volatile private var installed: AppContainer? = null

        /**
         * 当前应用的那一份。只给拿不到 Context 的地方用（动效开关被几百处动画参数读，见 [com.xycs.lingyuereader.ui.Effects]）；
         * 有 Context 的用 [of]。
         */
        val current: AppContainer get() = installed ?: detached

        internal fun install(container: AppContainer) {
            installed = container
        }

        /** [context] 所在应用的那一份；不是灵阅自己的 Application（个别测试）时用 [current]。 */
        fun of(context: Context): AppContainer = (context.applicationContext as? LingYueApp)?.container ?: current
    }
}

/**
 * 时钟。[now] 是墙上时间；[stamp] 给要按先后排的记录用（书的打开时间、书签、批注的时间）：
 * 严格递增，同一毫秒里连着要两次也分得出先后，系统时间往回调了也不倒退。
 */
class AppClock(private val source: () -> Long = System::currentTimeMillis) {
    private val last = AtomicLong(Long.MIN_VALUE)

    fun now(): Long = source()

    fun stamp(): Long {
        val now = source()
        return last.updateAndGet { prev -> if (prev == Long.MIN_VALUE || now > prev) now else prev + 1 }
    }
}

/**
 * 后台线程。[io] 记着有几件活正在跑（[idle]）：界面测试把它登记成 Compose 的空闲资源，
 * 等书架、书签这些读写真的做完再往下查，不靠睡一会儿。
 */
class AppDispatchers(
    io: CoroutineDispatcher = Dispatchers.IO,
    val default: CoroutineDispatcher = Dispatchers.Default,
    val main: CoroutineDispatcher = Dispatchers.Main,
) {
    private val running = AtomicInteger()

    val io: CoroutineDispatcher = Counting(io, running)

    /** [io] 上没有正在跑、排着队的活。 */
    val idle: Boolean get() = running.get() == 0

    /** 派到 [inner] 上的每件活，派出时加一、跑完减一。 */
    private class Counting(private val inner: CoroutineDispatcher, private val running: AtomicInteger) : CoroutineDispatcher() {
        override fun isDispatchNeeded(context: CoroutineContext): Boolean = inner.isDispatchNeeded(context)

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            running.incrementAndGet()
            try {
                inner.dispatch(context) {
                    try {
                        block.run()
                    } finally {
                        running.decrementAndGet()
                    }
                }
            } catch (e: Throwable) {
                running.decrementAndGet()
                throw e
            }
        }

        override fun toString(): String = "Counting($inner)"
    }
}

/**
 * 动效开关的现值：[reduced] 是墨水屏 / 省电模式（设置里的开关），[systemNoMotion] 是系统关了动画
 * （无障碍“移除动画”或动画时长缩放为 0，[MainActivity] 回到前台时重读）。都是快照状态，改了界面跟着变。
 */
class EffectsState {
    var reduced by mutableStateOf(false)
    var systemNoMotion by mutableStateOf(false)
}
