package com.jarvis.mobile.automation

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.VideoProfile
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.llm.HumanPersonaPrompt
import com.jarvis.mobile.model.CallLogEntry

/**
 * Optional InCallService enabling hands-free answering / ending calls when JARVIS Auto-Attend
 * or default Phone role is active, plus human speakerphone greeting handoff and post-call summary.
 */
class JarvisInCallService : InCallService() {

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        currentCall = call
        val runtime = JarvisRuntime.getInstance(applicationContext)
        val cfg = runtime.db.getConfig()
        val phone = call.details?.handle?.schemeSpecificPart ?: "Unknown"
        val vip = runtime.db.findVipByPhone(phone)
        val callerName = vip?.name ?: phone
        val relationship = vip?.relationship ?: "unknown"

        val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            call.details?.state ?: Call.STATE_NEW
        } else {
            @Suppress("DEPRECATION")
            call.state
        }

        if (cfg.autoAttendCalls && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && state == Call.STATE_RINGING) {
            runCatching {
                call.answer(VideoProfile.STATE_AUDIO_ONLY)
                val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                am?.mode = AudioManager.MODE_IN_COMMUNICATION
                val line = HumanPersonaPrompt.buildCallPersonaReply(callerName, relationship, "")
                runtime.speakHuman(line)
                runtime.postHighPriorityAlert("Auto-Attended Call: $callerName", "Live Script: $line")
            }
        }
    }

    override fun onCallRemoved(call: Call) {
        super.onCallRemoved(call)
        if (currentCall == call) currentCall = null
        val runtime = JarvisRuntime.getInstance(applicationContext)
        val phone = call.details?.handle?.schemeSpecificPart ?: "Unknown"
        val vip = runtime.db.findVipByPhone(phone)
        val callerName = vip?.name ?: phone
        runtime.db.addCallLog(
            CallLogEntry(
                callerName = callerName,
                phoneNumber = phone,
                relationship = vip?.relationship ?: "unknown",
                actionTaken = "Call Ended",
                transcript = "",
                summary = "Call completed with $callerName",
                urgent = vip?.notifyUrgent == true,
                timestampMs = System.currentTimeMillis()
            )
        )
    }

    companion object {
        @Volatile
        private var currentCall: Call? = null

        fun takeOverOrEnd(endCall: Boolean): Boolean {
            val c = currentCall ?: return false
            if (endCall) c.disconnect()
            return true
        }
    }
}
