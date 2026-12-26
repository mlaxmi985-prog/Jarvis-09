package com.jarvis.mobile.automation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.jarvis.mobile.data.JarvisDatabase
import com.jarvis.mobile.nativecore.JarvisNativeEngine

enum class VolumeActionType { UP, DOWN, MUTE, UNMUTE }
enum class SystemNavType { HOME, BACK, RECENTS, NOTIFICATIONS }

sealed class ParsedDeviceAction {
    data class OpenApp(val appQuery: String) : ParsedDeviceAction()
    data class CallTarget(val target: String) : ParsedDeviceAction()
    data class Flashlight(val enable: Boolean) : ParsedDeviceAction()
    data class Volume(val action: VolumeActionType) : ParsedDeviceAction()
    data class SetAlarm(val hour24: Int, val minute: Int, val label: String) : ParsedDeviceAction()
    data class SendSms(val recipient: String, val message: String) : ParsedDeviceAction()
    data class DeviceStatus(val scope: String) : ParsedDeviceAction()
    data object LockScreen : ParsedDeviceAction()
    data class SystemNav(val nav: SystemNavType) : ParsedDeviceAction()
    data class ClickElement(val targetLabel: String) : ParsedDeviceAction()
}

data class DeviceActionResult(
    val executed: Boolean,
    val hinglishConfirmation: String,
    val requiresBiometrics: Boolean = false
)

/**
 * Priority Level-1 Instant Local OS Automation Engine:
 * Parses natural Hinglish, Hindi (Devanagari & Roman), and English commands BEFORE LLM inference
 * covering Open App, Call, Torch, Volume, Alarm, SMS, Battery/RAM/CPU telemetry, Lock Screen,
 * Back/Home/Recents/Notifications, and Auto-Click UI Elements.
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

    fun parseCommand(rawInput: String): ParsedDeviceAction? {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return null
        val lower = cleaned.lowercase()

        // 0. System-Wide Accessibility Navigation & Lock Screen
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
        if (matchesAny(lower, "open notifications", "show notifications", "नोटिफिकेशन दिखाओ")) {
            return ParsedDeviceAction.SystemNav(SystemNavType.NOTIFICATIONS)
        }
        Regex("""(?i)^(?:click|tap|press)\s+(?:on\s+)?(.+)$""").find(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedDeviceAction.ClickElement(target)
        }
        Regex("""(?i)^(.+?)\s+(?:par|pe|को|पर)\s+(?:click|tap|क्लिक|टैप)\s*(?:karo|करो)?$""").find(cleaned)?.let { m ->
            val target = m.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedDeviceAction.ClickElement(target)
        }

        // 1. Torch / Flashlight ON / OFF
        if (matchesAny(lower, "torch", "flashlight", "flash light", "टॉर्च", "फ्लैशलाइट", "फ़्लैशलाइट", "फ्लैश लाइट")) {
            val turnOff = hasWordOrToken(lower, "off", "band", "bnd", "close", "disable", "बंद", "ऑफ", "बुझा")
            val turnOn = hasWordOrToken(lower, "on", "jala", "chalu", "start", "enable", "ऑन", "जला", "चालू")
            if (turnOff && !turnOn) return ParsedDeviceAction.Flashlight(false)
            if (turnOn || matchesAny(lower, "torch", "flashlight", "टॉर्च")) {
                return ParsedDeviceAction.Flashlight(!turnOff)
            }
        }

        // 2. Volume Up / Down / Mute / Unmute
        if (matchesAny(lower, "volume", "awaaz", "awaz", "sound", "वॉल्यूम", "आवाज़", "आवाज", "साउंड", "mute", "unmute", "म्यूट", "साइलेंट")) {
            return when {
                hasWordOrToken(lower, "unmute", "अनम्यूट") -> ParsedDeviceAction.Volume(VolumeActionType.UNMUTE)
                hasWordOrToken(lower, "mute", "silent", "म्यूट", "साइलेंट", "chup") -> ParsedDeviceAction.Volume(VolumeActionType.MUTE)
                matchesAny(lower, "increase", "raise", "high", "max", "full", "badhao", "badha", "tej", "tez", "ऊपर", "बढ़ा", "तेज", "ज्यादा") ||
                    hasWordOrToken(lower, "up") ->
                    ParsedDeviceAction.Volume(VolumeActionType.UP)
                matchesAny(lower, "down", "decrease", "lower", "low", "kam", "ghatao", "नीचे", "कम", "धीमा") ->
                    ParsedDeviceAction.Volume(VolumeActionType.DOWN)
                else -> null
            }
        }

        // 3. Battery / RAM / CPU / Phone Status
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

        // 4. Set Alarm
        if (matchesAny(lower, "alarm", "अलार्म", "wake me")) {
            parseAlarm(lower)?.let { return it }
        }

        // 5. Send SMS
        parseSms(cleaned, lower)?.let { return it }

        // 6. Call Target
        parseCall(cleaned, lower)?.let { return it }

        // 7. Open App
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

    fun execute(
        context: Context,
        db: JarvisDatabase,
        controller: DeviceController,
        action: ParsedDeviceAction
    ): DeviceActionResult {
        return when (action) {
            is ParsedDeviceAction.LockScreen -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                val msg = if (acc == null) {
                    "Boss, screen lock ke liye OS Permissions Setup me Accessibility enable karein."
                } else if (acc.lockScreen()) {
                    "Done boss, screen lock kar di."
                } else {
                    "Boss, lock screen Android 9+ par Accessibility ke zariye supported hai."
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.SystemNav -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                if (acc == null) {
                    DeviceActionResult(true, "Boss, system navigation ke liye Accessibility enable karein.")
                } else {
                    when (action.nav) {
                        SystemNavType.HOME -> { acc.goHome(); DeviceActionResult(true, "Theek hai boss, Home screen par aa gaye.") }
                        SystemNavType.BACK -> { acc.goBack(); DeviceActionResult(true, "Done boss, Back kar diya.") }
                        SystemNavType.RECENTS -> { acc.openRecents(); DeviceActionResult(true, "Done boss, recent apps khol diye.") }
                        SystemNavType.NOTIFICATIONS -> { acc.openNotificationsShade(); DeviceActionResult(true, "Done boss, notifications khol diye.") }
                    }
                }
            }

            is ParsedDeviceAction.ClickElement -> {
                val acc = JarvisAccessibilityEngine.currentInstance()
                val msg = if (acc == null) {
                    "Boss, auto-click ke liye Accessibility enable karein."
                } else if (acc.clickElementByText(action.targetLabel)) {
                    "Done boss, '${action.targetLabel}' par click kar diya."
                } else {
                    "Boss, screen par '${action.targetLabel}' button nahi mila."
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.Flashlight -> {
                val res = controller.setFlashlight(action.enable)
                val msg = res.fold(
                    onSuccess = {
                        if (action.enable) "Done boss, torch on kar di."
                        else "Done boss, torch off kar di."
                    },
                    onFailure = { "Boss, torch control fail hua: ${it.message}" }
                )
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.OpenApp -> {
                val msg = openAppSmart(context, controller, action.appQuery)
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.Volume -> {
                val msg = adjustVolume(context, action.action)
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
                    "Done boss, %02d:%02d ka alarm set kar diya.".format(action.hour24, action.minute)
                } else {
                    "Boss, alarm app launch nahi ho paya."
                }
                DeviceActionResult(true, msg)
            }

            is ParsedDeviceAction.CallTarget -> {
                val (display, phone) = resolveContactNumber(context, db, action.target)
                if (phone.isBlank()) {
                    return DeviceActionResult(
                        true,
                        "Boss, '${action.target}' ka number nahi mila — Contacts permission check karein ya number bolein."
                    )
                }
                val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
                val callIntent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL).apply {
                    data = Uri.parse("tel:$phone")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(callIntent) }.getOrElse {
                    return DeviceActionResult(true, "Call start nahi ho paya: ${it.message}")
                }
                val confirm = if (hasCallPerm) {
                    "Theek hai boss, $display ko call laga raha hoon."
                } else {
                    "Boss, $display ka number dialer me khol diya."
                }
                DeviceActionResult(true, confirm)
            }

            is ParsedDeviceAction.SendSms -> {
                val (display, phone) = resolveContactNumber(context, db, action.recipient)
                if (phone.isBlank()) {
                    return DeviceActionResult(true, "Boss, '${action.recipient}' ka phone number nahi mila.")
                }
                val res = controller.sendSms(phone, action.message)
                val msg = res.fold(
                    onSuccess = { "Done boss, $display ko SMS bhej diya." },
                    onFailure = { "Boss, SMS nahi bhej paya: ${it.message}" }
                )
                DeviceActionResult(true, msg, requiresBiometrics = true)
            }

            is ParsedDeviceAction.DeviceStatus -> {
                val h = controller.getDeviceHealth()
                val nat = JarvisNativeEngine.readTelemetry()
                val chargeTxt = if (h.isCharging) "charging par hai" else "discharging"
                val reply = when (action.scope) {
                    "battery" -> "Boss, battery ${h.batteryPct}% hai aur $chargeTxt."
                    "ram" -> "Boss, abhi ${h.ramAvailMb} MB RAM free hai (${h.ramTotalMb} MB total)."
                    "cpu" -> "Boss, native CPU load ${nat.cpuPct}% aur ${nat.threads} active OS threads chal rahe hain."
                    else -> "Boss, battery ${h.batteryPct}% ($chargeTxt), CPU ${nat.cpuPct}%, free RAM ${h.ramAvailMb}/${h.ramTotalMb} MB aur storage ${h.storageFreeGb} GB free hai."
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
            return "Theek hai boss, $label khol diya."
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
                return "Theek hai boss, $appQuery khol diya."
            }
        }
        return "Boss, '$appQuery' app device par nahi mila."
    }

    private fun adjustVolume(context: Context, type: VolumeActionType): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return "Audio service available nahi hai."
        return runCatching {
            when (type) {
                VolumeActionType.UP -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                    "Done boss, volume badha diya."
                }
                VolumeActionType.DOWN -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                    "Done boss, volume kam kar diya."
                }
                VolumeActionType.MUTE -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
                    runCatching { am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0) }
                    "Done boss, sound mute kar diya."
                }
                VolumeActionType.UNMUTE -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
                    runCatching { am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE, 0) }
                    "Done boss, sound unmute kar diya."
                }
            }
        }.getOrElse { err ->
            "Boss, volume control ke liye Do-Not-Disturb access chahiye: ${err.message}"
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
