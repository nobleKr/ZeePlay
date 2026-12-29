package com.shilapi.xcertplay

import android.content.Context

/** Defaults preserve existing Zeekr media behavior; changes apply to the next session. */
internal object ZeekrInteractionSettings {
    private fun preferences(context: Context) = context.getSharedPreferences("zeekr_interaction", Context.MODE_PRIVATE)
    fun mediaEnabled(context: Context) = preferences(context).getBoolean("media_enabled", true)
    fun autoSelect(context: Context) = preferences(context).getBoolean("auto_select", true)
    fun controlsEnabled(context: Context) = preferences(context).getBoolean("controls_enabled", true)
    fun hudEnabled(context: Context) = preferences(context).getBoolean("hud_enabled", true)
    /** The lanes before a turn on the cluster, where the iPhone sends them. */
    fun clusterLanes(context: Context) = preferences(context).getBoolean("cluster_lanes", true)
    fun setClusterLanes(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean("cluster_lanes", enabled).apply() }
    /**
     * Also report the navigation's state as the stock one does. The car's driver assistance gets the same message,
     * though there is no route of the car's own behind it, so a driver can turn it off.
     */
    fun navigationState(context: Context) = preferences(context).getBoolean("navigation_state", true)
    fun setNavigationState(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean("navigation_state", enabled).apply() }
    fun setMediaEnabled(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean("media_enabled", enabled).apply() }
    fun setAutoSelect(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean("auto_select", enabled).apply() }
    fun setControlsEnabled(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean("controls_enabled", enabled).apply() }
    fun setHudEnabled(context: Context, enabled: Boolean) { preferences(context).edit().putBoolean("hud_enabled", enabled).apply() }
    /**
     * Place the cluster map where the stock navigation shows its own (the model's cluster window, see
     * ZeekrClusterPreset) instead of the manual marker position. On by default.
     */
    fun clusterStockLayout(context: Context) = preferences(context).getBoolean("cluster_stock_layout", true)
    fun setClusterStockLayout(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean("cluster_stock_layout", enabled).apply()
    }
    /**
     * With the CarPlay map on the cluster: switch it to the CarPlay turn card near a manoeuvre and back,
     * as the stock navigation opens its junction view (ZeekrClusterAuto). Off by default.
     */
    /**
     * Which cluster layout the car shows the navigation map in: [CLUSTER_LAYOUT_SIDE] (the map on the right,
     * the stock layout) or [CLUSTER_LAYOUT_CENTER] (the large map in the middle, the stock "navi theme"), or
     * [CLUSTER_LAYOUT_AUTO] (the default): the layout the driver chose in the car, read as the stock
     * navigation reads it (ICarFunction 688001280, 1 = centre). Applied live by moving
     * the cluster stream (ZeekrClusterAuto). Measured on the 001 with [CLUSTER_LAYOUT_GRID].
     */
    const val CLUSTER_LAYOUT_AUTO = 0
    const val CLUSTER_LAYOUT_SIDE = 1
    const val CLUSTER_LAYOUT_CENTER = 2
    /** No shift, with a calibration grid over the cluster (ZeekrClusterGridView), for photos. */
    const val CLUSTER_LAYOUT_GRID = 3
    fun clusterLayout(context: Context) =
        when (val v = preferences(context).getInt("cluster_layout_mode", CLUSTER_LAYOUT_AUTO)) {
            CLUSTER_LAYOUT_SIDE, CLUSTER_LAYOUT_CENTER, CLUSTER_LAYOUT_GRID -> v
            else -> CLUSTER_LAYOUT_AUTO
        }
    fun setClusterLayout(context: Context, layout: Int) {
        preferences(context).edit().putInt("cluster_layout_mode", layout).apply()
    }
}
