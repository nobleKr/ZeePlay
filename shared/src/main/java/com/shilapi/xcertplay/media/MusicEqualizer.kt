package com.shilapi.xcertplay.media

import android.content.Context
import com.shilapi.xcertplay.SharedEdition

/**
 * Zeekr: the driver's ten-band equalizer for CarPlay music, off by default. Calls, prompts and Siri are left alone.
 * Each music output runs its own [EqualizerProcessor], which reads [gains] for every buffer, so a change is heard
 * without a reconnect.
 */
object MusicEqualizer {
    private const val PREFS = "zeekr_equalizer"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_GAINS = "gains"
    const val MAX_DB = 12
    val BANDS_HZ = listOf(31, 62, 125, 250, 500, 1_000, 2_000, 4_000, 8_000, 16_000)
    val FLAT: List<Int> = BANDS_HZ.map { 0 }

    /** The gains in use, in dB for each of [BANDS_HZ]; null while the equalizer is off. */
    @Volatile var gains: List<Int>? = null
        internal set

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()
        load(context)
    }

    fun savedGains(context: Context): List<Int> = parse(prefs(context).getString(KEY_GAINS, null))

    fun setGains(context: Context, gains: List<Int>) {
        prefs(context).edit().putString(KEY_GAINS, gains.joinToString(",")).apply()
        load(context)
    }

    fun load(context: Context) {
        gains = if (SharedEdition.ZEEKR && enabled(context)) savedGains(context) else null
    }

    /** Ten numbers within ±[MAX_DB]; anything else is flat. */
    internal fun parse(saved: String?): List<Int> {
        val values = saved?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: return FLAT
        return if (values.size == BANDS_HZ.size) values.map { it.coerceIn(-MAX_DB, MAX_DB) } else FLAT
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
