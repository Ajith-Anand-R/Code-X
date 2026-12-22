package com.ctrl.client.feature.screen_capture

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.ctrl.client.core.model.CaptureSessionState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service (`foregroundServiceType="mediaProjection"`) that owns the OS MediaProjection
 * session across Android 10–17 (API 29–36).
 *
 * Consumes the single-use `resultCode` + `resultData` Intent ONCE via
 * [MediaProjectionManager.getMediaProjection] and never caches or reuses `resultData`.
 */
@AndroidEntryPoint
class MediaProjectionForegroundService : Service() {

    @Inject
    lateinit var virtualDisplayManager: PersistentVirtualDisplayManager

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isObservingState = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_SHARING -> {
                virtualDisplayManager.releaseProjection()
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START_PROJECTION -> {
                // Android 14+ requires startForeground(FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                // BEFORE calling MediaProjectionManager.getMediaProjection().
                startForegroundWithNotification(virtualDisplayManager.captureState.value)

                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = IntentCompat.getParcelableExtra(
                    intent,
                    EXTRA_RESULT_DATA,
                    Intent::class.java,
                )
                // Clear extra immediately so the single-use token is never retained on the Intent.
                intent.removeExtra(EXTRA_RESULT_DATA)

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    if (!virtualDisplayManager.isProjectionActive) {
                        virtualDisplayManager.markConsentCancelled()
                        stopForegroundAndSelf()
                    }
                    return START_NOT_STICKY
                }

                val projectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                    as? MediaProjectionManager
                val projection = projectionManager?.getMediaProjection(resultCode, resultData)

                if (projection == null) {
                    virtualDisplayManager.markConsentCancelled()
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }

                val dimensions = ScreenMetricsProvider.getCurrentDimensions(this)
                val initialized = virtualDisplayManager.initializeProjection(
                    projection = projection,
                    dimensions = dimensions,
                    mainHandler = mainHandler,
                    onServiceStopRequested = { stopForegroundAndSelf() },
                )
                if (!initialized) {
                    stopForegroundAndSelf()
                    return START_NOT_STICKY
                }

                observeCaptureStateForNotification()
                return START_NOT_STICKY
            }

            else -> {
                if (!virtualDisplayManager.isProjectionActive) {
                    stopForegroundAndSelf()
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        virtualDisplayManager.releaseProjection()
        super.onDestroy()
    }

    private fun observeCaptureStateForNotification() {
        if (isObservingState) return
        isObservingState = true
        serviceScope.launch {
            virtualDisplayManager.captureState.collectLatest { state ->
                if (state is CaptureSessionState.Stopped) {
                    stopForegroundAndSelf()
                } else {
                    val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    manager?.notify(NOTIFICATION_ID, buildNotification(state))
                }
            }
        }
    }

    private fun startForegroundWithNotification(state: CaptureSessionState) {
        val notification = buildNotification(state)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
        )
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Persistent status notification while Ctrl screen sharing is active"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: CaptureSessionState): Notification {
        val openAppIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPendingIntent = openAppIntent?.let {
            PendingIntent.getActivity(
                this,
                REQUEST_CODE_OPEN_APP,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP_SHARING,
            createStopIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val statusText = when (state) {
            is CaptureSessionState.Streaming ->
                "Admin viewing (${state.width}×${state.height} @ ${state.fps} fps)"
            is CaptureSessionState.ReadyPaused ->
                "Ready for admin view (idle — zero traffic)"
            is CaptureSessionState.AwaitingConsent ->
                "Preparing screen capture…"
            is CaptureSessionState.Idle,
            is CaptureSessionState.Stopped,
            -> "Screen sharing active"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Ctrl Screen Sharing Active")
            .setContentText(statusText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (openAppPendingIntent != null) {
                    setContentIntent(openAppPendingIntent)
                }
            }
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Stop Sharing",
                stopPendingIntent,
            )
            .build()
    }

    companion object {
        const val ACTION_START_PROJECTION =
            "com.ctrl.client.feature.screen_capture.action.START_PROJECTION"
        const val ACTION_STOP_SHARING =
            "com.ctrl.client.feature.screen_capture.action.STOP_SHARING"

        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "ctrl_screen_capture"
        private const val CHANNEL_NAME = "Ctrl Screen Sharing"
        private const val NOTIFICATION_ID = 4101
        private const val REQUEST_CODE_OPEN_APP = 4102
        private const val REQUEST_CODE_STOP_SHARING = 4103

        fun createStartIntent(
            context: Context,
            resultCode: Int,
            resultData: Intent,
        ): Intent = Intent(context, MediaProjectionForegroundService::class.java).apply {
            action = ACTION_START_PROJECTION
            putExtra(EXTRA_RESULT_CODE, resultCode)
            putExtra(EXTRA_RESULT_DATA, resultData)
        }

        fun createStopIntent(context: Context): Intent =
            Intent(context, MediaProjectionForegroundService::class.java).apply {
                action = ACTION_STOP_SHARING
            }

        /**
         * Starts [MediaProjectionForegroundService] and immediately consumes the single-use
         * MediaProjection consent result.
         */
        fun start(context: Context, resultCode: Int, resultData: Intent) {
            ContextCompat.startForegroundService(
                context,
                createStartIntent(context, resultCode, resultData),
            )
        }

        /**
         * Stops [MediaProjectionForegroundService] and tears down the active MediaProjection.
         */
        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, MediaProjectionForegroundService::class.java))
            }
        }
    }
}
