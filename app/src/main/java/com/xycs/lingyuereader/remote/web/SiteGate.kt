package com.xycs.lingyuereader.remote.web

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 一个网站的门：同时最多几个请求（[most]，读者可以改，马上生效）、一个接一个至少隔多久（[gap]）。
 *
 * 正在读的那一章（急的）不排队：下载在后面等着，还多给它留一个位子。
 * 网站嫌太多（429、503）时减半、放慢（[tooMany]），顺当了一阵再慢慢加回来（[fine]）。
 */
internal class SiteGate(private val most: () -> Int, private val gap: Long, private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    /** 网站嫌多以后压到几个；没嫌过就不管，只看 [most]。 */
    private var held = Int.MAX_VALUE
    private val limit get() = minOf(held, most())
    private var slow = 0L
    private var smooth = 0
    private var running = 0
    private var urgent = 0
    private var nextAt = Long.MIN_VALUE
    /** 有人进出就加一，等着的重新看一遍。 */
    private val changes = MutableStateFlow(0)

    /** 等到能发请求为止；发完（连正文读完）要 [leave]。[pause] 是书源自己要求的间隔。 */
    suspend fun enter(hurry: Boolean, pause: Long) {
        if (hurry) synchronized(this) { urgent++ }
        try {
            while (true) {
                val seen = changes.value
                val wait = synchronized(this) { tryEnter(hurry, pause) }
                when {
                    wait == 0L -> return
                    wait < 0L -> changes.first { it != seen }
                    else -> withTimeoutOrNull(wait) { changes.first { it != seen } }
                }
            }
        } finally {
            if (hurry) {
                synchronized(this) { urgent-- }
                changes.update { it + 1 }
            }
        }
    }

    /** 0：进去了；正数：还要等这么多毫秒；负数：要等别人出来。 */
    private fun tryEnter(hurry: Boolean, pause: Long): Long {
        if (!hurry && urgent > 0 || running >= limit + (if (hurry) 1 else 0)) return -1
        val time = now()
        if (nextAt > time) return nextAt - time
        running++
        nextAt = time + maxOf(gap, slow, pause)
        return 0
    }

    fun leave() {
        synchronized(this) { running-- }
        changes.update { it + 1 }
    }

    fun tooMany() = synchronized(this) {
        held = maxOf(1, limit / 2)
        slow = (slow * 2).coerceIn(500L, 5_000L)
        smooth = 0
    }

    fun fine() = synchronized(this) {
        if (held >= most() && slow == 0L || ++smooth < SMOOTH) return@synchronized
        smooth = 0
        if (held < most()) held++
        slow = if (slow <= 100L) 0L else slow / 2
    }

    private companion object {
        /** 连着这么多次都顺当，才放开一点。 */
        const val SMOOTH = 20
    }
}
