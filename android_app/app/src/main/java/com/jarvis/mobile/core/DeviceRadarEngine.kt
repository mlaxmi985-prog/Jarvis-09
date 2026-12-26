package com.jarvis.mobile.core

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Hardware Sensor Radar (Battery Temp °C, Voltage, Charging current, Compass Azimuth),
 * Dopamine & Focus Shield (UsageStatsManager), and Local Smart-Home LAN Bridge.
 */
class DeviceRadarEngine(private val context: Context) {

    @Volatile
    var latestAzimuthDeg: Int = 0
        private set

    private var registered = false
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    private val compassListener = object : SensorEventListener {
        private val rotMatrix = FloatArray(9)
        private val orientation = FloatArray(3)
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                SensorManager.getRotationMatrixFromVector(rotMatrix, event.values)
                SensorManager.getOrientation(rotMatrix, orientation)
                val deg = Math.toDegrees(orientation[0].toDouble()).roundToInt()
                latestAzimuthDeg = ((deg + 360) % 360)
            }
        }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    fun startSensors() {
        if (registered) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        registered = sm.registerListener(compassListener, rot, SensorManager.SENSOR_DELAY_UI)
    }

    fun stopSensors() {
        if (!registered) return
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sm.unregisterListener(compassListener)
        registered = false
    }

    fun getHardwareRadarJson(): JSONObject {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 300) ?: 300
        val voltageMv = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 3800) ?: 3800
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else 0

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val currentUa = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0

        val dirTxt = when (latestAzimuthDeg) {
            in 338..360, in 0..22 -> "N"
            in 23..67 -> "NE"
            in 68..112 -> "E"
            in 113..157 -> "SE"
            in 158..202 -> "S"
            in 203..247 -> "SW"
            in 248..292 -> "W"
            else -> "NW"
        }

        return JSONObject().apply {
            put("batteryPct", pct)
            put("batteryTempC", tempTenths / 10.0)
            put("batteryVoltageMv", voltageMv)
            put("currentMa", currentUa / 1000)
            put("compassDeg", latestAzimuthDeg)
            put("compassCardinal", dirTxt)
        }
    }

    fun getScreenTimeFocusJson(): JSONObject {
        val hasPerm = hasUsageStatsPermission()
        if (!hasPerm) {
            return JSONObject().put("granted", false).put("topApps", JSONArray())
        }
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return JSONObject().put("granted", false).put("topApps", JSONArray())
        val end = System.currentTimeMillis()
        val start = end - 24L * 3600L * 1000L
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end)
            ?.filter { it.totalTimeInForeground > 60_000L }
            ?.sortedByDescending { it.totalTimeInForeground }
            ?.take(8)
            .orEmpty()

        val arr = JSONArray()
        for (u in stats) {
            arr.put(JSONObject().apply {
                put("pkg", u.packageName)
                put("minutes", u.totalTimeInForeground / 60_000L)
            })
        }
        return JSONObject().put("granted", true).put("topApps", arr)
    }

    fun hasUsageStatsPermission(): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun openUsageAccessSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    suspend fun sendSmartHomeCommand(bridgeUrl: String, payloadJson: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = bridgeUrl.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            return@withContext Result.failure(IllegalArgumentException("Smart Home URL http:// से शुरू होना चाहिए।"))
        }
        runCatching {
            val req = Request.Builder()
                .url(clean)
                .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                "Smart Home कमांड सफल (${resp.code})"
            }
        }
    }
}
