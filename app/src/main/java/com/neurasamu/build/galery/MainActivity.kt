package com.neurasamu.build.galery

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.LoudnessEnhancer
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
import androidx.activity.OnBackPressedCallback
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
    private lateinit var exitCustomBtn: TextView
    private lateinit var fpsBtn: TextView
    private lateinit var dayBtn: TextView
    private lateinit var coopBtn: TextView
    private lateinit var createRoomBtn: TextView
    private lateinit var windowBtn: TextView
    private lateinit var hideHudBtn: TextView
    private lateinit var permBtn: TextView

    private lateinit var tabLobby: TextView
    private lateinit var tabPhotos: TextView
    private lateinit var tabVideos: TextView
    private lateinit var tabAudio: TextView
    private lateinit var tabDocs: TextView
    private lateinit var tabApps: TextView

    private lateinit var crosshairRing: View
    private lateinit var actionPill: TextView

    // Cinema media + timeline + volume + fullscreen deck
    private lateinit var cinemaControls: LinearLayout
    private lateinit var cinemaTitleText: TextView
    private lateinit var cinemaTimeText: TextView
    private lateinit var cinemaTimelineSeek: SeekBar
    private lateinit var cinemaPlayBtn: TextView
    private lateinit var cinemaMuteBtn: TextView
    private lateinit var cinemaVolSeek: SeekBar
    private lateinit var cinemaVolPct: TextView
    private var cinemaUserSeeking = false

    // Music Hub DJ deck + timeline + volume + Sound Boost
    private lateinit var musicControls: LinearLayout
    private lateinit var musicTitleText: TextView
    private lateinit var musicTimeText: TextView
    private lateinit var musicTimelineSeek: SeekBar
    private lateinit var musicPlayBtn: TextView
    private lateinit var musicMuteBtn: TextView
    private lateinit var musicBoostBtn: TextView
    private lateinit var musicVolSeek: SeekBar
    private lateinit var musicVolPct: TextView
    private var musicUserSeeking = false

    // Compact 4x4 Media Picker Window
    private lateinit var mediaWindowPanel: LinearLayout
    private lateinit var mediaWindowTitle: TextView
    private lateinit var mediaWindowRows: LinearLayout
    private lateinit var mediaWindowScroll: ScrollView
    private var mediaWindowOpen = false
    private var mediaWindowRenderedCount = 0
    private val thumbCache = object : LruCache<Long, Bitmap>(96) {}

    // Full-Screen Overlays & 3D App Lounge
    private lateinit var fullscreenVideoOverlay: FullscreenVideoOverlay
    private lateinit var customRoomOverlay: CustomRoomManagerOverlay
    private lateinit var appLoungeOverlay: AppLoungeOverlay
    private lateinit var coopOverlay: CoopOverlay
    private lateinit var coopManager: CoopMultiplayerManager
    private var lastAppPreviewMs = 0L
    private var lastHostVideoPushMs = 0L
    private var remoteHostPhotos: List<MediaItem> = emptyList()
    private var remoteHostVideos: List<MediaItem> = emptyList()
    private var lastRemoteStreamUrl: String = "" 
    private var isFullscreenVideo = false
    private var currentVideoW = 1920
    private var currentVideoH = 1080

    // High-res Photo & Document Lightbox
    private lateinit var lightboxOverlay: FrameLayout
    private lateinit var lightboxImage: ImageView
    private lateinit var lightboxTitle: TextView
    private lateinit var lightboxMeta: TextView
    private lateinit var lightboxOpenExtBtn: TextView
    private var lightboxItems: List<MediaItem> = emptyList()
    private var lightboxIndex = -1
    private var lightboxBitmap: Bitmap? = null

    // Media & Players
    private var photos: List<MediaItem> = MediaRepository.createProceduralGallery()
    private var videos: List<MediaItem> = emptyList()
    private var audios: List<MediaItem> = emptyList()
    private var documents: List<MediaItem> = MediaRepository.createSampleDocuments()
    private var customFolders: MutableList<CustomRoomFolder> = mutableListOf()

    private var currentVideoIndex = 0
    private var currentAudioIndex = 0

    private var cinemaPlayer: ExoPlayer? = null
    private var musicPlayer: ExoPlayer? = null
    private var musicEnhancer: LoudnessEnhancer? = null
    private var glVideoSurface: Surface? = null

    // Spatial sound + user volume + DJ Sound Boost
    private var cinemaUserVol = 0.85f
    private var cinemaMuted = false
    private var cinemaSpatial = 0.25f

    private var musicUserVol = 0.85f
    private var musicMuted = false
    private var musicSpatial = 0.25f
    private var musicBoostLevel = 0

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

    private val uiHandler = Handler(Looper.getMainLooper())
    private val progressTicker = object : Runnable {
        override fun run() {
            syncTimelinesAndVisualEnergy()
            uiHandler.postDelayed(this, 250L)
        }
    }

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
                cinemaSpatial = factor
                runOnUiThread { applyCinemaVolume() }
            },
            onMusicAudioFactor = { factor ->
                musicSpatial = factor
                runOnUiThread { applyMusicVolume() }
            },
            onVideoSurfaceReady = { surface ->
                runOnUiThread { attachGlVideoSurface(surface) }
            }
        )
        renderer.setFpsTarget(fpsTarget, deviceRefreshRate)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        setupMultiTouchControls(glView)

        root.addView(
            glView,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // 2. Minimalist Hideable HUD + 4x4 Compact Media Window
        buildHud(root)
        buildMediaWindow(root)

        // 3. High-Res Photo & Document Lightbox
        buildLightbox(root)

        // 4. Full-Screen Category Custom Room Manager
        customFolders = MediaRepository.loadCustomRooms(this)
        renderer.setCustomFolders(customFolders)
        customRoomOverlay = CustomRoomManagerOverlay(
            context = this,
            scope = lifecycleScope,
            thumbCache = thumbCache,
            getAllPhotos = { photos },
            getAllVideos = { videos },
            getAllAudios = { audios },
            getAllDocuments = { documents },
            onEnterCustomRoom = { folder ->
                enterCustomFolder(folder)
            },
            onRoomsSaved = { updated ->
                customFolders = updated.toMutableList()
                renderer.setCustomFolders(customFolders)
            }
        )
        customRoomOverlay.setFolders(customFolders)
        root.addView(
            customRoomOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // 5. Full-Screen Pro Video Player Overlay
        fullscreenVideoOverlay = FullscreenVideoOverlay(
            activity = this,
            onAttachSurface = { fsSurface -> cinemaPlayer?.setVideoSurface(fsSurface) },
            onExitFullscreen = {
                isFullscreenVideo = false
                glVideoSurface?.let { cinemaPlayer?.setVideoSurface(it) }
                applyCinemaVolume()
            },
            onTogglePlayPause = { toggleCinemaPlayback() },
            onSeekDelta = { deltaMs -> seekCinemaBy(deltaMs) },
            onSeekTo = { posMs -> cinemaPlayer?.seekTo(posMs.coerceAtLeast(0L)); broadcastHostVideoState() },
            onSwitchVideo = { d -> switchCinemaVideo(d) },
            onSpeedChanged = { spd -> cinemaPlayer?.setPlaybackSpeed(spd) },
            getCurrentPosMs = { cinemaPlayer?.currentPosition ?: 0L },
            getDurationMs = { cinemaPlayer?.duration?.coerceAtLeast(0L) ?: 0L },
            isVideoPlaying = { cinemaPlayer?.isPlaying == true }
        )
        root.addView(
            fullscreenVideoOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // 6. 3D App Lounge Interactive Overlay (YouTube, TikTok & Web Apps)
        appLoungeOverlay = AppLoungeOverlay(
            context = this,
            onAppChanged = { app ->
                roomSubText.text = "App Lounge · ${app.name}"
                scheduleAppWallPreview(350L)
            },
            onExitInteractive = {
                scheduleAppWallPreview(120L)
            },
            onEnterInteractive = {
                glView.queueEvent { renderer.snapCameraToAppScreen() }
            }
        )
        root.addView(
            appLoungeOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )

        // 7. 2-Player Co-op Engine & Overlay (Wi-Fi / Hotspot / Bluetooth Tethering)
        initCoopMultiplayer(root)

        setContentView(root)
        setupBackNavigation()
        initPlayers()
        updateRoomTabs(RoomType.LOBBY)
        requestOrLoadMedia()
    }

    private fun enterCustomFolder(folder: CustomRoomFolder) {
        if (folder.items.isEmpty()) {
            Toast.makeText(this, "'${folder.name}' is empty — add files first", Toast.LENGTH_SHORT).show()
            customRoomOverlay.open()
            return
        }
        currentVideoIndex = 0
        currentAudioIndex = 0
        cinemaPlayer?.stop()
        cinemaPlayer?.clearMediaItems()
        musicPlayer?.stop()
        musicPlayer?.clearMediaItems()
        glView.queueEvent { renderer.enterCustomRoom(folder) }
        Toast.makeText(this, "Entered ${folder.category.icon} ${folder.name}", Toast.LENGTH_SHORT).show()
    }

    private fun exitCustomFolder() {
        if (renderer.activeCustomFolder == null) return
        currentVideoIndex = 0
        currentAudioIndex = 0
        cinemaPlayer?.stop()
        cinemaPlayer?.clearMediaItems()
        musicPlayer?.stop()
        musicPlayer?.clearMediaItems()
        glView.queueEvent { renderer.exitCustomRoom() }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    coopOverlay.visibility == View.VISIBLE -> coopOverlay.close()
                    appLoungeOverlay.handleBack() -> {}
                    isFullscreenVideo -> fullscreenVideoOverlay.close()
                    lightboxOverlay.visibility == View.VISIBLE -> closeLightbox()
                    customRoomOverlay.visibility == View.VISIBLE -> customRoomOverlay.handleBackNavigation()
                    mediaWindowOpen -> closeMediaWindow()
                    renderer.activeCustomFolder != null -> exitCustomFolder()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })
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

    private fun setupMultiTouchControls(view: View) {
        val joyMaxRadius = dp(58).toFloat()
        view.setOnTouchListener { v, event ->
            if (coopOverlay.visibility == View.VISIBLE || appLoungeOverlay.isInteractiveOpen || isFullscreenVideo || lightboxOverlay.visibility == View.VISIBLE || customRoomOverlay.visibility == View.VISIBLE) {
                return@setOnTouchListener false
            }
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
                        joyPointerId = pid; joyOriginX = px; joyOriginY = py
                        renderer.setJoystick(0f, 0f)
                    } else if (lookPointerId == MotionEvent.INVALID_POINTER_ID) {
                        lookPointerId = pid; lastTouchX = px; lastTouchY = py
                        touchMoved = 0f; touchDownTime = System.currentTimeMillis()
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
                            renderer.setJoystick((dx * scale) / joyMaxRadius, -(dy * scale) / joyMaxRadius)
                        }
                    }
                    if (lookPointerId != MotionEvent.INVALID_POINTER_ID) {
                        val lIdx = event.findPointerIndex(lookPointerId)
                        if (lIdx >= 0) {
                            val nx = event.getX(lIdx); val ny = event.getY(lIdx)
                            val dx = nx - lastTouchX; val dy = ny - lastTouchY
                            lastTouchX = nx; lastTouchY = ny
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
                        if (touchMoved < dp(12) && dt < 280L) handleTargetAction()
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
                        if (touchMoved < dp(12) && dt < 280L) handleTargetAction()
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
            setPadding(dp(10), dp(10), dp(10), dp(4))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xB811131C.toInt(), 0x55D8AB5C.toInt(), dp(15).toFloat())
            setPadding(dp(12), dp(6), dp(8), dp(6))
        }

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        roomTitleText = TextView(this).apply {
            text = "SaMu Gallery"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
        }
        roomSubText = TextView(this).apply {
            text = RoomType.LOBBY.title
            setTextColor(Color.parseColor("#D8AB5C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(roomTitleText)
        titleCol.addView(roomSubText)
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        exitCustomBtn = makeChipButton("← Exit", 0xAA3A1E28.toInt(), Color.parseColor("#FFB4C4")).apply {
            visibility = View.GONE
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { exitCustomFolder() }
        }
        topBar.addView(exitCustomBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        permBtn = makeChipButton("Allow", 0xFFD8AB5C.toInt(), 0xFF1A140A.toInt()).apply {
            visibility = View.GONE
            setOnClickListener { requestMediaPermissions() }
        }
        topBar.addView(permBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        fpsBtn = makeChipButton("60 FPS", 0x991E2130.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener {
                fpsTarget = fpsTarget.next()
                renderer.setFpsTarget(fpsTarget, deviceRefreshRate)
                updateFpsLabel()
                Toast.makeText(this@MainActivity, "FPS Target: ${fpsTarget.label} (Max ${deviceRefreshRate}Hz)", Toast.LENGTH_SHORT).show()
            }
        }
        topBar.addView(fpsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        dayBtn = makeChipButton("Night", 0x991E2130.toInt(), Color.parseColor("#F4EFE4")).apply {
            setOnClickListener {
                isDayMode = !isDayMode
                renderer.setDayMode(isDayMode)
                text = if (isDayMode) "Day" else "Night"
            }
        }
        topBar.addView(dayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        coopBtn = makeChipButton("Co-op", 0xAA1F2F3C.toInt(), Color.parseColor("#7FD6A4")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                closeMediaWindow()
                coopOverlay.open()
            }
        }
        topBar.addView(coopBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        createRoomBtn = makeChipButton("+ Room", 0xAA26324A.toInt(), Color.parseColor("#7FE7FF")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                closeMediaWindow()
                customRoomOverlay.open()
            }
        }
        topBar.addView(createRoomBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        windowBtn = makeChipButton("Window", 0xE6D8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setOnClickListener { toggleMediaWindow() }
        }
        topBar.addView(windowBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)).apply { marginEnd = dp(4) })

        hideHudBtn = makeChipButton("Hide", 0x991E2130.toInt(), Color.parseColor("#CFC8BA")).apply {
            setOnClickListener { setHudVisible(false) }
        }
        topBar.addView(hideHudBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(29)))

        topHudWrapper.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Quick Room Teleport Dock (5 Wings)
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        tabLobby = makeChipButton("Lobby", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { teleportToMainRoom(RoomType.LOBBY) }
        }
        tabPhotos = makeChipButton("Photos", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { teleportToMainRoom(RoomType.PHOTOS) }
        }
        tabVideos = makeChipButton("Cinema", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { teleportToMainRoom(RoomType.VIDEOS) }
        }
        tabAudio = makeChipButton("Music Hub", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { teleportToMainRoom(RoomType.AUDIO) }
        }
        tabDocs = makeChipButton("Docs", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { teleportToMainRoom(RoomType.DOCUMENTS) }
        }
        tabApps = makeChipButton("Apps", 0x9911131C.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener { teleportToMainRoom(RoomType.APPS) }
        }
        for (tab in listOf(tabLobby, tabPhotos, tabVideos, tabAudio, tabDocs, tabApps)) {
            dock.addView(tab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(27)).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        topHudWrapper.addView(dock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(topHudWrapper, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        hudRestoreBtn = makeChipButton("UI", 0x6611131C.toInt(), Color.parseColor("#E8D6B3")).apply {
            visibility = View.GONE
            setOnClickListener { setHudVisible(true) }
        }
        root.addView(
            hudRestoreBtn,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(12); marginEnd = dp(12)
            }
        )

        crosshairRing = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(1), Color.argb(145, 240, 201, 135))
            }
        }
        root.addView(crosshairRing, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))

        actionPill = makeChipButton("Open Gate", 0xE8D8AB5C.toInt(), Color.parseColor("#181208")).apply {
            visibility = View.GONE
            setPadding(dp(18), 0, dp(18), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { handleTargetAction() }
        }
        root.addView(
            actionPill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(18)
            }
        )

        buildCinemaDeck(root)
        buildMusicDeck(root)
    }

    private fun teleportToMainRoom(room: RoomType) {
        if (renderer.activeCustomFolder != null) {
            currentVideoIndex = 0
            currentAudioIndex = 0
            cinemaPlayer?.stop()
            cinemaPlayer?.clearMediaItems()
            musicPlayer?.stop()
            musicPlayer?.clearMediaItems()
        }
        glView.queueEvent { renderer.teleportToRoom(room) }
    }

    private fun buildCinemaDeck(root: FrameLayout) {
        cinemaControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = makePillBg(0xCE11131C.toInt(), 0x669D6BFF.toInt(), dp(14).toFloat())
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cinemaTitleText = TextView(this).apply {
            text = "No videos found"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        cinemaTimeText = TextView(this).apply {
            text = "0:00 / 0:00"
            setTextColor(Color.parseColor("#BFA4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(8), 0, 0, 0)
        }
        headRow.addView(cinemaTitleText, LinearLayout.LayoutParams(dp(160), ViewGroup.LayoutParams.WRAP_CONTENT))
        headRow.addView(cinemaTimeText)
        cinemaControls.addView(headRow)

        cinemaTimelineSeek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = cinemaPlayer?.duration ?: 0L
                        if (dur > 0L) cinemaTimeText.text = "${formatDuration((dur * progress) / 1000L)} / ${formatDuration(dur)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { cinemaUserSeeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    cinemaUserSeeking = false
                    val dur = cinemaPlayer?.duration ?: 0L
                    if (dur > 0L) {
                        cinemaPlayer?.seekTo((dur * (sb?.progress ?: 0)) / 1000L)
                        broadcastHostVideoState()
                    }
                }
            })
        }
        cinemaControls.addView(cinemaTimelineSeek, LinearLayout.LayoutParams(dp(248), dp(22)))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(4))
        }
        val prevBtn = makeChipButton("Prev", 0xAA262238.toInt(), Color.WHITE).apply { setOnClickListener { switchCinemaVideo(-1) } }
        val b10Btn = makeChipButton("-10s", 0xAA262238.toInt(), Color.WHITE).apply { setOnClickListener { seekCinemaBy(-10_000L) } }
        cinemaPlayBtn = makeChipButton("Play", 0xFF9D6BFF.toInt(), Color.parseColor("#0D0916")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { toggleCinemaPlayback() }
        }
        val f10Btn = makeChipButton("+10s", 0xAA262238.toInt(), Color.WHITE).apply { setOnClickListener { seekCinemaBy(10_000L) } }
        val nextBtn = makeChipButton("Next", 0xAA262238.toInt(), Color.WHITE).apply { setOnClickListener { switchCinemaVideo(1) } }
        val fullBtn = makeChipButton("Full", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { enterFullscreenVideo() }
        }
        for (b in listOf(prevBtn, b10Btn, cinemaPlayBtn, f10Btn, nextBtn, fullBtn)) {
            btnRow.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(27)).apply { marginEnd = dp(3) })
        }
        cinemaControls.addView(btnRow)

        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cinemaMuteBtn = makeChipButton("Vol", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener {
                cinemaMuted = !cinemaMuted
                text = if (cinemaMuted) "Mute" else "Vol"
                applyCinemaVolume()
            }
        }
        cinemaVolSeek = SeekBar(this).apply {
            max = 100
            progress = (cinemaUserVol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    cinemaUserVol = p / 100f
                    if (p > 0 && cinemaMuted) { cinemaMuted = false; cinemaMuteBtn.text = "Vol" }
                    cinemaVolPct.text = "$p%"
                    applyCinemaVolume()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        cinemaVolPct = TextView(this).apply {
            text = "${(cinemaUserVol * 100).toInt()}%"
            setTextColor(Color.parseColor("#D8AB5C"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = Gravity.END
        }
        volRow.addView(cinemaMuteBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25)).apply { marginEnd = dp(4) })
        volRow.addView(cinemaVolSeek, LinearLayout.LayoutParams(dp(155), ViewGroup.LayoutParams.WRAP_CONTENT))
        volRow.addView(cinemaVolPct, LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
        cinemaControls.addView(volRow)

        root.addView(
            cinemaControls,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(12); bottomMargin = dp(12)
            }
        )
    }

    private fun buildMusicDeck(root: FrameLayout) {
        musicControls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = makePillBg(0xCE0D1422.toInt(), 0x7700E5FF.toInt(), dp(14).toFloat())
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }

        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        musicTitleText = TextView(this).apply {
            text = "No songs found"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        musicTimeText = TextView(this).apply {
            text = "0:00 / 0:00"
            setTextColor(Color.parseColor("#6CEEFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(dp(8), 0, 0, 0)
        }
        headRow.addView(musicTitleText, LinearLayout.LayoutParams(dp(160), ViewGroup.LayoutParams.WRAP_CONTENT))
        headRow.addView(musicTimeText)
        musicControls.addView(headRow)

        musicTimelineSeek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = musicPlayer?.duration ?: 0L
                        if (dur > 0L) musicTimeText.text = "${formatDuration((dur * progress) / 1000L)} / ${formatDuration(dur)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { musicUserSeeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    musicUserSeeking = false
                    val dur = musicPlayer?.duration ?: 0L
                    if (dur > 0L) musicPlayer?.seekTo((dur * (sb?.progress ?: 0)) / 1000L)
                }
            })
        }
        musicControls.addView(musicTimelineSeek, LinearLayout.LayoutParams(dp(248), dp(22)))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(4))
        }
        val prevBtn = makeChipButton("Prev", 0xAA1A263A.toInt(), Color.WHITE).apply { setOnClickListener { switchMusicTrack(-1) } }
        val b10Btn = makeChipButton("-10s", 0xAA1A263A.toInt(), Color.WHITE).apply { setOnClickListener { seekMusicBy(-10_000L) } }
        musicPlayBtn = makeChipButton("Play", 0xFF00E5FF.toInt(), Color.parseColor("#08141E")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { toggleMusicPlayback() }
        }
        val f10Btn = makeChipButton("+10s", 0xAA1A263A.toInt(), Color.WHITE).apply { setOnClickListener { seekMusicBy(10_000L) } }
        val nextBtn = makeChipButton("Next", 0xAA1A263A.toInt(), Color.WHITE).apply { setOnClickListener { switchMusicTrack(1) } }
        musicBoostBtn = makeChipButton("Boost: 0", 0xAA3A1C36.toInt(), Color.parseColor("#FF7AE6")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { cycleMusicBoost() }
        }
        for (b in listOf(prevBtn, b10Btn, musicPlayBtn, f10Btn, nextBtn, musicBoostBtn)) {
            btnRow.addView(b, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(27)).apply { marginEnd = dp(3) })
        }
        musicControls.addView(btnRow)

        val volRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        musicMuteBtn = makeChipButton("Vol", 0xAA1A263A.toInt(), Color.parseColor("#6CEEFF")).apply {
            setOnClickListener {
                musicMuted = !musicMuted
                text = if (musicMuted) "Mute" else "Vol"
                applyMusicVolume()
            }
        }
        musicVolSeek = SeekBar(this).apply {
            max = 100
            progress = (musicUserVol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    musicUserVol = p / 100f
                    if (p > 0 && musicMuted) { musicMuted = false; musicMuteBtn.text = "Vol" }
                    musicVolPct.text = "$p%"
                    applyMusicVolume()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        musicVolPct = TextView(this).apply {
            text = "${(musicUserVol * 100).toInt()}%"
            setTextColor(Color.parseColor("#6CEEFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            gravity = Gravity.END
        }
        volRow.addView(musicMuteBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(25)).apply { marginEnd = dp(4) })
        volRow.addView(musicVolSeek, LinearLayout.LayoutParams(dp(155), ViewGroup.LayoutParams.WRAP_CONTENT))
        volRow.addView(musicVolPct, LinearLayout.LayoutParams(dp(36), ViewGroup.LayoutParams.WRAP_CONTENT))
        musicControls.addView(volRow)

        root.addView(
            musicControls,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(12); bottomMargin = dp(12)
            }
        )
    }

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

        mediaWindowScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = true }
        mediaWindowRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        mediaWindowScroll.addView(mediaWindowRows, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        mediaWindowPanel.addView(mediaWindowScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(
            mediaWindowPanel,
            FrameLayout.LayoutParams(panelW, panelH, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(58); marginEnd = dp(12)
            }
        )
    }

    private fun toggleMediaWindow() {
        if (mediaWindowOpen) closeMediaWindow() else openMediaWindow()
    }

    private fun openMediaWindow() {
        val room = renderer.currentRoom
        if (room == RoomType.LOBBY) return
        mediaWindowOpen = true
        mediaWindowPanel.visibility = View.VISIBLE
        mediaWindowRenderedCount = 0
        mediaWindowRows.removeAllViews()
        mediaWindowScroll.scrollTo(0, 0)

        if (room == RoomType.APPS) {
            renderAppLauncherGrid()
            return
        }

        val items = when (room) {
            RoomType.VIDEOS -> renderer.getActiveVideoList()
            RoomType.AUDIO -> renderer.getActiveAudioList()
            RoomType.DOCUMENTS -> renderer.getActiveDocumentList()
            else -> renderer.getActivePhotoList()
        }
        val customName = renderer.activeCustomFolder?.name
        mediaWindowTitle.text = if (customName != null) {
            "$customName (${items.size})"
        } else when (room) {
            RoomType.VIDEOS -> "Cinema Picker (${items.size})"
            RoomType.AUDIO -> "Music Picker (${items.size})"
            RoomType.DOCUMENTS -> "Documents Jump (${items.size})"
            else -> "Photos Jump (${items.size})"
        }

        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No files in this room"
                setTextColor(Color.parseColor("#B8B0A0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(28), dp(12), dp(28))
            }
            mediaWindowRows.addView(empty)
            return
        }

        appendMediaWindowBatch(items, room, batchSize = 32)
    }

    private fun appendMediaWindowBatch(items: List<MediaItem>, room: RoomType, batchSize: Int) {
        val start = mediaWindowRenderedCount
        val end = min(items.size, start + batchSize)
        if (start >= end) return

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
                    val tile = createPickerTile(item, itemIdx, room, cellSize)
                    row.addView(tile, LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, cellSize, 1f).apply {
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
                setOnClickListener { appendMediaWindowBatch(items, room, batchSize = 32) }
            }
            mediaWindowRows.addView(moreBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(34)).apply { topMargin = dp(4) })
        }
    }

    private fun createPickerTile(item: MediaItem, index: Int, room: RoomType, cellSize: Int): FrameLayout {
        val isActive = (room == RoomType.VIDEOS && index == currentVideoIndex) ||
            (room == RoomType.AUDIO && index == currentAudioIndex)
        val frame = FrameLayout(this).apply {
            background = makePillBg(
                0xFF1A1C28.toInt(),
                if (isActive) 0xFF00E5FF.toInt() else 0x55D8AB5C.toInt(),
                dp(8).toFloat()
            )
            setPadding(dp(2), dp(2), dp(2), dp(2))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                closeMediaWindow()
                when (room) {
                    RoomType.VIDEOS -> {
                        currentVideoIndex = index
                        prepareCinemaVideo(autoPlay = true)
                        Toast.makeText(this@MainActivity, "Playing: ${item.title}", Toast.LENGTH_SHORT).show()
                    }
                    RoomType.AUDIO -> {
                        currentAudioIndex = index
                        prepareMusicTrack(autoPlay = true)
                        Toast.makeText(this@MainActivity, "♫ ${item.title}", Toast.LENGTH_SHORT).show()
                    }
                    RoomType.DOCUMENTS -> {
                        glView.queueEvent { renderer.teleportToDocument(index) }
                        Toast.makeText(this@MainActivity, "Jumped to #${index + 1}: ${item.title}", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        glView.queueEvent { renderer.teleportToPhoto(index) }
                        Toast.makeText(this@MainActivity, "Jumped to #${index + 1}: ${item.title}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val badge = TextView(this).apply {
            text = when {
                (room == RoomType.VIDEOS || room == RoomType.AUDIO) && item.durationMs > 0L -> formatDuration(item.durationMs)
                item.isDocument -> item.artist.ifEmpty { "DOC" }
                else -> "#${index + 1}"
            }
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setBackgroundColor(0x9908090F.toInt())
            setPadding(dp(4), dp(1), dp(4), dp(1))
        }
        frame.addView(badge, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END))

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
                    if (img.tag == reqId && mediaWindowOpen) img.setImageBitmap(bmp)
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
        return String.format("%d:%02d", totalSec / 60L, totalSec % 60L)
    }

    private fun setHudVisible(visible: Boolean) {
        isHudVisible = visible
        topHudWrapper.visibility = if (visible) View.VISIBLE else View.GONE
        hudRestoreBtn.visibility = if (visible) View.GONE else View.VISIBLE
        crosshairRing.visibility = if (visible) View.VISIBLE else View.GONE
        cinemaControls.visibility = if (visible && renderer.currentRoom == RoomType.VIDEOS) View.VISIBLE else View.GONE
        musicControls.visibility = if (visible && renderer.currentRoom == RoomType.AUDIO) View.VISIBLE else View.GONE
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

        lightboxImage = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        container.addView(lightboxImage, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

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
            setOnClickListener {
                if (lightboxItems.isNotEmpty()) openLightbox(lightboxItems, (lightboxIndex - 1 + lightboxItems.size) % lightboxItems.size)
            }
        }
        lightboxOpenExtBtn = makeChipButton("Open File", 0xFF7FD6A4.toInt(), Color.parseColor("#0D1C14")).apply {
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setOnClickListener { openCurrentDocumentExternally() }
        }
        val closeBtn = makeChipButton("Close", 0xFFD8AB5C.toInt(), Color.parseColor("#181208")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { closeLightbox() }
        }
        val nextBtn = makeChipButton("Next", 0xAA202330.toInt(), Color.WHITE).apply {
            setOnClickListener {
                if (lightboxItems.isNotEmpty()) openLightbox(lightboxItems, (lightboxIndex + 1) % lightboxItems.size)
            }
        }
        navRow.addView(prevBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) })
        navRow.addView(lightboxOpenExtBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) })
        navRow.addView(closeBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply { marginEnd = dp(8) })
        navRow.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)))
        container.addView(navRow)

        lightboxOverlay.addView(container, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(lightboxOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun openCurrentDocumentExternally() {
        val item = lightboxItems.getOrNull(lightboxIndex) ?: return
        val uri = item.uri ?: run {
            Toast.makeText(this, "Sample document preview only", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType.ifBlank { "*/*" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Open ${item.title}"))
        } catch (_: Throwable) {
            Toast.makeText(this, "No app installed to open this file type", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openLightbox(list: List<MediaItem>, index: Int) {
        if (list.isEmpty() || index !in list.indices) return
        val item = list[index]

        // In "Others (Mixed)" rooms, clicking a Video plays it fullscreen; clicking an Audio plays it!
        if (item.isVideo && item.uri != null) {
            playSingleMixedVideo(item)
            return
        }
        if (item.isAudio && item.uri != null) {
            playSingleMixedAudio(item)
            return
        }

        lightboxItems = list
        lightboxIndex = index
        lightboxTitle.text = item.title
        lightboxMeta.text = if (item.isDocument) {
            "${item.artist.ifEmpty { "DOC" }}  ·  ${index + 1} / ${list.size}"
        } else {
            "${item.width} × ${item.height}  ·  ${index + 1} / ${list.size}"
        }
        lightboxOpenExtBtn.visibility = if (item.isDocument && item.uri != null) View.VISIBLE else View.GONE
        lightboxOverlay.visibility = View.VISIBLE

        lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                MediaRepository.decodeHighResImage(this@MainActivity, item, 2048)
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

    private fun playSingleMixedVideo(item: MediaItem) {
        val uri = item.uri ?: return
        val player = cinemaPlayer ?: return
        currentVideoW = item.width
        currentVideoH = item.height
        player.setMediaItem(ExoMediaItem.fromUri(uri))
        player.prepare()
        player.playWhenReady = true
        isFullscreenVideo = true
        fullscreenVideoOverlay.open(item.title, item.width, item.height)
        applyCinemaVolume()
    }

    private fun playSingleMixedAudio(item: MediaItem) {
        val uri = item.uri ?: return
        val player = musicPlayer ?: return
        player.setMediaItem(ExoMediaItem.fromUri(uri))
        player.prepare()
        player.volume = if (musicMuted) 0f else musicUserVol
        player.playWhenReady = true
        Toast.makeText(this, "♫ Playing: ${item.title}", Toast.LENGTH_SHORT).show()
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
            TargetType.PHOTO -> openLightbox(renderer.getActivePhotoList(), currentTarget.index)
            TargetType.DOCUMENT -> openLightbox(renderer.getActiveDocumentList(), currentTarget.index)
            TargetType.GATE_CINEMA -> glView.queueEvent { renderer.toggleCinemaGate() }
            TargetType.GATE_PHOTOS -> glView.queueEvent { renderer.togglePhotosGate() }
            TargetType.GATE_AUDIO -> glView.queueEvent { renderer.toggleAudioGate() }
            TargetType.GATE_DOCUMENTS -> glView.queueEvent { renderer.toggleDocsGate() }
            TargetType.CUSTOM_DOOR -> {
                val folder = customFolders.firstOrNull { it.id == currentTarget.customFolderId }
                if (folder != null) enterCustomFolder(folder)
            }
            TargetType.EXIT_CUSTOM -> exitCustomFolder()
            TargetType.SOFA_SIT -> glView.queueEvent { renderer.sitOnSofa() }
            TargetType.SOFA_STAND -> glView.queueEvent { renderer.standUpFromSofa() }
            TargetType.PORTAL_APPS -> teleportToMainRoom(RoomType.APPS)
            TargetType.PORTAL_LOBBY -> teleportToMainRoom(RoomType.LOBBY)
            TargetType.APP_SCREEN -> appLoungeOverlay.enterInteractiveMode()
            TargetType.CINEMA_SCREEN -> toggleCinemaPlayback()
            TargetType.DJ_BOOTH -> toggleMusicPlayback()
            TargetType.NONE -> {}
        }
    }

    private fun updateTargetHud(target: TargetInfo) {
        val hasTarget = target.type != TargetType.NONE
        val size = if (hasTarget) dp(24) else dp(14)
        val lp = crosshairRing.layoutParams as FrameLayout.LayoutParams
        if (lp.width != size) {
            lp.width = size; lp.height = size
            crosshairRing.layoutParams = lp
        }

        val isDoorOrSeat = target.type == TargetType.GATE_CINEMA ||
            target.type == TargetType.GATE_PHOTOS ||
            target.type == TargetType.GATE_AUDIO ||
            target.type == TargetType.GATE_DOCUMENTS ||
            target.type == TargetType.CUSTOM_DOOR ||
            target.type == TargetType.EXIT_CUSTOM ||
            target.type == TargetType.SOFA_SIT ||
            target.type == TargetType.SOFA_STAND ||
            target.type == TargetType.PORTAL_APPS ||
            target.type == TargetType.PORTAL_LOBBY ||
            target.type == TargetType.APP_SCREEN

        if (hasTarget && (isHudVisible || isDoorOrSeat)) {
            actionPill.text = when (target.type) {
                TargetType.PHOTO -> "Inspect: ${target.label}"
                TargetType.DOCUMENT -> "Read: ${target.label}"
                TargetType.CINEMA_SCREEN -> if (cinemaPlayer?.isPlaying == true) "Pause Video" else "Play Video"
                TargetType.DJ_BOOTH -> if (musicPlayer?.isPlaying == true) "Pause DJ Track" else "Play DJ Track"
                else -> target.label
            }
            actionPill.visibility = View.VISIBLE
        } else {
            actionPill.visibility = View.GONE
        }
    }

    private fun onRoomEntered(room: RoomType) {
        val cf = renderer.activeCustomFolder
        roomSubText.text = if (cf != null) "${cf.category.icon} ${cf.name}" else room.title
        exitCustomBtn.visibility = if (cf != null) View.VISIBLE else View.GONE

        updateRoomTabs(room)
        closeMediaWindow()
        windowBtn.visibility = if (room != RoomType.LOBBY) View.VISIBLE else View.GONE
        cinemaControls.visibility = if (isHudVisible && room == RoomType.VIDEOS) View.VISIBLE else View.GONE
        musicControls.visibility = if (isHudVisible && room == RoomType.AUDIO) View.VISIBLE else View.GONE

        // Auto-pause Cinema Video when entering Photos, Music Hub, Documents, or App Lounge!
        if (room == RoomType.PHOTOS || room == RoomType.AUDIO || room == RoomType.DOCUMENTS || room == RoomType.APPS) {
            if (cinemaPlayer?.isPlaying == true) cinemaPlayer?.pause()
        }
        // Auto-pause Music Hub when entering Photos, Cinema, Documents, or App Lounge!
        if (room == RoomType.PHOTOS || room == RoomType.VIDEOS || room == RoomType.DOCUMENTS || room == RoomType.APPS) {
            if (musicPlayer?.isPlaying == true) musicPlayer?.pause()
        }
        if (room == RoomType.APPS) {
            roomSubText.text = "App Lounge · ${appLoungeOverlay.activeApp.name}"
            appLoungeOverlay.onEnterLoungeRoom()
            scheduleAppWallPreview(500L)
        } else {
            appLoungeOverlay.onLeaveLoungeRoom()
        }

        if (room == RoomType.VIDEOS && renderer.getActiveVideoList().isNotEmpty() && cinemaPlayer?.playbackState == Player.STATE_IDLE) {
            prepareCinemaVideo(autoPlay = true)
        }
        if (room == RoomType.AUDIO && renderer.getActiveAudioList().isNotEmpty() && musicPlayer?.playbackState == Player.STATE_IDLE) {
            prepareMusicTrack(autoPlay = true)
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
        styleTab(tabAudio, active == RoomType.AUDIO)
        styleTab(tabDocs, active == RoomType.DOCUMENTS)
        styleTab(tabApps, active == RoomType.APPS)
    }

    private fun scheduleAppWallPreview(delayMs: Long) {
        uiHandler.postDelayed({
            if (renderer.currentRoom == RoomType.APPS && !appLoungeOverlay.isInteractiveOpen) {
                val bmp = appLoungeOverlay.captureWallPreviewBitmap()
                val appName = appLoungeOverlay.activeApp.name
                val isPort = appLoungeOverlay.isPortraitScreen
                glView.queueEvent {
                    renderer.updateAppScreenPreview(bmp, appName, isPort)
                }
            }
        }, delayMs)
    }

    private fun renderAppLauncherGrid() {
        mediaWindowTitle.text = "3D App Lounge"
        val allEntries = appLoungeOverlay.defaultApps + WebAppEntry(
            "Custom URL", "+URL", "", 0xFFD8AB5C.toInt(), preferPortrait = false
        )
        val cols = 4
        val panelW = mediaWindowPanel.layoutParams.width - dp(20)
        val cellSize = ((panelW - dp(6) * (cols - 1)) / cols).coerceIn(dp(58), dp(84))

        var i = 0
        while (i < allEntries.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(6))
            }
            for (c in 0 until cols) {
                val idx = i + c
                if (idx < allEntries.size) {
                    val app = allEntries[idx]
                    val isCurrent = app.url.isNotEmpty() && app.url == appLoungeOverlay.activeApp.url
                    val tile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = makePillBg(
                            0xFF161A28.toInt(),
                            if (isCurrent) 0xFF00E5FF.toInt() else app.accentColor,
                            dp(10).toFloat()
                        )
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            closeMediaWindow()
                            if (app.url.isEmpty()) {
                                appLoungeOverlay.promptCustomUrl(openInteractive = true)
                            } else {
                                appLoungeOverlay.launchApp(app, openInteractive = true)
                            }
                        }
                    }
                    val badge = TextView(this).apply {
                        text = app.badge
                        setTextColor(app.accentColor)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                    }
                    val nameLbl = TextView(this).apply {
                        text = app.name
                        setTextColor(Color.parseColor("#F4EFE4"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f)
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(3), 0, 0)
                    }
                    tile.addView(badge)
                    tile.addView(nameLbl)
                    row.addView(tile, LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, cellSize, 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                }
            }
            mediaWindowRows.addView(row)
            i += cols
        }

        // Quick action row at bottom of App Window: Interactive Use Screen + Toggle 16:9 / 9:16
        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        val useBtn = makeChipButton("Use Screen", 0xFF00E5FF.toInt(), Color.parseColor("#08141E")).apply {
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                closeMediaWindow()
                appLoungeOverlay.enterInteractiveMode()
            }
        }
        val ratioToggle = makeChipButton("16:9 / 9:16", 0xAA262238.toInt(), Color.parseColor("#F0C987")).apply {
            setOnClickListener {
                closeMediaWindow()
                appLoungeOverlay.toggleScreenRatio()
                scheduleAppWallPreview(120L)
            }
        }
        actionBar.addView(useBtn, LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(6) })
        actionBar.addView(ratioToggle, LinearLayout.LayoutParams(0, dp(32), 1f))
        mediaWindowRows.addView(actionBar)
    }

    private fun updateFpsLabel() {
        fpsBtn.text = "$lastMeasuredFps FPS"
    }

    private fun applyCinemaVolume() {
        val eff = if (cinemaMuted) 0f else if (isFullscreenVideo) cinemaUserVol else (cinemaUserVol * cinemaSpatial).coerceIn(0f, 1f)
        cinemaPlayer?.volume = eff
        val visual = if (cinemaPlayer?.isPlaying == true && !cinemaMuted) cinemaUserVol * 1.15f else 0f
        renderer.setCinemaVisualEnergy(visual)
    }

    private fun applyMusicVolume() {
        val eff = if (musicMuted) 0f else (musicUserVol * musicSpatial).coerceIn(0f, 1f)
        musicPlayer?.volume = eff
        applyMusicSoundBoost()
        val boostMul = 1.0f + musicBoostLevel * 0.25f
        val visual = if (musicPlayer?.isPlaying == true && !musicMuted) musicUserVol * boostMul else 0f
        renderer.setMusicVisualEnergy(visual)
    }

    private fun applyMusicSoundBoost() {
        val player = musicPlayer ?: return
        val gainMb = when (musicBoostLevel) {
            1 -> 400
            2 -> 800
            3 -> 1200
            else -> 0
        }
        try {
            val sessionId = player.audioSessionId
            if (sessionId != 0 && sessionId != -1) {
                if (musicEnhancer == null) musicEnhancer = LoudnessEnhancer(sessionId)
                musicEnhancer?.setTargetGain(if (musicMuted) 0 else gainMb)
                musicEnhancer?.enabled = (!musicMuted && gainMb > 0)
            }
        } catch (_: Throwable) {
        }
    }

    private fun cycleMusicBoost() {
        musicBoostLevel = (musicBoostLevel + 1) % 4
        musicBoostBtn.text = when (musicBoostLevel) {
            1 -> "Boost +1"
            2 -> "Boost +2"
            3 -> "Boost MAX"
            else -> "Boost: 0"
        }
        applyMusicVolume()
        val label = when (musicBoostLevel) {
            1 -> "Sound Boost: +35%"
            2 -> "Sound Boost: +70%"
            3 -> "Sound Boost: MAX!"
            else -> "Sound Boost: OFF"
        }
        Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
    }

    private fun initPlayers() {
        val vPlayer = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    cinemaPlayBtn.text = if (isPlaying) "Pause" else "Play"
                    renderer.setVideoPlaybackActive(isPlaying, currentVideoIndex)
                    applyCinemaVolume()
                    broadcastHostVideoState()
                }
                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        currentVideoW = videoSize.width
                        currentVideoH = videoSize.height
                        val trueAspect = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                        renderer.setVideoAspectRatio(trueAspect)
                        if (isFullscreenVideo) {
                            val t = renderer.getActiveVideoList().getOrNull(currentVideoIndex)?.title ?: "Video"
                            fullscreenVideoOverlay.updateVideoInfo(t, currentVideoW, currentVideoH)
                        }
                    }
                }
            })
        }
        cinemaPlayer = vPlayer
        glVideoSurface?.let { vPlayer.setVideoSurface(it) }

        val aPlayer = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ALL
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    musicPlayBtn.text = if (isPlaying) "Pause" else "Play"
                    renderer.setMusicPlaybackActive(isPlaying, currentAudioIndex)
                    applyMusicVolume()
                }
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY) applyMusicSoundBoost()
                }
            })
        }
        musicPlayer = aPlayer
        applyCinemaVolume()
        applyMusicVolume()
    }

    private fun attachGlVideoSurface(surface: Surface) {
        glVideoSurface = surface
        if (!isFullscreenVideo) cinemaPlayer?.setVideoSurface(surface)
    }

    private fun enterFullscreenVideo() {
        val list = renderer.getActiveVideoList()
        if (list.isEmpty()) {
            Toast.makeText(this, "No videos available", Toast.LENGTH_SHORT).show()
            return
        }
        val player = cinemaPlayer ?: return
        if (player.playbackState == Player.STATE_IDLE) prepareCinemaVideo(autoPlay = true)
        isFullscreenVideo = true
        closeMediaWindow()
        val item = list[currentVideoIndex.coerceIn(0, list.lastIndex)]
        fullscreenVideoOverlay.open(item.title, currentVideoW.coerceAtLeast(item.width), currentVideoH.coerceAtLeast(item.height))
        applyCinemaVolume()
    }

    private fun prepareCinemaVideo(autoPlay: Boolean) {
        val list = renderer.getActiveVideoList()
        if (list.isEmpty()) {
            cinemaTitleText.text = "No videos in this room"
            cinemaPlayBtn.text = "Play"
            renderer.setVideoPlaybackActive(false, 0)
            return
        }
        val safeIdx = currentVideoIndex.coerceIn(0, list.lastIndex)
        currentVideoIndex = safeIdx
        val item = list[safeIdx]
        cinemaTitleText.text = "${safeIdx + 1}/${list.size} · ${item.title}"
        currentVideoW = item.width; currentVideoH = item.height
        renderer.setVideoAspectRatio(item.aspectRatio)
        val uri = item.uri ?: return
        val player = cinemaPlayer ?: return
        player.setMediaItem(ExoMediaItem.fromUri(uri))
        player.prepare()
        applyCinemaVolume()
        player.playWhenReady = autoPlay
        renderer.setVideoPlaybackActive(autoPlay, safeIdx)
        if (isFullscreenVideo) fullscreenVideoOverlay.updateVideoInfo(item.title, item.width, item.height)
        broadcastHostVideoState()
    }

    private fun switchCinemaVideo(delta: Int) {
        val list = renderer.getActiveVideoList()
        if (list.isEmpty()) return
        currentVideoIndex = (currentVideoIndex + delta + list.size) % list.size
        prepareCinemaVideo(autoPlay = true)
    }

    private fun toggleCinemaPlayback() {
        val list = renderer.getActiveVideoList()
        if (list.isEmpty()) {
            Toast.makeText(this, "No videos found", Toast.LENGTH_SHORT).show()
            return
        }
        val player = cinemaPlayer ?: return
        if (player.playbackState == Player.STATE_IDLE) prepareCinemaVideo(autoPlay = true)
        else if (player.isPlaying) player.pause()
        else player.play()
    }

    private fun seekCinemaBy(deltaMs: Long) {
        val player = cinemaPlayer ?: return
        val dur = player.duration.coerceAtLeast(0L)
        val next = (player.currentPosition + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        player.seekTo(next)
        broadcastHostVideoState()
    }

    private fun prepareMusicTrack(autoPlay: Boolean) {
        val list = renderer.getActiveAudioList()
        if (list.isEmpty()) {
            musicTitleText.text = "No audio files in this room"
            musicPlayBtn.text = "Play"
            renderer.setMusicPlaybackActive(false, 0)
            return
        }
        val safeIdx = currentAudioIndex.coerceIn(0, list.lastIndex)
        currentAudioIndex = safeIdx
        val item = list[safeIdx]
        musicTitleText.text = "${safeIdx + 1}/${list.size} · ${item.title}"
        val uri = item.uri ?: return
        val player = musicPlayer ?: return
        player.setMediaItem(ExoMediaItem.fromUri(uri))
        player.prepare()
        applyMusicVolume()
        player.playWhenReady = autoPlay
        renderer.setMusicPlaybackActive(autoPlay, safeIdx)
    }

    private fun switchMusicTrack(delta: Int) {
        val list = renderer.getActiveAudioList()
        if (list.isEmpty()) return
        currentAudioIndex = (currentAudioIndex + delta + list.size) % list.size
        prepareMusicTrack(autoPlay = true)
    }

    private fun toggleMusicPlayback() {
        val list = renderer.getActiveAudioList()
        if (list.isEmpty()) {
            Toast.makeText(this, "No audio tracks found", Toast.LENGTH_SHORT).show()
            return
        }
        val player = musicPlayer ?: return
        if (player.playbackState == Player.STATE_IDLE) prepareMusicTrack(autoPlay = true)
        else if (player.isPlaying) player.pause()
        else player.play()
    }

    private fun seekMusicBy(deltaMs: Long) {
        val player = musicPlayer ?: return
        val dur = player.duration.coerceAtLeast(0L)
        val next = (player.currentPosition + deltaMs).coerceIn(0L, if (dur > 0L) dur else Long.MAX_VALUE)
        player.seekTo(next)
    }

    private fun syncTimelinesAndVisualEnergy() {
        cinemaPlayer?.let { vp ->
            val pos = vp.currentPosition.coerceAtLeast(0L)
            val dur = vp.duration.coerceAtLeast(0L)
            if (!cinemaUserSeeking && dur > 0L) {
                cinemaTimeText.text = "${formatDuration(pos)} / ${formatDuration(dur)}"
                cinemaTimelineSeek.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
            }
            if (isFullscreenVideo) fullscreenVideoOverlay.updatePlaybackState(vp.isPlaying, pos, dur)
            if (::coopManager.isInitialized && coopManager.role == CoopRole.HOST && coopManager.isConnected && vp.isPlaying) {
                val now = System.currentTimeMillis()
                if (now - lastHostVideoPushMs > 2800L) {
                    lastHostVideoPushMs = now
                    broadcastHostVideoState()
                }
            }
        }
        musicPlayer?.let { ap ->
            val pos = ap.currentPosition.coerceAtLeast(0L)
            val dur = ap.duration.coerceAtLeast(0L)
            if (!musicUserSeeking && dur > 0L) {
                musicTimeText.text = "${formatDuration(pos)} / ${formatDuration(dur)}"
                musicTimelineSeek.progress = ((pos * 1000L) / dur).toInt().coerceIn(0, 1000)
            }
        }
        if (renderer.currentRoom == RoomType.APPS && !appLoungeOverlay.isInteractiveOpen) {
            val now = System.currentTimeMillis()
            if (now - lastAppPreviewMs > 1200L) {
                lastAppPreviewMs = now
                val bmp = appLoungeOverlay.captureWallPreviewBitmap()
                val appName = appLoungeOverlay.activeApp.name
                val isPort = appLoungeOverlay.isPortraitScreen
                glView.queueEvent {
                    renderer.updateAppScreenPreview(bmp, appName, isPort)
                }
            }
        }
    }

    private fun requiredPermissions(): Array<String> {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            )
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
                Manifest.permission.READ_MEDIA_AUDIO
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
        if (hasAnyMediaPermission()) loadDeviceMedia()
        else { permBtn.visibility = View.VISIBLE; requestMediaPermissions() }
    }

    private fun requestMediaPermissions() {
        permissionLauncher.launch(requiredPermissions())
    }

    private fun loadDeviceMedia() {
        permBtn.visibility = if (hasAnyMediaPermission()) View.GONE else View.VISIBLE
        lifecycleScope.launch {
            val loadedPhotos = MediaRepository.loadPhotos(this@MainActivity)
            val loadedVideos = MediaRepository.loadVideos(this@MainActivity)
            val loadedAudios = MediaRepository.loadAudios(this@MainActivity)
            val loadedDocs = MediaRepository.loadDocuments(this@MainActivity)
            photos = loadedPhotos
            videos = loadedVideos
            audios = loadedAudios
            documents = loadedDocs
            val photosToShow = if (::coopManager.isInitialized && coopManager.role == CoopRole.GUEST && remoteHostPhotos.isNotEmpty()) remoteHostPhotos else loadedPhotos
            val videosToShow = if (::coopManager.isInitialized && coopManager.role == CoopRole.GUEST && remoteHostVideos.isNotEmpty()) remoteHostVideos else loadedVideos
            renderer.setMedia(photosToShow, videosToShow, loadedAudios, loadedDocs)
            if (renderer.currentRoom == RoomType.VIDEOS && cinemaPlayer?.playbackState == Player.STATE_IDLE) {
                prepareCinemaVideo(autoPlay = false)
            }
            if (renderer.currentRoom == RoomType.AUDIO && musicPlayer?.playbackState == Player.STATE_IDLE) {
                prepareMusicTrack(autoPlay = false)
            }
        }
    }

    private fun makeChipButton(label: String, bgColor: Int, textColor: Int): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
            setPadding(dp(8), 0, dp(8), 0)
            background = makePillBg(bgColor, 0x55D8AB5C.toInt(), dp(14).toFloat())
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
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
    }

    override fun onResume() {
        super.onResume()
        glView.onResume()
        uiHandler.post(progressTicker)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(progressTicker)
        cinemaPlayer?.pause()
        musicPlayer?.pause()
        appLoungeOverlay.onLeaveLoungeRoom()
        renderer.setVideoPlaybackActive(false, currentVideoIndex)
        renderer.setMusicPlaybackActive(false, currentAudioIndex)
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(progressTicker)
        try { musicEnhancer?.release() } catch (_: Throwable) {}
        musicEnhancer = null
        cinemaPlayer?.release()
        cinemaPlayer = null
        musicPlayer?.release()
        musicPlayer = null
        lightboxBitmap?.recycle()
        lightboxBitmap = null
        thumbCache.evictAll()
        if (::coopManager.isInitialized) coopManager.release()
        appLoungeOverlay.release()
        renderer.release()
    }

    private fun initCoopMultiplayer(root: FrameLayout) {
        coopManager = CoopMultiplayerManager(
            context = this,
            getHostPhotos = { photos },
            onStatusChanged = { role, connected, msg ->
                runOnUiThread {
                    coopOverlay.updateStatus(role, connected, msg)
                    renderer.setCoopState(role)
                    coopBtn.text = when {
                        connected -> "Co-op ●"
                        role == CoopRole.HOST -> "Hosting"
                        else -> "Co-op"
                    }
                    coopBtn.setTextColor(
                        if (connected) Color.parseColor("#00FFAA")
                        else if (role == CoopRole.HOST) Color.parseColor("#F0C987")
                        else Color.parseColor("#7FD6A4")
                    )
                    if (role == CoopRole.NONE) {
                        // Restore local gallery cleanly after leaving Co-op
                        remoteHostPhotos = emptyList()
                        remoteHostVideos = emptyList()
                        lastRemoteStreamUrl = ""
                        renderer.setMedia(photos, videos, audios, documents)
                    }
                }
            },
            onPeerAvatarUpdated = { avatar ->
                renderer.setPeerAvatarState(avatar)
            },
            onRemoteVideoSync = { sync ->
                runOnUiThread { applyRemoteVideoSync(sync) }
            },
            onRemoteDoorSync = { doorName, isOpen ->
                glView.queueEvent { renderer.applyRemoteDoorState(doorName, isOpen) }
            },
            onRemoteHostPhotosReceived = { metas ->
                runOnUiThread {
                    // Guest sees ONLY the Host's streamed Photos Gallery!
                    remoteHostPhotos = metas.map { m ->
                        MediaItem(
                            id = 8_500_000_000L + m.index,
                            uri = Uri.parse(m.url),
                            title = m.title,
                            isVideo = false,
                            width = m.width,
                            height = m.height
                        )
                    }
                    val vids = if (remoteHostVideos.isNotEmpty()) remoteHostVideos else videos
                    renderer.setMedia(remoteHostPhotos, vids, audios, documents)
                    Toast.makeText(this, "Synced ${remoteHostPhotos.size} photos from Host!", Toast.LENGTH_SHORT).show()
                }
            },
            onHostDiscovered = { hosts ->
                runOnUiThread { coopOverlay.renderDiscoveredHosts(hosts) }
            }
        )

        renderer.onLocalPoseChanged = { x, y, z, yaw, pitch, room, seated, moving ->
            coopManager.sendPlayerPose(x, y, z, yaw, pitch, room, seated, moving)
        }
        renderer.onLocalDoorToggled = { doorName, isOpen ->
            coopManager.sendDoorState(doorName, isOpen)
        }

        coopOverlay = CoopOverlay(
            context = this,
            onStartHost = { name ->
                coopManager.startHosting(name)
                broadcastHostVideoState()
            },
            onJoinIp = { ip, name ->
                coopManager.joinHost(ip, name)
            },
            onStartScan = { coopManager.startDiscoveryScan() },
            onStopScan = { coopManager.stopDiscoveryScan() },
            onDisconnect = { coopManager.stopSession() },
            onSyncVideoNow = { broadcastHostVideoState() },
            getLocalIp = { coopManager.getLocalIpAddress() },
            getDefaultName = { coopManager.localPlayerName }
        )
        root.addView(
            coopOverlay,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        )
    }

    private fun broadcastHostVideoState() {
        if (!::coopManager.isInitialized || coopManager.role != CoopRole.HOST) return
        val list = renderer.getActiveVideoList()
        val item = list.getOrNull(currentVideoIndex) ?: return
        val uri = item.uri ?: return
        val player = cinemaPlayer
        val pos = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val playing = player?.isPlaying == true
        val aspect = if (currentVideoW > 0 && currentVideoH > 0) {
            currentVideoW.toFloat() / currentVideoH.toFloat()
        } else item.aspectRatio
        coopManager.updateHostedVideo(uri, item.title, pos, playing, aspect)
    }

    private fun applyRemoteVideoSync(sync: RemoteVideoSync) {
        if (coopManager.role != CoopRole.GUEST) return
        val player = cinemaPlayer ?: return
        val remoteItem = MediaItem(
            id = 8_800_000_000L + sync.seq,
            uri = Uri.parse(sync.streamUrl),
            title = sync.title,
            isVideo = true,
            width = 1920,
            height = (1920f / sync.aspectRatio.coerceIn(0.45f, 2.4f)).toInt()
        )
        remoteHostVideos = listOf(remoteItem)
        currentVideoIndex = 0
        val photosToShow = if (remoteHostPhotos.isNotEmpty()) remoteHostPhotos else photos
        renderer.setMedia(photosToShow, remoteHostVideos, audios, documents)
        renderer.setVideoAspectRatio(sync.aspectRatio)
        cinemaTitleText.text = "LIVE · ${sync.title}"

        if (sync.streamUrl != lastRemoteStreamUrl) {
            lastRemoteStreamUrl = sync.streamUrl
            player.setMediaItem(ExoMediaItem.fromUri(sync.streamUrl))
            player.prepare()
            if (sync.positionMs > 0L) player.seekTo(sync.positionMs)
            applyCinemaVolume()
            player.playWhenReady = sync.playing
            renderer.setVideoPlaybackActive(sync.playing, 0)
            Toast.makeText(this, "Live Cinema: ${sync.title}", Toast.LENGTH_SHORT).show()
        } else {
            val drift = abs(player.currentPosition - sync.positionMs)
            if (drift > 1800L) {
                player.seekTo(sync.positionMs)
            }
            if (player.playWhenReady != sync.playing) {
                player.playWhenReady = sync.playing
            }
            renderer.setVideoPlaybackActive(sync.playing, 0)
        }
    }
}
