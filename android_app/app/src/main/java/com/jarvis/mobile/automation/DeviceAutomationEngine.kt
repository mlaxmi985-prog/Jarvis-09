package com.jarvis.mobile.automation

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.nativecore.JarvisNativeEngine
import java.net.URLEncoder

enum class VolumeActionType { UP, DOWN, MUTE, UNMUTE }
enum class SystemNavType { HOME, BACK, RECENTS, NOTIFICATIONS, QUICK_SETTINGS }
enum class ScrollDirection { DOWN, UP, NEXT_REEL, LEFT, RIGHT }
enum class MediaCmd { PLAY_PAUSE, NEXT, PREVIOUS }
enum class RingerModeType { SILENT, VIBRATE, NORMAL }

sealed class ParsedDeviceAction {
    data class OpenApp(val appQuery: String) : ParsedDeviceAction()
    data class CallTarget(val target: String, val speakerOn: Boolean = false) : ParsedDeviceAction()
    data object CallLastMissed : ParsedDeviceAction()
    data class Flashlight(val enable: Boolean) : ParsedDeviceAction()
    data class Volume(val action: VolumeActionType) : ParsedDeviceAction()
    data class SetVolumePercent(val pct: Int) : ParsedDeviceAction()
    data class SetBrightness(val pct: Int) : ParsedDeviceAction()
    data class SetRingerMode(val mode: RingerModeType) : ParsedDeviceAction()
    data class OpenConnectivityPanel(val kind: String) : ParsedDeviceAction()
    data class SetAlarm(val hour24: Int, val minute: Int, val label: String) : ParsedDeviceAction()
    data class SetTimer(val minutes: Int, val label: String = "JARVIS Timer") : ParsedDeviceAction()
    data class SendSms(val recipient: String, val message: String) : ParsedDeviceAction()
    data class WhatsAppMessage(val target: String, val message: String) : ParsedDeviceAction()
    data class YouTubeSearchPlay(val query: String) : ParsedDeviceAction()
    data class MediaControl(val cmd: MediaCmd) : ParsedDeviceAction()
    data class NavigatePlace(val place: String) : ParsedDeviceAction()
    data class OpenCamera(val selfie: Boolean = false) : ParsedDeviceAction()
    data class ScrollGesture(val direction: ScrollDirection) : ParsedDeviceAction()
    data class ClickElement(val targetLabel: String) : ParsedDeviceAction()
    data class DeviceStatus(val scope: String) : ParsedDeviceAction()
    data object LockScreen : ParsedDeviceAction()
    data object TakeScreenshot : ParsedDeviceAction()
    data class SystemNav(val nav: SystemNavType) : ParsedDeviceAction()
    data class ScreenRecordControl(val start: Boolean) : ParsedDeviceAction()
    data class ProtocolActivate(val protocol: String) : ParsedDeviceAction()
    data class Create3dVideo(val idea: String) : ParsedDeviceAction()
}

data class DeviceActionResult(
    val executed: Boolean,
    val hindiConfirmation: String,
    val requiresBiometrics: Boolean = false,
    val launchedVideoIdea: String? = null,
    val launchedProtocol: String? = null,
    val requestedScreenRecord: Boolean? = null
)

/**
 * Priority Level-1 Instant Local OS Automation Engine:
 * Parses single & multi-step chained Hindi, Hinglish, and English commands BEFORE LLM inference
 * and emits crisp natural Indian Hindi (Devanagari) voice confirmations.
 */
object DeviceAutomationEngine {

    private val HINDI_APP_ALIASES = mapOf(
        "व्हाट्सएप" to "whatsapp",
        "व्हाट्सऐप" to "whatsapp",
        "वॉट्सऐप" to "whatsapp",
        "यूट्यूब" to "youtube",
        "कैमरा" to "camera",
        "सेटिंग्स" to "settings",
        "सेटिंग" to "settings",
        "क्रोम" to "chrome",
        "इंस्टाग्राम" to "instagram",
        "टेलीग्राम" to "telegram",
        "मैप्स" to "maps",
        "गैलरी" to "gallery",
        "फोटो" to "photos",
        "कैलकुलेटर" to "calculator",
        "जीमेल" to "gmail",
        "स्पॉटिफाई" to "spotify",
        "टरमक्स" to "termux",
        "फोन" to "phone",
        "फ़ोन" to "phone"
    )

    private val HINDI_DIGITS = mapOf(
        "एक" to 1, "दो" to 2, "तीन" to 3, "चार" to 4, "पांच" to 5, "पाँच" to 5,
        "छह" to 6, "छ:" to 6, "सात" to 7, "आठ" to 8, "नौ" to 9, "दस" to 10,
        "ग्यारह" to 11, "बारह" to 12,
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "chaar" to 4, "paanch" to 5, "panch" to 5,
        "chhah" to 6, "che" to 6, "saat" to 7, "aath" to 8, "nau" to 9, "das" to 10,
        "gyarah" to 11, "barah" to 12
    )

    /**
     * Parses multi-step chained commands like:
     * "Torch band karo aur brightness kam karo, phir YouTube kholo"
     * Safely avoids splitting inside quoted SMS/WhatsApp body payloads or "on and off".
     */
    fun parseChainedCommands(rawInput: String): List<ParsedDeviceAction> {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return emptyList()

        // Do not split SMS / WhatsApp message text clauses or video generation stories
        val lower = cleaned.lowercase()
        val hasMessagePayload = lower.contains("saying ") ||
            lower.contains("message bhejo") ||
            lower.contains("3d animation") ||
            lower.contains("3d anime") ||
            lower.contains("video banao")
        if (hasMessagePayload) {
            return parseCommand(cleaned)?.let { listOf(it) } ?: emptyList()
        }

        val protected = cleaned.replace(Regex("(?i)\\bon\\s+and\\s+off\\b"), "on_and_off")
        val segments = protected
            .split(Regex("""(?i)\s*(?:,\s*(?:phir|then|aur|and)?\s*|\s+phir\s+|\s+aur\s+|\s+then\s+|\s+and\s+|और|फिर)\s*"""))
            .map { it.replace("on_and_off", "on and off").trim() }
            .filter { it.isNotBlank() }

        if (segments.size <= 1) {
            return parseCommand(cleaned)?.let { listOf(it) } ?: emptyList()
        }

        val actions = segments.mapNotNull { seg -> parseCommand(seg) }
        return if (actions.isNotEmpty()) actions else listOfNotNull(parseCommand(cleaned))
    }

    fun parseCommand(rawInput: String): ParsedDeviceAction? {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return null
        val lower = cleaned.lowercase()

        // 0. 3D Anime / Animation Video Studio voice trigger
        Regex("""(?is)^(?:create\s+)?3d\s+(?:animation|anime|एनीमे|एनीमेशन)\s+(?:video\s+)?(?:banao|bana\s*do|create|make|बनाओ)\s*[:\-]?\s*(.+)$""")
            .find(cleaned)?.let { m ->
                val idea = m.groupValues[1].trim()
                if (idea.isNotBlank()) return ParsedDeviceAction.Create3dVideo(idea)
            }

        // 1. 1-Word Emergency / Mode Protocols
        when (lower) {
            "stealth", "stealth mode", "स्टील्थ" -> return ParsedDeviceAction.ProtocolActivate("stealth")
            "shift", "shift mode", "शिफ्ट मोड" -> return ParsedDeviceAction.ProtocolActivate("shift")
            "night", "night protocol", "नाइट मोड" -> return ParsedDeviceAction.ProtocolActivate("night")
        }

        // 2. Screen Recording Start / Stop
        if (matchesAny(lower, "screen record", "स्क्रीन रिकॉर्ड")) {
            val stop = hasWordOrToken(lower, "band", "stop", "off", "बंद")
            return ParsedDeviceAction.ScreenRecordControl(!stop)
        }

        // 3. System-Wide Accessibility Navigation, Quick Settings, Screenshot & Lock Screen
        if (matchesAny(lower, "screenshot", "स्क्रीनशॉट")) {
            return ParsedDeviceAction.TakeScreenshot
        }
        if (matchesAny(lower, "quick settings", "quick setting", "क्विक सेटिंग")) {
            return ParsedDeviceAction.SystemNav(SystemNavType.QUICK_SETTINGS)
        }
        if (matchesAny(lower, "lock screen", "lock phone", "phone lock", "screen lock", "स्क्रीन लॉक", "फोन लॉक")) {
            return ParsedDeviceAction.LockScreen
        }
        if (lower in listOf("go back", "back", "back jao", "piche jao", "पीछे जाओ", "बैक")) {
            return ParsedDeviceAction.SystemNav(SystemNavType.BACK)
        }
        if (lower in listOf("go home", "home screen", "home jao", "होम स्क्रीन", "होम जाओ")) {
            return ParsedDeviceAction.SystemNav(SystemNavType.HOME)
        }
        if (matchesAny(lower, "recent apps", "open recents", "show recents", "रीसेंट")) {
            return ParsedDeviceAction.SystemNav(SystemNavType.RECENTS)
        }
        if (matchesAny(lower, "open notifications", "show notifications", "notification panel", "नोटिफिकेशन")) {
            return ParsedDeviceAction.SystemNav(SystemNavType.NOTIFICATIONS)
        }

        // 4. Screen & Gesture Control (Scroll / Swipe / Skip Ad / Click UI text)
        if (matchesAny(lower, "next reel", "next video", "अगली रील", "अगला वीडियो")) {
            return ParsedDeviceAction.ScrollGesture(ScrollDirection.NEXT_REEL)
        }
        if (matchesAny(lower, "niche scroll", "scroll down", "नीचे स्क्रॉल", "neeche scroll")) {
            return ParsedDeviceAction.ScrollGesture(ScrollDirection.DOWN)
        }
        if (matchesAny(lower, "upar jao", "scroll up", "ऊपर जाओ", "ऊपर स्क्रॉल", "upar scroll")) {
            return ParsedDeviceAction.ScrollGesture(ScrollDirection.UP)
        }
        if (matchesAny(lower, "swipe left", "बाएँ स्वाइप", "left swipe")) {
            return ParsedDeviceAction.ScrollGesture(ScrollDirection.LEFT)
        }
        if (matchesAny(lower, "swipe right", "दाएँ स्वाइप", "right swipe")) {
            return ParsedDeviceAction.ScrollGesture(ScrollDirection.RIGHT)
        }
        if (lower in listOf("skip ad", "skip ads", "ad skip karo", "ऐड स्किप करो")) {
            return ParsedDeviceAction.ClickElement("Skip ad")
        }
        Regex("""(?i)^(?:click|tap|press)\s+(?:on\s+)?(.+)$""").find(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedDeviceAction.ClickElement(target)
        }
        Regex("""(?i)^(.+?)\s+(?:par|pe|को|पर)\s+(?:click|tap|क्लिक|टैप)\s*(?:karo|करो)?$""").find(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedDeviceAction.ClickElement(target)
        }

        // 5. WhatsApp Smart Send
        Regex("""(?is)(?:whatsapp|व्हाट्सएप|व्हाट्सऐप)\s+(?:par|pe|on|पर)?\s*(.+?)\s+(?:ko|to|को)\s+(?:message|msg|मैसेज)\s+(?:bhejo|send|करो|भेजो)\s*(.+)$""")
            .find(cleaned)?.let { m ->
                val who = m.groupValues[1].trim()
                val msg = m.groupValues[2].trim()
                if (who.isNotBlank() && msg.isNotBlank()) {
                    return ParsedDeviceAction.WhatsAppMessage(who, msg)
                }
            }

        // 6. YouTube Search & Play / Media Keys
        Regex("""(?is)(?:youtube|यूट्यूब)\s+(?:par|pe|on|पर)\s+(.+?)\s+(?:chalao|play|search|dekho|चलाओ|लगाओ)$""")
            .find(cleaned)?.let { m ->
                val q = m.groupValues[1].trim()
                if (q.isNotBlank()) return ParsedDeviceAction.YouTubeSearchPlay(q)
            }
        if (matchesAny(lower, "next song", "next track", "अगला गाना")) {
            return ParsedDeviceAction.MediaControl(MediaCmd.NEXT)
        }
        if (matchesAny(lower, "previous song", "prev song", "पिछला गाना")) {
            return ParsedDeviceAction.MediaControl(MediaCmd.PREVIOUS)
        }
        if (lower in listOf("play karo", "pause karo", "play pause", "pause music", "play music", "pause", "चलाओ", "रोको")) {
            return ParsedDeviceAction.MediaControl(MediaCmd.PLAY_PAUSE)
        }

        // 7. Maps Navigation & Camera Selfie
        Regex("""(?is)^(.+?)\s+(?:ka|ki|के|का)\s+(?:rasta|route|navigation)\s+(?:dikhao|batao|दिखाओ|बताओ)$""")
            .find(cleaned)?.let { m ->
                val place = m.groupValues[1].trim()
                if (place.isNotBlank()) return ParsedDeviceAction.NavigatePlace(place)
            }
        Regex("""(?is)^navigate\s+to\s+(.+)$""").find(cleaned)?.let { m ->
            val place = m.groupValues[1].trim()
            if (place.isNotBlank()) return ParsedDeviceAction.NavigatePlace(place)
        }
        if (matchesAny(lower, "selfie", "सेल्फी")) {
            return ParsedDeviceAction.OpenCamera(selfie = true)
        }

        // 8. Brightness / Ringer / Volume % / Connectivity Panels / Timer
        if (matchesAny(lower, "brightness", "ब्राइटनेस", "roshni")) {
            val num = Regex("""(\d{1,3})""").find(lower)?.groupValues?.get(1)?.toIntOrNull()
            val pct = when {
                num != null -> num.coerceIn(5, 100)
                matchesAny(lower, "full", "max", "high", "zyada", "ज़्यादा", "पूरी") -> 100
                matchesAny(lower, "half", "medium", "आधी") -> 50
                else -> 22
            }
            return ParsedDeviceAction.SetBrightness(pct)
        }
        if (matchesAny(lower, "phone silent", "silent mode", "साइलेंट मोड", "mute phone") || lower == "silent") {
            return ParsedDeviceAction.SetRingerMode(RingerModeType.SILENT)
        }
        if (matchesAny(lower, "vibrate mode", "phone vibrate", "वाइब्रेट")) {
            return ParsedDeviceAction.SetRingerMode(RingerModeType.VIBRATE)
        }
        if (matchesAny(lower, "phone normal", "normal mode", "ring mode", "सामान्य मोड")) {
            return ParsedDeviceAction.SetRingerMode(RingerModeType.NORMAL)
        }
        if (matchesAny(lower, "wi-fi", "wifi", "वाईफाई") && matchesAny(lower, "setting", "kholo", "open", "on", "off", "खोलो")) {
            return ParsedDeviceAction.OpenConnectivityPanel("wifi")
        }
        if (matchesAny(lower, "bluetooth", "ब्लूटूथ") && matchesAny(lower, "setting", "kholo", "open", "on", "off", "खोलो")) {
            return ParsedDeviceAction.OpenConnectivityPanel("bluetooth")
        }
        if (matchesAny(lower, "hotspot", "हॉटस्पॉट")) {
            return ParsedDeviceAction.OpenConnectivityPanel("hotspot")
        }

        // Volume explicit percentage e.g. "volume 60% karo"
        Regex("""(?i)(?:volume|आवाज़|sound)\s+(?:ko\s+)?(\d{1,3})\s*%?""").find(lower)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull()
            if (pct != null) return ParsedDeviceAction.SetVolumePercent(pct.coerceIn(0, 100))
        }

        // 9. Torch / Flashlight ON / OFF
        if (matchesAny(lower, "torch", "flashlight", "flash light", "टॉर्च", "फ्लैशलाइट", "फ़्लैशलाइट", "फ्लैश लाइट")) {
            val turnOff = hasWordOrToken(lower, "off", "band", "bnd", "close", "disable", "बंद", "ऑफ", "बुझा")
            val turnOn = hasWordOrToken(lower, "on", "jala", "chalu", "start", "enable", "ऑन", "जला", "चालू")
            if (turnOff && !turnOn) return ParsedDeviceAction.Flashlight(false)
            if (turnOn || matchesAny(lower, "torch", "flashlight", "टॉर्च")) {
                return ParsedDeviceAction.Flashlight(!turnOff)
            }
        }

        // 10. Volume Up / Down / Mute / Unmute
        if (matchesAny(lower, "volume", "awaaz", "awaz", "sound", "वॉल्यूम", "आवाज़", "आवाज", "साउंड", "mute", "unmute", "म्यूट")) {
            return when {
                hasWordOrToken(lower, "unmute", "अनम्यूट") -> ParsedDeviceAction.Volume(VolumeActionType.UNMUTE)
                hasWordOrToken(lower, "mute", "म्यूट", "chup") -> ParsedDeviceAction.Volume(VolumeActionType.MUTE)
                matchesAny(lower, "increase", "raise", "high", "max", "full", "badhao", "badha", "tej", "tez", "ऊपर", "बढ़ा", "तेज", "ज्यादा") ||
                    hasWordOrToken(lower, "up") ->
                    ParsedDeviceAction.Volume(VolumeActionType.UP)
                matchesAny(lower, "down", "decrease", "lower", "low", "kam", "ghatao", "नीचे", "कम", "धीमा") ->
                    ParsedDeviceAction.Volume(VolumeActionType.DOWN)
                else -> null
            }
        }

        // 11. Battery / RAM / CPU / Phone Status
        if ((matchesAny(lower, "battery", "बैटरी", "ram", "रैम", "cpu", "सीपीयू") &&
                matchesAny(
                    lower,
                    "status", "health", "kitni", "kitna", "check", "batao", "bata", "batayo", "dikhao",
                    "percent", "free", "level", "what is", "tell me", "kya hai", "kitni hai",
                    "कितनी", "कितना", "स्टेटस", "बताओ", "बता", "क्या है", "दिखाओ", "है"
                )) ||
            lower in listOf("battery", "ram", "cpu", "ram status", "battery status", "cpu status", "phone health", "system status")
        ) {
            val scope = when {
                lower.contains("ram") || lower.contains("रैम") -> "ram"
                lower.contains("battery") || lower.contains("बैटरी") -> "battery"
                lower.contains("cpu") -> "cpu"
                else -> "all"
            }
            return ParsedDeviceAction.DeviceStatus(scope)
        }

        // 12. Timer / Alarm
        if (matchesAny(lower, "timer", "टाइमर")) {
            val mins = Regex("""(\d{1,3})""").find(lower)?.groupValues?.get(1)?.toIntOrNull()
            if (mins != null && mins > 0) return ParsedDeviceAction.SetTimer(mins)
        }
        if (matchesAny(lower, "alarm", "अलार्म", "wake me")) {
            parseAlarm(lower)?.let { return it }
        }

        // 13. Last Missed Call / Speaker Call / SMS / Call / Open App
        if (matchesAny(lower, "last missed call", "missed call ko call", "पिछली मिस्ड कॉल")) {
            return ParsedDeviceAction.CallLastMissed
        }
        Regex("""(?is)speaker\s+on\s+karke\s+(.+?)\s+(?:ko|to|को)\s+(?:call|फोन|कॉल)\s*(?:lagao|karo|लगाओ|करो)?$""")
            .find(cleaned)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank()) return ParsedDeviceAction.CallTarget(target, speakerOn = true)
            }

        parseSms(cleaned, lower)?.let { return it }
        parseCall(cleaned, lower)?.let { return it }
        parseOpenApp(cleaned, lower)?.let { return it }

        return null
    }

    private fun parseAlarm(lower: String): ParsedDeviceAction.SetAlarm? {
        var normalized = lower
        for ((word, num) in HINDI_DIGITS) {
            normalized = normalized.replace(Regex("(?<=^|\\s)${Regex.escape(word)}(?=\\s|$)"), num.toString())
        }
        val timeMatch = Regex("""(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?""").find(normalized)
            ?: return null
        var hour = timeMatch.groupValues[1].toIntOrNull() ?: return null
        val minute = timeMatch.groupValues[2].toIntOrNull() ?: 0
        val mer = timeMatch.groupValues[3].replace(".", "").lowercase()

        val isEvening = mer == "pm" || matchesAny(normalized, "shaam", "sham", "raat", "rat", "dopahar", "evening", "night", "शाम", "रात", "दोपहर")
        val isMorning = mer == "am" || matchesAny(normalized, "subah", "morning", "सुबह", "सवेरे")

        if (hour !in 0..23 || minute !in 0..59) return null
        if (isEvening && hour in 1..11) hour += 12
        else if (isMorning && hour == 12) hour = 0
        return ParsedDeviceAction.SetAlarm(hour24 = hour, minute = minute, label = "JARVIS Alarm")
    }

    private fun parseSms(raw: String, lower: String): ParsedDeviceAction.SendSms? {
        val enPattern = Regex("""(?i)(?:send\s+(?:an?\s+)?(?:sms|text|message)|sms|text)\s+(?:to\s+)?(.+?)\s+(?:saying|that|message|:)\s+(.+)$""")
        enPattern.find(raw)?.let { m ->
            val target = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            if (target.isNotBlank() && body.isNotBlank()) return ParsedDeviceAction.SendSms(target, body)
        }
        val hiPattern = Regex("""(?i)^(.+?)\s+(?:ko|par|pe|को|पर|पे)\s+(?:sms|message|msg|मैसेज|एसएमएस|संदेश)\s+(?:bhejo|karo|likho|send|करो|भेजो)\s*(?:ki|that|कि|:)?\s*(.+)$""")
        hiPattern.find(raw)?.let { m ->
            val target = m.groupValues[1].trim()
            val body = m.groupValues[2].trim()
            if (target.isNotBlank() && body.isNotBlank()) return ParsedDeviceAction.SendSms(target, body)
        }
        if (matchesAny(lower, "send sms to", "sms bhejo", "मैसेज भेजो")) {
            val digits = Regex("""\+?\d[\d\s-]{5,}""").find(raw)
            if (digits != null) {
                val after = raw.substring(digits.range.last + 1)
                    .replace(Regex("""(?i)^(?:\s*(?:saying|that|ki|कि|message|sms|bhejo|करो|भेजो)\s*)+"""), "")
                    .trim()
                if (after.isNotBlank()) {
                    return ParsedDeviceAction.SendSms(digits.value.replace(Regex("[\\s-]"), ""), after)
                }
            }
        }
        return null
    }

    private fun parseCall(raw: String, lower: String): ParsedDeviceAction.CallTarget? {
        if (!matchesAny(lower, "call", "dial", "phone lagao", "ring", "कॉल", "फोन लगाओ", "फ़ोन लगाओ", "डायल")) {
            return null
        }
        if (matchesAny(lower, "auto-attend", "auto attend", "call log", "call summary", "call setting")) {
            return null
        }
        Regex("""(?i)^(?:please\s+)?(?:call|dial|phone|ring)\s+(?:to\s+)?(.+?)(?:\s+(?:please|now|karo|kar|lagao))?$""")
            .find(raw)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank() && !target.equals("me", true)) return ParsedDeviceAction.CallTarget(target)
            }
        Regex("""(?i)^(.+?)\s+(?:ko|to|को)\s+(?:call|phone|ring|कॉल|फोन|फ़ोन)\s*(?:lagao|karo|kar|mila|मिलाओ|करो|लगाओ)?$""")
            .find(raw)?.let { m ->
                val target = m.groupValues[1].trim()
                if (target.isNotBlank()) return ParsedDeviceAction.CallTarget(target)
            }
        return null
    }

    private fun parseOpenApp(raw: String, lower: String): ParsedDeviceAction.OpenApp? {
        Regex("""(?i)^(?:please\s+)?(?:open|launch|start)\s+(?:the\s+)?(?:app\s+)?(.+?)(?:\s+app)?$""")
            .find(raw)?.let { m ->
                val app = normalizeAppAlias(m.groupValues[1])
                if (app.isNotBlank()) return ParsedDeviceAction.OpenApp(app)
            }
        Regex("""(?i)^(.+?)\s+(?:app\s+)?(?:kholo|open\s*karo|chala\s*do|start\s*karo|खोलो|ओपन\s*करो|चला\s*दो)$""")
            .find(raw)?.let { m ->
                val app = normalizeAppAlias(m.groupValues[1])
                if (app.isNotBlank()) return ParsedDeviceAction.OpenApp(app)
            }
        if (matchesAny(lower, "खोलो", "ओपन")) {
            val cleanedApp = raw.replace(Regex("""(खोलो|ओपन|करो|ऐप|जरा)"""), "").trim()
            val mapped = normalizeAppAlias(cleanedApp)
            if (mapped.isNotBlank()) return ParsedDeviceAction.OpenApp(mapped)
        }
        return null
    }

    private fun normalizeAppAlias(rawName: String): String {
        val trimmed = rawName.trim().lowercase()
        return HINDI_APP_ALIASES[trimmed] ?: trimmed
    }

    private fun matchesAny(haystack: String, vararg tokens: String): Boolean =
        tokens.any { haystack.contains(it) }

    private fun hasWordOrToken(haystack: String, vararg tokens: String): Boolean =
        tokens.any { tok ->
            if (tok.all { it in 'a'..'z' }) {
                Regex("""\b${Regex.escape(tok)}\b""").containsMatchIn(haystack)
            } else {
                haystack.contains(tok)
            }
        }

    // --- Android Runtime Execution ---

    fun executeChain(
        context: Context,
        db: JarvisDatabase,
        controller: DeviceController,
        actions: List<ParsedDeviceAction>
    ): DeviceActionResult {
        if (actions.isEmpty()) return DeviceActionResult(false, "")
        if (actions.size == 1) return execute(context, db, controller, actions.first())

        val confirmations = mutableListOf<String>()
        var anyBio = false
        var videoIdea: String? = null
        var proto: String? = null
        var recReq: Boolean? = null

        for (act in actions) {
            val r = execute(context, db, controller, act)
            if (r.requiresBiometrics) anyBio = true
            if (r.launchedVideoIdea != null) videoIdea = r.launchedVideoIdea
            if (r.launchedProtocol != null) proto = r.launchedProtocol
            if (r.requestedScreenRecord != null) recReq = r.requestedScreenRecord
            confirmations.add(r.hindiConfirmation.removePrefix("जी बॉस, ").trim().trimEnd('।'))
        }
        val combined = "जी बॉस, " + confirmations.joinToString(", और ") + "।"
        return DeviceActionResult(
            executed = true,
            hindiConfirmation = combined,
            requiresBiometrics = anyBio,
            launchedVideoIdea = videoIdea,
            launchedProtocol = proto,
            requestedScreenRecord = recReq
        )
    }

    @SuppressLint("MissingPermission")
    fun execute(
        context: Context,
        db: JarvisDatabase,
        controller: DeviceController,
        action: ParsedDeviceAction
    ): DeviceActionResult {
        return when (action) {
            is ParsedDeviceAction.Create3dVideo ->
                DeviceActionResult(
                    executed = true,
                    hindiConfirmation = "जी बॉस, '${action.idea}' के लिए 3D 9:16 एनीमेशन स्क्रिप्ट और हिंदी वॉइसओवर तैयार कर रहा हूँ।",
                    launchedVideoIdea = action.idea
                )

            is ParsedDeviceAction.ProtocolActivate ->
                DeviceActionResult(
                    executed = true,
                    hindiConfirmation = "जी बॉस, '${action.protocol}' प्रोटोकॉल सक्रिय कर दिया गया है।",
                    launchedProtocol = action.protocol
                )

            is ParsedDeviceAction.ScreenRecordControl ->
                DeviceActionResult(
                    executed = true,
                    hindiConfirmation = if (action.start) "जी बॉस, स्क्रीन रिकॉर्डिंग अनुरोध शुरू कर दिया है।" else "जी बॉस, स्क्रीन रिकॉर्डिंग बंद कर दी गई है।",
                    requestedScreenRecord = action.start
                )

            is ParsedDeviceAction.TakeScreenshot -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                val msg = if (acc == null) {
                    "जी बॉस, स्क्रीनशॉट लेने के लिए Accessibility सेटिंग चालू करें।"
                } else if (acc.takeScreenshot()) {
                    "जी बॉस, स्क्रीनशॉट ले लिया है।"
                } else {
                    "बॉस, स्क्रीनशॉट Android 9+ पर उपलब्ध है।"
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.LockScreen -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                val msg = if (acc == null) {
                    "जी बॉस, स्क्रीन लॉक के लिए Accessibility चालू करें।"
                } else if (acc.lockScreen()) {
                    "जी बॉस, स्क्रीन लॉक कर दी है।"
                } else {
                    "बॉस, लॉक स्क्रीन Android 9+ पर समर्थित है।"
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.SystemNav -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                if (acc == null) {
                    DeviceActionResult(true, "जी बॉस, नेविगेशन के लिए Accessibility चालू करें।")
                } else {
                    when (action.nav) {
                        SystemNavType.HOME -> { acc.goHome(); DeviceActionResult(true, "जी बॉस, होम स्क्रीन पर आ गए हैं।") }
                        SystemNavType.BACK -> { acc.goBack(); DeviceActionResult(true, "जी बॉस, बैक कर दिया है।") }
                        SystemNavType.RECENTS -> { acc.openRecents(); DeviceActionResult(true, "जी बॉस, रीसेंट ऐप्स खोल दिए हैं।") }
                        SystemNavType.NOTIFICATIONS -> { acc.openNotificationsShade(); DeviceActionResult(true, "जी बॉस, नोटिफिकेशन पैनल खोल दिया है।") }
                        SystemNavType.QUICK_SETTINGS -> { acc.openQuickSettings(); DeviceActionResult(true, "जी बॉस, क्विक सेटिंग्स खोल दी हैं।") }
                    }
                }
            }

            is ParsedDeviceAction.ScrollGesture -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                if (acc == null) {
                    DeviceActionResult(true, "जी बॉस, स्क्रॉल और स्वाइप के लिए Accessibility चालू करें।")
                } else {
                    val okMsg = when (action.direction) {
                        ScrollDirection.DOWN -> { acc.scrollDown(false); "जी बॉस, नीचे स्क्रॉल कर दिया है।" }
                        ScrollDirection.UP -> { acc.scrollUp(); "जी बॉस, ऊपर स्क्रॉल कर दिया है।" }
                        ScrollDirection.NEXT_REEL -> { acc.scrollDown(true); "जी बॉस, अगली रील पर स्वाइप कर दिया है।" }
                        ScrollDirection.LEFT -> { acc.swipeLeft(); "जी बॉस, बाएँ स्वाइप कर दिया है।" }
                        ScrollDirection.RIGHT -> { acc.swipeRight(); "जी बॉस, दाएँ स्वाइप कर दिया है।" }
                    }
                    DeviceActionResult(true, okMsg)
                }
            }

            is ParsedDeviceAction.ClickElement -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                val msg = if (acc == null) {
                    "जी बॉस, ऑटो-क्लिक के लिए Accessibility चालू करें।"
                } else if (acc.clickElementByText(action.targetLabel)) {
                    "जी बॉस, '${action.targetLabel}' पर क्लिक कर दिया है।"
                } else {
                    "बॉस, स्क्रीन पर '${action.targetLabel}' नहीं मिला।"
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.Flashlight -> {
                val res = controller.setFlashlight(action.enable)
                val msg = res.fold(
                    onSuccess = {
                        if (action.enable) "जी बॉस, टॉर्च ऑन कर दी है।"
                        else "जी बॉस, टॉर्च बंद कर दी है।"
                    },
                    onFailure = { "बॉस, टॉर्च कंट्रोल में समस्या आई: ${it.message}" }
                )
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.SetBrightness -> {
                val res = controller.setScreenBrightnessPercent(action.pct)
                val msg = res.fold(
                    onSuccess = { "जी बॉस, ब्राइटनेस ${action.pct}% पर सेट कर दी है।" },
                    onFailure = { "जी बॉस, ब्राइटनेस बदलने के लिए सेटिंग्स अनुमति दें।" }
                )
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.SetRingerMode -> {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val msg = if (am == null) {
                    "ऑडियो सेवा उपलब्ध नहीं है।"
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    action.mode == RingerModeType.SILENT &&
                    nm?.isNotificationPolicyAccessGranted == false
                ) {
                    runCatching {
                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    "जी बॉस, साइलेंट मोड के लिए Do Not Disturb अनुमति खोल दी है।"
                } else {
                    am.ringerMode = when (action.mode) {
                        RingerModeType.SILENT -> AudioManager.RINGER_MODE_SILENT
                        RingerModeType.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
                        RingerModeType.NORMAL -> AudioManager.RINGER_MODE_NORMAL
                    }
                    when (action.mode) {
                        RingerModeType.SILENT -> "जी बॉस, फ़ोन साइलेंट मोड पर कर दिया है।"
                        RingerModeType.VIBRATE -> "जी बॉस, फ़ोन वाइब्रेट मोड पर कर दिया है।"
                        RingerModeType.NORMAL -> "जी बॉस, फ़ोन सामान्य रिंग मोड पर कर दिया है।"
                    }
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.OpenConnectivityPanel -> {
                when (action.kind) {
                    "wifi" -> {
                        controller.openWifiSettingsPanel()
                        DeviceActionResult(true, "जी बॉस, वाई-फ़ाई सेटिंग्स खोल दी हैं।")
                    }
                    "bluetooth" -> {
                        controller.openBluetoothSettings()
                        DeviceActionResult(true, "जी बॉस, ब्लूटूथ सेटिंग्स खोल दी हैं।")
                    }
                    else -> {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        DeviceActionResult(true, "जी बॉस, हॉटस्पॉट और नेटवर्क सेटिंग्स खोल दी हैं।")
                    }
                }
            }

            is ParsedDeviceAction.SetVolumePercent -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                val msg = if (am == null) {
                    "ऑडियो सेवा उपलब्ध नहीं है।"
                } else {
                    val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val target = ((action.pct / 100f) * max).toInt().coerceIn(0, max)
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
                    "जी बॉस, वॉल्यूम ${action.pct}% पर सेट कर दिया है।"
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.Volume -> {
                val msg = adjustVolume(context, action.action)
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.SetTimer -> {
                val res = controller.setTimer(action.minutes * 60, action.label)
                val msg = res.fold(
                    onSuccess = { "जी बॉस, ${action.minutes} मिनट का टाइमर लगा दिया है।" },
                    onFailure = { "बॉस, टाइमर सेट नहीं हो सका।" }
                )
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.SetAlarm -> {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, action.hour24)
                    putExtra(AlarmClock.EXTRA_MINUTES, action.minute)
                    putExtra(AlarmClock.EXTRA_MESSAGE, action.label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val ok = runCatching { context.startActivity(intent) }.isSuccess
                val msg = if (ok) {
                    "जी बॉस, %02d:%02d का अलार्म सेट कर दिया है।".format(action.hour24, action.minute)
                } else {
                    "बॉस, अलार्म ऐप खुल नहीं पाया।"
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.OpenApp -> {
                val msg = openAppSmart(context, controller, action.appQuery)
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.YouTubeSearchPlay -> {
                val enc = URLEncoder.encode(action.query, "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$enc")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
                DeviceActionResult(true, "जी बॉस, यूट्यूब पर '${action.query}' खोल दिया है।")
            }

            is ParsedDeviceAction.MediaControl -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                if (am != null) {
                    val code = when (action.cmd) {
                        MediaCmd.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                        MediaCmd.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                        MediaCmd.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                    }
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
                val msg = when (action.cmd) {
                    MediaCmd.PLAY_PAUSE -> "जी बॉस, मीडिया प्ले या पॉज़ कर दिया है।"
                    MediaCmd.NEXT -> "जी बॉस, अगला गाना चला दिया है।"
                    MediaCmd.PREVIOUS -> "जी बॉस, पिछला गाना चला दिया है।"
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.NavigatePlace -> {
                val enc = URLEncoder.encode(action.place, "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$enc")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val fallback = Intent(Intent.ACTION_VIEW, Uri.parse("https://maps.google.com/?q=$enc")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }.onFailure {
                    runCatching { context.startActivity(fallback) }
                }
                DeviceActionResult(true, "जी बॉस, ${action.place} का रास्ता मैप्स पर खोल दिया है।")
            }

            is ParsedDeviceAction.OpenCamera -> {
                val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                    if (action.selfie) {
                        putExtra("android.intent.extras.CAMERA_FACING", 1)
                        putExtra("com.google.assistant.extra.USE_FRONT_CAMERA", true)
                    }
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
                DeviceActionResult(true, if (action.selfie) "जी बॉस, फ्रंट सेल्फी कैमरा खोल दिया है।" else "जी बॉस, कैमरा खोल दिया है।")
            }

            is ParsedDeviceAction.CallLastMissed -> {
                val hasCallLog = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED
                if (!hasCallLog) {
                    return DeviceActionResult(true, "जी बॉस, पिछली मिस्ड कॉल देखने के लिए कॉल लॉग अनुमति दें।")
                }
                var number = ""
                runCatching {
                    context.contentResolver.query(
                        CallLog.Calls.CONTENT_URI,
                        arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.TYPE),
                        "${CallLog.Calls.TYPE} = ?",
                        arrayOf(CallLog.Calls.MISSED_TYPE.toString()),
                        "${CallLog.Calls.DATE} DESC"
                    )?.use { cur ->
                        if (cur.moveToFirst()) number = cur.getString(0).orEmpty()
                    }
                }
                if (number.isBlank()) {
                    return DeviceActionResult(true, "जी बॉस, हाल में कोई मिस्ड कॉल नहीं मिली।")
                }
                val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
                val intent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
                DeviceActionResult(true, "जी बॉस, पिछली मिस्ड कॉल $number पर कॉल लगा रहा हूँ।")
            }

            is ParsedDeviceAction.CallTarget -> {
                val (display, phone) = resolveContactNumber(context, db, action.target)
                if (phone.isBlank()) {
                    return DeviceActionResult(true, "बॉस, '${action.target}' का नंबर नहीं मिला—कृपया कॉन्टैक्ट अनुमति जांचें या नंबर बोलें।")
                }
                if (action.speakerOn) {
                    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    @Suppress("DEPRECATION")
                    runCatching { am?.isSpeakerphoneOn = true }
                }
                val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
                val callIntent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL).apply {
                    data = Uri.parse("tel:$phone")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(callIntent) }.getOrElse {
                    return DeviceActionResult(true, "कॉल शुरू नहीं हो सकी: ${it.message}")
                }
                val confirm = if (action.speakerOn) {
                    "जी बॉस, स्पीकर ऑन करके $display को कॉल लगा रहा हूँ।"
                } else if (hasCallPerm) {
                    "जी बॉस, $display को कॉल लगा रहा हूँ।"
                } else {
                    "जी बॉस, $display का नंबर डायलर में खोल दिया है।"
                }
                DeviceActionResult(true, confirm)
            }

            is ParsedDeviceAction.WhatsAppMessage -> {
                val (display, rawPhone) = resolveContactNumber(context, db, action.target)
                val cleanDigits = rawPhone.replace("+", "").replace(Regex("[^0-9]"), "")
                val encodedMsg = URLEncoder.encode(action.message, "UTF-8")
                if (cleanDigits.length >= 8) {
                    val waIntent = Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://api.whatsapp.com/send?phone=$cleanDigits&text=$encodedMsg")
                    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    val launched = runCatching { context.startActivity(waIntent) }.isSuccess
                    if (launched) {
                        JarvisAccessibilityEngine.currentInstance()?.typeAndSendInForegroundApp(action.message)
                        return DeviceActionResult(
                            true,
                            "जी बॉस, व्हाट्सऐप पर $display को '${action.message}' भेजने के लिए चैट तैयार कर दी है।"
                        )
                    }
                }
                controller.openAppByQuery("whatsapp")
                DeviceActionResult(
                    true,
                    "जी बॉस, व्हाट्सऐप खोल दिया है — '$display' का नंबर मिलने पर ऑटो-फ़िल हो जाएगा।"
                )
            }

            is ParsedDeviceAction.SendSms -> {
                val (display, phone) = resolveContactNumber(context, db, action.recipient)
                if (phone.isBlank()) {
                    return DeviceActionResult(true, "बॉस, '${action.recipient}' का नंबर नहीं मिला।")
                }
                val res = controller.sendSms(phone, action.message)
                val msg = res.fold(
                    onSuccess = { "जी बॉस, $display को एसएमएस भेज दिया है।" },
                    onFailure = { "बॉस, एसएमएस नहीं भेजा जा सका: ${it.message}" }
                )
                DeviceActionResult(true, msg, requiresBiometrics = true)
            }

            is ParsedDeviceAction.DeviceStatus -> {
                val h = controller.getDeviceHealth()
                val nat = JarvisNativeEngine.readTelemetry()
                val chargeTxt = if (h.isCharging) "चार्जिंग पर है" else "बैटरी पर चल रहा है"
                val reply = when (action.scope) {
                    "battery" -> "जी बॉस, बैटरी अभी ${h.batteryPct}% है और फोन $chargeTxt।"
                    "ram" -> "जी बॉस, अभी ${h.ramAvailMb} एमबी रैम खाली है (कुल ${h.ramTotalMb} एमबी)।"
                    "cpu" -> "जी बॉस, सीपीयू लोड ${nat.cpuPct}% है और ${nat.threads} सक्रिय थ्रेड चल रहे हैं।"
                    else -> "जी बॉस, बैटरी ${h.batteryPct}% ($chargeTxt), सीपीयू ${nat.cpuPct}%, और ${h.ramAvailMb} एमबी रैम खाली है।"
                }
                DeviceActionResult(true, reply)
            }
        }
    }

    private fun openAppSmart(context: Context, controller: DeviceController, appQuery: String): String {
        val q = appQuery.lowercase().trim()
        val pmResult = controller.openAppByQuery(q)
        if (pmResult.isSuccess) {
            val label = pmResult.getOrThrow().removePrefix("Launched ").trim()
            return "जी बॉस, $label खोल दिया है।"
        }
        val fallbackIntent = when {
            q.contains("setting") -> Intent(Settings.ACTION_SETTINGS)
            q.contains("camera") -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            q.contains("phone") || q.contains("dial") -> Intent(Intent.ACTION_DIAL)
            q.contains("whatsapp") -> context.packageManager.getLaunchIntentForPackage("com.whatsapp")
            q.contains("youtube") -> context.packageManager.getLaunchIntentForPackage("com.google.android.youtube")
            else -> null
        }
        if (fallbackIntent != null) {
            fallbackIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(fallbackIntent) }.isSuccess) {
                return "जी बॉस, $appQuery खोल दिया है।"
            }
        }
        return "बॉस, '$appQuery' ऐप फोन में नहीं मिला।"
    }

    private fun adjustVolume(context: Context, type: VolumeActionType): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "ऑडियो सेवा उपलब्ध नहीं है।"
        return runCatching {
            when (type) {
                VolumeActionType.UP -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    "जी बॉस, आवाज़ बढ़ा दी है।"
                }
                VolumeActionType.DOWN -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    "जी बॉस, आवाज़ कम कर दी है।"
                }
                VolumeActionType.MUTE -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    runCatching { am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0) }
                    "जी बॉस, आवाज़ म्यूट कर दी है।"
                }
                VolumeActionType.UNMUTE -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    runCatching { am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0) }
                    "जी बॉस, आवाज़ अनम्यूट कर दी है।"
                }
            }
        }.getOrElse { err ->
            "बॉस, वॉल्यूम बदलने के लिए Do Not Disturb अनुमति आवश्यक है: ${err.message}"
        }
    }

    @SuppressLint("Range")
    private fun resolveContactNumber(context: Context, db: JarvisDatabase, query: String): Pair<String, String> {
        val digitsOnly = query.replace(Regex("[^+0-9]"), "")
        if (digitsOnly.replace("+", "").length >= 6) {
            return query to digitsOnly
        }
        val vipMatch = db.listVipContacts().firstOrNull {
            it.name.equals(query, ignoreCase = true) || it.name.contains(query, ignoreCase = true)
        }
        if (vipMatch != null && vipMatch.phone.isNotBlank()) {
            return vipMatch.name to vipMatch.phone
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
        ) {
            return query to ""
        }
        runCatching {
            val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                val q = query.trim().lowercase()
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)?.trim().orEmpty()
                    val num = cursor.getString(1)?.replace(Regex("[^+0-9]"), "").orEmpty()
                    if (name.lowercase().contains(q) && num.isNotBlank()) {
                        return name to num
                    }
                }
            }
        }
        return query to ""
    }
}
