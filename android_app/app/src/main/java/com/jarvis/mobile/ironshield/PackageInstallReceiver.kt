package com.jarvis.mobile.ironshield

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.jarvis.mobile.core.JarvisRuntime
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Real-Time APK Install Guard monitoring ACTION_PACKAGE_ADDED / REPLACED,
 * computing SHA-256 + heuristic malware score, logging to SQLite, and alerting on risk >= 55.
 */
class PackageInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_PACKAGE_ADDED && action != Intent.ACTION_PACKAGE_REPLACED) return
        val pkg = intent.data?.schemeSpecificPart?.trim().orEmpty()
        if (pkg.isBlank() || pkg == context.packageName) return

        val pending = goAsync()
        val runtime = JarvisRuntime.getInstance(context.applicationContext)
        runtime.scope.launch {
            try {
                val res = MalwareApkScanner.scanSinglePackage(context.applicationContext, runtime.db, pkg)
                if (res != null) {
                    val isThreat = res.riskScore >= 55
                    val sev = if (isThreat) "critical" else "info"
                    runtime.db.addSecurityEvent(
                        if (isThreat) "MALWARE_APK_ALERT" else "APK_SCANNED",
                        "${res.appName} ($pkg): risk=${res.riskScore}/100 | ${res.riskReasons.ifBlank { "Clean" }}",
                        sev
                    )
                    if (isThreat) {
                        runtime.emitUi("threat_alert", JSONObject().put("active", true).put("reason", res.riskReasons).toString())
                        runtime.postHighPriorityAlert("Iron-Shield APK Alert: ${res.appName}", "Risk ${res.riskScore}/100: ${res.riskReasons}")
                        runtime.speakHuman("सावधान बॉस! नया इंस्टॉल ऐप '${res.appName}' संदिग्ध है (रिस्क ${res.riskScore}%)। गार्डियन टैब में स्कैन देखें।")
                    }
                    runtime.emitUi("state_refresh", "{}")
                }
            } finally {
                pending.finish()
            }
        }
    }
}
