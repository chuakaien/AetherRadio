package com.chuakaien.aether.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class LoudnessLevelerAudioProcessorTest {

    private fun makeSineBuffer(amplitude: Float, frames: Int = 2400, sampleRate: Int = 48000): ByteBuffer {
        val buf = ByteBuffer.allocate(frames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val s = (sin(2.0 * PI * 440.0 * i / sampleRate) * amplitude * 32767.0)
                .roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            buf.putShort(s) // L
            buf.putShort(s) // R
        }
        buf.flip()
        return buf
    }

    private fun measureRms(buf: ByteBuffer): Float {
        val dup = buf.slice().order(ByteOrder.LITTLE_ENDIAN)
        val count = dup.remaining() / 2
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = dup.getShort(i * 2).toDouble() / 32768.0
            sumSq += v * v
        }
        return sqrt(sumSq / count).toFloat()
    }

    @Test
    fun boostsQuietStationSmoothlyWithoutClipping() {
        val proc = LoudnessLevelerAudioProcessor(enabled = true)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        val quietAmp = 0.04f // ~-28 dBFS very quiet station (RMS ~0.0283 > -36.5 dBFS gate)
        var lastOutRms = 0f
        repeat(60) { // ~3 seconds of lock-in audio
            proc.queueInput(makeSineBuffer(quietAmp))
            val out = proc.getOutput()
            lastOutRms = measureRms(out)
            out.position(out.limit())
        }

        assertTrue("Expected gain > 2.5x on quiet audio, got ${proc.currentGainValue()}", proc.currentGainValue() > 2.5f)
        assertTrue("Expected boosted RMS near target, got $lastOutRms", lastOutRms > 0.08f && lastOutRms <= 0.25f)
    }

    @Test
    fun tamesHotStationQuickly() {
        val proc = LoudnessLevelerAudioProcessor(enabled = true)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        repeat(25) { // ~1.25 seconds of audio
            proc.queueInput(makeSineBuffer(0.75f))
            val out = proc.getOutput()
            out.position(out.limit())
        }

        assertTrue("Expected gain cut < 0.65x on loud audio, got ${proc.currentGainValue()}", proc.currentGainValue() < 0.65f)
    }

    @Test
    fun doesNotPumpDuringQuietVerseAndLoudChorus() {
        val proc = LoudnessLevelerAudioProcessor(enabled = true)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        // 1. Lock in on a normal-volume station (~-16 dBFS) for 4 seconds
        repeat(80) {
            proc.queueInput(makeSineBuffer(0.22f))
            val out = proc.getOutput()
            out.position(out.limit())
        }
        val lockedGain = proc.currentGainValue()

        // 2. Simulate a 4-second quiet verse (-12 dB softer) followed by a 3-second loud chorus (+3 dB)
        var minGain = lockedGain
        var maxGain = lockedGain
        repeat(80) { // 4s quiet verse (0.055 amp -> ~0.039 RMS, triggers relative gate)
            proc.queueInput(makeSineBuffer(0.055f))
            val out = proc.getOutput()
            out.position(out.limit())
            minGain = minOf(minGain, proc.currentGainValue())
            maxGain = maxOf(maxGain, proc.currentGainValue())
        }
        repeat(60) { // 3s chorus (0.30 amp -> within +/-2.2 dB deadband of target)
            proc.queueInput(makeSineBuffer(0.30f))
            val out = proc.getOutput()
            out.position(out.limit())
            minGain = minOf(minGain, proc.currentGainValue())
            maxGain = maxOf(maxGain, proc.currentGainValue())
        }

        val swing = maxGain - minGain
        assertTrue(
            "Expected rock-steady gain without intra-song pumping (swing < 0.08), got swing=$swing (min=$minGain, max=$maxGain)",
            swing < 0.08f,
        )
    }

    @Test
    fun holdsGainDuringSilenceToPreventHissPumping() {
        val proc = LoudnessLevelerAudioProcessor(enabled = true)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        val before = proc.currentGainValue()
        repeat(20) {
            proc.queueInput(makeSineBuffer(0.005f)) // below -36.5 dBFS gate
            val out = proc.getOutput()
            out.position(out.limit())
        }
        assertEquals(before, proc.currentGainValue(), 0.001f)
    }

    @Test
    fun passesThroughUntouchedWhenDisabled() {
        val proc = LoudnessLevelerAudioProcessor(enabled = false)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        val input = makeSineBuffer(0.05f)
        val inputRms = measureRms(input)
        proc.queueInput(input)
        val out = proc.getOutput()
        assertEquals(inputRms, measureRms(out), 0.0005f)
    }

    @Test
    fun softLimiterPreventsHardClipping() {
        assertEquals(0.5f, LoudnessLevelerAudioProcessor.softLimit(0.5f), 0.0001f)
        val extreme = LoudnessLevelerAudioProcessor.softLimit(3.5f)
        assertTrue("Expected soft-limited peak < 1.0, got $extreme", extreme > 0.85f && extreme < 1.0f)
        assertTrue("Expected symmetric negative limiting", abs(LoudnessLevelerAudioProcessor.softLimit(-3.5f) + extreme) < 0.0001f)
    }
}
