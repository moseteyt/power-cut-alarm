package io.github.moseteyt.powercutalarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * A two-tone siren made on the spot. Old phones often have no alarm sound left, or one that points
 * to a missing file; this one cannot be missing.
 */
class Siren(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var volumeBefore = -1

    val playing: Boolean get() = track != null

    fun start(loud: Boolean) {
        if (playing) return
        if (loud) {
            volumeBefore = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            setVolume(audio.getStreamMaxVolume(AudioManager.STREAM_ALARM))
        }
        val pcm = samples()
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(pcm.size * 2)
            .build()
            .apply {
                write(pcm, 0, pcm.size)
                setLoopPoints(0, pcm.size, -1)
                play()
            }
    }

    fun stop() {
        track?.release()
        track = null
        // Put the volume back, unless somebody has changed it since.
        if (volumeBefore >= 0 && audio.getStreamVolume(AudioManager.STREAM_ALARM) == audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)) {
            setVolume(volumeBefore)
        }
        volumeBefore = -1
    }

    private fun setVolume(level: Int) = try {
        audio.setStreamVolume(AudioManager.STREAM_ALARM, level, 0)
    } catch (_: SecurityException) {
        // "Do not disturb" with total silence forbids it. The siren still tries to play.
    }

    companion object {
        const val RATE = 22_050

        /** One second: two tones of 0.4 s and a pause, with soft edges so that it does not click. */
        fun samples(): ShortArray {
            val tone = RATE * 2 / 5
            val edge = RATE / 100
            return ShortArray(RATE) { i ->
                val n = i % tone
                if (i >= 2 * tone) return@ShortArray 0
                val hz = if (i < tone) 988.0 else 1319.0
                val soft = min(1.0, min(n, tone - 1 - n) / edge.toDouble())
                // The third harmonic makes it carry through doors on small speakers.
                val wave = 0.75 * sin(2 * PI * hz * n / RATE) + 0.25 * sin(6 * PI * hz * n / RATE)
                (wave * soft * 0.9 * Short.MAX_VALUE).toInt().toShort()
            }
        }
    }
}
