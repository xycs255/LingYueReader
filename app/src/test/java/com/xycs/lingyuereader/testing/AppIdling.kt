package com.xycs.lingyuereader.testing

import androidx.compose.ui.test.IdlingResource
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.xycs.lingyuereader.AppContainer

/**
 * 把应用的后台读写（[com.xycs.lingyuereader.AppDispatchers.io]）登记成 Compose 的空闲资源：
 * waitForIdle、waitUntil 之前先等书架、书签、进度这些读写真的做完，不靠睡一会儿。
 * 每次看的是当前应用的那一份（每个测试是新的 Application）。
 */
object AppIdling : IdlingResource {
    override val isIdleNow: Boolean get() = AppContainer.current.dispatchers.idle

    override fun getDiagnosticMessageIfBusy(): String = "应用的后台读写还没做完"

    /** 登记到 [compose] 上。 */
    fun register(compose: ComposeTestRule) = compose.registerIdlingResource(this)
}
