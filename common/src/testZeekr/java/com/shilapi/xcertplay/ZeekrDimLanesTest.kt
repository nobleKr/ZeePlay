package com.shilapi.xcertplay

import com.shilapi.xcertplay.iap2.message.LaneGuidanceLane
import org.junit.Assert.assertEquals
import org.junit.Test

class ZeekrDimLanesTest {
    private fun lane(index: Int, angle: Int, highlight: Int? = null, status: Int = 0) = LaneGuidanceLane(index, status, angle, highlight)

    @Test fun theStripCapturedInTheCar() {
        // Left, ahead, and ahead or right with the right one recommended (Iap2LaneGuidanceTest).
        assertEquals(listOf(1, 0, 33), ZeekrDimLanes.pictures(listOf(lane(0, -90), lane(1, 0), lane(2, 0, 90, status = 2))))
    }

    @Test fun aRecommendedLaneWithOneArrow() {
        assertEquals(listOf(16, 0), ZeekrDimLanes.pictures(listOf(lane(0, -45, status = 2), lane(1, 0))))
        assertEquals(listOf(4), ZeekrDimLanes.pictures(listOf(lane(0, 0, 90))))
    }

    @Test fun oneUnknownLaneHidesThemAll() {
        assertEquals(emptyList<Int>(), ZeekrDimLanes.pictures(listOf(lane(0, 0), lane(1, 180))))
        assertEquals(emptyList<Int>(), ZeekrDimLanes.pictures(listOf(lane(0, 0), lane(2, 0))))
        assertEquals(emptyList<Int>(), ZeekrDimLanes.pictures(List(9) { lane(it, 0) }))
        assertEquals(emptyList<Int>(), ZeekrDimLanes.pictures(emptyList()))
    }
}
