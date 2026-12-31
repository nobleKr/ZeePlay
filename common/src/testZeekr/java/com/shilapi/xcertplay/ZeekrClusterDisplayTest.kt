package com.shilapi.xcertplay

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZeekrClusterDisplayTest {
    private fun matches(width: Int, height: Int, id: Int = 2, flags: Int = Display.FLAG_PRESENTATION) =
        ZeekrClusterDisplay.matches(id, width, height, flags)

    @Test fun thePanelsOfTheStockNavigationAndOfOtherModelsMatch() {
        for ((w, h) in listOf(2560 to 536, 1920 to 720, 1920 to 480,
            1920 to 532, 1920 to 600, 1600 to 600, 1440 to 540, 2048 to 720)) assertTrue("${w}x$h", matches(w, h))
    }

    @Test fun headUpDisplaysAndOtherScreensDoNot() {
        for ((w, h) in listOf(1024 to 576, 800 to 480, 1280 to 640, 1439 to 479, 1920 to 960,
            1280 to 360, 1920 to 1080, 1920 to 1200, 2560 to 1600)) assertFalse("${w}x$h", matches(w, h))
        assertFalse(matches(2560, 536, id = Display.DEFAULT_DISPLAY))
        assertFalse(matches(2560, 536, flags = 0))
    }

    @Test fun aKnownPanelGoesBeforeOneThatOnlyLooksLikeACluster() {
        // A wide passenger strip listed first must not take the map from the 001's cluster.
        assertEquals(1, ZeekrClusterDisplay.pick(listOf(1920 to 600, 2560 to 536, 1024 to 576)))
        assertEquals(1, ZeekrClusterDisplay.pick(listOf(1024 to 576, 1920 to 532)))
        assertNull(ZeekrClusterDisplay.pick(listOf(1024 to 576, 1280 to 360)))
    }
}
