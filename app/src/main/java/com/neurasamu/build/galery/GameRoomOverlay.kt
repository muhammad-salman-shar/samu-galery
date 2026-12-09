package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.math.min
import kotlin.random.Random

class GameRoomOverlay(
    private val context: Context,
    private val isCoopConnected: () -> Boolean,
    private val isCoopHost: () -> Boolean,
    private val getPeerName: () -> String,
    private val onPlaySound: (winOrOk: Boolean) -> Unit,
    private val onEmitGameEvent: (JSONObject) -> Unit,
    private val onTableBitmapUpdated: (Bitmap) -> Unit,
    private val onClosed: () -> Unit
) : FrameLayout(context) {

    companion object {
        private const val COLS = 7
        private const val ROWS = 6
        private const val EMPTY = 0
        private const val P1 = 1 // Gold (Solo Player / Co-op Host)
        private const val P2 = 2 // Cyan (AI Bot / Co-op Guest)
    }

    private val board = Array(ROWS) { IntArray(COLS) }
    private var currentTurn = P1
    private var winner = 0 // 0=playing, 1=P1, 2=P2, 3=Draw
    private val winCells = ArrayList<Pair<Int, Int>>()

    private var scoreP1 = 0
    private var scoreP2 = 0
    private var aiProMode = true
    private var aiThinking = false

    // Smooth disc drop animation
    private var animCol = -1
    private var animTargetRow = -1
    private var animCurRow = 0f
    private var animPlayer = 0

    private val uiHandler = Handler(Looper.getMainLooper())
    private val boardView: Connect4BoardView
    private val statusText: TextView
    private val scoreText: TextView
    private val diffBtn: TextView

    private inner class Connect4BoardView(ctx: Context) : View(ctx) {
        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141932.toInt() }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAA00E5FF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF090B14.toInt() }
        private val p1Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF2C15A.toInt() }
        private val p1Rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFE7A8.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val p2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00E5FF.toInt() }
        private val p2Rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFA6F8FF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 4f
        }
        private val winGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 7f
        }
        private val rect = RectF()
        private var boardLeft = 0f
        private var boardTop = 0f
        private var cellSize = 1f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 10f || h <= 10f) return

            cellSize = min(w / (COLS + 0.5f), h / (ROWS + 0.5f))
            val bw = cellSize * COLS
            val bh = cellSize * ROWS
            boardLeft = (w - bw) * 0.5f
            boardTop = (h - bh) * 0.5f

            rect.set(boardLeft - 10f, boardTop - 10f, boardLeft + bw + 10f, boardTop + bh + 10f)
            canvas.drawRoundRect(rect, 24f, 24f, framePaint)
            canvas.drawRoundRect(rect, 24f, 24f, borderPaint)

            val rad = cellSize * 0.39f
            for (r in 0 until ROWS) {
                for (c in 0 until COLS) {
                    val cx = boardLeft + (c + 0.5f) * cellSize
                    val cy = boardTop + (r + 0.5f) * cellSize
                    val isAnimTarget = (c == animCol && r == animTargetRow)
                    val cellVal = if (isAnimTarget) EMPTY else board[r][c]
                    when (cellVal) {
                        P1 -> {
                            canvas.drawCircle(cx, cy, rad, p1Paint)
                            canvas.drawCircle(cx, cy, rad * 0.78f, p1Rim)
                        }
                        P2 -> {
                            canvas.drawCircle(cx, cy, rad, p2Paint)
                            canvas.drawCircle(cx, cy, rad * 0.78f, p2Rim)
                        }
                        else -> canvas.drawCircle(cx, cy, rad, holePaint)
                    }
                    if (winCells.any { it.first == r && it.second == c }) {
                        canvas.drawCircle(cx, cy, rad * 0.96f, winGlow)
                    }
                }
            }

            if (animCol in 0 until COLS && animTargetRow in 0 until ROWS) {
                val cx = boardLeft + (animCol + 0.5f) * cellSize
                val cy = boardTop + (animCurRow + 0.5f) * cellSize
                val paint = if (animPlayer == P1) p1Paint else p2Paint
                val rim = if (animPlayer == P1) p1Rim else p2Rim
                canvas.drawCircle(cx, cy, rad, paint)
                canvas.drawCircle(cx, cy, rad * 0.78f, rim)

                animCurRow += 0.55f
                if (animCurRow >= animTargetRow.toFloat()) {
                    animCol = -1
                    animTargetRow = -1
                }
                postInvalidateOnAnimation()
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                if (winner != 0 || aiThinking) return true
                val col = ((event.x - boardLeft) / cellSize).toInt()
                if (col in 0 until COLS) {
                    handleLocalColumnTap(col)
                }
                return true
            }
            return super.onTouchEvent(event)
        }
    }

    init {
        setBackgroundColor(0xEE080A14.toInt())
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }

        // Top Bar: Title, Mode, Difficulty, Reset, Exit
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xFF13182B.toInt(), 0x8800E5FF.toInt(), dp(14).toFloat())
            setPadding(dp(12), dp(7), dp(8), dp(7))
        }
        statusText = TextView(context).apply {
            text = "Neon Connect 4 · Your Turn"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        scoreText = TextView(context).apply {
            text = "Gold 0 : 0 Cyan"
            setTextColor(Color.parseColor("#6CEEFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, dp(8), 0)
        }
        diffBtn = makeBtn("AI: Pro", 0xAA262244.toInt(), Color.parseColor("#FFE082")).apply {
            setOnClickListener {
                aiProMode = !aiProMode
                text = if (aiProMode) "AI: Pro" else "AI: Casual"
            }
        }
        val resetBtn = makeBtn("Rematch", 0xAA1F3A4D.toInt(), Color.parseColor("#6CEEFF")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                resetBoard(broadcast = isCoopConnected())
            }
        }
        val closeBtn = makeBtn("Exit", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { close() }
        }

        topBar.addView(statusText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(scoreText)
        topBar.addView(diffBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(5) })
        topBar.addView(resetBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(5) })
        topBar.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)))
        mainCol.addView(topBar)

        boardView = Connect4BoardView(context)
        mainCol.addView(boardView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(8)
        })

        addView(mainCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        refreshHeader()
    }

    fun open() {
        visibility = View.VISIBLE
        diffBtn.visibility = if (isCoopConnected()) View.GONE else View.VISIBLE
        refreshHeader()
        boardView.invalidate()
    }

    fun close() {
        visibility = View.GONE
        pushTableTexture()
        onClosed()
    }

    private fun handleLocalColumnTap(col: Int) {
        val coop = isCoopConnected()
        val myPlayer = if (!coop) P1 else if (isCoopHost()) P1 else P2
        if (currentTurn != myPlayer) return

        if (!dropDisc(col, myPlayer)) return
        onPlaySound(true)
        if (coop) {
            onEmitGameEvent(JSONObject().put("op", "MOVE").put("col", col).put("p", myPlayer))
        } else if (winner == 0) {
            triggerAiTurn()
        }
    }

    fun applyRemoteGameEvent(obj: JSONObject) {
        when (obj.optString("op")) {
            "MOVE" -> {
                val col = obj.optInt("col", -1)
                val p = obj.optInt("p", P1)
                if (col in 0 until COLS && winner == 0) {
                    if (dropDisc(col, p)) {
                        onPlaySound(true)
                    }
                }
            }
            "RESET" -> {
                resetBoard(broadcast = false)
            }
        }
    }

    private fun dropDisc(col: Int, player: Int): Boolean {
        val row = findLowestOpenRow(col)
        if (row < 0) return false
        board[row][col] = player
        animCol = col
        animTargetRow = row
        animCurRow = -0.6f
        animPlayer = player

        val winLine = findWinLine(row, col, player)
        if (winLine != null) {
            winner = player
            winCells.clear()
            winCells.addAll(winLine)
            if (player == P1) scoreP1++ else scoreP2++
            onPlaySound(true)
        } else if (isBoardFull()) {
            winner = 3
        } else {
            currentTurn = if (player == P1) P2 else P1
        }

        refreshHeader()
        boardView.invalidate()
        pushTableTexture()
        return true
    }

    private fun triggerAiTurn() {
        aiThinking = true
        refreshHeader()
        uiHandler.postDelayed({
            aiThinking = false
            if (winner != 0 || isCoopConnected()) return@postDelayed
            val bestCol = chooseAiColumn()
            if (bestCol >= 0) {
                dropDisc(bestCol, P2)
            }
        }, 420L)
    }

    private fun chooseAiColumn(): Int {
        val valid = (0 until COLS).filter { findLowestOpenRow(it) >= 0 }
        if (valid.isEmpty()) return -1

        // 1. Take immediate winning move
        for (c in valid) {
            val r = findLowestOpenRow(c)
            board[r][c] = P2
            val wins = findWinLine(r, c, P2) != null
            board[r][c] = EMPTY
            if (wins) return c
        }
        // 2. Block player's immediate winning move
        for (c in valid) {
            val r = findLowestOpenRow(c)
            board[r][c] = P1
            val playerWins = findWinLine(r, c, P1) != null
            board[r][c] = EMPTY
            if (playerWins) return c
        }
        if (!aiProMode && Random.nextFloat() < 0.35f) {
            return valid.random()
        }
        // 3. Avoid giving opponent an immediate winning square above our move + prefer center columns
        val safeCols = valid.filter { c ->
            val r = findLowestOpenRow(c)
            if (r - 1 < 0) true
            else {
                board[r][c] = P2
                board[r - 1][c] = P1
                val givesWin = findWinLine(r - 1, c, P1) != null
                board[r - 1][c] = EMPTY
                board[r][c] = EMPTY
                !givesWin
            }
        }.ifEmpty { valid }

        val centerOrder = listOf(3, 2, 4, 1, 5, 0, 6)
        return centerOrder.firstOrNull { it in safeCols } ?: safeCols.random()
    }

    private fun resetBoard(broadcast: Boolean) {
        uiHandler.removeCallbacksAndMessages(null)
        aiThinking = false
        for (r in 0 until ROWS) for (c in 0 until COLS) board[r][c] = EMPTY
        winCells.clear()
        winner = 0
        currentTurn = P1
        animCol = -1
        animTargetRow = -1
        refreshHeader()
        boardView.invalidate()
        pushTableTexture()
        if (broadcast) {
            onEmitGameEvent(JSONObject().put("op", "RESET"))
        }
    }

    private fun findLowestOpenRow(col: Int): Int {
        for (r in ROWS - 1 downTo 0) {
            if (board[r][col] == EMPTY) return r
        }
        return -1
    }

    private fun isBoardFull(): Boolean {
        for (c in 0 until COLS) if (board[0][c] == EMPTY) return false
        return true
    }

    private fun findWinLine(r: Int, c: Int, player: Int): List<Pair<Int, Int>>? {
        val dirs = arrayOf(intArrayOf(0, 1), intArrayOf(1, 0), intArrayOf(1, 1), intArrayOf(1, -1))
        for (d in dirs) {
            val line = ArrayList<Pair<Int, Int>>()
            line.add(r to c)
            var nr = r + d[0]; var nc = c + d[1]
            while (nr in 0 until ROWS && nc in 0 until COLS && board[nr][nc] == player) {
                line.add(nr to nc); nr += d[0]; nc += d[1]
            }
            nr = r - d[0]; nc = c - d[1]
            while (nr in 0 until ROWS && nc in 0 until COLS && board[nr][nc] == player) {
                line.add(nr to nc); nr -= d[0]; nc -= d[1]
            }
            if (line.size >= 4) return line
        }
        return null
    }

    private fun refreshHeader() {
        val coop = isCoopConnected()
        val p1Label = if (!coop) "You" else if (isCoopHost()) "You (Gold)" else "${getPeerName()} (Gold)"
        val p2Label = if (!coop) "AI Bot" else if (!isCoopHost()) "You (Cyan)" else "${getPeerName()} (Cyan)"
        scoreText.text = "$p1Label $scoreP1 : $scoreP2 $p2Label"
        diffBtn.visibility = if (coop) View.GONE else View.VISIBLE

        statusText.text = when (winner) {
            P1 -> "🏆 $p1Label Wins!"
            P2 -> "🏆 $p2Label Wins!"
            3 -> "🤝 Draw Game! Tap Rematch"
            else -> {
                if (aiThinking) "🤖 AI Bot is thinking..."
                else if (currentTurn == P1) "🟡 Turn: $p1Label"
                else "🔵 Turn: $p2Label"
            }
        }
    }

    fun exportTableBitmap(w: Int = 512, h: Int = 440): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF0E1326.toInt())
        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00E5FF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 10f
        }
        c.drawRect(8f, 8f, w - 8f, h - 8f, border)

        val pad = 26f
        val cell = min((w - pad * 2f) / COLS, (h - pad * 2f) / ROWS)
        val ox = (w - cell * COLS) * 0.5f
        val oy = (h - cell * ROWS) * 0.5f
        val rad = cell * 0.38f

        val holeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF060810.toInt() }
        val p1P = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF2C15A.toInt() }
        val p2P = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF00E5FF.toInt() }

        for (r in 0 until ROWS) {
            for (col in 0 until COLS) {
                val cx = ox + (col + 0.5f) * cell
                val cy = oy + (r + 0.5f) * cell
                val p = when (board[r][col]) {
                    P1 -> p1P
                    P2 -> p2P
                    else -> holeP
                }
                c.drawCircle(cx, cy, rad, p)
            }
        }
        return bmp
    }

    private fun pushTableTexture() {
        onTableBitmapUpdated(exportTableBitmap())
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = makePillBg(bg, 0x5500E5FF.toInt(), dp(12).toFloat())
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
