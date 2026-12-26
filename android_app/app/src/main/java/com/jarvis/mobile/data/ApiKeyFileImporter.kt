package com.jarvis.mobile.data

import com.jarvis.mobile.model.ApiAndPersonaConfig
import org.json.JSONObject
import java.util.Locale

data class ApiKeyImportResult(
    val updatedConfig: ApiAndPersonaConfig,
    val updatedFields: List<String>,
    val summaryMessage: String
)

/**
 * Parses .json and .env API key files into ApiAndPersonaConfig cleanly.
 * Pure JVM-safe implementation with zero logging of raw secret strings.
 */
object ApiKeyFileImporter {

    fun normalizeKeyName(rawKey: String): String =
        rawKey.trim().replace("-", "").replace("_", "").lowercase(Locale.ROOT)

    fun parseKeyMap(rawContent: String): Map<String, String> {
        val text = rawContent.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) return emptyMap()

        if (text.startsWith("{")) {
            val jsonObj = runCatching { JSONObject(text) }.getOrNull()
            if (jsonObj != null) {
                val out = linkedMapOf<String, String>()
                fun collectObject(obj: JSONObject) {
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = obj.opt(k)
                        when (v) {
                            is JSONObject -> collectObject(v)
                            is String, is Number, is Boolean -> {
                                val cleanVal = v.toString().trim()
                                if (cleanVal.isNotEmpty()) {
                                    out[normalizeKeyName(k)] = cleanVal
                                }
                            }
                        }
                    }
                }
                collectObject(jsonObj)
                if (out.isNotEmpty()) return out
            }
        }

        val envOut = linkedMapOf<String, String>()
        text.lineSequence().forEach { rawLine ->
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEach
            if (line.startsWith("export ")) line = line.removePrefix("export ").trim()

            val eqIdx = line.indexOf('=')
            val colonIdx = line.indexOf(':')
            val sepIdx = when {
                eqIdx > 0 -> eqIdx
                colonIdx > 0 && !line.contains("http://") && !line.contains("https://") -> colonIdx
                else -> -1
            }
            if (sepIdx <= 0) return@forEach

            val key = line.substring(0, sepIdx).trim()
            var value = line.substring(sepIdx + 1).trim()
            if ((value.startsWith("\"") && value.endsWith("\"") && value.length >= 2) ||
                (value.startsWith("'") && value.endsWith("'") && value.length >= 2)
            ) {
                value = value.substring(1, value.length - 1).trim()
            } else {
                val commentIdx = value.indexOf(" #")
                if (commentIdx >= 0) value = value.substring(0, commentIdx).trim()
            }
            if (key.isNotEmpty() && value.isNotEmpty()) {
                envOut[normalizeKeyName(key)] = value
            }
        }
        return envOut
    }

    fun mergeIntoConfig(rawContent: String, prev: ApiAndPersonaConfig): Result<ApiKeyImportResult> {
        val map = parseKeyMap(rawContent)
        if (map.isEmpty()) {
            return Result.failure(IllegalArgumentException("No valid .json or .env key/value entries found."))
        }

        fun pick(vararg normalizedCandidates: String): String? =
            normalizedCandidates.firstNotNullOfOrNull { key -> map[key]?.takeIf { it.isNotBlank() } }

        val updatedFields = mutableListOf<String>()
        var next = prev

        val geminiKey = pick("geminiapikey", "geminikey", "googleapikey")
        if (geminiKey != null) {
            next = next.copy(geminiApiKey = geminiKey)
            updatedFields.add("Gemini API Key")
        }
        val geminiModel = pick("geminimodel")
        if (geminiModel != null) {
            next = next.copy(geminiModel = geminiModel)
            updatedFields.add("Gemini Model")
        }

        val openAiKey = pick("openaiapikey", "openaikey")
        if (openAiKey != null) {
            next = next.copy(openAiApiKey = openAiKey)
            updatedFields.add("OpenAI API Key")
        }
        val openAiModel = pick("openaimodel")
        if (openAiModel != null) {
            next = next.copy(openAiModel = openAiModel)
            updatedFields.add("OpenAI Model")
        }

        val customKey = pick("customapikey", "groqapikey", "openrouterapikey")
        if (customKey != null) {
            next = next.copy(customApiKey = customKey)
            updatedFields.add("Custom Endpoint API Key")
        }
        val customBase = pick("custombaseurl", "openaibaseurl", "groqbaseurl")
            ?: if (pick("groqapikey") != null && prev.customBaseUrl.isBlank()) "https://api.groq.com/openai/v1" else null
        if (customBase != null) {
            next = next.copy(customBaseUrl = customBase)
            updatedFields.add("Custom Base URL")
        }
        val customModel = pick("custommodel")
        if (customModel != null) {
            next = next.copy(customModel = customModel)
            updatedFields.add("Custom Model")
        }

        val elevenKey = pick("elevenlabsapikey", "elevenlabskey")
        if (elevenKey != null) {
            next = next.copy(elevenLabsApiKey = elevenKey)
            updatedFields.add("ElevenLabs API Key")
        }
        val elevenVoice = pick("elevenlabsvoiceid")
        if (elevenVoice != null) {
            next = next.copy(elevenLabsVoiceId = elevenVoice)
            updatedFields.add("ElevenLabs Voice ID")
        }

        val xttsUrl = pick("xttsendpointurl", "xttsurl")
        if (xttsUrl != null) {
            next = next.copy(xttsEndpointUrl = xttsUrl)
            updatedFields.add("XTTS URL")
        }

        val fastApiUrl = pick("fastapiserverurl", "jarviscloudurl", "cloudbrainurl")
        if (fastApiUrl != null) {
            next = next.copy(fastApiServerUrl = fastApiUrl)
            updatedFields.add("FastAPI Brain URL")
        }

        val pcBridgeUrl = pick("pcbridgewsurl")
        if (pcBridgeUrl != null) {
            next = next.copy(pcBridgeWsUrl = pcBridgeUrl)
            updatedFields.add("PC Sync WS URL")
        }

        val streamlitUrl = pick("streamliturl")
        if (streamlitUrl != null) {
            next = next.copy(streamlitUrl = streamlitUrl)
            updatedFields.add("Streamlit URL")
        }

        val smartHomeUrl = pick("smarthomebridgeurl")
        if (smartHomeUrl != null) {
            next = next.copy(smartHomeBridgeUrl = smartHomeUrl)
            updatedFields.add("Smart Home URL")
        }

        if (updatedFields.isEmpty()) {
            return Result.failure(
                IllegalArgumentException(
                    "No recognized JARVIS keys found. Supported: GEMINI_API_KEY, OPENAI_API_KEY, ELEVENLABS_API_KEY, CUSTOM_API_KEY, etc."
                )
            )
        }

        // Switch active provider automatically only when helpful and unambiguous
        val explicitOnlineProv = pick("onlineprovider")
        if (explicitOnlineProv != null) {
            next = next.copy(onlineProvider = explicitOnlineProv.lowercase(Locale.ROOT))
        } else {
            val inferred = when {
                geminiKey != null && openAiKey == null && customKey == null -> "gemini"
                openAiKey != null && geminiKey == null && customKey == null -> "openai"
                customKey != null && geminiKey == null && openAiKey == null -> "custom"
                else -> next.onlineProvider
            }
            next = next.copy(onlineProvider = inferred)
        }

        val explicitVoiceProv = pick("voiceprovider")
        if (explicitVoiceProv != null) {
            next = next.copy(voiceProvider = explicitVoiceProv.lowercase(Locale.ROOT))
        } else if (elevenKey != null) {
            next = next.copy(voiceProvider = "elevenlabs")
        }

        val summary = "Imported ${updatedFields.size} settings: ${updatedFields.joinToString(", ")}"
        return Result.success(ApiKeyImportResult(next, updatedFields, summary))
    }
}
