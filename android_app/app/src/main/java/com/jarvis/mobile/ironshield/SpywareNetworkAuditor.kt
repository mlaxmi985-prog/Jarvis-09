package com.jarvis.mobile.ironshield

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import org.json.JSONArray
import org.json.JSONObject

data class SpywareNetworkAuditReport(
    val thirdPartyAccessibilityServices: List<String>,
    val thirdPartyNotificationListeners: List<String>,
    val thirdPartyDeviceAdmins: List<String>,
    val unexpectedProxyHost: String?,
    val openOrUnsecuredWifiSuspected: Boolean
)

/**
 * Anti-Spyware & Network Guard:
 * Audits enabled Accessibility Services, Device Admins, Notification Listeners,
 * and unexpected HTTP proxies / open network states.
 */
object SpywareNetworkAuditor {

    fun auditDevice(context: Context): SpywareNetworkAuditReport {
        val ownPkg = context.packageName

        // 1. Third-party Accessibility Services
        val accList = mutableListOf<String>()
        runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
            val enabled = am?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK).orEmpty()
            for (svc in enabled) {
                val pkg = svc.resolveInfo?.serviceInfo?.packageName ?: continue
                if (pkg != ownPkg && !isTrustedSystemVendor(pkg)) {
                    accList.add(pkg)
                }
            }
        }

        // 2. Third-party Notification Listeners
        val notifList = mutableListOf<String>()
        runCatching {
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            flat.split(":").forEach { comp ->
                val pkg = comp.substringBefore("/").trim()
                if (pkg.isNotBlank() && pkg != ownPkg && !isTrustedSystemVendor(pkg)) {
                    notifList.add(pkg)
                }
            }
        }

        // 3. Third-party Device Admins
        val adminList = mutableListOf<String>()
        runCatching {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.activeAdmins?.forEach { comp ->
                val pkg = comp.packageName
                if (pkg != ownPkg && !isTrustedSystemVendor(pkg)) {
                    adminList.add(pkg)
                }
            }
        }

        // 4. Unexpected HTTP Proxy Check
        var proxyHost: String? = null
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val defaultProxy = cm?.defaultProxy
            val host = defaultProxy?.host ?: System.getProperty("http.proxyHost")
            if (!host.isNullOrBlank() && host != "127.0.0.1" && host != "localhost") {
                proxyHost = "$host:${defaultProxy?.port ?: 0}"
            }
        }

        // 5. Public Wi-Fi signal heuristic (not metered & active Wi-Fi without captive-check verification)
        var unvalidatedWifi = false
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork
            val caps = cm?.getNetworkCapabilities(net)
            if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
                    unvalidatedWifi = true
                }
            }
        }

        return SpywareNetworkAuditReport(
            thirdPartyAccessibilityServices = accList.distinct(),
            thirdPartyNotificationListeners = notifList.distinct(),
            thirdPartyDeviceAdmins = adminList.distinct(),
            unexpectedProxyHost = proxyHost,
            openOrUnsecuredWifiSuspected = unvalidatedWifi
        )
    }

    fun toJson(report: SpywareNetworkAuditReport): JSONObject = JSONObject().apply {
        put("accessibilityServices", JSONArray(report.thirdPartyAccessibilityServices))
        put("notificationListeners", JSONArray(report.thirdPartyNotificationListeners))
        put("deviceAdmins", JSONArray(report.thirdPartyDeviceAdmins))
        put("unexpectedProxy", report.unexpectedProxyHost ?: "")
        put("captiveOrPublicWifi", report.openOrUnsecuredWifiSuspected)
    }

    private fun isTrustedSystemVendor(pkg: String): Boolean {
        return pkg.startsWith("com.google.android.") ||
            pkg.startsWith("com.android.") ||
            pkg.startsWith("com.samsung.") ||
            pkg.startsWith("com.miui.") ||
            pkg.startsWith("com.oplus.") ||
            pkg.startsWith("com.coloros.")
    }
}
