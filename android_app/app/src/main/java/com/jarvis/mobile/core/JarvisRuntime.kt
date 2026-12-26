package com.jarvis.mobile.core

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.jarvis.mobile.JarvisApplication
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.automation.DeviceController
import com.jarvis.mobile.automation.MacroEngine
import com.jarvis.mobile.automation.PhishingGuard
import com.jarvis.mobile.automation.SosManager
import com.jarvis.mobile.bridge.PcSyncBridge
import com.jarvis.mobile.data.BackupManager
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.docs.DocumentBrain
import com.jarvis.mobile.llm.CloudAiEngine
import com.jarvis.mobile.llm.HybridBrainRouter
import com.jarvis.mobile.llm.LocalLlmEngine
import com.jarvis.mobile.model.BrainMode
import com.jarvis.mobile.translate.LiveTranslator
import com.jarvis.mobile.voice.CloudVoiceEngine
import com.jarvis.mobile.voice.OfflineVoiceEngine
import com.jarvis.mobile.voice.VoiceBiometricsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Central coordinator binding Brain, Voice, Biometrics, Docs, Device Automation,
 * Call/SMS/Notification Auto-Pilot, Security Guard, SOS, Translator, and PC Bridge.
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

    @Volatile
    var latestVisionOcr: String = ""

    @Volatile
    var latestVisionLabels: String = ""

    @Volatile
    var latestSpeedKmh: Float = 0f

    @Volatile
    var activeCallTakeoverSummary: String = ""

    @Volatile
    var uiEventListener: ((event: String, jsonPayload: String) -> Unit)? = null

    val pcBridge: PcSyncBridge = PcSyncBridge(appContext) { kind, payload ->
        emitUi("pc_bridge_event", JSONObject().put("kind", kind).put("payload", payload).toString())
        if (kind == "command" && payload.isNotBlank()) {
            scope.launch { handleCommandOrChat(payload, speakReply = false, fromVoice = false) }
        }
    }

    fun emitUi(event: String, jsonPayload: String) {
        uiEventListener?.invoke(event, jsonPayload)
    }

    fun stopAllVoiceOutput() {
        offlineVoice.stopSpeakingImmediate()
        cloudVoice.stopSpeakingImmediate()
        localLlm.stopGeneration()
        emitUi("speaking_state", JSONObject().put("speaking", false).toString())
    }

    fun speakHuman(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val cfg = db.getConfig()
        scope.launch {
            emitUi("speaking_state", JSONObject().put("speaking", true).toString())
            val samplePath = db.getVoiceSamplePath()
            val sampleFile = samplePath?.let { File(it) }?.takeIf { it.exists() }
            val result = when (cfg.voiceProvider.lowercase()) {
                "elevenlabs", "xtts" -> {
                    val cRes = cloudVoice.speakCloned(cfg, clean, sampleFile)
                    if (cRes.isSuccess) cRes else offlineVoice.speakOffline(clean, cfg.sttLanguage)
                }
                else -> offlineVoice.speakOffline(clean, "auto")
            }
            emitUi(
                "speaking_state",
                JSONObject()
                    .put("speaking", false)
                    .put("engine", result.getOrElse { it.message ?: "tts_error" })
                    .toString()
            )
        }
    }

    fun startVoiceListening() {
        val cfg = db.getConfig()
        offlineVoice.startListening(
            languageCode = cfg.sttLanguage,
            bargeInStopCallback = {
                if (cfg.bargeInEnabled) {
                    stopAllVoiceOutput()
                    emitUi("barge_in", JSONObject().put("status", "interrupted").toString())
                }
            },
            onPartial = { partial ->
                emitUi("stt_partial", JSONObject().put("text", partial).toString())
            },
            onFinal = { text, audioFloats ->
                emitUi("stt_final", JSONObject().put("text", text).toString())
                scope.launch {
                    handleVoiceUtterance(text, audioFloats)
                }
            },
            onRmsLevel = { meter ->
                emitUi("orb_level", JSONObject().put("level", meter).toString())
            },
            onError = { msg ->
                emitUi("toast", JSONObject().put("message", msg).put("error", true).toString())
            }
        )
        emitUi("listening_state", JSONObject().put("listening", true).toString())
    }

    fun stopVoiceListening() {
        offlineVoice.stopListening()
        emitUi("listening_state", JSONObject().put("listening", false).toString())
    }

    suspend fun handleVoiceUtterance(utterance: String, audioSamples: FloatArray) {
        val cfg = db.getConfig()
        val lower = utterance.trim().lowercase()

        // 1. Secret Voice SOS Trigger (always prioritized, even offline)
        val sosPhrase = cfg.secretSosPhrase.trim().lowercase()
        if (sosPhrase.isNotBlank() && lower.contains(sosPhrase)) {
            val detail = sosManager.triggerSilentSos("Matched secret voice phrase")
            postHighPriorityAlert("JARVIS Secret SOS Triggered", detail)
            emitUi("sos_triggered", JSONObject().put("detail", detail).toString())
            return
        }

        // 2. Teach new no-code voice macro dynamically ("When I say Work Mode...")
        val taughtMacro = MacroEngine.parseVoiceMacro(utterance)
        if (taughtMacro != null) {
            db.saveMacro(taughtMacro.triggerPhrase, taughtMacro.description, taughtMacro.actionsJson, true)
            val reply = "Samajh gaya! Naya voice macro '${taughtMacro.triggerPhrase}' save kar diya hai."
            db.addChatMessage("user", utterance, "voice", cfg.expertMode)
            db.addChatMessage("assistant", reply, "MacroBuilder", cfg.expertMode)
            emitUi("chat_reply", JSONObject().put("text", reply).put("engine", "MacroBuilder").toString())
            speakHuman(reply)
            return
        }

        // 3. Match saved voice macro trigger phrase
        val matchingMacro = db.listMacros().firstOrNull { m ->
            m.enabled && m.triggerPhrase.isNotBlank() && lower.contains(m.triggerPhrase.lowercase())
        }
        if (matchingMacro != null) {
            val actionResults = deviceController.executeMacroActions(
                matchingMacro.actionsJson,
                onSpeak = { msg -> speakHuman(msg) },
                onOpenHud = { emitUi("switch_tab", JSONObject().put("tab", "hud").toString()) },
                onVoiceCommand = { subCmd ->
                    scope.launch { handleCommandOrChat(subCmd, speakReply = true, fromVoice = true, samples = audioSamples) }
                }
            )
            val reply = "Macro '${matchingMacro.triggerPhrase}' chala diya: ${actionResults.joinToString("; ")}"
            emitUi("chat_reply", JSONObject().put("text", reply).put("engine", "MacroEngine").toString())
            return
        }

        // 4. General command / chat with biometric check for sensitive commands
        handleCommandOrChat(utterance, speakReply = true, fromVoice = true, samples = audioSamples)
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

        // Sensitive actions gated by Voice Biometrics Lock when enabled
        val isSensitive = looksSensitiveDeviceAction(lower)
        if (isSensitive && cfg.biometricLockEnabled && fromVoice) {
            val (ok, reason) = biometrics.verifyOwnerSamples(samples, 16000, cfg.biometricThreshold)
            if (!ok) {
                db.addSecurityEvent("BIOMETRIC_BLOCK", "Blocked sensitive voice command ('$input'): $reason", "warning")
                val blockedMsg = "Voice verification fail hui ($reason) — sensitive command block kar diya gaya hai."
                emitUi("chat_reply", JSONObject().put("text", blockedMsg).put("engine", "VoiceLock").toString())
                if (speakReply) speakHuman(blockedMsg)
                return
            }
        }

        // Quick local device automation intents before LLM
        val directResult = tryExecuteDirectDeviceCommand(lower, input)
        if (directResult != null) {
            db.addChatMessage("user", input, "command", cfg.expertMode)
            db.addChatMessage("assistant", directResult, "DeviceAutomation", cfg.expertMode)
            emitUi("chat_reply", JSONObject().put("text", directResult).put("engine", "DeviceAutomation").toString())
            if (speakReply) speakHuman(directResult)
            return
        }

        // Check proactive health conditions while routing
        val health = deviceController.getDeviceHealth()
        if (health.batteryPct in 1..cfg.proactiveLowBatteryPct && !health.isCharging) {
            emitUi("toast", JSONObject().put("message", "Battery ${health.batteryPct}% hai — Power Saver routine suggest hai.").toString())
        }

        val enrichedPrompt = if (latestVisionOcr.isNotBlank() && (lower.contains("camera") || lower.contains("photo") || lower.contains("bill") || lower.contains("scan") || lower.contains("image"))) {
            "$input\n\n[Latest Camera/Vision OCR]: $latestVisionOcr\n[Labels]: $latestVisionLabels"
        } else input

        val resp = brainRouter.ask(
            userPrompt = enrichedPrompt,
            overrideMode = overrideMode,
            multiAgent = multiAgent,
            onProgress = { msg -> emitUi("brain_progress", JSONObject().put("status", msg).toString()) },
            onToken = { tok -> emitUi("brain_token", JSONObject().put("token", tok).toString()) }
        )

        emitUi(
            "chat_reply",
            JSONObject()
                .put("text", resp.text)
                .put("engine", resp.engineUsed)
                .put("webUsed", resp.webUsed)
                .put("docUsed", resp.docUsed)
                .toString()
        )
        if (speakReply) speakHuman(resp.text)
    }

    private fun tryExecuteDirectDeviceCommand(lower: String, raw: String): String? {
        return when {
            lower.contains("flashlight on") || lower.contains("torch on") ->
                deviceController.setFlashlight(true).getOrElse { it.message ?: "Error" }
            lower.contains("flashlight off") || lower.contains("torch off") ->
                deviceController.setFlashlight(false).getOrElse { it.message ?: "Error" }
            lower.startsWith("open app ") || lower.startsWith("launch app ") -> {
                val app = lower.removePrefix("open app ").removePrefix("launch app ").trim()
                deviceController.openAppByQuery(app).getOrElse { it.message ?: "App not found" }
            }
            lower.startsWith("termux:") -> {
                val cmd = raw.substringAfter(":").trim()
                deviceController.runTermuxCommand(cmd).getOrElse { it.message ?: "Termux launch failed" }
            }
            lower.contains("read screen") || lower.contains("screen padho") || lower.contains("explain screen") -> {
                val svc = com.jarvis.mobile.automation.JarvisAccessibilityService.currentInstance()
                val text = svc?.captureCurrentScreenText().orEmpty()
                if (text.isBlank()) {
                    "Screen Reader service enable karein (Settings -> Permissions) taki main current screen padh sakun."
                } else {
                    "Screen text captured (${text.length} chars):\n${text.take(600)}"
                }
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
