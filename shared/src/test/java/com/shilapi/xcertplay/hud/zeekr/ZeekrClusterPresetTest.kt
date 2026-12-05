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
}
