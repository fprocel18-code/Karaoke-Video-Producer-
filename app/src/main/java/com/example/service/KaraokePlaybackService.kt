package com.example.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.example.KaraokeStudioApp
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class KaraokePlaybackService : Service() {

    companion object {
        const val ACTION_START_SYNC = "com.example.action.PLAYBACK_START_SYNC"
        const val ACTION_PLAY_PAUSE = "com.example.action.PLAYBACK_PLAY_PAUSE"
        const val ACTION_STOP = "com.example.action.PLAYBACK_STOP"

        fun startOrUpdate(context: Context) {
            val intent = Intent(context, KaraokePlaybackService::class.java).apply {
                action = ACTION_START_SYNC
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null
    private lateinit var mediaSession: MediaSession

    private val audioEngine by lazy { (application as KaraokeStudioApp).container.audioEngine }

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)

        mediaSession = MediaSession(this, "KaraokeStudioMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    audioEngine.play()
                }

                override fun onPause() {
                    audioEngine.pause()
                }

                override fun onStop() {
                    audioEngine.stop()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }

                override fun onSeekTo(pos: Long) {
                    audioEngine.seekToMs(pos)
                }
            })
            isActive = true
        }

        observerJob = scope.launch {
            var lastNotificationUpdateMs = 0L
            var lastSessionUpdateMs = 0L
            var lastIsPlaying: Boolean? = null
            audioEngine.state.collect { st ->
                val now = System.currentTimeMillis()
                if (lastIsPlaying != st.isPlaying || now - lastSessionUpdateMs >= 450L) {
                    lastSessionUpdateMs = now
                    updateMediaSessionState(st.isPlaying, st.positionMs, st.durationMs, st.playbackSpeed, st.trackTitle, st.trackArtist)
                }
                if (lastIsPlaying != st.isPlaying || now - lastNotificationUpdateMs > 1000L) {
                    lastIsPlaying = st.isPlaying
                    lastNotificationUpdateMs = now
                    val notif = buildNotification(st.isPlaying, st.trackTitle, st.trackArtist)
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    } else 0
                    runCatching {
                        ServiceCompat.startForeground(this@KaraokePlaybackService, NotificationChannels.NOTIF_ID_PLAYBACK, notif, fgsType)
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> {
                if (audioEngine.state.value.isPlaying) audioEngine.pause() else audioEngine.play()
            }
            ACTION_STOP -> {
                audioEngine.stop()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val st = audioEngine.state.value
                val notif = buildNotification(st.isPlaying, st.trackTitle, st.trackArtist)
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                } else 0
                ServiceCompat.startForeground(this, NotificationChannels.NOTIF_ID_PLAYBACK, notif, fgsType)
            }
        }
        return START_NOT_STICKY
    }

    private fun updateMediaSessionState(
        isPlaying: Boolean,
        positionMs: Long,
        durationMs: Long,
        speed: Float,
        title: String,
        artist: String
    ) {
        val stateCode = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val pbState = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP or
                    PlaybackState.ACTION_SEEK_TO
            )
            .setState(stateCode, positionMs, if (isPlaying) speed else 0f)
            .build()
        mediaSession.setPlaybackState(pbState)

        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title.ifBlank { "Karaoke Studio Pro" })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist.ifBlank { "Sesión de estudio" })
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            .build()
        mediaSession.setMetadata(meta)
    }

    private fun buildNotification(isPlaying: Boolean, title: String, artist: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPausePending = PendingIntent.getService(
            this,
            11,
            Intent(this, KaraokePlaybackService::class.java).apply { action = ACTION_PLAY_PAUSE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopPending = PendingIntent.getService(
            this,
            12,
            Intent(this, KaraokePlaybackService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseLabel = if (isPlaying) "Pausar" else "Reproducir"
        val playPauseIcon = if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play

        @Suppress("DEPRECATION")
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NotificationChannels.CHANNEL_PLAYBACK)
        } else {
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(R.drawable.ic_notification_music)
            .setContentTitle(title.ifBlank { "Karaoke Studio Pro" })
            .setContentText(artist.ifBlank { if (isPlaying) "Reproduciendo pista" else "En pausa" })
            .setContentIntent(openAppIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(playPauseIcon, playPauseLabel, playPausePending).build())
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Detener", stopPending).build())
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        mediaSession.isActive = false
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
