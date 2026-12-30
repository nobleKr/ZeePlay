package com.shilapi.xcertplay.media

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerProcessorTest {
    private val rate = 48_000
    private fun gains(vararg set: Pair<Int, Int>) =
        MusicEqualizer.BANDS_HZ.map { hz -> set.firstOrNull { it.first == hz }?.second ?: 0 }
    private fun sine(hz: Int, frames: Int, level: Double = 0.25) =
        FloatArray(frames) { (level * sin(2 * PI * hz * it / rate)).toFloat() }

    /** How much a tone's level changes, in dB, once the filters have settled. */
    private fun change(gains: List<Int>, hz: Int): Double {
        val data = sine(hz, rate)
        EqualizerProcessor(rate, 1) { gains }.process(data, data.size)
        val tail = data.copyOfRange(rate / 2, rate)
        return 20 * log10(sqrt(tail.sumOf { it.toDouble() * it } / tail.size) / (0.25 / sqrt(2.0)))
    }

    @Test fun offAndFlatLeaveTheSamplesUntouched() {
        for (setting in listOf(null, MusicEqualizer.FLAT)) {
            val data = sine(440, 4096)
            val before = data.copyOf()
            EqualizerProcessor(rate, 2) { setting }.process(data, 2048)
            assertArrayEquals(before, data, 0f)
        }
    }

    @Test fun aRaisedBandKeepsItsLevelAndTheRestGoesDown() {
        val raised = gains(1_000 to 6)
        assertEquals(0.0, change(raised, 1_000), 0.2)
        assertEquals(-6.0, change(raised, 62), 0.3)
    }

    @Test fun aCutLowersItsBandOnly() {
        val cut = gains(125 to -9)
        assertEquals(-9.0, change(cut, 125), 0.3)
        assertEquals(0.0, change(cut, 4_000), 0.2)
    }

    @Test fun fullScaleWithEveryBandRaisedDoesNotClip() {
        val data = FloatArray(rate * 2) { if (it / 2 / 50 % 2 == 0) 1f else -1f }
        EqualizerProcessor(rate, 2) { MusicEqualizer.BANDS_HZ.map { 12 } }.process(data, rate)
        assertTrue(data.all { it.isFinite() && abs(it) <= 0.981f })
    }

    @Test fun turningItOnAndOffDoesNotJump() {
        var setting: List<Int>? = null
        val processor = EqualizerProcessor(rate, 1) { setting }
        val data = sine(100, rate)
        val part = FloatArray(1024)
        var last = 0f
        var step = 0f
        for (i in 0 until rate / 1024) {
            if (i == 10) setting = gains(125 to 12)
            if (i == 25) setting = null
            data.copyInto(part, 0, i * 1024, (i + 1) * 1024)
            processor.process(part, 1024)
            for (v in part) { step = maxOf(step, abs(v - last)); last = v }
            if (i == 40) assertArrayEquals(data.copyOfRange(i * 1024, (i + 1) * 1024), part, 0f)
        }
        // The tone itself moves by 0.0033 a sample.
        assertTrue("$step", step < 0.006f)
    }

    @Test fun channelsDoNotMixAndBothPcmFormsAgree() {
        val setting = gains(1_000 to 6, 125 to -4)
        val shorts = ShortArray(4096) { if (it % 2 == 0) (8000 * sin(it * 0.05)).toInt().toShort() else 0 }
        val bytes = ByteArray(8192 + 2)
        for (i in shorts.indices) { bytes[2 + i * 2] = shorts[i].toByte(); bytes[3 + i * 2] = (shorts[i].toInt() shr 8).toByte() }
        EqualizerProcessor(rate, 2) { setting }.process(shorts, shorts.size)
        EqualizerProcessor(rate, 2) { setting }.processPcm16(bytes, 2, 8192)
        for (i in shorts.indices) {
            assertEquals(shorts[i].toInt(), (bytes[3 + i * 2].toInt() shl 8) or (bytes[2 + i * 2].toInt() and 0xff))
            if (i % 2 == 1) assertEquals(0, shorts[i].toInt())
        }
        assertEquals(0, bytes[0].toInt())
    }

    @Test fun aBandAboveTheStreamsRangeIsLeftOut() {
        val data = FloatArray(4096) { 0.1f }
        val before = data.copyOf()
        EqualizerProcessor(16_000, 1) { gains(16_000 to 12) }.process(data, data.size)
        assertArrayEquals(before, data, 0f)
    }

    @Test fun savedGainsAreCheckedBeforeUse() {
        assertEquals(MusicEqualizer.FLAT, MusicEqualizer.parse(null))
        assertEquals(MusicEqualizer.FLAT, MusicEqualizer.parse("1,2,3"))
        assertEquals(MusicEqualizer.FLAT, MusicEqualizer.parse("a,0,0,0,0,0,0,0,0,0"))
        assertEquals(listOf(12, -12, 0, 1, 2, 3, 4, 5, 6, 7), MusicEqualizer.parse("40,-40,0,1,2,3,4,5,6,7"))
    }
}
