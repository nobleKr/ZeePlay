package com.shilapi.xcertplay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.shilapi.xcertplay.host.R

/** Media-center discovery/cold entry point. An absent iPhone is never reported as playing. */
class ZeekrMediaIntentService : Service() {
    private val endpoint = createZeekrSelectionEndpoint(CarPlayMediaKeys::onVehicleSourceSelected)

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onBind(intent: Intent?): IBinder = endpoint

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val operation = intent?.getStringExtra("operation")
        val foreground = enterForeground()
        WheelKeyLog.note("Zeekr media: service started by the car operation=${operation?.take(40)} foreground=$foreground")
        // Matches the SDK's state-recovery Intent contract. This handles the command and exits;
        // the existing DiPlay session service owns the actual connection and audio lifetime.
        zeekrSelection(operation, intent?.getStringExtra("operationData"), CarPlayMediaKeys::onVehicleSourceSelected)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
        return START_NOT_STICKY
    }

    /**
     * A service started with startForegroundService must show its notification before it stops, or Android ends the
     * whole app (ForegroundServiceDidNotStartInTimeException, in the 001's reports since November, always with no
     * ZeePlay screen open). After an ordinary start Android 12 may refuse this; then nothing was promised either.
     */
    private fun enterForeground(): Boolean = runCatching {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(
                CHANNEL, getString(R.string.session_notification_channel), NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        startForeground(NOTIFICATION_ID, builder.setSmallIcon(R.drawable.ic_diplay_notification)
            .setContentTitle(getString(R.string.diplay)).build())
    }.isSuccess

    internal companion object {
        /** The session's channel: this one shows for a moment at most and needs no entry of its own. */
        const val CHANNEL = "diplay_connection"
        /** Not the session's 1: removing this notification must leave that one. */
        const val NOTIFICATION_ID = 2
    }
}
