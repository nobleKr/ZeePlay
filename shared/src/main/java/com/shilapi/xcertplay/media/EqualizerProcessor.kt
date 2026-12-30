package com.shilapi.xcertplay.media

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * [MusicEqualizer] on one output: a chain of peaking filters (the Audio EQ Cookbook's), one per band, for any number
 * of interleaved channels.
 *
 * What the filters raise most is taken off the whole signal first, so a boost does not clip a loud track; a
 * [PeakLimiter] holds what is left. Gains move in small steps, so neither a slider nor the switch clicks. Flat
 * settings leave the samples untouched. [SpeedVolume] is part of the same level, moving slowly. One thread only.
 */
internal class EqualizerProcessor(
    private val sampleRate: Int,
    private val channels: Int,
    /** What the car's speed takes off the level, in dB: 0 or less. */
    private val speedDb: () -> Double = { SpeedVolume.offsetDb() },
    private val gains: () -> List<Int>? = { MusicEqualizer.gains },
) {
    private val bands = MusicEqualizer.BANDS_HZ
    private val usable = BooleanArray(bands.size) { bands[it] < sampleRate * HIGHEST_BAND }
    private var seen: List<Int>? = null
    private val goal = DoubleArray(bands.size)
    private val current = DoubleArray(bands.size)
    private var preampGoal = 0.0
    private var preamp = 0.0
    private var speedGoal = 0.0
    private var speed = 0.0
    private val speedStep = SPEED_DB_PER_SECOND * STEP_FRAMES / max(sampleRate, 1)
    /** [preamp] and [speed] together, as a factor. */
    private var level = 1.0
    private var levelDb = 0.0
    private var started = false
    private var settled = true
    /** A band that filters: raised or lowered, or back at 0 dB and still dying away. */
    private val active = BooleanArray(bands.size)
    private var flat = true

    /** b0 b1 b2 a1 a2 of each band. */
    private val coefficients = Array(bands.size) { DoubleArray(5) }
    /** Two delays for each band and channel. */
    private val state = DoubleArray(bands.size * channels * 2)
    private val limiter = PeakLimiter(sampleRate)
    private var scratch = FloatArray(0)

    /** Interleaved Float32 in place. */
    fun process(data: FloatArray, frames: Int) {
        if (!prepare()) return
        run(data, frames)
    }

    /** Interleaved 16-bit samples in place. */
    fun process(data: ShortArray, count: Int) {
        if (!prepare()) return
        val n = count - count % channels
        val work = scratch(n)
        for (i in 0 until n) work[i] = data[i] / 32768f
        run(work, n / channels)
        for (i in 0 until n) data[i] = toPcm16(work[i]).toShort()
    }

    /** Interleaved 16-bit little-endian PCM in place. */
    fun processPcm16(data: ByteArray, offset: Int, length: Int) {
        if (!prepare()) return
        val n = length / 2 / channels * channels
        val work = scratch(n)
        for (i in 0 until n) {
            val at = offset + i * 2
            work[i] = ((data[at + 1].toInt() shl 8) or (data[at].toInt() and 0xff)) / 32768f
        }
        run(work, n / channels)
        for (i in 0 until n) {
            val at = offset + i * 2
            val sample = toPcm16(work[i])
            data[at] = sample.toByte()
            data[at + 1] = (sample shr 8).toByte()
        }
    }

    private fun toPcm16(value: Float): Int = (value * 32768f).roundToInt().coerceIn(-32768, 32767)

    private fun scratch(size: Int): FloatArray {
        if (scratch.size < size) scratch = FloatArray(size)
        return scratch
    }

    /** Takes over new settings; false when there is nothing to do to the samples. */
    private fun prepare(): Boolean {
        if (channels <= 0 || sampleRate <= 0) return false
        val now = gains()
        if (now != seen) {
            seen = now
            for (b in bands.indices) goal[b] = if (usable[b]) (now?.getOrNull(b) ?: 0).toDouble() else 0.0
            preampGoal = -highestBoostDb(goal)
            settled = false
        }
        speedGoal = speedDb().coerceAtMost(0.0)
        // A new output starts with the settings as they are; only later changes move slowly.
        if (!started) {
            started = true
            while (!settled) step()
            speed = speedGoal
            updateLevel()
            flat = preamp == 0.0 && active.none { it }
        }
        return !(settled && flat && speed == 0.0 && speedGoal == 0.0)
    }

    private fun run(data: FloatArray, frames: Int) {
        var start = 0
        while (start < frames) {
            val end = minOf(start + STEP_FRAMES, frames)
            val before = level
            if (!settled) step()
            if (speed != speedGoal) speed = towards(speed, speedGoal, speedStep)
            updateLevel()
            filter(data, start, end, before)
            start = end
        }
        for (b in bands.indices) if (active[b] && current[b] == 0.0 && goal[b] == 0.0) rest(b)
        flat = settled && preamp == 0.0 && active.none { it }
        // Filters in silence would otherwise run on ever smaller numbers, which are slow.
        for (i in state.indices) if (abs(state[i]) < 1e-20) state[i] = 0.0
    }

    /** Takes a band at 0 dB out once what it remembers has died away. */
    private fun rest(band: Int) {
        val from = band * channels * 2
        val to = from + channels * 2
        if ((from until to).any { abs(state[it]) > INAUDIBLE }) return
        state.fill(0.0, from, to)
        active[band] = false
    }

    /** One small move of every gain towards its goal. */
    private fun step() {
        for (b in bands.indices) {
            if (current[b] == goal[b]) continue
            current[b] = towards(current[b], goal[b])
            active[b] = true
            peaking(bands[b].toDouble(), current[b], coefficients[b])
        }
        preamp = towards(preamp, preampGoal)
        settled = preamp == preampGoal && bands.indices.all { current[it] == goal[it] }
    }

    private fun towards(from: Double, to: Double, by: Double = STEP_DB): Double =
        if (abs(to - from) <= by) to else if (to > from) from + by else from - by

    private fun updateLevel() {
        val db = preamp + speed
        if (db == levelDb) return
        levelDb = db
        level = 10.0.pow(db / 20)
    }

    /** [before]: the level the frames before these went out with; it moves to the new one over these. */
    private fun filter(data: FloatArray, start: Int, end: Int, before: Double) {
        for (f in start until end) {
            val o = f * channels
            val factor = before + (level - before) * (f - start + 1) / (end - start)
            var peak = 0f
            for (c in 0 until channels) {
                var x = data[o + c].let { if (it.isFinite()) it * factor else 0.0 }
                for (b in bands.indices) {
                    if (!active[b]) continue
                    val k = coefficients[b]
                    val s = (b * channels + c) * 2
                    val y = k[0] * x + state[s]
                    state[s] = k[1] * x - k[3] * y + state[s + 1]
                    state[s + 1] = k[2] * x - k[4] * y
                    x = y
                }
                data[o + c] = x.toFloat()
                peak = max(peak, abs(x.toFloat()))
            }
            val gain = limiter.next(peak)
            if (gain != 1f) for (c in 0 until channels) data[o + c] *= gain
        }
    }

    private fun peaking(hz: Double, db: Double, into: DoubleArray) {
        val a = 10.0.pow(db / 40)
        val w = 2 * PI * hz / sampleRate
        val alpha = sin(w) / (2 * Q)
        val a0 = 1 + alpha / a
        into[0] = (1 + alpha * a) / a0
        into[1] = -2 * cos(w) / a0
        into[2] = (1 - alpha * a) / a0
        into[3] = into[1]
        into[4] = (1 - alpha / a) / a0
    }

    /** The most the whole chain raises any frequency by, in dB; neighbouring bands add up. */
    private fun highestBoostDb(db: DoubleArray): Double {
        if (db.none { it > 0 }) return 0.0
        val active = db.indices.filter { db[it] != 0.0 }
            .map { b -> DoubleArray(5).also { peaking(bands[b].toDouble(), db[b], it) } }
        val top = sampleRate * 0.49
        var highest = 0.0
        for (i in 0..RESPONSE_POINTS) {
            val w = 2 * PI * (LOWEST_HZ * (top / LOWEST_HZ).pow(i.toDouble() / RESPONSE_POINTS)) / sampleRate
            highest = max(highest, active.sumOf { responseDb(it, w) })
        }
        return highest
    }

    private fun responseDb(k: DoubleArray, w: Double): Double {
        fun power(c0: Double, c1: Double, c2: Double): Double {
            val re = c0 + c1 * cos(w) + c2 * cos(2 * w)
            val im = c1 * sin(w) + c2 * sin(2 * w)
            return re * re + im * im
        }
        return 10 * log10(power(k[0], k[1], k[2]) / power(1.0, k[3], k[4]))
    }

    private companion object {
        /** About an octave wide, the distance between the bands. */
        const val Q = 1.41
        /** A band closer than this to half the sample rate is left out. */
        const val HIGHEST_BAND = 0.45
        const val STEP_FRAMES = 64
        const val STEP_DB = 0.25
        /** Slow enough not to be noticed, fast enough for a hard start from a standstill. */
        const val SPEED_DB_PER_SECOND = 2.0
        const val INAUDIBLE = 1e-6
        const val RESPONSE_POINTS = 240
        const val LOWEST_HZ = 20.0
    }
}
