package com.shilapi.xcertplay.network

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class CarPlayBonjourCloseTest {
    @Test(timeout = 20_000) fun everyResponderClosesAtTheSameTimeAndIsWaitedFor() {
        // Each close ends only once both have begun: one after the other, the first would wait in vain.
        val begun = CountDownLatch(2)
        val together = AtomicInteger()
        val ended = AtomicInteger()
        val slow = Closeable {
            begun.countDown()
            if (begun.await(5, TimeUnit.SECONDS)) together.incrementAndGet()
            Thread.sleep(50)
            ended.incrementAndGet()
        }
        closeTogether(listOf(slow, slow))
        assertEquals(2, together.get())
        assertEquals(2, ended.get())
    }

    @Test fun aFailedCloseDoesNotStopTheOthers() {
        val ended = AtomicInteger()
        val broken = Closeable { throw IOException("gone") }
        closeTogether(listOf(broken, Closeable { ended.incrementAndGet() }))
        closeTogether(listOf(Closeable { ended.incrementAndGet() }, broken))
        closeTogether(emptyList())
        assertEquals(2, ended.get())
    }
}
