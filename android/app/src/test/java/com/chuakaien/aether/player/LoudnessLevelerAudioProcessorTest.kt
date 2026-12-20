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

        val quietAmp = 0.04f // ~-28 dBFS very quiet station
        var lastOutRms = 0f
        repeat(40) { // ~2 seconds of audio
            proc.queueInput(makeSineBuffer(quietAmp))
            val out = proc.getOutput()
            lastOutRms = measureRms(out)
            out.position(out.limit())
        }

        assertTrue("Expected gain > 2.5x on quiet audio, got ${proc.currentGainValue()}", proc.currentGainValue() > 2.5f)
        assertTrue("Expected boosted RMS near target, got $lastOutRms", lastOutRms > 0.09f && lastOutRms <= 0.25f)
    }

    @Test
    fun tamesHotStationQuickly() {
        val proc = LoudnessLevelerAudioProcessor(enabled = true)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        repeat(15) {
            proc.queueInput(makeSineBuffer(0.75f))
            val out = proc.getOutput()
            out.position(out.limit())
        }

        assertTrue("Expected gain cut < 0.7x on loud audio, got ${proc.currentGainValue()}", proc.currentGainValue() < 0.7f)
    }

    @Test
    fun holdsGainDuringSilenceToPreventHissPumping() {
        val proc = LoudnessLevelerAudioProcessor(enabled = true)
        proc.configure(AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        proc.flush()

        val before = proc.currentGainValue()
        repeat(20) {
            proc.queueInput(makeSineBuffer(0.001f)) // below -48 dBFS gate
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
