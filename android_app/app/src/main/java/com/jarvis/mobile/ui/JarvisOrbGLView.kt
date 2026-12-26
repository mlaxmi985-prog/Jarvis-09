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
}
