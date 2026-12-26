package com.jarvis.mobile.data

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.jarvis.mobile.model.ApiAndPersonaConfig
import com.jarvis.mobile.model.CallLogEntry
import com.jarvis.mobile.model.CharacterBibleEntry
import com.jarvis.mobile.model.ChatEntry
import com.jarvis.mobile.model.CustomSkillEntry
import com.jarvis.mobile.model.CyberProgressEntry
import com.jarvis.mobile.model.DnsBlockEntry
import com.jarvis.mobile.model.DocumentRecord
import com.jarvis.mobile.model.MalwareScanResult
import com.jarvis.mobile.model.MemoryFact
import com.jarvis.mobile.model.MoodLogEntry
import com.jarvis.mobile.model.SecurityEvent
import com.jarvis.mobile.model.UpiLedgerEntry
import com.jarvis.mobile.model.VaultNoteEntry
import com.jarvis.mobile.model.VideoStudioProject
import com.jarvis.mobile.model.VipContact
import com.jarvis.mobile.model.VoiceMacro
import org.json.JSONArray
import org.json.JSONObject

class JarvisDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    private val appContext = context.applicationContext

    private val securePrefs: SharedPreferences by lazy {
        try {
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                appContext,
                "jarvis_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Throwable) {
            appContext.getSharedPreferences("jarvis_fallback_prefs", Context.MODE_PRIVATE)
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS memory_facts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                fact_key TEXT NOT NULL,
                fact_value TEXT NOT NULL,
                source TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS vip_contacts (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL,
                phone TEXT NOT NULL,
                relationship TEXT NOT NULL,
                preferred_tone TEXT NOT NULL,
                notify_urgent INTEGER NOT NULL DEFAULT 1
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chat_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                engine TEXT NOT NULL,
                mode TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS voice_macros (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                trigger_phrase TEXT NOT NULL UNIQUE,
                description TEXT NOT NULL,
                actions_json TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS call_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                caller_name TEXT NOT NULL,
                phone_number TEXT NOT NULL,
                relationship TEXT NOT NULL,
                action_taken TEXT NOT NULL,
                transcript TEXT NOT NULL,
                summary TEXT NOT NULL,
                urgent INTEGER NOT NULL DEFAULT 0,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS security_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                event_type TEXT NOT NULL,
                detail TEXT NOT NULL,
                severity TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS documents (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                summary TEXT NOT NULL,
                full_text TEXT NOT NULL,
                chunk_count INTEGER NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS mood_logs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                mood TEXT NOT NULL,
                confidence_score INTEGER NOT NULL,
                note TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS custom_skills (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                trigger_phrase TEXT NOT NULL UNIQUE,
                actions_json TEXT NOT NULL,
                enabled INTEGER NOT NULL DEFAULT 1,
                usage_count INTEGER NOT NULL DEFAULT 0,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS vault_notes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                category TEXT NOT NULL,
                title TEXT NOT NULL,
                content TEXT NOT NULL,
                tags TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS upi_ledger (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                kind TEXT NOT NULL,
                amount REAL NOT NULL,
                merchant TEXT NOT NULL,
                category TEXT NOT NULL,
                raw_sms TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cyber_progress (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                challenge_id TEXT NOT NULL UNIQUE,
                rank_title TEXT NOT NULL,
                xp INTEGER NOT NULL,
                solved_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS video_projects (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                topic TEXT NOT NULL,
                script_json TEXT NOT NULL,
                mp4_path TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS blocked_domains (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                domain TEXT NOT NULL UNIQUE,
                category TEXT NOT NULL,
                hit_count INTEGER NOT NULL DEFAULT 0,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS scan_results (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                package_name TEXT NOT NULL UNIQUE,
                app_name TEXT NOT NULL,
                sha256 TEXT NOT NULL,
                risk_score INTEGER NOT NULL,
                reasons_json TEXT NOT NULL,
                is_sideloaded INTEGER NOT NULL,
                scanned_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS character_bibles (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT NOT NULL UNIQUE,
                visual_prompt TEXT NOT NULL,
                style_prompt TEXT NOT NULL,
                locked INTEGER NOT NULL DEFAULT 1,
                updated_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        seedDefaults(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        onCreate(db)
    }

    private fun seedDefaults(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        val macroCv = ContentValues().apply {
            put("trigger_phrase", "work mode")
            put("description", "Turn on Auto-Attend Calls, disable flashlight, speak confirmation")
            put("actions_json", """[{"type":"auto_attend","value":"on"},{"type":"flashlight","value":"off"},{"type":"speak","value":"Theek hai, work mode on kar diya hai. Calls main handle kar lunga."}]""")
            put("enabled", 1)
            put("created_at_ms", now)
        }
        db.insertWithOnConflict("voice_macros", null, macroCv, SQLiteDatabase.CONFLICT_IGNORE)

        val nightCv = ContentValues().apply {
            put("trigger_phrase", "night mode")
            put("description", "Dim brightness, enable WhatsApp Auto-Pilot and Auto-Attend Calls")
            put("actions_json", """[{"type":"brightness","value":"25"},{"type":"auto_attend","value":"on"},{"type":"whatsapp_autopilot","value":"on"},{"type":"speak","value":"Good night, sab quiet aur auto-mode pe set kar diya hai."}]""")
            put("enabled", 1)
            put("created_at_ms", now)
        }
        db.insertWithOnConflict("voice_macros", null, nightCv, SQLiteDatabase.CONFLICT_IGNORE)

        val aaravCv = ContentValues().apply {
            put("name", "Aarav")
            put("visual_prompt", "9-year-old South Asian boy, messy dark-brown hair, warm amber eyes, burnt-orange zip hoodie, charcoal tee, indigo joggers, white-and-orange sneakers")
            put("style_prompt", "Pixar-grade 3D anime cinema lighting, volumetric rim light, 9:16 vertical lens")
            put("locked", 1)
            put("updated_at_ms", now)
        }
        db.insertWithOnConflict("character_bibles", null, aaravCv, SQLiteDatabase.CONFLICT_IGNORE)

        val sheruCv = ContentValues().apply {
            put("name", "Sheru")
            put("visual_prompt", "Compact golden-amber Indian pariah puppy, floppy black-tipped ears with crescent notch on left ear, black collar with glowing signal-orange hex tag")
            put("style_prompt", "Expressive 3D stylized fur shading, vivid depth of field, 9:16 vertical")
            put("locked", 1)
            put("updated_at_ms", now)
        }
        db.insertWithOnConflict("character_bibles", null, sheruCv, SQLiteDatabase.CONFLICT_IGNORE)
    }

    // --- API Keys & Persona Settings (Encrypted) ---

    fun getConfig(): ApiAndPersonaConfig {
        val json = securePrefs.getString(KEY_CONFIG_JSON, null) ?: return ApiAndPersonaConfig()
        return runCatching {
            val o = JSONObject(json)
            ApiAndPersonaConfig(
                userName = o.optString("userName", "Boss"),
                brainMode = o.optString("brainMode", "auto"),
                expertMode = o.optString("expertMode", "tutor"),
                osMode = o.optString("osMode", "os_core"),
                activeProtocol = o.optString("activeProtocol", "normal"),
                voiceAccent = o.optString("voiceAccent", "hi-IN"),
                onlineProvider = o.optString("onlineProvider", "gemini"),
                fastApiServerUrl = o.optString("fastApiServerUrl", "http://127.0.0.1:8000"),
                geminiApiKey = o.optString("geminiApiKey", ""),
                geminiModel = o.optString("geminiModel", "gemini-omni-1.2-flash"),
                openAiApiKey = o.optString("openAiApiKey", ""),
                openAiModel = o.optString("openAiModel", "gpt-4o-mini"),
                customBaseUrl = o.optString("customBaseUrl", ""),
                customApiKey = o.optString("customApiKey", ""),
                customModel = o.optString("customModel", "llama-3.1-8b-instant"),
                webSearchEnabled = o.optBoolean("webSearchEnabled", true),
                voiceProvider = o.optString("voiceProvider", "offline_sherpa"),
                elevenLabsApiKey = o.optString("elevenLabsApiKey", ""),
                elevenLabsVoiceId = o.optString("elevenLabsVoiceId", ""),
                xttsEndpointUrl = o.optString("xttsEndpointUrl", ""),
                sttLanguage = o.optString("sttLanguage", "hi"),
                continuousHandsFree = o.optBoolean("continuousHandsFree", false),
                bargeInEnabled = o.optBoolean("bargeInEnabled", true),
                biometricLockEnabled = o.optBoolean("biometricLockEnabled", false),
                biometricThreshold = o.optDouble("biometricThreshold", 0.42).toFloat(),
                decoyGuestMode = o.optBoolean("decoyGuestMode", false),
                deskHudMode = o.optBoolean("deskHudMode", false),
                liveSubtitleOverlay = o.optBoolean("liveSubtitleOverlay", false),
                autoAttendCalls = o.optBoolean("autoAttendCalls", false),
                whatsAppAutoPilot = o.optBoolean("whatsAppAutoPilot", false),
                phishingGuardEnabled = o.optBoolean("phishingGuardEnabled", true),
                dnsFirewallEnabled = o.optBoolean("dnsFirewallEnabled", false),
                thermalLowPowerAuto = o.optBoolean("thermalLowPowerAuto", true),
                otaAutoCheck = o.optBoolean("otaAutoCheck", true),
                secretSosPhrase = o.optString("secretSosPhrase", "red alert jarvis"),
                sosRecordingSeconds = o.optInt("sosRecordingSeconds", 30),
                proactiveLowBatteryPct = o.optInt("proactiveLowBatteryPct", 18),
                pcBridgeWsUrl = o.optString("pcBridgeWsUrl", "ws://192.168.1.100:8765"),
                streamlitUrl = o.optString("streamlitUrl", "http://192.168.1.100:8501"),
                smartHomeBridgeUrl = o.optString("smartHomeBridgeUrl", ""),
                geofenceHomeSsid = o.optString("geofenceHomeSsid", ""),
                dailyRoutineSummary = o.optString("dailyRoutineSummary", "")
            )
        }.getOrDefault(ApiAndPersonaConfig())
    }

    fun saveConfig(cfg: ApiAndPersonaConfig) {
        val o = JSONObject().apply {
            put("userName", cfg.userName)
            put("brainMode", cfg.brainMode)
            put("expertMode", cfg.expertMode)
            put("osMode", cfg.osMode)
            put("activeProtocol", cfg.activeProtocol)
            put("voiceAccent", cfg.voiceAccent)
            put("onlineProvider", cfg.onlineProvider)
            put("fastApiServerUrl", cfg.fastApiServerUrl)
            put("geminiApiKey", cfg.geminiApiKey)
            put("geminiModel", cfg.geminiModel)
            put("openAiApiKey", cfg.openAiApiKey)
            put("openAiModel", cfg.openAiModel)
            put("customBaseUrl", cfg.customBaseUrl)
            put("customApiKey", cfg.customApiKey)
            put("customModel", cfg.customModel)
            put("webSearchEnabled", cfg.webSearchEnabled)
            put("voiceProvider", cfg.voiceProvider)
            put("elevenLabsApiKey", cfg.elevenLabsApiKey)
            put("elevenLabsVoiceId", cfg.elevenLabsVoiceId)
            put("xttsEndpointUrl", cfg.xttsEndpointUrl)
            put("sttLanguage", cfg.sttLanguage)
            put("continuousHandsFree", cfg.continuousHandsFree)
            put("bargeInEnabled", cfg.bargeInEnabled)
            put("biometricLockEnabled", cfg.biometricLockEnabled)
            put("biometricThreshold", cfg.biometricThreshold.toDouble())
            put("decoyGuestMode", cfg.decoyGuestMode)
            put("deskHudMode", cfg.deskHudMode)
            put("liveSubtitleOverlay", cfg.liveSubtitleOverlay)
            put("autoAttendCalls", cfg.autoAttendCalls)
            put("whatsAppAutoPilot", cfg.whatsAppAutoPilot)
            put("phishingGuardEnabled", cfg.phishingGuardEnabled)
            put("dnsFirewallEnabled", cfg.dnsFirewallEnabled)
            put("thermalLowPowerAuto", cfg.thermalLowPowerAuto)
            put("otaAutoCheck", cfg.otaAutoCheck)
            put("secretSosPhrase", cfg.secretSosPhrase)
            put("sosRecordingSeconds", cfg.sosRecordingSeconds)
            put("proactiveLowBatteryPct", cfg.proactiveLowBatteryPct)
            put("pcBridgeWsUrl", cfg.pcBridgeWsUrl)
            put("streamlitUrl", cfg.streamlitUrl)
            put("smartHomeBridgeUrl", cfg.smartHomeBridgeUrl)
            put("geofenceHomeSsid", cfg.geofenceHomeSsid)
            put("dailyRoutineSummary", cfg.dailyRoutineSummary)
        }
        securePrefs.edit().putString(KEY_CONFIG_JSON, o.toString()).apply()
    }

    // --- Voiceprint Embedding Persistence ---

    fun saveVoiceEmbedding(embedding: FloatArray) {
        val arr = JSONArray()
        embedding.forEach { arr.put(it.toDouble()) }
        securePrefs.edit().putString(KEY_VOICE_EMBEDDING, arr.toString()).apply()
    }

    fun getVoiceEmbedding(): FloatArray? {
        val raw = securePrefs.getString(KEY_VOICE_EMBEDDING, null) ?: return null
        return runCatching {
            val arr = JSONArray(raw)
            FloatArray(arr.length()) { idx -> arr.getDouble(idx).toFloat() }
        }.getOrNull()
    }

    fun clearVoiceEmbedding() {
        securePrefs.edit().remove(KEY_VOICE_EMBEDDING).apply()
    }

    fun saveVoiceSamplePath(path: String) {
        securePrefs.edit().putString(KEY_VOICE_SAMPLE_PATH, path).apply()
    }

    fun getVoiceSamplePath(): String? = securePrefs.getString(KEY_VOICE_SAMPLE_PATH, null)

    // --- Memory Facts CRUD ---

    fun addMemory(category: String, key: String, value: String, source: String = "user"): Long {
        val cv = ContentValues().apply {
            put("category", category.ifBlank { "general" })
            put("fact_key", key.trim())
            put("fact_value", value.trim())
            put("source", source)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("memory_facts", null, cv)
    }

    fun listMemories(query: String = "", limit: Int = 60): List<MemoryFact> {
        val out = mutableListOf<MemoryFact>()
        val db = readableDatabase
        val cursor = if (query.isBlank()) {
            db.rawQuery(
                "SELECT id, category, fact_key, fact_value, source, timestamp_ms FROM memory_facts ORDER BY timestamp_ms DESC LIMIT ?",
                arrayOf(limit.toString())
            )
        } else {
            val like = "%${query.trim()}%"
            db.rawQuery(
                "SELECT id, category, fact_key, fact_value, source, timestamp_ms FROM memory_facts WHERE fact_key LIKE ? OR fact_value LIKE ? OR category LIKE ? ORDER BY timestamp_ms DESC LIMIT ?",
                arrayOf(like, like, like, limit.toString())
            )
        }
        cursor.use {
            while (it.moveToNext()) {
                out.add(
                    MemoryFact(
                        id = it.getLong(0),
                        category = it.getString(1),
                        factKey = it.getString(2),
                        factValue = it.getString(3),
                        source = it.getString(4),
                        timestampMs = it.getLong(5)
                    )
                )
            }
        }
        return out
    }

    fun deleteMemory(id: Long): Int =
        writableDatabase.delete("memory_facts", "id=?", arrayOf(id.toString()))

    // --- VIP Contacts ---

    fun upsertVipContact(name: String, phone: String, relationship: String, preferredTone: String, notifyUrgent: Boolean): Long {
        val normalizedPhone = phone.replace(Regex("[^+0-9]"), "")
        val existing = findVipByPhone(normalizedPhone)
        val cv = ContentValues().apply {
            put("name", name.trim())
            put("phone", normalizedPhone)
            put("relationship", relationship.ifBlank { "friend" })
            put("preferred_tone", preferredTone.ifBlank { if (relationship == "friend" || relationship == "vip") "casual" else "polite" })
            put("notify_urgent", if (notifyUrgent) 1 else 0)
        }
        return if (existing != null) {
            writableDatabase.update("vip_contacts", cv, "id=?", arrayOf(existing.id.toString()))
            existing.id
        } else {
            writableDatabase.insert("vip_contacts", null, cv)
        }
    }

    fun listVipContacts(): List<VipContact> {
        val out = mutableListOf<VipContact>()
        readableDatabase.rawQuery(
            "SELECT id, name, phone, relationship, preferred_tone, notify_urgent FROM vip_contacts ORDER BY id DESC",
            null
        ).use {
            while (it.moveToNext()) {
                out.add(
                    VipContact(
                        id = it.getLong(0),
                        name = it.getString(1),
                        phone = it.getString(2),
                        relationship = it.getString(3),
                        preferredTone = it.getString(4),
                        notifyUrgent = it.getInt(5) == 1
                    )
                )
            }
        }
        return out
    }

    fun findVipByPhone(phone: String): VipContact? {
        val digits = phone.replace(Regex("[^0-9]"), "")
        if (digits.length < 4) return null
        val tail = if (digits.length > 10) digits.takeLast(10) else digits
        return listVipContacts().firstOrNull { c ->
            val cd = c.phone.replace(Regex("[^0-9]"), "")
            cd.endsWith(tail) || tail.endsWith(cd)
        }
    }

    fun deleteVipContact(id: Long): Int =
        writableDatabase.delete("vip_contacts", "id=?", arrayOf(id.toString()))

    // --- Chat History ---

    fun addChatMessage(role: String, content: String, engine: String, mode: String): Long {
        val cv = ContentValues().apply {
            put("role", role)
            put("content", content)
            put("engine", engine)
            put("mode", mode)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("chat_history", null, cv)
    }

    fun listChatHistory(limit: Int = 50): List<ChatEntry> {
        val out = mutableListOf<ChatEntry>()
        readableDatabase.rawQuery(
            "SELECT id, role, content, engine, mode, timestamp_ms FROM chat_history ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(
                    ChatEntry(
                        id = it.getLong(0),
                        role = it.getString(1),
                        content = it.getString(2),
                        engine = it.getString(3),
                        mode = it.getString(4),
                        timestampMs = it.getLong(5)
                    )
                )
            }
        }
        return out.reversed()
    }

    fun clearChatHistory() {
        writableDatabase.delete("chat_history", null, null)
    }

    // --- Voice Macros ---

    fun saveMacro(triggerPhrase: String, description: String, actionsJson: String, enabled: Boolean = true): Long {
        val normTrigger = triggerPhrase.trim().lowercase()
        val cv = ContentValues().apply {
            put("trigger_phrase", normTrigger)
            put("description", description)
            put("actions_json", actionsJson)
            put("enabled", if (enabled) 1 else 0)
            put("created_at_ms", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("voice_macros", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listMacros(): List<VoiceMacro> {
        val out = mutableListOf<VoiceMacro>()
        readableDatabase.rawQuery(
            "SELECT id, trigger_phrase, description, actions_json, enabled, created_at_ms FROM voice_macros ORDER BY id DESC",
            null
        ).use {
            while (it.moveToNext()) {
                out.add(
                    VoiceMacro(
                        id = it.getLong(0),
                        triggerPhrase = it.getString(1),
                        description = it.getString(2),
                        actionsJson = it.getString(3),
                        enabled = it.getInt(4) == 1,
                        createdAtMs = it.getLong(5)
                    )
                )
            }
        }
        return out
    }

    fun deleteMacro(id: Long): Int =
        writableDatabase.delete("voice_macros", "id=?", arrayOf(id.toString()))

    // --- Call & Security Logs ---

    fun addCallLog(entry: CallLogEntry): Long {
        val cv = ContentValues().apply {
            put("caller_name", entry.callerName)
            put("phone_number", entry.phoneNumber)
            put("relationship", entry.relationship)
            put("action_taken", entry.actionTaken)
            put("transcript", entry.transcript)
            put("summary", entry.summary)
            put("urgent", if (entry.urgent) 1 else 0)
            put("timestamp_ms", entry.timestampMs)
        }
        return writableDatabase.insert("call_logs", null, cv)
    }

    fun listCallLogs(limit: Int = 30): List<CallLogEntry> {
        val out = mutableListOf<CallLogEntry>()
        readableDatabase.rawQuery(
            "SELECT id, caller_name, phone_number, relationship, action_taken, transcript, summary, urgent, timestamp_ms FROM call_logs ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(
                    CallLogEntry(
                        id = it.getLong(0),
                        callerName = it.getString(1),
                        phoneNumber = it.getString(2),
                        relationship = it.getString(3),
                        actionTaken = it.getString(4),
                        transcript = it.getString(5),
                        summary = it.getString(6),
                        urgent = it.getInt(7) == 1,
                        timestampMs = it.getLong(8)
                    )
                )
            }
        }
        return out
    }

    fun addSecurityEvent(eventType: String, detail: String, severity: String = "info"): Long {
        val cv = ContentValues().apply {
            put("event_type", eventType)
            put("detail", detail)
            put("severity", severity)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("security_logs", null, cv)
    }

    fun listSecurityEvents(limit: Int = 40): List<SecurityEvent> {
        val out = mutableListOf<SecurityEvent>()
        readableDatabase.rawQuery(
            "SELECT id, event_type, detail, severity, timestamp_ms FROM security_logs ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(
                    SecurityEvent(
                        id = it.getLong(0),
                        eventType = it.getString(1),
                        detail = it.getString(2),
                        severity = it.getString(3),
                        timestampMs = it.getLong(4)
                    )
                )
            }
        }
        return out
    }

    // --- Documents ---

    fun addDocument(title: String, mimeType: String, summary: String, fullText: String, chunkCount: Int): Long {
        val cv = ContentValues().apply {
            put("title", title)
            put("mime_type", mimeType)
            put("summary", summary)
            put("full_text", fullText)
            put("chunk_count", chunkCount)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("documents", null, cv)
    }

    fun listDocuments(limit: Int = 25): List<DocumentRecord> {
        val out = mutableListOf<DocumentRecord>()
        readableDatabase.rawQuery(
            "SELECT id, title, mime_type, summary, full_text, chunk_count, timestamp_ms FROM documents ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(
                    DocumentRecord(
                        id = it.getLong(0),
                        title = it.getString(1),
                        mimeType = it.getString(2),
                        summary = it.getString(3),
                        fullText = it.getString(4),
                        chunkCount = it.getInt(5),
                        timestampMs = it.getLong(6)
                    )
                )
            }
        }
        return out
    }

    fun deleteDocument(id: Long): Int =
        writableDatabase.delete("documents", "id=?", arrayOf(id.toString()))

    // --- Snapshot Export / Import Payload ---

    fun exportVaultPayloadJson(): String {
        val root = JSONObject()
        root.put("version", 2)
        root.put("exportedAtMs", System.currentTimeMillis())

        val cfg = getConfig()
        root.put("userName", cfg.userName)
        root.put("dailyRoutineSummary", cfg.dailyRoutineSummary)
        root.put("secretSosPhrase", cfg.secretSosPhrase)
        root.put("voiceProvider", cfg.voiceProvider)
        root.put("sttLanguage", cfg.sttLanguage)
        root.put("expertMode", cfg.expertMode)

        val memArr = JSONArray()
        listMemories(limit = 500).forEach { m ->
            memArr.put(JSONObject().apply {
                put("category", m.category)
                put("factKey", m.factKey)
                put("factValue", m.factValue)
                put("source", m.source)
                put("timestampMs", m.timestampMs)
            })
        }
        root.put("memories", memArr)

        val vipArr = JSONArray()
        listVipContacts().forEach { v ->
            vipArr.put(JSONObject().apply {
                put("name", v.name)
                put("phone", v.phone)
                put("relationship", v.relationship)
                put("preferredTone", v.preferredTone)
                put("notifyUrgent", v.notifyUrgent)
            })
        }
        root.put("vips", vipArr)

        val macroArr = JSONArray()
        listMacros().forEach { mc ->
            macroArr.put(JSONObject().apply {
                put("triggerPhrase", mc.triggerPhrase)
                put("description", mc.description)
                put("actionsJson", mc.actionsJson)
                put("enabled", mc.enabled)
            })
        }
        root.put("macros", macroArr)

        val chatArr = JSONArray()
        listChatHistory(limit = 200).forEach { c ->
            chatArr.put(JSONObject().apply {
                put("role", c.role)
                put("content", c.content)
                put("engine", c.engine)
                put("mode", c.mode)
                put("timestampMs", c.timestampMs)
            })
        }
        root.put("chats", chatArr)
        return root.toString()
    }

    fun importVaultPayloadJson(payloadJson: String): Int {
        val root = JSONObject(payloadJson)
        var imported = 0
        val currentCfg = getConfig()
        saveConfig(
            currentCfg.copy(
                userName = root.optString("userName", currentCfg.userName),
                dailyRoutineSummary = root.optString("dailyRoutineSummary", currentCfg.dailyRoutineSummary),
                secretSosPhrase = root.optString("secretSosPhrase", currentCfg.secretSosPhrase),
                voiceProvider = root.optString("voiceProvider", currentCfg.voiceProvider),
                sttLanguage = root.optString("sttLanguage", currentCfg.sttLanguage),
                expertMode = root.optString("expertMode", currentCfg.expertMode)
            )
        )

        val memories = root.optJSONArray("memories") ?: JSONArray()
        for (i in 0 until memories.length()) {
            val m = memories.getJSONObject(i)
            addMemory(
                m.optString("category", "restored"),
                m.optString("factKey", "fact"),
                m.optString("factValue", ""),
                m.optString("source", "backup")
            )
            imported++
        }

        val vips = root.optJSONArray("vips") ?: JSONArray()
        for (i in 0 until vips.length()) {
            val v = vips.getJSONObject(i)
            upsertVipContact(
                v.optString("name", "VIP"),
                v.optString("phone", ""),
                v.optString("relationship", "friend"),
                v.optString("preferredTone", "casual"),
                v.optBoolean("notifyUrgent", true)
            )
            imported++
        }

        val macros = root.optJSONArray("macros") ?: JSONArray()
        for (i in 0 until macros.length()) {
            val mc = macros.getJSONObject(i)
            saveMacro(
                mc.optString("triggerPhrase", ""),
                mc.optString("description", ""),
                mc.optString("actionsJson", "[]"),
                mc.optBoolean("enabled", true)
            )
            imported++
        }

        val chats = root.optJSONArray("chats") ?: JSONArray()
        for (i in 0 until chats.length()) {
            val c = chats.getJSONObject(i)
            addChatMessage(
                c.optString("role", "assistant"),
                c.optString("content", ""),
                c.optString("engine", "restored"),
                c.optString("mode", "tutor")
            )
            imported++
        }
        return imported
    }

    // --- Omega-Prime Tables: Moods, Custom Skills, Second Brain Notes, UPI Ledger, CyberLab, Video Studio ---

    fun addMoodLog(mood: String, confidence: Int, note: String): Long {
        val cv = ContentValues().apply {
            put("mood", mood)
            put("confidence_score", confidence)
            put("note", note.take(160))
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("mood_logs", null, cv)
    }

    fun listMoodLogs(limit: Int = 20): List<MoodLogEntry> {
        val out = mutableListOf<MoodLogEntry>()
        readableDatabase.rawQuery(
            "SELECT id, mood, confidence_score, note, timestamp_ms FROM mood_logs ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(MoodLogEntry(it.getLong(0), it.getString(1), it.getInt(2), it.getString(3), it.getLong(4)))
            }
        }
        return out
    }

    fun upsertCustomSkill(triggerPhrase: String, actionsJson: String): Long {
        val cv = ContentValues().apply {
            put("trigger_phrase", triggerPhrase.trim().lowercase())
            put("actions_json", actionsJson)
            put("enabled", 1)
            put("usage_count", 0)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("custom_skills", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listCustomSkills(): List<CustomSkillEntry> {
        val out = mutableListOf<CustomSkillEntry>()
        readableDatabase.rawQuery(
            "SELECT id, trigger_phrase, actions_json, enabled, usage_count, timestamp_ms FROM custom_skills ORDER BY usage_count DESC, timestamp_ms DESC",
            null
        ).use {
            while (it.moveToNext()) {
                out.add(CustomSkillEntry(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3) == 1, it.getInt(4), it.getLong(5)))
            }
        }
        return out
    }

    fun incrementSkillUsage(id: Long) {
        writableDatabase.execSQL("UPDATE custom_skills SET usage_count = usage_count + 1 WHERE id = ?", arrayOf(id.toString()))
    }

    fun deleteCustomSkill(id: Long): Int =
        writableDatabase.delete("custom_skills", "id=?", arrayOf(id.toString()))

    fun addVaultNote(category: String, title: String, content: String, tags: String = ""): Long {
        val cv = ContentValues().apply {
            put("category", category.trim().lowercase())
            put("title", title.trim())
            put("content", content.trim())
            put("tags", tags.trim())
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("vault_notes", null, cv)
    }

    fun listVaultNotes(limit: Int = 80): List<VaultNoteEntry> {
        val out = mutableListOf<VaultNoteEntry>()
        readableDatabase.rawQuery(
            "SELECT id, category, title, content, tags, timestamp_ms FROM vault_notes ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(VaultNoteEntry(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5)))
            }
        }
        return out
    }

    fun deleteVaultNote(id: Long): Int =
        writableDatabase.delete("vault_notes", "id=?", arrayOf(id.toString()))

    fun addUpiTransaction(kind: String, amount: Double, merchant: String, category: String, rawSms: String): Long {
        val cv = ContentValues().apply {
            put("kind", kind)
            put("amount", amount)
            put("merchant", merchant)
            put("category", category)
            put("raw_sms", rawSms)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("upi_ledger", null, cv)
    }

    fun listUpiTransactions(limit: Int = 40): List<UpiLedgerEntry> {
        val out = mutableListOf<UpiLedgerEntry>()
        readableDatabase.rawQuery(
            "SELECT id, kind, amount, merchant, category, raw_sms, timestamp_ms FROM upi_ledger ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(UpiLedgerEntry(it.getLong(0), it.getString(1), it.getDouble(2), it.getString(3), it.getString(4), it.getString(5), it.getLong(6)))
            }
        }
        return out
    }

    fun recordCyberChallenge(challengeId: String, rankTitle: String, xp: Int): Long {
        val cv = ContentValues().apply {
            put("challenge_id", challengeId)
            put("rank_title", rankTitle)
            put("xp", xp)
            put("solved_at_ms", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("cyber_progress", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listCyberProgress(): List<CyberProgressEntry> {
        val out = mutableListOf<CyberProgressEntry>()
        readableDatabase.rawQuery(
            "SELECT id, challenge_id, rank_title, xp, solved_at_ms FROM cyber_progress ORDER BY solved_at_ms DESC",
            null
        ).use {
            while (it.moveToNext()) {
                out.add(CyberProgressEntry(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3), it.getLong(4)))
            }
        }
        return out
    }

    fun getTotalCyberXp(): Int {
        readableDatabase.rawQuery("SELECT COALESCE(SUM(xp), 0) FROM cyber_progress", null).use {
            return if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    fun addVideoProject(title: String, topic: String, scriptJson: String, mp4Path: String): Long {
        val cv = ContentValues().apply {
            put("title", title)
            put("topic", topic)
            put("script_json", scriptJson)
            put("mp4_path", mp4Path)
            put("timestamp_ms", System.currentTimeMillis())
        }
        return writableDatabase.insert("video_projects", null, cv)
    }

    fun listVideoProjects(limit: Int = 500): List<VideoStudioProject> {
        val out = mutableListOf<VideoStudioProject>()
        readableDatabase.rawQuery(
            "SELECT id, title, topic, script_json, mp4_path, timestamp_ms FROM video_projects ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(VideoStudioProject(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5)))
            }
        }
        return out
    }

    // --- Iron-Shield: Blocked Domains & Malware Scans ---

    fun upsertBlockedDomain(domain: String, category: String = "custom-blocked"): Long {
        val cv = ContentValues().apply {
            put("domain", domain.trim().trimEnd('.').lowercase())
            put("category", category)
            put("updated_at_ms", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("blocked_domains", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun recordBlockedDomainHit(domain: String, category: String) {
        val norm = domain.trim().trimEnd('.').lowercase()
        val now = System.currentTimeMillis()
        writableDatabase.execSQL(
            """
            INSERT INTO blocked_domains (domain, category, hit_count, updated_at_ms)
            VALUES (?, ?, 1, ?)
            ON CONFLICT(domain) DO UPDATE SET hit_count = hit_count + 1, updated_at_ms = excluded.updated_at_ms
            """.trimIndent(),
            arrayOf<Any>(norm, category, now)
        )
    }

    fun listBlockedDomainSet(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT domain FROM blocked_domains", null).use {
            while (it.moveToNext()) out.add(it.getString(0))
        }
        return out
    }

    fun listBlockedDomains(limit: Int = 100): List<DnsBlockEntry> {
        val out = mutableListOf<DnsBlockEntry>()
        readableDatabase.rawQuery(
            "SELECT id, domain, category, hit_count, updated_at_ms FROM blocked_domains ORDER BY hit_count DESC, updated_at_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(DnsBlockEntry(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3), it.getLong(4)))
            }
        }
        return out
    }

    fun deleteBlockedDomain(id: Long): Int =
        writableDatabase.delete("blocked_domains", "id=?", arrayOf(id.toString()))

    fun upsertMalwareScanResult(res: MalwareScanResult): Long {
        val cv = ContentValues().apply {
            put("package_name", res.packageName)
            put("app_name", res.appName)
            put("sha256", res.sha256)
            put("risk_score", res.riskScore)
            put("reasons_json", res.riskReasons)
            put("is_sideloaded", if (res.isSideloaded) 1 else 0)
            put("scanned_at_ms", res.scannedAtMs)
        }
        return writableDatabase.insertWithOnConflict("scan_results", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listMalwareScanResults(limit: Int = 100): List<MalwareScanResult> {
        val out = mutableListOf<MalwareScanResult>()
        readableDatabase.rawQuery(
            "SELECT id, package_name, app_name, sha256, risk_score, reasons_json, is_sideloaded, scanned_at_ms FROM scan_results ORDER BY risk_score DESC, scanned_at_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(
                    MalwareScanResult(
                        id = it.getLong(0),
                        packageName = it.getString(1),
                        appName = it.getString(2),
                        sha256 = it.getString(3),
                        riskScore = it.getInt(4),
                        riskReasons = it.getString(5),
                        isSideloaded = it.getInt(6) == 1,
                        scannedAtMs = it.getLong(7)
                    )
                )
            }
        }
        return out
    }

    // --- 3D Anime Studio Character & Style Bible ---

    fun upsertCharacterBible(name: String, visualPrompt: String, stylePrompt: String, locked: Boolean = true): Long {
        val cv = ContentValues().apply {
            put("name", name.trim())
            put("visual_prompt", visualPrompt.trim())
            put("style_prompt", stylePrompt.trim())
            put("locked", if (locked) 1 else 0)
            put("updated_at_ms", System.currentTimeMillis())
        }
        return writableDatabase.insertWithOnConflict("character_bibles", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listCharacterBibles(): List<CharacterBibleEntry> {
        val out = mutableListOf<CharacterBibleEntry>()
        readableDatabase.rawQuery(
            "SELECT id, name, visual_prompt, style_prompt, locked, updated_at_ms FROM character_bibles ORDER BY id ASC",
            null
        ).use {
            while (it.moveToNext()) {
                out.add(CharacterBibleEntry(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4) == 1, it.getLong(5)))
            }
        }
        return out
    }

    fun deleteCharacterBible(id: Long): Int =
        writableDatabase.delete("character_bibles", "id=?", arrayOf(id.toString()))

    companion object {
        private const val DB_NAME = "jarvis_vault.db"
        private const val DB_VERSION = 4
        private const val KEY_CONFIG_JSON = "api_persona_config_v2"
        private const val KEY_VOICE_EMBEDDING = "owner_voice_embedding_v1"
        private const val KEY_VOICE_SAMPLE_PATH = "owner_voice_sample_path"
    }
}
