package com.jarvis.mobile.nativecore

import org.json.JSONObject
import kotlin.math.sqrt

data class NativeTelemetry(
    val cpuPct: Int,
    val ramTotalMb: Long,
    val ramAvailMb: Long,
    val threads: Int,
    val uptimeSec: Long,
    val nativeLoaded: Boolean
)

data class AudioDspMetrics(
    val rmsNormalized: Float,
    val peakNormalized: Float,
    val zeroCrossRatio: Float,
    val meter0To100: Int
)

/**
 * Kotlin-to-C++17 JNI bridge to libjarvis_native.so.
 * Falls back cleanly on non-Android JVM unit tests when native .so isn't loaded.
 */
object JarvisNativeEngine {

    @Volatile
    var isNativeLibLoaded: Boolean = false
        private set

    init {
        isNativeLibLoaded = try {
            System.loadLibrary("jarvis_native")
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        }
    }

    private external fun nativeComputeAudioRmsDsp(pcmArray: ShortArray, length: Int): FloatArray
    private external fun nativeReadSystemTelemetry(): String
    private external fun nativeVerifyGgufModelHeader(modelPath: String): String

    fun computeAudioAmplitude(pcmArray: ShortArray, length: Int): AudioDspMetrics {
        if (length <= 0 || pcmArray.isEmpty()) {
            return AudioDspMetrics(0f, 0f, 0f, 0)
        }
        if (isNativeLibLoaded) {
            val res = runCatching { nativeComputeAudioRmsDsp(pcmArray, length) }.getOrNull()
            if (res != null && res.size >= 4) {
                return AudioDspMetrics(
                    rmsNormalized = res[0].coerceIn(0f, 1f),
                    peakNormalized = res[1].coerceIn(0f, 1f),
                    zeroCrossRatio = res[2].coerceIn(0f, 1f),
                    meter0To100 = res[3].toInt().coerceIn(0, 100)
                )
            }
        }
        // Pure JVM fallback for unit test runtime
        val n = minOf(length, pcmArray.size)
        var sumSq = 0.0
        var peak = 0f
        for (i in 0 until n) {
            val f = pcmArray[i] / 32768f
            sumSq += f * f
            val af = kotlin.math.abs(f)
            if (af > peak) peak = af
        }
        val rms = sqrt(sumSq / n).toFloat().coerceIn(0f, 1f)
        val meter = (rms * 380f).toInt().coerceIn(0, 100)
        return AudioDspMetrics(rms, peak.coerceIn(0f, 1f), 0f, meter)
    }

    fun readTelemetry(): NativeTelemetry {
        if (!isNativeLibLoaded) {
            return NativeTelemetry(0, 0L, 0L, 0, 0L, false)
        }
        return runCatching {
            val j = JSONObject(nativeReadSystemTelemetry())
            NativeTelemetry(
                cpuPct = j.optInt("cpuPct", 0),
                ramTotalMb = j.optLong("ramTotalMb", 0L),
                ramAvailMb = j.optLong("ramAvailMb", 0L),
                threads = j.optInt("threads", 0),
                uptimeSec = j.optLong("uptimeSec", 0L),
                nativeLoaded = true
            )
        }.getOrDefault(NativeTelemetry(0, 0L, 0L, 0, 0L, true))
    }

    fun verifyGgufModel(path: String): String {
        if (!isNativeLibLoaded) return """{"valid":false,"reason":"JVM runtime"}"""
        return runCatching { nativeVerifyGgufModelHeader(path) }
            .getOrElse { """{"valid":false,"reason":"${it.message}"}""" }
    }
}
