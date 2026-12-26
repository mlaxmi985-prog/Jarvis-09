package com.jarvis.mobile.llm

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.jarvis.mobile.model.ApiAndPersonaConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Cloud Super-Brain Engine (Priority Level 3):
 * Connects to Python FastAPI Server (`cloud_brain/app.py`), Gemini, OpenAI, Custom endpoints,
 * and free live DuckDuckGo/Wikipedia search when online.
 */
class CloudAiEngine(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun getNetworkStatusLabel(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "OFFLINE"
        val net = cm.activeNetwork ?: return "OFFLINE"
        val caps = cm.getNetworkCapabilities(net) ?: return "OFFLINE"
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return "OFFLINE"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "5G/LTE"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETH"
            else -> "ONLINE"
        }
    }

    fun hasConfiguredKey(cfg: ApiAndPersonaConfig): Boolean {
        val hasCustomFastApi = cfg.fastApiServerUrl.isNotBlank() &&
            cfg.fastApiServerUrl.trim() != "http://127.0.0.1:8000"
        return when (cfg.onlineProvider.lowercase()) {
            "fastapi" -> cfg.fastApiServerUrl.isNotBlank()
            "gemini" -> cfg.geminiApiKey.isNotBlank() || hasCustomFastApi
            "openai" -> cfg.openAiApiKey.isNotBlank() || hasCustomFastApi
            "custom" -> (cfg.customBaseUrl.isNotBlank() && cfg.customApiKey.isNotBlank()) || hasCustomFastApi
            else -> cfg.geminiApiKey.isNotBlank() || cfg.openAiApiKey.isNotBlank() || hasCustomFastApi
        }
    }

    suspend fun liveWebSearch(query: String): String = withContext(Dispatchers.IO) {
        if (!isOnline() || query.isBlank()) return@withContext ""
        val sb = StringBuilder()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")

        runCatching {
            val req = Request.Builder()
                .url("https://api.duckduckgo.com/?q=$encoded&format=json&no_html=1&skip_disambig=1")
                .header("User-Agent", "JarvisAndroidOS/3.0")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val abstractText = json.optString("AbstractText", "")
                    val abstractUrl = json.optString("AbstractURL", "")
                    if (abstractText.isNotBlank()) {
                        sb.appendLine("- Source ($abstractUrl): $abstractText")
                    }
                    val related = json.optJSONArray("RelatedTopics") ?: JSONArray()
                    for (i in 0 until minOf(3, related.length())) {
                        val item = related.optJSONObject(i) ?: continue
                        val txt = item.optString("Text", "")
                        val url = item.optString("FirstURL", "")
                        if (txt.isNotBlank()) sb.appendLine("- Result ($url): $txt")
                    }
                }
            }
        }

        if (sb.isEmpty()) {
            runCatching {
                val searchReq = Request.Builder()
                    .url("https://en.wikipedia.org/w/api.php?action=opensearch&search=$encoded&limit=2&namespace=0&format=json")
                    .header("User-Agent", "JarvisAndroidOS/3.0")
                    .build()
                client.newCall(searchReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val arr = JSONArray(resp.body?.string().orEmpty())
                        val titles = arr.optJSONArray(1) ?: JSONArray()
                        val urls = arr.optJSONArray(3) ?: JSONArray()
                        if (titles.length() > 0) {
                            val title = URLEncoder.encode(titles.getString(0), "UTF-8").replace("+", "_")
                            val sumReq = Request.Builder()
                                .url("https://en.wikipedia.org/api/rest_v1/page/summary/$title")
                                .header("User-Agent", "JarvisAndroidOS/3.0")
                                .build()
                            client.newCall(sumReq).execute().use { sr ->
                                if (sr.isSuccessful) {
                                    val sj = JSONObject(sr.body?.string().orEmpty())
                                    val extract = sj.optString("extract", "")
                                    if (extract.isNotBlank()) {
                                        sb.appendLine("- Wikipedia (${urls.optString(0)}): ${extract.take(600)}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        sb.toString().trim()
    }

    suspend fun queryCloud(
        cfg: ApiAndPersonaConfig,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!isOnline()) {
            return@withContext Result.failure(IllegalStateException("Device offline"))
        }
        val hasCustomFastApi = cfg.fastApiServerUrl.isNotBlank() &&
            cfg.fastApiServerUrl.trim() != "http://127.0.0.1:8000"
        when (cfg.onlineProvider.lowercase()) {
            "fastapi" -> callFastApiCloudBrain(cfg, systemPrompt, userPrompt)
            "openai" -> {
                if (cfg.openAiApiKey.isBlank() && hasCustomFastApi) {
                    callFastApiCloudBrain(cfg, systemPrompt, userPrompt)
                } else {
                    callOpenAiCompatible(
                        endpoint = "https://api.openai.com/v1/chat/completions",
                        apiKey = cfg.openAiApiKey,
                        model = cfg.openAiModel.ifBlank { "gpt-4o-mini" },
                        systemPrompt = systemPrompt,
                        userPrompt = userPrompt
                    )
                }
            }
            "custom" -> {
                if ((cfg.customBaseUrl.isBlank() || cfg.customApiKey.isBlank()) && hasCustomFastApi) {
                    callFastApiCloudBrain(cfg, systemPrompt, userPrompt)
                } else {
                    val base = cfg.customBaseUrl.trimEnd('/')
                    val endpoint = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
                    callOpenAiCompatible(
                        endpoint = endpoint,
                        apiKey = cfg.customApiKey,
                        model = cfg.customModel.ifBlank { "llama-3.1-8b-instant" },
                        systemPrompt = systemPrompt,
                        userPrompt = userPrompt
                    )
                }
            }
            else -> {
                if (cfg.geminiApiKey.isBlank() && hasCustomFastApi) {
                    callFastApiCloudBrain(cfg, systemPrompt, userPrompt)
                } else {
                    callGemini(
                        apiKey = cfg.geminiApiKey,
                        model = cfg.geminiModel.ifBlank { "gemini-2.5-flash" },
                        systemPrompt = systemPrompt,
                        userPrompt = userPrompt
                    )
                }
            }
        }
    }

    private fun callFastApiCloudBrain(
        cfg: ApiAndPersonaConfig,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> {
        val base = cfg.fastApiServerUrl.trim().trimEnd('/')
        if (base.isBlank()) return Result.failure(IllegalStateException("FastAPI server URL missing"))
        return runCatching {
            val payload = JSONObject().apply {
                put("user_id", cfg.userName.ifBlank { "default" })
                put("message", userPrompt)
                put("system_context", systemPrompt)
                put("expert_mode", cfg.expertMode)
                put("language", cfg.sttLanguage)
                if (cfg.geminiApiKey.isNotBlank()) put("gemini_api_key", cfg.geminiApiKey)
            }
            val req = Request.Builder()
                .url("$base/chat")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw RuntimeException("FastAPI HTTP ${resp.code}: ${raw.take(200)}")
                }
                val text = JSONObject(raw).optString("reply", "").trim()
                if (text.isBlank()) throw RuntimeException("Empty FastAPI reply")
                HumanPersonaPrompt.sanitizeHumanOutput(text)
            }
        }
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> {
        if (apiKey.isBlank()) return Result.failure(IllegalStateException("Gemini API key missing"))
        return runCatching {
            val payload = JSONObject().apply {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt))))
                put("contents", JSONArray().put(JSONObject().apply {
                    put("role", "user")
                    put("parts", JSONArray().put(JSONObject().put("text", userPrompt)))
                }))
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.65)
                    put("maxOutputTokens", 1400)
                })
            }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
            val req = Request.Builder()
                .url(url)
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw RuntimeException("Gemini HTTP ${resp.code}: ${raw.take(220)}")
                }
                val root = JSONObject(raw)
                val text = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text", "")
                    .orEmpty()
                if (text.isBlank()) throw RuntimeException("Empty Gemini response")
                HumanPersonaPrompt.sanitizeHumanOutput(text)
            }
        }
    }

    private fun callOpenAiCompatible(
        endpoint: String,
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String
    ): Result<String> {
        if (apiKey.isBlank() || endpoint.isBlank()) {
            return Result.failure(IllegalStateException("OpenAI/Custom endpoint or API key missing"))
        }
        return runCatching {
            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", systemPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            }
            val payload = JSONObject().apply {
                put("model", model)
                put("messages", messages)
                put("temperature", 0.65)
                put("max_tokens", 1200)
            }
            val req = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw RuntimeException("Cloud API HTTP ${resp.code}: ${raw.take(220)}")
                }
                val text = JSONObject(raw)
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content", "")
                    .orEmpty()
                if (text.isBlank()) throw RuntimeException("Empty Cloud response")
                HumanPersonaPrompt.sanitizeHumanOutput(text)
            }
        }
    }
}
