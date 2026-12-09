package io.github.adorexue.strata.launcher.overlay

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Foreground service that owns the overlay window while a game session runs.
 *
 * The launcher starts it when [io.github.adorexue.strata.launcher.core.model.LaunchState.Running]
 * is reached and stops it as soon as the session ends, so no view or render thread outlives the
 * game.
 */
class GameOverlayService : Service() {

    private var windowHost: OverlayWindowHost? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> startOverlay()
            ACTION_STOP -> stopOverlay()
            else -> Unit
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        windowHost?.hide()
        windowHost = null
        super.onDestroy()
    }

    private fun startOverlay() {
        startForeground(NOTIFICATION_ID, buildNotification())
        if (!Settings.canDrawOverlays(this)) {
            stopOverlay()
            return
        }
        val host = windowHost ?: OverlayWindowHost(this).also { windowHost = it }
        host.show()
    }

    private fun stopOverlay() {
        windowHost?.hide()
        windowHost = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.overlay_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification() = NotificationCompat.Builder(this, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setContentTitle(getString(R.string.overlay_notification_title))
        .setContentText(getString(R.string.overlay_notification_text))
        .setOngoing(true)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    companion object {
        private const val CHANNEL_ID = "strata_game_session"
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_START = "io.github.adorexue.strata.launcher.overlay.START"
        private const val ACTION_STOP = "io.github.adorexue.strata.launcher.overlay.STOP"

        fun start(context: Context) {
            val intent = Intent(context, GameOverlayService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, GameOverlayService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }
}
