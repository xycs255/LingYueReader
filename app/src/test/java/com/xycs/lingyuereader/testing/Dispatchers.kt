package com.xycs.lingyuereader.testing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/** 派出来就在当前线程上做完：单测里的一块功能（ShelfModel 这些）从头到尾同步跑，不用等。 */
object Inline : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
}

/** 派出来先攒着，由测试决定什么时候做：用来摆出“这一件还没做完，另一件又来了”。 */
class Held : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    val count: Int get() = synchronized(waiting) { waiting.size }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(waiting) { waiting += block }
    }

    fun runNext() = synchronized(waiting) { waiting.removeFirst() }.run()

    fun runAll() {
        while (count > 0) runNext()
    }
}

/** 能扣住的后台线程：[hold] 以后派来的活先不跑，[letGo] 才放行。给 [com.xycs.lingyuereader.AppDispatchers] 用，测“还没读好”的那一段（[Held] 是单线程的，应用的后台活会从别的线程派来）。 */
class HeldIo : CoroutineDispatcher() {
    private val held = ArrayDeque<Pair<CoroutineContext, Runnable>>()
    private var holding = false

    /** 扣着几件。 */
    val waiting: Int get() = synchronized(this) { held.size }

    fun hold() = synchronized(this) { holding = true }

    /** 放行，之后来的照常跑；[newestFirst] 时后来的先跑。 */
    fun letGo(newestFirst: Boolean = false) {
        val go = synchronized(this) {
            holding = false
            held.toList().also { held.clear() }
        }
        (if (newestFirst) go.asReversed() else go).forEach { (context, block) -> Dispatchers.IO.dispatch(context, block) }
    }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        val kept = synchronized(this) { holding.also { if (it) held += context to block } }
        if (!kept) Dispatchers.IO.dispatch(context, block)
    }
}
