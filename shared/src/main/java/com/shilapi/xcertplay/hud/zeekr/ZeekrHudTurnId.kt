/*
 * DiPlay — Zeekr adaptation. GPLv3 (see LICENSE).
 * Apple/AMap maneuver icon -> Zeekr HUD turn id. Logic mirrors the engine
 * reference (ZeekrHudTurnId.from): roundabout exits, forks, 1..20 passthrough+100.
 */
package com.shilapi.xcertplay.hud.zeekr

object ZeekrHudTurnId {
    /**
     * Our maneuver ([com.shilapi.xcertplay.hud.BydManeuverCodes], LEFT = 1, RIGHT = 2, …) in the AMap
     * NEW_ICON vocabulary the Zeekr receivers and [from] expect (2 left, 3 right, 4/5 slight, 6/7 sharp,
     * 8 U-turn, 9 straight, 11/12 roundabout enter/exit, 17/18 the same for left-hand traffic,
     * 15 destination). The two vocabularies are one apart: passing ours unconverted turned a right turn into
     * AMap 2 (left) and showed the car's arrows mirrored.
     */
    fun amapIcon(byd: Int): Int = when (byd) {
        1 -> 2; 2 -> 3; 3 -> 4; 4 -> 5; 7 -> 6; 8 -> 7
        9, 10 -> 8; 11 -> 9; 13 -> 11
        24, in 25..34 -> 12
        in 35..44 -> 18
        48 -> 15
        else -> 0
    }

    fun from(icon: Int, roundaboutExit: Int, fork: Int = 0): Int {
        if (fork < 0) return 147
        if (fork > 0) return 148
        if (roundaboutExit in 1..10) {
            when (icon) {
                11, 12 -> return roundaboutExit + 120   // 121..130 (was a decompiler constant mix-up: 3600)
                17, 18 -> return roundaboutExit + 130
            }
        }
        if (icon in 1..20) return icon + 100
        return when (icon) {
            21 -> 141; 22 -> 142; 23 -> 193; 24 -> 143; 25 -> 144
            26 -> 145; 27 -> 194; 28 -> 146; 70 -> 148; 71 -> 147
            else -> 0
        }
    }
}
