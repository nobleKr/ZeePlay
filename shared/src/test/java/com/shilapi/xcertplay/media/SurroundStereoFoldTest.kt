package com.shilapi.xcertplay.media

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SurroundStereoFoldTest {
    private fun one(channels: Int, channel: Int, value: Float = 0.5f): Pair<Float, Float> {
        val out = FloatArray(2)
        SurroundStereoFold(48_000).fold(FloatArray(channels).also { it[channel] = value }, 1, channels, out)
        return out[0] to out[1]
    }

    @Test fun eachChannelGoesToItsOwnSide() {
        for (channels in listOf(6, 8, 12)) {
            val front = one(channels, 0)
            assertTrue(front.first > 0f); assertEquals(0f, front.second, 0f)
            assertEquals(front.first, one(channels, 1).second, 0f)
            val centre = one(channels, 2)
            assertEquals(centre.first, centre.second, 0f)
            assertEquals(front.first * 0.7071f, centre.first, 1e-4f)
            assertEquals(0f to 0f, one(channels, 3)) // LFE
            for (c in 4 until channels) {
                val (left, right) = one(channels, c)
                val (near, far) = if (c % 2 == 0) left to right else right to left
                assertEquals(front.first * 0.7071f, near, 1e-4f)
                assertEquals(0f, far, 0f)
            }
        }
    }

    @Test fun fullScaleOnEveryChannelNeverClipsAndTheLevelComesBack() {
        val fold = SurroundStereoFold(48_000)
        val loud = FloatArray(1024 * 12) { 1f }
        val out = FloatArray(2048)
        fold.fold(loud, 1024, 12, out)
        assertTrue(out.all { abs(it) <= 0.981f })
        assertTrue(fold.takeLowestGain() < 0.5f)
        val quiet = FloatArray(1024 * 12).also { for (f in 0 until 1024) it[f * 12] = 0.1f }
        repeat(48) { fold.fold(quiet, 1024, 12, out) } // a second
        assertEquals(0.0707f, out[2046], 0.001f)
    }

    @Test fun aBrokenSampleDoesNotSilenceWhatFollows() {
        val fold = SurroundStereoFold(48_000)
        val out = FloatArray(4)
        fold.fold(FloatArray(12).also { it[0] = Float.NaN; it[6] = 0.5f }, 2, 6, out)
        assertEquals(0f, out[0], 0f)
        assertTrue(out[2] > 0f)
    }

    @Test fun onlyKnownLayoutsAreFolded() {
        for (channels in listOf(1, 2, 3, 5, 7, 10, 16)) assertFalse(SurroundStereoFold.supports(channels))
    }
}
