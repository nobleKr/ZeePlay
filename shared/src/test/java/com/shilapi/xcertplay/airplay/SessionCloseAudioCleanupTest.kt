package com.shilapi.xcertplay.airplay

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * From yehn00/ZeePlay (GPL-3.0), with the replaced session added.
 *
 * An abrupt disconnect sends no TEARDOWN: [CarPlayMediaEngine.onSessionClosed] must release the session's
 * audio itself, stopping its microphone uplink and renderer, without touching other sessions' state.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class SessionCloseAudioCleanupTest {
    private val telephony = AudioStreamId(100, "telephony")

    @Test fun closingASessionStopsItsActiveMicrophoneAndAudioWithoutTeardown() {
        val started = CountDownLatch(1)
        val stoppedMicrophones = CopyOnWriteArrayList<AudioStreamId>()
        val stoppedAudio = CopyOnWriteArrayList<AudioStreamId>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) {
                started.countDown()
            }
            override fun onMicrophoneStopped(id: AudioStreamId) {
                stoppedMicrophones += id
            }
            override fun onAudioStopped(id: AudioStreamId) {
                stoppedAudio += id
            }
        }, microphoneEnabled = true)
        val session = session()
        try {
            val stream = call()
            val port = engine.onAudio(session, 100, stream)!!["dataPort"] as Int
            send(port, key(engine, session, stream))
            assertTrue("microphone never started", started.await(10, TimeUnit.SECONDS))
            // onAudio stops any previous renderer for the same stream before setting up the new one.
            stoppedMicrophones.clear()
            stoppedAudio.clear()

            // No TEARDOWN: the session just closes, as on a Wi-Fi drop during a call.
            engine.onSessionClosed(session)

            assertEquals(listOf(telephony), stoppedMicrophones)
            assertEquals(listOf(telephony), stoppedAudio)
            assertTrue(streams(engine).isEmpty())
            assertTrue(pendingMicrophone(engine).isEmpty())

            // A second close reports nothing again.
            engine.onSessionClosed(session)
            assertEquals(listOf(telephony), stoppedMicrophones)
            assertEquals(listOf(telephony), stoppedAudio)
        } finally {
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test fun closingASessionStopsAPendingMicrophoneThatNeverStarted() {
        val started = CopyOnWriteArrayList<AudioStreamId>()
        val stopped = CopyOnWriteArrayList<AudioStreamId>()
        val stoppedAudio = CopyOnWriteArrayList<AudioStreamId>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onMicrophoneStarted(id: AudioStreamId, config: MicrophoneConfig) {
                started += id
            }
            override fun onMicrophoneStopped(id: AudioStreamId) {
                stopped += id
            }
            override fun onAudioStopped(id: AudioStreamId) {
                stoppedAudio += id
            }
        }, microphoneEnabled = true)
        val session = session()
        try {
            assertNotNull(engine.onAudio(session, 100, call()))
            // No downlink packet arrived, so the microphone is still pending and was never started.
            assertTrue(started.isEmpty())
            // onAudio stops any previous renderer for the same stream before setting up the new one.
            stopped.clear()
            stoppedAudio.clear()

            engine.onSessionClosed(session)

            assertEquals(listOf(telephony), stopped)
            assertEquals(listOf(telephony), stoppedAudio)
            assertTrue(started.isEmpty())
            assertTrue(pendingMicrophone(engine).isEmpty())
        } finally {
            engine.onSessionClosed(session)
            session.close()
        }
    }

    @Test fun closingASessionStopsAnOrphanedPendingMicrophoneAndKeepsAnotherSessions() {
        val stopped = CopyOnWriteArrayList<AudioStreamId>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onMicrophoneStopped(id: AudioStreamId) {
                stopped += id
            }
        }, microphoneEnabled = true)
        val session = session()
        val other = session()
        try {
            // A SETUP whose stream never came up can leave a pending microphone with no stream entry.
            val orphan = CarPlayMediaEngine.StreamKey(session, 100, "telephony")
            val otherKey = CarPlayMediaEngine.StreamKey(other, 101, "telephony")
            pendingMicrophone(engine)[orphan] = microphone()
            pendingMicrophone(engine)[otherKey] = microphone()

            engine.onSessionClosed(session)

            assertEquals(listOf(telephony), stopped)
            assertEquals(setOf(otherKey), pendingMicrophone(engine).keys)
        } finally {
            engine.onSessionClosed(other)
            session.close()
            other.close()
        }
    }

    @Test fun closingOneSessionKeepsAnotherSessionsFeedbackMetadata() {
        val engine = CarPlayMediaEngine(object : MediaSink {})
        val first = session()
        val second = session()
        try {
            assertNotNull(engine.onAudio(first, 100, setup("telephony", 0x10L)))
            assertNotNull(engine.onAudio(second, 102, setup("speechrecognition", 0x8000L)))
            assertEquals(
                setOf(100, 102),
                feedbackStreams(engine, second).map { it["type"] as Int }.toSet(),
            )

            engine.onSessionClosed(first)

            // The second session's metadata must survive the first session's close, so its feedback still reports it.
            val after = feedbackStreams(engine, second)
            assertEquals(1, after.size)
            assertEquals(102, after.single()["type"] as Int)
            assertEquals(48_000, after.single()["sampleRate"] as Int)
            assertEquals(
                setOf(CarPlayMediaEngine.StreamKey(second, 102, "speechrecognition")),
                streams(engine).keys,
            )
        } finally {
            engine.onSessionClosed(first)
            engine.onSessionClosed(second)
            first.close()
            second.close()
        }
    }

    @Test fun aLateCloseLeavesTheSameAudioOfTheSessionThatReplacedItAlone() {
        val stopped = CopyOnWriteArrayList<String>()
        val engine = CarPlayMediaEngine(object : MediaSink {
            override fun onMicrophoneStopped(id: AudioStreamId) { stopped += "microphone" }
            override fun onAudioStopped(id: AudioStreamId) { stopped += "audio" }
        }, microphoneEnabled = true)
        val old = session()
        val next = session()
        try {
            assertNotNull(engine.onAudio(old, 100, call()))
            assertNotNull(engine.onAudio(next, 100, call()))
            stopped.clear()

            engine.onSessionClosed(old)

            // The sink knows streams by type only: stopping it here would silence the new session's call.
            assertTrue(stopped.isEmpty())
            val kept = CarPlayMediaEngine.StreamKey(next, 100, "telephony")
            assertEquals(setOf(kept), streams(engine).keys)
            assertEquals(setOf(kept), pendingMicrophone(engine).keys)
        } finally {
            engine.onSessionClosed(old)
            engine.onSessionClosed(next)
            old.close()
            next.close()
        }
    }

    private fun feedbackStreams(engine: CarPlayMediaEngine, session: AirPlaySession): List<Map<*, *>> {
        val feedback = engine.onFeedback(session)
        assertNotNull("feedback for a live session was lost", feedback)
        @Suppress("UNCHECKED_CAST")
        val entries = feedback!!["streams"] as List<Map<String, Any?>>
        return entries.map { it as Map<*, *> }
    }

    @Suppress("UNCHECKED_CAST")
    private fun streams(engine: CarPlayMediaEngine): MutableMap<CarPlayMediaEngine.StreamKey, java.io.Closeable> =
        CarPlayMediaEngine::class.java.getDeclaredField("streams").apply { isAccessible = true }
            .get(engine) as MutableMap<CarPlayMediaEngine.StreamKey, java.io.Closeable>

    @Suppress("UNCHECKED_CAST")
    private fun pendingMicrophone(engine: CarPlayMediaEngine): MutableMap<CarPlayMediaEngine.StreamKey, MicrophoneConfig> =
        CarPlayMediaEngine::class.java.getDeclaredField("pendingMicrophone").apply { isAccessible = true }
            .get(engine) as MutableMap<CarPlayMediaEngine.StreamKey, MicrophoneConfig>

    private fun microphone() = MicrophoneConfig(
        audioType = "telephony",
        sampleRate = 16_000,
        channels = 1,
        payloadType = 100,
        frameMillis = 20,
        host = InetAddress.getLoopbackAddress(),
        port = 9,
        key = ByteArray(32),
    )

    private fun setup(audioType: String, audioFormat: Long): Map<String, Any?> = mapOf(
        "audioType" to audioType,
        "audioFormat" to audioFormat,
        "streamConnectionID" to 42L,
    )

    private fun call(): Map<String, Any?> = mapOf(
        "audioType" to "telephony",
        "audioFormat" to 0x10L,
        "input" to true,
        "dataPort" to 9,
        "streamConnectionID" to 42L,
    )

    private fun key(engine: CarPlayMediaEngine, session: AirPlaySession, stream: Map<String, Any?>): ByteArray =
        CarPlayMediaEngine::class.java.getDeclaredMethod("outputKey", AirPlaySession::class.java, Map::class.java)
            .apply { isAccessible = true }.invoke(engine, session, stream) as ByteArray

    /** One RTP packet as the iPhone sends it: header, sealed payload, then the 8-byte nonce. */
    private fun send(port: Int, key: ByteArray) {
        val header = ByteBuffer.allocate(12).apply {
            put(0x80.toByte()); put(0x60.toByte()); putShort(1); putInt(1024); putInt(7)
        }.array()
        val tail = ByteBuffer.allocate(8).putLong(1L).array()
        val nonce = ByteArray(12).also { tail.copyInto(it, 4) }
        val sealed = AirPlayCrypto.chachaSeal(key, nonce, ByteArray(16), header.copyOfRange(4, 12))
        val wire = header + sealed + tail
        DatagramSocket().use { it.send(DatagramPacket(wire, wire.size, InetAddress.getLoopbackAddress(), port)) }
    }

    /** The microphone needs the control peer's address. */
    private fun session(): AirPlaySession {
        val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { Socket(it.inetAddress, it.localPort) }
        val session = AirPlaySession(
            socket = socket,
            config = AirPlayConfig(
                deviceName = "test", deviceId = "02:00:00:00:00:02", btMac = "02:00:00:00:00:01",
                sourceVersion = "1.0", main = AirPlayDisplayConfig(widthPixels = 800, heightPixels = 480),
            ),
            identity = AirPlayIdentity.generate(), pairings = PairingStore(), mfi = null,
            listener = object : AirPlaySessionListener {}, media = object : AirPlayMediaHandler {},
        )
        session.pairVerify.javaClass.getDeclaredField("sharedSecret").apply { isAccessible = true }
            .set(session.pairVerify, ByteArray(32).also(SecureRandom()::nextBytes))
        return session
    }
}
