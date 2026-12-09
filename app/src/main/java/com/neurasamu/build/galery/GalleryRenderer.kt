package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

enum class TargetType {
    NONE,
    PHOTO,
    DOCUMENT,
    GATE_CINEMA,
    GATE_PHOTOS,
    GATE_AUDIO,
    GATE_DOCUMENTS,
    CUSTOM_DOOR,
    EXIT_CUSTOM,
    SOFA_SIT,
    SOFA_STAND,
    CINEMA_SCREEN,
    DJ_BOOTH,
    PORTAL_APPS,
    PORTAL_DRAWING,
    PORTAL_LOBBY,
    GATE_APPS,
    GATE_DRAWING,
    APP_SCREEN,
    APP_SOFA_SIT,
    GATE_GAME,
    GATE_ENTRANCE,
    CLASS_CHAIR_SIT,
    GAME_CHAIR_SIT,
    GAME_TABLE,
    DOOR_LOCKER,
    WHITEBOARD
}

data class TargetInfo(
    val type: TargetType = TargetType.NONE,
    val index: Int = -1,
    val label: String = "",
    val customFolderId: String = ""
)

private data class DoorPlacement(
    val folder: CustomRoomFolder,
    val x: Float,
    val z: Float,
    val rotY: Float,
    val nx: Float,
    val nz: Float
)

private data class LockerPlacement(
    val doorId: String,
    val title: String,
    val x: Float,
    val z: Float,
    val rotY: Float,
    val nx: Float,
    val nz: Float
)

class GalleryRenderer(
    private val context: Context,
    private val onFpsUpdate: (Int) -> Unit,
    private val onTargetChanged: (TargetInfo) -> Unit,
    private val onRoomChanged: (RoomType) -> Unit,
    private val onCinemaAudioFactor: (Float) -> Unit,
    private val onMusicAudioFactor: (Float) -> Unit,
    private val onVideoSurfaceReady: (Surface) -> Unit
) : GLSurfaceView.Renderer {

    private lateinit var litShader: LitShader
    private lateinit var videoShader: VideoOesShader
    private lateinit var unitPlane: GlMesh
    private lateinit var unitBox: GlMesh
    private lateinit var cylZ: GlMesh
    private lateinit var cylY: GlMesh
    private lateinit var sphere: GlMesh

    private var supportsAnisotropy = false
    private var maxAnisotropy = 1f

    // Static procedural textures
    private var floorTexId = 0
    private var glowTexId = 0
    private var discoTexId = 0
    private var signPhotosTexId = 0
    private var signVideosTexId = 0
    private var signAudioTexId = 0
    private var signDocsTexId = 0
    private var signAppsTexId = 0
    private var signDrawTexId = 0
    private var signGameTexId = 0
    private var signEntranceTexId = 0
    @Volatile var inEntranceStudio = true
        private set
    @Volatile private var entranceDoorWantedOpen = false
    private var entranceDoorAngle = 0f
    private var drawBoardTexId = 0
    private var gameTableTexId = 0
    @Volatile private var pendingGameBitmap: Bitmap? = null
    private var samuArtTexId = 0
    @Volatile private var seatedGameChair = -1
    private val gameChairPos = arrayOf(
        floatArrayOf(29.15f, -17.0f),
        floatArrayOf(31.85f, -17.0f)
    )
    @Volatile private var seatedChairIndex = -1
    private val classChairPos = arrayOf(
        floatArrayOf(30.78f, 14.55f),
        floatArrayOf(30.78f, 17.00f),
        floatArrayOf(30.78f, 19.45f),
        floatArrayOf(27.78f, 14.55f),
        floatArrayOf(27.78f, 17.00f),
        floatArrayOf(27.78f, 19.45f)
    )
    @Volatile private var pendingBoardBitmap: Bitmap? = null

    // Live 3D App Lounge Screen state + 3D-to-2D live projection callback
    var onAppScreenProjected: ((visible: Boolean, cx: Float, cy: Float, wPx: Float, hPx: Float, rotYDeg: Float) -> Unit)? = null
    private var viewportW = 1280
    private var viewportH = 720
    private var lastAppProjVisible = false
    private val tmpWorldPt = FloatArray(4)
    private val tmpClipPt = FloatArray(4)

    private var appScreenTexId = 0
    @Volatile private var pendingAppBitmap: Bitmap? = null
    @Volatile private var appScreenTitle = "YouTube"
    @Volatile private var appScreenPortrait = false
    @Volatile private var seatedInAppLounge = false

    // Peer 3D Chat Speech Bubble state
    @Volatile private var peerChatMsg = ""
    @Volatile private var peerChatExpiresMs = 0L
    private var peerChatTexId = 0
    private var peerChatRenderedKey = "" 

    // 2-Player Co-op Humanoid Avatar & Sync
    private val avatarRenderer = AvatarRenderer()
    var onDoorSound: ((isOpen: Boolean) -> Unit)? = null

    // 3D Avatar Customization Start Stage & Cinematic Drop-In (inside Entrance Studio)
    @Volatile var isWardrobeMode = true
        private set
    private var wardrobeAvatarYaw = PI.toFloat()
    private var dropAnimActive = false
    private var dropAnimProgress = 1f

    // 1st-Person / Free Fire 3rd-Person Camera Switch + Local Walking Avatar
    @Volatile var isThirdPersonMode = false
        private set
    private var thirdPersonBlend = 0f
    private var localWalkSpeed = 0f
    private var localWalkPhase = 0f

    // Local & Peer Avatar Customization + Live Emotes
    @Volatile private var localAvatarProfile = AvatarCustomization()
    @Volatile private var peerAvatarProfile = AvatarCustomization()
    @Volatile private var localEmote = AvatarEmote.NONE
    @Volatile private var localEmoteStartMs = 0L
    @Volatile private var localEmoteEndMs = 0L
    private var localEmoteBodyYaw = 0f
    @Volatile private var peerEmote = AvatarEmote.NONE
    @Volatile private var peerEmoteStartMs = 0L
    @Volatile private var peerEmoteEndMs = 0L
    private var emoteCamBlend = 0f

    // Cinema Real-Time Dynamic Ambilight (tiny 8x8 GPU FBO sampler!)
    private var ambiFboId = 0
    private var ambiTexId = 0
    private val ambiIdentityMvp = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val ambiPixelBuf: ByteBuffer = ByteBuffer.allocateDirect(8 * 8 * 4).order(ByteOrder.nativeOrder())
    private var targetAmbiR = 0.45f
    private var targetAmbiG = 0.60f
    private var targetAmbiB = 0.95f
    private var ambiR = 0.45f
    private var ambiG = 0.60f
    private var ambiB = 0.95f
    var onLocalPoseChanged: ((x: Float, y: Float, z: Float, yaw: Float, pitch: Float, room: RoomType, seated: Boolean, moving: Boolean) -> Unit)? = null
    var onLocalDoorToggled: ((doorName: String, isOpen: Boolean) -> Unit)? = null
    @Volatile private var coopRole: CoopRole = CoopRole.NONE
    @Volatile private var peerTargetState: PeerAvatarState = PeerAvatarState()
    private var peerRenderX = 0f
    private var peerRenderZ = 2f
    private var peerRenderYaw = 0f
    private var peerRenderPitch = 0f
    private var peerWalkPhase = 0f
    private var peerNameTexId = 0
    private var peerNameTexLabel = ""
    private var peerPoseInitialized = false

    // Dynamic custom-door nameplate textures
    private val doorSignTextures = ConcurrentHashMap<String, Int>()
    private val activeDoorPlacements = ArrayList<DoorPlacement>()
    private val activeLockerPlacements = ArrayList<LockerPlacement>()
    @Volatile private var lockedDoorIds: Set<String> = emptySet()
    @Volatile private var pinProtectedDoorIds: Set<String> = emptySet()

    // Hardware zero-copy Video SurfaceTexture
    private var videoTexId = 0
    private var videoSurfaceTexture: SurfaceTexture? = null
    private var videoSurface: Surface? = null
    @Volatile private var hasVideoFrame = false
    @Volatile private var videoPlaying = false
    @Volatile private var currentVideoAspect = 16f / 9f
    private val videoTexMatrix = FloatArray(16)

    // Media lists + Custom room folders
    @Volatile private var photos: List<MediaItem> = MediaRepository.createProceduralGallery()
    @Volatile private var videos: List<MediaItem> = emptyList()
    @Volatile private var audios: List<MediaItem> = emptyList()
    @Volatile private var documents: List<MediaItem> = MediaRepository.createSampleDocuments()
    @Volatile private var customFolders: List<CustomRoomFolder> = emptyList()
    @Volatile var activeCustomFolder: CustomRoomFolder? = null
        private set

    @Volatile private var currentVideoIndex = 0
    @Volatile private var currentAudioIndex = 0

    // Live visual sound reactivity
    @Volatile private var cinemaVisualEnergy = 0f
    @Volatile private var musicVisualEnergy = 0f
    @Volatile private var musicPlaying = false

    // Async texture streaming pool (generous cache, zero flicker!)
    private val decodeExecutor = Executors.newFixedThreadPool(2)
    private val loadedTextures = ConcurrentHashMap<Long, Int>()
    private val textureAspects = ConcurrentHashMap<Long, Float>()
    private val textureLastUsed = ConcurrentHashMap<Long, Long>()
    private val pendingUploads = ConcurrentLinkedQueue<Pair<Long, Bitmap>>()
    private val inFlightLoads = Collections.synchronizedSet(HashSet<Long>())
    private var frameCounter = 0L

    // Connected World Room & 4 Main Swinging Gates
    @Volatile var currentRoom: RoomType = RoomType.LOBBY
        private set
    @Volatile private var cinemaDoorWantedOpen = false
    @Volatile private var photosDoorWantedOpen = false
    @Volatile private var audioDoorWantedOpen = false
    @Volatile private var docsDoorWantedOpen = false
    @Volatile private var appDoorWantedOpen = false
    @Volatile private var drawDoorWantedOpen = false
    @Volatile private var gameDoorWantedOpen = false
    private var cinemaDoorAngle = 0f
    private var photosDoorAngle = 0f
    private var audioDoorAngle = 0f
    private var docsDoorAngle = 0f
    private var appDoorAngle = 0f
    private var drawDoorAngle = 0f
    private var gameDoorAngle = 0f

    // Sofa sitting state
    @Volatile private var isSeated = false
    private var seatEyeHeight = 1.68f

    // Player & input state
    @Volatile private var joyX = 0f
    @Volatile private var joyY = 0f
    @Volatile private var headBobEnabled = true
    @Volatile private var targetDay = 0f
    private var currentDay = 0f

    @Volatile var camX = -16.0f
    @Volatile var camZ = 17.5f
    @Volatile var camYaw = 0f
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
    private var lastCinemaSpatial = -1f
    private var lastMusicSpatial = -1f

    private var lastTarget = TargetInfo()

    fun setMedia(
        photoList: List<MediaItem>,
        videoList: List<MediaItem>,
        audioList: List<MediaItem>,
        docList: List<MediaItem>
    ) {
        photos = if (photoList.isEmpty()) MediaRepository.createProceduralGallery() else photoList
        videos = videoList
        audios = audioList
        documents = if (docList.isEmpty()) MediaRepository.createSampleDocuments() else docList
        if (currentVideoIndex >= getActiveVideoList().size) currentVideoIndex = 0
        if (currentAudioIndex >= getActiveAudioList().size) currentAudioIndex = 0
        getActiveVideoList().getOrNull(currentVideoIndex)?.let { currentVideoAspect = it.aspectRatio }
    }

    fun setCustomFolders(folders: List<CustomRoomFolder>) {
        customFolders = folders.toList()
        // Refresh active custom folder if it was edited/deleted
        activeCustomFolder?.let { active ->
            val updated = customFolders.firstOrNull { it.id == active.id }
            if (updated == null) {
                exitCustomRoom()
            } else {
                activeCustomFolder = updated
            }
        }
    }

    fun getActivePhotoList(): List<MediaItem> {
        val cf = activeCustomFolder
        return if (cf != null && (cf.category == RoomCategory.PHOTOS || cf.category == RoomCategory.OTHERS || cf.category == RoomCategory.VAULT)) {
            cf.items
        } else photos
    }

    fun getActiveDocumentList(): List<MediaItem> {
        val cf = activeCustomFolder
        return if (cf != null && cf.category == RoomCategory.DOCUMENTS) cf.items else documents
    }

    fun getActiveVideoList(): List<MediaItem> {
        val cf = activeCustomFolder
        return if (cf != null && cf.category == RoomCategory.VIDEOS) cf.items else videos
    }

    fun getActiveAudioList(): List<MediaItem> {
        val cf = activeCustomFolder
        return if (cf != null && cf.category == RoomCategory.AUDIO) cf.items else audios
    }

    fun enterCustomRoom(folder: CustomRoomFolder) {
        inEntranceStudio = false
        isWardrobeMode = false
        dropAnimActive = false
        activeCustomFolder = folder
        isSeated = false
        velX = 0f
        velZ = 0f
        camPitch = 0f
        currentVideoIndex = 0
        currentAudioIndex = 0
        val targetRoom = when (folder.category) {
            RoomCategory.PHOTOS, RoomCategory.OTHERS, RoomCategory.VAULT -> RoomType.PHOTOS
            RoomCategory.VIDEOS -> RoomType.VIDEOS
            RoomCategory.AUDIO -> RoomType.AUDIO
            RoomCategory.DOCUMENTS -> RoomType.DOCUMENTS
        }
        placePlayerInRoom(targetRoom)
        currentRoom = targetRoom
        onRoomChanged(targetRoom)
    }

    fun exitCustomRoom() {
        val cf = activeCustomFolder ?: return
        activeCustomFolder = null
        isSeated = false
        velX = 0f
        velZ = 0f
        camPitch = 0f
        currentVideoIndex = 0
        currentAudioIndex = 0
        val parentRoom = when (cf.category) {
            RoomCategory.PHOTOS -> RoomType.PHOTOS
            RoomCategory.VIDEOS -> RoomType.VIDEOS
            RoomCategory.AUDIO -> RoomType.AUDIO
            RoomCategory.DOCUMENTS -> RoomType.DOCUMENTS
            RoomCategory.OTHERS, RoomCategory.VAULT -> RoomType.LOBBY
        }
        placePlayerInRoom(parentRoom)
        currentRoom = parentRoom
        onRoomChanged(parentRoom)
    }

    private fun placePlayerInRoom(room: RoomType) {
        when (room) {
            RoomType.LOBBY -> {
                camX = 0f; camZ = 2.2f; camYaw = 0f
            }
            RoomType.PHOTOS, RoomType.CUSTOM -> {
                camX = -7.6f; camZ = 0f; camYaw = (PI * 0.5).toFloat()
            }
            RoomType.VIDEOS -> {
                camX = 0f; camZ = -8.0f; camYaw = 0f
            }
            RoomType.AUDIO -> {
                camX = 8.2f; camZ = 0f; camYaw = -(PI * 0.5).toFloat()
            }
            RoomType.DOCUMENTS -> {
                camX = 0f; camZ = 7.6f; camYaw = PI.toFloat() // face +Z down library corridor
            }
            RoomType.APPS -> {
                camX = 27.6f; camZ = 0f; camYaw = -(PI * 0.5).toFloat()
            }
            RoomType.DRAWING -> {
                camX = 27.6f; camZ = 17.0f; camYaw = -(PI * 0.5).toFloat()
            }
            RoomType.GAME -> {
                camX = 27.2f; camZ = -17.0f; camYaw = -(PI * 0.5).toFloat()
            }
        }
    }

    fun updateGameTableBitmap(bmp: Bitmap) {
        val old = pendingGameBitmap
        pendingGameBitmap = bmp
        old?.recycle()
    }

    fun setAppScreenMeta(appName: String, isPortrait: Boolean) {
        appScreenTitle = appName
        appScreenPortrait = isPortrait
    }

    fun updateDrawingBoardBitmap(bmp: Bitmap) {
        val old = pendingBoardBitmap
        pendingBoardBitmap = bmp
        old?.recycle()
    }

    fun showPeerChatBubble(message: String) {
        peerChatMsg = message.trim().take(48)
        peerChatExpiresMs = System.currentTimeMillis() + 8500L
    }

    fun updateAppScreenPreview(bmp: Bitmap?, appName: String, isPortrait: Boolean) {
        appScreenTitle = appName
        appScreenPortrait = isPortrait
        if (bmp != null) {
            val old = pendingAppBitmap
            pendingAppBitmap = bmp
            old?.recycle()
        }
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

    fun setFpsTarget(target: FpsTarget, deviceRefreshRate: Int) {
        fpsTarget = target
        displayMaxFps = deviceRefreshRate.coerceIn(30, 120)
    }

    fun setVideoPlaybackActive(active: Boolean, videoIdx: Int) {
        videoPlaying = active
        currentVideoIndex = videoIdx
    }

    fun setMusicPlaybackActive(active: Boolean, audioIdx: Int) {
        musicPlaying = active
        currentAudioIndex = audioIdx
    }

    fun setCinemaVisualEnergy(energy: Float) {
        cinemaVisualEnergy = energy.coerceIn(0f, 1.8f)
    }

    fun setMusicVisualEnergy(energy: Float) {
        musicVisualEnergy = energy.coerceIn(0f, 1.8f)
    }

    fun setVideoAspectRatio(aspect: Float) {
        if (aspect > 0.1f && aspect.isFinite()) {
            currentVideoAspect = aspect.coerceIn(0.40f, 2.55f)
        }
    }

    fun toggleCinemaGate() {
        cinemaDoorWantedOpen = !cinemaDoorWantedOpen
        onDoorSound?.invoke(cinemaDoorWantedOpen)
        onLocalDoorToggled?.invoke("CINEMA", cinemaDoorWantedOpen)
    }
    fun togglePhotosGate() {
        photosDoorWantedOpen = !photosDoorWantedOpen
        onDoorSound?.invoke(photosDoorWantedOpen)
        onLocalDoorToggled?.invoke("PHOTOS", photosDoorWantedOpen)
    }
    fun toggleAudioGate() {
        audioDoorWantedOpen = !audioDoorWantedOpen
        onDoorSound?.invoke(audioDoorWantedOpen)
        onLocalDoorToggled?.invoke("AUDIO", audioDoorWantedOpen)
    }
    fun toggleDocsGate() {
        docsDoorWantedOpen = !docsDoorWantedOpen
        onDoorSound?.invoke(docsDoorWantedOpen)
        onLocalDoorToggled?.invoke("DOCS", docsDoorWantedOpen)
    }
    fun toggleAppGate() {
        appDoorWantedOpen = !appDoorWantedOpen
        onDoorSound?.invoke(appDoorWantedOpen)
        onLocalDoorToggled?.invoke("APPS", appDoorWantedOpen)
    }
    fun toggleDrawGate() {
        drawDoorWantedOpen = !drawDoorWantedOpen
        onDoorSound?.invoke(drawDoorWantedOpen)
        onLocalDoorToggled?.invoke("DRAWING", drawDoorWantedOpen)
    }
    fun toggleGameGate() {
        gameDoorWantedOpen = !gameDoorWantedOpen
        onDoorSound?.invoke(gameDoorWantedOpen)
        onLocalDoorToggled?.invoke("GAME", gameDoorWantedOpen)
    }

    fun setLockStates(lockedIds: Set<String>, protectedIds: Set<String>) {
        lockedDoorIds = lockedIds
        pinProtectedDoorIds = protectedIds
        if ("MAIN_VIDEOS" in lockedIds) cinemaDoorWantedOpen = false
        if ("MAIN_PHOTOS" in lockedIds) photosDoorWantedOpen = false
        if ("MAIN_AUDIO" in lockedIds) audioDoorWantedOpen = false
        if ("MAIN_DOCUMENTS" in lockedIds) docsDoorWantedOpen = false
        if ("MAIN_APPS" in lockedIds) appDoorWantedOpen = false
        if ("MAIN_DRAWING" in lockedIds) drawDoorWantedOpen = false
        if ("MAIN_GAME" in lockedIds) gameDoorWantedOpen = false
    }

    fun applyRemoteDoorState(doorName: String, isOpen: Boolean) {
        onDoorSound?.invoke(isOpen)
        when (doorName) {
            "CINEMA" -> cinemaDoorWantedOpen = isOpen
            "PHOTOS" -> photosDoorWantedOpen = isOpen
            "AUDIO" -> audioDoorWantedOpen = isOpen
            "DOCS" -> docsDoorWantedOpen = isOpen
            "APPS" -> appDoorWantedOpen = isOpen
            "DRAWING" -> drawDoorWantedOpen = isOpen
            "GAME" -> gameDoorWantedOpen = isOpen
        }
    }

    fun setLocalAvatarProfile(profile: AvatarCustomization) {
        localAvatarProfile = profile
    }

    fun setPeerAvatarProfile(profile: AvatarCustomization) {
        peerAvatarProfile = profile
    }

    fun rotateWardrobeAvatar(dx: Float) {
        wardrobeAvatarYaw += dx * 0.011f
    }

    fun toggleEntranceGate() {
        entranceDoorWantedOpen = !entranceDoorWantedOpen
        onDoorSound?.invoke(entranceDoorWantedOpen)
    }

    fun setThirdPersonMode(enabled: Boolean) {
        isThirdPersonMode = enabled
    }

    fun openWardrobeMode() {
        activeCustomFolder = null
        isSeated = false
        seatedInAppLounge = false
        seatedChairIndex = -1
        seatedGameChair = -1
        velX = 0f; velZ = 0f
        inEntranceStudio = true
        entranceDoorWantedOpen = false
        camX = -16.0f; camZ = 17.5f
        camYaw = 0f; camPitch = 0f
        wardrobeAvatarYaw = PI.toFloat()
        dropAnimActive = false
        dropAnimProgress = 0f
        isWardrobeMode = true
        currentRoom = RoomType.LOBBY
    }

    fun startFromWardrobe() {
        isWardrobeMode = false
        dropAnimActive = true
        dropAnimProgress = 0f
        inEntranceStudio = true
        camX = -16.0f; camZ = 17.5f
        camYaw = 0f; camPitch = 0f
        velX = 0f; velZ = 0f
    }

    fun triggerLocalEmote(emote: AvatarEmote) {
        val now = System.currentTimeMillis()
        localEmote = emote
        localEmoteStartMs = now
        localEmoteEndMs = now + emote.durationMs
        localEmoteBodyYaw = camYaw
    }

    fun triggerPeerEmote(emote: AvatarEmote) {
        val now = System.currentTimeMillis()
        peerEmote = emote
        peerEmoteStartMs = now
        peerEmoteEndMs = now + emote.durationMs
    }

    fun setCoopState(role: CoopRole) {
        coopRole = role
        if (role == CoopRole.NONE) {
            peerTargetState = PeerAvatarState(connected = false)
            peerPoseInitialized = false
        }
    }

    fun setPeerAvatarState(state: PeerAvatarState) {
        if (!state.connected) {
            peerPoseInitialized = false
        }
        peerTargetState = state
    }

    fun snapCameraToAppScreen() {
        if (currentRoom == RoomType.APPS) {
            velX = 0f; velZ = 0f
            if (!isSeated) {
                camX = 30.65f; camZ = 0f
            }
            camYaw = -(PI * 0.5).toFloat()
            camPitch = 0.07f
        }
    }

    fun sitOnGameChair(chairIdx: Int) {
        if (chairIdx !in gameChairPos.indices) return
        val pos = gameChairPos[chairIdx]
        isSeated = true
        seatedInAppLounge = false
        seatedChairIndex = -1
        seatedGameChair = chairIdx
        velX = 0f; velZ = 0f
        camX = pos[0]
        camZ = pos[1]
        camYaw = if (chairIdx == 0) -(PI * 0.5).toFloat() else (PI * 0.5).toFloat()
        camPitch = -0.14f
    }

    fun sitOnClassChair(chairIdx: Int) {
        if (chairIdx !in classChairPos.indices) return
        val pos = classChairPos[chairIdx]
        isSeated = true
        seatedInAppLounge = false
        seatedGameChair = -1
        seatedChairIndex = chairIdx
        velX = 0f; velZ = 0f
        camX = pos[0]
        camZ = pos[1]
        camYaw = -(PI * 0.5).toFloat()
        camPitch = 0.06f
    }

    fun sitOnSofa() {
        isSeated = true
        seatedInAppLounge = false
        seatedChairIndex = -1
        velX = 0f; velZ = 0f
        val peer = peerTargetState
        val seatX = when {
            !peer.connected || peer.room != RoomType.VIDEOS -> 0f
            peer.isSeated && peer.x < 0f -> 0.85f
            peer.isSeated && peer.x >= 0f -> -0.85f
            coopRole == CoopRole.GUEST -> 0.85f
            else -> -0.85f
        }
        camX = seatX
        camZ = -10.18f
        camYaw = 0f
        camPitch = 0.06f
    }

    fun sitOnAppLoungeSofa() {
        isSeated = true
        seatedInAppLounge = true
        seatedChairIndex = -1
        velX = 0f; velZ = 0f
        val peer = peerTargetState
        val seatZ = when {
            !peer.connected || peer.room != RoomType.APPS -> 0f
            peer.isSeated && peer.z < 0f -> 0.85f
            peer.isSeated && peer.z >= 0f -> -0.85f
            coopRole == CoopRole.GUEST -> 0.85f
            else -> -0.85f
        }
        camX = 29.85f
        camZ = seatZ
        camYaw = -(PI * 0.5).toFloat()
        camPitch = 0.07f
    }

    fun standUpFromSofa() {
        if (!isSeated) return
        isSeated = false
        if (seatedGameChair >= 0 || currentRoom == RoomType.GAME) {
            val idx = seatedGameChair
            seatedGameChair = -1
            camX = if (idx == 0) 28.2f else 32.8f
            camZ = -17.0f
        } else if (seatedChairIndex >= 0 || currentRoom == RoomType.DRAWING) {
            val idx = seatedChairIndex
            seatedChairIndex = -1
            if (idx in classChairPos.indices) {
                camX = (classChairPos[idx][0] - 0.85f).coerceIn(24.6f, 34.4f)
                camZ = classChairPos[idx][1]
            } else {
                camX = 26.2f; camZ = 17.0f
            }
        } else if (seatedInAppLounge || currentRoom == RoomType.APPS) {
            seatedInAppLounge = false
            camX = 28.25f
            camZ = camZ.coerceIn(-1.2f, 1.2f)
        } else {
            camX = camX.coerceIn(-1.2f, 1.2f)
            camZ = -8.75f
        }
    }

    fun teleportToRoom(room: RoomType) {
        inEntranceStudio = false
        isWardrobeMode = false
        dropAnimActive = false
        activeCustomFolder = null
        isSeated = false
        velX = 0f; velZ = 0f
        camPitch = 0f
        placePlayerInRoom(room)
        updateCurrentRoomIfChanged(force = true)
    }

    fun teleportToPhoto(index: Int) {
        val list = getActivePhotoList()
        if (list.isEmpty()) return
        val safeIdx = index.coerceIn(0, list.lastIndex)
        isSeated = false
        velX = 0f; velZ = 0f
        val startX = photosFirstFrameX()
        val pair = safeIdx / 2
        val isSouth = (safeIdx % 2 == 1)
        camX = startX - pair * 4.4f
        camZ = if (isSouth) 1.25f else -1.25f
        camYaw = if (isSouth) PI.toFloat() else 0f
        camPitch = 0.08f
        updateCurrentRoomIfChanged(force = false)
    }

    fun teleportToDocument(index: Int) {
        val list = getActiveDocumentList()
        if (list.isEmpty()) return
        val safeIdx = index.coerceIn(0, list.lastIndex)
        isSeated = false
        velX = 0f; velZ = 0f
        val startZ = docsFirstFrameZ()
        val pair = safeIdx / 2
        val isEast = (safeIdx % 2 == 1)
        camZ = startZ + pair * 4.4f
        camX = if (isEast) 1.25f else -1.25f
        camYaw = if (isEast) -(PI * 0.5).toFloat() else (PI * 0.5).toFloat()
        camPitch = 0.08f
        updateCurrentRoomIfChanged(force = false)
    }

    private fun photosFirstFrameX(): Float {
        if (activeCustomFolder != null) return -9.2f
        val customCount = customFolders.count { it.category == RoomCategory.PHOTOS }
        val foyerPairs = (customCount + 1) / 2
        return -(9.2f + foyerPairs * 3.4f)
    }

    private fun docsFirstFrameZ(): Float {
        if (activeCustomFolder != null) return 9.2f
        val customCount = customFolders.count { it.category == RoomCategory.DOCUMENTS }
        val foyerPairs = (customCount + 1) / 2
        return 9.2f + foyerPairs * 3.4f
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)

        val exts = GLES20.glGetString(GLES20.GL_EXTENSIONS) ?: ""
        supportsAnisotropy = exts.contains("GL_EXT_texture_filter_anisotropic")
        if (supportsAnisotropy) {
            val maxArr = FloatArray(1)
            GLES20.glGetFloatv(0x84FF, maxArr, 0)
            maxAnisotropy = maxArr[0].coerceIn(1f, 8f)
        }

        litShader = LitShader()
        videoShader = VideoOesShader()
        unitPlane = MeshBuilder.createUnitPlane()
        unitBox = MeshBuilder.createUnitBox()
        cylZ = MeshBuilder.createUnitCylinderZ(24)
        cylY = MeshBuilder.createUnitCylinderY(20)
        sphere = MeshBuilder.createUnitSphere(14, 22)

        floorTexId = uploadBitmapTexture(createFloorBitmap(), repeat = true)
        glowTexId = uploadBitmapTexture(createSoftGlowBitmap(), repeat = false)
        discoTexId = uploadBitmapTexture(createDiscoBallBitmap(), repeat = true)
        signPhotosTexId = uploadBitmapTexture(
            createSignBitmap("PHOTOS GALLERY", "Open gate to explore", 0xFFD8AB5C.toInt()),
            repeat = false
        )
        signVideosTexId = uploadBitmapTexture(
            createSignBitmap("CINEMA ROOM", "Private theater & live TV", 0xFF9D6BFF.toInt()),
            repeat = false
        )
        signAudioTexId = uploadBitmapTexture(
            createSignBitmap("MUSIC HUB", "3D DJ Stage & Sound Boost", 0xFF00E5FF.toInt()),
            repeat = false
        )
        signDocsTexId = uploadBitmapTexture(
            createSignBitmap("DOCUMENTS", "3D Library & PDF Archive", 0xFF7FD6A4.toInt()),
            repeat = false
        )
        signAppsTexId = uploadBitmapTexture(
            createSignBitmap("APP LOUNGE", "YouTube, TikTok & Web Apps", 0xFF00E5FF.toInt()),
            repeat = false
        )
        signDrawTexId = uploadBitmapTexture(
            createSignBitmap("DRAWING ROOM", "Live Co-op 3D Whiteboard", 0xFFFF9E6D.toInt()),
            repeat = false
        )
        signGameTexId = uploadBitmapTexture(
            createSignBitmap("GAME ROOM", "3D Arcade · Connect 4", 0xFF9D6BFF.toInt()),
            repeat = false
        )
        signEntranceTexId = uploadBitmapTexture(
            createSignBitmap("ENTER IN SAMU GALLERY", "Photos · Cinema · Music · Apps · Games", 0xFFD8AB5C.toInt()),
            repeat = false
        )
        appScreenTexId = 0
        drawBoardTexId = 0
        gameTableTexId = 0
        samuArtTexId = loadDrawableTexture(R.drawable.samu_gallery_art, 1024)
        peerNameTexId = 0
        peerNameTexLabel = ""
        peerChatTexId = 0
        peerChatRenderedKey = "" 

        setupVideoSurfaceTexture()
        setupAmbilightFbo()
        loadedTextures.clear()
        textureAspects.clear()
        doorSignTextures.clear()
        inFlightLoads.clear()
        lastFrameNs = System.nanoTime()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        val safeW = max(1, width)
        val safeH = max(1, height)
        viewportW = safeW
        viewportH = safeH
        GLES20.glViewport(0, 0, safeW, safeH)
        val aspect = safeW.toFloat() / safeH.toFloat()
        val fov = if (aspect < 1f) 72f else 62f
        Matrix.perspectiveM(projMatrix, 0, fov, aspect, 0.12f, 95f)
    }

    override fun onDrawFrame(gl: GL10?) {
        val frameStartNs = System.nanoTime()
        val dt = ((frameStartNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
        lastFrameNs = frameStartNs
        frameCounter++
        animTime += dt

        currentDay += (targetDay - currentDay) * min(1f, dt * 3.5f)
        cinemaDoorAngle += ((if (cinemaDoorWantedOpen) 88f else 0f) - cinemaDoorAngle) * min(1f, dt * 6.5f)
        photosDoorAngle += ((if (photosDoorWantedOpen) 88f else 0f) - photosDoorAngle) * min(1f, dt * 6.5f)
        audioDoorAngle += ((if (audioDoorWantedOpen) 88f else 0f) - audioDoorAngle) * min(1f, dt * 6.5f)
        docsDoorAngle += ((if (docsDoorWantedOpen) 88f else 0f) - docsDoorAngle) * min(1f, dt * 6.5f)
        appDoorAngle += ((if (appDoorWantedOpen) 88f else 0f) - appDoorAngle) * min(1f, dt * 6.5f)
        drawDoorAngle += ((if (drawDoorWantedOpen) 88f else 0f) - drawDoorAngle) * min(1f, dt * 6.5f)
        gameDoorAngle += ((if (gameDoorWantedOpen) 88f else 0f) - gameDoorAngle) * min(1f, dt * 6.5f)
        entranceDoorAngle += ((if (entranceDoorWantedOpen) 88f else 0f) - entranceDoorAngle) * min(1f, dt * 6.5f)

        val wantEye = if (isSeated) 1.24f else 1.68f
        seatEyeHeight += (wantEye - seatEyeHeight) * min(1f, dt * 8f)

        if (hasVideoFrame) {
            hasVideoFrame = false
            try {
                videoSurfaceTexture?.updateTexImage()
                videoSurfaceTexture?.getTransformMatrix(videoTexMatrix)
                if (videoPlaying && currentRoom == RoomType.VIDEOS && (frameCounter % 5L == 0L)) {
                    sampleCinemaAmbilight()
                }
            } catch (_: Throwable) {}
        }
        val ambiLerp = min(1f, dt * 5.5f)
        if (!videoPlaying) {
            targetAmbiR = 0.45f; targetAmbiG = 0.58f; targetAmbiB = 0.92f
        }
        ambiR += (targetAmbiR - ambiR) * ambiLerp
        ambiG += (targetAmbiG - ambiG) * ambiLerp
        ambiB += (targetAmbiB - ambiB) * ambiLerp

        processPendingTextureUpload()
        processPendingAppScreenUpload()
        processPendingBoardUpload()
        processPendingGameTableUpload()
        updateMovement(dt)

        audioUpdateAccum += dt
        if (audioUpdateAccum >= 0.06f) {
            audioUpdateAccum = 0f
            updateSpatialAudio()
        }

        val nowMs = System.currentTimeMillis()
        if (localEmote != AvatarEmote.NONE && nowMs > localEmoteEndMs) {
            localEmote = AvatarEmote.NONE
        }
        if (peerEmote != AvatarEmote.NONE && nowMs > peerEmoteEndMs) {
            peerEmote = AvatarEmote.NONE
        }
        if (dropAnimActive) {
            dropAnimProgress = (dropAnimProgress + dt * 1.15f).coerceIn(0f, 1f)
            if (dropAnimProgress >= 1f) dropAnimActive = false
        }
        val wantEmoteCam = (!isWardrobeMode && !dropAnimActive && localEmote != AvatarEmote.NONE)
        emoteCamBlend += ((if (wantEmoteCam) 1f else 0f) - emoteCamBlend) * min(1f, dt * 7.5f)
        val wantTp = (!isWardrobeMode && !dropAnimActive && isThirdPersonMode)
        thirdPersonBlend += ((if (wantTp) 1f else 0f) - thirdPersonBlend) * min(1f, dt * 8.0f)

        val bob = if (!isSeated && !isWardrobeMode && !isThirdPersonMode && headBobEnabled) {
            sin(bobPhase) * 0.030f * min(1f, hypot(velX, velZ) / 3f)
        } else 0f
        val eyeY = seatEyeHeight + bob

        val fwdX = -sin(camYaw)
        val fwdZ = -cos(camYaw)
        val rightX = cos(camYaw)
        val rightZ = -sin(camYaw)

        val renderCamX: Float
        val renderCamY: Float
        val renderCamZ: Float
        val lookX: Float
        val lookY: Float
        val lookZ: Float

        if (isWardrobeMode) {
            renderCamX = -16.0f
            renderCamY = 1.40f
            renderCamZ = 19.85f
            lookX = -16.0f
            lookY = 1.08f
            lookZ = 17.50f
        } else if (dropAnimActive) {
            val p = dropAnimProgress
            val ease = if (p < 0.5f) 4f * p * p * p else 1f - ((-2f * p + 2f).let { it * it * it }) / 2f
            val targetCamX = if (isThirdPersonMode) camX - fwdX * 2.2f + rightX * 0.22f else camX
            val targetCamY = if (isThirdPersonMode) 1.80f else eyeY
            val targetCamZ = if (isThirdPersonMode) camZ - fwdZ * 2.2f + rightZ * 0.22f else camZ
            renderCamX = lerp(-16.0f, targetCamX, ease)
            renderCamY = lerp(1.40f, targetCamY, ease)
            renderCamZ = lerp(19.85f, targetCamZ, ease)
            lookX = lerp(-16.0f, camX + fwdX * 3.0f, ease)
            lookY = lerp(1.08f, eyeY + sin(camPitch), ease)
            lookZ = lerp(17.50f, camZ + fwdZ * 3.0f, ease)
        } else if (emoteCamBlend > 0.02f) {
            val rawEx = camX + fwdX * 2.15f + rightX * 0.52f
            val rawEz = camZ + fwdZ * 2.15f + rightZ * 0.52f
            val clampedE = clampCamInsideRoom(rawEx, rawEz)
            val tpC = if (thirdPersonBlend > 0.02f) {
                clampCamInsideRoom(camX - fwdX * 2.30f + rightX * 0.24f, camZ - fwdZ * 2.30f + rightZ * 0.24f)
            } else (camX to camZ)
            val baseCx = lerp(camX, tpC.first, thirdPersonBlend)
            val baseCz = lerp(camZ, tpC.second, thirdPersonBlend)
            val baseCy = lerp(eyeY, if (isSeated) 1.56f else 1.82f, thirdPersonBlend)

            renderCamX = lerp(baseCx, clampedE.first, emoteCamBlend)
            renderCamY = lerp(baseCy, if (isSeated) 1.38f else 1.48f, emoteCamBlend)
            renderCamZ = lerp(baseCz, clampedE.second, emoteCamBlend)
            lookX = lerp(camX + fwdX * 3.0f, camX, emoteCamBlend)
            lookY = lerp(eyeY + sin(camPitch), if (isSeated) 0.96f else 1.12f, emoteCamBlend)
            lookZ = lerp(camZ + fwdZ * 3.0f, camZ, emoteCamBlend)
        } else if (thirdPersonBlend > 0.02f) {
            val rawTpX = camX - fwdX * 2.35f + rightX * 0.24f
            val rawTpZ = camZ - fwdZ * 2.35f + rightZ * 0.24f
            val clamped = clampCamInsideRoom(rawTpX, rawTpZ)
            val tpY = ((if (isSeated) 1.54f else 1.82f) - sin(camPitch) * 0.72f).coerceIn(0.65f, 3.85f)
            renderCamX = lerp(camX, clamped.first, thirdPersonBlend)
            renderCamY = lerp(eyeY, tpY, thirdPersonBlend)
            renderCamZ = lerp(camZ, clamped.second, thirdPersonBlend)
            lookX = camX + fwdX * 3.6f + rightX * 0.14f
            lookY = (if (isSeated) 1.04f else 1.36f) + sin(camPitch) * 2.4f
            lookZ = camZ + fwdZ * 3.6f + rightZ * 0.14f
        } else {
            renderCamX = camX
            renderCamY = eyeY
            renderCamZ = camZ
            lookX = camX + fwdX * cos(camPitch)
            lookY = eyeY + sin(camPitch)
            lookZ = camZ + fwdZ * cos(camPitch)
        }
        Matrix.setLookAtM(viewMatrix, 0, renderCamX, renderCamY, renderCamZ, lookX, lookY, lookZ, 0f, 1f, 0f)
        Matrix.multiplyMM(vpMatrix, 0, projMatrix, 0, viewMatrix, 0)

        val inCorridor = (currentRoom == RoomType.PHOTOS || currentRoom == RoomType.DOCUMENTS)
        val fogR = lerp(0.042f, 0.90f, currentDay)
        val fogG = lerp(0.046f, 0.87f, currentDay)
        val fogB = lerp(0.072f, 0.81f, currentDay)
        GLES20.glClearColor(fogR, fogG, fogB, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        litShader.use()
        GLES20.glUniform3f(litShader.uCameraPos, renderCamX, renderCamY, renderCamZ)
        val cinemaLiveAmbi = (currentRoom == RoomType.VIDEOS && videoPlaying)
        GLES20.glUniform3f(
            litShader.uAmbientColor,
            if (cinemaLiveAmbi) lerp(0.16f + ambiR * 0.22f, 0.60f, currentDay) else lerp(0.22f, 0.62f, currentDay),
            if (cinemaLiveAmbi) lerp(0.16f + ambiG * 0.22f, 0.58f, currentDay) else lerp(0.22f, 0.60f, currentDay),
            if (cinemaLiveAmbi) lerp(0.19f + ambiB * 0.22f, 0.54f, currentDay) else lerp(0.27f, 0.56f, currentDay)
        )
        GLES20.glUniform3f(litShader.uSunDir, 0.25f, 0.92f, 0.28f)
        GLES20.glUniform3f(
            litShader.uSunColor,
            lerp(0.16f, 0.52f, currentDay),
            lerp(0.16f, 0.49f, currentDay),
            lerp(0.22f, 0.43f, currentDay)
        )
        GLES20.glUniform3f(litShader.uFogColor, fogR, fogG, fogB)
        val fogNear = if (inCorridor) lerp(10f, 12f, currentDay) else lerp(12f, 20f, currentDay)
        val fogFar = if (inCorridor) lerp(30f, 34f, currentDay) else lerp(42f, 64f, currentDay)
        GLES20.glUniform1f(litShader.uFogNear, fogNear)
        GLES20.glUniform1f(litShader.uFogFar, fogFar)
        if (cinemaLiveAmbi) {
            // Real-time TV Ambilight illuminates sofa, coffee table, rug, speakers & room walls!
            GLES20.glUniform3f(litShader.uLightPos, 0f, 2.45f, -15.2f)
            GLES20.glUniform3f(
                litShader.uLightColor,
                lerp(ambiR, 0.5f + ambiR * 0.5f, currentDay),
                lerp(ambiG, 0.5f + ambiG * 0.5f, currentDay),
                lerp(ambiB, 0.5f + ambiB * 0.5f, currentDay)
            )
            GLES20.glUniform1f(litShader.uLightIntensity, lerp(3.4f, 1.35f, currentDay))
        } else {
            GLES20.glUniform3f(litShader.uLightPos, renderCamX, 3.6f, renderCamZ)
            GLES20.glUniform3f(
                litShader.uLightColor,
                1.0f,
                lerp(0.84f, 0.94f, currentDay),
                lerp(0.62f, 0.85f, currentDay)
            )
            GLES20.glUniform1f(litShader.uLightIntensity, lerp(1.25f, 0.55f, currentDay))
        }

        activeDoorPlacements.clear()
        activeLockerPlacements.clear()

        if (inEntranceStudio && activeCustomFolder == null) {
            renderEntranceStudioRoom()
        } else if (activeCustomFolder != null) {
            // Inside a Category Custom Room: render its dedicated 3D interior cleanly!
            when (currentRoom) {
                RoomType.PHOTOS -> renderPhotosRoom()
                RoomType.VIDEOS -> renderCinemaRoom()
                RoomType.AUDIO -> renderAudioRoom()
                RoomType.DOCUMENTS -> renderDocumentsRoom()
                else -> renderPhotosRoom()
            }
        } else {
            val showLobby = (currentRoom == RoomType.LOBBY) ||
                (currentRoom == RoomType.VIDEOS && cinemaDoorAngle > 2f) ||
                (currentRoom == RoomType.PHOTOS && photosDoorAngle > 2f) ||
                (currentRoom == RoomType.AUDIO && audioDoorAngle > 2f) ||
                (currentRoom == RoomType.DOCUMENTS && docsDoorAngle > 2f)
            val showCinema = (currentRoom == RoomType.VIDEOS) ||
                (currentRoom == RoomType.LOBBY && cinemaDoorAngle > 2f)
            val showPhotos = (currentRoom == RoomType.PHOTOS) ||
                (currentRoom == RoomType.LOBBY && photosDoorAngle > 2f)
            val showAudio = (currentRoom == RoomType.AUDIO) ||
                (currentRoom == RoomType.LOBBY && audioDoorAngle > 2f)
            val showDocs = (currentRoom == RoomType.DOCUMENTS) ||
                (currentRoom == RoomType.LOBBY && docsDoorAngle > 2f)

            if (showLobby) renderLobby()
            if (showPhotos) renderPhotosRoom()
            if (showCinema) renderCinemaRoom()
            if (showAudio) renderAudioRoom()
            if (showDocs) renderDocumentsRoom()
            if (currentRoom == RoomType.APPS) renderAppLoungeRoom()
            if (currentRoom == RoomType.DRAWING) renderDrawingRoom()
            if (currentRoom == RoomType.GAME) renderGameRoom()
            renderSwingingDoors()
        }

        // Render Local Player's 3D Avatar on Start Wardrobe Pedestal, during Drop-In, or during Emotes!
        renderLocalAvatarIfVisible(nowMs, renderCamX, renderCamZ)

        // Render connected Co-op friend's articulated 3D character!
        renderPeerAvatar(dt, eyeY)

        // App Lounge TV stays locked inside the 3D wall frame (zero floating!)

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
        if (isWardrobeMode || dropAnimActive) {
            velX = 0f; velZ = 0f
            return
        }
        if (isSeated) {
            velX = 0f; velZ = 0f
            onLocalPoseChanged?.invoke(camX, seatEyeHeight, camZ, camYaw, camPitch, currentRoom, true, false)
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

        localWalkSpeed = spd
        if (spd > 0.22f && !isSeated) {
            localWalkPhase += dt * 9.5f
        } else {
            localWalkPhase *= (1f - min(1f, dt * 8f))
        }
        if (activeCustomFolder == null && !inEntranceStudio) {
            updateCurrentRoomIfChanged(force = false)
        }
        onLocalPoseChanged?.invoke(camX, seatEyeHeight, camZ, camYaw, camPitch, currentRoom, isSeated, spd > 0.25f)
    }

    private fun applyConnectedCollision(nx: Float, nz: Float) {
        val inCustom = activeCustomFolder != null
        val cinemaOpen = !inCustom && cinemaDoorAngle > 45f
        val photosOpen = !inCustom && photosDoorAngle > 45f
        val audioOpen = !inCustom && audioDoorAngle > 45f
        val docsOpen = !inCustom && docsDoorAngle > 45f
        val appOpen = !inCustom && appDoorAngle > 45f
        val drawOpen = !inCustom && drawDoorAngle > 45f
        val gameOpen = !inCustom && gameDoorAngle > 45f
        val entranceOpen = !inCustom && entranceDoorAngle > 45f

        var x = nx
        var z = nz

        val photoPairs = max(8, (getActivePhotoList().size + 1) / 2)
        val maxPhotoEndX = photosFirstFrameX() - photoPairs * 4.4f - 2.0f

        val docPairs = max(6, (getActiveDocumentList().size + 1) / 2)
        val maxDocEndZ = docsFirstFrameZ() + docPairs * 4.4f + 2.0f

        when {
            // CHECK ENTRANCE STUDIO ROOM FIRST (X in [-22, -10], Z in [12, 22])
            inEntranceStudio -> {
                if (z < 12.60f && abs(x - (-16.0f)) < 1.18f && entranceOpen) {
                    inEntranceStudio = false
                    entranceDoorWantedOpen = false
                    camX = 0f; camZ = 4.10f; camYaw = 0f; camPitch = 0f
                    updateCurrentRoomIfChanged(force = true)
                    return
                }
                x = x.coerceIn(-21.35f, -10.65f)
                z = z.coerceIn(12.60f, 21.35f)
            }
            // CHECK GAME ROOM, DRAWING ROOM & APP LOUNGE FIRST
            camX > 22.0f && camZ < -10.0f -> {
                if (x < 24.45f && abs(z - (-17.0f)) < 1.05f && gameOpen) {
                    camX = 4.40f; camZ = -4.65f; camYaw = PI.toFloat()
                    updateCurrentRoomIfChanged(force = false)
                    return
                }
                x = x.coerceIn(24.45f, 34.65f)
                z = z.coerceIn(-21.35f, -12.65f)
                // Keep outside central Arcade Game Table footprint
                if (x in 29.75f..31.25f && z in -17.95f..-16.05f) {
                    if (abs(camX - 29.75f) < abs(camX - 31.25f)) x = 29.75f else x = 31.25f
                }
            }
            camX > 22.0f && camZ > 10.0f -> {
                if (x < 24.45f && abs(z - 17.0f) < 1.05f && drawOpen) {
                    camX = -4.40f; camZ = 4.65f; camYaw = 0f
                    updateCurrentRoomIfChanged(force = false)
                    return
                }
                x = x.coerceIn(24.45f, 34.65f)
                z = z.coerceIn(12.65f, 21.35f)
            }
            camX > 22.0f -> {
                if (x < 24.45f && abs(z) < 1.05f && appOpen) {
                    camX = 4.40f; camZ = 4.65f; camYaw = 0f
                    updateCurrentRoomIfChanged(force = false)
                    return
                }
                x = x.coerceIn(24.45f, 34.3f)
                z = z.coerceIn(-4.95f, 4.95f)
                if (x in 29.15f..30.55f && z in -1.95f..1.95f) {
                    if (abs(camX - 29.15f) < abs(camX - 30.55f)) x = 29.15f else x = 30.55f
                }
                if (x in 31.15f..32.35f && z in -1.25f..1.25f) {
                    if (abs(camX - 31.15f) < abs(camX - 32.35f)) x = 31.15f else x = 32.35f
                }
            }
            camZ < -6.0f -> {
                if (z > -6.35f) {
                    if (cinemaOpen && abs(x) < 0.92f) x = x.coerceIn(-0.92f, 0.92f) else z = -6.35f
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
            camZ > 6.0f -> {
                if (z < 6.35f) {
                    if (docsOpen && abs(x) < 0.92f) x = x.coerceIn(-0.92f, 0.92f) else z = 6.35f
                }
                if (z >= 6.35f) {
                    x = x.coerceIn(-3.15f, 3.15f)
                    z = z.coerceIn(6.35f, maxDocEndZ)
                }
            }
            camX < -6.0f -> {
                if (x > -6.35f) {
                    if (photosOpen && abs(z) < 0.92f) z = z.coerceIn(-0.92f, 0.92f) else x = -6.35f
                }
                if (x <= -6.35f) {
                    z = z.coerceIn(-3.15f, 3.15f)
                    x = x.coerceIn(maxPhotoEndX, -6.35f)
                }
            }
            camX > 6.0f -> {
                if (x < 6.35f) {
                    if (audioOpen && abs(z) < 0.92f) z = z.coerceIn(-0.92f, 0.92f) else x = 6.35f
                }
                if (x >= 6.35f) {
                    z = z.coerceIn(-5.0f, 5.0f)
                    x = x.coerceIn(6.35f, 13.7f)
                }
            }
            else -> {
                if (z < -5.55f) {
                    if (x in 3.55f..5.25f) {
                        if (gameOpen) {
                            placePlayerInRoom(RoomType.GAME)
                            updateCurrentRoomIfChanged(force = false)
                            return
                        } else z = -5.55f
                    } else if (cinemaOpen && abs(x) < 0.92f) {
                        x = x.coerceIn(-0.92f, 0.92f)
                    } else {
                        z = -5.55f
                    }
                }
                if (z > 5.55f) {
                    if (x in 3.55f..5.25f) {
                        if (appOpen) {
                            placePlayerInRoom(RoomType.APPS)
                            updateCurrentRoomIfChanged(force = false)
                            return
                        } else z = 5.55f
                    } else if (x in -5.25f..-3.55f) {
                        if (drawOpen) {
                            placePlayerInRoom(RoomType.DRAWING)
                            updateCurrentRoomIfChanged(force = false)
                            return
                        } else z = 5.55f
                    } else if (docsOpen && abs(x) < 0.92f) {
                        x = x.coerceIn(-0.92f, 0.92f)
                    } else {
                        z = 5.55f
                    }
                }
                if (x < -5.55f) {
                    if (photosOpen && abs(z) < 0.92f) z = z.coerceIn(-0.92f, 0.92f) else x = -5.55f
                }
                if (x > 5.55f) {
                    if (audioOpen && abs(z) < 0.92f) z = z.coerceIn(-0.92f, 0.92f) else x = 5.55f
                }
                if (x in -5.55f..5.55f && z in -5.55f..5.55f) {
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

    private fun updateCurrentRoomIfChanged(force: Boolean) {
        val detected = when {
            camX > 22.0f && camZ < -10.0f -> RoomType.GAME
            camX > 22.0f && camZ > 10.0f -> RoomType.DRAWING
            camX > 22.0f -> RoomType.APPS
            camZ < -6.0f -> RoomType.VIDEOS
            camZ > 6.0f -> RoomType.DOCUMENTS
            camX < -6.0f -> RoomType.PHOTOS
            camX > 6.0f -> RoomType.AUDIO
            else -> RoomType.LOBBY
        }
        if (detected != currentRoom || force) {
            currentRoom = detected
            onRoomChanged(detected)
        }
    }

    private fun updateSpatialAudio() {
        val cDist = hypot(camX - 0f, camZ - (-16.3f))
        val cVol = if (camZ < -6.0f) {
            (1.0f / (1.0f + 0.0085f * cDist * cDist)).coerceIn(0.38f, 1.0f)
        } else {
            val dGain = (1.0f / (1.0f + 0.015f * cDist * cDist)).coerceIn(0.05f, 0.58f)
            val occ = lerp(0.14f, 0.90f, (cinemaDoorAngle / 88f).coerceIn(0f, 1f))
            (dGain * occ).coerceIn(0.02f, 0.60f)
        }
        if (abs(cVol - lastCinemaSpatial) > 0.015f) {
            lastCinemaSpatial = cVol
            onCinemaAudioFactor(cVol)
        }

        val mDist = hypot(camX - 15.8f, camZ - 0f)
        val mVol = if (camX > 6.0f) {
            (1.0f / (1.0f + 0.0075f * mDist * mDist)).coerceIn(0.45f, 1.0f)
        } else {
            val dGain = (1.0f / (1.0f + 0.015f * mDist * mDist)).coerceIn(0.05f, 0.58f)
            val occ = lerp(0.14f, 0.90f, (audioDoorAngle / 88f).coerceIn(0f, 1f))
            (dGain * occ).coerceIn(0.02f, 0.60f)
        }
        if (abs(mVol - lastMusicSpatial) > 0.015f) {
            lastMusicSpatial = mVol
            onMusicAudioFactor(mVol)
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

        // North Wall (Z = -6.0) -> Cinema Room
        drawPlane(-3.65f, 2.3f, -6.0f, 0f, 0f, 4.7f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(3.65f, 2.3f, -6.0f, 0f, 0f, 4.7f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(0f, 4.0f, -6.0f, 0f, 0f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.08f)
        drawBox(-1.38f, 1.75f, -5.94f, 0.16f, 3.5f, 0.22f, 0.62f, 0.42f, 1.0f, 0.45f, 0.9f)
        drawBox(1.38f, 1.75f, -5.94f, 0.16f, 3.5f, 0.22f, 0.62f, 0.42f, 1.0f, 0.45f, 0.9f)
        drawBox(0f, 3.48f, -5.94f, 2.92f, 0.16f, 0.24f, 0.62f, 0.42f, 1.0f, 0.45f, 0.9f)
        drawPlane(0f, 4.05f, -5.92f, 0f, 0f, 2.2f, 0.92f, 1f, 1f, 1f, signVideosTexId, 0f, 0f, unlit = true)

        // South Wall (Z = +6.0) -> Documents Library
        drawPlane(-3.65f, 2.3f, 6.0f, 0f, 180f, 4.7f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(3.65f, 2.3f, 6.0f, 0f, 180f, 4.7f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(0f, 4.0f, 6.0f, 0f, 180f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.08f)
        drawBox(-1.38f, 1.75f, 5.94f, 0.16f, 3.5f, 0.22f, 0.50f, 0.84f, 0.64f, 0.45f, 0.9f)
        drawBox(1.38f, 1.75f, 5.94f, 0.16f, 3.5f, 0.22f, 0.50f, 0.84f, 0.64f, 0.45f, 0.9f)
        drawBox(0f, 3.48f, 5.94f, 2.92f, 0.16f, 0.24f, 0.50f, 0.84f, 0.64f, 0.45f, 0.9f)
        drawPlane(0f, 4.05f, 5.92f, 0f, 180f, 2.2f, 0.92f, 1f, 1f, 1f, signDocsTexId, 0f, 0f, unlit = true)

        // West Wall (X = -6.0) -> Photos Gallery
        drawPlane(-6.0f, 2.3f, -3.65f, 0f, 90f, 4.7f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(-6.0f, 2.3f, 3.65f, 0f, 90f, 4.7f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(-6.0f, 4.0f, 0f, 0f, 90f, 2.6f, 1.2f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawBox(-5.94f, 1.75f, -1.38f, 0.22f, 3.5f, 0.16f, 0.85f, 0.67f, 0.36f, 0.45f, 0.9f)
        drawBox(-5.94f, 1.75f, 1.38f, 0.22f, 3.5f, 0.16f, 0.85f, 0.67f, 0.36f, 0.45f, 0.9f)
        drawBox(-5.94f, 3.48f, 0f, 0.24f, 0.16f, 2.92f, 0.85f, 0.67f, 0.36f, 0.45f, 0.9f)
        drawPlane(-5.92f, 4.05f, 0f, 0f, 90f, 2.2f, 0.92f, 1f, 1f, 1f, signPhotosTexId, 0f, 0f, unlit = true)

        // East Wall (X = +6.0) -> Music Hub
        drawPlane(6.0f, 2.3f, -3.65f, 0f, -90f, 4.7f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(6.0f, 2.3f, 3.65f, 0f, -90f, 4.7f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(6.0f, 4.0f, 0f, 0f, -90f, 2.6f, 1.2f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawBox(5.94f, 1.75f, -1.38f, 0.22f, 3.5f, 0.16f, 0.0f, 0.88f, 1.0f, 0.50f, 0.9f)
        drawBox(5.94f, 1.75f, 1.38f, 0.22f, 3.5f, 0.16f, 0.0f, 0.88f, 1.0f, 0.50f, 0.9f)
        drawBox(5.94f, 3.48f, 0f, 0.24f, 0.16f, 2.92f, 0.0f, 0.88f, 1.0f, 0.50f, 0.9f)
        drawPlane(5.92f, 4.05f, 0f, 0f, -90f, 2.2f, 0.92f, 1f, 1f, 1f, signAudioTexId, 0f, 0f, unlit = true)

        // Skylight & glowing floor guide lines to all 4 main wings
        drawPlane(0f, 4.56f, 0f, 90f, 0f, 3.8f, 3.8f, 1f, 0.93f, 0.78f, 0, 0.85f, 0f)
        drawBox(0f, 0.01f, -3.0f, 0.06f, 0.02f, 5.6f, 0.62f, 0.42f, 1.0f, 0.40f, 0.8f)
        drawBox(0f, 0.01f, 3.0f, 0.06f, 0.02f, 5.6f, 0.50f, 0.84f, 0.64f, 0.40f, 0.8f)
        drawBox(-3.0f, 0.01f, 0f, 5.6f, 0.02f, 0.06f, 0.85f, 0.67f, 0.36f, 0.40f, 0.8f)
        drawBox(3.0f, 0.01f, 0f, 5.6f, 0.02f, 0.06f, 0.0f, 0.88f, 1.0f, 0.45f, 0.8f)

        // Center pedestal
        drawBox(0f, 0.45f, -0.4f, 1.1f, 0.9f, 1.1f, 0.16f, 0.17f, 0.22f, 0.05f, 0.6f)
        drawBox(0f, 0.94f, -0.4f, 1.22f, 0.06f, 1.22f, 0.85f, 0.67f, 0.36f, 0.25f, 0.9f)

        // Custom "Others (Mixed)" Room Doors mounted cleanly on Lobby flanking walls!
        // 3D Wall Keypad Lockers (Red/Green LED) right beside every main Lobby doorway!
        drawWallLocker("MAIN_VIDEOS", "Cinema Room", 1.78f, -5.94f, 0f, 0f, 1f)
        drawWallLocker("MAIN_DOCUMENTS", "Documents Library", -1.78f, 5.94f, 180f, 0f, -1f)
        drawWallLocker("MAIN_PHOTOS", "Photos Gallery", -5.94f, -1.78f, 90f, 1f, 0f)
        drawWallLocker("MAIN_AUDIO", "Music Hub", 5.94f, 1.78f, -90f, -1f, 0f)
        drawWallLocker("MAIN_APPS", "App Lounge", 3.12f, 5.94f, 180f, 0f, -1f)
        drawWallLocker("MAIN_DRAWING", "Drawing Room", -3.12f, 5.94f, 180f, 0f, -1f)
        drawWallLocker("MAIN_GAME", "Game Room", 3.12f, -5.94f, 0f, 0f, 1f)

        val othersRooms = customFolders.filter { it.category == RoomCategory.OTHERS || it.category == RoomCategory.VAULT }
        val slots = arrayOf(
            floatArrayOf(-4.2f, -5.94f, 0f, 0f, 1f),
            floatArrayOf(-5.94f, -3.8f, 90f, 1f, 0f),
            floatArrayOf(5.94f, -3.8f, -90f, -1f, 0f),
            floatArrayOf(-5.94f, 3.8f, 90f, 1f, 0f),
            floatArrayOf(5.94f, 3.8f, -90f, -1f, 0f)
        )
        for (i in 0 until min(othersRooms.size, slots.size)) {
            val s = slots[i]
            drawCustomRoomDoor(othersRooms[i], s[0], s[1], s[2], s[3], s[4])
        }

        // Cyber App Lounge Swinging Doorway in Lobby South-East corner
        drawBox(3.45f, 1.75f, 5.93f, 0.16f, 3.5f, 0.22f, 0.0f, 0.90f, 1.0f, 0.55f, 0.9f)
        drawBox(5.35f, 1.75f, 5.93f, 0.16f, 3.5f, 0.22f, 0.0f, 0.90f, 1.0f, 0.55f, 0.9f)
        drawBox(4.40f, 3.48f, 5.93f, 2.06f, 0.16f, 0.24f, 0.0f, 0.90f, 1.0f, 0.55f, 0.9f)
        drawPlane(4.40f, 1.72f, 5.98f, 0f, 180f, 1.78f, 3.40f, 0.03f, 0.22f, 0.34f, 0, 0.65f, 0.6f)
        drawSwingPortalDoor(3.52f, 5.93f, 1.76f, 3.36f, -appDoorAngle, axisX = true, 0.0f, 0.90f, 1.0f)
        drawPlane(4.40f, 4.02f, 5.91f, 0f, 180f, 1.85f, 0.78f, 1f, 1f, 1f, signAppsTexId, 0f, 0f, unlit = true)

        // Drawing Studio Swinging Doorway in Lobby South-West corner
        drawBox(-5.35f, 1.75f, 5.93f, 0.16f, 3.5f, 0.22f, 1.0f, 0.62f, 0.42f, 0.55f, 0.9f)
        drawBox(-3.45f, 1.75f, 5.93f, 0.16f, 3.5f, 0.22f, 1.0f, 0.62f, 0.42f, 0.55f, 0.9f)
        drawBox(-4.40f, 3.48f, 5.93f, 2.06f, 0.16f, 0.24f, 1.0f, 0.62f, 0.42f, 0.55f, 0.9f)
        drawPlane(-4.40f, 1.72f, 5.98f, 0f, 180f, 1.78f, 3.40f, 0.26f, 0.15f, 0.09f, 0, 0.65f, 0.6f)
        drawSwingPortalDoor(-5.28f, 5.93f, 1.76f, 3.36f, -drawDoorAngle, axisX = true, 1.0f, 0.62f, 0.42f)
        drawPlane(-4.40f, 4.02f, 5.91f, 0f, 180f, 1.85f, 0.78f, 1f, 1f, 1f, signDrawTexId, 0f, 0f, unlit = true)

        // Neon 3D Game Room Swinging Doorway in Lobby North-East corner
        drawBox(3.45f, 1.75f, -5.93f, 0.16f, 3.5f, 0.22f, 0.65f, 0.42f, 1.0f, 0.60f, 0.9f)
        drawBox(5.35f, 1.75f, -5.93f, 0.16f, 3.5f, 0.22f, 0.65f, 0.42f, 1.0f, 0.60f, 0.9f)
        drawBox(4.40f, 3.48f, -5.93f, 2.06f, 0.16f, 0.24f, 0.65f, 0.42f, 1.0f, 0.60f, 0.9f)
        drawPlane(4.40f, 1.72f, -5.98f, 0f, 0f, 1.78f, 3.40f, 0.16f, 0.08f, 0.28f, 0, 0.65f, 0.6f)
        drawSwingPortalDoor(3.52f, -5.93f, 1.76f, 3.36f, gameDoorAngle, axisX = true, 0.65f, 0.42f, 1.0f)
        drawPlane(4.40f, 4.02f, -5.91f, 0f, 0f, 1.85f, 0.78f, 1f, 1f, 1f, signGameTexId, 0f, 0f, unlit = true)
    }

    private fun renderSwingingDoors() {
        drawHingedDoor(-1.3f, -6.0f, cinemaDoorAngle, axisMode = 0, 0.62f, 0.42f, 1.0f)
        drawHingedDoor(-6.0f, -1.3f, photosDoorAngle, axisMode = 1, 0.85f, 0.67f, 0.36f)
        drawHingedDoor(6.0f, -1.3f, audioDoorAngle, axisMode = 2, 0.0f, 0.88f, 1.0f)
        drawHingedDoor(-1.3f, 6.0f, docsDoorAngle, axisMode = 3, 0.50f, 0.84f, 0.64f)
    }

    private fun drawHingedDoor(
        hingeX: Float,
        hingeZ: Float,
        angleDeg: Float,
        axisMode: Int,
        accentR: Float,
        accentG: Float,
        accentB: Float
    ) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, hingeX, 1.70f, hingeZ)
        when (axisMode) {
            0 -> {
                Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 1.30f, 0f, 0f)
                Matrix.scaleM(modelMatrix, 0, 2.56f, 3.38f, 0.13f)
            }
            1 -> {
                Matrix.rotateM(modelMatrix, 0, -angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 0f, 0f, 1.30f)
                Matrix.scaleM(modelMatrix, 0, 0.13f, 3.38f, 2.56f)
            }
            2 -> {
                Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 0f, 0f, 1.30f)
                Matrix.scaleM(modelMatrix, 0, 0.13f, 3.38f, 2.56f)
            }
            else -> {
                Matrix.rotateM(modelMatrix, 0, -angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 1.30f, 0f, 0f)
                Matrix.scaleM(modelMatrix, 0, 2.56f, 3.38f, 0.13f)
            }
        }
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, 0.14f, 0.15f, 0.20f, 1f)
        GLES20.glUniform1f(litShader.uEmissive, 0.08f)
        GLES20.glUniform1f(litShader.uSpecular, 0.7f)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)

        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, hingeX, 1.55f, hingeZ)
        when (axisMode) {
            0 -> {
                Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 2.25f, 0f, 0f)
                Matrix.scaleM(modelMatrix, 0, 0.08f, 0.65f, 0.22f)
            }
            1 -> {
                Matrix.rotateM(modelMatrix, 0, -angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 0f, 0f, 2.25f)
                Matrix.scaleM(modelMatrix, 0, 0.22f, 0.65f, 0.08f)
            }
            2 -> {
                Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 0f, 0f, 2.25f)
                Matrix.scaleM(modelMatrix, 0, 0.22f, 0.65f, 0.08f)
            }
            else -> {
                Matrix.rotateM(modelMatrix, 0, -angleDeg, 0f, 1f, 0f)
                Matrix.translateM(modelMatrix, 0, 2.25f, 0f, 0f)
                Matrix.scaleM(modelMatrix, 0, 0.08f, 0.65f, 0.22f)
            }
        }
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, accentR, accentG, accentB, 1f)
        GLES20.glUniform1f(litShader.uEmissive, 0.65f)
        GLES20.glUniform1f(litShader.uSpecular, 0.9f)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)
    }

    // Draws a glowing 3D Custom Room Door with its live Nameplate inside any Parent Room!
    private fun drawCustomRoomDoor(
        folder: CustomRoomFolder,
        x: Float,
        z: Float,
        rotY: Float,
        nx: Float,
        nz: Float
    ) {
        activeDoorPlacements.add(DoorPlacement(folder, x, z, rotY, nx, nz))

        val accent = folder.category.accentColor
        val ar = Color.red(accent) / 255f
        val ag = Color.green(accent) / 255f
        val ab = Color.blue(accent) / 255f

        val doorW = 1.95f
        val doorH = 2.95f
        val facingZ = abs(nz) > 0.5f

        // Door frame & dark architectural door leaf
        if (facingZ) {
            drawBox(x - doorW * 0.52f, doorH * 0.5f, z + nz * 0.05f, 0.14f, doorH + 0.1f, 0.18f, ar, ag, ab, 0.55f, 0.9f)
            drawBox(x + doorW * 0.52f, doorH * 0.5f, z + nz * 0.05f, 0.14f, doorH + 0.1f, 0.18f, ar, ag, ab, 0.55f, 0.9f)
            drawBox(x, doorH + 0.05f, z + nz * 0.05f, doorW + 0.24f, 0.14f, 0.20f, ar, ag, ab, 0.55f, 0.9f)
            drawBox(x, doorH * 0.5f, z + nz * 0.02f, doorW - 0.06f, doorH - 0.04f, 0.10f, 0.11f, 0.12f, 0.17f, 0.08f, 0.75f)
            drawBox(x + doorW * 0.34f, 1.38f, z + nz * 0.09f, 0.06f, 0.52f, 0.08f, ar, ag, ab, 0.85f, 0.95f)
        } else {
            drawBox(x + nx * 0.05f, doorH * 0.5f, z - doorW * 0.52f, 0.18f, doorH + 0.1f, 0.14f, ar, ag, ab, 0.55f, 0.9f)
            drawBox(x + nx * 0.05f, doorH * 0.5f, z + doorW * 0.52f, 0.18f, doorH + 0.1f, 0.14f, ar, ag, ab, 0.55f, 0.9f)
            drawBox(x + nx * 0.05f, doorH + 0.05f, z, 0.20f, 0.14f, doorW + 0.24f, ar, ag, ab, 0.55f, 0.9f)
            drawBox(x + nx * 0.02f, doorH * 0.5f, z, 0.10f, doorH - 0.04f, doorW - 0.06f, 0.11f, 0.12f, 0.17f, 0.08f, 0.75f)
            drawBox(x + nx * 0.09f, 1.38f, z + doorW * 0.34f, 0.08f, 0.52f, 0.06f, ar, ag, ab, 0.85f, 0.95f)
        }

        // Sharp unlit nameplate above the door showing the user's Folder Name!
        val signTex = getOrCreateCustomDoorSign(folder)
        drawPlane(
            x + nx * 0.10f, doorH + 0.58f, z + nz * 0.10f,
            0f, rotY, 1.85f, 0.76f,
            1f, 1f, 1f, signTex, 0f, 0f, unlit = true
        )

        // Wall-mounted 3D Keypad Locker right beside this Custom / Secret Vault door
        val lx = if (facingZ) x + 1.22f * nz else x
        val lz = if (facingZ) z else z - 1.22f * nx
        drawWallLocker("CUSTOM_${folder.id}", folder.name, lx, lz, rotY, nx, nz)
    }

    private fun getOrCreateCustomDoorSign(folder: CustomRoomFolder): Int {
        val key = "${folder.id}_${folder.name}_${folder.items.size}_${folder.category.name}"
        doorSignTextures[key]?.let { return it }
        val subtitle = "${folder.category.label} · ${folder.items.size} file${if (folder.items.size == 1) "" else "s"}"
        val bmp = createSignBitmap(folder.name.take(18), subtitle, folder.category.accentColor)
        val texId = uploadBitmapTexture(bmp, repeat = false)
        bmp.recycle()
        doorSignTextures[key] = texId
        return texId
    }

    private fun renderPhotosRoom() {
        val list = getActivePhotoList()
        val spacing = 4.4f
        val halfW = 3.7f
        val wallH = 4.6f
        val pairs = max(10, (list.size + 1) / 2)
        val startX = photosFirstFrameX()

        val cfCat = activeCustomFolder?.category
        val accentR = when (cfCat) { RoomCategory.VAULT -> 1.0f; RoomCategory.OTHERS -> 1.0f; else -> 0.85f }
        val accentG = when (cfCat) { RoomCategory.VAULT -> 0.28f; RoomCategory.OTHERS -> 0.62f; else -> 0.67f }
        val accentB = when (cfCat) { RoomCategory.VAULT -> 0.34f; RoomCategory.OTHERS -> 0.42f; else -> 0.36f }

        val wR = lerp(0.11f, 0.91f, currentDay)
        val wG = lerp(0.12f, 0.88f, currentDay)
        val wB = lerp(0.16f, 0.82f, currentDay)
        val fR = lerp(0.24f, 0.84f, currentDay)
        val fG = lerp(0.25f, 0.80f, currentDay)
        val fB = lerp(0.30f, 0.72f, currentDay)

        val maxX = -6.0f
        val minX = min(-62f, camX - 52f)
        val actualLen = maxX - minX
        val midX = (minX + maxX) * 0.5f

        drawPlane(midX, 0f, 0f, -90f, 0f, actualLen, halfW * 2f, fR, fG, fB, floorTexId, 0f, 0.8f)
        drawPlane(midX, wallH, 0f, 90f, 0f, actualLen, halfW * 2f, wR * 0.75f, wG * 0.75f, wB * 0.78f, 0, 0f, 0f)
        drawPlane(midX, wallH * 0.5f, -halfW, 0f, 0f, actualLen, wallH, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(midX, wallH * 0.5f, halfW, 0f, 180f, actualLen, wallH, wR, wG, wB, 0, 0f, 0.06f)

        drawPlane(midX, wallH - 0.03f, 0f, 90f, 0f, actualLen, 1.3f, 1f, 0.94f, 0.82f, 0, lerp(0.45f, 0.95f, currentDay), 0f)
        drawBox(midX, 0.01f, 0f, actualLen, 0.02f, 0.05f, accentR, accentG, accentB, 0.30f, 0.8f)

        // East entrance wall (X = -6.0)
        if (activeCustomFolder != null) {
            drawPlane(-6.0f, 2.3f, 0f, 0f, -90f, halfW * 2f, wallH, wR, wG, wB, 0, 0f, 0.06f)
            drawExitDoorVisual(-5.96f, 0f, -90f, -1f, 0f, accentR, accentG, accentB)
        } else {
            drawPlane(-6.0f, 2.3f, -2.5f, 0f, -90f, 2.4f, 4.6f, wR, wG, wB, 0, 0f, 0.06f)
            drawPlane(-6.0f, 2.3f, 2.5f, 0f, -90f, 2.4f, 4.6f, wR, wG, wB, 0, 0f, 0.06f)
            drawPlane(-6.0f, 4.0f, 0f, 0f, -90f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.06f)

            // Spawn user's Custom Photos Room Doors right in the Photos Foyer!
            val photoFolders = customFolders.filter { it.category == RoomCategory.PHOTOS }
            for (i in photoFolders.indices) {
                val fp = i / 2
                val isSouth = (i % 2 == 1)
                val dx = -(8.2f + fp * 3.4f)
                val dz = if (isSouth) halfW - 0.04f else -halfW + 0.04f
                val rY = if (isSouth) 180f else 0f
                val nz = if (isSouth) -1f else 1f
                drawCustomRoomDoor(photoFolders[i], dx, dz, rY, 0f, nz)
            }
        }

        // Sliding window of framed photos
        val centerPair = max(0, ((startX - camX) / spacing).toInt())
        val minPair = max(0, centerPair - 3)
        val maxPair = min(pairs - 1, centerPair + 6)
        for (p in minPair..maxPair) {
            val xPos = startX - p * spacing
            val northIdx = p * 2
            val southIdx = p * 2 + 1
            if (northIdx < list.size) {
                drawFramedPhoto(list[northIdx], xPos, 1.95f, -halfW + 0.04f, 0f, accentR, accentG, accentB)
            }
            if (southIdx < list.size) {
                drawFramedPhoto(list[southIdx], xPos, 1.95f, halfW - 0.04f, 180f, accentR, accentG, accentB)
            }
        }

        // Dreamy horizon mist ahead
        val fogR = lerp(0.042f, 0.90f, currentDay)
        val fogG = lerp(0.046f, 0.87f, currentDay)
        val fogB = lerp(0.072f, 0.81f, currentDay)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawMistPlane(camX - 24f, 2.3f, 0f, 90f, halfW * 2.2f, wallH * 1.1f, fogR, fogG, fogB, 0.42f)
        drawMistPlane(camX - 31f, 2.3f, 0f, 90f, halfW * 2.2f, wallH * 1.1f, fogR, fogG, fogB, 0.82f)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)

        if (loadedTextures.size > 48) {
            evictOldestTextures(36)
        }
    }

    // ==================== 4TH MAIN WING: DOCUMENTS LIBRARY (SOUTH +Z) ====================
    private fun renderDocumentsRoom() {
        val list = getActiveDocumentList()
        val spacing = 4.4f
        val halfW = 3.7f
        val wallH = 4.6f
        val pairs = max(8, (list.size + 1) / 2)
        val startZ = docsFirstFrameZ()

        val wR = lerp(0.09f, 0.90f, currentDay)
        val wG = lerp(0.12f, 0.89f, currentDay)
        val wB = lerp(0.11f, 0.84f, currentDay)
        val fR = lerp(0.19f, 0.82f, currentDay)
        val fG = lerp(0.24f, 0.80f, currentDay)
        val fB = lerp(0.22f, 0.74f, currentDay)

        val minZ = 6.0f
        val maxZ = max(62f, camZ + 52f)
        val actualLen = maxZ - minZ
        val midZ = (minZ + maxZ) * 0.5f

        drawPlane(0f, 0f, midZ, -90f, 0f, halfW * 2f, actualLen, fR, fG, fB, floorTexId, 0f, 0.75f)
        drawPlane(0f, wallH, midZ, 90f, 0f, halfW * 2f, actualLen, wR * 0.75f, wG * 0.75f, wB * 0.78f, 0, 0f, 0f)
        drawPlane(-halfW, wallH * 0.5f, midZ, 0f, 90f, actualLen, wallH, wR, wG, wB, 0, 0f, 0.06f)
        drawPlane(halfW, wallH * 0.5f, midZ, 0f, -90f, actualLen, wallH, wR, wG, wB, 0, 0f, 0.06f)

        drawPlane(0f, wallH - 0.03f, midZ, 90f, 0f, 1.3f, actualLen, 0.85f, 1.0f, 0.92f, 0, lerp(0.45f, 0.95f, currentDay), 0f)
        drawBox(0f, 0.01f, midZ, 0.05f, 0.02f, actualLen, 0.50f, 0.84f, 0.64f, 0.35f, 0.8f)

        // North entrance wall (Z = +6.0)
        if (activeCustomFolder != null) {
            drawPlane(0f, 2.3f, 6.0f, 0f, 0f, halfW * 2f, wallH, wR, wG, wB, 0, 0f, 0.06f)
            drawExitDoorVisual(0f, 6.04f, 0f, 0f, 1f, 0.50f, 0.84f, 0.64f)
        } else {
            drawPlane(-2.5f, 2.3f, 6.0f, 0f, 0f, 2.4f, 4.6f, wR, wG, wB, 0, 0f, 0.06f)
            drawPlane(2.5f, 2.3f, 6.0f, 0f, 0f, 2.4f, 4.6f, wR, wG, wB, 0, 0f, 0.06f)
            drawPlane(0f, 4.0f, 6.0f, 0f, 0f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.06f)

            // Spawn user's Custom Documents Room Doors in the Library Foyer!
            val docFolders = customFolders.filter { it.category == RoomCategory.DOCUMENTS }
            for (i in docFolders.indices) {
                val fp = i / 2
                val isEast = (i % 2 == 1)
                val dz = 8.2f + fp * 3.4f
                val dx = if (isEast) halfW - 0.04f else -halfW + 0.04f
                val rY = if (isEast) -90f else 90f
                val nx = if (isEast) -1f else 1f
                drawCustomRoomDoor(docFolders[i], dx, dz, rY, nx, 0f)
            }
        }

        // Framed Documents along West (-halfW) & East (+halfW) walls
        val centerPair = max(0, ((camZ - startZ) / spacing).toInt())
        val minPair = max(0, centerPair - 3)
        val maxPair = min(pairs - 1, centerPair + 6)
        for (p in minPair..maxPair) {
            val zPos = startZ + p * spacing
            val westIdx = p * 2
            val eastIdx = p * 2 + 1
            if (westIdx < list.size) {
                drawFramedDoc(list[westIdx], -halfW + 0.04f, 1.95f, zPos, 90f)
            }
            if (eastIdx < list.size) {
                drawFramedDoc(list[eastIdx], halfW - 0.04f, 1.95f, zPos, -90f)
            }
        }

        // Dreamy horizon mist ahead (+Z)
        val fogR = lerp(0.042f, 0.90f, currentDay)
        val fogG = lerp(0.046f, 0.87f, currentDay)
        val fogB = lerp(0.072f, 0.81f, currentDay)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        drawMistPlane(0f, 2.3f, camZ + 24f, 180f, halfW * 2.2f, wallH * 1.1f, fogR, fogG, fogB, 0.42f)
        drawMistPlane(0f, 2.3f, camZ + 31f, 180f, halfW * 2.2f, wallH * 1.1f, fogR, fogG, fogB, 0.82f)
        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)

        if (loadedTextures.size > 48) {
            evictOldestTextures(36)
        }
    }

    private fun drawExitDoorVisual(x: Float, z: Float, rotY: Float, nx: Float, nz: Float, r: Float, g: Float, b: Float) {
        val facingZ = abs(nz) > 0.5f
        if (facingZ) {
            drawBox(x, 1.50f, z + nz * 0.03f, 2.1f, 3.0f, 0.12f, 0.12f, 0.13f, 0.18f, 0.08f, 0.7f)
            drawBox(x, 3.05f, z + nz * 0.05f, 2.3f, 0.14f, 0.18f, r, g, b, 0.65f, 0.9f)
        } else {
            drawBox(x + nx * 0.03f, 1.50f, z, 0.12f, 3.0f, 2.1f, 0.12f, 0.13f, 0.18f, 0.08f, 0.7f)
            drawBox(x + nx * 0.05f, 3.05f, z, 0.18f, 0.14f, 2.3f, r, g, b, 0.65f, 0.9f)
        }
    }

    private fun drawFramedPhoto(
        item: MediaItem,
        x: Float, y: Float, z: Float, rotY: Float,
        frR: Float, frG: Float, frB: Float
    ) {
        val texId = getOrRequestTexture(item)
        val aspect = (textureAspects[item.id] ?: item.aspectRatio).coerceIn(0.40f, 2.55f)
        val maxW = 2.85f; val maxH = 2.05f
        val pw: Float; val ph: Float
        if (aspect >= maxW / maxH) { pw = maxW; ph = maxW / aspect } else { ph = maxH; pw = maxH * aspect }

        val border = 0.13f; val matPad = 0.055f
        val nz = if (rotY == 0f) 1f else -1f

        drawBox(x, y, z + nz * 0.04f, pw + border * 2f, ph + border * 2f, 0.08f, frR, frG, frB, 0.10f, 0.9f)
        drawBox(x, y, z + nz * 0.06f, pw + matPad * 2f, ph + matPad * 2f, 0.06f, 0.94f, 0.92f, 0.87f, 0.04f, 0.05f)
        drawBox(x, y + ph * 0.5f + 0.44f, z + nz * 0.25f, 0.55f, 0.07f, 0.10f, 0.14f, 0.15f, 0.18f, 0.08f, 0.7f)
        drawBox(x, y + ph * 0.5f + 0.39f, z + nz * 0.28f, 0.18f, 0.04f, 0.06f, 1.0f, 0.88f, 0.65f, 0.95f, 0f)

        if (texId != 0) {
            val tone = lerp(0.96f, 0.98f, currentDay)
            drawPlane(x, y, z + nz * 0.098f, 0f, rotY, pw, ph, tone, tone, tone, texId, 0f, 0f, unlit = true)
        } else {
            drawPlane(x, y, z + nz * 0.098f, 0f, rotY, pw, ph, 0.18f, 0.19f, 0.24f, 0, 0.15f, 0f)
        }
    }

    private fun drawFramedDoc(item: MediaItem, x: Float, y: Float, z: Float, rotY: Float) {
        val texId = getOrRequestTexture(item)
        val aspect = (textureAspects[item.id] ?: item.aspectRatio).coerceIn(0.55f, 1.6f)
        val maxW = 2.15f; val maxH = 2.15f
        val pw: Float; val ph: Float
        if (aspect >= 1f) { pw = maxW; ph = maxW / aspect } else { ph = maxH; pw = maxH * aspect }

        val border = 0.12f
        val nx = if (rotY > 0f) 1f else -1f

        drawBox(x + nx * 0.04f, y, z, 0.08f, ph + border * 2f, pw + border * 2f, 0.32f, 0.58f, 0.45f, 0.14f, 0.9f)
        drawBox(x + nx * 0.06f, y, z, 0.06f, ph + 0.08f, pw + 0.08f, 0.95f, 0.94f, 0.90f, 0.04f, 0.05f)
        drawBox(x + nx * 0.25f, y + ph * 0.5f + 0.42f, z, 0.10f, 0.07f, 0.55f, 0.14f, 0.16f, 0.18f, 0.08f, 0.7f)

        if (texId != 0) {
            drawPlane(x + nx * 0.098f, y, z, 0f, rotY, pw, ph, 0.98f, 0.98f, 0.98f, texId, 0f, 0f, unlit = true)
        } else {
            drawPlane(x + nx * 0.098f, y, z, 0f, rotY, pw, ph, 0.18f, 0.22f, 0.20f, 0, 0.15f, 0f)
        }
    }

    private fun renderCinemaRoom() {
        val activeVids = getActiveVideoList()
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

        if (activeCustomFolder != null) {
            drawPlane(0f, 2.3f, -6.0f, 0f, 180f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
            drawExitDoorVisual(0f, -6.04f, 180f, 0f, -1f, 0.62f, 0.42f, 1.0f)
        } else {
            drawPlane(-3.4f, 2.3f, -6.0f, 0f, 180f, 4.2f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
            drawPlane(3.4f, 2.3f, -6.0f, 0f, 180f, 4.2f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
            drawPlane(0f, 4.0f, -6.0f, 0f, 180f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.08f)

            // Spawn user's Custom Video Room Doors along the Cinema East (right) wall!
            val vidFolders = customFolders.filter { it.category == RoomCategory.VIDEOS }
            val slots = arrayOf(
                floatArrayOf(5.46f, -8.5f, -90f, -1f, 0f),
                floatArrayOf(5.46f, -11.3f, -90f, -1f, 0f),
                floatArrayOf(5.46f, -14.1f, -90f, -1f, 0f),
                floatArrayOf(-3.4f, -6.04f, 180f, 0f, -1f),
                floatArrayOf(3.4f, -6.04f, 180f, 0f, -1f)
            )
            for (i in 0 until min(vidFolders.size, slots.size)) {
                val s = slots[i]
                drawCustomRoomDoor(vidFolders[i], s[0], s[1], s[2], s[3], s[4])
            }
        }

        val energy = if (videoPlaying) cinemaVisualEnergy else 0.08f
        val rgbR = 0.55f + 0.45f * sin(animTime * (1.1f + energy * 1.6f))
        val rgbG = 0.45f + 0.45f * sin(animTime * (1.1f + energy * 1.6f) + 2.1f)
        val rgbB = 0.65f + 0.35f * sin(animTime * (1.1f + energy * 1.6f) + 4.2f)
        val coveEm = lerp(0.35f + energy * 0.75f, 0.20f, currentDay)
        drawBox(-5.44f, 4.05f, -11.25f, 0.05f, 0.07f, 9.6f, rgbR, rgbG, rgbB, coveEm, 0f)
        drawBox(5.44f, 4.05f, -11.25f, 0.05f, 0.07f, 9.6f, rgbR, rgbG, rgbB, coveEm, 0f)

        drawBox(0f, 0.015f, -11.2f, 4.4f, 0.03f, 3.8f, 0.14f, 0.11f, 0.19f, 0.04f, 0.05f)

        // Left wall round bulbs
        val bulbZs = floatArrayOf(-8.6f, -11.4f, -14.2f)
        for (bz in bulbZs) {
            drawBox(-5.45f, 2.75f, bz, 0.08f, 0.30f, 0.14f, 0.78f, 0.61f, 0.32f, 0.1f, 0.9f)
            drawBox(-5.28f, 2.75f, bz, 0.26f, 0.04f, 0.04f, 0.78f, 0.61f, 0.32f, 0.1f, 0.9f)
            drawCylY(-5.15f, 2.79f, bz, 0.11f, 0.08f, 0.78f, 0.61f, 0.32f, 0.1f, 0.9f)
            val bR = lerp(0.18f, 1.0f, currentDay)
            val bG = lerp(0.18f, 0.94f, currentDay)
            val bB = lerp(0.22f, 0.76f, currentDay)
            drawSphere(-5.15f, 2.95f, bz, 0.24f, bR, bG, bB, 0, lerp(0.03f, 1.35f, currentDay), 0.9f, 0f)
        }

        drawCinemaSofa()
        drawCoffeeTable()

        drawBox(0f, 0.36f, -15.85f, 5.4f, 0.72f, 0.80f, 0.12f, 0.11f, 0.14f, 0.04f, 0.6f)
        drawBox(0f, 0.74f, -15.85f, 5.5f, 0.04f, 0.86f, 0.82f, 0.65f, 0.35f, 0.22f, 0.9f)
        drawBox(0f, 0.84f, -15.65f, 2.4f, 0.13f, 0.20f, 0.08f, 0.08f, 0.10f, 0.08f, 0.85f)
        drawBox(0f, 0.84f, -15.54f, 1.8f, 0.02f, 0.02f, rgbR, rgbG, rgbB, 0.25f + energy * 0.95f, 0f)

        drawProRgbTowerSpeaker(-3.75f, -15.75f, rgbR, rgbG, rgbB, energy, rotY = 0f)
        drawProRgbTowerSpeaker(3.75f, -15.75f, rgbB, rgbR, rgbG, energy, rotY = 0f)

        val tvMaxW = 5.8f; val tvMaxH = 3.26f; val tvY = 2.52f; val tvZ = -16.28f
        drawBox(0f, tvY, tvZ - 0.07f, tvMaxW + 0.24f, tvMaxH + 0.24f, 0.14f, 0.05f, 0.05f, 0.07f, 0.04f, 0.9f)
        drawPlane(0f, tvY, tvZ + 0.005f, 0f, 0f, tvMaxW, tvMaxH, 0.025f, 0.025f, 0.035f, 0, 0.04f, 0.25f)

        val activeVid = activeVids.getOrNull(currentVideoIndex)
        val vAspect = (if (videoPlaying) currentVideoAspect else (activeVid?.let { textureAspects[it.id] ?: it.aspectRatio } ?: (16f / 9f)))
            .coerceIn(0.40f, 2.55f)
        val drawW: Float; val drawH: Float
        if (vAspect >= tvMaxW / tvMaxH) { drawW = tvMaxW; drawH = tvMaxW / vAspect } else { drawH = tvMaxH; drawW = tvMaxH * vAspect }

        if (videoPlaying && videoTexId != 0 && activeVids.isNotEmpty()) {
            videoShader.use()
            Matrix.setIdentityM(modelMatrix, 0)
            Matrix.translateM(modelMatrix, 0, 0f, tvY, tvZ + 0.022f)
            Matrix.scaleM(modelMatrix, 0, drawW, drawH, 1f)
            Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
            GLES20.glUniformMatrix4fv(videoShader.uMvp, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(videoShader.uTexMatrix, 1, false, videoTexMatrix, 0)
            GLES20.glUniform1f(videoShader.uGlare, currentDay * 0.52f)
            videoShader.bindExternalTexture(videoTexId)
            unitPlane.drawVideo(videoShader)
            litShader.use()
        } else {
            val posterTex = if (activeVid != null) getOrRequestTexture(activeVid) else signVideosTexId
            val pW = if (activeVid != null) drawW else tvMaxW
            val pH = if (activeVid != null) drawH else tvMaxH
            drawPlane(0f, tvY, tvZ + 0.022f, 0f, 0f, pW, pH, 1f, 1f, 1f, if (posterTex != 0) posterTex else signVideosTexId, 0f, 0f, unlit = true)
        }

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)

        val ambiStrength = if (videoPlaying) lerp(0.78f, 0.28f, currentDay) else (nightFactor * 0.35f)
        if (ambiStrength > 0.05f) {
            val spillR = if (videoPlaying) ambiR else 0.55f
            val spillG = if (videoPlaying) ambiG else 0.65f
            val spillB = if (videoPlaying) ambiB else 1.0f

            // Dynamic TV Ambilight washes back wall, side walls, floor & coffee table in the exact live TV color!
            drawGlowPlane(0f, tvY, -16.44f, 0f, 0f, tvMaxW + 4.2f, tvMaxH + 2.8f, spillR, spillG, spillB, ambiStrength)
            drawGlowPlane(-5.42f, tvY, -14.2f, 0f, 90f, 5.4f, 4.0f, spillR, spillG, spillB, ambiStrength * 0.52f)
            drawGlowPlane(5.42f, tvY, -14.2f, 0f, -90f, 5.4f, 4.0f, spillR, spillG, spillB, ambiStrength * 0.52f)
            drawGlowPlane(0f, 0.035f, -13.2f, -90f, 0f, 7.6f, 5.8f, spillR, spillG, spillB, ambiStrength * 0.42f)
        }

        if (currentDay > 0.08f) {
            for (bz in bulbZs) {
                drawGlowPlane(-5.44f, 2.95f, bz, 0f, 90f, 2.2f, 2.2f, 1.0f, 0.90f, 0.65f, currentDay * 0.55f)
            }
            if (!videoPlaying) {
                drawGlowPlane(-1.1f, tvY + 0.2f, tvZ + 0.04f, 0f, 0f, 3.8f, 2.8f, 1.0f, 0.95f, 0.84f, currentDay * 0.25f)
            }
        }

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun renderAudioRoom() {
        val wR = lerp(0.055f, 0.78f, currentDay)
        val wG = lerp(0.055f, 0.76f, currentDay)
        val wB = lerp(0.100f, 0.74f, currentDay)
        val fR = lerp(0.12f, 0.70f, currentDay)
        val fG = lerp(0.13f, 0.68f, currentDay)
        val fB = lerp(0.19f, 0.66f, currentDay)

        val energy = if (musicPlaying) musicVisualEnergy else 0.08f
        val beat = if (musicPlaying) (0.5f + 0.5f * sin(animTime * (7.5f + energy * 4.5f))) * energy else 0.05f
        val rgbR = 0.55f + 0.45f * sin(animTime * (1.6f + energy * 1.8f))
        val rgbG = 0.45f + 0.45f * sin(animTime * (1.6f + energy * 1.8f) + 2.1f)
        val rgbB = 0.65f + 0.35f * sin(animTime * (1.6f + energy * 1.8f) + 4.2f)

        drawPlane(12.0f, 0f, 0f, -90f, 0f, 12f, 11f, fR, fG, fB, floorTexId, 0f, 0.85f)
        drawPlane(12.0f, 4.6f, 0f, 90f, 0f, 12f, 11f, wR * 0.65f, wG * 0.65f, wB * 0.75f, 0, 0f, 0f)
        drawPlane(18.0f, 2.3f, 0f, 0f, -90f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(12.0f, 2.3f, -5.5f, 0f, 0f, 12f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(12.0f, 2.3f, 5.5f, 0f, 180f, 12f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.96f, 0, 0f, 0.08f)

        if (activeCustomFolder != null) {
            drawPlane(6.0f, 2.3f, 0f, 0f, 90f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
            drawExitDoorVisual(6.04f, 0f, 90f, 1f, 0f, 0.0f, 0.88f, 1.0f)
        } else {
            drawPlane(6.0f, 2.3f, -3.4f, 0f, 90f, 4.2f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
            drawPlane(6.0f, 2.3f, 3.4f, 0f, 90f, 4.2f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
            drawPlane(6.0f, 4.0f, 0f, 0f, 90f, 2.6f, 1.2f, wR, wG, wB, 0, 0f, 0.08f)

            // Spawn user's Custom Audio Room Doors along Music Hub North & South walls!
            val audioFolders = customFolders.filter { it.category == RoomCategory.AUDIO }
            val slots = arrayOf(
                floatArrayOf(8.5f, -5.46f, 0f, 0f, 1f),
                floatArrayOf(8.5f, 5.46f, 180f, 0f, -1f),
                floatArrayOf(11.6f, -5.46f, 0f, 0f, 1f),
                floatArrayOf(11.6f, 5.46f, 180f, 0f, -1f)
            )
            for (i in 0 until min(audioFolders.size, slots.size)) {
                val s = slots[i]
                drawCustomRoomDoor(audioFolders[i], s[0], s[1], s[2], s[3], s[4])
            }
        }

        val stripEm = 0.25f + energy * 0.95f
        drawBox(12.0f, 4.10f, -5.42f, 10.8f, 0.08f, 0.06f, rgbR, rgbG, rgbB, stripEm, 0f)
        drawBox(12.0f, 4.10f, 5.42f, 10.8f, 0.08f, 0.06f, rgbB, rgbR, rgbG, stripEm, 0f)
        drawBox(10.5f, 0.015f, -3.2f, 6.4f, 0.02f, 0.07f, 0.0f, 0.90f, 1.0f, 0.35f + beat * 0.85f, 0.8f)
        drawBox(10.5f, 0.015f, 3.2f, 6.4f, 0.02f, 0.07f, 1.0f, 0.25f, 0.85f, 0.35f + beat * 0.85f, 0.8f)

        val ballX = 11.4f; val ballY = 3.72f; val ballZ = 0f
        drawCylY(ballX, 4.22f, ballZ, 0.06f, 0.78f, 0.75f, 0.75f, 0.82f, 0.1f, 0.95f)
        drawSphere(
            ballX, ballY, ballZ, 0.92f,
            0.75f + 0.25f * rgbR, 0.75f + 0.25f * rgbG, 0.80f + 0.20f * rgbB,
            discoTexId, 0.35f + energy * 0.85f, 1.0f, animTime * (38f + energy * 45f)
        )

        drawBox(16.1f, 0.28f, 0f, 3.6f, 0.56f, 9.6f, 0.09f, 0.09f, 0.13f, 0.04f, 0.75f)
        drawBox(14.28f, 0.55f, 0f, 0.08f, 0.07f, 9.6f, rgbR, rgbG, rgbB, 0.40f + beat * 1.1f, 0f)
        drawBox(14.05f, 0.14f, 0f, 0.50f, 0.28f, 3.2f, 0.13f, 0.13f, 0.17f, 0.05f, 0.7f)

        drawCylY(14.6f, 2.5f, -4.3f, 0.16f, 4.0f, 0.28f, 0.30f, 0.36f, 0.06f, 0.9f)
        drawCylY(14.6f, 2.5f, 4.3f, 0.16f, 4.0f, 0.28f, 0.30f, 0.36f, 0.06f, 0.9f)
        drawBox(14.6f, 4.35f, 0f, 0.20f, 0.18f, 8.8f, 0.26f, 0.28f, 0.34f, 0.06f, 0.9f)
        val spotZs = floatArrayOf(-3.2f, -1.6f, 0f, 1.6f, 3.2f)
        for (i in spotZs.indices) {
            val sr = 0.5f + 0.5f * sin(animTime * 2.2f + i * 1.3f)
            val sg = 0.5f + 0.5f * sin(animTime * 2.2f + i * 1.3f + 2.1f)
            val sb = 0.5f + 0.5f * sin(animTime * 2.2f + i * 1.3f + 4.2f)
            drawCylY(14.6f, 4.18f, spotZs[i], 0.22f, 0.20f, sr, sg, sb, 0.35f + energy * 1.0f, 0.9f)
        }

        drawBox(15.25f, 1.06f, 0f, 1.10f, 1.00f, 3.40f, 0.08f, 0.08f, 0.11f, 0.06f, 0.85f)
        drawBox(14.69f, 1.06f, 0f, 0.04f, 0.82f, 3.10f, rgbR, rgbG, rgbB, 0.30f + beat * 1.15f, 0.2f)
        val spinGlow = 0.25f + energy * 1.0f
        for (tz in listOf(-0.98f, 0.98f)) {
            drawCylY(15.25f, 1.59f, tz, 0.64f, 0.06f, 0.16f, 0.17f, 0.22f, 0.08f, 0.95f)
            drawCylY(15.25f, 1.62f, tz, 0.52f, 0.03f, rgbB, rgbG, rgbR, spinGlow, 0.9f)
            drawCylY(15.25f, 1.64f, tz, 0.18f, 0.03f, 0.90f, 0.72f, 0.38f, 0.25f, 0.95f)
        }
        drawBox(15.25f, 1.60f, 0f, 0.62f, 0.07f, 0.86f, 0.12f, 0.12f, 0.16f, 0.08f, 0.8f)
        for (pz in listOf(-0.28f, -0.10f, 0.10f, 0.28f)) {
            drawBox(15.08f, 1.65f, pz, 0.12f, 0.03f, 0.12f, 0.0f, 0.95f, 1.0f, 0.35f + beat * 0.9f, 0f)
            drawBox(15.36f, 1.65f, pz, 0.12f, 0.03f, 0.12f, 1.0f, 0.22f, 0.78f, 0.35f + beat * 0.9f, 0f)
        }

        for (i in 0 until 10) {
            val zPos = -3.6f + i * 0.80f
            val wave = 0.5f + 0.5f * sin(animTime * (5.2f + i * 0.45f) + i * 0.9f)
            val barH = if (musicPlaying) (0.35f + wave * (0.9f + energy * 2.1f)).coerceIn(0.3f, 3.2f) else 0.35f
            val br = 0.2f + 0.8f * (i / 9f)
            val bg = 0.85f - 0.5f * (i / 9f)
            val bb = 1.0f - 0.35f * (i / 9f)
            drawBox(17.75f, 0.58f + barH * 0.5f, zPos, 0.18f, barH, 0.52f, br, bg, bb, 0.30f + energy * 1.05f, 0.4f)
        }

        drawProRgbTowerSpeaker(15.85f, -3.55f, rgbR, rgbG, rgbB, energy, rotY = -90f, baseY = 0.56f)
        drawProRgbTowerSpeaker(15.85f, 3.55f, rgbB, rgbR, rgbG, energy, rotY = -90f, baseY = 0.56f)

        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
        GLES20.glDepthMask(false)

        val beamAlpha = (0.18f + energy * 0.45f).coerceIn(0.15f, 0.75f)
        for (k in 0 until 6) {
            val ang = animTime * (0.9f + energy * 0.9f) + k * (PI.toFloat() / 3f)
            val spotX = ballX + cos(ang) * 3.4f
            val spotZ = ballZ + sin(ang) * 3.4f
            val cr = 0.5f + 0.5f * sin(ang)
            val cg = 0.5f + 0.5f * sin(ang + 2.1f)
            val cb = 0.5f + 0.5f * sin(ang + 4.2f)
            drawGlowPlane(spotX, 0.03f, spotZ, -90f, 0f, 1.9f, 1.9f, cr, cg, cb, beamAlpha)
        }
        drawGlowPlane(ballX, 4.52f, ballZ, 90f, 0f, 4.2f, 4.2f, rgbR, rgbG, rgbB, beamAlpha * 0.75f)

        GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    private fun drawProRgbTowerSpeaker(
        sx: Float, sz: Float, r: Float, g: Float, b: Float,
        soundEnergy: Float, rotY: Float, baseY: Float = 0f
    ) {
        val facingNegX = (rotY < -45f)
        fun placeBox(lx: Float, ly: Float, lz: Float, w: Float, h: Float, d: Float, cr: Float, cg: Float, cb: Float, em: Float, sp: Float) {
            if (facingNegX) drawBox(sx - lz, baseY + ly, sz + lx, d, h, w, cr, cg, cb, em, sp)
            else drawBox(sx + lx, baseY + ly, sz + lz, w, h, d, cr, cg, cb, em, sp)
        }
        fun placeCylDriver(lx: Float, ly: Float, lz: Float, dia: Float, depth: Float, cr: Float, cg: Float, cb: Float, em: Float, sp: Float) {
            if (facingNegX) drawCylX(sx - lz, baseY + ly, sz + lx, dia, depth, cr, cg, cb, em, sp)
            else drawCylZ(sx + lx, baseY + ly, sz + lz, dia, depth, cr, cg, cb, em, sp)
        }
        fun placeCylV(lx: Float, ly: Float, lz: Float, dia: Float, h: Float, cr: Float, cg: Float, cb: Float, em: Float, sp: Float) {
            if (facingNegX) drawCylY(sx - lz, baseY + ly, sz + lx, dia, h, cr, cg, cb, em, sp)
            else drawCylY(sx + lx, baseY + ly, sz + lz, dia, h, cr, cg, cb, em, sp)
        }

        val e = soundEnergy.coerceIn(0f, 1.8f)
        val rgbEm = (0.14f + e * 0.92f).coerceIn(0.10f, 1.45f)
        val beatSin = sin(animTime * (10.5f + e * 4.5f))
        val vibScale = 1.0f + 0.085f * e * beatSin
        val conePump = 0.032f * e * beatSin

        for (fx in listOf(-0.34f, 0.34f)) {
            for (fz in listOf(-0.28f, 0.28f)) {
                placeCylV(fx, 0.04f, fz, 0.08f, 0.08f, 0.85f, 0.67f, 0.36f, 0.15f, 0.95f)
            }
        }
        placeBox(0f, 0.11f, 0f, 0.86f, 0.08f, 0.78f, 0.07f, 0.07f, 0.09f, 0.04f, 0.85f)
        placeBox(0f, 1.32f, 0f, 0.74f, 2.34f, 0.68f, 0.11f, 0.10f, 0.13f, 0.04f, 0.65f)
        placeBox(-0.38f, 1.32f, -0.02f, 0.04f, 2.26f, 0.62f, 0.22f, 0.15f, 0.11f, 0.04f, 0.5f)
        placeBox(0.38f, 1.32f, -0.02f, 0.04f, 2.26f, 0.62f, 0.22f, 0.15f, 0.11f, 0.04f, 0.5f)
        placeBox(0f, 1.32f, 0.34f, 0.64f, 2.24f, 0.04f, 0.05f, 0.05f, 0.07f, 0.04f, 0.95f)
        placeBox(0f, 2.51f, 0f, 0.70f, 0.05f, 0.64f, 0.20f, 0.20f, 0.25f, 0.08f, 0.95f)

        placeCylV(-0.34f, 1.32f, 0.34f, 0.038f, 2.18f, r, g, b, rgbEm, 0f)
        placeCylV(0.34f, 1.32f, 0.34f, 0.038f, 2.18f, r, g, b, rgbEm, 0f)

        val twY = 2.18f
        placeCylDriver(0f, twY, 0.365f, 0.26f, 0.03f, r, g, b, rgbEm, 0.5f)
        placeCylDriver(0f, twY, 0.375f, 0.21f, 0.03f, 0.16f, 0.16f, 0.20f, 0.05f, 0.9f)
        placeCylDriver(0f, twY, 0.390f, 0.09f, 0.04f, 0.88f, 0.70f, 0.38f, 0.25f, 0.98f)

        val driverSpecs = arrayOf(floatArrayOf(1.62f, 0.46f), floatArrayOf(0.96f, 0.54f))
        for (i in driverSpecs.indices) {
            val dy = driverSpecs[i][0]
            val scaleMul = if (i == 1) vibScale else (1f + (vibScale - 1f) * 0.55f)
            val dia = driverSpecs[i][1] * scaleMul
            val bump = if (i == 1) conePump else conePump * 0.55f

            placeCylDriver(0f, dy, 0.365f, dia + 0.075f, 0.028f, r, g, b, rgbEm, 0.3f)
            placeCylDriver(0f, dy, 0.374f, dia + 0.025f, 0.028f, 0.26f, 0.27f, 0.32f, 0.06f, 0.95f)
            placeCylDriver(0f, dy, 0.384f + bump * 0.4f, dia * 0.88f, 0.028f, 0.05f, 0.05f, 0.07f, 0.02f, 0.75f)
            placeCylDriver(0f, dy, 0.392f + bump * 0.7f, dia * 0.70f, 0.024f, 0.11f, 0.11f, 0.14f, 0.04f, 0.65f)
            placeCylDriver(0f, dy, 0.408f + bump, dia * 0.28f, 0.038f, 0.84f, 0.67f, 0.36f, 0.22f + e * 0.25f, 0.98f)
        }

        placeCylDriver(0f, 0.42f, 0.365f, 0.20f, 0.03f, 0.32f, 0.33f, 0.38f, 0.08f, 0.9f)
        placeCylDriver(0f, 0.42f, 0.375f, 0.14f, 0.03f, 0.02f, 0.02f, 0.03f, 0.0f, 0.1f)
    }

    private fun drawCinemaSofa() {
        val sx = 0f; val sz = -10.2f
        val leatherR = 0.16f; val leatherG = 0.12f; val leatherB = 0.11f
        val cushionR = 0.22f; val cushionG = 0.16f; val cushionB = 0.15f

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
        val tx = 0f; val tz = -12.15f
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
        } else if (activeCustomFolder != null) {
            // Check Exit Door back to parent room
            val exitDist = when (currentRoom) {
                RoomType.PHOTOS -> hypot(camX - (-6.0f), camZ - 0f)
                RoomType.VIDEOS -> hypot(camX - 0f, camZ - (-6.0f))
                RoomType.AUDIO -> hypot(camX - 6.0f, camZ - 0f)
                RoomType.DOCUMENTS -> hypot(camX - 0f, camZ - 6.0f)
                else -> 99f
            }
            val distSofa = hypot(camX - 0f, camZ - (-10.2f))
            found = when {
                exitDist < 2.25f -> TargetInfo(TargetType.EXIT_CUSTOM, -1, "Exit: ${activeCustomFolder?.name ?: "Room"}")
                currentRoom == RoomType.VIDEOS && distSofa < 2.35f -> TargetInfo(TargetType.SOFA_SIT, -1, "Sit on Sofa")
                else -> raycastLookTarget(eyeY)
            }
        } else {
            // Check if player is aiming directly at any 3D Door Keypad Locker!
            val aimedLocker = raycastWallLocker(eyeY)

            // Check nearest Custom Room Door in current parent room
            var nearestCustom: DoorPlacement? = null
            var bestDist = 2.25f
            for (dp in activeDoorPlacements) {
                val d = hypot(camX - dp.x, camZ - dp.z)
                if (d < bestDist) {
                    bestDist = d
                    nearestCustom = dp
                }
            }

            val distAppPortal = hypot(camX - 4.40f, camZ - 5.93f)
            val distDrawPortal = hypot(camX - (-4.40f), camZ - 5.93f)
            val distGamePortal = hypot(camX - 4.40f, camZ - (-5.93f))
            val distAppExit = hypot(camX - 24.10f, camZ - 0f)
            val distDrawExit = hypot(camX - 24.10f, camZ - 17.0f)
            val distGameExit = hypot(camX - 24.10f, camZ - (-17.0f))
            val distAppSofa = hypot(camX - 29.85f, camZ - 0f)
            val distCinemaGate = hypot(camX - 0f, camZ - (-6.0f))
            val distPhotosGate = hypot(camX - (-6.0f), camZ - 0f)
            val distAudioGate = hypot(camX - 6.0f, camZ - 0f)
            val distDocsGate = hypot(camX - 0f, camZ - 6.0f)
            val distSofa = hypot(camX - 0f, camZ - (-10.2f))

            found = when {
                inEntranceStudio -> {
                    val distEntDoor = hypot(camX - (-16.0f), camZ - 12.10f)
                    if (distEntDoor < 3.6f) {
                        TargetInfo(
                            TargetType.GATE_ENTRANCE,
                            -1,
                            if (entranceDoorWantedOpen) "Walk In → SaMu Gallery" else "Open: Enter SaMu Gallery"
                        )
                    } else TargetInfo()
                }
                aimedLocker != null -> TargetInfo(
                    TargetType.DOOR_LOCKER,
                    -1,
                    aimedLocker.title,
                    aimedLocker.doorId
                )
                nearestCustom != null -> TargetInfo(
                    TargetType.CUSTOM_DOOR,
                    -1,
                    "Enter: ${nearestCustom.folder.name}",
                    nearestCustom.folder.id
                )
                currentRoom == RoomType.LOBBY && distAppPortal < 2.35f -> TargetInfo(TargetType.GATE_APPS, -1, if (appDoorWantedOpen) "Close App Gate" else "Open App Gate")
                currentRoom == RoomType.LOBBY && distDrawPortal < 2.35f -> TargetInfo(TargetType.GATE_DRAWING, -1, if (drawDoorWantedOpen) "Close Drawing Gate" else "Open Drawing Gate")
                currentRoom == RoomType.APPS && distAppExit < 2.35f -> TargetInfo(TargetType.GATE_APPS, -1, if (appDoorWantedOpen) "Close Gate (Walk Out)" else "Open Exit Gate")
                currentRoom == RoomType.DRAWING && distDrawExit < 2.35f -> TargetInfo(TargetType.GATE_DRAWING, -1, if (drawDoorWantedOpen) "Close Gate (Walk Out)" else "Open Exit Gate")
                currentRoom == RoomType.APPS && distAppSofa < 2.35f -> TargetInfo(TargetType.APP_SOFA_SIT, -1, "Sit on Sofa")
                currentRoom == RoomType.LOBBY && distGamePortal < 2.35f -> TargetInfo(TargetType.GATE_GAME, -1, if (gameDoorWantedOpen) "Close Game Gate" else "Open Game Gate")
                currentRoom == RoomType.GAME && distGameExit < 2.35f -> TargetInfo(TargetType.GATE_GAME, -1, if (gameDoorWantedOpen) "Close Gate (Walk Out)" else "Open Exit Gate")
                currentRoom == RoomType.DRAWING && findNearestClassChair() >= 0 -> {
                    val ci = findNearestClassChair()
                    TargetInfo(TargetType.CLASS_CHAIR_SIT, ci, "Sit: Chair #${ci + 1}")
                }
                currentRoom == RoomType.GAME && findNearestGameChair() >= 0 -> {
                    val gi = findNearestGameChair()
                    TargetInfo(TargetType.GAME_CHAIR_SIT, gi, "Sit: Gaming Chair #${gi + 1}")
                }
                distCinemaGate < 2.45f -> TargetInfo(TargetType.GATE_CINEMA, -1, if (cinemaDoorWantedOpen) "Close Gate" else "Open Gate")
                distPhotosGate < 2.45f -> TargetInfo(TargetType.GATE_PHOTOS, -1, if (photosDoorWantedOpen) "Close Gate" else "Open Gate")
                distAudioGate < 2.45f -> TargetInfo(TargetType.GATE_AUDIO, -1, if (audioDoorWantedOpen) "Close Gate" else "Open Gate")
                distDocsGate < 2.45f -> TargetInfo(TargetType.GATE_DOCUMENTS, -1, if (docsDoorWantedOpen) "Close Gate" else "Open Gate")
                currentRoom == RoomType.VIDEOS && distSofa < 2.35f -> TargetInfo(TargetType.SOFA_SIT, -1, "Sit on Sofa")
                else -> raycastLookTarget(eyeY)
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

        when (currentRoom) {
            RoomType.PHOTOS -> {
                val halfW = 3.7f
                val spacing = 4.4f
                val startX = photosFirstFrameX()
                val list = getActivePhotoList()
                if (abs(dirZ) > 0.15f) {
                    val isSouth = dirZ > 0f
                    val wallZ = if (isSouth) halfW - 0.1f else -halfW + 0.1f
                    val t = (wallZ - camZ) / dirZ
                    if (t in 0.5f..7.5f) {
                        val hx = camX + dirX * t
                        val hy = eyeY + dirY * t
                        if (hy in 0.70f..3.25f && hx < startX + 1.8f) {
                            val pair = ((startX - hx) / spacing + 0.5f).toInt()
                            val idx = pair * 2 + if (isSouth) 1 else 0
                            if (pair >= 0 && idx in list.indices) {
                                val frameX = startX - pair * spacing
                                if (abs(hx - frameX) < 1.60f) {
                                    return TargetInfo(TargetType.PHOTO, idx, list[idx].title)
                                }
                            }
                        }
                    }
                }
            }
            RoomType.DOCUMENTS -> {
                val halfW = 3.7f
                val spacing = 4.4f
                val startZ = docsFirstFrameZ()
                val list = getActiveDocumentList()
                if (abs(dirX) > 0.15f) {
                    val isEast = dirX > 0f
                    val wallX = if (isEast) halfW - 0.1f else -halfW + 0.1f
                    val t = (wallX - camX) / dirX
                    if (t in 0.5f..7.5f) {
                        val hz = camZ + dirZ * t
                        val hy = eyeY + dirY * t
                        if (hy in 0.70f..3.25f && hz > startZ - 1.8f) {
                            val pair = ((hz - startZ) / spacing + 0.5f).toInt()
                            val idx = pair * 2 + if (isEast) 1 else 0
                            if (pair >= 0 && idx in list.indices) {
                                val frameZ = startZ + pair * spacing
                                if (abs(hz - frameZ) < 1.50f) {
                                    return TargetInfo(TargetType.DOCUMENT, idx, list[idx].title)
                                }
                            }
                        }
                    }
                }
            }
            RoomType.VIDEOS -> {
                if (dirZ < -0.2f) {
                    val t = (-16.25f - camZ) / dirZ
                    if (t in 0.8f..11f) {
                        val hx = camX + dirX * t
                        val hy = eyeY + dirY * t
                        if (abs(hx) < 3.0f && hy in 0.8f..4.2f) {
                            val title = getActiveVideoList().getOrNull(currentVideoIndex)?.title ?: "Cinema TV"
                            return TargetInfo(TargetType.CINEMA_SCREEN, currentVideoIndex, title)
                        }
                    }
                }
            }
            RoomType.AUDIO -> {
                if (dirX > 0.25f) {
                    val t = (15.0f - camX) / dirX
                    if (t in 0.8f..9.0f) {
                        val hz = camZ + dirZ * t
                        val hy = eyeY + dirY * t
                        if (abs(hz) < 2.2f && hy in 0.6f..2.6f) {
                            val title = getActiveAudioList().getOrNull(currentAudioIndex)?.title ?: "DJ Booth"
                            return TargetInfo(TargetType.DJ_BOOTH, currentAudioIndex, title)
                        }
                    }
                }
            }
            RoomType.APPS -> {
                if (dirX > 0.25f) {
                    val t = (35.75f - camX) / dirX
                    if (t in 0.8f..11.5f) {
                        val hz = camZ + dirZ * t
                        val hy = eyeY + dirY * t
                        if (abs(hz) < 3.1f && hy in 0.6f..4.3f) {
                            return TargetInfo(TargetType.APP_SCREEN, -1, "Watch TV: $appScreenTitle")
                        }
                    }
                }
            }
            RoomType.DRAWING -> {
                if (dirX > 0.20f) {
                    val t = (35.75f - camX) / dirX
                    if (t in 0.8f..11.5f) {
                        val hz = camZ + dirZ * t
                        val hy = eyeY + dirY * t
                        if (abs(hz - 17.0f) < 3.4f && hy in 0.5f..4.3f) {
                            return TargetInfo(TargetType.WHITEBOARD, -1, "Open Whiteboard")
                        }
                    }
                }
            }
            RoomType.GAME -> {
                val vx = 30.5f - camX
                val vy = 1.08f - eyeY
                val vz = -17.0f - camZ
                val dist = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz)
                if (dist in 0.5f..6.5f) {
                    val dot = (vx * dirX + vy * dirY + vz * dirZ) / dist
                    if (dot > 0.86f) {
                        return TargetInfo(TargetType.GAME_TABLE, -1, "Play Connect 4")
                    }
                }
            }
            else -> {}
        }
        return TargetInfo()
    }

    private fun drawPlane(
        x: Float, y: Float, z: Float, rotX: Float, rotY: Float,
        sx: Float, sy: Float, r: Float, g: Float, b: Float,
        texId: Int, emissive: Float, spec: Float, unlit: Boolean = false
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
        GLES20.glUniform1f(litShader.uUnlit, if (unlit) 1f else 0f)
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

    private fun drawMistPlane(x: Float, y: Float, z: Float, rotY: Float, sx: Float, sy: Float, r: Float, g: Float, b: Float, alpha: Float) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.rotateM(modelMatrix, 0, rotY, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, sx, sy, 1f)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, alpha)
        GLES20.glUniform1f(litShader.uEmissive, 0f)
        GLES20.glUniform1f(litShader.uSpecular, 0f)
        GLES20.glUniform1f(litShader.uUnlit, 1f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitPlane.drawLit(litShader)
    }

    private fun drawGlowPlane(
        x: Float, y: Float, z: Float, rotX: Float, rotY: Float,
        sx: Float, sy: Float, r: Float, g: Float, b: Float, alpha: Float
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
        GLES20.glUniform1f(litShader.uUnlit, 1f)
        GLES20.glUniform1f(litShader.uUseTexture, 1f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, glowTexId)
        GLES20.glUniform1i(litShader.uTexture, 0)
        unitPlane.drawLit(litShader)
    }

    private fun drawBox(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, r: Float, g: Float, b: Float, em: Float, spec: Float) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.scaleM(modelMatrix, 0, sx, sy, sz)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, em)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)
    }

    private fun drawCylZ(x: Float, y: Float, z: Float, dia: Float, depth: Float, r: Float, g: Float, b: Float, em: Float, spec: Float) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.scaleM(modelMatrix, 0, dia, dia, depth)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, em)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        cylZ.drawLit(litShader)
    }

    private fun drawCylX(x: Float, y: Float, z: Float, dia: Float, depth: Float, r: Float, g: Float, b: Float, em: Float, spec: Float) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.rotateM(modelMatrix, 0, -90f, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, dia, dia, depth)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, em)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        cylZ.drawLit(litShader)
    }

    private fun drawCylY(x: Float, y: Float, z: Float, dia: Float, height: Float, r: Float, g: Float, b: Float, em: Float, spec: Float) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        Matrix.scaleM(modelMatrix, 0, dia, height, dia)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, em)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        cylY.drawLit(litShader)
    }

    private fun drawSphere(x: Float, y: Float, z: Float, dia: Float, r: Float, g: Float, b: Float, texId: Int, em: Float, spec: Float, spinDeg: Float) {
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, x, y, z)
        if (spinDeg != 0f) Matrix.rotateM(modelMatrix, 0, spinDeg, 0f, 1f, 0f)
        Matrix.scaleM(modelMatrix, 0, dia, dia, dia)
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, r, g, b, 1f)
        GLES20.glUniform1f(litShader.uEmissive, em)
        GLES20.glUniform1f(litShader.uSpecular, spec)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        if (texId != 0) {
            GLES20.glUniform1f(litShader.uUseTexture, 1f)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glUniform1i(litShader.uTexture, 0)
        } else {
            GLES20.glUniform1f(litShader.uUseTexture, 0f)
        }
        sphere.drawLit(litShader)
    }

    private fun getOrRequestTexture(item: MediaItem): Int {
        val existing = loadedTextures[item.id]
        if (existing != null) {
            textureLastUsed[item.id] = frameCounter
            return existing
        }
        if (inFlightLoads.add(item.id)) {
            decodeExecutor.execute {
                val bmp = MediaRepository.decodeWallBitmap(context, item, 1024)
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
        for (k in 0 until 2) {
            val pair = pendingUploads.poll() ?: break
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
    }

    private fun evictOldestTextures(targetSize: Int) {
        val sorted = textureLastUsed.entries.sortedBy { it.value }
        var toRemove = loadedTextures.size - targetSize
        if (toRemove <= 0) return
        val ids = IntArray(1)
        for (entry in sorted) {
            if (toRemove <= 0) break
            if (frameCounter - entry.value < 30L) continue
            val key = entry.key
            val tex = loadedTextures.remove(key) ?: continue
            textureLastUsed.remove(key)
            ids[0] = tex
            GLES20.glDeleteTextures(1, ids, 0)
            toRemove--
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
        if (supportsAnisotropy) {
            GLES20.glTexParameterf(GLES20.GL_TEXTURE_2D, 0x84FE, maxAnisotropy)
        }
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

    private fun createDiscoBallBitmap(): Bitmap {
        val size = 256
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF1A1B26.toInt())
        val colors = intArrayOf(
            0xFF00E5FF.toInt(), 0xFFFF3DF0.toInt(), 0xFFFFD166.toInt(),
            0xFF7B61FF.toInt(), 0xFF3BF5A4.toInt(), 0xFFFFFFFF.toInt()
        )
        val cell = 16
        val p = Paint()
        for (y in 0 until size step cell) {
            for (x in 0 until size step cell) {
                p.color = colors[((x / cell) * 3 + (y / cell) * 5) % colors.size]
                c.drawRect(x + 1f, y + 1f, x + cell - 1f, y + cell - 1f, p)
            }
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
        val w = 768; val h = 340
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
            textSize = 56f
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

    private fun processPendingAppScreenUpload() {
        val bmp = pendingAppBitmap ?: return
        pendingAppBitmap = null
        try {
            if (appScreenTexId != 0) {
                GLES20.glDeleteTextures(1, intArrayOf(appScreenTexId), 0)
            }
            appScreenTexId = uploadBitmapTexture(bmp, repeat = false)
        } finally {
            bmp.recycle()
        }
    }

    private fun renderAppLoungeRoom() {
        val wR = lerp(0.055f, 0.82f, currentDay)
        val wG = lerp(0.068f, 0.82f, currentDay)
        val wB = lerp(0.115f, 0.80f, currentDay)
        val fR = lerp(0.11f, 0.74f, currentDay)
        val fG = lerp(0.14f, 0.74f, currentDay)
        val fB = lerp(0.21f, 0.72f, currentDay)

        val rgbR = 0.25f + 0.35f * sin(animTime * 1.4f)
        val rgbG = 0.75f + 0.25f * sin(animTime * 1.4f + 2.0f)
        val rgbB = 1.0f

        drawPlane(30.0f, 0f, 0f, -90f, 0f, 12f, 11f, fR, fG, fB, floorTexId, 0f, 0.85f)
        drawPlane(30.0f, 4.6f, 0f, 90f, 0f, 12f, 11f, wR * 0.70f, wG * 0.70f, wB * 0.78f, 0, 0f, 0f)
        drawPlane(36.0f, 2.3f, 0f, 0f, -90f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(30.0f, 2.3f, -5.5f, 0f, 0f, 12f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(30.0f, 2.3f, 5.5f, 0f, 180f, 12f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(24.0f, 2.3f, 0f, 0f, 90f, 11f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)

        // West Swinging Exit Door back to Central Lobby
        drawBox(24.06f, 1.75f, -1.1f, 0.16f, 3.5f, 0.16f, 0.0f, 0.90f, 1.0f, 0.55f, 0.9f)
        drawBox(24.06f, 1.75f, 1.1f, 0.16f, 3.5f, 0.16f, 0.0f, 0.90f, 1.0f, 0.55f, 0.9f)
        drawBox(24.06f, 3.48f, 0f, 0.18f, 0.16f, 2.36f, 0.0f, 0.90f, 1.0f, 0.55f, 0.9f)
        drawPlane(24.02f, 1.72f, 0f, 0f, 90f, 2.04f, 3.40f, 0.05f, 0.22f, 0.30f, 0, 0.65f, 0.6f)
        drawSwingPortalDoor(24.08f, -1.02f, 2.04f, 3.36f, appDoorAngle, axisX = false, 0.0f, 0.90f, 1.0f)

        // Cyber Neon Ceiling & Floor Strips
        drawBox(30.0f, 4.12f, -5.42f, 10.8f, 0.07f, 0.06f, rgbR, rgbG, rgbB, 0.85f, 0f)
        drawBox(30.0f, 4.12f, 5.42f, 10.8f, 0.07f, 0.06f, rgbR, rgbG, rgbB, 0.85f, 0f)
        drawBox(30.0f, 0.015f, 0f, 9.6f, 0.02f, 0.07f, 0.0f, 0.90f, 1.0f, 0.45f, 0.8f)

        // Luxury 2-Seater Cyber Sofa + Table facing the 3D App Screen
        drawAppLoungeSofa()
        drawAppLoungeTable()

        // Sleek Cyber Media Desk & Flanking RGB Speakers
        drawBox(35.25f, 0.36f, 0f, 0.85f, 0.72f, 5.2f, 0.10f, 0.11f, 0.16f, 0.06f, 0.75f)
        drawBox(35.25f, 0.74f, 0f, 0.92f, 0.04f, 5.3f, 0.0f, 0.88f, 1.0f, 0.35f, 0.9f)
        drawProRgbTowerSpeaker(35.20f, -3.55f, 0.0f, 0.90f, 1.0f, 0.35f, rotY = -90f)
        drawProRgbTowerSpeaker(35.20f, 3.55f, 0.75f, 0.35f, 1.0f, 0.35f, rotY = -90f)

        // Giant 3D Interactive App Display Screen (auto-switches 16:9 Wide vs 9:16 Portrait!)
        val scrW = if (appScreenPortrait) 2.25f else 5.6f
        val scrH = if (appScreenPortrait) 3.75f else 3.15f
        val scrY = 2.52f
        val scrX = 35.78f
        drawBox(scrX + 0.07f, scrY, 0f, 0.14f, scrH + 0.24f, scrW + 0.24f, 0.05f, 0.06f, 0.09f, 0.08f, 0.9f)
        val texToUse = if (appScreenTexId != 0) appScreenTexId else signAppsTexId
        drawPlane(scrX - 0.01f, scrY, 0f, 0f, -90f, scrW, scrH, 1f, 1f, 1f, texToUse, 0f, 0f, unlit = true)

        // Night cyber screen ambient spill glow
        val nightFactor = 1f - currentDay
        if (nightFactor > 0.05f) {
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE)
            GLES20.glDepthMask(false)
            drawGlowPlane(35.92f, scrY, 0f, 0f, -90f, scrW + 3.2f, scrH + 2.0f, 0.15f, 0.75f, 1.0f, nightFactor * 0.45f)
            GLES20.glDepthMask(true)
            GLES20.glDisable(GLES20.GL_BLEND)
        }
    }

    private fun renderPeerAvatar(dt: Float, eyeY: Float) {
        val peer = peerTargetState
        if (!peer.connected) return

        if (!peerPoseInitialized) {
            peerRenderX = peer.x
            peerRenderZ = peer.z
            peerRenderYaw = peer.yaw
            peerRenderPitch = peer.pitch
            peerPoseInitialized = true
        } else {
            val k = 1f - exp(-dt * 12f)
            peerRenderX += (peer.x - peerRenderX) * k
            peerRenderZ += (peer.z - peerRenderZ) * k
            // Shortest-angle yaw interpolation
            var dYaw = (peer.yaw - peerRenderYaw) % (2f * PI.toFloat())
            if (dYaw > PI.toFloat()) dYaw -= 2f * PI.toFloat()
            if (dYaw < -PI.toFloat()) dYaw += 2f * PI.toFloat()
            peerRenderYaw += dYaw * k
            peerRenderPitch += (peer.pitch - peerRenderPitch) * k
        }

        if (peer.isMoving && !peer.isSeated) {
            peerWalkPhase += dt * 9.5f
        } else {
            peerWalkPhase *= (1f - min(1f, dt * 8f))
        }

        val dist = hypot(peerRenderX - camX, peerRenderZ - camZ)
        if (dist > 28f) return

        val isPeerHost = (coopRole == CoopRole.GUEST)
        val wantLabel = "${peer.name}_${if (isPeerHost) "H" else "G"}"
        if (peerNameTexId == 0 || peerNameTexLabel != wantLabel) {
            if (peerNameTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(peerNameTexId), 0)
            val bmp = avatarRenderer.createNameplateBitmap(peer.name, isPeerHost)
            peerNameTexId = uploadBitmapTexture(bmp, repeat = false)
            bmp.recycle()
            peerNameTexLabel = wantLabel
        }

        val activeChat = if (peerChatMsg.isNotEmpty() && System.currentTimeMillis() < peerChatExpiresMs) peerChatMsg else ""
        var chatTex = 0
        if (activeChat.isNotEmpty()) {
            val cKey = "${activeChat}_${if (isPeerHost) "H" else "G"}"
            if (peerChatTexId == 0 || peerChatRenderedKey != cKey) {
                if (peerChatTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(peerChatTexId), 0)
                val cbmp = avatarRenderer.createChatBubbleBitmap(activeChat, isPeerHost)
                peerChatTexId = uploadBitmapTexture(cbmp, repeat = false)
                cbmp.recycle()
                peerChatRenderedKey = cKey
            }
            chatTex = peerChatTexId
        }

        avatarRenderer.drawHumanoidAvatar(
            shader = litShader,
            vpMatrix = vpMatrix,
            unitPlane = unitPlane,
            unitBox = unitBox,
            cylY = cylY,
            sphere = sphere,
            x = peerRenderX,
            z = peerRenderZ,
            yawRad = peerRenderYaw,
            pitchRad = peerRenderPitch,
            walkPhase = peerWalkPhase,
            isSeated = peer.isSeated,
            isMoving = peer.isMoving,
            isHostPeer = isPeerHost,
            camX = camX,
            camZ = camZ,
            nameplateTexId = peerNameTexId,
            chatBubbleTexId = chatTex,
            profile = peerAvatarProfile,
            emote = peerEmote,
            emoteTimeSec = ((System.currentTimeMillis() - peerEmoteStartMs).coerceAtLeast(0L)) / 1000f
        )
    }

    private fun processPendingBoardUpload() {
        val bmp = pendingBoardBitmap ?: return
        pendingBoardBitmap = null
        try {
            if (drawBoardTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(drawBoardTexId), 0)
            drawBoardTexId = uploadBitmapTexture(bmp, repeat = false)
        } finally {
            bmp.recycle()
        }
    }

    private fun projectPointToPx(wx: Float, wy: Float, wz: Float): Pair<Float, Float>? {
        tmpWorldPt[0] = wx; tmpWorldPt[1] = wy; tmpWorldPt[2] = wz; tmpWorldPt[3] = 1f
        Matrix.multiplyMV(tmpClipPt, 0, vpMatrix, 0, tmpWorldPt, 0)
        val w = tmpClipPt[3]
        if (w <= 0.15f) return null
        val ndcX = tmpClipPt[0] / w
        val ndcY = tmpClipPt[1] / w
        val px = (ndcX * 0.5f + 0.5f) * viewportW
        val py = (0.5f - ndcY * 0.5f) * viewportH
        return px to py
    }

    private fun projectAppScreenTo2D() {
        val fwdX = -sin(camYaw) * cos(camPitch)
        if (fwdX < 0.18f || viewportW <= 1 || viewportH <= 1) {
            if (lastAppProjVisible) {
                lastAppProjVisible = false
                onAppScreenProjected?.invoke(false, 0f, 0f, 0f, 0f, 0f)
            }
            return
        }
        val scrW = if (appScreenPortrait) 2.25f else 5.6f
        val scrH = if (appScreenPortrait) 3.75f else 3.15f
        val scrY = 2.52f
        val scrX = 35.76f

        val cPx = projectPointToPx(scrX, scrY, 0f)
        val lPx = projectPointToPx(scrX, scrY, -scrW * 0.5f)
        val rPx = projectPointToPx(scrX, scrY, scrW * 0.5f)
        val tPx = projectPointToPx(scrX, scrY + scrH * 0.5f, 0f)
        val bPx = projectPointToPx(scrX, scrY - scrH * 0.5f, 0f)

        if (cPx == null || lPx == null || rPx == null || tPx == null || bPx == null) {
            if (lastAppProjVisible) {
                lastAppProjVisible = false
                onAppScreenProjected?.invoke(false, 0f, 0f, 0f, 0f, 0f)
            }
            return
        }

        val wPx = abs(rPx.first - lPx.first)
        val hPx = abs(bPx.second - tPx.second)
        val inView = wPx > 50f && hPx > 50f &&
            cPx.first > -viewportW * 0.5f && cPx.first < viewportW * 1.5f &&
            cPx.second > -viewportH * 0.5f && cPx.second < viewportH * 1.5f

        if (!inView) {
            if (lastAppProjVisible) {
                lastAppProjVisible = false
                onAppScreenProjected?.invoke(false, 0f, 0f, 0f, 0f, 0f)
            }
            return
        }

        val viewAngleDeg = Math.toDegrees(kotlin.math.atan2((0f - camZ).toDouble(), (scrX - camX).toDouble())).toFloat()
        lastAppProjVisible = true
        onAppScreenProjected?.invoke(true, cPx.first, cPx.second, wPx, hPx, -viewAngleDeg * 0.65f)
    }

    private fun drawAppLoungeSofa() {
        val sx = 29.85f; val sz = 0f
        val leatherR = 0.11f; val leatherG = 0.13f; val leatherB = 0.19f
        val cushionR = 0.16f; val cushionG = 0.20f; val cushionB = 0.29f

        // Plush rug under App Lounge sofa & coffee table
        drawBox(30.8f, 0.015f, 0f, 3.8f, 0.03f, 4.4f, 0.08f, 0.12f, 0.20f, 0.05f, 0.05f)
        // Base frame & chrome feet
        drawBox(sx, 0.26f, sz, 1.05f, 0.26f, 3.35f, leatherR, leatherG, leatherB, 0.05f, 0.4f)
        for (fx in listOf(sx - 0.42f, sx + 0.42f)) {
            for (fz in listOf(-1.55f, 1.55f)) {
                drawCylY(fx, 0.07f, fz, 0.09f, 0.14f, 0.0f, 0.85f, 1.0f, 0.25f, 0.9f)
            }
        }
        // 3 cushions facing +X toward the 3D App Screen
        for (cz in listOf(-1.02f, 0f, 1.02f)) {
            drawBox(sx + 0.04f, 0.48f, cz, 0.92f, 0.20f, 0.98f, cushionR, cushionG, cushionB, 0.05f, 0.25f)
            drawBox(sx - 0.34f, 0.88f, cz, 0.24f, 0.62f, 0.96f, cushionR * 1.06f, cushionG * 1.06f, cushionB * 1.06f, 0.05f, 0.25f)
        }
        drawBox(sx - 0.48f, 0.72f, sz, 0.18f, 0.84f, 3.40f, leatherR, leatherG, leatherB, 0.05f, 0.4f)
        drawBox(sx, 0.56f, -1.68f, 1.08f, 0.54f, 0.28f, leatherR, leatherG, leatherB, 0.05f, 0.4f)
        drawBox(sx, 0.56f, 1.68f, 1.08f, 0.54f, 0.28f, leatherR, leatherG, leatherB, 0.05f, 0.4f)
    }

    private fun drawAppLoungeTable() {
        val tx = 31.75f; val tz = 0f
        drawBox(tx, 0.44f, tz, 0.92f, 0.06f, 1.95f, 0.12f, 0.14f, 0.20f, 0.08f, 0.9f)
        drawBox(tx, 0.18f, tz, 0.74f, 0.04f, 1.75f, 0.09f, 0.11f, 0.16f, 0.05f, 0.6f)
        for (lx in listOf(tx - 0.38f, tx + 0.38f)) {
            for (lz in listOf(-0.88f, 0.88f)) {
                drawCylY(lx, 0.22f, lz, 0.06f, 0.44f, 0.0f, 0.88f, 1.0f, 0.22f, 0.95f)
            }
        }
    }

    private fun findNearestClassChair(): Int {
        var bestIdx = -1
        var bestDist = 1.48f
        for (i in classChairPos.indices) {
            val d = hypot(camX - classChairPos[i][0], camZ - classChairPos[i][1])
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun drawSwingPortalDoor(
        hingeX: Float, hingeZ: Float, width: Float, height: Float,
        angleDeg: Float, axisX: Boolean, ar: Float, ag: Float, ab: Float
    ) {
        // Door Leaf
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, hingeX, height * 0.5f, hingeZ)
        Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
        if (axisX) {
            Matrix.translateM(modelMatrix, 0, width * 0.5f, 0f, 0f)
            Matrix.scaleM(modelMatrix, 0, width, height, 0.12f)
        } else {
            Matrix.translateM(modelMatrix, 0, 0f, 0f, width * 0.5f)
            Matrix.scaleM(modelMatrix, 0, 0.12f, height, width)
        }
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, 0.13f, 0.14f, 0.19f, 1f)
        GLES20.glUniform1f(litShader.uEmissive, 0.08f)
        GLES20.glUniform1f(litShader.uSpecular, 0.7f)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)

        // Glowing Handle Strip
        Matrix.setIdentityM(modelMatrix, 0)
        Matrix.translateM(modelMatrix, 0, hingeX, 1.50f, hingeZ)
        Matrix.rotateM(modelMatrix, 0, angleDeg, 0f, 1f, 0f)
        if (axisX) {
            Matrix.translateM(modelMatrix, 0, width * 0.85f, 0f, 0f)
            Matrix.scaleM(modelMatrix, 0, 0.07f, 0.62f, 0.20f)
        } else {
            Matrix.translateM(modelMatrix, 0, 0f, 0f, width * 0.85f)
            Matrix.scaleM(modelMatrix, 0, 0.20f, 0.62f, 0.07f)
        }
        Matrix.multiplyMM(mvpMatrix, 0, vpMatrix, 0, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uModel, 1, false, modelMatrix, 0)
        GLES20.glUniformMatrix4fv(litShader.uMvp, 1, false, mvpMatrix, 0)
        GLES20.glUniform4f(litShader.uBaseColor, ar, ag, ab, 1f)
        GLES20.glUniform1f(litShader.uEmissive, 0.75f)
        GLES20.glUniform1f(litShader.uSpecular, 0.9f)
        GLES20.glUniform1f(litShader.uUnlit, 0f)
        GLES20.glUniform1f(litShader.uUseTexture, 0f)
        unitBox.drawLit(litShader)
    }

    private fun loadDrawableTexture(resId: Int, maxDim: Int): Int {
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(context.resources, resId, opts)
            var sample = 1
            while (max(opts.outWidth / sample, opts.outHeight / sample) > maxDim) sample *= 2
            val decOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeResource(context.resources, resId, decOpts) ?: return 0
            val texId = uploadBitmapTexture(bmp, repeat = false)
            bmp.recycle()
            texId
        } catch (_: Throwable) {
            0
        }
    }

    private fun renderDrawingRoom() {
        val wR = lerp(0.13f, 0.93f, currentDay)
        val wG = lerp(0.13f, 0.91f, currentDay)
        val wB = lerp(0.16f, 0.86f, currentDay)
        val fR = lerp(0.24f, 0.84f, currentDay)
        val fG = lerp(0.21f, 0.79f, currentDay)
        val fB = lerp(0.18f, 0.71f, currentDay)

        val cx = 30.0f; val cz = 17.0f
        // Warm Classroom & Art Studio Shell: X in [24, 36] (12m), Z in [12, 22] (10m)
        drawPlane(cx, 0f, cz, -90f, 0f, 12f, 10f, fR, fG, fB, floorTexId, 0f, 0.65f)
        drawPlane(cx, 4.6f, cz, 90f, 0f, 12f, 10f, wR * 0.84f, wG * 0.84f, wB * 0.86f, 0, 0f, 0f)
        drawPlane(36.0f, 2.3f, cz, 0f, -90f, 10f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)
        drawPlane(cx, 2.3f, 12.0f, 0f, 0f, 12f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(cx, 2.3f, 22.0f, 0f, 180f, 12f, 4.6f, wR * 0.94f, wG * 0.94f, wB * 0.96f, 0, 0f, 0.08f)
        drawPlane(24.0f, 2.3f, cz, 0f, 90f, 10f, 4.6f, wR, wG, wB, 0, 0f, 0.08f)

        // Wainscoting wood trim rails along classroom walls
        drawBox(cx, 0.92f, 12.04f, 11.8f, 0.07f, 0.06f, 0.42f, 0.28f, 0.16f, 0.05f, 0.4f)
        drawBox(cx, 0.92f, 21.96f, 11.8f, 0.07f, 0.06f, 0.42f, 0.28f, 0.16f, 0.05f, 0.4f)

        // Ceiling skylight + 4 warm hanging pendant studio lamps
        drawPlane(cx, 4.56f, cz, 90f, 0f, 5.4f, 4.2f, 1.0f, 0.97f, 0.90f, 0, 0.88f, 0f)
        for (lx in listOf(28.2f, 32.0f)) {
            for (lz in listOf(14.8f, 19.2f)) {
                drawCylY(lx, 4.22f, lz, 0.04f, 0.72f, 0.18f, 0.18f, 0.22f, 0.05f, 0.8f)
                drawCylY(lx, 3.84f, lz, 0.36f, 0.14f, 0.78f, 0.60f, 0.32f, 0.14f, 0.9f)
                drawSphere(lx, 3.74f, lz, 0.18f, 1.0f, 0.94f, 0.78f, 0, 1.25f, 0.5f, 0f)
            }
        }

        // West Swinging Exit Door back to Central Lobby
        drawBox(24.06f, 1.75f, cz - 1.1f, 0.16f, 3.5f, 0.16f, 1.0f, 0.62f, 0.42f, 0.55f, 0.9f)
        drawBox(24.06f, 1.75f, cz + 1.1f, 0.16f, 3.5f, 0.16f, 1.0f, 0.62f, 0.42f, 0.55f, 0.9f)
        drawBox(24.06f, 3.48f, cz, 0.18f, 0.16f, 2.36f, 1.0f, 0.62f, 0.42f, 0.55f, 0.9f)
        drawPlane(24.02f, 1.72f, cz, 0f, 90f, 2.04f, 3.40f, 0.26f, 0.15f, 0.09f, 0, 0.65f, 0.6f)
        drawSwingPortalDoor(24.08f, cz - 1.02f, 2.04f, 3.36f, drawDoorAngle, axisX = false, 1.0f, 0.62f, 0.42f)

        // 1. LUXURY GOLD-FRAMED "SaMu Gallery" PICTURE ON SOUTH SIDE WALL!
        val picX = 30.3f; val picY = 2.35f; val picZ = 21.92f
        val picSize = 2.25f
        drawBox(picX, picY, picZ - 0.04f, picSize + 0.28f, picSize + 0.28f, 0.08f, 0.82f, 0.65f, 0.34f, 0.16f, 0.92f)
        drawBox(picX, picY, picZ - 0.06f, picSize + 0.10f, picSize + 0.10f, 0.06f, 0.96f, 0.94f, 0.89f, 0.05f, 0.1f)
        drawBox(picX, picY + picSize * 0.5f + 0.42f, picZ - 0.26f, 0.65f, 0.07f, 0.10f, 0.15f, 0.15f, 0.18f, 0.08f, 0.7f)
        drawBox(picX, picY + picSize * 0.5f + 0.37f, picZ - 0.29f, 0.24f, 0.04f, 0.06f, 1.0f, 0.90f, 0.68f, 1.0f, 0f)
        if (samuArtTexId != 0) {
            drawPlane(picX, picY, picZ - 0.10f, 0f, 180f, picSize, picSize, 1f, 1f, 1f, samuArtTexId, 0f, 0f, unlit = true)
        }

        // 2. TALL ART SUPPLY BOOKSHELF ON NORTH WALL (paint jars, canvases & books!)
        drawClassroomBookshelf(30.4f, 12.38f)

        // 3. TEACHER'S PODIUM & CORNER POTTED PLANTS
        drawTeacherPodium(34.05f, 13.45f)
        drawPottedPlant(35.05f, 21.15f)
        drawPottedPlant(25.15f, 12.85f)

        // 4. 6 SITTABLE CLASSROOM CHAIRS & STUDENT DESKS (2 Rows x 3 Columns facing Whiteboard!)
        for (i in classChairPos.indices) {
            val chX = classChairPos[i][0]
            val chZ = classChairPos[i][1]
            drawClassroomStation(chX, chZ, i)
        }

        // 5. MARKER TRAY SHELF & GIANT COLLABORATIVE 3D WHITEBOARD
        drawBox(35.62f, 0.68f, cz, 0.34f, 0.10f, 6.6f, 0.22f, 0.23f, 0.28f, 0.06f, 0.8f)
        drawBox(35.56f, 0.77f, cz - 1.2f, 0.10f, 0.06f, 0.36f, 0.92f, 0.22f, 0.28f, 0.35f, 0.6f)
        drawBox(35.56f, 0.77f, cz - 0.4f, 0.10f, 0.06f, 0.36f, 0.16f, 0.45f, 0.95f, 0.35f, 0.6f)
        drawBox(35.56f, 0.77f, cz + 0.4f, 0.10f, 0.06f, 0.36f, 0.16f, 0.78f, 0.45f, 0.35f, 0.6f)
        drawBox(35.56f, 0.77f, cz + 1.2f, 0.14f, 0.08f, 0.42f, 0.95f, 0.65f, 0.25f, 0.20f, 0.4f)

        val bw = 6.4f; val bh = 3.6f; val by = 2.58f; val bx = 35.80f
        drawBox(bx + 0.06f, by, cz, 0.12f, bh + 0.24f, bw + 0.24f, 0.85f, 0.67f, 0.36f, 0.14f, 0.9f)
        if (drawBoardTexId != 0) {
            drawPlane(bx - 0.01f, by, cz, 0f, -90f, bw, bh, 1f, 1f, 1f, drawBoardTexId, 0f, 0f, unlit = true)
        } else {
            drawPlane(bx - 0.01f, by, cz, 0f, -90f, bw, bh, 0.98f, 0.97f, 0.94f, 0, 0f, 0f, unlit = true)
        }
    }

    private fun drawClassroomStation(chairX: Float, chairZ: Float, idx: Int) {
        val deskX = chairX + 0.68f
        val woodR = 0.56f; val woodG = 0.39f; val woodB = 0.24f
        val metalR = 0.22f; val metalG = 0.24f; val metalB = 0.29f
        val seatR = 0.16f; val seatG = 0.22f; val seatB = 0.32f

        // --- STUDENT DESK ---
        drawBox(deskX, 0.76f, chairZ, 0.64f, 0.055f, 1.12f, woodR, woodG, woodB, 0.05f, 0.5f)
        drawBox(deskX, 0.64f, chairZ, 0.54f, 0.04f, 1.00f, metalR, metalG, metalB, 0.04f, 0.6f)
        for (lx in listOf(deskX - 0.26f, deskX + 0.26f)) {
            for (lz in listOf(chairZ - 0.48f, chairZ + 0.48f)) {
                drawCylY(lx, 0.38f, lz, 0.045f, 0.76f, metalR, metalG, metalB, 0.04f, 0.85f)
            }
        }
        // Colorful Sketchbook & Pencil on Desk
        val nbR = if (idx % 3 == 0) 0.90f else if (idx % 3 == 1) 0.24f else 0.30f
        val nbG = if (idx % 3 == 0) 0.36f else if (idx % 3 == 1) 0.72f else 0.80f
        val nbB = if (idx % 3 == 0) 0.34f else if (idx % 3 == 1) 0.95f else 0.52f
        drawBox(deskX - 0.02f, 0.80f, chairZ - 0.14f, 0.28f, 0.025f, 0.36f, nbR, nbG, nbB, 0.08f, 0.3f)
        drawBox(deskX + 0.05f, 0.80f, chairZ + 0.26f, 0.03f, 0.02f, 0.24f, 0.96f, 0.78f, 0.22f, 0.12f, 0.5f)

        // --- CLASSROOM CHAIR (facing +X toward Whiteboard) ---
        drawBox(chairX, 0.46f, chairZ, 0.48f, 0.065f, 0.50f, seatR, seatG, seatB, 0.06f, 0.35f)
        // 4 angled steel legs
        for (lx in listOf(chairX - 0.20f, chairX + 0.20f)) {
            for (lz in listOf(chairZ - 0.21f, chairZ + 0.21f)) {
                drawCylY(lx, 0.23f, lz, 0.036f, 0.46f, metalR, metalG, metalB, 0.04f, 0.85f)
            }
        }
        // Backrest uprights + ergonomic padded backrest
        drawCylY(chairX - 0.22f, 0.68f, chairZ - 0.19f, 0.032f, 0.46f, metalR, metalG, metalB, 0.04f, 0.85f)
        drawCylY(chairX - 0.22f, 0.68f, chairZ + 0.19f, 0.032f, 0.46f, metalR, metalG, metalB, 0.04f, 0.85f)
        drawBox(chairX - 0.22f, 0.82f, chairZ, 0.065f, 0.28f, 0.48f, seatR * 1.1f, seatG * 1.1f, seatB * 1.1f, 0.06f, 0.35f)
    }

    private fun drawClassroomBookshelf(bx: Float, bz: Float) {
        val wR = 0.34f; val wG = 0.22f; val wB = 0.13f
        drawBox(bx, 1.35f, bz, 2.40f, 2.70f, 0.46f, wR * 0.85f, wG * 0.85f, wB * 0.85f, 0.04f, 0.35f)
        for (sy in listOf(0.55f, 1.15f, 1.75f, 2.35f)) {
            drawBox(bx, sy, bz + 0.04f, 2.30f, 0.05f, 0.42f, wR, wG, wB, 0.05f, 0.45f)
        }
        // Colorful art books & paint jars sitting on shelves
        val colors = arrayOf(
            floatArrayOf(0.92f, 0.28f, 0.30f),
            floatArrayOf(0.20f, 0.66f, 0.94f),
            floatArrayOf(0.96f, 0.74f, 0.22f),
            floatArrayOf(0.28f, 0.82f, 0.56f),
            floatArrayOf(0.76f, 0.38f, 0.95f)
        )
        for (row in 0 until 3) {
            val baseY = 0.76f + row * 0.60f
            for (k in 0 until 5) {
                val c = colors[(row * 2 + k) % colors.size]
                val ix = bx - 0.86f + k * 0.42f
                if ((row + k) % 2 == 0) {
                    drawBox(ix, baseY, bz + 0.12f, 0.18f, 0.34f, 0.22f, c[0], c[1], c[2], 0.10f, 0.4f)
                } else {
                    drawCylY(ix, baseY - 0.03f, bz + 0.12f, 0.15f, 0.26f, c[0], c[1], c[2], 0.12f, 0.7f)
                }
            }
        }
    }

    private fun drawTeacherPodium(px: Float, pz: Float) {
        val wR = 0.38f; val wG = 0.25f; val wB = 0.15f
        drawBox(px, 0.56f, pz, 0.64f, 1.12f, 0.88f, wR, wG, wB, 0.05f, 0.45f)
        drawBox(px, 1.14f, pz, 0.72f, 0.06f, 0.96f, 0.82f, 0.65f, 0.34f, 0.16f, 0.85f)
        // Open white notebook & coffee mug on teacher podium
        drawBox(px, 1.19f, pz - 0.12f, 0.34f, 0.03f, 0.42f, 0.95f, 0.94f, 0.90f, 0.08f, 0.2f)
        drawCylY(px, 1.24f, pz + 0.28f, 0.11f, 0.14f, 0.20f, 0.75f, 0.95f, 0.14f, 0.8f)
    }

    private fun drawPottedPlant(px: Float, pz: Float) {
        drawCylY(px, 0.26f, pz, 0.44f, 0.52f, 0.66f, 0.34f, 0.20f, 0.05f, 0.35f)
        drawCylY(px, 0.54f, pz, 0.48f, 0.07f, 0.72f, 0.38f, 0.23f, 0.05f, 0.4f)
        drawCylY(px, 0.82f, pz, 0.08f, 0.55f, 0.30f, 0.20f, 0.12f, 0.04f, 0.2f)
        drawSphere(px, 1.16f, pz, 0.64f, 0.16f, 0.52f, 0.24f, 0, 0.08f, 0.25f, 0f)
        drawSphere(px - 0.18f, 1.38f, pz + 0.14f, 0.44f, 0.20f, 0.62f, 0.28f, 0, 0.08f, 0.25f, 0f)
        drawSphere(px + 0.16f, 1.34f, pz - 0.14f, 0.42f, 0.14f, 0.48f, 0.22f, 0, 0.08f, 0.25f, 0f)
    }

    private fun setupAmbilightFbo() {
        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES20.glGenFramebuffers(1, fbos, 0)
        GLES20.glGenTextures(1, texs, 0)
        ambiFboId = fbos[0]
        ambiTexId = texs[0]

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ambiTexId)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, 8, 8, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ambiFboId)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, ambiTexId, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun sampleCinemaAmbilight() {
        if (ambiFboId == 0 || videoTexId == 0) return
        try {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, ambiFboId)
            GLES20.glViewport(0, 0, 8, 8)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)

            videoShader.use()
            GLES20.glUniformMatrix4fv(videoShader.uMvp, 1, false, ambiIdentityMvp, 0)
            GLES20.glUniformMatrix4fv(videoShader.uTexMatrix, 1, false, videoTexMatrix, 0)
            GLES20.glUniform1f(videoShader.uGlare, 0f)
            videoShader.bindExternalTexture(videoTexId)
            unitPlane.drawVideo(videoShader)

            ambiPixelBuf.position(0)
            GLES20.glReadPixels(0, 0, 8, 8, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, ambiPixelBuf)

            var sumR = 0L; var sumG = 0L; var sumB = 0L
            for (i in 0 until 64) {
                val base = i * 4
                sumR += (ambiPixelBuf.get(base).toInt() and 0xFF)
                sumG += (ambiPixelBuf.get(base + 1).toInt() and 0xFF)
                sumB += (ambiPixelBuf.get(base + 2).toInt() and 0xFF)
            }
            val avgR = (sumR / 64f) / 255f
            val avgG = (sumG / 64f) / 255f
            val avgB = (sumB / 64f) / 255f
            // Boost chroma slightly so real green/red/blue movie scenes paint the room vividly!
            val luma = 0.299f * avgR + 0.587f * avgG + 0.114f * avgB
            targetAmbiR = (luma + (avgR - luma) * 1.55f).coerceIn(0.08f, 1.0f)
            targetAmbiG = (luma + (avgG - luma) * 1.55f).coerceIn(0.08f, 1.0f)
            targetAmbiB = (luma + (avgB - luma) * 1.55f).coerceIn(0.08f, 1.0f)
        } catch (_: Throwable) {
        } finally {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, max(1, viewportW), max(1, viewportH))
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
        }
    }

    private fun renderLocalAvatarIfVisible(nowMs: Long, rCamX: Float, rCamZ: Float) {
        val showForWardrobe = isWardrobeMode || (dropAnimActive && dropAnimProgress < 0.72f)
        val showForTpOrEmote = (emoteCamBlend > 0.08f || thirdPersonBlend > 0.08f)
        if (!showForWardrobe && !showForTpOrEmote) return

        val emTime = ((nowMs - localEmoteStartMs).coerceAtLeast(0L)) / 1000f
        if (showForWardrobe) {
            val ac = AvatarCustomization.rgbFloats(localAvatarProfile.accentColor)
            drawCylY(-16.0f, 0.04f, 17.50f, 1.48f, 0.08f, 0.11f, 0.12f, 0.17f, 0.08f, 0.85f)
            drawCylY(-16.0f, 0.085f, 17.50f, 1.54f, 0.02f, ac[0], ac[1], ac[2], 0.90f, 0.9f)
            avatarRenderer.drawHumanoidAvatar(
                shader = litShader,
                vpMatrix = vpMatrix,
                unitPlane = unitPlane,
                unitBox = unitBox,
                cylY = cylY,
                sphere = sphere,
                x = -16.0f,
                z = 17.50f,
                yawRad = wardrobeAvatarYaw,
                pitchRad = 0f,
                walkPhase = 0f,
                isSeated = false,
                isMoving = false,
                isHostPeer = true,
                camX = rCamX,
                camZ = rCamZ,
                nameplateTexId = 0,
                chatBubbleTexId = 0,
                profile = localAvatarProfile,
                emote = localEmote,
                emoteTimeSec = emTime,
                baseY = 0.08f
            )
        } else {
            val bodyYaw = if (emoteCamBlend > 0.25f) localEmoteBodyYaw else camYaw
            val moving = (localWalkSpeed > 0.22f && !isSeated)
            avatarRenderer.drawHumanoidAvatar(
                shader = litShader,
                vpMatrix = vpMatrix,
                unitPlane = unitPlane,
                unitBox = unitBox,
                cylY = cylY,
                sphere = sphere,
                x = camX,
                z = camZ,
                yawRad = bodyYaw,
                pitchRad = if (emoteCamBlend > 0.25f) 0f else camPitch * 0.65f,
                walkPhase = localWalkPhase,
                isSeated = isSeated,
                isMoving = moving,
                isHostPeer = (coopRole != CoopRole.GUEST),
                camX = rCamX,
                camZ = rCamZ,
                nameplateTexId = 0,
                chatBubbleTexId = 0,
                profile = localAvatarProfile,
                emote = localEmote,
                emoteTimeSec = emTime,
                baseY = 0f
            )
        }
    }

    private fun clampCamInsideRoom(rx: Float, rz: Float): Pair<Float, Float> {
        val m = 0.35f
        return when {
            inEntranceStudio -> rx.coerceIn(-21.6f + m, -10.4f - m) to rz.coerceIn(12.3f + m, 21.7f - m)
            currentRoom == RoomType.GAME -> rx.coerceIn(24.3f + m, 35.7f - m) to rz.coerceIn(-21.7f + m, -12.3f - m)
            currentRoom == RoomType.DRAWING -> rx.coerceIn(24.3f + m, 35.7f - m) to rz.coerceIn(12.3f + m, 21.7f - m)
            currentRoom == RoomType.APPS -> rx.coerceIn(24.3f + m, 35.7f - m) to rz.coerceIn(-5.2f + m, 5.2f - m)
            currentRoom == RoomType.VIDEOS -> rx.coerceIn(-5.2f + m, 5.2f - m) to rz.coerceIn(-16.1f + m, -6.2f)
            currentRoom == RoomType.AUDIO -> rx.coerceIn(6.2f, 17.6f - m) to rz.coerceIn(-5.2f + m, 5.2f - m)
            currentRoom == RoomType.PHOTOS -> rx to rz.coerceIn(-3.3f + m, 3.3f - m)
            currentRoom == RoomType.DOCUMENTS -> rx.coerceIn(-3.3f + m, 3.3f - m) to rz
            else -> rx.coerceIn(-5.7f + m, 5.7f - m) to rz.coerceIn(-5.7f + m, 5.7f - m)
        }
    }

    private fun renderEntranceStudioRoom() {
        val wR = lerp(0.10f, 0.88f, currentDay)
        val wG = lerp(0.11f, 0.86f, currentDay)
        val wB = lerp(0.16f, 0.82f, currentDay)
        val fR = lerp(0.13f, 0.78f, currentDay)
        val fG = lerp(0.14f, 0.76f, currentDay)
        val fB = lerp(0.19f, 0.72f, currentDay)

        val cx = -16.0f; val cz = 17.0f
        drawPlane(cx, 0f, cz, -90f, 0f, 12f, 10f, fR, fG, fB, floorTexId, 0f, 0.80f)
        drawPlane(cx, 4.6f, cz, 90f, 0f, 12f, 10f, wR * 0.80f, wG * 0.80f, wB * 0.84f, 0, 0f, 0f)
        drawPlane(-10.0f, 2.3f, cz, 0f, -90f, 10f, 4.6f, wR, wG, wB, 0, 0f, 0.10f)
        drawPlane(-22.0f, 2.3f, cz, 0f, 90f, 10f, 4.6f, wR, wG, wB, 0, 0f, 0.10f)
        drawPlane(cx, 2.3f, 22.0f, 0f, 180f, 12f, 4.6f, wR * 0.92f, wG * 0.92f, wB * 0.96f, 0, 0f, 0.10f)
        drawPlane(-19.6f, 2.3f, 12.0f, 0f, 0f, 4.8f, 4.6f, wR, wG, wB, 0, 0f, 0.10f)
        drawPlane(-12.4f, 2.3f, 12.0f, 0f, 0f, 4.8f, 4.6f, wR, wG, wB, 0, 0f, 0.10f)
        drawPlane(cx, 4.10f, 12.0f, 0f, 0f, 2.4f, 1.0f, wR, wG, wB, 0, 0f, 0.10f)

        drawBox(cx, 0.015f, 14.8f, 2.3f, 0.03f, 5.2f, 0.24f, 0.10f, 0.14f, 0.08f, 0.15f)
        drawBox(cx - 1.18f, 0.025f, 14.8f, 0.08f, 0.04f, 5.2f, 0.92f, 0.74f, 0.36f, 0.85f, 0.9f)
        drawBox(cx + 1.18f, 0.025f, 14.8f, 0.08f, 0.04f, 5.2f, 0.92f, 0.74f, 0.36f, 0.85f, 0.9f)

        drawPlane(cx, 4.56f, cz, 90f, 0f, 4.4f, 4.0f, 1.0f, 0.96f, 0.88f, 0, 0.90f, 0f)
        drawBox(-21.85f, 2.3f, 14.5f, 0.18f, 4.5f, 0.18f, 0.0f, 0.88f, 1.0f, 0.65f, 0.9f)
        drawBox(-10.15f, 2.3f, 14.5f, 0.18f, 4.5f, 0.18f, 0.92f, 0.74f, 0.36f, 0.65f, 0.9f)

        if (samuArtTexId != 0) {
            drawBox(-10.08f, 2.35f, cz, 0.08f, 2.35f, 2.35f, 0.86f, 0.68f, 0.35f, 0.18f, 0.9f)
            drawPlane(-10.14f, 2.35f, cz, 0f, -90f, 2.15f, 2.15f, 1f, 1f, 1f, samuArtTexId, 0f, 0f, unlit = true)
        }

        // GRAND "ENTER IN SAMU GALLERY" SWINGING DOORWAY
        drawBox(cx - 1.24f, 1.80f, 12.05f, 0.18f, 3.6f, 0.26f, 0.92f, 0.74f, 0.36f, 0.65f, 0.95f)
        drawBox(cx + 1.24f, 1.80f, 12.05f, 0.18f, 3.6f, 0.26f, 0.92f, 0.74f, 0.36f, 0.65f, 0.95f)
        drawBox(cx, 3.62f, 12.05f, 2.66f, 0.18f, 0.28f, 0.92f, 0.74f, 0.36f, 0.65f, 0.95f)
        drawPlane(cx, 1.78f, 11.96f, 0f, 0f, 2.32f, 3.52f, 0.22f, 0.18f, 0.10f, 0, 0.78f, 0.6f)
        drawSwingPortalDoor(cx - 1.15f, 12.04f, 2.30f, 3.50f, entranceDoorAngle, axisX = true, 0.92f, 0.74f, 0.36f)
        drawPlane(cx, 4.14f, 12.14f, 0f, 0f, 2.95f, 0.82f, 1f, 1f, 1f, signEntranceTexId, 0f, 0f, unlit = true)
    }

    private fun drawWallLocker(
        doorId: String,
        title: String,
        x: Float,
        z: Float,
        rotY: Float,
        nx: Float,
        nz: Float
    ) {
        activeLockerPlacements.add(LockerPlacement(doorId, title, x, z, rotY, nx, nz))
        val facingZ = abs(nz) > 0.5f
        val y = 1.48f

        val isLocked = doorId in lockedDoorIds
        val hasPin = doorId in pinProtectedDoorIds
        // RED LED = Locked, AMBER LED = Session Unlocked (PIN Active), GREEN LED = No PIN (Open)
        val ledR = when { isLocked -> 1.0f; hasPin -> 1.0f; else -> 0.14f }
        val ledG = when { isLocked -> 0.14f; hasPin -> 0.78f; else -> 0.96f }
        val ledB = when { isLocked -> 0.22f; hasPin -> 0.18f; else -> 0.52f }

        if (facingZ) {
            // Brushed obsidian keypad housing
            drawBox(x, y, z + nz * 0.06f, 0.30f, 0.44f, 0.09f, 0.11f, 0.12f, 0.16f, 0.08f, 0.85f)
            // Metallic bezel frame
            drawBox(x, y, z + nz * 0.09f, 0.24f, 0.38f, 0.04f, 0.22f, 0.24f, 0.30f, 0.08f, 0.9f)
            // Bright Status LED Strip at top of locker
            drawBox(x, y + 0.12f, z + nz * 0.115f, 0.18f, 0.055f, 0.025f, ledR, ledG, ledB, 1.35f, 0.6f)
            // Mini backlit 3x3 keypad buttons
            for (r in 0 until 3) {
                for (c in -1..1) {
                    drawBox(
                        x + c * 0.055f, y + 0.02f - r * 0.06f, z + nz * 0.112f,
                        0.036f, 0.036f, 0.02f, 0.76f, 0.82f, 0.92f, 0.32f, 0.6f
                    )
                }
            }
        } else {
            drawBox(x + nx * 0.06f, y, z, 0.09f, 0.44f, 0.30f, 0.11f, 0.12f, 0.16f, 0.08f, 0.85f)
            drawBox(x + nx * 0.09f, y, z, 0.04f, 0.38f, 0.24f, 0.22f, 0.24f, 0.30f, 0.08f, 0.9f)
            drawBox(x + nx * 0.115f, y + 0.12f, z, 0.025f, 0.055f, 0.18f, ledR, ledG, ledB, 1.35f, 0.6f)
            for (r in 0 until 3) {
                for (c in -1..1) {
                    drawBox(
                        x + nx * 0.112f, y + 0.02f - r * 0.06f, z + c * 0.055f,
                        0.02f, 0.036f, 0.036f, 0.76f, 0.82f, 0.92f, 0.32f, 0.6f
                    )
                }
            }
        }
    }

    private fun raycastWallLocker(eyeY: Float): LockerPlacement? {
        val dirX = -sin(camYaw) * cos(camPitch)
        val dirY = sin(camPitch)
        val dirZ = -cos(camYaw) * cos(camPitch)
        var best: LockerPlacement? = null
        var bestDist = 3.8f
        for (lp in activeLockerPlacements) {
            val vx = lp.x - camX
            val vy = 1.48f - eyeY
            val vz = lp.z - camZ
            val dist = kotlin.math.sqrt(vx * vx + vy * vy + vz * vz)
            if (dist < 0.35f || dist > bestDist) continue
            val dot = (vx * dirX + vy * dirY + vz * dirZ) / dist
            if (dot > 0.955f) {
                bestDist = dist
                best = lp
            }
        }
        return best
    }

    private fun processPendingGameTableUpload() {
        val bmp = pendingGameBitmap ?: return
        pendingGameBitmap = null
        try {
            if (gameTableTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(gameTableTexId), 0)
            gameTableTexId = uploadBitmapTexture(bmp, repeat = false)
        } finally {
            bmp.recycle()
        }
    }

    private fun findNearestGameChair(): Int {
        var bestIdx = -1
        var bestDist = 1.45f
        for (i in gameChairPos.indices) {
            val d = hypot(camX - gameChairPos[i][0], camZ - gameChairPos[i][1])
            if (d < bestDist) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun renderGameRoom() {
        val wR = lerp(0.08f, 0.22f, currentDay)
        val wG = lerp(0.08f, 0.22f, currentDay)
        val wB = lerp(0.14f, 0.30f, currentDay)
        val fR = lerp(0.11f, 0.26f, currentDay)
        val fG = lerp(0.11f, 0.25f, currentDay)
        val fB = lerp(0.18f, 0.34f, currentDay)

        val cx = 30.0f; val cz = -17.0f
        // Neon 3D Arcade Room: X in [24, 36] (12m), Z in [-22, -12] (10m)
        drawPlane(cx, 0f, cz, -90f, 0f, 12f, 10f, fR, fG, fB, floorTexId, 0f, 0.80f)
        drawPlane(cx, 4.6f, cz, 90f, 0f, 12f, 10f, wR * 0.8f, wG * 0.8f, wB * 0.85f, 0, 0f, 0f)
        drawPlane(36.0f, 2.3f, cz, 0f, -90f, 10f, 4.6f, wR, wG, wB, 0, 0f, 0.12f)
        drawPlane(cx, 2.3f, -22.0f, 0f, 0f, 12f, 4.6f, wR * 0.95f, wG * 0.95f, wB * 0.98f, 0, 0f, 0.12f)
        drawPlane(cx, 2.3f, -12.0f, 0f, 180f, 12f, 4.6f, wR * 0.95f, wG * 0.95f, wB * 0.98f, 0, 0f, 0.12f)
        drawPlane(24.0f, 2.3f, cz, 0f, 90f, 10f, 4.6f, wR, wG, wB, 0, 0f, 0.12f)

        // Glowing Neon Ceiling & Floor Accent Strips
        drawBox(cx, 4.52f, cz - 3.6f, 10.6f, 0.08f, 0.12f, 0.65f, 0.40f, 1.0f, 1.1f, 0.9f)
        drawBox(cx, 4.52f, cz + 3.6f, 10.6f, 0.08f, 0.12f, 0.0f, 0.90f, 1.0f, 1.1f, 0.9f)
        drawBox(cx, 0.02f, cz - 4.7f, 11.4f, 0.04f, 0.10f, 0.65f, 0.40f, 1.0f, 0.95f, 0.9f)
        drawBox(cx, 0.02f, cz + 4.7f, 11.4f, 0.04f, 0.10f, 0.0f, 0.90f, 1.0f, 0.95f, 0.9f)

        // West Swinging Exit Door back to Lobby
        drawBox(24.06f, 1.75f, cz - 1.1f, 0.16f, 3.5f, 0.16f, 0.65f, 0.42f, 1.0f, 0.60f, 0.9f)
        drawBox(24.06f, 1.75f, cz + 1.1f, 0.16f, 3.5f, 0.16f, 0.65f, 0.42f, 1.0f, 0.60f, 0.9f)
        drawBox(24.06f, 3.48f, cz, 0.18f, 0.16f, 2.36f, 0.65f, 0.42f, 1.0f, 0.60f, 0.9f)
        drawPlane(24.02f, 1.72f, cz, 0f, 90f, 2.04f, 3.40f, 0.16f, 0.08f, 0.28f, 0, 0.65f, 0.6f)
        drawSwingPortalDoor(24.08f, cz - 1.02f, 2.04f, 3.36f, gameDoorAngle, axisX = false, 0.65f, 0.42f, 1.0f)

        // 1. CENTRAL GLOWING NEON CONNECT 4 ARCADE TABLE (X=30.5, Z=-17.0)
        val tx = 30.5f; val tz = -17.0f
        drawBox(tx, 0.02f, tz, 4.2f, 0.03f, 3.4f, 0.10f, 0.08f, 0.20f, 0.08f, 0.2f)
        drawCylY(tx, 0.39f, tz, 0.56f, 0.78f, 0.12f, 0.13f, 0.20f, 0.08f, 0.85f)
        drawBox(tx, 0.82f, tz, 1.56f, 0.12f, 1.96f, 0.10f, 0.12f, 0.19f, 0.10f, 0.9f)
        drawBox(tx, 0.82f, tz - 1.00f, 1.62f, 0.06f, 0.06f, 0.0f, 0.90f, 1.0f, 1.0f, 0.9f)
        drawBox(tx, 0.82f, tz + 1.00f, 1.62f, 0.06f, 0.06f, 0.95f, 0.76f, 0.35f, 1.0f, 0.9f)

        // Live Connect 4 Board Surface on Top of Table + Standing Holographic Board Display!
        if (gameTableTexId != 0) {
            drawPlane(tx, 0.89f, tz, -90f, 0f, 1.38f, 1.68f, 1f, 1f, 1f, gameTableTexId, 0f, 0f, unlit = true)
            // Giant East-Wall Live Spectator Board so the match is visible across the entire Arcade!
            drawBox(35.84f, 2.45f, tz, 0.14f, 3.30f, 4.10f, 0.65f, 0.40f, 1.0f, 0.35f, 0.9f)
            drawPlane(35.75f, 2.45f, tz, 0f, -90f, 3.85f, 3.05f, 1f, 1f, 1f, gameTableTexId, 0f, 0f, unlit = true)
        }

        // 2. TWO SITTABLE GAMING CHAIRS FACING EACH OTHER ACROSS THE TABLE
        drawGamingChair(gameChairPos[0][0], gameChairPos[0][1], facingPlusX = true, 0.95f, 0.76f, 0.35f)
        drawGamingChair(gameChairPos[1][0], gameChairPos[1][1], facingPlusX = false, 0.0f, 0.90f, 1.0f)

        // 3. RETRO NEON ARCADE CABINETS LINING NORTH & SOUTH WALLS
        drawArcadeCabinet(28.2f, -21.35f, facingZ = 1f, 1.0f, 0.25f, 0.65f)
        drawArcadeCabinet(30.4f, -21.35f, facingZ = 1f, 0.0f, 0.90f, 1.0f)
        drawArcadeCabinet(32.6f, -21.35f, facingZ = 1f, 0.95f, 0.76f, 0.25f)
        drawArcadeCabinet(29.3f, -12.65f, facingZ = -1f, 0.25f, 0.95f, 0.65f)
        drawArcadeCabinet(31.7f, -12.65f, facingZ = -1f, 0.70f, 0.42f, 1.0f)
    }

    private fun drawGamingChair(x: Float, z: Float, facingPlusX: Boolean, ar: Float, ag: Float, ab: Float) {
        val dir = if (facingPlusX) -1f else 1f
        drawCylY(x, 0.22f, z, 0.10f, 0.44f, 0.16f, 0.17f, 0.22f, 0.05f, 0.9f)
        drawCylY(x, 0.05f, z, 0.56f, 0.06f, 0.12f, 0.13f, 0.18f, 0.05f, 0.85f)
        drawBox(x, 0.47f, z, 0.56f, 0.10f, 0.56f, 0.11f, 0.12f, 0.17f, 0.06f, 0.4f)
        drawBox(x + dir * 0.26f, 0.92f, z, 0.10f, 0.82f, 0.54f, 0.11f, 0.12f, 0.17f, 0.06f, 0.4f)
        drawBox(x + dir * 0.25f, 0.94f, z - 0.24f, 0.12f, 0.76f, 0.06f, ar, ag, ab, 0.75f, 0.8f)
        drawBox(x + dir * 0.25f, 0.94f, z + 0.24f, 0.12f, 0.76f, 0.06f, ar, ag, ab, 0.75f, 0.8f)
    }

    private fun drawArcadeCabinet(x: Float, z: Float, facingZ: Float, ar: Float, ag: Float, ab: Float) {
        drawBox(x, 1.05f, z, 0.95f, 2.10f, 0.78f, 0.10f, 0.11f, 0.16f, 0.06f, 0.6f)
        // Glowing Marquee Header + Retro Screen + Joystick Deck
        drawBox(x, 1.96f, z + facingZ * 0.40f, 0.86f, 0.24f, 0.04f, ar, ag, ab, 1.05f, 0.8f)
        drawBox(x, 1.38f, z + facingZ * 0.40f, 0.76f, 0.56f, 0.04f, ar * 0.55f, ag * 0.55f, ab * 0.75f, 0.75f, 0.9f)
        drawBox(x, 0.94f, z + facingZ * 0.48f, 0.88f, 0.08f, 0.26f, 0.15f, 0.16f, 0.22f, 0.08f, 0.7f)
        drawSphere(x - 0.20f, 1.03f, z + facingZ * 0.50f, 0.08f, ar, ag, ab, 0, 0.85f, 0.9f, 0f)
        drawSphere(x + 0.16f, 1.00f, z + facingZ * 0.50f, 0.06f, 1f, 1f, 1f, 0, 0.85f, 0.9f, 0f)
    }

    fun release() {
        decodeExecutor.shutdownNow()
        videoSurface?.release()
        videoSurfaceTexture?.release()
        videoSurface = null
        videoSurfaceTexture = null
    }
}
