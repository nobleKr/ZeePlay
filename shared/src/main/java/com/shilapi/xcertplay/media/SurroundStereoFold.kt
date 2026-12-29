package com.shilapi.xcertplay.media

import kotlin.math.abs
import kotlin.math.max

/**
 * Folds 5.1, 5.1.2, 7.1 and 7.1.4 into stereo, for a car without that many output channels.
 *
 * Input is interleaved in Android's order: L R C LFE, then left and right in turn. The centre and every surround
 * and top channel go in 3 dB down; the LFE is left out, as is usual for a stereo fold. The sum of many channels can
 * pass full scale, so a peak limiter holds it: it cuts at once and lets go over about [RELEASE_SECONDS].
 */
internal class SurroundStereoFold(sampleRate: Int) {
    private val release = 1f / (RELEASE_SECONDS * max(sampleRate, 1))
    private var gain = 1f
    /** The deepest cut since [takeLowestGain]. */
    private var lowest = 1f

    /** Folds [frames] of [channels] from [input] into [output] (at least 2 × [frames]). */
    fun fold(input: FloatArray, frames: Int, channels: Int, output: FloatArray) {
        require(supports(channels))
        for (f in 0 until frames) {
            val o = f * channels
            val centre = input[o + 2] * MINUS_3_DB
            var left = input[o] + centre
            var right = input[o + 1] + centre
            var c = FIRST_SURROUND
            while (c < channels) {
                left += input[o + c] * MINUS_3_DB
                right += input[o + c + 1] * MINUS_3_DB
                c += 2
            }
            left *= LEVEL
            right *= LEVEL
            if (!left.isFinite()) left = 0f
            if (!right.isFinite()) right = 0f
            gain += (1f - gain) * release
            val peak = max(abs(left), abs(right))
            if (peak * gain > CEILING) gain = CEILING / peak
            if (gain < lowest) lowest = gain
            output[f * 2] = left * gain
            output[f * 2 + 1] = right * gain
        }
    }

    fun takeLowestGain(): Float = lowest.also { lowest = gain }

    companion object {
        private const val FIRST_SURROUND = 4
        private const val MINUS_3_DB = 0.70710678f
        /** Leaves room for the sum, so that the limiter works on loud passages only. */
        private const val LEVEL = 0.70710678f
        private const val CEILING = 0.98f
        private const val RELEASE_SECONDS = 0.15f

        fun supports(channels: Int): Boolean = channels == 6 || channels == 8 || channels == 12
    }
}
