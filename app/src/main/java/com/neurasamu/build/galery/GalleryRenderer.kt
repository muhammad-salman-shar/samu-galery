package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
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
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class TargetType {
    NONE,
    PHOTO,
    GATE_CINEMA,
    GATE_PHOTOS,
    SOFA_SIT,
    SOFA_STAND,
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
    private val onCinemaAudioFactor: (Float) -> Unit,
    private val onVideoSurfaceReady: (Surface) -> Unit
) : GLSurfaceView.Renderer {

    private lateinit var litShader: LitShader
    private lateinit var videoShader: VideoOesShader
    private lateinit var unitPlane: GlMesh
    private lateinit var unitBox: GlMesh
    private lateinit var cylZ: GlMesh
    private lateinit var cylY: GlMesh

    // Static procedural textures
    private var floorTexId = 0
    private var glowTexId = 0
    private var signPhotosTexId = 0
    private var signVideosTexId = 0
    private var signComingSoonTexId = 0

    // Hardware zero-copy Video SurfaceTexture
    private var videoTexId = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    @Volatile private var hasVideoFrame = false
    @Volatile private var videoPlaying = false
    @Volatile private var currentVideoAspect = 16f / 9f
    private val videoTexMatrix = FloatArray(16)

    // Photo & Video lists
    @Volatile private var photos: List<MediaItem> = MediaRepository.createProceduralGallery()
    @Volatile private var videos: List<MediaItem> = emptyList()
    @Volatile private var currentVideoIndex = 0

    // Async texture streaming pool + TRUE decoded pixel aspect ratio map!
    private val decodeExecutor = Executors.newFixedThreadPool(2)
    private val loadedTextures = ConcurrentHashMap<Long, Int>()
    private val textureAspects = ConcurrentHashMap<Long, Float>()
    private val textureLastUsed = ConcurrentHashMap<Long, Long>()
    private val pendingUploads = ConcurrentLinkedQueue<Pair<Long, Bitmap>>()
    private val inFlightLoads = Collections.synchronizedSet(HashSet<Long>())
    private var frameCounter = 0L

    // Connected World Room & Door states
    @Volatile var currentRoom: RoomType = RoomType.LOBBY
        private set
    @Volatile private var cinemaDoorWantedOpen = false
    @Volatile private var photosDoorWantedOpen = false
    private var cinemaDoorAngle = 0f
    private var photosDoorAngle = 0f

    // Sofa sitting state
    @Volatile private var isSeated = false
    private var seatEyeHeight = 1.68f

    // Player & input state
    @Volatile private var joyX = 0f
    @Volatile private var joyY = 0f
    @Volatile private var headBobEnabled = true
    @Volatile private var targetDay = 0f
    private var currentDay = 0f

    private var camX = 0f
    private var camZ = 2.6f
    private var camYaw = 0f
    private var camPitch = 0f
    private var velX = 0f
    private var velZ = 0f
    private var bobPhase = 0f
    private var animTime = 0f

    // Pre-allocated matrices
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
    private var audioUpdateAccum = 0f
    private var lastAudioFactor = -1f

    // Contextual action target
    private var lastTarget = TargetInfo()

    fun setMedia(photoList: List<MediaItem>, videoList: List<MediaItem>) {
        photos = if (photoList.isEmpty()) MediaRepository.createProceduralGallery() else photoList
        videos = videoList
        if (currentVideoIndex >= videos.size) currentVideoIndex = 0
        videos.getOrNull(currentVideoIndex)?.let { currentVideoAspect = it.aspectRatio }
    }

    fun setJoystick(x: Float, y: Float) {
        joyX = x
        joyY = y
        if (isSeated && hypot(x, y) > 0.35f) {
            standUpFromSofa()
        }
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

    fun setVideoAspectRatio(aspect: Float) {
        if (aspect > 0.1f && aspect.isFinite()) {
            currentVideoAspect = aspect.coerceIn(0.40f, 2.55f)
        }
    }

    fun toggleCinemaGate() {
        cinemaDoorWantedOpen = !cinemaDoorWantedOpen
    }

    fun togglePhotosGate() {
        photosDoorWantedOpen = !photosDoorWantedOpen
    }

    fun sitOnSofa() {
        isSeated = true
        velX = 0f
        velZ = 0f
        camX = 0f
        camZ = -10.35f
        camYaw = 0f
        camPitch = 0.06f
    }

    fun standUpFromSofa() {
        if (!isSeated) return
        isSeated = false
        camX = 0f
        camZ = -8.75f
    }

    fun teleportToRoom(room: RoomType) {
        isSeated = false
        velX = 0f
        velZ = 0f
        camPitch = 0f
        when (room) {
            RoomType.LOBBY -> {
                camX = 0f
                camZ = 2.4f
                camYaw = 0f
            }
            RoomType.PHOTOS -> {
                camX = -7.8f
                camZ = 0f
                camYaw = (PI * 0.5).toFloat()
            }
            RoomType.VIDEOS -> {
                camX = 0f
                camZ = -8.2f
                camYaw = 0f
            }
        }
        updateCurrentRoomIfChanged()
    }

    fun teleportToPhoto(index: Int) {
        if (photos.isEmpty()) return
        val safeIdx = index.coerceIn(0, photos.lastIndex)
        isSeated = false
        velX = 0f
        velZ = 0f
        val pair = safeIdx / 2
        val isSouth = (safeIdx % 2 == 1)
        val photoX = -(9.0f + pair * 4.4f)
        camX = photoX
        camZ = if (isSouth) 1.25f else -1.25f
        camYaw = if (isSouth) PI.toFloat() else 0f
        camPitch = 0.08f
        updateCurrentRoomIfChanged()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        litShader = LitShader()
        videoShader = VideoOesShader()
        unitPlane = MeshBuilder.createUnitPlane()
        unitBox = MeshBuilder.createUnitBox()
        cylZ = MeshBuilder.createUnitCylinderZ(24)
        cylY = MeshBuilder.createUnitCylinderY(20)

        floorTexId = uploadBitmapTexture(createFloorBitmap(), repeat = true)
        glowTexId = uploadBitmapTexture(createSoftGlowBitmap(), repeat = false)
        signPhotosTexId = uploadBitmapTexture(
            createSignBitmap("PHOTOS GALLERY", "Open gate to enter", 0xFFD8AB5C.toInt()),
            repeat = false
        )
        signVideosTexId = uploadBitmapTexture(
            createSignBitmap("CINEMA ROOM", "Private theater & live TV", 0xFF9D6BFF.toInt()),
            repeat = false
        )
        signComingSoonTexId = uploadBitmapTexture(
            createSignBitmap("AUDIO & DOCS", "Coming in next wing", 0xFF7FD6A4.toInt()),
            repeat = false
        )

        setupVideoSurfaceTexture()
        loadedTextures.clear()
        textureAspects.clear()
        inFlightLoads.clear()
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        val safeW = max(1, width)
        val safeH = max(1, height)
        GLES20.glViewport(0, 0, safeW, safeH)
        val aspect = safeW.toFloat() / safeH.toFloat()
        val fov = if (aspect < 1f) 72f else 62f
        Matrix.perspectiveM(projMatrix, 0, fov, aspect, 0.12f, 75f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val frameStartNs = System.nanoTime()
        val dt = ((frameStartNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = frameStartNs
        frameCounter++
        animTime += dt

        currentDay += (targetDay - currentDay) * min(1f, dt * 3.5f)
        val targetCinemaDeg = if (cinemaDoorWantedOpen) 88f else 0f
        val targetPhotosDeg = if (photosDoorWantedOpen) 88f else 0f
        cinemaDoorAngle += (targetCinemaDeg - cinemaDoorAngle) * min(1f, dt * 6.5f)
        photosDoorAngle += (targetPhotosDeg - photosDoorAngle) * min(1f, dt * 6.5f)

        val wantEye = if (isSeated) 1.24f else 1.68f
        seatEyeHeight += (wantEye - seatEyeHeight) * min(1f, dt * 8f)

        if (hasVideoFrame) {
            hasVideoFrame = false
            try {
                videoSurfaceTexture?.updateTexImage()
                videoSurfaceTexture?.getTransformMatrix(videoTexMatrix)
            } catch (_: Throwable) {}
        }

        processPendingTextureUpload()
        updateMovement(dt)

        audioUpdateAccum += dt
        if (audioUpdateAccum >= 0.06f) {
            audioUpdateAccum = 0f
            updateSpatialAudio()
        }

        val bob = if (!isSeated && headBobEnabled) {
            sin(bobPhase) * 0.030f * min(1f, hypot(velX, velZ) / 3f)
        } else 0f
        val eyeY = seatEyeHeight + bob
        val lookX = camX - sin(camYaw) * cos(camPitch)
        val lookY = eyeY + sin(camPitch)
        val lookZ = camZ - cos(camYaw) * cos(camPitch)
        Matrix.setLookAtM(viewMatrix, 0, camX, eyeY, camZ, lookX, lookY, lookZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        val fogR = lerp(0.040f, 0.89f, currentDay)
        val fogG = lerp(0.045f, 0.86f, currentDay)
        val fogB = lerp(0.070f, 0.80f, currentDay)
        GLES20.glClearColor(fogR, fogG, fogB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        litShader.use()
        GLES20.glUniform3f(litShader.uCameraPos, camX, eyeY, camZ)
        GLES20.glUniform3f(
            litShader.uAmbientColor,
            lerp(0.22f, 0.62f, currentDay),
            lerp(0.22f, 0.60f, currentDay),
            lerp(0.27f, 0.56f, currentDay)
        )
        GLES20.glUniform3f(litShader.uSunDir, 0.25f, 0.92f, 0.28f)
        GLES20.glUniform3f(
            litShader.uSunColor,
            lerp(0.16f, 0.52f, currentDay),
            lerp(0.16f, 0.49f, currentDay),
            lerp(0.22f, 0.43f, currentDay)
        )
        GLES20.glUniform3f(litShader.uFogColor, fogR, fogG, fogB)
        GLES20.glUniform1f(litShader.uFogNear, lerp(11f, 20f, currentDay))
        GLES20.glUniform1f(litShader.uFogFar, lerp(40f, 62f, currentDay))
        GLES20.glUniform3f(litShader.uLightPos, camX, 3.6f, camZ)
        GLES20.glUniform3f(
            litShader.uLightColor,
            1.0f,
            lerp(0.84f, 0.94f, currentDay),
            lerp(0.62f, 0.85f, currentDay)
        )
        GLES20.glUniform1f(litShader.uLightIntensity, lerp(1.30f, 0.55f, currentDay))

        val showLobby = (currentRoom == RoomType.LOBBY) ||
            (currentRoom == RoomType.VIDEOS && cinemaDoorAngle > 2f) ||
            (currentRoom == RoomType.PHOTOS && photosDoorAngle > 2f)
        val showCinema = (currentRoom == RoomType.VIDEOS) ||
            (currentRoom == RoomType.LOBBY && cinemaDoorAngle > 2f)
        val showPhotos = (currentRoom == RoomType.PHOTOS) ||
            (currentRoom == RoomType.LOBBY && photosDoorAngle > 2f)

        if (showLobby) renderLobby()
        if (showPhotos) renderPhotosRoom()
        if (showCinema) renderCinemaRoom()
        renderSwingingDoors()

        updateContextualTarget(eyeY)

        fpsAccumSec += dt
        fpsFrames++
        if (fpsAccumSec >= 0.5f) {
            val fps = (fpsFrames / fpsAccumSec).toInt().coerceAtLeast(1)
            fpsAccumSec = 0f
            fpsFrames = 0
            onFpsUpdate(fps)
        }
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
        if (isSeated) {
            velX = 0f
            velZ = 0f
            return
        }

        val speed = 4.2f
        val fwdX = -sin(camYaw)
        val fwdZ = -cos(camYaw)
        val rightX = cos(camYaw)
        val rightZ = -sin(camYaw)

        val wantVx = (fwdX * joyY + rightX * joyX) * speed
        val wantVz = (fwdZ * joyY + rightZ * joyX) * speed
        val smooth = 1f - exp(-dt * 9f)
        velX += (wantVx - velX) * smooth
        velZ += (wantVz - velZ) * smooth

        applyConnectedCollision(camX + velX * dt, camZ + velZ * dt)

        val spd = hypot(velX, velZ)
        if (spd > 0.25f) bobPhase += dt * spd * 2.5f

        updateCurrentRoomIfChanged()
    }

    private fun applyConnectedCollision(nx: Float, nz: Float) {
        val cinemaOpen = cinemaDoorAngle > 45f
        val photosOpen = photosDoorAngle > 45f

        var x = nx
        var z = nz

        val pairs = max(6, (photos.size + 1) / 2)
        val maxPhotoEndX = -(9.0f + pairs * 4.4f + 2.0f)

        when {
            camZ < -6.0f -> {
                if (z > -6.35f) {
                    if (cinemaOpen && abs(x) < 0.92f) {
                        x = x.coerceIn(-0.92f, 0.92f)
                    } else {
                        z = -6.35f
                    }
                }
                if (z <= -6.35f) {
                    x = x.coerceIn(-5.05f, 5.05f)
                    z = z.coerceIn(-14.85f, -6.35f)
                    if (x in -1.95f..1.95f && z in -10.95f..-9.55f) {
                        if (abs(camZ - (-9.55f)) < abs(camZ - (-10.95f))) z = -9.55f else z = -10.95f
                    }
                    if (x in -1.25f..1.25f && z in -12.75f..-11.55f) {
                        if (abs(camZ - (-11.55f)) < abs(camZ - (-12.75f))) z = -11.55f else z = -12.75f
                    }
                }
            }
            camX < -6.0f -> {
                if (x > -6.35f) {
                    if (photosOpen && abs(z) < 0.92f) {
                        z = z.coerceIn(-0.92f, 0.92f)
                    } else {
                        x = -6.35f
                    }
                }
                if (x <= -6.35f) {
                    z = z.coerceIn(-3.35f, 3.35f)
                    x = x.coerceIn(maxPhotoEndX, -6.35f)
                }
            }
            else -> {
                if (z < -5.55f) {
                    if (cinemaOpen && abs(x) < 0.92f) {
                        x = x.coerceIn(-0.92f, 0.92f)
                    } else {
                        z = -5.55f
                    }
                }
                if (x < -5.55f) {
                    if (photosOpen && abs(z) < 0.92f) {
                        z = z.coerceIn(-0.92f, 0.92f)
                    } else {
                        x = -5.55f
                    }
                }
                if (x >= -5.55f && z >= -5.55f) {
                    x = x.coerceIn(-5.55f, 5.55f)
                    z = z.coerceIn(-5.55f, 5.55f)
                    if (x in -0.95f..0.95f && z in -1.35f..0.55f) {
                        val dxL = abs(x - (-0.95f))
                        val dxR = abs(x - 0.95f)
                        val dzF = abs(z - 0.55f)
                        val dzB = abs(z - (-1.35f))
                        val m = min(min(dxL, dxR), min(dzF, dzB))
                        when (m) {
                            dxL -> x = -0.95f
                            dxR -> x = 0.95f
                            dzF -> z = 0.55f
                            else -> z = -1.35f
                        }
                    }
                }
            }
        }

        camX = x
        camZ = z
    }

    private fun updateCurrentRoomIfChanged() {
        val detected = when {
            camZ < -6.0f -> RoomType.VIDEOS
            camX < -6.0f -> RoomType.PHOTOS
            else -> RoomType.LOBBY
        }
        if (detected != currentRoom) {
            currentRoom = detected
            onRoomChanged(detected)
        }
    }

    private fun updateSpatialAudio() {
        val dist = hypot(camX - 0f, camZ - (-16.3f))
        val vol: Float = if (camZ < -6.0f) {
            (1.0f / (1.0f + 0.0085f * dist * dist)).coerceIn(0.38f, 1.0f)
        } else {
            val distGain = (1.0f / (1.0f + 0.015f * dist * dist)).coerceIn(0.05f, 0.58f)
            val openRatio = (cinemaDoorAngle / 88f).coerceIn(0f, 1f)
            val doorOcclusion = lerp(0.14f, 0.90f, openRatio)
            (distGain * doorOcclusion).coerceIn(0.02f, 0.60f)
        }
        if (abs(vol - lastAudioFactor) > 0.015f) {
            lastAudioFactor = vol
            onCinemaAudioFactor(vol)
        }
    }

    private fun renderLobby() {
        val wR = lerp(0.11f, 0.90f, currentDay)
        val wG = lerp(0.12f, 0.87f, currentDay)
        val wB = lerp(0.16f, 0.81f, currentDay)
        val fR = lerp(0.24f, 0.84f, currentDay)
        val fG = lerp(0.25f, 0.80f, currentDay)
        val fB = lerp(0.30f, 0.72f, currentDay)

        drawPlane(0f, 0f, 0f, -90f, 0f, 12f, 12f, fR, fG, fB, floorTexId, 0f, 0.75f)
        drawPlane(0f, 4.6f, 0f, 90f, 0f, 12f, 12f, wR * 0.75f, wG * 0.75f, wB * 0.78f, 0, 0f, 0f)

        drawPlane(0f, 2.3f, 6.0f, 0f, 180f, 12f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(6.0f, 2.3f, 0f, 0f, -90f, 12f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)

        // North Wall (Z = -6.0) with Cinema doorway
        drawPlane(-3.65f, 2.3f, -6.0f, 0f, 0f, 4.7f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(3.65f, 2.3f, -6.0f, 0f, 0f, 4.7f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(0f, 4.0f, -6.0f, 0f, 0f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.08f)
        drawBox(-1.38f, 1.75f, -5.94f, 0.16f, 3.5f, 0.22f, 0.62f, 0.42f, 1.0f, 0.45f, 0.9f)
        drawBox(1.38f, 1.75f, -5.94f, 0.16f, 3.5f, 0.22f, 0.62f, 0.42f, 1.0f, 0.45f, 0.9f)
        drawBox(0f, 3.48f, -5.94f, 2.92f, 0.16f, 0.24f, 0.62f, 0.42f, 1.0f, 0.45f, 0.9f)
        drawPlane(0f, 4.05f, -5.92f, 0f, 0f, 2.2f, 0.92f, 1f, 1f, 1f, signVideosTexId, 0.55f, 0f)

        // West Wall (X = -6.0) with Photos doorway
        drawPlane(-6.0f, 2.3f, -3.65f, 0f, 90f, 4.7f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(-6.0f, 2.3f, 3.65f, 0f, 90f, 4.7f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(-6.0f, 4.0f, 0f, 0f, 90f, 2.6f, 1.2f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawBox(-5.94f, 1.75f, -1.38f, 0.22f, 3.5f, 0.16f, 0.85f, 0.67f, 0.36f, 0.45f, 0.9f)
        drawBox(-5.94f, 1.75f, 1.38f, 0.22f, 3.5f, 0.16f, 0.85f, 0.67f, 0.36f, 0.45f, 0.9f)
        drawBox(-5.94f, 3.48f, 0f, 0.24f, 0.16f, 2.92f, 0.85f, 0.67f, 0.36f, 0.45f, 0.9f)
        drawPlane(-5.92f, 4.05f, 0f, 0f, 90f, 2.2f, 0.92f, 1f, 1f, 1f, signPhotosTexId, 0.55f, 0f)

        // Skylight & floor guide strips
        drawPlane(0f, 4.56f, 0f, 90f, 0f, 3.8f, 3.8f, 1f, 0.93f, 0.78f, 0, 0.85f, 0f)
        drawBox(0f, 0.01f, -3.0f, 0.06f, 0.02f, 5.6f, 0.62f, 0.42f, 1.0f, 0.40f, 0.8f)
        drawBox(-3.0f, 0.01f, 0f, 5.6f, 0.02f, 0.06f, 0.85f, 0.67f, 0.36f, 0.40f, 0.8f)

        // Center pedestal monument
        drawBox(0f, 0.45f, -0.4f, 1.1f, 0.9f, 1.1f, 0.16f, 0.17f, 0.22f, 0.05f, 0.6f)
        drawBox(0f, 0.94f, -0.4f, 1.22f, 0.06f, 1.22f, 0.85f, 0.67f, 0.36f, 0.25f, 0.9f)

        // East wing preview sign
        drawBox(5.90f, 2.15f, 0f, 0.12f, 1.40f, 2.6f, 0.18f, 0.20f, 0.25f, 0.08f, 0.5f)
        drawPlane(5.82f, 2.15f, 0f, 0f, -90f, 2.4f, 1.1f, 1f, 1f, 1f, signComingSoonTexId, 0.45f, 0f)
    }

    private fun renderSwingingDoors() {
        drawHingedDoor(-1.3f, -6.0f, cinemaDoorAngle, false, 0.62f, 0.42f, 1.0f)
        drawHingedDoor(-6.0f, -1.3f, photosDoorAngle, true, 0.85f, 0.67f, 0.36f)
    }

    private fun drawHingedDoor(
        hingeX: Float,
        hingeZ: Float,
        angleDeg: Float,
        isWestDoor: Boolean,
        accentR: Float,
        accentG: Float,
        accentB: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, hingeX, 1.70f, hingeZ)
        if (isWestDoor) {
            Matrix.rotateM(modelMatrix, 0, -angleDeg, 0f, 1f, 0f)
            Matrix.translateM(modelMatrix, 0, 0f, 0f, 1.30f)
            Matrix.scaleM(modelMatrix, 0, 0.13f, 3.38f, 2.56f)
        } else {
            Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
            Matrix.translateM(modelMatrix, 0, 1.30f, 0f, 0f)
            Matrix.scaleM(modelMatrix, 0, 2.56f, 3.38f, 0.13f)
        }
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, 0.14f, 0.15f, 0.20f, 1f)
        GLES20.glUniform1f(litShader.uEmissive, 0.08f)
        GLES20.glUniform1f(litShader.uSpecular, 0.7f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, hingeX, 1.55f, hingeZ)
        if (isWestDoor) {
            Matrix.rotateM(modelMatrix, 0, -angleDeg, 0f, 1f, 0f)
            Matrix.translateM(modelMatrix, 0, 0f, 0f, 2.25f)
            Matrix.scaleM(modelMatrix, 0, 0.22f, 0.65f, 0.08f)
        } else {
            Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
            Matrix.translateM(modelMatrix, 0, 2.25f, 0f, 0f)
            Matrix.scaleM(modelMatrix, 0, 0.08f, 0.65f, 0.22f)
        }
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, accentR, accentG, accentB, 1f)
        GLES20.glUniform1f(litShader.uEmissive, 0.65f)
        GLES20.glUniform1f(litShader.uSpecular, 0.9f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)
    }

    private fun renderPhotosRoom() {
        val list = photos
        val spacing = 4.4f
        val halfW = 3.9f
        val wallH = 4.6f
        val pairs = max(6, (list.size + 1) / 2)
        val endX = -(9.0f + pairs * spacing + 2.5f)

        val wR = lerp(0.11f, 0.91f, currentDay)
        val wG = lerp(0.12f, 0.88f, currentDay)
        val wB = lerp(0.16f, 0.82f, currentDay)
        val fR = lerp(0.24f, 0.84f, currentDay)
        val fG = lerp(0.25f, 0.80f, currentDay)
        val fB = lerp(0.30f, 0.72f, currentDay)

        val centerX = min(-26f, floor(camX / 4f) * 4f - 8f)
        val spanLen = 44f
        val minX = max(endX, centerX - spanLen * 0.5f)
        val maxX = min(-6.0f, centerX + spanLen * 0.5f)
        val actualLen = max(12f, maxX - minX)
        val midX = (minX + maxX) * 0.5f

        drawPlane(midX, 0f, 0f, -90f, 0f, actualLen, halfW * 2f, fR, fG, fB, floorTexId, 0f, 0.8f)
        drawPlane(midX, wallH, 0f, 90f, 0f, actualLen, halfW * 2f, wR * 0.75f, wG * 0.75f, wB * 0.78f, 0, 0f, 0f)
        drawPlane(midX, wallH * 0.5f, -halfW, 0f, 0f, actualLen, wallH, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(midX, wallH * 0.5f, halfW, 0f, 180f, actualLen, wallH, wR, wG, wB, 0, 0f, 0.06f)

        drawPlane(midX, wallH - 0.03f, 0f, 90f, 0f, actualLen, 1.4f, 1f, 0.94f, 0.82f, 0, lerp(0.45f, 0.95f, currentDay), 0f)
        drawBox(midX, 0.01f, 0f, actualLen, 0.02f, 0.05f, 0.85f, 0.67f, 0.36f, 0.30f, 0.8f)

        drawPlane(-6.0f, 2.3f, -2.6f, 0f, -90f, 2.6f, 4.6f, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(-6.0f, 2.3f, 2.6f, 0f, -90f, 2.6f, 4.6f, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(-6.0f, 4.0f, 0f, 0f, -90f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.06f)

        if (abs(camX - endX) < 34f) {
            drawPlane(endX, wallH * 0.5f, 0f, 0f, 90f, halfW * 2f, wallH, wR, wG, wB, 0, 0f, 0.06f)
        }

        val centerPair = max(0, ((-camX - 9.0f) / spacing).toInt())
        val minPair = max(0, centerPair - 4)
        val maxPair = min(pairs - 1, centerPair + 5)
        for (p in minPair..maxPair) {
            val xPos = -(9.0f + p * spacing)
            val northIdx = p * 2
            val southIdx = p * 2 + 1
            if (northIdx < list.size) {
                drawFramedPhoto(list[northIdx], xPos, 1.95f, -halfW + 0.04f, 0f)
            }
            if (southIdx < list.size) {
                drawFramedPhoto(list[southIdx], xPos, 1.95f, halfW - 0.04f, 180f)
            }
        }

        if (loadedTextures.size > 34) {
            evictOldestTextures(26)
        }
    }

    private fun drawFramedPhoto(item: MediaItem, x: Float, y: Float, z: Float, rotY: Float) {
        // Use TRUE decoded pixel aspect ratio whenever available so frame ALWAYS matches photo!
        val texId = getOrRequestTexture(item)
        val aspect = (textureAspects[item.id] ?: item.aspectRatio).coerceIn(0.40f, 2.55f)

        val maxW = 2.85f
        val maxH = 2.05f
        val pw: Float
        val ph: Float
        if (aspect >= maxW / maxH) {
            pw = maxW
            ph = maxW / aspect
        } else {
            ph = maxH
            pw = maxH * aspect
        }

        val border = 0.13f
        val matPad = 0.055f
        val nz = if (rotY == 0f) 1f else -1f

        drawBox(x, y, z + nz * 0.04f, pw + border * 2f, ph + border * 2f, 0.08f, 0.78f, 0.61f, 0.32f, 0.10f, 0.9f)
        drawBox(x, y, z + nz * 0.06f, pw + matPad * 2f, ph + matPad * 2f, 0.06f, 0.94f, 0.92f, 0.87f, 0.05f, 0.1f)
        drawBox(x, y + ph * 0.5f + 0.44f, z + nz * 0.25f, 0.55f, 0.07f, 0.10f, 0.14f, 0.15f, 0.18f, 0.08f, 0.7f)
        drawBox(x, y + ph * 0.5f + 0.39f, z + nz * 0.28f, 0.18f, 0.04f, 0.06f, 1.0f, 0.88f, 0.65f, 0.95f, 0f)

        if (texId != 0) {
            drawPlane(x, y, z + nz * 0.098f, 0f, rotY, pw, ph, 1f, 1f, 1f, texId, lerp(0.32f, 0.12f, currentDay), 0.05f)
        } else {
            drawPlane(x, y, z + nz * 0.098f, 0f, rotY, pw, ph, 0.18f, 0.19f, 0.24f, 0, 0.15f, 0f)
        }
    }

    private fun renderCinemaRoom() {
        val wR = lerp(0.065f, 0.84f, currentDay)
        val wG = lerp(0.070f, 0.81f, currentDay)
        val wB = lerp(0.105f, 0.76f, currentDay)
        val fR = lerp(0.15f, 0.76f, currentDay)
        val fG = lerp(0.16f, 0.73f, currentDay)
        val fB = lerp(0.21f, 0.68f, currentDay)
        val nightFactor = 1f - currentDay

        drawPlane(0f, 0f, -11.25f, -90f, 0f, 11f, 10.5f, fR, fG, fB, floorTexId, 0f, 0.65f)
        drawPlane(0f, 4.6f, -11.25f, 90f, 0f, 11f, 10.5f, wR * 0.70f, wG * 0.70f, wB * 0.75f, 0, 0f, 0f)
        drawPlane(0f, 2.3f, -16.5f, 0f, 0f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(-5.5f, 2.3f, -11.25f, 0f, 90f, 10.5f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.95f, 0, 0f, 0.08f)
        drawPlane(5.5f, 2.3f, -11.25f, 0f, -90f, 10.5f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.95f, 0, 0f, 0.08f)
        drawPlane(-3.4f, 2.3f, -6.0f, 0f, 180f, 4.2f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(3.4f, 2.3f, -6.0f, 0f, 180f, 4.2f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(0f, 4.0f, -6.0f, 0f, 180f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.08f)

        val rgbR = 0.55f + 0.45f * sin(animTime * 1.1f)
        val rgbG = 0.45f + 0.45f * sin(animTime * 1.1f + 2.1f)
        val rgbB = 0.65f + 0.35f * sin(animTime * 1.1f + 4.2f)
        drawBox(-5.44f, 4.05f, -11.25f, 0.05f, 0.07f, 9.6f, rgbR, rgbG, rgbB, lerp(0.9f, 0.25f, currentDay), 0f)
        drawBox(5.44f, 4.05f, -11.25f, 0.05f, 0.07f, 9.6f, rgbR, rgbG, rgbB, lerp(0.9f, 0.25f, currentDay), 0f)

        // Plush Cinema Rug
        drawBox(0f, 0.015f, -11.2f, 4.4f, 0.03f, 3.8f, 0.14f, 0.11f, 0.19f, 0.04f, 0.05f)

        // 1. LEFT WALL ROUND BULBS (OFF in Night, BRIGHT ON in Day)
        val bulbZs = floatArrayOf(-8.6f, -11.4f, -14.2f)
        for (bz in bulbZs) {
            drawBox(-5.45f, 2.75f, bz, 0.08f, 0.30f, 0.14f, 0.78f, 0.61f, 0.32f, 0.1f, 0.9f)
            drawBox(-5.28f, 2.75f, bz, 0.26f, 0.04f, 0.04f, 0.78f, 0.61f, 0.32f, 0.1f, 0.9f)
            drawCylY(-5.15f, 2.79f, bz, 0.11f, 0.08f, 0.78f, 0.61f, 0.32f, 0.1f, 0.9f)
            val bR = lerp(0.18f, 1.0f, currentDay)
            val bG = lerp(0.18f, 0.94f, currentDay)
            val bB = lerp(0.22f, 0.76f, currentDay)
            drawCylY(-5.15f, 2.94f, bz, 0.22f, 0.24f, bR, bG, bB, lerp(0.03f, 1.35f, currentDay), 0.9f)
        }

        // 2. LUXURY SOFA & COFFEE TABLE
        drawCinemaSofa()
        drawCoffeeTable()

        // 3. MEDIA CONSOLE & PHOTOREALISTIC PROCEDURAL 3D RGB TOWER SPEAKERS
        drawBox(0f, 0.36f, -15.85f, 5.4f, 0.72f, 0.80f, 0.12f, 0.11f, 0.14f, 0.04f, 0.6f)
        drawBox(0f, 0.74f, -15.85f, 5.5f, 0.04f, 0.86f, 0.82f, 0.65f, 0.35f, 0.22f, 0.9f)
        drawBox(0f, 0.84f, -15.65f, 2.4f, 0.13f, 0.20f, 0.08f, 0.08f, 0.10f, 0.08f, 0.85f)
        drawBox(0f, 0.84f, -15.54f, 1.8f, 0.02f, 0.02f, rgbR, rgbG, rgbB, 0.95f, 0f)

        drawProRgbTowerSpeaker(-3.75f, -15.75f, rgbR, rgbG, rgbB)
        drawProRgbTowerSpeaker(3.75f, -15.75f, rgbB, rgbR, rgbG)

        // 4. GIANT 3D TV / CINEMA SCREEN WITH EXACT VIDEO ASPECT RATIO (Landscape = Wide, Portrait = Crisp Pillarboxed)
        val tvMaxW = 5.8f
        val tvMaxH = 3.26f
        val tvY = 2.52f
        val tvZ = -16.28f

        // Sleek brushed metallic bezel + matte-black theater canvas behind video
        drawBox(0f, tvY, tvZ - 0.07f, tvMaxW + 0.24f, tvMaxH + 0.24f, 0.14f, 0.05f, 0.05f, 0.07f, 0.04f, 0.9f)
        drawPlane(0f, tvY, tvZ + 0.005f, 0f, 0f, tvMaxW, tvMaxH, 0.025f, 0.025f, 0.035f, 0, 0.04f, 0.25f)

        val activeVid = videos.getOrNull(currentVideoIndex)
        val vAspect = (if (videoPlaying) currentVideoAspect else (activeVid?.let { textureAspects[it.id] ?: it.aspectRatio } ?: (16f / 9f)))
            .coerceIn(0.40f, 2.55f)

        val drawW: Float
        val drawH: Float
        if (vAspect >= tvMaxW / tvMaxH) {
            drawW = tvMaxW
            drawH = tvMaxW / vAspect
        } else {
            drawH = tvMaxH
            drawW = tvMaxH * vAspect
        }

        if (videoPlaying && videoTexId != 0 && videos.isNotEmpty()) {
            videoShader.use()
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, 0f, tvY, tvZ + 0.022f)
            Matrix.scaleM(modelMatrix, 0, drawW, drawH, 1f)
            Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
            GLES20.glUniformMatrix4fv(videoShader.uMvp, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(videoShader.uTexMatrix, 1, false, videoTexMatrix, 0)
            GLES20.glUniform1f(videoShader.uGlare, currentDay * 0.58f)
            videoShader.bindExternalTexture(videoTexId)
            unitPlane.drawVideo(videoShader)
            litShader.use()
        } else {
            val posterTex = if (activeVid != null) getOrRequestTexture(activeVid) else signVideosTexId
            val pW = if (activeVid != null) drawW else tvMaxW
            val pH = if (activeVid != null) drawH else tvMaxH
            drawPlane(0f, tvY, tvZ + 0.022f, 0f, 0f, pW, pH, 1f, 1f, 1f, if (posterTex != 0) posterTex else signVideosTexId, 0.55f, 0f)
        }

        // 5. TRANSPARENT ADDITIVE LIGHT EFFECTS (Night TV side light spill + Day bulb halos)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)

        if (nightFactor > 0.05f) {
            val pulse = if (videoPlaying) (0.85f + 0.15f * sin(animTime * 2.4f)) else 0.65f
            val spillAlpha = nightFactor * 0.55f * pulse
            val spillR = lerp(0.45f, 0.72f, 0.5f + 0.5f * sin(animTime * 0.7f))
            val spillG = lerp(0.55f, 0.78f, 0.5f + 0.5f * sin(animTime * 0.7f + 1.5f))
            val spillB = 1.0f

            drawGlowPlane(0f, tvY, -16.44f, 0f, 0f, tvMaxW + 3.4f, tvMaxH + 2.2f, spillR, spillG, spillB, spillAlpha)
            drawGlowPlane(-5.42f, tvY, -14.8f, 0f, 90f, 4.2f, 3.6f, spillR, spillG, spillB, spillAlpha * 0.42f)
            drawGlowPlane(5.42f, tvY, -14.8f, 0f, -90f, 4.2f, 3.6f, spillR, spillG, spillB, spillAlpha * 0.42f)
            drawGlowPlane(0f, 0.03f, -14.4f, -90f, 0f, 6.2f, 3.6f, spillR, spillG, spillB, spillAlpha * 0.30f)
        }

        if (currentDay > 0.08f) {
            for (bz in bulbZs) {
                drawGlowPlane(-5.44f, 2.94f, bz, 0f, 90f, 2.2f, 2.2f, 1.0f, 0.90f, 0.65f, currentDay * 0.55f)
            }
            if (!videoPlaying) {
                drawGlowPlane(-1.1f, tvY + 0.2f, tvZ + 0.04f, 0f, 0f, 3.8f, 2.8f, 1.0f, 0.95f, 0.84f, currentDay * 0.28f)
            }
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    // Photorealistic procedural Hi-Fi Tower Speaker with round drivers, concentric cones, RGB LED rings & bass port
    private fun drawProRgbTowerSpeaker(sx: Float, sz: Float, r: Float, g: Float, b: Float) {
        // 4 brass isolation feet
        for (fx in listOf(sx - 0.34f, sx + 0.34f)) {
            for (fz in listOf(sz - 0.28f, sz + 0.28f)) {
                drawCylY(fx, 0.04f, fz, 0.08f, 0.08f, 0.85f, 0.67f, 0.36f, 0.15f, 0.95f)
            }
        }
        // Heavy matte plinth & walnut-obsidian layered cabinet
        drawBox(sx, 0.11f, sz, 0.86f, 0.08f, 0.78f, 0.07f, 0.07f, 0.09f, 0.04f, 0.85f)
        drawBox(sx, 1.32f, sz, 0.74f, 2.34f, 0.68f, 0.11f, 0.10f, 0.13f, 0.04f, 0.65f)
        // Side brushed-wood acoustic cheek panels
        drawBox(sx - 0.38f, 1.32f, sz - 0.02f, 0.04f, 2.26f, 0.62f, 0.22f, 0.15f, 0.11f, 0.04f, 0.5f)
        drawBox(sx + 0.38f, 1.32f, sz - 0.02f, 0.04f, 2.26f, 0.62f, 0.22f, 0.15f, 0.11f, 0.04f, 0.5f)
        // Gloss piano-black front baffle & top chamfer cap
        drawBox(sx, 1.32f, sz + 0.34f, 0.64f, 2.24f, 0.04f, 0.05f, 0.05f, 0.07f, 0.04f, 0.95f)
        drawBox(sx, 2.51f, sz, 0.70f, 0.05f, 0.64f, 0.20f, 0.20f, 0.25f, 0.08f, 0.95f)

        // Vertical RGB side edge light tubes
        drawCylY(sx - 0.34f, 1.32f, sz + 0.34f, 0.035f, 2.18f, r, g, b, 0.98f, 0f)
        drawCylY(sx + 0.34f, 1.32f, sz + 0.34f, 0.035f, 2.18f, r, g, b, 0.98f, 0f)

        // 1. Top Silk-Dome Tweeter (round metallic waveguide + gold dome)
        val twY = 2.18f
        drawCylZ(sx, twY, sz + 0.365f, 0.26f, 0.03f, r, g, b, 0.90f, 0.5f)
        drawCylZ(sx, twY, sz + 0.375f, 0.21f, 0.03f, 0.16f, 0.16f, 0.20f, 0.05f, 0.9f)
        drawCylZ(sx, twY, sz + 0.390f, 0.09f, 0.04f, 0.88f, 0.70f, 0.38f, 0.25f, 0.98f)

        // 2. Dual Round Woofers (Mid-woofer + Big Sub-woofer with bass excursion pulse!)
        val bassPulse = if (videoPlaying) 1.0f + 0.055f * sin(animTime * 11f) else 1.0f
        val driverSpecs = arrayOf(
            floatArrayOf(1.62f, 0.46f), // Midrange driver
            floatArrayOf(0.96f, 0.54f)  // Deep Subwoofer
        )
        for (i in driverSpecs.indices) {
            val dy = driverSpecs[i][0]
            val dia = driverSpecs[i][1] * if (i == 1) bassPulse else 1f
            // Outer glowing RGB halo ring
            drawCylZ(sx, dy, sz + 0.365f, dia + 0.075f, 0.028f, r, g, b, 0.96f, 0.3f)
            // Brushed aluminum mounting flange
            drawCylZ(sx, dy, sz + 0.374f, dia + 0.025f, 0.028f, 0.26f, 0.27f, 0.32f, 0.06f, 0.95f)
            // Rubber acoustic surround roll
            drawCylZ(sx, dy, sz + 0.384f, dia * 0.88f, 0.028f, 0.05f, 0.05f, 0.07f, 0.02f, 0.75f)
            // Kevlar/carbon dark woofer cone
            drawCylZ(sx, dy, sz + 0.392f, dia * 0.70f, 0.024f, 0.11f, 0.11f, 0.14f, 0.04f, 0.65f)
            // Metallic phase plug / dust cap
            val zBump = if (videoPlaying && i == 1) 0.014f * sin(animTime * 11f) else 0f
            drawCylZ(sx, dy, sz + 0.408f + zBump, dia * 0.28f, 0.038f, 0.84f, 0.67f, 0.36f, 0.22f, 0.98f)
        }

        // 3. Bottom Round Bass-Reflex Port Tube
        drawCylZ(sx, 0.42f, sz + 0.365f, 0.20f, 0.03f, 0.32f, 0.33f, 0.38f, 0.08f, 0.9f)
        drawCylZ(sx, 0.42f, sz + 0.375f, 0.14f, 0.03f, 0.02f, 0.02f, 0.03f, 0.0f, 0.1f)
    }

    private fun drawCinemaSofa() {
        val sx = 0f
        val sz = -10.2f
        val leatherR = 0.16f
        val leatherG = 0.12f
        val leatherB = 0.11f
        val cushionR = 0.22f
        val cushionG = 0.16f
        val cushionB = 0.15f

        drawBox(sx, 0.26f, sz, 3.35f, 0.26f, 1.05f, leatherR, leatherG, leatherB, 0.04f, 0.35f)
        for (fx in listOf(-1.55f, 1.55f)) {
            for (fz in listOf(sz - 0.42f, sz + 0.42f)) {
                drawCylY(fx, 0.07f, fz, 0.09f, 0.14f, 0.82f, 0.65f, 0.35f, 0.12f, 0.9f)
            }
        }
        for (cx in listOf(-1.02f, 0f, 1.02f)) {
            drawBox(cx, 0.48f, sz - 0.04f, 0.98f, 0.20f, 0.92f, cushionR, cushionG, cushionB, 0.04f, 0.25f)
            drawBox(cx, 0.88f, sz + 0.34f, 0.96f, 0.62f, 0.24f, cushionR * 1.05f, cushionG * 1.05f, cushionB * 1.05f, 0.04f, 0.25f)
        }
        drawBox(sx, 0.72f, sz + 0.48f, 3.40f, 0.84f, 0.18f, leatherR, leatherG, leatherB, 0.04f, 0.35f)
        drawBox(-1.68f, 0.56f, sz, 0.28f, 0.54f, 1.08f, leatherR, leatherG, leatherB, 0.04f, 0.40f)
        drawBox(1.68f, 0.56f, sz, 0.28f, 0.54f, 1.08f, leatherR, leatherG, leatherB, 0.04f, 0.40f)
    }

    private fun drawCoffeeTable() {
        val tx = 0f
        val tz = -12.15f
        drawBox(tx, 0.44f, tz, 1.95f, 0.06f, 0.92f, 0.18f, 0.14f, 0.11f, 0.06f, 0.85f)
        drawBox(tx, 0.18f, tz, 1.75f, 0.04f, 0.74f, 0.13f, 0.10f, 0.09f, 0.04f, 0.5f)
        for (lx in listOf(-0.88f, 0.88f)) {
            for (lz in listOf(tz - 0.38f, tz + 0.38f)) {
                drawCylY(lx, 0.22f, lz, 0.06f, 0.44f, 0.82f, 0.65f, 0.35f, 0.15f, 0.9f)
            }
        }
        drawBox(tx - 0.35f, 0.49f, tz, 0.46f, 0.03f, 0.30f, 0.85f, 0.67f, 0.36f, 0.18f, 0.9f)
        drawBox(tx + 0.38f, 0.49f, tz + 0.05f, 0.12f, 0.03f, 0.26f, 0.09f, 0.09f, 0.12f, 0.06f, 0.6f)
    }

    private fun updateContextualTarget(eyeY: Float) {
        var found = TargetInfo()

        if (isSeated) {
            found = TargetInfo(TargetType.SOFA_STAND, -1, "Stand Up")
        } else {
            val distCinemaGate = hypot(camX - 0f, camZ - (-6.0f))
            val distPhotosGate = hypot(camX - (-6.0f), camZ - 0f)
            val distSofa = hypot(camX - 0f, camZ - (-10.2f))

            when {
                distCinemaGate < 2.45f -> {
                    val lbl = if (cinemaDoorWantedOpen) "Close Gate" else "Open Gate"
                    found = TargetInfo(TargetType.GATE_CINEMA, -1, lbl)
                }
                distPhotosGate < 2.45f -> {
                    val lbl = if (photosDoorWantedOpen) "Close Gate" else "Open Gate"
                    found = TargetInfo(TargetType.GATE_PHOTOS, -1, lbl)
                }
                currentRoom == RoomType.VIDEOS && distSofa < 2.35f -> {
                    found = TargetInfo(TargetType.SOFA_SIT, -1, "Sit on Sofa")
                }
                else -> {
                    found = raycastLookTarget(eyeY)
                }
            }
        }

        if (found != lastTarget) {
            lastTarget = found
            onTargetChanged(found)
        }
    }

    private fun raycastLookTarget(eyeY: Float): TargetInfo {
        val dirX = -sin(camYaw) * cos(camPitch)
        val dirY = sin(camPitch)
        val dirZ = -cos(camYaw) * cos(camPitch)

        if (currentRoom == RoomType.PHOTOS) {
            val halfW = 3.9f
            val spacing = 4.4f
            val list = photos
            if (abs(dirZ) > 0.15f) {
                val isSouth = dirZ > 0f
                val wallZ = if (isSouth) halfW - 0.1f else -halfW + 0.1f
                val t = (wallZ - camZ) / dirZ
                if (t in 0.5f..7.5f) {
                    val hx = camX + dirX * t
                    val hy = eyeY + dirY * t
                    if (hy in 0.70f..3.25f && hx < -7.2f) {
                        val pair = ((-hx - 9.0f) / spacing + 0.5f).toInt()
                        val idx = pair * 2 + if (isSouth) 1 else 0
                        if (pair >= 0 && idx in list.indices) {
                            val frameX = -(9.0f + pair * spacing)
                            if (abs(hx - frameX) < 1.60f) {
                                return TargetInfo(TargetType.PHOTO, idx, list[idx].title)
                            }
                        }
                    }
                }
            }
        } else if (currentRoom == RoomType.VIDEOS) {
            if (dirZ < -0.2f) {
                val t = (-16.25f - camZ) / dirZ
                if (t in 0.8f..11f) {
                    val hx = camX + dirX * t
                    val hy = eyeY + dirY * t
                    if (abs(hx) < 3.0f && hy in 0.8f..4.2f) {
                        val title = videos.getOrNull(currentVideoIndex)?.title ?: "Cinema TV"
                        return TargetInfo(TargetType.CINEMA_SCREEN, currentVideoIndex, title)
                    }
                }
            }
        }
        return TargetInfo()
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

    private fun drawGlowPlane(
        x: Float, y: Float, z: Float,
        rotX: Float, rotY: Float,
        sx: Float, sy: Float,
        r: Float, g: Float, b: Float, alpha: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        if (rotY != 0f) Matrix.rotateM(modelMatrix, 0, rotY, 0f, 1f, 0f)
        if (rotX != 0f) Matrix.rotateM(modelMatrix, 0, rotX, 1f, 0f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, 1f)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, alpha.coerceIn(0f, 1f))
        GLES20.glUniform1f(litShader.uEmissive, 1.0f)
        GLES20.glUniform1f(litShader.uSpecular, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 1f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexId)
        GLES20.glUniform1i(litShader.uTexture, 0)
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

    private fun drawCylZ(
        x: Float, y: Float, z: Float,
        dia: Float, depth: Float,
        r: Float, g: Float, b: Float,
        emissive: Float, spec: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.scaleM(modelMatrix, 0, dia, dia, depth)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, emissive)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        cylZ.drawLit(litShader)
    }

    private fun drawCylY(
        x: Float, y: Float, z: Float,
        dia: Float, height: Float,
        r: Float, g: Float, b: Float,
        emissive: Float, spec: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.scaleM(modelMatrix, 0, dia, height, dia)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)

        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, emissive)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        cylY.drawLit(litShader)
    }

    private fun getOrRequestTexture(item: MediaItem): Int {
        val existing = loadedTextures[item.id]
        if (existing != null) {
            textureLastUsed[item.id] = frameCounter
            return existing
        }
        if (inFlightLoads.add(item.id)) {
            decodeExecutor.execute {
                val bmp = MediaRepository.decodeWallBitmap(context, item, 640)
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
            if (bmp.width > 0 && bmp.height > 0) {
                textureAspects[id] = bmp.width.toFloat() / bmp.height.toFloat()
            }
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

    private fun createSoftGlowBitmap(): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                size * 0.5f, size * 0.5f, size * 0.5f,
                intArrayOf(0xFFFFFFFF.toInt(), 0x77FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(size * 0.5f, size * 0.5f, size * 0.5f, p)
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
