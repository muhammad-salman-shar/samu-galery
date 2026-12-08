package com.neurasamu.build.galery

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import kotlin.math.min

class AppLoungeOverlay(
    private val context: Context,
    private val onAppChanged: (WebAppEntry) -> Unit,
    private val onExitInteractive: () -> Unit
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
    var isInteractiveOpen: Boolean = false
        private set

    private val webContainer: FrameLayout
    private val webView: WebView
    private val titleText: TextView
    private val ratioBtn: TextView
    private val loadingBar: ProgressBar
    private var hasLoadedInitialUrl = false

    init {
        setBackgroundColor(0xEE07080E.toInt())
        // Keep offscreen at alpha=0 when not in interactive mode so WebView still renders frames for 3D wall preview!
        alpha = 0f
        translationX = 10000f
        isClickable = false
        isFocusable = false

        val mainCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        // Top Interactive App Control Bar
        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xFF121522.toInt(), 0x7700E5FF.toInt(), dp(14).toFloat())
            setPadding(dp(10), dp(6), dp(8), dp(6))
        }

        val exitBtn = makeBtn("← Exit Screen", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { exitInteractiveMode() }
        }
        titleText = TextView(context).apply {
            text = activeApp.name
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), 0, dp(8), 0)
        }
        val backWebBtn = makeBtn("◀", 0xAA222638.toInt(), Color.WHITE).apply {
            setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        }
        val fwdWebBtn = makeBtn("▶", 0xAA222638.toInt(), Color.WHITE).apply {
            setOnClickListener { if (webView.canGoForward()) webView.goForward() }
        }
        val reloadBtn = makeBtn("↻", 0xAA222638.toInt(), Color.WHITE).apply {
            setOnClickListener { webView.reload() }
        }
        ratioBtn = makeBtn("16:9 Wide", 0xAA222638.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener { toggleScreenRatio() }
        }

        topBar.addView(exitBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)))
        topBar.addView(titleText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(backWebBtn, LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(4) })
        topBar.addView(fwdWebBtn, LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(4) })
        topBar.addView(reloadBtn, LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginEnd = dp(4) })
        topBar.addView(ratioBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)))
        mainCol.addView(topBar)

        loadingBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
        }
        mainCol.addView(loadingBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)).apply {
            topMargin = dp(4)
        })

        // Framed App Viewport (supports full swipe, pinch-to-zoom, long-press hold, click & keyboard!)
        webContainer = FrameLayout(context).apply {
            background = makePillBg(0xFF000000.toInt(), 0x8800E5FF.toInt(), dp(12).toFloat())
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        webView = createConfiguredWebView()
        webContainer.addView(
            webView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        val stageHolder = FrameLayout(context)
        stageHolder.addView(
            webContainer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )
        mainCol.addView(stageHolder, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(6)
        })

        addView(mainCol, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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
            }
        }
    }

    fun launchApp(app: WebAppEntry, openInteractive: Boolean) {
        activeApp = app
        titleText.text = app.name
        isPortraitScreen = app.preferPortrait
        updateViewportAspect()
        hasLoadedInitialUrl = true
        webView.onResume()
        webView.loadUrl(app.url)
        onAppChanged(app)
        if (openInteractive) {
            enterInteractiveMode()
        }
    }

    fun promptCustomUrl(openInteractive: Boolean) {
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
                if (!raw.startsWith("http://") && !raw.startsWith("https://")) {
                    raw = "https://$raw"
                }
                val label = raw.removePrefix("https://").removePrefix("http://").removePrefix("www.")
                    .substringBefore('/').take(18).ifEmpty { "Web App" }
                launchApp(WebAppEntry(label, "WEB", raw, 0xFF00E5FF.toInt(), preferPortrait = false), openInteractive)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun enterInteractiveMode() {
        if (!hasLoadedInitialUrl) {
            launchApp(activeApp, openInteractive = false)
        }
        webView.onResume()
        isInteractiveOpen = true
        alpha = 1f
        translationX = 0f
        isClickable = true
        isFocusable = true
        updateViewportAspect()
        webView.requestFocus()
    }

    fun exitInteractiveMode() {
        isInteractiveOpen = false
        alpha = 0f
        translationX = 10000f
        isClickable = false
        isFocusable = false
        onExitInteractive()
    }

    fun toggleScreenRatio() {
        isPortraitScreen = !isPortraitScreen
        updateViewportAspect()
        onAppChanged(activeApp)
        Toast.makeText(
            context,
            if (isPortraitScreen) "Screen: Portrait (9:16)" else "Screen: Widescreen (16:9)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun updateViewportAspect() {
        ratioBtn.text = if (isPortraitScreen) "9:16 Tall" else "16:9 Wide"
        post {
            val parentW = (webContainer.parent as? View)?.width ?: resources.displayMetrics.widthPixels
            val parentH = (webContainer.parent as? View)?.height ?: resources.displayMetrics.heightPixels
            if (parentW <= 0 || parentH <= 0) return@post
            val lp = webContainer.layoutParams as LayoutParams
            if (isPortraitScreen) {
                val targetW = min(parentW, (parentH * 0.56f).toInt().coerceAtLeast(dp(220)))
                lp.width = targetW
                lp.height = parentH
            } else {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            lp.gravity = Gravity.CENTER
            webContainer.layoutParams = lp
        }
    }

    // Captures a lightweight live preview bitmap for the 3D wall screen inside App Lounge!
    fun captureWallPreviewBitmap(targetW: Int = 512, targetH: Int = 288): Bitmap? {
        if (!hasLoadedInitialUrl) return null
        val vw = webView.width
        val vh = webView.height
        if (vw <= 10 || vh <= 10) return null
        return try {
            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(targetW.toFloat() / vw.toFloat(), targetH.toFloat() / vh.toFloat())
            webView.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    fun onEnterLoungeRoom() {
        if (!hasLoadedInitialUrl) {
            launchApp(activeApp, openInteractive = false)
        } else {
            webView.onResume()
        }
    }

    fun onLeaveLoungeRoom() {
        if (isInteractiveOpen) exitInteractiveMode()
        // Pause active web video/audio cleanly when walking out of App Lounge
        try {
            webView.evaluateJavascript(
                "document.querySelectorAll('video,audio').forEach(m=>{try{m.pause();}catch(e){}});",
                null
            )
        } catch (_: Throwable) {}
        webView.onPause()
    }

    fun handleBack(): Boolean {
        if (!isInteractiveOpen) return false
        if (webView.canGoBack()) {
            webView.goBack()
        } else {
            exitInteractiveMode()
        }
        return true
    }

    fun release() {
        try {
            webView.stopLoading()
            webView.destroy()
        } catch (_: Throwable) {}
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = makePillBg(bg, 0x5500E5FF.toInt(), dp(14).toFloat())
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
