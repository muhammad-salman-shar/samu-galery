package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

class VirtualJoystickView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var onMoveListener: ((x: Float, y: Float) -> Unit)? = null

    private var knobX = 0f
    private var knobY = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    private val baseFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 16, 17, 26)
        style = Paint.Style.FILL
    }
    private val baseStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 216, 171, 92)
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val innerRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(55, 240, 201, 135)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val knobFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 216, 171, 92)
        style = Paint.Style.FILL
    }
    private val knobHighlight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 244, 214)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val outerR = min(cx, cy) - 6f
        val knobR = outerR * 0.36f

        canvas.drawCircle(cx, cy, outerR, baseFill)
        canvas.drawCircle(cx, cy, outerR, baseStroke)
        canvas.drawCircle(cx, cy, outerR * 0.52f, innerRing)

        val kx = cx + knobX * (outerR - knobR)
        val ky = cy + knobY * (outerR - knobR)
        canvas.drawCircle(kx, ky, knobR, knobFill)
        canvas.drawCircle(kx, ky, knobR - 2f, knobHighlight)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxDist = (min(cx, cy) - 6f) * 0.64f
        if (maxDist <= 1f) return false

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                updateKnob(event.x - cx, event.y - cy, maxDist)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx >= 0) {
                    updateKnob(event.getX(idx) - cx, event.getY(idx) - cy, maxDist)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                knobX = 0f
                knobY = 0f
                onMoveListener?.invoke(0f, 0f)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateKnob(dx: Float, dy: Float, maxDist: Float) {
        val dist = hypot(dx, dy)
        val scale = if (dist > maxDist) maxDist / dist else 1f
        knobX = (dx * scale) / maxDist
        knobY = (dy * scale) / maxDist
        // Forward is negative Y on screen
        onMoveListener?.invoke(knobX, -knobY)
        invalidate()
    }
}
