package com.neurasamu.build.galery

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class AppLoungeOverlay(
    private val context: Context,
    private val onAppChanged: (WebAppEntry) -> Unit,
    private val onCursorModeChanged: (Boolean) -> Unit
) : FrameLayout(context) {

    // Passes real finger touches through to 3D walking/looking; only accepts our Virtual Cursor touches!
    private inner class PassthroughWebHost(ctx: Context) : FrameLayout(ctx) {
        var allowSyntheticTouch = false
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            return if (allowSyntheticTouch) {
                super.dispatchTouchEvent(ev)
            } else {
                false
            }
        }
    }

    val defaultApps = listOf(
        WebAppEntry("YouTube", "YT", "https://m.youtube.com", 0xFFFF3B30.toInt(), preferPortrait = false),
        WebAppEntry("TikTok", "TT", "https://www.tiktok.com", 0xFF00F2EA.toInt(), preferPortrait = true),
        WebAppEntry("Instagram", "IG", "https://www.instagram.com", 0xFFFF4FD8.toInt(), preferPortrait = true),
        WebAppEntry("X / Twitter", "X", "https://x.com", 0xFF6CEEFF.toInt(), preferPortrait = false),
        WebAppEntry("Google", "G", "https://www.google.com", 0xFF4CC9F0.toInt(), preferPortrait = false),
        WebAppEntry("Spotify", "SP", "https://open.spotify.com", 0xFF1DB954.toInt(), preferPortrait = false),
        WebAppEntry("ChatGPT", "AI", "https://chatgpt.com", 0xFF7FD6A4.toInt(), preferPortrait = false),
        WebAppEntry("Reddit", "RD", "https://www.reddit.com", 0xFFFF6B35.toInt(), preferPortrait = false),
        WebAppEntry("Pinterest", "PN", "https://www.pinterest.com", 0xFFE63946.toInt(), preferPortrait = true),
        WebAppEntry("SoundCloud", "SC", "https://m.soundcloud.com", 0xFFFF8C00.toInt(), preferPortrait = false),
        WebAppEntry("Wikipedia", "WK", "https://en.m.wikipedia.org", 0xFFD8AB5C.toInt(), preferPortrait = false)
    )

    var activeApp: WebAppEntry = defaultApps[0]
        private set
    var isPortraitScreen: Boolean = false
        private set
    var isCursorModeActive: Boolean = false
        private set
    var isInAppLounge: Boolean = false
        private set

    private val uiHandler = Handler(Looper.getMainLooper())
    private val webHost: PassthroughWebHost
    private val webView: WebView
    private val loadingBar: ProgressBar

    // Virtual Cursor + Left Toggle Button + Compact Laptop Touchpad Panel
    private val cursorToggleBtn: TextView
    private val cursorView: TextView
    private val touchpadPanel: LinearLayout
    private val holdBtn: TextView

    // Base WebView dimensions & live 3D projection state (zero allocations per frame!)
    private var baseW = 720
    private var baseH = 405
    @Volatile private var projVisible = false
    @Volatile private var projCx = 0f
    @Volatile private var projCy = 0f
    @Volatile private var projW = 600f
    @Volatile private var projH = 340f
    @Volatile private var projRotY = 0f

    // Current scale & screen rect for exact cursor -> WebView mapping
    private var curScaleX = 1f
    private var curScaleY = 1f
    private var curCenterX = 0f
    private var curCenterY = 0f

    // Virtual cursor position in screen pixels
    private var cursorX = 360f
    private var cursorY = 220f
    private var isHoldingTouch = false
    private var holdDownTime = 0L

    // Touchpad drag/double-tap tracking
    private var padLastX = 0f
    private var padLastY = 0f
    private var padMoved = 0f
    private var padLastTapMs = 0L
    private var padHoldDrag = false

    private var hasLoadedInitialUrl = false

    private val applyTransformRunnable = Runnable {
        if (!isInAppLounge || !projVisible) {
            if (webHost.visibility != View.INVISIBLE) {
                webHost.visibility = View.INVISIBLE
            }
            return@Runnable
        }
        if (webHost.visibility != View.VISIBLE) {
            webHost.visibility = View.VISIBLE
        }
        val sx = (projW / max(1, baseW)).coerceIn(0.10f, 1.45f)
        val sy = (projH / max(1, baseH)).coerceIn(0.10f, 1.45f)
        curScaleX = sx
        curScaleY = sy
        curCenterX = projCx
        curCenterY = projCy

        webHost.pivotX = baseW * 0.5f
        webHost.pivotY = baseH * 0.5f
        webHost.translationX = projCx - baseW * 0.5f
        webHost.translationY = projCy - baseH * 0.5f
        webHost.scaleX = sx
        webHost.scaleY = sy
        webHost.rotationY = projRotY.coerceIn(-38f, 38f)
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        clipChildren = false
        clipToPadding = false

        // 1. Live Hardware-Accelerated WebView projected directly onto the 3D Wall Screen!
        webHost = PassthroughWebHost(context).apply {
            visibility = View.INVISIBLE
            background = makePillBg(0xFF06070C.toInt(), 0x8800E5FF.toInt(), dp(6).toFloat())
            setPadding(dp(2), dp(2), dp(2), dp(2))
            cameraDistance = 9000f * resources.displayMetrics.density
        }
        webView = createConfiguredWebView()
        webHost.addView(webView, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        loadingBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        webHost.addView(loadingBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP))

        recalculateBaseDimensions()
        addView(webHost, LayoutParams(baseW, baseH, Gravity.TOP or Gravity.START))

        // 2. Left-Side Cursor Toggle Button (only visible inside App Lounge)
        cursorToggleBtn = makeBtn("Cursor", 0xCC121828.toInt(), Color.parseColor("#6CEEFF")).apply {
            visibility = View.GONE
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { setCursorMode(!isCursorModeActive) }
        }
        addView(
            cursorToggleBtn,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(10)
            }
        )

        // 3. Compact Laptop-Style Touchpad & Gesture Dock (Bottom-Right when Cursor Mode is ON)
        touchpadPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            background = makePillBg(0xDE0D111C.toInt(), 0x8800E5FF.toInt(), dp(14).toFloat())
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }

        // Row A: Swipe / Zoom / Keyboard quick bar
        val rowTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val upBtn = makeBtn("▲", 0xAA1F283D.toInt(), Color.WHITE).apply {
            setOnClickListener { performVerticalSwipe(swipeUp = false) }
        }
        val downBtn = makeBtn("▼", 0xAA1F283D.toInt(), Color.WHITE).apply {
            setOnClickListener { performVerticalSwipe(swipeUp = true) }
        }
        val zoomInBtn = makeBtn("Z+", 0xAA1F283D.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener { webView.zoomIn() }
        }
        val zoomOutBtn = makeBtn("Z-", 0xAA1F283D.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener { webView.zoomOut() }
        }
        val keyBtn = makeBtn("⌨", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener { openKeyboardForScreen() }
        }
        val ratioBtn = makeBtn("Ratio", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener { toggleScreenRatio() }
        }
        for (b in listOf(upBtn, downBtn, zoomInBtn, zoomOutBtn, keyBtn, ratioBtn)) {
            rowTop.addView(b, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        }
        touchpadPanel.addView(rowTop, LinearLayout.LayoutParams(dp(232), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(5)
        })

        // Row B: Laptop Touchpad Track Surface (slide to move cursor, tap=click, double-tap+drag=hold scroll!)
        val trackArea = TextView(context).apply {
            text = "TOUCHPAD · Slide cursor · Tap=Click · 2xHold=Drag"
            setTextColor(0x999CC8DF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            gravity = Gravity.CENTER
            background = makePillBg(0xFF141B2B.toInt(), 0x5500E5FF.toInt(), dp(10).toFloat())
            isClickable = true
            isFocusable = true
        }
        setupTouchpadSurface(trackArea)
        touchpadPanel.addView(trackArea, LinearLayout.LayoutParams(dp(232), dp(72)).apply {
            bottomMargin = dp(5)
        })

        // Row C: Laptop Left Click, Double-Tap, Hold/Drag, Right-Click(Back)
        val rowBot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val leftClickBtn = makeBtn("L-Click", 0xFF00E5FF.toInt(), Color.parseColor("#08141E")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { performCursorClick() }
        }
        val dblClickBtn = makeBtn("2x Tap", 0xAA1F283D.toInt(), Color.WHITE).apply {
            setOnClickListener { performCursorDoubleClick() }
        }
        holdBtn = makeBtn("Hold", 0xAA2D2248.toInt(), Color.parseColor("#F0C987")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { toggleHoldState() }
        }
        val rightBackBtn = makeBtn("R-Back", 0xAA3A1E28.toInt(), Color.parseColor("#FFB4C4")).apply {
            setOnClickListener {
                if (webView.canGoBack()) webView.goBack()
                else Toast.makeText(context, "At start page", Toast.LENGTH_SHORT).show()
            }
        }
        rowBot.addView(leftClickBtn, LinearLayout.LayoutParams(0, dp(30), 1.1f).apply { marginEnd = dp(3) })
        rowBot.addView(dblClickBtn, LinearLayout.LayoutParams(0, dp(30), 0.9f).apply { marginEnd = dp(3) })
        rowBot.addView(holdBtn, LinearLayout.LayoutParams(0, dp(30), 0.9f).apply { marginEnd = dp(3) })
        rowBot.addView(rightBackBtn, LinearLayout.LayoutParams(0, dp(30), 1.0f))
        touchpadPanel.addView(rowBot, LinearLayout.LayoutParams(dp(232), ViewGroup.LayoutParams.WRAP_CONTENT))

        addView(
            touchpadPanel,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(12)
                bottomMargin = dp(12)
            }
        )

        // 4. Floating Virtual Mouse Cursor Arrow
        cursorView = TextView(context).apply {
            text = "➤"
            setTextColor(Color.parseColor("#00F5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            rotation = -125f
            visibility = View.GONE
            elevation = dp(12).toFloat()
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        addView(cursorView, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(): WebView {
        return WebView(context).apply {
            setBackgroundColor(Color.parseColor("#0B0C11"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                allowFileAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                userAgentString = userAgentString.replace("; wv", "")
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false
                    return !(url.startsWith("http://") || url.startsWith("https://"))
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (newProgress in 1..99) {
                        loadingBar.visibility = View.VISIBLE
                        loadingBar.progress = newProgress
                    } else {
                        loadingBar.visibility = View.GONE
                    }
                }
                // Block YouTube/TikTok from hijacking the phone into full-screen mode!
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    callback?.onCustomViewHidden()
                }
            }
        }
    }

    private fun setupTouchpadSurface(pad: View) {
        pad.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    padLastX = ev.x
                    padLastY = ev.y
                    padMoved = 0f
                    val now = System.currentTimeMillis()
                    if (now - padLastTapMs < 290L) {
                        // Double-tap & hold starts instant drag/scroll on the 3D screen!
                        padHoldDrag = true
                        startHoldTouch()
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.x - padLastX) * 1.85f
                    val dy = (ev.y - padLastY) * 1.85f
                    padLastX = ev.x
                    padLastY = ev.y
                    padMoved += abs(dx) + abs(dy)
                    moveCursorBy(dx, dy)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (padHoldDrag) {
                        padHoldDrag = false
                        endHoldTouch()
                    } else if (padMoved < dp(10) && ev.actionMasked == MotionEvent.ACTION_UP) {
                        padLastTapMs = System.currentTimeMillis()
                        performCursorClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun recalculateBaseDimensions() {
        val sw = resources.displayMetrics.widthPixels
        val sh = resources.displayMetrics.heightPixels
        if (isPortraitScreen) {
            baseH = min(840, (sh * 0.90f).toInt()).coerceAtLeast(480)
            baseW = (baseH * 9 / 16).coerceAtLeast(280)
        } else {
            baseW = min(960, (sw * 0.85f).toInt()).coerceAtLeast(520)
            baseH = (baseW * 9 / 16).coerceAtLeast(300)
        }
        val lp = webHost.layoutParams
        if (lp != null) {
            lp.width = baseW
            lp.height = baseH
            webHost.layoutParams = lp
        }
    }

    fun update3DScreenProjection(visible: Boolean, cx: Float, cy: Float, wPx: Float, hPx: Float, rotYDeg: Float) {
        projVisible = visible
        projCx = cx
        projCy = cy
        projW = wPx
        projH = hPx
        projRotY = rotYDeg
        uiHandler.removeCallbacks(applyTransformRunnable)
        uiHandler.post(applyTransformRunnable)
    }

    fun launchApp(app: WebAppEntry) {
        activeApp = app
        isPortraitScreen = app.preferPortrait
        recalculateBaseDimensions()
        hasLoadedInitialUrl = true
        webView.onResume()
        webView.loadUrl(app.url)
        onAppChanged(app)
    }

    fun promptCustomUrl() {
        val input = EditText(context).apply {
            hint = "https://youtube.com or any web app URL"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        AlertDialog.Builder(context)
            .setTitle("Open Custom Web App")
            .setView(input)
            .setPositiveButton("Launch") { _, _ ->
                var raw = input.text.toString().trim()
                if (raw.isEmpty()) return@setPositiveButton
                if (!raw.startsWith("http://") && !raw.startsWith("https://")) raw = "https://$raw"
                val label = raw.removePrefix("https://").removePrefix("http://").removePrefix("www.")
                    .substringBefore('/').take(18).ifEmpty { "Web App" }
                launchApp(WebAppEntry(label, "WEB", raw, 0xFF00E5FF.toInt(), preferPortrait = false))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun toggleScreenRatio() {
        isPortraitScreen = !isPortraitScreen
        recalculateBaseDimensions()
        onAppChanged(activeApp)
        Toast.makeText(context, if (isPortraitScreen) "3D Screen: 9:16 Tall" else "3D Screen: 16:9 Wide", Toast.LENGTH_SHORT).show()
    }

    fun setCursorMode(enabled: Boolean) {
        if (isHoldingTouch && !enabled) endHoldTouch()
        isCursorModeActive = enabled
        cursorToggleBtn.text = if (enabled) "Cursor ON" else "Cursor"
        cursorToggleBtn.background = makePillBg(
            if (enabled) 0xFF00E5FF.toInt() else 0xCC121828.toInt(),
            0x8800E5FF.toInt(),
            dp(14).toFloat()
        )
        cursorToggleBtn.setTextColor(if (enabled) Color.parseColor("#08141E") else Color.parseColor("#6CEEFF"))
        cursorView.visibility = if (enabled && isInAppLounge) View.VISIBLE else View.GONE
        touchpadPanel.visibility = if (enabled && isInAppLounge) View.VISIBLE else View.GONE

        if (enabled) {
            cursorX = if (projVisible && curCenterX > 10f) curCenterX else resources.displayMetrics.widthPixels * 0.5f
            cursorY = if (projVisible && curCenterY > 10f) curCenterY else resources.displayMetrics.heightPixels * 0.48f
            updateCursorVisual()
        }
        onCursorModeChanged(enabled)
    }

    // Allows camera-rotation right-screen drag to steer cursor smoothly when Cursor Mode is ON!
    fun moveCursorBy(dx: Float, dy: Float) {
        if (!isCursorModeActive) return
        val sw = resources.displayMetrics.widthPixels.toFloat()
        val sh = resources.displayMetrics.heightPixels.toFloat()
        cursorX = (cursorX + dx).coerceIn(12f, max(24f, sw - 12f))
        cursorY = (cursorY + dy).coerceIn(12f, max(24f, sh - 12f))
        updateCursorVisual()

        if (isHoldingTouch) {
            val local = mapScreenToWebLocal(cursorX, cursorY)
            if (local != null) {
                dispatchSynthetic(holdDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, local.first, local.second)
            }
        }
    }

    fun performCursorClick() {
        val local = mapScreenToWebLocal(cursorX, cursorY) ?: return
        val now = SystemClock.uptimeMillis()
        dispatchSynthetic(now, now, MotionEvent.ACTION_DOWN, local.first, local.second)
        dispatchSynthetic(now, now + 35L, MotionEvent.ACTION_UP, local.first, local.second)
        pulseCursorVisual()
    }

    fun performCursorDoubleClick() {
        performCursorClick()
        uiHandler.postDelayed({ performCursorClick() }, 120L)
    }

    fun startHoldTouch() {
        val local = mapScreenToWebLocal(cursorX, cursorY) ?: return
        if (isHoldingTouch) return
        isHoldingTouch = true
        holdDownTime = SystemClock.uptimeMillis()
        dispatchSynthetic(holdDownTime, holdDownTime, MotionEvent.ACTION_DOWN, local.first, local.second)
        holdBtn.text = "Release"
        holdBtn.background = makePillBg(0xFFFF4FD8.toInt(), Color.WHITE, dp(12).toFloat())
        holdBtn.setTextColor(Color.WHITE)
        cursorView.setTextColor(Color.parseColor("#FF4FD8"))
    }

    fun endHoldTouch() {
        if (!isHoldingTouch) return
        isHoldingTouch = false
        val local = mapScreenToWebLocal(cursorX, cursorY)
        val lx = local?.first ?: (baseW * 0.5f)
        val ly = local?.second ?: (baseH * 0.5f)
        dispatchSynthetic(holdDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, lx, ly)
        holdBtn.text = "Hold"
        holdBtn.background = makePillBg(0xAA2D2248.toInt(), 0x5500E5FF.toInt(), dp(12).toFloat())
        holdBtn.setTextColor(Color.parseColor("#F0C987"))
        cursorView.setTextColor(Color.parseColor("#00F5FF"))
    }

    private fun toggleHoldState() {
        if (isHoldingTouch) endHoldTouch() else startHoldTouch()
    }

    // Smooth vertical swipe right in the center of the 3D screen (perfect for TikTok & YouTube Shorts!)
    private fun performVerticalSwipe(swipeUp: Boolean) {
        if (!projVisible) return
        val cx = baseW * 0.5f
        val startY = if (swipeUp) baseH * 0.78f else baseH * 0.24f
        val endY = if (swipeUp) baseH * 0.22f else baseH * 0.78f
        val downT = SystemClock.uptimeMillis()
        dispatchSynthetic(downT, downT, MotionEvent.ACTION_DOWN, cx, startY)
        val steps = 7
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = startY + (endY - startY) * frac
            val delay = i * 24L
            uiHandler.postDelayed({
                val act = if (i == steps) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE
                dispatchSynthetic(downT, SystemClock.uptimeMillis(), act, cx, y)
            }, delay)
        }
    }

    private fun openKeyboardForScreen() {
        performCursorClick()
        webView.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun mapScreenToWebLocal(sx: Float, sy: Float): Pair<Float, Float>? {
        if (!projVisible || curScaleX <= 0.01f || curScaleY <= 0.01f) return null
        val lx = (sx - curCenterX) / curScaleX + baseW * 0.5f
        val ly = (sy - curCenterY) / curScaleY + baseH * 0.5f
        if (lx < 0f || lx > baseW || ly < 0f || ly > baseH) return null
        return lx to ly
    }

    private fun dispatchSynthetic(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        try {
            webHost.allowSyntheticTouch = true
            webHost.dispatchTouchEvent(ev)
        } finally {
            webHost.allowSyntheticTouch = false
            ev.recycle()
        }
    }

    private fun updateCursorVisual() {
        cursorView.translationX = cursorX - dp(4)
        cursorView.translationY = cursorY - dp(6)
    }

    private fun pulseCursorVisual() {
        cursorView.scaleX = 1.35f
        cursorView.scaleY = 1.35f
        cursorView.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
    }

    fun onEnterLoungeRoom() {
        isInAppLounge = true
        cursorToggleBtn.visibility = View.VISIBLE
        if (!hasLoadedInitialUrl) {
            launchApp(activeApp)
        } else {
            webView.onResume()
        }
    }

    fun onLeaveLoungeRoom() {
        isInAppLounge = false
        setCursorMode(false)
        cursorToggleBtn.visibility = View.GONE
        webHost.visibility = View.INVISIBLE
        try {
            webView.evaluateJavascript(
                "document.querySelectorAll('video,audio').forEach(m=>{try{m.pause();}catch(e){}});",
                null
            )
        } catch (_: Throwable) {}
        webView.onPause()
    }

    fun handleBack(): Boolean {
        if (!isInAppLounge || !isCursorModeActive) return false
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            setCursorMode(false)
        }
        return true
    }

    fun release() {
        uiHandler.removeCallbacksAndMessages(null)
        try {
            webView.stopLoading()
            webView.destroy()
        } catch (_: Throwable) {}
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), 0)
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
