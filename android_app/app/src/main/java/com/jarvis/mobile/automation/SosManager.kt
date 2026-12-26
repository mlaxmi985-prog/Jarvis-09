package com.jarvis.mobile.automation

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.media.MediaRecorder
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.jarvis.mobile.data.JarvisDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * Secret Voice SOS Manager:
 * - Works 100% offline: grabs last-known/GPS coordinates, sends live GPS SMS to emergency VIP contacts,
 *   and starts silent background audio recording stored locally in filesDir/sos_recordings/.
 */
class SosManager(
    private val context: Context,
    private val db: JarvisDatabase
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var recorder: MediaRecorder? = null

    fun triggerSilentSos(reason: String = "Secret Voice SOS Phrase"): String {
        val cfg = db.getConfig()
        val vips = db.listVipContacts()
        val locationText = resolveBestLocationString()
        val smsBody = "URGENT SOS from ${cfg.userName}! Trigger: $reason. Live location: $locationText"

        var sentCount = 0
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                appContext.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            vips.filter { it.phone.isNotBlank() }.forEach { vip ->
                runCatching {
                    val parts = smsManager.divideMessage(smsBody)
                    smsManager.sendMultipartTextMessage(vip.phone, null, parts, null, null)
                    sentCount++
                }
            }
        }

        val recFile = startBackgroundAudioRecording(cfg.sosRecordingSeconds.coerceIn(10, 120))
        val detail = "SOS triggered ($reason). SMS sent to $sentCount VIP(s). Location: $locationText. Audio: ${recFile?.name ?: "mic permission missing"}"
        db.addSecurityEvent("SECRET_SOS_TRIGGERED", detail, "critical")
        return detail
    }

    @SuppressLint("MissingPermission")
    private fun resolveBestLocationString(): String {
        val fine = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return "Location permission not granted"

        val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return "Location service unavailable"
        val providers = lm.getProviders(true)
        var best: Location? = null
        for (p in providers) {
            val loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull() ?: continue
            if (best == null || loc.accuracy < best.accuracy) best = loc
        }
        return if (best != null) {
            "https://maps.google.com/?q=${best.latitude},${best.longitude} (acc ${best.accuracy.toInt()}m)"
        } else {
            "GPS fix pending (offline)"
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBackgroundAudioRecording(durationSeconds: Int): File? {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val dir = File(appContext.filesDir, "sos_recordings").apply { mkdirs() }
        val out = File(dir, "sos_${System.currentTimeMillis()}.m4a")
        return try {
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(appContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setOutputFile(out.absolutePath)
            mr.prepare()
            mr.start()
            recorder = mr

            scope.launch {
                delay(durationSeconds * 1000L)
                runCatching {
                    mr.stop()
                    mr.release()
                }
                if (recorder == mr) recorder = null
            }
            out
        } catch (_: Throwable) {
            null
        }
    }
}
