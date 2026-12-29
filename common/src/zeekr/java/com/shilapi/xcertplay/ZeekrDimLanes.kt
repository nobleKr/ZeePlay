package com.shilapi.xcertplay

import com.shilapi.xcertplay.ZeekrDimLanes.Arrow.AHEAD
import com.shilapi.xcertplay.ZeekrDimLanes.Arrow.LEFT
import com.shilapi.xcertplay.ZeekrDimLanes.Arrow.LEFT_U_TURN
import com.shilapi.xcertplay.ZeekrDimLanes.Arrow.RIGHT
import com.shilapi.xcertplay.ZeekrDimLanes.Arrow.RIGHT_U_TURN
import com.shilapi.xcertplay.iap2.message.LaneGuidanceLane
import kotlin.math.abs

/**
 * The numbers of the cluster's own lane pictures (INaviInteraction.ILaneInfo.getLaneBackIconId), as the stock
 * navigation sends them (IconIdMapUtil.getLaneInfoId, V1230): one for every mix of arrows the car knows, and one
 * more for each arrow of it that can be the recommended one. When one lane has no picture, no lanes are shown at
 * all: a missing or wrong one would shift the others and could send the driver into the wrong lane.
 */
internal object ZeekrDimLanes {
    enum class Arrow { AHEAD, LEFT, RIGHT, LEFT_U_TURN, RIGHT_U_TURN }

    /** The stock navigation sends no more than this. */
    private const val MOST = 8

    private class Picture(val plain: Int, vararg recommended: Pair<Arrow, Int>) {
        val recommended = recommended.toMap()
    }

    private val PICTURES: Map<Set<Arrow>, Picture> = mapOf(
        setOf(AHEAD) to Picture(0, AHEAD to 15),
        setOf(LEFT) to Picture(1, LEFT to 16),
        setOf(AHEAD, LEFT) to Picture(2, AHEAD to 30, LEFT to 31),
        setOf(RIGHT) to Picture(3, RIGHT to 18),
        setOf(AHEAD, RIGHT) to Picture(4, AHEAD to 32, RIGHT to 33),
        setOf(LEFT_U_TURN) to Picture(5, LEFT_U_TURN to 20),
        setOf(LEFT, RIGHT) to Picture(6, LEFT to 34, RIGHT to 35),
        setOf(AHEAD, LEFT, RIGHT) to Picture(7, AHEAD to 36, LEFT to 37, RIGHT to 38),
        setOf(RIGHT_U_TURN) to Picture(8, RIGHT_U_TURN to 23),
        setOf(AHEAD, LEFT_U_TURN) to Picture(9, AHEAD to 39, LEFT_U_TURN to 40),
        setOf(AHEAD, RIGHT_U_TURN) to Picture(10, AHEAD to 41, RIGHT_U_TURN to 42),
        setOf(LEFT, LEFT_U_TURN) to Picture(11, LEFT to 43, LEFT_U_TURN to 44),
        setOf(RIGHT, RIGHT_U_TURN) to Picture(12, RIGHT to 45, RIGHT_U_TURN to 46),
        setOf(AHEAD, LEFT, LEFT_U_TURN) to Picture(49, AHEAD to 71, LEFT to 72, LEFT_U_TURN to 73),
        setOf(RIGHT, LEFT_U_TURN) to Picture(50, RIGHT to 74, LEFT_U_TURN to 75),
        setOf(LEFT, RIGHT, LEFT_U_TURN) to Picture(51, LEFT to 76, RIGHT to 77, LEFT_U_TURN to 78),
        setOf(AHEAD, RIGHT, LEFT_U_TURN) to Picture(52, AHEAD to 79, RIGHT to 80, LEFT_U_TURN to 81),
        setOf(LEFT, RIGHT_U_TURN) to Picture(53, LEFT to 82, RIGHT_U_TURN to 83),
    )

    /** The pictures from left to right, or an empty list when there are no lanes to show. */
    fun pictures(lanes: List<LaneGuidanceLane>): List<Int> {
        if (lanes.isEmpty() || lanes.size > MOST) return emptyList()
        // A lane the parser had to leave out would shift the ones after it.
        if (lanes.withIndex().any { (place, lane) -> lane.index != lanes[0].index + place }) return emptyList()
        return lanes.map { picture(it) ?: return emptyList() }
    }

    /** The iPhone names one arrow and, apart from it, the one to highlight; both are arrows of the lane. */
    private fun picture(lane: LaneGuidanceLane): Int? {
        val base = arrow(lane.angle) ?: return null
        val highlighted = lane.highlightAngle?.let { arrow(it) ?: return null }
        val picture = PICTURES[setOfNotNull(base, highlighted)] ?: return null
        return if (lane.recommended) picture.recommended[highlighted ?: base] else picture.plain
    }

    /**
     * Degrees, positive to the right. Only 0 and 90 were seen in a car; the limits between the car's three
     * arrows are a choice. U-turns are left out until a capture shows how the iPhone sends them.
     */
    internal fun arrow(angle: Int): Arrow? = when {
        abs(angle) <= 22 -> AHEAD
        abs(angle) > 150 -> null
        angle < 0 -> LEFT
        else -> RIGHT
    }
}
