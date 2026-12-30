package com.shilapi.xcertplay.media

import kotlin.math.max

/**
 * Keeps the peak of a frame under [CEILING]: it cuts at once and lets go over about [RELEASE_SECONDS]. One gain for
 * all channels, so the stereo picture stays.
 */
internal class PeakLimiter(sampleRate: Int) {
    private val release = 1f / (RELEASE_SECONDS * max(sampleRate, 1))
    private var gain = 1f
    /** The deepest cut since [takeLowestGain]. */
    private var lowest = 1f

    /** The gain for a frame whose loudest channel is [peak]. */
    fun next(peak: Float): Float {
        gain += (1f - gain) * release
        if (peak * gain > CEILING) gain = CEILING / peak
        if (gain < lowest) lowest = gain
        return gain
    }

    fun takeLowestGain(): Float = lowest.also { lowest = gain }

    private companion object {
        const val CEILING = 0.98f
        const val RELEASE_SECONDS = 0.15f
    }
}
