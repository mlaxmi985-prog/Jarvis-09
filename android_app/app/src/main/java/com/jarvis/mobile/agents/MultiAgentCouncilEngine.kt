package com.jarvis.mobile.agents

import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.llm.CloudAiEngine
import com.jarvis.mobile.llm.HybridBrainRouter
import com.jarvis.mobile.llm.LocalLlmEngine

enum class OsMode(val id: String, val label: String, val summaryHi: String) {
    OS_CORE("os_core", "OS CORE", "तेज़ हैंड्स-फ़्री कंट्रोल, स्क्रीन रीडर और दैनिक असिस्टेंट मोड सक्रिय।"),
    CODER("coder", "CODER / TERMINAL", "कोड, डिबगिंग, टर्मिनल कमांड और नोट्स मोड सक्रिय।"),
    GUARDIAN("guardian", "GUARDIAN / SEC", "मिस्ड-कॉल लॉग, बैटरी/नेटवर्क मॉनिटर और प्राइवेसी लॉक मोड सक्रिय।");

    fun next(): OsMode = when (this) {
        OS_CORE -> CODER
        CODER -> GUARDIAN
        GUARDIAN -> OS_CORE
    }

    companion object {
        fun fromId(id: String?): OsMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: OS_CORE
    }
}

/**
 * Multi-Persona "Council Mode" (Coder + Strategist + Critic) + OS Mode telemetry helper.
 */
class MultiAgentCouncilEngine(
    private val db: JarvisDatabase,
    private val router: HybridBrainRouter,
    private val cloudAi: CloudAiEngine,
    private val localLlm: LocalLlmEngine
) {
    suspend fun runCouncil(question: String, onProgress: (String) -> Unit = {}): String {
        val cfg = db.getConfig()
        val useCloud = cloudAi.isOnline() && cloudAi.hasConfiguredKey(cfg)

        suspend fun askAgent(role: String, instruction: String): String {
            onProgress("Council: $role विश्लेषण कर रहा है...")
            val prompt = "[$role Role]\n$instruction\nUser request: $question"
            if (useCloud) {
                val c = cloudAi.queryCloud(cfg, "You are $role inside a 3-expert AI Council. Reply crisply in natural Devanagari Hindi / technical code.", prompt)
                if (c.isSuccess) return c.getOrThrow()
            }
            val l = localLlm.generateChatReply("You are $role. Be crisp and practical.", prompt) {}
            return l.getOrElse {
                when (role) {
                    "Coder" -> "• तकनीकी संरचना: मॉड्यूलर आर्किटेक्चर व क्लीन त्रुटि-हैंडलिंग लागू करें।"
                    "Strategist" -> "• रणनीति: पहले मुख्य यूज़-केस और ऑफ़लाइन विश्वसनीयता प्राथमिकता में रखें।"
                    else -> "• समीक्षक (Critic): एज-केस, मेमोरी और परमिशन सुरक्षा जांचना न भूलें।"
                }
            }
        }

        val coder = askAgent("Coder", "Give concrete implementation steps or code outline.")
        val strategist = askAgent("Strategist", "Evaluate user impact, performance, and roadmap fit.")
        val critic = askAgent("Critic", "Spot risks, security flaws, or edge cases briefly.")

        val out = buildString {
            appendLine("[COUNCIL MODE // तीन विशेषज्ञ मत]")
            appendLine("1) 💻 CODER:\n$coder")
            appendLine("\n2) 🧭 STRATEGIST:\n$strategist")
            appendLine("\n3) 🛡️ CRITIC:\n$critic")
        }.trim()

        db.addChatMessage("user", "[Council] $question", "council", cfg.expertMode)
        db.addChatMessage("assistant", out, "Council(3-Persona)", cfg.expertMode)
        return out
    }
}
