package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

object NotificationChannels {
    const val CHANNEL_PLAYBACK = "karaoke_playback"
    const val CHANNEL_RECORDING = "karaoke_recording"
    const val CHANNEL_EXPORT = "karaoke_export"

    const val NOTIF_ID_PLAYBACK = 1001
    const val NOTIF_ID_RECORDING = 1002
    const val NOTIF_ID_EXPORT = 1003

    fun ensureCreated(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        val playback = NotificationChannel(
            CHANNEL_PLAYBACK,
            "Reproducción Karaoke",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Controles multimedia de reproducción en segundo plano y pantalla de bloqueo"
            setShowBadge(false)
        }

        val recording = NotificationChannel(
            CHANNEL_RECORDING,
            "Grabación vocal",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Indica cuando el micrófono está grabando tu voz en el estudio"
            setSound(null, null)
        }

        val export = NotificationChannel(
            CHANNEL_EXPORT,
            "Exportación de audio y vídeo",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Progreso de exportación de pistas WAV, M4A y vídeos MP4"
            setShowBadge(false)
        }

        nm.createNotificationChannels(listOf(playback, recording, export))
    }
}
