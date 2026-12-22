package com.xycs.lingyuereader.testing

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 手动放行的“停一下再存”，装进 [com.xycs.lingyuereader.AppContainer.pause]：产品里停的那几百毫秒不真等，测试说到时间了才接着走。
 * 停之前、停之后各是什么样都能查，也不会因为机器忙、测试自己慢了半拍就提前存。
 */
class ManualPause {
    private val passed = MutableStateFlow(0)

    /** 每次要停多久，按先后。 */
    val asked: MutableList<Long> = CopyOnWriteArrayList()

    suspend fun pause(millis: Long) {
        val at = passed.value
        asked += millis
        passed.first { it > at }
    }

    /**
     * 时间到：正停着的都接着走。停一下是在后台线程上开始的，可能这时还没停下来，所以放在等结果的条件里调
     * （`ui.waitFor { pause.letGo(); 存好了 }`），每看一次放行一次。
     */
    fun letGo() = passed.update { it + 1 }
}
