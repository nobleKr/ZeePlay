package com.shilapi.xcertplay

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.shilapi.xcertplay.airplay.ApacProbe
import com.shilapi.xcertplay.host.BuildConfig
import com.shilapi.xcertplay.media.ApacDecoder
import java.io.File

/**
 * Experimental (Zeekr): how the spatial-audio offer of [ApacProbe] is made. Never without the decoder library: the
 * iPhone would then send all music in a form nothing here can play. With it, 7.1.4 is the default on a car whose
 * media output has those 12 channels (the 001's BUS00_MEDIA); on others the driver chooses.
 */
object ZeekrApacSettings {
    private const val PREFS = "zeekr_apac"
    private const val KEY_MODE = "offer_mode"
    private const val KEY_STEREO = "fold_to_stereo"
    private const val MEDIA_BUS = "BUS00_MEDIA"
    private const val CHANNELS_714 = 12

    /** Whether this build can play what the offer brings. */
    val available: Boolean get() = BuildConfig.IS_ZEEKR && ApacDecoder.available

    fun mode(context: Context): Int {
        if (!available) return ApacProbe.OFF
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return effectiveMode(true, if (prefs.contains(KEY_MODE)) prefs.getInt(KEY_MODE, ApacProbe.OFF) else null) {
            mediaChannels(context)
        }
    }

    /** What a session offers: nothing without buffered music, the only stream the decoder plays from. */
    fun offer(context: Context): Int =
        if (AirPlayPersistence.loadMainBufferedAudio(context)) mode(context) else ApacProbe.OFF

    /** [saved]: the driver's choice, or null for none yet. */
    internal fun effectiveMode(decoder: Boolean, saved: Int?, mediaChannels: () -> Int): Int = when {
        !decoder -> ApacProbe.OFF
        saved != null -> saved.takeIf { it in ApacProbe.OFF..ApacProbe.LAST_MODE } ?: ApacProbe.OFF
        mediaChannels() >= CHANNELS_714 -> ApacProbe.INDEX_LIST_714
        else -> ApacProbe.OFF
    }

    /** The most channels the car's media bus reports; 0 when it has none by that name, or Android has no 7.1.4. */
    private fun mediaChannels(context: Context): Int = if (Build.VERSION.SDK_INT < 32) 0 else runCatching {
        context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .filter { it.type == AudioDeviceInfo.TYPE_BUS && it.address == MEDIA_BUS }
            .maxOfOrNull { it.channelCounts.maxOrNull() ?: 0 } ?: 0
    }.getOrDefault(0)

    fun setMode(context: Context, mode: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_MODE, mode).apply()
    }

    /** Fold spatial music to stereo even where the car opens all its channels. Read for each packet: no reconnect. */
    fun stereo(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_STEREO, false)

    fun setStereo(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_STEREO, on).apply()
    }

    /** Captures go to the app's external files (adb pull /sdcard/Android/data/<package>/files/apac-probe). */
    fun captureDirectory(context: Context): File? =
        if (offer(context) == ApacProbe.OFF) null else context.getExternalFilesDir("apac-probe")
}
