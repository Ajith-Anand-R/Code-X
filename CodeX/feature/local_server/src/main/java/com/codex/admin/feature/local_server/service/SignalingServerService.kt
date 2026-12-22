package com.codex.admin.feature.local_server.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.codex.admin.feature.local_server.LocalServerController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Foreground service hosting the local WSS signaling server and NSD service advertisement.
 */
@AndroidEntryPoint
class SignalingServerService : Service() {

    @Inject
    lateinit var localServerController: LocalServerController

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            localServerController.stopInternalAsync()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        localServerController.startInternalAsync()
        return START_STICKY
    }

    override fun onDestroy() {
        localServerController.stopInternalAsync()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps the CodeX local LAN signaling server active for Ctrl devices."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val stopIntent = Intent(this, SignalingServerService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentPendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                REQUEST_LAUNCH,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("CodeX Signaling Server Active")
            .setContentText("Listening on local Wi-Fi for paired Ctrl devices")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply {
                contentPendingIntent?.let { setContentIntent(it) }
            }
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop Server",
                stopPendingIntent,
            )
            .build()
    }

    companion object {
        const val ACTION_START = "com.codex.admin.feature.local_server.ACTION_START"
        const val ACTION_STOP = "com.codex.admin.feature.local_server.ACTION_STOP"

        private const val CHANNEL_ID = "codex_signaling_server"
        private const val CHANNEL_NAME = "CodeX Local Signaling Server"
        private const val NOTIFICATION_ID = 4101
        private const val REQUEST_STOP = 4102
        private const val REQUEST_LAUNCH = 4103
    }
}
