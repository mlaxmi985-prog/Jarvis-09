package com.jarvis.mobile.core

import android.content.Context
import com.jarvis.mobile.automation.DeviceController
import com.jarvis.mobile.data.JarvisDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Security & Zero-Network Survival Controls:
 * - Zero-Network Survival Beacon (SOS Morse Code Torch ... --- ...)
 * - 1-Word Protocols (Stealth / Shift / Night / Normal)
 * - Decoy / Guest Mode toggle
 */
class SurvivalSecurityEngine(
    private val context: Context,
    private val db: JarvisDatabase,
    private val controller: DeviceController
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var beaconJob: Job? = null

    @Volatile
    var isBeaconActive: Boolean = false
        private set

    fun toggleSurvivalBeacon(enable: Boolean): String {
        beaconJob?.cancel()
        if (!enable) {
            isBeaconActive = false
            controller.setFlashlight(false)
            return "जी बॉस, सर्वाइवल बीकन बंद कर दिया गया है।"
        }
        isBeaconActive = true
        beaconJob = scope.launch {
            val dotMs = 180L
            val dashMs = 460L
            val gapMs = 150L
            val sosPattern = listOf(dotMs, dotMs, dotMs, dashMs, dashMs, dashMs, dotMs, dotMs, dotMs)
            try {
                while (isActive && isBeaconActive) {
                    for (dur in sosPattern) {
                        if (!isActive || !isBeaconActive) break
                        controller.setFlashlight(true)
                        delay(dur)
                        controller.setFlashlight(false)
                        delay(gapMs)
                    }
                    delay(850L)
                }
            } finally {
                controller.setFlashlight(false)
            }
        }
        return "जी बॉस, ऑफ़लाइन SOS मॉर्स टॉर्च बीकन (... --- ...) चालू कर दिया गया है।"
    }

    fun applyProtocol(protocol: String): String {
        val norm = protocol.trim().lowercase()
        val prev = db.getConfig()
        return when (norm) {
            "stealth" -> {
                db.saveConfig(prev.copy(activeProtocol = "stealth", continuousHandsFree = false))
                runCatching { controller.setScreenBrightnessPercent(15) }
                "जी बॉस, स्टील्थ प्रोटोकॉल सक्रिय — ब्राइटनेस कम व प्राइवेसी सुरक्षित है।"
            }
            "shift" -> {
                db.saveConfig(prev.copy(activeProtocol = "shift", whatsAppAutoPilot = true, autoAttendCalls = true))
                "जी बॉस, शिफ्ट मोड सक्रिय — कॉल व ज़रूरी संदेश हिंदी में अनाउंस किए जाएंगे।"
            }
            "night" -> {
                db.saveConfig(prev.copy(activeProtocol = "night", deskHudMode = true, whatsAppAutoPilot = true))
                runCatching { controller.setScreenBrightnessPercent(18) }
                "जी बॉस, नाइट प्रोटोकॉल सक्रिय — डेस्क HUD और शांत मोड चालू है।"
            }
            else -> {
                db.saveConfig(prev.copy(activeProtocol = "normal", deskHudMode = false))
                "जी बॉस, सामान्य प्रोटोकॉल वापस लागू कर दिया गया है।"
            }
        }
    }
}
