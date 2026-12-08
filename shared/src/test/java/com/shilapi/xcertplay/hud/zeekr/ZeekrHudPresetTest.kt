package com.shilapi.xcertplay.hud.zeekr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekrHudPresetTest {
    @Test fun the001HudUsesTheStockWindowsOnTheRightOfTheBand() {
        val preset = ZeekrHudPreset.select("DC1E-A2-BASE", 1024, 576)
        assertSame(ZeekrHudPreset.DEFAULT, preset)
        assertEquals(ZeekrHudPreset.Rect(667, 235, 857, 356), preset!!.mapWindow(ar = false))
        assertEquals(ZeekrHudPreset.Rect(704, 264, 872, 367), preset.mapWindow(ar = true))
        assertEquals(ZeekrHudPreset.Rect(157, 228, 857, 362), preset.crossWindow(ar = false))
    }

    @Test fun displaysSharedByModelsArePickedByVehicleType() {
        assertSame(ZeekrHudPreset.BX1E, ZeekrHudPreset.select("BX1E_CN", 800, 480))
        assertSame(ZeekrHudPreset.DC1E8155, ZeekrHudPreset.select("DC1E8155", 800, 480))
        assertSame(ZeekrHudPreset.CM2E, ZeekrHudPreset.select("CM2E-A1", 800, 478))
        assertSame(ZeekrHudPreset.EF4S, ZeekrHudPreset.select("EF1E_4S", 1280, 640))
        assertSame(ZeekrHudPreset.CC1E, ZeekrHudPreset.select("CC1E", 1280, 640))
        // V1230's EXCarParamImpl: the HMI 5.0 cars share 1280 x 640 with EF4S and CC1E.
        assertSame(ZeekrHudPreset.EX, ZeekrHudPreset.select("EX1H", 1280, 640))
        assertSame(ZeekrHudPreset.EX, ZeekrHudPreset.select("DC1E-A3-FR", 1280, 640))
        assertSame(ZeekrHudPreset.EX_DUAL, ZeekrHudPreset.select(null, 1920, 960))
        assertSame(ZeekrHudPreset.CX1E, ZeekrHudPreset.select(null, 1439, 479))
        assertNull(ZeekrHudPreset.select(null, 1280, 360))
    }

    @Test fun theMapSafeAreaIsCentredOnTheStockCar() {
        val preset = ZeekrHudPreset.DEFAULT
        val (w, h) = preset.mapStreamSize()
        assertTrue(h >= 224)
        val insets = preset.mapSafeArea(w, h)
        val window = preset.map
        // Safe-area centre in window pixels.
        val cx = window.left + (insets.left + (w - insets.right)) / 2.0 * window.width / w
        val cy = window.top + (insets.top + (h - insets.bottom)) / 2.0 * window.height / h
        assertEquals(preset.car.x.toDouble(), cx, 2.0)
        assertEquals(preset.car.y.toDouble(), cy, 2.0)
    }

    @Test fun junctionWindowFollowsSrModeAndSideLikeTheStockMasks() {
        val p = ZeekrHudPreset.DEFAULT
        val r = ZeekrHudPreset.SIDE_RIGHT
        val l = ZeekrHudPreset.SIDE_LEFT
        assertEquals(ZeekrHudPreset.Rect(658, 228, 866, 362), p.crossWindow(ar = false, side = r))
        assertEquals(p.cross, p.crossWindow(ar = false, side = l))
        assertEquals(ZeekrHudPreset.Rect(658, 228, 866, 362), p.crossWindow(ar = false, sr = true))
        assertEquals(ZeekrHudPreset.Rect(157, 228, 365, 362), p.crossWindow(ar = false, sr = true, side = l))
        assertEquals(p.arCross, p.crossWindow(ar = true, sr = true, side = r))
        assertEquals(ZeekrHudPreset.Rect(145, 273, 325, 371), p.crossWindow(ar = true, side = l))
        // Models without these masks keep their own junction window.
        assertEquals(ZeekrHudPreset.BX1E.cross, ZeekrHudPreset.BX1E.crossWindow(ar = true, sr = true, side = l))
    }

    @Test fun windowsScaleToTheMeasuredDisplay() {
        val r = ZeekrHudPreset.DEFAULT.map.scaled(1024, 576, 2048, 1152)
        assertEquals(ZeekrHudPreset.Rect(1334, 470, 1714, 712), r)
    }
}
