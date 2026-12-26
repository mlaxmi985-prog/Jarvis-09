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
import android.graphics.drawable.Drawable
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.materialswitch.MaterialSwitch
import com.jarvis.mobile.agents.OsMode
import com.jarvis.mobile.automation.JarvisAccessibilityEngine
import com.jarvis.mobile.automation.JarvisDeviceAdminReceiver
import com.jarvis.mobile.automation.JarvisNotificationService
import com.jarvis.mobile.automation.JarvisOSDaemon
import com.jarvis.mobile.bridge.JarvisWebBridge
import com.jarvis.mobile.core.JarvisRuntime
import com.jarvis.mobile.nativecore.JarvisNativeEngine
import com.jarvis.mobile.ui.GestureDrawPadView
import com.jarvis.mobile.ui.HudFeedbackEngine
import com.jarvis.mobile.ui.JarvisOrbGLView
import com.jarvis.mobile.ui.OrbVisualState
import com.jarvis.mobile.vision.CameraVisionActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class LauncherAppEntry(
    val label: String,
    val packageName: String,
    val icon: Drawable
)

class MainActivity : AppCompatActivity() {

    private lateinit var runtime: JarvisRuntime

    // Native Material3 HUD & Launcher views
    private lateinit var panelHudCore: View
    private lateinit var panelAppDrawer: View
    private lateinit var panelWebSuite: View
    private lateinit var panelPermissionsSetup: View
    private lateinit var panelDeskHud: View
    private lateinit var panelGesturePad: View

    private lateinit var navHudBtn: MaterialButton
    private lateinit var navAppsBtn: MaterialButton
    private lateinit var navSuiteBtn: MaterialButton
    private lateinit var navSetupBtn: MaterialButton

    private lateinit var tvHudClock: TextView
    private lateinit var tvHudDate: TextView
    private lateinit var tvHudSysTelemetry: TextView
    private lateinit var tvTileBattery: TextView
    private lateinit var tvTileRam: TextView
    private lateinit var tvTileCpuNet: TextView
    private lateinit var tvTileDateOs: TextView
    private lateinit var tvHudMoodPill: TextView
    private lateinit var btnQuickOsModeCycle: MaterialButton
    private lateinit var btnGesturePadOpen: MaterialButton
    private lateinit var btnDeskHudToggle: MaterialButton
    private lateinit var btnTopDaemonOrb: MaterialButton
    private lateinit var tvDeskClock: TextView
    private lateinit var tvDeskDate: TextView
    private lateinit var tvDeskBattery: TextView
    private lateinit var tvDeskMood: TextView
    private lateinit var gestureDrawPadView: GestureDrawPadView
    private lateinit var cardFirstLaunchPerms: MaterialCardView
    private lateinit var jarvisGlOrbView: JarvisOrbGLView
    private lateinit var cardSafeModeBanner: View
    private lateinit var btnExitSafeMode: Button
    private lateinit var tvHudSafetyPill: TextView
    private lateinit var tvHudThermalPill: TextView
    private lateinit var tvOrbStateLabel: TextView
    private lateinit var switchContinuousMode: MaterialSwitch
    private lateinit var progressAudioWave: ProgressBar
    private lateinit var tvLiveTranscript: TextView
    private lateinit var tvHudReply: TextView
    private lateinit var etHudCommand: EditText
    private lateinit var tvPermSummaryDetail: TextView

    // Searchable App Drawer
    private lateinit var etAppSearch: EditText
    private lateinit var btnDrawerVoiceLaunch: MaterialButton
    private lateinit var gridAppsDrawer: GridView
    private var allInstalledApps: List<LauncherAppEntry> = emptyList()
    private var filteredApps: List<LauncherAppEntry> = emptyList()
    private lateinit var appDrawerAdapter: AppGridAdapter

    // Embedded AI OS WebView Suite
    private lateinit var webView: WebView
    private lateinit var backToCompanionBtn: Button

    private var pendingBackupPassphrase: String = ""
    private var locationListener: LocationListener? = null
    private var firstLaunchDismissed = false
    private val telemetryHandler = Handler(Looper.getMainLooper())

    private val telemetryTick = object : Runnable {
        override fun run() {
            updateNativeTelemetryHeader()
            telemetryHandler.postDelayed(this, 3000L)
        }
    }

    private val corePermsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        refreshPermissionUiState()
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
            runtime.emitUi("toast", JSONObject().put("message", "Sample failed: ${err.message}").put("error", true).toString())
        }
    }

    private var pendingGalleryClipSceneNum: Int = 1

    private val galleryClipPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val scene = pendingGalleryClipSceneNum.coerceAtLeast(1)
        runtime.pendingGalleryClips[scene] = uri
        val display = resolveUriDisplayName(uri) ?: uri.lastPathSegment ?: "clip.mp4"
        runtime.emitUi("toast", JSONObject().put("message", "Scene #$scene clip attached: $display").toString())
        runtime.emitUi("state_refresh", "{}")
    }

    private val vpnConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnFirewallService()
        } else {
            runtime.emitUi("toast", JSONObject().put("message", "DNS Firewall VPN permission cancelled").put("error", true).toString())
            runtime.emitUi("state_refresh", "{}")
        }
    }

    private val apiKeyPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        runtime.scope.launch {
            runCatching {
                val content = contentResolver.openInputStream(uri)?.use { input ->
                    val baos = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (total < 256 * 1024) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        baos.write(buf, 0, n)
                        total += n
                    }
                    baos.toString(Charsets.UTF_8.name())
                }.orEmpty()
                val res = com.jarvis.mobile.data.ApiKeyFileImporter
                    .mergeIntoConfig(content, runtime.db.getConfig())
                    .getOrThrow()
                runtime.db.saveConfig(res.updatedConfig)
                syncOsModeAndDeskHud()
                runtime.emitUi(
                    "api_keys_imported",
                    JSONObject()
                        .put("summary", res.summaryMessage)
                        .put("count", res.updatedFields.size)
                        .toString()
                )
                runtime.emitUi("toast", JSONObject().put("message", res.summaryMessage).toString())
                runtime.emitUi("state_refresh", "{}")
            }.onFailure { err ->
                runtime.emitUi(
                    "toast",
                    JSONObject().put("message", "API key import error: ${err.message}").put("error", true).toString()
                )
            }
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
        refreshPermissionUiState()
        runtime.emitUi("state_refresh", "{}")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.parseColor("#080E18")
        setContentView(R.layout.activity_main)

        applySafeEdgeInsets()

        runtime = JarvisRuntime.getInstance(applicationContext)
        bindNativeHudViews()
        val safeMode = com.jarvis.mobile.stability.CrashProofManager.isSafeModeActive(this)
        cardSafeModeBanner.visibility = if (safeMode) View.VISIBLE else View.GONE
        btnExitSafeMode.setOnClickListener {
            com.jarvis.mobile.stability.CrashProofManager.exitSafeMode(this)
            recreate()
        }
        tvHudSafetyPill.setOnClickListener {
            showOsPanel(OsPanel.SUITE)
            webView.evaluateJavascript("window.showTab && window.showTab('guard');", null)
        }
        if (!safeMode) {
            telemetryHandler.postDelayed({
                if (!isDestroyed && !isFinishing) {
                    com.jarvis.mobile.stability.CrashProofManager.markHealthyRuntime(this)
                }
            }, 45_000L)
        }
        setupWebViewSuite()
        loadInstalledAppsAsync()
        attachRuntimeListener()
        refreshPermissionUiState()
        syncNativeContinuousSwitch()
        syncOsModeAndDeskHud()
        startHudLocationTelemetryIfPermitted()
        runtime.radarEngine.startSensors()
        HudFeedbackEngine.playBootChime(this)
        if (Settings.canDrawOverlays(this) && !JarvisOSDaemon.isRunning && !JarvisOSDaemon.userStoppedThisSession) {
            setOsDaemonOrb(true)
        }
        handleIncomingIntent(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (panelDeskHud.visibility == View.VISIBLE) {
                    panelDeskHud.visibility = View.GONE
                    return
                }
                if (panelGesturePad.visibility == View.VISIBLE) {
                    panelGesturePad.visibility = View.GONE
                    return
                }
                if (panelWebSuite.visibility == View.VISIBLE && webView.canGoBack()) {
                    webView.goBack()
                } else if (panelHudCore.visibility != View.VISIBLE) {
                    showOsPanel(OsPanel.HUD)
                }
            }
        })
    }

    private fun applySafeEdgeInsets() {
        val topHeader = findViewById<View>(R.id.topHudHeader)
        val bottomNav = findViewById<View>(R.id.bottomOsNavBar)
        val density = resources.displayMetrics.density
        val padBaseTop = (10 * density).toInt()
        val padBaseSide = (12 * density).toInt()
        val padBaseBottom = (8 * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(topHeader) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(padBaseSide, bars.top + padBaseTop, padBaseSide, padBaseBottom)
            insets
        }
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav) { v, insets ->
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            val padNav = (4 * density).toInt()
            v.setPadding(padNav, padNav, padNav, navBars.bottom + padNav)
            insets
        }
    }

    private enum class OsPanel { HUD, APPS, SUITE, SETUP }

    private fun bindNativeHudViews() {
        panelHudCore = findViewById(R.id.panelHudCore)
        panelAppDrawer = findViewById(R.id.panelAppDrawer)
        panelWebSuite = findViewById(R.id.panelWebSuite)
        panelPermissionsSetup = findViewById(R.id.panelPermissionsSetup)
        panelDeskHud = findViewById(R.id.panelDeskHud)
        panelGesturePad = findViewById(R.id.panelGesturePad)

        navHudBtn = findViewById(R.id.navHudBtn)
        navAppsBtn = findViewById(R.id.navAppsBtn)
        navSuiteBtn = findViewById(R.id.navSuiteBtn)
        navSetupBtn = findViewById(R.id.navSetupBtn)

        tvHudClock = findViewById(R.id.tvHudClock)
        tvHudDate = findViewById(R.id.tvHudDate)
        tvHudSysTelemetry = findViewById(R.id.tvHudSysTelemetry)
        tvTileBattery = findViewById(R.id.tvTileBattery)
        tvTileRam = findViewById(R.id.tvTileRam)
        tvTileCpuNet = findViewById(R.id.tvTileCpuNet)
        tvTileDateOs = findViewById(R.id.tvTileDateOs)
        tvHudMoodPill = findViewById(R.id.tvHudMoodPill)
        btnQuickOsModeCycle = findViewById(R.id.btnQuickOsModeCycle)
        btnGesturePadOpen = findViewById(R.id.btnGesturePadOpen)
        btnDeskHudToggle = findViewById(R.id.btnDeskHudToggle)
        btnTopDaemonOrb = findViewById(R.id.btnTopDaemonOrb)
        tvDeskClock = findViewById(R.id.tvDeskClock)
        tvDeskDate = findViewById(R.id.tvDeskDate)
        tvDeskBattery = findViewById(R.id.tvDeskBattery)
        tvDeskMood = findViewById(R.id.tvDeskMood)
        gestureDrawPadView = findViewById(R.id.gestureDrawPadView)
        cardFirstLaunchPerms = findViewById(R.id.cardFirstLaunchPerms)
        jarvisGlOrbView = findViewById(R.id.jarvisGlOrbView)
        cardSafeModeBanner = findViewById(R.id.cardSafeModeBanner)
        btnExitSafeMode = findViewById(R.id.btnExitSafeMode)
        tvHudSafetyPill = findViewById(R.id.tvHudSafetyPill)
        tvHudThermalPill = findViewById(R.id.tvHudThermalPill)
        tvOrbStateLabel = findViewById(R.id.tvOrbStateLabel)
        switchContinuousMode = findViewById(R.id.switchContinuousMode)
        progressAudioWave = findViewById(R.id.progressAudioWave)
        tvLiveTranscript = findViewById(R.id.tvLiveTranscript)
        tvHudReply = findViewById(R.id.tvHudReply)
        etHudCommand = findViewById(R.id.etHudCommand)
        tvPermSummaryDetail = findViewById(R.id.tvPermSummaryDetail)

        etAppSearch = findViewById(R.id.etAppSearch)
        btnDrawerVoiceLaunch = findViewById(R.id.btnDrawerVoiceLaunch)
        gridAppsDrawer = findViewById(R.id.gridAppsDrawer)
        appDrawerAdapter = AppGridAdapter()
        gridAppsDrawer.adapter = appDrawerAdapter
        gridAppsDrawer.setOnItemClickListener { _, _, position, _ ->
            val entry = filteredApps.getOrNull(position) ?: return@setOnItemClickListener
            val launch = packageManager.getLaunchIntentForPackage(entry.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
            }
        }
        etAppSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                filterAppDrawer(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        btnDrawerVoiceLaunch.setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            runtime.preferAppLaunchOnNextVoice = true
            ensureMicThenToggleListen()
            Toast.makeText(this, "ऐप का नाम बोलिए (जैसे YouTube, WhatsApp, Chrome)...", Toast.LENGTH_SHORT).show()
        }

        navHudBtn.setOnClickListener { showOsPanel(OsPanel.HUD) }
        navAppsBtn.setOnClickListener { showOsPanel(OsPanel.APPS) }
        navSuiteBtn.setOnClickListener { showOsPanel(OsPanel.SUITE) }
        navSetupBtn.setOnClickListener { showOsPanel(OsPanel.SETUP) }

        btnTopDaemonOrb.setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            val enable = !JarvisOSDaemon.isRunning
            Toast.makeText(this, setOsDaemonOrb(enable), Toast.LENGTH_SHORT).show()
            updateDaemonButtonLabel()
        }

        btnQuickOsModeCycle.setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            val prev = runtime.db.getConfig()
            val next = OsMode.fromId(prev.osMode).next()
            val nextExpert = when (next) {
                OsMode.CODER -> "coding"
                OsMode.GUARDIAN -> "cybersecurity"
                OsMode.OS_CORE -> prev.expertMode
            }
            runtime.db.saveConfig(prev.copy(osMode = next.id, expertMode = nextExpert))
            syncOsModeAndDeskHud()
            runtime.emitUi("state_refresh", "{}")
            runtime.speakHuman(next.summaryHi, allowContinuousResume = false)
        }

        btnDeskHudToggle.setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            panelDeskHud.visibility = View.VISIBLE
            updateNativeTelemetryHeader()
        }
        findViewById<MaterialButton>(R.id.btnCloseDeskHud).setOnClickListener {
            panelDeskHud.visibility = View.GONE
        }
        findViewById<MaterialButton>(R.id.btnDeskOrbTalk).setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            ensureMicThenToggleListen()
        }

        btnGesturePadOpen.setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            panelGesturePad.visibility = View.VISIBLE
        }
        findViewById<MaterialButton>(R.id.btnCloseGesturePad).setOnClickListener {
            panelGesturePad.visibility = View.GONE
        }
        gestureDrawPadView.onGestureRecognized = { ch ->
            HudFeedbackEngine.playActionSuccess(this)
            panelGesturePad.visibility = View.GONE
            when (ch) {
                'W' -> dispatchHudTextCommand("Open WhatsApp")
                'T' -> dispatchHudTextCommand("Torch on")
                'C' -> launchCameraVision()
            }
        }

        // First-launch banner buttons
        findViewById<MaterialButton>(R.id.btnDismissFirstLaunch).setOnClickListener {
            firstLaunchDismissed = true
            cardFirstLaunchPerms.visibility = View.GONE
        }
        findViewById<MaterialButton>(R.id.btnQuickMic).setOnClickListener { handlePermissionAction("core_all") }
        findViewById<MaterialButton>(R.id.btnQuickOverlay).setOnClickListener { handlePermissionAction("overlay") }
        findViewById<MaterialButton>(R.id.btnQuickAcc).setOnClickListener { handlePermissionAction("accessibility") }

        // Central 60 FPS OpenGL Shader Orb -> 1-tap Talk!
        jarvisGlOrbView.setOnClickListener {
            HudFeedbackEngine.playOrbTap(this)
            ensureMicThenToggleListen()
        }
        findViewById<MaterialButton>(R.id.btnHudStopVoice).setOnClickListener {
            runtime.stopVoiceListening()
            runtime.stopAllVoiceOutput()
            jarvisGlOrbView.setVisualState(OrbVisualState.IDLE)
            jarvisGlOrbView.setAudioAmplitude(0)
            tvOrbStateLabel.text = "STOPPED // TAP ORB TO SPEAK"
        }

        switchContinuousMode.setOnCheckedChangeListener { _, isChecked ->
            val cfg = runtime.db.getConfig()
            if (cfg.continuousHandsFree != isChecked) {
                runtime.db.saveConfig(cfg.copy(continuousHandsFree = isChecked))
                runtime.emitUi("state_refresh", "{}")
            }
        }

        // Quick Action Chips
        findViewById<MaterialButton>(R.id.chipCmdTorchOn).setOnClickListener { dispatchHudTextCommand("Torch on") }
        findViewById<MaterialButton>(R.id.chipCmdVolUp).setOnClickListener { dispatchHudTextCommand("Volume up") }
        findViewById<MaterialButton>(R.id.chipCmdStatus).setOnClickListener { dispatchHudTextCommand("Battery CPU RAM status") }
        findViewById<MaterialButton>(R.id.chipCmdCamera).setOnClickListener { launchCameraVision() }
        findViewById<MaterialButton>(R.id.chipCmdLock).setOnClickListener { dispatchHudTextCommand("Lock screen") }

        // Text Command Input
        findViewById<MaterialButton>(R.id.btnHudSend).setOnClickListener {
            val txt = etHudCommand.text?.toString()?.trim().orEmpty()
            if (txt.isNotEmpty()) {
                etHudCommand.setText("")
                dispatchHudTextCommand(txt)
            }
        }
        etHudCommand.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                val txt = etHudCommand.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) {
                    etHudCommand.setText("")
                    dispatchHudTextCommand(txt)
                }
                true
            } else false
        }

        // Full Setup Panel Buttons
        findViewById<MaterialButton>(R.id.btnSetupCorePerms).setOnClickListener { handlePermissionAction("core_all") }
        findViewById<MaterialButton>(R.id.btnSetupOverlayPerm).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) handlePermissionAction("overlay")
            else Toast.makeText(this, setOsDaemonOrb(true), Toast.LENGTH_SHORT).show()
        }
        findViewById<MaterialButton>(R.id.btnSetupAccessibility).setOnClickListener { handlePermissionAction("accessibility") }
        findViewById<MaterialButton>(R.id.btnSetupHomeLauncher).setOnClickListener { handlePermissionAction("home_launcher") }
        findViewById<MaterialButton>(R.id.btnSetupNotifListener).setOnClickListener { handlePermissionAction("notification_listener") }
        findViewById<MaterialButton>(R.id.btnSetupCallRole).setOnClickListener { handlePermissionAction("call_screening") }
        findViewById<MaterialButton>(R.id.btnSetupDeviceAdmin).setOnClickListener { handlePermissionAction("device_admin") }
    }

    private fun showOsPanel(panel: OsPanel) {
        panelHudCore.visibility = if (panel == OsPanel.HUD) View.VISIBLE else View.GONE
        panelAppDrawer.visibility = if (panel == OsPanel.APPS) View.VISIBLE else View.GONE
        panelWebSuite.visibility = if (panel == OsPanel.SUITE) View.VISIBLE else View.GONE
        panelPermissionsSetup.visibility = if (panel == OsPanel.SETUP) View.VISIBLE else View.GONE
    }

    private fun dispatchHudTextCommand(text: String) {
        tvLiveTranscript.text = "You: $text"
        tvHudReply.text = "Routing command..."
        jarvisGlOrbView.setVisualState(OrbVisualState.THINKING)
        runtime.scope.launch {
            runtime.handleCommandOrChat(text, speakReply = true, fromVoice = false)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebViewSuite() {
        webView = findViewById(R.id.jarvisWebView)
        backToCompanionBtn = findViewById(R.id.backToCompanionBtn)
        backToCompanionBtn.setOnClickListener { openOfflineUi() }

        webView.setBackgroundColor(Color.parseColor("#070709"))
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
                        "Could not reach Streamlit server — returning to AI OS Suite.",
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

        webView.loadUrl(OFFLINE_URL)
    }

    private fun attachRuntimeListener() {
        runtime.uiEventListener = { event, jsonPayload ->
            runOnUiThread {
                val data = runCatching { JSONObject(jsonPayload) }.getOrNull() ?: JSONObject()
                when (event) {
                    "orb_level" -> {
                        val lvl = data.optInt("level", 0)
                        jarvisGlOrbView.setAudioAmplitude(lvl)
                        progressAudioWave.progress = lvl
                    }
                    "listening_state" -> {
                        val listening = data.optBoolean("listening", false)
                        if (listening) {
                            jarvisGlOrbView.setVisualState(OrbVisualState.LISTENING)
                            val modeTxt = runtime.offlineVoice.activeSttMode
                            tvOrbStateLabel.text = "LISTENING [$modeTxt] // TAP TO PAUSE"
                        } else {
                            jarvisGlOrbView.setVisualState(OrbVisualState.IDLE)
                            jarvisGlOrbView.setAudioAmplitude(0)
                            progressAudioWave.progress = 0
                            tvOrbStateLabel.text = "TAP ORB TO TALK // READY"
                        }
                    }
                    "speaking_state" -> {
                        val speaking = data.optBoolean("speaking", false)
                        if (speaking) {
                            jarvisGlOrbView.setVisualState(OrbVisualState.SPEAKING)
                            tvOrbStateLabel.text = "SPEAKING HUMAN-STYLE..."
                        } else if (!runtime.offlineVoice.isListening) {
                            jarvisGlOrbView.setVisualState(OrbVisualState.IDLE)
                            tvOrbStateLabel.text = "TAP ORB TO TALK // READY"
                        }
                    }
                    "stt_engine" -> {
                        val eng = data.optString("engine", "STT")
                        tvOrbStateLabel.text = "MIC ACTIVE // $eng"
                    }
                    "stt_partial" -> {
                        tvLiveTranscript.text = "Listening: ${data.optString("text", "")}"
                    }
                    "stt_final" -> {
                        tvLiveTranscript.text = "Heard: ${data.optString("text", "")}"
                        jarvisGlOrbView.setVisualState(OrbVisualState.THINKING)
                    }
                    "brain_progress" -> {
                        tvHudReply.text = data.optString("status", "Thinking...")
                    }
                    "chat_reply" -> {
                        val eng = data.optString("engine", "Brain")
                        val txt = data.optString("text", "")
                        tvHudReply.text = "[$eng]\n$txt"
                    }
                    "emotion_updated" -> {
                        val label = data.optString("labelHi")
                            .ifBlank { data.optString("moodLabelHi", "शांत / मित्रवत") }
                        val hex = data.optString("orbHex")
                            .ifBlank { data.optString("colorHex", "#00E5FF") }
                        currentMoodLabelHi = label
                        currentMoodOrbHex = hex
                        findViewById<TextView>(R.id.tvHudMoodPill)?.apply {
                            text = "MOOD: $label"
                            runCatching { setTextColor(Color.parseColor(hex)) }
                        }
                        findViewById<TextView>(R.id.tvDeskMood)?.apply {
                            text = "JARVIS OMEGA // $label"
                            runCatching { setTextColor(Color.parseColor(hex)) }
                        }
                        jarvisGlOrbView.setMoodColorHex(hex)
                    }
                    "protocol_changed" -> {
                        syncOsModeAndDeskHud()
                        com.jarvis.mobile.ui.HudFeedbackEngine.playActionSuccess(this@MainActivity)
                    }
                    "video_rendered" -> {
                        val title = data.optString("title", "JARVIS 3D Clip")
                        val outPath = data.optString("savedGalleryUri")
                            .ifBlank { data.optString("mp4Path") }
                        com.jarvis.mobile.ui.HudFeedbackEngine.playActionSuccess(this@MainActivity)
                        tvHudReply.text = "[3D Studio]\n🎬 $title\nSaved: $outPath"
                    }
                    "vision_captured" -> {
                        val ocr = data.optString("ocr", "")
                        val labels = data.optString("labels", "")
                        showOsPanel(OsPanel.HUD)
                        tvHudReply.text = "[CameraVision]\nLabels: $labels\nOCR: ${ocr.take(400)}"
                    }
                    "threat_alert" -> {
                        val active = data.optBoolean("active", false)
                        jarvisGlOrbView.setThreatAlert(active)
                        if (active) {
                            com.jarvis.mobile.ui.HudFeedbackEngine.playActionSuccess(this@MainActivity)
                        }
                    }
                    "ota_result" -> {
                        val msg = data.optString("summaryHi", "")
                        if (msg.isNotBlank()) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                    "toast" -> {
                        val msg = data.optString("message", "")
                        if (msg.isNotBlank()) Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    }
                }
                val js = "window.onJarvisNativeEvent && window.onJarvisNativeEvent(${JSONObject.quote(event)}, ${JSONObject.quote(jsonPayload)});"
                webView.evaluateJavascript(js, null)
            }
        }
    }

    @Volatile
    private var currentMoodLabelHi: String = com.jarvis.mobile.emotion.JarvisMood.CALM_FRIENDLY.labelHi

    @Volatile
    private var currentMoodOrbHex: String = com.jarvis.mobile.emotion.JarvisMood.CALM_FRIENDLY.orbHex

    fun syncNativeContinuousSwitch() {
        val continuous = runtime.db.getConfig().continuousHandsFree
        if (switchContinuousMode.isChecked != continuous) {
            switchContinuousMode.isChecked = continuous
        }
    }

    fun syncOsModeAndDeskHud() {
        runOnUiThread {
            val cfg = runtime.db.getConfig()
            val mode = OsMode.fromId(cfg.osMode)
            findViewById<com.google.android.material.button.MaterialButton>(R.id.btnQuickOsModeCycle)?.text =
                "MODE: ${mode.label}"
            findViewById<TextView>(R.id.tvHudMoodPill)?.apply {
                text = "MOOD: $currentMoodLabelHi"
                runCatching { setTextColor(Color.parseColor(currentMoodOrbHex)) }
            }
            jarvisGlOrbView.setMoodColorHex(currentMoodOrbHex)
            if (cfg.deskHudMode && panelDeskHud.visibility != View.VISIBLE) {
                panelDeskHud.visibility = View.VISIBLE
            }
            updateNativeTelemetryHeader()
        }
    }

    private fun updateDaemonButtonLabel() {
        btnTopDaemonOrb.text = if (JarvisOSDaemon.isRunning) "Orb: ON" else "Orb: OFF"
    }

    private fun updateNativeTelemetryHeader() {
        val now = Date()
        val timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        val shortDate = SimpleDateFormat("EEE, dd MMM", Locale.getDefault()).format(now).uppercase(Locale.getDefault())
        tvHudClock.text = timeText
        tvHudDate.text = shortDate
        val h = runtime.deviceController.getDeviceHealth()
        val nat = JarvisNativeEngine.readTelemetry()
        val netLabel = runtime.cloudAi.getNetworkStatusLabel()
        val ramAvail = if (nat.ramAvailMb > 0) nat.ramAvailMb else h.ramAvailMb
        val ramTotal = if (nat.ramTotalMb > 0) nat.ramTotalMb else h.ramTotalMb
        val ramUsed = (ramTotal - ramAvail).coerceAtLeast(0L)
        val cfg = runtime.db.getConfig()
        val mode = OsMode.fromId(cfg.osMode)
        val radar = runCatching { runtime.radarEngine.getHardwareRadarJson() }.getOrNull()
        val tempC = radar?.optDouble("batteryTempC", 32.0) ?: 32.0

        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val dayFactor = when (hour) {
            in 6..17 -> 0.85f
            in 18..21 -> 0.45f
            else -> 0.20f
        }
        jarvisGlOrbView.setDayWeatherFactor(dayFactor)
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnQuickOsModeCycle)?.text =
            "MODE: ${mode.label}"
        findViewById<TextView>(R.id.tvHudMoodPill)?.apply {
            text = "MOOD: $currentMoodLabelHi"
            runCatching { setTextColor(Color.parseColor(currentMoodOrbHex)) }
        }

        tvHudSysTelemetry.text = "BAT ${h.batteryPct}%${if (h.isCharging) "+" else ""} | CPU ${nat.cpuPct}% | RAM ${ramAvail}MB | $netLabel"
        tvTileBattery.text = "${h.batteryPct}%${if (h.isCharging) " ⚡" else ""}"
        tvTileRam.text = if (ramTotal > 0) "${ramUsed}/${ramTotal}M" else "${ramAvail}MB"
        tvTileCpuNet.text = "${nat.cpuPct}% · $netLabel"
        tvTileDateOs.text = SimpleDateFormat("dd MMM yy", Locale.getDefault()).format(now).uppercase(Locale.getDefault())

        findViewById<TextView>(R.id.tvDeskClock)?.text = timeText
        findViewById<TextView>(R.id.tvDeskDate)?.text =
            SimpleDateFormat("EEEE, dd MMM", Locale.getDefault()).format(now).uppercase(Locale.getDefault())
        findViewById<TextView>(R.id.tvDeskBattery)?.text =
            "⚡ ${if (h.isCharging) "CHARGING" else "BATTERY"} ${h.batteryPct}% · ${String.format(Locale.US, "%.1f", tempC)}°C"
        findViewById<TextView>(R.id.tvDeskMood)?.apply {
            text = "JARVIS OMEGA // ${mode.label} · $currentMoodLabelHi"
            runCatching { setTextColor(Color.parseColor(currentMoodOrbHex)) }
        }
        val pGuard = com.jarvis.mobile.stability.ThermalBatteryGuard.evaluatePowerProfile(
            h.batteryPct,
            h.isCharging,
            tempC,
            cfg.thermalLowPowerAuto
        )
        jarvisGlOrbView.setLowPowerMode(pGuard.lowPowerMode)
        if (::tvHudThermalPill.isInitialized) {
            tvHudThermalPill.text = if (pGuard.lowPowerMode) {
                "⚡ ECO ${String.format(Locale.US, "%.0f", tempC)}°C"
            } else {
                "⚡ 60FPS ${String.format(Locale.US, "%.0f", tempC)}°C"
            }
        }
        if (::tvHudSafetyPill.isInitialized) {
            runtime.scope.launch {
                val safety = runtime.computeSafetyReportSnapshot()
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        tvHudSafetyPill.text = "🛡 SAFETY: ${safety.score}%"
                        jarvisGlOrbView.setThreatAlert(safety.crimsonAlert)
                        val pillColor = when {
                            safety.crimsonAlert -> "#FF3D00"
                            safety.score >= 85 -> "#00E676"
                            else -> "#FFB300"
                        }
                        runCatching { tvHudSafetyPill.setTextColor(Color.parseColor(pillColor)) }
                    }
                }
            }
        }
        updateDaemonButtonLabel()
    }

    private fun refreshPermissionUiState() {
        val p = collectPermissionStatesJson()
        val mic = p.optBoolean("mic")
        val overlay = p.optBoolean("overlay")
        val acc = p.optBoolean("accessibility")
        val callSms = p.optBoolean("phone") && p.optBoolean("callPhone") && p.optBoolean("sms")
        val allEssential = mic && overlay && acc && callSms

        cardFirstLaunchPerms.visibility = if (!allEssential && !firstLaunchDismissed) View.VISIBLE else View.GONE

        tvPermSummaryDetail.text = buildString {
            appendLine("${if (mic) "✓" else "○"} Microphone & Notifications")
            appendLine("${if (overlay) "✓" else "○"} Display Over Apps (Floating Orb)")
            appendLine("${if (acc) "✓" else "○"} Accessibility Engine (Home/Back/Lock/Auto-Click)")
            appendLine("${if (callSms) "✓" else "○"} Direct Call, Contacts & SMS")
            appendLine("${if (p.optBoolean("notificationListener")) "✓" else "○"} Notification Auto-Pilot & Phishing Guard")
            append("${if (p.optBoolean("deviceAdmin")) "✓" else "○"} Security Intruder Guard")
        }
    }

    private fun loadInstalledAppsAsync() {
        runtime.scope.launch {
            val pm = packageManager
            val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = pm.queryIntentActivities(intent, 0)
            val entries = resolved.mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                val icon = runCatching { ri.loadIcon(pm) }.getOrNull() ?: return@mapNotNull null
                LauncherAppEntry(label, pkg, icon)
            }.sortedBy { it.label.lowercase() }

            withContext(Dispatchers.Main) {
                allInstalledApps = entries
                filterAppDrawer(etAppSearch.text?.toString().orEmpty())
            }
        }
    }

    private fun filterAppDrawer(query: String) {
        val q = query.trim().lowercase()
        filteredApps = if (q.isEmpty()) allInstalledApps
        else allInstalledApps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
        appDrawerAdapter.notifyDataSetChanged()
    }

    private inner class AppGridAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredApps.size
        override fun getItem(position: Int): Any = filteredApps[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView ?: LayoutInflater.from(this@MainActivity).inflate(R.layout.item_app_drawer, parent, false)
            val item = filteredApps[position]
            v.findViewById<ImageView>(R.id.appIconImg).setImageDrawable(item.icon)
            v.findViewById<TextView>(R.id.appLabelTxt).text = item.label
            return v
        }
    }

    override fun onResume() {
        super.onResume()
        jarvisGlOrbView.onResume()
        telemetryHandler.post(telemetryTick)
        refreshPermissionUiState()
        if (Settings.canDrawOverlays(this) && !JarvisOSDaemon.isRunning && !JarvisOSDaemon.userStoppedThisSession) {
            setOsDaemonOrb(true)
        }
        updateDaemonButtonLabel()
    }

    override fun onPause() {
        super.onPause()
        jarvisGlOrbView.onPause()
        telemetryHandler.removeCallbacks(telemetryTick)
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
                showOsPanel(OsPanel.SUITE)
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

    fun launchApiKeyFilePicker() {
        runOnUiThread {
            runCatching {
                apiKeyPickerLauncher.launch(
                    arrayOf("application/json", "text/plain", "text/*", "application/octet-stream", "*/*")
                )
            }.onFailure {
                runtime.emitUi("toast", JSONObject().put("message", "Key file picker error: ${it.message}").put("error", true).toString())
            }
        }
    }

    fun launchGalleryClipPicker(sceneNum: Int) {
        pendingGalleryClipSceneNum = sceneNum.coerceAtLeast(1)
        runOnUiThread {
            runCatching { galleryClipPickerLauncher.launch(arrayOf("video/*")) }
                .onFailure {
                    runtime.emitUi("toast", JSONObject().put("message", "Gallery picker error: ${it.message}").put("error", true).toString())
                }
        }
    }

    fun toggleVpnFirewall(enable: Boolean) {
        val prev = runtime.db.getConfig()
        runtime.db.saveConfig(prev.copy(dnsFirewallEnabled = enable))
        if (!enable) {
            val stopIntent = Intent(this, com.jarvis.mobile.ironshield.JarvisVpnFirewall::class.java).apply {
                action = com.jarvis.mobile.ironshield.JarvisVpnFirewall.ACTION_STOP
            }
            runCatching { startService(stopIntent) }
            runtime.emitUi("state_refresh", "{}")
            return
        }
        runOnUiThread {
            val prep = runCatching { android.net.VpnService.prepare(this) }.getOrNull()
            if (prep != null) {
                vpnConsentLauncher.launch(prep)
            } else {
                startVpnFirewallService()
            }
        }
    }

    private fun startVpnFirewallService() {
        val startIntent = Intent(this, com.jarvis.mobile.ironshield.JarvisVpnFirewall::class.java).apply {
            action = com.jarvis.mobile.ironshield.JarvisVpnFirewall.ACTION_START
        }
        runCatching { androidx.core.content.ContextCompat.startForegroundService(this, startIntent) }
        runtime.emitUi("toast", JSONObject().put("message", "Iron-Shield DNS Firewall Active").toString())
        runtime.emitUi("state_refresh", "{}")
    }

    fun openExternalUrl(url: String) {
        val clean = url.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        runOnUiThread {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(clean)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
        }
    }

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

    fun setOsDaemonOrb(enable: Boolean): String {
        if (enable && !Settings.canDrawOverlays(this)) {
            handlePermissionAction("overlay")
            return "Please grant Display Over Other Apps permission, then tap Orb Daemon again."
        }
        val svcIntent = Intent(this, JarvisOSDaemon::class.java)
        return if (enable) {
            JarvisOSDaemon.userStoppedThisSession = false
            ContextCompat.startForegroundService(this, svcIntent)
            btnTopDaemonOrb.text = "Orb: ON"
            "JARVIS OS Daemon Floating Orb launched"
        } else {
            JarvisOSDaemon.userStoppedThisSession = true
            stopService(svcIntent)
            btnTopDaemonOrb.text = "Orb: OFF"
            "JARVIS OS Daemon stopped"
        }
    }

    fun collectPermissionStatesJson(): JSONObject {
        fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        val adminComp = ComponentName(this, JarvisDeviceAdminReceiver::class.java)

        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val notifOk = enabledListeners.contains(ComponentName(this, JarvisNotificationService::class.java).flattenToString())

        val enabledAcc = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val accOk = enabledAcc.contains(ComponentName(this, JarvisAccessibilityEngine::class.java).flattenToString())

        return JSONObject().apply {
            put("mic", granted(Manifest.permission.RECORD_AUDIO))
            put("camera", granted(Manifest.permission.CAMERA))
            put("location", granted(Manifest.permission.ACCESS_FINE_LOCATION))
            put("callPhone", granted(Manifest.permission.CALL_PHONE))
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
                    Manifest.permission.CALL_PHONE,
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
            "home_launcher" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val rm = getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                        genericSettingsLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                        return
                    }
                }
                genericSettingsLauncher.launch(Intent(Settings.ACTION_HOME_SETTINGS))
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

    fun shareOrPlayVideoPath(pathOrUri: String) {
        val raw = pathOrUri.trim()
        if (raw.isEmpty()) {
            Toast.makeText(this, "पहले 3D वीडियो रेंडर करें।", Toast.LENGTH_SHORT).show()
            return
        }
        val uri: Uri? = if (raw.startsWith("content://")) {
            Uri.parse(raw)
        } else {
            val file = File(raw)
            if (!file.exists()) {
                Toast.makeText(this, "वीडियो फ़ाइल उपलब्ध नहीं है: ${file.name}", Toast.LENGTH_SHORT).show()
                return
            }
            runCatching {
                androidx.core.content.FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
            }.getOrNull()
        }
        if (uri == null) {
            Toast.makeText(this, "वीडियो URI तैयार नहीं हो सका।", Toast.LENGTH_SHORT).show()
            return
        }
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(viewIntent, "Play or Share JARVIS 3D Video").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(shareIntent))
        }
        runCatching { startActivity(chooser) }.onFailure {
            runCatching { startActivity(Intent.createChooser(shareIntent, "Share JARVIS 3D Video")) }
                .onFailure { err ->
                    Toast.makeText(this, "वीडियो खोलने में समस्या: ${err.message}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runtime.uiEventListener = null
        runCatching { runtime.radarEngine.stopSensors() }
        runCatching { runtime.owaspLab.stop() }
        locationListener?.let { l ->
            runCatching { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(l) }
        }
    }

    companion object {
        private const val OFFLINE_URL = "file:///android_asset/index.html"
        const val EXTRA_START_VOICE = "extra_start_voice"
    }
}
