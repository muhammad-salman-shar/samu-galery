package com.neurasamu.build.galery

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class FullscreenVideoOverlay(
    private val activity: Activity,
    private val onAttachSurface: (Surface) -> Unit,
    private val onExitFullscreen: () -> Unit,
    private val onTogglePlayPause: () -> Unit,
    private val onSeekDelta: (Long) -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onSwitchVideo: (Int) -> Unit,
    private val onSpeedChanged: (Float) -> Unit,
    private val getCurrentPosMs: () -> Long,
    private val getDurationMs: () -> Long,
    private val isVideoPlaying: () -> Boolean
) : FrameLayout(activity) {

    private enum class GestureMode { NONE, LEFT_VOLUME, RIGHT_BRIGHTNESS, HOLD_SCRUB }

    private val handler = Handler(Looper.getMainLooper())
    private val audioManager = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val textureView: TextureView
    private var fsSurface: Surface? = null
    private var videoW = 16
    private var videoH = 9

    private val controlsLayer: FrameLayout
    private val titleText: TextView
    private val playPauseBtn: TextView
    private val timeCurText: TextView
    private val timeDurText: TextView
    private val timelineSeek: SeekBar
    private val speedValueText: TextView
    private val speedSeek: SeekBar
    private val gestureHudPill: TextView

    private val speedSteps = floatArrayOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
    private var controlsVisible = true
    private var userSeekingBar = false

    // Gesture tracking
    private var gestureMode = GestureMode.NONE
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var lastTapTime = 0L
    private var startVolume = 0
    private var maxVolume = 15
    private var startBrightness = 0.6f
    private var scrubStartPosMs = 0L
    private var scrubTargetMs = 0L

    private val hideControlsRunnable = Runnable { setControlsVisible(false) }
    private val hideGesturePillRunnable = Runnable { gestureHudPill.visibility = View.GONE }
    private val singleTapRunnable = Runnable { setControlsVisible(!controlsVisible) }
    private val longPressRunnable = Runnable {
        if (gestureMode == GestureMode.NONE) {
            gestureMode = GestureMode.HOLD_SCRUB
            scrubStartPosMs = getCurrentPosMs()
            scrubTargetMs = scrubStartPosMs
            showGesturePill("⟷ Slide left / right to scrub")
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        isClickable = true
        isFocusable = true

        textureView = TextureView(activity).apply {
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    fsSurface?.release()
                    val s = Surface(st)
                    fsSurface = s
                    if (this@FullscreenVideoOverlay.visibility == View.VISIBLE) {
                        onAttachSurface(s)
                    }
                    layoutVideoSurface()
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {
                    layoutVideoSurface()
                }
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    fsSurface?.release()
                    fsSurface = null
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        addView(
            textureView,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )

        // Transparent gesture catcher covering the video
        val gestureLayer = View(activity)
        setupGestures(gestureLayer)
        addView(
            gestureLayer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Center floating indicator pill (Volume / Brightness / Double-Tap Seek / Scrubbing)
        gestureHudPill = TextView(activity).apply {
            visibility = View.GONE
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = makePillBg(0xCC0D0E16.toInt(), 0x88D8AB5C.toInt(), dp(22).toFloat())
        }
        addView(
            gestureHudPill,
            LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )

        // Controls HUD Layer (auto-hides & toggles on tap)
        controlsLayer = FrameLayout(activity)
        addView(
            controlsLayer,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // Top Bar: Top-left Cross (✕) + Video Title
        val topBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0x9906070C.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val closeBtn = makeBtn("✕", 0xCC1E202C.toInt(), Color.WHITE).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { close() }
        }
        titleText = TextView(activity).apply {
            text = "Video"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(8), 0)
        }
        topBar.addView(closeBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        topBar.addView(titleText, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        controlsLayer.addView(
            topBar,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )

        // Bottom Controls Bar: Timeline + Play/Pause/-10/+10/Prev/Next + Speed Slider
        val bottomBar = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xB806070C.toInt())
            setPadding(dp(14), dp(10), dp(14), dp(14))
        }

        // Timeline row
        val timeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeCurText = TextView(activity).apply {
            text = "0:00"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        timelineSeek = SeekBar(activity).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = getDurationMs()
                        if (dur > 0) {
                            val target = (dur * progress) / 1000L
                            timeCurText.text = formatTime(target)
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    userSeekingBar = true
                    handler.removeCallbacks(hideControlsRunnable)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    userSeekingBar = false
                    val dur = getDurationMs()
                    if (dur > 0) {
                        onSeekTo((dur * (sb?.progress ?: 0)) / 1000L)
                    }
                    scheduleAutoHide()
                }
            })
        }
        timeDurText = TextView(activity).apply {
            text = "0:00"
            setTextColor(Color.parseColor("#CFC8BA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        timeRow.addView(timeCurText, LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        timeRow.addView(timelineSeek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(timeDurText, LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        bottomBar.addView(timeRow)

        // Buttons + Speed slider row
        val actionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }

        val prevBtn = makeBtn("Prev", 0xAA232536.toInt(), Color.WHITE).apply {
            setOnClickListener { onSwitchVideo(-1); scheduleAutoHide() }
        }
        val back10Btn = makeBtn("-10s", 0xAA232536.toInt(), Color.WHITE).apply {
            setOnClickListener { onSeekDelta(-10_000L); showGesturePill("« 10s"); scheduleAutoHide() }
        }
        playPauseBtn = makeBtn("Pause", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { onTogglePlayPause(); scheduleAutoHide() }
        }
        val fwd10Btn = makeBtn("+10s", 0xAA232536.toInt(), Color.WHITE).apply {
            setOnClickListener { onSeekDelta(10_000L); showGesturePill("10s »"); scheduleAutoHide() }
        }
        val nextBtn = makeBtn("Next", 0xAA232536.toInt(), Color.WHITE).apply {
            setOnClickListener { onSwitchVideo(1); scheduleAutoHide() }
        }

        actionRow.addView(prevBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(5) })
        actionRow.addView(back10Btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(5) })
        actionRow.addView(playPauseBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(5) })
        actionRow.addView(fwd10Btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(5) })
        actionRow.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginEnd = dp(10) })

        // Speed slider section
        speedValueText = TextView(activity).apply {
            text = "1.0x"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
        }
        speedSeek = SeekBar(activity).apply {
            max = speedSteps.lastIndex
            progress = 3 // 1.0x
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val spd = speedSteps[progress.coerceIn(0, speedSteps.lastIndex)]
                    speedValueText.text = "${spd}x"
                    if (fromUser) {
                        onSpeedChanged(spd)
                        showGesturePill("Speed: ${spd}x")
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {
                    handler.removeCallbacks(hideControlsRunnable)
                }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    scheduleAutoHide()
                }
            })
        }
        actionRow.addView(speedValueText, LinearLayout.LayoutParams(dp(38), ViewGroup.LayoutParams.WRAP_CONTENT))
        actionRow.addView(speedSeek, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        bottomBar.addView(actionRow)
        controlsLayer.addView(
            bottomBar,
            LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )
    }

    private fun setupGestures(target: View) {
        val slop = dp(14).toFloat()
        target.setOnTouchListener { v, event ->
            val vw = max(1, v.width).toFloat()
            val vh = max(1, v.height).toFloat()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gestureMode = GestureMode.NONE
                    downX = event.x
                    downY = event.y
                    downTime = System.currentTimeMillis()
                    maxVolume = max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                    startVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    val curBr = activity.window.attributes.screenBrightness
                    startBrightness = if (curBr < 0f) 0.55f else curBr
                    handler.removeCallbacks(longPressRunnable)
                    handler.postDelayed(longPressRunnable, 260L)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX
                    val dy = event.y - downY

                    if (gestureMode == GestureMode.NONE && (abs(dx) > slop || abs(dy) > slop)) {
                        handler.removeCallbacks(longPressRunnable)
                        if (abs(dy) > abs(dx)) {
                            gestureMode = if (downX < vw * 0.5f) GestureMode.LEFT_VOLUME else GestureMode.RIGHT_BRIGHTNESS
                        }
                    }

                    when (gestureMode) {
                        GestureMode.LEFT_VOLUME -> {
                            val deltaRatio = (-dy) / (vh * 0.65f)
                            val newVol = (startVolume + (deltaRatio * maxVolume)).toInt().coerceIn(0, maxVolume)
                            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, newVol, 0)
                            val pct = (newVol * 100) / maxVolume
                            showGesturePill("Volume: $pct%")
                        }
                        GestureMode.RIGHT_BRIGHTNESS -> {
                            val deltaRatio = (-dy) / (vh * 0.65f)
                            val newBr = (startBrightness + deltaRatio).coerceIn(0.05f, 1.0f)
                            val lp = activity.window.attributes
                            lp.screenBrightness = newBr
                            activity.window.attributes = lp
                            showGesturePill("Brightness: ${(newBr * 100).toInt()}%")
                        }
                        GestureMode.HOLD_SCRUB -> {
                            val dur = getDurationMs()
                            if (dur > 0L) {
                                val rangeMs = min(max(dur, 30_000L), 180_000L)
                                val deltaMs = ((dx / vw) * rangeMs).toLong()
                                scrubTargetMs = (scrubStartPosMs + deltaMs).coerceIn(0L, dur)
                                onSeekTo(scrubTargetMs)
                                val sign = if (deltaMs >= 0) "+" else "-"
                                val sec = abs(deltaMs) / 1000L
                                showGesturePill("${formatTime(scrubTargetMs)}  ($sign${sec}s)")
                            }
                        }
                        GestureMode.NONE -> {}
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    val wasGesture = gestureMode != GestureMode.NONE
                    gestureMode = GestureMode.NONE
                    if (!wasGesture && event.actionMasked == MotionEvent.ACTION_UP) {
                        val now = System.currentTimeMillis()
                        if (now - lastTapTime < 260L) {
                            handler.removeCallbacks(singleTapRunnable)
                            lastTapTime = 0L
                            handleDoubleTap(downX, vw)
                        } else {
                            lastTapTime = now
                            handler.removeCallbacks(singleTapRunnable)
                            handler.postDelayed(singleTapRunnable, 240L)
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun handleDoubleTap(x: Float, vw: Float) {
        when {
            x < vw * 0.35f -> {
                onSeekDelta(-10_000L)
                showGesturePill("« 10s")
            }
            x > vw * 0.65f -> {
                onSeekDelta(10_000L)
                showGesturePill("10s »")
            }
            else -> {
                onTogglePlayPause()
                val nowPlaying = isVideoPlaying()
                showGesturePill(if (nowPlaying) "▶ Play" else "❚❚ Pause")
            }
        }
    }

    fun open(title: String, w: Int, h: Int) {
        videoW = max(1, w)
        videoH = max(1, h)
        titleText.text = title
        visibility = View.VISIBLE
        setControlsVisible(true)
        layoutVideoSurface()
        if (textureView.isAvailable) {
            if (fsSurface == null || fsSurface?.isValid != true) {
                fsSurface?.release()
                fsSurface = Surface(textureView.surfaceTexture)
            }
            fsSurface?.let { onAttachSurface(it) }
        }
    }

    fun close() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.removeCallbacks(longPressRunnable)
        handler.removeCallbacks(singleTapRunnable)
        visibility = View.GONE
        // Restore normal system brightness
        val lp = activity.window.attributes
        lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        activity.window.attributes = lp
        onExitFullscreen()
    }

    fun updateVideoInfo(title: String, w: Int, h: Int) {
        titleText.text = title
        if (w > 0 && h > 0) {
            videoW = w
            videoH = h
            layoutVideoSurface()
        }
    }

    fun updatePlaybackState(playing: Boolean, posMs: Long, durMs: Long) {
        playPauseBtn.text = if (playing) "Pause" else "Play"
        if (!userSeekingBar && durMs > 0L) {
            timeCurText.text = formatTime(posMs)
            timeDurText.text = formatTime(durMs)
            timelineSeek.progress = ((posMs * 1000L) / durMs).toInt().coerceIn(0, 1000)
        }
    }

    private fun layoutVideoSurface() {
        post {
            val cw = width
            val ch = height
            if (cw <= 0 || ch <= 0) return@post
            val videoAspect = videoW.toFloat() / max(1, videoH).toFloat()
            val containerAspect = cw.toFloat() / ch.toFloat()
            val tw: Int
            val th: Int
            if (videoAspect >= containerAspect) {
                tw = cw
                th = (cw / videoAspect).toInt().coerceIn(1, ch)
            } else {
                th = ch
                tw = (ch * videoAspect).toInt().coerceIn(1, cw)
            }
            val lp = textureView.layoutParams as LayoutParams
            if (lp.width != tw || lp.height != th) {
                lp.width = tw
                lp.height = th
                lp.gravity = Gravity.CENTER
                textureView.layoutParams = lp
            }
        }
    }

    private fun setControlsVisible(show: Boolean) {
        controlsVisible = show
        controlsLayer.visibility = if (show) View.VISIBLE else View.GONE
        if (show) scheduleAutoHide() else handler.removeCallbacks(hideControlsRunnable)
    }

    private fun scheduleAutoHide() {
        handler.removeCallbacks(hideControlsRunnable)
        handler.postDelayed(hideControlsRunnable, 3600L)
    }

    private fun showGesturePill(msg: String) {
        gestureHudPill.text = msg
        gestureHudPill.visibility = View.VISIBLE
        handler.removeCallbacks(hideGesturePillRunnable)
        handler.postDelayed(hideGesturePillRunnable, 900L)
    }

    private fun formatTime(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val m = total / 60L
        val s = total % 60L
        return String.format("%d:%02d", m, s)
    }

    private fun makeBtn(label: String, bg: Int, fg: Int): TextView {
        return TextView(activity).apply {
            text = label
            setTextColor(fg)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            setPadding(dp(11), 0, dp(11), 0)
            background = makePillBg(bg, 0x55D8AB5C.toInt(), dp(16).toFloat())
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
