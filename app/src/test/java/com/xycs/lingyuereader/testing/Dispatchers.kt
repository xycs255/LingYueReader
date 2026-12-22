package com.xycs.lingyuereader.testing

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/** 派出来就在当前线程上做完：单测里的一块功能（ShelfModel 这些）从头到尾同步跑，不用等。 */
object Inline : CoroutineDispatcher() {
    override fun dispatch(context: CoroutineContext, block: Runnable) = block.run()
}

/** 派出来先攒着，由测试决定什么时候做：用来摆出“这一件还没做完，另一件又来了”。 */
class Held : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    val count: Int get() = waiting.size

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        waiting += block
    }

    fun runNext() = waiting.removeFirst().run()

    fun runAll() {
        while (waiting.isNotEmpty()) runNext()
    }
}
