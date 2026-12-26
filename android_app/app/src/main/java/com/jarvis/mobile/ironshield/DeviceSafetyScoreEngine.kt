package com.jarvis.mobile.ironshield

data class SafetyScoreReport(
    val score: Int,
    val gradeLabel: String,
    val crimsonAlert: Boolean,
    val findings: List<String>
)

/**
 * Pure Device Safety Score (0-100%) engine evaluating firewall, malware scan hits,
 * phishing guard, proxy integrity, and intrusive permission bindings.
 */
object DeviceSafetyScoreEngine {

    fun computeSafetyScore(
        vpnFirewallActive: Boolean,
        phishingGuardEnabled: Boolean,
        biometricLockEnabled: Boolean,
        highRiskAppsCount: Int,
        thirdPartyAccessibilityCount: Int,
        unexpectedProxyDetected: Boolean,
        openPublicWifi: Boolean = false
    ): SafetyScoreReport {
        var score = 100
        val findings = mutableListOf<String>()

        if (!vpnFirewallActive) {
            score -= 12
            findings.add("DNS Firewall बंद है (Zero-leak protection off)")
        }
        if (!phishingGuardEnabled) {
            score -= 10
            findings.add("Scam/Phishing Guard बंद है")
        }
        if (!biometricLockEnabled) {
            score -= 5
            findings.add("Voice Biometric Lock निष्क्रिय है")
        }
        if (highRiskAppsCount > 0) {
            val penalty = (highRiskAppsCount * 16).coerceAtMost(45)
            score -= penalty
            findings.add("$highRiskAppsCount उच्च-जोखिम वाले ऐप्स/साइडलोड पैकेज मिले")
        }
        if (thirdPartyAccessibilityCount > 0) {
            val penalty = (thirdPartyAccessibilityCount * 10).coerceAtMost(24)
            score -= penalty
            findings.add("$thirdPartyAccessibilityCount बाहरी ऐप्स को Accessibility नियंत्रण प्राप्त है")
        }
        if (unexpectedProxyDetected) {
            score -= 18
            findings.add("संदिग्ध HTTP प्रॉक्सी रूटिंग सक्रिय पाई गई")
        }
        if (openPublicWifi) {
            score -= 10
            findings.add("बिना पासवर्ड का ओपन Wi-Fi नेटवर्क जुड़ा है")
        }

        val clamped = score.coerceIn(0, 100)
        val crimson = clamped < 65 || highRiskAppsCount > 0 || unexpectedProxyDetected
        val label = when {
            clamped >= 90 -> "FORTRESS SECURE"
            clamped >= 70 -> "PROTECTED"
            clamped >= 50 -> "CAUTION"
            else -> "HIGH THREAT ALERT"
        }
        if (findings.isEmpty()) findings.add("सभी आयरन-शील्ड सुरक्षा परतें सुरक्षित और सक्रिय हैं।")

        return SafetyScoreReport(
            score = clamped,
            gradeLabel = label,
            crimsonAlert = crimson,
            findings = findings
        )
    }
}
