/*
 * ZeePlay — Zeekr cluster like the stock navigation. GPLv3 (see LICENSE).
 *
 * Two things the stock navigation (com.zeekr.automap, DimPresentationController) does on the cluster that
 * the CarPlay cluster screen does not do by itself:
 *  - Near a manoeuvre it opens its junction ("cross") view in the junction window and closes it after.
 *    With the CarPlay map chosen for the cluster, ZeePlay switches the cluster to the CarPlay turn card at
 *    the same distance as on the HUD (ZeekrHudSettings.AUTO_CARD_*) and back to the map, live (showUI with
 *    the other cluster URL, no reconnect). The chosen content itself is not changed.
 *  - Its cluster map is dark on most models (DynamicStyleUtil.isDimNightMode: CS, A2 (the 001), CX, CM and
 *    others fixed to night); elsewhere it follows the car's cluster theme (ICarFunction 687998464 equal to
 *    538247426), and night when that cannot be read. ZeePlay sends the cluster screen its own day/night.
 */
package com.shilapi.xcertplay

import android.app.Activity
import android.util.Log
import com.shilapi.xcertplay.airplay.CarPlayClusterDisplay
import com.shilapi.xcertplay.airplay.CarPlayNavigationState
import com.shilapi.xcertplay.hud.BydNavigationOutputs
import com.shilapi.xcertplay.hud.zeekr.ZeekrClusterPreset
import com.shilapi.xcertplay.orchestration.CarPlayController
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

internal class ZeekrClusterAuto(
    private val activity: Activity,
    private val controller: () -> CarPlayController?,
) {
    private var ticker: ScheduledExecutorService? = null
    /** What this session's cluster was last switched to by this class: null = not yet, true = turn card. */
    @Volatile private var cardShown: Boolean? = null
    private var nearTurn = false
    private var lastNight: Boolean? = null
    private val alwaysNight: Boolean by lazy { alwaysNightModel(ZeekrClusterPreset.readVehicleType()) }

    fun start() {
        if (ticker != null) return
        synchronized(Companion) {
            live?.takeIf { it !== this }?.stop()
            live = this
        }
        ticker = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "zeekr-cluster").apply { isDaemon = true }
        }.also { it.scheduleWithFixedDelay({ runCatching { tick() } }, 1000, 700, TimeUnit.MILLISECONDS) }
    }

    fun stop() {
        synchronized(Companion) { if (live === this) live = null }
        ticker?.shutdownNow()
        ticker = null
        cardShown = null
        nearTurn = false
        lastNight = null
    }

    private fun tick() {
        val ctl = controller() ?: return
        val session = ctl.activeAirPlaySession() ?: return
        if (!ZeekrInteractionSettings.clusterStockLayout(activity)) {
            if (session.clusterNightMode != null) session.setClusterNightMode(null)
        } else {
            val night = night()
            if (night != lastNight) {
                lastNight = night
                WheelKeyLog.note("Cluster: ${if (night) "night" else "day"} like the stock navigation")
            }
            session.setClusterNightMode(night)
        }
        autoCard(ctl)
    }

    private fun autoCard(ctl: CarPlayController) {
        val enabled = ZeekrInteractionSettings.clusterAutoTurnCard(activity) &&
            AirPlayPersistence.loadClusterMapEnabled(activity) &&
            AirPlayPersistence.loadClusterContent(activity) == CarPlayClusterDisplay.Content.MAP
        val guidance = BydNavigationOutputs.turnGuidanceNow()
        val d = guidance?.distanceMeters
        val guiding = guidance != null || CarPlayNavigationState.guiding
        // As on the HUD: 0 m before the first distance update is unknown, so it only keeps an open card.
        nearTurn = enabled && guiding && d != null && (if (nearTurn) d in 0..ZeekrHudSettings.AUTO_CARD_HIDE_METERS
            else d in 1..ZeekrHudSettings.AUTO_CARD_SHOW_METERS)
        // Only switch back what this class switched; with the feature off leave the cluster alone.
        val want = nearTurn
        if (!enabled && cardShown != true) return
        if (cardShown == want) return
        if (cardShown == null && !want) { cardShown = false; return }
        val url = if (want) CarPlayClusterDisplay.Content.TURN_CARD.url else CarPlayClusterDisplay.Content.MAP.url
        cardShown = want
        WheelKeyLog.note("Cluster: ${if (want) "turn card" else "map"}" + (d?.let { " (turn in $it m)" } ?: ""))
        ctl.showDashboardContent(url) { sent ->
            if (!sent) {
                Log.w(TAG, "cluster switch to $url not delivered")
                cardShown = null
            }
        }
    }

    private fun night(): Boolean {
        if (alwaysNight) return true
        val mode = ZeekrHudArMode.value(activity, FUNCTION_DIM_THEME) ?: return true
        return mode == VALUE_DIM_NIGHT
    }

    companion object {
        @Volatile private var live: ZeekrClusterAuto? = null
        private const val TAG = "Zeekr-Cluster"
        private const val FUNCTION_DIM_THEME = 687998464
        private const val VALUE_DIM_NIGHT = 538247426

        /**
         * The stock list of models whose cluster map is always dark, by vehicle type: every model except the
         * EF family and DC1E8155, which follow the car's cluster theme.
         */
        internal fun alwaysNightModel(vehicleType: String?): Boolean {
            val type = vehicleType?.trim()?.uppercase().orEmpty()
            if (type.isEmpty()) return true
            return !(type.startsWith("EF") || type.startsWith("DC1E8155"))
        }
    }
}
