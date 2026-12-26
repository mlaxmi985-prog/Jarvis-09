package com.jarvis.mobile.automation

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarvis.mobile.JarvisApplication
import com.jarvis.mobile.MainActivity
import com.jarvis.mobile.core.JarvisRuntime
import kotlin.math.abs
import kotlin.math.sin

/**
 * START_STICKY OS Daemon keeping JARVIS reachable over every app with a draggable
 * holographic Cyan/Blue Floating Voice Orb and live status overlay pill.
 */
class JarvisOSDaemon : Service() {

    private var windowManager: WindowManager? = null
    private var orbView: HolographicOrbOverlayView? = null
    private var statusBadgeView: TextView? = null
    private var subtitleOverlayView: TextView? = null
    private var badgeParams: WindowManager.LayoutParams? = null

    private val handler = Handler(Looper.getMainLooper())
    private var pulsePhase = 0f

    private val hideBadgeRunnable = Runnable {
        statusBadgeView?.visibility = View.GONE
    }

    private val pulseRunnable = object : Runnable {
        override fun run() {
            val runtime = JarvisRuntime.getInstance(applicationContext)
            if (runtime.offlineVoice.isListening || runtime.offlineVoice.isSpeaking || runtime.cloudVoice.isSpeaking) {
                pulsePhase += 0.35f
                orbView?.invalidate()
                handler.postDelayed(this, 110L)
            } else {
                orbView?.invalidate()
                handler.postDelayed(this, 600L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        userStoppedThisSession = false
        startForegroundSafe()
        if (Settings.canDrawOverlays(this)) {
            attachFloatingOrb()
            JarvisRuntime.getInstance(applicationContext).overlayStatusCallback = { msg ->
                handler.post { showFloatingStatusPill(msg) }
            }
            handler.post(pulseRunnable)
        } else {
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ORB) {
            userStoppedThisSession = true
            stopSelf()
            return START_NOT_STICKY
        }
        userStoppedThisSession = false
        isRunning = true
        return START_STICKY
    }

    private fun startForegroundSafe() {
        val stopIntent = Intent(this, JarvisOSDaemon::class.java).apply { action = ACTION_STOP_ORB }
        val stopPi = PendingIntent.getService(
            this, 10, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val openPi = PendingIntent.getActivity(
            this, 11, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif: Notification = NotificationCompat.Builder(this, JarvisApplication.CHANNEL_ORB)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("JARVIS OS Daemon Running")
            .setContentText("Tap Floating Voice Orb over any app to speak commands")
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop Daemon", stopPi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val fgsType = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIF_ID, notif, fgsType)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachFloatingOrb() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val density = resources.displayMetrics.density
        val sizePx = (64 * density).toInt()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 260
        }

        val bParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = params.x + sizePx + 12
            y = params.y + 12
        }
        badgeParams = bParams

        val badge = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#E606111D"))
            setTextColor(Color.parseColor("#00F0FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(18, 10, 18, 10)
            maxWidth = (210 * density).toInt()
            visibility = View.GONE
        }
        statusBadgeView = badge
        runCatching { windowManager?.addView(badge, bParams) }

        val view = HolographicOrbOverlayView(this) { pulsePhase }
        view.setOnTouchListener(object : View.OnTouchListener {
            private var startX = 0
            private var startY = 0
            private var touchX = 0f
            private var touchY = 0f
            private var moved = false
            private var downAt = 0L

            override fun onTouch(v: View?, event: MotionEvent): Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = params.x
                        startY = params.y
                        touchX = event.rawX
                        touchY = event.rawY
                        moved = false
                        downAt = System.currentTimeMillis()
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - touchX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        if (abs(dx) > 10 || abs(dy) > 10) moved = true
                        params.x = startX + dx
                        params.y = startY + dy
                        bParams.x = params.x + sizePx + 10
                        bParams.y = params.y + 10
                        windowManager?.updateViewLayout(view, params)
                        statusBadgeView?.let { sb -> runCatching { windowManager?.updateViewLayout(sb, bParams) } }
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        val heldMs = System.currentTimeMillis() - downAt
                        if (!moved && heldMs > 900L) {
                            val homeIntent = Intent(this@JarvisOSDaemon, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                            startActivity(homeIntent)
                        } else if (!moved) {
                            onOrbTapped()
                        }
                        return true
                    }
                }
                return false
            }
        })

        val subParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (76 * density).toInt()
        }
        val subBanner = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#DD040914"))
            setTextColor(Color.parseColor("#FFF0A5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(24, 14, 24, 14)
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        subtitleOverlayView = subBanner
        runCatching { windowManager?.addView(subBanner, subParams) }

        orbView = view
        windowManager?.addView(view, params)
    }

    private fun showFloatingStatusPill(msg: String) {
        val sb = statusBadgeView ?: return
        sb.text = msg.take(75)
        sb.visibility = View.VISIBLE
        handler.removeCallbacks(hideBadgeRunnable)
        handler.postDelayed(hideBadgeRunnable, 4200L)

        val cfg = JarvisRuntime.getInstance(applicationContext).db.getConfig()
        val sub = subtitleOverlayView
        if (sub != null && cfg.liveSubtitleOverlay && msg.isNotBlank()) {
            sub.text = msg.take(180)
            sub.visibility = View.VISIBLE
            handler.postDelayed({ sub.visibility = View.GONE }, 5000L)
        } else if (sub != null && !cfg.liveSubtitleOverlay) {
            sub.visibility = View.GONE
        }
    }

    private fun onOrbTapped() {
        val runtime = JarvisRuntime.getInstance(applicationContext)
        if (runtime.offlineVoice.isListening) {
            runtime.stopVoiceListening()
            showFloatingStatusPill("Mic paused")
        } else {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                showFloatingStatusPill("सुन रहा हूँ...")
                runtime.startVoiceListening()
            } else {
                val wake = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(MainActivity.EXTRA_START_VOICE, true)
                }
                startActivity(wake)
            }
        }
        orbView?.invalidate()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        JarvisRuntime.getInstance(applicationContext).overlayStatusCallback = null
        orbView?.let { runCatching { windowManager?.removeView(it) } }
        statusBadgeView?.let { runCatching { windowManager?.removeView(it) } }
        subtitleOverlayView?.let { runCatching { windowManager?.removeView(it) } }
        orbView = null
        statusBadgeView = null
        subtitleOverlayView = null
    }

    private class HolographicOrbOverlayView(
        context: Context,
        private val phaseProvider: () -> Float
    ) : View(context) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = Color.parseColor("#00F0FF")
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
            textSize = 24f
            isFakeBoldText = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val runtime = JarvisRuntime.getInstance(context)
            val listening = runtime.offlineVoice.isListening
            val speaking = runtime.offlineVoice.isSpeaking || runtime.cloudVoice.isSpeaking
            val ampBoost = if (listening) (runtime.latestOrbLevel / 18f).coerceIn(0f, 5f) else 0f
            val wave = if (listening || speaking) (3f + ampBoost) * sin(phaseProvider()) else 0f
            val r = (minOf(cx, cy) - 8f) + wave

            ringPaint.color = when {
                listening -> Color.parseColor("#00F0FF")
                speaking -> Color.parseColor("#FF8C2A")
                else -> Color.parseColor("#1E7BFF")
            }

            corePaint.shader = RadialGradient(
                cx, cy, r.coerceAtLeast(10f),
                intArrayOf(
                    Color.parseColor("#99F8FF"),
                    Color.parseColor("#0095FF"),
                    Color.parseColor("#05172E"),
                    Color.parseColor("#03070D")
                ),
                floatArrayOf(0f, 0.45f, 0.8f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r.coerceAtLeast(10f), corePaint)
            canvas.drawCircle(cx, cy, r.coerceAtLeast(10f), ringPaint)
            val label = when {
                listening -> "REC"
                speaking -> "SPK"
                else -> "J"
            }
            canvas.drawText(label, cx, cy + 8f, textPaint)
        }
    }

    companion object {
        private const val NOTIF_ID = 4201
        const val ACTION_STOP_ORB = "com.jarvis.mobile.ACTION_STOP_ORB"

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var userStoppedThisSession: Boolean = false
    }
}
