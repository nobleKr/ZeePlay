package com.shilapi.xcertplay.hud

/** Next-turn instruction for the dashboard overlay. Icons use the AMap NEW_ICON vocabulary. */
data class ClusterTurnGuidance(
    val icon: Int,
    val roundaboutExit: Int,
    val distanceMeters: Int,
    val road: String,
    /** Route-level arrival/duration/distance for the info strip below the card. */
    val arrivalEpochSeconds: Long? = null,
    val remainingSeconds: Long? = null,
    val remainingMeters: Long? = null,
    /** The iPhone's maneuver type (iAP2 RouteGuidanceManeuverType), -1 when unknown; for diagnostics. */
    val appleType: Int = -1,
    /** The maneuver's raw 0x5202 parameters, for diagnostics. */
    val raw: String = "",
    /** The turn after this one in the vocabulary of [icon], or -1 when the iPhone named none, and its road. */
    val secondIcon: Int = -1,
    val secondRoad: String = "",
) {
    companion object {
        internal fun from(frame: BydClusterFrame): ClusterTurnGuidance {
            return ClusterTurnGuidance(frame.icon, frame.roundaboutExit, frame.distanceMeters, frame.road)
        }
    }
}
