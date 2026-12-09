package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.sin

class MiniMapView(context: Context) : View(context) {

    @Volatile private var playerX = 0f
    @Volatile private var playerZ = 2.6f
    @Volatile private var playerYaw = 0f

    @Volatile private var peerConnected = false
    @Volatile private var peerX = 0f
    @Volatile private var peerZ = 2f

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB80B0E18.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x88D8AB5C.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val roomFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val roomStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCCFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
        textSize = 18f
        isFakeBoldText = true
    }
    private val playerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFD166.toInt() }
    private val conePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55FFD166.toInt() }
    private val peerDot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00F5FF.toInt() }
    private val conePath = Path()
    private val rect = RectF()

    // World bounds mapped onto radar: X in [-24..38], Z in [-18..24]
    private val minX = -24f
    private val maxX = 38f
    private val minZ = -24f
    private val maxZ = 24f

    fun updatePositions(px: Float, pz: Float, yaw: Float, hasPeer: Boolean, rx: Float, rz: Float) {
        playerX = px
        playerZ = pz
        playerYaw = yaw
        peerConnected = hasPeer
        peerX = rx
        peerZ = rz
        postInvalidateOnAnimation()
    }

    private fun mapX(wx: Float, pad: Float, w: Float): Float {
        val t = ((wx.coerceIn(minX, maxX) - minX) / (maxX - minX))
        return pad + t * (w - pad * 2f)
    }

    private fun mapY(wz: Float, pad: Float, h: Float): Float {
        val t = ((wz.coerceIn(minZ, maxZ) - minZ) / (maxZ - minZ))
        return pad + t * (h - pad * 2f)
    }

    private fun drawRoomRect(
        c: Canvas, x1: Float, z1: Float, x2: Float, z2: Float,
        fillCol: Int, strokeCol: Int, label: String, pad: Float, w: Float, h: Float
    ) {
        val l = mapX(x1, pad, w)
        val t = mapY(z1, pad, h)
        val r = mapX(x2, pad, w)
        val b = mapY(z2, pad, h)
        rect.set(l, t, r, b)
        roomFill.color = fillCol
        roomStroke.color = strokeCol
        c.drawRoundRect(rect, 4f, 4f, roomFill)
        c.drawRoundRect(rect, 4f, 4f, roomStroke)
        lblPaint.textSize = (w * 0.068f).coerceIn(11f, 18f)
        c.drawText(label, (l + r) * 0.5f, (t + b) * 0.5f + lblPaint.textSize * 0.34f, lblPaint)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 4f || h <= 4f) return

        rect.set(2f, 2f, w - 2f, h - 2f)
        canvas.drawRoundRect(rect, 18f, 18f, bgPaint)
        canvas.drawRoundRect(rect, 18f, 18f, borderPaint)

        val pad = w * 0.075f
        // Draw all 7 connected/portal wings accurately
        drawRoomRect(canvas, -6f, -6f, 6f, 6f, 0x552E3245, 0xAAD8AB5C.toInt(), "L", pad, w, h)
        drawRoomRect(canvas, -5.5f, -16.5f, 5.5f, -6f, 0x553A265A, 0xAA9D6BFF.toInt(), "TV", pad, w, h)
        drawRoomRect(canvas, -22f, -3.7f, -6f, 3.7f, 0x554A3B22, 0xAAD8AB5C.toInt(), "PIC", pad, w, h)
        drawRoomRect(canvas, 6f, -5.5f, 18f, 5.5f, 0x55163B4D, 0xAA00E5FF.toInt(), "DJ", pad, w, h)
        drawRoomRect(canvas, -3.7f, 6f, 3.7f, 21f, 0x551D4231, 0xAA7FD6A4.toInt(), "DOC", pad, w, h)
        drawRoomRect(canvas, 24f, -5.5f, 36f, 5.5f, 0x55103452, 0xAA6CEEFF.toInt(), "APP", pad, w, h)
        drawRoomRect(canvas, 24f, 12f, 36f, 22f, 0x554D2B1D, 0xAAFF9E6D.toInt(), "ART", pad, w, h)
        drawRoomRect(canvas, 24f, -22f, 36f, -12f, 0x553A1E5A, 0xAA9D6BFF.toInt(), "ARC", pad, w, h)

        // Co-op Peer Dot
        if (peerConnected) {
            val rx = mapX(peerX, pad, w)
            val ry = mapY(peerZ, pad, h)
            canvas.drawCircle(rx, ry, w * 0.042f, peerDot)
        }

        // Local Player Dot + Look Direction Cone
        val px = mapX(playerX, pad, w)
        val py = mapY(playerZ, pad, h)
        val fwdX = -sin(playerYaw)
        val fwdZ = -cos(playerYaw)
        val coneLen = w * 0.14f
        val spread = 0.45f
        val leftX = -sin(playerYaw + spread)
        val leftZ = -cos(playerYaw + spread)
        val rightX = -sin(playerYaw - spread)
        val rightZ = -cos(playerYaw - spread)

        conePath.reset()
        conePath.moveTo(px, py)
        conePath.lineTo(px + leftX * coneLen, py + leftZ * coneLen)
        conePath.lineTo(px + rightX * coneLen, py + rightZ * coneLen)
        conePath.close()
        canvas.drawPath(conePath, conePaint)
        canvas.drawCircle(px, py, w * 0.042f, playerDot)
    }
}
