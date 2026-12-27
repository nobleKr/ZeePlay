package com.shilapi.xcertplay

import com.shilapi.xcertplay.hud.ClusterTurnGuidance

/**
 * Maps the CarPlay maneuver to the codes the car's own TBT arrows read, the way the stock navigation
 * (com.zeekr.automap V1230) does it.
 *
 * [ClusterTurnGuidance.icon] is already in the AMap NEW_ICON vocabulary (BydClusterFrame: 2 left, 3 right,
 * 4/5 slight, 6/7 sharp, 8 U-turn, 9 straight, 11 roundabout, 12 leave roundabout, 15 destination,
 * 17/18 clockwise roundabout, 19 right-hand U-turn) with [ClusterTurnGuidance.roundaboutExit] the exit
 * number — the same codes the stock navigation gets from AMap. Earlier versions read it as the BYD/Gaode
 * vocabulary (1 left, 2 right, 11 straight, 13 roundabout), which swapped left and right, showed straight
 * as a U-turn and roundabouts as straight.
 */
internal object ZeekrEcarxTurnId {

    /**
     * DIM turn id (INavigationInfo.getNavigationTurnId): the stock IconIdMapUtil.getDimManeuverId().
     * AMap n -> 100 + n; with an exit number, roundabout 11/12 -> 120 + exit and clockwise 17/18 -> 130 + exit
     * (exits 1..10, the glyphs icon_cs_dim_*_121..140).
     */
    fun of(guidance: ClusterTurnGuidance): Int = dimManeuverId(guidance.icon, guidance.roundaboutExit)

    fun dimManeuverId(icon: Int, exit: Int): Int = when {
        exit in 1..10 && (icon == 11 || icon == 12) -> 120 + exit
        exit in 1..10 && (icon == 17 || icon == 18) -> 130 + exit
        icon in 0..20 -> 100 + icon
        else -> 100
    }

    /**
     * Windshield HUD TLA "TurnType" (IdtTLAMainAction.vFirstTurn): the stock navigation puts the AMap
     * maneuver id there unchanged (2 TurnLeft, 3 TurnRight, 4/5 Slight, 6/7 Hard, 8 UTurn, 9 Continue,
     * 11 EntryRing, 12 LeaveRing, 15 ArriveDestination, ...). The roundabout exit
     * number has a field of its own, see [tlaExit].
     */
    fun tla(guidance: ClusterTurnGuidance): Int = guidance.icon.takeIf { it in 0..20 } ?: 0

    /** IdtTLAMainAction.vCrossOutCntSeN: the stock navigation puts its ring exit count there; 0 for none. */
    fun tlaExit(guidance: ClusterTurnGuidance): Int =
        guidance.roundaboutExit.takeIf { it in 1..10 && guidance.icon in intArrayOf(11, 12, 17, 18) } ?: 0

    /** INavigationInfo.getSecondTurnId: the raw AMap id, without the 100 of [of]; -1 for none, as 0 is a real id. */
    fun second(guidance: ClusterTurnGuidance): Int = guidance.secondIcon.takeIf { it in 1..20 } ?: -1

    /** IdtTLAMainAction.vSecondTurn: the raw AMap id; 0 for none. */
    fun tlaSecond(guidance: ClusterTurnGuidance): Int = guidance.secondIcon.takeIf { it in 1..20 } ?: 0
}
