package com.neurasamu.build.galery

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class MainActivity : AppCompatActivity() {

    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GalleryRenderer

    // Top HUD & clean-screen toggle
    private lateinit var topHudWrapper: LinearLayout
    private lateinit var hudRestoreBtn: TextView
    private lateinit var roomTitleText: TextView
    private lateinit var roomSubText: TextView
    private lateinit var fpsBtn: TextView
    private lateinit var dayBtn: TextView
    private lateinit var windowBtn: TextView
    private lateinit var hideHudBtn: TextView
    private lateinit var permBtn: TextView

    private lateinit var tabLobby: TextView
    private lateinit var tabPhotos: TextView
    private lateinit var tabVideos: TextView

    private lateinit var crosshairRing: View
    private lateinit var actionPill: TextView

    // Cinema media + volume deck
    private lateinit var cinemaControls: LinearLayout
    private lateinit var cinemaTitleText: TextView
    private lateinit var cinemaPlayBtn: TextView
    private lateinit var muteBtn: TextView
    private lateinit var volumeSeek: SeekBar
    private lateinit var volumePctText: TextView

    // Compact 4x4 Media Picker Window
    private lateinit var mediaWindowPanel: LinearLayout
    private lateinit var mediaWindowTitle: TextView
    private lateinit var mediaWindowRows: LinearLayout
    private lateinit var mediaWindowScroll: ScrollView
    private var mediaWindowOpen = false
    private var mediaWindowRenderedCount = 0
    private val thumbCache = object : LruCache<Long, Bitmap>(80) {}

    // High-res Photo Lightbox
    private lateinit var lightboxOverlay: FrameLayout
    private lateinit var lightboxImage: ImageView
    private lateinit var lightboxTitle: TextView
    private lateinit var lightboxMeta: TextView
    private var lightboxIndex = -1
    private var lightboxBitmap: Bitmap? = null

    // Media & Player state
    private var photos: List<MediaItem> = MediaRepository.createProceduralGallery()
    private var videos: List<MediaItem> = emptyList()
    private var currentVideoIndex = 0
    private var exoPlayer: ExoPlayer? = null
    private var videoSurface: Surface? = null

    // Spatial sound + user volume
    private var userVolume = 0.85f
    private var isMuted = false
    private var spatialAudioFactor = 0.25f

    // UI & Engine state
    private var isDayMode = false
    private var isHudVisible = true
    private var fpsTarget = FpsTarget.AUTO
    private var lastMeasuredFps = 60
    private var deviceRefreshRate = 60
    private var currentTarget = TargetInfo()

    // Multi-touch: invisible adaptive left-side joystick + right-side 360 look
    private var joyPointerId = MotionEvent.INVALID_POINTER_ID
    private var joyOriginX = 0f
    private var joyOriginY = 0f

    private var lookPointerId = MotionEvent.INVALID_POINTER_ID
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var touchMoved = 0f
    private var touchDownTime = 0L

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        loadDeviceMedia()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupImmersiveWindow()
        deviceRefreshRate = detectDisplayRefreshRate()

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0B0C11"))
        }

        // 1. Native OpenGL ES 3D Viewport
        glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
        }

        renderer = GalleryRenderer(
            context = this,
            onFpsUpdate = { fps ->
                lastMeasuredFps = fps
                runOnUiThread { updateFpsLabel() }
            },
            onTargetChanged = { target ->
                currentTarget = target
                runOnUiThread { updateTargetHud(target) }
            },
            onRoomChanged = { room ->
                runOnUiThread { onRoomEntered(room) }
            },
            onCinemaAudioFactor = { factor ->
                spatialAudioFactor = factor
                runOnUiThread { applyEffectiveVolume() }
            },
            onVideoSurfaceReady = { surface ->
                runOnUiThread { attachVideoSurface(surface) }
            }
        )
        renderer.setFpsTarget(fpsTarget, deviceRefreshRate)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        setupMultiTouchControls(glView)

        root.addView(
            glView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 2. Minimalist Hideable HUD + 4x4 Compact Media Window
        buildHud(root)
        buildMediaWindow(root)

        // 3. High-Res Lightbox Overlay
        buildLightbox(root)

        setContentView(root)
        initExoPlayer()
        updateRoomTabs(RoomType.LOBBY)
        requestOrLoadMedia()
    }

    private fun setupImmersiveWindow() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    @Suppress("DEPRECATION")
    private fun detectDisplayRefreshRate(): Int {
        return try {
            val rate = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display?.refreshRate ?: 60f
            } else {
                windowManager.defaultDisplay?.refreshRate ?: 60f
            }
            rate.toInt().coerceIn(30, 120)
        } catch (_: Throwable) {
            60
        }
    }

    // Invisible Adaptive Left-Side Joystick + Right-Side 360 Look (true multi-touch!)
    private fun setupMultiTouchControls(view: View) {
        val joyMaxRadius = dp(58).toFloat()
        view.setOnTouchListener { v, event ->
            if (lightboxOverlay.visibility == View.VISIBLE) return@setOnTouchListener false
            if (mediaWindowOpen && event.actionMasked == MotionEvent.ACTION_DOWN) {
                closeMediaWindow()
                return@setOnTouchListener true
            }

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val idx = event.actionIndex
                    val pid = event.getPointerId(idx)
                    val px = event.getX(idx)
                    val py = event.getY(idx)
                    val isLeftZone = px < v.width * 0.45f

                    if (isLeftZone && joyPointerId == MotionEvent.INVALID_POINTER_ID) {
                        joyPointerId = pid
                        joyOriginX = px
                        joyOriginY = py
                        renderer.setJoystick(0f, 0f)
                    } else if (lookPointerId == MotionEvent.INVALID_POINTER_ID) {
                        lookPointerId = pid
                        lastTouchX = px
                        lastTouchY = py
                        touchMoved = 0f
                        touchDownTime = System.currentTimeMillis()
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (joyPointerId != MotionEvent.INVALID_POINTER_ID) {
                        val jIdx = event.findPointerIndex(joyPointerId)
                        if (jIdx >= 0) {
                            val dx = event.getX(jIdx) - joyOriginX
                            val dy = event.getY(jIdx) - joyOriginY
                            val dist = hypot(dx, dy)
                            val scale = if (dist > joyMaxRadius && dist > 1f) joyMaxRadius / dist else 1f
                            val nx = (dx * scale) / joyMaxRadius
                            val ny = (dy * scale) / joyMaxRadius
                            renderer.setJoystick(nx, -ny)
                        }
                    }
                    if (lookPointerId != MotionEvent.INVALID_POINTER_ID) {
                        val lIdx = event.findPointerIndex(lookPointerId)
                        if (lIdx >= 0) {
                            val nx = event.getX(lIdx)
                            val ny = event.getY(lIdx)
                            val dx = nx - lastTouchX
                            val dy = ny - lastTouchY
                            lastTouchX = nx
                            lastTouchY = ny
                            touchMoved += abs(dx) + abs(dy)
                            renderer.addLookDelta(dx, dy)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_POINTER_UP -> {
                    val idx = event.actionIndex
                    val pid = event.getPointerId(idx)
                    if (pid == joyPointerId) {
                        joyPointerId = MotionEvent.INVALID_POINTER_ID
                        renderer.setJoystick(0f, 0f)
                    } else if (pid == lookPointerId) {
                        lookPointerId = MotionEvent.INVALID_POINTER_ID
                        val dt = System.currentTimeMillis() - touchDownTime
                        if (touchMoved < dp(12) && dt < 280L) {
                            handleTargetAction()
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasLook = lookPointerId != MotionEvent.INVALID_POINTER_ID
                    val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                    joyPointerId = MotionEvent.INVALID_POINTER_ID
                    lookPointerId = MotionEvent.INVALID_POINTER_ID
                    renderer.setJoystick(0f, 0f)
                    if (!isCancel && wasLook) {
                        val dt = System.currentTimeMillis() - touchDownTime
                        if (touchMoved < dp(12) && dt < 280L) {
                            handleTargetAction()
                        }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun buildHud(root: FrameLayout) {
        topHudWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(6))
        }

        // Row 1: Top Glass Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xB811131C.toInt(), 0x55D8AB5C.toInt(), dp(16).toFloat())
            setPadding(dp(14), dp(7), dp(8), dp(7))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        roomTitleText = TextView(this).apply {
            text = "SaMu Gallery"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        roomSubText = TextView(this).apply {
            text = RoomType.LOBBY.title
            setTextColor(Color.parseColor("#D8AB5C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        }
        titleCol.addView(roomTitleText)
        titleCol.addView(roomSubText)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        permBtn = makeChipButton("Allow", 0xFFD8AB5C.toInt(), 0xFF1A140A.toInt()).apply {
            visibility = View.GONE
            setOnClickListener { requestMediaPermissions() }
        }
        topBar.addView(permBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply {
            marginEnd = dp(5)
        })

        fpsBtn = makeChipButton("60 FPS", 0x991E2130.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener {
                fpsTarget = fpsTarget.next()
                renderer.setFpsTarget(fpsTarget, deviceRefreshRate)
                updateFpsLabel()
                Toast.makeText(
                    this@MainActivity,
                    "FPS Target: ${fpsTarget.label} (Max ${deviceRefreshRate}Hz)",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        topBar.addView(fpsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply {
            marginEnd = dp(5)
        })

        dayBtn = makeChipButton("Night", 0x991E2130.toInt(), Color.parseColor("#F4EFE4")).apply {
            setOnClickListener {
                isDayMode = !isDayMode
                renderer.setDayMode(isDayMode)
                text = if (isDayMode) "Day" else "Night"
            }
        }
        topBar.addView(dayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply {
            marginEnd = dp(5)
        })

        // Top-right Window button (shown in Photos Gallery & Cinema Room)
        windowBtn = makeChipButton("Window", 0xE6D8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setOnClickListener { toggleMediaWindow() }
        }
        topBar.addView(windowBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply {
            marginEnd = dp(5)
        })

        // Hide UI button for completely clean screen
        hideHudBtn = makeChipButton("Hide", 0x991E2130.toInt(), Color.parseColor("#CFC8BA")).apply {
            setOnClickListener { setHudVisible(false) }
        }
        topBar.addView(hideHudBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)))

        topHudWrapper.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Row 2: Quick Room Teleport Dock
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(7), 0, 0)
        }
        tabLobby = makeChipButton("Lobby", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { glView.queueEvent { renderer.teleportToRoom(RoomType.LOBBY) } }
        }
        tabPhotos = makeChipButton("Photos", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { glView.queueEvent { renderer.teleportToRoom(RoomType.PHOTOS) } }
        }
        tabVideos = makeChipButton("Cinema Room", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { glView.queueEvent { renderer.teleportToRoom(RoomType.VIDEOS) } }
        }
        for (tab in listOf(tabLobby, tabPhotos, tabVideos)) {
            dock.addView(tab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        topHudWrapper.addView(dock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(
            topHudWrapper,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )

        // Subtle tiny Show UI pill when HUD is hidden
        hudRestoreBtn = makeChipButton("UI", 0x6611131C.toInt(), Color.parseColor("#E8D6B3")).apply {
            visibility = View.GONE
            setOnClickListener { setHudVisible(true) }
        }
        root.addView(
            hudRestoreBtn,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(12)
                marginEnd = dp(12)
            }
        )

        // Minimal Center Crosshair Dot/Ring
        crosshairRing = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.argb(145, 240, 201, 135))
            }
        }
        root.addView(
            crosshairRing,
            FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
        )

        // Bottom-center Contextual Action Pill (Open/Close Gate, Sit/Stand Sofa, Inspect Photo, Play/Pause)
        actionPill = makeChipButton("Open Gate", 0xE8D8AB5C.toInt(), Color.parseColor("#181208")).apply {
            visibility = View.GONE
            setPadding(dp(20), 0, dp(20), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { handleTargetAction() }
        }
        root.addView(
            actionPill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(20)
            }
        )

        // Bottom-right Cinema Controls + Volume Deck
        cinemaControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            visibility = View.GONE
            background = makePillBg(0xC811131C.toInt(), 0x669D6BFF.toInt(), dp(14).toFloat())
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        cinemaTitleText = TextView(this).apply {
            text = "No videos found"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(210)
        }
        cinemaControls.addView(cinemaTitleText)

        // Playback Row
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(5))
        }
        val prevBtn = makeChipButton("Prev", 0xAA262238.toInt(), Color.WHITE).apply {
            setOnClickListener { switchCinemaVideo(-1) }
        }
        cinemaPlayBtn = makeChipButton("Play", 0xFF9D6BFF.toInt(), Color.parseColor("#0D0916")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { toggleCinemaPlayback() }
        }
        val nextBtn = makeChipButton("Next", 0xAA262238.toInt(), Color.WHITE).apply {
            setOnClickListener { switchCinemaVideo(1) }
        }
        muteBtn = makeChipButton("Vol", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener {
                isMuted = !isMuted
                text = if (isMuted) "Muted" else "Vol"
                applyEffectiveVolume()
            }
        }
        btnRow.addView(prevBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })
        btnRow.addView(cinemaPlayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })
        btnRow.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })
        btnRow.addView(muteBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)))
        cinemaControls.addView(btnRow)

        // Volume Slider Row
        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        volumeSeek = SeekBar(this).apply {
            max = 100
            progress = (userVolume * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    userVolume = progress / 100f
                    if (progress > 0 && isMuted) {
                        isMuted = false
                        muteBtn.text = "Vol"
                    }
                    volumePctText.text = "$progress%"
                    applyEffectiveVolume()
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        volumePctText = TextView(this).apply {
            text = "${(userVolume * 100).toInt()}%"
            setTextColor(Color.parseColor("#D8AB5C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.END
        }
        volRow.addView(volumeSeek, LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT))
        volRow.addView(volumePctText, LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
        cinemaControls.addView(volRow)

        root.addView(
            cinemaControls,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(14)
                bottomMargin = dp(16)
            }
        )
    }

    // Compact 4x4 Floating Media Picker Window (Photos Jump & Cinema Video Picker)
    private fun buildMediaWindow(root: FrameLayout) {
        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val panelW = min(dp(348), (screenW * 0.66f).toInt())
        val panelH = min(dp(360), (screenH * 0.72f).toInt())

        mediaWindowPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            background = makePillBg(0xEB10121B.toInt(), 0x88D8AB5C.toInt(), dp(16).toFloat())
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(2), dp(8))
        }
        mediaWindowTitle = TextView(this).apply {
            text = "Media Window"
            setTextColor(Color.parseColor("#F0C987"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        val closeWinBtn = makeChipButton("Close", 0xAA262238.toInt(), Color.WHITE).apply {
            setOnClickListener { closeMediaWindow() }
        }
        header.addView(mediaWindowTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(closeWinBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)))
        mediaWindowPanel.addView(header)

        mediaWindowScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = true
        }
        mediaWindowRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        mediaWindowScroll.addView(
            mediaWindowRows,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        mediaWindowPanel.addView(
            mediaWindowScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        root.addView(
            mediaWindowPanel,
            FrameLayout.LayoutParams(panelW, panelH, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(60)
                marginEnd = dp(12)
            }
        )
    }

    private fun toggleMediaWindow() {
        if (mediaWindowOpen) {
            closeMediaWindow()
        } else {
            openMediaWindow()
        }
    }

    private fun openMediaWindow() {
        val room = renderer.currentRoom
        if (room != RoomType.PHOTOS && room != RoomType.VIDEOS) return
        mediaWindowOpen = true
        mediaWindowPanel.visibility = View.VISIBLE
        mediaWindowRenderedCount = 0
        mediaWindowRows.removeAllViews()
        mediaWindowScroll.scrollTo(0, 0)

        val isVideos = room == RoomType.VIDEOS
        val items = if (isVideos) videos else photos
        mediaWindowTitle.text = if (isVideos) {
            "Cinema Picker (${items.size})"
        } else {
            "Photos Jump (${items.size})"
        }

        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = if (isVideos) "No videos found on device" else "No photos found"
                setTextColor(Color.parseColor("#B8B0A0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(28), dp(12), dp(28))
            }
            mediaWindowRows.addView(empty)
            return
        }

        appendMediaWindowBatch(items, isVideos, batchSize = 32)
    }

    private fun appendMediaWindowBatch(items: List<MediaItem>, isVideos: Boolean, batchSize: Int) {
        val start = mediaWindowRenderedCount
        val end = min(items.size, start + batchSize)
        if (start >= end) return

        // Remove previous "Load More" button if present
        val lastIdx = mediaWindowRows.childCount - 1
        if (lastIdx >= 0 && mediaWindowRows.getChildAt(lastIdx).tag == "LOAD_MORE") {
            mediaWindowRows.removeViewAt(lastIdx)
        }

        val cols = 4
        val panelW = mediaWindowPanel.layoutParams.width - dp(20)
        val cellSize = ((panelW - dp(6) * (cols - 1)) / cols).coerceIn(dp(56), dp(82))

        var i = start
        while (i < end) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(6))
            }
            for (c in 0 until cols) {
                val itemIdx = i + c
                if (itemIdx < end) {
                    val item = items[itemIdx]
                    val tile = createPickerTile(item, itemIdx, isVideos, cellSize)
                    row.addView(tile, LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                } else {
                    val spacer = View(this)
                    row.addView(spacer, LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                }
            }
            mediaWindowRows.addView(row)
            i += cols
        }
        mediaWindowRenderedCount = end

        if (mediaWindowRenderedCount < items.size) {
            val moreBtn = makeChipButton(
                "Load More (${items.size - mediaWindowRenderedCount} left)",
                0xAA262238.toInt(),
                Color.parseColor("#F0C987")
            ).apply {
                tag = "LOAD_MORE"
                setOnClickListener { appendMediaWindowBatch(items, isVideos, batchSize = 32) }
            }
            mediaWindowRows.addView(
                moreBtn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)).apply {
                    topMargin = dp(4)
                }
            )
        }
    }

    private fun createPickerTile(item: MediaItem, index: Int, isVideo: Boolean, cellSize: Int): FrameLayout {
        val isActive = isVideo && index == currentVideoIndex
        val frame = FrameLayout(this).apply {
            background = makePillBg(
                0xFF1A1C28.toInt(),
                if (isActive) 0xFF9D6BFF.toInt() else 0x55D8AB5C.toInt(),
                dp(8).toFloat()
            )
            setPadding(dp(2), dp(2), dp(2), dp(2))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                closeMediaWindow()
                if (isVideo) {
                    currentVideoIndex = index
                    prepareCinemaVideo(autoPlay = true)
                    Toast.makeText(this@MainActivity, "Playing: ${item.title}", Toast.LENGTH_SHORT).show()
                } else {
                    glView.queueEvent { renderer.teleportToPhoto(index) }
                    Toast.makeText(this@MainActivity, "Jumped to #${index + 1}: ${item.title}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        frame.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Index / duration subtle badge at bottom
        val badge = TextView(this).apply {
            text = if (isVideo && item.durationMs > 0L) formatDuration(item.durationMs) else "#${index + 1}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setBackgroundColor(0x9908090F.toInt())
            setPadding(dp(4), dp(1), dp(4), dp(1))
        }
        frame.addView(
            badge,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
        )

        val cached = thumbCache.get(item.id)
        if (cached != null && !cached.isRecycled) {
            img.setImageBitmap(cached)
        } else {
            val reqId = item.id
            img.tag = reqId
            lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    MediaRepository.decodeGridThumb(this@MainActivity, item, cellSize.coerceAtLeast(140))
                }
                if (bmp != null) {
                    thumbCache.put(reqId, bmp)
                    if (img.tag == reqId && mediaWindowOpen) {
                        img.setImageBitmap(bmp)
                    }
                }
            }
        }
        return frame
    }

    private fun closeMediaWindow() {
        mediaWindowOpen = false
        mediaWindowPanel.visibility = View.GONE
    }

    private fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return String.format("%d:%02d", m, s)
    }

    private fun setHudVisible(visible: Boolean) {
        isHudVisible = visible
        topHudWrapper.visibility = if (visible) View.VISIBLE else View.GONE
        hudRestoreBtn.visibility = if (visible) View.GONE else View.VISIBLE
        crosshairRing.visibility = if (visible) View.VISIBLE else View.GONE
        cinemaControls.visibility = if (visible && renderer.currentRoom == RoomType.VIDEOS) View.VISIBLE else View.GONE
        if (!visible) closeMediaWindow()
        updateTargetHud(currentTarget)
    }

    private fun buildLightbox(root: FrameLayout) {
        lightboxOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(236, 8, 9, 14))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        lightboxImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        container.addView(
            lightboxImage,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        lightboxTitle = TextView(this).apply {
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(2))
        }
        lightboxMeta = TextView(this).apply {
            setTextColor(Color.parseColor("#B8B0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
        }
        container.addView(lightboxTitle)
        container.addView(lightboxMeta)

        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        val prevBtn = makeChipButton("Previous", 0xAA202330.toInt(), Color.WHITE).apply {
            setOnClickListener { openLightbox((lightboxIndex - 1 + photos.size) % photos.size) }
        }
        val closeBtn = makeChipButton("Close", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { closeLightbox() }
        }
        val nextBtn = makeChipButton("Next", 0xAA202330.toInt(), Color.WHITE).apply {
            setOnClickListener { openLightbox((lightboxIndex + 1) % photos.size) }
        }
        navRow.addView(prevBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(10) })
        navRow.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(10) })
        navRow.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
        container.addView(navRow)

        lightboxOverlay.addView(
            container,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
        root.addView(
            lightboxOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
    }

    private fun openLightbox(index: Int) {
        if (photos.isEmpty() || index !in photos.indices) return
        lightboxIndex = index
        val item = photos[index]
        lightboxTitle.text = item.title
        lightboxMeta.text = "${item.width} × ${item.height}  ·  ${index + 1} / ${photos.size}"
        lightboxOverlay.visibility = View.VISIBLE

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                MediaRepository.decodeHighResImage(this@MainActivity, item, 1800)
            }
            if (lightboxOverlay.visibility == View.VISIBLE && lightboxIndex == index && bmp != null) {
                val old = lightboxBitmap
                lightboxBitmap = bmp
                lightboxImage.setImageBitmap(bmp)
                old?.recycle()
            } else {
                bmp?.recycle()
            }
        }
    }

    private fun closeLightbox() {
        lightboxOverlay.visibility = View.GONE
        lightboxImage.setImageDrawable(null)
        lightboxBitmap?.recycle()
        lightboxBitmap = null
        lightboxIndex = -1
    }

    private fun handleTargetAction() {
        when (currentTarget.type) {
            TargetType.PHOTO -> openLightbox(currentTarget.index)
            TargetType.GATE_CINEMA -> glView.queueEvent { renderer.toggleCinemaGate() }
            TargetType.GATE_PHOTOS -> glView.queueEvent { renderer.togglePhotosGate() }
            TargetType.SOFA_SIT -> glView.queueEvent { renderer.sitOnSofa() }
            TargetType.SOFA_STAND -> glView.queueEvent { renderer.standUpFromSofa() }
            TargetType.CINEMA_SCREEN -> toggleCinemaPlayback()
            TargetType.NONE -> {}
        }
    }

    private fun updateTargetHud(target: TargetInfo) {
        val hasTarget = target.type != TargetType.NONE
        val size = if (hasTarget) dp(24) else dp(14)
        val lp = crosshairRing.layoutParams as FrameLayout.LayoutParams
        if (lp.width != size) {
            lp.width = size
            lp.height = size
            crosshairRing.layoutParams = lp
        }

        // Keep essential physical prompts (Open/Close Gate, Sit/Stand) usable even in Clean mode
        val showPill = hasTarget && (
            isHudVisible ||
                target.type == TargetType.GATE_CINEMA ||
                target.type == TargetType.GATE_PHOTOS ||
                target.type == TargetType.SOFA_SIT ||
                target.type == TargetType.SOFA_STAND
            )

        if (showPill) {
            actionPill.text = when (target.type) {
                TargetType.PHOTO -> "Inspect: ${target.label}"
                TargetType.CINEMA_SCREEN -> if (exoPlayer?.isPlaying == true) "Pause Video" else "Play Video"
                else -> target.label
            }
            actionPill.visibility = View.VISIBLE
        } else {
            actionPill.visibility = View.GONE
        }
    }

    private fun onRoomEntered(room: RoomType) {
        roomSubText.text = room.title
        updateRoomTabs(room)
        closeMediaWindow()
        windowBtn.visibility = if (room == RoomType.PHOTOS || room == RoomType.VIDEOS) View.VISIBLE else View.GONE
        cinemaControls.visibility = if (isHudVisible && room == RoomType.VIDEOS) View.VISIBLE else View.GONE

        // Auto-start cinema video on first entry; keep playing in background when walking outside so real-life spatial audio works!
        if (room == RoomType.VIDEOS && videos.isNotEmpty()) {
            val player = exoPlayer
            if (player != null && player.playbackState == Player.STATE_IDLE) {
                prepareCinemaVideo(autoPlay = true)
            }
        }
    }

    private fun updateRoomTabs(active: RoomType) {
        val styleTab: (TextView, Boolean) -> Unit = { view, selected ->
            view.background = makePillBg(
                if (selected) 0xE6D8AB5C.toInt() else 0xAA141620.toInt(),
                if (selected) 0xFFF0C987.toInt() else 0x44D8AB5C.toInt(),
                dp(14).toFloat()
            )
            view.setTextColor(if (selected) Color.parseColor("#181208") else Color.parseColor("#E6DFD2"))
        }
        styleTab(tabLobby, active == RoomType.LOBBY)
        styleTab(tabPhotos, active == RoomType.PHOTOS)
        styleTab(tabVideos, active == RoomType.VIDEOS)
    }

    private fun updateFpsLabel() {
        fpsBtn.text = "$lastMeasuredFps FPS"
    }

    private fun applyEffectiveVolume() {
        val eff = if (isMuted) 0f else (userVolume * spatialAudioFactor).coerceIn(0f, 1f)
        exoPlayer?.volume = eff
    }

    private fun initExoPlayer() {
        val player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    cinemaPlayBtn.text = if (isPlaying) "Pause" else "Play"
                    renderer.setVideoPlaybackActive(isPlaying, currentVideoIndex)
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        val trueAspect = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) /
                            videoSize.height.toFloat()
                        renderer.setVideoAspectRatio(trueAspect)
                    }
                }
            })
        }
        exoPlayer = player
        applyEffectiveVolume()
        videoSurface?.let { player.setVideoSurface(it) }
    }

    private fun attachVideoSurface(surface: Surface) {
        videoSurface = surface
        exoPlayer?.setVideoSurface(surface)
    }

    private fun prepareCinemaVideo(autoPlay: Boolean) {
        if (videos.isEmpty()) {
            cinemaTitleText.text = "No videos on device"
            cinemaPlayBtn.text = "Play"
            renderer.setVideoPlaybackActive(false, 0)
            return
        }
        val item = videos[currentVideoIndex.coerceIn(0, videos.lastIndex)]
        cinemaTitleText.text = "${currentVideoIndex + 1}/${videos.size} · ${item.title}"
        renderer.setVideoAspectRatio(item.aspectRatio)
        val uri = item.uri ?: return
        val player = exoPlayer ?: return
        player.setMediaItem(ExoMediaItem.fromUri(uri))
        player.prepare()
        applyEffectiveVolume()
        player.playWhenReady = autoPlay
        renderer.setVideoPlaybackActive(autoPlay, currentVideoIndex)
    }

    private fun switchCinemaVideo(delta: Int) {
        if (videos.isEmpty()) return
        currentVideoIndex = (currentVideoIndex + delta + videos.size) % videos.size
        prepareCinemaVideo(autoPlay = true)
    }

    private fun toggleCinemaPlayback() {
        if (videos.isEmpty()) {
            Toast.makeText(this, "No videos found on phone", Toast.LENGTH_SHORT).show()
            return
        }
        val player = exoPlayer ?: return
        if (player.playbackState == Player.STATE_IDLE) {
            prepareCinemaVideo(autoPlay = true)
        } else if (player.isPlaying) {
            player.pause()
        } else {
            player.play()
        }
    }

    private fun requiredPermissions(): Array<String> {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO
            )
            else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun hasAnyMediaPermission(): Boolean {
        return requiredPermissions().any {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestOrLoadMedia() {
        if (hasAnyMediaPermission()) {
            loadDeviceMedia()
        } else {
            permBtn.visibility = View.VISIBLE
            requestMediaPermissions()
        }
    }

    private fun requestMediaPermissions() {
        permissionLauncher.launch(requiredPermissions())
    }

    private fun loadDeviceMedia() {
        permBtn.visibility = if (hasAnyMediaPermission()) View.GONE else View.VISIBLE
        lifecycleScope.launch {
            val loadedPhotos = MediaRepository.loadPhotos(this@MainActivity)
            val loadedVideos = MediaRepository.loadVideos(this@MainActivity)
            photos = loadedPhotos
            videos = loadedVideos
            renderer.setMedia(loadedPhotos, loadedVideos)
            if (renderer.currentRoom == RoomType.VIDEOS && exoPlayer?.playbackState == Player.STATE_IDLE) {
                prepareCinemaVideo(autoPlay = false)
            }
        }
    }

    private fun makeChipButton(label: String, bgColor: Int, textColor: Int): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(10), 0)
            background = makePillBg(bgColor, 0x55D8AB5C.toInt(), dp(15).toFloat())
            isClickable = true
            isFocusable = true
        }
    }

    private fun makePillBg(fillColor: Int, strokeColor: Int, radius: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radius
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    override fun onResume() {
        super.onResume()
        glView.onResume()
    }

    override fun onPause() {
        super.onPause()
        exoPlayer?.pause()
        renderer.setVideoPlaybackActive(false, currentVideoIndex)
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        exoPlayer?.release()
        exoPlayer = null
        lightboxBitmap?.recycle()
        lightboxBitmap = null
        thumbCache.evictAll()
        renderer.release()
    }
}
