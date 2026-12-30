package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionFeaturesLineTest {
    @Test fun namesWhatTheIphoneProposedAndWhatWasLeft() {
        assertEquals("airplay session features proposed=[hevc, viewAreas, someFeature, (Long)] enabled=[hevc, viewAreas, altScreen] " +
            "left=[someFeature, (Long)]",
            sessionFeaturesLine(listOf("hevc", "viewAreas", "someFeature", 7L), listOf("hevc", "viewAreas", "altScreen")))
        assertEquals("airplay session features proposed=none enabled=[hevc]", sessionFeaturesLine(null, listOf("hevc")))
    }
}
