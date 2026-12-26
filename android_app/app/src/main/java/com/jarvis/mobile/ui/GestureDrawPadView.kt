package com.jarvis.mobile.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Lightweight Quick Gesture-Draw Pad recognizing drawn strokes 'W', 'T', 'C'
 * for 1-stroke launching of WhatsApp, Torch, or Camera.
 */
class GestureDrawPadView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onGestureRecognized: ((letter: Char) -> Unit)? = null

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        style = Paint.Style.STROKE
        strokeWidth = 9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4D7AA8")
        textSize = 30f
        textAlign = Paint.Align.CENTER
    }

    private val path = Path()
    private val points = mutableListOf<Pair<Float, Float>>()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.parseColor("#08111E"))
        if (points.isEmpty()) {
            canvas.drawText("Draw W (WhatsApp) · T (Torch) · C (Camera)", width / 2f, height / 2f, guidePaint)
        } else {
            canvas.drawPath(path, strokePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                points.clear()
                path.reset()
                path.moveTo(event.x, event.y)
                points.add(event.x to event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                path.lineTo(event.x, event.y)
                points.add(event.x to event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val detected = classifyStroke(points)
                if (detected != null) {
                    onGestureRecognized?.invoke(detected)
                }
                postDelayed({
                    points.clear()
                    path.reset()
                    invalidate()
                }, 420L)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        fun classifyStroke(pts: List<Pair<Float, Float>>): Char? {
            if (pts.size < 6) return null
            val minX = pts.minOf { it.first }
            val maxX = pts.maxOf { it.first }
            val minY = pts.minOf { it.second }
            val maxY = pts.maxOf { it.second }
            val w = (maxX - minX).coerceAtLeast(1f)
            val h = (maxY - minY).coerceAtLeast(1f)
            if (w < 35f && h < 35f) return null

            // Count vertical direction reversals (y valleys/peaks)
            var dirChanges = 0
            var prevDy = 0f
            for (i in 1 until pts.size) {
                val dy = pts[i].second - pts[i - 1].second
                if (abs(dy) < 4f) continue
                if (prevDy != 0f && (dy * prevDy < 0f)) {
                    dirChanges++
                }
                prevDy = dy
            }

            val start = pts.first()
            val end = pts.last()
            val horizontalSweep = abs(end.first - start.first)

            return when {
                dirChanges >= 2 -> 'W'
                (horizontalSweep > w * 0.45f && end.second > start.second + h * 0.45f) ||
                    pts.count { abs(it.second - minY) < h * 0.2f } >= pts.size / 3 && (maxY - start.second > h * 0.6f) -> 'T'
                start.first > minX + w * 0.35f && end.first > minX + w * 0.35f && abs(end.second - start.second) > h * 0.4f -> 'C'
                else -> null
            }
        }
    }
}
