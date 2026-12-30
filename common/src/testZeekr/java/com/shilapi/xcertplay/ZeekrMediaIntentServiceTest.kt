package com.shilapi.xcertplay

import android.app.NotificationManager
import android.content.Intent
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ZeekrMediaIntentServiceTest {
    @Test fun aStartFromTheCarGoesThroughTheForegroundAndEnds() {
        for (intent in listOf(Intent(), Intent().putExtra("operation", "onSourceSelected").putExtra("operationData", "{broken"))) {
            val service = Robolectric.buildService(ZeekrMediaIntentService::class.java, intent).create().startCommand(0, 7).get()
            assertNotNull(service.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(ZeekrMediaIntentService.CHANNEL))
            assertTrue(shadowOf(service).isForegroundStopped)
            assertTrue(shadowOf(service).isStoppedBySelf)
        }
    }
}
