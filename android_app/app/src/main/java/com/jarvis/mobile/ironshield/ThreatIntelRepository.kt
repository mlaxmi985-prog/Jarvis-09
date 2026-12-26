package com.jarvis.mobile.ironshield

import java.util.Locale

/**
 * Curated on-device threat intelligence database of malicious/phishing/spyware domains
 * and known-bad SHA-256 signatures (including EICAR standard verification hash).
 */
object ThreatIntelRepository {

    val BUILTIN_BLOCKED_DOMAINS: Map<String, String> = mapOf(
        "doubleclick-track.bad" to "spyware-tracker",
        "free-kyc-update.xyz" to "phishing",
        "sbi-reward-claim.top" to "upi-scam",
        "hdfc-pan-verify.click" to "banking-phish",
        "paytm-bonus-cash.ru" to "upi-scam",
        "apk-mod-stealer.cc" to "malware-dropper",
        "spy-telemetry-c2.net" to "spyware-c2",
        "adware-popup-push.biz" to "adware",
        "bit-drainer-wallet.io" to "crypto-drainer",
        "evil-phish-test.jarvis" to "local-drill"
    )

    val KNOWN_BAD_SHA256: Map<String, String> = mapOf(
        // Standard harmless AV EICAR verification string digest
        "275a021bbfb6489e54d471899f7db9d1663fc695ec2fe2a2c4538aabf651fd0f" to "EICAR-Test-Signature",
        // Sample simulated test malware payload string ("JARVIS_MALWARE_TEST_SAMPLE")
        "5f7c2b3c2d5e8c28a53f6d31cb1a0f9d4a02d7c2e2d7d293e0e50a7c772e2f8a" to "Simulated-Trojan-Sample"
    )

    fun matchBlockedCategory(domainRaw: String, customDomains: Set<String> = emptySet()): String? {
        val domain = domainRaw.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (domain.isEmpty()) return null

        BUILTIN_BLOCKED_DOMAINS[domain]?.let { return it }
        for ((bad, cat) in BUILTIN_BLOCKED_DOMAINS) {
            if (domain.endsWith(".$bad")) return cat
        }
        for (custom in customDomains) {
            val c = custom.trim().trimEnd('.').lowercase(Locale.ROOT)
            if (c.isNotEmpty() && (domain == c || domain.endsWith(".$c"))) {
                return "custom-blocked"
            }
        }
        if (domain.contains("-kyc-verify") || domain.contains("free-upi-reward") || domain.contains("stealer-c2")) {
            return "heuristic-phishing"
        }
        return null
    }
}
