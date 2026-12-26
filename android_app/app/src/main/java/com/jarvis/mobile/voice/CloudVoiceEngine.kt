package com.jarvis.mobile.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import com.jarvis.mobile.model.ApiAndPersonaConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Online Cloned Voice Engine:
 * - ElevenLabs Instant Voice Cloning (/v1/voices/add) + low-latency streaming TTS
 * - Coqui XTTS-v2 HTTP streaming endpoint with owner speaker_wav cloning
 * - Instant barge-in cancellation on user interruption
 */
class CloudVoiceEngine(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    @Volatile
    var isSpeaking: Boolean = false
        private set

    @Volatile
    private var cancelRequested: Boolean = false

    private var activeTrack: AudioTrack? = null
    private var activePlayer: MediaPlayer? = null

    suspend fun enrollElevenLabsVoice(
        apiKey: String,
        voiceName: String,
        sampleWav: File
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank()) { "ElevenLabs API key required" }
            require(sampleWav.exists() && sampleWav.length() > 1000) { "Voice sample file missing or too small" }

            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("name", voiceName.ifBlank { "JarvisOwnerVoice" })
                .addFormDataPart("description", "Personal Hindi/Hinglish cloned voice for Project JARVIS")
                .addFormDataPart(
                    "files",
                    sampleWav.name,
                    sampleWav.asRequestBody("audio/wav".toMediaType())
                )
                .build()

            val req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/voices/add")
                .header("xi-api-key", apiKey.trim())
                .post(body)
                .build()

            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw RuntimeException("ElevenLabs clone HTTP ${resp.code}: ${raw.take(200)}")
                }
                val voiceId = JSONObject(raw).optString("voice_id", "")
                if (voiceId.isBlank()) throw RuntimeException("No voice_id returned by ElevenLabs")
                voiceId
            }
        }
    }

    suspend fun speakCloned(
        cfg: ApiAndPersonaConfig,
        text: String,
        ownerSampleWav: File?
    ): Result<String> = withContext(Dispatchers.IO) {
        cancelRequested = false
        when (cfg.voiceProvider.lowercase()) {
            "xtts" -> speakXttsStreaming(cfg.xttsEndpointUrl, text, ownerSampleWav)
            "elevenlabs" -> speakElevenLabsStreaming(cfg.elevenLabsApiKey, cfg.elevenLabsVoiceId, text)
            else -> Result.failure(IllegalStateException("Cloud voice provider not selected"))
        }
    }

    suspend fun synthesizeElevenLabsFile(
        apiKey: String,
        voiceId: String,
        text: String,
        outFile: File
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            require(apiKey.isNotBlank() && voiceId.isNotBlank()) { "ElevenLabs API key or Voice ID missing" }
            val bodyJson = JSONObject().apply {
                put("text", text.trim())
                put("model_id", "eleven_multilingual_v2")
                put("voice_settings", JSONObject().put("stability", 0.45).put("similarity_boost", 0.80))
            }.toString()
            val req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/text-to-speech/${voiceId.trim()}")
                .header("xi-api-key", apiKey.trim())
                .header("Accept", "audio/mpeg")
                .post(bodyJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("ElevenLabs TTS HTTP ${resp.code}")
                val stream = resp.body?.byteStream() ?: throw RuntimeException("Empty ElevenLabs audio stream")
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { fos ->
                    com.jarvis.mobile.storage.UnlimitedStorageManager.copyStreamChunked(stream, fos)
                }
                require(outFile.length() > 500) { "ElevenLabs output too short" }
                outFile
            }
        }
    }

    private fun speakElevenLabsStreaming(apiKey: String, voiceId: String, text: String): Result<String> {
        if (apiKey.isBlank() || voiceId.isBlank()) {
            return Result.failure(IllegalStateException("ElevenLabs API key or Cloned Voice ID missing"))
        }
        return runCatching {
            val jsonBody = JSONObject().apply {
                put("text", text)
                put("model_id", "eleven_multilingual_v2")
                put("voice_settings", JSONObject().apply {
                    put("stability", 0.45)
                    put("similarity_boost", 0.85)
                    put("style", 0.25)
                    put("use_speaker_boost", true)
                })
            }.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

            // Try low-latency 16kHz PCM stream first; fallback to MP3 if account tier restricts raw PCM
            val pcmReq = Request.Builder()
                .url("https://api.elevenlabs.io/v1/text-to-speech/$voiceId/stream?output_format=pcm_16000&optimize_streaming_latency=3")
                .header("xi-api-key", apiKey.trim())
                .post(jsonBody)
                .build()

            client.newCall(pcmReq).execute().use { resp ->
                if (resp.isSuccessful && resp.body != null) {
                    isSpeaking = true
                    streamPcm16ToAudioTrack(resp.body!!.byteStream(), 16000)
                    isSpeaking = false
                    return@runCatching "ElevenLabs-PCM"
                }
            }

            val mp3Req = Request.Builder()
                .url("https://api.elevenlabs.io/v1/text-to-speech/$voiceId/stream?output_format=mp3_44100_128")
                .header("xi-api-key", apiKey.trim())
                .post(jsonBody)
                .build()

            client.newCall(mp3Req).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) {
                    throw RuntimeException("ElevenLabs TTS HTTP ${resp.code}")
                }
                val tmp = File(context.cacheDir, "el_tts_${System.currentTimeMillis()}.mp3")
                FileOutputStream(tmp).use { out -> resp.body!!.byteStream().copyTo(out) }
                playMp3File(tmp)
                "ElevenLabs-MP3"
            }
        }.also {
            isSpeaking = false
        }
    }

    private fun speakXttsStreaming(endpointUrl: String, text: String, ownerSampleWav: File?): Result<String> {
        val url = endpointUrl.trim()
        if (url.isBlank()) return Result.failure(IllegalStateException("XTTS-v2 server URL missing"))
        return runCatching {
            val builder = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("text", text)
                .addFormDataPart("language", "hi")
            if (ownerSampleWav != null && ownerSampleWav.exists()) {
                builder.addFormDataPart(
                    "speaker_wav",
                    ownerSampleWav.name,
                    ownerSampleWav.asRequestBody("audio/wav".toMediaType())
                )
            }
            val req = Request.Builder().url(url).post(builder.build()).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful || resp.body == null) {
                    throw RuntimeException("XTTS HTTP ${resp.code}")
                }
                val tmp = File(context.cacheDir, "xtts_${System.currentTimeMillis()}.wav")
                FileOutputStream(tmp).use { out -> resp.body!!.byteStream().copyTo(out) }
                playMp3File(tmp)
                "XTTS-v2"
            }
        }.also {
            isSpeaking = false
        }
    }

    private fun streamPcm16ToAudioTrack(stream: java.io.InputStream, sampleRate: Int) {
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

        activeTrack = track
        try {
            track.play()
            val buf = ByteArray(2048)
            var read: Int
            while (stream.read(buf).also { read = it } != -1 && !cancelRequested) {
                if (read > 0) {
                    track.write(buf, 0, read, AudioTrack.WRITE_BLOCKING)
                }
            }
        } finally {
            runCatching {
                track.pause()
                track.flush()
                track.stop()
                track.release()
            }
            if (activeTrack == track) activeTrack = null
        }
    }

    private fun playMp3File(file: File) {
        if (cancelRequested) return
        isSpeaking = true
        val doneLock = Object()
        var finished = false
        val player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            setOnCompletionListener {
                synchronized(doneLock) {
                    finished = true
                    doneLock.notifyAll()
                }
            }
            setOnErrorListener { _, _, _ ->
                synchronized(doneLock) {
                    finished = true
                    doneLock.notifyAll()
                }
                true
            }
            prepare()
            start()
        }
        activePlayer = player
        synchronized(doneLock) {
            while (!finished && !cancelRequested) {
                doneLock.wait(250)
            }
        }
        runCatching {
            player.stop()
            player.release()
        }
        if (activePlayer == player) activePlayer = null
        runCatching { file.delete() }
        isSpeaking = false
    }

    fun stopSpeakingImmediate() {
        cancelRequested = true
        isSpeaking = false
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.stop()
            activeTrack?.release()
            activeTrack = null
        }
        runCatching {
            activePlayer?.stop()
            activePlayer?.release()
            activePlayer = null
        }
    }
}
