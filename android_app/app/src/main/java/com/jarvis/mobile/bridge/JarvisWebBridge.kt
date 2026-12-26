package com.jarvis.mobile.bridge

import android.webkit.JavascriptInterface
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.automation.JarvisAccessibilityEngine
import com.jarvis.mobile.automation.MacroEngine
import com.jarvis.mobile.automation.PhishingGuard
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.model.BrainMode
import com.jarvis.mobile.nativecore.JarvisNativeEngine
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Typed JSON bridge exposed as window.JarvisBridge inside the embedded AI OS Suite WebView.
 */
class JarvisWebBridge(
    private val activity: MainActivity,
    private val runtime: JarvisRuntime
) {

    @JavascriptInterface
    fun openStreamlitUrl(url: String) {
        activity.openExternalStreamlit(url)
    }

    @JavascriptInterface
    fun openOfflineCompanion() {
        activity.openOfflineUi()
    }

    @JavascriptInterface
    fun getFullStateJson(): String {
        val cfg = runtime.db.getConfig()
        val health = runtime.deviceController.getDeviceHealth()
        val nativeTel = JarvisNativeEngine.readTelemetry()
        val perms = activity.collectPermissionStatesJson()

        val root = JSONObject()
        root.put("config", JSONObject().apply {
            put("userName", cfg.userName)
            put("brainMode", cfg.brainMode)
            put("expertMode", cfg.expertMode)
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
            put("autoAttendCalls", cfg.autoAttendCalls)
            put("whatsAppAutoPilot", cfg.whatsAppAutoPilot)
            put("phishingGuardEnabled", cfg.phishingGuardEnabled)
            put("secretSosPhrase", cfg.secretSosPhrase)
            put("sosRecordingSeconds", cfg.sosRecordingSeconds)
            put("proactiveLowBatteryPct", cfg.proactiveLowBatteryPct)
            put("pcBridgeWsUrl", cfg.pcBridgeWsUrl)
            put("streamlitUrl", cfg.streamlitUrl)
            put("dailyRoutineSummary", cfg.dailyRoutineSummary)
        })

        root.put("engines", JSONObject().apply {
            put("isOnline", runtime.cloudAi.isOnline())
            put("hasCloudKey", runtime.cloudAi.hasConfiguredKey(cfg))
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
            put("pcBridgeConnected", runtime.pcBridge.isConnected)
            put("nativeCppActive", nativeTel.nativeLoaded)
        })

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
        })

        root.put("permissions", perms)

        val memArr = JSONArray()
        runtime.db.listMemories(limit = 50).forEach { m ->
            memArr.put(JSONObject().apply {
                put("id", m.id)
                put("category", m.category)
                put("key", m.factKey)
                put("value", m.factValue)
                put("source", m.source)
                put("ts", m.timestampMs)
            })
        }
        root.put("memories", memArr)

        val vipArr = JSONArray()
        runtime.db.listVipContacts().forEach { v ->
            vipArr.put(JSONObject().apply {
                put("id", v.id)
                put("name", v.name)
                put("phone", v.phone)
                put("relationship", v.relationship)
                put("tone", v.preferredTone)
                put("notifyUrgent", v.notifyUrgent)
            })
        }
        root.put("vips", vipArr)

        val macroArr = JSONArray()
        runtime.db.listMacros().forEach { mc ->
            macroArr.put(JSONObject().apply {
                put("id", mc.id)
                put("trigger", mc.triggerPhrase)
                put("description", mc.description)
                put("actionsJson", mc.actionsJson)
                put("enabled", mc.enabled)
            })
        }
        root.put("macros", macroArr)

        val callsArr = JSONArray()
        runtime.db.listCallLogs(20).forEach { c ->
            callsArr.put(JSONObject().apply {
                put("id", c.id)
                put("caller", c.callerName)
                put("phone", c.phoneNumber)
                put("relationship", c.relationship)
                put("action", c.actionTaken)
                put("summary", c.summary)
                put("urgent", c.urgent)
                put("ts", c.timestampMs)
            })
        }
        root.put("callLogs", callsArr)

        val secArr = JSONArray()
        runtime.db.listSecurityEvents(25).forEach { s ->
            secArr.put(JSONObject().apply {
                put("id", s.id)
                put("type", s.eventType)
                put("detail", s.detail)
                put("severity", s.severity)
                put("ts", s.timestampMs)
            })
        }
        root.put("securityLogs", secArr)

        val docArr = JSONArray()
        runtime.db.listDocuments(15).forEach { d ->
            docArr.put(JSONObject().apply {
                put("id", d.id)
                put("title", d.title)
                put("mime", d.mimeType)
                put("summary", d.summary)
                put("chunks", d.chunkCount)
            })
        }
        root.put("documents", docArr)

        val chatArr = JSONArray()
        runtime.db.listChatHistory(30).forEach { ch ->
            chatArr.put(JSONObject().apply {
                put("role", ch.role)
                put("content", ch.content)
                put("engine", ch.engine)
                put("mode", ch.mode)
            })
        }
        root.put("chats", chatArr)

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
                autoAttendCalls = o.optBoolean("autoAttendCalls", prev.autoAttendCalls),
                whatsAppAutoPilot = o.optBoolean("whatsAppAutoPilot", prev.whatsAppAutoPilot),
                phishingGuardEnabled = o.optBoolean("phishingGuardEnabled", prev.phishingGuardEnabled),
                secretSosPhrase = o.optString("secretSosPhrase", prev.secretSosPhrase),
                proactiveLowBatteryPct = o.optInt("proactiveLowBatteryPct", prev.proactiveLowBatteryPct),
                pcBridgeWsUrl = o.optString("pcBridgeWsUrl", prev.pcBridgeWsUrl),
                streamlitUrl = o.optString("streamlitUrl", prev.streamlitUrl),
                dailyRoutineSummary = o.optString("dailyRoutineSummary", prev.dailyRoutineSummary)
            )
            runtime.db.saveConfig(updated)
            activity.runOnUiThread { activity.syncNativeContinuousSwitch() }
            "Saved settings cleanly"
        }.getOrElse { "Settings error: ${it.message}" }
    }

    @JavascriptInterface
    fun setContinuousHandsFree(enable: Boolean) {
        val prev = runtime.db.getConfig()
        runtime.db.saveConfig(prev.copy(continuousHandsFree = enable))
        activity.runOnUiThread { activity.syncNativeContinuousSwitch() }
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun warmupOfflineLlm() {
        runtime.scope.launch {
            runtime.emitUi("brain_progress", JSONObject().put("status", "Initializing offline Qwen GGUF model...").toString())
            val res = runtime.localLlm.ensureBundledModelLoaded { msg ->
                runtime.emitUi("brain_progress", JSONObject().put("status", msg).toString())
            }
            val statusMsg = res.fold(
                onSuccess = { "Offline GGUF Ready: $it" },
                onFailure = { "Offline GGUF Note: ${it.message}" }
            )
            runtime.emitUi("toast", JSONObject().put("message", statusMsg).toString())
            runtime.emitUi("state_refresh", "{}")
        }
    }

    @JavascriptInterface
    fun pickCustomGgufModel() {
        activity.launchCustomGgufPicker()
    }

    @JavascriptInterface
    fun askBrain(prompt: String, modeOverride: String, multiAgent: Boolean, speakReply: Boolean) {
        runtime.scope.launch {
            val mode = when (modeOverride.lowercase()) {
                "offline" -> BrainMode.OFFLINE
                "online" -> BrainMode.ONLINE
                "auto" -> BrainMode.AUTO
                else -> null
            }
            runtime.handleCommandOrChat(
                input = prompt,
                speakReply = speakReply,
                fromVoice = false,
                multiAgent = multiAgent,
                overrideMode = mode
            )
        }
    }

    @JavascriptInterface
    fun stopVoiceAndGeneration() {
        runtime.stopAllVoiceOutput()
    }

    @JavascriptInterface
    fun toggleListening() {
        activity.ensureMicThenToggleListen()
    }

    @JavascriptInterface
    fun clearChat() {
        runtime.db.clearChatHistory()
        runtime.emitUi("state_refresh", "{}")
    }

    @JavascriptInterface
    fun startVoiceSampleRecording() {
        activity.startMyVoiceSampleRecording()
    }

    @JavascriptInterface
    fun stopVoiceSampleRecording() {
        runtime.offlineVoice.stopSampleRecording()
    }

    @JavascriptInterface
    fun uploadVoiceSampleFile() {
        activity.launchVoiceSamplePicker()
    }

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
        val path = runtime.db.getVoiceSamplePath()
        val file = path?.let { File(it) }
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
    fun speakTestPhrase(text: String) {
        runtime.speakHuman(text)
    }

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
    fun pickDocumentForBrain() {
        activity.launchDocumentPicker()
    }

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
            if (speakOut && res.isSuccess) runtime.speakHuman(out)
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
            put("suspicious", report.isSuspicious)
            put("riskScore", report.riskScore)
            put("reasons", JSONArray(report.reasons))
        }.toString()
    }

    @JavascriptInterface
    fun triggerSosNow(): String {
        val msg = runtime.sosManager.triggerSilentSos("Manual HUD SOS button")
        runtime.emitUi("state_refresh", "{}")
        return msg
    }

    @JavascriptInterface
    fun setFloatingOrbEnabled(enable: Boolean): String {
        return activity.setOsDaemonOrb(enable)
    }

    @JavascriptInterface
    fun openCameraVision() {
        activity.launchCameraVision()
    }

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
    fun exportEncryptedBackup(passphrase: String) {
        activity.launchEncryptedBackupExport(passphrase)
    }

    @JavascriptInterface
    fun importEncryptedBackup(passphrase: String) {
        activity.launchEncryptedBackupImport(passphrase)
    }

    @JavascriptInterface
    fun requestPermissionAction(kind: String) {
        activity.handlePermissionAction(kind)
    }
}
