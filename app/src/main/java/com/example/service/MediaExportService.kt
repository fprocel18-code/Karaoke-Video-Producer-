package com.example.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R

class MediaExportService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.EXPORT_START"
        const val ACTION_PROGRESS = "com.example.action.EXPORT_PROGRESS"
        const val ACTION_CANCEL = "com.example.action.EXPORT_CANCEL"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_PROGRESS = "extra_progress"

        @Volatile
        var cancelRequestedCallback: (() -> Unit)? = null

        fun start(context: Context, title: String) {
            val intent = Intent(context, MediaExportService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun updateProgress(context: Context, title: String, progress: Float) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.notify(
                NotificationChannels.NOTIF_ID_EXPORT,
                buildProgressNotification(context, title, progress)
            )
        }

        fun stop(context: Context) {
            cancelRequestedCallback = null
            context.stopService(Intent(context, MediaExportService::class.java))
        }

        private fun buildProgressNotification(context: Context, title: String, progress: Float): Notification {
            val openAppIntent = PendingIntent.getActivity(
                context,
                30,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            val cancelIntent = PendingIntent.getService(
                context,
                31,
                Intent(context, MediaExportService::class.java).apply { action = ACTION_CANCEL },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            @Suppress("DEPRECATION")
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, NotificationChannels.CHANNEL_EXPORT)
            } else {
                Notification.Builder(context)
            }

            val pct = (progress * 100f).toInt().coerceIn(0, 100)
            return builder
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Exportando: $title")
                .setContentText("Progreso: $pct%")
                .setProgress(100, pct, progress <= 0f)
                .setContentIntent(openAppIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Cancelar", cancelIntent).build())
                .build()
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KaraokeStudio::MediaExportLock")?.apply {
            acquire(30 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelRequestedCallback?.invoke()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "Proyecto Karaoke"
        val notif = buildProgressNotification(this, title, 0f)
        val fgsType = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            else -> 0
        }
        ServiceCompat.startForeground(this, NotificationChannels.NOTIF_ID_EXPORT, notif, fgsType)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
