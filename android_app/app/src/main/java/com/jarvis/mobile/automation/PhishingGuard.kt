package com.jarvis.mobile.automation

data class PhishingReport(
    val isSuspicious: Boolean,
    val riskScore: Int,
    val reasons: List<String>,
    val urlsFound: List<String>
)

/**
 * On-device Phishing & Scam Link Analyzer for notifications, SMS, and user-pasted links.
 */
object PhishingGuard {

    private val URL_REGEX = Regex("""https?://[^\s<>"')]+""", RegexOption.IGNORE_CASE)
    private val IP_HOST_REGEX = Regex("""https?://\d{1,3}(?:\.\d{1,3}){3}""")
    private val SUSPICIOUS_TLDS = listOf(".xyz", ".top", ".tk", ".ml", ".ga", ".cf", ".gq", ".icu", ".vip", ".work", ".click", ".buzz")
    private val SHORTENERS = listOf("bit.ly/", "tinyurl.com/", "t.co/", "shorturl.at/", "rb.gy/", "is.gd/", "cutt.ly/")
    private val SCAM_BAIT = listOf(
        "kyc update", "kyc suspend", "account blocked", "account freeze", "pan update",
        "win lottery", "prize claimed", "electricity bill disconnect", "tonight disconnect",
        "share otp", "verify upi", "claim cashback", "install apk", ".apk"
    )

    fun analyzeMessage(sender: String, body: String): PhishingReport {
        val text = "$sender $body".lowercase()
        val urls = URL_REGEX.findAll(body).map { it.value }.toList()
        val reasons = mutableListOf<String>()
        var score = 0

        for (u in urls) {
            val lu = u.lowercase()
            if (IP_HOST_REGEX.containsMatchIn(lu)) {
                score += 45
                reasons.add("Raw IP-address URL detected ($u)")
            }
            if (SUSPICIOUS_TLDS.any { lu.contains(it) }) {
                score += 35
                reasons.add("High-risk domain extension in link ($u)")
            }
            if (SHORTENERS.any { lu.contains(it) }) {
                score += 20
                reasons.add("Shortened link hiding final destination ($u)")
            }
            if (lu.endsWith(".apk") || lu.contains(".apk?")) {
                score += 55
                reasons.add("Direct APK sideload link detected")
            }
            if (lu.startsWith("http://") && (text.contains("bank") || text.contains("upi") || text.contains("kyc"))) {
                score += 30
                reasons.add("Unencrypted HTTP link claiming banking/KYC")
            }
        }

        val matchedBait = SCAM_BAIT.filter { text.contains(it) }
        if (matchedBait.isNotEmpty()) {
            score += matchedBait.size * 22
            reasons.add("Scam/urgency keywords: ${matchedBait.take(3).joinToString(", ")}")
        }

        val cappedScore = score.coerceAtMost(100)
        return PhishingReport(
            isSuspicious = cappedScore >= 35,
            riskScore = cappedScore,
            reasons = reasons.distinct(),
            urlsFound = urls
        )
    }
}
