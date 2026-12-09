package com.neurasamu.build.galery

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import kotlin.math.max

enum class VoiceMicMode(val label: String) {
    HOLD_TO_TALK("Hold to Talk"),
    DOUBLE_TAP_TOGGLE("Double-Tap Toggle")
}

class VoiceChatManager(
    private val onTxStateChanged: (isTalking: Boolean) -> Unit,
    private val onRxActivity: (isPeerTalking: Boolean) -> Unit
) {

    companion object {
        const val VOICE_UDP_PORT = 45458
        private const val SAMPLE_RATE = 16000
        private const val FRAME_BYTES = 640 // 20ms @ 16kHz 16-bit mono
    }

    @Volatile var mode: VoiceMicMode = VoiceMicMode.HOLD_TO_TALK
    @Volatile var isTalking: Boolean = false
        private set
    @Volatile private var sessionActive = false
    @Volatile private var peerIp: String = ""

    private val rxExec = Executors.newSingleThreadExecutor()
    private val txExec = Executors.newSingleThreadExecutor()

    private var rxSocket: DatagramSocket? = null
    private var txSocket: DatagramSocket? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null

    fun startSession(remoteIp: String) {
        stopSession()
        if (remoteIp.isBlank()) return
        peerIp = remoteIp.trim()
        sessionActive = true
        rxExec.execute { runReceiveLoop() }
    }

    fun stopSession() {
        stopTalking()
        sessionActive = false
        peerIp = ""
        try { rxSocket?.close() } catch (_: Throwable) {}
        try { txSocket?.close() } catch (_: Throwable) {}
        rxSocket = null
        txSocket = null
        releaseTrack()
        onRxActivity(false)
    }

    @SuppressLint("MissingPermission")
    fun startTalking() {
        if (!sessionActive || peerIp.isBlank() || isTalking) return
        isTalking = true
        onTxStateChanged(true)
        txExec.execute { runTransmitLoop() }
    }

    fun stopTalking() {
        if (!isTalking) return
        isTalking = false
        onTxStateChanged(false)
        releaseRecorder()
    }

    @SuppressLint("MissingPermission")
    private fun runTransmitLoop() {
        var rec: AudioRecord? = null
        var sock: DatagramSocket? = null
        try {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) return
            rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuf, FRAME_BYTES * 4)
            )
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                return
            }
            audioRecord = rec
            sock = DatagramSocket()
            txSocket = sock
            val targetAddr = InetAddress.getByName(peerIp)
            val buf = ByteArray(FRAME_BYTES)

            rec.startRecording()
            while (sessionActive && isTalking) {
                val read = rec.read(buf, 0, buf.size)
                if (read > 0) {
                    val pkt = DatagramPacket(buf, read, targetAddr, VOICE_UDP_PORT)
                    try {
                        sock.send(pkt)
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { rec?.stop() } catch (_: Throwable) {}
            try { rec?.release() } catch (_: Throwable) {}
            if (audioRecord === rec) audioRecord = null
            try { sock?.close() } catch (_: Throwable) {}
            if (txSocket === sock) txSocket = null
            if (isTalking) {
                isTalking = false
                onTxStateChanged(false)
            }
        }
    }

    private fun runReceiveLoop() {
        var sock: DatagramSocket? = null
        var track: AudioTrack? = null
        var peerSpeaking = false
        var lastPacketMs = 0L
        try {
            sock = DatagramSocket(null).apply {
                reuseAddress = true
                soTimeout = 350
                bind(InetSocketAddress(VOICE_UDP_PORT))
            }
            rxSocket = sock

            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(max(minBuf, FRAME_BYTES * 4))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            audioTrack = track
            track.play()

            val buf = ByteArray(2048)
            while (sessionActive) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    if (pkt.length > 0) {
                        track.write(pkt.data, 0, pkt.length)
                        lastPacketMs = System.currentTimeMillis()
                        if (!peerSpeaking) {
                            peerSpeaking = true
                            onRxActivity(true)
                        }
                    }
                } catch (_: Throwable) {
                    if (peerSpeaking && System.currentTimeMillis() - lastPacketMs > 450L) {
                        peerSpeaking = false
                        onRxActivity(false)
                    }
                }
            }
        } catch (_: Throwable) {
        } finally {
            try { sock?.close() } catch (_: Throwable) {}
            if (rxSocket === sock) rxSocket = null
            try { track?.stop() } catch (_: Throwable) {}
            try { track?.release() } catch (_: Throwable) {}
            if (audioTrack === track) audioTrack = null
            if (peerSpeaking) onRxActivity(false)
        }
    }

    private fun releaseRecorder() {
        try { audioRecord?.stop() } catch (_: Throwable) {}
        try { audioRecord?.release() } catch (_: Throwable) {}
        audioRecord = null
    }

    private fun releaseTrack() {
        try { audioTrack?.stop() } catch (_: Throwable) {}
        try { audioTrack?.release() } catch (_: Throwable) {}
        audioTrack = null
    }

    fun release() {
        stopSession()
        rxExec.shutdownNow()
        txExec.shutdownNow()
    }
}
