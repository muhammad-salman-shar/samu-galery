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
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private lateinit var glView: GLSurfaceView
    private lateinit var renderer: GalleryRenderer
    private lateinit var joystick: VirtualJoystickView

    private lateinit var roomTitleText: TextView
    private lateinit var roomSubText: TextView
    private lateinit var fpsBtn: TextView
    private lateinit var dayBtn: TextView
    private lateinit var permBtn: TextView

    private lateinit var tabLobby: TextView
    private lateinit var tabPhotos: TextView
    private lateinit var tabVideos: TextView

    private lateinit var crosshairRing: View
    private lateinit var actionPill: TextView
    private lateinit var cinemaControls: LinearLayout
    private lateinit var cinemaTitleText: TextView
    private lateinit var cinemaPlayBtn: TextView

    // High-res Photo Lightbox views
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

    // UI & Engine state
    private var isDayMode = false
    private var fpsTarget = FpsTarget.AUTO
    private var lastMeasuredFps = 60
    private var deviceRefreshRate = 60
    private var currentTarget = TargetInfo()

    // Touch look tracking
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
            onVideoSurfaceReady = { surface ->
                runOnUiThread { attachVideoSurface(surface) }
            }
        )
        renderer.setFpsTarget(fpsTarget, deviceRefreshRate)
        glView.setRenderer(renderer)
        glView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
        setupGlTouchControls(glView)

        root.addView(
            glView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        // 2. Minimalist Luxury HUD
        buildHud(root)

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

    private fun setupGlTouchControls(view: View) {
        view.setOnTouchListener { _, event ->
            if (lightboxOverlay.visibility == View.VISIBLE) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lookPointerId = event.getPointerId(0)
                    lastTouchX = event.x
                    lastTouchY = event.y
                    touchMoved = 0f
                    touchDownTime = System.currentTimeMillis()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(lookPointerId)
                    if (idx >= 0) {
                        val nx = event.getX(idx)
                        val ny = event.getY(idx)
                        val dx = nx - lastTouchX
                        val dy = ny - lastTouchY
                        lastTouchX = nx
                        lastTouchY = ny
                        touchMoved += abs(dx) + abs(dy)
                        renderer.addLookDelta(dx, dy)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    lookPointerId = MotionEvent.INVALID_POINTER_ID
                    val dt = System.currentTimeMillis() - touchDownTime
                    if (touchMoved < dp(12) && dt < 280L) {
                        handleTargetAction()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun buildHud(root: FrameLayout) {
        // Top HUD container
        val topWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(6))
        }

        // Row 1: Title + Controls
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makePillBg(0xB811131C.toInt(), 0x55D8AB5C.toInt(), dp(16).toFloat())
            setPadding(dp(14), dp(8), dp(10), dp(8))
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        roomTitleText = TextView(this).apply {
            text = "SaMu Gallery"
            setTextColor(Color.parseColor("#F4EFE4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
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

        permBtn = makeChipButton("Allow Media", 0xFFD8AB5C.toInt(), 0xFF1A140A.toInt()).apply {
            visibility = View.GONE
            setOnClickListener { requestMediaPermissions() }
        }
        topBar.addView(permBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply {
            marginEnd = dp(6)
        })

        fpsBtn = makeChipButton("60 FPS · Auto", 0x991E2130.toInt(), Color.parseColor("#F0C987")).apply {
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
        topBar.addView(fpsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply {
            marginEnd = dp(6)
        })

        dayBtn = makeChipButton("Night", 0x991E2130.toInt(), Color.parseColor("#F4EFE4")).apply {
            setOnClickListener {
                isDayMode = !isDayMode
                renderer.setDayMode(isDayMode)
                text = if (isDayMode) "Day" else "Night"
            }
        }
        topBar.addView(dayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)))

        topWrapper.addView(topBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // Row 2: Quick Room Teleport Dock
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        tabLobby = makeChipButton("Lobby", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { glView.queueEvent { renderer.teleportToRoom(RoomType.LOBBY) } }
        }
        tabPhotos = makeChipButton("Photos", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { glView.queueEvent { renderer.teleportToRoom(RoomType.PHOTOS) } }
        }
        tabVideos = makeChipButton("3D Cinema", 0x9911131C.toInt(), Color.WHITE).apply {
            setOnClickListener { glView.queueEvent { renderer.teleportToRoom(RoomType.VIDEOS) } }
        }
        for (tab in listOf(tabLobby, tabPhotos, tabVideos)) {
            dock.addView(tab, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        topWrapper.addView(dock, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(
            topWrapper,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        )

        // Center Crosshair Ring
        crosshairRing = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.argb(175, 240, 201, 135))
            }
        }
        root.addView(
            crosshairRing,
            FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
        )

        // Bottom-left Virtual Joystick
        joystick = VirtualJoystickView(this).apply {
            onMoveListener = { x, y -> renderer.setJoystick(x, y) }
        }
        root.addView(
            joystick,
            FrameLayout.LayoutParams(dp(122), dp(122), Gravity.BOTTOM or Gravity.START).apply {
                marginStart = dp(18)
                bottomMargin = dp(22)
            }
        )

        // Bottom-center Context Action Pill
        actionPill = makeChipButton("Inspect", 0xE6D8AB5C.toInt(), Color.parseColor("#181208")).apply {
            visibility = View.GONE
            setPadding(dp(18), 0, dp(18), 0)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { handleTargetAction() }
        }
        root.addView(
            actionPill,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(26)
            }
        )

        // Bottom-right 3D Cinema Media Deck (visible inside 3D Cinema room)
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
            maxWidth = dp(185)
        }
        cinemaControls.addView(cinemaTitleText)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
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
        btnRow.addView(prevBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(5) })
        btnRow.addView(cinemaPlayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)).apply { marginEnd = dp(5) })
        btnRow.addView(nextBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)))
        cinemaControls.addView(btnRow)

        root.addView(
            cinemaControls,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(16)
                bottomMargin = dp(22)
            }
        )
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
                MediaRepository.decodeHighResImage(this@MainActivity, item, 1600)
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
            TargetType.PORTAL_PHOTOS -> glView.queueEvent { renderer.teleportToRoom(RoomType.PHOTOS) }
            TargetType.PORTAL_VIDEOS -> glView.queueEvent { renderer.teleportToRoom(RoomType.VIDEOS) }
            TargetType.PORTAL_LOBBY -> glView.queueEvent { renderer.teleportToRoom(RoomType.LOBBY) }
            TargetType.CINEMA_SCREEN -> toggleCinemaPlayback()
            TargetType.NONE -> {}
        }
    }

    private fun updateTargetHud(target: TargetInfo) {
        val hasTarget = target.type != TargetType.NONE
        val size = if (hasTarget) dp(30) else dp(18)
        val lp = crosshairRing.layoutParams as FrameLayout.LayoutParams
        if (lp.width != size) {
            lp.width = size
            lp.height = size
            crosshairRing.layoutParams = lp
        }
        if (hasTarget) {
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
        cinemaControls.visibility = if (room == RoomType.VIDEOS) View.VISIBLE else View.GONE
        if (room == RoomType.VIDEOS) {
            prepareCinemaVideo(autoPlay = true)
        } else {
            pauseCinemaPlayback()
        }
    }

    private fun updateRoomTabs(active: RoomType) {
        val styleTab: (TextView, Boolean) -> Unit = { view, selected ->
            view.background = makePillBg(
                if (selected) 0xE6D8AB5C.toInt() else 0xAA141620.toInt(),
                if (selected) 0xFFF0C987.toInt() else 0x44D8AB5C.toInt(),
                dp(15).toFloat()
            )
            view.setTextColor(if (selected) Color.parseColor("#181208") else Color.parseColor("#E6DFD2"))
        }
        styleTab(tabLobby, active == RoomType.LOBBY)
        styleTab(tabPhotos, active == RoomType.PHOTOS)
        styleTab(tabVideos, active == RoomType.VIDEOS)
    }

    private fun updateFpsLabel() {
        fpsBtn.text = "$lastMeasuredFps FPS · ${fpsTarget.label}"
    }

    private fun initExoPlayer() {
        val player = ExoPlayer.Builder(this).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    cinemaPlayBtn.text = if (isPlaying) "Pause" else "Play"
                    renderer.setVideoPlaybackActive(isPlaying, currentVideoIndex)
                }
            })
        }
        exoPlayer = player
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
        val uri = item.uri ?: return
        val player = exoPlayer ?: return
        player.setMediaItem(ExoMediaItem.fromUri(uri))
        player.prepare()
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

    private fun pauseCinemaPlayback() {
        exoPlayer?.pause()
        renderer.setVideoPlaybackActive(false, currentVideoIndex)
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
            if (renderer.currentRoom == RoomType.VIDEOS) {
                prepareCinemaVideo(autoPlay = false)
            }
        }
    }

    private fun makeChipButton(label: String, bgColor: Int, textColor: Int): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            gravity = Gravity.CENTER
            setPadding(dp(11), 0, dp(11), 0)
            background = makePillBg(bgColor, 0x55D8AB5C.toInt(), dp(16).toFloat())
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
        pauseCinemaPlayback()
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        exoPlayer?.release()
        exoPlayer = null
        lightboxBitmap?.recycle()
        lightboxBitmap = null
        renderer.release()
    }
}
