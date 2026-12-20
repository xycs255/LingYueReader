package com.xycs.lingyuereader

import android.app.Application

/** 灵阅的 Application：一启动先装上闪退记录（[CrashLog]），以后出了意外好查；生产注入口 [container] 也挂在这里。 */
class LingYueApp : Application() {
    /** 时钟、后台线程、AI 通道等（见 [AppContainer]）。测试在打开界面之前可以换一份。 */
    var container: AppContainer = AppContainer().also(AppContainer::install)
        internal set(value) {
            field = value
            AppContainer.install(value)
        }

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
    }
}
