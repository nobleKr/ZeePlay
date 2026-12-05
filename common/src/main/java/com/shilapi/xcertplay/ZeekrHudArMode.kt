/*
 * ZeePlay — Zeekr AR-HUD mode. GPLv3 (see LICENSE).
 *
 * Whether the car's windshield HUD is in AR mode, read the way the stock navigation reads it
 * (DynamicStyleUtil.isHudARMode): ECARX ICarFunction function 654443008, value 2 for AR. The stock
 * navigation then moves its HUD map to the AR window and car position (ZeekrHudPreset.arMap / arCar).
 * Reflection only, so standard builds and cars without the ECARX API simply read "not AR".
 */
package com.shilapi.xcertplay

import android.content.Context

internal object ZeekrHudArMode {
    private const val FUNCTION_HUD_AR_MODE = 654443008
    private const val VALUE_AR = 2

    @Volatile private var carFunction: Any? = null
    @Volatile private var unavailable = false

    /** True while the HUD is in AR mode; false when it is not, or when the car API cannot be read. */
    fun active(context: Context): Boolean {
        if (unavailable) return false
        val function = carFunction ?: resolve(context) ?: return false
        return runCatching {
            Class.forName("com.ecarx.xui.adaptapi.car.base.ICarFunction")
                .getMethod("getFunctionValue", Int::class.javaPrimitiveType)
                .invoke(function, FUNCTION_HUD_AR_MODE) as? Int == VALUE_AR
        }.getOrDefault(false)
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
