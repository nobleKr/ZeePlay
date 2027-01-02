package com.shilapi.xcertplay

import android.os.Parcel
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Replies laid out as ZeekrCarService's ZeekrPlatformRetMessage and ServiceRetMessage write them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ZeekrHvacReplyTest {
    private val yes = byteArrayOf(8, 1)

    private fun read(write: Parcel.() -> Unit): ByteArray? {
        val parcel = Parcel.obtain()
        try {
            parcel.write()
            parcel.setDataPosition(0)
            return ZeekrHvacBinderClient.payloadOf(parcel)
        } finally {
            parcel.recycle()
        }
    }

    private fun Parcel.outer(code: Int = 200, attached: ByteArray? = null) {
        writeInt(1)
        writeInt(code)
        writeString("OK")
        writeByteArray(attached)
    }

    private fun Parcel.inner(code: Int = 200, data: ByteArray? = yes) {
        writeString("com.zeekr.sdk.base.msg.ServiceRetMessage")
        writeInt(code)
        writeString("OK")
        writeByteArray(data)
    }

    @Test fun theDataOfASuccessfulAnswerIsRead() {
        assertArrayEquals(yes, read { outer(); inner() })
        assertArrayEquals(yes, read { outer(attached = byteArrayOf(1, 2, 3)); inner() })
    }

    @Test fun aZeroIsAnAnswerAndNotAMissingOne() {
        assertEquals(0, ZeekrHvacBinderClient.Proto.answerInt(read { outer(); inner(data = byteArrayOf()) }!!))
        assertEquals(0, ZeekrHvacBinderClient.Proto.answerInt(byteArrayOf(8, 0)))
        assertEquals(1, ZeekrHvacBinderClient.Proto.answerInt(yes))
    }

    @Test fun aFailureOrNoAnswerIsNull() {
        assertNull(read { writeInt(0) })
        assertNull(read { outer(code = 402); inner() })
        assertNull(read { outer(); inner(code = 503) })
        assertNull(read { outer(); writeString(null) })
    }
}
