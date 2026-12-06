package com.shilapi.xcertplay.hud.zeekr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ZeekrClusterPresetTest {
    @Test fun the001UsesTheWideClusterWindowOnTheRight() {
        val preset = ZeekrClusterPreset.select(2560, 536)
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

    @Test fun theMeasuredPanelPicksThePreset() {
        assertSame(ZeekrClusterPreset.WIDE, ZeekrClusterPreset.select(2560, 536))
        assertSame(ZeekrClusterPreset.EF, ZeekrClusterPreset.select(1920, 720))
        assertSame(ZeekrClusterPreset.BX1E, ZeekrClusterPreset.select(1920, 480))
        // Within 5 %: a trimmed panel still matches.
        assertSame(ZeekrClusterPreset.WIDE, ZeekrClusterPreset.select(2540, 530))
        // No stock preset for this panel: manual placement.
        assertNull(ZeekrClusterPreset.select(1280, 720))
    }

    @Test fun theMapSafeAreaIsCentredOnTheStockCarAndTheTurnCardUsesTheJunctionWindow() {
        val preset = ZeekrClusterPreset.WIDE
        val map = preset.safeArea(2560, 536, turnCard = false)
        // Centred on the stock car (2000, 358) inside the window 1794..2206 x 161..414.
        assertEquals(2000.0, (map.left + 2560 - map.right) / 2.0, 1.0)
        assertEquals(358.0, (map.top + 536 - map.bottom) / 2.0, 1.0)
        val card = preset.safeArea(2560, 536, turnCard = true)
        assertEquals(1750, card.left)
        assertEquals(116, card.top)
        assertEquals(2560 - 2250, card.right)
        assertEquals(536 - 456, card.bottom)
        // BX1E has no junction mask: the turn card uses the map window.
        assertEquals(ZeekrClusterPreset.BX1E.safeArea(1920, 480), ZeekrClusterPreset.BX1E.safeArea(1920, 480, turnCard = true))
    }

    @Test fun theCentreLayoutMovesTheStreamFromTheSideCarToTheCentreCar() {
        // Side car (2000, 358) to the stock navi-theme car (1280, 348).
        assertEquals(-720 to -10, ZeekrClusterPreset.WIDE.centerShift())
        assertEquals(0 to 0, ZeekrClusterPreset.EF.centerShift())
    }

    @Test fun withTheAutoTurnCardTheCarCentredAreaComesFromTheJunctionWindow() {
        val area = ZeekrClusterPreset.WIDE.safeArea(2560, 536, turnCard = false, autoCard = true)
        // Car (2000, 358) inside 1750..2250 x 116..456: 250 px each side, 98 px up and down.
        assertEquals(1750, area.left)
        assertEquals(260, area.top)
        assertEquals(2560 - 2250, area.right)
        assertEquals(536 - 456, area.bottom)
        // Without a junction window (BX1E) it stays the map window.
        assertEquals(ZeekrClusterPreset.BX1E.safeArea(1920, 480, turnCard = false),
            ZeekrClusterPreset.BX1E.safeArea(1920, 480, turnCard = false, autoCard = true))
    }
}
