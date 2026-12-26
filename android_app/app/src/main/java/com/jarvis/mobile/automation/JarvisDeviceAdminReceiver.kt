package com.jarvis.mobile.automation

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.os.UserHandle
import com.jarvis.mobile.core.JarvisRuntime

/**
 * Logs failed lock-screen unlock attempts into JARVIS Security Guard vault.
 */
class JarvisDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        JarvisRuntime.getInstance(context).db.addSecurityEvent(
            "SECURITY_GUARD_ACTIVE",
            "Device Admin Intruder Monitor enabled",
            "info"
        )
    }

    override fun onPasswordFailed(context: Context, intent: Intent, user: UserHandle) {
        super.onPasswordFailed(context, intent, user)
        val runtime = JarvisRuntime.getInstance(context)
        runtime.db.addSecurityEvent(
            "INTRUDER_UNLOCK_FAILED",
            "Failed lock-screen PIN/Pattern attempt detected",
            "warning"
        )
        runtime.postHighPriorityAlert(
            "JARVIS Security Guard",
            "Failed device unlock attempt recorded."
        )
    }
}
