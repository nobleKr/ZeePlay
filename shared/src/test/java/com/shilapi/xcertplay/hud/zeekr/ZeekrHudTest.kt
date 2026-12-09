package com.shilapi.xcertplay.hud.zeekr

import org.junit.Assert.assertEquals
import org.junit.Test

class ZeekrHudTest {
    @Test fun turnIdPassthroughPlus100() {
        assertEquals(102, ZeekrHudTurnId.from(2, 0))   // 1..20 -> +100
        assertEquals(141, ZeekrHudTurnId.from(21, 0))
        assertEquals(146, ZeekrHudTurnId.from(28, 0))
    }
    @Test fun turnIdForks() {
        assertEquals(147, ZeekrHudTurnId.from(5, 0, fork = -1))
        assertEquals(148, ZeekrHudTurnId.from(5, 0, fork = 1))
    }
    @Test fun turnIdRoundaboutExit() {
        assertEquals(133, ZeekrHudTurnId.from(17, 3))  // 130 + exit
    }

    @Test fun guidanceCarriesAmapExtras() {
        val g = ZeekrHudGuidance(icon = 12, roundaboutExit = 2, distanceMeters = 350,
            road = "Main St", routeRemainingMeters = 5000, routeRemainingSeconds = 600)
        val msgs = ZeekrHudMessage.guidance(g, includeState = true)
        assertEquals(2, msgs.size)
        assertEquals(ZeekrHudMessage.KEY_STATE, msgs[0].keyType)
        assertEquals(ZeekrHudMessage.STATE_GUIDING, msgs[0].extras["EXTRA_STATE"])
        val turn = msgs[1]
        assertEquals(ZeekrHudMessage.KEY_GUIDANCE, turn.keyType)
        assertEquals(12, turn.extras["NEW_ICON"])
        assertEquals(2, turn.extras["ROUNG_ABOUT_NUM"])
        assertEquals(350, turn.extras["SEG_REMAIN_DIS"])
        assertEquals("Main St", turn.extras["NEXT_ROAD_NAME"])
        assertEquals(600, turn.extras["ROUTE_REMAIN_TIME"])
    }

    @Test fun guidanceWithoutStateIsSingle() {
        assertEquals(1, ZeekrHudMessage.guidance(
            ZeekrHudGuidance(1, 0, 10, "x"), includeState = false).size)
    }

    @Test fun endedResetsFields() {
        val m = ZeekrHudMessage.ended().single()
        assertEquals(ZeekrHudMessage.STATE_ENDED, m.extras["EXTRA_STATE"])
        assertEquals(-1, m.extras["NEW_ICON"])
        assertEquals("", m.extras["NEXT_ROAD_NAME"])
    }

    @Test fun receiversAreTheNavHudSurfaces() {
        val r = ZeekrHudMessage.RECEIVER_PACKAGES
        assertEquals(true, r.contains("com.zeekr.hud"))
        assertEquals(true, r.contains("com.zeekr.automap"))
        assertEquals(true, r.contains("com.ecarx.navi"))
    }

    @org.junit.Test fun ourManeuversAreSentInTheAmapVocabularyNotMirrored() {
        // BydManeuverCodes LEFT = 1, RIGHT = 2; AMap 2 = left, 3 = right; ECARX 102 left, 103 right.
        assertEquals(2, ZeekrHudTurnId.amapIcon(1))
        assertEquals(3, ZeekrHudTurnId.amapIcon(2))
        assertEquals(102, ZeekrHudTurnId.from(ZeekrHudTurnId.amapIcon(1), 0))
        assertEquals(103, ZeekrHudTurnId.from(ZeekrHudTurnId.amapIcon(2), 0))
        assertEquals(106, ZeekrHudTurnId.from(ZeekrHudTurnId.amapIcon(7), 0))   // sharp left
        assertEquals(123, ZeekrHudTurnId.from(ZeekrHudTurnId.amapIcon(27), 3))  // right-hand roundabout exit 3
        assertEquals(133, ZeekrHudTurnId.from(ZeekrHudTurnId.amapIcon(37), 3))  // left-hand roundabout exit 3
    }

    @org.junit.Test fun turnSideSwapsOnlyLeftAndRight() {
        assertEquals(2, ZeekrTurnSide.mirror(1))
        assertEquals(1, ZeekrTurnSide.mirror(2))
        assertEquals(8, ZeekrTurnSide.mirror(7))
        assertEquals(11, ZeekrTurnSide.mirror(11))   // straight
        assertEquals(27, ZeekrTurnSide.mirror(27))   // roundabout exit
    }
}
