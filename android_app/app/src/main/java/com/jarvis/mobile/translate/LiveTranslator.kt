package com.jarvis.mobile.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.jarvis.mobile.llm.HybridBrainRouter
import com.jarvis.mobile.model.BrainMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Real-Time 2-Way Translator:
 * Uses on-device Google ML Kit Translation (Hindi <-> English + common global languages),
 * and leverages HybridBrainRouter for Hinglish/colloquial nuance if online/loaded.
 */
class LiveTranslator(private val brain: HybridBrainRouter) {

    suspend fun translate(
        text: String,
        sourceLang: String,
        targetLang: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val clean = text.trim()
        if (clean.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Empty input"))

        val src = mapMlKitLang(sourceLang)
        val dst = mapMlKitLang(targetLang)
        if (src != null && dst != null) {
            val mlResult = translateWithMlKit(clean, src, dst)
            if (mlResult.isSuccess) return@withContext mlResult
        }

        // Hybrid AI fallback (handles Hinglish & regional idioms effortlessly)
        val prompt = "Translate ONLY the following text cleanly from $sourceLang to $targetLang without extra commentary:\n$clean"
        val brainRes = brain.ask(prompt, overrideMode = BrainMode.AUTO)
        Result.success(brainRes.text)
    }

    private suspend fun translateWithMlKit(text: String, src: String, dst: String): Result<String> =
        suspendCancellableCoroutine { cont ->
            val opts = TranslatorOptions.Builder()
                .setSourceLanguage(src)
                .setTargetLanguage(dst)
                .build()
            val client = Translation.getClient(opts)
            val conditions = DownloadConditions.Builder().build()

            client.downloadModelIfNeeded(conditions)
                .addOnSuccessListener {
                    client.translate(text)
                        .addOnSuccessListener { out ->
                            client.close()
                            if (cont.isActive) cont.resume(Result.success(out))
                        }
                        .addOnFailureListener { err ->
                            client.close()
                            if (cont.isActive) cont.resume(Result.failure(err))
                        }
                }
                .addOnFailureListener { err ->
                    client.close()
                    if (cont.isActive) cont.resume(Result.failure(err))
                }
        }

    private fun mapMlKitLang(code: String): String? {
        return when (code.lowercase().trim()) {
            "hi", "hindi" -> TranslateLanguage.HINDI
            "en", "english" -> TranslateLanguage.ENGLISH
            "es", "spanish" -> TranslateLanguage.SPANISH
            "fr", "french" -> TranslateLanguage.FRENCH
            "de", "german" -> TranslateLanguage.GERMAN
            "ar", "arabic" -> TranslateLanguage.ARABIC
            "ja", "japanese" -> TranslateLanguage.JAPANESE
            "mr", "marathi" -> TranslateLanguage.MARATHI
            "ta", "tamil" -> TranslateLanguage.TAMIL
            "te", "telugu" -> TranslateLanguage.TELUGU
            "bn", "bengali" -> TranslateLanguage.BENGALI
            "gu", "gujarati" -> TranslateLanguage.GUJARATI
            else -> null
        }
    }
}
