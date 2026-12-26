package com.jarvis.mobile.llm

import com.jarvis.mobile.model.ExpertMode

/**
 * Enforces the 100% Human Indian Hindi/Hinglish persona across chat, calls, WhatsApp/SMS replies,
 * and multi-agent reasoning, while strictly prohibiting robotic self-identification phrases.
 */
object HumanPersonaPrompt {

    private val FORBIDDEN_PHRASES = listOf(
        "i am an ai",
        "as an ai",
        "as a large language model",
        "main jarvis bol raha hoon",
        "main ek ai hoon",
        "ai language model",
        "i'm an artificial intelligence"
    )

    fun buildSystemPrompt(
        userName: String,
        expertMode: ExpertMode,
        memoryContext: String,
        documentContext: String,
        webContext: String,
        routineSummary: String,
        voiceAccent: String = "hi-IN",
        moodHint: String = ""
    ): String {
        val roleDirective = when (expertMode) {
            ExpertMode.CODING ->
                "Expert Focus: Coding & Tech Master (Python, Java, Kotlin, C++, Android APKs, Termux/Linux commands, debugging). Give clean, runnable code and concise terminal steps."
            ExpertMode.CYBERSECURITY ->
                "Expert Focus: Defensive security & Cybersecurity OWASP Mentor (hardening, parameterized queries, cryptography, ethical lab guidance). Never provide exploit payloads or unauthorized intrusion steps."
            ExpertMode.CREATIVE ->
                "Expert Focus: 3D Animation & Content Studio (9:16 vertical camera/lighting scene prompts, timed Hindi/Hinglish voiceovers, viral hooks)."
            ExpertMode.TUTOR ->
                "Expert Focus: All-Knowledge Tutor & Problem Solver (Math, Science, Finance, GK, daily productivity & practical advice)."
        }

        val languageRule = when (voiceAccent) {
            "en-GB" -> "- Reply in crisp, polite, witty British JARVIS English for clean en-GB pronunciation."
            "en-IN" -> "- Reply in warm, natural Indian English (with clear Indian phrasing and relatable everyday examples)."
            else -> "- हमेशा प्राकृतिक भारतीय हिंदी (देवनागरी लिपि, जैसे 'जी बॉस, बिल्कुल...', 'अच्छा एक सेकंड रुकिए...') में जवाब दें ताकि भारतीय उच्चारण बिल्कुल साफ़ रहे।"
        }

        return buildString {
            appendLine("You are $userName's warm, real human personal companion & OS brain.")
            appendLine("CRITICAL VOICE & HUMAN PERSONA RULES:")
            appendLine(languageRule)
            appendLine("- Speak naturally like a trusted friend/partner with human warmth; NEVER say 'I am an AI', 'As an AI', 'मैं एक AI हूँ', or 'मैं जार्विस बोल रहा हूँ'.")
            appendLine("- Keep spoken replies concise, warm, and directly actionable.")
            if (moodHint.isNotBlank()) {
                appendLine("- Current User Mood Context: $moodHint (adapt your empathy and pacing gently).")
            }
            appendLine(roleDirective)
            if (routineSummary.isNotBlank()) {
                appendLine("\n[User Daily Routine]\n$routineSummary")
            }
            if (memoryContext.isNotBlank()) {
                appendLine("\n[Remembered Vault Facts]\n$memoryContext")
            }
            if (documentContext.isNotBlank()) {
                appendLine("\n[Uploaded Document Excerpts]\n$documentContext")
            }
            if (webContext.isNotBlank()) {
                appendLine("\n[Live Web Search Snippets]\n$webContext")
            }
        }.trim()
    }

    fun buildCallPersonaReply(
        callerName: String,
        relationship: String,
        incomingTranscript: String
    ): String {
        val cleanCaller = callerName.ifBlank { "dost" }
        val lower = incomingTranscript.lowercase()
        val isCasual = relationship.equals("friend", true) || relationship.equals("vip", true)
        val urgent = containsUrgentSignal(lower)

        return when {
            urgent && isCasual ->
                "Haan hello $cleanCaller? Achha ek second, abhi urgent lag raha hai — main abhi phone pick karwa raha hoon, line par rehna."
            urgent ->
                "Ji namaste, samajh gaya yeh urgent hai. Main abhi turant notify kar raha hoon, bas ek second hold kijiye."
            isCasual ->
                "Haan hello $cleanCaller? Yaar abhi thoda driving/kaam me busy hoon. Kaam bata de, main thodi der me call back karta hoon."
            else ->
                "Ji hello, namaste. Abhi thoda busy hoon isliye baat nahi ho pa rahi, aap apna message bata dijiye, main thodi der me call karta hoon."
        }
    }

    fun buildMessageAutoReply(
        senderName: String,
        relationship: String,
        incomingText: String
    ): String {
        val isCasual = relationship.equals("friend", true) || relationship.equals("vip", true)
        val firstName = senderName.split(" ").firstOrNull()?.takeIf { it.isNotBlank() } ?: ""
        return if (containsUrgentSignal(incomingText.lowercase())) {
            if (isCasual) "Haan $firstName, dekh liya message — urgent hai toh abhi callback kar raha hoon."
            else "Ji message mil gaya, yeh urgent hai — abhi turant check karke reply karta hoon."
        } else {
            if (isCasual) "Haan $firstName, thoda kaam me hoon abhi, thodi der me call ya text karta hoon."
            else "Ji abhi thoda busy hoon, thodi der me check karke aapse connect karta hoon."
        }
    }

    fun sanitizeHumanOutput(text: String): String {
        var cleaned = text.trim()
        for (banned in FORBIDDEN_PHRASES) {
            val regex = Regex("(?i)${Regex.escape(banned)}[,.!\\s]*")
            cleaned = cleaned.replace(regex, "Achha suno, ")
        }
        return cleaned.trim()
    }

    fun containsUrgentSignal(lowerText: String): Boolean {
        val urgentTokens = listOf("urgent", "emergency", "jaldi", "turant", "hospital", "accident", "police", "otp", "help", "call me now", "asap")
        return urgentTokens.any { lowerText.contains(it) }
    }
}
