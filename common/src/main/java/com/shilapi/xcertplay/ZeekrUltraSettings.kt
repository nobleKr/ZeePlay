package com.shilapi.xcertplay

import android.content.Context
import com.shilapi.xcertplay.airplay.UltraFailureLatch
import com.shilapi.xcertplay.host.BuildConfig

/**
 * Experimental (Zeekr): CarPlay Ultra's vehicle-state protocol. All switches are off by default and stay out of the
 * settings backup: a restored file must not turn an experiment on, nor let an iPhone change the car's climate.
 */
internal object ZeekrUltraSettings {
    private fun prefs(context: Context) = context.getSharedPreferences("zeekr_ultra", Context.MODE_PRIVATE)

    /** Applies at the next connection. */
    fun enabled(context: Context): Boolean = BuildConfig.IS_ZEEKR && prefs(context).getBoolean("enabled", false)

    /** Turning it on also tries again after a failure ([UltraFailureLatch]). */
    fun setEnabled(context: Context, on: Boolean) {
        // Off takes the climate permission back too: it must be given again, not come back with the data.
        prefs(context).edit().putBoolean("enabled", on).apply { if (!on) remove("climate_control") }.apply()
        if (on) UltraFailureLatch.clear()
    }

    /** Whether the iPhone may change the climate and the seat heating; asked at every change. */
    fun climateControl(context: Context): Boolean = enabled(context) && prefs(context).getBoolean("climate_control", false)

    fun setClimateControl(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("climate_control", on && enabled(context)).apply()
    }

    /** Air direction and the rear seats in CarPlay's climate. Apart, since iOS may draw them over other controls. */
    fun airDirection(context: Context): Boolean = enabled(context) && prefs(context).getBoolean("climate_air_direction", false)
    fun setAirDirection(context: Context, on: Boolean) = prefs(context).edit().putBoolean("climate_air_direction", on).apply()
    fun rearSeats(context: Context): Boolean = enabled(context) && prefs(context).getBoolean("climate_rear_seats", false)
    fun setRearSeats(context: Context, on: Boolean) = prefs(context).edit().putBoolean("climate_rear_seats", on).apply()

    fun report(context: Context): String = "CarPlay Ultra: enabled=${enabled(context)} climateControl=${climateControl(context)} " +
        "airDirection=${airDirection(context)} rearSeats=${rearSeats(context)} " +
        "turnedOff=${UltraFailureLatch.describe() ?: "no"} ${UltraDiagnostics.snapshot()}"
}
