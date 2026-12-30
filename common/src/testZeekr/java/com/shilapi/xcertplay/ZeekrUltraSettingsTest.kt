package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.UltraFailureLatch
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ZeekrUltraSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @After fun reset() {
        ZeekrUltraSettings.setEnabled(context, false)
        UltraFailureLatch.clear()
    }

    @Test fun climateControlNeedsTheDataAndIsTakenBackWithIt() {
        assertFalse(ZeekrUltraSettings.enabled(context))
        ZeekrUltraSettings.setClimateControl(context, true)
        ZeekrUltraSettings.setEnabled(context, true)
        assertFalse(ZeekrUltraSettings.climateControl(context))
        ZeekrUltraSettings.setClimateControl(context, true)
        assertTrue(ZeekrUltraSettings.climateControl(context))
        ZeekrUltraSettings.setEnabled(context, false)
        ZeekrUltraSettings.setEnabled(context, true)
        assertFalse(ZeekrUltraSettings.climateControl(context))
    }

    @Test fun twoSessionsThatEndEarlyTurnItOffAndTheSwitchTriesAgain() {
        assertFalse(UltraFailureLatch.sessionEnded(3_000))
        assertFalse(UltraFailureLatch.sessionEnded(60_000)) // one that lasted starts the count again
        assertFalse(UltraFailureLatch.sessionEnded(3_000))
        assertTrue(UltraFailureLatch.sessionEnded(3_000))
        assertTrue(UltraFailureLatch.latched)
        ZeekrUltraSettings.setEnabled(context, true)
        assertFalse(UltraFailureLatch.latched)
    }
}
