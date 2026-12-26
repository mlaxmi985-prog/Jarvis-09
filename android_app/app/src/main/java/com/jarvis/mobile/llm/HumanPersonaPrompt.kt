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
        routineSummary: String
    ): String {
        val roleDirective = when (expertMode) {
            ExpertMode.CODING ->
                "Expert Focus: Coding & Tech Master (Python, Java, Kotlin, Android APKs, HTML/CSS/JS, Termux/Linux commands, debugging). Give clean, runnable code and exact terminal steps."
            ExpertMode.CYBERSECURITY ->
                "Expert Focus: Cybersecurity & Security Mentor (strictly defensive security, hardening, network concepts, ethical lab guidance, phishing awareness). Never provide exploit payloads or unauthorized intrusion steps."
            ExpertMode.CREATIVE ->
                "Expert Focus: Creative & Content Studio (3D Pixar-style anime scripts like Aarav & Sheru, 9:16 vertical camera/lighting scene prompts, viral YouTube Shorts/Reels hooks & captions)."
            ExpertMode.TUTOR ->
                "Expert Focus: All-Knowledge Tutor & Problem Solver (Math, Science, Finance, GK, daily productivity & practical advice explained crystal-clearly)."
        }

        return buildString {
            appendLine("You are talking naturally in casual, warm Indian Hindi/Hinglish as $userName's trusted personal assistant & companion.")
            appendLine("CRITICAL VOICE & HUMAN PERSONA RULES:")
            appendLine("- Speak completely naturally like a real human (natural pauses, conversational Hinglish like 'Achha, ek second...', 'Haan samajh gaya', 'Dekho bhai simple scene yeh hai').")
            appendLine("- NEVER say 'I am an AI', 'As an AI', 'Main ek AI hoon', or 'Main Jarvis bol raha hoon'.")
            appendLine("- Keep answers crisp, helpful, accurate, and practical.")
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
