package com.jarvis.mobile.ui

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet

/**
 * Custom 60 FPS OpenGL ES 3.0 SurfaceView displaying the holographic JARVIS Arc-Reactor Orb.
 */
class JarvisOrbGLView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    private val orbRenderer: OrbShaderRenderer

    init {
        setEGLContextClientVersion(3)
        orbRenderer = OrbShaderRenderer(context.applicationContext)
        setRenderer(orbRenderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun setAudioAmplitude(meter0To100: Int) {
        orbRenderer.targetAudioAmp = (meter0To100 / 100f).coerceIn(0f, 1f)
    }

    fun setVisualState(state: OrbVisualState) {
        orbRenderer.visualState = state
    }

    fun setMoodColorHex(hex: String) {
        runCatching {
            val c = android.graphics.Color.parseColor(hex)
            orbRenderer.targetMoodRgb = floatArrayOf(
                android.graphics.Color.red(c) / 255f,
                android.graphics.Color.green(c) / 255f,
                android.graphics.Color.blue(c) / 255f
            )
        }
    }

    fun setDayWeatherFactor(factor: Float) {
        orbRenderer.dayWeatherFactor = factor.coerceIn(0f, 1f)
    }

    fun setThreatAlert(enabled: Boolean) {
        orbRenderer.threatAlert = enabled
    }

    fun setLowPowerMode(enabled: Boolean) {
        if (orbRenderer.lowPowerMode != enabled) {
            orbRenderer.lowPowerMode = enabled
            renderMode = if (enabled) RENDERMODE_WHEN_DIRTY else RENDERMODE_CONTINUOUSLY
        }
        if (enabled) requestRender()
    }
}
