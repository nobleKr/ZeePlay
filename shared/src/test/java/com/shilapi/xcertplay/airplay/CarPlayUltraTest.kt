package com.shilapi.xcertplay.airplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Protocol-layer tests only. Tarmac's integration tests for this feature (SETUP feature enabling, uiContext
 * /info entries, iAP2 availability extras, probed-stream logging) exercise AirPlayConfig/AirPlayInfoPlist/
 * AirPlaySession/VideoSettingsChannel and land with the integration wiring, not here.
 */
class CarPlayUltraTest {
    @Test fun onlyTheVehicleStateProtocolIsEnabledByDefault() {
        assertEquals(setOf(CarPlayVehicleState.FEATURE), CarPlayUltra.DEFAULT_FEATURES)
        assertTrue(CarPlayUltra.SESSION_FEATURES.containsAll(CarPlayUltra.DEFAULT_FEATURES))
    }

    @Test fun theUltraInfoRequestDecodes() {
        // An iPhone 17 Pro Max on iOS 27.2 with uiContext enabled: stopSessionReasons are 16-byte integers.
        val hex = "62706c6973743030d301020304080d5d616c7453637265656e55524c735d7569436f6e7465787455524c735f101273746f70" +
            "53657373696f6e526561736f6e73a30506075f101f6d6170733a2f6361722f696e737472756d656e74636c75737465722f6d61" +
            "705f102b6d6170733a2f6361722f696e737472756d656e74636c75737465722f696e737472756374696f6e636172645f101b6d" +
            "6170733a2f6361722f696e737472756d656e74636c7573746572a4090a0b0c556d6170733a5c6d6f62696c6570686f6e653a5b" +
            "6e6f77706c6179696e673a596d657373616765733aa20e0f1400000000000000000000000000000001140000000000000000000000" +
            "00000000020008000f001d002b004000440066009400b200b700bd00ca00d600e000e300f4000000000000020100000000000000" +
            "1000000000000000000000000000000105"
        val request = BplistCodec.decode(hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()) as Map<*, *>
        assertEquals(listOf(1L, 2L), request["stopSessionReasons"])
        assertEquals(listOf("maps:", "mobilephone:", "nowplaying:", "messages:"), request["uiContextURLs"])
        assertEquals(3, (request["altScreenURLs"] as List<*>).size)
    }

    @Test fun anOverrideNarrowsTheFeaturesToKnownNames() {
        assertEquals(CarPlayUltra.DEFAULT_FEATURES, CarPlayUltra.features(null))
        assertEquals(setOf("uiSync", "vehicleStateProtocol"), CarPlayUltra.features(" uiSync,altScreen , vehicleStateProtocol"))
        assertTrue(CarPlayUltra.features("").isEmpty())
    }

    @Test fun packagesAreDescribedAsPlistsOrHex() {
        val plist = CarPlayUltra.describePackage("sync", 0x10, 7, BplistCodec.encode(linkedMapOf("speed" to 42L)))
        assertTrue(plist, plist.startsWith("type=sync command=0x10 seq=7 body="))
        assertTrue(plist, plist.contains("speed=42"))
        assertTrue(CarPlayUltra.describePackage("comm", 0, 1, byteArrayOf(1, 0xab.toByte())).endsWith("01ab"))
    }
}
