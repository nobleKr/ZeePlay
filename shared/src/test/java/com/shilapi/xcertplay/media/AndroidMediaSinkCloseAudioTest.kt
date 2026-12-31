package com.shilapi.xcertplay.media

import android.Manifest
import com.shilapi.xcertplay.airplay.AudioCodecKind
import com.shilapi.xcertplay.airplay.AudioFormat
import com.shilapi.xcertplay.airplay.AudioStreamId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * From yehn00/ZeePlay (GPL-3.0).
 *
 * AudioStream delivers a first packet's onStarted/onRtp after its socket closed. Once [AndroidMediaSink.close]
 * has run, those late callbacks must not create or start a renderer behind its back.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], manifest = Config.NONE)
class AndroidMediaSinkCloseAudioTest {
    private val telephony = AudioStreamId(100, "telephony")
    private val format = AudioFormat(AudioCodecKind.LPCM, 16_000, 1, 100, "telephony")

    @Test fun lateAudioStartedAndRtpAfterCloseDoNotCreateOrStartARenderer() {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.RECORD_AUDIO, Manifest.permission.MODIFY_AUDIO_SETTINGS)
        val sink = AndroidMediaSink(context = context)
        try {
            // Before close the sink creates and reuses a renderer as usual.
            sink.onAudioRtp(telephony, format, byteArrayOf(), 0)
            val renderers = renderers(sink)
            val before = renderers.getValue(telephony)
            sink.onAudioStarted(telephony, format, 0)
            assertSame(before, renderers.getValue(telephony))

            sink.close()
            assertTrue("close did not clear its renderers", renderers.isEmpty())

            // Callbacks still in flight from a first packet after close are no-ops.
            sink.onAudioStarted(telephony, format, 0)
            sink.onAudioRtp(telephony, format, byteArrayOf(), 1)
            val media = AudioStreamId(102, "media")
            val mediaFormat = AudioFormat(AudioCodecKind.LPCM, 48_000, 2, 102, "media")
            sink.onAudioStarted(media, mediaFormat, 0)
            sink.onAudioRtp(media, mediaFormat, byteArrayOf(), 0)
            assertTrue("a late audio callback resurrected a renderer", renderers.isEmpty())

            // Stopping audio after close stays harmless.
            sink.onAudioStopped(telephony)
            sink.onAudioStopped(media)
            assertTrue(renderers.isEmpty())
        } finally {
            sink.close()
        }
    }

    private fun renderers(sink: AndroidMediaSink): Map<AudioStreamId, Any> =
        ReflectionHelpers.getField<Map<AudioStreamId, Any>>(sink, "audioRenderers")
}
