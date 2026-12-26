package com.jarvis.mobile.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.util.Log
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

/**
 * Unified Offline Voice Engine:
 * - Vosk Hindi & Indian-English STT (extracted from bundled assets on demand)
 * - Sherpa-ONNX + Piper Neural Hindi (hi_IN-rohan-medium) & English (en_US-amy-low) TTS with Android TTS fallback
 * - Shared 16kHz AudioRecord capture supporting live RMS orb meter, biometric audio slice,
 *   WAV sample recording for My Voice Setup, and instant VAD barge-in interrupt.
 */
class OfflineVoiceEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var voskHiModel: Model? = null
    private var voskEnModel: Model? = null

    private var sherpaHiTts: OfflineTts? = null
    private var sherpaEnTts: OfflineTts? = null
    private var phonemizerReady = false
    private var systemTts: TextToSpeech? = null
    private var systemTtsReady = false

    private var listenJob: Job? = null
    private var sampleRecordJob: Job? = null

    @Volatile
    var isListening: Boolean = false
        private set

    @Volatile
    var isRecordingSample: Boolean = false
        private set

    @Volatile
    var isSpeaking: Boolean = false
        private set

    @Volatile
    private var stopTtsRequested: Boolean = false

    private var activeAudioTrack: AudioTrack? = null
    private val recentSpeechFloats = ArrayList<Float>(16000 * 6)

    @Volatile
    var lastSpokenSamples: FloatArray = FloatArray(0)
        private set

    init {
        initSystemTtsFallback()
    }

    private fun initSystemTtsFallback() {
        runCatching {
            systemTts = TextToSpeech(appContext) { status ->
                systemTtsReady = (status == TextToSpeech.SUCCESS)
                if (systemTtsReady) {
                    val hiLocale = Locale.Builder().setLanguage("hi").setRegion("IN").build()
                    val res = systemTts?.isLanguageAvailable(hiLocale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                    if (res >= TextToSpeech.LANG_AVAILABLE) {
                        systemTts?.language = hiLocale
                    } else {
                        systemTts?.language = Locale.US
                    }
                }
            }
        }
    }

    fun hasBundledVoskModels(): Boolean {
        val list = appContext.assets.list("models/stt") ?: emptyArray()
        return list.isNotEmpty()
    }

    fun hasBundledSherpaTts(): Boolean {
        val list = appContext.assets.list("models/tts") ?: emptyArray()
        return list.isNotEmpty()
    }

    suspend fun ensureSttLoaded(lang: String): Result<Model> = withContext(Dispatchers.IO) {
        runCatching {
            val isHi = lang.lowercase().startsWith("hi")
            if (isHi && voskHiModel != null) return@runCatching voskHiModel!!
            if (!isHi && voskEnModel != null) return@runCatching voskEnModel!!

            val sttAssets = appContext.assets.list("models/stt") ?: emptyArray()
            val folderName = if (isHi) {
                sttAssets.firstOrNull { it.contains("hi", true) } ?: sttAssets.firstOrNull()
            } else {
                sttAssets.firstOrNull { it.contains("en", true) } ?: sttAssets.firstOrNull()
            } ?: throw IllegalStateException("Bundled Vosk STT models not found under assets/models/stt")

            val targetDir = File(appContext.filesDir, "models/stt/$folderName")
            val marker = File(targetDir, ".ready")
            if (!marker.exists()) {
                copyAssetDir("models/stt/$folderName", targetDir)
                marker.writeText("ok")
            }

            val loaded = Model(targetDir.absolutePath)
            if (isHi) voskHiModel = loaded else voskEnModel = loaded
            loaded
        }
    }

    private fun ensureSherpaTtsLoaded(preferHindi: Boolean): OfflineTts? {
        if (preferHindi && sherpaHiTts != null) return sherpaHiTts
        if (!preferHindi && sherpaEnTts != null) return sherpaEnTts

        return synchronized(this) {
            try {
                if (!phonemizerReady) {
                    piperPhonemizeInitialize(appContext)
                    phonemizerReady = true
                }
                val ttsFolders = appContext.assets.list("models/tts") ?: emptyArray()
                val dirName = if (preferHindi) {
                    ttsFolders.firstOrNull { it.contains("hi", true) } ?: ttsFolders.firstOrNull()
                } else {
                    ttsFolders.firstOrNull { it.contains("en", true) } ?: ttsFolders.firstOrNull()
                } ?: return@synchronized null

                val dirAssetPath = "models/tts/$dirName"
                val inner = appContext.assets.list(dirAssetPath) ?: emptyArray()
                val onnxName = inner.firstOrNull { it.endsWith(".onnx", ignoreCase = true) } ?: return@synchronized null

                val cfg = getOfflineTtsConfig(
                    modelDir = dirAssetPath,
                    modelName = onnxName,
                    numThreads = 2
                )
                val engine = OfflineTts(assetManager = appContext.assets, config = cfg)
                if (preferHindi) sherpaHiTts = engine else sherpaEnTts = engine
                engine
            } catch (t: Throwable) {
                Log.e(TAG, "Sherpa OfflineTts init failed", t)
                null
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startListening(
        languageCode: String,
        bargeInStopCallback: () -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String, FloatArray) -> Unit,
        onRmsLevel: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isListening) return
        stopTtsRequested = false
        listenJob = scope.launch {
            isListening = true
            var audioRecord: AudioRecord? = null
            var recognizer: Recognizer? = null
            try {
                val model = ensureSttLoaded(languageCode).getOrThrow()
                recognizer = Recognizer(model, 16000f)

                val minBuf = AudioRecord.getMinBufferSize(
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                audioRecord.startRecording()
                synchronized(recentSpeechFloats) { recentSpeechFloats.clear() }

                val shortBuf = ShortArray(minBuf / 2)
                val byteBuf = ByteArray(shortBuf.size * 2)
                var loudStreak = 0

                while (isActive && isListening) {
                    val readShorts = audioRecord.read(shortBuf, 0, shortBuf.size)
                    if (readShorts <= 0) continue

                    var sumSq = 0.0
                    synchronized(recentSpeechFloats) {
                        for (i in 0 until readShorts) {
                            val s = shortBuf[i]
                            byteBuf[i * 2] = (s.toInt() and 0xFF).toByte()
                            byteBuf[i * 2 + 1] = ((s.toInt() ushr 8) and 0xFF).toByte()
                            val f = s / 32768f
                            sumSq += (f * f)
                            if (recentSpeechFloats.size >= 16000 * 6) {
                                recentSpeechFloats.removeAt(0)
                            }
                            recentSpeechFloats.add(f)
                        }
                    }

                    val rms = sqrt(sumSq / readShorts.coerceAtLeast(1))
                    val meter = ((rms * 350.0).toInt()).coerceIn(0, 100)
                    onRmsLevel(meter)

                    // Natural Barge-In: if Jarvis is speaking and user speaks clearly, interrupt playback
                    if (isSpeaking && meter >= 14) {
                        loudStreak++
                        if (loudStreak >= 2) {
                            bargeInStopCallback()
                            loudStreak = 0
                        }
                    } else {
                        loudStreak = 0
                    }

                    val accepted = recognizer.acceptWaveForm(byteBuf, readShorts * 2)
                    if (accepted) {
                        val text = parseVoskField(recognizer.result, "text")
                        if (text.isNotBlank()) {
                            val snap = synchronized(recentSpeechFloats) { recentSpeechFloats.toFloatArray() }
                            lastSpokenSamples = snap
                            onFinal(text, snap)
                        }
                    } else {
                        val partial = parseVoskField(recognizer.partialResult, "partial")
                        if (partial.isNotBlank()) {
                            onPartial(partial)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Offline STT loop failed", t)
                onError(t.message ?: "Microphone capture error")
            } finally {
                isListening = false
                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
                runCatching { recognizer?.close() }
                onRmsLevel(0)
            }
        }
    }

    fun stopListening() {
        isListening = false
        listenJob?.cancel()
        listenJob = null
    }

    @SuppressLint("MissingPermission")
    fun startSampleRecording(
        outputFile: File,
        onProgress: (seconds: Int, level: Int) -> Unit,
        onFinished: (Result<File>) -> Unit
    ) {
        if (isRecordingSample) return
        stopListening()
        sampleRecordJob = scope.launch {
            isRecordingSample = true
            var audioRecord: AudioRecord? = null
            val pcmOut = ByteArrayOutputStream()
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                audioRecord.startRecording()
                val buf = ByteArray(minBuf)
                val startedAt = System.currentTimeMillis()
                var lastReportSec = -1

                while (isActive && isRecordingSample) {
                    val n = audioRecord.read(buf, 0, buf.size)
                    if (n > 0) {
                        pcmOut.write(buf, 0, n)
                        val elapsedSec = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                        if (elapsedSec != lastReportSec || n > 0) {
                            lastReportSec = elapsedSec
                            var sum = 0.0
                            val bb = ByteBuffer.wrap(buf, 0, n).order(ByteOrder.LITTLE_ENDIAN)
                            val count = n / 2
                            for (i in 0 until count) {
                                val f = bb.short / 32768f
                                sum += f * f
                            }
                            val meter = (sqrt(sum / count.coerceAtLeast(1)) * 320).toInt().coerceIn(0, 100)
                            onProgress(elapsedSec, meter)
                        }
                        if (System.currentTimeMillis() - startedAt >= 120_000L) {
                            break
                        }
                    }
                }
                outputFile.parentFile?.mkdirs()
                writeWavFile(outputFile, pcmOut.toByteArray(), 16000, 1, 16)
                onFinished(Result.success(outputFile))
            } catch (t: Throwable) {
                onFinished(Result.failure(t))
            } finally {
                isRecordingSample = false
                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
            }
        }
    }

    fun stopSampleRecording() {
        isRecordingSample = false
    }

    suspend fun speakOffline(text: String, preferredLang: String = "auto"): Result<String> = withContext(Dispatchers.IO) {
        stopTtsRequested = false
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext Result.success("empty")

        val hasDevanagari = clean.any { it in '\u0900'..'\u097F' }
        val useHindiModel = when (preferredLang.lowercase()) {
            "hi" -> true
            "en", "en-us" -> false
            else -> hasDevanagari
        }

        val sherpa = ensureSherpaTtsLoaded(useHindiModel)
        if (sherpa != null) {
            return@withContext runCatching {
                isSpeaking = true
                val voice = sherpa.lang().ifBlank { if (useHindiModel) "hi" else "en-us" }
                val genConfig = GenerationConfig(sid = 0, speed = 1.0f)
                val phonResult = runCatching { piperPhonemizeText(clean, voice) }.getOrNull()
                if (phonResult != null) {
                    try {
                        genConfig.phonemeCodepoints = Array(phonResult.numSentences) { i -> phonResult.getPhonemes(i) }
                    } finally {
                        phonResult.close()
                    }
                    val audio = sherpa.generateWithConfig(text = "", config = genConfig)
                    playFloatPcm(audio.samples, audio.sampleRate)
                } else {
                    val audio = sherpa.generate(text = clean, sid = 0, speed = 1.0f)
                    playFloatPcm(audio.samples, audio.sampleRate)
                }
                "SherpaPiper($voice)"
            }.also {
                isSpeaking = false
            }
        }

        // System Android TextToSpeech fallback
        if (systemTtsReady && systemTts != null) {
            isSpeaking = true
            systemTts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
            return@withContext Result.success("AndroidSystemTTS")
        }
        Result.failure(IllegalStateException("Offline TTS unavailable"))
    }

    private fun playFloatPcm(samples: FloatArray, sampleRate: Int) {
        if (samples.isEmpty() || stopTtsRequested) return
        val pcm16 = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeAudioTrack = track
        try {
            track.play()
            var offset = 0
            val chunk = 2048
            while (offset < pcm16.size && !stopTtsRequested) {
                val len = minOf(chunk, pcm16.size - offset)
                track.write(pcm16, offset, len, AudioTrack.WRITE_BLOCKING)
                offset += len
            }
        } finally {
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            if (activeAudioTrack == track) activeAudioTrack = null
        }
    }

    fun stopSpeakingImmediate() {
        stopTtsRequested = true
        isSpeaking = false
        runCatching {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.stop()
            activeAudioTrack?.release()
            activeAudioTrack = null
        }
        runCatching { systemTts?.stop() }
    }

    private fun parseVoskField(jsonStr: String?, key: String): String {
        if (jsonStr.isNullOrBlank()) return ""
        return runCatching { JSONObject(jsonStr).optString(key, "").trim() }.getOrDefault("")
    }

    private fun copyAssetDir(assetPath: String, destDir: File) {
        val children = appContext.assets.list(assetPath) ?: emptyArray()
        if (children.isEmpty()) {
            destDir.parentFile?.mkdirs()
            appContext.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { out ->
                    input.copyTo(out)
                }
            }
        } else {
            destDir.mkdirs()
            for (child in children) {
                copyAssetDir("$assetPath/$child", File(destDir, child))
            }
        }
    }

    private fun writeWavFile(file: File, pcmData: ByteArray, sampleRate: Int, channels: Int, bitsPerSample: Int) {
        val totalAudioLen = pcmData.size.toLong()
        val totalDataLen = totalAudioLen + 36
        val byteRate = (sampleRate * channels * bitsPerSample / 8).toLong()
        FileOutputStream(file).use { out ->
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray())
            header.putInt(totalDataLen.toInt())
            header.put("WAVE".toByteArray())
            header.put("fmt ".toByteArray())
            header.putInt(16)
            header.putShort(1.toShort())
            header.putShort(channels.toShort())
            header.putInt(sampleRate)
            header.putInt(byteRate.toInt())
            header.putShort((channels * bitsPerSample / 8).toShort())
            header.putShort(bitsPerSample.toShort())
            header.put("data".toByteArray())
            header.putInt(totalAudioLen.toInt())
            out.write(header.array())
            out.write(pcmData)
        }
    }

    fun release() {
        stopListening()
        stopSampleRecording()
        stopSpeakingImmediate()
        runCatching { voskHiModel?.close() }
        runCatching { voskEnModel?.close() }
        runCatching { sherpaHiTts?.free() }
        runCatching { sherpaEnTts?.free() }
        runCatching { systemTts?.shutdown() }
    }

    companion object {
        private const val TAG = "JarvisOfflineVoice"
    }
}
