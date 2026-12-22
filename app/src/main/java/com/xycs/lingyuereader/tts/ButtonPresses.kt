package com.xycs.lingyuereader.tts

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 数线控耳机的一个键连着按了几下：[gap] 毫秒里没有再按就算按完，把次数交给 [done]；按满三下马上交，不再等。
 * 系统只认一下和两下（两下当“下一曲”），听稿要用到三下，所以自己数。蓝牙耳机多半自己数好了发“下一曲”“上一曲”，不经过这里。
 */
internal class ButtonPresses(private val scope: CoroutineScope, private val gap: Long = GAP_MS, private val done: (Int) -> Unit) {
    private var count = 0
    private var waiting: Job? = null

    fun press() {
        waiting?.cancel()
        count++
        if (count >= MOST) finish() else waiting = scope.launch {
            delay(gap)
            finish()
        }
    }

    private fun finish() {
        val n = count
        count = 0
        waiting = null
        done(n)
    }

    private companion object {
        /** 比系统的双击间隔（300 毫秒）宽一点：隔着口袋按，手没那么快。 */
        const val GAP_MS = 380L
        const val MOST = 3
    }
}
