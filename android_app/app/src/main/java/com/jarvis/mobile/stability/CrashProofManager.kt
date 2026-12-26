package com.jarvis.mobile.stability

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Global UncaughtExceptionHandler + Boot-Loop Safe Mode Recovery Manager.
 * Logs fatal crashes cleanly and boots into a lightweight Safe Mode Launcher if
 * consecutive or rapid startup crashes happen, preventing boot loops.
 */
object CrashProofManager {

    private const val PREFS_NAME = "jarvis_stability_prefs"
    private const val KEY_BOOT_MS = "last_boot_ms"
    private const val KEY_CRASH_COUNT = "recent_crash_count"
    private const val KEY_SAFE_MODE = "safe_mode_active"
    private const val KEY_LAST_CRASH = "last_crash_summary"

    @Volatile
    private var installed = false

    fun installGlobalHandler(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val bootMs = System.currentTimeMillis()
        prefs.edit().putLong(KEY_BOOT_MS, bootMs).apply()

        if (installed) return
        installed = true
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val trace = sw.toString().take(2000)
                val now = System.currentTimeMillis()
                val prevBoot = prefs.getLong(KEY_BOOT_MS, now)
                val prevCount = prefs.getInt(KEY_CRASH_COUNT, 0) + 1
                val enterSafe = shouldEnterSafeMode(prevBoot, now, prevCount)

                prefs.edit()
                    .putInt(KEY_CRASH_COUNT, prevCount)
                    .putBoolean(KEY_SAFE_MODE, enterSafe)
                    .putString(KEY_LAST_CRASH, "${throwable.javaClass.simpleName}: ${throwable.message}\n$trace")
                    .commit()

                File(appCtx.filesDir, "last_crash.txt").writeText(
                    "Thread: ${thread.name}\nTimeMs: $now\nSafeModeTriggered: $enterSafe\n$trace"
                )
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun shouldEnterSafeMode(bootMs: Long, crashMs: Long, consecutiveCrashCount: Int): Boolean {
        val uptimeMs = (crashMs - bootMs).coerceAtLeast(0L)
        return consecutiveCrashCount >= 2 || uptimeMs < 45_000L
    }

    fun isSafeModeActive(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_SAFE_MODE, false)

    fun getLastCrashSummary(context: Context): String =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_CRASH, "").orEmpty()

    fun markHealthyRuntime(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_SAFE_MODE, false) && prefs.getInt(KEY_CRASH_COUNT, 0) > 0) {
            prefs.edit().putInt(KEY_CRASH_COUNT, 0).apply()
        }
    }

    fun exitSafeMode(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SAFE_MODE, false)
            .putInt(KEY_CRASH_COUNT, 0)
            .apply()
    }
}
