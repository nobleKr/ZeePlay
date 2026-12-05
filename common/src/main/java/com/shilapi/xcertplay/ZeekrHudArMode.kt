/*
 * ZeePlay — Zeekr AR-HUD mode. GPLv3 (see LICENSE).
 *
 * Whether the car's windshield HUD is in AR mode, read the way the stock navigation reads it
 * (DynamicStyleUtil.isHudARMode): ECARX ICarFunction function 654443008, value 2 for AR. The stock
 * navigation then moves its HUD map to the AR window and car position (ZeekrHudPreset.arMap / arCar).
 * The junction window also follows the SR mode (DynamicStyleUtil.isHudSRMode: 655362304, value 1) and the
 * junction side (getHudSRVStatus: 671622144, 1 right, 2 left); see ZeekrHudPreset.crossWindow.
 * Reflection only, so standard builds and cars without the ECARX API simply read "not AR".
 */
package com.shilapi.xcertplay

import android.content.Context

internal object ZeekrHudArMode {
    private const val FUNCTION_HUD_AR_MODE = 654443008
    private const val VALUE_AR = 2
    private const val FUNCTION_HUD_SR_MODE = 655362304
    private const val FUNCTION_HUD_SRV_STATUS = 671622144

    /** The HUD states the stock navigation places its windows by. */
    data class State(val ar: Boolean, val sr: Boolean, val side: Int) {
        override fun toString() = buildString {
            if (ar) append("AR") else if (sr) append("SR") else append("normal")
            if (side != 0) append(if (side == 2) ", left" else ", right")
        }
    }

    @Volatile private var carFunction: Any? = null
    @Volatile private var unavailable = false

    /** True while the HUD is in AR mode; false when it is not, or when the car API cannot be read. */
    fun active(context: Context): Boolean = read(context, FUNCTION_HUD_AR_MODE) == VALUE_AR

    /** AR, SR and junction side together; all "off" when the car API cannot be read. */
    fun state(context: Context): State = State(
        ar = read(context, FUNCTION_HUD_AR_MODE) == VALUE_AR,
        sr = read(context, FUNCTION_HUD_SR_MODE) == 1,
        side = read(context, FUNCTION_HUD_SRV_STATUS).takeIf { it == 1 || it == 2 } ?: 0,
    )

    /** Any ECARX ICarFunction value, null when the car API cannot be read (see [ZeekrClusterAuto]). */
    fun value(context: Context, id: Int): Int? = read(context, id)

    private fun read(context: Context, id: Int): Int? {
        if (unavailable) return null
        val function = carFunction ?: resolve(context) ?: return null
        return runCatching {
            Class.forName("com.ecarx.xui.adaptapi.car.base.ICarFunction")
                .getMethod("getFunctionValue", Int::class.javaPrimitiveType)
                .invoke(function, id) as? Int
        }.getOrNull()
    }

    // One attempt: without the ECARX API (standard builds, other cars) the answer stays "not AR".
    private fun resolve(context: Context): Any? = runCatching {
        val carCls = Class.forName("com.ecarx.xui.adaptapi.car.Car")
        val car = carCls.getMethod("create", Context::class.java).invoke(null, context.applicationContext)
            ?: return@runCatching null
        // As ZeekrEcarxGuidanceStatus resolves it on the car.
        car.javaClass.getMethod("getICarFunction").invoke(car)
    }.getOrNull().also { if (it == null) unavailable = true else carFunction = it }
}
