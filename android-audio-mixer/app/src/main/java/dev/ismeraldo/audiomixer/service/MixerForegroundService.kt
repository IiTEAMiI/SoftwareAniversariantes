package dev.ismeraldo.audiomixer.service

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import dev.ismeraldo.audiomixer.MixerApp
import dev.ismeraldo.audiomixer.routing.MixerRuntime

class MixerForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val runtime = (application as MixerApp).runtime
        runtime.start()
        return try {
            val notification = runtime.buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    MixerRuntime.NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(MixerRuntime.NOTIFICATION_ID, notification)
            }
            runtime.onForegroundStarted()
            START_STICKY
        } catch (error: Throwable) {
            runtime.onForegroundFailed(error)
            stopSelf()
            START_NOT_STICKY
        }
    }

    override fun onDestroy() {
        (application as MixerApp).runtime.onForegroundStopped()
        super.onDestroy()
    }
}
