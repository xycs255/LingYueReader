package com.xycs.lingyuereader.testing

/**
 * 测试里各种等待的上限，统一在这里。
 * 偶发超时先看超时时打出来的现场（界面树、线程、假 AI 收到的请求），不要往上调这些数。
 */
object Timeouts {
    /** 界面、后台流程的默认等待：各测试类原来抄的都是 15 秒。 */
    const val UI = 15_000L

    /** 阅读页、书架几类老测试原来只等 10 秒，迁过来保持不变。 */
    const val SHORT = 10_000L

    /** 等某样东西消失这类短等待（原来写的 5 秒）。 */
    const val BRIEF = 5_000L

    /** 写稿流程测试（不起界面、自己轮询）原来等 20 秒。 */
    const val FLOW = 20_000L
}
