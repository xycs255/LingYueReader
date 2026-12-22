package com.xycs.lingyuereader

import android.content.SharedPreferences
import androidx.core.content.edit

/** 编辑器的一次性提示（不分作品，整个应用记一次）。 */
class EditorTips(private val prefs: SharedPreferences) {
    /** “菜单挪到底部了”还没提示过。 */
    fun tabsPending(): Boolean = !prefs.getBoolean("tabs_tip", false)

    /** 提示过了：以后打开哪部作品的编辑器都不再提示。 */
    fun tabsShown() {
        prefs.edit { putBoolean("tabs_tip", true) }
    }
}
