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
}
