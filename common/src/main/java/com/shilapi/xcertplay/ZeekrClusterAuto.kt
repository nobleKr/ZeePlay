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
    private val shift: (Int, Int, Boolean, ZeekrClusterPreset?) -> Unit = { _, _, _, _ -> },
) {
    private var lastShift: Pair<Int, Int>? = null
    private var lastSignals: String? = null
    private var signalTicks = 0
    private var stockLogged = false
    private val preset: ZeekrClusterPreset? by lazy {
        val display = ClusterMapPresentation.findDisplay(activity) ?: return@lazy null
        val size = ClusterMapPresentation.sizeOf(display)
        ZeekrClusterPreset.select(size.x, size.y)
    }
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
        lastShift = null
        lastSignals = null
    }

    private fun tick() {
        applyLayout()
        if (signalTicks++ % 7 == 0) logLayoutSignals()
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
        // As the stock navigation: tell the car whether its junction view is up, so the cluster can show it.
        // Not in the centre layout: there the car then also opens the part of the panel right of the centre
        // window (the stock navi-theme junction area), which our moved stream does not cover.
        ZeekrDimProjection.notify(activity, ZeekrDimProjection.ACTION_CLUSTER, want && !isCentre())
        WheelKeyLog.note("Cluster: ${if (want) "turn card" else "map"}" + (d?.let { " (turn in $it m)" } ?: ""))
        ctl.showDashboardContent(url) { sent ->
            if (!sent) {
                Log.w(TAG, "cluster switch to $url not delivered")
                cardShown = null
            }
        }
    }

    /** The centre layout: move the stream so the car and the junction area land in the centre window. */
    private fun applyLayout() {
        val p = preset
        val centre = isCentre()
        val next = if (p != null && centre && ZeekrInteractionSettings.clusterStockLayout(activity)) p.centerShift() else 0 to 0
        if (next != lastShift) {
            lastShift = next
            WheelKeyLog.note("Cluster: layout " + (if (next == 0 to 0) "side" else "centre, stream moved ${next.first},${next.second}"))
        }
        val grid = ZeekrInteractionSettings.clusterLayout(activity) == ZeekrInteractionSettings.CLUSTER_LAYOUT_GRID
        // Re-sent each tick (a no-op when unchanged) so a recreated cluster presentation gets it too.
        shift(next.first, next.second, grid, p)
    }

    private fun isCentre(): Boolean = when (ZeekrInteractionSettings.clusterLayout(activity)) {
        ZeekrInteractionSettings.CLUSTER_LAYOUT_CENTER -> true
        ZeekrInteractionSettings.CLUSTER_LAYOUT_AUTO -> carLayoutIsCentre()
        else -> false
    }

    /**
     * The cluster layout the driver chose in the car, read as the stock navigation (V1230
     * DynamicStyleUtil.dimIsNaviTheme) reads it: SETTING_FUNC_THEME_DIM_DISPLAY 688001280 == 1 is the
     * "navi theme", the large map in the centre; 2 is the card layout (the map on the side while the
     * navigation card is chosen); others show no map. Unreadable: the side layout.
     */
    private fun carLayoutIsCentre(): Boolean = ZeekrHudArMode.value(activity, FUNCTION_DIM_THEME_DISPLAY) == DIM_THEME_NAVI

    /**
     * Logs, on change, the car values that may tell the cluster layout (side or centre map), to find which
     * one follows the driver's choice: the DIM theme/display settings and the DIM display cards.
     */
    private fun logLayoutSignals() {
        if (!stockLogged) {
            stockLogged = true
            // Which stock navigation the car runs, to compare with the build the presets were taken from
            // (com.zeekr.automap ZMAP0ACNRE0407V215).
            val pm = activity.packageManager
            val maps = STOCK_NAVIGATION_PACKAGES.joinToString(", ") { name ->
                @Suppress("DEPRECATION")
                val info = runCatching { pm.getPackageInfo(name, 0) }.getOrNull()
                if (info == null) "$name absent" else "$name ${info.versionName} (${info.versionCode})"
            }
            WheelKeyLog.note("Stock navigation: $maps")
        }
        val values = LAYOUT_SIGNAL_FUNCTIONS.joinToString(" ") { id -> "f$id=${ZeekrHudArMode.value(activity, id)}" }
        val cards = runCatching {
            val dim = Class.forName("com.ecarx.xui.adaptapi.diminteraction.DimInteraction")
                .getMethod("create", android.content.Context::class.java).invoke(null, activity.applicationContext)
            val items = dim?.javaClass?.getMethod("getDimDisplayCardItem")?.invoke(dim) as? List<*>
            items?.joinToString(",", "[", "]") { item ->
                val type = item?.javaClass?.getMethod("getType")?.invoke(item)
                val actions = (item?.javaClass?.getMethod("getActions")?.invoke(item) as? IntArray)?.joinToString("/")
                "$type:$actions"
            } ?: "null"
        }.getOrElse { "n/a" }
        // The car setting the stock navigation watches for "navigation on the HUD" (DC1E8155 path).
        val hudNavi = runCatching {
            android.provider.Settings.System.getString(activity.contentResolver, "key_car_settings_hud_navigation")
        }.getOrNull()
        val line = "$values cards=$cards hudNavi=$hudNavi"
        if (line != lastSignals) {
            lastSignals = line
            WheelKeyLog.note("Cluster layout signals: $line")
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
        private const val FUNCTION_DIM_THEME_DISPLAY = 688001280
        private const val DIM_THEME_NAVI = 1
        /** SETTING_FUNC_THEME_DIM_DISPLAY, SETTING_FUNC_DIT_DIM_THEME_SETTING(_DISP), DIM theme. */
        /** Stock navigation packages seen in com.zeekr.automap (also listed in the manifest's <queries>). */
        private val STOCK_NAVIGATION_PACKAGES =
            listOf("com.zeekr.automap", "com.zeekr.naviservice", "com.zeekr.sr.map", "com.zeekr.commute.map")
        private val LAYOUT_SIGNAL_FUNCTIONS = intArrayOf(688001280, 688001024, 687998976, 687999232, 687998464)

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
