package com.jarvis.mobile.emotion

import java.util.Locale

enum class JarvisMood(
    val id: String,
    val labelHi: String,
    val orbHex: String,
    val ttsRate: Float,
    val ttsPitch: Float,
    val warmthPrefixHi: String
) {
    HAPPY_EXCITED(
        id = "happy_excited",
        labelHi = "खुश / उत्साहित",
        orbHex = "#FFB300",
        ttsRate = 1.05f,
        ttsPitch = 1.00f,
        warmthPrefixHi = "वाह बॉस, यह सुनकर बहुत अच्छा लगा!"
    ),
    TIRED_STRESSED(
        id = "tired_stressed",
        labelHi = "थका / तनाव",
        orbHex = "#7C4DFF",
        ttsRate = 0.94f,
        ttsPitch = 0.91f,
        warmthPrefixHi = "बॉस, थोड़ा आराम भी ज़रूरी है—मैं हल्के में संभाल लेता हूँ।"
    ),
    SAD_LOW(
        id = "sad_low",
        labelHi = "उदास",
        orbHex = "#7C4DFF",
        ttsRate = 0.92f,
        ttsPitch = 0.89f,
        warmthPrefixHi = "चिंता मत कीजिए बॉस, मैं आपके साथ हूँ।"
    ),
    FRUSTRATED_ANGRY(
        id = "frustrated_angry",
        labelHi = "परेशान / नाराज़",
        orbHex = "#FF3D00",
        ttsRate = 0.96f,
        ttsPitch = 0.92f,
        warmthPrefixHi = "एक पल रुकिए बॉस, हम इसे शांति से अभी ठीक कर देते हैं।"
    ),
    FOCUSED_SERIOUS(
        id = "focused_serious",
        labelHi = "फ़ोकस्ड",
        orbHex = "#00E5FF",
        ttsRate = 1.02f,
        ttsPitch = 0.95f,
        warmthPrefixHi = ""
    ),
    CALM_FRIENDLY(
        id = "calm_friendly",
        labelHi = "शांत / मित्रवत",
        orbHex = "#00E5FF",
        ttsRate = 1.00f,
        ttsPitch = 0.95f,
        warmthPrefixHi = ""
    )
}

data class EmotionAnalysis(
    val mood: JarvisMood,
    val confidenceScore: Int,
    val reason: String
) {
    fun accentModulatedRate(accent: String): Float {
        val base = mood.ttsRate
        return when (accent) {
            "en-GB" -> (base * 0.98f).coerceIn(0.82f, 1.15f)
            "en-IN" -> base.coerceIn(0.82f, 1.18f)
            else -> base.coerceIn(0.82f, 1.15f)
        }
    }

    fun accentModulatedPitch(accent: String): Float {
        val base = mood.ttsPitch
        return when (accent) {
            "en-GB" -> (base * 0.96f).coerceIn(0.80f, 1.10f)
            else -> base.coerceIn(0.80f, 1.10f)
        }
    }
}

/**
 * Detects 6 live user mood states from Hinglish/Hindi/English cues and speech intensity,
 * modulating TTS prosody, GLSL Orb colors, and compassionate companion responses.
 */
object EmotionEngine {

    fun analyze(text: String, micPeakPct: Int = 0): EmotionAnalysis {
        val clean = text.trim()
        val lower = clean.lowercase(Locale.ROOT)

        val frustratedWords = listOf(
            "angry", "frustrated", "irritat", "bakwas", "gussa", "bekar", "kya problem",
            "dimag kharab", "band karo", "nahi chal raha", "क्यों नहीं", "गुस्सा", "बकवास", "दिमाग खराब"
        )
        if (frustratedWords.any { lower.contains(it) } || micPeakPct >= 88) {
            return EmotionAnalysis(JarvisMood.FRUSTRATED_ANGRY, 86, "Detected urgency/frustration cues")
        }

        val tiredWords = listOf(
            "tired", "exhausted", "sleepy", "thak", "thakan", "neend", "stress", "tension",
            "bohot kaam", "sar dard", "थक", "थकान", "नींद", "तनाव", "सिर दर्द"
        )
        if (tiredWords.any { lower.contains(it) }) {
            return EmotionAnalysis(JarvisMood.TIRED_STRESSED, 84, "Detected fatigue or stress cues")
        }

        val sadWords = listOf(
            "sad", "lonely", "depress", "udaas", "udas", "dukhi", "bura lag", "miss you",
            "akela", "उदास", "दुखी", "अकेला", "मन नहीं"
        )
        if (sadWords.any { lower.contains(it) }) {
            return EmotionAnalysis(JarvisMood.SAD_LOW, 82, "Detected low/sad emotional tone")
        }

        val happyWords = listOf(
            "happy", "awesome", "great", "amazing", "badhiya", "maza", "shabash", "wow",
            "congrats", "jeete", "khush", "mast", "बढ़िया", "मज़ा", "खुश", "शानदार", "वाह"
        )
        if (happyWords.any { lower.contains(it) }) {
            return EmotionAnalysis(JarvisMood.HAPPY_EXCITED, 85, "Detected positive excitement")
        }

        val focusedWords = listOf(
            "code", "kotlin", "python", "c++", "debug", "compile", "server", "security",
            "owasp", "database", "study", "plan", "project", "terminal", "कोड", "प्रोजेक्ट"
        )
        if (focusedWords.any { lower.contains(it) }) {
            return EmotionAnalysis(JarvisMood.FOCUSED_SERIOUS, 78, "Detected deep work/focus context")
        }

        return EmotionAnalysis(JarvisMood.CALM_FRIENDLY, 75, "Balanced conversational baseline")
    }
}
