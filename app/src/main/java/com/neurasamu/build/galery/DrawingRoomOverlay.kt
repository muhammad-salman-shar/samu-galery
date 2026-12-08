package com.neurasamu.build.galery

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

class DrawingRoomOverlay(
    private val context: Context,
    private val onEmitDrawEvent: (JSONObject) -> Unit,
    private val onBoardBitmapUpdated: (Bitmap) -> Unit,
    private val onClosed: () -> Unit
) : FrameLayout(context) {

    private sealed class DrawOp {
        data class Segment(
            val strokeId: Long,
            val x0: Float, val y0: Float,
            val x1: Float, val y1: Float,
            val color: Int,
            val widthRatio: Float
        ) : DrawOp()

        data class Stamp(
            val text: String,
            val nx: Float, val ny: Float,
            val color: Int,
            val sizeRatio: Float
        ) : DrawOp()
    }

    private val ops = ArrayList<DrawOp>()
    private val boardBgColor = 0xFFFCFAF4.toInt()

    private val palette = intArrayOf(
        0xFF14161F.toInt(), // Ink Black
        0xFFE63946.toInt(), // Red
        0xFF2A9D8F.toInt(), // Teal
        0xFF2563EB.toInt(), // Royal Blue
        0xFFF59E0B.toInt(), // Gold/Amber
        0xFF9333EA.toInt(), // Purple
        0xFFEC4899.toInt(), // Pink
        0xFF16A34A.toInt(), // Green
        0xFFEA580C.toInt(), // Orange
        0xFF00B4D8.toInt()  // Cyan
    )
    private val emojis = listOf("😀", "😂", "❤️", "🔥", "👍", "🎉", "⭐", "🎨", "🎵", "🎬", "👑", "💯")

    private var activeColor: Int = palette[0]
    private var isEraser: Boolean = false
    private var brushSizeIdx: Int = 1 // 0=S, 1=M, 2=L, 3=XL
    private val brushWidthRatios = floatArrayOf(0.0055f, 0.011f, 0.022f, 0.038f)
    private val brushLabels = arrayOf("S", "M", "L", "XL")
    private var pendingStampText: String? = null
    private var pendingStampSizeRatio: Float = 0.08f

    private var curStrokeId = 0L
    private var lastNx = 0f
    private var lastNy = 0f
    private var lastWallPushMs = 0L

    private val canvasView: WhiteboardView
    private val brushBtn: TextView
    private val eraserBtn: TextView
    private val sizeBtn: TextView
    private val statusHint: TextView

    private inner class WhiteboardView(ctx: Context) : View(ctx) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            renderBoardToCanvas(canvas, width.toFloat(), height.toFloat(), strokePaint, textPaint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val w = max(1, width).toFloat()
            val h = max(1, height).toFloat()
            val nx = (event.x / w).coerceIn(0f, 1f)
            val ny = (event.y / h).coerceIn(0f, 1f)

            val stamp = pendingStampText
            if (stamp != null) {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    val col = if (isEraser) palette[0] else activeColor
                    val op = DrawOp.Stamp(stamp, nx, ny, col, pendingStampSizeRatio)
                    ops.add(op)
                    onEmitDrawEvent(
                        JSONObject()
                            .put("op", "STAMP")
                            .put("txt", stamp)
                            .put("x", nx.toDouble())
                            .put("y", ny.toDouble())
                            .put("c", col)
                            .put("s", pendingStampSizeRatio.toDouble())
                    )
                    pendingStampText = null
                    statusHint.text = "Brush ready · Live synced!"
                    invalidate()
                    pushBoardTexture(force = true)
                }
                return true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    curStrokeId = System.currentTimeMillis()
                    lastNx = nx
                    lastNy = ny
                    addLocalSegment(curStrokeId, nx, ny, nx + 0.0008f, ny + 0.0008f)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    addLocalSegment(curStrokeId, lastNx, lastNy, nx, ny)
                    lastNx = nx
                    lastNy = ny
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pushBoardTexture(force = true)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    init {
        setBackgroundColor(0xF50B0D14.toInt())
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        // Top Bar: Title + Tools + Done
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xFF141724.toInt(), 0x66D8AB5C.toInt(), dp(14).toFloat())
            setPadding(dp(10), dp(6), dp(8), dp(6))
        }
        statusHint = TextView(context).apply {
            text = "Whiteboard · Live Co-op Sync"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        brushBtn = makeBtn("Brush", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                isEraser = false
                pendingStampText = null
                updateToolHighlight()
            }
        }
        eraserBtn = makeBtn("Eraser", 0xAA25293B.toInt(), Color.WHITE).apply {
            setOnClickListener {
                isEraser = true
                pendingStampText = null
                updateToolHighlight()
            }
        }
        sizeBtn = makeBtn("Size: M", 0xAA25293B.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener {
                brushSizeIdx = (brushSizeIdx + 1) % brushWidthRatios.size
                text = "Size: ${brushLabels[brushSizeIdx]}"
            }
        }
        val textToolBtn = makeBtn("Text", 0xAA25293B.toInt(), Color.WHITE).apply {
            setOnClickListener { promptAddText() }
        }
        val emojiBtn = makeBtn("😀", 0xAA25293B.toInt(), Color.WHITE).apply {
            setOnClickListener { promptPickEmoji() }
        }
        val undoBtn = makeBtn("Undo", 0xAA25293B.toInt(), Color.WHITE).apply {
            setOnClickListener {
                performUndoLocal()
                onEmitDrawEvent(JSONObject().put("op", "UNDO"))
            }
        }
        val clearBtn = makeBtn("Clear", 0xAA3E1C24.toInt(), Color.parseColor("#FFB4B4")).apply {
            setOnClickListener {
                ops.clear()
                canvasView.invalidate()
                pushBoardTexture(force = true)
                onEmitDrawEvent(JSONObject().put("op", "CLEAR"))
            }
        }
        val closeBtn = makeBtn("Done", 0xFF7FD6A4.toInt(), Color.parseColor("#0D1C14")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { close() }
        }

        topBar.addView(statusHint, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        for (b in listOf(brushBtn, eraserBtn, sizeBtn, textToolBtn, emojiBtn, undoBtn, clearBtn, closeBtn)) {
            topBar.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(31)).apply { marginStart = dp(4) })
        }
        mainCol.addView(topBar)

        // Full-Screen Whiteboard Canvas Surface
        val boardFrame = FrameLayout(context).apply {
            background = makePillBg(boardBgColor, 0x88D8AB5C.toInt(), dp(12).toFloat())
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        canvasView = WhiteboardView(context)
        boardFrame.addView(canvasView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        mainCol.addView(boardFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })

        // Bottom Color Palette Bar
        val colorScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (col in palette) {
            val dot = View(context).apply {
                background = makePillBg(col, 0xCCFFFFFF.toInt(), dp(16).toFloat())
                setOnClickListener {
                    activeColor = col
                    isEraser = false
                    pendingStampText = null
                    updateToolHighlight()
                }
            }
            colorRow.addView(dot, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(8) })
        }
        colorScroll.addView(colorRow)
        mainCol.addView(colorScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        addView(mainCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    fun open() {
        visibility = View.VISIBLE
        canvasView.invalidate()
    }

    fun close() {
        visibility = View.GONE
        pushBoardTexture(force = true)
        onClosed()
    }

    private fun addLocalSegment(strokeId: Long, x0: Float, y0: Float, x1: Float, y1: Float) {
        val col = if (isEraser) boardBgColor else activeColor
        val wRatio = brushWidthRatios[brushSizeIdx] * if (isEraser) 2.2f else 1f
        ops.add(DrawOp.Segment(strokeId, x0, y0, x1, y1, col, wRatio))
        canvasView.invalidate()

        onEmitDrawEvent(
            JSONObject()
                .put("op", "SEG")
                .put("sid", strokeId)
                .put("x0", x0.toDouble())
                .put("y0", y0.toDouble())
                .put("x1", x1.toDouble())
                .put("y1", y1.toDouble())
                .put("c", col)
                .put("w", wRatio.toDouble())
        )
        pushBoardTexture(force = false)
    }

    fun applyRemoteDrawEvent(obj: JSONObject) {
        when (obj.optString("op")) {
            "SEG" -> {
                ops.add(
                    DrawOp.Segment(
                        strokeId = obj.optLong("sid", 0L),
                        x0 = obj.optDouble("x0", 0.0).toFloat(),
                        y0 = obj.optDouble("y0", 0.0).toFloat(),
                        x1 = obj.optDouble("x1", 0.0).toFloat(),
                        y1 = obj.optDouble("y1", 0.0).toFloat(),
                        color = obj.optInt("c", palette[0]),
                        widthRatio = obj.optDouble("w", 0.011).toFloat()
                    )
                )
                canvasView.invalidate()
                pushBoardTexture(force = false)
            }
            "STAMP" -> {
                val txt = obj.optString("txt", "")
                if (txt.isNotEmpty()) {
                    ops.add(
                        DrawOp.Stamp(
                            text = txt,
                            nx = obj.optDouble("x", 0.5).toFloat(),
                            ny = obj.optDouble("y", 0.5).toFloat(),
                            color = obj.optInt("c", palette[0]),
                            sizeRatio = obj.optDouble("s", 0.08).toFloat()
                        )
                    )
                    canvasView.invalidate()
                    pushBoardTexture(force = true)
                }
            }
            "UNDO" -> performUndoLocal()
            "CLEAR" -> {
                ops.clear()
                canvasView.invalidate()
                pushBoardTexture(force = true)
            }
        }
    }

    private fun performUndoLocal() {
        if (ops.isEmpty()) return
        val last = ops.last()
        if (last is DrawOp.Segment) {
            val sid = last.strokeId
            ops.removeAll { it is DrawOp.Segment && it.strokeId == sid }
        } else {
            ops.removeAt(ops.lastIndex)
        }
        canvasView.invalidate()
        pushBoardTexture(force = true)
    }

    fun exportWallBitmap(w: Int = 1024, h: Int = 576): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        renderBoardToCanvas(c, w.toFloat(), h.toFloat(), sp, tp)
        return bmp
    }

    private fun pushBoardTexture(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastWallPushMs < 350L) return
        lastWallPushMs = now
        onBoardBitmapUpdated(exportWallBitmap())
    }

    private fun renderBoardToCanvas(canvas: Canvas, w: Float, h: Float, strokePaint: Paint, textPaint: Paint) {
        canvas.drawColor(boardBgColor)
        val baseDim = min(w, h)
        if (ops.isEmpty()) {
            textPaint.color = 0x331A1D28
            textPaint.textSize = baseDim * 0.07f
            canvas.drawText("Tap & Draw — Live 3D Whiteboard", w * 0.5f, h * 0.52f, textPaint)
            return
        }
        for (op in ops) {
            when (op) {
                is DrawOp.Segment -> {
                    strokePaint.color = op.color
                    strokePaint.strokeWidth = max(2f, baseDim * op.widthRatio)
                    canvas.drawLine(op.x0 * w, op.y0 * h, op.x1 * w, op.y1 * h, strokePaint)
                }
                is DrawOp.Stamp -> {
                    textPaint.color = op.color
                    textPaint.textSize = max(18f, baseDim * op.sizeRatio)
                    canvas.drawText(op.text, op.nx * w, op.ny * h, textPaint)
                }
            }
        }
    }

    private fun promptAddText() {
        val input = EditText(context).apply {
            hint = "Type text to place on whiteboard..."
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(context)
            .setTitle("Add Text to Whiteboard")
            .setView(input)
            .setPositiveButton("Place") { _, _ ->
                val txt = input.text.toString().trim()
                if (txt.isNotEmpty()) {
                    pendingStampText = txt.take(36)
                    pendingStampSizeRatio = 0.075f
                    statusHint.text = "Tap anywhere on board to place \"$txt\""
                    Toast.makeText(context, "Tap on the whiteboard to place your text", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptPickEmoji() {
        val arr = emojis.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle("Pick Emoji Stamp")
            .setItems(arr) { _, idx ->
                pendingStampText = arr[idx]
                pendingStampSizeRatio = 0.12f
                statusHint.text = "Tap anywhere on board to stamp ${arr[idx]}"
                Toast.makeText(context, "Tap on the whiteboard to stamp ${arr[idx]}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateToolHighlight() {
        brushBtn.background = makePillBg(
            if (!isEraser) 0xFFD8AB5C.toInt() else 0xAA25293B.toInt(),
            0x55D8AB5C.toInt(), dp(12).toFloat()
        )
        brushBtn.setTextColor(if (!isEraser) Color.parseColor("#181208") else Color.WHITE)
        eraserBtn.background = makePillBg(
            if (isEraser) 0xFF00E5FF.toInt() else 0xAA25293B.toInt(),
            0x5500E5FF.toInt(), dp(12).toFloat()
        )
        eraserBtn.setTextColor(if (isEraser) Color.parseColor("#08141E") else Color.WHITE)
        statusHint.text = if (isEraser) "Eraser active" else "Brush ready · Live synced!"
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            setPadding(dp(9), 0, dp(9), 0)
            background = makePillBg(bg, 0x55D8AB5C.toInt(), dp(12).toFloat())
            isClickable = true
            isFocusable = true
        }
    }

    private fun makePillBg(fill: Int, stroke: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fill)
            setStroke(dp(1), stroke)
        }
    }

    private fun dp(v: Int): Int {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    }
}
