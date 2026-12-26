package com.jarvis.mobile.automation

import org.json.JSONArray
import org.json.JSONObject

data class ParsedMacro(
    val triggerPhrase: String,
    val description: String,
    val actionsJson: String
)

/**
 * Parses no-code voice macro instructions (Hindi/Hinglish/English) into deterministic structured JSON action chains.
 * Example: "When I say Work Mode, turn off Wi-Fi, turn on Auto-Attend Calls, and set brightness to max"
 */
object MacroEngine {

    fun parseVoiceMacro(utterance: String): ParsedMacro? {
        val raw = utterance.trim()
        if (raw.isBlank()) return null

        val triggerMatch = Regex(
            """(?i)(?:when i say|whenever i say|if i say|jab main bolu|jab bolu)\s+['"]?([^,'".:]+?)['"]?(?:,|\s+then|\s+toh|\s+karo|\s+and|$)"""
        ).find(raw)

        val triggerPhrase = triggerMatch?.groupValues?.getOrNull(1)
            ?.trim()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: return null

        val bodyPart = raw.substring(triggerMatch.range.last + 1).trim()
        if (bodyPart.isBlank()) return null

        val clauses = bodyPart.split(Regex("""(?i)\s*(?:,| and | then | aur | phir )\s*"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val actions = JSONArray()
        for (clause in clauses) {
            val lc = clause.lowercase()
            when {
                lc.contains("auto-attend") || lc.contains("auto attend") || lc.contains("call attend") -> {
                    val enable = !(lc.contains("off") || lc.contains("disable") || lc.contains("band"))
                    actions.put(JSONObject().put("type", "auto_attend").put("value", if (enable) "on" else "off"))
                }
                lc.contains("whatsapp") || lc.contains("auto-pilot") || lc.contains("autopilot") -> {
                    val enable = !(lc.contains("off") || lc.contains("disable") || lc.contains("band"))
                    actions.put(JSONObject().put("type", "whatsapp_autopilot").put("value", if (enable) "on" else "off"))
                }
                lc.contains("wi-fi") || lc.contains("wifi") -> {
                    val enable = !(lc.contains("off") || lc.contains("disable") || lc.contains("band"))
                    actions.put(JSONObject().put("type", "wifi_panel").put("value", if (enable) "on" else "off"))
                }
                lc.contains("bluetooth") -> {
                    val enable = !(lc.contains("off") || lc.contains("disable") || lc.contains("band"))
                    actions.put(JSONObject().put("type", "bluetooth_settings").put("value", if (enable) "on" else "off"))
                }
                lc.contains("flashlight") || lc.contains("torch") -> {
                    val enable = !(lc.contains("off") || lc.contains("disable") || lc.contains("band"))
                    actions.put(JSONObject().put("type", "flashlight").put("value", if (enable) "on" else "off"))
                }
                lc.contains("brightness") -> {
                    val pct = when {
                        lc.contains("max") || lc.contains("full") || lc.contains("100") -> "100"
                        lc.contains("min") || lc.contains("low") || lc.contains("dim") -> "20"
                        else -> Regex("""\d{1,3}""").find(lc)?.value ?: "60"
                    }
                    actions.put(JSONObject().put("type", "brightness").put("value", pct))
                }
                lc.contains("hud") || lc.contains("driving mode") -> {
                    actions.put(JSONObject().put("type", "open_hud").put("value", "on"))
                }
                lc.startsWith("open ") || lc.startsWith("launch ") || lc.contains("kholo") -> {
                    val target = lc.replace(Regex("^(open|launch)\\s+"), "").replace("kholo", "").trim()
                    if (target.isNotBlank()) actions.put(JSONObject().put("type", "open_app").put("value", target))
                }
                lc.startsWith("say ") || lc.startsWith("speak ") -> {
                    val msg = clause.replace(Regex("(?i)^(say|speak)\\s+"), "").trim()
                    if (msg.isNotBlank()) actions.put(JSONObject().put("type", "speak").put("value", msg))
                }
                else -> {
                    actions.put(JSONObject().put("type", "assistant_command").put("value", clause))
                }
            }
        }

        if (actions.length() == 0) return null
        return ParsedMacro(
            triggerPhrase = triggerPhrase,
            description = bodyPart,
            actionsJson = actions.toString()
        )
    }
}
