package com.jarvis.mobile.automation

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.core.SecondBrainFts
import com.jarvis.mobile.llm.HumanPersonaPrompt
import java.util.Collections

/**
 * Monitors notifications for:
 * 1. Real-time Scam/Phishing protection (PhishingGuard)
 * 2. Offline Auto UPI & Earnings SMS Tracker
 * 3. Shift/Driving Hindi Notification Announcement + WhatsApp RemoteInput Auto-Reply
 */
class JarvisNotificationService : NotificationListenerService() {

    private val handledKeys = Collections.synchronizedSet(LinkedHashSet<String>())

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName || sbn.isOngoing) return

        val extras = sbn.notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        val dedupKey = "${sbn.key}:${title.hashCode()}:${text.hashCode()}"
        if (!handledKeys.add(dedupKey)) return
        if (handledKeys.size > 150) {
            handledKeys.firstOrNull()?.let { handledKeys.remove(it) }
        }

        val runtime = JarvisRuntime.getInstance(applicationContext)
        val cfg = runtime.db.getConfig()

        // 1. Offline Auto UPI & Earnings Ledger Extraction
        val upiParsed = SecondBrainFts.parseUpiTransaction(title, text)
        if (upiParsed != null) {
            runtime.db.addUpiTransaction(
                kind = upiParsed.kind,
                amount = upiParsed.amount,
                merchant = upiParsed.merchant,
                category = upiParsed.category,
                rawSms = text.take(200)
            )
        }

        // 2. Phishing & Scam Link Protection
        if (cfg.phishingGuardEnabled) {
            val report = PhishingGuard.analyzeMessage(title, text)
            if (report.isSuspicious) {
                val warnText = "Scam alert from $title (score ${report.riskScore}%): ${report.reasons.joinToString("; ")}"
                runtime.db.addSecurityEvent("PHISHING_WARNING", warnText, "critical")
                runtime.postHighPriorityAlert("SCAM / PHISHING WARNING", warnText)
                runtime.speakHuman("सावधान बॉस! $title से संदिग्ध स्कैम संदेश आया है। इस लिंक पर क्लिक मत कीजिएगा।")
            }
        }

        // 3. Hands-Free Hindi Announcement + WhatsApp / Messaging Auto-Pilot
        val isWhatsApp = sbn.packageName == "com.whatsapp" || sbn.packageName == "com.whatsapp.w4b"
        val isSmsApp = sbn.packageName.contains("messaging") || sbn.packageName.contains("mms")
        val isShiftOrAutoPilot = cfg.activeProtocol == "shift" || cfg.whatsAppAutoPilot

        if ((isWhatsApp || isSmsApp) && isShiftOrAutoPilot) {
            val matchedVip = runtime.db.listVipContacts().firstOrNull { v ->
                title.contains(v.name, ignoreCase = true) || (v.phone.isNotBlank() && title.contains(v.phone))
            }
            val relationship = matchedVip?.relationship ?: "friend"
            val urgent = (matchedVip?.notifyUrgent == true) || HumanPersonaPrompt.containsUrgentSignal(text.lowercase())

            if (urgent || cfg.activeProtocol == "shift") {
                runtime.speakHuman("जी बॉस, $title का संदेश आया है: ${text.take(120)}")
            }

            if (isWhatsApp && cfg.whatsAppAutoPilot) {
                val replyAction = sbn.notification.actions?.firstOrNull { act ->
                    act.remoteInputs?.isNotEmpty() == true && act.actionIntent != null
                }
                if (replyAction != null) {
                    val replyBody = HumanPersonaPrompt.buildMessageAutoReply(title, relationship, text)
                    val remoteInputs = replyAction.remoteInputs
                    val replyPendingIntent = replyAction.actionIntent
                    if (remoteInputs != null && remoteInputs.isNotEmpty() && replyPendingIntent != null) {
                        runCatching {
                            val intent = Intent()
                            val bundle = Bundle()
                            for (ri in remoteInputs) {
                                bundle.putCharSequence(ri.resultKey, replyBody)
                            }
                            RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
                            replyPendingIntent.send(applicationContext, 0, intent)
                            runtime.db.addSecurityEvent(
                                "WHATSAPP_AUTOREPLY",
                                "Auto-replied to $title: $replyBody",
                                "info"
                            )
                        }
                    }
                }
            }
        }
    }
}
