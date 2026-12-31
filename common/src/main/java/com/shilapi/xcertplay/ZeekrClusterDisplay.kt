/*
 * ZeePlay — Zeekr instrument-cluster display.
 *
 * Per-OEM cluster descriptor in the style of GeelyClusterDisplay / DiLink4ClusterDisplay:
 * it recognises the Zeekr 001 instrument-cluster panel so ClusterMapPresentation can pick it
 * and show the CarPlay cluster stream there. Compiled in both editions but only ever matches
 * in the Zeekr edition (BuildConfig.IS_ZEEKR), so standard builds are unaffected. The stream
 * geometry comes from the measured panel in CarPlayHostActivity.clusterDisplayConfig(), so no
 * per-OEM stream descriptor is needed here.
 *
 * Confirmed on the 001 (dumpsys display): the cluster is logical Display 1, "HDMI Screen"
 * uniqueId local:3 (port 3), 2560 x 536, EXTERNAL + FLAG_PRESENTATION. The car's other
 * presentation panels — 1024 x 576 (local:4) and 1280 x 360 (local:5) — are a head-up display and
 * narrower than the 1400 px floor, so the match below uniquely selects the cluster.
 */
package com.shilapi.xcertplay

import android.view.Display

internal object ZeekrClusterDisplay {

    /** Active only in the Zeekr edition; never engages on standard builds. */
    fun supported(): Boolean = com.shilapi.xcertplay.host.BuildConfig.IS_ZEEKR

    /** The 001's cluster (confirmed 2560 x 536) or another panel the stock navigation has a map window for. */
    private fun known(width: Int, height: Int): Boolean =
        (width >= 2000 && height in 440..680 && width >= height * 3) ||
            com.shilapi.xcertplay.hud.zeekr.ZeekrClusterPreset.all.any { it.fits(width, height) }

    /**
     * A panel shaped like a cluster, for the models whose size is not in the stock navigation's table: yehn00/ZeePlay
     * names 1920x532, 1920x600, 1600x600, 1440x540 and 2048x720 for the 007, 7X, MIX and 8155 cars. The width floor
     * keeps the 001's 1280 x 360 panel out, the aspect ordinary screens, and ZeekrDisplays.isHud
     * the head-up displays. There is no measured map window for these, so the map marker is placed by hand.
     */
    private fun looksLikeCluster(width: Int, height: Int): Boolean =
        width >= 1400 && height in 440..820 && width * 100 >= height * 215 &&
            !com.shilapi.xcertplay.hud.zeekr.ZeekrDisplays.isHud(width, height)

    /** Gated by [supported] so this never claims another OEM's cluster. */
    fun matches(displayId: Int, width: Int, height: Int, flags: Int): Boolean =
        supported() &&
            displayId != Display.DEFAULT_DISPLAY &&
            (flags and Display.FLAG_PRESENTATION) != 0 &&
            (known(width, height) || looksLikeCluster(width, height))

    fun matches(display: Display, width: Int, height: Int): Boolean =
        matches(display.displayId, width, height, display.flags)

    /** The cluster among panels of these sizes: a known one before one that only looks like it. */
    internal fun pick(sizes: List<Pair<Int, Int>>): Int? =
        sizes.indexOfFirst { (w, h) -> known(w, h) }.takeIf { it >= 0 }
            ?: sizes.indexOfFirst { (w, h) -> looksLikeCluster(w, h) }.takeIf { it >= 0 }

    fun find(displays: List<Display>, sizeOf: (Display) -> android.graphics.Point): Display? {
        val sized = displays.map { it to sizeOf(it) }.filter { (display, size) -> matches(display, size.x, size.y) }
        return pick(sized.map { (_, size) -> size.x to size.y })?.let { sized[it].first }
    }
}
