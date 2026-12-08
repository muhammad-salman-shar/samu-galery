package com.neurasamu.build.galery

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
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
    private val onScreenDockStateChanged: (dockedActive: Boolean, cursorActive: Boolean) -> Unit
) : FrameLayout(context) {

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
    var isDockedWatching: Boolean = false
        private set
    var isCursorModeActive: Boolean = false
        private set
    var isInAppLounge: Boolean = false
        private set

    private val uiHandler = Handler(Looper.getMainLooper())

    // Fixed rock-solid 3D-framed WebView container (never floats or drifts!)
    private val screenBezelBox: FrameLayout
    private val webView: WebView
    private val loadingBar: ProgressBar

    // Real Fullscreen Video Container for YouTube's [ ] Fullscreen button!
    private val customFullscreenContainer: FrameLayout
    private var customFullscreenView: View? = null
    private var customFullscreenCallback: WebChromeClient.CustomViewCallback? = null

    // Left controls (Watch/Walk toggle + Cursor toggle) & Laptop Touchpad
    private val leftControlCol: LinearLayout
    private val dockToggleBtn: TextView
    private val cursorToggleBtn: TextView
    private val cursorView: TextView
    private val touchpadPanel: LinearLayout
    private val holdBtn: TextView

    // Virtual cursor state
    private var cursorX = 360f
    private var cursorY = 220f
    private var isHoldingTouch = false
    private var holdDownTime = 0L

    // Touchpad drag/double-tap state
    private var padLastX = 0f
    private var padLastY = 0f
    private var padMoved = 0f
    private var padLastTapMs = 0L
    private var padHoldDrag = false

    private var hasLoadedInitialUrl = false

    init {
        setBackgroundColor(Color.TRANSPARENT)

        // 1. Fixed TV Bezel Container — centered cleanly between the two 3D RGB speakers!
        screenBezelBox = FrameLayout(context).apply {
            background = makePillBg(0xFF06080E.toInt(), 0xAA00E5FF.toInt(), dp(8).toFloat())
            setPadding(dp(2), dp(2), dp(2), dp(2))
            // Keep offscreen until user enters Watch/Cursor mode so walking NEVER shows a floating box!
            alpha = 0f
            translationX = 10000f
            isClickable = false
            isFocusable = false
        }

        webView = createConfiguredWebView()
        screenBezelBox.addView(
            webView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        loadingBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        screenBezelBox.addView(loadingBar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP))

        addView(
            screenBezelBox,
            LayoutParams(dp(420), dp(236), Gravity.CENTER)
        )

        // 2. Left-side quick controls inside App Lounge: Lock Screen (Watch) + Virtual Cursor
        leftControlCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        dockToggleBtn = makeBtn("Watch TV", 0xCC121828.toInt(), Color.parseColor("#F0C987")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), 0, dp(11), 0)
            setOnClickListener { setDockedWatching(!isDockedWatching) }
        }
        cursorToggleBtn = makeBtn("Cursor", 0xCC121828.toInt(), Color.parseColor("#6CEEFF")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), 0, dp(11), 0)
            setOnClickListener {
                if (!isCursorModeActive) {
                    setDockedWatching(true)
                    setCursorMode(true)
                } else {
                    setCursorMode(false)
                }
            }
        }
        leftControlCol.addView(dockToggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply {
            bottomMargin = dp(8)
        })
        leftControlCol.addView(cursorToggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)))

        addView(
            leftControlCol,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START).apply {
                marginStart = dp(10)
            }
        )

        // 3. Compact Laptop Touchpad Panel (Bottom-Right when Cursor Mode is ON)
        touchpadPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            background = makePillBg(0xDE0D111C.toInt(), 0x8800E5FF.toInt(), dp(14).toFloat())
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }

        val rowTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val upBtn = makeBtn("▲", 0xAA1F283D.toInt(), Color.WHITE).apply { setOnClickListener { performVerticalSwipe(swipeUp = false) } }
        val downBtn = makeBtn("▼", 0xAA1F283D.toInt(), Color.WHITE).apply { setOnClickListener { performVerticalSwipe(swipeUp = true) } }
        val zoomInBtn = makeBtn("Z+", 0xAA1F283D.toInt(), Color.parseColor("#6CEEFF")).apply { setOnClickListener { webView.zoomIn() } }
        val zoomOutBtn = makeBtn("Z-", 0xAA1F283D.toInt(), Color.parseColor("#6CEEFF")).apply { setOnClickListener { webView.zoomOut() } }
        val keyBtn = makeBtn("⌨", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply { setOnClickListener { openKeyboardForScreen() } }
        val ratioBtn = makeBtn("Ratio", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply { setOnClickListener { toggleScreenRatio() } }
        for (b in listOf(upBtn, downBtn, zoomInBtn, zoomOutBtn, keyBtn, ratioBtn)) {
            rowTop.addView(b, LinearLayout.LayoutParams(0, dp(26), 1f).apply { marginEnd = dp(3) })
        }
        touchpadPanel.addView(rowTop, LinearLayout.LayoutParams(dp(232), ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(5) })

        val trackArea = TextView(context).apply {
            text = "TOUCHPAD · Slide · Tap=Click · 2xHold=Drag"
            setTextColor(0x999CC8DF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            gravity = Gravity.CENTER
            background = makePillBg(0xFF141B2B.toInt(), 0x5500E5FF.toInt(), dp(10).toFloat())
            isClickable = true
            isFocusable = true
        }
        setupTouchpadSurface(trackArea)
        touchpadPanel.addView(trackArea, LinearLayout.LayoutParams(dp(232), dp(68)).apply { bottomMargin = dp(5) })

        val rowBot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val leftClickBtn = makeBtn("L-Click", 0xFF00E5FF.toInt(), Color.parseColor("#08141E")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { performCursorClick() }
        }
        val dblClickBtn = makeBtn("2x Tap", 0xAA1F283D.toInt(), Color.WHITE).apply { setOnClickListener { performCursorDoubleClick() } }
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
                marginEnd = dp(12); bottomMargin = dp(12)
            }
        )

        // 4. Floating Virtual Mouse Cursor Arrow
        cursorView = TextView(context).apply {
            text = "➤"
            setTextColor(Color.parseColor("#00F5FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            rotation = -125f
            visibility = View.GONE
            elevation = dp(14).toFloat()
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        addView(cursorView, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))

        // 5. Real Fullscreen Video Container (for YouTube's native [ ] Fullscreen button!)
        customFullscreenContainer = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            elevation = dp(24).toFloat()
        }
        addView(
            customFullscreenContainer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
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

                // PROPER YOUTUBE FULLSCREEN SUPPORT!
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    if (customFullscreenView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    customFullscreenView = view
                    customFullscreenCallback = callback
                    customFullscreenContainer.removeAllViews()
                    customFullscreenContainer.addView(
                        view,
                        LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    )
                    // Subtle top-left exit fullscreen button on top of YouTube fullscreen
                    val exitFs = makeBtn("✕ Exit Full", 0xAA0C0E16.toInt(), Color.WHITE).apply {
                        typeface = Typeface.DEFAULT_BOLD
                        setOnClickListener { exitHtmlFullscreen() }
                    }
                    customFullscreenContainer.addView(
                        exitFs,
                        LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32), Gravity.TOP or Gravity.START).apply {
                            topMargin = dp(12); marginStart = dp(12)
                        }
                    )
                    customFullscreenContainer.visibility = View.VISIBLE
                }

                override fun onHideCustomView() {
                    exitHtmlFullscreen()
                }
            }
        }
    }

    fun isHtmlFullscreenActive(): Boolean = customFullscreenView != null

    fun exitHtmlFullscreen() {
        val v = customFullscreenView ?: return
        customFullscreenContainer.removeAllViews()
        customFullscreenContainer.visibility = View.GONE
        customFullscreenView = null
        try { customFullscreenCallback?.onCustomViewHidden() } catch (_: Throwable) {}
        customFullscreenCallback = null
    }

    private fun setupTouchpadSurface(pad: View) {
        pad.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    padLastX = ev.x; padLastY = ev.y; padMoved = 0f
                    val now = System.currentTimeMillis()
                    if (now - padLastTapMs < 290L) {
                        padHoldDrag = true
                        startHoldTouch()
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.x - padLastX) * 1.8f
                    val dy = (ev.y - padLastY) * 1.8f
                    padLastX = ev.x; padLastY = ev.y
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

    // Locks screen bezel into exact steady center spot between the two 3D RGB speakers (never hits top HUD!)
    private fun updateFixedTvLayout() {
        post {
            val totalW = if (width > 0) width else resources.displayMetrics.widthPixels
            val totalH = if (height > 0) height else resources.displayMetrics.heightPixels
            if (totalW <= 0 || totalH <= 0) return@post

            val lp = screenBezelBox.layoutParams as LayoutParams
            val safeTop = dp(82)
            val safeBot = dp(48)
            val availH = max(dp(180), totalH - safeTop - safeBot)

            val w: Int
            val h: Int
            if (isPortraitScreen) {
                h = availH
                w = min((totalW * 0.40f).toInt(), (h * 0.58f).toInt()).coerceAtLeast(dp(170))
            } else {
                h = min(availH, (totalH * 0.56f).toInt()).coerceAtLeast(dp(175))
                w = min((totalW * 0.54f).toInt(), (h * 1.72f).toInt()).coerceAtLeast(dp(260))
            }
            lp.width = w
            lp.height = h
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            lp.topMargin = safeTop + ((availH - h) / 2).coerceAtLeast(0)
            screenBezelBox.layoutParams = lp
        }
    }

    fun setDockedWatching(docked: Boolean) {
        if (!isInAppLounge && docked) return
        isDockedWatching = docked
        if (!docked) {
            if (isCursorModeActive) setCursorMode(false)
            screenBezelBox.alpha = 0f
            screenBezelBox.translationX = 10000f
            screenBezelBox.isClickable = false
            screenBezelBox.isFocusable = false
        } else {
            if (!hasLoadedInitialUrl) launchApp(activeApp, autoDock = false)
            webView.onResume()
            updateFixedTvLayout()
            screenBezelBox.alpha = 1f
            screenBezelBox.translationX = 0f
            screenBezelBox.isClickable = true
            screenBezelBox.isFocusable = true
        }
        dockToggleBtn.text = if (docked) "← Walk" else "Watch TV"
        dockToggleBtn.background = makePillBg(
            if (docked) 0xFFD8AB5C.toInt() else 0xCC121828.toInt(),
            0x88D8AB5C.toInt(), dp(14).toFloat()
        )
        dockToggleBtn.setTextColor(if (docked) Color.parseColor("#181208") else Color.parseColor("#F0C987"))
        onScreenDockStateChanged(isDockedWatching, isCursorModeActive)
    }

    fun setCursorMode(enabled: Boolean) {
        if (isHoldingTouch && !enabled) endHoldTouch()
        isCursorModeActive = enabled
        cursorToggleBtn.text = if (enabled) "Cursor ON" else "Cursor"
        cursorToggleBtn.background = makePillBg(
            if (enabled) 0xFF00E5FF.toInt() else 0xCC121828.toInt(),
            0x8800E5FF.toInt(), dp(14).toFloat()
        )
        cursorToggleBtn.setTextColor(if (enabled) Color.parseColor("#08141E") else Color.parseColor("#6CEEFF"))
        cursorView.visibility = if (enabled && isInAppLounge) View.VISIBLE else View.GONE
        touchpadPanel.visibility = if (enabled && isInAppLounge) View.VISIBLE else View.GONE

        if (enabled) {
            cursorX = screenBezelBox.left + screenBezelBox.width * 0.5f
            cursorY = screenBezelBox.top + screenBezelBox.height * 0.5f
            if (cursorX <= 10f) cursorX = resources.displayMetrics.widthPixels * 0.5f
            if (cursorY <= 10f) cursorY = resources.displayMetrics.heightPixels * 0.52f
            updateCursorVisual()
        }
        onScreenDockStateChanged(isDockedWatching, isCursorModeActive)
    }

    fun launchApp(app: WebAppEntry, autoDock: Boolean = true) {
        activeApp = app
        isPortraitScreen = app.preferPortrait
        updateFixedTvLayout()
        hasLoadedInitialUrl = true
        webView.onResume()
        webView.loadUrl(app.url)
        onAppChanged(app)
        if (autoDock && isInAppLounge) {
            setDockedWatching(true)
        }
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
                launchApp(WebAppEntry(label, "WEB", raw, 0xFF00E5FF.toInt(), preferPortrait = false), autoDock = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun toggleScreenRatio() {
        isPortraitScreen = !isPortraitScreen
        updateFixedTvLayout()
        onAppChanged(activeApp)
        Toast.makeText(context, if (isPortraitScreen) "3D Screen: 9:16 Tall" else "3D Screen: 16:9 Wide", Toast.LENGTH_SHORT).show()
    }

    // Crisp wall preview bitmap shown on the true 3D wall mesh while walking around freely!
    fun captureWallPreviewBitmap(): Bitmap? {
        if (!hasLoadedInitialUrl) return null
        val vw = webView.width
        val vh = webView.height
        if (vw <= 10 || vh <= 10) return null
        val outW = if (isPortraitScreen) 320 else 576
        val outH = if (isPortraitScreen) 544 else 324
        return try {
            val bmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(outW.toFloat() / vw.toFloat(), outH.toFloat() / vh.toFloat())
            webView.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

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
                dispatchToWebView(holdDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, local.first, local.second)
            }
        }
    }

    fun performCursorClick() {
        val local = mapScreenToWebLocal(cursorX, cursorY) ?: return
        val now = SystemClock.uptimeMillis()
        dispatchToWebView(now, now, MotionEvent.ACTION_DOWN, local.first, local.second)
        dispatchToWebView(now, now + 35L, MotionEvent.ACTION_UP, local.first, local.second)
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
        dispatchToWebView(holdDownTime, holdDownTime, MotionEvent.ACTION_DOWN, local.first, local.second)
        holdBtn.text = "Release"
        holdBtn.background = makePillBg(0xFFFF4FD8.toInt(), Color.WHITE, dp(12).toFloat())
        holdBtn.setTextColor(Color.WHITE)
        cursorView.setTextColor(Color.parseColor("#FF4FD8"))
    }

    fun endHoldTouch() {
        if (!isHoldingTouch) return
        isHoldingTouch = false
        val local = mapScreenToWebLocal(cursorX, cursorY)
        val lx = local?.first ?: (webView.width * 0.5f)
        val ly = local?.second ?: (webView.height * 0.5f)
        dispatchToWebView(holdDownTime, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, lx, ly)
        holdBtn.text = "Hold"
        holdBtn.background = makePillBg(0xAA2D2248.toInt(), 0x5500E5FF.toInt(), dp(12).toFloat())
        holdBtn.setTextColor(Color.parseColor("#F0C987"))
        cursorView.setTextColor(Color.parseColor("#00F5FF"))
    }

    private fun toggleHoldState() {
        if (isHoldingTouch) endHoldTouch() else startHoldTouch()
    }

    private fun performVerticalSwipe(swipeUp: Boolean) {
        val w = webView.width.toFloat()
        val h = webView.height.toFloat()
        if (w <= 10f || h <= 10f) return
        val cx = w * 0.5f
        val startY = if (swipeUp) h * 0.78f else h * 0.24f
        val endY = if (swipeUp) h * 0.22f else h * 0.78f
        val downT = SystemClock.uptimeMillis()
        dispatchToWebView(downT, downT, MotionEvent.ACTION_DOWN, cx, startY)
        val steps = 7
        for (i in 1..steps) {
            val frac = i.toFloat() / steps.toFloat()
            val y = startY + (endY - startY) * frac
            uiHandler.postDelayed({
                val act = if (i == steps) MotionEvent.ACTION_UP else MotionEvent.ACTION_MOVE
                dispatchToWebView(downT, SystemClock.uptimeMillis(), act, cx, y)
            }, i * 24L)
        }
    }

    private fun openKeyboardForScreen() {
        performCursorClick()
        webView.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(webView, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun mapScreenToWebLocal(sx: Float, sy: Float): Pair<Float, Float>? {
        if (!isDockedWatching) return null
        val loc = IntArray(2)
        webView.getLocationOnScreen(loc)
        val lx = sx - loc[0]
        val ly = sy - loc[1]
        if (lx < 0f || lx > webView.width || ly < 0f || ly > webView.height) return null
        return lx to ly
    }

    private fun dispatchToWebView(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val ev = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
        try {
            webView.dispatchTouchEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    private fun updateCursorVisual() {
        cursorView.translationX = cursorX - dp(4)
        cursorView.translationY = cursorY - dp(6)
    }

    private fun pulseCursorVisual() {
        cursorView.scaleX = 1.35f; cursorView.scaleY = 1.35f
        cursorView.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
    }

    fun onEnterLoungeRoom() {
        isInAppLounge = true
        leftControlCol.visibility = View.VISIBLE
        if (!hasLoadedInitialUrl) {
            launchApp(activeApp, autoDock = false)
        } else {
            webView.onResume()
        }
        updateFixedTvLayout()
    }

    fun onLeaveLoungeRoom() {
        exitHtmlFullscreen()
        isInAppLounge = false
        setDockedWatching(false)
        leftControlCol.visibility = View.GONE
        try {
            webView.evaluateJavascript(
                "document.querySelectorAll('video,audio').forEach(m=>{try{m.pause();}catch(e){}});",
                null
            )
        } catch (_: Throwable) {}
        webView.onPause()
    }

    fun handleBack(): Boolean {
        if (isHtmlFullscreenActive()) {
            exitHtmlFullscreen()
            return true
        }
        if (isInAppLounge && isDockedWatching) {
            if (webView.canGoBack()) {
                webView.goBack()
            } else {
                setDockedWatching(false)
            }
            return true
        }
        return false
    }

    fun release() {
        uiHandler.removeCallbacksAndMessages(null)
        exitHtmlFullscreen()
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
            setPadding(dp(7), 0, dp(7), 0)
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
