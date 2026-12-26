package com.jarvis.mobile.voice

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.github.csukuangfj.piper.phonemize.piperPhonemizeInitialize
import com.github.csukuangfj.piper.phonemize.piperPhonemizeText
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.k2fsa.sherpa.onnx.getOfflineTtsConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/**
 * Dual-Resilient Offline & Native Voice Engine:
 * 1. Primary Offline STT: Sherpa-ONNX Silero VAD + Whisper Tiny int8 (Hindi + English) loaded directly via AssetManager.
 * 2. Automatic Zero-Fail STT Fallback: Android native SpeechRecognizer (hi-IN / en-IN) if Sherpa-ONNX
 *    is still warming up or fails, so voice input NEVER fails silently.
 * 3. Primary Offline TTS: Sherpa-ONNX + Piper Neural Hindi (rohan) / English (amy).
 * 4. Automatic Zero-Fail TTS Fallback: Android native TextToSpeech (hi-IN / en-IN) with completion tracking.
 */
class OfflineVoiceEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val mainHandler = Handler(Looper.getMainLooper())

    private var sherpaVad: Vad? = null
    private var sherpaStt: OfflineRecognizer? = null
    private var loadedSttLang: String = ""

    private var sherpaHiTts: OfflineTts? = null
    private var sherpaEnTts: OfflineTts? = null
    private var phonemizerReady = false

    private var systemTts: TextToSpeech? = null
    @Volatile
    private var systemTtsReady = false
    private val pendingTtsUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    private var listenJob: Job? = null
    private var sampleRecordJob: Job? = null
    private var nativeRecognizer: SpeechRecognizer? = null

    @Volatile
    var isListening: Boolean = false
        private set

    @Volatile
    var activeSttMode: String = "idle"
        private set

    @Volatile
    var isPrewarming: Boolean = false
        private set

    @Volatile
    var isRecordingSample: Boolean = false
        private set

    @Volatile
    var isSpeaking: Boolean = false
        private set

    @Volatile
    private var stopTtsRequested: Boolean = false

    @Volatile
    private var currentContinuousMode: Boolean = false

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
                    val enInLocale = Locale.Builder().setLanguage("en").setRegion("IN").build()
                    val res = systemTts?.isLanguageAvailable(hiLocale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                    if (res >= TextToSpeech.LANG_AVAILABLE) {
                        systemTts?.language = hiLocale
                    } else if ((systemTts?.isLanguageAvailable(enInLocale) ?: TextToSpeech.LANG_NOT_SUPPORTED) >= TextToSpeech.LANG_AVAILABLE) {
                        systemTts?.language = enInLocale
                    } else {
                        systemTts?.language = Locale.Builder().setLanguage("hi").build()
                    }
                    systemTts?.setSpeechRate(1.0f)
                    systemTts?.setPitch(0.95f)
                    systemTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onDone(utteranceId: String?) {
                            utteranceId?.let { pendingTtsUtterances.remove(it)?.complete(true) }
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            utteranceId?.let { pendingTtsUtterances.remove(it)?.complete(false) }
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            utteranceId?.let { pendingTtsUtterances.remove(it)?.complete(false) }
                        }
                    })
                }
            }
        }
    }

    fun hasBundledSherpaStt(): Boolean {
        val list = appContext.assets.list("models/sherpa_stt") ?: emptyArray()
        return list.any { it.contains("encoder") && it.endsWith(".onnx") }
    }

    fun hasBundledSherpaTts(): Boolean {
        val list = appContext.assets.list("models/tts") ?: emptyArray()
        return list.isNotEmpty()
    }

    fun isSherpaSttReadyInRam(): Boolean = sherpaVad != null && sherpaStt != null

    /**
     * Loads Sherpa-ONNX VAD, Whisper STT, and Piper TTS asynchronously at boot without blocking UI taps.
     */
    fun prewarmAsync(preferredLang: String) {
        if (isPrewarming) return
        scope.launch {
            isPrewarming = true
            runCatching { ensureSherpaSttLoaded(preferredLang) }
            runCatching { ensureSherpaTtsLoaded(preferredLang.lowercase().startsWith("hi")) }
            isPrewarming = false
        }
    }

    @Synchronized
    private fun ensureSherpaSttLoaded(lang: String): Boolean {
        val targetLang = if (lang.lowercase().startsWith("en")) "en" else "hi"
        if (sherpaVad != null && sherpaStt != null && loadedSttLang == targetLang) {
            return true
        }
        return try {
            val files = appContext.assets.list("models/sherpa_stt") ?: return false
            val vadFile = files.firstOrNull { it.contains("vad") && it.endsWith(".onnx") } ?: return false
            val encFile = files.firstOrNull { it.contains("encoder") && it.endsWith(".onnx") } ?: return false
            val decFile = files.firstOrNull { it.contains("decoder") && it.endsWith(".onnx") } ?: return false
            val tokFile = files.firstOrNull { it.contains("tokens") && it.endsWith(".txt") } ?: return false

            if (sherpaVad == null) {
                val vadCfg = VadModelConfig(
                    sileroVadModelConfig = SileroVadModelConfig(
                        model = "models/sherpa_stt/$vadFile",
                        threshold = 0.42f,
                        minSilenceDuration = 0.45f,
                        minSpeechDuration = 0.20f,
                        windowSize = 512,
                        maxSpeechDuration = 12.0f
                    ),
                    sampleRate = 16000,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false
                )
                sherpaVad = Vad(assetManager = appContext.assets, config = vadCfg)
            }

            if (sherpaStt == null || loadedSttLang != targetLang) {
                sherpaStt?.release()
                val recCfg = OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = OfflineModelConfig(
                        whisper = OfflineWhisperModelConfig(
                            encoder = "models/sherpa_stt/$encFile",
                            decoder = "models/sherpa_stt/$decFile",
                            language = targetLang,
                            task = "transcribe"
                        ),
                        tokens = "models/sherpa_stt/$tokFile",
                        modelType = "whisper",
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    )
                )
                sherpaStt = OfflineRecognizer(assetManager = appContext.assets, config = recCfg)
                loadedSttLang = targetLang
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Sherpa STT init failed — native SpeechRecognizer fallback available", t)
            false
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

    fun startListening(
        languageCode: String,
        continuousMode: Boolean,
        bargeInStopCallback: () -> Unit,
        onEngineSelected: (String) -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String, FloatArray) -> Unit,
        onRmsLevel: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        if (isListening) return
        stopTtsRequested = false
        currentContinuousMode = continuousMode
        isListening = true

        // If Sherpa-ONNX offline STT is already warm in RAM, use it immediately;
        // otherwise start Android's native SpeechRecognizer immediately while Sherpa prewarms in background!
        if (hasBundledSherpaStt() && isSherpaSttReadyInRam()) {
            startSherpaListeningLoop(
                languageCode = languageCode,
                continuousMode = continuousMode,
                bargeInStopCallback = bargeInStopCallback,
                onEngineSelected = onEngineSelected,
                onPartial = onPartial,
                onFinal = onFinal,
                onRmsLevel = onRmsLevel,
                onFallbackNative = { reason ->
                    Log.w(TAG, "Switching to Android SpeechRecognizer fallback: $reason")
                    if (isListening) {
                        startNativeSpeechRecognizer(
                            languageCode = languageCode,
                            continuousMode = continuousMode,
                            onEngineSelected = onEngineSelected,
                            onPartial = onPartial,
                            onFinal = onFinal,
                            onRmsLevel = onRmsLevel,
                            onError = onError
                        )
                    }
                }
            )
        } else {
            if (hasBundledSherpaStt() && !isPrewarming) {
                prewarmAsync(languageCode)
            }
            startNativeSpeechRecognizer(
                languageCode = languageCode,
                continuousMode = continuousMode,
                onEngineSelected = onEngineSelected,
                onPartial = onPartial,
                onFinal = onFinal,
                onRmsLevel = onRmsLevel,
                onError = onError
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSherpaListeningLoop(
        languageCode: String,
        continuousMode: Boolean,
        bargeInStopCallback: () -> Unit,
        onEngineSelected: (String) -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String, FloatArray) -> Unit,
        onRmsLevel: (Int) -> Unit,
        onFallbackNative: (String) -> Unit
    ) {
        activeSttMode = "Sherpa-ONNX (Offline)"
        onEngineSelected(activeSttMode)

        listenJob = scope.launch {
            var audioRecord: AudioRecord? = null
            try {
                if (!ensureSherpaSttLoaded(languageCode)) {
                    onFallbackNative("Sherpa-ONNX STT unavailable")
                    return@launch
                }
                val vad = sherpaVad!!
                val rec = sherpaStt!!
                vad.reset()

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
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    onFallbackNative("AudioRecord initialization failed")
                    return@launch
                }
                audioRecord.startRecording()
                synchronized(recentSpeechFloats) { recentSpeechFloats.clear() }

                val shortBuf = ShortArray(512)
                var loudStreak = 0
                var speechAnnounced = false
                var idleFrames = 0

                while (isActive && isListening) {
                    val readShorts = audioRecord.read(shortBuf, 0, shortBuf.size)
                    if (readShorts <= 0) {
                        idleFrames++
                        if (idleFrames > 30) {
                            onFallbackNative("AudioRecord stalled")
                            return@launch
                        }
                        continue
                    }
                    idleFrames = 0

                    val dsp = com.jarvis.mobile.nativecore.JarvisNativeEngine.computeAudioAmplitude(shortBuf, readShorts)
                    val meter = dsp.meter0To100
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

                    // Convert PCM16 to Float32 cleanly and store sliding window for voiceprint verification
                    val floatChunk = FloatArray(readShorts) { idx -> shortBuf[idx] / 32768f }
                    synchronized(recentSpeechFloats) {
                        for (f in floatChunk) {
                            if (recentSpeechFloats.size >= 16000 * 8) recentSpeechFloats.removeAt(0)
                            recentSpeechFloats.add(f)
                        }
                    }

                    // Do not feed TTS echo into speech recognizer when TTS is active
                    if (isSpeaking) continue

                    if (floatChunk.size == 512) {
                        vad.acceptWaveform(floatChunk)
                        if (vad.isSpeechDetected() && !speechAnnounced) {
                            speechAnnounced = true
                            onPartial("Hearing speech...")
                        }

                        while (!vad.empty()) {
                            val seg = vad.front()
                            vad.pop()
                            speechAnnounced = false
                            val samples = seg.samples
                            if (samples.size < 3200) continue

                            onPartial("Transcribing offline...")
                            var decodedText = ""
                            rec.createStream().use { stream ->
                                stream.acceptWaveform(samples, 16000)
                                rec.decode(stream)
                                decodedText = cleanWhisperText(rec.getResult(stream).text)
                            }

                            if (decodedText.isNotBlank()) {
                                lastSpokenSamples = samples
                                onFinal(decodedText, samples)
                                if (!continuousMode) {
                                    isListening = false
                                    break
                                }
                            } else {
                                onPartial("Listening... Speak again")
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Sherpa STT loop error", t)
                onFallbackNative(t.message ?: "Sherpa STT exception")
            } finally {
                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
                if (!isListening) onRmsLevel(0)
            }
        }
    }

    private fun startNativeSpeechRecognizer(
        languageCode: String,
        continuousMode: Boolean,
        onEngineSelected: (String) -> Unit,
        onPartial: (String) -> Unit,
        onFinal: (String, FloatArray) -> Unit,
        onRmsLevel: (Int) -> Unit,
        onError: (String) -> Unit
    ) {
        mainHandler.post {
            if (!isListening) return@post
            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                isListening = false
                activeSttMode = "unavailable"
                onRmsLevel(0)
                onError("Android SpeechRecognizer unavailable and Sherpa STT not ready yet.")
                return@post
            }

            activeSttMode = "Android SpeechRecognizer (Fallback)"
            onEngineSelected(activeSttMode)

            runCatching { nativeRecognizer?.destroy() }
            val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
            nativeRecognizer = sr

            val langTag = when {
                languageCode.equals("en-GB", ignoreCase = true) -> "en-GB"
                languageCode.equals("en-IN", ignoreCase = true) || languageCode.equals("en", ignoreCase = true) -> "en-IN"
                else -> "hi-IN"
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            }

            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    onPartial("Mic ready ($langTag) — boliye...")
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val meter = (((rmsdB + 2f) / 12f) * 100f).toInt().coerceIn(4, 100)
                    onRmsLevel(meter)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    onRmsLevel(0)
                }

                override fun onError(error: Int) {
                    onRmsLevel(0)
                    if (!isListening) return
                    val transient = error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    val busyOrClient = error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_CLIENT
                    if (busyOrClient) {
                        mainHandler.postDelayed({
                            if (isListening && !isSpeaking) {
                                startNativeSpeechRecognizer(
                                    languageCode, continuousMode, onEngineSelected,
                                    onPartial, onFinal, onRmsLevel, onError
                                )
                            }
                        }, 300)
                    } else if (continuousMode && transient) {
                        mainHandler.postDelayed({
                            if (isListening && !isSpeaking) {
                                startNativeSpeechRecognizer(
                                    languageCode, continuousMode, onEngineSelected,
                                    onPartial, onFinal, onRmsLevel, onError
                                )
                            }
                        }, 300)
                    } else if (transient) {
                        isListening = false
                        onError("Awaaz clear nahi aayi — dubara Orb tap karein")
                    } else {
                        isListening = false
                        onError("Native mic error code $error — check Google/Speech Services & Mic permission")
                    }
                }

                override fun onResults(results: Bundle?) {
                    onRmsLevel(0)
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = list?.firstOrNull()?.trim().orEmpty()
                    if (best.isNotBlank()) {
                        isListening = false // temporarily pause until caller/TTS finishes if continuous
                        onFinal(best, FloatArray(0))
                    } else if (continuousMode && isListening) {
                        mainHandler.postDelayed({
                            if (isListening && !isSpeaking) {
                                startNativeSpeechRecognizer(
                                    languageCode, continuousMode, onEngineSelected,
                                    onPartial, onFinal, onRmsLevel, onError
                                )
                            }
                        }, 300)
                    } else {
                        isListening = false
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    if (p.isNotBlank()) onPartial(p)
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            runCatching {
                sr.startListening(intent)
            }.onFailure { err ->
                isListening = false
                onRmsLevel(0)
                onError("Could not start SpeechRecognizer: ${err.message}")
            }
        }
    }

    fun stopListening() {
        isListening = false
        activeSttMode = "idle"
        listenJob?.cancel()
        listenJob = null
        mainHandler.post {
            runCatching {
                nativeRecognizer?.stopListening()
                nativeRecognizer?.cancel()
                nativeRecognizer?.destroy()
            }
            nativeRecognizer = null
        }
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
            var noiseSuppressor: android.media.audiofx.NoiseSuppressor? = null
            var echoCanceler: android.media.audiofx.AcousticEchoCanceler? = null
            val pcmOut = ByteArrayOutputStream()
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    16000,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    runCatching { audioRecord.release() }
                    audioRecord = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        16000,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }
                val sessionId = audioRecord.audioSessionId
                if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                    noiseSuppressor = runCatching {
                        android.media.audiofx.NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                    }.getOrNull()
                }
                if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = runCatching {
                        android.media.audiofx.AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                    }.getOrNull()
                }
                lastRecordingNoiseSuppressed = (noiseSuppressor?.enabled == true) || (echoCanceler?.enabled == true)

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
                        if (System.currentTimeMillis() - startedAt >= 120_000L) break
                    }
                }
                outputFile.parentFile?.mkdirs()
                writeWavFile(outputFile, pcmOut.toByteArray(), 16000, 1, 16)
                onFinished(Result.success(outputFile))
            } catch (t: Throwable) {
                onFinished(Result.failure(t))
            } finally {
                isRecordingSample = false
                runCatching { noiseSuppressor?.release() }
                runCatching { echoCanceler?.release() }
                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
            }
        }
    }

    @Volatile
    var lastRecordingNoiseSuppressed: Boolean = false
        private set

    fun stopSampleRecording() {
        isRecordingSample = false
    }

    suspend fun speakOffline(
        text: String,
        preferredAccent: String = "hi-IN",
        speechRate: Float = 1.0f,
        pitch: Float = 0.95f,
        volumeScale: Float = 1.0f
    ): Result<String> = withContext(Dispatchers.IO) {
        stopTtsRequested = false
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext Result.success("empty")

        val normalizedAccent = when {
            preferredAccent.equals("en-GB", ignoreCase = true) -> "en-GB"
            preferredAccent.equals("en-IN", ignoreCase = true) || preferredAccent.equals("en", ignoreCase = true) -> "en-IN"
            else -> "hi-IN"
        }

        // Prioritize Android Native hi-IN / en-IN / en-GB voice so pronunciation is authentic Indian/JARVIS (zero foreign accent)
        val nativeRes = speakViaSystemTts(
            text = clean,
            accent = normalizedAccent,
            speechRate = speechRate.coerceIn(0.75f, 1.35f),
            pitch = pitch.coerceIn(0.75f, 1.15f),
            volumeScale = volumeScale.coerceIn(0.35f, 1.0f)
        )
        if (nativeRes.isSuccess) return@withContext nativeRes

        // Fallback to bundled Sherpa-ONNX Piper neural model ONLY if native Android TTS is unavailable
        val hasDevanagari = clean.any { it in '\u0900'..'\u097F' }
        val useHindiModel = normalizedAccent == "hi-IN" || hasDevanagari
        val sherpa = ensureSherpaTtsLoaded(useHindiModel)
        if (sherpa != null && !stopTtsRequested) {
            val sherpaRes = runCatching {
                isSpeaking = true
                val voice = sherpa.lang().ifBlank { if (useHindiModel) "hi" else "en-us" }
                val genConfig = GenerationConfig(sid = 0, speed = speechRate.coerceIn(0.85f, 1.25f))
                val phonResult = runCatching { piperPhonemizeText(clean, voice) }.getOrNull()
                if (phonResult != null) {
                    try {
                        genConfig.phonemeCodepoints = Array(phonResult.numSentences) { i -> phonResult.getPhonemes(i) }
                    } finally {
                        phonResult.close()
                    }
                    val audio = sherpa.generateWithConfig(text = "", config = genConfig)
                    if (audio.samples.isEmpty()) throw IllegalStateException("Empty Sherpa audio buffer")
                    playFloatPcm(audio.samples, audio.sampleRate)
                } else {
                    val audio = sherpa.generate(text = clean, sid = 0, speed = speechRate.coerceIn(0.85f, 1.25f))
                    if (audio.samples.isEmpty()) throw IllegalStateException("Empty Sherpa audio buffer")
                    playFloatPcm(audio.samples, audio.sampleRate)
                }
                "SherpaPiper($voice)"
            }
            isSpeaking = false
            if (sherpaRes.isSuccess) return@withContext sherpaRes
        }
        return@withContext nativeRes
    }

    suspend fun synthesizeSceneWav(
        text: String,
        outputWavFile: File,
        accent: String = "hi-IN",
        speechRate: Float = 1.0f,
        pitch: Float = 0.95f
    ): Result<File> = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isBlank()) return@withContext Result.failure(IllegalArgumentException("Empty scene voiceover"))
        if (!systemTtsReady || systemTts == null) {
            if (systemTts == null) initSystemTtsFallback()
            var waited = 0
            while (!systemTtsReady && waited < 1800) {
                kotlinx.coroutines.delay(100L)
                waited += 100
            }
        }
        val tts = systemTts ?: return@withContext Result.failure(IllegalStateException("TextToSpeech unavailable"))
        outputWavFile.parentFile?.mkdirs()
        val uttId = "studio_${System.currentTimeMillis()}"
        val done = CompletableDeferred<Boolean>()
        pendingTtsUtterances[uttId] = done
        return@withContext try {
            applyAuthenticLocaleAndVoice(tts, accent)
            tts.setSpeechRate(speechRate.coerceIn(0.75f, 1.35f))
            tts.setPitch(pitch.coerceIn(0.75f, 1.15f))
            val res = tts.synthesizeToFile(clean, Bundle(), outputWavFile, uttId)
            if (res != TextToSpeech.SUCCESS) {
                pendingTtsUtterances.remove(uttId)
                Result.failure(IllegalStateException("synthesizeToFile error $res"))
            } else {
                val ok = withTimeoutOrNull(25_000L) { done.await() } ?: false
                if (ok && outputWavFile.exists() && outputWavFile.length() > 44) {
                    Result.success(outputWavFile)
                } else {
                    Result.failure(IllegalStateException("WAV synthesis did not finish"))
                }
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            pendingTtsUtterances.remove(uttId)
        }
    }

    private suspend fun speakViaSystemTts(
        text: String,
        accent: String,
        speechRate: Float,
        pitch: Float,
        volumeScale: Float
    ): Result<String> {
        if (!systemTtsReady || systemTts == null) {
            if (systemTts == null) initSystemTtsFallback()
            var waited = 0
            while (!systemTtsReady && waited < 1500 && !stopTtsRequested) {
                kotlinx.coroutines.delay(100L)
                waited += 100
            }
            if (!systemTtsReady || systemTts == null) {
                return Result.failure(IllegalStateException("Native Android TTS still initializing"))
            }
        }
        val tts = systemTts!!
        val uttId = "jarvis_${System.currentTimeMillis()}"
        val done = CompletableDeferred<Boolean>()
        pendingTtsUtterances[uttId] = done
        isSpeaking = true
        return try {
            val activeTag = applyAuthenticLocaleAndVoice(tts, accent)
            tts.setSpeechRate(speechRate)
            tts.setPitch(pitch)
            val params = Bundle().apply {
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volumeScale)
            }
            val code = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, uttId)
            if (code != TextToSpeech.SUCCESS) {
                pendingTtsUtterances.remove(uttId)
                Result.failure(IllegalStateException("Android TextToSpeech returned error $code"))
            } else {
                withTimeoutOrNull(25_000L) { done.await() }
                Result.success("AndroidNativeTTS($activeTag)")
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            pendingTtsUtterances.remove(uttId)
            isSpeaking = false
        }
    }

    private fun applyAuthenticLocaleAndVoice(tts: TextToSpeech, accent: String): String {
        val hiIn = Locale.Builder().setLanguage("hi").setRegion("IN").build()
        val enIn = Locale.Builder().setLanguage("en").setRegion("IN").build()
        val enGb = Locale.Builder().setLanguage("en").setRegion("GB").build()

        val targetLocale = when (accent) {
            "en-GB" -> if (tts.isLanguageAvailable(enGb) >= TextToSpeech.LANG_AVAILABLE) enGb else enIn
            "en-IN" -> if (tts.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE) enIn else hiIn
            else -> when {
                tts.isLanguageAvailable(hiIn) >= TextToSpeech.LANG_AVAILABLE -> hiIn
                tts.isLanguageAvailable(enIn) >= TextToSpeech.LANG_AVAILABLE -> enIn
                else -> Locale.Builder().setLanguage("hi").build()
            }
        }
        tts.language = targetLocale

        runCatching {
            val allVoices = tts.voices?.toList().orEmpty()
            if (allVoices.isNotEmpty()) {
                val chosenName = selectPreferredVoiceName(
                    candidates = allVoices.map { v ->
                        VoiceCandidate(
                            name = v.name,
                            languageTag = v.locale.toLanguageTag(),
                            isNetwork = v.isNetworkConnectionRequired,
                            quality = v.quality
                        )
                    },
                    requestedAccent = accent
                )
                if (chosenName != null) {
                    allVoices.firstOrNull { it.name == chosenName }?.let { tts.voice = it }
                }
            }
        }
        return targetLocale.toLanguageTag()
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
        pendingTtsUtterances.values.forEach { it.complete(false) }
        pendingTtsUtterances.clear()
        runCatching {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.stop()
            activeAudioTrack?.release()
            activeAudioTrack = null
        }
        runCatching { systemTts?.stop() }
    }

    private fun cleanWhisperText(raw: String): String {
        return raw.replace(Regex("\\[[^\\]]*\\]"), "")
            .replace(Regex("\\([^\\)]*\\)"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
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
        runCatching { sherpaVad?.release() }
        runCatching { sherpaStt?.release() }
        runCatching { sherpaHiTts?.free() }
        runCatching { sherpaEnTts?.free() }
        runCatching { systemTts?.shutdown() }
    }

    companion object {
        private const val TAG = "JarvisVoiceEngine"

        private val EXCLUDED_FOREIGN_PREFIXES = setOf(
            "es", "fr", "de", "ja", "zh", "ko", "it", "pt", "ru", "nl", "pl",
            "tr", "ar", "th", "vi", "id", "sv", "da", "fi", "nb", "el", "cs", "hu", "ro", "uk"
        )

        data class VoiceCandidate(
            val name: String,
            val languageTag: String,
            val isNetwork: Boolean,
            val quality: Int
        )

        /**
         * Selects the cleanest local/offline voice for the requested accent (hi-IN, en-IN, en-GB),
         * strictly excluding foreign non-Indian/non-GB locales so pronunciation never drifts.
         */
        fun selectPreferredVoiceName(
            candidates: List<VoiceCandidate>,
            requestedAccent: String
        ): String? {
            if (candidates.isEmpty()) return null
            val allowed = candidates.filter { v ->
                val lang = v.languageTag.lowercase(Locale.ROOT).substringBefore("-").substringBefore("_")
                lang !in EXCLUDED_FOREIGN_PREFIXES
            }
            if (allowed.isEmpty()) return null

            val normReq = requestedAccent.replace("_", "-").lowercase(Locale.ROOT)
            val fallbackOrder = when (normReq) {
                "en-gb" -> listOf("en-gb", "en-in", "hi-in")
                "en-in" -> listOf("en-in", "hi-in")
                else -> listOf("hi-in", "hi", "en-in")
            }

            for (prefix in fallbackOrder) {
                val matching = allowed.filter { v ->
                    val tag = v.languageTag.replace("_", "-").lowercase(Locale.ROOT)
                    tag == prefix || tag.startsWith("$prefix-") || (prefix == "hi" && tag == "hi")
                }
                if (matching.isNotEmpty()) {
                    return matching.sortedWith(
                        compareBy<VoiceCandidate> { it.isNetwork } // false (local offline) first
                            .thenByDescending { it.quality }
                            .thenBy { it.name.contains("network", ignoreCase = true) }
                    ).first().name
                }
            }
            return allowed.firstOrNull { !it.isNetwork }?.name ?: allowed.first().name
        }

        fun computeAdaptiveVolume(ambientMeter0To100: Int): Float {
            return when {
                ambientMeter0To100 >= 65 -> 1.0f // Traffic / noisy environment
                ambientMeter0To100 in 1..10 -> 0.62f // Quiet whisper mode
                else -> 0.88f
            }
        }
    }
}
