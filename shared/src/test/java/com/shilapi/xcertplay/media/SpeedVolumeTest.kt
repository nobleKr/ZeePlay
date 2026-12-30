package com.shilapi.xcertplay.media

import kotlin.math.abs
import kotlin.math.log10
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SpeedVolumeTest {
    private val rate = 48_000
    private val second = 1_000_000_000L

    @Before fun before() = SpeedVolume.resetForTest()
    @After fun after() = SpeedVolume.resetForTest()

    @Test fun theMusicReachesItsFullLevelWithSpeedAndNeverGoesAboveIt() {
        assertEquals(-5.0, SpeedVolume.offsetDb(5, 0.0), 0.0)
        assertEquals(-5.0, SpeedVolume.offsetDb(5, 30.0), 0.0)
        assertEquals(-2.5, SpeedVolume.offsetDb(5, 75.0), 1e-9)
        assertEquals(0.0, SpeedVolume.offsetDb(5, 120.0), 0.0)
        assertEquals(0.0, SpeedVolume.offsetDb(5, 200.0), 0.0)
    }

    @Test fun offDoesNotAskTheCar() {
        var asked = 0
        SpeedVolume.source = { asked++; 50.0 }
        assertEquals(0.0, SpeedVolume.offsetDb(second), 0.0)
        assertEquals(0, asked)
    }

    @Test fun anUnknownSpeedChangesNothingAndALostOneKeepsTheLast() {
        var speed: Double? = null
        SpeedVolume.rangeDb = 8
        SpeedVolume.source = { speed }
        assertEquals(0.0, SpeedVolume.offsetDb(second), 0.0)
        speed = 75.0
        assertEquals(-4.0, SpeedVolume.offsetDb(2 * second), 1e-9)
        speed = null
        assertEquals(-4.0, SpeedVolume.offsetDb(3 * second), 1e-9)
        SpeedVolume.source = { error("the car is gone") }
        assertEquals(-4.0, SpeedVolume.offsetDb(4 * second), 1e-9)
    }

    @Test fun theCarIsNotAskedForEveryBufferAndTheReportStaysShort() {
        var asked = 0
        val lines = mutableListOf<String>()
        SpeedVolume.rangeDb = 5
        SpeedVolume.source = { asked++; 120.0 }
        SpeedVolume.note = { lines += it }
        for (i in 0 until 1_000) SpeedVolume.offsetDb(second + i * 10_000_000L) // Ten seconds of 10 ms buffers.
        assertEquals(40, asked)
        assertEquals(listOf("Speed volume: range=5 dB speed=120 highest=120 km/h gain=0.0 dB"), lines)
    }

    @Test fun theLevelMovesSlowlyAndComesBackExactly() {
        var offset = 0.0
        val processor = EqualizerProcessor(rate, 1, { offset }) { null }
        fun play(seconds: Double) = FloatArray((rate * seconds).toInt()) { 0.5f }.also { processor.process(it, it.size) }
        assertTrue(play(0.1).all { it == 0.5f })
        offset = -5.0
        val falling = play(1.0)
        assertTrue(falling.toList().zipWithNext().all { (a, b) -> b <= a && a - b < 0.0001f })
        assertEquals(-2.0, 20 * log10(falling.last() / 0.5), 0.05)
        assertEquals(-5.0, 20 * log10(play(3.0).last() / 0.5), 0.01)
        offset = 0.0
        play(4.0)
        assertArrayEquals(FloatArray(4_800) { 0.5f }, play(0.1), 0f)
    }

    @Test fun aNewOutputStartsAtTheLevelOfTheSpeed() {
        val data = FloatArray(960) { 0.5f }
        EqualizerProcessor(rate, 2, { -5.0 }) { null }.process(data, 480)
        assertTrue(data.all { abs(20 * log10(it / 0.5) + 5.0) < 0.01 })
    }

    @Test fun itAddsToTheEqualizersOwnReduction() {
        val data = FloatArray(rate) { 0.25f } // A constant, far below the raised band.
        val raised = MusicEqualizer.BANDS_HZ.map { if (it == 4_000) 6 else 0 }
        EqualizerProcessor(rate, 1, { -3.0 }) { raised }.process(data, data.size)
        assertEquals(-9.0, 20 * log10(data.last() / 0.25), 0.3)
    }
}
