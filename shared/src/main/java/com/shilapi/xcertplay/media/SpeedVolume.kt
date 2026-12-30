package com.shilapi.xcertplay.media

import android.content.Context
import com.shilapi.xcertplay.SharedEdition
import java.util.Locale

/**
 * Zeekr: CarPlay music that gets louder with the car's speed, off by default. Calls, prompts and Siri are left alone.
 *
 * Recorded music already peaks at full scale, so there is nothing to add on top without distortion. The music is
 * played [rangeDb] quieter while the car stands instead, and comes back to its full level by [FULL_KMH].
 *
 * Each music output's [EqualizerProcessor] asks for [offsetDb] with every buffer, so nothing is read from the car
 * while no music plays, and a change is heard without a reconnect.
 */
object SpeedVolume {
    private const val PREFS = "zeekr_equalizer"
    private const val KEY_RANGE = "speed_volume_db"
    /** Off, a little, medium, strong. */
    val RANGES_DB = listOf(0, 3, 5, 8)
    internal const val STILL_KMH = 30.0
    internal const val FULL_KMH = 120.0
    private const val ASK_EVERY_NS = 250_000_000L
    private const val NOTE_EVERY_NS = 300_000_000_000L

    @Volatile var rangeDb: Int = 0
        internal set

    /** The car's speed now in km/h, from a cache; null while unknown. */
    @Volatile var source: (() -> Double?)? = null
    /** For the diagnostic report. */
    @Volatile var note: ((String) -> Unit)? = null

    private var kmh: Double? = null
    private var readable = false
    private var highest = 0.0
    private var askedAt: Long? = null
    private var notedAt: Long? = null

    fun load(context: Context) {
        rangeDb = if (SharedEdition.ZEEKR) saved(context) else 0
    }

    fun saved(context: Context): Int = prefs(context).getInt(KEY_RANGE, 0).takeIf { it in RANGES_DB } ?: 0

    fun set(context: Context, db: Int) {
        prefs(context).edit().putInt(KEY_RANGE, db).apply()
        load(context)
    }

    /**
     * How much to take off the music now: 0 or less. A speed that is lost keeps its last value, so that a gap does
     * not make the music jump; until the first one the music stays as it is.
     */
    internal fun offsetDb(nowNs: Long = System.nanoTime()): Double {
        val range = rangeDb
        return if (range == 0) 0.0 else speed(nowNs, range)?.let { offsetDb(range, it) } ?: 0.0
    }

    internal fun offsetDb(rangeDb: Int, kmh: Double): Double =
        rangeDb * (((kmh - STILL_KMH) / (FULL_KMH - STILL_KMH)).coerceIn(0.0, 1.0) - 1)

    @Synchronized private fun speed(nowNs: Long, range: Int): Double? {
        if (askedAt?.let { nowNs - it < ASK_EVERY_NS } == true) return kmh
        askedAt = nowNs
        val read = runCatching { source?.invoke() }.getOrNull()?.takeIf { it.isFinite() && it >= 0 }
        if (read != null) {
            kmh = read
            if (read > highest) highest = read
        }
        val changed = readable != (read != null)
        readable = read != null
        if (changed || notedAt?.let { nowNs - it >= NOTE_EVERY_NS } != false) {
            notedAt = nowNs
            val gain = kmh?.let { offsetDb(range, it) } ?: 0.0
            val line = String.format(Locale.US, "Speed volume: range=%d dB speed=%s highest=%.0f km/h gain=%.1f dB",
                range, read?.let { String.format(Locale.US, "%.0f", it) } ?: "unknown", highest, gain)
            runCatching { note?.invoke(line) }
            highest = 0.0
        }
        return kmh
    }

    @Synchronized internal fun resetForTest() {
        rangeDb = 0; source = null; note = null; kmh = null; readable = false; highest = 0.0; askedAt = null; notedAt = null
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
