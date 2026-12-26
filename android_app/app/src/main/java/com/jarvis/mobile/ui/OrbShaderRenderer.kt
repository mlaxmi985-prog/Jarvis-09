package com.jarvis.mobile.ui

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

enum class OrbVisualState(val shaderValue: Float) {
    IDLE(0f),
    LISTENING(1f),
    SPEAKING(2f),
    THINKING(3f)
}

/**
 * OpenGL ES 3.0 Renderer compiling vertex + fragment shaders from assets/shaders/orb_shader.glsl
 * to render the glowing cyan/blue neural Arc-Reactor Orb at 60 FPS.
 */
class OrbShaderRenderer(private val context: Context) : GLSurfaceView.Renderer {

    private val quadVertices = floatArrayOf(
        -1f, -1f,
         1f, -1f,
        -1f,  1f,
         1f,  1f
    )
    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(quadVertices.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(quadVertices)
        .apply { position(0) }

    private var programId: Int = 0
    private var uTimeLoc = -1
    private var uResolutionLoc = -1
    private var uAudioAmpLoc = -1
    private var uStateLoc = -1
    private var uMoodColorLoc = -1
    private var uDayFactorLoc = -1
    private var uThreatAlertLoc = -1
    private var uLowPowerLoc = -1

    private var widthPx = 1f
    private var heightPx = 1f
    private val startNs = System.nanoTime()

    @Volatile
    var targetAudioAmp: Float = 0f

    @Volatile
    var visualState: OrbVisualState = OrbVisualState.IDLE

    @Volatile
    var targetMoodRgb: FloatArray = floatArrayOf(0f, 0.90f, 1f)

    @Volatile
    var dayWeatherFactor: Float = 0.45f

    @Volatile
    var threatAlert: Boolean = false

    @Volatile
    var lowPowerMode: Boolean = false

    private var smoothedAmp: Float = 0f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.015f, 0.024f, 0.048f, 1.0f)
        val (vertSrc, fragSrc) = loadShadersFromAsset()
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        programId = GLES30.glCreateProgram().also { prog ->
            GLES30.glAttachShader(prog, vs)
            GLES30.glAttachShader(prog, fs)
            GLES30.glLinkProgram(prog)
        }
        uTimeLoc = GLES30.glGetUniformLocation(programId, "uTime")
        uResolutionLoc = GLES30.glGetUniformLocation(programId, "uResolution")
        uAudioAmpLoc = GLES30.glGetUniformLocation(programId, "uAudioAmp")
        uStateLoc = GLES30.glGetUniformLocation(programId, "uState")
        uMoodColorLoc = GLES30.glGetUniformLocation(programId, "uMoodColor")
        uDayFactorLoc = GLES30.glGetUniformLocation(programId, "uDayFactor")
        uThreatAlertLoc = GLES30.glGetUniformLocation(programId, "uThreatAlert")
        uLowPowerLoc = GLES30.glGetUniformLocation(programId, "uLowPower")
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        widthPx = width.coerceAtLeast(1).toFloat()
        heightPx = height.coerceAtLeast(1).toFloat()
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        if (programId == 0) return

        val activeTarget = when (visualState) {
            OrbVisualState.SPEAKING -> maxOf(targetAudioAmp, 0.45f)
            OrbVisualState.LISTENING -> maxOf(targetAudioAmp, 0.15f)
            else -> targetAudioAmp
        }
        smoothedAmp += (activeTarget - smoothedAmp) * 0.22f

        val elapsedSec = (System.nanoTime() - startNs) / 1_000_000_000.0f
        GLES30.glUseProgram(programId)
        GLES30.glUniform1f(uTimeLoc, elapsedSec)
        GLES30.glUniform2f(uResolutionLoc, widthPx, heightPx)
        GLES30.glUniform1f(uAudioAmpLoc, smoothedAmp)
        GLES30.glUniform1f(uStateLoc, visualState.shaderValue)
        if (uMoodColorLoc >= 0) {
            val rgb = targetMoodRgb
            GLES30.glUniform3f(uMoodColorLoc, rgb[0], rgb[1], rgb[2])
        }
        if (uDayFactorLoc >= 0) {
            GLES30.glUniform1f(uDayFactorLoc, dayWeatherFactor)
        }
        if (uThreatAlertLoc >= 0) {
            GLES30.glUniform1f(uThreatAlertLoc, if (threatAlert) 1.0f else 0.0f)
        }
        if (uLowPowerLoc >= 0) {
            GLES30.glUniform1f(uLowPowerLoc, if (lowPowerMode) 1.0f else 0.0f)
        }

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, vertexBuffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, src)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile error: ${GLES30.glGetShaderInfoLog(shader)}")
        }
        return shader
    }

    private fun loadShadersFromAsset(): Pair<String, String> {
        val raw = runCatching {
            context.assets.open("shaders/orb_shader.glsl").bufferedReader().use { it.readText() }
        }.getOrDefault("")

        val vertMarker = "// === VERTEX ==="
        val fragMarker = "// === FRAGMENT ==="
        if (raw.contains(vertMarker) && raw.contains(fragMarker)) {
            val vert = raw.substringAfter(vertMarker).substringBefore(fragMarker).trim()
            val frag = raw.substringAfter(fragMarker).trim()
            return vert to frag
        }
        return FALLBACK_VERT to FALLBACK_FRAG
    }

    companion object {
        private const val TAG = "OrbShaderRenderer"
        private const val FALLBACK_VERT = """#version 300 es
layout(location = 0) in vec2 aPosition;
out vec2 vUv;
void main() { vUv = aPosition; gl_Position = vec4(aPosition, 0.0, 1.0); }"""
        private const val FALLBACK_FRAG = """#version 300 es
precision highp float;
in vec2 vUv; out vec4 fragColor; uniform float uAudioAmp;
void main() {
  float d = abs(length(vUv) - (0.35 + uAudioAmp * 0.1));
  float g = clamp(0.02 / (d + 0.002), 0.0, 1.0);
  fragColor = vec4(0.0, g * 0.9, g, 1.0);
}"""
    }
}
