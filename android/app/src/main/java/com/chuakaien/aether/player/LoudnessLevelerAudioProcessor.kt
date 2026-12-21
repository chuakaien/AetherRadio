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
 * Built-in ExoPlayer two-phase station loudness normalizer + transparent soft-knee limiter.
 *
 * Phase 1 (Lock-in, first ~3.5s of active audio after switching stations):
 *   Measures the new station's average loudness and settles quickly so quiet and loud
 *   stations match right away when zapping channels.
 *
 * Phase 2 (Steady-state tracking):
 *   Integrates loudness over a slow 12-second window with an EBU-style relative gate
 *   (ignoring quiet verses/pauses >10 dB below program average) and a +/-2.2 dB deadband
 *   so intra-song dynamics stay completely natural with zero AGC pumping/breathing.
 */
@OptIn(UnstableApi::class)
class LoudnessLevelerAudioProcessor(
    @Volatile var enabled: Boolean = true,
) : BaseAudioProcessor() {

    @Volatile
    private var currentGain: Float = 1.0f

    @Volatile
    private var smoothedPower: Double = 0.0

    @Volatile
    private var activeStationSec: Float = 0.0f

    fun resetGain() {
        currentGain = 1.0f
        smoothedPower = 0.0
        activeStationSec = 0.0f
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

        // 1. Measure raw pre-gain RMS power across this chunk (feed-forward)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val s = inputLe.getShort(i * 2).toDouble() / 32768.0
            sumSq += s * s
        }
        val chunkMeanSq = sumSq / sampleCount
        val chunkRms = sqrt(chunkMeanSq).toFloat()

        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8000)
        val frameCount = (sampleCount / channels).coerceAtLeast(1)
        val dtSec = frameCount.toFloat() / sampleRate.toFloat()

        // 2. Two-phase station loudness estimation + deadband gain control
        val endGain = if (!isEnabled) {
            val alpha = (1.0f - exp(-dtSec / DISABLE_TAU_SEC)).coerceIn(0.0f, 1.0f)
            startGain + (1.0f - startGain) * alpha
        } else {
            computeNextGain(startGain, chunkMeanSq, chunkRms, dtSec)
        }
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

    private fun computeNextGain(
        startGain: Float,
        chunkMeanSq: Double,
        chunkRms: Float,
        dtSec: Float,
    ): Float {
        // Absolute floor gate (-36.5 dBFS): ignore dead air, soft fades, and noise floor
        if (chunkRms < SILENCE_GATE) {
            return startGain
        }

        val isLocked = activeStationSec >= LOCKIN_DURATION_SEC
        val prevPower = smoothedPower

        // EBU-style relative gate during steady state: ignore quiet verses/breaks
        // more than 10 dB below the station's established average loudness
        if (isLocked && prevPower > 0.0) {
            val refRms = sqrt(prevPower).toFloat()
            if (chunkRms < refRms * RELATIVE_GATE_RATIO) {
                return startGain
            }
        }

        // Update station-level smoothed power estimate
        val nextPower = if (prevPower <= 0.0) {
            chunkMeanSq
        } else {
            val powerTau = if (isLocked) POWER_TAU_STEADY_SEC else POWER_TAU_LOCKIN_SEC
            val pAlpha = (1.0 - exp((-dtSec / powerTau).toDouble())).coerceIn(0.0, 1.0)
            prevPower + (chunkMeanSq - prevPower) * pAlpha
        }
        smoothedPower = nextPower
        activeStationSec = (activeStationSec + dtSec).coerceAtMost(LOCKIN_DURATION_SEC + 1.0f)

        val stationRms = sqrt(nextPower).toFloat().coerceAtLeast(SILENCE_GATE)
        val rawTarget = (TARGET_RMS / stationRms).coerceIn(MIN_GAIN, MAX_GAIN)

        // During steady state, freeze gain inside +/-2.2 dB deadband so songs keep natural dynamics
        val targetGain = if (isLocked) {
            val ratio = rawTarget / startGain.coerceAtLeast(0.01f)
            if (ratio in DEADBAND_LOW..DEADBAND_HIGH) {
                return startGain
            }
            rawTarget
        } else {
            rawTarget
        }

        val tauSec = when {
            !isLocked && targetGain < startGain -> ATTACK_LOCKIN_TAU_SEC
            !isLocked -> RELEASE_LOCKIN_TAU_SEC
            targetGain < startGain -> ATTACK_STEADY_TAU_SEC
            else -> RELEASE_STEADY_TAU_SEC
        }
        val alpha = (1.0f - exp(-dtSec / tauSec)).coerceIn(0.0f, 1.0f)
        return startGain + (targetGain - startGain) * alpha
    }

    override fun onFlush() {
        // Keep gain across small buffer flushes; explicit station switches call resetGain()
    }

    override fun onReset() {
        resetGain()
    }

    companion object {
        const val TARGET_RMS = 0.1585f           // -16 dBFS target loudness
        const val SILENCE_GATE = 0.015f          // -36.5 dBFS absolute floor gate
        const val MIN_GAIN = 0.45f               // -7 dB cut on hot stations
        const val MAX_GAIN = 3.5f                // +10.9 dB lift on quiet stations

        private const val LOCKIN_DURATION_SEC = 3.5f
        private const val RELATIVE_GATE_RATIO = 0.316f  // -10 dB below station average
        private const val DEADBAND_LOW = 0.776f         // -2.2 dB deadband
        private const val DEADBAND_HIGH = 1.288f        // +2.2 dB deadband

        private const val POWER_TAU_LOCKIN_SEC = 1.0f
        private const val POWER_TAU_STEADY_SEC = 12.0f
        private const val ATTACK_LOCKIN_TAU_SEC = 0.55f
        private const val RELEASE_LOCKIN_TAU_SEC = 1.35f
        private const val ATTACK_STEADY_TAU_SEC = 10.0f
        private const val RELEASE_STEADY_TAU_SEC = 20.0f
        private const val DISABLE_TAU_SEC = 0.15f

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
