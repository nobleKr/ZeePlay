/*
 * ZeePlay — Zeekr instrument-cluster map presets. GPLv3 (see LICENSE).
 *
 * Where the car shows a navigation map on the instrument cluster, per Zeekr model, taken from the
 * stock navigation (com.zeekr.automap) for interoperability: its MultiCarCompat picks a per-model
 * DimParamsBean (cluster panel and map size), and the cluster map manager moves the car position with
 * setMapProjectionCenter. The visible part is not the map size: the stock map fills the panel and a mask
 * image leaves a window open. The windows below were measured from the transparent area of those masks;
 * the arrow points are the projection centres the stock navigation sets.
 *
 * ZeePlay gives the iPhone that window as the cluster stream's safe area, so Apple Maps keeps the map
 * content and the car inside the part of the panel the car shows. Where Apple Maps puts the car inside
 * the safe area is the iPhone's choice; [arrowXFraction]/[arrowYFraction] are the stock reference only.
 */
package com.shilapi.xcertplay.hud.zeekr

import com.shilapi.xcertplay.airplay.AirPlayInsets
import kotlin.math.abs
import kotlin.math.roundToInt

data class ZeekrClusterPreset(
    val name: String,
    val panelWidth: Int,
    val panelHeight: Int,
    /** The visible map window on the panel, in panel pixels (right/bottom exclusive). */
    val windowLeft: Int,
    val windowTop: Int,
    val windowRight: Int,
    val windowBottom: Int,
    /** Where the stock navigation puts the car, as a fraction of the panel. */
    val arrowXFraction: Double,
    val arrowYFraction: Double,
) {
    /** The window as insets of a stream of [streamWidth] x [streamHeight] that shows the whole panel. */
    fun safeArea(streamWidth: Int, streamHeight: Int): AirPlayInsets {
        val sx = streamWidth.toDouble() / panelWidth
        val sy = streamHeight.toDouble() / panelHeight
        return AirPlayInsets(
            top = (windowTop * sy).roundToInt(),
            bottom = ((panelHeight - windowBottom) * sy).roundToInt(),
            left = (windowLeft * sx).roundToInt(),
            right = ((panelWidth - windowRight) * sx).roundToInt(),
        )
    }

    /** Whether a measured panel has this preset's shape (±5 % in each direction). */
    fun fits(width: Int, height: Int): Boolean =
        width > 0 && height > 0 &&
            abs(width - panelWidth) <= panelWidth * 0.05 && abs(height - panelHeight) <= panelHeight * 0.05

    fun describe(): String =
        "$name ${panelWidth}x$panelHeight window $windowLeft..$windowRight x $windowTop..$windowBottom " +
            "stockArrow=${"%.1f".format(arrowXFraction * 100)}%,${"%.1f".format(arrowYFraction * 100)}%"

    companion object {
        /**
         * 2560 x 536 cluster: DefaultCarParamImpl, which DC1E (001), CX1E, CM2E, CC1E/CS1E and the models
         * without their own class use for the cluster. Mask dim_map_mask_*_s8295; projection centre
         * 0.78125 / 0.668 (the map is on the right of the cluster).
         */
        val WIDE = ZeekrClusterPreset("wide", 2560, 536, 1794, 161, 2206, 414, 0.78125, 0.668)

        /** 1920 x 720 cluster: EF4SCarParamImpl (EF models). Mask dim_map_mask_*_ef4s; centre 0.83645 / 0.601. */
        val EF = ZeekrClusterPreset("EF", 1920, 720, 1408, 233, 1803, 467, 0.83645, 0.601)

        /**
         * 1920 x 480 cluster: BX1ECarParamImpl. A 456 x 280 map 54 px from the right and 70 px from the bottom
         * with a transparent mask, so the whole map rectangle is the window. The car sits at the stock
         * centre 0.78125 / 0.668 of that map.
         */
        val BX1E = ZeekrClusterPreset("BX1E", 1920, 480, 1410, 130, 1866, 410,
            (1410 + 456 * 0.78125) / 1920, (130 + 280 * 0.668) / 480)

        val all = listOf(WIDE, EF, BX1E)

        /** The stock navigation's own choice by vehicle type (ECARX Device.getVehicleType()), or null. */
        fun forVehicleType(vehicleType: String?): ZeekrClusterPreset? {
            val type = vehicleType?.trim()?.uppercase().orEmpty()
            return when {
                type.isEmpty() -> null
                type.startsWith("EF") -> EF
                type.startsWith("BX1E") -> BX1E
                WIDE_TYPES.any { type.startsWith(it) } -> WIDE
                else -> null
            }
        }

        /**
         * The preset for this car: by vehicle type when its panel matches the measured one, else by the
         * measured panel alone; null keeps the manual marker placement.
         */
        fun select(vehicleType: String?, panelWidth: Int, panelHeight: Int): ZeekrClusterPreset? {
            forVehicleType(vehicleType)?.takeIf { it.fits(panelWidth, panelHeight) }?.let { return it }
            return all.firstOrNull { it.fits(panelWidth, panelHeight) }
        }

        private val WIDE_TYPES = listOf("DC1E", "CX1E", "CM2E", "CC1E", "CS1E", "EX1E", "EX1H", "DX1H", "02611L")

        /**
         * The car's vehicle type, read where ECARX's Device.getVehicleType() reads it. On the 001 it is
         * "DC1E-A2-BASE". Best effort: null when the property is not there or cannot be read.
         */
        fun readVehicleType(): String? = VEHICLE_TYPE_PROPERTIES.firstNotNullOfOrNull { key ->
            runCatching {
                Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                    .invoke(null, key) as? String
            }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        }

        private val VEHICLE_TYPE_PROPERTIES = listOf("persist.sys.vehicle", "persist.sys.vehiclecode")
    }
}
