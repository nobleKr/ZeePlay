package com.shilapi.xcertplay

import com.shilapi.xcertplay.airplay.ApacProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ZeekrConnectionDefaultsTest {
    private val context get() = RuntimeEnvironment.getApplication()

    @Test fun musicLinkDropAndAppearanceAreOnUntilTheDriverTurnsThemOff() {
        assertTrue(AirPlayPersistence.loadCarMusicLinkDrop(context))
        assertTrue(AirPlayPersistence.loadDeclareAutomaticAppearance(context))
        assertTrue(AirPlayPersistence.loadDisplayAppearanceUpdates(context))
        AirPlayPersistence.saveCarMusicLinkDrop(context, false)
        AirPlayPersistence.saveDeclareAutomaticAppearance(context, false)
        AirPlayPersistence.saveDisplayAppearanceUpdates(context, false)
        assertFalse(AirPlayPersistence.loadCarMusicLinkDrop(context))
        assertFalse(AirPlayPersistence.loadDeclareAutomaticAppearance(context))
        assertFalse(AirPlayPersistence.loadDisplayAppearanceUpdates(context))
    }

    @Test fun bufferedMusicFollowsTheDecoderAndTheGuidanceExtrasAreOn() {
        // The unit tests have no Android decoder library, like a build without -Papac=true.
        assertFalse(ZeekrApacSettings.available)
        assertFalse(AirPlayPersistence.loadMainBufferedAudio(context))
        assertTrue(ZeekrInteractionSettings.clusterLanes(context))
        assertTrue(ZeekrInteractionSettings.navigationState(context))
        // The Bluetooth music link does not depend on the decoder.
        assertTrue(AirPlayPersistence.loadCarMusicLinkDrop(context))
        AirPlayPersistence.saveMainBufferedAudio(context, true)
        assertTrue(AirPlayPersistence.loadMainBufferedAudio(context))
    }

    @Test fun atmosIsTheDefaultOnlyWithTheDecoderAndTwelveChannels() {
        fun mode(decoder: Boolean, saved: Int?, channels: Int) = ZeekrApacSettings.effectiveMode(decoder, saved) { channels }
        assertEquals(ApacProbe.INDEX_LIST_714, mode(true, null, 12))
        assertEquals(ApacProbe.OFF, mode(true, null, 8))
        assertEquals(ApacProbe.OFF, mode(true, null, 0))
        // The driver's own choice stays, on any car.
        assertEquals(ApacProbe.OFF, mode(true, ApacProbe.OFF, 12))
        assertEquals(ApacProbe.INDEX_LIST_71, mode(true, ApacProbe.INDEX_LIST_71, 2))
        assertEquals(ApacProbe.OFF, mode(true, 99, 12))
        // Without the decoder nothing is offered, whatever was saved: all music would be silent.
        assertEquals(ApacProbe.OFF, mode(false, null, 12))
        assertEquals(ApacProbe.OFF, mode(false, ApacProbe.INDEX_LIST_714, 12))
    }

    @Test fun aBuildWithoutTheDecoderOffersNothing() {
        AirPlayPersistence.saveMainBufferedAudio(context, true)
        ZeekrApacSettings.setMode(context, ApacProbe.INDEX_LIST_714)
        assertFalse(ZeekrApacSettings.available)
        assertEquals(ApacProbe.OFF, ZeekrApacSettings.mode(context))
        assertEquals(ApacProbe.OFF, ZeekrApacSettings.offer(context))
        assertEquals(null, ZeekrApacSettings.captureDirectory(context))
    }
}
