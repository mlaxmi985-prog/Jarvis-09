package com.jarvis.mobile

import com.jarvis.mobile.automation.PhishingGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhishingGuardTest {

    @Test
    fun detectsHighRiskKycApkScam() {
        val report = PhishingGuard.analyzeMessage(
            sender = "VK-BANK",
            body = "Urgent KYC suspend alert! Verify UPI now or account blocked: http://192.168.1.9/kyc-update.apk"
        )
        assertTrue(report.isSuspicious)
        assertTrue(report.riskScore >= 70)
        assertTrue(report.urlsFound.isNotEmpty())
    }

    @Test
    fun allowsNormalBenignMessage() {
        val report = PhishingGuard.analyzeMessage(
            sender = "Rahul",
            body = "Bhai sham ko 7 baje chai pe milte hain."
        )
        assertFalse(report.isSuspicious)
    }
}
