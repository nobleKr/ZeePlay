package com.shilapi.xcertplay

import com.shilapi.xcertplay.hud.ClusterTurnGuidance
import org.junit.Assert.assertEquals
import org.junit.Test

class ZeekrEcarxTurnIdTest {
    private fun turn(icon: Int, exit: Int = 0, second: Int = -1) = ClusterTurnGuidance(icon, exit, 100, "", secondIcon = second)

    @Test fun theSecondTurnIsTheRawIdAndMinusOneForNone() {
        assertEquals(3, ZeekrEcarxTurnId.second(turn(2, second = 3)))
        assertEquals(-1, ZeekrEcarxTurnId.second(turn(2)))
        assertEquals(-1, ZeekrEcarxTurnId.second(turn(2, second = 0)))
        assertEquals(0, ZeekrEcarxTurnId.tlaSecond(turn(2)))
    }

    @Test fun onlyRoundaboutsHaveAnExit() {
        assertEquals(3, ZeekrEcarxTurnId.tlaExit(turn(11, 3)))
        assertEquals(0, ZeekrEcarxTurnId.tlaExit(turn(2, 3)))
        assertEquals(0, ZeekrEcarxTurnId.tlaExit(turn(11, 19)))
    }
}
