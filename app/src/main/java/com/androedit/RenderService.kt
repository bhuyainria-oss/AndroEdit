package com.androedit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Keeps the app alive while a render runs. The work itself happens in the app's own scope. */
class RenderService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.channel_render), NotificationManager.IMPORTANCE_LOW))
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        runCatching { startForeground(ID, notice(this, intent?.getStringExtra(TITLE) ?: "Working", 0), type) }.onFailure { stopSelf() }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }

    companion object {
        private const val CHANNEL = "render"
        private const val ID = 7
        private const val TITLE = "title"

        private fun notice(context: Context, title: String, percent: Int): Notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(title)
            .setProgress(100, percent, percent == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()

        fun start(context: Context, title: String) {
            runCatching { context.startForegroundService(Intent(context, RenderService::class.java).putExtra(TITLE, title)) }
        }

        fun update(context: Context, title: String, percent: Int) {
            runCatching { context.getSystemService(NotificationManager::class.java).notify(ID, notice(context, title, percent)) }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, RenderService::class.java))
            runCatching { context.getSystemService(NotificationManager::class.java).cancel(ID) }
        }
    }
}
