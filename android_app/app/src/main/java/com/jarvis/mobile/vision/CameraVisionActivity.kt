package com.jarvis.mobile.vision

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.jarvis.mobile.R
import com.jarvis.mobile.core.JarvisRuntime

/**
 * Live Camera Vision Activity using CameraX + on-device Google ML Kit OCR & Image Labeling.
 */
class CameraVisionActivity : AppCompatActivity() {

    private lateinit var previewView: PreviewView
    private lateinit var resultText: TextView
    private lateinit var captureBtn: Button
    private lateinit var askBtn: Button
    private var imageCapture: ImageCapture? = null

    private var capturedOcr: String = ""
    private var capturedLabels: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera_vision)

        previewView = findViewById(R.id.cameraPreviewView)
        resultText = findViewById(R.id.visionResultText)
        captureBtn = findViewById(R.id.btnVisionCapture)
        askBtn = findViewById(R.id.btnVisionAskBrain)

        findViewById<Button>(R.id.btnVisionClose).setOnClickListener { finish() }

        askBtn.setOnClickListener {
            val runtime = JarvisRuntime.getInstance(applicationContext)
            runtime.latestVisionOcr = capturedOcr
            runtime.latestVisionLabels = capturedLabels
            val data = Intent().apply {
                putExtra(EXTRA_VISION_OCR, capturedOcr)
                putExtra(EXTRA_VISION_LABELS, capturedLabels)
            }
            setResult(RESULT_OK, data)
            finish()
        }

        captureBtn.setOnClickListener { captureAndAnalyze() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            Toast.makeText(this, "Grant Camera permission from Permissions tab first", Toast.LENGTH_LONG).show()
            resultText.text = "Camera permission not granted yet."
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.surfaceProvider = previewView.surfaceProvider
            }
            val cap = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .build()
            imageCapture = cap

            runCatching {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, cap)
            }.onFailure { err ->
                resultText.text = "Camera init failed: ${err.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun captureAndAnalyze() {
        val cap = imageCapture ?: return
        resultText.text = "Analyzing frame with ML Kit OCR & Object AI..."
        cap.takePicture(
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    try {
                        val bmp = image.toBitmap()
                        val inputImg = InputImage.fromBitmap(bmp, image.imageInfo.rotationDegrees)
                        val textClient = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        val labelClient = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)

                        textClient.process(inputImg).addOnSuccessListener { visionText ->
                            capturedOcr = visionText.text.orEmpty().trim()
                            labelClient.process(inputImg).addOnSuccessListener { labels ->
                                capturedLabels = labels.take(6)
                                    .joinToString(", ") { "${it.text} (${(it.confidence * 100).toInt()}%)" }
                                val runtime = JarvisRuntime.getInstance(applicationContext)
                                runtime.latestVisionOcr = capturedOcr
                                runtime.latestVisionLabels = capturedLabels

                                resultText.text = buildString {
                                    appendLine("Labels: ${capturedLabels.ifBlank { "none" }}")
                                    append("OCR: ${capturedOcr.ifBlank { "(no printed text detected)" }.take(320)}")
                                }
                                askBtn.visibility = View.VISIBLE
                            }
                        }.addOnFailureListener { err ->
                            resultText.text = "Vision analysis error: ${err.message}"
                        }
                    } finally {
                        image.close()
                    }
                }

                override fun onError(exception: ImageCaptureException) {
                    resultText.text = "Capture failed: ${exception.message}"
                }
            }
        )
    }

    companion object {
        const val EXTRA_VISION_OCR = "extra_vision_ocr"
        const val EXTRA_VISION_LABELS = "extra_vision_labels"
    }
}
