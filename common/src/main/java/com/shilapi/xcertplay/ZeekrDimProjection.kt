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

    /** Report projecting with ([crossShown]) or without the junction view; true when the call went out. */
    fun notify(context: Context, action: Int, crossShown: Boolean): Boolean {
        if (unavailable) return false
        return runCatching {
            val instance = dim ?: Class.forName("com.ecarx.xui.adaptapi.diminteraction.DimInteraction")
                .getMethod("create", Context::class.java).invoke(null, context.applicationContext)
                ?.also { dim = it } ?: return false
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
