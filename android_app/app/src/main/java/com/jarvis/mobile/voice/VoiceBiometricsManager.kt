package com.jarvis.mobile.voice

import android.content.Context
import android.util.Log
import com.jarvis.mobile.data.JarvisDatabase
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingManager
import com.k2fsa.sherpa.onnx.WaveReader

/**
 * Offline Speaker Verification Lock powered by Sherpa-ONNX 3DSpeaker ONNX embeddings.
 * Enrolls the owner's Hindi/Hinglish voiceprint and verifies sensitive actions locally.
 */
class VoiceBiometricsManager(
    private val context: Context,
    private val db: JarvisDatabase
) {

    private var extractor: SpeakerEmbeddingExtractor? = null
    private var manager: SpeakerEmbeddingManager? = null

    @Volatile
    var isInitialized: Boolean = false
        private set

    fun initIfNeeded(): Boolean {
        if (isInitialized && extractor != null && manager != null) return true
        return synchronized(this) {
            if (isInitialized && extractor != null && manager != null) return@synchronized true
            try {
                val assetFiles = context.assets.list("models/speaker") ?: emptyArray()
                val modelFile = assetFiles.firstOrNull { it.endsWith(".onnx", ignoreCase = true) }
                    ?: return@synchronized false

                val modelAssetPath = "models/speaker/$modelFile"
                val ext = SpeakerEmbeddingExtractor(
                    assetManager = context.assets,
                    config = SpeakerEmbeddingExtractorConfig(
                        model = modelAssetPath,
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    )
                )
                val mgr = SpeakerEmbeddingManager(dim = ext.dim())
                db.getVoiceEmbedding()?.let { saved ->
                    if (saved.size == ext.dim()) {
                        mgr.add(OWNER_NAME, saved)
                    }
                }
                extractor = ext
                manager = mgr
                isInitialized = true
                true
            } catch (t: Throwable) {
                Log.e(TAG, "Speaker biometrics init failed", t)
                false
            }
        }
    }

    fun isOwnerEnrolled(): Boolean {
        initIfNeeded()
        return (manager?.contains(OWNER_NAME) == true) || (db.getVoiceEmbedding() != null)
    }

    fun enrollFromWavFile(wavPath: String): Result<String> {
        return runCatching {
            if (!initIfNeeded()) throw IllegalStateException("Speaker recognition model missing")
            val wave = WaveReader.readWave(wavPath)
            if (wave.samples.isEmpty()) throw IllegalStateException("Recorded WAV sample is empty")
            enrollFromSamples(wave.samples, wave.sampleRate).getOrThrow()
        }
    }

    fun enrollFromSamples(samples: FloatArray, sampleRate: Int = 16000): Result<String> {
        return runCatching {
            if (!initIfNeeded()) throw IllegalStateException("Speaker recognition model missing")
            val ext = extractor!!
            val mgr = manager!!
            if (samples.size < sampleRate / 2) {
                throw IllegalStateException("Need at least 0.5 seconds of clear voice audio")
            }
            var embedding: FloatArray? = null
            ext.createStream().use { stream ->
                stream.acceptWaveform(samples = samples, sampleRate = sampleRate)
                stream.inputFinished()
                if (!ext.isReady(stream)) {
                    throw IllegalStateException("Voice sample too short for speaker embedding extraction")
                }
                embedding = ext.compute(stream)
            }
            val vec = embedding ?: throw IllegalStateException("Could not compute voiceprint")
            mgr.remove(OWNER_NAME)
            val ok = mgr.add(OWNER_NAME, vec)
            if (!ok) throw IllegalStateException("Failed to register owner speaker vector")
            db.saveVoiceEmbedding(vec)
            "Owner voiceprint enrolled (${vec.size}-D embedding saved locally)"
        }
    }

    fun verifyOwnerSamples(samples: FloatArray, sampleRate: Int = 16000, threshold: Float): Pair<Boolean, String> {
        if (!isOwnerEnrolled()) {
            return true to "No owner voiceprint registered yet (allowing until enrolled)"
        }
        if (!initIfNeeded()) {
            return false to "Biometrics model unavailable"
        }
        if (samples.size < sampleRate / 2) {
            return false to "Captured speech too brief for speaker verification"
        }
        return try {
            val ext = extractor!!
            val mgr = manager!!
            var emb: FloatArray? = null
            ext.createStream().use { stream ->
                stream.acceptWaveform(samples = samples, sampleRate = sampleRate)
                stream.inputFinished()
                if (ext.isReady(stream)) {
                    emb = ext.compute(stream)
                }
            }
            val vec = emb ?: return false to "Could not extract speaker print"
            val matched = mgr.verify(OWNER_NAME, vec, threshold)
            if (matched) true to "Voiceprint verified (Owner)" else false to "Voiceprint mismatch (Blocked)"
        } catch (t: Throwable) {
            false to "Biometric error: ${t.message}"
        }
    }

    fun clearEnrollment() {
        manager?.remove(OWNER_NAME)
        db.clearVoiceEmbedding()
    }

    companion object {
        private const val TAG = "JarvisVoiceBio"
        private const val OWNER_NAME = "owner"
    }
}
