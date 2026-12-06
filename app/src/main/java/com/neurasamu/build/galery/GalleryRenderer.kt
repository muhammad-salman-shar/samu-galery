package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.Surface
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class TargetType {
    NONE,
    PHOTO,
    PORTAL_PHOTOS,
    PORTAL_VIDEOS,
    PORTAL_LOBBY,
    CINEMA_SCREEN
}

data class TargetInfo(
    val type: TargetType = TargetType.NONE,
    val index: Int = -1,
    val label: String = ""
)

class GalleryRenderer(
    private val context: Context,
    private val onFpsUpdate: (Int) -> Unit,
    private val onTargetChanged: (TargetInfo) -> Unit,
    private val onRoomChanged: (RoomType) -> Unit,
    private val onVideoSurfaceReady: (Surface) -> Unit
) : GLSurfaceView.Renderer {

    private lateinit var litShader: LitShader
    private lateinit var videoShader: VideoOesShader
    private lateinit var unitPlane: GlMesh
    private lateinit var unitBox: GlMesh

    // Static procedural textures
    private var floorTexId = 0
    private var signPhotosTexId = 0
    private var signVideosTexId = 0
    private var signLobbyTexId = 0
    private var signComingSoonTexId = 0

    // Hardware zero-copy Video SurfaceTexture
    private var videoTexId = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    @Volatile private var hasVideoFrame = false
    @Volatile private var videoPlaying = false
    private val videoTexMatrix = FloatArray(16)

    // Photo & Video lists
    @Volatile private var photos: List<MediaItem> = MediaRepository.createProceduralGallery()
    @Volatile private var videos: List<MediaItem> = emptyList()
    @Volatile private var currentVideoIndex = 0

    // Async texture streaming pool (never blocks GL thread)
    private val decodeExecutor = Executors.newFixedThreadPool(2)
    private val loadedTextures = ConcurrentHashMap<Long, Int>()
    private val textureLastUsed = ConcurrentHashMap<Long, Long>()
    private val pendingUploads = ConcurrentLinkedQueue<Pair<Long, Bitmap>>()
    private val inFlightLoads = Collections.synchronizedSet(HashSet<Long>())
    private var frameCounter = 0L

    // Camera & Player state
    @Volatile var currentRoom: RoomType = RoomType.LOBBY
        private set
    @Volatile private var joyX = 0f
    @Volatile private var joyY = 0f
    @Volatile private var headBobEnabled = true
    @Volatile private var targetDay = 0f
    private var currentDay = 0f

    private var camX = 0f
    private var camZ = 3.2f
    private var camYaw = 0f // 0 looks down -Z
    private var camPitch = 0f
    private var velX = 0f
    private var velZ = 0f
    private var bobPhase = 0f
    private var portalCooldown = 0f

    // Matrices (pre-allocated to avoid GC stutter)
    private val projMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val vpMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)

    // FPS tracking & pacing
    @Volatile private var fpsTarget: FpsTarget = FpsTarget.AUTO
    @Volatile private var displayMaxFps: Int = 60
    private var lastFrameNs = 0L
    private var fpsAccumSec = 0f
    private var fpsFrames = 0

    // Raycast target
    private var lastTarget = TargetInfo()

    fun setMedia(photoList: List<MediaItem>, videoList: List<MediaItem>) {
        photos = if (photoList.isEmpty()) MediaRepository.createProceduralGallery() else photoList
        videos = videoList
        if (currentVideoIndex >= videos.size) currentVideoIndex = 0
    }

    fun setJoystick(x: Float, y: Float) {
        joyX = x
        joyY = y
    }

    fun addLookDelta(dx: Float, dy: Float) {
        camYaw -= dx * 0.0042f
        camPitch = (camPitch - dy * 0.0036f).coerceIn(-1.15f, 1.15f)
    }

    fun setDayMode(isDay: Boolean) {
        targetDay = if (isDay) 1f else 0f
    }

    fun setHeadBob(enabled: Boolean) {
        headBobEnabled = enabled
    }

    fun setFpsTarget(target: FpsTarget, deviceRefreshRate: Int) {
        fpsTarget = target
        displayMaxFps = deviceRefreshRate.coerceIn(30, 120)
    }

    fun setVideoPlaybackActive(active: Boolean, videoIdx: Int) {
        videoPlaying = active
        currentVideoIndex = videoIdx
    }

    fun getCurrentTarget(): TargetInfo = lastTarget

    fun teleportToRoom(room: RoomType) {
        currentRoom = room
        velX = 0f
        velZ = 0f
        camPitch = 0f
        portalCooldown = 1.2f
        when (room) {
            RoomType.LOBBY -> {
                camX = 0f
                camZ = 3.2f
                camYaw = 0f
            }
            RoomType.PHOTOS -> {
                camX = 0f
                camZ = 1.2f
                camYaw = 0f
            }
            RoomType.VIDEOS -> {
                camX = 0f
                camZ = 2.6f
                camYaw = 0f
            }
        }
        onRoomChanged(room)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        litShader = LitShader()
        videoShader = VideoOesShader()
        unitPlane = MeshBuilder.createUnitPlane()
        unitBox = MeshBuilder.createUnitBox()

        floorTexId = uploadBitmapTexture(createFloorBitmap(), repeat = true)
        signPhotosTexId = uploadBitmapTexture(
            createSignBitmap("PHOTOS GALLERY", "Walk in to explore your 3D museum", 0xFFD8AB5C.toInt()),
            repeat = false
        )
        signVideosTexId = uploadBitmapTexture(
            createSignBitmap("3D CINEMA", "Private theater & live video screen", 0xFF9D6BFF.toInt()),
            repeat = false
        )
        signLobbyTexId = uploadBitmapTexture(
            createSignBitmap("CENTRAL LOBBY", "Return to main hub", 0xFF63D2FF.toInt()),
            repeat = false
        )
        signComingSoonTexId = uploadBitmapTexture(
            createSignBitmap("AUDIO & DOCS", "Coming in next expansion wing", 0xFF7FD6A4.toInt()),
            repeat = false
        )

        setupVideoSurfaceTexture()
        loadedTextures.clear()
        inFlightLoads.clear()
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        val safeW = max(1, width)
        val safeH = max(1, height)
        GLES20.glViewport(0, 0, safeW, safeH)
        val aspect = safeW.toFloat() / safeH.toFloat()
        val fov = if (aspect < 1f) 72f else 62f
        Matrix.perspectiveM(projMatrix, 0, fov, aspect, 0.12f, 70f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val frameStartNs = System.nanoTime()
        val dt = ((frameStartNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = frameStartNs
        frameCounter++

        // Smooth Day/Night interpolation
        currentDay += (targetDay - currentDay) * min(1f, dt * 3.5f)
        if (portalCooldown > 0f) portalCooldown -= dt

        // Update video frame if available
        if (hasVideoFrame) {
            hasVideoFrame = false
            try {
                videoSurfaceTexture?.updateTexImage()
                videoSurfaceTexture?.getTransformMatrix(videoTexMatrix)
            } catch (_: Throwable) {}
        }

        // Upload at most 1 decoded photo texture per frame (zero stutter!)
        processPendingTextureUpload()

        // Update player physics & check portal walk-ins
        updateMovement(dt)

        // Compute camera view matrix
        val eyeY = 1.68f + if (headBobEnabled) sin(bobPhase) * 0.032f * min(1f, kotlin.math.hypot(velX, velZ) / 3f) else 0f
        val lookX = camX - sin(camYaw) * cos(camPitch)
        val lookY = eyeY + sin(camPitch)
        val lookZ = camZ - cos(camYaw) * cos(camPitch)
        Matrix.setLookAtM(viewMatrix, 0, camX, eyeY, camZ, lookX, lookY, lookZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        // Clear with current fog color
        val fogR = lerp(0.045f, 0.89f, currentDay)
        val fogG = lerp(0.050f, 0.86f, currentDay)
        val fogB = lerp(0.075f, 0.80f, currentDay)
        GLES20.glClearColor(fogR, fogG, fogB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        // Bind shared lighting uniforms
        litShader.use()
        GLES20.glUniform3f(litShader.uCameraPos, camX, eyeY, camZ)
        GLES20.glUniform3f(
            litShader.uAmbientColor,
            lerp(0.24f, 0.62f, currentDay),
            lerp(0.24f, 0.60f, currentDay),
            lerp(0.29f, 0.56f, currentDay)
        )
        GLES20.glUniform3f(litShader.uSunDir, 0.25f, 0.92f, 0.28f)
        GLES20.glUniform3f(
            litShader.uSunColor,
            lerp(0.18f, 0.52f, currentDay),
            lerp(0.18f, 0.49f, currentDay),
            lerp(0.25f, 0.43f, currentDay)
        )
        GLES20.glUniform3f(litShader.uFogColor, fogR, fogG, fogB)
        GLES20.glUniform1f(litShader.uFogNear, lerp(10f, 18f, currentDay))
        GLES20.glUniform1f(litShader.uFogFar, lerp(36f, 56f, currentDay))
        GLES20.glUniform3f(litShader.uLightPos, camX, 3.6f, camZ - 1.5f)
        GLES20.glUniform3f(
            litShader.uLightColor,
            lerp(1.0f, 1.0f, currentDay),
            lerp(0.84f, 0.94f, currentDay),
            lerp(0.62f, 0.85f, currentDay)
        )
        GLES20.glUniform1f(litShader.uLightIntensity, lerp(1.35f, 0.55f, currentDay))

        // Render active room ONLY (Portal Room Culling = zero wasted GPU work!)
        when (currentRoom) {
            RoomType.LOBBY -> renderLobby()
            RoomType.PHOTOS -> renderPhotosRoom()
            RoomType.VIDEOS -> renderVideosRoom()
        }

        // Update crosshair raycast target
        updateCrosshairTarget(eyeY)

        // FPS counter
        fpsAccumSec += dt
        fpsFrames++
        if (fpsAccumSec >= 0.5f) {
            val fps = (fpsFrames / fpsAccumSec).toInt().coerceAtLeast(1)
            fpsAccumSec = 0f
            fpsFrames = 0
            onFpsUpdate(fps)
        }

        // Optional FPS pacing for 30 / 60 / 90 / 120 targets
        val limit = if (fpsTarget == FpsTarget.AUTO) displayMaxFps else min(fpsTarget.fps, displayMaxFps)
        if (limit > 0) {
            val targetNs = 1_000_000_000L / limit
            val elapsedNs = System.nanoTime() - frameStartNs
            val sleepMs = (targetNs - elapsedNs) / 1_000_000L
            if (sleepMs in 1..40) {
                try { Thread.sleep(sleepMs) } catch (_: InterruptedException) {}
            }
        }
    }

    private fun updateMovement(dt: Float) {
        val speed = 4.2f
        val fwdX = -sin(camYaw)
        val fwdZ = -cos(camYaw)
        val rightX = cos(camYaw)
        val rightZ = -sin(camYaw)

        val wantVx = (fwdX * joyY + rightX * joyX) * speed
        val wantVz = (fwdZ * joyY + rightZ * joyX) * speed
        val smooth = 1f - kotlin.math.exp(-dt * 9f)
        velX += (wantVx - velX) * smooth
        velZ += (wantVz - velZ) * smooth

        camX += velX * dt
        camZ += velZ * dt

        val spd = kotlin.math.hypot(velX, velZ)
        if (spd > 0.25f) bobPhase += dt * spd * 2.5f

        when (currentRoom) {
            RoomType.LOBBY -> {
                camX = camX.coerceIn(-5.6f, 5.6f)
                camZ = camZ.coerceIn(-5.6f, 5.6f)
                if (portalCooldown <= 0f) {
                    if (camX < -2.3f && camZ < -4.2f) {
                        teleportToRoom(RoomType.PHOTOS)
                    } else if (camX > 2.3f && camZ < -4.2f) {
                        teleportToRoom(RoomType.VIDEOS)
                    }
                }
            }
            RoomType.PHOTOS -> {
                val pairs = max(6, (photos.size + 1) / 2)
                val maxDepth = pairs * 4.4f + 4.0f
                camX = camX.coerceIn(-3.1f, 3.1f)
                camZ = camZ.coerceIn(-maxDepth, 3.4f)
                if (portalCooldown <= 0f && camZ > 2.95f && abs(camX) < 1.6f) {
                    teleportToRoom(RoomType.LOBBY)
                }
            }
            RoomType.VIDEOS -> {
                camX = camX.coerceIn(-4.6f, 4.6f)
                camZ = camZ.coerceIn(-3.2f, 5.2f)
                if (portalCooldown <= 0f && camZ > 4.65f && abs(camX) < 1.6f) {
                    teleportToRoom(RoomType.LOBBY)
                }
            }
        }
    }

    private fun renderLobby() {
        val wR = lerp(0.11f, 0.90f, currentDay)
        val wG = lerp(0.12f, 0.87f, currentDay)
        val wB = lerp(0.16f, 0.81f, currentDay)
        val fR = lerp(0.24f, 0.84f, currentDay)
        val fG = lerp(0.25f, 0.80f, currentDay)
        val fB = lerp(0.30f, 0.72f, currentDay)

        // Floor & Ceiling (13m x 13m luxury atrium)
        drawPlane(0f, 0f, 0f, -90f, 0f, 13f, 13f, fR, fG, fB, floorTexId, 0f, 0.75f)
        drawPlane(0f, 4.8f, 0f, 90f, 0f, 13f, 13f, wR * 0.75f, wG * 0.75f, wB * 0.78f, 0, 0f, 0f)

        // 4 Walls
        drawPlane(0f, 2.4f, -6.5f, 0f, 0f, 13f, 4.8f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(0f, 2.4f, 6.5f, 0f, 180f, 13f, 4.8f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(-6.5f, 2.4f, 0f, 0f, 90f, 13f, 4.8f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(6.5f, 2.4f, 0f, 0f, -90f, 13f, 4.8f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)

        // Skylight glowing panel + gold floor guide strips
        drawPlane(0f, 4.76f, 0f, 90f, 0f, 4.2f, 4.2f, 1f, 0.92f, 0.76f, 0, 0.85f, 0f)
        drawBox(0f, 0.01f, -1.5f, 0.06f, 0.02f, 7.2f, 0.85f, 0.67f, 0.36f, 0.35f, 0.8f)

        // Center pedestal monument
        drawBox(0f, 0.45f, -0.8f, 1.1f, 0.9f, 1.1f, 0.16f, 0.17f, 0.22f, 0.05f, 0.6f)
        drawBox(0f, 0.94f, -0.8f, 1.22f, 0.06f, 1.22f, 0.85f, 0.67f, 0.36f, 0.25f, 0.9f)

        // Left Portal -> PHOTOS GALLERY (gold arch)
        drawPortal(-3.4f, -6.38f, 0.85f, 0.67f, 0.36f, signPhotosTexId)

        // Right Portal -> 3D CINEMA (purple-blue arch)
        drawPortal(3.4f, -6.38f, 0.62f, 0.42f, 1.0f, signVideosTexId)

        // Side wing preview sign (Audio & Documents future expansion)
        drawBox(-6.35f, 2.15f, 0f, 0.12f, 1.45f, 2.8f, 0.18f, 0.20f, 0.25f, 0.08f, 0.5f)
        drawPlane(-6.27f, 2.15f, 0f, 0f, 90f, 2.5f, 1.15f, 1f, 1f, 1f, signComingSoonTexId, 0.45f, 0f)
    }

    private fun drawPortal(cx: Float, cz: Float, r: Float, g: Float, b: Float, signTex: Int) {
        // Dark portal recess
        drawPlane(cx, 1.75f, cz + 0.05f, 0f, 0f, 2.5f, 3.5f, r * 0.16f, g * 0.16f, b * 0.20f, 0, 0.45f, 0.3f)
        // Glowing pillars & lintel
        drawBox(cx - 1.38f, 1.85f, cz + 0.18f, 0.22f, 3.7f, 0.35f, r, g, b, 0.45f, 0.9f)
        drawBox(cx + 1.38f, 1.85f, cz + 0.18f, 0.22f, 3.7f, 0.35f, r, g, b, 0.45f, 0.9f)
        drawBox(cx, 3.72f, cz + 0.18f, 3.0f, 0.22f, 0.38f, r, g, b, 0.45f, 0.9f)
        // Overhead sign plaque
        drawPlane(cx, 2.35f, cz + 0.12f, 0f, 0f, 2.2f, 1.0f, 1f, 1f, 1f, signTex, 0.55f, 0f)
    }

    private fun renderPhotosRoom() {
        val list = photos
        val spacing = 4.4f
        val halfW = 3.9f
        val wallH = 4.6f
        val pairs = max(6, (list.size + 1) / 2)
        val corridorLen = pairs * spacing + 8f

        val wR = lerp(0.11f, 0.91f, currentDay)
        val wG = lerp(0.12f, 0.88f, currentDay)
        val wB = lerp(0.16f, 0.82f, currentDay)
        val fR = lerp(0.24f, 0.84f, currentDay)
        val fG = lerp(0.25f, 0.80f, currentDay)
        val fB = lerp(0.30f, 0.72f, currentDay)

        // Render sliding architectural segment around player (keeps geometry tiny even for 1200 photos)
        val segZ = floor(camZ / 4f) * 4f
        val spanLen = 44f
        drawPlane(0f, 0f, segZ - 8f, -90f, 0f, halfW * 2f, spanLen, fR, fG, fB, floorTexId, 0f, 0.8f)
        drawPlane(0f, wallH, segZ - 8f, 90f, 0f, halfW * 2f, spanLen, wR * 0.75f, wG * 0.75f, wB * 0.78f, 0, 0f, 0f)
        drawPlane(-halfW, wallH * 0.5f, segZ - 8f, 0f, 90f, spanLen, wallH, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(halfW, wallH * 0.5f, segZ - 8f, 0f, -90f, spanLen, wallH, wR, wG, wB, 0, 0f, 0.06f)

        // Ceiling skylight strip & floor brass guide lines
        drawPlane(0f, wallH - 0.03f, segZ - 8f, 90f, 0f, 1.4f, spanLen, 1f, 0.94f, 0.82f, 0, lerp(0.45f, 0.95f, currentDay), 0f)
        drawBox(0f, 0.01f, segZ - 8f, 0.05f, 0.02f, spanLen, 0.85f, 0.67f, 0.36f, 0.30f, 0.8f)

        // Entrance back wall + Lobby Exit sign
        drawPlane(0f, wallH * 0.5f, 3.8f, 0f, 180f, halfW * 2f, wallH, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(0f, 2.2f, 3.72f, 0f, 180f, 2.2f, 1.0f, 1f, 1f, 1f, signLobbyTexId, 0.5f, 0f)

        // End wall
        val endZ = -(corridorLen - 3.8f)
        if (abs(camZ - endZ) < 34f) {
            drawPlane(0f, wallH * 0.5f, endZ, 0f, 0f, halfW * 2f, wallH, wR, wG, wB, 0, 0f, 0.06f)
        }

        // SLIDING WINDOW POOLING: only draw & stream textures for photos near the player!
        val centerPair = max(0, ((-camZ - 1.5f) / spacing).toInt())
        val minPair = max(0, centerPair - 4)
        val maxPair = min(pairs - 1, centerPair + 5)

        for (p in minPair..maxPair) {
            val zPos = -(2.2f + p * spacing)
            val leftIdx = p * 2
            val rightIdx = p * 2 + 1
            if (leftIdx < list.size) {
                drawFramedPhoto(list[leftIdx], -halfW + 0.04f, 1.95f, zPos, 90f)
            }
            if (rightIdx < list.size) {
                drawFramedPhoto(list[rightIdx], halfW - 0.04f, 1.95f, zPos, -90f)
            }
        }

        // Trim GPU texture cache if too many textures loaded
        if (loadedTextures.size > 34) {
            evictOldestTextures(26)
        }
    }

    private fun drawFramedPhoto(item: MediaItem, x: Float, y: Float, z: Float, rotY: Float) {
        val aspect = item.aspectRatio
        val maxW = 2.45f
        val maxH = 1.85f
        val pw: Float
        val ph: Float
        if (aspect > maxW / maxH) {
            pw = maxW
            ph = maxW / aspect
        } else {
            ph = maxH
            pw = maxH * aspect
        }

        val border = 0.14f
        val nx = if (rotY > 0f) 1f else -1f

        // Beveled metallic brass outer frame
        drawBox(x + nx * 0.04f, y, z, 0.08f, ph + border * 2f, pw + border * 2f, 0.78f, 0.61f, 0.32f, 0.10f, 0.9f)
        // Crisp off-white museum mat board
        drawBox(x + nx * 0.06f, y, z, 0.06f, ph + 0.09f, pw + 0.09f, 0.94f, 0.92f, 0.87f, 0.05f, 0.1f)
        // Overhead track spotlight bar
        drawBox(x + nx * 0.25f, y + ph * 0.5f + 0.45f, z, 0.10f, 0.07f, 0.55f, 0.14f, 0.15f, 0.18f, 0.08f, 0.7f)
        drawBox(x + nx * 0.28f, y + ph * 0.5f + 0.40f, z, 0.06f, 0.04f, 0.18f, 1.0f, 0.88f, 0.65f, 0.95f, 0f)

        // Photo texture (streamed async on background thread)
        val texId = getOrRequestTexture(item)
        if (texId != 0) {
            drawPlane(x + nx * 0.098f, y, z, 0f, rotY, pw, ph, 1f, 1f, 1f, texId, lerp(0.32f, 0.12f, currentDay), 0.05f)
        } else {
            // Subtle warm placeholder while decoding (milliseconds)
            drawPlane(x + nx * 0.098f, y, z, 0f, rotY, pw, ph, 0.18f, 0.19f, 0.24f, 0, 0.15f, 0f)
        }
    }

    private fun renderVideosRoom() {
        val wR = lerp(0.07f, 0.82f, currentDay)
        val wG = lerp(0.075f, 0.80f, currentDay)
        val wB = lerp(0.11f, 0.76f, currentDay)
        val fR = lerp(0.18f, 0.76f, currentDay)
        val fG = lerp(0.19f, 0.73f, currentDay)
        val fB = lerp(0.24f, 0.68f, currentDay)

        // Cinema enclosure (11m wide x 10.5m deep)
        drawPlane(0f, 0f, 1.0f, -90f, 0f, 11f, 10.5f, fR, fG, fB, floorTexId, 0f, 0.7f)
        drawPlane(0f, 4.6f, 1.0f, 90f, 0f, 11f, 10.5f, wR * 0.7f, wG * 0.7f, wB * 0.75f, 0, 0f, 0f)
        drawPlane(0f, 2.3f, -4.25f, 0f, 0f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(0f, 2.3f, 6.25f, 0f, 180f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(-5.5f, 2.3f, 1.0f, 0f, 90f, 10.5f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.95f, 0, 0f, 0.08f)
        drawPlane(5.5f, 2.3f, 1.0f, 0f, -90f, 10.5f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.95f, 0, 0f, 0.08f)

        // Ambient cinema accent strips
        drawBox(-5.42f, 3.9f, 1.0f, 0.06f, 0.08f, 9.6f, 0.62f, 0.42f, 1.0f, 0.85f, 0f)
        drawBox(5.42f, 3.9f, 1.0f, 0.06f, 0.08f, 9.6f, 0.62f, 0.42f, 1.0f, 0.85f, 0f)

        // Back exit sign to Central Lobby
        drawPlane(0f, 2.2f, 6.15f, 0f, 180f, 2.2f, 1.0f, 1f, 1f, 1f, signLobbyTexId, 0.5f, 0f)

        // Luxury Media Console under TV
        drawBox(0f, 0.35f, -3.75f, 5.2f, 0.70f, 0.75f, 0.14f, 0.13f, 0.16f, 0.05f, 0.6f)
        drawBox(0f, 0.72f, -3.75f, 5.3f, 0.04f, 0.80f, 0.82f, 0.65f, 0.35f, 0.25f, 0.9f)

        // Left & Right Hi-Fi Tower Speakers
        for (sx in listOf(-3.45f, 3.45f)) {
            drawBox(sx, 1.15f, -3.75f, 0.65f, 2.3f, 0.62f, 0.10f, 0.10f, 0.13f, 0.05f, 0.5f)
            drawBox(sx, 1.70f, -3.42f, 0.40f, 0.40f, 0.06f, 0.65f, 0.48f, 0.95f, 0.55f, 0.8f)
            drawBox(sx, 0.85f, -3.42f, 0.46f, 0.46f, 0.06f, 0.85f, 0.67f, 0.36f, 0.35f, 0.8f)
        }

        // Giant 3D TV / Cinema Screen Bezel (16:9 -> 5.6m x 3.15m)
        val tvW = 5.6f
        val tvH = 3.15f
        val tvY = 2.48f
        val tvZ = -4.10f
        drawBox(0f, tvY, tvZ - 0.06f, tvW + 0.26f, tvH + 0.26f, 0.12f, 0.08f, 0.08f, 0.10f, 0.08f, 0.9f)

        // Draw Live Hardware Video Texture OR Fallback Poster on the 3D TV
        if (videoPlaying && videoTexId != 0 && videos.isNotEmpty()) {
            videoShader.use()
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, 0f, tvY, tvZ + 0.02f)
            Matrix.scaleM(modelMatrix, 0, tvW, tvH, 1f)
            Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
            GLES20.glUniformMatrix4fv(videoShader.uMvp, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(videoShader.uTexMatrix, 1, false, videoTexMatrix, 0)
            videoShader.bindExternalTexture(videoTexId)
            unitPlane.drawVideo(videoShader)
            litShader.use()
        } else {
            val activeVid = videos.getOrNull(currentVideoIndex)
            val posterTex = if (activeVid != null) getOrRequestTexture(activeVid) else signVideosTexId
            drawPlane(0f, tvY, tvZ + 0.02f, 0f, 0f, tvW, tvH, 1f, 1f, 1f, if (posterTex != 0) posterTex else signVideosTexId, 0.55f, 0f)
        }
    }

    private fun updateCrosshairTarget(eyeY: Float) {
        val dirX = -sin(camYaw) * cos(camPitch)
        val dirY = sin(camPitch)
        val dirZ = -cos(camYaw) * cos(camPitch)

        var found = TargetInfo()

        when (currentRoom) {
            RoomType.LOBBY -> {
                if (dirZ < -0.25f) {
                    val t = (-6.3f - camZ) / dirZ
                    if (t in 0.6f..11f) {
                        val hx = camX + dirX * t
                        val hy = eyeY + dirY * t
                        if (hy in 0.5f..3.8f) {
                            if (abs(hx + 3.4f) < 1.5f) {
                                found = TargetInfo(TargetType.PORTAL_PHOTOS, -1, "Enter Photos Gallery")
                            } else if (abs(hx - 3.4f) < 1.5f) {
                                found = TargetInfo(TargetType.PORTAL_VIDEOS, -1, "Enter 3D Cinema")
                            }
                        }
                    }
                }
            }
            RoomType.PHOTOS -> {
                val halfW = 3.9f
                val spacing = 4.4f
                val list = photos
                // Check left or right wall intersection
                if (abs(dirX) > 0.15f) {
                    val sideRight = dirX > 0f
                    val wallX = if (sideRight) halfW - 0.1f else -halfW + 0.1f
                    val t = (wallX - camX) / dirX
                    if (t in 0.5f..7.5f) {
                        val hz = camZ + dirZ * t
                        val hy = eyeY + dirY * t
                        if (hy in 0.75f..3.15f && hz < -0.8f) {
                            val pair = ((-hz - 2.2f) / spacing + 0.5f).toInt()
                            val idx = pair * 2 + if (sideRight) 1 else 0
                            if (pair >= 0 && idx in list.indices) {
                                val frameZ = -(2.2f + pair * spacing)
                                if (abs(hz - frameZ) < 1.45f) {
                                    found = TargetInfo(TargetType.PHOTO, idx, list[idx].title)
                                }
                            }
                        }
                    }
                } else if (dirZ > 0.3f) {
                    val t = (3.7f - camZ) / dirZ
                    if (t in 0.6f..6.5f && abs(camX + dirX * t) < 1.4f) {
                        found = TargetInfo(TargetType.PORTAL_LOBBY, -1, "Return to Central Lobby")
                    }
                }
            }
            RoomType.VIDEOS -> {
                if (dirZ < -0.2f) {
                    val t = (-4.05f - camZ) / dirZ
                    if (t in 0.8f..10f) {
                        val hx = camX + dirX * t
                        val hy = eyeY + dirY * t
                        if (abs(hx) < 2.9f && hy in 0.8f..4.1f) {
                            val title = videos.getOrNull(currentVideoIndex)?.title ?: "3D Cinema Screen"
                            found = TargetInfo(TargetType.CINEMA_SCREEN, currentVideoIndex, title)
                        }
                    }
                } else if (dirZ > 0.3f) {
                    val t = (6.1f - camZ) / dirZ
                    if (t in 0.6f..6.5f && abs(camX + dirX * t) < 1.4f) {
                        found = TargetInfo(TargetType.PORTAL_LOBBY, -1, "Return to Central Lobby")
                    }
                }
            }
        }

        if (found != lastTarget) {
            lastTarget = found
            onTargetChanged(found)
        }
    }

    private fun drawPlane(
        x: Float, y: Float, z: Float,
        rotX: Float, rotY: Float,
        sx: Float, sy: Float,
        r: Float, g: Float, b: Float,
        texId: Int, emissive: Float, spec: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        if (rotY != 0f) Matrix.rotateM(modelMatrix, 0, rotY, 0f, 1f, 0f)
        if (rotX != 0f) Matrix.rotateM(modelMatrix, 0, rotX, 1f, 0f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, 1f)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, emissive)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        if (texId != 0) {
            GLES20.glUniform1f(litShader.uUseTexture, 1f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glUniform1i(litShader.uTexture, 0)
        } else {
            GLES20.glUniform1f(litShader.uUseTexture, 0f)
        }
        unitPlane.drawLit(litShader)
    }

    private fun drawBox(
        x: Float, y: Float, z: Float,
        sx: Float, sy: Float, sz: Float,
        r: Float, g: Float, b: Float,
        emissive: Float, spec: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, emissive)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)
    }

    private fun getOrRequestTexture(item: MediaItem): Int {
        val existing = loadedTextures[item.id]
        if (existing != null) {
            textureLastUsed[item.id] = frameCounter
            return existing
        }
        if (inFlightLoads.add(item.id)) {
            decodeExecutor.execute {
                val bmp = MediaRepository.decodeWallBitmap(context, item, 512)
                if (bmp != null) {
                    pendingUploads.offer(item.id to bmp)
                } else {
                    inFlightLoads.remove(item.id)
                }
            }
        }
        return 0
    }

    private fun processPendingTextureUpload() {
        val pair = pendingUploads.poll() ?: return
        val (id, bmp) = pair
        try {
            val texId = uploadBitmapTexture(bmp, repeat = false)
            loadedTextures[id] = texId
            textureLastUsed[id] = frameCounter
        } finally {
            bmp.recycle()
            inFlightLoads.remove(id)
        }
    }

    private fun evictOldestTextures(targetSize: Int) {
        val sorted = textureLastUsed.entries.sortedBy { it.value }
        val toRemove = loadedTextures.size - targetSize
        if (toRemove <= 0) return
        val ids = IntArray(1)
        for (i in 0 until min(toRemove, sorted.size)) {
            val key = sorted[i].key
            val tex = loadedTextures.remove(key) ?: continue
            textureLastUsed.remove(key)
            ids[0] = tex
            GLES20.glDeleteTextures(1, ids, 0)
        }
    }

    private fun setupVideoSurfaceTexture() {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        videoTexId = ids[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, videoTexId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        Matrix.setIdentityM(videoTexMatrix, 0)
        videoSurfaceTexture?.release()
        videoSurface?.release()
        val st = SurfaceTexture(videoTexId)
        st.setOnFrameAvailableListener { hasVideoFrame = true }
        val surface = Surface(st)
        videoSurfaceTexture = st
        videoSurface = surface
        onVideoSurfaceReady(surface)
    }

    private fun uploadBitmapTexture(bitmap: Bitmap, repeat: Boolean): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        val wrap = if (repeat) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrap)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrap)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return texId
    }

    private fun createFloorBitmap(): Bitmap {
        val size = 512
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFFC8C8CE.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0x18000000
        p.strokeWidth = 3f
        val step = size / 4f
        for (i in 0..4) {
            c.drawLine(i * step, 0f, i * step, size.toFloat(), p)
            c.drawLine(0f, i * step, size.toFloat(), i * step, p)
        }
        return bmp
    }

    private fun createSignBitmap(title: String, subtitle: String, accent: Int): Bitmap {
        val w = 768
        val h = 340
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0xFF151622.toInt(), 0xFF0A0B12.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bg)

        val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
        c.drawRect(14f, 14f, w - 14f, h - 14f, border)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accent
            textSize = 58f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(title, w * 0.5f, h * 0.48f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 240, 236, 226)
            textSize = 29f
            textAlign = Paint.Align.CENTER
        }
        c.drawText(subtitle, w * 0.5f, h * 0.72f, subPaint)
        return bmp
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun release() {
        decodeExecutor.shutdownNow()
        videoSurface?.release()
        videoSurfaceTexture?.release()
        videoSurface = null
        videoSurfaceTexture = null
    }
}
