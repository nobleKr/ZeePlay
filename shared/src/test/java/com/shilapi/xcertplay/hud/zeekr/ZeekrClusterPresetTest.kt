package com.shilapi.xcertplay.hud.zeekr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ZeekrClusterPresetTest {
    @Test fun the001UsesTheWideClusterWindowOnTheRight() {
        val preset = ZeekrClusterPreset.select("DC1E-A2-BASE", 2560, 536)
        assertSame(ZeekrClusterPreset.WIDE, preset)
        // The full panel as the stream: the safe area is the stock mask's window.
        val insets = preset!!.safeArea(2560, 536)
        assertEquals(1794, insets.left)
        assertEquals(2560 - 2206, insets.right)
        assertEquals(161, insets.top)
        assertEquals(536 - 414, insets.bottom)
        // The stock arrow (x 2000) is inside the window.
        assertEquals(2000.0, preset.arrowXFraction * 2560, 0.5)
    }

    @Test fun theWindowScalesWithTheStream() {
        // 83 % of 2560x536: 2136x448.
        val insets = ZeekrClusterPreset.WIDE.safeArea(2136, 448)
        assertEquals(Math.round(1794 * 2136.0 / 2560).toInt(), insets.left)
        assertEquals(Math.round(161 * 448.0 / 536).toInt(), insets.top)
    }

    @Test fun eachStockModelClassGetsItsPreset() {
        for (type in listOf("DC1E", "DC1E-FR", "CX1E-A1", "CS1E", "CC1E", "CM2E-A1", "EX1E")) {
            assertSame(type, ZeekrClusterPreset.WIDE, ZeekrClusterPreset.forVehicleType(type))
        }
        for (type in listOf("EF1E-A1", "EF1H", "EF1E-8155", "EF1E_4S")) {
            assertSame(type, ZeekrClusterPreset.EF, ZeekrClusterPreset.forVehicleType(type))
        }
        assertSame(ZeekrClusterPreset.BX1E, ZeekrClusterPreset.forVehicleType("BX1E_CN"))
        assertNull(ZeekrClusterPreset.forVehicleType(null))
        assertNull(ZeekrClusterPreset.forVehicleType("UNKNOWN"))
    }

    @Test fun theMeasuredPanelDecidesWhenTheTypeIsUnknownOrDoesNotMatch() {
        assertSame(ZeekrClusterPreset.EF, ZeekrClusterPreset.select(null, 1920, 720))
        assertSame(ZeekrClusterPreset.BX1E, ZeekrClusterPreset.select("", 1920, 480))
        // A type whose panel is not the one measured: the panel wins.
        assertSame(ZeekrClusterPreset.WIDE, ZeekrClusterPreset.select("EF1E-A1", 2560, 536))
        // No stock preset for this panel: manual placement.
        assertNull(ZeekrClusterPreset.select("DC1E", 1280, 720))
    }
}
