package com.jarvis.mobile.llm

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.nehuatl.llamacpp.LlamaHelper
import java.io.File
import java.io.FileOutputStream

/**
 * Wraps io.github.ljcamargo:llamacpp-kotlin's LlamaHelper to load the bundled quantized Qwen GGUF
 * (or user-imported custom GGUF via SAF) cleanly and stream offline tokens with stop support.
 */
class LocalLlmEngine(private val context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val llmFlow = MutableSharedFlow<LlamaHelper.LLMEvent>(extraBufferCapacity = 128)
    private val helper by lazy { LlamaHelper(appContext.contentResolver, scope, llmFlow) }

    @Volatile
    var isModelLoaded: Boolean = false
        private set

    @Volatile
    var isModelLoading: Boolean = false
        private set

    @Volatile
    var loadedModelName: String = "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf (not initialized)"
        private set

    private var activeDoneDeferred: CompletableDeferred<String>? = null
    private var activeTokenCallback: ((String) -> Unit)? = null
    private val streamedBuffer = StringBuilder()

    init {
        scope.launch {
            llmFlow.collect { event ->
                when (event) {
                    is LlamaHelper.LLMEvent.Loaded -> {
                        isModelLoaded = true
                        isModelLoading = false
                    }
                    is LlamaHelper.LLMEvent.Ongoing -> {
                        streamedBuffer.append(event.word)
                        activeTokenCallback?.invoke(event.word)
                    }
                    is LlamaHelper.LLMEvent.Done -> {
                        val finalOut = event.fullText.ifBlank { streamedBuffer.toString() }
                        activeDoneDeferred?.complete(finalOut)
                        activeDoneDeferred = null
                        activeTokenCallback = null
                    }
                    is LlamaHelper.LLMEvent.Error -> {
                        Log.e(TAG, "Llama error: ${event.message}")
                        activeDoneDeferred?.completeExceptionally(RuntimeException(event.message))
                        activeDoneDeferred = null
                        activeTokenCallback = null
                    }
                    is LlamaHelper.LLMEvent.Started -> {
                        streamedBuffer.clear()
                    }
                }
            }
        }
    }

    fun hasBundledModelAsset(): Boolean {
        return runCatching {
            val list = appContext.assets.list("models/llm") ?: emptyArray()
            list.any { it.endsWith(".gguf", ignoreCase = true) }
        }.getOrDefault(false)
    }

    suspend fun ensureBundledModelLoaded(
        onProgress: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        if (isModelLoaded) return@withContext Result.success(loadedModelName)
        if (isModelLoading) return@withContext Result.failure(IllegalStateException("Local LLM load already in progress"))
        isModelLoading = true
        try {
            val assetList = appContext.assets.list("models/llm")?.filter { it.endsWith(".gguf") } ?: emptyList()
            if (assetList.isEmpty()) {
                isModelLoading = false
                return@withContext Result.failure(IllegalStateException("No bundled .gguf asset found under assets/models/llm"))
            }
            val assetFileName = assetList.first()
            val outDir = File(appContext.filesDir, "models/llm").apply { mkdirs() }
            val outFile = File(outDir, assetFileName)

            val assetSize = runCatching {
                appContext.assets.openFd("models/llm/$assetFileName").use { it.length }
            }.getOrDefault(-1L)

            if (!outFile.exists() || (assetSize > 0 && outFile.length() != assetSize)) {
                onProgress("Unpacking offline GGUF brain (${assetFileName})...")
                appContext.assets.open("models/llm/$assetFileName").use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(1024 * 1024)
                        var total = 0L
                        var read: Int
                        while (input.read(buf).also { read = it } != -1) {
                            output.write(buf, 0, read)
                            total += read
                            if (assetSize > 0 && (total % (32L * 1024L * 1024L)) < buf.size) {
                                val pct = ((total * 100) / assetSize).toInt().coerceIn(1, 99)
                                onProgress("Unpacking offline GGUF brain: $pct%")
                            }
                        }
                    }
                }
            }

            val headerReport = com.jarvis.mobile.nativecore.JarvisNativeEngine.verifyGgufModel(outFile.absolutePath)
            Log.i(TAG, "Native C++ GGUF header verify: $headerReport")
            onProgress("Loading $assetFileName into native C++ / llama.cpp...")
            loadUriInternal(Uri.fromFile(outFile).toString(), assetFileName)
        } catch (t: Throwable) {
            isModelLoading = false
            Result.failure(t)
        }
    }

    suspend fun loadCustomModelUri(uriString: String, displayName: String): Result<String> =
        withContext(Dispatchers.IO) {
            isModelLoading = true
            isModelLoaded = false
            loadUriInternal(uriString, displayName)
        }

    private suspend fun loadUriInternal(uriString: String, displayName: String): Result<String> {
        val loadedResult = CompletableDeferred<Result<String>>()
        helper.load(
            path = uriString,
            contextLength = 2048,
            useMmap = true,
            mmprojPath = null,
            loaded = {
                isModelLoaded = true
                isModelLoading = false
                loadedModelName = displayName
                loadedResult.complete(Result.success(displayName))
            },
            failed = { reason ->
                // Retry with FD read mode (useMmap=false) as documented by LlamaHelper if mmap fails
                Log.w(TAG, "mmap load failed ($reason), retrying with useMmap=false")
                helper.load(
                    path = uriString,
                    contextLength = 2048,
                    useMmap = false,
                    mmprojPath = null,
                    loaded = {
                        isModelLoaded = true
                        isModelLoading = false
                        loadedModelName = displayName
                        loadedResult.complete(Result.success(displayName))
                    },
                    failed = { err2 ->
                        isModelLoading = false
                        loadedResult.complete(Result.failure(RuntimeException(err2)))
                    }
                )
            }
        )
        return loadedResult.await()
    }

    suspend fun generateChatReply(
        systemPrompt: String,
        userPrompt: String,
        onToken: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isModelLoaded) {
            val initRes = ensureBundledModelLoaded()
            if (initRes.isFailure) {
                return@withContext Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("Local model load failed"))
            }
        }
        val chatMl = buildString {
            append("<|im_start|>system\n")
            append(systemPrompt)
            append("\n<|im_end|>\n")
            append("<|im_start|>user\n")
            append(userPrompt)
            append("\n<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
        val done = CompletableDeferred<String>()
        streamedBuffer.clear()
        activeDoneDeferred = done
        activeTokenCallback = onToken
        try {
            helper.predict(prompt = chatMl, imagePath = null, partialCompletion = true)
            val raw = done.await()
            val cleaned = raw
                .replace("<|im_end|>", "")
                .replace("<|endoftext|>", "")
                .trim()
            Result.success(HumanPersonaPrompt.sanitizeHumanOutput(cleaned))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    fun stopGeneration() {
        runCatching { helper.stopPrediction() }
        activeDoneDeferred?.cancel()
        activeDoneDeferred = null
    }

    fun release() {
        runCatching { helper.release() }
        isModelLoaded = false
    }

    companion object {
        private const val TAG = "JarvisLocalLlm"
    }
}
