/*
 * ZeePlay — Zeekr DIM projection status. GPLv3 (see LICENSE).
 *
 * The stock navigation (com.zeekr.automap, ProjectionStatusCommunicator) tells the car's cluster/HUD
 * controller what it projects through ECARX DimInteraction.dimProjectionScreenRequest(IProjectScreenInfo):
 * the action (2 = projecting on the cluster, 65282 = projecting on the HUD; also 3/65283 stop, 4 recovery)
 * and the item, 1 while its junction ("cross") image is shown and 0 otherwise. No position or size is sent:
 * the car picks the visible part of the one full-panel picture itself.
 *
 * ZeePlay sends the same "projecting, junction view shown or not" when it switches the cluster or the HUD
 * between the CarPlay map and the CarPlay turn card. It never sends stop or recovery, which belong to the
 * stock navigation's own presentation. Reflection only: without the ECARX API nothing is sent.
 */
package com.shilapi.xcertplay

import android.content.Context
import java.lang.reflect.Proxy

internal object ZeekrDimProjection {
    const val ACTION_CLUSTER = 2
    const val ACTION_HUD = 65282

    @Volatile private var dim: Any? = null
    @Volatile private var unavailable = false
    @Volatile private var callback: Any? = null

    /**
     * What the car last said about navigation on the HUD, as the stock navigation reads it
     * (ProjectionStatusCommunicator.onProjectionScreenStateChange): 65281/65282 allowed, other HUD states
     * (65280 reject, 65283 force stop) not; null until the car has said anything. The car's "HUD navigation
     * info" setting drives it.
     */
    @Volatile var hudAllowed: Boolean? = null
        private set

    /** ICarFunction SETTING_FUNC_HUD_DISPLAY_NAVI: the car's "HUD navigation info" switch (1 on, 0 off). */
    const val FUNCTION_HUD_DISPLAY_NAVI = 654508800

    /**
     * Whether the car lets navigation onto the HUD now, like the stock navigation's isHUDNaviEnable():
     * the car's answer on the projection callback when it said no, otherwise its "HUD navigation info"
     * setting, read directly (the callback only reports changes, so it says nothing at start).
     * null: neither is known.
     */
    fun hudPermitted(context: Context): Boolean? {
        if (hudAllowed == false) return false
        val setting = ZeekrHudArMode.value(context, FUNCTION_HUD_DISPLAY_NAVI)
        noteSetting(setting)
        return when (setting) {
            1 -> true
            0 -> false
            else -> hudAllowed
        }
    }

    @Volatile private var lastSetting: Int? = Int.MIN_VALUE
    private fun noteSetting(value: Int?) {
        if (value == lastSetting) return
        lastSetting = value
        WheelKeyLog.note("DIM projection: car HUD navigation setting f$FUNCTION_HUD_DISPLAY_NAVI=$value")
    }

    /** The same for the cluster map: states 1/2 projecting, 0/3 not; null until known. */
    @Volatile var clusterAllowed: Boolean? = null
        private set

    /** Register for the car's projection states (once; reflection, nothing without the ECARX API). */
    fun watch(context: Context) {
        if (unavailable || callback != null) return
        runCatching {
            val instance = dimInstance(context) ?: return
            val cbCls = Class.forName("com.ecarx.xui.adaptapi.diminteraction.DimInteraction\$IDimProjectionScreenCallback")
            val cb = Proxy.newProxyInstance(cbCls.classLoader, arrayOf(cbCls)) { proxy, method, args ->
                when (method.name) {
                    "onProjectionScreenStateChange" -> { onState((args?.getOrNull(0) as? Int) ?: -1); null }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "ZeePlayProjectionStateWatcher"
                    else -> null
                }
            }
            val ok = instance.javaClass.getMethod("registerProjectionScreenEventCallback", cbCls).invoke(instance, cb)
            callback = cb
            WheelKeyLog.note("DIM projection: watching car states (registered=$ok)")
        }.onFailure { if (it is ClassNotFoundException || it is NoSuchMethodException) unavailable = true }
    }

    private fun onState(state: Int) {
        when (state) {
            1, 2 -> clusterAllowed = true
            0, 3 -> clusterAllowed = false
            HUD_IDLE, HUD_IN_PROGRESS -> hudAllowed = true
            HUD_REJECT, HUD_FORCE_STOP -> hudAllowed = false
        }
        WheelKeyLog.note("DIM projection: car state $state (hud=$hudAllowed cluster=$clusterAllowed)")
    }

    private fun dimInstance(context: Context): Any? = dim ?: Class.forName("com.ecarx.xui.adaptapi.diminteraction.DimInteraction")
        .getMethod("create", Context::class.java).invoke(null, context.applicationContext)?.also { dim = it }

    private const val HUD_REJECT = 65280
    private const val HUD_IDLE = 65281
    private const val HUD_IN_PROGRESS = 65282
    private const val HUD_FORCE_STOP = 65283

    /** Report projecting with ([crossShown]) or without the junction view; true when the call went out. */
    fun notify(context: Context, action: Int, crossShown: Boolean): Boolean {
        if (unavailable) return false
        return runCatching {
            val instance = dimInstance(context) ?: return false
            val infoCls = Class.forName("com.ecarx.xui.adaptapi.diminteraction.DimInteraction\$IProjectScreenInfo")
            val item = if (crossShown) 1 else 0
            val info = Proxy.newProxyInstance(infoCls.classLoader, arrayOf(infoCls)) { proxy, method, args ->
                when (method.name) {
                    "getAction" -> action
                    "getItem" -> item
                    "getX", "getY", "getWidth", "getHeight" -> 0
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === args?.getOrNull(0)
                    "toString" -> "ZeePlayProjectScreenInfo(action=$action, item=$item)"
                    else -> null
                }
            }
            instance.javaClass.getMethod("dimProjectionScreenRequest", infoCls).invoke(instance, info)
            WheelKeyLog.note("DIM projection: action=$action cross=$item")
            true
        }.getOrElse {
            if (it is ClassNotFoundException || it is NoSuchMethodException) unavailable = true
            false
        }
    }
}
