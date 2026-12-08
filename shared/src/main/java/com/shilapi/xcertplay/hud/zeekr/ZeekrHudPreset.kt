/*
 * ZeePlay — Zeekr windshield HUD presets. GPLv3 (see LICENSE).
 *
 * Where the stock navigation (com.zeekr.automap) shows its HUD map, per Zeekr model, for interoperability.
 * Its MultiCarCompat picks a per-model HudParamsBean: the HUD display size, a map band (size and offset),
 * the car position (setMapProjectionCenter, one value for normal and one for AR-HUD), and mask images over
 * the band. Only the mask's open window is seen on the glass: a small map on the right of the band, and a
 * wider window for the junction ("cross") image near a turn. The windows below were measured from the
 * transparent area of those masks and are in HUD display pixels (right/bottom exclusive).
 *
 * ZeePlay shows the CarPlay map in [map] (or [arMap] while the car's HUD is in AR mode) and the CarPlay
 * turn card in [cross] / [arCross], and centres the map stream's safe area on [car] / [arCar].
 *
 * The junction window also follows two more HUD states, as the stock HudPresentation picks its cross mask:
 * the SR mode (ICarFunction 655362304 = 1) and the junction side (671622144: 1 right, 2 left). Right-only is
 * [srCross] (the map window widened), left-only is [leftCross], and in AR mode on the left [arLeftCross].
 * The map window does not change with them.
 */
package com.shilapi.xcertplay.hud.zeekr

import com.shilapi.xcertplay.airplay.AirPlayInsets
import kotlin.math.abs
import kotlin.math.roundToInt

data class ZeekrHudPreset(
    val name: String,
    val displayWidth: Int,
    val displayHeight: Int,
    val map: Rect,
    val cross: Rect,
    val car: Point,
    val arMap: Rect? = null,
    val arCross: Rect? = null,
    val arCar: Point? = null,
    val srCross: Rect? = null,
    val leftCross: Rect? = null,
    val arLeftCross: Rect? = null,
) {
    data class Rect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top

        /** This rectangle on a display of [w] x [h] instead of the preset's own size. */
        fun scaled(fromW: Int, fromH: Int, w: Int, h: Int): Rect {
            if (fromW == w && fromH == h) return this
            val sx = w.toDouble() / fromW
            val sy = h.toDouble() / fromH
            return Rect((left * sx).roundToInt(), (top * sy).roundToInt(), (right * sx).roundToInt(), (bottom * sy).roundToInt())
        }
    }

    data class Point(val x: Int, val y: Int)

    fun fits(width: Int, height: Int): Boolean =
        width > 0 && height > 0 &&
            abs(width - displayWidth) * 100 <= displayWidth * 3 && abs(height - displayHeight) * 100 <= displayHeight * 3

    fun mapWindow(ar: Boolean): Rect = if (ar) arMap ?: map else map
    /**
     * The junction window as the stock HudPresentation.onHUDARModeChanged picks its cross mask:
     * AR: left side -> arLeftCross, else arCross; SR: left side -> leftCross, else srCross;
     * neither: right side -> srCross, else the wide cross.
     */
    fun crossWindow(ar: Boolean, sr: Boolean = false, side: Int = SIDE_DEFAULT): Rect = when {
        ar -> (if (side == SIDE_LEFT) arLeftCross else null) ?: arCross ?: cross
        sr -> (if (side == SIDE_LEFT) leftCross else srCross) ?: cross
        side == SIDE_RIGHT -> srCross ?: cross
        else -> cross
    }
    fun carPoint(ar: Boolean): Point = if (ar) arCar ?: car else car

    /**
     * The map stream size for the normal map window: the window's shape, at least 224 px high so the iPhone
     * lays out a usable map (shown scaled down, as the stock HUD map with its half-size labels), rounded to 16.
     */
    fun mapStreamSize(): Pair<Int, Int> {
        val scale = maxOf(1.0, MIN_STREAM_HEIGHT.toDouble() / map.height)
        fun r16(v: Double) = ((v + 8) / 16).toInt() * 16
        return r16(map.width * scale) to r16(map.height * scale)
    }

    /**
     * The map stream's safe area: centred on the stock car position inside the map window, as large as the
     * window allows around it. Apple Maps keeps the car at the safe area's centre, so it lands where the
     * stock navigation puts its car.
     */
    fun mapSafeArea(streamWidth: Int, streamHeight: Int): AirPlayInsets {
        val w = map
        val c = car
        val halfW = minOf(c.x - w.left, w.right - c.x).coerceAtLeast(1)
        val halfH = minOf(c.y - w.top, w.bottom - c.y).coerceAtLeast(1)
        val sx = streamWidth.toDouble() / w.width
        val sy = streamHeight.toDouble() / w.height
        return AirPlayInsets(
            top = ((c.y - halfH - w.top) * sy).roundToInt().coerceAtLeast(0),
            bottom = ((w.bottom - c.y - halfH) * sy).roundToInt().coerceAtLeast(0),
            left = ((c.x - halfW - w.left) * sx).roundToInt().coerceAtLeast(0),
            right = ((w.right - c.x - halfW) * sx).roundToInt().coerceAtLeast(0),
        )
    }

    fun describe(): String = "$name ${displayWidth}x$displayHeight map ${map.left}..${map.right} x ${map.top}..${map.bottom} " +
        "car ${car.x},${car.y}" + (arMap?.let { " ar ${it.left}..${it.right} x ${it.top}..${it.bottom}" } ?: "")

    companion object {
        private const val MIN_STREAM_HEIGHT = 224
        const val SIDE_DEFAULT = 0
        const val SIDE_RIGHT = 1
        const val SIDE_LEFT = 2

        /** DefaultCarParamImpl: the 001 (DC1E-A2-BASE) and the models without their own class. Masks *_s8295. */
        val DEFAULT = ZeekrHudPreset("default", 1024, 576,
            map = Rect(667, 235, 857, 356), cross = Rect(157, 228, 857, 362), car = Point(771, 321),
            arMap = Rect(704, 264, 872, 367), arCross = Rect(698, 272, 878, 372), arCar = Point(788, 342),
            srCross = Rect(658, 228, 866, 362), leftCross = Rect(157, 228, 365, 362), arLeftCross = Rect(145, 273, 325, 371))

        /** CM2ECarParamImpl: the default band and masks (all variants) on an 800x478 display. */
        val CM2E = ZeekrHudPreset("CM2E", 800, 478,
            map = Rect(557, 253, 747, 374), cross = Rect(47, 246, 747, 380), car = Point(661, 339),
            arMap = Rect(594, 282, 762, 385), arCross = Rect(588, 290, 768, 390), arCar = Point(678, 360),
            srCross = Rect(548, 246, 756, 380), leftCross = Rect(47, 246, 255, 380), arLeftCross = Rect(35, 291, 215, 389))

        /** CCCSA1CarParamImpl (CC1E / CS1E-A1). Masks *_cc1e. */
        val CC1E = ZeekrHudPreset("CC1E", 1280, 640,
            map = Rect(881, 229, 1174, 429), cross = Rect(107, 229, 1174, 433), car = Point(1027, 383),
            arMap = Rect(932, 273, 1182, 441), arCross = Rect(923, 293, 1191, 448), arCar = Point(1057, 400),
            srCross = Rect(866, 235, 1174, 433), leftCross = Rect(107, 235, 415, 433), arLeftCross = Rect(91, 293, 357, 447))

        /** CX1ECarParamImpl. Masks *_cx1e. */
        val CX1E = ZeekrHudPreset("CX1E", 1439, 479,
            map = Rect(953, 76, 1234, 271), cross = Rect(196, 76, 1234, 281), car = Point(1110, 234),
            arMap = Rect(997, 139, 1265, 294), arCross = Rect(1007, 120, 1255, 287), arCar = Point(1131, 243),
            srCross = Rect(940, 82, 1248, 280), leftCross = Rect(197, 82, 505, 280), arLeftCross = Rect(181, 139, 447, 293))

        /** DC1ECarParamImpl (vehicle type DC1E8155). Masks *_dc1e; no AR variant. */
        val DC1E8155 = ZeekrHudPreset("DC1E8155", 800, 480,
            map = Rect(565, 234, 779, 328), cross = Rect(65, 211, 779, 335), car = Point(683, 313))

        /** EF4SCarParamImpl. Masks *_ef4s. */
        val EF4S = ZeekrHudPreset("EF4S", 1280, 640,
            map = Rect(841, 281, 1078, 441), cross = Rect(190, 281, 1078, 449), car = Point(962, 397),
            arMap = Rect(880, 317, 1091, 454), arCross = Rect(872, 328, 1098, 460), arCar = Point(985, 411),
            srCross = Rect(829, 281, 1088, 448), leftCross = Rect(191, 281, 450, 448), arLeftCross = Rect(182, 329, 406, 459))

        /** BX1ECarParamImpl (vehicle type BX1E_CN). Masks *_bx1e; no AR variant. */
        val BX1E = ZeekrHudPreset("BX1E", 800, 480,
            map = Rect(559, 262, 748, 361), cross = Rect(79, 246, 748, 370), car = Point(653, 339))

        /**
         * EXCarParamImpl (stock navigation V1230; vehicle types EX1H, DX1H, DC1E-A3, the HMI 5.0 cars), single
         * lens HUD: a 1162 x 306 band at (59, 153), the car at 0.5 / 0.64 of it, and the HMI 5.0 masks
         * hud_map_mask_navi_theme / hud_map_cross_mask_navi_theme(_srv). No AR variant of its own.
         */
        val EX = ZeekrHudPreset("EX", 1280, 640,
            map = Rect(466, 235, 814, 378), cross = Rect(466, 184, 1211, 428), car = Point(640, 349),
            srCross = Rect(463, 184, 817, 428))

        /** EXCarParamImpl, dual-lens HUD (car config 158 = 128): a 1885 x 321 band at (17, 357), hud_double_* masks. */
        val EX_DUAL = ZeekrHudPreset("EX dual", 1920, 960,
            map = Rect(716, 428, 1204, 607), cross = Rect(716, 358, 1902, 677), car = Point(960, 562),
            srCross = Rect(729, 358, 1191, 677))

        val all = listOf(DEFAULT, CM2E, CC1E, CX1E, DC1E8155, EF4S, BX1E, EX, EX_DUAL)

        /**
         * The preset for this HUD display. Where several presets share a display size (800x478/480,
         * 1280x640) the vehicle type picks among them by the stock class name it carries; otherwise the
         * first, closest one.
         */
        fun select(vehicleType: String?, width: Int, height: Int): ZeekrHudPreset? {
            val fitting = all.filter { it.fits(width, height) }
            if (fitting.size <= 1) return fitting.firstOrNull()
            val type = vehicleType?.trim()?.uppercase().orEmpty()
            val byType = when {
                type.startsWith("BX1E") -> BX1E
                type.startsWith("DC1E8155") -> DC1E8155
                type.startsWith("CM2E") -> CM2E
                type.startsWith("CC1E") || type.startsWith("CS1E") -> CC1E
                type.startsWith("EX1H") || type.startsWith("DX1H") || type.startsWith("DC1E-A3") -> EX
                type.startsWith("EF") -> EF4S
                else -> null
            }
            return byType?.takeIf { it in fitting }
                ?: fitting.minByOrNull { abs(it.displayWidth - width) + abs(it.displayHeight - height) }
        }
    }
}
