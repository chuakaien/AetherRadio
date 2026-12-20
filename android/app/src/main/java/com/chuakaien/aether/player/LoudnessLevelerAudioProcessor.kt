package com.chuakaien.aether.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Built-in ExoPlayer PCM automatic volume leveler + soft-knee safety limiter.
 *
 * Runs directly on decoded 16-bit PCM frames inside Aether so it works reliably on
 * every Android phone, aftermarket car head unit, Bluetooth link, and Android Auto
 * regardless of ROM AudioEffect support.
 */
@OptIn(UnstableApi::class)
class LoudnessLevelerAudioProcessor(
    @Volatile var enabled: Boolean = true,
) : BaseAudioProcessor() {

    @Volatile
    private var currentGain: Float = 1.0f

    fun resetGain() {
        currentGain = 1.0f
    }

    fun currentGainValue(): Float = currentGain

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount > 0) {
            inputAudioFormat
        } else {
            AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val isEnabled = enabled
        val startGain = currentGain

        // Fast zero-overhead passthrough when disabled and gain is already unity
        if (!isEnabled && abs(startGain - 1.0f) < 0.001f) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val sampleCount = remaining / 2
        if (sampleCount <= 0) {
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        val inputLe = inputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)

        // 1. Measure raw pre-gain RMS loudness across this chunk (feed-forward AGC)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val s = inputLe.getShort(i * 2).toDouble() / 32768.0
            sumSq += s * s
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()

        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        val frameCount = (sampleCount / channels).coerceAtLeast(1)
        val dtSec = frameCount.toFloat() / sampleRate.toFloat()

        // 2. Compute smooth target gain (noise-gated below -48 dBFS to avoid hiss pumping)
        val targetGain = when {
            !isEnabled -> 1.0f
            rms < SILENCE_GATE -> startGain // hold steady across pauses/silence
            else -> (TARGET_RMS / rms).coerceIn(MIN_GAIN, MAX_GAIN)
        }

        val tauSec = when {
            !isEnabled -> 0.15f
            targetGain < startGain -> ATTACK_TAU_SEC
            else -> RELEASE_TAU_SEC
        }
        val alpha = (1.0f - exp(-dtSec / tauSec)).coerceIn(0.0f, 1.0f)
        val endGain = startGain + (targetGain - startGain) * alpha
        currentGain = endGain

        // 3. Apply per-frame interpolated gain + soft-knee safety limiter
        val out = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
        val denom = (frameCount - 1).coerceAtLeast(1).toFloat()
        var idx = 0
        for (f in 0 until frameCount) {
            val g = startGain + (endGain - startGain) * (f.toFloat() / denom)
            for (ch in 0 until channels) {
                val raw = inputLe.getShort(idx * 2).toFloat() / 32768.0f
                val limited = softLimit(raw * g)
                val pcm = (limited * 32767.0f).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                out.putShort(pcm.toShort())
                idx++
            }
        }
        // Copy any trailing odd byte safely if present
        val consumedBytes = idx * 2
        for (b in consumedBytes until remaining) {
            out.put(inputLe.get(b))
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    override fun onFlush() {
        // Keep gain across small buffer flushes; explicit station switches call resetGain()
    }

    override fun onReset() {
        currentGain = 1.0f
    }

    companion object {
        const val TARGET_RMS = 0.1585f       // -16 dBFS target loudness
        const val SILENCE_GATE = 0.004f      // -48 dBFS noise gate
        const val MIN_GAIN = 0.45f           // -7 dB gentle attenuation on loud stations
        const val MAX_GAIN = 4.0f            // +12 dB lift on quiet stations
        private const val ATTACK_TAU_SEC = 0.25f
        private const val RELEASE_TAU_SEC = 1.2f
        private const val LIMITER_KNEE = 0.80f
        private const val LIMITER_HEADROOM = 0.195f

        /**
         * Transparent below 0.80 (-1.9 dBFS); smoothly saturates peaks above 0.80
         * into [0.80, 0.995] using tanh so boosted stations never hard-clip.
         */
        fun softLimit(x: Float): Float {
            val ax = abs(x)
            if (ax <= LIMITER_KNEE) return x
            val excess = (ax - LIMITER_KNEE) / LIMITER_HEADROOM
            val shaped = LIMITER_KNEE + LIMITER_HEADROOM * tanh(excess.toDouble()).toFloat()
            return if (x >= 0f) shaped else -shaped
        }
    }
}
