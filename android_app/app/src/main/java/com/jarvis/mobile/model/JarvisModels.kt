package com.jarvis.mobile.model

enum class ExpertMode(
    val id: String,
    val title: String,
    val badge: String,
    val description: String
) {
    CODING(
        "coding",
        "Coding & Tech Master",
        "DEV",
        "Python, Java, Kotlin, Android APKs, HTML/JS, Termux/Linux commands & debugging"
    ),
    CYBERSECURITY(
        "cybersecurity",
        "Cybersecurity & Security Mentor",
        "SEC",
        "Defensive security, network concepts, OSINT fundamentals & ethical lab guidance"
    ),
    CREATIVE(
        "creative",
        "Creative & Content Studio",
        "3D",
        "3D anime scripts, Aarav & Sheru 9:16 vertical scene prompts & viral hooks"
    ),
    TUTOR(
        "tutor",
        "All-Knowledge Tutor & Solver",
        "EDU",
        "Math, science, finance, daily advice, general knowledge & practical help"
    );

    companion object {
        fun fromId(id: String?): ExpertMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: TUTOR
    }
}

enum class BrainMode(val id: String) {
    AUTO("auto"),
    OFFLINE("offline"),
    ONLINE("online");

    companion object {
        fun fromId(id: String?): BrainMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
    }
}

data class MemoryFact(
    val id: Long = 0,
    val category: String,
    val factKey: String,
    val factValue: String,
    val source: String,
    val timestampMs: Long
)

data class VipContact(
    val id: Long = 0,
    val name: String,
    val phone: String,
    val relationship: String, // vip, friend, family, work
    val preferredTone: String, // casual, polite
    val notifyUrgent: Boolean = true
)

data class ChatEntry(
    val id: Long = 0,
    val role: String, // user, assistant, agent
    val content: String,
    val engine: String,
    val mode: String,
    val timestampMs: Long
)

data class VoiceMacro(
    val id: Long = 0,
    val triggerPhrase: String,
    val description: String,
    val actionsJson: String,
    val enabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class CallLogEntry(
    val id: Long = 0,
    val callerName: String,
    val phoneNumber: String,
    val relationship: String,
    val actionTaken: String,
    val transcript: String,
    val summary: String,
    val urgent: Boolean,
    val timestampMs: Long
)

data class SecurityEvent(
    val id: Long = 0,
    val eventType: String,
    val detail: String,
    val severity: String, // info, warning, critical
    val timestampMs: Long
)

data class DocumentRecord(
    val id: Long = 0,
    val title: String,
    val mimeType: String,
    val summary: String,
    val fullText: String,
    val chunkCount: Int,
    val timestampMs: Long
)

data class MoodLogEntry(
    val id: Long = 0,
    val mood: String,
    val confidenceScore: Int,
    val note: String,
    val timestampMs: Long
)

data class CustomSkillEntry(
    val id: Long = 0,
    val triggerPhrase: String,
    val actionsJson: String,
    val enabled: Boolean = true,
    val usageCount: Int = 0,
    val timestampMs: Long = System.currentTimeMillis()
)

data class VaultNoteEntry(
    val id: Long = 0,
    val category: String, // coding, video, tasks, general
    val title: String,
    val content: String,
    val tags: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class UpiLedgerEntry(
    val id: Long = 0,
    val kind: String, // credit, debit
    val amount: Double,
    val merchant: String,
    val category: String,
    val rawSms: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class CyberProgressEntry(
    val id: Long = 0,
    val challengeId: String,
    val rankTitle: String,
    val xp: Int,
    val solvedAtMs: Long = System.currentTimeMillis()
)

data class VideoStudioProject(
    val id: Long = 0,
    val title: String,
    val topic: String,
    val scriptJson: String,
    val mp4Path: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class MalwareScanResult(
    val id: Long = 0,
    val packageName: String,
    val appName: String,
    val sha256: String,
    val riskScore: Int,
    val riskReasons: String,
    val isSideloaded: Boolean,
    val scannedAtMs: Long = System.currentTimeMillis()
)

data class DnsBlockEntry(
    val id: Long = 0,
    val domain: String,
    val category: String,
    val hitCount: Int = 0,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class CharacterBibleEntry(
    val id: Long = 0,
    val name: String,
    val visualPrompt: String,
    val stylePrompt: String,
    val locked: Boolean = true,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class ApiAndPersonaConfig(
    val userName: String = "Boss",
    val brainMode: String = "auto",
    val expertMode: String = "tutor",
    val osMode: String = "os_core", // os_core, coder, guardian
    val activeProtocol: String = "normal", // normal, stealth, shift, night
    val voiceAccent: String = "hi-IN", // hi-IN, en-IN, en-GB
    val onlineProvider: String = "gemini", // fastapi, gemini, openai, custom
    val fastApiServerUrl: String = "http://127.0.0.1:8000",
    val geminiApiKey: String = "",
    val geminiModel: String = "gemini-omni-1.2-flash",
    val openAiApiKey: String = "",
    val openAiModel: String = "gpt-4o-mini",
    val customBaseUrl: String = "",
    val customApiKey: String = "",
    val customModel: String = "llama-3.1-8b-instant",
    val webSearchEnabled: Boolean = true,
    val voiceProvider: String = "offline_sherpa", // offline_sherpa, elevenlabs, xtts, system_tts
    val elevenLabsApiKey: String = "",
    val elevenLabsVoiceId: String = "",
    val xttsEndpointUrl: String = "",
    val sttLanguage: String = "hi", // hi, en-in
    val continuousHandsFree: Boolean = false,
    val bargeInEnabled: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    val biometricThreshold: Float = 0.42f,
    val decoyGuestMode: Boolean = false,
    val deskHudMode: Boolean = false,
    val liveSubtitleOverlay: Boolean = false,
    val autoAttendCalls: Boolean = false,
    val whatsAppAutoPilot: Boolean = false,
    val phishingGuardEnabled: Boolean = true,
    val dnsFirewallEnabled: Boolean = false,
    val thermalLowPowerAuto: Boolean = true,
    val otaAutoCheck: Boolean = true,
    val secretSosPhrase: String = "red alert jarvis",
    val sosRecordingSeconds: Int = 30,
    val proactiveLowBatteryPct: Int = 18,
    val pcBridgeWsUrl: String = "ws://192.168.1.100:8765",
    val streamlitUrl: String = "http://192.168.1.100:8501",
    val smartHomeBridgeUrl: String = "",
    val geofenceHomeSsid: String = "",
    val dailyRoutineSummary: String = ""
)
