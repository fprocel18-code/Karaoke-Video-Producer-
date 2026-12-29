package com.example

import android.app.Application
import com.example.audio.StudioAudioEngine
import com.example.audio.VoiceRecorderEngine
import com.example.data.local.AppDatabase
import com.example.data.local.KaraokeRepository
import com.example.data.local.ProjectFileStorage
import com.example.data.local.SettingsDataStore
import com.example.data.remote.MusicSearchRepository

class AppContainer(application: Application) {
    private val database by lazy { AppDatabase.getInstance(application) }
    val fileStorage by lazy { ProjectFileStorage(application) }
    val settingsDataStore by lazy { SettingsDataStore(application) }
    val repository by lazy {
        KaraokeRepository(
            projectDao = database.projectDao(),
            recordingDao = database.recordingDao(),
            exportDao = database.exportDao(),
            fileStorage = fileStorage
        )
    }
    val searchRepository by lazy { MusicSearchRepository() }
    val audioEngine by lazy { StudioAudioEngine(application) }
    val recorderEngine by lazy { VoiceRecorderEngine(application) }
}

class KaraokeStudioApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
