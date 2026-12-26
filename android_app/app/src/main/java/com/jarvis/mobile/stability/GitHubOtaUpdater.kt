package com.jarvis.mobile.stability

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class OtaUpdateStatus(
    val currentVersion: String,
    val latestTagOrBuild: String,
    val updateAvailable: Boolean,
    val downloadPageUrl: String,
    val summaryHi: String
)

/**
 * 1-Tap GitHub OTA Auto-Updater checking mlaxmi985-prog/Jarvis-09 GitHub Releases
 * and latest successful GitHub Actions APK builds cleanly.
 */
object GitHubOtaUpdater {

    private const val RELEASES_API = "https://api.github.com/repos/mlaxmi985-prog/Jarvis-09/releases/latest"
    private const val RUNS_API = "https://api.github.com/repos/mlaxmi985-prog/Jarvis-09/actions/runs?branch=main&status=success&per_page=1"
    private const val FALLBACK_ACTIONS_PAGE = "https://github.com/mlaxmi985-prog/Jarvis-09/actions"

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    suspend fun checkForUpdates(currentVersion: String): OtaUpdateStatus = withContext(Dispatchers.IO) {
        val relReq = Request.Builder()
            .url(RELEASES_API)
            .header("Accept", "application/vnd.github+json")
            .build()

        runCatching {
            http.newCall(relReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val tag = obj.optString("tag_name").ifBlank { obj.optString("name") }
                    val url = obj.optString("html_url", FALLBACK_ACTIONS_PAGE)
                    if (tag.isNotBlank()) {
                        val newer = isRemoteVersionNewer(currentVersion, tag)
                        val msg = if (newer) {
                            "जी बॉस, नया अपडेट $tag उपलब्ध है! 1-टैप से APK डाउनलोड करें।"
                        } else {
                            "जी बॉस, आपका JARVIS ($currentVersion) पहले से अप-टू-डेट है ($tag)।"
                        }
                        return@withContext OtaUpdateStatus(currentVersion, tag, newer, url, msg)
                    }
                }
            }
        }

        // Fallback to latest green GitHub Actions APK workflow run
        val runReq = Request.Builder()
            .url(RUNS_API)
            .header("Accept", "application/vnd.github+json")
            .build()
        return@withContext runCatching {
            http.newCall(runReq).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                val runs = JSONObject(resp.body?.string().orEmpty()).optJSONArray("workflow_runs") ?: JSONArray()
                if (runs.length() > 0) {
                    val top = runs.getJSONObject(0)
                    val runNum = top.optInt("run_number", 0)
                    val htmlUrl = top.optString("html_url", FALLBACK_ACTIONS_PAGE)
                    val sha = top.optString("head_sha", "").take(7)
                    OtaUpdateStatus(
                        currentVersion = currentVersion,
                        latestTagOrBuild = "CI #$runNum ($sha)",
                        updateAvailable = true,
                        downloadPageUrl = htmlUrl,
                        summaryHi = "नवीनतम ग्रीन APK बिल्ड CI #$runNum ($sha) तैयार है। खोलने के लिए डाउनलोड बटन दबाएं।"
                    )
                } else {
                    OtaUpdateStatus(
                        currentVersion, currentVersion, false, FALLBACK_ACTIONS_PAGE,
                        "अभी कोई नया OTA रिलीज़ नहीं मिला; Actions पेज पर बिल्ड देखें।"
                    )
                }
            }
        }.getOrElse { err ->
            OtaUpdateStatus(
                currentVersion, currentVersion, false, FALLBACK_ACTIONS_PAGE,
                "ऑफ़लाइन या GitHub जांच त्रुटि: ${err.message}"
            )
        }
    }

    fun isRemoteVersionNewer(localVer: String, remoteTag: String): Boolean {
        fun nums(s: String): List<Int> = Regex("""\d+""").findAll(s).mapNotNull { it.value.toIntOrNull() }.toList()
        val a = nums(localVer)
        val b = nums(remoteTag)
        val len = maxOf(a.size, b.size)
        for (i in 0 until len) {
            val av = a.getOrElse(i) { 0 }
            val bv = b.getOrElse(i) { 0 }
            if (bv > av) return true
            if (bv < av) return false
        }
        return false
    }
}
