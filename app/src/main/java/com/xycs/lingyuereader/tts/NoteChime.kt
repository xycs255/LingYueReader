package com.xycs.lingyuereader.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** 听稿时“记上了”的那一声：很短、很轻的一下，叠在朗读上面，不抢音频焦点。放不出来就算了，不耽误记。 */
internal object NoteChime {
    private const val RATE = 22_050
    private const val MILLIS = 220

    private val wave: ShortArray by lazy {
        ShortArray(RATE * MILLIS / 1000) { i ->
            val t = i.toDouble() / RATE
            // 头 5 毫秒渐起，之后自己衰减下去：没有“咔”的一声。
            val envelope = (t / 0.005).coerceAtMost(1.0) * exp(-t * 18)
            ((sin(2 * PI * 880 * t) + 0.35 * sin(2 * PI * 1320 * t)) * envelope * 0.16 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    fun play() {
        runCatching {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(wave.size * 2)
                .build()
            track.write(wave, 0, wave.size)
            track.play()
            Handler(Looper.getMainLooper()).postDelayed({ runCatching { track.release() } }, MILLIS + 200L)
        }
    }
}
