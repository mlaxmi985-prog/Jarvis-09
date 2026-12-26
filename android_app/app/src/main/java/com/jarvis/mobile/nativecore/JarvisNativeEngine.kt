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
    private external fun nativeExtractDnsQueryDomain(packet: ByteArray, length: Int): String
    private external fun nativeBuildDnsNxdomainResponse(packet: ByteArray, length: Int): ByteArray?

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

    fun extractDnsQueryDomain(packet: ByteArray, length: Int = packet.size): String {
        val len = minOf(length, packet.size)
        if (len < 28) return ""
        if (isNativeLibLoaded) {
            val res = runCatching { nativeExtractDnsQueryDomain(packet, len) }.getOrNull()
            if (res != null) return res
        }
        return parseDnsQueryDomainFallback(packet, len)
    }

    fun buildDnsNxdomainResponse(packet: ByteArray, length: Int = packet.size): ByteArray? {
        val len = minOf(length, packet.size)
        if (len < 28) return null
        if (isNativeLibLoaded) {
            val res = runCatching { nativeBuildDnsNxdomainResponse(packet, len) }.getOrNull()
            if (res != null && res.size == len) return res
        }
        return buildDnsNxdomainResponseFallback(packet, len)
    }

    fun parseDnsQueryDomainFallback(packet: ByteArray, len: Int): String {
        if (len < 28) return ""
        val ver = (packet[0].toInt() ushr 4) and 0x0F
        val proto = packet[9].toInt() and 0xFF
        if (ver != 4 || proto != 17) return ""
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || len < ihl + 20) return ""
        val dstPort = ((packet[ihl + 2].toInt() and 0xFF) shl 8) or (packet[ihl + 3].toInt() and 0xFF)
        if (dstPort != 53) return ""
        val dnsStart = ihl + 8
        val qdCount = ((packet[dnsStart + 4].toInt() and 0xFF) shl 8) or (packet[dnsStart + 5].toInt() and 0xFF)
        if (qdCount < 1) return ""

        val sb = StringBuilder()
        var pos = dnsStart + 12
        while (pos < len) {
            val labelLen = packet[pos++].toInt() and 0xFF
            if (labelLen == 0 || (labelLen and 0xC0) != 0) break
            if (pos + labelLen > len) return ""
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 0 until labelLen) {
                sb.append((packet[pos++].toInt() and 0xFF).toChar().lowercaseChar())
            }
            if (sb.length > 253) break
        }
        return sb.toString()
    }

    fun buildDnsNxdomainResponseFallback(packet: ByteArray, len: Int): ByteArray? {
        if (len < 28) return null
        val ihl = (packet[0].toInt() and 0x0F) * 4
        val ver = (packet[0].toInt() ushr 4) and 0x0F
        val proto = packet[9].toInt() and 0xFF
        if (ver != 4 || proto != 17 || ihl < 20 || len < ihl + 20) return null

        val out = packet.copyOf(len)
        for (i in 0 until 4) {
            val tmp = out[12 + i]
            out[12 + i] = out[16 + i]
            out[16 + i] = tmp
        }
        out[10] = 0
        out[11] = 0
        var sum = 0
        var idx = 0
        while (idx < ihl) {
            sum += ((out[idx].toInt() and 0xFF) shl 8) or (out[idx + 1].toInt() and 0xFF)
            idx += 2
        }
        while ((sum ushr 16) != 0) sum = (sum and 0xFFFF) + (sum ushr 16)
        val csum = sum.inv() and 0xFFFF
        out[10] = ((csum ushr 8) and 0xFF).toByte()
        out[11] = (csum and 0xFF).toByte()

        val s0 = out[ihl]; val s1 = out[ihl + 1]
        out[ihl] = out[ihl + 2]; out[ihl + 1] = out[ihl + 3]
        out[ihl + 2] = s0; out[ihl + 3] = s1
        out[ihl + 6] = 0; out[ihl + 7] = 0

        val dnsStart = ihl + 8
        out[dnsStart + 2] = ((out[dnsStart + 2].toInt() and 0x01) or 0x81).toByte()
        out[dnsStart + 3] = 0x83.toByte()
        for (i in 6..11) out[dnsStart + i] = 0
        return out
    }
}
