package com.jarvis.mobile.automation

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.jarvis.mobile.data.JarvisDatabase
import org.json.JSONArray
import org.json.JSONObject

data class DeviceHealthSnapshot(
    val batteryPct: Int,
    val isCharging: Boolean,
    val ramAvailMb: Long,
    val ramTotalMb: Long,
    val storageFreeGb: Double
)

/**
 * Unified Android Device Automation Controller:
 * Intents, Apps, Flashlight, Brightness, Alarms/Timers, Wi-Fi/Bluetooth Panels,
 * SMS sending, WhatsApp launch, Termux bridge, and Hardware Health monitoring.
 */
class DeviceController(
    private val context: Context,
    private val db: JarvisDatabase
) {

    private var torchEnabled = false

    fun setFlashlight(enable: Boolean): Result<String> {
        return runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: throw IllegalStateException("No camera flash unit detected on device")
            cm.setTorchMode(cameraId, enable)
            torchEnabled = enable
            "Flashlight turned ${if (enable) "ON" else "OFF"}"
        }
    }

    fun toggleFlashlight(): Result<String> = setFlashlight(!torchEnabled)

    fun setScreenBrightnessPercent(pct: Int): Result<String> {
        return runCatching {
            val clamped = pct.coerceIn(5, 100)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(context)) {
                val panel = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(panel)
                throw IllegalStateException("Please grant Modify System Settings permission, then retry")
            }
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val val255 = (clamped * 255) / 100
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, val255)
            "Brightness set to $clamped%"
        }
    }

    fun openWifiSettingsPanel(): String {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Intent(Settings.Panel.ACTION_WIFI)
        } else {
            Intent(Settings.ACTION_WIFI_SETTINGS)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Opened Wi-Fi Quick Settings (Android 10+ requires manual toggle)"
    }

    fun openBluetoothSettings(): String {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return "Opened Bluetooth Settings"
    }

    fun openAppByQuery(appQuery: String): Result<String> {
        return runCatching {
            val q = appQuery.trim().lowercase()
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = pm.queryIntentActivities(mainIntent, 0)
            val match = apps.firstOrNull { ri ->
                ri.loadLabel(pm).toString().trim().equals(q, ignoreCase = true)
            } ?: apps.firstOrNull { ri ->
                ri.loadLabel(pm).toString().trim().lowercase().startsWith(q)
            } ?: apps.firstOrNull { ri ->
                val label = ri.loadLabel(pm).toString().lowercase()
                val pkg = ri.activityInfo.packageName.lowercase()
                label.contains(q) || pkg.contains(q)
            } ?: throw IllegalStateException("App '$appQuery' not found on device")

            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
                ?: throw IllegalStateException("Cannot launch ${match.loadLabel(pm)}")
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launch)
            "Launched ${match.loadLabel(pm)}"
        }
    }

    fun setAlarm(hour: Int, minute: Int, message: String = "JARVIS Reminder"): Result<String> {
        return runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Alarm requested for %02d:%02d (%s)".format(hour, minute, message)
        }
    }

    fun setTimer(seconds: Int, message: String = "JARVIS Timer"): Result<String> {
        return runCatching {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1))
                putExtra(AlarmClock.EXTRA_MESSAGE, message)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            "Timer started for ${seconds}s"
        }
    }

    fun sendSms(phone: String, body: String): Result<String> {
        return runCatching {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
            if (!granted) throw IllegalStateException("SEND_SMS permission not granted")
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(body)
            smsManager.sendMultipartTextMessage(phone.trim(), null, parts, null, null)
            "SMS sent to $phone"
        }
    }

    fun runTermuxCommand(command: String, workDir: String = "/data/data/com.termux/files/home"): Result<String> {
        return runCatching {
            val parts = command.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            require(parts.isNotEmpty()) { "Empty Termux command" }
            val executable = if (parts[0].startsWith("/")) parts[0] else "/data/data/com.termux/files/usr/bin/${parts[0]}"
            val args = if (parts.size > 1) parts.drop(1).toTypedArray() else emptyArray()

            val intent = Intent("com.termux.RUN_COMMAND").apply {
                setClassName("com.termux", "com.termux.app.RunCommandService")
                putExtra("com.termux.RUN_COMMAND_PATH", executable)
                putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
                putExtra("com.termux.RUN_COMMAND_WORKDIR", workDir)
                putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
                putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            db.addSecurityEvent("TERMUX_COMMAND", "Executed via bridge: $command", "info")
            "Dispatched to Termux: $command"
        }
    }

    fun getDeviceHealth(): DeviceHealthSnapshot {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeBytes = stat.availableBlocksLong * stat.blockSizeLong
        val freeGb = freeBytes / (1024.0 * 1024.0 * 1024.0)

        return DeviceHealthSnapshot(
            batteryPct = pct,
            isCharging = charging,
            ramAvailMb = mi.availMem / (1024 * 1024),
            ramTotalMb = mi.totalMem / (1024 * 1024),
            storageFreeGb = String.format("%.2f", freeGb).toDoubleOrNull() ?: freeGb
        )
    }

    fun executeMacroActions(
        actionsJson: String,
        onSpeak: (String) -> Unit,
        onOpenHud: () -> Unit,
        onVoiceCommand: (String) -> Unit
    ): List<String> {
        val results = mutableListOf<String>()
        val arr = runCatching { JSONArray(actionsJson) }.getOrDefault(JSONArray())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val type = obj.optString("type")
            val valStr = obj.optString("value")
            when (type) {
                "auto_attend" -> {
                    val on = valStr.equals("on", true)
                    db.saveConfig(db.getConfig().copy(autoAttendCalls = on))
                    results.add("Auto-Attend Calls -> ${if (on) "ON" else "OFF"}")
                }
                "whatsapp_autopilot" -> {
                    val on = valStr.equals("on", true)
                    db.saveConfig(db.getConfig().copy(whatsAppAutoPilot = on))
                    results.add("WhatsApp Auto-Pilot -> ${if (on) "ON" else "OFF"}")
                }
                "flashlight" -> {
                    val on = valStr.equals("on", true)
                    val res = setFlashlight(on)
                    results.add(res.getOrElse { it.message ?: "Flashlight error" })
                }
                "brightness" -> {
                    val pct = valStr.toIntOrNull() ?: 60
                    val res = setScreenBrightnessPercent(pct)
                    results.add(res.getOrElse { it.message ?: "Brightness note" })
                }
                "wifi_panel" -> results.add(openWifiSettingsPanel())
                "bluetooth_settings" -> results.add(openBluetoothSettings())
                "open_app" -> results.add(openAppByQuery(valStr).getOrElse { it.message ?: "App not found" })
                "open_hud" -> {
                    onOpenHud()
                    results.add("Iron Man HUD Activated")
                }
                "speak" -> {
                    onSpeak(valStr)
                    results.add("Spoken: $valStr")
                }
                "assistant_command" -> {
                    onVoiceCommand(valStr)
                    results.add("Routed: $valStr")
                }
            }
        }
        return results
    }
}
