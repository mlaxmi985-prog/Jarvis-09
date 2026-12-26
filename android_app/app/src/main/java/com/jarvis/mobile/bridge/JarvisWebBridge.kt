package com.jarvis.mobile.bridge

import android.webkit.JavascriptInterface
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.agents.CustomSkillEngine
import com.jarvis.mobile.agents.OsMode
import com.jarvis.mobile.automation.JarvisAccessibilityEngine
import com.jarvis.mobile.automation.MacroEngine
import com.jarvis.mobile.automation.PhishingGuard
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.core.SecondBrainFts
import com.jarvis.mobile.cyberlab.DefensiveCryptoAudit
import com.jarvis.mobile.cyberlab.LocalOwaspSandboxServer
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.ironshield.MalwareApkScanner
import com.jarvis.mobile.ironshield.SpywareNetworkAuditor
import com.jarvis.mobile.ironshield.JarvisVpnFirewall
import com.jarvis.mobile.model.BrainMode
import com.jarvis.mobile.nativecore.JarvisNativeEngine
import com.jarvis.mobile.nativecore.JarvisRustEngine
import com.jarvis.mobile.stability.CrashProofManager
import com.jarvis.mobile.stability.GitHubOtaUpdater
import com.jarvis.mobile.stability.ThermalBatteryGuard
import com.jarvis.mobile.storage.UnlimitedStorageManager
import com.jarvis.mobile.videostudio.JarvisVideoStudioEngine
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Typed JSON bridge exposed as window.JarvisBridge inside the embedded Omega-Prime Ultimate Suite WebView.
 */
class JarvisWebBridge(
    private val activity: MainActivity,
    private val runtime: JarvisRuntime
) {

    @JavascriptInterface
    fun openStreamlitUrl(url: String) = activity.openExternalStreamlit(url)

    @JavascriptInterface
    fun openOfflineCompanion() = activity.openOfflineUi()

    @JavascriptInterface
    fun getFullStateJson(): String {
        val cfg = runtime.db.getConfig()
        val health = runtime.deviceController.getDeviceHealth()
        val nativeTel = JarvisNativeEngine.readTelemetry()
        val perms = activity.collectPermissionStatesJson()
        val radar = runCatching { runtime.radarEngine.getHardwareRadarJson() }.getOrDefault(JSONObject())
        val safety = runtime.computeSafetyReportSnapshot()
        val powerGuard = ThermalBatteryGuard.evaluatePowerProfile(
            health.batteryPct,
            health.isCharging,
            radar.optDouble("batteryTempC", 30.0),
            cfg.thermalLowPowerAuto
        )
        val decoy = cfg.decoyGuestMode

        val root = JSONObject()
        root.put("config", JSONObject().apply {
            put("userName", if (decoy) "Guest" else cfg.userName)
            put("brainMode", cfg.brainMode)
            put("expertMode", cfg.expertMode)
            put("osMode", cfg.osMode)
            put("activeProtocol", cfg.activeProtocol)
            put("voiceAccent", cfg.voiceAccent)
            put("onlineProvider", cfg.onlineProvider)
            put("fastApiServerUrl", cfg.fastApiServerUrl)
            put("geminiApiKey", cfg.geminiApiKey)
            put("geminiModel", cfg.geminiModel)
            put("openAiApiKey", cfg.openAiApiKey)
            put("openAiModel", cfg.openAiModel)
            put("customBaseUrl", cfg.customBaseUrl)
            put("customApiKey", cfg.customApiKey)
            put("customModel", cfg.customModel)
            put("webSearchEnabled", cfg.webSearchEnabled)
            put("voiceProvider", cfg.voiceProvider)
            put("elevenLabsApiKey", cfg.elevenLabsApiKey)
            put("elevenLabsVoiceId", cfg.elevenLabsVoiceId)
            put("xttsEndpointUrl", cfg.xttsEndpointUrl)
            put("sttLanguage", cfg.sttLanguage)
            put("continuousHandsFree", cfg.continuousHandsFree)
            put("bargeInEnabled", cfg.bargeInEnabled)
            put("biometricLockEnabled", cfg.biometricLockEnabled)
            put("biometricThreshold", cfg.biometricThreshold.toDouble())
            put("decoyGuestMode", cfg.decoyGuestMode)
            put("deskHudMode", cfg.deskHudMode)
            put("liveSubtitleOverlay", cfg.liveSubtitleOverlay)
            put("autoAttendCalls", cfg.autoAttendCalls)
            put("whatsAppAutoPilot", cfg.whatsAppAutoPilot)
            put("phishingGuardEnabled", cfg.phishingGuardEnabled)
            put("dnsFirewallEnabled", cfg.dnsFirewallEnabled)
            put("thermalLowPowerAuto", cfg.thermalLowPowerAuto)
            put("otaAutoCheck", cfg.otaAutoCheck)
            put("secretSosPhrase", cfg.secretSosPhrase)
            put("sosRecordingSeconds", cfg.sosRecordingSeconds)
            put("proactiveLowBatteryPct", cfg.proactiveLowBatteryPct)
            put("pcBridgeWsUrl", cfg.pcBridgeWsUrl)
            put("streamlitUrl", cfg.streamlitUrl)
            put("smartHomeBridgeUrl", cfg.smartHomeBridgeUrl)
            put("geofenceHomeSsid", cfg.geofenceHomeSsid)
            put("dailyRoutineSummary", if (decoy) "" else cfg.dailyRoutineSummary)
        })

        root.put("engines", JSONObject().apply {
            put("isOnline", runtime.cloudAi.isOnline())
            put("networkLabel", runtime.cloudAi.getNetworkStatusLabel())
            put("hasCloudKey", runtime.cloudAi.hasConfiguredKey(cfg))
            put("hasGeminiKey", cfg.geminiApiKey.isNotBlank())
            put("hasOpenAiKey", cfg.openAiApiKey.isNotBlank())
            put("hasCustomKey", cfg.customApiKey.isNotBlank())
            put("hasElevenLabsKey", cfg.elevenLabsApiKey.isNotBlank())
            put("hasBundledGguf", runtime.localLlm.hasBundledModelAsset())
            put("llmLoaded", runtime.localLlm.isModelLoaded)
            put("llmLoading", runtime.localLlm.isModelLoading)
            put("llmModelName", runtime.localLlm.loadedModelName)
            put("hasBundledSherpaStt", runtime.offlineVoice.hasBundledSherpaStt())
            put("sherpaSttReady", runtime.offlineVoice.isSherpaSttReadyInRam())
            put("activeSttMode", runtime.offlineVoice.activeSttMode)
            put("hasBundledSherpa", runtime.offlineVoice.hasBundledSherpaTts())
            put("isListening", runtime.offlineVoice.isListening)
            put("isSpeaking", runtime.offlineVoice.isSpeaking || runtime.cloudVoice.isSpeaking)
            put("biometricsEnrolled", runtime.biometrics.isOwnerEnrolled())
            put("voiceSampleSaved", runtime.db.getVoiceSamplePath()?.let { File(it).exists() } ?: false)
            put("noiseSuppressedMic", runtime.offlineVoice.lastRecordingNoiseSuppressed)
            put("pcBridgeConnected", runtime.pcBridge.isConnected)
            put("nativeCppActive", nativeTel.nativeLoaded)
            put("rustLibLoaded", JarvisRustEngine.isRustLibLoaded)
            put("owaspLabRunning", runtime.owaspLab.isRunning)
            put("dnsFirewallRunning", JarvisVpnFirewall.isRunning)
            put("dnsBlockedCount", JarvisVpnFirewall.blockedCount)
            put("safeModeActive", CrashProofManager.isSafeModeActive(activity.applicationContext))
            put("thermalLowPower", powerGuard.lowPowerMode)
            put("thermalReason", powerGuard.reasonHi)
            put("survivalBeaconActive", runtime.survivalEngine.isBeaconActive)
            put("moodLabel", runtime.latestEmotion.mood.labelHi)
            put("moodHex", runtime.latestEmotion.mood.orbHex)
        })

        root.put("safetyReport", JSONObject().apply {
            put("score", safety.score)
            put("gradeLabel", safety.gradeLabel)
            put("crimsonAlert", safety.crimsonAlert)
            put("findings", JSONArray(safety.findings))
        })

        root.put("storageStats", UnlimitedStorageManager.readDashboardJson(activity.applicationContext))

        root.put("health", JSONObject().apply {
            put("batteryPct", health.batteryPct)
            put("isCharging", health.isCharging)
            put("cpuPct", nativeTel.cpuPct)
            put("ramAvailMb", if (nativeTel.ramAvailMb > 0) nativeTel.ramAvailMb else health.ramAvailMb)
            put("ramTotalMb", if (nativeTel.ramTotalMb > 0) nativeTel.ramTotalMb else health.ramTotalMb)
            put("storageFreeGb", health.storageFreeGb)
            put("speedKmh", runtime.latestSpeedKmh.toDouble())
            put("latestOcr", runtime.latestVisionOcr)
            put("latestLabels", runtime.latestVisionLabels)
            put("latestCallSummary", runtime.activeCallTakeoverSummary)
            put("batteryTempC", radar.optDouble("batteryTempC", 30.0))
            put("compassDeg", radar.optInt("compassDeg", 0))
            put("compassCardinal", radar.optString("compassCardinal", "N"))
            put("currentMa", radar.optInt("currentMa", 0))
        })

        root.put("permissions", perms)

        val memArr = JSONArray()
        if (!decoy) {
            runtime.db.listMemories(limit = 50).forEach { m ->
                memArr.put(JSONObject().apply {
                    put("id", m.id); put("category", m.category); put("key", m.factKey); put("value", m.factValue)
                })
            }
        }
        root.put("memories", memArr)

        val vipArr = JSONArray()
        runtime.db.listVipContacts().forEach { v ->
            vipArr.put(JSONObject().apply {
                put("id", v.id); put("name", v.name); put("phone", v.phone)
                put("relationship", v.relationship); put("tone", v.preferredTone); put("notifyUrgent", v.notifyUrgent)
            })
        }
        root.put("vips", vipArr)

        val macroArr = JSONArray()
        runtime.db.listMacros().forEach { mc ->
            macroArr.put(JSONObject().apply {
                put("id", mc.id); put("trigger", mc.triggerPhrase); put("description", mc.description)
                put("actionsJson", mc.actionsJson); put("enabled", mc.enabled)
            })
        }
        root.put("macros", macroArr)

        val skillArr = JSONArray()
        runtime.db.listCustomSkills().forEach { sk ->
            skillArr.put(JSONObject().apply {
                put("id", sk.id); put("trigger", sk.triggerPhrase); put("actionsJson", sk.actionsJson)
                put("usageCount", sk.usageCount)
            })
        }
        root.put("customSkills", skillArr)

        val noteArr = JSONArray()
        if (!decoy) {
            runtime.db.listVaultNotes(30).forEach { n ->
                noteArr.put(JSONObject().apply {
                    put("id", n.id); put("category", n.category); put("title", n.title); put("content", n.content); put("tags", n.tags)
                })
            }
        }
        root.put("vaultNotes", noteArr)

        val upiArr = JSONArray()
        var totalCredit = 0.0
        var totalDebit = 0.0
        runtime.db.listUpiTransactions(25).forEach { u ->
            if (u.kind == "credit") totalCredit += u.amount else totalDebit += u.amount
            upiArr.put(JSONObject().apply {
                put("id", u.id); put("kind", u.kind); put("amount", u.amount)
                put("merchant", u.merchant); put("category", u.category)
            })
        }
        root.put("upiLedger", upiArr)
        root.put("upiTotals", JSONObject().put("credit", totalCredit).put("debit", totalDebit))

        val totalXp = runtime.db.getTotalCyberXp()
        root.put("cyberXp", totalXp)
        root.put("cyberRank", LocalOwaspSandboxServer.computeRankTitle(totalXp))

        val videoArr = JSONArray()
        runtime.db.listVideoProjects().forEach { vp ->
            videoArr.put(JSONObject().apply {
                put("id", vp.id); put("title", vp.title); put("topic", vp.topic)
                put("mp4Path", vp.mp4Path); put("scriptJson", vp.scriptJson)
            })
        }
        root.put("videoProjects", videoArr)

        val callsArr = JSONArray()
        runtime.db.listCallLogs(20).forEach { c ->
            callsArr.put(JSONObject().apply {
                put("id", c.id); put("caller", c.callerName); put("phone", c.phoneNumber)
                put("relationship", c.relationship); put("action", c.actionTaken); put("summary", c.summary); put("urgent", c.urgent)
            })
        }
        root.put("callLogs", callsArr)

        val secArr = JSONArray()
        runtime.db.listSecurityEvents(25).forEach { s ->
            secArr.put(JSONObject().apply {
                put("id", s.id); put("type", s.eventType); put("detail", s.detail); put("severity", s.severity)
            })
        }
        root.put("securityLogs", secArr)

        val docArr = JSONArray()
        runtime.db.listDocuments(15).forEach { d ->
            docArr.put(JSONObject().apply {
                put("id", d.id); put("title", d.title); put("mime", d.mimeType); put("summary", d.summary); put("chunks", d.chunkCount)
            })
        }
        root.put("documents", docArr)

        val chatArr = JSONArray()
        if (!decoy) {
            runtime.db.listChatHistory(30).forEach { ch ->
                chatArr.put(JSONObject().apply {
                    put("role", ch.role); put("content", ch.content); put("engine", ch.engine); put("mode", ch.mode)
                })
            }
        }
        root.put("chats", chatArr)

        val bibleArr = JSONArray()
        runtime.db.listCharacterBibles().forEach { b ->
            bibleArr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("name", b.name)
                    .put("visualPrompt", b.visualPrompt)
                    .put("stylePrompt", b.stylePrompt)
                    .put("locked", b.locked)
            )
        }
        root.put("characterBibles", bibleArr)

        val scanArr = JSONArray()
        runtime.db.listMalwareScanResults(100).forEach { s ->
            scanArr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("packageName", s.packageName)
                    .put("appName", s.appName)
                    .put("sha256", s.sha256)
                    .put("riskScore", s.riskScore)
                    .put("riskReasons", s.riskReasons)
                    .put("isSideloaded", s.isSideloaded)
                    .put("scannedAtMs", s.scannedAtMs)
            )
        }
        root.put("malwareScans", scanArr)

        val domainArr = JSONArray()
        runtime.db.listBlockedDomains().forEach { d ->
            domainArr.put(
                JSONObject()
                    .put("id", d.id)
                    .put("domain", d.domain)
                    .put("category", d.category)
                    .put("hitCount", d.hitCount)
            )
        }
        root.put("blockedDomains", domainArr)

        return root.toString()
    }

    @JavascriptInterface
    fun saveConfigJson(jsonStr: String): String {
        return runCatching {
            val o = JSONObject(jsonStr)
            val prev = runtime.db.getConfig()
            val updated = prev.copy(
                userName = o.optString("userName", prev.userName),
                brainMode = o.optString("brainMode", prev.brainMode),
                expertMode = o.optString("expertMode", prev.expertMode),
                osMode = o.optString("osMode", prev.osMode),
                activeProtocol = o.optString("activeProtocol", prev.activeProtocol),
                voiceAccent = o.optString("voiceAccent", prev.voiceAccent),
                onlineProvider = o.optString("onlineProvider", prev.onlineProvider),
                fastApiServerUrl = o.optString("fastApiServerUrl", prev.fastApiServerUrl),
                geminiApiKey = o.optString("geminiApiKey", prev.geminiApiKey),
                geminiModel = o.optString("geminiModel", prev.geminiModel),
                openAiApiKey = o.optString("openAiApiKey", prev.openAiApiKey),
                openAiModel = o.optString("openAiModel", prev.openAiModel),
                customBaseUrl = o.optString("customBaseUrl", prev.customBaseUrl),
                customApiKey = o.optString("customApiKey", prev.customApiKey),
                customModel = o.optString("customModel", prev.customModel),
                webSearchEnabled = o.optBoolean("webSearchEnabled", prev.webSearchEnabled),
                voiceProvider = o.optString("voiceProvider", prev.voiceProvider),
                elevenLabsApiKey = o.optString("elevenLabsApiKey", prev.elevenLabsApiKey),
                elevenLabsVoiceId = o.optString("elevenLabsVoiceId", prev.elevenLabsVoiceId),
                xttsEndpointUrl = o.optString("xttsEndpointUrl", prev.xttsEndpointUrl),
                sttLanguage = o.optString("sttLanguage", prev.sttLanguage),
                continuousHandsFree = o.optBoolean("continuousHandsFree", prev.continuousHandsFree),
                bargeInEnabled = o.optBoolean("bargeInEnabled", prev.bargeInEnabled),
                biometricLockEnabled = o.optBoolean("biometricLockEnabled", prev.biometricLockEnabled),
                biometricThreshold = o.optDouble("biometricThreshold", prev.biometricThreshold.toDouble()).toFloat(),
                decoyGuestMode = o.optBoolean("decoyGuestMode", prev.decoyGuestMode),
                deskHudMode = o.optBoolean("deskHudMode", prev.deskHudMode),
                liveSubtitleOverlay = o.optBoolean("liveSubtitleOverlay", prev.liveSubtitleOverlay),
                autoAttendCalls = o.optBoolean("autoAttendCalls", prev.autoAttendCalls),
                whatsAppAutoPilot = o.optBoolean("whatsAppAutoPilot", prev.whatsAppAutoPilot),
                phishingGuardEnabled = o.optBoolean("phishingGuardEnabled", prev.phishingGuardEnabled),
                dnsFirewallEnabled = o.optBoolean("dnsFirewallEnabled", prev.dnsFirewallEnabled),
                thermalLowPowerAuto = o.optBoolean("thermalLowPowerAuto", prev.thermalLowPowerAuto),
                otaAutoCheck = o.optBoolean("otaAutoCheck", prev.otaAutoCheck),
                secretSosPhrase = o.optString("secretSosPhrase", prev.secretSosPhrase),
                proactiveLowBatteryPct = o.optInt("proactiveLowBatteryPct", prev.proactiveLowBatteryPct),
                pcBridgeWsUrl = o.optString("pcBridgeWsUrl", prev.pcBridgeWsUrl),
                streamlitUrl = o.optString("streamlitUrl", prev.streamlitUrl),
                smartHomeBridgeUrl = o.optString("smartHomeBridgeUrl", prev.smartHomeBridgeUrl),
                geofenceHomeSsid = o.optString("geofenceHomeSsid", prev.geofenceHomeSsid),
                dailyRoutineSummary = o.optString("dailyRoutineSummary", prev.dailyRoutineSummary)
            )
            runtime.db.saveConfig(updated)
            activity.runOnUiThread {
                activity.syncNativeContinuousSwitch()
                activity.syncOsModeAndDeskHud()
            }
            "Settings saved cleanly"
        }.getOrElse { "Settings error: ${it.message}" }
    }

    @JavascriptInterface
    fun setOsMode(modeId: String): String {
        val prev = runtime.db.getConfig()
        val mode = OsMode.fromId(modeId)
        val expertMap = when (mode) {
            OsMode.CODER -> "coding"
            OsMode.GUARDIAN -> "cybersecurity"
            OsMode.OS_CORE -> prev.expertMode
        }
        runtime.db.saveConfig(prev.copy(osMode = mode.id, expertMode = expertMap))
        activity.runOnUiThread { activity.syncOsModeAndDeskHud() }
        runtime.emitUi("state_refresh", "{}")
        return mode.summaryHi
    }

    @JavascriptInterface
    fun activateProtocol(protocol: String): String {
        val msg = runtime.survivalEngine.applyProtocol(protocol)
        activity.runOnUiThread { activity.syncOsModeAndDeskHud() }
        runtime.emitUi("state_refresh", "{}")
        return msg
    }

    @JavascriptInterface
    fun testVoiceAccent(accent: String) {
        val prev = runtime.db.getConfig()
        runtime.db.saveConfig(prev.copy(voiceAccent = accent))
        val phrase = when (accent) {
            "en-GB" -> "Good day, systems calibrated and standing by at your command."
            "en-IN" -> "Hello boss, Indian English voice calibration complete and ready."
            else -> "जी बॉस, असली भारतीय हिंदी आवाज़ बिल्कुल तैयार है। बताइए आज क्या काम करना है?"
        }
        runtime.speakHuman(phrase, allowContinuousResume = false)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun setContinuousHandsFree(enable: Boolean) {
        val prev = runtime.db.getConfig()
        runtime.db.saveConfig(prev.copy(continuousHandsFree = enable))
        activity.runOnUiThread { activity.syncNativeContinuousSwitch() }
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun toggleDeskHud(enable: Boolean) {
        val prev = runtime.db.getConfig()
        runtime.db.saveConfig(prev.copy(deskHudMode = enable))
        activity.runOnUiThread { activity.syncOsModeAndDeskHud() }
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun warmupOfflineLlm() {
        runtime.scope.launch {
            runtime.emitUi("brain_progress", JSONObject().put("status", "Initializing offline Qwen GGUF model...").toString())
            val res = runtime.localLlm.ensureBundledModelLoaded { msg ->
                runtime.emitUi("brain_progress", JSONObject().put("status", msg).toString())
            }
            val statusMsg = res.fold(onSuccess = { "Offline GGUF Ready: $it" }, onFailure = { "Offline GGUF Note: ${it.message}" })
            runtime.emitUi("toast", JSONObject().put("message", statusMsg).toString())
            runtime.emitUi("state_refresh", "{}")
        }
    }

    @JavascriptInterface
    fun pickCustomGgufModel() = activity.launchCustomGgufPicker()

    @JavascriptInterface
    fun askBrain(prompt: String, modeOverride: String, multiAgent: Boolean, speakReply: Boolean) {
        runtime.scope.launch {
            val mode = when (modeOverride.lowercase()) {
                "offline" -> BrainMode.OFFLINE
                "online" -> BrainMode.ONLINE
                "auto" -> BrainMode.AUTO
                else -> null
            }
            runtime.handleCommandOrChat(prompt, speakReply, false, multiAgent, mode)
        }
    }

    @JavascriptInterface
    fun runCouncilPrompt(question: String) {
        runtime.scope.launch {
            val out = runtime.councilEngine.runCouncil(question) { p ->
                runtime.emitUi("brain_progress", JSONObject().put("status", p).toString())
            }
            runtime.emitUi("chat_reply", JSONObject().put("text", out).put("engine", "Council(3-Persona)").toString())
            runtime.emitUi("state_refresh", "{}")
        }
    }

    @JavascriptInterface
    fun stopVoiceAndGeneration() = runtime.stopAllVoiceOutput()

    @JavascriptInterface
    fun toggleListening() = activity.ensureMicThenToggleListen()

    @JavascriptInterface
    fun clearChat() {
        runtime.db.clearChatHistory()
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun startVoiceSampleRecording() = activity.startMyVoiceSampleRecording()

    @JavascriptInterface
    fun stopVoiceSampleRecording() = runtime.offlineVoice.stopSampleRecording()

    @JavascriptInterface
    fun uploadVoiceSampleFile() = activity.launchVoiceSamplePicker()

    @JavascriptInterface
    fun enrollBiometricFromSavedSample(): String {
        val path = runtime.db.getVoiceSamplePath() ?: return "Record or upload your voice sample first."
        val res = runtime.biometrics.enrollFromWavFile(path)
        runtime.emitUi("state_refresh", "{}")
        return res.getOrElse { "Biometrics note: ${it.message}" }
    }

    @JavascriptInterface
    fun verifyBiometricLastSpoken(): String {
        val cfg = runtime.db.getConfig()
        val samples = runtime.offlineVoice.lastSpokenSamples
        if (samples.isEmpty()) return "Speak a short sentence via Mic first so I can compare voiceprint."
        val (ok, msg) = runtime.biometrics.verifyOwnerSamples(samples, 16000, cfg.biometricThreshold)
        return if (ok) "PASS: $msg" else "FAIL: $msg"
    }

    @JavascriptInterface
    fun clearBiometricVoiceprint() {
        runtime.biometrics.clearEnrollment()
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun cloneVoiceOnElevenLabs() {
        val cfg = runtime.db.getConfig()
        val file = runtime.db.getVoiceSamplePath()?.let { File(it) }
        if (file == null || !file.exists()) {
            runtime.emitUi("toast", JSONObject().put("message", "Record/upload WAV sample first.").put("error", true).toString())
            return
        }
        runtime.scope.launch {
            val res = runtime.cloudVoice.enrollElevenLabsVoice(cfg.elevenLabsApiKey, "${cfg.userName}_JarvisClone", file)
            res.onSuccess { newId ->
                runtime.db.saveConfig(cfg.copy(elevenLabsVoiceId = newId, voiceProvider = "elevenlabs"))
                runtime.emitUi("toast", JSONObject().put("message", "Cloned Voice ID saved: $newId").toString())
                runtime.emitUi("state_refresh", "{}")
            }.onFailure { err ->
                runtime.emitUi("toast", JSONObject().put("message", err.message ?: "Clone failed").put("error", true).toString())
            }
        }
    }

    @JavascriptInterface
    fun speakTestPhrase(text: String) = runtime.speakHuman(text, allowContinuousResume = false)

    @JavascriptInterface
    fun addMemoryFact(category: String, key: String, value: String) {
        runtime.db.addMemory(category, key, value, "manual")
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun deleteMemoryFact(id: Long) {
        runtime.db.deleteMemory(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun addVaultNote(title: String, content: String): String {
        val cat = SecondBrainFts.categorizeIdea("$title $content")
        runtime.db.addVaultNote(cat, title.ifBlank { content.take(36) }, content, cat)
        runtime.emitUi("state_refresh", "{}")
        return "Saved note under '$cat'"
    }

    @JavascriptInterface
    fun searchVaultNotes(query: String): String {
        if (runtime.db.getConfig().decoyGuestMode) return "[]"
        val hits = SecondBrainFts.rankFtsMatches(runtime.db.listVaultNotes(100), query, 20)
        val arr = JSONArray()
        hits.forEach { n ->
            arr.put(JSONObject().apply {
                put("id", n.id); put("category", n.category); put("title", n.title); put("content", n.content)
            })
        }
        return arr.toString()
    }

    @JavascriptInterface
    fun deleteVaultNote(id: Long) {
        runtime.db.deleteVaultNote(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun addCustomSkill(sentence: String): String {
        val parsed = CustomSkillEngine.parseNewSkillCommand(sentence)
            ?: return "Format: 'Naya skill banao: jab main coding boloon toh wifi settings aur youtube kholo'"
        runtime.db.upsertCustomSkill(parsed.triggerPhrase, parsed.actionsJson())
        runtime.emitUi("state_refresh", "{}")
        return "Saved custom skill '${parsed.triggerPhrase}'"
    }

    @JavascriptInterface
    fun deleteCustomSkill(id: Long) {
        runtime.db.deleteCustomSkill(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun upsertVipContact(name: String, phone: String, relationship: String, tone: String, notifyUrgent: Boolean) {
        runtime.db.upsertVipContact(name, phone, relationship, tone, notifyUrgent)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun deleteVipContact(id: Long) {
        runtime.db.deleteVipContact(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun pickDocumentForBrain() = activity.launchDocumentPicker()

    @JavascriptInterface
    fun deleteDocument(id: Long) {
        runtime.db.deleteDocument(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun translateText(text: String, src: String, dst: String, speakOut: Boolean) {
        runtime.scope.launch {
            val res = runtime.translator.translate(text, src, dst)
            val out = res.getOrElse { "Translation error: ${it.message}" }
            runtime.emitUi("translation_result", JSONObject().put("text", out).toString())
            if (speakOut && res.isSuccess) runtime.speakHuman(out, allowContinuousResume = false)
        }
    }

    @JavascriptInterface
    fun toggleFlashlight(): String = runtime.deviceController.toggleFlashlight().getOrElse { it.message ?: "Error" }

    @JavascriptInterface
    fun setBrightness(pct: Int): String = runtime.deviceController.setScreenBrightnessPercent(pct).getOrElse { it.message ?: "Need settings permission" }

    @JavascriptInterface
    fun openApp(query: String): String = runtime.deviceController.openAppByQuery(query).getOrElse { it.message ?: "App not found" }

    @JavascriptInterface
    fun setAlarm(hour: Int, minute: Int, msg: String): String = runtime.deviceController.setAlarm(hour, minute, msg).getOrElse { it.message ?: "Alarm error" }

    @JavascriptInterface
    fun runTermux(command: String): String = runtime.deviceController.runTermuxCommand(command).getOrElse { it.message ?: "Termux launch failed" }

    @JavascriptInterface
    fun captureScreenText(): String {
        val svc = JarvisAccessibilityEngine.currentInstance()
            ?: return "Accessibility Screen Reader is not enabled yet. Enable it under SETUP."
        return svc.captureCurrentScreenText().ifBlank { "No readable text found on foreground window." }
    }

    @JavascriptInterface
    fun saveVoiceMacroFromSentence(sentence: String): String {
        val parsed = MacroEngine.parseVoiceMacro(sentence)
            ?: return "Use format: 'When I say Work Mode, turn on Auto-Attend Calls, flashlight off, say Ready'"
        runtime.db.saveMacro(parsed.triggerPhrase, parsed.description, parsed.actionsJson, true)
        runtime.emitUi("state_refresh", "{}")
        return "Saved macro '${parsed.triggerPhrase}'"
    }

    @JavascriptInterface
    fun runMacroById(id: Long): String {
        val macro = runtime.db.listMacros().firstOrNull { it.id == id } ?: return "Macro not found"
        val res = runtime.deviceController.executeMacroActions(
            macro.actionsJson,
            onSpeak = { s -> runtime.speakHuman(s) },
            onOpenHud = { runtime.emitUi("switch_tab", JSONObject().put("tab", "hud").toString()) },
            onVoiceCommand = { cmd -> runtime.scope.launch { runtime.handleCommandOrChat(cmd, true, false) } }
        )
        return "Executed '${macro.triggerPhrase}': ${res.joinToString("; ")}"
    }

    @JavascriptInterface
    fun deleteMacro(id: Long) {
        runtime.db.deleteMacro(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun scanMessagePhishing(sender: String, body: String): String {
        val report = PhishingGuard.analyzeMessage(sender, body)
        return JSONObject().apply {
            put("suspicious", report.isSuspicious); put("riskScore", report.riskScore); put("reasons", JSONArray(report.reasons))
        }.toString()
    }

    @JavascriptInterface
    fun startOwaspSandbox(): String {
        val msg = runtime.owaspLab.start()
        runtime.emitUi("state_refresh", "{}")
        return msg
    }

    @JavascriptInterface
    fun stopOwaspSandbox(): String {
        runtime.owaspLab.stop()
        runtime.emitUi("state_refresh", "{}")
        return "OWASP Practice Lab stopped"
    }

    @JavascriptInterface
    fun submitCyberFlag(challengeId: String, submittedFlag: String): String {
        val (ok, xp) = LocalOwaspSandboxServer.evaluateFlag(challengeId, submittedFlag)
        if (!ok) return "Flag गलत है। http://127.0.0.1:8088 लैब में Secure Toggle आज़माएं।"
        val newTotal = runtime.db.getTotalCyberXp() + xp
        val rank = LocalOwaspSandboxServer.computeRankTitle(newTotal)
        runtime.db.recordCyberChallenge(challengeId, rank, xp)
        runtime.emitUi("state_refresh", "{}")
        return "शाबाश! +$xp XP मिले। नया रैंक: $rank"
    }

    @JavascriptInterface
    fun runCryptoTool(op: String, input: String, passphrase: String): String {
        return runCatching {
            when (op) {
                "sha256" -> com.jarvis.mobile.nativecore.JarvisRustEngine.sha256Bytes(input.toByteArray(Charsets.UTF_8))
                "md5" -> DefensiveCryptoAudit.md5Hex(input)
                "b64_enc" -> DefensiveCryptoAudit.base64Encode(input)
                "b64_dec" -> DefensiveCryptoAudit.base64Decode(input)
                "hex_enc" -> DefensiveCryptoAudit.toHex(input)
                "hex_dec" -> DefensiveCryptoAudit.fromHex(input)
                "aes_enc" -> com.jarvis.mobile.nativecore.JarvisRustEngine.aesEncryptText(input, passphrase)
                "aes_dec" -> com.jarvis.mobile.nativecore.JarvisRustEngine.aesDecryptText(input, passphrase)
                "jwt" -> DefensiveCryptoAudit.decodeJwt(input).toString(2)
                "entropy" -> DefensiveCryptoAudit.analyzePasswordEntropy(input).apply {
                    put("rustEntropyBits", com.jarvis.mobile.nativecore.JarvisRustEngine.passwordEntropyBits(input))
                    put("rustLibLoaded", com.jarvis.mobile.nativecore.JarvisRustEngine.isRustLibLoaded)
                }.toString(2)
                else -> "Unknown op"
            }
        }.getOrElse { "Tool note: ${it.message}" }
    }

    @JavascriptInterface
    fun auditInstalledAppsSecurity(): String =
        DefensiveCryptoAudit.auditInstalledApps(activity.applicationContext, 20).toString()

    @JavascriptInterface
    fun getRadarAndFocusJson(): String {
        val res = JSONObject()
        res.put("radar", runtime.radarEngine.getHardwareRadarJson())
        res.put("focus", runtime.radarEngine.getScreenTimeFocusJson())
        return res.toString()
    }

    @JavascriptInterface
    fun openUsageStatsSetup() = runtime.radarEngine.openUsageAccessSettings()

    @JavascriptInterface
    fun sendSmartHomeAction(payloadJson: String) {
        val url = runtime.db.getConfig().smartHomeBridgeUrl
        runtime.scope.launch {
            val res = runtime.radarEngine.sendSmartHomeCommand(url, payloadJson)
            runtime.emitUi("toast", JSONObject().put("message", res.getOrElse { it.message ?: "Smart home error" }).toString())
        }
    }

    @JavascriptInterface
    fun produceVideo3d(idea: String) {
        val cfg = runtime.db.getConfig()
        runtime.scope.launch {
            runtime.emitUi("brain_progress", JSONObject().put("status", "3D 9:16 स्क्रिप्ट और हिंदी ऑडियो बन रहा है...").toString())
            val radar = runtime.radarEngine.getHardwareRadarJson()
            val healthNow = runtime.deviceController.getDeviceHealth()
            val pGuard = com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(
                healthNow.batteryPct,
                healthNow.isCharging,
                radar.optDouble("batteryTempC", 30.0),
                cfg.thermalLowPowerAuto
            )
            val res = runtime.videoStudio.produceFull9x16Video(
                idea = idea,
                fastApiUrl = cfg.fastApiServerUrl,
                accent = cfg.voiceAccent,
                lowPower = pGuard.lowPowerMode,
                galleryClipOverrides = runtime.pendingGalleryClips.toMap()
            ) { prog ->
                runtime.emitUi("brain_progress", JSONObject().put("status", prog).toString())
            }
            res.onSuccess { v ->
                runtime.pendingGalleryClips.clear()
                runtime.db.addVideoProject(v.title, idea, JarvisVideoStudioEngine.serializeScenesJson(v.scenes), v.mp4File.absolutePath)
                runtime.emitUi("video_rendered", JSONObject().put("title", v.title).put("mp4Path", v.mp4File.absolutePath).put("savedGalleryUri", v.savedGalleryUri).toString())
                runtime.emitUi("toast", JSONObject().put("message", "MP4 Ready in Movies/JARVIS_Studio (${v.scenes.size} scenes)").toString())
                runtime.emitUi("state_refresh", "{}")
            }.onFailure { err ->
                val scenes = JarvisVideoStudioEngine.buildDefaultScenes(idea)
                runtime.db.addVideoProject(idea.take(40), idea, JarvisVideoStudioEngine.serializeScenesJson(scenes), "")
                runtime.emitUi("toast", JSONObject().put("message", "Script saved; MP4 note: ${err.message}").put("error", true).toString())
                runtime.emitUi("state_refresh", "{}")
            }
        }
    }

    @JavascriptInterface
    fun openOrShareVideo(path: String) = activity.shareOrPlayVideoPath(path)

    @JavascriptInterface
    fun toggleSurvivalBeacon(enable: Boolean): String {
        val msg = runtime.survivalEngine.toggleSurvivalBeacon(enable)
        runtime.emitUi("state_refresh", "{}")
        return msg
    }

    @JavascriptInterface
    fun triggerSosNow(): String {
        val msg = runtime.sosManager.triggerSilentSos("Manual HUD SOS button")
        runtime.emitUi("state_refresh", "{}")
        return msg
    }

    @JavascriptInterface
    fun setFloatingOrbEnabled(enable: Boolean): String = activity.setOsDaemonOrb(enable)

    @JavascriptInterface
    fun openCameraVision() = activity.launchCameraVision()

    @JavascriptInterface
    fun connectPcBridge(wsUrl: String) {
        val clean = wsUrl.trim()
        runtime.db.saveConfig(runtime.db.getConfig().copy(pcBridgeWsUrl = clean))
        runtime.pcBridge.connect(clean)
    }

    @JavascriptInterface
    fun disconnectPcBridge() {
        runtime.pcBridge.disconnect()
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun sendClipboardToPc(): String = runtime.pcBridge.sendClipboard().getOrElse { it.message ?: "Bridge error" }

    @JavascriptInterface
    fun exportEncryptedBackup(passphrase: String) = activity.launchEncryptedBackupExport(passphrase)

    @JavascriptInterface
    fun importEncryptedBackup(passphrase: String) = activity.launchEncryptedBackupImport(passphrase)

    @JavascriptInterface
    fun requestPermissionAction(kind: String) = activity.handlePermissionAction(kind)

    @JavascriptInterface
    fun pickGalleryClipForScene(sceneNum: Int) {
        activity.launchGalleryClipPicker(sceneNum)
    }

    @JavascriptInterface
    fun upsertCharacterBible(name: String, visualPrompt: String, stylePrompt: String, locked: Boolean) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        runtime.db.upsertCharacterBible(
            cleanName,
            visualPrompt.trim(),
            stylePrompt.trim(),
            locked
        )
        runtime.emitUi("toast", JSONObject().put("message", "Character Bible '$cleanName' saved & locked=$locked").toString())
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun deleteCharacterBible(id: Long) {
        runtime.db.deleteCharacterBible(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun toggleDnsFirewall(enable: Boolean) {
        activity.toggleVpnFirewall(enable)
    }

    @JavascriptInterface
    fun addBlockedDomain(domain: String) {
        val clean = domain.trim().lowercase()
        if (clean.isEmpty()) return
        runtime.db.upsertBlockedDomain(clean, "custom-blocked")
        runtime.emitUi("toast", JSONObject().put("message", "Blocked domain added: $clean").toString())
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun deleteBlockedDomain(id: Long) {
        runtime.db.deleteBlockedDomain(id)
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun runDeepMalwareScan() {
        runtime.scope.launch {
            runtime.emitUi("brain_progress", JSONObject().put("status", "Iron-Shield Deep APK & Spyware Scan चल रहा है...").toString())
            val results = com.jarvis.mobile.ironshield.MalwareApkScanner.scanAllInstalledNonSystemApps(
                activity.applicationContext,
                runtime.db,
                limit = 80
            )
            val flagged = results.count { it.riskScore >= 55 }
            val safety = runtime.computeSafetyReportSnapshot()
            runtime.db.addSecurityEvent(
                "DEEP_MALWARE_SCAN",
                "Scanned ${results.size} apps; flagged=$flagged; safetyScore=${safety.score}% (${safety.gradeLabel})",
                if (flagged > 0) "critical" else "info"
            )
            runtime.emitUi("threat_alert", JSONObject().put("active", safety.crimsonAlert).put("score", safety.score).toString())
            runtime.emitUi(
                "toast",
                JSONObject().put("message", "Scan complete: ${results.size} apps scanned, $flagged suspicious (Safety ${safety.score}%)").toString()
            )
            runtime.emitUi("state_refresh", "{}")
        }
    }

    @JavascriptInterface
    fun uninstallAppPackage(pkg: String) {
        val clean = pkg.trim()
        if (clean.isNotEmpty()) {
            com.jarvis.mobile.ironshield.MalwareApkScanner.launchUninstall(activity, clean)
        }
    }

    @JavascriptInterface
    fun clearTempRenderCache(): String {
        val (deleted, reclaimedMb) = com.jarvis.mobile.storage.UnlimitedStorageManager.clearTempRenderCache(activity.applicationContext)
        runtime.emitUi("toast", JSONObject().put("message", "Temp cache cleared: $deleted items ($reclaimedMb MB freed)").toString())
        runtime.emitUi("state_refresh", "{}")
        return JSONObject().put("deleted", deleted).put("reclaimedMb", reclaimedMb).toString()
    }

    @JavascriptInterface
    fun exitSafeModeAndRestart() {
        com.jarvis.mobile.stability.CrashProofManager.exitSafeMode(activity.applicationContext)
        activity.runOnUiThread { activity.recreate() }
    }

    @JavascriptInterface
    fun checkOtaUpdate() {
        runtime.scope.launch {
            val ver = runCatching {
                @Suppress("DEPRECATION")
                activity.packageManager.getPackageInfo(activity.packageName, 0).versionName ?: "1.0"
            }.getOrDefault("1.0")
            val res = com.jarvis.mobile.stability.GitHubOtaUpdater.checkForUpdates(ver)
            runtime.emitUi(
                "ota_result",
                JSONObject()
                    .put("currentVersion", res.currentVersion)
                    .put("latestTagOrBuild", res.latestTagOrBuild)
                    .put("updateAvailable", res.updateAvailable)
                    .put("downloadPageUrl", res.downloadPageUrl)
                    .put("summaryHi", res.summaryHi)
                    .toString()
            )
        }
    }

    @JavascriptInterface
    fun openOtaDownloadUrl(url: String) {
        activity.openExternalUrl(url)
    }

    @JavascriptInterface
    fun pickApiKeyFile() {
        activity.launchApiKeyFilePicker()
    }

    @JavascriptInterface
    fun importApiKeysText(rawContent: String): String {
        val res = com.jarvis.mobile.data.ApiKeyFileImporter.mergeIntoConfig(
            rawContent,
            runtime.db.getConfig()
        )
        return res.fold(
            onSuccess = { imported ->
                runtime.db.saveConfig(imported.updatedConfig)
                activity.syncOsModeAndDeskHud()
                runtime.emitUi(
                    "api_keys_imported",
                    JSONObject()
                        .put("summary", imported.summaryMessage)
                        .put("count", imported.updatedFields.size)
                        .toString()
                )
                runtime.emitUi("state_refresh", "{}")
                imported.summaryMessage
            },
            onFailure = { err ->
                "Import error: ${err.message}"
            }
        )
    }
}
