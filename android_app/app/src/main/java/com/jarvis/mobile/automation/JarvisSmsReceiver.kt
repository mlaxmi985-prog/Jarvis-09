package com.jarvis.mobile.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.llm.HumanPersonaPrompt

/**
 * Monitors incoming SMS for scam/phishing protection, urgent VIP read-aloud, and SMS Auto-Pilot.
 */
class JarvisSmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val sender = msgs.firstOrNull()?.originatingAddress ?: "Unknown"
        val body = msgs.joinToString("") { it.messageBody.orEmpty() }
        if (body.isBlank()) return

        val runtime = JarvisRuntime.getInstance(context.applicationContext)
        val cfg = runtime.db.getConfig()

        if (cfg.phishingGuardEnabled) {
            val report = PhishingGuard.analyzeMessage(sender, body)
            if (report.isSuspicious) {
                val warn = "SMS Scam Alert ($sender): ${report.reasons.joinToString("; ")}"
                runtime.db.addSecurityEvent("SMS_PHISHING", warn, "critical")
                runtime.postHighPriorityAlert("SMS Phishing Detected", warn)
                runtime.speakHuman("Alert! $sender se ek suspicious scam SMS aaya hai. OTP ya link share mat karna.")
                return
            }
        }

        val vip = runtime.db.findVipByPhone(sender)
        val urgent = vip?.notifyUrgent == true || HumanPersonaPrompt.containsUrgentSignal(body.lowercase())
        if (cfg.whatsAppAutoPilot && vip != null) {
            if (urgent) {
                runtime.speakHuman("${vip.name} ka urgent SMS aaya hai: ${body.take(120)}")
            }
            val reply = HumanPersonaPrompt.buildMessageAutoReply(vip.name, vip.relationship, body)
            runtime.deviceController.sendSms(sender, reply)
            runtime.db.addSecurityEvent("SMS_AUTOREPLY", "Replied to ${vip.name}: $reply", "info")
        }
    }
}
