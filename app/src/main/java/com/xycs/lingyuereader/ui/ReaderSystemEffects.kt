package com.xycs.lingyuereader.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.data.ReadingOrientation

// 阅读页在前台时对系统的几样改动，离开时都还原：状态栏、亮度、音量键、方向、常亮。

/** 状态栏图标深浅随阅读背景；全屏时隐藏状态栏，从顶部下滑可临时呼出。 */
@Composable
internal fun SystemBars(darkBackground: Boolean, hidden: Boolean) {
    val view = LocalView.current
    DisposableEffect(darkBackground, hidden) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previousStatus = controller?.isAppearanceLightStatusBars
        val previousNavigation = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = !darkBackground
        controller?.isAppearanceLightNavigationBars = !darkBackground
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hidden) controller?.hide(WindowInsetsCompat.Type.statusBars()) else controller?.show(WindowInsetsCompat.Type.statusBars())
        onDispose {
            controller?.show(WindowInsetsCompat.Type.statusBars())
            if (previousStatus != null) controller?.isAppearanceLightStatusBars = previousStatus
            if (previousNavigation != null) controller?.isAppearanceLightNavigationBars = previousNavigation
        }
    }
}

/** 阅读页单独的屏幕亮度；离开阅读页恢复系统亮度。 */
@Composable
internal fun Brightness(value: Float) {
    val activity = LocalActivity.current
    DisposableEffect(value) {
        val window = activity?.window
        window?.attributes = window?.attributes?.apply {
            screenBrightness = if (value < 0) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else value.coerceIn(0.01f, 1f)
        }
        onDispose {
            window?.attributes = window?.attributes?.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
    }
}

@Composable
internal fun VolumeKeys(enabled: Boolean, onTurn: (Boolean) -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val current by rememberUpdatedState(onTurn)
    DisposableEffect(activity, enabled) {
        activity.volumeKeyHandler = if (enabled) { forward -> current(forward) } else null
        onDispose { activity.volumeKeyHandler = null }
    }
}

/** 阅读页锁定方向，离开阅读页恢复跟随系统。 */
@Composable
internal fun OrientationLock(orientation: ReadingOrientation) {
    val activity = LocalActivity.current ?: return
    DisposableEffect(orientation) {
        activity.requestedOrientation = when (orientation) {
            ReadingOrientation.SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ReadingOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            ReadingOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        onDispose { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}

@Composable
internal fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
