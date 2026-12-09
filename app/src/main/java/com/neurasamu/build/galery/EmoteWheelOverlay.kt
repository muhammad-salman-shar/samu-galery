package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class EmoteWheelOverlay(
    private val context: Context,
    private val onSelectEmote: (AvatarEmote) -> Unit,
    private val onOpenAvatarStudio: () -> Unit
) : FrameLayout(context) {

    private val wheelEmotes = listOf(
        AvatarEmote.WAVE,
        AvatarEmote.DANCE,
        AvatarEmote.CLAP,
        AvatarEmote.CHEER,
        AvatarEmote.JUMP
    )

    private inner class RadialWheelContainer(ctx: Context, private val wheelSize: Int) : FrameLayout(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xDE0E121E.toInt() }
        private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAAD8AB5C.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val innerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x6600E5FF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }
        private val spokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x33D8AB5C.toInt()
            strokeWidth = 2f
        }

        init {
            setWillNotDraw(false)
            isClickable = true
            isFocusable = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = wheelSize * 0.5f
            val cy = wheelSize * 0.5f
            val rOuter = wheelSize * 0.485f
            val rInner = wheelSize * 0.175f

            canvas.drawCircle(cx, cy, rOuter, bgPaint)
            canvas.drawCircle(cx, cy, rOuter, outerRingPaint)
            canvas.drawCircle(cx, cy, rInner, innerRingPaint)

            val step = (2.0 * PI) / wheelEmotes.size
            for (i in wheelEmotes.indices) {
                val angle = -PI * 0.5 + step * i + step * 0.5
                val x1 = cx + cos(angle).toFloat() * rInner
                val y1 = cy + sin(angle).toFloat() * rInner
                val x2 = cx + cos(angle).toFloat() * rOuter
                val y2 = cy + sin(angle).toFloat() * rOuter
                canvas.drawLine(x1, y1, x2, y2, spokePaint)
            }
        }
    }

    init {
        setBackgroundColor(0x6605070E.toInt())
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        // Clicking anywhere outside the circular wheel closes it immediately!
        setOnClickListener { close() }

        val minSide = min(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val wheelSize = min(dp(268), (minSide * 0.78f).toInt()).coerceAtLeast(dp(220))
        val wheel = RadialWheelContainer(context, wheelSize)

        val btnSize = (wheelSize * 0.25f).toInt()
        val ringRadius = wheelSize * 0.33f
        val cx = wheelSize * 0.5f
        val cy = wheelSize * 0.5f
        val step = (2.0 * PI) / wheelEmotes.size

        for (i in wheelEmotes.indices) {
            val em = wheelEmotes[i]
            val angle = -PI * 0.5 + step * i
            val bx = cx + cos(angle).toFloat() * ringRadius - btnSize * 0.5f
            val by = cy + sin(angle).toFloat() * ringRadius - btnSize * 0.5f

            val btn = TextView(context).apply {
                text = "${em.icon}\n${em.label}"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = makeCircleBg(0xCC1A2033.toInt(), 0xAA00E5FF.toInt())
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    close()
                    onSelectEmote(em)
                }
            }
            val lp = LayoutParams(btnSize, btnSize, Gravity.TOP or Gravity.START).apply {
                leftMargin = bx.toInt()
                topMargin = by.toInt()
            }
            wheel.addView(btn, lp)
        }

        // Center Circle Button: Open Avatar Studio
        val centerSize = (wheelSize * 0.28f).toInt()
        val centerBtn = TextView(context).apply {
            text = "🎨\nAvatar"
            setTextColor(Color.parseColor("#181208"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = makeCircleBg(0xFFD8AB5C.toInt(), 0xFFFFE7A8.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener {
                close()
                onOpenAvatarStudio()
            }
        }
        wheel.addView(centerBtn, LayoutParams(centerSize, centerSize, Gravity.CENTER))

        addView(wheel, LayoutParams(wheelSize, wheelSize, Gravity.CENTER))
    }

    fun open() {
        visibility = View.VISIBLE
    }

    fun close() {
        visibility = View.GONE
    }

    private fun makeCircleBg(fill: Int, stroke: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    }
}
