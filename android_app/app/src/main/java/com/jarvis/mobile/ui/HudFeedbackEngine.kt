package com.jarvis.mobile.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Synthesizes crisp zero-asset sci-fi SFX (boot chime, orb activation pulse, confirmation tone)
 * and synchronized Android haptic pulses without bundling heavy MP3 files.
 */
object HudFeedbackEngine {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun playBootChime(context: Context) {
        triggerHaptic(context, longPulse = false)
        playChirp(startHz = 360.0, endHz = 780.0, durationMs = 240, volume = 0.22f)
    }

    fun playOrbTap(context: Context) {
        triggerHaptic(context, longPulse = false)
        playChirp(startHz = 520.0, endHz = 880.0, durationMs = 110, volume = 0.20f)
    }

    fun playActionSuccess(context: Context) {
        triggerHaptic(context, longPulse = false)
        playChirp(startHz = 620.0, endHz = 960.0, durationMs = 95, volume = 0.16f)
    }

    fun playAlertPulse(context: Context) {
        triggerHaptic(context, longPulse = true)
        playChirp(startHz = 720.0, endHz = 440.0, durationMs = 280, volume = 0.26f)
    }

    fun triggerHaptic(context: Context, longPulse: Boolean) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return
            val ms = if (longPulse) 110L else 28L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amp = if (longPulse) 180 else 95
                vibrator.vibrate(VibrationEffect.createOneShot(ms, amp))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(ms)
            }
        }
    }

    private fun playChirp(startHz: Double, endHz: Double, durationMs: Int, volume: Float) {
        scope.launch {
            runCatching {
                val sampleRate = 22050
                val count = ((sampleRate * durationMs) / 1000).coerceAtLeast(256)
                val samples = ShortArray(count)
                var phase = 0.0
                for (i in 0 until count) {
                    val t = i.toDouble() / count
                    val env = sin(PI * t)
                    val freq = startHz + (endHz - startHz) * t
                    phase += 2.0 * PI * freq / sampleRate
                    val wave = sin(phase) * env * volume
                    samples[i] = (wave * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
                }
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(samples.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(samples, 0, samples.size)
                track.play()
                Thread.sleep((durationMs + 40).toLong())
                track.stop()
                track.release()
            }
        }
    }
}
