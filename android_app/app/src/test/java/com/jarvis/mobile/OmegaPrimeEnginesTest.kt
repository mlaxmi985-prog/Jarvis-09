package com.jarvis.mobile

import com.jarvis.mobile.agents.AutonomousAgentEngine
import com.jarvis.mobile.agents.CustomSkillEngine
import com.jarvis.mobile.agents.OsMode
import com.jarvis.mobile.core.SecondBrainFts
import com.jarvis.mobile.cyberlab.DefensiveCryptoAudit
import com.jarvis.mobile.cyberlab.LocalOwaspSandboxServer
import com.jarvis.mobile.emotion.EmotionEngine
import com.jarvis.mobile.emotion.JarvisMood
import com.jarvis.mobile.model.CustomSkillEntry
import com.jarvis.mobile.model.VaultNoteEntry
import com.jarvis.mobile.ui.GestureDrawPadView
import com.jarvis.mobile.videostudio.JarvisVideoStudioEngine
import com.jarvis.mobile.voice.OfflineVoiceEngine
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OmegaPrimeEnginesTest {

    @Test
    fun emotionEngineDetectsAllSixMoodsAndOrbColors() {
        val happy = EmotionEngine.analyze("Wah awesome badhiya mast maza aa gaya!")
        assertEquals(JarvisMood.HAPPY_EXCITED, happy.mood)
        assertEquals("#FFB300", happy.mood.orbHex)

        val tired = EmotionEngine.analyze("Bohot thak gaya hoon neend aur stress hai")
        assertEquals(JarvisMood.TIRED_STRESSED, tired.mood)
        assertEquals("#7C4DFF", tired.mood.orbHex)

        val sad = EmotionEngine.analyze("Aaj bahut udaas aur akela lag raha hai")
        assertEquals(JarvisMood.SAD_LOW, sad.mood)
        assertEquals("#7C4DFF", sad.mood.orbHex)

        val angry = EmotionEngine.analyze("Dimag kharab hai bilkul nahi chal raha gussa aa raha hai")
        assertEquals(JarvisMood.FRUSTRATED_ANGRY, angry.mood)
        assertEquals("#FF3D00", angry.mood.orbHex)

        val focused = EmotionEngine.analyze("Kotlin C++ debug compile server project")
        assertEquals(JarvisMood.FOCUSED_SERIOUS, focused.mood)
        assertEquals("#00E5FF", focused.mood.orbHex)

        val calm = EmotionEngine.analyze("Haan batao aaj ka din kaisa raha")
        assertEquals(JarvisMood.CALM_FRIENDLY, calm.mood)
        assertEquals("#00E5FF", calm.mood.orbHex)

        assertTrue(happy.accentModulatedRate("en-GB") in 0.80f..1.18f)
        assertTrue(calm.accentModulatedPitch("hi-IN") in 0.80f..1.10f)
    }

    @Test
    fun offlineVoiceSelectsIndianHindiExcludingForeignAndAdaptiveVolume() {
        val candidates = listOf(
            OfflineVoiceEngine.Companion.VoiceCandidate("es-es-local", "es-ES", isNetwork = false, quality = 500),
            OfflineVoiceEngine.Companion.VoiceCandidate("fr-fr-local", "fr-FR", isNetwork = false, quality = 500),
            OfflineVoiceEngine.Companion.VoiceCandidate("hi-in-net", "hi-IN", isNetwork = true, quality = 500),
            OfflineVoiceEngine.Companion.VoiceCandidate("hi-in-offline", "hi-IN", isNetwork = false, quality = 400),
            OfflineVoiceEngine.Companion.VoiceCandidate("en-in-offline", "en-IN", isNetwork = false, quality = 400),
            OfflineVoiceEngine.Companion.VoiceCandidate("en-gb-offline", "en-GB", isNetwork = false, quality = 450)
        )

        assertEquals(
            "hi-in-offline",
            OfflineVoiceEngine.selectPreferredVoiceName(candidates, "hi-IN")
        )
        assertEquals(
            "en-in-offline",
            OfflineVoiceEngine.selectPreferredVoiceName(candidates, "en-IN")
        )
        assertEquals(
            "en-gb-offline",
            OfflineVoiceEngine.selectPreferredVoiceName(candidates, "en-GB")
        )

        val foreignOnly = listOf(
            OfflineVoiceEngine.Companion.VoiceCandidate("es-es-x", "es-ES", isNetwork = false, quality = 500),
            OfflineVoiceEngine.Companion.VoiceCandidate("ja-jp-x", "ja-JP", isNetwork = false, quality = 500)
        )
        assertNull(OfflineVoiceEngine.selectPreferredVoiceName(foreignOnly, "hi-IN"))

        assertEquals(0.62f, OfflineVoiceEngine.computeAdaptiveVolume(5), 0.001f)
        assertEquals(0.88f, OfflineVoiceEngine.computeAdaptiveVolume(30), 0.001f)
        assertEquals(1.0f, OfflineVoiceEngine.computeAdaptiveVolume(80), 0.001f)
    }

    @Test
    fun customSkillAutonomousPlanAndOsModeCycle() {
        val hiSkill = CustomSkillEngine.parseNewSkillCommand(
            "Naya skill banao: jab main coding start boloon toh wifi kholo aur youtube kholo"
        )
        assertNotNull(hiSkill)
        assertEquals("coding start", hiSkill!!.triggerPhrase)
        assertEquals(listOf("wifi kholo", "youtube kholo"), hiSkill.actions)

        val enSkill = CustomSkillEngine.parseNewSkillCommand(
            "Create skill: when I say gym time, then bluetooth open and play music"
        )
        assertNotNull(enSkill)
        assertEquals("gym time", enSkill!!.triggerPhrase)
        assertEquals(listOf("bluetooth open", "play music"), enSkill.actions)

        val entry = CustomSkillEntry(1, hiSkill.triggerPhrase, hiSkill.actionsJson(), enabled = true)
        val matched = CustomSkillEngine.matchSkill("Jarvis please run coding start now", listOf(entry))
        assertNotNull(matched)
        assertEquals(listOf("wifi kholo", "youtube kholo"), matched!!.second)

        val plan = AutonomousAgentEngine.buildGoalPlan("Torch band karo aur brightness 50 karo phir back jao")
        assertEquals(3, plan.size)

        assertEquals(OsMode.CODER, OsMode.OS_CORE.next())
        assertEquals(OsMode.GUARDIAN, OsMode.CODER.next())
        assertEquals(OsMode.OS_CORE, OsMode.GUARDIAN.next())
    }

    @Test
    fun secondBrainFtsRankingCategorizationAndUpiSms() {
        assertEquals("coding", SecondBrainFts.categorizeIdea("Kotlin SQL coroutine server bug"))
        assertEquals("video", SecondBrainFts.categorizeIdea("Aarav aur Sheru 3D reel scene"))
        assertEquals("tasks", SecondBrainFts.categorizeIdea("Kal morning meeting aur deadline"))
        assertEquals("general", SecondBrainFts.categorizeIdea("Adrak wali chai ki recipe"))

        val notes = listOf(
            VaultNoteEntry(1, "general", "Grocery list", "Milk and bread with kotlin book", "home"),
            VaultNoteEntry(2, "coding", "Kotlin NDK JNI Bridge", "JNI CMake tips and android logs", "kotlin,ndk"),
            VaultNoteEntry(3, "video", "Episode 6 Script", "Sheru rooftop chase 9:16", "sheru")
        )
        val ranked = SecondBrainFts.rankFtsMatches(notes, "kotlin ndk")
        assertEquals(2, ranked.size)
        assertEquals(2L, ranked[0].id)

        val debit = SecondBrainFts.parseUpiTransaction(
            "HDFCBK",
            "Rs. 450.00 debited from a/c via UPI to Zomato on 26-12"
        )
        assertNotNull(debit)
        assertEquals("debit", debit!!.kind)
        assertEquals(450.0, debit.amount, 0.01)
        assertEquals("Food", debit.category)

        val credit = SecondBrainFts.parseUpiTransaction(
            "SBIBNK",
            "INR 12,500.00 credited to your a/c by FreelanceClient via UPI"
        )
        assertNotNull(credit)
        assertEquals("credit", credit!!.kind)
        assertEquals(12500.0, credit.amount, 0.01)
        assertEquals("Income", credit.category)
    }

    @Test
    fun defensiveCryptoAuditAndLocalOwaspSandboxLab() {
        assertEquals(64, DefensiveCryptoAudit.sha256Hex("jarvis").length)
        assertEquals(32, DefensiveCryptoAudit.md5Hex("jarvis").length)

        val b64 = DefensiveCryptoAudit.base64Encode("Omega Prime")
        assertEquals("Omega Prime", DefensiveCryptoAudit.base64Decode(b64))

        val hex = DefensiveCryptoAudit.toHex("Hello")
        assertEquals("Hello", DefensiveCryptoAudit.fromHex(hex))

        val enc = DefensiveCryptoAudit.aesEncryptText("Secret Vault Note", "passphrase123")
        assertNotEquals("Secret Vault Note", enc)
        assertEquals("Secret Vault Note", DefensiveCryptoAudit.aesDecryptText(enc, "passphrase123"))

        // Header={"alg":"none"}, Payload={"sub":"123"}
        val jwtJson = DefensiveCryptoAudit.decodeJwt("eyJhbGciOiJub25lIn0.eyJzdWIiOiIxMjMifQ.")
        assertEquals("none", jwtJson.getString("alg"))
        assertTrue(jwtJson.getJSONArray("warnings").length() >= 1)

        val weak = DefensiveCryptoAudit.analyzePasswordEntropy("abc")
        assertEquals("WEAK", weak.getString("rating"))
        val strong = DefensiveCryptoAudit.analyzePasswordEntropy("J@rv1s!Om3gA#2026\$Lab")
        assertEquals("VERY STRONG", strong.getString("rating"))

        val sqliSafe = LocalOwaspSandboxServer.simulateSqlLab("' OR '1'='1", parameterized = true)
        assertTrue(sqliSafe.contains("PreparedStatement"))
        assertTrue(sqliSafe.contains("JARVIS{SQLI_PARAM_SECURED}"))

        val sqliVuln = LocalOwaspSandboxServer.simulateSqlLab("' OR '1'='1", parameterized = false)
        assertTrue(sqliVuln.contains("VULNERABLE DEMO"))

        val xssResp = LocalOwaspSandboxServer.routeRequest(
            "/xss",
            mapOf("msg" to "<script>alert(1)</script>", "escape" to "1")
        )
        assertFalse(xssResp.third.contains("<script>"))
        assertTrue(xssResp.third.contains("&lt;script&gt;"))

        assertEquals(150, LocalOwaspSandboxServer.evaluateFlag("jwt_lab", "JARVIS{JWT_ALG_NONE_BLOCKED}").second)
        assertEquals(false, LocalOwaspSandboxServer.evaluateFlag("sqli_lab", "JARVIS{WRONG}").first)
        assertEquals("Omega Security Architect", LocalOwaspSandboxServer.computeRankTitle(420))
        assertEquals("Junior Analyst", LocalOwaspSandboxServer.computeRankTitle(110))
    }

    @Test
    fun videoStudioTagParsingAndStoryboardSerialization() {
        val parsed = JarvisVideoStudioEngine.parseVoiceoverTags("[dramatic] अचानक सिग्नल चमक उठा! [pause]")
        assertEquals("dramatic", parsed.emotionTag)
        assertTrue(parsed.hasPauseCue)
        assertEquals("अचानक सिग्नल चमक उठा!", parsed.cleanText)
        assertTrue(parsed.rate < 1.0f)
        assertTrue(parsed.pitch < 1.0f)

        val scenes = JarvisVideoStudioEngine.buildDefaultScenes("Sheru on Mars")
        assertEquals(3, scenes.size)
        val arr = JSONArray(JarvisVideoStudioEngine.serializeScenesJson(scenes))
        assertEquals(3, arr.length())
        assertTrue(arr.getJSONObject(0).getString("visualPromptEn").contains("9:16"))
    }

    @Test
    fun gestureDrawPadClassifiesWTCStrokes() {
        val wStroke = listOf(
            0f to 0f, 20f to 90f, 40f to 15f, 60f to 90f, 80f to 15f, 95f to 5f
        )
        assertEquals('W', GestureDrawPadView.classifyStroke(wStroke))

        val tStroke = listOf(
            0f to 0f, 25f to 0f, 50f to 0f, 75f to 0f, 100f to 0f,
            50f to 10f, 50f to 60f, 50f to 120f
        )
        assertEquals('T', GestureDrawPadView.classifyStroke(tStroke))

        val cStroke = listOf(
            90f to 0f, 35f to 22f, 5f to 45f, 0f to 55f,
            10f to 72f, 35f to 88f, 65f to 96f, 90f to 100f
        )
        assertEquals('C', GestureDrawPadView.classifyStroke(cStroke))
    }

    @Test
    fun rustEngineFallbackAndNativeDnsParserNxdomain() {
        val hex = com.jarvis.mobile.nativecore.JarvisRustEngine.sha256Bytes("abc".toByteArray(Charsets.UTF_8))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex)

        val enc = com.jarvis.mobile.nativecore.JarvisRustEngine.aesEncryptText("IronShield Vault Secret", "passphrase-omega")
        assertNotEquals("IronShield Vault Secret", enc)
        assertEquals("IronShield Vault Secret", com.jarvis.mobile.nativecore.JarvisRustEngine.aesDecryptText(enc, "passphrase-omega"))

        assertTrue(com.jarvis.mobile.nativecore.JarvisRustEngine.passwordEntropyBits("abc") < 20.0)
        assertTrue(com.jarvis.mobile.nativecore.JarvisRustEngine.passwordEntropyBits("J@rv1s!Om3gA#2026\$Lab") >= 80.0)

        // Build IPv4 + UDP (dst=53) + DNS query packet for evil.test.com
        val qname = byteArrayOf(
            4, 'e'.code.toByte(), 'v'.code.toByte(), 'i'.code.toByte(), 'l'.code.toByte(),
            4, 't'.code.toByte(), 'e'.code.toByte(), 's'.code.toByte(), 't'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0
        )
        val totalLen = 20 + 8 + 12 + qname.size + 4
        val pkt = ByteArray(totalLen)
        pkt[0] = 0x45.toByte()
        pkt[2] = ((totalLen ushr 8) and 0xFF).toByte()
        pkt[3] = (totalLen and 0xFF).toByte()
        pkt[9] = 17 // UDP
        pkt[12] = 10; pkt[13] = 10; pkt[14] = 0; pkt[15] = 2
        pkt[16] = 10; pkt[17] = 10; pkt[18] = 0; pkt[19] = 1
        pkt[20] = 0xD4.toByte(); pkt[21] = 0x31
        pkt[22] = 0x00; pkt[23] = 0x35 // Port 53
        pkt[32] = 0x00; pkt[33] = 0x01 // QDCOUNT = 1
        System.arraycopy(qname, 0, pkt, 40, qname.size)

        assertEquals("evil.test.com", com.jarvis.mobile.nativecore.JarvisNativeEngine.extractDnsQueryDomain(pkt))
        val nx = com.jarvis.mobile.nativecore.JarvisNativeEngine.buildDnsNxdomainResponse(pkt)
        assertNotNull(nx)
        assertEquals(pkt.size, nx!!.size)
        assertEquals(1, nx[15].toInt() and 0xFF) // swapped dst IP -> src IP
        assertEquals(2, nx[19].toInt() and 0xFF)
        assertEquals(0x35, nx[21].toInt() and 0xFF) // swapped port 53 -> src port
        assertEquals(0x83, nx[31].toInt() and 0xFF) // RCODE = 3 NXDOMAIN
    }

    @Test
    fun ironShieldThreatIntelMalwareAndSafetyScore() {
        assertEquals("phishing", com.jarvis.mobile.ironshield.ThreatIntelRepository.matchBlockedCategory("sub.free-kyc-update.xyz"))
        assertNull(com.jarvis.mobile.ironshield.ThreatIntelRepository.matchBlockedCategory("safe-site.example", setOf("custom-bad.org")))
        assertEquals("custom-blocked", com.jarvis.mobile.ironshield.ThreatIntelRepository.matchBlockedCategory("api.custom-bad.org", setOf("custom-bad.org")))

        val eicar = com.jarvis.mobile.ironshield.MalwareApkScanner.evaluateHeuristicRisk(
            isSideloaded = false,
            requestedPerms = emptyList(),
            hasLauncherIcon = true,
            isDebuggable = false,
            sha256Hex = "275a021bbfb6489e54d471899f7db9d1663fc695ec2fe2a2c4538aabf651fd0f"
        )
        assertEquals(100, eicar.first)

        val stalker = com.jarvis.mobile.ironshield.MalwareApkScanner.evaluateHeuristicRisk(
            isSideloaded = true,
            requestedPerms = listOf("android.permission.BIND_ACCESSIBILITY_SERVICE", "android.permission.READ_SMS"),
            hasLauncherIcon = false,
            isDebuggable = false,
            sha256Hex = "1234"
        )
        assertTrue(stalker.first >= 70)
        assertTrue(stalker.second.isNotEmpty())

        val safeReport = com.jarvis.mobile.ironshield.DeviceSafetyScoreEngine.computeSafetyScore(
            vpnFirewallActive = true,
            phishingGuardEnabled = true,
            biometricLockEnabled = true,
            highRiskAppsCount = 0,
            thirdPartyAccessibilityCount = 0,
            unexpectedProxyDetected = false,
            openPublicWifi = false
        )
        assertEquals(100, safeReport.score)
        assertFalse(safeReport.crimsonAlert)
        assertEquals("FORTRESS SECURE", safeReport.gradeLabel)

        val riskyReport = com.jarvis.mobile.ironshield.DeviceSafetyScoreEngine.computeSafetyScore(
            vpnFirewallActive = false,
            phishingGuardEnabled = false,
            biometricLockEnabled = false,
            highRiskAppsCount = 2,
            thirdPartyAccessibilityCount = 1,
            unexpectedProxyDetected = true,
            openPublicWifi = true
        )
        assertTrue(riskyReport.score < 50)
        assertTrue(riskyReport.crimsonAlert)
        assertTrue(riskyReport.findings.size >= 5)
    }

    @Test
    fun storageChunkedIoStabilityCrashProofThermalOtaAndAudioSyncVideo() {
        assertEquals(10.0, com.jarvis.mobile.storage.UnlimitedStorageManager.formatGb(10L * 1024L * 1024L * 1024L), 0.1)
        val payload = ByteArray(150_000) { (it % 251).toByte() }
        val baos = java.io.ByteArrayOutputStream()
        val copied = com.jarvis.mobile.storage.UnlimitedStorageManager.copyStreamChunked(
            java.io.ByteArrayInputStream(payload),
            baos
        )
        assertEquals(payload.size.toLong(), copied)
        assertTrue(payload.contentEquals(baos.toByteArray()))

        assertTrue(com.jarvis.mobile.stability.CrashProofManager.shouldEnterSafeMode(1000L, 12_000L, 1))
        assertTrue(com.jarvis.mobile.stability.CrashProofManager.shouldEnterSafeMode(1000L, 120_000L, 2))
        assertFalse(com.jarvis.mobile.stability.CrashProofManager.shouldEnterSafeMode(1000L, 120_000L, 1))

        assertTrue(com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(60, false, 42.5, true).lowPowerMode)
        assertTrue(com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(15, false, 31.0, true).lowPowerMode)
        assertFalse(com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(15, true, 31.0, true).lowPowerMode)
        assertFalse(com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(10, false, 45.0, false).lowPowerMode)
        assertFalse(com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(80, false, 30.0, true).lowPowerMode)

        assertTrue(com.jarvis.mobile.stability.GitHubOtaUpdater.isRemoteVersionNewer("1.0.0", "v1.1.0"))
        assertFalse(com.jarvis.mobile.stability.GitHubOtaUpdater.isRemoteVersionNewer("2.0.0", "v1.9.9"))
        assertFalse(com.jarvis.mobile.stability.GitHubOtaUpdater.isRemoteVersionNewer("1.0", "1.0"))

        val bible = com.jarvis.mobile.model.CharacterBibleEntry(1L, "Aarav", "orange jacket", "Pixar 3D", locked = true)
        val injectedOnce = JarvisVideoStudioEngine.injectCharacterBible("Aarav sprints at neon tower", listOf(bible))
        assertTrue(injectedOnce.startsWith("Character & Style Bible Locked:"))
        assertTrue(injectedOnce.contains("orange jacket"))
        assertEquals(injectedOnce, JarvisVideoStudioEngine.injectCharacterBible(injectedOnce, listOf(bible)))

        // Synthesize 44-byte WAV header (1 ch, 22050 Hz, 16-bit) + 1.0 second PCM payload (44100 bytes)
        val wavBytes = ByteArray(44 + 44100)
        val bb = java.nio.ByteBuffer.wrap(wavBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bb.putShort(22, 1)
        bb.putInt(24, 22050)
        bb.putShort(34, 16)
        assertEquals(1000L, JarvisVideoStudioEngine.computeWavDurationMs(wavBytes))

        val scenes = JarvisVideoStudioEngine.buildDefaultScenes("Sheru Space")
        val locks = JarvisVideoStudioEngine.buildTimelineLocks(scenes, listOf(2000L, 3500L, 1800L))
        assertEquals(3, locks.size)
        assertEquals(2180L, locks[0].durationMs)
        assertEquals(locks[0].endMs, locks[1].startMs)
        assertEquals(3850L, locks[1].durationMs) // +350ms pause cue
        assertEquals(locks[1].endMs, locks[2].startMs)

        val ducked = JarvisVideoStudioEngine.mixAudioDuckingPcm(
            speechTracks = listOf(locks[0] to ShortArray(4000) { 9000 }),
            totalDurationMs = 2000L,
            sampleRate = 22050
        )
        assertEquals(44100, ducked.size)
        assertTrue(ducked.any { it.toInt() != 0 })

        val jwtVuln = LocalOwaspSandboxServer.routeRequest("/jwt", mapOf("alg" to "none")).third
        assertTrue(jwtVuln.contains("VULNERABLE"))
        val jwtSecure = LocalOwaspSandboxServer.routeRequest("/jwt", mapOf("alg" to "RS256")).third
        assertTrue(jwtSecure.contains("JARVIS{JWT_ALG_NONE_BLOCKED}"))
    }

    @Test
    fun apiKeyFileImporterParsesEnvAndJsonCleanly() {
        val baseCfg = com.jarvis.mobile.model.ApiAndPersonaConfig()

        val envPayload = """
            # Comment line
            export GEMINI_API_KEY="AIzaTestSecret999"
            ELEVENLABS_API_KEY='sk_test_el_123'
            ELEVENLABS_VOICE_ID=voice_99 # inline comment
            FASTAPI_SERVER_URL=http://192.168.1.55:8000
        """.trimIndent()
        val envRes = com.jarvis.mobile.data.ApiKeyFileImporter.mergeIntoConfig(envPayload, baseCfg).getOrThrow()
        assertEquals("AIzaTestSecret999", envRes.updatedConfig.geminiApiKey)
        assertEquals("sk_test_el_123", envRes.updatedConfig.elevenLabsApiKey)
        assertEquals("voice_99", envRes.updatedConfig.elevenLabsVoiceId)
        assertEquals("http://192.168.1.55:8000", envRes.updatedConfig.fastApiServerUrl)
        assertEquals("gemini", envRes.updatedConfig.onlineProvider)
        assertEquals("elevenlabs", envRes.updatedConfig.voiceProvider)
        assertFalse(envRes.summaryMessage.contains("AIzaTestSecret999"))
        assertFalse(envRes.summaryMessage.contains("sk_test_el_123"))

        val jsonPayload = """
            {
              "keys": {
                "openAiApiKey": "sk-proj-abc",
                "groqApiKey": "gsk_test_777"
              }
            }
        """.trimIndent()
        val jsonRes = com.jarvis.mobile.data.ApiKeyFileImporter
            .mergeIntoConfig(jsonPayload, envRes.updatedConfig)
            .getOrThrow()
        // Existing keys not present in JSON remain intact
        assertEquals("AIzaTestSecret999", jsonRes.updatedConfig.geminiApiKey)
        assertEquals("sk-proj-abc", jsonRes.updatedConfig.openAiApiKey)
        assertEquals("gsk_test_777", jsonRes.updatedConfig.customApiKey)
        assertEquals("https://api.groq.com/openai/v1", jsonRes.updatedConfig.customBaseUrl)

        assertTrue(com.jarvis.mobile.data.ApiKeyFileImporter.mergeIntoConfig("", baseCfg).isFailure)
        assertTrue(com.jarvis.mobile.data.ApiKeyFileImporter.mergeIntoConfig("UNKNOWN_VAR=123", baseCfg).isFailure)
    }
}
