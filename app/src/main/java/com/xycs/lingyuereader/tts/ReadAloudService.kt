package com.xycs.lingyuereader.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.app.ServiceCompat
import com.xycs.lingyuereader.MainActivity
import com.xycs.lingyuereader.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 听书时的前台服务：保住进程，通知栏放上一句、暂停/继续、下一句、停止按钮；
 * 并登记一个媒体会话，耳机线控和蓝牙按键（播放/暂停、上一曲/下一曲）都能控制朗读。
 */
class ReadAloudService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session: MediaSession? = null

    /** 测试用：拿到会话，模拟耳机、蓝牙按键。 */
    internal val sessionToken: MediaSession.Token? get() = session?.sessionToken

    override fun onBind(intent: Intent?): IBinder? = null

    // 听稿时双击是“记一处”：手机在口袋里，听到不对的不用掏出来。
    private val presses = ButtonPresses(scope) { times ->
        when (times) {
            1 -> ReadAloud.toggle()
            2 -> ReadAloud.note()
            else -> ReadAloud.previousSentence()
        }
    }

    // 耳机单击 = 播放/暂停，双击 = 下一句，三击 = 上一句（系统按播放/下一曲/上一曲分发）。
    internal val sessionCallback = object : MediaSession.Callback() {
        override fun onPlay() = ReadAloud.resume()
        override fun onPause() = ReadAloud.pause()
        override fun onStop() = ReadAloud.stop()
        override fun onSkipToNext() = if (reviewing) ReadAloud.note() else ReadAloud.nextSentence()
        override fun onSkipToPrevious() = ReadAloud.previousSentence()
        override fun onCustomAction(action: String, extras: Bundle?) {
            if (action == ACTION_NOTE) ReadAloud.note()
        }

        override fun onMediaButtonEvent(intent: Intent): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            if (!reviewing || key == null) return super.onMediaButtonEvent(intent)
            // 听稿没有“下一曲”这个操作（锁屏上那个位置让给“记一处”），系统就不会替我们分发它，自己接。
            val pressed = key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0
            when (key.keyCode) {
                KeyEvent.KEYCODE_HEADSETHOOK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> if (pressed) presses.press()
                KeyEvent.KEYCODE_MEDIA_NEXT -> if (pressed) ReadAloud.note()
                else -> return super.onMediaButtonEvent(intent)
            }
            return true
        }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "听书", NotificationManager.IMPORTANCE_LOW).apply {
                description = "朗读时显示当前章节和控制按钮"
                setShowBadge(false)
            },
        )
        session = MediaSession(this, "LingYueReadAloud").apply {
            setCallback(sessionCallback)
            isActive = true
        }
        // 媒体样式的通知要带上会话：锁屏、控制中心才显示播放控件。
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            build(ReadAloud.state.value),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0,
        )
        // 拔掉耳机、蓝牙断开：马上暂停，不要突然从扬声器外放。
        ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        scope.launch {
            ReadAloud.state
                .map { s -> s?.let { listOf(it.chapterTitle, it.playing, it.bookTitle, it.review, it.noted) } }
                .distinctUntilChanged()
                .collect { key ->
                    if (key == null) {
                        stopSelf()
                    } else {
                        updateSession(ReadAloud.state.value)
                        manager.notify(NOTIFICATION_ID, build(ReadAloud.state.value))
                    }
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> ReadAloud.toggle()
            ACTION_STOP -> ReadAloud.stop()
            ACTION_PREVIOUS -> ReadAloud.previousSentence()
            ACTION_NEXT -> ReadAloud.nextSentence()
            ACTION_NOTE -> ReadAloud.note()
        }
        return START_NOT_STICKY
    }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && ReadAloud.state.value?.playing == true) ReadAloud.pause()
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(noisy) }
        scope.cancel()
        session?.release()
        session = null
        super.onDestroy()
    }

    private val reviewing: Boolean get() = ReadAloud.state.value?.review == true

    /** “《渡灯》听稿 · 记了 3 处”。 */
    private fun reviewLine(state: ReadAloudState) = "《${state.bookTitle}》听稿" + if (state.noted > 0) " · 记了 ${state.noted} 处" else ""

    private fun updateSession(state: ReadAloudState?) {
        val s = session ?: return
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        // Android 13 起锁屏、控制中心的按钮照这里画：听稿时“下一曲”的位置换成“记一处”。
                        if (state?.review == true) 0L else PlaybackState.ACTION_SKIP_TO_NEXT,
                )
                .apply { if (state?.review == true) addCustomAction(PlaybackState.CustomAction.Builder(ACTION_NOTE, "记一处", R.drawable.ic_media_note).build()) }
                .setState(
                    if (state?.playing == true) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    1f,
                )
                .build(),
        )
        s.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, state?.chapterTitle.orEmpty())
                .putString(MediaMetadata.METADATA_KEY_ALBUM, state?.bookTitle.orEmpty())
                .putString(MediaMetadata.METADATA_KEY_ARTIST, state?.takeIf { it.review }?.let(::reviewLine) ?: "灵阅听书")
                .build(),
        )
    }

    private fun build(state: ReadAloudState?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val playing = state?.playing == true
        fun button(icon: Int, title: String, action: String) =
            Notification.Action.Builder(Icon.createWithResource(this, icon), title, action(this, action)).build()
        val review = state?.takeIf { it.review }
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (review != null) review.chapterTitle else state?.bookTitle ?: "听书")
            .setContentText(if (review != null) reviewLine(review) else state?.chapterTitle.orEmpty())
            .setContentIntent(open)
            // 暂停时可以划掉通知，划掉就停止听书。
            .setDeleteIntent(action(this, ACTION_STOP))
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(button(R.drawable.ic_media_previous, "上一句", ACTION_PREVIOUS))
            .addAction(button(if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play, if (playing) "暂停" else "继续", ACTION_TOGGLE))
            .apply {
                if (review != null) {
                    addAction(button(R.drawable.ic_media_note, "记一处", ACTION_NOTE))
                } else {
                    addAction(button(R.drawable.ic_media_next, "下一句", ACTION_NEXT))
                    addAction(button(R.drawable.ic_media_stop, "停止", ACTION_STOP))
                }
            }
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2).also { style -> session?.let { style.setMediaSession(it.sessionToken) } })
            .build()
    }

    companion object {
        private const val CHANNEL = "read_aloud"
        private const val NOTIFICATION_ID = 1
        const val ACTION_TOGGLE = "com.xycs.lingyuereader.READ_ALOUD_TOGGLE"
        const val ACTION_STOP = "com.xycs.lingyuereader.READ_ALOUD_STOP"
        const val ACTION_PREVIOUS = "com.xycs.lingyuereader.READ_ALOUD_PREVIOUS"
        const val ACTION_NEXT = "com.xycs.lingyuereader.READ_ALOUD_NEXT"
        const val ACTION_NOTE = "com.xycs.lingyuereader.READ_ALOUD_NOTE"

        private fun action(context: Context, action: String): PendingIntent = PendingIntent.getService(
            context,
            action.hashCode(),
            Intent(context, ReadAloudService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
