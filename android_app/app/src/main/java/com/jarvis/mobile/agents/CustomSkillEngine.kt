package com.jarvis.mobile.agents

import com.jarvis.mobile.model.CustomSkillEntry
import org.json.JSONArray

data class ParsedCustomSkill(
    val triggerPhrase: String,
    val actions: List<String>
) {
    fun actionsJson(): String = JSONArray(actions).toString()
}

/**
 * Self-Evolving Voice Skills Engine:
 * Parses runtime voice commands like:
 *   "Naya skill banao: jab main coding start boloon toh wifi on karo aur youtube kholo"
 *   "Create skill: when I say gym time, do bluetooth settings aur play karo"
 * Stores them in SQLite `custom_skills` table and matches them at highest router priority.
 */
object CustomSkillEngine {

    fun parseNewSkillCommand(raw: String): ParsedCustomSkill? {
        val text = raw.trim()
        val hiRegex = Regex(
            """(?is)(?:naya\s+skill\s+(?:banao|bna|add\s*karo)|नया\s+स्किल\s+(?:बनाओ|जोड़ो))\s*[:\-]?\s*jab\s+(?:main|mai|mein)\s+(.+?)\s+(?:boloon|bolun|kahoon|kahu|bolu)\s+(?:toh|to|tab)\s+(.+?)(?:\s+karo|\s+kar|\s+करो)?$"""
        )
        hiRegex.find(text)?.let { m ->
            val trig = m.groupValues[1].trim().lowercase()
            val rhs = m.groupValues[2].trim()
            val actions = splitActions(rhs)
            if (trig.isNotBlank() && actions.isNotEmpty()) {
                return ParsedCustomSkill(trig, actions)
            }
        }

        val enRegex = Regex(
            """(?is)(?:create|add|teach)\s+(?:a\s+)?skill\s*[:\-]?\s*when\s+i\s+say\s+(.+?)\s*,?\s*(?:then\s+|do\s+)(.+)$"""
        )
        enRegex.find(text)?.let { m ->
            val trig = m.groupValues[1].trim().lowercase()
            val rhs = m.groupValues[2].trim()
            val actions = splitActions(rhs)
            if (trig.isNotBlank() && actions.isNotEmpty()) {
                return ParsedCustomSkill(trig, actions)
            }
        }

        return null
    }

    fun splitActions(rawActions: String): List<String> {
        return rawActions
            .split(Regex("""(?i)\s*(?:,|\s+aur\s+|\s+phir\s+|\s+and\s+|\s+then\s+|और|फिर)\s*"""))
            .map { it.trim().trimEnd('.') }
            .filter { it.isNotBlank() }
    }

    fun matchSkill(utterance: String, skills: List<CustomSkillEntry>): Pair<CustomSkillEntry, List<String>>? {
        val lower = utterance.trim().lowercase()
        val matched = skills
            .filter { it.enabled && it.triggerPhrase.isNotBlank() }
            .sortedByDescending { it.triggerPhrase.length }
            .firstOrNull { lower.contains(it.triggerPhrase.lowercase()) }
            ?: return null

        val list = mutableListOf<String>()
        runCatching {
            val arr = JSONArray(matched.actionsJson)
            for (i in 0 until arr.length()) {
                val cmd = arr.optString(i).trim()
                if (cmd.isNotBlank()) list.add(cmd)
            }
        }
        return if (list.isEmpty()) null else matched to list
    }
}
