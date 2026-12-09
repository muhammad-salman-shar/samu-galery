package com.neurasamu.build.galery

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SoundEffectsManager {

    private val sampleRate = 22050
    private val playExec = Executors.newSingleThreadExecutor()
    @Volatile var enabled: Boolean = true

    private val doorOpenPcm: ShortArray by lazy { synthDoorOpen() }
    private val doorClosePcm: ShortArray by lazy { synthDoorClose() }
    private val lockBeepOkPcm: ShortArray by lazy { synthChime(880.0, 1320.0, 0.14) }
    private val lockBeepErrPcm: ShortArray by lazy { synthChime(280.0, 190.0, 0.18) }
    private val emotePopPcm: ShortArray by lazy { synthChime(520.0, 780.0, 0.10) }

    fun playDoorOpen() = playAsync(doorOpenPcm, 0.80f)
    fun playDoorClose() = playAsync(doorClosePcm, 0.85f)
    fun playLockBeep(success: Boolean) = playAsync(if (success) lockBeepOkPcm else lockBeepErrPcm, 0.65f)
    fun playEmotePop() = playAsync(emotePopPcm, 0.55f)

    private fun playAsync(pcm: ShortArray, volume: Float) {
        if (!enabled || pcm.isEmpty()) return
        playExec.execute {
            var track: AudioTrack? = null
            try {
                val bufBytes = pcm.size * 2
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(pcm, 0, pcm.size)
                track.setVolume(volume.coerceIn(0f, 1f))
                track.play()
                val durMs = (pcm.size * 1000L) / sampleRate + 35L
                Thread.sleep(durMs)
            } catch (_: Throwable) {
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Throwable) {}
            }
        }
    }

    // Crisp latch click + smooth hydraulic wooden door swing
    private fun synthDoorOpen(): ShortArray {
        val len = (sampleRate * 0.28).toInt()
        val out = ShortArray(len)
        val rng = Random(42)
        for (i in 0 until len) {
            val t = i.toDouble() / sampleRate
            // Initial latch snap (0..0.035s)
            val latch = if (t < 0.035) {
                val env = exp(-t * 95.0)
                (sin(2.0 * PI * 680.0 * t) * 0.6 + (rng.nextDouble() * 2.0 - 1.0) * 0.4) * env
            } else 0.0
            // Soft rising hinge/air swoosh (0.03..0.28s)
            val swing = if (t >= 0.025) {
                val ts = t - 0.025
                val env = sin(PI * (ts / 0.255).coerceIn(0.0, 1.0)) * exp(-ts * 4.5)
                val freq = 135.0 + ts * 210.0
                (sin(2.0 * PI * freq * ts) * 0.45 + sin(2.0 * PI * (freq * 1.98) * ts) * 0.22) * env
            } else 0.0
            val sample = (latch * 0.65 + swing * 0.55).coerceIn(-1.0, 1.0)
            out[i] = (sample * 24000).toInt().toShort()
        }
        return out
    }

    // Heavy realistic door thud + final latch click
    private fun synthDoorClose(): ShortArray {
        val len = (sampleRate * 0.22).toInt()
        val out = ShortArray(len)
        val rng = Random(99)
        for (i in 0 until len) {
            val t = i.toDouble() / sampleRate
            // Deep wooden frame impact
            val thudEnv = exp(-t * 24.0)
            val thudFreq = 118.0 * exp(-t * 7.5) + 42.0
            val thud = sin(2.0 * PI * thudFreq * t) * thudEnv * 0.85
            // Subtle frame rattle noise
            val rattle = (rng.nextDouble() * 2.0 - 1.0) * exp(-t * 55.0) * 0.30
            // Latch lock click right after impact
            val click = if (t in 0.045..0.085) {
                val tc = t - 0.045
                sin(2.0 * PI * 920.0 * tc) * exp(-tc * 110.0) * 0.40
            } else 0.0
            val sample = (thud + rattle + click).coerceIn(-1.0, 1.0)
            out[i] = (sample * 26000).toInt().toShort()
        }
        return out
    }

    private fun synthChime(f1: Double, f2: Double, durSec: Double): ShortArray {
        val len = (sampleRate * durSec).toInt()
        val out = ShortArray(len)
        for (i in 0 until len) {
            val t = i.toDouble() / sampleRate
            val frac = t / durSec
            val f = if (frac < 0.48) f1 else f2
            val env = sin(PI * frac) * exp(-t * 6.0)
            val sample = sin(2.0 * PI * f * t) * env * 0.65
            out[i] = (sample * 22000).toInt().toShort()
        }
        return out
    }

    fun release() {
        playExec.shutdownNow()
    }
}
