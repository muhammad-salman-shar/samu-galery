package com.neurasamu.build.galery

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.min

enum class CoopRole { NONE, HOST, GUEST }

data class PeerAvatarState(
    val connected: Boolean = false,
    val name: String = "Friend",
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 2f,
    val yaw: Float = 0f,
    val pitch: Float = 0f,
    val room: RoomType = RoomType.LOBBY,
    val isSeated: Boolean = false,
    val isMoving: Boolean = false
)

data class DiscoveredHost(
    val name: String,
    val ip: String,
    val tcpPort: Int,
    val httpPort: Int,
    val lastSeenMs: Long
)

data class RemoteMediaSync(
    val streamUrl: String,
    val title: String,
    val positionMs: Long,
    val playing: Boolean,
    val aspectRatio: Float,
    val estimatedLatencyMs: Long
)

data class RemotePhotoMeta(
    val index: Int,
    val title: String,
    val width: Int,
    val height: Int,
    val url: String
)

class CoopMultiplayerManager(
    private val context: Context,
    private val getHostPhotos: () -> List<MediaItem>,
    private val onStatusChanged: (role: CoopRole, connected: Boolean, statusText: String) -> Unit,
    private val onPeerAvatarUpdated: (PeerAvatarState) -> Unit,
    private val onRemoteVideoSync: (RemoteMediaSync) -> Unit,
    private val onRemoteAudioSync: (RemoteMediaSync) -> Unit,
    private val onRemoteDoorSync: (doorName: String, isOpen: Boolean) -> Unit,
    private val onRemoteHostPhotosReceived: (List<RemotePhotoMeta>) -> Unit,
    private val onRemoteChatReceived: (senderName: String, message: String) -> Unit,
    private val onRemoteDrawEvent: (JSONObject) -> Unit,
    private val onHostDiscovered: (List<DiscoveredHost>) -> Unit,
    private val onPeerProfileUpdated: (AvatarCustomization) -> Unit = {},
    private val onPeerEmoteReceived: (AvatarEmote) -> Unit = {},
    private val onRemotePhotoReaction: (photoKey: String, author: String, emoji: String, note: String) -> Unit = { _, _, _, _ -> },
    private val onRemoteGameEvent: (JSONObject) -> Unit = {}
) {

    companion object {
        const val TCP_PORT = 45455
        const val HTTP_PORT = 45456
        const val UDP_PORT = 45457
    }

    @Volatile var role: CoopRole = CoopRole.NONE
        private set
    @Volatile var isConnected: Boolean = false
        private set
    @Volatile var localPlayerName: String = (Build.MODEL ?: "Player").take(14)
    @Volatile var localAvatarProfile: AvatarCustomization = AvatarCustomization()
    @Volatile var peerName: String = "Friend"
        private set
    @Volatile var hostIpAddress: String = ""
        private set
    @Volatile var peerIpAddress: String = ""
        private set

    // Host's active Cinema Video & Music Hub Audio (stable URLs -> ZERO re-buffer lag!)
    @Volatile private var hostedVideoUri: Uri? = null
    @Volatile private var hostedVideoTitle: String = ""
    @Volatile private var hostedVideoAspect: Float = 16f / 9f
    @Volatile private var hostedVideoPosMs: Long = 0L
    @Volatile private var hostedVideoPlaying: Boolean = false

    @Volatile private var hostedAudioUri: Uri? = null
    @Volatile private var hostedAudioTitle: String = ""
    @Volatile private var hostedAudioPosMs: Long = 0L
    @Volatile private var hostedAudioPlaying: Boolean = false

    // RTT latency tracking for tight audio/video sync across both phones
    @Volatile private var halfRttMs: Long = 35L

    // Cached JPEG bytes for Host photos (fixes half-shared / timeout issues completely!)
    private val photoJpegCache = object : LruCache<Int, ByteArray>(36) {}
    private val photoEncodeLock = Any()

    private val ioPool = Executors.newCachedThreadPool()
    private val sendExec = Executors.newSingleThreadExecutor()

    private var tcpServer: ServerSocket? = null
    private var httpServer: ServerSocket? = null
    private var activeSocket: Socket? = null
    private var activeWriter: PrintWriter? = null
    private var discoverySocket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    @Volatile private var running = false
    @Volatile private var scanning = false

    private val discoveredHosts = ConcurrentHashMap<String, DiscoveredHost>()
    private var lastPoseSentMs = 0L

    fun getLocalIpAddress(): String {
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
            var fallback = ""
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val n = iface.name.lowercase()
                val preferred = n.contains("wlan") || n.contains("ap") || n.contains("swlan") || n.contains("wifi") || n.contains("bt-pan")
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (preferred) return ip
                        if (fallback.isEmpty()) fallback = ip
                    }
                }
            }
            if (fallback.isNotEmpty()) return fallback
        } catch (_: Throwable) {
        }
        return "127.0.0.1"
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val list = LinkedHashSet<InetAddress>()
        try {
            list.add(InetAddress.getByName("255.255.255.255"))
            val ifaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
            for (iface in ifaces) {
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val bc = ia.broadcast
                    if (bc is Inet4Address) list.add(bc)
                }
            }
        } catch (_: Throwable) {
        }
        return list.toList()
    }

    private fun acquireMulticastLock() {
        try {
            if (multicastLock == null) {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                multicastLock = wm?.createMulticastLock("samu_coop_lock")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) multicastLock?.acquire()
        } catch (_: Throwable) {
        }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Throwable) {
        }
    }

    fun startHosting(playerName: String = localPlayerName) {
        stopSession()
        acquireMulticastLock()
        localPlayerName = playerName.trim().ifEmpty { "Host" }.take(14)
        role = CoopRole.HOST
        running = true
        photoJpegCache.evictAll()
        hostIpAddress = getLocalIpAddress()
        onStatusChanged(role, false, "Hosting on $hostIpAddress — waiting for friend...")

        ioPool.execute { runHttpMediaServer() }
        ioPool.execute { runTcpHostServer() }
        ioPool.execute { runUdpHostBeacon() }
    }

    fun startDiscoveryScan() {
        if (scanning) return
        scanning = true
        acquireMulticastLock()
        discoveredHosts.clear()
        ioPool.execute {
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 900
                    bind(java.net.InetSocketAddress(UDP_PORT))
                }
                discoverySocket = sock
                val buf = ByteArray(512)
                while (scanning) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        val msg = String(pkt.data, 0, pkt.length, Charsets.UTF_8).trim()
                        if (msg.startsWith("SAMU_COOP|")) {
                            val parts = msg.split("|")
                            if (parts.size >= 5) {
                                val hName = parts[1]
                                val hIp = pkt.address?.hostAddress ?: parts[2]
                                val tPort = parts[3].toIntOrNull() ?: TCP_PORT
                                val hPort = parts[4].toIntOrNull() ?: HTTP_PORT
                                if (hIp != getLocalIpAddress()) {
                                    discoveredHosts[hIp] = DiscoveredHost(hName, hIp, tPort, hPort, System.currentTimeMillis())
                                    val now = System.currentTimeMillis()
                                    val active = discoveredHosts.values.filter { now - it.lastSeenMs < 7000L }
                                    onHostDiscovered(active)
                                }
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { sock?.close() } catch (_: Throwable) {}
                discoverySocket = null
                scanning = false
            }
        }
    }

    fun stopDiscoveryScan() {
        scanning = false
        try { discoverySocket?.close() } catch (_: Throwable) {}
        discoverySocket = null
        if (role == CoopRole.NONE) releaseMulticastLock()
    }

    fun joinHost(ip: String, playerName: String = localPlayerName) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) return
        stopSession()
        localPlayerName = playerName.trim().ifEmpty { "Guest" }.take(14)
        role = CoopRole.GUEST
        running = true
        hostIpAddress = cleanIp
        onStatusChanged(role, false, "Connecting to $cleanIp...")

        ioPool.execute {
            try {
                val sock = Socket()
                sock.connect(java.net.InetSocketAddress(cleanIp, TCP_PORT), 5000)
                sock.tcpNoDelay = true
                sock.keepAlive = true
                attachActiveSocket(sock)
                sendJson(JSONObject().put("t", "HELLO").put("name", localPlayerName).put("avatar", localAvatarProfile.toJson()))
                // Kick off RTT latency probe so audio/video stays tightly synced
                ioPool.execute { runPingLoop() }
                readSocketLoop(sock)
            } catch (_: Throwable) {
                if (running) {
                    onStatusChanged(CoopRole.NONE, false, "Could not connect to $cleanIp")
                    stopSession()
                }
            }
        }
    }

    fun stopSession() {
        running = false
        stopDiscoveryScan()
        releaseMulticastLock()
        isConnected = false
        peerIpAddress = ""
        val prevRole = role
        role = CoopRole.NONE
        photoJpegCache.evictAll()
        try { activeWriter?.close() } catch (_: Throwable) {}
        try { activeSocket?.close() } catch (_: Throwable) {}
        try { tcpServer?.close() } catch (_: Throwable) {}
        try { httpServer?.close() } catch (_: Throwable) {}
        activeWriter = null
        activeSocket = null
        tcpServer = null
        httpServer = null
        onPeerAvatarUpdated(PeerAvatarState(connected = false))
        if (prevRole != CoopRole.NONE) {
            onStatusChanged(CoopRole.NONE, false, "Co-op Offline")
        }
    }

    fun updateHostedVideo(uri: Uri?, title: String, positionMs: Long, playing: Boolean, aspectRatio: Float) {
        hostedVideoUri = uri
        hostedVideoTitle = title
        hostedVideoPosMs = positionMs
        hostedVideoPlaying = playing
        hostedVideoAspect = aspectRatio
        if (role == CoopRole.HOST && isConnected) {
            pushHostedVideoSync()
        }
    }

    fun updateHostedAudio(uri: Uri?, title: String, positionMs: Long, playing: Boolean) {
        hostedAudioUri = uri
        hostedAudioTitle = title
        hostedAudioPosMs = positionMs
        hostedAudioPlaying = playing
        if (role == CoopRole.HOST && isConnected) {
            pushHostedAudioSync()
        }
    }

    fun notifyHostPhotosReady() {
        photoJpegCache.evictAll()
        if (role == CoopRole.HOST && isConnected) {
            pushHostPhotoManifest()
        }
    }

    fun sendChatMessage(message: String) {
        val clean = message.trim().take(60)
        if (clean.isEmpty() || !isConnected || role == CoopRole.NONE) return
        sendJson(JSONObject().put("t", "CHAT").put("msg", clean).put("from", localPlayerName))
    }

    fun sendDrawEvent(eventObj: JSONObject) {
        if (!isConnected || role == CoopRole.NONE) return
        eventObj.put("t", "DRAW")
        sendJson(eventObj)
    }

    fun sendAvatarProfile(profile: AvatarCustomization) {
        localAvatarProfile = profile
        if (!isConnected || role == CoopRole.NONE) return
        sendJson(JSONObject().put("t", "AVATAR").put("avatar", profile.toJson()))
    }

    fun sendEmote(emote: AvatarEmote) {
        if (!isConnected || role == CoopRole.NONE) return
        sendJson(JSONObject().put("t", "EMOTE").put("em", emote.name))
    }

    fun sendPhotoReaction(photoKey: String, emoji: String, note: String) {
        if (!isConnected || role == CoopRole.NONE) return
        sendJson(
            JSONObject()
                .put("t", "PHOTO_REACT")
                .put("k", photoKey)
                .put("from", localPlayerName)
                .put("em", emoji)
                .put("note", note)
        )
    }

    fun sendGameEvent(eventObj: JSONObject) {
        if (!isConnected || role == CoopRole.NONE) return
        eventObj.put("t", "GAME")
        sendJson(eventObj)
    }

    fun sendPlayerPose(
        x: Float, y: Float, z: Float,
        yaw: Float, pitch: Float,
        room: RoomType, isSeated: Boolean, isMoving: Boolean
    ) {
        if (!isConnected || role == CoopRole.NONE) return
        val now = System.currentTimeMillis()
        if (now - lastPoseSentMs < 48L) return
        lastPoseSentMs = now
        val obj = JSONObject()
            .put("t", "POSE")
            .put("x", x.toDouble())
            .put("y", y.toDouble())
            .put("z", z.toDouble())
            .put("yaw", yaw.toDouble())
            .put("pitch", pitch.toDouble())
            .put("room", room.name)
            .put("sit", isSeated)
            .put("mov", isMoving)
        sendJson(obj)
    }

    fun sendDoorState(doorName: String, isOpen: Boolean) {
        if (!isConnected || role == CoopRole.NONE) return
        sendJson(JSONObject().put("t", "DOOR").put("d", doorName).put("o", isOpen))
    }

    private fun pushHostedVideoSync() {
        if (role != CoopRole.HOST || !isConnected) return
        val uri = hostedVideoUri ?: return
        val ip = hostIpAddress.ifEmpty { getLocalIpAddress() }
        // STABLE URL per video ID — NEVER reloads during heartbeat sync!
        val streamUrl = "http://$ip:$HTTP_PORT/video?vid=${uri.hashCode()}"
        sendJson(
            JSONObject()
                .put("t", "VIDEO")
                .put("url", streamUrl)
                .put("title", hostedVideoTitle)
                .put("pos", hostedVideoPosMs)
                .put("play", hostedVideoPlaying)
                .put("aspect", hostedVideoAspect.toDouble())
        )
    }

    private fun pushHostedAudioSync() {
        if (role != CoopRole.HOST || !isConnected) return
        val uri = hostedAudioUri ?: return
        val ip = hostIpAddress.ifEmpty { getLocalIpAddress() }
        val streamUrl = "http://$ip:$HTTP_PORT/audio?aid=${uri.hashCode()}"
        sendJson(
            JSONObject()
                .put("t", "AUDIO")
                .put("url", streamUrl)
                .put("title", hostedAudioTitle)
                .put("pos", hostedAudioPosMs)
                .put("play", hostedAudioPlaying)
        )
    }

    private fun pushHostPhotoManifest() {
        if (role != CoopRole.HOST || !isConnected) return
        val list = getHostPhotos().take(48)
        val ip = hostIpAddress.ifEmpty { getLocalIpAddress() }
        val arr = JSONArray()
        for (i in list.indices) {
            val item = list[i]
            arr.put(
                JSONObject()
                    .put("i", i)
                    .put("title", item.title)
                    .put("w", item.width)
                    .put("h", item.height)
                    .put("url", "http://$ip:$HTTP_PORT/photo/$i?id=${item.id}")
            )
        }
        sendJson(JSONObject().put("t", "PHOTOS").put("items", arr))
    }

    private fun runPingLoop() {
        while (running && isConnected && role == CoopRole.GUEST) {
            try {
                sendJson(JSONObject().put("t", "PING").put("ts", System.currentTimeMillis()))
                Thread.sleep(2500L)
            } catch (_: Throwable) {
                break
            }
        }
    }

    private fun runTcpHostServer() {
        try {
            val srv = ServerSocket()
            srv.reuseAddress = true
            srv.bind(java.net.InetSocketAddress(TCP_PORT))
            tcpServer = srv
            while (running) {
                val client = srv.accept()
                client.tcpNoDelay = true
                client.keepAlive = true
                try { activeSocket?.close() } catch (_: Throwable) {}
                attachActiveSocket(client)
                sendJson(JSONObject().put("t", "HELLO").put("name", localPlayerName).put("avatar", localAvatarProfile.toJson()))
                ioPool.execute { readSocketLoop(client) }
            }
        } catch (_: Throwable) {
        }
    }

    private fun attachActiveSocket(sock: Socket) {
        activeSocket = sock
        peerIpAddress = sock.inetAddress?.hostAddress ?: hostIpAddress
        activeWriter = PrintWriter(sock.getOutputStream(), true)
        isConnected = true
        onStatusChanged(role, true, "Connected (${if (role == CoopRole.HOST) "Host" else "Guest"})")
    }

    private fun readSocketLoop(sock: Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            while (running && !sock.isClosed) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) continue
                handleIncomingJson(line)
            }
        } catch (_: Throwable) {
        } finally {
            if (activeSocket === sock) {
                isConnected = false
                onPeerAvatarUpdated(PeerAvatarState(connected = false))
                if (running) {
                    if (role == CoopRole.HOST) {
                        onStatusChanged(role, false, "Friend left · Hosting on $hostIpAddress")
                    } else {
                        onStatusChanged(CoopRole.NONE, false, "Disconnected from Host")
                        stopSession()
                    }
                }
            }
        }
    }

    private fun handleIncomingJson(raw: String) {
        try {
            val obj = JSONObject(raw)
            when (obj.optString("t")) {
                "HELLO" -> {
                    peerName = obj.optString("name", "Friend").take(14)
                    obj.optJSONObject("avatar")?.let { onPeerProfileUpdated(AvatarCustomization.fromJson(it)) }
                    onStatusChanged(role, true, "Co-op with $peerName")
                    // Once Guest says HELLO, Host reliably pushes Photos + Active Video + Active Audio!
                    if (role == CoopRole.HOST) {
                        pushHostPhotoManifest()
                        if (hostedVideoUri != null) pushHostedVideoSync()
                        if (hostedAudioUri != null) pushHostedAudioSync()
                    }
                }
                "PING" -> {
                    sendJson(JSONObject().put("t", "PONG").put("ts", obj.optLong("ts", 0L)))
                }
                "PONG" -> {
                    val sent = obj.optLong("ts", 0L)
                    if (sent > 0L) {
                        val rtt = (System.currentTimeMillis() - sent).coerceIn(4L, 800L)
                        halfRttMs = (halfRttMs * 3L + rtt / 2L) / 4L
                    }
                }
                "POSE" -> {
                    val roomName = obj.optString("room", "LOBBY")
                    val room = RoomType.entries.firstOrNull { it.name == roomName } ?: RoomType.LOBBY
                    onPeerAvatarUpdated(
                        PeerAvatarState(
                            connected = true,
                            name = peerName,
                            x = obj.optDouble("x", 0.0).toFloat(),
                            y = obj.optDouble("y", 0.0).toFloat(),
                            z = obj.optDouble("z", 2.0).toFloat(),
                            yaw = obj.optDouble("yaw", 0.0).toFloat(),
                            pitch = obj.optDouble("pitch", 0.0).toFloat(),
                            room = room,
                            isSeated = obj.optBoolean("sit", false),
                            isMoving = obj.optBoolean("mov", false)
                        )
                    )
                }
                "VIDEO" -> {
                    val url = obj.optString("url", "")
                    if (url.isNotEmpty()) {
                        onRemoteVideoSync(
                            RemoteMediaSync(
                                streamUrl = url,
                                title = obj.optString("title", "Shared Video"),
                                positionMs = obj.optLong("pos", 0L),
                                playing = obj.optBoolean("play", false),
                                aspectRatio = obj.optDouble("aspect", 1.77).toFloat(),
                                estimatedLatencyMs = halfRttMs
                            )
                        )
                    }
                }
                "AUDIO" -> {
                    val url = obj.optString("url", "")
                    if (url.isNotEmpty()) {
                        onRemoteAudioSync(
                            RemoteMediaSync(
                                streamUrl = url,
                                title = obj.optString("title", "Shared Song"),
                                positionMs = obj.optLong("pos", 0L),
                                playing = obj.optBoolean("play", false),
                                aspectRatio = 1f,
                                estimatedLatencyMs = halfRttMs
                            )
                        )
                    }
                }
                "DOOR" -> {
                    val door = obj.optString("d", "")
                    val open = obj.optBoolean("o", false)
                    if (door.isNotEmpty()) onRemoteDoorSync(door, open)
                }
                "CHAT" -> {
                    val msg = obj.optString("msg", "").trim()
                    val from = obj.optString("from", peerName)
                    if (msg.isNotEmpty()) onRemoteChatReceived(from, msg)
                }
                "DRAW" -> {
                    onRemoteDrawEvent(obj)
                }
                "AVATAR" -> {
                    obj.optJSONObject("avatar")?.let { onPeerProfileUpdated(AvatarCustomization.fromJson(it)) }
                }
                "EMOTE" -> {
                    val em = AvatarEmote.fromName(obj.optString("em", "NONE"))
                    if (em != AvatarEmote.NONE) onPeerEmoteReceived(em)
                }
                "PHOTO_REACT" -> {
                    val k = obj.optString("k", "")
                    if (k.isNotEmpty()) {
                        onRemotePhotoReaction(
                            k,
                            obj.optString("from", peerName),
                            obj.optString("em", ""),
                            obj.optString("note", "")
                        )
                    }
                }
                "GAME" -> {
                    onRemoteGameEvent(obj)
                }
                "PHOTOS" -> {
                    val arr = obj.optJSONArray("items") ?: return
                    val list = ArrayList<RemotePhotoMeta>(arr.length())
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        list.add(
                            RemotePhotoMeta(
                                index = o.optInt("i", i),
                                title = o.optString("title", "Photo"),
                                width = o.optInt("w", 1200),
                                height = o.optInt("h", 900),
                                url = o.optString("url", "")
                            )
                        )
                    }
                    onRemoteHostPhotosReceived(list)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun sendJson(obj: JSONObject) {
        val line = obj.toString()
        sendExec.execute {
            try {
                activeWriter?.println(line)
            } catch (_: Throwable) {
            }
        }
    }

    private fun runUdpHostBeacon() {
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket().apply { broadcast = true }
            while (running && role == CoopRole.HOST) {
                try {
                    val ip = getLocalIpAddress()
                    hostIpAddress = ip
                    val payload = "SAMU_COOP|$localPlayerName|$ip|$TCP_PORT|$HTTP_PORT".toByteArray(Charsets.UTF_8)
                    for (addr in collectBroadcastAddresses()) {
                        try {
                            val pkt = DatagramPacket(payload, payload.size, addr, UDP_PORT)
                            sock.send(pkt)
                        } catch (_: Throwable) {
                        }
                    }
                } catch (_: Throwable) {
                }
                Thread.sleep(950L)
            }
        } catch (_: Throwable) {
        } finally {
            try { sock?.close() } catch (_: Throwable) {}
        }
    }

    private fun runHttpMediaServer() {
        try {
            val srv = ServerSocket()
            srv.reuseAddress = true
            srv.bind(java.net.InetSocketAddress(HTTP_PORT))
            httpServer = srv
            while (running) {
                val client = srv.accept()
                client.tcpNoDelay = true
                try { client.sendBufferSize = 262144 } catch (_: Throwable) {}
                ioPool.execute { handleHttpClient(client) }
            }
        } catch (_: Throwable) {
        }
    }

    private fun handleHttpClient(client: Socket) {
        try {
            client.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
            val reqLine = reader.readLine() ?: return
            var rangeHeader: String? = null
            while (true) {
                val h = reader.readLine() ?: break
                if (h.isEmpty()) break
                if (h.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = h.substringAfter(':').trim()
                }
            }
            val path = reqLine.split(" ").getOrNull(1) ?: "/"
            val out = client.getOutputStream()

            when {
                path.startsWith("/video") -> serveHostedUri(hostedVideoUri, "video/mp4", out, rangeHeader)
                path.startsWith("/audio") -> serveHostedUri(hostedAudioUri, "audio/mpeg", out, rangeHeader)
                path.startsWith("/photo/") -> {
                    val idx = path.removePrefix("/photo/").substringBefore('?').toIntOrNull() ?: -1
                    serveHostedPhoto(out, idx)
                }
                else -> {
                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    out.flush()
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { client.close() } catch (_: Throwable) {}
        }
    }

    private fun serveHostedUri(uri: Uri?, defaultMime: String, out: OutputStream, rangeHeader: String?) {
        if (uri == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        val mime = context.contentResolver.getType(uri) ?: defaultMime
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            val totalLen = pfd.statSize
            if (totalLen <= 0L) return
            var start = 0L
            var end = totalLen - 1L
            var isPartial = false
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val spec = rangeHeader.removePrefix("bytes=").substringBefore(',')
                val parts = spec.split("-")
                val s = parts.getOrNull(0)?.toLongOrNull()
                val e = parts.getOrNull(1)?.toLongOrNull()
                if (s != null) {
                    start = s.coerceIn(0L, totalLen - 1L)
                    end = (e ?: (totalLen - 1L)).coerceIn(start, totalLen - 1L)
                    isPartial = true
                }
            }
            val contentLen = end - start + 1L
            val headers = StringBuilder().apply {
                if (isPartial) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/$totalLen\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Content-Type: $mime\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Content-Length: $contentLen\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toString().toByteArray(Charsets.UTF_8))
            out.flush()

            FileInputStream(pfd.fileDescriptor).use { fis ->
                if (start > 0L) fis.channel.position(start)
                val bis = BufferedInputStream(fis, 131072)
                val buf = ByteArray(131072)
                var remaining = contentLen
                while (remaining > 0L && running) {
                    val toRead = min(buf.size.toLong(), remaining).toInt()
                    val n = bis.read(buf, 0, toRead)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
                out.flush()
            }
        }
    }

    private fun serveHostedPhoto(out: OutputStream, index: Int) {
        val cached = photoJpegCache.get(index)
        val bytes = cached ?: synchronized(photoEncodeLock) {
            photoJpegCache.get(index) ?: run {
                val item = getHostPhotos().getOrNull(index) ?: return@run null
                val bmp = MediaRepository.decodeWallBitmap(context, item, 720) ?: return@run null
                val baos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                bmp.recycle()
                val encoded = baos.toByteArray()
                photoJpegCache.put(index, encoded)
                encoded
            }
        }
        if (bytes == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray())
            out.flush()
            return
        }
        val headers = "HTTP/1.1 200 OK\r\nContent-Type: image/jpeg\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        out.write(headers.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.flush()
    }

    fun release() {
        stopSession()
        ioPool.shutdownNow()
        sendExec.shutdownNow()
    }
}
