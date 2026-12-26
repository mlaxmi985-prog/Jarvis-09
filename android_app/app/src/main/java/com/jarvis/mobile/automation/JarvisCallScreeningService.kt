package com.jarvis.mobile.automation

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.llm.HumanPersonaPrompt
import com.jarvis.mobile.model.CallLogEntry
import org.json.JSONObject

/**
 * Human-Style Call Screening Service:
 * Identifies VIP/Friend/Family/Work callers, prepares casual vs polite Hindi/Hinglish persona lines,
 * triggers urgent VIP takeover alerts, and saves structured call summaries to SQLite.
 */
class JarvisCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            callDetails.callDirection != Call.Details.DIRECTION_INCOMING
        ) {
            respondToCall(callDetails, CallResponse.Builder().build())
            return
        }

        val runtime = JarvisRuntime.getInstance(applicationContext)
        val cfg = runtime.db.getConfig()
        val phone = callDetails.handle?.schemeSpecificPart ?: "Unknown"
        val vip = runtime.db.findVipByPhone(phone)
        val callerName = vip?.name ?: phone
        val relationship = vip?.relationship ?: "unknown"
        val tone = vip?.preferredTone ?: "polite"

        val humanScript = HumanPersonaPrompt.buildCallPersonaReply(
            callerName = callerName,
            relationship = relationship,
            incomingTranscript = ""
        )

        val urgent = vip?.notifyUrgent == true
        val modeLabel = if (cfg.autoAttendCalls) "Auto-Attend Armed ($tone)" else "Monitored"

        runtime.db.addCallLog(
            CallLogEntry(
                callerName = callerName,
                phoneNumber = phone,
                relationship = relationship,
                actionTaken = modeLabel,
                transcript = humanScript,
                summary = "Incoming call from $callerName [$relationship]. Prepared persona: $humanScript",
                urgent = urgent,
                timestampMs = System.currentTimeMillis()
            )
        )

        if (cfg.autoAttendCalls || urgent) {
            runtime.activeCallTakeoverSummary = "$callerName ($relationship): $humanScript"
            runtime.postHighPriorityAlert(
                title = if (urgent) "VIP Call Takeover: $callerName" else "JARVIS Screening Call: $callerName",
                body = "Tone: $tone | $humanScript"
            )
            runtime.emitUi(
                "call_event",
                JSONObject()
                    .put("caller", callerName)
                    .put("phone", phone)
                    .put("urgent", urgent)
                    .put("script", humanScript)
                    .toString()
            )
        }

        respondToCall(
            callDetails,
            CallResponse.Builder()
                .setDisallowCall(false)
                .setRejectCall(false)
                .setSkipCallLog(false)
                .setSkipNotification(false)
                .build()
        )
    }
}
