package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.example.KaraokeStudioApp
import com.example.MainActivity
import com.example.R
import com.example.lyrics.LyricParsers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class VocalRecordingService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.REC_START"
        const val ACTION_STOP = "com.example.action.REC_STOP"

        fun start(context: Context) {
            val intent = Intent(context, VocalRecordingService::class.java).apply { action = ACTION_START }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, VocalRecordingService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val recorderEngine by lazy { (application as KaraokeStudioApp).container.recorderEngine }

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KaraokeStudio::VocalRecordingLock")?.apply {
            acquire(30 * 60 * 1000L)
        }

        observerJob = scope.launch {
            var lastSec = -1L
            recorderEngine.state.collect { st ->
                val sec = st.recordedMs / 1000L
                if (sec != lastSec) {
                    lastSec = sec
                    val notif = buildNotification(st.recordedMs, st.isPaused)
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else 0
                    ServiceCompat.startForeground(this@VocalRecordingService, NotificationChannels.NOTIF_ID_RECORDING, notif, fgsType)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            scope.launch {
                recorderEngine.stopRecordingAndAwait()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val st = recorderEngine.state.value
        val notif = buildNotification(st.recordedMs, st.isPaused)
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else 0
        ServiceCompat.startForeground(this, NotificationChannels.NOTIF_ID_RECORDING, notif, fgsType)
        return START_NOT_STICKY
    }

    private fun buildNotification(recordedMs: Long, isPaused: Boolean): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            20,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            21,
            Intent(this, VocalRecordingService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NotificationChannels.CHANNEL_RECORDING)
        } else {
            Notification.Builder(this)
        }

        val status = if (isPaused) "Grabación en pausa" else "Grabando voz en estudio"
        return builder
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(status)
            .setContentText("Duración: ${LyricParsers.formatClock(recordedMs)}")
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "Detener", stopIntent).build())
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
