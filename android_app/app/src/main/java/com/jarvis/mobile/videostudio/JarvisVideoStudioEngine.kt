package com.jarvis.mobile.videostudio

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.llm.CloudAiEngine
import com.jarvis.mobile.model.CharacterBibleEntry
import com.jarvis.mobile.storage.UnlimitedStorageManager
import com.jarvis.mobile.voice.CloudVoiceEngine
import com.jarvis.mobile.voice.OfflineVoiceEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

data class StudioScene(
    val sceneNum: Int,
    val durationSec: Int,
    val visualPromptEn: String,
    val voiceoverRaw: String,
    val sfxCue: String
)

data class ParsedSceneVoice(
    val cleanText: String,
    val emotionTag: String,
    val rate: Float,
    val pitch: Float,
    val hasPauseCue: Boolean
)

data class SceneTimingLock(
    val sceneNum: Int,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long
)

data class RenderedStudioResult(
    val title: String,
    val mp4File: File,
    val savedGalleryUri: String,
    val scenes: List<StudioScene>,
    val timingLocks: List<SceneTimingLock>,
    val audioPaths: List<String>,
    val usedMedia3Transformer: Boolean
)

/**
 * 1-Click Perfect-Sync 3D Anime Video & Voice-Over Studio:
 *   Story & Character Bible Lock -> Audio-First Voice-Over (ElevenLabs / hi-IN TTS) ->
 *   Exact Millisecond Duration Lock (MediaMetadataRetriever) -> Time-Locked Visuals & Gallery Clips ->
 *   Auto Audio Ducking (Voice 100%, BGM ~20%, SFX cues) -> Jetpack Media3 Transformer 9:16 Master Render.
 */
class JarvisVideoStudioEngine(
    private val context: Context,
    private val db: JarvisDatabase,
    private val offlineVoice: OfflineVoiceEngine,
    private val cloudVoice: CloudVoiceEngine,
    private val cloudAi: CloudAiEngine
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    suspend fun generateScriptScenes(idea: String, fastApiUrl: String): List<StudioScene> = withContext(Dispatchers.IO) {
        val cleanIdea = idea.trim().ifBlank { "Aarav aur Sheru 3D Adventure" }
        val bibles = db.listCharacterBibles()
        val lockedSummary = bibles.filter { it.locked }.joinToString("; ") { "${it.name}: ${it.visualPrompt}" }
        val cfg = db.getConfig()
        val base = fastApiUrl.trim().trimEnd('/')

        val scenes = if (cloudAi.isOnline() && base.startsWith("http")) {
            val remote = runCatching {
                val payload = JSONObject().apply {
                    put("topic", cleanIdea)
                    put("character_bible", lockedSummary)
                    put("model", cfg.geminiModel.ifBlank { "gemini-omni-1.2-flash" })
                    if (cfg.geminiApiKey.isNotBlank()) put("gemini_api_key", cfg.geminiApiKey)
                }.toString()
                val req = Request.Builder()
                    .url("$base/studio/storyboard")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("scenes") ?: JSONArray()
                    val parsed = mutableListOf<StudioScene>()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        parsed.add(
                            StudioScene(
                                sceneNum = o.optInt("scene", i + 1),
                                durationSec = o.optInt("duration_sec", 4).coerceAtLeast(2),
                                visualPromptEn = o.optString("visual_prompt", "Pixar 3D anime scene $cleanIdea"),
                                voiceoverRaw = o.optString("voiceover_hi", "[calm] $cleanIdea"),
                                sfxCue = o.optString("sfx", "Ambient pulse")
                            )
                        )
                    }
                    parsed
                }
            }.getOrNull()
            if (!remote.isNullOrEmpty()) remote else buildDefaultScenes(cleanIdea)
        } else {
            buildDefaultScenes(cleanIdea)
        }

        return@withContext scenes.map { sc ->
            sc.copy(visualPromptEn = injectCharacterBible(sc.visualPromptEn, bibles))
        }
    }

    suspend fun produceFull9x16Video(
        idea: String,
        fastApiUrl: String,
        accent: String = "hi-IN",
        lowPower: Boolean = false,
        galleryClipOverrides: Map<Int, Uri> = emptyMap(),
        onProgress: (String) -> Unit = {}
    ): Result<RenderedStudioResult> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = db.getConfig()
            onProgress("1/5 Character Bible व 3D Anime स्टोरीबोर्ड बन रहा है...")
            val scenes = generateScriptScenes(idea, fastApiUrl)
            val workDir = File(context.cacheDir, "jarvis_studio_${System.currentTimeMillis()}").apply { mkdirs() }

            // 2. Audio-First Synthesis & Exact Millisecond Measurement
            onProgress("2/5 Audio-First हिंदी वॉइसओवर व मिलीसेकंड सिंक...")
            val audioFiles = mutableListOf<File?>()
            val measuredMs = mutableListOf<Long>()

            for (sc in scenes) {
                val parsed = parseVoiceoverTags(sc.voiceoverRaw)
                var produced: File? = null

                if (cfg.elevenLabsApiKey.isNotBlank() && cfg.elevenLabsVoiceId.isNotBlank()) {
                    val elOut = File(workDir, "scene_${sc.sceneNum}.mp3")
                    val res = cloudVoice.synthesizeElevenLabsFile(cfg.elevenLabsApiKey, cfg.elevenLabsVoiceId, parsed.cleanText, elOut)
                    if (res.isSuccess) produced = res.getOrNull()
                }
                if (produced == null) {
                    val wavOut = File(workDir, "scene_${sc.sceneNum}.wav")
                    val res = offlineVoice.synthesizeSceneWav(
                        text = parsed.cleanText,
                        outputWavFile = wavOut,
                        accent = accent,
                        speechRate = parsed.rate,
                        pitch = parsed.pitch
                    )
                    if (res.isSuccess) produced = res.getOrNull()
                }

                audioFiles.add(produced)
                measuredMs.add(if (produced != null) measureAudioDurationMs(produced) else 0L)
            }

            val locks = buildTimelineLocks(scenes, measuredMs)
            val totalDurationMs = locks.lastOrNull()?.endMs ?: 5000L

            // 3. Time-Locked Visuals (Gallery Clip overrides or 9:16 3D Storyboard frames)
            onProgress("3/5 9:16 टाइम-लॉक्ड 3D Anime विजुअल्स तैयार हो रहे हैं...")
            val sceneVideoFiles = mutableListOf<File>()
            val width = if (lowPower) 720 else 1080
            val height = if (lowPower) 1280 else 1920
            val fps = if (lowPower) 15 else 24

            for (idx in scenes.indices) {
                val sc = scenes[idx]
                val lock = locks[idx]
                val overrideUri = galleryClipOverrides[sc.sceneNum]
                if (overrideUri != null) {
                    val copied = File(workDir, "clip_override_${sc.sceneNum}.mp4")
                    val ok = runCatching {
                        context.contentResolver.openInputStream(overrideUri)?.use { inp ->
                            FileOutputStream(copied).use { out ->
                                UnlimitedStorageManager.copyStreamChunked(inp, out)
                            }
                        }
                        copied.exists() && copied.length() > 1024
                    }.getOrDefault(false)
                    if (ok) {
                        sceneVideoFiles.add(copied)
                        continue
                    }
                }
                val segFile = File(workDir, "visual_${sc.sceneNum}.mp4")
                renderSceneSilentMp4(sc, lock.durationMs, width, height, fps, segFile)
                sceneVideoFiles.add(segFile)
            }

            // 4. Master Auto Audio Ducking PCM -> AAC M4A
            onProgress("4/5 Auto Audio Ducking (Voice 100% + BGM 20% + SFX)...")
            val speechTracks = mutableListOf<Pair<SceneTimingLock, ShortArray>>()
            for (idx in scenes.indices) {
                val f = audioFiles[idx]
                val pcmSamples = if (f != null && f.name.endsWith(".wav", true)) {
                    readWavMono16kOr22k(f, targetRate = 22050)
                } else {
                    ShortArray(0)
                }
                speechTracks.add(locks[idx] to pcmSamples)
            }
            val mixedPcm = mixAudioDuckingPcm(speechTracks, totalDurationMs, sampleRate = 22050)
            val masterAudioFile = File(workDir, "master_ducked_audio.m4a")
            encodePcmToAacM4a(mixedPcm, sampleRate = 22050, outFile = masterAudioFile)

            // 5. Jetpack Media3 Transformer Master Stitch (+ MediaMuxer fallback)
            onProgress("5/5 Jetpack Media3 Master 9:16 MP4 रेंडर हो रहा है...")
            val finalMp4 = File(workDir, "jarvis_anime_${System.currentTimeMillis()}.mp4")
            val media3Ok = tryMedia3MasterRender(sceneVideoFiles, masterAudioFile, finalMp4)
            if (!media3Ok) {
                fallbackMuxVideoAndAudio(sceneVideoFiles, masterAudioFile, finalMp4)
            }

            val galleryUri = exportToMoviesStudio(finalMp4)
            RenderedStudioResult(
                title = idea.trim().ifBlank { "JARVIS 3D Anime" }.take(60),
                mp4File = finalMp4,
                savedGalleryUri = galleryUri,
                scenes = scenes,
                timingLocks = locks,
                audioPaths = audioFiles.filterNotNull().map { it.absolutePath },
                usedMedia3Transformer = media3Ok
            )
        }
    }

    private fun measureAudioDurationMs(audioFile: File): Long {
        if (!audioFile.exists() || audioFile.length() <= 44) return 0L
        val mmr = MediaMetadataRetriever()
        val retrieved = runCatching {
            mmr.setDataSource(audioFile.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
        runCatching { mmr.release() }
        if (retrieved > 0L) return retrieved
        if (audioFile.name.endsWith(".wav", true)) {
            return runCatching { computeWavDurationMs(audioFile.readBytes()) }.getOrDefault(0L)
        }
        return 0L
    }

    @OptIn(UnstableApi::class)
    private suspend fun tryMedia3MasterRender(
        videoSegments: List<File>,
        masterAudioM4a: File,
        outFile: File
    ): Boolean {
        if (videoSegments.isEmpty() || !masterAudioM4a.exists()) return false
        val done = CompletableDeferred<Boolean>()
        val mainHandler = Handler(Looper.getMainLooper())
        mainHandler.post {
            runCatching {
                val videoItems = videoSegments.map { f ->
                    EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(f)))
                        .setRemoveAudio(true)
                        .build()
                }
                val vSeqBuilder = EditedMediaItemSequence.Builder()
                videoItems.forEach { vSeqBuilder.addItem(it) }
                val videoSeq = vSeqBuilder.build()

                val audioItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(masterAudioM4a))).build()
                val audioSeq = EditedMediaItemSequence.Builder().addItem(audioItem).build()

                val composition = Composition.Builder(videoSeq, audioSeq).build()
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            done.complete(outFile.exists() && outFile.length() > 1024)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            done.complete(false)
                        }
                    })
                    .build()
                transformer.start(composition, outFile.absolutePath)
            }.onFailure {
                done.complete(false)
            }
        }
        return withTimeoutOrNull(90_000L) { done.await() } == true
    }

    private fun fallbackMuxVideoAndAudio(videoSegments: List<File>, masterAudioM4a: File, outFile: File) {
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrack = -1
        var audioTrack = -1
        val audioExt = MediaExtractor()
        val firstVidExt = MediaExtractor()
        try {
            firstVidExt.setDataSource(videoSegments.first().absolutePath)
            for (i in 0 until firstVidExt.trackCount) {
                val fmt = firstVidExt.getTrackFormat(i)
                if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                    videoTrack = muxer.addTrack(fmt)
                    break
                }
            }
            if (masterAudioM4a.exists() && masterAudioM4a.length() > 100) {
                audioExt.setDataSource(masterAudioM4a.absolutePath)
                for (i in 0 until audioExt.trackCount) {
                    val fmt = audioExt.getTrackFormat(i)
                    if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                        audioTrack = muxer.addTrack(fmt)
                        audioExt.selectTrack(i)
                        break
                    }
                }
            }
            muxer.start()
            val buf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()

            // Append all video segments sequentially with offset PTS
            var ptsOffsetUs = 0L
            for (seg in videoSegments) {
                val ext = MediaExtractor()
                try {
                    ext.setDataSource(seg.absolutePath)
                    var vIdx = -1
                    var segDurUs = 0L
                    for (t in 0 until ext.trackCount) {
                        val fmt = ext.getTrackFormat(t)
                        if (fmt.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) {
                            vIdx = t
                            segDurUs = if (fmt.containsKey(MediaFormat.KEY_DURATION)) fmt.getLong(MediaFormat.KEY_DURATION) else 0L
                            break
                        }
                    }
                    if (vIdx >= 0 && videoTrack >= 0) {
                        ext.selectTrack(vIdx)
                        var lastSamplePts = 0L
                        while (true) {
                            val sz = ext.readSampleData(buf, 0)
                            if (sz < 0) break
                            info.offset = 0
                            info.size = sz
                            lastSamplePts = ext.sampleTime
                            info.presentationTimeUs = ptsOffsetUs + lastSamplePts
                            info.flags = ext.sampleFlags
                            muxer.writeSampleData(videoTrack, buf, info)
                            ext.advance()
                        }
                        ptsOffsetUs += maxOf(segDurUs, lastSamplePts + 40_000L)
                    }
                } finally {
                    runCatching { ext.release() }
                }
            }

            if (audioTrack >= 0) {
                while (true) {
                    val sz = audioExt.readSampleData(buf, 0)
                    if (sz < 0) break
                    info.offset = 0
                    info.size = sz
                    info.presentationTimeUs = audioExt.sampleTime
                    info.flags = audioExt.sampleFlags
                    muxer.writeSampleData(audioTrack, buf, info)
                    audioExt.advance()
                }
            }
        } finally {
            runCatching { firstVidExt.release() }
            runCatching { audioExt.release() }
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun renderSceneSilentMp4(
        sc: StudioScene,
        durationMs: Long,
        width: Int,
        height: Int,
        fps: Int,
        outFile: File
    ) {
        val vFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, if (width >= 1080) 4_200_000 else 2_400_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val vEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        vEncoder.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = vEncoder.createInputSurface()
        vEncoder.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var videoTrack = -1
        var muxerStarted = false
        val vInfo = MediaCodec.BufferInfo()

        fun drain(endOfStream: Boolean) {
            if (endOfStream) vEncoder.signalEndOfInputStream()
            while (true) {
                val outIdx = vEncoder.dequeueOutputBuffer(vInfo, if (endOfStream) 8000L else 0L)
                when {
                    outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            videoTrack = muxer.addTrack(vEncoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    outIdx >= 0 -> {
                        val buf = vEncoder.getOutputBuffer(outIdx)
                        if (buf != null && vInfo.size > 0 && (vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                            buf.position(vInfo.offset)
                            buf.limit(vInfo.offset + vInfo.size)
                            muxer.writeSampleData(videoTrack, buf, vInfo)
                        }
                        vEncoder.releaseOutputBuffer(outIdx, false)
                        if ((vInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }
        }

        val scale = width / 720f
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            textSize = 30f * scale
            isFakeBoldText = true
        }
        val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f * scale
            isFakeBoldText = true
            setShadowLayer(8f * scale, 0f, 3f * scale, Color.BLACK)
        }
        val promptPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFD180")
            textSize = 23f * scale
        }
        val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B806111F") }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#00E5FF")
            style = Paint.Style.STROKE
            strokeWidth = 4f * scale
        }
        val subPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CC050912") }

        val parsed = parseVoiceoverTags(sc.voiceoverRaw)
        val totalFrames = ((durationMs * fps) / 1000L).toInt().coerceAtLeast(fps)
        val palette = when (parsed.emotionTag) {
            "excited" -> intArrayOf(Color.parseColor("#0F172A"), Color.parseColor("#451A03"), Color.parseColor("#090D16"))
            "dramatic" -> intArrayOf(Color.parseColor("#1A0B2E"), Color.parseColor("#3B0718"), Color.parseColor("#05070D"))
            else -> intArrayOf(Color.parseColor("#041526"), Color.parseColor("#0A2540"), Color.parseColor("#03070D"))
        }

        try {
            for (f in 0 until totalFrames) {
                val t = f.toFloat() / totalFrames.coerceAtLeast(1)
                val canvas: Canvas = inputSurface.lockCanvas(null)
                try {
                    val bgPaint = Paint().apply {
                        shader = LinearGradient(0f, 0f, width * t, height.toFloat(), palette, null, Shader.TileMode.CLAMP)
                    }
                    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

                    val pad = (64f - 22f * t) * scale
                    val topY = (210f - 16f * t) * scale
                    val botY = (850f + 16f * t) * scale
                    val rect = RectF(pad, topY, width - pad, botY)
                    canvas.drawRoundRect(rect, 28f * scale, 28f * scale, cardPaint)
                    canvas.drawRoundRect(rect, 28f * scale, 28f * scale, borderPaint)

                    canvas.drawText(
                        "SCENE ${sc.sceneNum} · ${parsed.emotionTag.uppercase()} · 9:16 3D ANIME",
                        pad + 24f * scale,
                        rect.top + 52f * scale,
                        titlePaint
                    )
                    drawMultilineText(canvas, sc.visualPromptEn, promptPaint, width - 2 * (pad + 24f * scale), pad + 24f * scale, rect.top + 92f * scale)

                    // Bold synced kinetic Hindi/Hinglish subtitle card
                    val subRect = RectF(36f * scale, 910f * scale, width - 36f * scale, 1140f * scale)
                    canvas.drawRoundRect(subRect, 20f * scale, 20f * scale, subPillPaint)
                    drawMultilineText(canvas, parsed.cleanText, subtitlePaint, width - 110f * scale, 56f * scale, 935f * scale)
                    canvas.drawText("SFX: ${sc.sfxCue}", 48f * scale, 1200f * scale, titlePaint)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }
                drain(false)
            }
            drain(true)
        } finally {
            runCatching { vEncoder.stop() }
            runCatching { vEncoder.release() }
            runCatching { inputSurface.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun readWavMono16kOr22k(wavFile: File, targetRate: Int): ShortArray {
        val bytes = runCatching { wavFile.readBytes() }.getOrNull() ?: return ShortArray(0)
        if (bytes.size <= 44) return ShortArray(0)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val channels = bb.getShort(22).toInt().coerceIn(1, 2)
        val srcRate = bb.getInt(24).coerceIn(8000, 48000)
        val pcmCount = (bytes.size - 44) / 2
        val rawShorts = ShortArray(pcmCount)
        bb.position(44)
        for (i in 0 until pcmCount) rawShorts[i] = bb.short
        val monoCount = pcmCount / channels
        val mono = ShortArray(monoCount) { idx -> rawShorts[idx * channels] }
        if (srcRate == targetRate || mono.isEmpty()) return mono
        val outLen = ((mono.size.toLong() * targetRate) / srcRate).toInt().coerceAtLeast(1)
        return ShortArray(outLen) { i ->
            val srcIdx = ((i.toLong() * mono.size) / outLen).toInt().coerceIn(0, mono.lastIndex)
            mono[srcIdx]
        }
    }

    private fun encodePcmToAacM4a(pcm: ShortArray, sampleRate: Int, outFile: File) {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var trackIdx = -1
        var muxerStarted = false
        val info = MediaCodec.BufferInfo()

        try {
            var offset = 0
            var eosSent = false
            while (true) {
                if (!eosSent) {
                    val inIdx = codec.dequeueInputBuffer(5000L)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        inBuf.clear()
                        if (offset >= pcm.size) {
                            codec.queueInputBuffer(inIdx, 0, 0, (offset * 1_000_000L) / sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            val maxSamples = inBuf.remaining() / 2
                            val count = minOf(maxSamples, pcm.size - offset)
                            inBuf.order(ByteOrder.LITTLE_ENDIAN)
                            for (i in 0 until count) inBuf.putShort(pcm[offset + i])
                            val ptsUs = (offset.toLong() * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(inIdx, 0, count * 2, ptsUs, 0)
                            offset += count
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5000L)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (!muxerStarted) {
                        trackIdx = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        muxer.writeSampleData(trackIdx, outBuf, info)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun drawMultilineText(canvas: Canvas, text: String, paint: TextPaint, maxWidth: Float, x: Float, y: Float) {
        canvas.save()
        canvas.translate(x, y)
        val sl = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidth.toInt().coerceAtLeast(100))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .build()
        sl.draw(canvas)
        canvas.restore()
    }

    private fun exportToMoviesStudio(mp4File: File): String {
        if (!mp4File.exists()) return ""
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, mp4File.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/JARVIS_Studio")
                }
                val uri = context.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { os ->
                        FileInputStream(mp4File).use { fis -> UnlimitedStorageManager.copyStreamChunked(fis, os) }
                    }
                    uri.toString()
                } else mp4File.absolutePath
            }.getOrDefault(mp4File.absolutePath)
        } else {
            val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "JARVIS_Studio").apply { mkdirs() }
            val dest = File(dir, mp4File.name)
            FileInputStream(mp4File).use { fis -> FileOutputStream(dest).use { fos -> UnlimitedStorageManager.copyStreamChunked(fis, fos) } }
            dest.absolutePath
        }
    }

    companion object {
        fun injectCharacterBible(promptEn: String, bibles: List<CharacterBibleEntry>): String {
            val locked = bibles.filter { it.locked && it.visualPrompt.isNotBlank() }
            if (locked.isEmpty()) return promptEn
            if (promptEn.contains("Character & Style Bible Locked", ignoreCase = true)) return promptEn
            val prefix = locked.joinToString(" | ") { "[${it.name}: ${it.visualPrompt} (${it.stylePrompt})]" }
            return "Character & Style Bible Locked: $prefix. $promptEn"
        }

        fun computeWavDurationMs(wavBytes: ByteArray): Long {
            if (wavBytes.size <= 44) return 0L
            val bb = ByteBuffer.wrap(wavBytes).order(ByteOrder.LITTLE_ENDIAN)
            val channels = bb.getShort(22).toInt()
            val sampleRate = bb.getInt(24)
            val bits = bb.getShort(34).toInt()
            val byteRate = sampleRate.toLong() * channels * (bits / 8)
            if (channels <= 0 || sampleRate <= 0 || bits <= 0 || byteRate <= 0) return 0L
            val payloadBytes = (wavBytes.size - 44).toLong().coerceAtLeast(0L)
            return (payloadBytes * 1000L) / byteRate
        }

        fun buildTimelineLocks(scenes: List<StudioScene>, measuredAudioMs: List<Long>): List<SceneTimingLock> {
            val locks = mutableListOf<SceneTimingLock>()
            var cursor = 0L
            for ((idx, sc) in scenes.withIndex()) {
                val parsed = parseVoiceoverTags(sc.voiceoverRaw)
                val audioMs = measuredAudioMs.getOrElse(idx) { 0L }
                val durMs = if (audioMs > 0L) {
                    (audioMs + if (parsed.hasPauseCue) 350L else 180L).coerceAtLeast(1500L)
                } else {
                    (sc.durationSec * 1000L).coerceAtLeast(2500L)
                }
                locks.add(SceneTimingLock(sc.sceneNum, cursor, cursor + durMs, durMs))
                cursor += durMs
            }
            return locks
        }

        /**
         * Mixes Speech (100% gain) + Ambient Synth BGM (ducked to 20% during speech, 55% in gaps)
         * + Subtle Transition SFX pings at scene starts.
         */
        fun mixAudioDuckingPcm(
            speechTracks: List<Pair<SceneTimingLock, ShortArray>>,
            totalDurationMs: Long,
            sampleRate: Int = 22050
        ): ShortArray {
            val totalSamples = ((totalDurationMs.coerceAtLeast(1000L) * sampleRate) / 1000L).toInt()
            val speechBuf = FloatArray(totalSamples)
            val activeSpeech = BooleanArray(totalSamples)
            val sfxStarts = mutableListOf<Int>()

            for ((lock, samples) in speechTracks) {
                val startIdx = ((lock.startMs * sampleRate) / 1000L).toInt().coerceIn(0, totalSamples - 1)
                sfxStarts.add(startIdx)
                for (i in samples.indices) {
                    val dst = startIdx + i
                    if (dst >= totalSamples) break
                    val norm = samples[i] / 32768f
                    speechBuf[dst] += norm
                    if (abs(norm) > 0.01f) activeSpeech[dst] = true
                }
            }

            // Smooth duck envelope so BGM dips cleanly to ~0.20 during narration
            val out = ShortArray(totalSamples)
            var bgmGain = 0.45f
            val holdWindowSamples = sampleRate / 6
            var holdCounter = 0

            for (i in 0 until totalSamples) {
                if (activeSpeech[i]) holdCounter = holdWindowSamples
                else if (holdCounter > 0) holdCounter--

                val targetBgmGain = if (holdCounter > 0) 0.20f else 0.50f
                bgmGain += (targetBgmGain - bgmGain) * 0.008f

                val tSec = i.toDouble() / sampleRate
                val bgmSample = (sin(2.0 * PI * 196.0 * tSec) * 0.08 + sin(2.0 * PI * 293.66 * tSec) * 0.06).toFloat()

                var sfxSample = 0f
                for (sStart in sfxStarts) {
                    val d = i - sStart
                    if (d in 0..4000) {
                        val env = 1f - (d / 4000f)
                        sfxSample += (sin(2.0 * PI * (480.0 + d * 0.08) * tSec) * 0.14 * env).toFloat()
                    }
                }

                val combined = (speechBuf[i] * 1.0f + bgmSample * bgmGain + sfxSample).coerceIn(-0.98f, 0.98f)
                out[i] = (combined * 32767f).roundToInt().toShort()
            }
            return out
        }

        fun buildDefaultScenes(idea: String): List<StudioScene> {
            return listOf(
                StudioScene(
                    sceneNum = 1,
                    durationSec = 4,
                    visualPromptEn = "Pixar 3D anime vibrant vertical opening scene for '$idea', dynamic push-in camera, warm neon cyan rim light, 9:16",
                    voiceoverRaw = "[excited] देखिए बॉस, '$idea' की यह शानदार 3D कहानी अभी शुरू होती है!",
                    sfxCue = "Cinematic whoosh + low bass hit"
                ),
                StudioScene(
                    sceneNum = 2,
                    durationSec = 5,
                    visualPromptEn = "Detailed 3D anime medium close-up showing glowing holographic energy and dramatic action for '$idea', 9:16 vertical",
                    voiceoverRaw = "[dramatic] तभी अचानक सब कुछ बदल जाता है और एक नया मोड़ सामने आता है! [pause]",
                    sfxCue = "Suspense synth riser"
                ),
                StudioScene(
                    sceneNum = 3,
                    durationSec = 4,
                    visualPromptEn = "Emotional uplifting 3D anime finale shot glowing with golden light for '$idea', 9:16 aspect ratio",
                    voiceoverRaw = "[calm] सही दिशा और हिम्मत के साथ हर लक्ष्य पूरा हो सकता है।",
                    sfxCue = "Warm harmonic chime fadeout"
                )
            )
        }

        fun parseVoiceoverTags(rawVo: String): ParsedSceneVoice {
            val lower = rawVo.lowercase()
            val tag = when {
                lower.contains("[excited]") -> "excited"
                lower.contains("[dramatic]") -> "dramatic"
                lower.contains("[calm]") -> "calm"
                else -> "neutral"
            }
            val hasPause = lower.contains("[pause]")
            val clean = rawVo.replace(Regex("""\[[^\]]+]"""), "").replace(Regex("""\s+"""), " ").trim()
            val (rate, pitch) = when (tag) {
                "excited" -> 1.07f to 1.02f
                "dramatic" -> 0.93f to 0.89f
                "calm" -> 0.96f to 0.94f
                else -> 1.00f to 0.95f
            }
            return ParsedSceneVoice(cleanText = clean, emotionTag = tag, rate = rate, pitch = pitch, hasPauseCue = hasPause)
        }

        fun serializeScenesJson(scenes: List<StudioScene>): String {
            val arr = JSONArray()
            for (s in scenes) {
                arr.put(JSONObject().apply {
                    put("scene", s.sceneNum)
                    put("durationSec", s.durationSec)
                    put("visualPromptEn", s.visualPromptEn)
                    put("voiceoverRaw", s.voiceoverRaw)
                    put("sfxCue", s.sfxCue)
                })
            }
            return arr.toString()
        }
    }
}
