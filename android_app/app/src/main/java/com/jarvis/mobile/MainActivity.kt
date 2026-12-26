package com.jarvis.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.jarvis.mobile.automation.FloatingOrbService
import com.jarvis.mobile.automation.JarvisAccessibilityService
import com.jarvis.mobile.automation.JarvisDeviceAdminReceiver
import com.jarvis.mobile.automation.JarvisNotificationService
import com.jarvis.mobile.bridge.JarvisWebBridge
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.vision.CameraVisionActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var backToCompanionBtn: Button
    private lateinit var runtime: JarvisRuntime

    private var pendingBackupPassphrase: String = ""
    private var locationListener: LocationListener? = null

    private val corePermsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        runtime.emitUi("state_refresh", "{}")
    }

    private val docPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        runtime.scope.launch {
            val res = runtime.docBrain.ingestDocumentUri(uri)
            val msg = res.fold(
                onSuccess = { "Document indexed: ${it.title} (${it.chunkCount} chunks)" },
                onFailure = { "Document error: ${it.message}" }
            )
            runtime.emitUi("toast", JSONObject().put("message", msg).toString())
            runtime.emitUi("state_refresh", "{}")
        }
    }

    private val ggufPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val name = resolveUriDisplayName(uri) ?: "custom_model.gguf"
        runtime.scope.launch {
            runtime.emitUi("brain_progress", JSONObject().put("status", "Loading $name...").toString())
            val res = runtime.localLlm.loadCustomModelUri(uri.toString(), name)
            val msg = res.fold(
                onSuccess = { "Loaded custom GGUF: $it" },
                onFailure = { "Custom GGUF load error: ${it.message}" }
            )
            runtime.emitUi("toast", JSONObject().put("message", msg).toString())
            runtime.emitUi("state_refresh", "{}")
        }
    }

    private val voiceSamplePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val dest = File(filesDir, "my_voice_sample.wav")
        runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            runtime.db.saveVoiceSamplePath(dest.absolutePath)
            val enrollRes = runtime.biometrics.enrollFromWavFile(dest.absolutePath)
            val msg = enrollRes.fold(
                onSuccess = { "Sample saved & enrolled: $it" },
                onFailure = { "Sample saved (${dest.name}). Biometrics note: ${it.message}" }
            )
            runtime.emitUi("toast", JSONObject().put("message", msg).toString())
            runtime.emitUi("state_refresh", "{}")
        }.onFailure { err ->
            runtime.emitUi("toast", JSONObject().put("message", "Sample import failed: ${err.message}").put("error", true).toString())
        }
    }

    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val res = runtime.exportEncryptedBackup(pendingBackupPassphrase)
        res.onSuccess { encrypted ->
            runCatching {
                contentResolver.openOutputStream(uri)?.use { it.write(encrypted.toByteArray()) }
                runtime.emitUi("toast", JSONObject().put("message", "Encrypted AES-256 backup exported cleanly.").toString())
            }.onFailure { err ->
                runtime.emitUi("toast", JSONObject().put("message", "Write failed: ${err.message}").put("error", true).toString())
            }
        }.onFailure { err ->
            runtime.emitUi("toast", JSONObject().put("message", "Encrypt failed: ${err.message}").put("error", true).toString())
        }
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            val content = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
            val count = runtime.importEncryptedBackup(content, pendingBackupPassphrase).getOrThrow()
            runtime.emitUi("toast", JSONObject().put("message", "Restored $count encrypted vault records.").toString())
            runtime.emitUi("state_refresh", "{}")
        }.onFailure { err ->
            runtime.emitUi("toast", JSONObject().put("message", "Restore failed (check passphrase): ${err.message}").put("error", true).toString())
        }
    }

    private val cameraVisionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val ocr = result.data?.getStringExtra(CameraVisionActivity.EXTRA_VISION_OCR).orEmpty()
            val labels = result.data?.getStringExtra(CameraVisionActivity.EXTRA_VISION_LABELS).orEmpty()
            runtime.emitUi("vision_captured", JSONObject().put("ocr", ocr).put("labels", labels).toString())
        }
    }

    private val genericSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        runtime.emitUi("state_refresh", "{}")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#08080A")
        setContentView(R.layout.activity_main)

        runtime = JarvisRuntime.getInstance(applicationContext)
        webView = findViewById(R.id.jarvisWebView)
        backToCompanionBtn = findViewById(R.id.backToCompanionBtn)

        backToCompanionBtn.setOnClickListener { openOfflineUi() }

        webView.setBackgroundColor(Color.parseColor("#08080A"))
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
        }

        webView.addJavascriptInterface(JarvisWebBridge(this, runtime), "JarvisBridge")

        runtime.uiEventListener = { event, jsonPayload ->
            runOnUiThread {
                val js = "window.onJarvisNativeEvent && window.onJarvisNativeEvent(${JSONObject.quote(event)}, ${JSONObject.quote(jsonPayload)});"
                webView.evaluateJavascript(js, null)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return !(url.startsWith("file:///android_asset/") || url.startsWith("http://") || url.startsWith("https://"))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                backToCompanionBtn.visibility =
                    if (url != null && url.startsWith("file:///android_asset/")) View.GONE else View.VISIBLE
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    Toast.makeText(
                        this@MainActivity,
                        "Could not reach Streamlit server — returning to Offline Companion.",
                        Toast.LENGTH_LONG
                    ).show()
                    openOfflineUi()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    val audio = request.resources.filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }.toTypedArray()
                    if (audio.isNotEmpty()) request.grant(audio) else request.deny()
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else if (webView.url != null && !webView.url!!.startsWith("file:///android_asset/")) {
                    openOfflineUi()
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl(OFFLINE_URL)
        startHudLocationTelemetryIfPermitted()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_START_VOICE, false) == true) {
            ensureMicThenToggleListen()
        }
    }

    fun openExternalStreamlit(url: String) {
        val trimmed = url.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            runOnUiThread {
                backToCompanionBtn.visibility = View.VISIBLE
                webView.loadUrl(trimmed)
            }
        }
    }

    fun openOfflineUi() {
        runOnUiThread {
            backToCompanionBtn.visibility = View.GONE
            webView.loadUrl(OFFLINE_URL)
        }
    }

    fun ensureMicThenToggleListen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            corePermsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        if (runtime.offlineVoice.isListening) runtime.stopVoiceListening()
        else runtime.startVoiceListening()
    }

    fun startMyVoiceSampleRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            corePermsLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        val dest = File(filesDir, "my_voice_sample.wav")
        runtime.offlineVoice.startSampleRecording(
            outputFile = dest,
            onProgress = { sec, level ->
                runtime.emitUi("sample_record_progress", JSONObject().put("seconds", sec).put("level", level).toString())
            },
            onFinished = { res ->
                res.onSuccess { f ->
                    runtime.db.saveVoiceSamplePath(f.absolutePath)
                    val enroll = runtime.biometrics.enrollFromWavFile(f.absolutePath)
                    val msg = enroll.fold(
                        onSuccess = { "Voice sample recorded & voiceprint enrolled ($it)" },
                        onFailure = { "Voice sample saved (${f.name}); note: ${it.message}" }
                    )
                    runtime.emitUi("toast", JSONObject().put("message", msg).toString())
                    runtime.emitUi("state_refresh", "{}")
                }.onFailure { err ->
                    runtime.emitUi("toast", JSONObject().put("message", "Record failed: ${err.message}").put("error", true).toString())
                }
            }
        )
    }

    fun launchDocumentPicker() = docPickerLauncher.launch(arrayOf("application/pdf", "text/*", "image/*", "*/*"))
    fun launchCustomGgufPicker() = ggufPickerLauncher.launch(arrayOf("*/*"))
    fun launchVoiceSamplePicker() = voiceSamplePickerLauncher.launch(arrayOf("audio/*"))

    fun launchEncryptedBackupExport(passphrase: String) {
        if (passphrase.length < 6) {
            runtime.emitUi("toast", JSONObject().put("message", "Use a passphrase of at least 6 characters").put("error", true).toString())
            return
        }
        pendingBackupPassphrase = passphrase
        exportBackupLauncher.launch("jarvis_vault_${System.currentTimeMillis()}.jarvisbak")
    }

    fun launchEncryptedBackupImport(passphrase: String) {
        if (passphrase.length < 6) {
            runtime.emitUi("toast", JSONObject().put("message", "Enter backup passphrase (min 6 chars)").put("error", true).toString())
            return
        }
        pendingBackupPassphrase = passphrase
        importBackupLauncher.launch(arrayOf("*/*"))
    }

    fun launchCameraVision() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            corePermsLauncher.launch(arrayOf(Manifest.permission.CAMERA))
            return
        }
        cameraVisionLauncher.launch(Intent(this, CameraVisionActivity::class.java))
    }

    fun setFloatingOrbService(enable: Boolean): String {
        if (enable && !Settings.canDrawOverlays(this)) {
            handlePermissionAction("overlay")
            return "Please grant Display Over Other Apps permission, then toggle Orb ON."
        }
        val svcIntent = Intent(this, FloatingOrbService::class.java)
        return if (enable) {
            ContextCompat.startForegroundService(this, svcIntent)
            "Floating Jarvis Orb launched"
        } else {
            stopService(svcIntent)
            "Floating Jarvis Orb stopped"
        }
    }

    fun collectPermissionStatesJson(): JSONObject {
        fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminComp = ComponentName(this, JarvisDeviceAdminReceiver::class.java)

        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val notifOk = enabledListeners.contains(ComponentName(this, JarvisNotificationService::class.java).flattenToString())

        val enabledAcc = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val accOk = enabledAcc.contains(ComponentName(this, JarvisAccessibilityService::class.java).flattenToString())

        return JSONObject().apply {
            put("mic", granted(Manifest.permission.RECORD_AUDIO))
            put("camera", granted(Manifest.permission.CAMERA))
            put("location", granted(Manifest.permission.ACCESS_FINE_LOCATION))
            put("phone", granted(Manifest.permission.READ_PHONE_STATE) && granted(Manifest.permission.ANSWER_PHONE_CALLS))
            put("contacts", granted(Manifest.permission.READ_CONTACTS))
            put("sms", granted(Manifest.permission.SEND_SMS) && granted(Manifest.permission.RECEIVE_SMS))
            put("notificationsPost", if (Build.VERSION.SDK_INT >= 33) granted(Manifest.permission.POST_NOTIFICATIONS) else true)
            put("overlay", Settings.canDrawOverlays(this@MainActivity))
            put("accessibility", accOk)
            put("notificationListener", notifOk)
            put("deviceAdmin", dpm.isAdminActive(adminComp))
            put("writeSettings", Settings.System.canWrite(this@MainActivity))
        }
    }

    fun handlePermissionAction(kind: String) {
        when (kind) {
            "core_all" -> {
                val list = mutableListOf(
                    Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.CAMERA,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.READ_CONTACTS,
                    Manifest.permission.READ_PHONE_STATE,
                    Manifest.permission.ANSWER_PHONE_CALLS,
                    Manifest.permission.SEND_SMS,
                    Manifest.permission.RECEIVE_SMS,
                    Manifest.permission.READ_SMS
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    list.add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    list.add(Manifest.permission.BLUETOOTH_CONNECT)
                }
                corePermsLauncher.launch(list.toTypedArray())
            }
            "overlay" -> {
                genericSettingsLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                )
            }
            "accessibility" -> {
                genericSettingsLauncher.launch(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
            "notification_listener" -> {
                genericSettingsLauncher.launch(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            "device_admin" -> {
                val adminComp = ComponentName(this, JarvisDeviceAdminReceiver::class.java)
                val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                    putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComp)
                    putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Enables JARVIS failed-unlock intruder event logging.")
                }
                genericSettingsLauncher.launch(i)
            }
            "call_screening" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rm = getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                        genericSettingsLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
                        return
                    }
                }
                genericSettingsLauncher.launch(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
            "write_settings" -> {
                genericSettingsLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                )
            }
            "hud_wakelock_on" -> runOnUiThread { window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            "hud_wakelock_off" -> runOnUiThread { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startHudLocationTelemetryIfPermitted() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                runtime.latestSpeedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
                runtime.emitUi("hud_speed", JSONObject().put("speedKmh", runtime.latestSpeedKmh.toDouble()).toString())
            }
        }
        locationListener = listener
        runCatching {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 1f, listener)
        }
    }

    private fun resolveUriDisplayName(uri: Uri): String? {
        return runCatching {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
            }
        }.getOrNull()
    }

    override fun onDestroy() {
        super.onDestroy()
        runtime.uiEventListener = null
        locationListener?.let { l ->
            runCatching { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(l) }
        }
    }

    companion object {
        private const val OFFLINE_URL = "file:///android_asset/index.html"
        const val EXTRA_START_VOICE = "extra_start_voice"
    }
}
