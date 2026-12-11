/*
 * ZeePlay — Zeekr turn side. GPLv3 (see LICENSE).
 *
 * NO LONGER USED: the "mirrored" arrows were ZeekrEcarxTurnId reading AMap codes as BYD codes (fixed there).
 * Kept only until it can be deleted together with its test.
 *
 * On the 001 the car's own turn arrows (HUD TBT, cluster) came out mirrored, left for right, with both
 * Google Maps and Apple Maps, while the codes ZeePlay sends match the stock navigation's (AMap 2 left,
 * 3 right; ECARX 102 left, 103 right). The CarPlay maneuver therefore reaches the Zeekr outputs with its
 * side swapped; this swaps it back before any Zeekr mapping. BYD outputs are not affected.
 */
package com.shilapi.xcertplay.hud.zeekr

object ZeekrTurnSide {
    /** Our maneuver code (BydManeuverCodes) with left and right exchanged; others unchanged. */
    fun mirror(byd: Int): Int = when (byd) {
        1 -> 2; 2 -> 1      // LEFT <-> RIGHT
        3 -> 4; 4 -> 3      // SLIGHT_LEFT <-> SLIGHT_RIGHT
        7 -> 8; 8 -> 7      // SHARP_LEFT <-> SHARP_RIGHT
        9 -> 10; 10 -> 9    // U_TURN_LEFT <-> U_TURN_RIGHT
        else -> byd
    }
}
