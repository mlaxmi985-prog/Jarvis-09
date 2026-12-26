package com.jarvis.mobile

import com.jarvis.mobile.llm.HumanPersonaPrompt
import com.jarvis.mobile.model.ExpertMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanPersonaPromptTest {

    @Test
    fun sanitizeRemovesRoboticSelfReferences() {
        val raw = "Hello! I am an AI and Main Jarvis bol raha hoon, aapka kaam ho jayega."
        val clean = HumanPersonaPrompt.sanitizeHumanOutput(raw)
        assertFalse(clean.lowercase().contains("i am an ai"))
        assertFalse(clean.lowercase().contains("main jarvis bol raha hoon"))
        assertTrue(clean.contains("aapka kaam ho jayega"))
    }

    @Test
    fun friendVsPoliteCallPersonaAdaptsTone() {
        val casual = HumanPersonaPrompt.buildCallPersonaReply("Rahul", "friend", "")
        val polite = HumanPersonaPrompt.buildCallPersonaReply("Sharma Ji", "work", "")
        assertTrue(casual.contains("Rahul"))
        assertTrue(casual.contains("yaar", ignoreCase = true))
        assertTrue(polite.contains("namaste", ignoreCase = true))
    }

    @Test
    fun urgentCallTriggersImmediateTakeoverLanguage() {
        val urgent = HumanPersonaPrompt.buildCallPersonaReply("Mom", "family", "urgent hospital emergency")
        assertTrue(urgent.lowercase().contains("urgent"))
    }

    @Test
    fun cybersecurityModeStaysStrictlyDefensive() {
        val prompt = HumanPersonaPrompt.buildSystemPrompt(
            userName = "Aarav",
            expertMode = ExpertMode.CYBERSECURITY,
            memoryContext = "",
            documentContext = "",
            webContext = "",
            routineSummary = ""
        )
        assertTrue(prompt.contains("defensive security", ignoreCase = true))
        assertTrue(prompt.contains("Never provide exploit payloads", ignoreCase = true))
    }
}
