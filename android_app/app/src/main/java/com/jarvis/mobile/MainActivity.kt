package com.jarvis.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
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
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var backToCompanionBtn: Button

    companion object {
        private const val OFFLINE_URL = "file:///android_asset/index.html"
    }

    inner class JarvisAndroidBridge {
        @JavascriptInterface
        fun openStreamlitUrl(url: String) {
            val trimmed = url.trim()
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                runOnUiThread {
                    backToCompanionBtn.visibility = View.VISIBLE
                    webView.loadUrl(trimmed)
                }
            }
        }

        @JavascriptInterface
        fun openOfflineCompanion() {
            runOnUiThread {
                backToCompanionBtn.visibility = View.GONE
                webView.loadUrl(OFFLINE_URL)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#08080A")
        setContentView(R.layout.activity_main)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }

        webView = findViewById(R.id.jarvisWebView)
        backToCompanionBtn = findViewById(R.id.backToCompanionBtn)

        backToCompanionBtn.setOnClickListener {
            backToCompanionBtn.visibility = View.GONE
            webView.loadUrl(OFFLINE_URL)
        }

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

        webView.addJavascriptInterface(JarvisAndroidBridge(), "JarvisBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith("file:///android_asset/") || url.startsWith("http://") || url.startsWith("https://")) {
                    return false
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url != null && url.startsWith("file:///android_asset/")) {
                    backToCompanionBtn.visibility = View.GONE
                } else {
                    backToCompanionBtn.visibility = View.VISIBLE
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (request?.isForMainFrame == true) {
                    Toast.makeText(
                        this@MainActivity,
                        "Could not reach Streamlit server — returning to Offline Companion.",
                        Toast.LENGTH_LONG
                    ).show()
                    backToCompanionBtn.visibility = View.GONE
                    webView.loadUrl(OFFLINE_URL)
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                runOnUiThread {
                    val audioOnly = request.resources.filter {
                        it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
                    }.toTypedArray()
                    if (audioOnly.isNotEmpty()) request.grant(audioOnly) else request.deny()
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else if (webView.url != null && !webView.url!!.startsWith("file:///android_asset/")) {
                    backToCompanionBtn.visibility = View.GONE
                    webView.loadUrl(OFFLINE_URL)
                } else {
                    finish()
                }
            }
        })

        webView.loadUrl(OFFLINE_URL)
    }
}
