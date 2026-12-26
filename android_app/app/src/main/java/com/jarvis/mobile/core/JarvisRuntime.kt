package com.jarvis.mobile.core

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.jarvis.mobile.JarvisApplication
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.agents.AutonomousAgentEngine
import com.jarvis.mobile.agents.CustomSkillEngine
import com.jarvis.mobile.agents.MultiAgentCouncilEngine
import com.jarvis.mobile.agents.OsMode
import com.jarvis.mobile.automation.DeviceAutomationEngine
import com.jarvis.mobile.automation.DeviceController
import com.jarvis.mobile.automation.JarvisAccessibilityEngine
import com.jarvis.mobile.automation.MacroEngine
import com.jarvis.mobile.automation.ParsedDeviceAction
import com.jarvis.mobile.automation.SosManager
import com.jarvis.mobile.bridge.PcSyncBridge
import com.jarvis.mobile.cyberlab.LocalOwaspSandboxServer
import com.jarvis.mobile.ironshield.DeviceSafetyScoreEngine
import com.jarvis.mobile.ironshield.JarvisVpnFirewall
import com.jarvis.mobile.ironshield.SafetyScoreReport
import com.jarvis.mobile.ironshield.SpywareNetworkAuditor
import com.jarvis.mobile.stability.ThermalBatteryGuard
import com.jarvis.mobile.data.BackupManager
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.docs.DocumentBrain
import com.jarvis.mobile.emotion.EmotionAnalysis
import com.jarvis.mobile.emotion.EmotionEngine
import com.jarvis.mobile.emotion.JarvisMood
import com.jarvis.mobile.llm.CloudAiEngine
import com.jarvis.mobile.llm.HybridBrainRouter
import com.jarvis.mobile.llm.LocalLlmEngine
import com.jarvis.mobile.model.BrainMode
import com.jarvis.mobile.translate.LiveTranslator
import com.jarvis.mobile.videostudio.JarvisVideoStudioEngine
import com.jarvis.mobile.voice.CloudVoiceEngine
import com.jarvis.mobile.voice.OfflineVoiceEngine
import com.jarvis.mobile.voice.VoiceBiometricsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Modular Omega-Prime Runtime Coordinator using lazy initialization so heavy subsystems
 * (VideoStudio, Council Agents, CyberLab Server, Sensor Radar, Iron-Shield) only allocate when invoked.
 */
class JarvisRuntime private constructor(private val appContext: Context) {

    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val db = JarvisDatabase(appContext)
    val localLlm = LocalLlmEngine(appContext)
    val cloudAi = CloudAiEngine(appContext)
    val docBrain = DocumentBrain(appContext, db)
    val brainRouter = HybridBrainRouter(db, localLlm, cloudAi, docBrain)
    val offlineVoice = OfflineVoiceEngine(appContext)
    val cloudVoice = CloudVoiceEngine(appContext)
    val biometrics = VoiceBiometricsManager(appContext, db)
    val deviceController = DeviceController(appContext, db)
    val sosManager = SosManager(appContext, db)
    val translator = LiveTranslator(brainRouter)

    // Lazy modular subsystems for fast boot and low baseline RAM
    val radarEngine: DeviceRadarEngine by lazy { DeviceRadarEngine(appContext) }
    val survivalEngine: SurvivalSecurityEngine by lazy { SurvivalSecurityEngine(appContext, db, deviceController) }
    val councilEngine: MultiAgentCouncilEngine by lazy { MultiAgentCouncilEngine(db, brainRouter, cloudAi, localLlm) }
    val owaspLab: LocalOwaspSandboxServer by lazy {
        LocalOwaspSandboxServer(8088) {
            val safety = computeSafetyReportSnapshot()
            val logsArr = JSONArray()
            db.listSecurityEvents(15).forEach { ev ->
                logsArr.put(JSONObject().put("type", ev.eventType).put("detail", ev.detail).put("severity", ev.severity))
            }
            JSONObject().apply {
                put("safetyScore", safety.score)
                put("safetyGrade", safety.gradeLabel)
                put("dnsFirewallRunning", JarvisVpnFirewall.isRunning)
                put("dnsBlockedCount", JarvisVpnFirewall.blockedCount)
                put("pcBridgeStatus", if (pcBridge.isConnected) "Connected" else "Standby")
                put("securityLogs", logsArr)
            }
        }
    }
    val videoStudio: JarvisVideoStudioEngine by lazy {
        JarvisVideoStudioEngine(appContext, db, offlineVoice, cloudVoice, cloudAi)
    }

    val pendingGalleryClips = ConcurrentHashMap<Int, android.net.Uri>()

    fun computeSafetyReportSnapshot(): SafetyScoreReport {
        val cfg = db.getConfig()
        val netAudit = runCatching { SpywareNetworkAuditor.auditDevice(appContext) }.getOrNull()
        val highRisk = db.listMalwareScanResults(100).count { it.riskScore >= 55 }
        return DeviceSafetyScoreEngine.computeSafetyScore(
            vpnFirewallActive = JarvisVpnFirewall.isRunning,
            phishingGuardEnabled = cfg.phishingGuardEnabled,
            biometricLockEnabled = cfg.biometricLockEnabled,
            highRiskAppsCount = highRisk,
            thirdPartyAccessibilityCount = netAudit?.thirdPartyAccessibilityServices?.size ?: 0,
            unexpectedProxyDetected = !netAudit?.unexpectedProxyHost.isNullOrBlank(),
            openPublicWifi = netAudit?.openOrUnsecuredWifiSuspected == true
        )
    }

    @Volatile
    var latestVisionOcr: String = ""

    @Volatile
    var latestVisionLabels: String = ""

    @Volatile
    var latestSpeedKmh: Float = 0f

    @Volatile
    var activeCallTakeoverSummary: String = ""

    @Volatile
    var manualVoiceStopRequested: Boolean = false

    @Volatile
    var preferAppLaunchOnNextVoice: Boolean = false

    @Volatile
    var latestOrbLevel: Int = 0

    @Volatile
    var latestEmotion: EmotionAnalysis = EmotionAnalysis(JarvisMood.CALM_FRIENDLY, 75, "Baseline")

    @Volatile
    var overlayStatusCallback: ((status: String) -> Unit)? = null

    @Volatile
    var uiEventListener: ((event: String, jsonPayload: String) -> Unit)? = null

    val pcBridge: PcSyncBridge = PcSyncBridge(appContext) { kind, payload ->
        emitUi("pc_bridge_event", JSONObject().put("kind", kind).put("payload", payload).toString())
        if (kind == "command" && payload.isNotBlank()) {
            scope.launch { handleCommandOrChat(payload, speakReply = false, fromVoice = false) }
        }
    }

    fun prewarmVoiceEngines() {
        val cfg = db.getConfig()
        offlineVoice.prewarmAsync(cfg.voiceAccent)
    }

    fun emitUi(event: String, jsonPayload: String) {
        uiEventListener?.invoke(event, jsonPayload)
    }

    fun stopAllVoiceOutput() {
        manualVoiceStopRequested = true
        offlineVoice.stopSpeakingImmediate()
        cloudVoice.stopSpeakingImmediate()
        localLlm.stopGeneration()
        emitUi("speaking_state", JSONObject().put("speaking", false).toString())
        overlayStatusCallback?.invoke("Stopped")
    }

    fun speakHuman(text: String, allowContinuousResume: Boolean = true) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val cfg = db.getConfig()
        val emotion = latestEmotion
        val rate = emotion.accentModulatedRate(cfg.voiceAccent)
        val pitch = emotion.accentModulatedPitch(cfg.voiceAccent)
        val volScale = OfflineVoiceEngine.computeAdaptiveVolume(latestOrbLevel)

        scope.launch {
            emitUi("speaking_state", JSONObject().put("speaking", true).toString())
            val samplePath = db.getVoiceSamplePath()
            val sampleFile = samplePath?.let { File(it) }?.takeIf { it.exists() }
            val result = when (cfg.voiceProvider.lowercase()) {
                "elevenlabs", "xtts" -> {
                    val cRes = cloudVoice.speakCloned(cfg, clean, sampleFile)
                    if (cRes.isSuccess) cRes
                    else offlineVoice.speakOffline(clean, cfg.voiceAccent, rate, pitch, volScale)
                }
                else -> offlineVoice.speakOffline(clean, cfg.voiceAccent, rate, pitch, volScale)
            }
            emitUi(
                "speaking_state",
                JSONObject()
                    .put("speaking", false)
                    .put("engine", result.getOrElse { it.message ?: "tts_error" })
                    .toString()
            )
            if (allowContinuousResume && cfg.continuousHandsFree && !manualVoiceStopRequested && !offlineVoice.isListening) {
                delay(450L)
                if (db.getConfig().continuousHandsFree && !manualVoiceStopRequested && !offlineVoice.isListening) {
                    startVoiceListening()
                }
            }
        }
    }

    fun startVoiceListening() {
        manualVoiceStopRequested = false
        val cfg = db.getConfig()
        overlayStatusCallback?.invoke("सुन रहा हूँ...")
        offlineVoice.startListening(
            languageCode = cfg.voiceAccent,
            continuousMode = cfg.continuousHandsFree,
            bargeInStopCallback = {
                if (cfg.bargeInEnabled) {
                    stopAllVoiceOutput()
                    emitUi("barge_in", JSONObject().put("status", "interrupted").toString())
                }
            },
            onEngineSelected = { engineName ->
                emitUi("stt_engine", JSONObject().put("engine", engineName).toString())
            },
            onPartial = { partial ->
                emitUi("stt_partial", JSONObject().put("text", partial).toString())
                overlayStatusCallback?.invoke(partial)
            },
            onFinal = { text, audioFloats ->
                emitUi("stt_final", JSONObject().put("text", text).toString())
                emitUi("listening_state", JSONObject().put("listening", offlineVoice.isListening).toString())
                overlayStatusCallback?.invoke(text)
                scope.launch {
                    handleVoiceUtterance(text, audioFloats)
                }
            },
            onRmsLevel = { meter ->
                latestOrbLevel = meter
                emitUi("orb_level", JSONObject().put("level", meter).toString())
            },
            onError = { msg ->
                latestOrbLevel = 0
                emitUi("toast", JSONObject().put("message", msg).put("error", true).toString())
                emitUi("listening_state", JSONObject().put("listening", offlineVoice.isListening).toString())
                overlayStatusCallback?.invoke(msg)
            }
        )
        emitUi("listening_state", JSONObject().put("listening", true).toString())
    }

    fun stopVoiceListening() {
        manualVoiceStopRequested = true
        latestOrbLevel = 0
        offlineVoice.stopListening()
        emitUi("listening_state", JSONObject().put("listening", false).toString())
        overlayStatusCallback?.invoke("Mic paused")
    }

    suspend fun handleVoiceUtterance(utterance: String, audioSamples: FloatArray) {
        val cfg = db.getConfig()
        val lower = utterance.trim().lowercase()

        // Update EmotionEngine live & notify HUD Orb color + MOOD pill
        updateEmotionState(utterance)

        // 1. Secret Voice SOS Trigger
        val sosPhrase = cfg.secretSosPhrase.trim().lowercase()
        if (sosPhrase.isNotBlank() && lower.contains(sosPhrase)) {
            val detail = sosManager.triggerSilentSos("Matched secret voice phrase")
            postHighPriorityAlert("JARVIS Secret SOS Triggered", detail)
            emitUi("sos_triggered", JSONObject().put("detail", detail).toString())
            return
        }

        // 2. Self-Evolving Skill Creation ("Naya skill banao: jab main ... boloon toh ... karo")
        val newSkill = CustomSkillEngine.parseNewSkillCommand(utterance)
        if (newSkill != null) {
            db.upsertCustomSkill(newSkill.triggerPhrase, newSkill.actionsJson())
            val reply = "जी बॉस, नया वॉइस स्किल '${newSkill.triggerPhrase}' सीख लिया है और सेव कर दिया है।"
            db.addChatMessage("user", utterance, "voice", cfg.expertMode)
            db.addChatMessage("assistant", reply, "CustomSkillEngine", cfg.expertMode)
            emitUi("chat_reply", JSONObject().put("text", reply).put("engine", "CustomSkillEngine").toString())
            emitUi("state_refresh", "{}")
            speakHuman(reply)
            return
        }

        // 3. Teach legacy macro
        val taughtMacro = MacroEngine.parseVoiceMacro(utterance)
        if (taughtMacro != null) {
            db.saveMacro(taughtMacro.triggerPhrase, taughtMacro.description, taughtMacro.actionsJson, true)
            val reply = "जी बॉस, नया मैक्रो '${taughtMacro.triggerPhrase}' सेव कर दिया है।"
            db.addChatMessage("user", utterance, "voice", cfg.expertMode)
            db.addChatMessage("assistant", reply, "MacroBuilder", cfg.expertMode)
            emitUi("chat_reply", JSONObject().put("text", reply).put("engine", "MacroBuilder").toString())
            speakHuman(reply)
            return
        }

        // 4. General command / chat with App Drawer launch guard
        val drawerVoiceMode = preferAppLaunchOnNextVoice
        preferAppLaunchOnNextVoice = false
        if (drawerVoiceMode && DeviceAutomationEngine.parseCommand(utterance) == null) {
            handleCommandOrChat("open $utterance", speakReply = true, fromVoice = true, samples = audioSamples)
            return
        }
        handleCommandOrChat(utterance, speakReply = true, fromVoice = true, samples = audioSamples)
    }

    private fun updateEmotionState(text: String) {
        val analysis = EmotionEngine.analyze(text, latestOrbLevel)
        latestEmotion = analysis
        db.addMoodLog(analysis.mood.id, analysis.confidenceScore, text.take(120))
        emitUi(
            "emotion_updated",
            JSONObject()
                .put("moodId", analysis.mood.id)
                .put("labelHi", analysis.mood.labelHi)
                .put("orbHex", analysis.mood.orbHex)
                .put("confidence", analysis.confidenceScore)
                .toString()
        )
    }

    suspend fun handleCommandOrChat(
        input: String,
        speakReply: Boolean,
        fromVoice: Boolean,
        multiAgent: Boolean = false,
        overrideMode: BrainMode? = null,
        samples: FloatArray = FloatArray(0)
    ) {
        val cfg = db.getConfig()
        val lower = input.trim().lowercase()
        updateEmotionState(input)

        // HIGHEST PRIORITY: Self-Evolving Custom Skills in SQLite
        val matchedSkill = CustomSkillEngine.matchSkill(input, db.listCustomSkills())
        if (matchedSkill != null) {
            val (skill, actionStrings) = matchedSkill
            db.incrementSkillUsage(skill.id)
            val goalRes = AutonomousAgentEngine.executeVerifiedLoop(actionStrings.joinToString(" aur ")) { step ->
                val parsed = DeviceAutomationEngine.parseCommand(step)
                if (parsed != null) {
                    val res = DeviceAutomationEngine.execute(appContext, db, deviceController, parsed)
                    true to res.hindiConfirmation
                } else {
                    false to step
                }
            }
            emitUi("chat_reply", JSONObject().put("text", goalRes.summaryHi).put("engine", "Skill:${skill.triggerPhrase}").toString())
            overlayStatusCallback?.invoke(goalRes.summaryHi)
            if (speakReply) speakHuman(goalRes.summaryHi)
            return
        }

        // Priority 0b: Saved Voice Macros
        val matchingMacro = db.listMacros().firstOrNull { m ->
            m.enabled && m.triggerPhrase.isNotBlank() && lower.contains(m.triggerPhrase.lowercase())
        }
        if (matchingMacro != null) {
            val actionResults = deviceController.executeMacroActions(
                matchingMacro.actionsJson,
                onSpeak = { msg -> speakHuman(msg) },
                onOpenHud = { emitUi("switch_tab", JSONObject().put("tab", "hud").toString()) },
                onVoiceCommand = { subCmd ->
                    scope.launch { handleCommandOrChat(subCmd, speakReply = true, fromVoice = true, samples = samples) }
                }
            )
            val reply = "जी बॉस, मैक्रो '${matchingMacro.triggerPhrase}' चला दिया है: ${actionResults.joinToString("; ")}"
            emitUi("chat_reply", JSONObject().put("text", reply).put("engine", "MacroEngine").toString())
            return
        }

        // Priority 0c: Voice Idea Saver ("Idea note karo ..." / "Save note ...")
        if (lower.startsWith("idea note") || lower.startsWith("save idea") || lower.startsWith("नोट सेव")) {
            val body = input.substringAfter(":").ifBlank { input }.trim()
            val cat = SecondBrainFts.categorizeIdea(body)
            db.addVaultNote(cat, body.take(40), body, cat)
            val reply = "जी बॉस, आपका आइडिया '$cat' श्रेणी में सेकंड ब्रेन वॉल्ट में सेव कर लिया है।"
            emitUi("chat_reply", JSONObject().put("text", reply).put("engine", "SecondBrain").toString())
            emitUi("state_refresh", "{}")
            if (speakReply) speakHuman(reply)
            return
        }

        // Priority 1: Single & Chained Local Device Automation (Level 1)
        val chainedActions = DeviceAutomationEngine.parseChainedCommands(input)
        if (chainedActions.isNotEmpty()) {
            val needsBio = cfg.biometricLockEnabled && fromVoice && samples.isNotEmpty() &&
                (chainedActions.any { it is ParsedDeviceAction.SendSms } || looksSensitiveDeviceAction(lower))
            if (needsBio) {
                val (ok, reason) = biometrics.verifyOwnerSamples(samples, 16000, cfg.biometricThreshold)
                if (!ok) {
                    db.addSecurityEvent("BIOMETRIC_BLOCK", "Blocked voice action ('$input'): $reason", "warning")
                    val blockedMsg = "वॉइस वेरिफिकेशन फ़ेल हुआ ($reason)—सुरक्षा के लिए कमांड रोका गया है।"
                    emitUi("chat_reply", JSONObject().put("text", blockedMsg).put("engine", "VoiceLock").toString())
                    if (speakReply) speakHuman(blockedMsg)
                    return
                }
            }

            val result = DeviceAutomationEngine.executeChain(appContext, db, deviceController, chainedActions)
            var finalReply = result.hindiConfirmation

            result.launchedProtocol?.let { proto ->
                finalReply = survivalEngine.applyProtocol(proto)
                emitUi("protocol_changed", JSONObject().put("protocol", proto).toString())
                emitUi("state_refresh", "{}")
            }

            result.launchedVideoIdea?.let { idea ->
                emitUi("brain_progress", JSONObject().put("status", "3D Anime वीडियो बन रहा है...").toString())
                val radar = radarEngine.getHardwareRadarJson()
                val healthNow = deviceController.getDeviceHealth()
                val pGuard = ThermalBatteryGuard.evaluatePowerProfile(
                    healthNow.batteryPct, healthNow.isCharging, radar.optDouble("batteryTempC", 30.0), cfg.thermalLowPowerAuto
                )
                val vidRes = videoStudio.produceFull9x16Video(
                    idea = idea,
                    fastApiUrl = cfg.fastApiServerUrl,
                    accent = cfg.voiceAccent,
                    lowPower = pGuard.lowPowerMode,
                    galleryClipOverrides = pendingGalleryClips.toMap()
                ) { prog ->
                    emitUi("brain_progress", JSONObject().put("status", prog).toString())
                }
                finalReply = vidRes.fold(
                    onSuccess = { v ->
                        pendingGalleryClips.clear()
                        db.addVideoProject(v.title, idea, JarvisVideoStudioEngine.serializeScenesJson(v.scenes), v.mp4File.absolutePath)
                        emitUi("video_rendered", JSONObject().put("title", v.title).put("mp4Path", v.mp4File.absolutePath).put("savedGalleryUri", v.savedGalleryUri).toString())
                        "जी बॉस, '${v.title}' का 3D Anime 9:16 वीडियो व हिंदी वॉइसओवर तैयार हो गया है (${v.scenes.size} सीन) और Movies/JARVIS_Studio में सेव है।"
                    },
                    onFailure = { err ->
                        val fallbackScenes = JarvisVideoStudioEngine.buildDefaultScenes(idea)
                        db.addVideoProject(idea.take(40), idea, JarvisVideoStudioEngine.serializeScenesJson(fallbackScenes), "")
                        "जी बॉस, स्क्रिप्ट तैयार है (3 सीन); वीडियो एनकोडर नोट: ${err.message}"
                    }
                )
                emitUi("state_refresh", "{}")
            }

            db.addChatMessage("user", input, if (fromVoice) "voice" else "command", cfg.expertMode)
            db.addChatMessage("assistant", finalReply, "DeviceAutomationEngine", cfg.expertMode)
            emitUi("chat_reply", JSONObject().put("text", finalReply).put("engine", "DeviceAutomationEngine").toString())
            overlayStatusCallback?.invoke(finalReply)
            if (speakReply) speakHuman(finalReply)
            return
        }

        // Sensitive actions gated by Voice Biometrics Lock
        val isSensitive = looksSensitiveDeviceAction(lower)
        if (isSensitive && cfg.biometricLockEnabled && fromVoice && samples.isNotEmpty()) {
            val (ok, reason) = biometrics.verifyOwnerSamples(samples, 16000, cfg.biometricThreshold)
            if (!ok) {
                db.addSecurityEvent("BIOMETRIC_BLOCK", "Blocked sensitive voice command ('$input'): $reason", "warning")
                val blockedMsg = "वॉइस वेरिफिकेशन फ़ेल हुआ ($reason)—संवेदनशील कमांड रोक दिया गया है।"
                emitUi("chat_reply", JSONObject().put("text", blockedMsg).put("engine", "VoiceLock").toString())
                if (speakReply) speakHuman(blockedMsg)
                return
            }
        }

        // Direct Developer / Screen Helpers / Autonomous Goal
        val directResult = tryExecuteDirectDeviceCommand(lower, input)
        if (directResult != null) {
            db.addChatMessage("user", input, "command", cfg.expertMode)
            db.addChatMessage("assistant", directResult, "DeviceAutomation", cfg.expertMode)
            emitUi("chat_reply", JSONObject().put("text", directResult).put("engine", "DeviceAutomation").toString())
            overlayStatusCallback?.invoke(directResult)
            if (speakReply) speakHuman(directResult)
            return
        }

        // Council Mode ("council:" or multiAgent)
        if (lower.startsWith("council:")) {
            val q = input.substringAfter(":").trim()
            val councilOut = councilEngine.runCouncil(q) { p ->
                emitUi("brain_progress", JSONObject().put("status", p).toString())
            }
            emitUi("chat_reply", JSONObject().put("text", councilOut).put("engine", "Council(3-Persona)").toString())
            if (speakReply) speakHuman("जी बॉस, काउंसिल के तीनों विशेषज्ञों ने विश्लेषण तैयार कर दिया है।")
            return
        }

        // Proactive low-battery & Desk HUD notice
        val health = deviceController.getDeviceHealth()
        if (health.batteryPct in 1..cfg.proactiveLowBatteryPct && !health.isCharging) {
            emitUi("toast", JSONObject().put("message", "बैटरी ${health.batteryPct}% है — पावर सेवर सलाह दी जाती है।").toString())
        }

        // Inject FTS Second Brain notes + Vision OCR + Emotion warmth hint
        val ftsHits = SecondBrainFts.rankFtsMatches(db.listVaultNotes(60), input, limit = 3)
        val ftsSnippet = if (ftsHits.isNotEmpty()) {
            "\n[Second Brain FTS Notes]\n" + ftsHits.joinToString("\n") { "- ${it.title} (${it.category}): ${it.content.take(180)}" }
        } else ""

        val enrichedPrompt = buildString {
            append(input)
            if (ftsSnippet.isNotBlank()) append(ftsSnippet)
            if (latestVisionOcr.isNotBlank() && (lower.contains("camera") || lower.contains("photo") || lower.contains("bill") || lower.contains("scan") || lower.contains("image"))) {
                append("\n\n[Latest Camera/Vision OCR]: $latestVisionOcr\n[Labels]: $latestVisionLabels")
            }
        }

        val moodHint = "${latestEmotion.mood.labelHi} (${latestEmotion.reason})"
        val resp = brainRouter.ask(
            userPrompt = enrichedPrompt,
            overrideMode = overrideMode,
            multiAgent = multiAgent,
            moodHint = moodHint,
            onProgress = { msg -> emitUi("brain_progress", JSONObject().put("status", msg).toString()) },
            onToken = { tok -> emitUi("brain_token", JSONObject().put("token", tok).toString()) }
        )

        val warmth = latestEmotion.mood.warmthPrefixHi
        val spokenText = if (cfg.voiceAccent == "hi-IN" && warmth.isNotBlank() && !resp.text.startsWith(warmth)) {
            "$warmth ${resp.text}"
        } else resp.text

        emitUi(
            "chat_reply",
            JSONObject()
                .put("text", resp.text)
                .put("engine", resp.engineUsed)
                .put("webUsed", resp.webUsed)
                .put("docUsed", resp.docUsed)
                .put("mood", latestEmotion.mood.labelHi)
                .toString()
        )
        overlayStatusCallback?.invoke(resp.text.take(160))
        if (speakReply) speakHuman(spokenText)
    }

    private fun tryExecuteDirectDeviceCommand(lower: String, raw: String): String? {
        return when {
            lower.startsWith("termux:") -> {
                val cmd = raw.substringAfter(":").trim()
                deviceController.runTermuxCommand(cmd).getOrElse { it.message ?: "Termux launch failed" }
            }
            lower.contains("read screen") || lower.contains("screen padho") || lower.contains("explain screen") -> {
                val svc = JarvisAccessibilityEngine.currentInstance()
                val text = svc?.captureCurrentScreenText().orEmpty()
                if (text.isBlank()) {
                    "जी बॉस, स्क्रीन पढ़ने के लिए Accessibility चालू करें।"
                } else {
                    "स्क्रीन टेक्स्ट (${text.length} अक्षर):\n${text.take(600)}"
                }
            }
            lower.startsWith("goal:") -> {
                val goalText = raw.substringAfter(":").trim()
                AutonomousAgentEngine.executeVerifiedLoop(goalText) { step ->
                    val parsed = DeviceAutomationEngine.parseCommand(step)
                    if (parsed != null) true to DeviceAutomationEngine.execute(appContext, db, deviceController, parsed).hindiConfirmation
                    else false to step
                }.summaryHi
            }
            else -> null
        }
    }

    private fun looksSensitiveDeviceAction(lower: String): Boolean {
        val sensitive = listOf("send sms", "whatsapp", "termux", "sos", "export backup", "delete memory", "password", "call ")
        return sensitive.any { lower.contains(it) }
    }

    fun exportEncryptedBackup(passphrase: String): Result<String> {
        return runCatching {
            val payload = db.exportVaultPayloadJson()
            BackupManager.encryptBackup(payload, passphrase)
        }
    }

    fun importEncryptedBackup(encryptedContent: String, passphrase: String): Result<Int> {
        return runCatching {
            val plain = BackupManager.decryptBackup(encryptedContent, passphrase)
            db.importVaultPayloadJson(plain)
        }
    }

    fun postHighPriorityAlert(title: String, body: String) {
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        val openIntent = Intent(appContext, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = android.app.PendingIntent.getActivity(
            appContext,
            title.hashCode(),
            openIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(appContext, JarvisApplication.CHANNEL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify((System.currentTimeMillis() and 0x7FFF).toInt(), n)
    }

    companion object {
        @Volatile
        private var INSTANCE: JarvisRuntime? = null

        fun getInstance(context: Context): JarvisRuntime {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: JarvisRuntime(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
