package com.jarvis.mobile

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.jarvis.mobile.core.JarvisRuntime
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class JarvisApplication : Application() {

    lateinit var runtime: JarvisRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        com.jarvis.mobile.stability.CrashProofManager.installGlobalHandler(applicationContext)
        PDFBoxResourceLoader.init(applicationContext)
        createNotificationChannels()
        runtime = JarvisRuntime.getInstance(applicationContext)
        if (!com.jarvis.mobile.stability.CrashProofManager.isSafeModeActive(applicationContext)) {
            runtime.prewarmVoiceEngines()
        }
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val orbChannel = NotificationChannel(
                CHANNEL_ORB,
                "JARVIS Floating Orb & HUD",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent Floating Orb & hands-free voice listener"
            }
            val alertChannel = NotificationChannel(
                CHANNEL_ALERTS,
                "JARVIS VIP, Calls & Security Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Urgent VIP call takeover alerts, phishing warnings, and SOS logs"
            }
            nm.createNotificationChannel(orbChannel)
            nm.createNotificationChannel(alertChannel)
        }
    }

    companion object {
        const val CHANNEL_ORB = "jarvis_orb_channel"
        const val CHANNEL_ALERTS = "jarvis_alerts_channel"
    }
}
